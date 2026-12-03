package com.artifex.mupdf.viewer;

import com.artifex.mupdf.fitz.SeekableInputStream;

import android.annotation.TargetApi;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;
import android.content.ContentResolver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface.OnCancelListener;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RectShape;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.Handler;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.KeyEvent;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.Animation;
import android.view.animation.TranslateAnimation;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewAnimator;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.artifex.mupdf.fitz.Cookie;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.io.FileNotFoundException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;

public class DocumentActivity extends Activity
{
	private final String APP = "MuPDF";

	/* The core rendering instance */
	enum TopBarMode {Main, Search, More};

	private final float EXCLUSION_HEIGHT_FACTOR = 2.0f;

	private final int    OUTLINE_REQUEST=0;
	private MuPDFCore    core;
	private File convertedDocumentFile;
	private FileSeekableInputStream convertedDocumentStream;
	private Uri mSourceUri;
	private String mSourceMimeType;
	private long mSourceSize = -1;
	private String       mDocTitle;
	private String       mDocKey;
	private ReaderView   mDocView;
	private View         mButtonsView;
	private boolean      mButtonsVisible;
	private EditText     mPasswordView;
	private TextView     mDocNameView;
	private SeekBar      mPageSlider;
	private int          mPageSliderRes;
	private TextView     mPageNumberView;
	private ImageButton  mSearchButton;
	private ImageButton  mOutlineButton;
	private ImageButton  mShareButton;
	private ImageButton  mDarkModeButton;
		private ImageButton  mScrollModeButton;
	private ViewAnimator mTopBarSwitcher;
	private LinearLayout mTopBar;
	private LinearLayout mActionBar;
	private LinearLayout mSearchBar;
	private LinearLayout mBottomBar;
	private ImageButton  mLinkButton;
	private TopBarMode   mTopBarMode = TopBarMode.Main;
	private ImageButton  mSearchBack;
	private ImageButton  mSearchFwd;
	private ImageButton  mSearchClose;
	private EditText     mSearchText;
	private SearchTask   mSearchTask;
	private AlertDialog.Builder mAlertBuilder;
	private boolean    mLinkHighlight = false;
	private final Handler mHandler = new Handler();
	private boolean mAlertsActive= false;
	private AlertDialog mAlertDialog;
	private ArrayList<OutlineActivity.Item> mFlatOutline;
	private boolean mReturnToLibraryActivity = false;
	private boolean mDarkMode;
	private boolean mSpreadsheetDocument;
	private ReaderAppearance mAppearance = new ReaderAppearance();
	private View mNightLightOverlay;
	private RelativeLayout mRootLayout;

	protected int mDisplayDPI;
	private int mLayoutEM = 10;
	private int mLayoutW = 312;
	private int mLayoutH = 504;

	private enum ConvertedFormat {CSV, TEXT, HTML, EPUB, FICTIONBOOK, XLSX}
	private static final int SPREADSHEET_LAYOUT_WIDTH = 2400;
	private static final int SPREADSHEET_LAYOUT_HEIGHT = 20000;

	protected Insets systemInsets = Insets.NONE;

	protected View mLayoutButton;
	private ActionMode mTextSelectionActionMode;
	private final ActionMode.Callback mTextSelectionActionModeCallback = new ActionMode.Callback() {
		@Override
		public boolean onCreateActionMode(ActionMode mode, Menu menu) {
			menu.add(Menu.NONE, android.R.id.copy, Menu.NONE, android.R.string.copy)
					.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
			return true;
		}

		@Override
		public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
			return false;
		}

		@Override
		public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
			if (item.getItemId() != android.R.id.copy)
				return false;

			String text = mDocView.getSelectedText();
			ClipboardManager clipboard = (ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
			if (text != null && clipboard != null)
				clipboard.setPrimaryClip(ClipData.newPlainText(getString(android.R.string.copy), text));
			mode.finish();
			return true;
		}

		@Override
		public void onDestroyActionMode(ActionMode mode) {
			mTextSelectionActionMode = null;
			if (mDocView != null)
				mDocView.clearTextSelection();
		}
	};

	@TargetApi(Build.VERSION_CODES.M)
	private ActionMode.Callback getFloatingTextSelectionActionModeCallback() {
		return new ActionMode.Callback2() {
			@Override
			public boolean onCreateActionMode(ActionMode mode, Menu menu) {
				return mTextSelectionActionModeCallback.onCreateActionMode(mode, menu);
			}

			@Override
			public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
				return mTextSelectionActionModeCallback.onPrepareActionMode(mode, menu);
			}

			@Override
			public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
				return mTextSelectionActionModeCallback.onActionItemClicked(mode, item);
			}

			@Override
			public void onDestroyActionMode(ActionMode mode) {
				mTextSelectionActionModeCallback.onDestroyActionMode(mode);
			}

			@Override
			public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
				if (!mDocView.getTextSelectionBounds(outRect))
					outRect.set(0, 0, view.getWidth(), view.getHeight());
			}
		};
	}

	private String toHex(byte[] digest) {
		StringBuilder builder = new StringBuilder(2 * digest.length);
		for (byte b : digest)
			builder.append(String.format("%02x", b));
		return builder.toString();
	}

        private MuPDFCore openBuffer(byte buffer[], String magic)
        {
                try
                {
                        core = new MuPDFCore(buffer, magic);
                }
                catch (Exception e)
                {
                        Log.e(APP, "Error opening document buffer: " + e);
                        return null;
                }
                return core;
	}

	private MuPDFCore openStream(SeekableInputStream stm, String magic)
	{
		try
		{
			core = new MuPDFCore(stm, magic);
		}
		catch (Exception e)
		{
			Log.e(APP, "Error opening document stream: " + e);
			return null;
		}
		return core;
	}

	private MuPDFCore openCore(Uri uri, long size, String mimetype) throws IOException {
		ContentResolver cr = getContentResolver();

		Log.i(APP, "Opening document " + uri);

		if (isCsvDocument(mimetype, mDocTitle))
			return openConvertedDocument(uri, cr, ConvertedFormat.CSV);
		if (isXlsxDocument(mimetype, mDocTitle))
			return openConvertedDocument(uri, cr, ConvertedFormat.XLSX);
		if (isPlainTextDocument(mimetype, mDocTitle))
			return openConvertedDocument(uri, cr, ConvertedFormat.TEXT);
		if (isHtmlDocument(mimetype, mDocTitle))
			return openConvertedDocument(uri, cr, ConvertedFormat.HTML);
		if (isEpubDocument(mimetype, mDocTitle))
			return openConvertedDocument(uri, cr, ConvertedFormat.EPUB);
		if (isFictionBookDocument(mimetype, mDocTitle))
			return openConvertedDocument(uri, cr, ConvertedFormat.FICTIONBOOK);

		InputStream is = cr.openInputStream(uri);
		byte[] buf = null;
		int used = -1;
		try {
			final int limit = 8 * 1024 * 1024;
			if (size < 0) { // size is unknown
				buf = new byte[limit];
				used = is.read(buf);
				boolean atEOF = is.read() == -1;
				if (used < 0 || (used == limit && !atEOF)) // no or partial data
					buf = null;
			} else if (size <= limit) { // size is known and below limit
				buf = new byte[(int) size];
				used = is.read(buf);
				if (used < 0 || used < size) // no or partial data
					buf = null;
			}
			if (buf != null && buf.length != used) {
				byte[] newbuf = new byte[used];
				System.arraycopy(buf, 0, newbuf, 0, used);
				buf = newbuf;
			}
		} catch (OutOfMemoryError e) {
			buf = null;
		} finally {
			is.close();
		}

		if (buf != null) {
			Log.i(APP, "  Opening document from memory buffer of size " + buf.length);
			return openBuffer(buf, mimetype);
		} else {
			Log.i(APP, "  Opening document from stream");
			return openStream(new ContentInputStream(cr, uri, size), mimetype);
		}
	}

	private boolean isCsvDocument(String mimetype, String filename) {
		String type = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return type.equals("text/csv")
				|| type.equals("text/comma-separated-values")
				|| type.equals("text/x-csv")
				|| type.equals("application/csv")
				|| type.equals("application/x-csv")
				|| name.endsWith(".csv");
	}

	private boolean isXlsxDocument(String mimetype, String filename) {
		String type = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return type.equals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
				|| name.endsWith(".xlsx");
	}

	private boolean isPlainTextDocument(String mimetype, String filename) {
		String type = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return type.equals("text/plain") || name.endsWith(".txt");
	}

	private boolean isHtmlDocument(String mimetype, String filename) {
		String type = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return type.equals("text/html") || name.endsWith(".html") || name.endsWith(".htm");
	}

	private boolean isEpubDocument(String mimetype, String filename) {
		String type = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return type.equals("application/epub+zip") || name.endsWith(".epub");
	}

	private boolean isFictionBookDocument(String mimetype, String filename) {
		String type = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return type.equals("application/x-fictionbook") || name.endsWith(".fb2");
	}

	private MuPDFCore openConvertedDocument(Uri uri, ContentResolver resolver,
			ConvertedFormat format) throws IOException {
		String extension = format == ConvertedFormat.EPUB ? ".epub"
				: format == ConvertedFormat.FICTIONBOOK ? ".fb2" : ".html";
		File convertedFile = File.createTempFile("clapdf-converted-", extension, getCacheDir());
		FileSeekableInputStream convertedStream = null;
		boolean opened = false;
		try {
			try (InputStream input = resolver.openInputStream(uri);
				 OutputStream output = new FileOutputStream(convertedFile)) {
				if (input == null)
					throw new IOException("Unable to open document input stream");
				switch (format) {
				case CSV:
					TextDocumentConverter.convertCsv(input, output, getReaderCss());
					break;
				case TEXT:
					TextDocumentConverter.convertText(input, output, getReaderCss());
					break;
				case HTML:
					TextDocumentConverter.convertHtml(input, output, getReaderCss());
					break;
				case EPUB:
					EpubStyler.rewrite(this, input, output, mAppearance);
					break;
				case FICTIONBOOK:
					TextDocumentConverter.injectFictionBookCss(input, output, getReaderCss());
					break;
				case XLSX:
					SpreadsheetDocumentConverter.convertXlsx(
							this, input, output, getReaderCss());
					break;
				}
			}

			convertedStream = new FileSeekableInputStream(convertedFile);
			String magic = format == ConvertedFormat.EPUB ? "application/epub+zip"
					: format == ConvertedFormat.FICTIONBOOK ? "application/x-fictionbook" : "text/html";
			MuPDFCore convertedCore = openStream(convertedStream, magic);
			if (convertedCore == null)
				throw new IOException("Unable to open converted document");

			convertedDocumentFile = convertedFile;
			convertedDocumentStream = convertedStream;
			opened = true;
			return convertedCore;
		} finally {
			if (!opened) {
				if (convertedStream != null) {
					try {
						convertedStream.close();
					} catch (IOException e) {
						Log.e(APP, "Unable to close converted document stream", e);
					}
				}
				if (!convertedFile.delete())
					Log.w(APP, "Unable to delete temporary converted document " + convertedFile);
			}
		}
	}

	private boolean isSpreadsheetDocument(String mimetype, String filename) {
		String type = mimetype == null ? "" : mimetype.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return isCsvDocument(type, name)
				|| type.equals("application/vnd.ms-excel")
				|| name.endsWith(".xlsx") || name.endsWith(".xls");
	}

	private String getReaderCss() throws IOException {
		String fontUrl = null;
		String fontFile = mAppearance.fontFile();
		if (fontFile != null) {
			File fontDirectory = new File(getCacheDir(), "reader-fonts");
			if (!fontDirectory.isDirectory() && !fontDirectory.mkdirs())
				throw new IOException("Unable to create reader font directory");
			File cachedFont = new File(fontDirectory, fontFile);
			if (!cachedFont.isFile() || cachedFont.length() == 0) {
				try (InputStream input = getAssets().open("fonts/" + fontFile);
					 OutputStream output = new FileOutputStream(cachedFont)) {
					copyStream(input, output);
				}
			}
			fontUrl = cachedFont.toURI().toASCIIString();
		}
		return mAppearance.css(fontUrl);
	}

	private void copyStream(InputStream input, OutputStream output) throws IOException {
		byte[] buffer = new byte[8192];
		int count;
		while ((count = input.read(buffer)) != -1)
			output.write(buffer, 0, count);
	}

	private void showCannotOpenDialog(String reason) {
		Resources res = getResources();
		AlertDialog alert = mAlertBuilder.create();
		setTitle(String.format(Locale.ROOT, res.getString(R.string.cannot_open_document_Reason), reason));
		alert.setButton(AlertDialog.BUTTON_POSITIVE, getString(R.string.dismiss),
				new DialogInterface.OnClickListener() {
					public void onClick(DialogInterface dialog, int which) {
						finish();
					}
				});
		alert.show();
	}

	/** Called when the activity is first created. */
	@Override
	public void onCreate(final Bundle savedInstanceState)
	{
		super.onCreate(savedInstanceState);

		requestWindowFeature(Window.FEATURE_NO_TITLE);
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

		DisplayMetrics metrics = new DisplayMetrics();
		getWindowManager().getDefaultDisplay().getMetrics(metrics);
		mDisplayDPI = (int)metrics.densityDpi;

		mAlertBuilder = new AlertDialog.Builder(this);

		if (core == null) {
			if (savedInstanceState != null && savedInstanceState.containsKey("DocTitle")) {
				mDocTitle = savedInstanceState.getString("DocTitle");
			}
		}
		if (core == null) {
			Intent intent = getIntent();
			SeekableInputStream file;

			mReturnToLibraryActivity = intent.getIntExtra(getComponentName().getPackageName() + ".ReturnToLibraryActivity", 0) != 0;

			if (Intent.ACTION_VIEW.equals(intent.getAction())) {
				Uri uri = intent.getData();
				String mimetype = getIntent().getType();

				if (uri == null)  {
					showCannotOpenDialog("No document uri to open");
					return;
				}

				mDocKey = uri.toString();

				Log.i(APP, "OPEN URI " + uri.toString());
				Log.i(APP, "  MAGIC (Intent) " + mimetype);

				mDocTitle = null;
				long size = -1;
				Cursor cursor = null;

				try {
					cursor = getContentResolver().query(uri, null, null, null, null);
					if (cursor != null && cursor.moveToFirst()) {
						int idx;

						idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
						if (idx >= 0 && cursor.getType(idx) == Cursor.FIELD_TYPE_STRING)
							mDocTitle = cursor.getString(idx);

						idx = cursor.getColumnIndex(OpenableColumns.SIZE);
						if (idx >= 0 && cursor.getType(idx) == Cursor.FIELD_TYPE_INTEGER)
							size = cursor.getLong(idx);

						if (size == 0)
							size = -1;
					}
				} catch (Exception x) {
					// Ignore any exception and depend on default values for title
					// and size (unless one was decoded
				} finally {
					if (cursor != null)
						cursor.close();
				}

				Log.i(APP, "  NAME " + mDocTitle);
				Log.i(APP, "  SIZE " + size);

				if (mimetype == null || mimetype.equals("application/octet-stream")) {
					mimetype = getContentResolver().getType(uri);
					Log.i(APP, "  MAGIC (Resolved) " + mimetype);
				}
				if (mimetype == null || mimetype.equals("application/octet-stream")) {
					mimetype = mDocTitle;
					Log.i(APP, "  MAGIC (Filename) " + mimetype);
				}
				mSourceUri = uri;
				mSourceMimeType = mimetype;
				mSourceSize = size;
				mSpreadsheetDocument = isSpreadsheetDocument(mimetype, mDocTitle);
				mAppearance = ReaderAppearance.fromPreferences(
						getPreferences(Context.MODE_PRIVATE), mDocKey);
				mLayoutEM = mAppearance.textSize;

				try {
					core = openCore(uri, size, mimetype);
					SearchTaskResult.set(null);
				} catch (Exception x) {
					showCannotOpenDialog(x.toString());
					return;
				}
			}
			if (core != null && core.needsPassword()) {
				requestPassword(savedInstanceState);
				return;
			}
			if (core != null && core.countPages() == 0)
			{
				core = null;
			}
		}
		if (core == null)
		{
			AlertDialog alert = mAlertBuilder.create();
			alert.setTitle(R.string.cannot_open_document);
			alert.setButton(AlertDialog.BUTTON_POSITIVE, getString(R.string.dismiss),
					new DialogInterface.OnClickListener() {
						public void onClick(DialogInterface dialog, int which) {
							finish();
						}
					});
			alert.setOnCancelListener(new OnCancelListener() {
				@Override
				public void onCancel(DialogInterface dialog) {
					finish();
				}
			});
			alert.show();
			return;
		}

		createUI(savedInstanceState);
	}

	public void requestPassword(final Bundle savedInstanceState) {
		mPasswordView = new EditText(this);
		mPasswordView.setInputType(EditorInfo.TYPE_TEXT_VARIATION_PASSWORD);
		mPasswordView.setTransformationMethod(new PasswordTransformationMethod());

		AlertDialog alert = mAlertBuilder.create();
		alert.setTitle(R.string.enter_password);
		alert.setView(mPasswordView);
		alert.setButton(AlertDialog.BUTTON_POSITIVE, getString(R.string.okay),
				new DialogInterface.OnClickListener() {
					public void onClick(DialogInterface dialog, int which) {
						if (core.authenticatePassword(mPasswordView.getText().toString())) {
							createUI(savedInstanceState);
						} else {
							requestPassword(savedInstanceState);
						}
					}
				});
		alert.setButton(AlertDialog.BUTTON_NEGATIVE, getString(R.string.cancel),
				new DialogInterface.OnClickListener() {

			public void onClick(DialogInterface dialog, int which) {
				finish();
			}
		});
		alert.show();
	}

	public void relayoutDocument() {
		int loc = core.layout(mDocView.mCurrent, mLayoutW, mLayoutH, mLayoutEM);
		mFlatOutline = null;
		mDocView.mHistory.clear();
		mDocView.refresh();
		mDocView.setDisplayedViewIndex(loc);
	}

	protected void applyInsets(WindowInsets windowInsets) {
		systemInsets = Insets.NONE;
		Insets systemBarInsets = windowInsets.getInsets(WindowInsets.Type.systemBars());
		systemInsets = Insets.max(systemInsets, systemBarInsets);
		Insets cutoutInsets = windowInsets.getInsets(WindowInsets.Type.displayCutout());
		systemInsets = Insets.max(systemInsets, cutoutInsets);
		mTopBar.setPadding(0, systemInsets.top, 0, 0);
		mBottomBar.setPadding(0, 0, 0, systemInsets.bottom);
	}

	public void createUI(Bundle savedInstanceState) {
		if (core == null)
			return;
		mLayoutEM = mAppearance.textSize;
		if (mSpreadsheetDocument) {
			mLayoutW = SPREADSHEET_LAYOUT_WIDTH;
			mLayoutH = SPREADSHEET_LAYOUT_HEIGHT;
			if (core.isReflowable())
				core.layout(0, mLayoutW, mLayoutH, mLayoutEM);
		}

		// Now create the UI.
		// First create the document view
		mDocView = new ReaderView(this) {
			@Override
			protected void onMoveToChild(int i) {
				if (core == null)
					return;

				mPageNumberView.setText(String.format(Locale.ROOT, "%d / %d", i + 1, core.countPages()));
				mPageSlider.setMax((core.countPages() - 1) * mPageSliderRes);
				mPageSlider.setProgress(i * mPageSliderRes);
				super.onMoveToChild(i);
			}

			@Override
			protected void onTapMainDocArea() {
				if (!mButtonsVisible) {
					showButtons();
				} else {
					if (mTopBarMode == TopBarMode.Main)
						hideButtons();
				}
			}

			@Override
			protected void onDocMotion() {
				hideButtons();
			}

			@Override
			public void onSizeChanged(int w, int h, int oldw, int oldh) {
				if (core.isReflowable()) {
					if (!mSpreadsheetDocument) {
						mLayoutW = w * 72 / mDisplayDPI;
						mLayoutH = h * 72 / mDisplayDPI;
					}
					relayoutDocument();
				} else {
					refresh();
				}
			}
		};
		mDocView.setAdapter(new PageAdapter(this, core));
		mDocView.setTextSelectionListener(new ReaderView.TextSelectionListener() {
			@Override
			public void onTextSelectionChanged(boolean hasSelection) {
				if (hasSelection) {
					if (mTextSelectionActionMode == null) {
						if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
							mTextSelectionActionMode = mDocView.startActionMode(
									getFloatingTextSelectionActionModeCallback(), ActionMode.TYPE_FLOATING);
						if (mTextSelectionActionMode == null)
							mTextSelectionActionMode = startActionMode(mTextSelectionActionModeCallback);
					} else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
						mTextSelectionActionMode.invalidateContentRect();
					}
				} else if (mTextSelectionActionMode != null) {
					mTextSelectionActionMode.finish();
				}
			}
		});

		mSearchTask = createSearchTask();

		// Make the buttons overlay, and store all its
		// controls in variables
		makeButtonsView();

		// Set up the page slider
		int smax = Math.max(core.countPages()-1,1);
		mPageSliderRes = ((10 + smax - 1)/smax) * 2;

		// Set the file-name text
		String docTitle = core.getTitle();
		if (docTitle != null)
			mDocNameView.setText(docTitle);
		else
			mDocNameView.setText(mDocTitle);

		// Activate the seekbar
		mPageSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			public void onStopTrackingTouch(SeekBar seekBar) {
				mDocView.pushHistory();
				mDocView.setDisplayedViewIndex((seekBar.getProgress()+mPageSliderRes/2)/mPageSliderRes);
			}

			public void onStartTrackingTouch(SeekBar seekBar) {}

			public void onProgressChanged(SeekBar seekBar, int progress,
					boolean fromUser) {
				updatePageNumView((progress+mPageSliderRes/2)/mPageSliderRes);
			}
		});

		if (isPdfDocument(mSourceMimeType, mDocTitle) && mSourceUri != null) {
			mShareButton.setVisibility(View.VISIBLE);
			mShareButton.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					showShareAndPrintActions();
				}
			});
		}

		// Activate the search-preparing button
		mSearchButton.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				searchModeOn();
			}
		});

		mSearchClose.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				searchModeOff();
			}
		});

		// Search invoking buttons are disabled while there is no text specified
		mSearchBack.setEnabled(false);
		mSearchFwd.setEnabled(false);
		mSearchBack.setColorFilter(Color.argb(255, 128, 128, 128));
		mSearchFwd.setColorFilter(Color.argb(255, 128, 128, 128));

		// React to interaction with the text widget
		mSearchText.addTextChangedListener(new TextWatcher() {

			public void afterTextChanged(Editable s) {
				boolean haveText = s.toString().length() > 0;
				setButtonEnabled(mSearchBack, haveText);
				setButtonEnabled(mSearchFwd, haveText);

				// Remove any previous search results
				if (SearchTaskResult.get() != null && !mSearchText.getText().toString().equals(SearchTaskResult.get().txt)) {
					SearchTaskResult.set(null);
					mDocView.resetupChildren();
				}
			}
			public void beforeTextChanged(CharSequence s, int start, int count,
					int after) {}
			public void onTextChanged(CharSequence s, int start, int before,
					int count) {}
		});

		//React to Done button on keyboard
		mSearchText.setOnEditorActionListener(new TextView.OnEditorActionListener() {
			public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
				if (actionId == EditorInfo.IME_ACTION_DONE)
					search(1);
				return false;
			}
		});

		mSearchText.setOnKeyListener(new View.OnKeyListener() {
			public boolean onKey(View v, int keyCode, KeyEvent event) {
				if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_ENTER)
					search(1);
				return false;
			}
		});

		// Activate search invoking buttons
		mSearchBack.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				search(-1);
			}
		});
		mSearchFwd.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				search(1);
			}
		});

		mLinkButton.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				setLinkHighlight(!mLinkHighlight);
			}
		});

		mDarkModeButton.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				setDarkMode(!mDarkMode);
			}
		});

		mScrollModeButton.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				showScrollModeDialog();
			}
		});

		mLayoutButton.setVisibility(View.VISIBLE);
		mLayoutButton.setContentDescription(getString(R.string.reader_appearance));
		if (!core.isReflowable())
			((ImageButton)mLayoutButton).setImageResource(R.drawable.ic_invert_colors_white_24dp);
		mLayoutButton.setOnClickListener(new View.OnClickListener() {
			public void onClick(View v) {
				showLayoutDialog();
			}
		});

		if (core.hasOutline()) {
			mOutlineButton.setOnClickListener(new View.OnClickListener() {
				public void onClick(View v) {
					boolean outlineTruncated = false;
					if (mFlatOutline == null)
					{
						mFlatOutline = core.getOutline();
						outlineTruncated = core.wasOutlineTruncated();
					}
					if (mFlatOutline != null) {
						Intent intent = new Intent(DocumentActivity.this, OutlineActivity.class);
						Bundle bundle = new Bundle();
						bundle.putInt("POSITION", mDocView.getDisplayedViewIndex());
						bundle.putSerializable("OUTLINE", mFlatOutline);
						intent.putExtra("PALLETBUNDLE", Pallet.sendBundle(bundle));
						startActivityForResult(intent, OUTLINE_REQUEST);
						if (outlineTruncated)
							Toast.makeText(DocumentActivity.this, "Outline too large, truncated", Toast.LENGTH_SHORT).show();
					}
				}
			});
		} else {
			mOutlineButton.setVisibility(View.GONE);
		}

		// Reenstate last state if it was recorded
		SharedPreferences prefs = getPreferences(Context.MODE_PRIVATE);
		applyReaderTheme(mAppearance.pageTheme);
		applyScreenBrightness();
		setNightLightEnabled(mAppearance.nightLight);
		String savedScrollMode = prefs.getString("scrollMode" + mDocKey,
				(mSpreadsheetDocument ? ReaderView.ScrollMode.Continuous
						: ReaderView.ScrollMode.Horizontal).name());
		ReaderView.ScrollMode scrollMode;
		if ("Vertical".equals(savedScrollMode) || "VerticalContinuous".equals(savedScrollMode))
			scrollMode = ReaderView.ScrollMode.Vertical;
		else if ("Continuous".equals(savedScrollMode))
			scrollMode = ReaderView.ScrollMode.Continuous;
		else
			scrollMode = ReaderView.ScrollMode.Horizontal;
		mDocView.setScrollMode(scrollMode);
		mDocView.setDisplayedViewIndex(prefs.getInt("page"+mDocKey, 0));

		if (savedInstanceState == null || !savedInstanceState.getBoolean("ButtonsHidden", false))
			showButtons();

		if(savedInstanceState != null && savedInstanceState.getBoolean("SearchMode", false))
			searchModeOn();

		mTopBar.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
			public WindowInsets onApplyWindowInsets(View v, WindowInsets windowInsets)
			{
				applyInsets(windowInsets);
				return WindowInsets.CONSUMED;
			}
		});

		if (Build.VERSION.SDK_INT >= 29)
			mBottomBar.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
				public void onLayoutChange(View v, int left, int top, int right, int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom) {
					View parent = (View) v.getParent();
					android.graphics.Rect exclusion;

					exclusion = new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight());
					v.setSystemGestureExclusionRects(Collections.singletonList(exclusion));

					int extended_top = parent.getHeight() - (int) (EXCLUSION_HEIGHT_FACTOR * v.getHeight());
					exclusion = new android.graphics.Rect(0, extended_top, parent.getWidth(), parent.getHeight());
					parent.setSystemGestureExclusionRects(Collections.singletonList(exclusion));
				}
			});

		// Stick the document view and the buttons overlay into a parent view
		mRootLayout = new RelativeLayout(this);
		mRootLayout.setBackgroundColor(getReaderThemeBackground());
		mNightLightOverlay = new View(this);
		mNightLightOverlay.setBackgroundColor(Color.argb(0x33, 0xFF, 0x98, 0x00));
		mNightLightOverlay.setClickable(false);
		mNightLightOverlay.setFocusable(false);
		mNightLightOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		mNightLightOverlay.setVisibility(mAppearance.nightLight ? View.VISIBLE : View.GONE);
		mRootLayout.addView(mDocView);
		mRootLayout.addView(mNightLightOverlay);
		mRootLayout.addView(mButtonsView);
		setContentView(mRootLayout);
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		switch (requestCode) {
		case OUTLINE_REQUEST:
			if (resultCode >= RESULT_FIRST_USER && mDocView != null) {
				mDocView.pushHistory();
				mDocView.setDisplayedViewIndex(resultCode-RESULT_FIRST_USER);
			}
			break;
		}
		super.onActivityResult(requestCode, resultCode, data);
	}

	@Override
	protected void onSaveInstanceState(Bundle outState) {
		super.onSaveInstanceState(outState);

		if (mDocKey != null && mDocView != null) {
			if (mDocTitle != null)
				outState.putString("DocTitle", mDocTitle);

			// Store current page in the prefs against the file name,
			// so that we can pick it up each time the file is loaded
			// Other info is needed only for screen-orientation change,
			// so it can go in the bundle
			SharedPreferences prefs = getPreferences(Context.MODE_PRIVATE);
			SharedPreferences.Editor edit = prefs.edit();
			edit.putInt("page"+mDocKey, mDocView.getDisplayedViewIndex());
			edit.apply();
		}

		if (!mButtonsVisible)
			outState.putBoolean("ButtonsHidden", true);

		if (mTopBarMode == TopBarMode.Search)
			outState.putBoolean("SearchMode", true);
	}

	@Override
	protected void onPause() {
		super.onPause();

		if (mSearchTask != null)
			mSearchTask.stop();

		if (mDocKey != null && mDocView != null) {
			SharedPreferences prefs = getPreferences(Context.MODE_PRIVATE);
			SharedPreferences.Editor edit = prefs.edit();
			edit.putInt("page"+mDocKey, mDocView.getDisplayedViewIndex());
			edit.apply();
		}
	}

	public void onDestroy()
	{
		if (mDocView != null) {
			mDocView.applyToChildren(new ReaderView.ViewMapper() {
				@Override
				public void applyToView(View view) {
					((PageView)view).releaseBitmaps();
				}
			});
		}
		if (core != null)
			core.onDestroy();
		core = null;
		if (convertedDocumentStream != null) {
			try {
				convertedDocumentStream.close();
			} catch (IOException e) {
				Log.e(APP, "Unable to close converted document stream", e);
			}
			convertedDocumentStream = null;
		}
		if (convertedDocumentFile != null) {
			if (!convertedDocumentFile.delete())
				Log.w(APP, "Unable to delete temporary converted document " + convertedDocumentFile);
			convertedDocumentFile = null;
		}
		super.onDestroy();
	}

	private void setButtonEnabled(ImageButton button, boolean enabled) {
		button.setEnabled(enabled);
		button.setColorFilter(enabled ? Color.argb(255, 255, 255, 255) : Color.argb(255, 128, 128, 128));
	}

	private void setLinkHighlight(boolean highlight) {
		mLinkHighlight = highlight;
		// LINK_COLOR tint
		mLinkButton.setColorFilter(highlight ? Color.argb(0xFF, 0x00, 0x66, 0xCC) : Color.argb(0xFF, 255, 255, 255));
		// Inform pages of the change.
		mDocView.setLinksEnabled(highlight);
	}

	private void setDarkMode(boolean enabled) {
		applyReaderTheme(enabled ? ReaderAppearance.THEME_NIGHT : ReaderAppearance.THEME_DAY);
	}

	private void applyReaderTheme(int pageTheme) {
		mAppearance.pageTheme = pageTheme;
		mDarkMode = pageTheme == ReaderAppearance.THEME_NIGHT;
		if (mDarkModeButton != null)
			mDarkModeButton.setContentDescription(getString(
					mDarkMode ? R.string.disable_dark_mode : R.string.enable_dark_mode));
		if (mDocView != null && mDocView.getAdapter() != null) {
			((PageAdapter)mDocView.getAdapter()).setPageTheme(pageTheme);
			mDocView.applyToChildren(new ReaderView.ViewMapper() {
				@Override
				public void applyToView(View view) {
					((PageView)view).setPageTheme(pageTheme);
				}
			});
		}
		if (mRootLayout != null)
			mRootLayout.setBackgroundColor(getReaderThemeBackground());
		saveReaderAppearance();
	}

	private int getReaderThemeBackground() {
		switch (mAppearance.pageTheme) {
		case ReaderAppearance.THEME_SEPIA:
			return Color.rgb(0xF4, 0xEC, 0xD8);
		case ReaderAppearance.THEME_NIGHT:
			return Color.rgb(0x1C, 0x1C, 0x1E);
		default:
			return Color.WHITE;
		}
	}

	private void setScreenBrightness(int brightness) {
		mAppearance.brightness = brightness;
		applyScreenBrightness();
		saveReaderAppearance();
	}

	private void applyScreenBrightness() {
		WindowManager.LayoutParams attributes = getWindow().getAttributes();
		attributes.screenBrightness = mAppearance.brightness < 0
				? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
				: mAppearance.brightness / 100.0f;
		getWindow().setAttributes(attributes);
	}

	private void setNightLightEnabled(boolean enabled) {
		mAppearance.nightLight = enabled;
		if (mNightLightOverlay != null)
			mNightLightOverlay.setVisibility(enabled ? View.VISIBLE : View.GONE);
		saveReaderAppearance();
	}

	private void saveReaderAppearance() {
		if (mDocKey != null)
			mAppearance.save(getPreferences(Context.MODE_PRIVATE), mDocKey);
	}

	private boolean reloadDocumentForAppearance() {
		if (!core.isReflowable())
			return false;

		int oldPageCount = core.countPages();
		int oldPage = mDocView.getDisplayedViewIndex();
		float readingProgress = oldPageCount <= 1 ? 0
				: oldPage / (float)(oldPageCount - 1);
		PageAdapter oldAdapter = (PageAdapter)mDocView.getAdapter();
		MuPDFCore oldCore = core;
		FileSeekableInputStream oldStream = convertedDocumentStream;
		File oldFile = convertedDocumentFile;
		if (mSearchTask != null)
			mSearchTask.stop();

		mDocView.refresh();
		convertedDocumentStream = null;
		convertedDocumentFile = null;
		core = null;
		try {
			MuPDFCore replacement = openCore(mSourceUri, mSourceSize, mSourceMimeType);
			if (replacement == null || replacement.needsPassword())
				throw new IOException("Unable to reopen document with the selected appearance");

			core = replacement;
			PageAdapter replacementAdapter = new PageAdapter(this, replacement);
			replacementAdapter.setPageTheme(mAppearance.pageTheme);
			mDocView.setAdapter(replacementAdapter);
			if (replacement.isReflowable())
				replacement.layout(0, mLayoutW, mLayoutH, mLayoutEM);
			mDocView.refresh();
			int page = Math.round(readingProgress * Math.max(0, replacement.countPages() - 1));
			mDocView.setDisplayedViewIndex(page);
			mPageSlider.setMax(Math.max(0, (replacement.countPages() - 1) * mPageSliderRes));
			mPageSlider.setProgress(page * mPageSliderRes);
			SearchTaskResult.set(null);
			mSearchTask = createSearchTask();
			if (oldCore != null)
				oldCore.onDestroy();
			closeConvertedDocument(oldStream, oldFile);
			mFlatOutline = null;
			updatePageNumView(page);
			return true;
		} catch (Exception e) {
			Log.e(APP, "Unable to apply reader appearance", e);
			if (core != null && core != oldCore)
				core.onDestroy();
			closeConvertedDocument(convertedDocumentStream, convertedDocumentFile);
			core = oldCore;
			convertedDocumentStream = oldStream;
			convertedDocumentFile = oldFile;
			mDocView.setAdapter(oldAdapter);
			mDocView.refresh();
			mDocView.setDisplayedViewIndex(oldPage);
			mSearchTask = createSearchTask();
			Toast.makeText(this, "Unable to update document appearance", Toast.LENGTH_SHORT).show();
			return false;
		}
	}

	private void closeConvertedDocument(FileSeekableInputStream stream, File file) {
		if (stream != null) {
			try {
				stream.close();
			} catch (IOException e) {
				Log.e(APP, "Unable to close converted document stream", e);
			}
		}
		if (file != null && !file.delete())
			Log.w(APP, "Unable to delete temporary converted document " + file);
	}

	private SearchTask createSearchTask() {
		return new SearchTask(this, core) {
			@Override
			protected void onTextFound(SearchTaskResult result) {
				SearchTaskResult.set(result);
				mDocView.setDisplayedViewIndex(result.pageNumber);
				mDocView.resetupChildren();
			}
		};
	}

	private void showScrollModeDialog() {
		final ReaderView.ScrollMode[] modes = {
				ReaderView.ScrollMode.Vertical,
				ReaderView.ScrollMode.Horizontal,
				ReaderView.ScrollMode.Continuous
		};
		String[] labels = {
				getString(R.string.scroll_vertical),
				getString(R.string.scroll_horizontal),
				getString(R.string.scroll_continuous)
		};
		int selectedMode = 0;
		for (int i = 0; i < modes.length; i++) {
			if (modes[i] == mDocView.getScrollMode()) {
				selectedMode = i;
				break;
			}
		}

		new AlertDialog.Builder(this)
				.setTitle(R.string.scroll_mode)
				.setSingleChoiceItems(labels, selectedMode, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						ReaderView.ScrollMode mode = modes[which];
						mDocView.setScrollMode(mode);
						getPreferences(Context.MODE_PRIVATE).edit()
								.putString("scrollMode" + mDocKey, mode.name()).apply();
						dialog.dismiss();
					}
				})
				.show();
	}

	private void showLayoutDialog() {
		final BottomSheetDialog dialog = new BottomSheetDialog(this);
		LinearLayout content = new LinearLayout(this);
		content.setOrientation(LinearLayout.VERTICAL);
		content.setPadding(dp(20), dp(12), dp(20), dp(24));
		content.setBackgroundColor(ContextCompat.getColor(this, R.color.reader_surface));

		View handle = new View(this);
		GradientDrawable handleShape = new GradientDrawable();
		handleShape.setColor(ContextCompat.getColor(this, R.color.reader_sheet_handle));
		handleShape.setCornerRadius(dp(2));
		handle.setBackground(handleShape);
		LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(36), dp(4));
		handleParams.gravity = Gravity.CENTER_HORIZONTAL;
		handleParams.bottomMargin = dp(12);
		content.addView(handle, handleParams);

		TextView title = new TextView(this);
		title.setText(R.string.reader_appearance);
		title.setTextColor(ContextCompat.getColor(this, R.color.reader_on_surface));
		title.setTextSize(20);
		title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
		content.addView(title);

		ScrollView scroll = new ScrollView(this);
		LinearLayout controls = new LinearLayout(this);
		controls.setOrientation(LinearLayout.VERTICAL);
		scroll.addView(controls, new ScrollView.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		content.addView(scroll, new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

		if (core.isReflowable()) {
		addSectionTitle(controls, R.string.reader_font);
		int[] fontLabels = {R.string.reader_original, R.string.reader_sans_serif,
				R.string.reader_literata, R.string.reader_merriweather,
				R.string.reader_goudy, R.string.reader_vollkorn};
		String[] fonts = new String[fontLabels.length];
		for (int i = 0; i < fontLabels.length; i++)
			fonts[i] = getString(fontLabels[i]);
		addChoiceGroup(controls, fonts, mAppearance.font, true,
				new ChoiceListener() {
					@Override
					public void onSelected(int index) {
						if (mAppearance.font != index) {
							mAppearance.font = index;
							saveReaderAppearance();
							reloadDocumentForAppearance();
						}
					}
				});

		addSectionTitle(controls, R.string.reader_text_size);
		LinearLayout sizeControls = new LinearLayout(this);
		sizeControls.setGravity(Gravity.CENTER_VERTICAL);
		Button decrease = new Button(this);
		decrease.setText("A−");
		Button increase = new Button(this);
		increase.setText("A+");
		final TextView sizeLabel = new TextView(this);
		sizeLabel.setTextColor(ContextCompat.getColor(this, R.color.reader_on_surface));
		sizeLabel.setGravity(Gravity.CENTER);
		final SeekBar sizeSeek = new SeekBar(this);
		sizeSeek.setMax(16);
		sizeSeek.setProgress(mAppearance.textSize - 8);
		sizeLabel.setText(mAppearance.textSize + " pt");
		sizeControls.addView(decrease, new LinearLayout.LayoutParams(dp(56), dp(48)));
		sizeControls.addView(sizeSeek, new LinearLayout.LayoutParams(0, dp(48), 1));
		sizeControls.addView(increase, new LinearLayout.LayoutParams(dp(56), dp(48)));
		controls.addView(sizeControls);
		controls.addView(sizeLabel);
		sizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override
			public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
				mAppearance.textSize = progress + 8;
				mLayoutEM = mAppearance.textSize;
				sizeLabel.setText(mAppearance.textSize + " pt");
			}

			@Override
			public void onStartTrackingTouch(SeekBar seekBar) {
			}

			@Override
			public void onStopTrackingTouch(SeekBar seekBar) {
				saveReaderAppearance();
				relayoutDocument();
			}
		});
		decrease.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View view) {
				sizeSeek.setProgress(Math.max(0, sizeSeek.getProgress() - 1));
				saveReaderAppearance();
				relayoutDocument();
			}
		});
		increase.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View view) {
				sizeSeek.setProgress(Math.min(sizeSeek.getMax(), sizeSeek.getProgress() + 1));
				saveReaderAppearance();
				relayoutDocument();
			}
		});

		addSectionTitle(controls, R.string.reader_line_spacing);
		addChoiceGroup(controls, new String[] {getString(R.string.reader_compact),
				getString(R.string.reader_normal), getString(R.string.reader_wide),
				getString(R.string.reader_very_wide)}, mAppearance.lineSpacing, false,
				new ChoiceListener() {
					@Override
					public void onSelected(int index) {
						if (mAppearance.lineSpacing != index) {
							mAppearance.lineSpacing = index;
							saveReaderAppearance();
							reloadDocumentForAppearance();
						}
					}
				});

		addSectionTitle(controls, R.string.reader_margins);
		addChoiceGroup(controls, new String[] {getString(R.string.reader_narrow_margins),
				getString(R.string.reader_medium_margins), getString(R.string.reader_wide_margins)},
				mAppearance.margin, false, new ChoiceListener() {
					@Override
					public void onSelected(int index) {
						if (mAppearance.margin != index) {
							mAppearance.margin = index;
							saveReaderAppearance();
							reloadDocumentForAppearance();
						}
					}
				});

		addSectionTitle(controls, R.string.reader_alignment);
		addChoiceGroup(controls, new String[] {getString(R.string.reader_original),
				getString(R.string.reader_justify), getString(R.string.reader_left)},
				mAppearance.alignment, false, new ChoiceListener() {
					@Override
					public void onSelected(int index) {
						if (mAppearance.alignment != index) {
							mAppearance.alignment = index;
							saveReaderAppearance();
							reloadDocumentForAppearance();
						}
					}
				});
		}

		addSectionTitle(controls, R.string.reader_color_theme);
		addThemeChoices(controls);

		addSectionTitle(controls, R.string.reader_brightness);
		final Switch systemBrightness = new Switch(this);
		systemBrightness.setText(R.string.reader_system_brightness);
		systemBrightness.setTextColor(ContextCompat.getColor(this, R.color.reader_on_surface));
		systemBrightness.setChecked(mAppearance.brightness < 0);
		controls.addView(systemBrightness);
		final SeekBar brightnessSeek = new SeekBar(this);
		brightnessSeek.setMax(100);
		brightnessSeek.setProgress(mAppearance.brightness < 0 ? 100 : mAppearance.brightness);
		brightnessSeek.setEnabled(mAppearance.brightness >= 0);
		controls.addView(brightnessSeek, new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
		systemBrightness.setOnCheckedChangeListener((button, checked) -> {
			brightnessSeek.setEnabled(!checked);
			setScreenBrightness(checked ? -1 : brightnessSeek.getProgress());
		});
		brightnessSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
			@Override
			public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
				if (fromUser && systemBrightness.isChecked())
					systemBrightness.setChecked(false);
				if (fromUser)
					setScreenBrightness(progress);
			}

			@Override
			public void onStartTrackingTouch(SeekBar seekBar) {
			}

			@Override
			public void onStopTrackingTouch(SeekBar seekBar) {
			}
		});

		Switch nightLight = new Switch(this);
		nightLight.setText(R.string.reader_night_light);
		nightLight.setTextColor(ContextCompat.getColor(this, R.color.reader_on_surface));
		nightLight.setChecked(mAppearance.nightLight);
		controls.addView(nightLight);
		nightLight.setOnCheckedChangeListener((button, checked) -> setNightLightEnabled(checked));

		dialog.setContentView(content);
		dialog.setOnShowListener(ignored -> {
			Window window = dialog.getWindow();
			if (window != null)
				window.setDimAmount(0.15f);
			FrameLayout sheet = dialog.findViewById(
					com.google.android.material.R.id.design_bottom_sheet);
			if (sheet != null) {
				GradientDrawable background = new GradientDrawable();
				background.setColor(ContextCompat.getColor(this, R.color.reader_surface));
				float radius = dp(28);
				background.setCornerRadii(new float[] {radius, radius, radius, radius, 0, 0, 0, 0});
				sheet.setBackground(background);
				ViewGroup.LayoutParams params = sheet.getLayoutParams();
				params.height = Math.min(getResources().getDisplayMetrics().heightPixels * 85 / 100,
						getResources().getDisplayMetrics().heightPixels);
				sheet.setLayoutParams(params);
			}
			BottomSheetBehavior<FrameLayout> behavior = dialog.getBehavior();
			behavior.setSkipCollapsed(true);
			behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
		});
		dialog.show();
	}

	private interface ChoiceListener {
		void onSelected(int index);
	}

	private int dp(int value) {
		return Math.round(value * getResources().getDisplayMetrics().density);
	}

	private void addSectionTitle(LinearLayout parent, int titleRes) {
		TextView title = new TextView(this);
		title.setText(titleRes);
		title.setTextColor(ContextCompat.getColor(this, R.color.reader_on_surface));
		title.setTextSize(14);
		title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
		LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		params.topMargin = dp(18);
		params.bottomMargin = dp(6);
		parent.addView(title, params);
	}

	private void addChoiceGroup(LinearLayout parent, String[] labels, int selected,
			boolean horizontalScroll, final ChoiceListener listener) {
		LinearLayout row = new LinearLayout(this);
		row.setOrientation(LinearLayout.HORIZONTAL);
		if (horizontalScroll) {
			HorizontalScrollView scroll = new HorizontalScrollView(this);
			scroll.setHorizontalScrollBarEnabled(false);
			scroll.addView(row);
			parent.addView(scroll);
		} else {
			parent.addView(row);
		}

		final TextView[] buttons = new TextView[labels.length];
		final int[] currentSelection = {selected};
		for (int i = 0; i < labels.length; i++) {
			final int index = i;
			TextView choice = new TextView(this);
			choice.setText(labels[i]);
			choice.setGravity(Gravity.CENTER);
			choice.setTextSize(13);
			choice.setMinHeight(dp(48));
			choice.setPadding(dp(12), dp(8), dp(12), dp(8));
			choice.setSingleLine(true);
			choice.setTextColor(ContextCompat.getColor(this, i == selected
					? R.color.reader_on_primary : R.color.reader_on_surface));
			LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
					ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			params.rightMargin = dp(8);
			row.addView(choice, params);
			buttons[i] = choice;
			choice.setBackground(createChoiceBackground(i == selected));
			choice.setOnClickListener(view -> {
				currentSelection[0] = index;
				for (int j = 0; j < buttons.length; j++) {
					buttons[j].setBackground(createChoiceBackground(j == currentSelection[0]));
					buttons[j].setTextColor(ContextCompat.getColor(this, j == currentSelection[0]
							? R.color.reader_on_primary : R.color.reader_on_surface));
				}
				listener.onSelected(index);
			});
		}
	}

	private GradientDrawable createChoiceBackground(boolean selected) {
		GradientDrawable background = new GradientDrawable();
		background.setColor(ContextCompat.getColor(this,
				selected ? R.color.reader_primary : R.color.reader_surface));
		background.setCornerRadius(dp(12));
		if (!selected)
			background.setStroke(dp(1), ContextCompat.getColor(this, R.color.reader_separator));
		return background;
	}

	private void addThemeChoices(LinearLayout parent) {
		LinearLayout row = new LinearLayout(this);
		row.setGravity(Gravity.CENTER_VERTICAL);
		int[] themes = {ReaderAppearance.THEME_DAY, ReaderAppearance.THEME_SEPIA,
				ReaderAppearance.THEME_NIGHT};
		int[] colors = {Color.WHITE, Color.rgb(0xF4, 0xEC, 0xD8), Color.rgb(0x1C, 0x1C, 0x1E)};
		int[] labels = {R.string.reader_day, R.string.reader_sepia, R.string.reader_night};
		for (int i = 0; i < themes.length; i++) {
			final int theme = themes[i];
			LinearLayout option = new LinearLayout(this);
			option.setOrientation(LinearLayout.VERTICAL);
			option.setGravity(Gravity.CENTER);
			option.setPadding(dp(12), dp(4), dp(12), dp(4));
			View swatch = new View(this);
			GradientDrawable circle = new GradientDrawable();
			circle.setShape(GradientDrawable.OVAL);
			circle.setColor(colors[i]);
			circle.setStroke(dp(mAppearance.pageTheme == theme ? 3 : 1),
					ContextCompat.getColor(this, mAppearance.pageTheme == theme
							? R.color.reader_primary : R.color.reader_separator));
			swatch.setBackground(circle);
			option.addView(swatch, new LinearLayout.LayoutParams(dp(36), dp(36)));
			TextView label = new TextView(this);
			label.setText(labels[i]);
			label.setTextColor(ContextCompat.getColor(this, R.color.reader_on_surface));
			label.setTextSize(12);
			option.addView(label);
			option.setMinimumWidth(dp(72));
			row.addView(option, new LinearLayout.LayoutParams(0,
					ViewGroup.LayoutParams.WRAP_CONTENT, 1));
			option.setOnClickListener(view -> {
				applyReaderTheme(theme);
				addThemeChoicesRefresh(row);
			});
		}
		parent.addView(row);
	}

	private void addThemeChoicesRefresh(LinearLayout row) {
		int[] colors = {Color.WHITE, Color.rgb(0xF4, 0xEC, 0xD8), Color.rgb(0x1C, 0x1C, 0x1E)};
		int index = 0;
		for (int i = 0; i < row.getChildCount(); i++) {
			LinearLayout option = (LinearLayout)row.getChildAt(i);
			View swatch = option.getChildAt(0);
			boolean selected = mAppearance.pageTheme == index;
			GradientDrawable circle = new GradientDrawable();
			circle.setShape(GradientDrawable.OVAL);
			circle.setColor(colors[index]);
			circle.setStroke(dp(selected ? 3 : 1),
					ContextCompat.getColor(this,
							selected ? R.color.reader_primary : R.color.reader_separator));
			swatch.setBackground(circle);
			index++;
		}
	}

	private void showButtons() {
		if (core == null)
			return;
		if (!mButtonsVisible) {
			mButtonsVisible = true;
			// Update page number text and slider
			int index = mDocView.getDisplayedViewIndex();
			updatePageNumView(index);
			mPageSlider.setMax((core.countPages()-1)*mPageSliderRes);
			mPageSlider.setProgress(index * mPageSliderRes);
			if (mTopBarMode == TopBarMode.Search) {
				mSearchText.requestFocus();
				showKeyboard();
			}

			Animation anim = new TranslateAnimation(0, 0, -(mTopBarSwitcher.getHeight() + systemInsets.top), 0);
			anim.setDuration(200);
			anim.setAnimationListener(new Animation.AnimationListener() {
				public void onAnimationStart(Animation animation) {
					mTopBarSwitcher.setVisibility(View.VISIBLE);
				}
				public void onAnimationRepeat(Animation animation) {}
				public void onAnimationEnd(Animation animation) {}
			});
			mTopBarSwitcher.startAnimation(anim);

			anim = new TranslateAnimation(0, 0, mBottomBar.getHeight() + systemInsets.bottom, 0);
			anim.setDuration(200);
			anim.setAnimationListener(new Animation.AnimationListener() {
				public void onAnimationStart(Animation animation) {
					mBottomBar.setVisibility(View.VISIBLE);
				}
				public void onAnimationRepeat(Animation animation) {}
				public void onAnimationEnd(Animation animation) {
					mPageNumberView.setVisibility(View.VISIBLE);
				}
			});
			mBottomBar.startAnimation(anim);
		}
	}

	private void hideButtons() {
		if (mButtonsVisible) {
			mButtonsVisible = false;
			hideKeyboard();

			Animation anim = new TranslateAnimation(0, 0, 0, -(mTopBarSwitcher.getHeight() + systemInsets.top));
			anim.setDuration(200);
			anim.setAnimationListener(new Animation.AnimationListener() {
				public void onAnimationStart(Animation animation) {}
				public void onAnimationRepeat(Animation animation) {}
				public void onAnimationEnd(Animation animation) {
					mTopBarSwitcher.setVisibility(View.INVISIBLE);
				}
			});
			mTopBarSwitcher.startAnimation(anim);

			anim = new TranslateAnimation(0, 0, 0, mBottomBar.getHeight() + systemInsets.bottom);
			anim.setDuration(200);
			anim.setAnimationListener(new Animation.AnimationListener() {
				public void onAnimationStart(Animation animation) {
					mPageNumberView.setVisibility(View.INVISIBLE);
				}
				public void onAnimationRepeat(Animation animation) {}
				public void onAnimationEnd(Animation animation) {
					mBottomBar.setVisibility(View.INVISIBLE);
				}
			});
			mBottomBar.startAnimation(anim);
		}
	}

	private void searchModeOn() {
		if (mTopBarMode != TopBarMode.Search) {
			mTopBarMode = TopBarMode.Search;
			//Focus on EditTextWidget
			mSearchText.requestFocus();
			showKeyboard();
			mActionBar.setVisibility(View.GONE);
			mSearchBar.setVisibility(View.VISIBLE);
		}
	}

	private void searchModeOff() {
		if (mTopBarMode == TopBarMode.Search) {
			mTopBarMode = TopBarMode.Main;
			hideKeyboard();
			mActionBar.setVisibility(View.VISIBLE);
			mSearchBar.setVisibility(View.GONE);
			SearchTaskResult.set(null);
			// Make the ReaderView act on the change to mSearchTaskResult
			// via overridden onChildSetup method.
			mDocView.resetupChildren();
		}
	}

	private void updatePageNumView(int index) {
		if (core == null)
			return;
		mPageNumberView.setText(String.format(Locale.ROOT, "%d / %d", index + 1, core.countPages()));
	}

	private void makeButtonsView() {
		mButtonsView = getLayoutInflater().inflate(R.layout.document_activity, null);
		mDocNameView = (TextView)mButtonsView.findViewById(R.id.docNameText);
		mPageSlider = (SeekBar)mButtonsView.findViewById(R.id.pageSlider);
		mPageNumberView = (TextView)mButtonsView.findViewById(R.id.pageNumber);
		mSearchButton = (ImageButton)mButtonsView.findViewById(R.id.searchButton);
		mOutlineButton = (ImageButton)mButtonsView.findViewById(R.id.outlineButton);
		mShareButton = (ImageButton)mButtonsView.findViewById(R.id.shareButton);
		mTopBarSwitcher = (ViewAnimator)mButtonsView.findViewById(R.id.switcher);
		mTopBar = (LinearLayout)mButtonsView.findViewById(R.id.topBar);
		mActionBar = (LinearLayout)mButtonsView.findViewById(R.id.actionBar);
		mSearchBar = (LinearLayout)mButtonsView.findViewById(R.id.searchBar);
		mBottomBar = (LinearLayout)mButtonsView.findViewById(R.id.bottomBar);
		mSearchBack = (ImageButton)mButtonsView.findViewById(R.id.searchBack);
		mSearchFwd = (ImageButton)mButtonsView.findViewById(R.id.searchForward);
		mSearchClose = (ImageButton)mButtonsView.findViewById(R.id.searchClose);
		mSearchText = (EditText)mButtonsView.findViewById(R.id.searchText);
		mLinkButton = (ImageButton)mButtonsView.findViewById(R.id.linkButton);
		mDarkModeButton = (ImageButton)mButtonsView.findViewById(R.id.darkModeButton);
		mScrollModeButton = (ImageButton)mButtonsView.findViewById(R.id.scrollModeButton);
		mLayoutButton = mButtonsView.findViewById(R.id.layoutButton);
		mTopBarSwitcher.setVisibility(View.INVISIBLE);
		mPageNumberView.setVisibility(View.INVISIBLE);
		mActionBar.setVisibility(View.VISIBLE);
		mTopBar.setVisibility(View.VISIBLE);
		mSearchBar.setVisibility(View.GONE);
		mBottomBar.setVisibility(View.INVISIBLE);
	}

	private boolean isPdfDocument(String mimeType, String filename) {
		String type = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);
		String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
		return "application/pdf".equals(type) || name.endsWith(".pdf");
	}

	private void showShareAndPrintActions() {
		String[] actions = {getString(R.string.share_document), getString(R.string.print_document)};
		new AlertDialog.Builder(this)
				.setItems(actions, new DialogInterface.OnClickListener() {
					@Override
					public void onClick(DialogInterface dialog, int which) {
						if (which == 0)
							sharePdf();
						else
							printPdf();
					}
				})
				.show();
	}

	private Uri getShareableSourceUri() throws IOException {
		if (mSourceUri == null)
			throw new IOException("No source URI for document");
		if ("content".equals(mSourceUri.getScheme()))
			return mSourceUri;
		if (!"file".equals(mSourceUri.getScheme()))
			throw new IOException("Unsupported source URI scheme");

		File sharedDirectory = new File(getCacheDir(), "shared");
		if (!sharedDirectory.isDirectory() && !sharedDirectory.mkdirs())
			throw new IOException("Unable to create temporary share directory");
		File sharedFile = File.createTempFile("document-", ".pdf", sharedDirectory);
		boolean copied = false;
		try (InputStream input = getContentResolver().openInputStream(mSourceUri);
			 OutputStream output = new FileOutputStream(sharedFile)) {
			if (input == null)
				throw new IOException("Unable to open source PDF");
			byte[] buffer = new byte[8192];
			int count;
			while ((count = input.read(buffer)) != -1)
				output.write(buffer, 0, count);
			copied = true;
		} finally {
			if (!copied && !sharedFile.delete())
				Log.w(APP, "Unable to remove incomplete shared document " + sharedFile);
		}
		return FileProvider.getUriForFile(this, getPackageName() + ".provider", sharedFile);
	}

	private void sharePdf() {
		try {
			Uri uri = getShareableSourceUri();
			Intent sendIntent = new Intent(Intent.ACTION_SEND);
			sendIntent.setType("application/pdf");
			sendIntent.putExtra(Intent.EXTRA_STREAM, uri);
			sendIntent.setClipData(android.content.ClipData.newUri(
					getContentResolver(), mDocTitle, uri));
			sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
			startActivity(Intent.createChooser(sendIntent, getString(R.string.share_document)));
		} catch (IOException | IllegalArgumentException | SecurityException e) {
			Log.e(APP, "Unable to share PDF", e);
			Toast.makeText(this, R.string.share_not_available, Toast.LENGTH_SHORT).show();
		}
	}

	private void printPdf() {
		PrintManager printManager = (PrintManager)getSystemService(Context.PRINT_SERVICE);
		if (printManager == null) {
			Toast.makeText(this, R.string.print_failed, Toast.LENGTH_SHORT).show();
			return;
		}
		final int pageCount = core.countPages();
		final String title = mDocTitle == null ? getString(R.string.print_document) : mDocTitle;
		printManager.print(title, new PrintDocumentAdapter() {
			private PrintAttributes printAttributes;

			@Override
			public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
					CancellationSignal cancellationSignal, LayoutResultCallback callback,
					Bundle extras) {
				if (cancellationSignal.isCanceled()) {
					callback.onLayoutCancelled();
					return;
				}
				printAttributes = newAttributes;
				PrintDocumentInfo info = new PrintDocumentInfo.Builder(title)
						.setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
						.setPageCount(pageCount)
						.build();
				callback.onLayoutFinished(info, true);
			}

			@Override
			public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
					CancellationSignal cancellationSignal, WriteResultCallback callback) {
				if (core == null || printAttributes == null) {
					callback.onWriteFailed(getString(R.string.print_failed));
					return;
				}

				PrintedPdfDocument pdf = new PrintedPdfDocument(
						DocumentActivity.this, printAttributes);
				ArrayList<Integer> writtenPages = new ArrayList<Integer>();
				try {
					for (int pageIndex = 0; pageIndex < pageCount; pageIndex++) {
						if (cancellationSignal.isCanceled()) {
							callback.onWriteCancelled();
							return;
						}
						if (!isPageRequested(pages, pageIndex))
							continue;

						android.graphics.pdf.PdfDocument.Page outputPage =
								pdf.startPage(pageIndex + 1);
						android.graphics.Rect content = outputPage.getInfo().getContentRect();
						android.graphics.PointF pageSize = core.getPageSize(pageIndex);
						float scale = Math.min(content.width() / pageSize.x,
								content.height() / pageSize.y);
						int bitmapWidth = Math.max(1, Math.round(pageSize.x * scale));
						int bitmapHeight = Math.max(1, Math.round(pageSize.y * scale));
						Bitmap bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight,
								Bitmap.Config.ARGB_8888);
						Cookie cookie = new Cookie();
						try {
							core.drawPage(bitmap, pageIndex, bitmap.getWidth(), bitmap.getHeight(),
									0, 0, bitmap.getWidth(), bitmap.getHeight(), cookie);
							Canvas canvas = outputPage.getCanvas();
							int left = content.left + (content.width() - bitmapWidth) / 2;
							int top = content.top + (content.height() - bitmapHeight) / 2;
							android.graphics.Rect destinationRect = new android.graphics.Rect(
									left, top, left + bitmapWidth, top + bitmapHeight);
							canvas.drawBitmap(bitmap, null, destinationRect, null);
							writtenPages.add(pageIndex);
						} finally {
							cookie.destroy();
							bitmap.recycle();
						}
						pdf.finishPage(outputPage);
					}
					try (OutputStream output = new FileOutputStream(destination.getFileDescriptor())) {
						pdf.writeTo(output);
					}
					callback.onWriteFinished(toPageRanges(writtenPages));
				} catch (Exception e) {
					Log.e(APP, "Unable to render PDF for printing", e);
					callback.onWriteFailed(getString(R.string.print_failed));
				} finally {
					pdf.close();
				}
			}
		}, null);
	}

	private boolean isPageRequested(PageRange[] ranges, int pageIndex) {
		if (ranges == null)
			return false;
		for (PageRange range : ranges)
			if (pageIndex >= range.getStart() && pageIndex <= range.getEnd())
				return true;
		return false;
	}

	private PageRange[] toPageRanges(ArrayList<Integer> pages) {
		if (pages.isEmpty())
			return new PageRange[0];
		ArrayList<PageRange> ranges = new ArrayList<PageRange>();
		int start = pages.get(0);
		int end = start;
		for (int i = 1; i < pages.size(); i++) {
			int page = pages.get(i);
			if (page == end + 1) {
				end = page;
			} else {
				ranges.add(new PageRange(start, end));
				start = page;
				end = page;
			}
		}
		ranges.add(new PageRange(start, end));
		return ranges.toArray(new PageRange[ranges.size()]);
	}

	private void showKeyboard() {
		InputMethodManager imm = (InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE);
		if (imm != null)
			imm.showSoftInput(mSearchText, 0);
	}

	private void hideKeyboard() {
		InputMethodManager imm = (InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE);
		if (imm != null)
			imm.hideSoftInputFromWindow(mSearchText.getWindowToken(), 0);
	}

	private void search(int direction) {
		hideKeyboard();
		int displayPage = mDocView.getDisplayedViewIndex();
		SearchTaskResult r = SearchTaskResult.get();
		int searchPage = r != null ? r.pageNumber : -1;
		mSearchTask.go(mSearchText.getText().toString(), direction, displayPage, searchPage);
	}

	@Override
	public boolean onSearchRequested() {
		if (mButtonsVisible && mTopBarMode == TopBarMode.Search) {
			hideButtons();
		} else {
			showButtons();
			searchModeOn();
		}
		return super.onSearchRequested();
	}

	@Override
	public boolean onPrepareOptionsMenu(Menu menu) {
		if (mButtonsVisible && mTopBarMode != TopBarMode.Search) {
			hideButtons();
		} else {
			showButtons();
			searchModeOff();
		}
		return super.onPrepareOptionsMenu(menu);
	}

	@Override
	protected void onStart() {
		super.onStart();
	}

	@Override
	protected void onStop() {
		super.onStop();
	}

	@Override
	public void onBackPressed() {
		if (mDocView == null || (mDocView != null && !mDocView.popHistory())) {
			super.onBackPressed();
			if (mReturnToLibraryActivity) {
				Intent intent = getPackageManager().getLaunchIntentForPackage(getComponentName().getPackageName());
				startActivity(intent);
			}
		}
	}
}
