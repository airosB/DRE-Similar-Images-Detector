package jp.thisnor.dre.core;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

public class WholeTask implements Callable<List<SimilarGroup>> {
	private final List<String> targetList, storageList;
	private final PathFilter filter;
	private final boolean excludeTargetFromStorage, excludeSameFolder;
	private final MeasurerPackage mpack;
	private final int numThreads;
	private final ProgressListener logger;
	private final Locale locale;

	private volatile List<SimilarGroup> simGroupList;

	// 途中で止めたときや失敗したときにも、比較パッケージのdisposeを1回だけ呼ぶための印
	private boolean measurerInitialized, measurerDisposed;

	private static final Comparator<MeasureEntry> MEASURE_ENTRY_COMPARATOR = new Comparator<MeasureEntry>() {
		@Override
		public int compare(MeasureEntry o1, MeasureEntry o2) {
			return Integer.signum(o1.firstDistance - o2.firstDistance);
		}
	};

	// 読み込みや比較を行うスレッドの優先度。CPUを使い切っても、ほかのアプリの操作が先に動くように下げておく。
	// WindowsのJava（HotSpot）では、4がスレッドの優先度の「通常以下」（THREAD_PRIORITY_BELOW_NORMAL）になる
	private static final int WORKER_THREAD_PRIORITY = 4;

	/**
	 * 優先度を下げたスレッドで動くスレッドプールを作る。スレッドの名前はExecutorsの既定と同じになる。
	 */
	private static ExecutorService newWorkerPool(int numThreads) {
		final ThreadFactory base = Executors.defaultThreadFactory();
		return Executors.newFixedThreadPool(numThreads, new ThreadFactory() {
			@Override
			public Thread newThread(Runnable r) {
				Thread thread = base.newThread(r);
				thread.setPriority(WORKER_THREAD_PRIORITY);
				return thread;
			}
		});
	}

	public WholeTask(
			List<String> targetList, List<String> storageList, PathFilter filter,
			boolean excludeTargetFromStorage, boolean excludeSameFolder,
			MeasurerPackage mpack, int numThreads,
			ProgressListener logger, Locale locale) {
		this.targetList = targetList;
		this.storageList = storageList;
		this.filter = filter;
		this.excludeTargetFromStorage = excludeTargetFromStorage;
		this.excludeSameFolder = excludeSameFolder;
		this.mpack = mpack;
		this.numThreads = numThreads;
		this.logger = logger;
		this.locale = locale;
	}

	public List<SimilarGroup> call() throws DREException, InterruptedException {
		MeasureLog.attach(logger, locale);
		try {
			return runTask();
		} finally {
			// 途中で止めたときや失敗したときも、保存待ちのキャッシュなどを比較パッケージに片付けさせる
			if (measurerInitialized && !measurerDisposed) {
				measurerDisposed = true;
				try {
					mpack.getHandler().dispose();
				} catch (RuntimeException e) {
					logger.log(ExceptionDescriber.describe(e));
				}
			}
			MeasureLog.detach();
		}
	}

	private List<SimilarGroup> runTask() throws DREException, InterruptedException {
		Messages messages = new Messages("jp.thisnor.dre.core.lang", locale, this.getClass().getClassLoader());

		if (mpack == null) throw new DREException(messages.getString("WholeTask.MEASURER_NOT_SPECIFIED"));
		if (targetList == null) throw new DREException(messages.getString("WholeTask.NO_TARGET"));
		if (storageList == null) throw new DREException(messages.getString("WholeTask.NO_STORAGE"));
		if (numThreads <= 0) throw new IllegalArgumentException(messages.getString("WholeTask.ILLEGAL_NUM_THREADS"));

		Measurer measurer = mpack.getHandler();

		ExecutorService executor;
		SynchronizedCounter counter;
		long t0, t1;

		t0 = System.nanoTime();

		// 読み込み工程の計測。無効のときはnullになる
		LoadProfiler profiler = LoadProfiler.start(numThreads);
		long phaseStart = System.nanoTime();

		// Generate MeasureEntry
		List<MeasureEntry> targetEntryList = new ArrayList<MeasureEntry>();
		List<MeasureEntry> storageEntryList = null;
		executor = newWorkerPool(numThreads);
		if (storageList == targetList) {
			storageEntryList = targetEntryList;
			counter = new SynchronizedCounter();
			for (int i = 0; i < numThreads; i++) {
				executor.submit(new ResolvePathTask(targetList, targetEntryList, filter, counter, logger, locale));
			}
		} else {
			storageEntryList = new ArrayList<MeasureEntry>();
			counter = new SynchronizedCounter();
			for (int i = 0; i < numThreads; i++) {
				executor.submit(new ResolvePathTask(targetList, targetEntryList, filter, counter, logger, locale));
			}
			counter = new SynchronizedCounter();
			for (int i = 0; i < numThreads; i++) {
				executor.submit(new ResolvePathTask(storageList, storageEntryList, filter, counter, logger, locale));
			}
		}
		executor.shutdown();
		try {
			executor.awaitTermination(Long.MAX_VALUE, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			executor.shutdownNow();
			throw e;
		}

		if (excludeTargetFromStorage && storageEntryList != targetEntryList) {
			removeTargetFilesFromStorage(targetEntryList, storageEntryList);
		}

		if (targetEntryList.isEmpty()) {
			throw new DREException(messages.getString("WholeTask.EMPTY_TARGET"));
		}
		if (storageEntryList.isEmpty()) {
			throw new DREException(messages.getString("WholeTask.EMPTY_STORAGE"));
		}

		int numTargetFiles = targetEntryList.size();
		int numStorageFiles = targetEntryList != storageEntryList ? storageEntryList.size() : -1;
		if (profiler != null) {
			profiler.phase("resolve-path", System.nanoTime() - phaseStart);
			phaseStart = System.nanoTime();
		}

		// Init
		measurer.init(mpack);
		measurerInitialized = true;
		if (profiler != null) {
			profiler.phase("measurer-init", System.nanoTime() - phaseStart);
			phaseStart = System.nanoTime();
		}

		// Load
		int fullFileCount = targetEntryList.size() + (targetEntryList.size() == storageEntryList.size() ? 0 : storageEntryList.size());
		{
			executor = newWorkerPool(numThreads);
			counter = new SynchronizedCounter();
			for (int i = 0; i < numThreads; i++) {
				executor.submit(new LoadTask(targetEntryList, measurer, counter, logger));
			}
			executor.shutdown();
			try {
				while (!executor.awaitTermination(100, TimeUnit.MILLISECONDS)) {
					logger.progressLoad(Math.min(counter.currentValue(), targetEntryList.size()), fullFileCount);
				}
			} catch (InterruptedException e) {
				executor.shutdownNow();
				throw e;
			}
		}
		if (profiler != null) {
			profiler.phase("load-target", System.nanoTime() - phaseStart);
			phaseStart = System.nanoTime();
		}
		if (targetEntryList != storageEntryList) {
			executor = newWorkerPool(numThreads);
			counter = new SynchronizedCounter();
			for (int i = 0; i < numThreads; i++) {
				executor.submit(new LoadTask(storageEntryList, measurer, counter, logger));
			}
			executor.shutdown();
			try {
				while (!executor.awaitTermination(1, TimeUnit.SECONDS)) {
					logger.progressLoad(Math.min(targetEntryList.size() + counter.currentValue(), fullFileCount), fullFileCount);
				}
			} catch (InterruptedException e) {
				executor.shutdownNow();
				throw e;
			}
			if (profiler != null) {
				profiler.phase("load-storage", System.nanoTime() - phaseStart);
			}
		}
		logger.progressLoad(1, 1);

		// Remove failed entry
		for (Iterator<MeasureEntry> it = targetEntryList.iterator(); it.hasNext(); ) {
			if (it.next().data == null) it.remove();
		}
		if (targetEntryList != storageEntryList) {
			for (Iterator<MeasureEntry> it = storageEntryList.iterator(); it.hasNext(); ) {
				if (it.next().data == null) it.remove();
			}
		}

		if (targetEntryList.isEmpty()) {
			throw new DREException(messages.getString("WholeTask.EMPTY_TARGET"));
		}
		if (storageEntryList.isEmpty()) {
			throw new DREException(messages.getString("WholeTask.EMPTY_STORAGE"));
		}

		t1 = System.nanoTime();
		logger.log(String.format(messages.getString("WholeTask.FINISHED_LOADING"), (double)((t1 - t0) / 1000000) / 1000.0));
		if (profiler != null) profiler.finish(logger, numTargetFiles, numStorageFiles);
		t0 = System.nanoTime();

		// First-measure
		executor = newWorkerPool(numThreads);
		counter = new SynchronizedCounter(1);
		for (int i = 0; i < numThreads; i++) {
			executor.submit(new FirstMeasureTask(targetEntryList, targetEntryList.get(0), measurer, counter, logger));
		}
		if (targetEntryList != storageEntryList) {
			counter = new SynchronizedCounter(0);
			for (int i = 0; i < numThreads; i++) {
				executor.submit(new FirstMeasureTask(storageEntryList, targetEntryList.get(0), measurer, counter, logger));
			}
		}
		executor.shutdown();
		try {
			executor.awaitTermination(Long.MAX_VALUE, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			executor.shutdownNow();
			throw e;
		}

		// Sort
		Collections.sort(targetEntryList, MEASURE_ENTRY_COMPARATOR);
		if (targetEntryList != storageEntryList)
			Collections.sort(storageEntryList, MEASURE_ENTRY_COMPARATOR);

		// 比較のループで読む値を、並べ替えた順の配列に移す。比べる元と比べる先が同じ一覧なら、同じものを使う
		Map<String, Integer> pathIdMap = new HashMap<String, Integer>(
				(targetEntryList.size() + (targetEntryList != storageEntryList ? storageEntryList.size() : 0)) * 2);
		// 同じフォルダーのファイルに同じ番号を振るための表。同じフォルダーを除外しないときはnullにして、番号を作らない
		Map<String, Integer> folderIdMap = excludeSameFolder ? new HashMap<String, Integer>() : null;
		SortedEntryList sortedTargetList = new SortedEntryList(targetEntryList, measurer, pathIdMap, folderIdMap);
		SortedEntryList sortedStorageList = targetEntryList != storageEntryList ?
				new SortedEntryList(storageEntryList, measurer, pathIdMap, folderIdMap) : sortedTargetList;
		pathIdMap = null;

		// Full-measure
		int threshold = mpack.getOptionMap().containsKey("threshold") ?
				Integer.parseInt(mpack.getOptionMap().get("threshold").getValue()) : Integer.MAX_VALUE;
		executor = newWorkerPool(numThreads);
		counter = new SynchronizedCounter();
		for (int i = 0; i < numThreads; i++) {
			executor.submit(new FullMeasureTask(sortedTargetList, sortedStorageList, measurer, threshold, counter, logger));
		}
		executor.shutdown();
		try {
			while (!executor.awaitTermination(100, TimeUnit.MILLISECONDS)) {
				logger.progressMeasure(counter.currentValue(), targetEntryList.size());
			}
		} catch (InterruptedException e) {
			executor.shutdownNow();
			throw e;
		}
		logger.progressMeasure(1, 1);

		// Sort
		simGroupList = new ArrayList<SimilarGroup>();
		for (MeasureEntry mEntry : targetEntryList) {
			if (mEntry.simList != null)
				simGroupList.add(new SimilarGroup(mEntry.fileEntry, mEntry.simList));
		}
		executor = newWorkerPool(numThreads);
		counter = new SynchronizedCounter();
		for (int i = 0; i < numThreads; i++) {
			executor.submit(new SortSimilarListTask(simGroupList, counter));
		}
		executor.shutdown();
		try {
			executor.awaitTermination(Long.MAX_VALUE, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			executor.shutdownNow();
			throw e;
		}
		Collections.sort(simGroupList, SimilarGroup.FIRST_DISTANCE_COMPARATOR);

		// Dispose
		measurerDisposed = true;
		measurer.dispose();
		for (MeasureEntry entry : targetEntryList) {
			entry.data = null;
		}
		if (targetEntryList != storageEntryList) {
			for (MeasureEntry entry : storageEntryList) {
				entry.data = null;
			}
		}

		t1 = System.nanoTime();
		logger.log(String.format(messages.getString("WholeTask.FINISHED_COMPARING"), (double)((t1 - t0) / 1000000) / 1000.0));

// For precious test
//		outputSimilarPairs(simGroupList);

		return simGroupList;
	}

	/**
	 * 検出対象にも含まれるファイルを、探索先のリストから取り除く。
	 * 探索先のフォルダーの下に検出対象のフォルダーがあるとき、検出対象のファイルどうしが互いに見つかるのを防ぐためのもの。
	 * 比較にはFile.equalsを使うので、Windowsでは大文字と小文字の違いは同じパスとして扱われる。
	 */
	private static void removeTargetFilesFromStorage(List<MeasureEntry> targetEntryList, List<MeasureEntry> storageEntryList) {
		Set<File> targetFiles = new HashSet<File>(targetEntryList.size() * 2);
		for (MeasureEntry entry : targetEntryList) {
			targetFiles.add(new File(entry.fileEntry.getPath()).getAbsoluteFile());
		}
		for (Iterator<MeasureEntry> it = storageEntryList.iterator(); it.hasNext(); ) {
			if (targetFiles.contains(new File(it.next().fileEntry.getPath()).getAbsoluteFile())) it.remove();
		}
	}

	public List<SimilarGroup> getResult() {
		return simGroupList;
	}

// For precious test
/*
	private static class SimilarPair {
		final FileEntry e1, e2;
		final int d;
		private SimilarPair(FileEntry e1, FileEntry e2, int d) {
			this.e1 = e1; this.e2 = e2; this.d = d;
		}
	}

	private void outputSimilarPairs(List<SimilarGroup> simGroups) {
		int numPairs = 0;
		for (SimilarGroup g : simGroups) {
			numPairs += g.getSimilarList().size();
		}
		numPairs /= 2;
		List<SimilarPair> pairs = new ArrayList<SimilarPair>(numPairs);
		for (SimilarGroup g : simGroups) {
			FileEntry e1 = g.getFileEntry();
			for (SimilarEntry sim : g.getSimilarList()) {
				FileEntry e2 = sim.getFileEntry();
				int d = sim.getDistance();
				if (e1.getPath().compareTo(e2.getPath()) < 0) {
					pairs.add(new SimilarPair(e1, e2, d));
				}
			}
		}
		Collections.sort(pairs, new Comparator<SimilarPair>() {
			@Override
			public int compare(SimilarPair o1, SimilarPair o2) {
				return Integer.signum(o1.d - o2.d);
			}
		});
		PrintWriter pw = null;
		try {
			pw = new PrintWriter("tmp/result.txt");
			for (SimilarPair pair : pairs) {
				pw.printf("%-13s, %-13s, % 3d%n", pair.e1.getName(), pair.e2.getName(), pair.d);
			}
		} catch (IOException e) {
			e.printStackTrace();
		} finally {
			if (pw != null) pw.close();
		}
	}
	*/
}
