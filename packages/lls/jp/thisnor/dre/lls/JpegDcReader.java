package jp.thisnor.dre.lls;

/**
 * JPEGから、最初の色の成分（YCbCrのJPEGでは輝度Y）の8×8ブロックごとのDC成分だけを読み、
 * ブロックごとの平均の明るさを並べた、縦横1/8の画像を作る。
 *
 * DC成分はブロックの画素の平均そのものなので、画像全体をデコードしなくても、LLSが使う縮小した明るさが得られる。
 * プログレッシブJPEGでは、DC成分は最初の方のスキャンにまとまっているので、残りのスキャンは中身を見ずに飛ばせる。
 * ベースラインのJPEGでは、AC成分も符号を読み進める必要があるが、逆DCTと色の変換は行わない。
 *
 * 対応するのは、ハフマン符号のベースライン、拡張、プログレッシブ（SOF0、SOF1、SOF2）で、精度が8bitのもの。
 * それ以外の形式と、壊れているか途中で切れているファイルでは、nullを返す。
 * 色の成分の意味（YCbCrかどうか）は見ないので、呼び出し側でisLuminanceFirstを使って確かめる。
 */
final class JpegDcReader {
	private JpegDcReader() {}

	static final class Result {
		/** ブロックごとの平均の明るさ。widthとheightはブロックの数 */
		final byte[] pixels;
		final int width, height;
		/** 元の画像の大きさ */
		final int imageWidth, imageHeight;

		Result(byte[] pixels, int width, int height, int imageWidth, int imageHeight) {
			this.pixels = pixels;
			this.width = width;
			this.height = height;
			this.imageWidth = imageWidth;
			this.imageHeight = imageHeight;
		}
	}

	private static final class Frame {
		boolean progressive;
		int width, height, numComponents;
		int[] ids, h, v, tq;
		int hMax, vMax, mcusX, mcusY;
	}

	/**
	 * DC成分から作った1/8の画像を返す。対応していない形式や読めないときはnullを返す。
	 */
	static Result read(byte[] b) {
		try {
			return readInternal(b);
		} catch (RuntimeException e) {
			// 範囲外の読み出しなど、壊れたファイルで起きる例外
			return null;
		}
	}

	private static Result readInternal(byte[] b) {
		if (b.length < 4 || (b[0] & 0xff) != 0xff || (b[1] & 0xff) != 0xd8) return null;
		int[] dcQuant = new int[4];
		boolean[] hasQuant = new boolean[4];
		Huffman[] dcTables = new Huffman[4], acTables = new Huffman[4];
		Frame frame = null;
		int[] coef = null;
		int blocksPerLine = 0;
		boolean[] decoded = null;
		int restartInterval = 0;

		int i = 2;
		while (true) {
			// 次のマーカーまで進める
			while (i < b.length && (b[i] & 0xff) != 0xff) i++;
			while (i < b.length && (b[i] & 0xff) == 0xff) i++;
			if (i >= b.length) break;
			int marker = b[i++] & 0xff;
			if (marker == 0xd9) break;
			// 0x00は、飛ばしているスキャンの中身にある0xFFを表す並びで、マーカーではない
			if (marker == 0x00 || marker == 0x01 || (marker >= 0xd0 && marker <= 0xd8)) continue;
			int len = u16(b, i);
			int end = i + len;
			if (len < 2 || end > b.length) return null;
			int p = i + 2;
			if (marker == 0xdb) {
				// 量子化テーブル。DC成分の値（ジグザグ順の最初）だけを覚えておく
				while (p < end) {
					int pq = (b[p] & 0xff) >> 4, tq = b[p] & 0x0f;
					if (tq > 3) return null;
					dcQuant[tq] = pq == 0 ? b[p + 1] & 0xff : u16(b, p + 1);
					hasQuant[tq] = true;
					p += 1 + (pq == 0 ? 64 : 128);
				}
			} else if (marker == 0xc4) {
				while (p < end) {
					int tc = (b[p] & 0xff) >> 4, th = b[p] & 0x0f;
					if (tc > 1 || th > 3) return null;
					int[] counts = new int[17];
					int total = 0;
					for (int l = 1; l <= 16; l++) {
						counts[l] = b[p + l] & 0xff;
						total += counts[l];
					}
					if (p + 17 + total > end) return null;
					byte[] values = new byte[total];
					System.arraycopy(b, p + 17, values, 0, total);
					Huffman table = new Huffman(counts, values);
					if (tc == 0) dcTables[th] = table; else acTables[th] = table;
					p += 17 + total;
				}
			} else if (marker == 0xdd) {
				restartInterval = u16(b, p);
			} else if (marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) {
				if (frame != null) return null;
				if (marker != 0xc0 && marker != 0xc1 && marker != 0xc2) return null;
				if ((b[p] & 0xff) != 8) return null;
				frame = new Frame();
				frame.progressive = marker == 0xc2;
				frame.height = u16(b, p + 1);
				frame.width = u16(b, p + 3);
				frame.numComponents = b[p + 5] & 0xff;
				if (frame.width == 0 || frame.height == 0 || frame.numComponents == 0) return null;
				int n = frame.numComponents;
				frame.ids = new int[n];
				frame.h = new int[n];
				frame.v = new int[n];
				frame.tq = new int[n];
				for (int c = 0; c < n; c++) {
					frame.ids[c] = b[p + 6 + 3 * c] & 0xff;
					frame.h[c] = (b[p + 7 + 3 * c] & 0xff) >> 4;
					frame.v[c] = b[p + 7 + 3 * c] & 0x0f;
					frame.tq[c] = b[p + 8 + 3 * c] & 0xff;
					if (frame.h[c] < 1 || frame.h[c] > 4 || frame.v[c] < 1 || frame.v[c] > 4 || frame.tq[c] > 3) return null;
					frame.hMax = Math.max(frame.hMax, frame.h[c]);
					frame.vMax = Math.max(frame.vMax, frame.v[c]);
				}
				frame.mcusX = ceilDiv(frame.width, 8 * frame.hMax);
				frame.mcusY = ceilDiv(frame.height, 8 * frame.vMax);
				// 最初の成分のブロックを、MCUの端の埋め草の分も含めて並べる
				blocksPerLine = frame.mcusX * frame.h[0];
				coef = new int[blocksPerLine * frame.mcusY * frame.v[0]];
				decoded = new boolean[coef.length];
			} else if (marker == 0xda) {
				if (frame == null) return null;
				int ns = b[p] & 0xff;
				if (ns < 1 || ns > 4) return null;
				int[] comps = new int[ns];
				Huffman[] dcs = new Huffman[ns], acs = new Huffman[ns];
				for (int s = 0; s < ns; s++) {
					int cs = b[p + 1 + 2 * s] & 0xff;
					int index = -1;
					for (int c = 0; c < frame.numComponents; c++) if (frame.ids[c] == cs) index = c;
					if (index < 0) return null;
					comps[s] = index;
					dcs[s] = dcTables[(b[p + 2 + 2 * s] & 0xff) >> 4];
					acs[s] = acTables[b[p + 2 + 2 * s] & 0x0f];
				}
				int q = p + 1 + 2 * ns;
				int ss = b[q] & 0xff, se = b[q + 1] & 0xff, ah = (b[q + 2] & 0xff) >> 4, al = b[q + 2] & 0x0f;
				boolean hasFirst = false;
				for (int c : comps) if (c == 0) hasFirst = true;
				boolean dcScan = frame.progressive ? ss == 0 : true;
				if (hasFirst && dcScan) {
					if (frame.progressive && se != 0) return null;
					if (!frame.progressive && (ss != 0 || se != 63 || ah != 0 || al != 0)) return null;
					BitReader reader = new BitReader(b, end);
					boolean ok = decodeScan(reader, frame, comps, dcs, acs, ah, al, restartInterval, coef, blocksPerLine, decoded);
					if (!ok) return null;
					i = reader.position();
				} else {
					// 最初の成分を含まないスキャンと、プログレッシブのAC成分のスキャンは、中身を見ずに飛ばす
					i = end;
				}
				continue;
			}
			i = end;
		}

		if (frame == null || coef == null) return null;
		if (!hasQuant[frame.tq[0]]) return null;
		int q0 = dcQuant[frame.tq[0]];
		int compWidth = ceilDiv(frame.width * frame.h[0], frame.hMax);
		int compHeight = ceilDiv(frame.height * frame.v[0], frame.vMax);
		int w = ceilDiv(compWidth, 8), h = ceilDiv(compHeight, 8);
		byte[] pixels = new byte[w * h];
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int k = y * blocksPerLine + x;
				// DCを1つも読めなかったブロックがあるときは、途中で切れたファイルとして扱わない
				if (!decoded[k]) return null;
				// DC成分はブロックの平均の8倍に当たる。レベルシフトの128を戻す
				long mean = Math.round(coef[k] * (double)q0 / 8.0) + 128;
				pixels[y * w + x] = (byte)(mean < 0 ? 0 : mean > 255 ? 255 : mean);
			}
		}
		// 画像の外にはみ出した端のブロックは、はみ出した部分を保存したソフトが埋めた値も平均に入っていて、
		// 実際の画素とかけ離れることがある。端の数画素は内側の続きの絵であることが多いので、すぐ内側のブロックの値で置き換える
		if (compWidth % 8 != 0 && w >= 2) {
			for (int y = 0; y < h; y++) pixels[y * w + w - 1] = pixels[y * w + w - 2];
		}
		if (compHeight % 8 != 0 && h >= 2) {
			System.arraycopy(pixels, (h - 2) * w, pixels, (h - 1) * w, w);
		}
		return new Result(pixels, w, h, frame.width, frame.height);
	}

	private static boolean decodeScan(BitReader reader, Frame frame, int[] comps, Huffman[] dcs, Huffman[] acs,
			int ah, int al, int restartInterval, int[] coef, int blocksPerLine, boolean[] decoded) {
		int ns = comps.length;
		int[] pred = new int[ns];
		boolean refine = frame.progressive && ah != 0;
		boolean baseline = !frame.progressive;
		for (int s = 0; s < ns; s++) {
			if (!refine && dcs[s] == null) return false;
			if (baseline && acs[s] == null) return false;
		}
		// 成分が1つだけのスキャンは、MCUがその成分のブロック1つになり、MCUの端の埋め草のブロックを含まない
		int mcusX, mcusY;
		if (ns == 1) {
			int c = comps[0];
			mcusX = ceilDiv(ceilDiv(frame.width * frame.h[c], frame.hMax), 8);
			mcusY = ceilDiv(ceilDiv(frame.height * frame.v[c], frame.vMax), 8);
		} else {
			mcusX = frame.mcusX;
			mcusY = frame.mcusY;
		}
		int numMcus = mcusX * mcusY;
		for (int m = 0; m < numMcus; m++) {
			if (restartInterval > 0 && m > 0 && m % restartInterval == 0) {
				if (!reader.restart()) return false;
				for (int s = 0; s < ns; s++) pred[s] = 0;
			}
			int mx = m % mcusX, my = m / mcusX;
			for (int s = 0; s < ns; s++) {
				int c = comps[s];
				int bh = ns == 1 ? 1 : frame.h[c], bv = ns == 1 ? 1 : frame.v[c];
				for (int by = 0; by < bv; by++) {
					for (int bx = 0; bx < bh; bx++) {
						int value;
						if (refine) {
							value = reader.bits(1);
						} else {
							int t = reader.decode(dcs[s]);
							if (t < 0 || t > 11) return false;
							pred[s] += reader.receiveExtend(t);
							value = pred[s];
						}
						if (baseline && !skipAc(reader, acs[s])) return false;
						if (reader.overrun()) return false;
						if (c != 0) continue;
						int k = (my * bv + by) * blocksPerLine + mx * bh + bx;
						if (refine) {
							if (value != 0) coef[k] |= 1 << al;
						} else {
							coef[k] = value << al;
							decoded[k] = true;
						}
					}
				}
			}
		}
		return true;
	}

	/** ベースラインのブロックのAC成分の符号を読み飛ばす */
	private static boolean skipAc(BitReader reader, Huffman ac) {
		for (int k = 1; k < 64; k++) {
			int rs = reader.decode(ac);
			if (rs < 0) return false;
			int r = rs >> 4, s = rs & 0x0f;
			if (s == 0) {
				if (r != 15) break;
				k += 15;
			} else {
				k += r;
				reader.bits(s);
			}
		}
		return true;
	}

	/**
	 * 最初の色の成分が輝度として扱えるJPEGかを、ヘッダーから判定する。
	 * 成分が1つ（グレースケール）か、3つで、AdobeのマーカーでRGBと指定されておらず、成分のIDがR、G、Bでないもの。
	 * 成分が4つ（CMYKとYCCK）のものは対象にしない。
	 */
	static boolean isLuminanceFirst(byte[] b) {
		int numComponents = -1;
		boolean rgbIds = false, adobeRgb = false;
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
			int len = u16(b, i + 2);
			if (len < 2 || i + 2 + len > b.length) return false;
			int p = i + 4;
			if (marker == 0xee && len >= 14 && b[p] == 'A' && b[p + 1] == 'd' && b[p + 2] == 'o' && b[p + 3] == 'b' && b[p + 4] == 'e') {
				// 変換の指定が0で成分が3つなら、色はRGBのまま保存されている
				adobeRgb = (b[p + 11] & 0xff) == 0;
			}
			if (marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) {
				numComponents = b[p + 5] & 0xff;
				if (numComponents == 3) {
					rgbIds = (b[p + 6] & 0xff) == 'R' && (b[p + 9] & 0xff) == 'G' && (b[p + 12] & 0xff) == 'B';
				}
			}
			if (marker == 0xda) break;
			i += 2 + len;
		}
		if (numComponents == 1) return true;
		return numComponents == 3 && !rgbIds && !adobeRgb;
	}

	private static int u16(byte[] b, int i) {
		return ((b[i] & 0xff) << 8) | (b[i + 1] & 0xff);
	}

	private static int ceilDiv(int a, int b) {
		return (a + b - 1) / b;
	}

	/**
	 * ハフマン符号の表。9bitまでの符号は表引きで、それより長い符号は長さごとの最大値と比べて読む。
	 */
	private static final class Huffman {
		static final int LOOKUP_BITS = 9;
		final byte[] lookupLength = new byte[1 << LOOKUP_BITS];
		final byte[] lookupValue = new byte[1 << LOOKUP_BITS];
		final int[] maxCode = new int[18];
		final int[] valueOffset = new int[17];
		final byte[] values;

		Huffman(int[] counts, byte[] values) {
			this.values = values;
			int code = 0, k = 0;
			for (int l = 1; l <= 16; l++) {
				valueOffset[l] = k - code;
				for (int n = 0; n < counts[l]; n++) {
					if (l <= LOOKUP_BITS) {
						int shift = LOOKUP_BITS - l;
						for (int f = 0; f < (1 << shift); f++) {
							int index = (code << shift) | f;
							if (index < lookupLength.length) {
								lookupLength[index] = (byte)l;
								lookupValue[index] = values[k];
							}
						}
					}
					code++;
					k++;
				}
				maxCode[l] = counts[l] > 0 ? code - 1 : -1;
				code <<= 1;
			}
			maxCode[17] = Integer.MAX_VALUE;
		}
	}

	/**
	 * エントロピー符号のビットを読む。0xFFの後の0x00は0xFFとして読み、マーカーに当たったら以後は0を補う。
	 * 補った0を実際に読んでしまったら、ファイルが途中で切れているとみなす。
	 */
	private static final class BitReader {
		private final byte[] b;
		private int pos;
		private long buffer;
		private int count;
		// マーカーに当たって補った0のビット数
		private int padded;
		private boolean atMarker;

		BitReader(byte[] b, int pos) {
			this.b = b;
			this.pos = pos;
		}

		private void fill() {
			while (count <= 48) {
				int c;
				if (atMarker || pos >= b.length) {
					atMarker = true;
					c = 0;
					padded += 8;
				} else {
					c = b[pos] & 0xff;
					if (c == 0xff) {
						int next = pos + 1 < b.length ? b[pos + 1] & 0xff : -1;
						if (next == 0) {
							pos += 2;
						} else {
							atMarker = true;
							c = 0;
							padded += 8;
						}
					} else {
						pos++;
					}
				}
				buffer = (buffer << 8) | c;
				count += 8;
			}
		}

		int bits(int n) {
			if (n == 0) return 0;
			if (count < n) fill();
			count -= n;
			return (int)((buffer >>> count) & ((1L << n) - 1));
		}

		int receiveExtend(int s) {
			if (s == 0) return 0;
			int v = bits(s);
			return v < (1 << (s - 1)) ? v - (1 << s) + 1 : v;
		}

		int decode(Huffman h) {
			if (count < 16) fill();
			int peek = (int)((buffer >>> (count - Huffman.LOOKUP_BITS)) & ((1 << Huffman.LOOKUP_BITS) - 1));
			int l = h.lookupLength[peek];
			if (l > 0) {
				count -= l;
				return h.lookupValue[peek] & 0xff;
			}
			int code = (int)((buffer >>> (count - 16)) & 0xffff);
			for (l = Huffman.LOOKUP_BITS + 1; l <= 16; l++) {
				int c = code >>> (16 - l);
				if (c <= h.maxCode[l]) {
					count -= l;
					int index = h.valueOffset[l] + c;
					return index >= 0 && index < h.values.length ? h.values[index] & 0xff : -1;
				}
			}
			return -1;
		}

		/** 補った0のビットまで読んでしまったか */
		boolean overrun() {
			return count < padded;
		}

		/** リスタートマーカーを読み飛ばし、ビットの読み込みをやり直す */
		boolean restart() {
			buffer = 0;
			count = 0;
			padded = 0;
			atMarker = false;
			while (pos < b.length && (b[pos] & 0xff) != 0xff) pos++;
			while (pos < b.length && (b[pos] & 0xff) == 0xff) pos++;
			if (pos >= b.length) return false;
			int marker = b[pos] & 0xff;
			if (marker < 0xd0 || marker > 0xd7) return false;
			pos++;
			return true;
		}

		/** スキャンの後の、次のマーカーを探し始める位置 */
		int position() {
			return pos;
		}
	}
}
