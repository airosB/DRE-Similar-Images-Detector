package jp.thisnor.dre.core;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * ログに出す例外の説明文を作る。
 */
final class ExceptionDescriber {
	private ExceptionDescriber() {}

	/**
	 * 例外のクラスとメッセージに、包まれている元の例外のクラスとメッセージを続けた文字列を返す。
	 * 比較パッケージは読み込みの失敗を自前のIOExceptionで包み直すため、
	 * 外側の例外だけでは本当の理由（未対応の色空間など）がわからないことがある。
	 * 原因の連鎖が循環しているときは、一度出した例外の手前で止める。
	 */
	static String describe(Throwable e) {
		StringBuilder sb = new StringBuilder();
		Map<Throwable, Boolean> visited = new IdentityHashMap<Throwable, Boolean>();
		for (Throwable t = e; t != null && !visited.containsKey(t); t = t.getCause()) {
			if (t != e) sb.append(", caused by ");
			sb.append(String.format("%s (%s)", t.getClass(), t.getLocalizedMessage()));
			visited.put(t, Boolean.TRUE);
		}
		return sb.toString();
	}
}
