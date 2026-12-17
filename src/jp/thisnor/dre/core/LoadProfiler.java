package jp.thisnor.dre.core;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

import javax.imageio.ImageIO;

/**
 * 画像の読み込み工程の所要時間を集計して、読み込みが終わったときにログへ出す。
 *
 * システムプロパティ dre.loadProfile が true のとき、または環境変数 DRE_LOAD_PROFILE が 1 か true のときだけ動く。
 * 無効のときは start() が null を返し、比較パッケージ向けの static メソッドは何もしない。
 *
 * 集計の単位は次の3つになる。
 * - 工程（phase）: パスの解決や読み込み全体など、WholeTask の段階ごとの経過時間
 * - 処理（stage）: 比較パッケージの convert の中の区切り。ファイルを開く、デコードする、など
 * - ファイルとスレッド: 1枚ごとの所要時間と、スレッドごとの処理時間とCPU時間
 *
 * 処理の名前に「.」を含めると、「.」より前の名前の処理の内訳として扱う。
 * たとえば decode.read は decode の時間に含まれるので、処理ごとの合計には足さない。
 *
 * 1枚の処理を複数のスレッドで分担するように変えたときは、各スレッドで beginFile と endFile を呼ぶと、
 * そのスレッドで行った処理がそのファイルの内訳として記録される。
 */
public final class LoadProfiler {
	public static final String PROPERTY_KEY = "dre.loadProfile";
	public static final String ENV_KEY = "DRE_LOAD_PROFILE";

	private static final String LOG_PREFIX = "[load-profile] ";
	private static final int MAX_STAGES = 32;
	private static final int NUM_SLOWEST_FILES = 10;

	private static volatile LoadProfiler current;

	private final int numThreads;
	private final long startNanos;

	private final List<String> phaseNames = new ArrayList<String>();
	private final List<Long> phaseNanos = new ArrayList<Long>();

	private final ConcurrentHashMap<String, Integer> stageIds = new ConcurrentHashMap<String, Integer>();
	private final List<String> stageNames = new ArrayList<String>();
	private final AtomicLongArray stageCount = new AtomicLongArray(MAX_STAGES);
	private final AtomicLongArray stageTotal = new AtomicLongArray(MAX_STAGES);
	private final AtomicLongArray stageMax = new AtomicLongArray(MAX_STAGES);

	private final AtomicLong totalBytes = new AtomicLong();
	private final AtomicLong totalPixels = new AtomicLong();

	private final Object fileLock = new Object();
	private long[] fileNanos = new long[1024];
	private int numFiles;
	private int numFailedFiles;
	private final PriorityQueue<FileRecord> slowestFiles = new PriorityQueue<FileRecord>(NUM_SLOWEST_FILES + 1, FILE_RECORD_COMPARATOR);

	private final List<ThreadRecord> threadRecords = Collections.synchronizedList(new ArrayList<ThreadRecord>());

	private final ThreadLocal<FileRecord> currentFile = new ThreadLocal<FileRecord>();
	private final ThreadLocal<ThreadRecord> currentThread = new ThreadLocal<ThreadRecord>();

	private final long gcCountAtStart, gcTimeAtStart;

	private static final Comparator<FileRecord> FILE_RECORD_COMPARATOR = new Comparator<FileRecord>() {
		@Override
		public int compare(FileRecord o1, FileRecord o2) {
			return o1.totalNanos < o2.totalNanos ? -1 : o1.totalNanos > o2.totalNanos ? 1 : 0;
		}
	};

	private LoadProfiler(int numThreads) {
		this.numThreads = numThreads;
		long[] gc = gcSnapshot();
		gcCountAtStart = gc[0];
		gcTimeAtStart = gc[1];
		for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
			if (pool.getType() == MemoryType.HEAP) pool.resetPeakUsage();
		}
		startNanos = System.nanoTime();
	}

	/**
	 * 計測が有効なら新しい集計を始めて返す。無効なら null を返す。
	 * 前回の集計が残っていても、ここで置き換える。
	 */
	static LoadProfiler start(int numThreads) {
		LoadProfiler profiler = isEnabled() ? new LoadProfiler(numThreads) : null;
		current = profiler;
		return profiler;
	}

	static LoadProfiler current() {
		return current;
	}

	public static boolean isEnabled() {
		if (Boolean.getBoolean(PROPERTY_KEY)) return true;
		String env = System.getenv(ENV_KEY);
		return env != null && (env.equals("1") || env.equalsIgnoreCase("true"));
	}

	/* ---- 比較パッケージから使うメソッド ---- */

	/**
	 * 計測中なら現在時刻（System.nanoTime）を返し、計測していなければ 0 を返す。
	 * 処理の区切りの起点として lap に渡す。
	 */
	public static long now() {
		return current != null ? System.nanoTime() : 0;
	}

	/**
	 * since から今までの時間を、名前が stage の処理の時間として記録し、今の時刻を返す。
	 * 戻り値を次の lap の since に渡すと、処理を続けて区切っていける。
	 */
	public static long lap(String stage, long since) {
		LoadProfiler profiler = current;
		if (profiler == null) return 0;
		long now = System.nanoTime();
		if (since != 0) profiler.addStage(stage, now - since);
		return now;
	}

	/**
	 * 読み込んだ画像の大きさを、処理中のファイルの情報として記録する。
	 */
	public static void imageSize(int width, int height) {
		LoadProfiler profiler = current;
		if (profiler == null) return;
		profiler.totalPixels.addAndGet((long)width * height);
		FileRecord file = profiler.currentFile.get();
		if (file != null) {
			file.width = width;
			file.height = height;
		}
	}

	/**
	 * 読み込みにかかった時間と読んだバイト数を、名前が stage の処理として記録するストリームで包む。
	 * 計測していないときは in をそのまま返す。
	 */
	public static InputStream wrap(InputStream in, String stage) {
		LoadProfiler profiler = current;
		if (profiler == null || in == null) return in;
		return new TimedInputStream(in, profiler, stage);
	}

	/* ---- WholeTask と LoadTask から使うメソッド ---- */

	void phase(String name, long nanos) {
		synchronized (phaseNames) {
			phaseNames.add(name);
			phaseNanos.add(nanos);
		}
	}

	void beginThread() {
		ThreadRecord thread = new ThreadRecord(Thread.currentThread().getName());
		thread.startNanos = System.nanoTime();
		thread.startCpuNanos = currentThreadCpuNanos();
		currentThread.set(thread);
	}

	void endThread() {
		ThreadRecord thread = currentThread.get();
		if (thread == null) return;
		thread.wallNanos = System.nanoTime() - thread.startNanos;
		long cpu = currentThreadCpuNanos();
		thread.cpuNanos = (cpu >= 0 && thread.startCpuNanos >= 0) ? cpu - thread.startCpuNanos : -1;
		threadRecords.add(thread);
		currentThread.remove();
	}

	void beginFile(FileEntry entry) {
		FileRecord file = new FileRecord(entry.getPath());
		file.startNanos = System.nanoTime();
		currentFile.set(file);
	}

	void endFile(boolean succeeded) {
		FileRecord file = currentFile.get();
		if (file == null) return;
		currentFile.remove();
		file.totalNanos = System.nanoTime() - file.startNanos;
		ThreadRecord thread = currentThread.get();
		if (thread != null) {
			thread.numFiles++;
			thread.busyNanos += file.totalNanos;
		}
		synchronized (fileLock) {
			if (numFiles == fileNanos.length) fileNanos = Arrays.copyOf(fileNanos, numFiles * 2);
			fileNanos[numFiles++] = file.totalNanos;
			if (!succeeded) numFailedFiles++;
			slowestFiles.add(file);
			if (slowestFiles.size() > NUM_SLOWEST_FILES) slowestFiles.poll();
		}
	}

	/**
	 * 集計結果を logger に出して、集計を終える。以後の lap などは記録されない。
	 */
	void finish(ProgressListener logger, int numTargetFiles, int numStorageFiles) {
		if (current == this) current = null;
		long wholeNanos = System.nanoTime() - startNanos;
		for (String line : buildReport(wholeNanos, numTargetFiles, numStorageFiles)) {
			logger.log(LOG_PREFIX + line);
		}
	}

	/* ---- 集計 ---- */

	private void addStage(String stage, long nanos) {
		int id = stageId(stage);
		if (id < 0) return;
		stageCount.incrementAndGet(id);
		stageTotal.addAndGet(id, nanos);
		for (;;) {
			long max = stageMax.get(id);
			if (nanos <= max || stageMax.compareAndSet(id, max, nanos)) break;
		}
		FileRecord file = currentFile.get();
		if (file != null) file.stageNanos[id] += nanos;
	}

	private void addBytes(long n) {
		totalBytes.addAndGet(n);
		FileRecord file = currentFile.get();
		if (file != null) file.bytes += n;
	}

	private int stageId(String stage) {
		Integer id = stageIds.get(stage);
		if (id != null) return id;
		synchronized (stageNames) {
			id = stageIds.get(stage);
			if (id != null) return id;
			if (stageNames.size() >= MAX_STAGES) return -1;
			id = stageNames.size();
			stageNames.add(stage);
			stageIds.put(stage, id);
			return id;
		}
	}

	private List<String> buildReport(long wholeNanos, int numTargetFiles, int numStorageFiles) {
		List<String> lines = new ArrayList<String>();

		long[] fileTimes;
		int failed;
		List<FileRecord> slowest;
		synchronized (fileLock) {
			fileTimes = Arrays.copyOf(fileNanos, numFiles);
			failed = numFailedFiles;
			slowest = new ArrayList<FileRecord>(slowestFiles);
		}
		Collections.sort(slowest, Collections.reverseOrder(FILE_RECORD_COMPARATOR));
		List<String> names;
		synchronized (stageNames) {
			names = new ArrayList<String>(stageNames);
		}
		List<ThreadRecord> threads;
		synchronized (threadRecords) {
			threads = new ArrayList<ThreadRecord>(threadRecords);
		}

		lines.add(fmt("threads=%d (availableProcessors=%d), files: target=%d, storage=%s, loaded=%d, failed=%d",
				numThreads, Runtime.getRuntime().availableProcessors(),
				numTargetFiles, numStorageFiles < 0 ? "same as target" : String.valueOf(numStorageFiles),
				fileTimes.length, failed));

		// 工程ごとの経過時間。load で始まる工程の合計を、読み込みの実時間として並列度の計算に使う
		StringBuilder sb = new StringBuilder("phases:");
		long loadWallNanos = 0;
		synchronized (phaseNames) {
			for (int i = 0; i < phaseNames.size(); i++) {
				sb.append(fmt(" %s=%.2fs", phaseNames.get(i), sec(phaseNanos.get(i))));
				if (phaseNames.get(i).startsWith("load")) loadWallNanos += phaseNanos.get(i);
			}
		}
		sb.append(fmt(" (whole=%.2fs)", sec(wholeNanos)));
		lines.add(sb.toString());

		long busyNanos = 0;
		for (long t : fileTimes) busyNanos += t;
		Arrays.sort(fileTimes);
		lines.add(fmt("per file: sum=%.2fs, avg=%.1fms, p50=%.1fms, p90=%.1fms, p99=%.1fms, max=%.1fms",
				sec(busyNanos),
				fileTimes.length > 0 ? ms(busyNanos) / fileTimes.length : 0.0,
				ms(percentile(fileTimes, 0.50)), ms(percentile(fileTimes, 0.90)),
				ms(percentile(fileTimes, 0.99)), ms(percentile(fileTimes, 1.0))));

		// 処理ごとの内訳。share は1枚あたりの所要時間の合計に対する割合になる。
		// 内訳の処理は、記録された順によらず親の処理のすぐ下に並べる
		lines.add("stage: count, total, avg, max, share");
		long topLevelNanos = 0;
		for (int id : stageDisplayOrder(names)) {
			String name = names.get(id);
			boolean nested = name.indexOf('.') >= 0;
			long count = stageCount.get(id), total = stageTotal.get(id);
			if (!nested) topLevelNanos += total;
			lines.add(fmt("  %s%s: %d, %.2fs, %.2fms, %.1fms, %.1f%%",
					nested ? "  " : "", name, count, sec(total),
					count > 0 ? ms(total) / count : 0.0, ms(stageMax.get(id)), percent(total, busyNanos)));
		}
		lines.add(fmt("  (outside stages): %.2fs, %.1f%%",
				sec(busyNanos - topLevelNanos), percent(busyNanos - topLevelNanos, busyNanos)));

		// 並列度。busy/wall がスレッド数より小さいときは、スレッドが仕事を待っていたか、終わりの方で偏っていたことになる。
		// cpu/busy が低いときは、I/O やロックの待ちが多いことになる
		long cpuNanos = 0;
		boolean cpuAvailable = !threads.isEmpty();
		for (ThreadRecord t : threads) {
			if (t.cpuNanos < 0) cpuAvailable = false;
			else cpuNanos += t.cpuNanos;
		}
		lines.add(fmt("parallelism: busy/wall=%.2f (threads=%d), cpu/busy=%s",
				loadWallNanos > 0 ? (double)busyNanos / loadWallNanos : 0.0, numThreads,
				cpuAvailable ? fmt("%.1f%%", percent(cpuNanos, busyNanos)) : "n/a"));
		lines.add("thread: files, busy, cpu, wall");
		for (ThreadRecord t : threads) {
			lines.add(fmt("  %s: %d, %.2fs, %s, %.2fs",
					t.name, t.numFiles, sec(t.busyNanos),
					t.cpuNanos >= 0 ? fmt("%.2fs", sec(t.cpuNanos)) : "n/a", sec(t.wallNanos)));
		}

		double loadWallSec = sec(loadWallNanos);
		lines.add(fmt("throughput: read=%.1fMB (%.1fMB/s), decoded=%.1fMpx (%.1fMpx/s)",
				totalBytes.get() / 1048576.0, loadWallSec > 0 ? totalBytes.get() / 1048576.0 / loadWallSec : 0.0,
				totalPixels.get() / 1e6, loadWallSec > 0 ? totalPixels.get() / 1e6 / loadWallSec : 0.0));

		long[] gc = gcSnapshot();
		long heapPeak = 0;
		for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
			if (pool.getType() == MemoryType.HEAP && pool.getPeakUsage() != null) heapPeak += pool.getPeakUsage().getUsed();
		}
		lines.add(fmt("memory: gc=%d times, %.2fs; heap peak=%.0fMB (sum of pools), max=%.0fMB",
				gc[0] - gcCountAtStart, sec((gc[1] - gcTimeAtStart) * 1000000L),
				heapPeak / 1048576.0, Runtime.getRuntime().maxMemory() / 1048576.0));

		lines.add(fmt("imageio: useCache=%s, cacheDirectory=%s",
				ImageIO.getUseCache(),
				ImageIO.getCacheDirectory() != null ? ImageIO.getCacheDirectory().getPath()
						: System.getProperty("java.io.tmpdir") + " (java.io.tmpdir)"));

		lines.add("slowest files:");
		for (FileRecord f : slowest) {
			StringBuilder fsb = new StringBuilder();
			fsb.append(fmt("  %.1fms, %s, %.2fMB, %s (",
					ms(f.totalNanos), f.width >= 0 ? f.width + "x" + f.height : "?",
					f.bytes / 1048576.0, f.path));
			boolean first = true;
			for (int id = 0; id < names.size(); id++) {
				if (f.stageNanos[id] == 0) continue;
				if (!first) fsb.append(", ");
				fsb.append(fmt("%s=%.1fms", names.get(id), ms(f.stageNanos[id])));
				first = false;
			}
			fsb.append(')');
			lines.add(fsb.toString());
		}
		return lines;
	}

	/**
	 * 処理を表に並べる順を返す。親の処理を記録された順に並べ、それぞれのすぐ下に内訳の処理を続ける。
	 * 親の処理が一度も記録されていない内訳は、最後にまとめる。
	 */
	private static List<Integer> stageDisplayOrder(List<String> names) {
		List<Integer> order = new ArrayList<Integer>();
		boolean[] placed = new boolean[names.size()];
		for (int id = 0; id < names.size(); id++) {
			String name = names.get(id);
			if (name.indexOf('.') >= 0) continue;
			order.add(id);
			placed[id] = true;
			for (int child = 0; child < names.size(); child++) {
				if (!placed[child] && names.get(child).startsWith(name + ".")) {
					order.add(child);
					placed[child] = true;
				}
			}
		}
		for (int id = 0; id < names.size(); id++) {
			if (!placed[id]) order.add(id);
		}
		return order;
	}

	private static long percentile(long[] sorted, double p) {
		if (sorted.length == 0) return 0;
		int index = (int)Math.ceil(p * sorted.length) - 1;
		return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
	}

	private static long[] gcSnapshot() {
		long count = 0, time = 0;
		for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
			if (gc.getCollectionCount() > 0) count += gc.getCollectionCount();
			if (gc.getCollectionTime() > 0) time += gc.getCollectionTime();
		}
		return new long[] { count, time };
	}

	private static long currentThreadCpuNanos() {
		try {
			ThreadMXBean bean = ManagementFactory.getThreadMXBean();
			if (!bean.isCurrentThreadCpuTimeSupported() || !bean.isThreadCpuTimeEnabled()) return -1;
			return bean.getCurrentThreadCpuTime();
		} catch (UnsupportedOperationException e) {
			return -1;
		}
	}

	private static String fmt(String format, Object... args) {
		return String.format(Locale.ROOT, format, args);
	}

	private static double sec(long nanos) {
		return nanos / 1e9;
	}

	private static double ms(long nanos) {
		return nanos / 1e6;
	}

	private static double percent(long part, long whole) {
		return whole > 0 ? 100.0 * part / whole : 0.0;
	}

	private static class FileRecord {
		final String path;
		final long[] stageNanos = new long[MAX_STAGES];
		long startNanos, totalNanos, bytes;
		int width = -1, height = -1;

		FileRecord(String path) {
			this.path = path;
		}
	}

	private static class ThreadRecord {
		final String name;
		long startNanos, startCpuNanos, wallNanos, cpuNanos, busyNanos;
		int numFiles;

		ThreadRecord(String name) {
			this.name = name;
		}
	}

	/**
	 * 元のストリームから読むのにかかった時間と、読んだバイト数を記録する。
	 * ディスクやネットワークからの読み込みを待っていた時間の目安になる。
	 */
	private static class TimedInputStream extends FilterInputStream {
		private final LoadProfiler profiler;
		private final String stage;

		TimedInputStream(InputStream in, LoadProfiler profiler, String stage) {
			super(in);
			this.profiler = profiler;
			this.stage = stage;
		}

		@Override
		public int read() throws IOException {
			long t = System.nanoTime();
			int b = super.read();
			profiler.addStage(stage, System.nanoTime() - t);
			if (b >= 0) profiler.addBytes(1);
			return b;
		}

		// FilterInputStream の read(byte[]) はこのメソッドを呼ぶので、二重に数えないようにここだけで記録する
		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			long t = System.nanoTime();
			int n = super.read(b, off, len);
			profiler.addStage(stage, System.nanoTime() - t);
			if (n > 0) profiler.addBytes(n);
			return n;
		}

		@Override
		public long skip(long n) throws IOException {
			long t = System.nanoTime();
			long skipped = super.skip(n);
			profiler.addStage(stage, System.nanoTime() - t);
			return skipped;
		}
	}
}
