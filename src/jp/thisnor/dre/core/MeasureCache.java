package jp.thisnor.dre.core;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 比較パッケージが変換したデータを、ファイルのパスと更新日時ごとにSQLiteへ保存しておくキャッシュ。
 *
 * 開いたときに表の中身をすべてメモリに読み込み、検索はメモリ上で行う。
 * 以前のように1件ごとにデータベースへ接続すると、複数のスレッドの読み書きがぶつかってロックの失敗が起き、
 * 保存が抜けたり、同じファイルの行が重なったりしていたため。
 *
 * 保存は、たまった分をまとめて1つの接続で書き込む。書き込みは同時に1つのスレッドだけが行い、
 * ほかのスレッドは書き込みを待たずに処理を続ける。同じパスと更新日時の行は、書き込む前に消して重ならないようにする。
 *
 * 表の形は以前のLLSとpixeldupのものと同じ（パス、更新日時、データの3列）なので、以前のキャッシュをそのまま使える。
 * 同じパスと更新日時の行が以前から重なっているときは、最後に書かれた行を使う。
 */
public final class MeasureCache {
	// これだけたまったら書き込む
	private static final int FLUSH_SIZE = 64;

	private final File file;
	private final String table;
	// openの中で作り終えてから公開し、以後は読むだけなので、ロックは要らない
	private final Map<String, Row> rows;

	private final ConcurrentLinkedQueue<Row> pending = new ConcurrentLinkedQueue<Row>();
	private final AtomicInteger numPending = new AtomicInteger();
	private final ReentrantLock writeLock = new ReentrantLock();
	// writeLockを持っているスレッドだけが使う
	private Connection conn;

	private MeasureCache(File file, String table, Connection conn, Map<String, Row> rows) {
		this.file = file;
		this.table = table;
		this.conn = conn;
		this.rows = rows;
	}

	/**
	 * キャッシュのファイルを開いて中身を読み込む。ファイルが無ければ作る。
	 * 開けなかったときは、その旨をログに出してnullを返すので、呼び出し側はキャッシュを使わずに続ける。
	 *
	 * @param table 表の名前
	 * @param dataColumn データの列の名前
	 * @param index パスと更新日時の索引の名前。SQLiteでは索引の名前はファイルの中で重ねられないので、表ごとに変える
	 */
	public static MeasureCache open(File file, String table, String dataColumn, String index) {
		Connection conn = null;
		try {
			Class.forName("org.sqlite.JDBC");
			File dir = file.getAbsoluteFile().getParentFile();
			if (dir != null && !dir.exists()) dir.mkdirs();
			conn = DriverManager.getConnection("jdbc:sqlite:" + file.getPath());
			Statement stat = conn.createStatement();
			stat.execute("CREATE TABLE IF NOT EXISTS " + table + "(name TEXT, date INTEGER, " + dataColumn + " BLOB);");
			stat.execute("CREATE INDEX IF NOT EXISTS " + index + " ON " + table + "(name, date);");
			Map<String, Row> rows = new HashMap<String, Row>();
			ResultSet res = stat.executeQuery("SELECT name, date, " + dataColumn + " FROM " + table + " ORDER BY rowid;");
			while (res.next()) {
				String name = res.getString(1);
				long date = res.getLong(2);
				byte[] data = res.getBytes(3);
				if (name == null || data == null) continue;
				Row head = rows.get(name);
				Row row = find(head, date);
				if (row != null) {
					// 重なっている行は、後から書かれたものを使う
					row.data = data;
				} else {
					row = new Row(name, date, data);
					row.next = head;
					rows.put(name, row);
				}
			}
			res.close();
			stat.close();
			return new MeasureCache(file, table, conn, rows);
		} catch (Exception e) {
			if (conn != null) {
				try {
					conn.close();
				} catch (SQLException e2) {}
			}
			MeasureLog.logMessage("MeasureCache.FAILED_TO_OPEN", file.getPath(), ExceptionDescriber.describe(e));
			return null;
		}
	}

	/**
	 * パスと更新日時が一致するデータを返す。無ければnullを返す。
	 */
	public byte[] get(FileEntry entry) {
		Row head = rows.get(entry.getPath());
		if (head == null) return null;
		Row row = find(head, entry.getLastModified());
		return row != null ? row.data : null;
	}

	/**
	 * データを保存する順番待ちに加える。たまった分は、ほかのスレッドが書き込んでいなければこの場で書き込む。
	 */
	public void put(FileEntry entry, byte[] data) {
		pending.offer(new Row(entry.getPath(), entry.getLastModified(), data));
		if (numPending.incrementAndGet() >= FLUSH_SIZE && writeLock.tryLock()) {
			try {
				flush();
			} finally {
				writeLock.unlock();
			}
		}
	}

	/**
	 * 残っている分を書き込んで、データベースとの接続を閉じる。
	 */
	public void close() {
		writeLock.lock();
		try {
			if (conn == null) return;
			flush();
			try {
				conn.close();
			} catch (SQLException e) {}
			conn = null;
		} finally {
			writeLock.unlock();
		}
	}

	// writeLockを持った状態で呼ぶ
	private void flush() {
		if (conn == null) return;
		List<Row> batch = new ArrayList<Row>();
		Row row;
		while ((row = pending.poll()) != null) {
			numPending.decrementAndGet();
			batch.add(row);
		}
		if (batch.isEmpty()) return;
		PreparedStatement delete = null, insert = null;
		try {
			conn.setAutoCommit(false);
			delete = conn.prepareStatement("DELETE FROM " + table + " WHERE name = ? AND date = ?;");
			insert = conn.prepareStatement("INSERT INTO " + table + " VALUES(?, ?, ?);");
			for (Row r : batch) {
				delete.setString(1, r.name);
				delete.setLong(2, r.date);
				delete.executeUpdate();
				insert.setString(1, r.name);
				insert.setLong(2, r.date);
				insert.setBytes(3, r.data);
				insert.executeUpdate();
			}
			conn.commit();
		} catch (SQLException e) {
			try {
				conn.rollback();
			} catch (SQLException e2) {}
			MeasureLog.logMessage("MeasureCache.FAILED_TO_STORE", batch.size(), file.getPath(), ExceptionDescriber.describe(e));
		} finally {
			try {
				if (delete != null) delete.close();
				if (insert != null) insert.close();
				conn.setAutoCommit(true);
			} catch (SQLException e) {}
		}
	}

	private static Row find(Row head, long date) {
		for (Row row = head; row != null; row = row.next) {
			if (row.date == date) return row;
		}
		return null;
	}

	private static class Row {
		final String name;
		final long date;
		byte[] data;
		Row next;

		Row(String name, long date, byte[] data) {
			this.name = name;
			this.date = date;
			this.data = data;
		}
	}
}
