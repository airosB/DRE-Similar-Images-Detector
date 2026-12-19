package jp.thisnor.dre.app;

import java.io.File;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Shell;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * フォルダーやファイルを選ぶダイアログを開く。
 * <p>
 * SWT 3.7.1のDirectoryDialogとFileDialogは、Windowsでは古い形式（SHBrowseForFolderとGetOpenFileName）のダイアログになる。
 * そのため、Windowsでは現在のエクスプローラーと同じ形式（IFileOpenDialog）を直接呼び、
 * 呼べなかったとき（Windows以外、JNAが読み込めないときなど）はDirectoryDialogとFileDialogに切り替える。
 * <p>
 * SWTのCOM用の内部APIは、x86版とx64版でポインタの型が違い（intとlong）、
 * 同じ.classを両方で動かせないため、ポインタの型をJNAに任せている。
 */
final class FileChooser {
	private FileChooser() {}

	/**
	 * @param parent 親にするシェル。nullでもよい
	 * @param initialPath 最初に開くフォルダー。nullや存在しないパスのときは、OSの既定の場所になる
	 * @return 選ばれたフォルダーのパス。キャンセルされたときはnull
	 */
	static String openFolder(Shell parent, String initialPath) {
		if (isWindows()) {
			try {
				String[] paths = WindowsFileDialog.open(getHandle(parent), initialPath, true, false);
				return paths == null ? null : paths[0];
			} catch (Throwable e) {
				// フォールバックして古い形式のダイアログを出す
			}
		}
		DirectoryDialog dialog = new DirectoryDialog(parent);
		if (initialPath != null) dialog.setFilterPath(initialPath);
		return dialog.open();
	}

	/**
	 * ファイルを1つ選ぶ。
	 * @param initialPath 最初に開くフォルダー。nullや存在しないパスのときは、OSの既定の場所になる
	 * @return 選ばれたファイルのパス。キャンセルされたときはnull
	 */
	static String openFile(Shell parent, String initialPath) {
		String[] paths = openFiles(parent, initialPath, false);
		return paths == null ? null : paths[0];
	}

	/**
	 * ファイルを複数選べるダイアログを開く。
	 * @return 選ばれたファイルのパス（フルパス）。キャンセルされたときはnull
	 */
	static String[] openFiles(Shell parent, String initialPath) {
		return openFiles(parent, initialPath, true);
	}

	private static String[] openFiles(Shell parent, String initialPath, boolean multi) {
		if (isWindows()) {
			try {
				return WindowsFileDialog.open(getHandle(parent), initialPath, false, multi);
			} catch (Throwable e) {
				// フォールバックして古い形式のダイアログを出す
			}
		}
		FileDialog dialog = new FileDialog(parent, multi ? SWT.MULTI : SWT.NONE);
		if (initialPath != null) dialog.setFilterPath(initialPath);
		String first = dialog.open();
		if (first == null) return null;
		if (!multi) return new String[] { first };
		// getFileNamesは、フォルダー名を含まないファイル名だけを返す
		String[] names = dialog.getFileNames();
		String[] paths = new String[names.length];
		for (int i = 0; i < names.length; i++) {
			paths[i] = new File(dialog.getFilterPath(), names[i]).getPath();
		}
		return paths;
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").startsWith("Windows");
	}

	/**
	 * Shell.handleは、x86版ではint、x64版ではlongになっている。
	 * コンパイル時にどちらかに固定されないよう、リフレクションで読む。
	 */
	private static long getHandle(Shell shell) throws Exception {
		if (shell == null || shell.isDisposed()) return 0L;
		Object handle = shell.getClass().getField("handle").get(shell);
		return ((Number)handle).longValue();
	}

	private static final class WindowsFileDialog {
		private static final int FOS_PICKFOLDERS = 0x00000020;
		private static final int FOS_FORCEFILESYSTEM = 0x00000040;
		private static final int FOS_ALLOWMULTISELECT = 0x00000200;
		private static final int FOS_PATHMUSTEXIST = 0x00000800;
		private static final int FOS_FILEMUSTEXIST = 0x00001000;
		private static final int CLSCTX_INPROC_SERVER = 1;
		private static final int SIGDN_FILESYSPATH = 0x80058000;
		private static final int HRESULT_CANCELLED = 0x800704C7;

		// IUnknown
		private static final int RELEASE = 2;
		// IFileDialog（IFileOpenDialogも同じ並び）
		private static final int SHOW = 3;
		private static final int SET_OPTIONS = 9;
		private static final int GET_OPTIONS = 10;
		private static final int SET_FOLDER = 12;
		private static final int GET_RESULT = 20;
		// IFileOpenDialog
		private static final int GET_RESULTS = 27;
		// IShellItemArray
		private static final int ARRAY_GET_COUNT = 7;
		private static final int ARRAY_GET_ITEM_AT = 8;
		// IShellItem
		private static final int GET_DISPLAY_NAME = 5;

		private static final int CALL_FLAGS = Function.ALT_CONVENTION; // stdcall

		/**
		 * @return 選ばれたパス。キャンセルされたときはnull
		 */
		static String[] open(long ownerHandle, String initialPath, boolean pickFolder, boolean multi) {
			Pointer dialog = createDialog();
			try {
				int add = FOS_FORCEFILESYSTEM | FOS_PATHMUSTEXIST;
				if (pickFolder) add |= FOS_PICKFOLDERS;
				else add |= FOS_FILEMUSTEXIST;
				if (multi) add |= FOS_ALLOWMULTISELECT;
				IntByReference options = new IntByReference();
				check(invoke(dialog, GET_OPTIONS, options));
				check(invoke(dialog, SET_OPTIONS, options.getValue() | add));

				setInitialFolder(dialog, initialPath);

				int hr = invoke(dialog, SHOW, ownerHandle == 0L ? null : Pointer.createConstant(ownerHandle));
				if (hr == HRESULT_CANCELLED) return null;
				check(hr);

				if (!multi) {
					PointerByReference resultRef = new PointerByReference();
					check(invoke(dialog, GET_RESULT, resultRef));
					return new String[] { releaseAfterGetPath(resultRef.getValue()) };
				}

				PointerByReference arrayRef = new PointerByReference();
				check(invoke(dialog, GET_RESULTS, arrayRef));
				Pointer array = arrayRef.getValue();
				try {
					IntByReference count = new IntByReference();
					check(invoke(array, ARRAY_GET_COUNT, count));
					String[] paths = new String[count.getValue()];
					for (int i = 0; i < paths.length; i++) {
						PointerByReference itemRef = new PointerByReference();
						check(invoke(array, ARRAY_GET_ITEM_AT, i, itemRef));
						paths[i] = releaseAfterGetPath(itemRef.getValue());
					}
					return paths;
				} finally {
					invoke(array, RELEASE);
				}
			} finally {
				invoke(dialog, RELEASE);
			}
		}

		/** IShellItemからファイルシステム上のパスを取り、itemを解放する。 */
		private static String releaseAfterGetPath(Pointer item) {
			try {
				PointerByReference nameRef = new PointerByReference();
				check(invoke(item, GET_DISPLAY_NAME, SIGDN_FILESYSPATH, nameRef));
				Pointer name = nameRef.getValue();
				try {
					return name.getWideString(0);
				} finally {
					Function.getFunction("ole32", "CoTaskMemFree", CALL_FLAGS).invoke(Void.class, new Object[] { name });
				}
			} finally {
				invoke(item, RELEASE);
			}
		}

		private static Pointer createDialog() {
			Memory clsid = guid(0xDC1C5A9C, (short)0xE88A, (short)0x4DDE,
					0xA5, 0xA1, 0x60, 0xF8, 0x2A, 0x20, 0xAE, 0xF7); // CLSID_FileOpenDialog
			Memory iid = guid(0xD57C7288, (short)0xD4AD, (short)0x4768,
					0xBE, 0x02, 0x9D, 0x96, 0x95, 0x32, 0xD9, 0x60); // IID_IFileOpenDialog
			PointerByReference ref = new PointerByReference();
			int hr = Function.getFunction("ole32", "CoCreateInstance", CALL_FLAGS)
					.invokeInt(new Object[] { clsid, null, CLSCTX_INPROC_SERVER, iid, ref });
			check(hr);
			return ref.getValue();
		}

		/** 初期フォルダーを指定する。指定できなくても、ダイアログの既定の場所で続けるだけにする。 */
		private static void setInitialFolder(Pointer dialog, String path) {
			if (path == null) return;
			File file = new File(path);
			if (!file.isDirectory()) {
				// ファイルのパスのときは、それが入っているフォルダーを開く
				file = file.getParentFile();
				if (file == null || !file.isDirectory()) return;
				path = file.getPath();
			}
			Memory iid = guid(0x43826D1E, (short)0xE718, (short)0x42EE,
					0xBC, 0x55, 0xA1, 0xE2, 0x61, 0xC3, 0x7B, 0xFE); // IID_IShellItem
			PointerByReference ref = new PointerByReference();
			int hr = Function.getFunction("shell32", "SHCreateItemFromParsingName", CALL_FLAGS)
					.invokeInt(new Object[] { new WString(path), null, iid, ref });
			if (hr < 0) return;
			Pointer folder = ref.getValue();
			try {
				invoke(dialog, SET_FOLDER, folder);
			} finally {
				invoke(folder, RELEASE);
			}
		}

		/** COMオブジェクトのvtableから、indexの位置のメソッドを呼ぶ。第1引数のthisは、ここで足す。 */
		private static int invoke(Pointer object, int index, Object... args) {
			Pointer vtable = object.getPointer(0);
			Pointer method = vtable.getPointer((long)index * Native.POINTER_SIZE);
			Object[] full = new Object[args.length + 1];
			full[0] = object;
			System.arraycopy(args, 0, full, 1, args.length);
			return Function.getFunction(method, CALL_FLAGS).invokeInt(full);
		}

		private static Memory guid(int data1, short data2, short data3, int... data4) {
			Memory guid = new Memory(16);
			guid.setInt(0, data1);
			guid.setShort(4, data2);
			guid.setShort(6, data3);
			for (int i = 0; i < 8; i++) guid.setByte(8 + i, (byte)data4[i]);
			return guid;
		}

		private static void check(int hr) {
			if (hr < 0) throw new IllegalStateException(String.format("HRESULT 0x%08X", hr));
		}
	}
}
