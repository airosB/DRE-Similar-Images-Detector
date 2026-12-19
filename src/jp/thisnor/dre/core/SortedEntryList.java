package jp.thisnor.dre.core;

import java.util.List;
import java.util.Map;

/**
 * firstDistanceの順に並べ替えた一覧と、比較のループで1組ごとに読む値を、同じ順番の配列に移したもの。
 * MeasureEntryを1件ずつたどるとメモリのあちこちを読むことになるので、ループでは配列のほうを読む。
 */
class SortedEntryList {
	final List<MeasureEntry> entries;
	final int[] firstDistance;
	/* 同じパスには同じ番号を振る。比較のたびにパスの文字列を比べないようにするため */
	final int[] pathId;
	/* PackableMeasurerでまとめたデータ。PackableMeasurerでないときはnullになる */
	final Object packed;

	/**
	 * pathIdMapは、比べる元と比べる先の両方で共有する。同じパスに同じ番号を振るため。
	 */
	SortedEntryList(List<MeasureEntry> entries, Measurer measurer, Map<String, Integer> pathIdMap) {
		int size = entries.size();
		this.entries = entries;
		this.firstDistance = new int[size];
		this.pathId = new int[size];
		Object[] dataArray = new Object[size];
		for (int i = 0; i < size; i++) {
			MeasureEntry entry = entries.get(i);
			firstDistance[i] = entry.firstDistance;
			String path = entry.fileEntry.getPath();
			Integer id = pathIdMap.get(path);
			if (id == null) {
				id = pathIdMap.size();
				pathIdMap.put(path, id);
			}
			pathId[i] = id;
			dataArray[i] = entry.data;
		}
		this.packed = measurer instanceof PackableMeasurer ? ((PackableMeasurer)measurer).pack(dataArray) : null;
	}
}
