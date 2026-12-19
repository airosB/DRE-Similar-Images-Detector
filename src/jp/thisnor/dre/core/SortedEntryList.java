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
	/* 同じフォルダーのファイルには同じ番号を振る。同じフォルダーを除外しないときはnullになる */
	final int[] folderId;
	/* PackableMeasurerでまとめたデータ。PackableMeasurerでないときはnullになる */
	final Object packed;

	/**
	 * pathIdMapは、比べる元と比べる先の両方で共有する。同じパスに同じ番号を振るため。
	 * folderIdMapも同じ理由で共有する。nullのときは、フォルダーの番号を作らない。
	 */
	SortedEntryList(List<MeasureEntry> entries, Measurer measurer, Map<String, Integer> pathIdMap, Map<String, Integer> folderIdMap) {
		int size = entries.size();
		this.entries = entries;
		this.firstDistance = new int[size];
		this.pathId = new int[size];
		this.folderId = folderIdMap != null ? new int[size] : null;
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
			if (folderId != null) {
				// zipの中のファイルも、パスの最後の区切りより前をフォルダーとして扱う
				int sepPos = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
				String folder = sepPos >= 0 ? path.substring(0, sepPos) : "";
				Integer fid = folderIdMap.get(folder);
				if (fid == null) {
					fid = folderIdMap.size();
					folderIdMap.put(folder, fid);
				}
				folderId[i] = fid;
			}
			dataArray[i] = entry.data;
		}
		this.packed = measurer instanceof PackableMeasurer ? ((PackableMeasurer)measurer).pack(dataArray) : null;
	}
}
