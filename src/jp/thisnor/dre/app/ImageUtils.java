package jp.thisnor.dre.app;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import jp.thisnor.dre.core.FileEntry;

import org.eclipse.swt.SWTException;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.ImageData;
import org.eclipse.swt.graphics.PaletteData;
import org.eclipse.swt.widgets.Display;

public class ImageUtils {
	private ImageUtils() {}

	public static Image loadImage(String path) {
		if (Application.isInJar()) {
			InputStream in = null;
			try {
				in = ClassLoader.getSystemResourceAsStream(path);
				if (in == null) return null;
				return new Image(Display.getDefault(), in);
			} catch (SWTException e) {
				return null;
			} finally {
				try {
					if (in != null) in.close();
				} catch (IOException e) {}
			}
		} else {
			try {
				return new Image(Display.getDefault(), path);
			} catch (SWTException e) {
				return null;
			}
		}
	}

	public static Image loadImage(FileEntry entry) {
		Image image = loadImageBySWT(entry);
		if (image != null) return image;
		// SWTが読めない形式（webpなど）は、ImageIOのプラグインで読んでSWTの形式に変換する
		ImageData data = loadImageDataByImageIO(entry);
		if (data == null) return null;
		return new Image(Display.getDefault(), data);
	}

	private static Image loadImageBySWT(FileEntry entry) {
		InputStream in = null;
		try {
			in = entry.open();
			return new Image(Display.getDefault(), in);
		} catch (IOException e) {
			return null;
		} catch (SWTException e) {
			return null;
		} finally {
			InputStreamUtils.close(in);
		}
	}

	private static ImageData loadImageDataByImageIO(FileEntry entry) {
		InputStream in = null;
		try {
			in = entry.open();
			BufferedImage image = ImageIO.read(in);
			if (image == null) return null;
			return toImageData(image);
		} catch (IOException e) {
			return null;
		} finally {
			InputStreamUtils.close(in);
		}
	}

	private static ImageData toImageData(BufferedImage src) {
		int width = src.getWidth(), height = src.getHeight();
		ImageData data = new ImageData(width, height, 24, new PaletteData(0xFF0000, 0x00FF00, 0x0000FF));
		boolean hasAlpha = src.getColorModel().hasAlpha();
		int[] argbRow = new int[width];
		byte[] alphaRow = hasAlpha ? new byte[width] : null;
		for (int y = 0; y < height; y++) {
			src.getRGB(0, y, width, 1, argbRow, 0, width);
			if (hasAlpha) {
				for (int x = 0; x < width; x++) {
					alphaRow[x] = (byte)(argbRow[x] >>> 24);
				}
				data.setAlphas(0, y, width, alphaRow, 0);
			}
			// 上位8bitのアルファは、24bitのピクセル値としては使わないので落としておく
			for (int x = 0; x < width; x++) {
				argbRow[x] &= 0xFFFFFF;
			}
			data.setPixels(0, y, width, argbRow, 0);
		}
		return data;
	}

	public static ImageSize getImageSize(FileEntry file) {
		InputStream in = null;
		try {
			in = file.open();
			ImageInputStream iin = ImageIO.createImageInputStream(in);
			Iterator<ImageReader> it = ImageIO.getImageReaders(iin);
			if (!it.hasNext()) return null;
			ImageReader reader = it.next();
			reader.setInput(iin);
			return new ImageSize(reader.getWidth(0), reader.getHeight(0));
		} catch (IOException e) {
			return null;
		} finally {
			InputStreamUtils.close(in);
		}
	}

	public static class ImageSize {
		public final int width, height;

		public ImageSize(int width, int height) {
			this.width = width;
			this.height = height;
		}
	}
}
