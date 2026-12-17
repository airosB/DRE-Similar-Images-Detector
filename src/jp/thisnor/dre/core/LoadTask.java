package jp.thisnor.dre.core;

import java.util.List;

public class LoadTask implements Runnable {
	private final Measurer measurer;
	private final List<MeasureEntry> entryList;
	private final SynchronizedCounter counter;
	private final ProgressListener logger;

	public LoadTask(List<MeasureEntry> entryList, Measurer measurer, SynchronizedCounter counter, ProgressListener logger) {
		this.measurer = measurer;
		this.entryList = entryList;
		this.counter = counter;
		this.logger = logger;
	}

	public void run() {
		// 計測していないときは null になる
		LoadProfiler profiler = LoadProfiler.current();
		if (profiler != null) profiler.beginThread();
		try {
			int index;
			while ((index = counter.countup()) < entryList.size()) {
				MeasureEntry entry = entryList.get(index);
				if (profiler != null) profiler.beginFile(entry.fileEntry);
				boolean succeeded = false;
				try {
					entry.data = measurer.convert(entry.fileEntry);
					succeeded = true;
				} catch (Exception e) {
					logger.log(String.format("%s: %s", entry.fileEntry.getPath(), ExceptionDescriber.describe(e)));
				} finally {
					if (profiler != null) profiler.endFile(succeeded);
				}
				if (Thread.interrupted()) return;
			}
		} finally {
			if (profiler != null) profiler.endThread();
		}
	}
}
