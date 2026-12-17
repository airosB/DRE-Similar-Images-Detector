package jp.thisnor.dre.pixeldup;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentSampleModel;
import java.awt.image.DataBuffer;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.SampleModel;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;

import jp.thisnor.dre.core.FileEntry;
import jp.thisnor.dre.core.ImageDecoder;
import jp.thisnor.dre.core.LoadProfiler;
import jp.thisnor.dre.core.MeasureCache;
import jp.thisnor.dre.core.Measurer;
import jp.thisnor.dre.core.MeasurerPackage;

public class PixelDupMeasurer implements Measurer {
	private static final File CACHE_FILE = new File("cache/jp.thisnor.dre.pixeldup.cache.sqlite3");
	private static final String TABLE_NAME = "pixeldup_cache";

	private volatile String algorithm;
	// キャッシュを使わないとき、または開けなかったときはnullになる
	private volatile MeasureCache cache;

	@Override
	public void init(MeasurerPackage mpack) {
		algorithm = mpack.getOptionMap().get("hashAlgorithm").getValue();
		boolean useCache = mpack.getOptionMap().get("useCache").getValue().equals(mpack.getLocalizedMessage("OPTION_USECACHE_TRUE"));
		// 前回の実行のキャッシュが閉じられずに残っていたら閉じる
		if (cache != null) cache.close();
		cache = useCache ? MeasureCache.open(CACHE_FILE, TABLE_NAME, "hash", "id_date_size") : null;
	}

	@Override
	public Object convert(FileEntry fileEntry) throws Exception {
		// 読み込み工程の計測。計測していないときはtが0のままで、lapは何もしない
		long t = LoadProfiler.now();

		MeasureCache cache = this.cache;
		if (cache != null) {
			byte[] hash = cache.get(fileEntry);
			t = LoadProfiler.lap("cache-lookup", t);
			if (hash != null) return new PixelDupData(hash);
		}

		BufferedImage srcImage = null;
		InputStream in = null;
		try {
			in = LoadProfiler.wrap(fileEntry.open(), "decode.read");
			t = LoadProfiler.lap("open", t);
			srcImage = ImageDecoder.read(in);
		} catch (IOException e) {
			throw new IOException(String.format("Failed to read image file: %s.", fileEntry.getPath()), e);
		} finally {
			try {
				if (in != null) in.close();
			} catch (IOException e) {}
			t = LoadProfiler.lap("decode", t);
		}
		if (srcImage == null) {
			throw new IOException(String.format("Failed to read image file: %s.", fileEntry.getPath()));
		}
		LoadProfiler.imageSize(srcImage.getWidth(), srcImage.getHeight());

		ColorModel cm = srcImage.getColorModel();
		SampleModel sm = srcImage.getSampleModel();
		if (!cm.getColorSpace().isCS_sRGB() ||
				!(sm instanceof PixelInterleavedSampleModel) ||
				sm.getDataType() != DataBuffer.TYPE_BYTE) {
			BufferedImage tmpImage = new BufferedImage(srcImage.getWidth(), srcImage.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
			Graphics2D g2 = tmpImage.createGraphics();
			g2.drawImage(srcImage, 0, 0, null);
			g2.dispose();
			srcImage = tmpImage;
		}
		byte[] srcPixelBytes = new byte[srcImage.getWidth() * srcImage.getHeight() * ((ComponentSampleModel)srcImage.getSampleModel()).getPixelStride()];
		srcImage.getRaster().getDataElements(0, 0, srcImage.getWidth(), srcImage.getHeight(), srcPixelBytes);
		t = LoadProfiler.lap("to-bgr", t);

		MessageDigest md = MessageDigest.getInstance(algorithm);
		md.update(srcPixelBytes);
		byte[] hash = md.digest();

		PixelDupData data = new PixelDupData(hash);
		t = LoadProfiler.lap("hash", t);

		if (cache != null) {
			cache.put(fileEntry, data.hash);
			LoadProfiler.lap("cache-store", t);
		}

		return data;
	}

	@Override
	public int measure(Object o1, Object o2, int threshold) {
		PixelDupData data1 = (PixelDupData)o1;
		PixelDupData data2 = (PixelDupData)o2;
		int len = Math.min(data1.hash.length, data2.hash.length);
		int sum = 0;
		for (int i = 0; i < len; i++) {
			int d = (int)data1.hash[i] - (int)data2.hash[i];
			sum += Math.abs(d);
			if (sum > threshold) break;
		}
		return sum;
	}

	@Override
	public void dispose() {
		MeasureCache cache = this.cache;
		this.cache = null;
		if (cache != null) cache.close();
	}
}
