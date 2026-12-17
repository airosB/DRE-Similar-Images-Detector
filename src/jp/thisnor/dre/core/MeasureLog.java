package jp.thisnor.dre.core;

import java.util.Locale;

/**
 * 比較パッケージやcoreの部品から、実行中の類似判定のログ欄へメッセージを出す。
 *
 * Measurerのinitやconvertにはログの出し先が渡されないため、WholeTaskが実行の間だけ出し先を登録しておく。
 * 実行していないときは標準エラー出力に出す。
 */
public final class MeasureLog {
	private MeasureLog() {}

	private static volatile ProgressListener currentLogger;
	private static volatile Messages currentMessages;

	static void attach(ProgressListener logger, Locale locale) {
		currentMessages = new Messages("jp.thisnor.dre.core.lang", locale, MeasureLog.class.getClassLoader());
		currentLogger = logger;
	}

	static void detach() {
		currentLogger = null;
	}

	/**
	 * coreのメッセージのファイル（jp.thisnor.dre.core.lang）にある文言を、argsで埋めてログに出す。
	 */
	public static void logMessage(String key, Object... args) {
		Messages messages = currentMessages;
		if (messages == null) messages = new Messages("jp.thisnor.dre.core.lang", Locale.getDefault(), MeasureLog.class.getClassLoader());
		log(String.format(messages.getString(key), args));
	}

	public static void log(String line) {
		ProgressListener logger = currentLogger;
		if (logger != null) {
			logger.log(line);
		} else {
			System.err.println(line);
		}
	}
}
