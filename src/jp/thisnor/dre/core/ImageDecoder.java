package jp.thisnor.dre.core;

import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import com.twelvemonkeys.imageio.color.ColorProfiles;

import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.ImageLoader;
import org.eclipse.swt.graphics.PaletteData;

/**
 * 比較パッケージが画像を読むときに、ImageIO.read(InputStream)の代わりに使う。
 *
 * JDKのJPEGリーダーは、プログレッシブJPEGをスキャンごとに画像全体へ書き出しながら読むため、
 * ベースラインのJPEGに比べて数倍から10倍ほど遅い。SWTのJPEGデコーダーは最後に1回だけ画像にするので速い。
 * どちらもIJGのlibjpegを元にしており、下の条件に当てはまるJPEGでは、ImageIOとバイト単位で同じ画像になる
 * ことを確かめてある。条件に当てはまらない画像と、SWTで読めなかった画像は、ImageIOで読む。
 *
 * - プログレッシブ（SOF2）で、精度が8bit
 * - 色の成分が3つで、成分のIDが1、2、3（YCbCr）
 * - 輝度のサンプリングが1x1、2x1、2x2のいずれかで、色差は1x1
 * - Adobeのマーカー（APP14）が無い
 * - ICCプロファイル（APP2）が無いか、TwelveMonkeysがsRGBとみなすプロファイルか、
 *   SWTでも同じ画像になることを確かめたsRGBのプロファイル（isKnownSRGBProfile）である
 *
 * それ以外のICCプロファイルがあると、TwelveMonkeysのJPEGプラグインが色を変換するため、SWTでは同じ画像にならない。
 */
public final class ImageDecoder {
	private ImageDecoder() {}

	// SWTのクラスが見つからない環境では、以後はImageIOだけを使う
	private static volatile boolean swtAvailable = true;

	private static final String ICC_SIGNATURE = "ICC_PROFILE";

	// 説明文が「sRGB IEC61966-2.1」の、古くからあるsRGBのプロファイル（ICC v2、3144バイト）。
	// このプロファイル付きのプログレッシブJPEG 12枚と、ベースラインのJPEG 1枚で、SWTで読んだ画像が
	// ImageIOとバイト単位で一致することを確かめた。TwelveMonkeysの中でどう扱われて一致するのかは調べ切れていない
	private static final int KNOWN_SRGB_PROFILE_LENGTH = 3144;
	private static final String KNOWN_SRGB_PROFILE_SHA256 = "2b3aa1645779a9e634744faf9b01e9102b0c9b88fd6deced7934df86b949af7e";

	/**
	 * ImageIO.read(InputStream)と同じく、読めない形式のときはnullを返し、読み込みに失敗したときはIOExceptionを投げる。
	 * inは閉じないので、呼び出し側で閉じる。
	 */
	public static BufferedImage read(InputStream in) throws IOException {
		PushbackInputStream pin = new PushbackInputStream(in, 3);
		byte[] head = new byte[3];
		int n = readFully(pin, head);
		if (n > 0) pin.unread(head, 0, n);
		if (n < 3 || (head[0] & 0xff) != 0xff || (head[1] & 0xff) != 0xd8 || (head[2] & 0xff) != 0xff) {
			// JPEG以外は、今までどおりImageIOで読む
			long t = LoadProfiler.now();
			BufferedImage image = ImageIO.read(pin);
			LoadProfiler.lap("decode.imageio", t);
			return image;
		}

		byte[] bytes = readAll(pin);
		if (swtAvailable && canDecodeBySWT(bytes)) {
			long t = LoadProfiler.now();
			BufferedImage image = decodeBySWT(bytes);
			if (image != null) {
				LoadProfiler.lap("decode.swt", t);
				return image;
			}
			LoadProfiler.lap("decode.swt-failed", t);
		}
		long t = LoadProfiler.now();
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
		LoadProfiler.lap("decode.imageio", t);
		return image;
	}

	/**
	 * JPEGのヘッダーを最初のスキャン（SOS）の手前まで読み、SWTで読んでよい条件に当てはまるかを返す。
	 */
	static boolean canDecodeBySWT(byte[] b) {
		boolean progressive = false;
		// ICCプロファイルは複数のAPP2に分けて入っていることがあるので、断片の位置を集めておく
		List<int[]> iccChunks = null;
		int i = 2;
		while (i + 3 < b.length) {
			if ((b[i] & 0xff) != 0xff) return false;
			int marker = b[i + 1] & 0xff;
			if (marker == 0xff) {
				// マーカーの前の埋め草
				i++;
				continue;
			}
			if (marker == 0xd8 || marker == 0x01 || (marker >= 0xd0 && marker <= 0xd7)) {
				i += 2;
				continue;
			}
			if (marker == 0xd9) return false;
			int len = ((b[i + 2] & 0xff) << 8) | (b[i + 3] & 0xff);
			if (len < 2 || i + 2 + len > b.length) return false;
			int body = i + 4;
			if (marker == 0xe2 && startsWith(b, body, len - 2, ICC_SIGNATURE)) {
				// 識別子とNUL、断片の番号、断片の数に続いて、プロファイルの本体が入っている
				if (len - 2 < ICC_SIGNATURE.length() + 3) return false;
				if (iccChunks == null) iccChunks = new ArrayList<int[]>();
				int p = body + ICC_SIGNATURE.length() + 1;
				iccChunks.add(new int[] { b[p] & 0xff, b[p + 1] & 0xff, p + 2, i + 2 + len - (p + 2) });
			}
			if (marker == 0xee && startsWith(b, body, len - 2, "Adobe")) return false;
			if (marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) {
				// SOFは1つだけのはずなので、2つ目が来たら扱わない
				if (progressive) return false;
				if (marker != 0xc2) return false;
				if (len < 8 + 3 * 3) return false;
				int precision = b[body] & 0xff;
				int numComponents = b[body + 5] & 0xff;
				if (precision != 8 || numComponents != 3) return false;
				for (int c = 0; c < 3; c++) {
					int id = b[body + 6 + 3 * c] & 0xff;
					int sampling = b[body + 7 + 3 * c] & 0xff;
					if (id != c + 1) return false;
					if (c == 0 ? (sampling != 0x11 && sampling != 0x21 && sampling != 0x22) : sampling != 0x11) return false;
				}
				progressive = true;
			}
			if (marker == 0xda) return progressive && (iccChunks == null || isSRGBProfile(b, iccChunks));
			i += 2 + len;
		}
		return false;
	}

	/**
	 * 集めた断片からICCプロファイルを組み立て、SWTで読んでもImageIOと同じ画像になるsRGBのプロファイルかを返す。
	 * TwelveMonkeysのJPEGプラグインは、sRGBとみなしたプロファイルでは色を変換せずJDKのリーダーに任せるので、
	 * そのときはSWTで読んでも同じ画像になる。そのほかに、一致を確かめたプロファイルも通す。
	 * 断片の番号が欠けていたり重なっていたりするときは扱わない。
	 */
	/**
	 * JPEGにICCプロファイルが無いか、あってもcanDecodeBySWTと同じ基準でsRGBとして扱えるかを返す。
	 * このようなJPEGでは、ImageIOで読んだ画像の色はJPEGに保存されている値から変換されていない。
	 * ヘッダーが読めないときはfalseを返す。
	 */
	public static boolean isUntaggedOrSRGB(byte[] b) {
		List<int[]> iccChunks = null;
		int i = 2;
		while (i + 3 < b.length) {
			if ((b[i] & 0xff) != 0xff) return false;
			int marker = b[i + 1] & 0xff;
			if (marker == 0xff) {
				i++;
				continue;
			}
			if (marker == 0xd8 || marker == 0x01 || (marker >= 0xd0 && marker <= 0xd7)) {
				i += 2;
				continue;
			}
			if (marker == 0xd9) return false;
			int len = ((b[i + 2] & 0xff) << 8) | (b[i + 3] & 0xff);
			if (len < 2 || i + 2 + len > b.length) return false;
			int body = i + 4;
			if (marker == 0xe2 && startsWith(b, body, len - 2, ICC_SIGNATURE)) {
				if (len - 2 < ICC_SIGNATURE.length() + 3) return false;
				if (iccChunks == null) iccChunks = new ArrayList<int[]>();
				int p = body + ICC_SIGNATURE.length() + 1;
				iccChunks.add(new int[] { b[p] & 0xff, b[p + 1] & 0xff, p + 2, i + 2 + len - (p + 2) });
			}
			if (marker == 0xda) return iccChunks == null || isSRGBProfile(b, iccChunks);
			i += 2 + len;
		}
		return false;
	}

	private static boolean isSRGBProfile(byte[] b, List<int[]> chunks) {
		int count = chunks.get(0)[1];
		if (count != chunks.size()) return false;
		int[][] ordered = new int[count][];
		for (int[] chunk : chunks) {
			int seq = chunk[0];
			if (chunk[1] != count || seq < 1 || seq > count || ordered[seq - 1] != null) return false;
			ordered[seq - 1] = chunk;
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (int[] chunk : ordered) {
			out.write(b, chunk[2], chunk[3]);
		}
		byte[] profile = out.toByteArray();
		if (isKnownSRGBProfile(profile)) return true;
		try {
			return ColorProfiles.isCS_sRGB(ICC_Profile.getInstance(profile));
		} catch (IllegalArgumentException e) {
			// 壊れたプロファイル
			return false;
		}
	}

	/**
	 * TwelveMonkeysはsRGBとみなさないが、SWTで読んでもImageIOと同じ画像になることを確かめたプロファイルかを返す。
	 * 名前が同じでも中身の違うプロファイルがありうるので、バイト列のSHA-256がそろっているものだけを通す。
	 */
	private static boolean isKnownSRGBProfile(byte[] profile) {
		if (profile.length != KNOWN_SRGB_PROFILE_LENGTH) return false;
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(profile);
			StringBuilder sb = new StringBuilder(digest.length * 2);
			for (byte d : digest) {
				sb.append(Character.forDigit((d >> 4) & 0xf, 16)).append(Character.forDigit(d & 0xf, 16));
			}
			return KNOWN_SRGB_PROFILE_SHA256.equals(sb.toString());
		} catch (NoSuchAlgorithmException e) {
			return false;
		}
	}

	/**
	 * SWTで読み、ImageIOが返すのと同じTYPE_3BYTE_BGRの画像にする。
	 * SWTが返す24bitの画素は、B、G、Rの順にバイトが並んでいるので、行ごとにコピーするだけで済む。
	 * 想定と違う形で返ってきたときと、SWTが読めなかったときはnullを返す。
	 */
	private static BufferedImage decodeBySWT(byte[] bytes) {
		ImageData data;
		try {
			ImageData[] images = new ImageLoader().load(new ByteArrayInputStream(bytes));
			if (images == null || images.length == 0) return null;
			data = images[0];
		} catch (LinkageError e) {
			swtAvailable = false;
			return null;
		} catch (RuntimeException e) {
			// 壊れたファイルなどでSWTExceptionが出たときは、ImageIOに任せる
			return null;
		}
		PaletteData palette = data.palette;
		if (data.depth != 24 || !palette.isDirect
				|| palette.redMask != 0xff || palette.greenMask != 0xff00 || palette.blueMask != 0xff0000) {
			return null;
		}
		int width = data.width, height = data.height, rowBytes = width * 3;
		if (width <= 0 || height <= 0 || data.bytesPerLine < rowBytes) return null;
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
		byte[] dst = ((DataBufferByte)image.getRaster().getDataBuffer()).getData();
		for (int y = 0; y < height; y++) {
			System.arraycopy(data.data, y * data.bytesPerLine, dst, y * rowBytes, rowBytes);
		}
		return image;
	}

	private static boolean startsWith(byte[] b, int offset, int length, String prefix) {
		if (length < prefix.length()) return false;
		for (int i = 0; i < prefix.length(); i++) {
			if (b[offset + i] != prefix.charAt(i)) return false;
		}
		return true;
	}

	private static int readFully(InputStream in, byte[] buf) throws IOException {
		int n = 0;
		while (n < buf.length) {
			int r = in.read(buf, n, buf.length - n);
			if (r < 0) break;
			n += r;
		}
		return n;
	}

	private static byte[] readAll(InputStream in) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
		byte[] buf = new byte[1 << 16];
		int r;
		while ((r = in.read(buf)) >= 0) {
			out.write(buf, 0, r);
		}
		return out.toByteArray();
	}
}
