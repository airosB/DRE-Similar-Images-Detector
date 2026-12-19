package jp.thisnor.dre.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class FullMeasureTask implements Runnable {
	private final Measurer measurer;
	/* measurerがPackableMeasurerでないときはnullになる */
	private final PackableMeasurer packableMeasurer;
	private final SortedEntryList targetList, storageList;
	private final int threshold;
	private final SynchronizedCounter counter;
	private final ProgressListener logger;

	FullMeasureTask(
			SortedEntryList targetList,
			SortedEntryList storageList,
			Measurer measurer,
			int threshold,
			SynchronizedCounter counter,
			ProgressListener logger) {
		this.measurer = measurer;
		this.packableMeasurer = targetList.packed != null ? (PackableMeasurer)measurer : null;
		this.targetList = targetList;
		this.storageList = storageList;
		this.threshold = threshold;
		this.counter = counter;
		this.logger = logger;
	}

	public void run() {
		if (targetList == storageList) {
			runWithUniList();
		} else {
			runWithSeparatedList();
		}
	}

	/**
	 * 比べる元のindex1番目と、比べる先のindex2番目を比べる。
	 * PackableMeasurerなら、まとめたデータを番号で比べる。
	 */
	private int measure(int index1, int index2) {
		if (packableMeasurer != null) {
			return packableMeasurer.measurePacked(storageList.packed, index2, targetList.packed, index1, threshold);
		}
		return measurer.measure(storageList.entries.get(index2).data, targetList.entries.get(index1).data, threshold);
	}

	private void runWithUniList() {
		List<MeasureEntry> entries = targetList.entries;
		int[] firstDistance = targetList.firstDistance, pathId = targetList.pathId, folderId = targetList.folderId;
		int size = firstDistance.length;
		int index;
		while ((index = counter.countup()) < size) {
			MeasureEntry tarEntry = entries.get(index);
			List<SimilarEntry> simList = null;
			for (int index2 = index + 1;
					index2 < size && firstDistance[index2] <= firstDistance[index] + threshold;
					index2++) {
				if (pathId[index2] == pathId[index]) continue;
				if (folderId != null && folderId[index2] == folderId[index]) continue;
				try {
					int realDistance = measure(index, index2);
					if (realDistance <= threshold) {
						MeasureEntry stEntry = entries.get(index2);
						if (simList == null) simList = Collections.synchronizedList(new ArrayList<SimilarEntry>(2));
						simList.add(new SimilarEntry(stEntry.fileEntry, realDistance));
						synchronized (stEntry) {
							if (stEntry.simList == null)
								stEntry.simList = Collections.synchronizedList(new ArrayList<SimilarEntry>(2));
							stEntry.simList.add(new SimilarEntry(tarEntry.fileEntry, realDistance));
						}
					}
				} catch (Exception e) {
					e.printStackTrace();
					logger.log(String.format(
							"%s, %s: %s",
							tarEntry.fileEntry.getPath(), entries.get(index2).fileEntry.getPath(),
							ExceptionDescriber.describe(e)));
				}
			}
			if (simList != null) {
				synchronized (tarEntry) {
					if (tarEntry.simList != null) {
						tarEntry.simList.addAll(simList);
					} else {
						tarEntry.simList = simList;
					}
				}
			}
			if (Thread.interrupted()) return;
		}
	}

	private void runWithSeparatedList() {
		int[] tarFirstDistance = targetList.firstDistance, tarPathId = targetList.pathId;
		int[] stFirstDistance = storageList.firstDistance, stPathId = storageList.pathId;
		int[] tarFolderId = targetList.folderId, stFolderId = storageList.folderId;
		int stSize = stFirstDistance.length;
		int indexInStorageList0 = findIndex(stFirstDistance, tarFirstDistance[0]);
		int index;
		while ((index = counter.countup()) < tarFirstDistance.length) {
			int tarDistance = tarFirstDistance[index];
			/* findIndexは末尾の次を返すことがあるので、そのときも1つ戻す */
			while (indexInStorageList0 > 0 &&
					(indexInStorageList0 >= stSize || stFirstDistance[indexInStorageList0] > tarDistance - threshold)) {
				indexInStorageList0--;
			}
			while (indexInStorageList0 < stSize &&
					stFirstDistance[indexInStorageList0] < tarDistance - threshold) {
				indexInStorageList0++;
			}
			List<SimilarEntry> simList = null;
			for (int indexInStorageList = indexInStorageList0;
					indexInStorageList < stSize && stFirstDistance[indexInStorageList] <= tarDistance + threshold;
					indexInStorageList++) {
				if (stPathId[indexInStorageList] == tarPathId[index]) continue;
				if (tarFolderId != null && stFolderId[indexInStorageList] == tarFolderId[index]) continue;
				int realDistance = measure(index, indexInStorageList);
				if (realDistance <= threshold) {
					if (simList == null) simList = Collections.synchronizedList(new ArrayList<SimilarEntry>(2));
					simList.add(new SimilarEntry(storageList.entries.get(indexInStorageList).fileEntry, realDistance));
				}
			}
			if (simList != null) {
				targetList.entries.get(index).simList = simList;
			}
			if (Thread.interrupted()) return;
		}
	}

	private static int findIndex(int[] firstDistance, int targetFirstSim) {
		int lo = 0, hi = firstDistance.length;
		while (lo < hi) {
			int m = (hi - lo) / 2 + lo;
			int fsim = firstDistance[m];
			if (fsim > targetFirstSim) {
				hi = m;
			} else if (fsim < targetFirstSim) {
				lo = m + 1;
			} else {
				break;
			}
		}
		while (lo > 0 && firstDistance[lo - 1] >= targetFirstSim)
			--lo;
		return lo;
	}
}
