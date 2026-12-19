package jp.thisnor.dre.app;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import jp.thisnor.dre.core.Messages;
import jp.thisnor.dre.core.PathFilter;

import org.eclipse.jface.preference.PreferenceStore;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.FormLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Text;

public class FileEntrySelectPage extends DREPage {
	private static final String
		PREFS_TARGET_FILES_KEY = FileEntrySelectPage.class.getName() + ".target.files", //$NON-NLS-1$
		PREFS_SOURCE_FILES_KEY = FileEntrySelectPage.class.getName() + ".source.files", //$NON-NLS-1$
		// 「無効」にした項目のパス。古いビルドでもリストが壊れずに読めるよう、一覧とは別のキーに持つ。
		PREFS_TARGET_EXCLUDED_FILES_KEY = FileEntrySelectPage.class.getName() + ".target.files.excluded", //$NON-NLS-1$
		PREFS_SOURCE_EXCLUDED_FILES_KEY = FileEntrySelectPage.class.getName() + ".source.files.excluded", //$NON-NLS-1$
		PREFS_SAME_TARGET_KEY = FileEntrySelectPage.class.getName() + ".sametarget", //$NON-NLS-1$
		PREFS_EXCLUDE_TARGET_KEY = FileEntrySelectPage.class.getName() + ".excludetarget", //$NON-NLS-1$
		PREFS_EXCLUDE_SAME_FOLDER_KEY = FileEntrySelectPage.class.getName() + ".excludesamefolder", //$NON-NLS-1$
		PREFS_USE_EXTENSION_FILTER_KEY = FileEntrySelectPage.class.getName() + ".use.extfilter",
		PREFS_EXTENSION_FILTER_KEY = FileEntrySelectPage.class.getName() + ".extfilter"
		;

	private static final String
		DEFAULT_EXTENSION_FILTER = ".*\\.(?i:png|jpe?g|gif|bmp|webp)";

	private DREFrame frame;
	private PreferenceStore prefs;
	private Messages messages;

	private SashForm rootComp;
	private FileDropListViewer targetFileListViewer, storageFileListViewer;
	private Button sameTargetCheck;
	private Button excludeTargetCheck;
	private Button excludeSameFolderCheck;
	private Button extFilterCheck;
	private Text extFilterText;

	FileEntrySelectPage(DREFrame frame) {
		this.frame = frame;
		this.messages = frame.getMessages();
	}

	void createContents(Composite parent) {
		prefs = frame.getPreferences();
		prefs.setDefault(PREFS_TARGET_FILES_KEY, ""); //$NON-NLS-1$
		prefs.setDefault(PREFS_SOURCE_FILES_KEY, ""); //$NON-NLS-1$
		prefs.setDefault(PREFS_TARGET_EXCLUDED_FILES_KEY, ""); //$NON-NLS-1$
		prefs.setDefault(PREFS_SOURCE_EXCLUDED_FILES_KEY, ""); //$NON-NLS-1$
		prefs.setDefault(PREFS_SAME_TARGET_KEY, true);
		prefs.setDefault(PREFS_EXCLUDE_TARGET_KEY, false);
		prefs.setDefault(PREFS_EXCLUDE_SAME_FOLDER_KEY, false);
		prefs.setDefault(PREFS_USE_EXTENSION_FILTER_KEY, false);
		prefs.setDefault(PREFS_EXTENSION_FILTER_KEY, DEFAULT_EXTENSION_FILTER);
		prefs.setDefault(PREFS_TARGET_FILES_KEY + ".save", true); //$NON-NLS-1$
		prefs.setDefault(PREFS_SOURCE_FILES_KEY + ".save", true); //$NON-NLS-1$

		rootComp = new SashForm(parent, SWT.HORIZONTAL);
		rootComp.setSashWidth(8);
		rootComp.setLayout(new FillLayout());

		Group targetComp = new Group(rootComp, SWT.NONE);
		targetComp.setText(messages.getString("FileEntrySelectPage.TARGET_TABLE_CAPTION"));
		{
			FillLayout l = new FillLayout();
			l.marginWidth = l.marginHeight = 8;
			targetComp.setLayout(l);
		}

		targetFileListViewer = new FileDropListViewer(frame, targetComp);

		Composite rightComp = new Composite(rootComp, SWT.NONE);
		{
			FormLayout l = new FormLayout();
			l.spacing = 8;
			rightComp.setLayout(l);
		}

		Group storageComp = new Group(rightComp, SWT.NONE);
		storageComp.setText(messages.getString("FileEntrySelectPage.SOURCE_TABLE_CAPTION"));
		{
			FormLayout l = new FormLayout();
			l.marginWidth = l.marginHeight = 8;
			l.spacing = 8;
			storageComp.setLayout(l);
		}

		storageFileListViewer = new FileDropListViewer(frame, storageComp);

		sameTargetCheck = new Button(storageComp, SWT.CHECK);
		sameTargetCheck.setText(messages.getString("FileEntrySelectPage.TARGET_AS_SOURCE_BUTTON_TEXT"));
		sameTargetCheck.addSelectionListener(UPDATE_CONTENTS_ENABLED);

		excludeTargetCheck = new Button(storageComp, SWT.CHECK);
		excludeTargetCheck.setText(messages.getString("FileEntrySelectPage.EXCLUDE_TARGET_FROM_SOURCE_BUTTON_TEXT"));

		excludeSameFolderCheck = new Button(storageComp, SWT.CHECK);
		excludeSameFolderCheck.setText(messages.getString("FileEntrySelectPage.EXCLUDE_SAME_FOLDER_BUTTON_TEXT"));

		storageFileListViewer.getControl().setLayoutData(new FormDataBuilder().left(0).right(100).top(0).bottom(sameTargetCheck).build());
		sameTargetCheck.setLayoutData(new FormDataBuilder().left(0).right(100).bottom(excludeTargetCheck).build());
		excludeTargetCheck.setLayoutData(new FormDataBuilder().left(0).right(100).bottom(excludeSameFolderCheck).build());
		excludeSameFolderCheck.setLayoutData(new FormDataBuilder().left(0).right(100).bottom(100).build());

		Composite extFilterComp = new Composite(rightComp, SWT.NONE);
		{
			FormLayout l = new FormLayout();
			l.marginWidth = l.marginHeight = 8;
			l.spacing = 8;
			extFilterComp.setLayout(l);
		}
		extFilterCheck = new Button(extFilterComp, SWT.CHECK);
		extFilterCheck.setText(messages.getString("FileEntrySelectPage.TARGET_EXTENSION_LABEL_TEXT"));
		extFilterCheck.addSelectionListener(UPDATE_CONTENTS_ENABLED);
		extFilterText = new Text(extFilterComp, SWT.BORDER);
		extFilterCheck.setLayoutData(new FormDataBuilder().left(0).top(0).build());
		extFilterText.setLayoutData(new FormDataBuilder().left(extFilterCheck).right(100).top(0).build());

		storageComp.setLayoutData(new FormDataBuilder().left(0).right(100).top(0).bottom(extFilterComp).build());
		extFilterComp.setLayoutData(new FormDataBuilder().left(0).right(100).bottom(100).build());

		sameTargetCheck.setSelection(prefs.getBoolean(PREFS_SAME_TARGET_KEY));
		excludeTargetCheck.setSelection(prefs.getBoolean(PREFS_EXCLUDE_TARGET_KEY));
		excludeSameFolderCheck.setSelection(prefs.getBoolean(PREFS_EXCLUDE_SAME_FOLDER_KEY));
		extFilterCheck.setSelection(prefs.getBoolean(PREFS_USE_EXTENSION_FILTER_KEY));
		extFilterText.setText(prefs.getString(PREFS_EXTENSION_FILTER_KEY));
		loadFileList(targetFileListViewer, PREFS_TARGET_FILES_KEY, PREFS_TARGET_EXCLUDED_FILES_KEY);
		loadFileList(storageFileListViewer, PREFS_SOURCE_FILES_KEY, PREFS_SOURCE_EXCLUDED_FILES_KEY);

		updateContentsEnabled();
	}

	private void loadFileList(FileDropListViewer viewer, String filesKey, String excludedFilesKey) {
		if (prefs.getString(filesKey).isEmpty()) return;
		Set<String> excludedPaths = new HashSet<String>();
		if (!prefs.getString(excludedFilesKey).isEmpty()) {
			excludedPaths.addAll(Arrays.asList(prefs.getString(excludedFilesKey).split(File.pathSeparator)));
		}
		for (String path : prefs.getString(filesKey).split(File.pathSeparator)) {
			String rawPath = path.endsWith("//") ? path.substring(0, path.length() - 2) : path; //$NON-NLS-1$
			viewer.addFile(path, excludedPaths.contains(rawPath));
		}
	}

	void activated() {
		frame.setPageTitle(messages.getString("FileEntrySelectPage.PAGE_TITLE"));
		frame.setPageDescription(messages.getString("FileEntrySelectPage.PAGE_DESCRIPTION"));
		frame.setContent(rootComp);
		frame.setPreviousButtonEnabled(false);
		frame.setNextButtonEnabled(true);
	}

	void hiddened() {
		PreferenceStore prefs = frame.getPreferences();
		prefs.setValue(PREFS_SAME_TARGET_KEY, sameTargetCheck.getSelection());
		prefs.setValue(PREFS_EXCLUDE_TARGET_KEY, excludeTargetCheck.getSelection());
		prefs.setValue(PREFS_EXCLUDE_SAME_FOLDER_KEY, excludeSameFolderCheck.getSelection());
		prefs.setValue(PREFS_USE_EXTENSION_FILTER_KEY, extFilterCheck.getSelection());
		prefs.setValue(PREFS_EXTENSION_FILTER_KEY, extFilterText.getText());
		if (prefs.getBoolean(PREFS_TARGET_FILES_KEY + ".save")) { //$NON-NLS-1$
			prefs.setValue(PREFS_TARGET_FILES_KEY, fileEntryListToText(targetFileListViewer.getAllExtPathList()));
			prefs.setValue(PREFS_TARGET_EXCLUDED_FILES_KEY, fileEntryListToText(targetFileListViewer.getExcludedPathList()));
		}
		if (prefs.getBoolean(PREFS_SOURCE_FILES_KEY + ".save")) { //$NON-NLS-1$
			prefs.setValue(PREFS_SOURCE_FILES_KEY, fileEntryListToText(storageFileListViewer.getAllExtPathList()));
			prefs.setValue(PREFS_SOURCE_EXCLUDED_FILES_KEY, fileEntryListToText(storageFileListViewer.getExcludedPathList()));
		}
	}

	void nextRequested() {
		frame.setActivePage(frame.getPage(PackageSelectPage.class));
	}

	void previousRequested() {

	}

	@Override
	void dispose() {
		targetFileListViewer.dispose();
		storageFileListViewer.dispose();
	}

	List<String> getExtTargetFileList() {
		return targetFileListViewer.getExtPathList();
	}

	List<String> getExtStorageFileList() {
		return sameTargetCheck.getSelection() ?
				getExtTargetFileList() :
				storageFileListViewer.getExtPathList();
	}

	/**
	 * 検出対象にも含まれるファイルを探索先から除くかどうか。検出対象をそのまま探索先にするときは、常にfalseになる。
	 */
	boolean isExcludeTargetFromStorage() {
		return !sameTargetCheck.getSelection() && excludeTargetCheck.getSelection();
	}

	/**
	 * 同じフォルダー内の画像どうしを、類似として検出しないかどうか。
	 */
	boolean isExcludeSameFolder() {
		return excludeSameFolderCheck.getSelection();
	}

	PathFilter getPathFilter() {
		if (extFilterCheck.getSelection()) {
			final Pattern pattern = Pattern.compile(extFilterText.getText());
			return new PathFilter() {
				@Override
				public boolean accept(String path) {
					return pattern.matcher(path).matches();
				}
			};
		} else {
			return PathFilter.DEFAULT;
		}
	}

	private void updateContentsEnabled() {
		storageFileListViewer.setEnabled(!sameTargetCheck.getSelection());
		excludeTargetCheck.setEnabled(!sameTargetCheck.getSelection());
		extFilterText.setEnabled(extFilterCheck.getSelection());
	}

	private String fileEntryListToText(List<String> filePathList) {
		StringBuilder sb = new StringBuilder();
		boolean first = true;
		for (String filePath : filePathList) {
			if (first) first = false; else sb.append(File.pathSeparatorChar);
			sb.append(filePath);
		}
		return sb.toString();
	}

	private final SelectionListener UPDATE_CONTENTS_ENABLED = new SelectionAdapter() {
		@Override
		public void widgetSelected(SelectionEvent event) {
			updateContentsEnabled();
		}
	};
}
