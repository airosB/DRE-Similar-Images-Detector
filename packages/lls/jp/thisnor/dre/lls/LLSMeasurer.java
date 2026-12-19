package jp.thisnor.dre.lls;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Transparency;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import jp.thisnor.dre.core.FileEntry;
import jp.thisnor.dre.core.ImageDecoder;
import jp.thisnor.dre.core.LoadProfiler;
import jp.thisnor.dre.core.MeasureCache;
import jp.thisnor.dre.core.Measurer;
import jp.thisnor.dre.core.MeasurerPackage;
import jp.thisnor.dre.core.PackableMeasurer;

public class LLSMeasurer implements PackableMeasurer {
	/* キャッシュ保管場所 */
	private static final File CACHE_FILE = new File("cache/jp.thisnor.dre.lls.cache.sqlite3");
	/*
	 * JPEGをDC成分から作るようにしてから、同じ画像でも以前と値が少し変わったので、以前の表（tb_lls_cache）とは別の表に保存する。
	 * 以前の値と混ぜると、作り方の違う値どうしを比べることになるため。以前の表は消さずに残してある
	 */
	private static final String TABLE_NAME = "tb_lls_cache_v2";
	private static final String INDEX_NAME = "id_lls_cache_v2";

	/* キャッシュを使わないとき、または開けなかったときはnullになる */
	private volatile MeasureCache cache;
	private volatile int distType;
	private static final int
		DISTTYPE_MANHATTAN = 1,
		DISTTYPE_EUCLIDEAN = 2,
		DISTTYPE_CHEBYSHEV = 0;

	@Override
	public void init(MeasurerPackage mpack) {
		boolean useCache = mpack.getOptionMap().get("useCache").getValue().equals(mpack.getLocalizedMessage("OPTION_USECACHE_TRUE"));
		/* 前回の実行のキャッシュが閉じられずに残っていたら閉じる */
		if (cache != null) cache.close();
		cache = useCache ? MeasureCache.open(CACHE_FILE, TABLE_NAME, "data", INDEX_NAME) : null;

		String distTypeStr = mpack.getOptionMap().get("distType").getValue();
		distType = "Manhattan".equals(distTypeStr) ? 1 : "Chebyshev".equals(distTypeStr) ? 0 : 2;
	}

	@Override
	public Object convert(FileEntry fileEntry) throws Exception {
		/* 読み込み工程の計測。計測していないときはtが0のままで、lapは何もしない */
		long t = LoadProfiler.now();

		MeasureCache cache = this.cache;
		if (cache != null) {
			/* キャッシュが存在すれば、それを利用する */
			byte[] data = cache.get(fileEntry);
			t = LoadProfiler.lap("cache-lookup", t);
			if (data != null) return data;
		}

		/* イメージファイル読み込み */
		byte[] bytes;
		InputStream in = null;
		try {
			in = LoadProfiler.wrap(fileEntry.open(), "decode.read");
			t = LoadProfiler.lap("open", t);
			bytes = readAll(in);
		} catch (IOException e) {
			throw new IOException(String.format("Failed in reading: %s", fileEntry.getPath()), e);
		} finally {
			try {
				if (in != null) in.close();
			} catch (IOException e) {}
		}

		byte[] pixels;
		int srcWidth, srcHeight;
		long td = LoadProfiler.now();
		JpegDcReader.Result dc = readDc(bytes);
		if (dc != null) {
			/* JPEGは、ブロックごとの平均の明るさ（DC成分）だけを読んだ縦横1/8の画像を、そのまま縮める */
			LoadProfiler.lap("decode.dc", td);
			t = LoadProfiler.lap("decode", t);
			LoadProfiler.imageSize(dc.imageWidth, dc.imageHeight);
			pixels = dc.pixels;
			srcWidth = dc.width;
			srcHeight = dc.height;
		} else {
			BufferedImage srcImage;
			try {
				srcImage = ImageDecoder.read(new ByteArrayInputStream(bytes));
			} catch (IOException e) {
				throw new IOException(String.format("Failed in reading: %s", fileEntry.getPath()), e);
			} finally {
				t = LoadProfiler.lap("decode", t);
			}
			if (srcImage == null) {
				throw new IOException(String.format("Failed in reading: %s", fileEntry.getPath()));
			}

			srcWidth = srcImage.getWidth();
			srcHeight = srcImage.getHeight();
			LoadProfiler.imageSize(srcWidth, srcHeight);

			/* グレースケール化 */
			BufferedImage dstImage = new BufferedImage(srcWidth, srcHeight, BufferedImage.TYPE_BYTE_GRAY);
			Graphics2D g2 = dstImage.createGraphics();
			if (srcImage.getColorModel().getTransparency() != Transparency.OPAQUE) {
				System.out.println(fileEntry.getName());
				g2.setColor(Color.WHITE);
				g2.fillRect(0, 0, srcWidth, srcHeight);
			}
			g2.drawImage(srcImage, 0, 0, null);
			g2.dispose();

			pixels = new byte[srcWidth * srcHeight];
			dstImage.getRaster().getDataElements(0, 0, srcWidth, srcHeight, pixels);
			t = LoadProfiler.lap("grayscale", t);
		}

		/* スケーリング */
		/* 幅圧縮 */
		final int wssp = 8, wdsp = srcWidth;
		for (int y = 0; y < srcHeight; y++) {
			int sx = 0, nssdx = wssp, sval = pixels[y * srcWidth] & 0xff;
			int dx = 0, ndsdx = wdsp, dval = 0;
			for (int sdx = 0; sdx < srcWidth * 8; ) {
				if (sdx == nssdx) {
					++sx;
					nssdx += wssp;
					sval = pixels[y * srcWidth + sx] & 0xff;
				}
				dval += sval;
				++sdx;
				if (sdx == ndsdx) {
					pixels[y * srcWidth + dx] = (byte)(dval / wdsp);
					++dx;
					ndsdx += wdsp;
					dval = 0;
				}
			}
		}

		/* 高さ圧縮 */
		final int hssp = 8, hdsp = srcHeight;
		for (int x = 0; x < 8; x++) {
			int sy = 0, nssdy = hssp, sval = pixels[x] & 0xff;
			int dy = 0, ndsdy = hdsp, dval = 0;
			for (int sdy = 0; sdy < srcHeight * 8; ) {
				if (sdy == nssdy) {
					++sy;
					nssdy += hssp;
					sval = pixels[sy * srcWidth + x] & 0xff;
				}
				dval += sval;
				++sdy;
				if (sdy == ndsdy) {
					pixels[dy * 8 + x] = (byte)(dval / hdsp);
					++dy;
					ndsdy += hdsp;
					dval = 0;
				}
			}
		}

		/* 分散正規化 */
		int sum = 0, sum2 = 0;
		for (int i = 0; i < 64; i++) {
			int srcPixel = pixels[i] & 0xff;
			sum += srcPixel;
			sum2 += srcPixel * srcPixel;
		}
		int mean = sum / 64;
		int var = (int)Math.sqrt(sum2 / 64 - sum * sum / 4096);
		if (var == 0) var = 1;
		for (int i = 0; i < 64; i++) {
			int dstPixel = ((pixels[i] & 0xff) - mean) * 64 / var;
			if (dstPixel > 127) dstPixel = 127;
			if (dstPixel < -127) dstPixel = -127;
			pixels[i] = (byte)dstPixel;
		}

		/* データオブジェクトを生成 */
		byte[] data = Arrays.copyOf(pixels, 64);
		t = LoadProfiler.lap("reduce", t);

		if (cache != null) {
			/* キャッシュに保存する */
			cache.put(fileEntry, data);
			LoadProfiler.lap("cache-store", t);
		}

		return data;
	}

	@Override
	public int measure(Object o1, Object o2, int threshold) {
		byte[] data1 = (byte[])o1;
		byte[] data2 = (byte[])o2;
		int sum = 0;
		switch (distType) {
		case DISTTYPE_EUCLIDEAN:
			int th = (threshold + 1) * (threshold + 1);
			for (int i = 0; i < 64; i++) {
				int d = (int)data1[i] - (int)data2[i];
				sum += d * d;
				if (sum >= th) break;
			}
			return (int)Math.sqrt(sum);
		case DISTTYPE_MANHATTAN:
			for (int i = 0; i < 64; i++) {
				sum += Math.abs(data1[i] - data2[i]);
				if (sum > threshold) break;
			}
			return sum;
		case DISTTYPE_CHEBYSHEV:
			int max = 0;
			for (int i = 0; i < 64; i++) {
				int d = Math.abs(data1[i] - data2[i]);
				if (d > max) max = d;
				if (max > threshold) break;
			}
			return max;
		default:
			throw new IllegalStateException();
		}
	}

	/*
	 * packでまとめたデータ。pixelsは1枚64個ずつ、blocksは8×8を2×2ずつ合計した4×4の値を1枚16個ずつ並べる。
	 * blocksどうしの差から本当の距離の下限が整数のまま正確に出るので、遠い組はpixelsを読まずに落とせる。
	 * 1つのブロックの4画素の差をd1～d4とすると、ブロックの合計の差はd1+d2+d3+d4になり、次が成り立つ。
	 * ユークリッド距離は (d1+d2+d3+d4)^2 <= 4(d1^2+d2^2+d3^2+d4^2) から、ブロックの差の2乗の和が距離の2乗の4倍以下になる。
	 * マンハッタン距離は |d1+d2+d3+d4| <= |d1|+|d2|+|d3|+|d4| から、ブロックの差の絶対値の和が距離以下になる。
	 * チェビシェフ距離は |d1+d2+d3+d4| <= 4max|di| から、ブロックの差の絶対値の最大が距離の4倍以下になる。
	 */
	private static final class Packed {
		final byte[] pixels;
		final short[] blocks;

		Packed(byte[] pixels, short[] blocks) {
			this.pixels = pixels;
			this.blocks = blocks;
		}
	}

	/*
	 * ユークリッド距離の最大値は sqrt(64 * 254^2) = 2032 になる。
	 * しきい値がこれ以上のときは、どの組もしきい値以下なので、途中で打ち切らずに全部足す。
	 * 打ち切りの値を2乗するときに、intの範囲を超えないようにするためでもある。
	 */
	private static final int EUCLIDEAN_MAX = 2032;

	@Override
	public Object pack(Object[] dataArray) {
		int size = dataArray.length;
		byte[] pixels = new byte[size * 64];
		short[] blocks = new short[size * 16];
		for (int n = 0; n < size; n++) {
			byte[] data = (byte[])dataArray[n];
			System.arraycopy(data, 0, pixels, n * 64, 64);
			for (int y = 0; y < 8; y++) {
				for (int x = 0; x < 8; x++) {
					blocks[n * 16 + (y >> 1) * 4 + (x >> 1)] += data[y * 8 + x];
				}
			}
		}
		return new Packed(pixels, blocks);
	}

	@Override
	public int measurePacked(Object packed1, int index1, Object packed2, int index2, int threshold) {
		Packed p1 = (Packed)packed1, p2 = (Packed)packed2;
		byte[] a = p1.pixels, b = p2.pixels;
		short[] ba = p1.blocks, bb = p2.blocks;
		int ia = index1 * 64, ib = index2 * 64;
		int ja = index1 * 16, jb = index2 * 16;
		switch (distType) {
		case DISTTYPE_EUCLIDEAN: {
			if (threshold >= EUCLIDEAN_MAX) return euclidean(a, ia, b, ib, Integer.MAX_VALUE);
			int th = (threshold + 1) * (threshold + 1);
			/* ブロックの差の2乗の和が4thに届いたら、距離の2乗はth以上になり、距離はしきい値を超える */
			int th4 = th * 4, bsum = 0;
			for (int k = 0; k < 16; k += 4) {
				int e0 = ba[ja + k] - bb[jb + k], e1 = ba[ja + k + 1] - bb[jb + k + 1];
				int e2 = ba[ja + k + 2] - bb[jb + k + 2], e3 = ba[ja + k + 3] - bb[jb + k + 3];
				bsum += e0 * e0 + e1 * e1 + e2 * e2 + e3 * e3;
				if (bsum >= th4) return Integer.MAX_VALUE;
			}
			return euclidean(a, ia, b, ib, th);
		}
		case DISTTYPE_MANHATTAN: {
			int bsum = 0;
			for (int k = 0; k < 16; k++) {
				bsum += Math.abs(ba[ja + k] - bb[jb + k]);
			}
			if (bsum > threshold) return Integer.MAX_VALUE;
			int sum = 0;
			for (int k = 0; k < 64; k += 8) {
				sum += Math.abs(a[ia + k] - b[ib + k]) + Math.abs(a[ia + k + 1] - b[ib + k + 1])
						+ Math.abs(a[ia + k + 2] - b[ib + k + 2]) + Math.abs(a[ia + k + 3] - b[ib + k + 3])
						+ Math.abs(a[ia + k + 4] - b[ib + k + 4]) + Math.abs(a[ia + k + 5] - b[ib + k + 5])
						+ Math.abs(a[ia + k + 6] - b[ib + k + 6]) + Math.abs(a[ia + k + 7] - b[ib + k + 7]);
				if (sum > threshold) return Integer.MAX_VALUE;
			}
			return sum;
		}
		case DISTTYPE_CHEBYSHEV: {
			long limit = 4L * threshold;
			for (int k = 0; k < 16; k++) {
				if (Math.abs(ba[ja + k] - bb[jb + k]) > limit) return Integer.MAX_VALUE;
			}
			int max = 0;
			for (int k = 0; k < 64; k += 8) {
				for (int m = k; m < k + 8; m++) {
					int d = Math.abs(a[ia + m] - b[ib + m]);
					if (d > max) max = d;
				}
				if (max > threshold) return Integer.MAX_VALUE;
			}
			return max;
		}
		default:
			throw new IllegalStateException();
		}
	}

	/*
	 * 2乗の和がthに届いたところで打ち切る。届かなければ、measureと同じく2乗の和の平方根を切り捨てた値を返す。
	 * 8画素ずつ足してから比べるのは、ループを短くして速くするため。届いたかどうかの判定は変わらない
	 */
	private static int euclidean(byte[] a, int ia, byte[] b, int ib, int th) {
		int sum = 0;
		for (int k = 0; k < 64; k += 8) {
			int d0 = a[ia + k] - b[ib + k], d1 = a[ia + k + 1] - b[ib + k + 1];
			int d2 = a[ia + k + 2] - b[ib + k + 2], d3 = a[ia + k + 3] - b[ib + k + 3];
			int d4 = a[ia + k + 4] - b[ib + k + 4], d5 = a[ia + k + 5] - b[ib + k + 5];
			int d6 = a[ia + k + 6] - b[ib + k + 6], d7 = a[ia + k + 7] - b[ib + k + 7];
			sum += d0 * d0 + d1 * d1 + d2 * d2 + d3 * d3 + d4 * d4 + d5 * d5 + d6 * d6 + d7 * d7;
			if (sum >= th) return Integer.MAX_VALUE;
		}
		return (int)Math.sqrt(sum);
	}

	/**
	 * DC成分だけで読めるJPEGなら、その1/8の画像を返す。読めないときはnullを返し、呼び出し側は画像全体をデコードする。
	 * 最初の成分が輝度でないもの（CMYKやRGBのJPEG）と、sRGB以外のICCプロファイルがあるものは、
	 * ImageIOで読むと色が変換されて明るさが変わるので、対象にしない。
	 */
	private static JpegDcReader.Result readDc(byte[] bytes) {
		if (!JpegDcReader.isLuminanceFirst(bytes)) return null;
		if (!ImageDecoder.isUntaggedOrSRGB(bytes)) return null;
		return JpegDcReader.read(bytes);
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

	@Override
	public void dispose() {
		MeasureCache cache = this.cache;
		this.cache = null;
		if (cache != null) cache.close();
	}
}
