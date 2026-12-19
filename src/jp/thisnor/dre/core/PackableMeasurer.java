package jp.thisnor.dre.core;

/**
 * 比較の前に、全部の画像のデータを1つにまとめ直せる比較パッケージが実装する。
 * convertで作ったデータは1枚ずつ別のオブジェクトなので、メモリ上で散らばっている。
 * 比べる順に詰め直しておくと、順番に読むだけで済み、比較が大きく速くなる。
 * 実装しない比較パッケージは、これまでどおりmeasureで比べる。
 */
public interface PackableMeasurer extends Measurer {
	/**
	 * convertで作ったデータを、配列の順番のまま1つにまとめる。
	 * 戻り値はmeasurePackedにそのまま渡される。
	 */
	Object pack(Object[] dataArray);

	/**
	 * packでまとめたもの同士で、packed1のindex1番目とpacked2のindex2番目を比べる。
	 * しきい値以下になる組には、measureと同じ値を返す。
	 * しきい値を超える組には、しきい値より大きい値を返せばよく、measureと同じ値である必要はない。
	 */
	int measurePacked(Object packed1, int index1, Object packed2, int index2, int threshold);
}
