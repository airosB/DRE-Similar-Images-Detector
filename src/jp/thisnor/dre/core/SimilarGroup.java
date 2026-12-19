package jp.thisnor.dre.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class SimilarGroup {
	public static final Comparator<? super SimilarGroup> FIRST_DISTANCE_COMPARATOR = new Comparator<SimilarGroup>() {
		@Override
		public int compare(SimilarGroup o1, SimilarGroup o2) {
			int d = Integer.signum(o1.similarList.get(0).getDistance() - o2.similarList.get(0).getDistance());
			return d != 0 ? d : Integer.signum(getMinHash(o1) - getMinHash(o2));
		}

		private int getMinHash(SimilarGroup g) {
			int min = g.fileEntry.hashCode();
			for (SimilarEntry e : g.getSimilarList()) {
				if (e.getFileEntry().hashCode() < min)
					min = e.getFileEntry().hashCode();
			}
			return min;
		}
	};

	private final FileEntry fileEntry;
	private final List<SimilarEntry> similarList;

	public SimilarGroup(FileEntry fileEntry, List<SimilarEntry> similarList) {
		this.fileEntry = fileEntry;
		this.similarList = similarList;
	}

	/**
	 * 同じ2ファイルの類似が、AのグループにもBのグループにも載っているとき、先に並んでいるほうだけに残した一覧を作る。
	 * 元の一覧と各グループは変更しない。残る類似がなくなったグループは、一覧から除く。
	 * 外した類似によって、グループの先頭の距離が変わることがあるので、最後に距離の短い順に並べ直す。
	 * 元の一覧は、自動選択で「AとBは似ている」を両方のグループから引けるように、両方向のまま持っておく必要がある。
	 */
	public static List<SimilarGroup> mergeMutualPairs(List<SimilarGroup> groups) {
		// これまでに並べたグループのファイルと、そのグループに載っている類似ファイル
		Map<FileEntry, Set<FileEntry>> similarFilesOf = new HashMap<FileEntry, Set<FileEntry>>(groups.size() * 2);
		List<SimilarGroup> result = new ArrayList<SimilarGroup>(groups.size());
		for (SimilarGroup group : groups) {
			FileEntry file = group.fileEntry;
			List<SimilarEntry> kept = new ArrayList<SimilarEntry>(group.similarList.size());
			Set<FileEntry> similarFiles = new HashSet<FileEntry>(group.similarList.size() * 2);
			for (SimilarEntry sim : group.similarList) {
				similarFiles.add(sim.getFileEntry());
				Set<FileEntry> partnerSimilarFiles = similarFilesOf.get(sim.getFileEntry());
				if (partnerSimilarFiles != null && partnerSimilarFiles.contains(file)) continue;
				kept.add(sim);
			}
			similarFilesOf.put(file, similarFiles);
			if (!kept.isEmpty()) result.add(new SimilarGroup(file, kept));
		}
		Collections.sort(result, FIRST_DISTANCE_COMPARATOR);
		return result;
	}

	public FileEntry getFileEntry() {
		return fileEntry;
	}

	public List<SimilarEntry> getSimilarList() {
		return similarList;
	}
}
