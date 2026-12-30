package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.AppLanguage;
import io.github.artcraftandroid.pdfcraft.R;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.*;
import java.util.*;
import java.util.concurrent.*;

public final class ScanActivity extends Activity {
  public static final String EXTRA_INSERT = "pdfcraft.scan.INSERT";
  public static final String EXTRA_REOPEN_SCANNER_ON_VIEWER_EXIT = "pdfcraft.reopenScannerOnViewerExit";
  public static final String ACTION_LIBRARY = "pdfcraft.scan.LIBRARY";
  public static final String ACTION_EDIT_DRAFT = "pdfcraft.scan.EDIT_DRAFT";
  public static final String EXTRA_DOCUMENT_ID = "pdfcraft.scan.DOCUMENT_ID";
  /** With ACTION_EDIT_DRAFT: the page (from 0) to open at; without it the scan's pages show (#1230). */
  public static final String EXTRA_PAGE_INDEX = "pdfcraft.scan.PAGE_INDEX";
  public static final String ACTION_SETTINGS = "pdfcraft.scan.SETTINGS";
  public static final String ACTION_FILES = "pdfcraft.scan.FILES";
  public static final String ACTION_CAMERA = "pdfcraft.scan.CAMERA";
  public static final String ACTION_PHOTOS = "pdfcraft.scan.PHOTOS";
  static final int INK = 0xff202020;
  /** Light or dark, as Preferences ▸ Theme and the phone's dark mode say (#844). */
  ScanTheme theme;
  static final int CAMERA = 11, IMPORT = 12, EXPORT = 13, EXPORT_SOURCES = 14, OCR_MODEL = 15;
  private static final int IMPORT_CERTIFICATE = 16, IMPORT_WHITEBOARD = 17;
  Store store;
  long doc = 0, active = 0;
  String cameraFile = "", pendingPdf = "";
  long receivingDoc, replacePage;
  /** Pages added from the grid's Insert page go right after this page (#1057); 0 adds them at the end. */
  long insertAfter;
  int[] replacementLook;
  boolean extractAfterScan = false;
  boolean busy = false;
  PhotoImport importing;
  // Remember the visible row across a visit to a page or Batch Edit.
  Parcelable gridState;
  long gridDoc;
  Map<String, Bitmap> openingPhotos;
  EditorSurface editor;
  Bitmap openingCapturePreview;
  int docTab = 0;
  DocumentSurface docSurface;
  int nextEditor = EditorSurface.EDIT;
  /** The side the next editor page slides in from after a swipe: -1 left, 1 right, 0 none (#1208). */
  int pageEnter = 0;
  /** Set by a multi-page import so the grid makes every page in order and shows its progress. */
  boolean makeAllTiles;
  /** The Batch Edit pass in progress (#824), or null. */
  BatchEditSession batch;
  /** Pages selected in the grid (#853), kept while the grid is drawn again. */
  boolean picking;
  final LinkedHashSet<Long> picked = new LinkedHashSet<>();
  Bundle restoredEditor;
  final ExecutorService worker = Executors.newSingleThreadExecutor();
  /** Quick first pictures for the document grid (#828), kept off the worker that makes pages. */
  final ExecutorService drafts = Executors.newSingleThreadExecutor();
  /** Grid tiles' full pages (#828): their queue no longer holds up the editor's own previews on [worker]. */
  final ExecutorService tileWorker = Executors.newSingleThreadExecutor();
  /** Finished grid tiles by render token (#828), so scrolling back does not make a page again. */
  final android.util.LruCache<String, Bitmap> tiles = new android.util.LruCache<String, Bitmap>(
      (int) Math.min(64L * 1024 * 1024, Math.max(24L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8))) {
    @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
  };
  /** Quick pictures of grid tiles by render token (#1207): scrolling back shows them at once while the page is made. */
  final android.util.LruCache<String, Bitmap> draftTiles = new android.util.LruCache<String, Bitmap>(
      (int) Math.min(24L * 1024 * 1024, Math.max(8L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 24))) {
    @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
  };
  /** Grid tiles whose page is being made now (#828): getView runs often and must not queue it twice. */
  final java.util.Set<String> tilesInFlight = new java.util.HashSet<>();
  /** Tiles made at least once; the grid's progress line counts these, since the bitmap cache can drop some. */
  final java.util.Set<String> tilesMade = new java.util.HashSet<>();
  /** Tiles whose make failed on this run (#1123); guarded by [tilesMade]. */
  final java.util.Set<String> tilesFailed = new java.util.HashSet<>();
  final Handler handler = new Handler(Looper.getMainLooper());

  interface Job<T> {
    T run() throws Exception;
  }

  interface Done<T> {
    void accept(T value);
  }

  /** The language chosen in Settings, on Android 10 to 12 (#1020). */
  @Override
  protected void attachBaseContext(Context base) {
    super.attachBaseContext(base);
    AppLanguage.apply(this, base);
  }

  @Override
  public void onCreate(Bundle b) {
    theme = ScanTheme.of(this);
    if (theme.dark) setTheme(R.style.PdfCraftScanThemeDark);
    super.onCreate(b);
    PageJpeg.configure(this);
    ScanFilters.initialize(this);
    LeftoverFiles.remove(this);
    store = new Store(this);
    if (b != null) {
      doc = b.getLong("doc");
      pendingPdf=b.getString("pendingPdf","");
      active = b.getLong("active");
      receivingDoc = b.getLong("receivingDoc");
      cameraFile = b.getString("capture", "");
      replacePage = b.getLong("replacePage");
      insertAfter = b.getLong("insertAfter");
      replacementLook = b.getIntArray("replacementLook");
      restoredEditor = StateTexts.fill(this, "editor", b.getBundle("editor"));
      batch = BatchEditSession.from(StateTexts.fill(this, "batch", b.getBundle("batch")));
      docTab = b.getInt("docTab");
      gridState = b.getParcelable("gridState");
      gridDoc = b.getLong("gridDoc");
      extractAfterScan = b.getBoolean("extractAfterScan");
    }
    for (File file : Optional.ofNullable(getCacheDir().listFiles()).orElse(new File[0]))
      if (file.getName().matches("(?:scan|capture)-[a-f0-9-]{36}(?:-page-[0-9]{4,})?[.](?:jpg|pdf)")
          && System.currentTimeMillis() - file.lastModified() > 7L * 24 * 3600 * 1000)
        file.delete();
    String action = getIntent().getAction();
    if (doc == 0 && (action == null || ACTION_LIBRARY.equals(action))) {
      setResult(RESULT_OK, new Intent(ACTION_LIBRARY));
      finish();
      return;
    }
    if (b == null && ACTION_EDIT_DRAFT.equals(action)) {
      doc = getIntent().getLongExtra(EXTRA_DOCUMENT_ID, 0);
      if (doc == 0 || store.title(doc).isEmpty()) {
        finish();
        return;
      }
      int at = getIntent().getIntExtra(EXTRA_PAGE_INDEX, -1);
      if (at >= 0) {
        List<Store.Page> pages = store.pages(doc);
        if (at < pages.size()) active = pages.get(at).id;
      }
    }
    if (doc == 0 && !embeddedScan() && !ACTION_SETTINGS.equals(action)) {
      finish();
      return;
    }
    if (getLastNonConfigurationInstance() instanceof PhotoImport pending) {
      pending.resume(this);
      return;
    }
    // After process death there is no worker to reconnect to. Replaying a
    // share could duplicate a draft whose transaction already committed.
    if (b != null && b.getBoolean("photoImport") && doc == 0) {
      finish();
      return;
    }
    draw();
    if (b != null) handler.post(() -> PageInk.reopen(this));
    // the screen was made again while the unfinished scan was being offered
    if (b != null && b.getBoolean("offeringBatch") && !offerUnfinishedBatch()) launchCamera(0);
    if (b == null) {
      if (ACTION_CAMERA.equals(action)) { if (!offerUnfinishedBatch()) launchCamera(0); }
      else if (ACTION_PHOTOS.equals(action)) pick(0, "image/*");
      else if (ACTION_FILES.equals(action)) pickImages(0);
      else if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action))
        external(getIntent());
    }
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    if (importing != null) importing.detach(this);
    return importing;
  }

  @Override
  protected void onDestroy() {
    if (importing != null) importing.detach(this);
    super.onDestroy();
    PageInk.closeOpen(this);
    if (editor != null) editor.detach();
    worker.execute(store::close);
    worker.shutdown();
    drafts.shutdownNow();
    tileWorker.shutdownNow();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putLong("doc", doc);
    b.putBoolean("photoImport", importing != null);
    b.putString("pendingPdf",pendingPdf);
    b.putLong("active", active);
    b.putLong("receivingDoc", receivingDoc);
    b.putString("capture", cameraFile);
    b.putBoolean("offeringBatch", offeringBatch);
    b.putLong("replacePage", replacePage);
    b.putLong("insertAfter", insertAfter);
    b.putIntArray("replacementLook",replacementLook);
    rememberGrid();
    b.putParcelable("gridState", gridState);
    b.putLong("gridDoc", gridDoc);
    b.putInt("docTab", docTab);
    b.putBoolean("extractAfterScan", extractAfterScan);
    if (editor != null) b.putBundle("editor", StateTexts.slim(this, "editor", editor.save()));
    if (batch != null) b.putBundle("batch", StateTexts.slim(this, "batch", batch.save()));
    PageInk.keepOpen(this);
  }

  void external(Intent intent) {
    if (intent == null || intent.getType() == null || !intent.getType().startsWith("image/")) {
      finish();
      return;
    }
    ArrayList<Uri> items = new ArrayList<>();
    if (Intent.ACTION_SEND.equals(intent.getAction())) {
      Object u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
      if (u instanceof Uri) items.add((Uri) u);
    } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
      ArrayList<?> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
      if (list != null) for (Object u : list) if (u instanceof Uri) items.add((Uri) u);
    }
    items.removeIf(
        u -> !"content".equals(u.getScheme()) || TransferProvider.AUTH.equals(u.getAuthority()));
    if (!items.isEmpty()) importImages(items, 0, Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction()));
    else finish();
  }

  private ScreenMotion.Host screenHost;
  private View shownScreen;
  private String shownKey, nextKey;
  private int shownDepth, nextDepth, shownPage = -1, nextPage = -1;

  @Override public void setContentView(View view) {
    if (Build.VERSION.SDK_INT >= 35) {
      view.setOnApplyWindowInsetsListener((v,insets)->{
        android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()
            | android.view.WindowInsets.Type.displayCutout());
        v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
        return insets;
      });
    }
    if (screenHost == null) {
      screenHost = new ScreenMotion.Host(this);
      super.setContentView(screenHost);
    }
    int motion = ScreenMotion.enabled() && ScreenMoves.offered(this)
        ? ScreenMotion.between(shownKey, shownDepth, shownPage, nextKey, nextDepth, nextPage)
        : ScreenMotion.NONE;
    String shownKeyBefore = shownKey;
    shownKey = nextKey;
    shownDepth = nextDepth;
    shownPage = nextPage;
    nextKey = null;
    nextDepth = 0;
    nextPage = -1;
    View old = shownScreen;
    shownScreen = view;
    String from = String.valueOf(shownKeyBefore), to = String.valueOf(shownKey);
    screenHost.onMoved = (kind, ms, planned, frames) -> ScreenMoves.logMoved(from, to, kind, ms, planned, frames);
    screenHost.show(view, old, motion);
    view.requestApplyInsets();
  }

  /**
   * Names the screen the next {@link #setContentView} shows (#1061): [key] tells screens apart,
   * a larger [depth] is further in (grid, page, Crop), [page] is the page shown or -1. A new key
   * moves in or back; the same key on another page slides sideways; the same key and page (a
   * rebuild) swaps at once.
   */
  void screen(String key, int depth, int page) {
    nextKey = key;
    nextDepth = depth;
    nextPage = page;
  }

  int dp(float v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  GradientDrawable bg(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  LinearLayout col() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  LinearLayout row(LinearLayout parent) {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    parent.addView(l, new LinearLayout.LayoutParams(-1, -2));
    return l;
  }

  TextView text(String s, int sp, int color, boolean strong) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextColor(color);
    t.setTextSize(sp);
    if (strong) t.setTypeface(Typeface.create("sans-serif-medium", 0));
    return t;
  }

  /** Center a 24 dp directional icon inside its full touch target, independent of text size. */
  View navigationIcon(String glyph, int color) {
    FrameLayout box = new FrameLayout(this);
    ImageView image = new ImageView(this);
    image.setImageDrawable(new LineIcon("✓".equals(glyph) ? "check" : LineIcon.forGlyph(glyph), color));
    box.addView(image, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
    return box;
  }

  boolean embeddedScan() {
    String action = getIntent().getAction();
    return ACTION_CAMERA.equals(action) || ACTION_PHOTOS.equals(action)
        || ACTION_FILES.equals(action) || ACTION_EDIT_DRAFT.equals(action)
        || Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action);
  }

  private void rememberGrid() {
    if (docSurface == null || !docSurface.multi || docSurface.pages.isEmpty() || docSurface.list.getChildCount() == 0) return;
    gridState = docSurface.list.onSaveInstanceState();
    gridDoc = docSurface.pages.get(0).doc;
  }

  void draw() {
    if (isDestroyed()) return;
    rememberGrid();
    docSurface = null;
    if (editor != null) editor.detach();
    editor = null;
    if (doc != 0 && active != 0) {
      List<Store.Page> items = store.pages(doc);
      if (batch != null && batch.doc == doc) {
        // Batch Edit on pages selected in the grid edits and moves between just those (#853)
        Set<Long> scope = new HashSet<>();
        for (long id : batch.ids()) scope.add(id);
        items.removeIf(p -> !scope.contains(p.id));
      }
      for (int i = 0; i < items.size(); i++)
        if (items.get(i).id == active) {
          editor = new EditorSurface(this, items, i, nextEditor, restoredEditor);
          nextEditor = EditorSurface.EDIT;
          restoredEditor = null;
          return;
        }
      active = 0;
    }
    docSurface = null;
    if (doc == 0) {
      docTab = 0;
      if (ACTION_SETTINGS.equals(getIntent().getAction())) new ScanSettingsSurface(this).show();
      else setContentView(new FrameLayout(this));
      return;
    }
    docSurface = new DocumentSurface(this);
    docSurface.show();
  }

  void addMenu() {
    addMenu(0);
  }

  /** Scan or import pages into this document, after page [after] (#1057) or, with 0, at the end. */
  void addMenu(long after) {
    insertAfter = 0;
    new AlertDialog.Builder(this)
        .setItems(
            new String[] {
              ScanActivity.this.getString(R.string.scan_caption_scan_with_camera),
              ScanActivity.this.getString(R.string.scan_caption_import_images_from_gallery),
              ScanActivity.this.getString(R.string.scan_caption_import_images_or_pdf)
            },
            (dialog, n) -> {
              insertAfter = after;
              if (n == 0) launchCamera(doc);
              else if (n == 1) pickPhotos(doc);
              else pickImages(doc);
            })
        .show();
  }

  void retake(Store.Page p) {
    replacePage = p.id;
    replacementLook = new int[]{p.filter,p.brightness,p.contrast,p.sharpness,p.lookOptions};
    openCamera(p.doc);
  }

  void input(String title, String value, Done<String> done) {
    EditText field = new EditText(this);
    field.setSingleLine(true);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    field.setText(value);
    field.setSelectAllOnFocus(true);
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setView(field)
        .setNegativeButton(ScanActivity.this.getString(R.string.scan_caption_cancel), null)
        .setPositiveButton(ScanActivity.this.getString(R.string.scan_caption_ok), (d, w) -> done.accept(field.getText().toString().trim()))
        .show();
  }

  void confirm(String title, Runnable done) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setNegativeButton(ScanActivity.this.getString(R.string.scan_caption_cancel), null)
        .setPositiveButton(ScanActivity.this.getString(R.string.scan_caption_delete), (d, w) -> done.run())
        .show();
  }

  void error(Throwable e) {
    if (!isFinishing() && !isDestroyed())
      new AlertDialog.Builder(this)
          .setTitle(ScanActivity.this.getString(R.string.scan_caption_couldn_t_finish))
          .setMessage(ScanNotice.wordsOf(this, e))
          .setOnDismissListener(dialog -> {
            if (doc == 0 && embeddedScan()) finish();
          })
          .setPositiveButton(ScanActivity.this.getString(R.string.scan_caption_ok), null)
          .show();
  }

  <T> void job(String label, Job<T> task, Done<T> done) {
    job(label, null, task, done);
  }

  /** The box of the job that is running, to say how far it is. */
  private ProgressDialog jobProgress;

  /** From a running job: say that page [page] of [pages] is being read for its text (#1220). */
  void readingPage(int page, int pages) {
    handler.post(() -> {
      if (jobProgress != null && jobProgress.isShowing())
        jobProgress.setMessage(getString(R.string.scan_searchable_pdf_reading, page, pages));
    });
  }

  private <T> void job(String label, Bitmap capturePreview, Job<T> task, Done<T> done) {
    if (busy) return;
    busy = true;
    int prior = getRequestedOrientation();
    setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
    ProgressDialog progress;
    PhotoImport photos = importing;
    if (photos != null) {
      progress = null;
      photos.show();
    } else if (capturePreview == null) {
      progress = new ProgressDialog(this);
      progress.setMessage(label);
      progress.setCancelable(false);
      progress.show();
      jobProgress = progress;
    } else {
      progress = null;
      FrameLayout stage = new FrameLayout(this);
      stage.setBackgroundColor(EditorSurface.DARK);
      ImageView photo = new ImageView(this);
      photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
      photo.setImageBitmap(capturePreview);
      stage.addView(photo, new FrameLayout.LayoutParams(-1, -1));
      ProgressBar indicator = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
      indicator.setIndeterminate(true);
      indicator.setContentDescription(label);
      stage.addView(indicator, new FrameLayout.LayoutParams(-1, dp(6), Gravity.BOTTOM));
      setContentView(stage);
    }
    worker.execute(
        () -> {
          T value = null;
          Throwable failed = null;
          try {
            value = task.run();
          } catch (Exception | OutOfMemoryError e) {
            failed = e;
          }
          final T out = value;
          final Throwable problem = failed;
          handler.post(
              () -> {
                // A recreated scanner now owns the contact sheet. Route both
                // success and failure to that screen, even between activities.
                if (photos != null) {
                  if (problem != null) photos.complete(target -> target.error(problem));
                  else done.accept(out);
                  return;
                }
                if (isFinishing() || isDestroyed()) return;
                if (progress != null) progress.dismiss();
                importing = null;
                busy = false;
                try {
                  if (problem != null) {
                    if (capturePreview != null) draw();
                    error(problem);
                  }
                  else done.accept(out);
                } finally {
                  setRequestedOrientation(prior);
                }
              });
        });
  }

  /** The offer below is on screen. */
  private boolean offeringBatch;

  /** Pages an earlier camera session never handed over (#1221): recover them, delete them, or scan on. False when there are none. */
  private boolean offerUnfinishedBatch() {
    offeringBatch = false;
    if (getIntent().getBooleanExtra(EXTRA_INSERT, false)) return false;
    CameraBatch found = CameraBatch.waiting(this);
    CameraBatch.Contents contents = found == null ? null : found.read();
    if (contents == null) return false;
    int count = contents.getPages().size();
    offeringBatch = true;
    new AlertDialog.Builder(this)
        .setTitle(R.string.scan_recover_title)
        .setMessage(getResources().getQuantityString(R.plurals.scan_recover_message, count, count))
        .setPositiveButton(R.string.scan_recover_yes, (d, w) -> {
          offeringBatch = false;
          CameraBatch.answered("recover", count);
          ArrayList<Uri> photos = new ArrayList<>();
          for (CameraBatch.Page page : contents.getPages()) photos.add(Uri.fromFile(page.getPhoto()));
          receivingDoc = 0;
          extractAfterScan = contents.getExtractText();
          importImages(photos, 0, true, CameraBatch.result(found, contents));
        })
        .setNegativeButton(R.string.scan_recover_delete, (d, w) -> {
          CameraBatch.answered("delete", count);
          found.discarded();
          launchCamera(0);
        })
        .setNeutralButton(R.string.scan_recover_later, (d, w) -> {
          CameraBatch.answered("later", count);
          launchCamera(0);
        })
        .setOnCancelListener(d -> {
          CameraBatch.answered("later", count);
          launchCamera(0);
        })
        .show();
    return true;
  }

  void launchCamera(long dest) {
    replacePage = 0;
    openCamera(dest);
  }

  void openCamera(long dest) {
    offeringBatch = false;
    receivingDoc = dest;
    cameraFile = "capture-" + UUID.randomUUID() + ".jpg";
    Uri u = TransferProvider.uri(cameraFile);
    Intent shot =
        new Intent(this, CameraActivity.class)
            .putExtra(MediaStore.EXTRA_OUTPUT, u)
            .putExtra("replacePage", replacePage != 0)
            .putExtra("replacementLook", replacePage == 0 ? null : replacementLook)
            .addFlags(
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
    shot.setClipData(ClipData.newRawUri("Camera output", u));
    try {
      startActivityForResult(shot, CAMERA);
    } catch (ActivityNotFoundException e) {
      cameraFile = "";
      error(new ScanNotice(ScanActivity.this.getString(R.string.scan_caption_no_camera_application_is_available_you_can_import_images_instead)));
    }
  }

  void pickImages(long dest) {
    pick(dest, "*/*");
  }

  /**
   * Pictures from the phone's gallery for [dest], several at once: the Photo Picker where there is
   * one, as the Scanner tab's Photos does (#1073), so adding photos to a scan no longer means
   * browsing folders in the file manager (#1208).
   */
  void pickPhotos(long dest) {
    pick(dest, "image/*");
  }

  void pick(long dest, String mime) {
    pick(dest, mime, IMPORT);
  }

  private void pick(long dest, String mime, int request) {
    receivingDoc = dest;
    if (mime.equals("image/*") && GalleryPicks.offered(this) && pickFromGallery(request)) return;
    Intent pick =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType(mime)
            .putExtra(
                Intent.EXTRA_MIME_TYPES,
                mime.equals("image/*")
                    ? new String[] {"image/*"}
                    : new String[] {"image/*", "application/pdf"})
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    try {
      startActivityForResult(pick, request);
      GalleryPicks.logOpened(GalleryPicks.FILES, request);
    } catch (ActivityNotFoundException e) {
      error(e);
    }
  }

  /**
   * Photos open the phone's photo gallery, not the file manager (#1073). The system Photo Picker
   * comes first (Android 11+ and the module updated through system updates); a gallery app that
   * answers ACTION_PICK comes next. Both return content URIs read once at import, so no
   * persistable grant is needed. False sends the caller to the file picker. Testing option
   * `galleryPicker`; log `import_picker`.
   */
  private boolean pickFromGallery(int request) {
    Intent pick;
    String picker = GalleryPicks.PHOTO_PICKER;
    if (androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)) {
      pick =
          new androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia()
              .createIntent(
                  this,
                  new androidx.activity.result.PickVisualMediaRequest.Builder()
                      .setMediaType(
                          androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
                              .ImageOnly.INSTANCE)
                      .build());
    } else {
      picker = GalleryPicks.GALLERY_APP;
      pick =
          new Intent(Intent.ACTION_PICK)
              .setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
              .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    }
    try {
      startActivityForResult(pick, request);
      GalleryPicks.logOpened(picker, request);
      return true;
    } catch (ActivityNotFoundException e) {
      return false;
    }
  }

  @Override
  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code == CAMERA && !cameraFile.isEmpty()) {
      String name = cameraFile;
      cameraFile = "";
      Uri u = TransferProvider.uri(name);
      revokeUriPermission(
          u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
      if (result == RESULT_OK) {
        ArrayList<Uri> all = new ArrayList<>();
        all.add(u);
        if (data != null) {
          extractAfterScan = data.getBooleanExtra(CameraActivity.EXTRA_EXTRACT_TEXT, false);
          ArrayList<String> extras = data.getStringArrayListExtra(CameraActivity.EXTRA_BATCH_PATHS);
          if (extras != null)
            for (String extra : extras)
              try {
                File f = new File(extra).getCanonicalFile();
                if (f.getParentFile().equals(new File(getCacheDir(), "capture").getCanonicalFile())
                    && f.isFile()) all.add(Uri.fromFile(f));
              } catch (IOException ignored) {
              }
        }
        int mode = data == null ? CaptureScenes.SINGLE : data.getIntExtra(CaptureScenes.EXTRA_MODE, CaptureScenes.SINGLE);
        boolean reviewedBatch = mode == CaptureScenes.BOOK || mode == CaptureScenes.SLIDES || mode == CaptureScenes.CARD || mode == CaptureScenes.BOARD
            || mode == CaptureScenes.BATCH;
        importImages(all, receivingDoc, reviewedBatch, data == null ? new Intent() : data,
            CameraActivity.takeReviewPreview(u));
      } else {
        TransferProvider.file(this, name).delete();
        if (result == RESULT_FIRST_USER) {
          int mode = data == null ? CaptureScenes.SINGLE : data.getIntExtra(CaptureScenes.EXTRA_MODE, CaptureScenes.SINGLE);
          int request = mode == CaptureScenes.CERTIFICATE ? IMPORT_CERTIFICATE
              : mode == CaptureScenes.BOARD ? IMPORT_WHITEBOARD : IMPORT;
          pick(receivingDoc, "image/*", request);
        } else if (result == CameraActivity.RESULT_IMPORT_FILE) pickImages(receivingDoc);
        else {
          replacePage = 0;
          insertAfter = 0;
          if (doc == 0 && embeddedScan()) finish();
        }
      }
      return;
    }
    if (result != RESULT_OK || data == null) {
      if (code == EXPORT && !pendingPdf.isEmpty()) {TransferProvider.file(this,pendingPdf).delete();pendingPdf="";}
      replacePage = 0;
      insertAfter = 0;
      if (doc == 0 && embeddedScan() && (code == IMPORT || code == IMPORT_CERTIFICATE || code == IMPORT_WHITEBOARD)) finish();
      return;
    }
    if (code == OCR_MODEL && data.getData() != null) {
      Uri uri=data.getData();
      job(ScanActivity.this.getString(R.string.scan_caption_importing_local_language_model), () -> OfflineOcr.install(this,uri), lang -> {
        ScanPreferences.ocrLanguage(this,lang);draw();
      });
      return;
    }
    if (code == IMPORT || code == IMPORT_CERTIFICATE || code == IMPORT_WHITEBOARD) {
      LinkedHashSet<Uri> uris = new LinkedHashSet<>();
      ClipData clip = data.getClipData();
      if (clip != null)
        for (int i = 0; i < clip.getItemCount(); i++) {
          Uri u = clip.getItemAt(i).getUri();
          if (u != null) uris.add(u);
        }
      if (data.getData() != null) uris.add(data.getData());
      uris.removeIf(
          u -> !"content".equals(u.getScheme()) || TransferProvider.AUTH.equals(u.getAuthority()));
      if (!uris.isEmpty()) {
        if (code == IMPORT) importImages(new ArrayList<>(uris), receivingDoc);
        else {
          int mode = code == IMPORT_CERTIFICATE ? CaptureScenes.CERTIFICATE : CaptureScenes.BOARD;
          Intent scene = new Intent().putExtra(CaptureScenes.EXTRA_MODE, mode).putExtra("fromGallery", true);
          importImages(new ArrayList<>(uris), receivingDoc, mode == CaptureScenes.BOARD, scene);
        }
      }
    }
    if (code == EXPORT_SOURCES && data.getData() != null) {
      final Uri output = data.getData();
      final long source = receivingDoc;
      job(
          ScanActivity.this.getString(R.string.scan_caption_saving_original_page_images),
          () -> {
            List<Store.Page> pages = store.pages(source);
            if (pages.isEmpty()) throw new ScanNotice(ScanActivity.this.getString(R.string.scan_caption_this_document_has_no_pages));
            try (OutputStream stream = getContentResolver().openOutputStream(output, "wt")) {
              if (stream == null) throw new ScanNotice(ScanActivity.this.getString(R.string.scan_caption_could_not_open_the_zip_destination));
              try (java.util.zip.ZipOutputStream zip =
                  new java.util.zip.ZipOutputStream(new BufferedOutputStream(stream))) {
                zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION);
                byte[] chunk = new byte[65536];
                for (int i = 0; i < pages.size(); i++) {
                  java.util.zip.ZipEntry entry =
                      new java.util.zip.ZipEntry(
                          String.format(Locale.ROOT, "page-%04d.jpg", i + 1));
                  zip.putNextEntry(entry);
                  try (InputStream input =
                      new BufferedInputStream(
                          new FileInputStream(new File(store.photos, pages.get(i).file)))) {
                    int count;
                    while ((count = input.read(chunk)) != -1) zip.write(chunk, 0, count);
                  }
                  zip.closeEntry();
                }
              }
            }
            return pages.size();
          },
          count ->
              Toast.makeText(this, ScanActivity.this.getString(R.string.scan_caption_saved_originals, count), Toast.LENGTH_LONG)
                  .show());
      return;
    }
    if (code == EXPORT && data.getData() != null) {
      Uri output = data.getData();
      long source = receivingDoc;
      String selectedPdf = pendingPdf; pendingPdf = "";
      job(
          ScanActivity.this.getString(R.string.scan_caption_saving_pdf),
          () -> {
            try (OutputStream stream = getContentResolver().openOutputStream(output, "wt")) {
              if (stream == null) throw new ScanNotice(ScanActivity.this.getString(R.string.scan_caption_document_provider_did_not_open_this_file));
              if (selectedPdf.isEmpty()) Images.pdf(store, store.pages(source), stream);
              else {
                File cached = TransferProvider.file(this,selectedPdf);
                try (InputStream input = new FileInputStream(cached)) {
                  byte[] buffer = new byte[65536];int count;
                  while((count=input.read(buffer))!=-1)stream.write(buffer,0,count);
                } finally {cached.delete();}
              }
            }
            return true;
          },
          ok -> {
            returnPdf(output);
          });
    }
  }

  /** Decide orientation once for each new page after its stored crop. Keep its orientation when evidence is weak. */
  private int classifyUpright(File file, String crop) {
    return classifyUpright(file, crop, null);
  }

  /** [photo]: the photo already read at 1120 px (#1207), left for the caller to recycle; null reads it here. */
  private int classifyUpright(File file, String crop, Bitmap photo) {
    Bitmap source = null, page = null;
    try {
      source = photo != null ? photo : Images.readPage(file, ImportReads.UPRIGHT_SIDE); // PageJpeg applies imported EXIF orientation here.
      page = source;
      if (crop != null && !crop.isEmpty() && !CaptureScenes.preserveSource(crop))
        page = ClassicRectifier.render(source, Images.corners(crop), 1120);
      int turn = ScanRust.uprightTurn(this, page);
      return turn >= 0 && turn < 4 ? turn : 0;
    } catch (Exception | LinkageError | OutOfMemoryError failure) {
      android.util.Log.w("PdfCraftScan", "Page orientation left unchanged", failure);
      return 0;
    } finally {
      if (page != null && page != source) page.recycle();
      if (source != null && source != photo) source.recycle();
    }
  }

  void importImages(List<Uri> uris, long dest) {
    importImages(uris, dest, false);
  }

  private void importImages(List<Uri> uris, long dest, boolean openDocument) {
    importImages(uris, dest, openDocument, null);
  }

  private void importImages(List<Uri> uris, long dest, boolean openDocument, Intent capture) {
    importImages(uris, dest, openDocument, capture, null);
  }

  private void importImages(List<Uri> uris, long dest, boolean openDocument, Intent capture,
                           Bitmap capturePreview) {
    if (busy) return;
    boolean quick = ScanFlowFacts.quickImport(getIntent().getAction(),
        capture == null && replacePage == 0, dest != 0, getIntent().getBooleanExtra(EXTRA_INSERT, false),
        BookScanFacts.options(this).getQuickPhotoScan(), ScanFlowFacts.importScreenEverywhere(this));
    final PhotoImport stage = quick ? new PhotoImport(this, uris.size(), dest) : null;
    if (stage != null) ScanFlowFacts.importScreen(dest != 0 ? "add" : String.valueOf(getIntent().getAction()), uris.size());
    importing = stage;
    final int preferred = ScanPreferences.enhanceMode(this);
    final SceneOutput scene = new SceneOutput(capture);
    // the camera's photos and their record go once the pages are saved; a failed import keeps them (#1221)
    final CameraBatch record = CameraBatch.of(this, capture);
    final int defaultMode = scene.pageFilter(this, preferred);
    final boolean saveGallery = capture != null && !capture.getBooleanExtra("fromStoredPage",false) && !capture.getBooleanExtra("fromGallery",false) && ScanPreferences.gallery(this);
    long replace = replacePage;
    int[] look = replace == 0 ? null : replacementLook;
    replacementLook = null;
    replacePage = 0;
    long after = replace == 0 ? insertAfter : 0;
    insertAfter = 0;
    // pages of an imported PDF come in as they are (#1206); camera scenes never carry PDFs
    final boolean pdfAsIs = (scene.mode == CaptureScenes.SINGLE || scene.mode == CaptureScenes.BATCH)
        && PdfImportFacts.asIs(this);
    final HashSet<String> asIsPages = new HashSet<>();
    final boolean readOnce = ImportReads.enabled(this);
    final boolean gridFirst = GridFirst.enabled(this);
    final long importStarted = android.os.SystemClock.uptimeMillis();
    // files that could not be read, left out of an import of several (set by the job, read when it is done)
    final int[] unread = {0};
    job(
        ScanActivity.this.getString(R.string.scan_caption_adding_pages),
        capturePreview,
        () -> {
          ArrayList<String> inputs = new ArrayList<>();
          List<String> files = scene.files;
          boolean committed = false;
          Store.Page old = null;
          try {
            int read = 0, pdfFiles = 0, pdfPages = 0;
            Exception unreadable = null;
            long pdfStarted = android.os.SystemClock.uptimeMillis();
            for (Uri u : uris) {
              if (stage != null) stage.step(R.string.scan_photo_read, read++, uris.size());
              try {
                // a PDF is known by its type, or by its first bytes when the provider doesn't say (#1206)
                if (PdfImportFacts.isPdf(this, u)) {
                  List<String> pages = PdfImport.read(this, store, u,
                      stage == null ? null : (page, count) -> stage.step(R.string.scan_photo_pdf_page, page, count));
                  inputs.addAll(pages);
                  if (pdfAsIs) asIsPages.addAll(pages);
                  pdfFiles++;
                  pdfPages += pages.size();
                }
                else inputs.add(Images.ingest(this, store, u));
              } catch (IOException | RuntimeException failure) {
                // one unreadable file among several is left out; Cancel and camera photos still stop here
                if (!ScanKeep.leaveOut(failure, uris.size(), capture == null)) throw failure;
                android.util.Log.w("PdfCraftScan", "File left out of the import", failure);
                if (unreadable == null) unreadable = failure;
                unread[0]++;
              }
            }
            if (unread[0] > 0) {
              ScanKeep.leftOut(unread[0], uris.size());
              if (inputs.isEmpty()) throw unreadable;
            }
            if (pdfFiles > 0)
              PdfImportFacts.logged(pdfPages, pdfFiles, !asIsPages.isEmpty(), android.os.SystemClock.uptimeMillis() - pdfStarted);
            boolean autoUpright = (scene.mode == CaptureScenes.SINGLE || scene.mode == CaptureScenes.BATCH)
                && ScanRust.autoUprightEnabled(this);
            // #1207: several pages open the grid now and have their edges found after it opens
            if (GridFirst.applies(stage != null, capture == null && replace == 0, scene.mode, inputs.size(), gridFirst))
              scene.defer(inputs, asIsPages);
            // #1207: one read of each photo for both its edges and its upright check
            else scene.prepare(store, inputs, preferred, stage, asIsPages,
                autoUpright && readOnce ? (file, crop, photo) -> classifyUpright(file, crop, photo) : null);
            if (files.isEmpty()) throw new ScanNotice(ScanActivity.this.getString(R.string.scan_caption_there_are_no_pages_in_this_selection));
            for (Store.Page p : store.pages(dest)) if (p.id == replace) old = p;
            int[] uprightTurns = new int[files.size()];
            // both halves of a stored spread are cut from its photo, so both lie as it did
            boolean halves = capture != null && capture.getBooleanExtra("fromStoredPage", false);
            for (int i = 0; i < files.size(); i++) {
              int found = i < scene.turns.size() ? scene.turns.get(i) : -1;
              // a new photo has its own way up: the old one's turn is kept only when nothing checks it
              if (old != null && (halves || i == 0 && !autoUpright)) uprightTurns[i] = old.turns;
              else if (found >= 0) uprightTurns[i] = found;
              else if (autoUpright && !asIsPages.contains(files.get(i))) {
                if (stage != null) stage.step(R.string.scan_photo_align, i, files.size());
                uprightTurns[i] = classifyUpright(new File(store.photos, files.get(i)), scene.crops.get(i));
              }
            }
            if (stage != null) stage.saving();
            String title = getString(R.string.scan_caption_scan) + getString(R.string.common_list_separator)
                + new SimpleDateFormat("MMM d, HH:mm", getResources().getConfiguration().getLocales().get(0)).format(new Date());
            android.database.sqlite.SQLiteDatabase db = store.getWritableDatabase();
            db.beginTransaction();
            long used = dest, first = 0;
            try {
              if (old != null) {
                store.replace(old, files.get(0));
                first = old.id;
                if (files.size() > 1) {
                  db.execSQL("UPDATE pages SET ord=ord+? WHERE doc=? AND ord>?",new Object[]{files.size()-1,dest,old.ord});
                  store.append(dest,title,files.subList(1,files.size()));
                  for(int i=1;i<files.size();i++)db.execSQL("UPDATE pages SET ord=? WHERE doc=? AND file=?",new Object[]{old.ord+i,dest,files.get(i)});
                }
              } else {
                used = store.append(dest, title, files);
                Store.Page anchor = null;
                if (after != 0 && used == dest)
                  for (Store.Page p : store.pages(dest)) if (p.id == after) anchor = p;
                if (anchor != null) {
                  // Insert page from the grid (#1057): the new pages go right after the anchor
                  db.execSQL("UPDATE pages SET ord=ord+? WHERE doc=? AND ord>?", new Object[]{files.size(), dest, anchor.ord});
                  for (int i = 0; i < files.size(); i++)
                    db.execSQL("UPDATE pages SET ord=? WHERE doc=? AND file=?", new Object[]{anchor.ord + 1 + i, dest, files.get(i)});
                  PageOrder.logOrganized("insert", files.size(), store.pages(dest).size());
                }
                for (Store.Page p : store.pages(used))
                  if (p.file.equals(files.get(0))) {
                    first = p.id;
                    break;
                  }
              }
              for (int i = 0; i < files.size(); i++)
                db.execSQL(
                    "UPDATE pages SET corners=?,filter=?,gallery_pending=?,batch_render=?,turns=? WHERE file=?",
                    new Object[] {scene.crops.get(i), PdfImportFacts.startLook(asIsPages.contains(files.get(i)), defaultMode), saveGallery ? 1 : 0, files.size() > 1 || (old != null && old.batchRender) ? 1 : 0, uprightTurns[i], files.get(i)});
              if (old != null && look != null) {
                db.execSQL("UPDATE pages SET filter=?,brightness=?,contrast=?,sharpness=?,look_options=? WHERE id=?",
                    new Object[]{look[0],look[1],look[2],look[3],look.length > 4 ? look[4] : ProScanOptions.DEFAULT,old.id});
              }
              store.rememberSources(used, scene.originals);
              db.setTransactionSuccessful();
            } finally {
              db.endTransaction();
            }
            committed = true;
            if (old != null) new File(store.photos, old.file).delete();
            return new long[] {used, first, files.size()};
          } finally {
            if (committed && record != null) record.saved();
            if (!committed) {
              LinkedHashSet<String> created = new LinkedHashSet<>(inputs);
              created.addAll(files);
              for (String f : created) new File(store.photos, f).delete();
            }
            for (Uri u : uris) {
              if (TransferProvider.AUTH.equals(u.getAuthority()))
                TransferProvider.file(this, u.getLastPathSegment()).delete();
              else if ("file".equals(u.getScheme()) && u.getPath() != null) {
                try {
                  File local = new File(u.getPath()).getCanonicalFile();
                  if ((record == null || committed) && new File(getCacheDir(), "capture").getCanonicalFile().equals(local.getParentFile()))
                    local.delete();
                } catch (IOException e) {
                  android.util.Log.w("PdfCraftScan", "Could not locate temporary capture", e);
                }
              }
            }
          }
        },
        ids -> {
          if (stage != null) {
            stage.complete(target -> {
              target.openImportedPhotos(ids, scene, stage);
              target.tellLeftOut(unread[0]);
              int pending = 0;
              for (String crop : scene.crops) if (GridFirst.pending(crop)) pending++;
              if (pending > 0) {
                GridFirst.opened(scene.files.size(), pending, android.os.SystemClock.uptimeMillis() - importStarted);
                target.findPendingEdges(ids[0]);
              }
            });
            return;
          }
          doc = ids[0];
          boolean modify = capture != null && capture.getBooleanExtra("modifyBatch", false);
          if (modify) {
            List<Store.Page> saved = store.pages(doc);
            active = saved.get(saved.size()-1).id;
          } else active = openDocument || galleryBatch(capture, ids[2]) ? 0 : ids[1];
          docTab = 0;
          if (active == 0 && galleryBatch(capture, ids[2])) {
            makeAllTiles = true;
            ScanTileFacts.importedToGrid((int) ids[2]);
          }
          boolean cameraSingle = capture != null && capture.getIntExtra(CaptureScenes.EXTRA_MODE, -1) == CaptureScenes.SINGLE;
          nextEditor = cameraSingle || modify ? EditorSurface.FILTER
              : openDocument ? EditorSurface.EDIT : EditorSurface.CROP;
          openingCapturePreview = capturePreview;
          try { draw(); }
          finally {
            openingCapturePreview = null;
            openingPhotos = null;
          }
          tellLeftOut(unread[0]);
          if (openDocument && saveGallery) publishScansToGallery(doc, 0);
        });
  }

  private void tellLeftOut(int files) {
    if (files > 0) Toast.makeText(this,
        getResources().getQuantityString(R.plurals.scan_import_left_out, files, files), Toast.LENGTH_LONG).show();
  }

  /** Pages whose edges are queued on [worker] now (#1207), main thread only, so a redraw does not queue them twice. */
  private final java.util.Set<Long> findingEdges = new java.util.HashSet<>();
  private long edgesStarted;

  boolean findingEdges() {
    return !findingEdges.isEmpty();
  }

  /**
   * #1207: finds, one after another on [worker], the edges and upright turn of each page of
   * [document] still stored with the pending whole-photo crop, page 1 first. Each page is written
   * only while it still has that crop, so a crop the person set in between is kept, and its tile
   * switches to the cut-out page. A Save or Share queued meanwhile runs after them on the same
   * worker. Called after a grid-first import and whenever the grid opens, so pages left pending
   * when the scanner was closed are found too.
   */
  void findPendingEdges(long document) {
    if (document == 0) return;
    List<Store.Page> pages = store.pages(document);
    int total = pages.size();
    boolean autoUpright = ScanRust.autoUprightEnabled(this);
    for (int i = 0; i < total; i++) {
      Store.Page p = pages.get(i);
      if (!GridFirst.pending(p.corners) || !findingEdges.add(p.id)) continue;
      if (findingEdges.size() == 1) edgesStarted = android.os.SystemClock.uptimeMillis();
      final long id = p.id;
      final int index = i;
      try {
        worker.execute(() -> findEdges(document, id, index, total, autoUpright));
      } catch (java.util.concurrent.RejectedExecutionException closing) {
        findingEdges.remove(id);
        return;
      }
    }
  }

  private void findEdges(long document, long id, int index, int total, boolean autoUpright) {
    long started = android.os.SystemClock.uptimeMillis();
    // just this page: reading them all for each one made a long import slower page by page
    Store.Page page = store.pagesById(Collections.singletonList(id)).get(id);
    boolean changed = false, failed = false;
    int turn = 0;
    if (page != null && GridFirst.pending(page.corners)) {
      File file = new File(store.photos, page.file);
      String crop = Store.FULL;
      PhotoFrameCheck frame = new PhotoFrameCheck(index + 1, total);
      turn = page.turns;
      try {
        Bitmap photo = Images.readPage(file, ImportReads.UPRIGHT_SIDE);
        try {
          Bitmap small = ImportReads.shrink(photo, ImportReads.EDGE_SIDE);
          try {
            crop = Images.guessCrop(this, file, small, true, false, frame);
          } finally {
            if (small != photo) small.recycle();
          }
          crop = frame.finish(this, file, crop);
          if (autoUpright) turn = classifyUpright(file, crop, photo);
        } finally {
          photo.recycle();
        }
      } catch (Exception | LinkageError | OutOfMemoryError unavailable) {
        android.util.Log.w("PdfCraftScan", "Page edges left as the whole photo", unavailable);
        failed = true;
        // the whole photo, marked for a check, as a page whose edges were not found
        crop = ScanFlowFacts.flagFrame(Store.FULL);
      }
      changed = store.foundEdges(document, id, page.corners, crop, turn);
    }
    if (changed) GridFirst.found(index + 1, total, android.os.SystemClock.uptimeMillis() - started, turn != 0, failed);
    final Store.Page shown = changed ? store.pagesById(Collections.singletonList(id)).get(id) : null;
    handler.post(() -> {
      findingEdges.remove(id);
      if (findingEdges.isEmpty() && edgesStarted != 0) {
        GridFirst.allFound(total, android.os.SystemClock.uptimeMillis() - edgesStarted);
        edgesStarted = 0;
      }
      if (isDestroyed() || isFinishing()) return;
      if (shown != null && docSurface != null && doc == document) docSurface.pageFound(shown);
    });
  }

  /** New photo imports only. Retakes, camera results and insertions keep their own flow. */
  private void openImportedPhotos(long[] ids, SceneOutput scene, PhotoImport stage) {
    doc = ids[0];
    int count = (int) ids[2];
    active = galleryBatch(null, count) ? 0 : ids[1];
    docTab = 0;
    if (active == 0) {
      makeAllTiles = true;
      ScanTileFacts.importedToGrid(count);
      openingPhotos = stage.placeholders(scene.files);
    }
    boolean enhance = ScanFlowFacts.enhanceFirst(true, count, scene.crops.get(0));
    ScanFlowFacts.photoResult(count, enhance);
    nextEditor = enhance ? EditorSurface.FILTER : EditorSurface.CROP;
    try { draw(); }
    finally { openingPhotos = null; }
  }

  /**
   * Several photos or files picked to import open the document's page grid, where every page is
   * made one after another in front of the user, instead of the first page's Crop. The user then
   * picks Crop, a filter or Batch Edit. A camera capture (which carries a scene) keeps its flow.
   */
  static boolean galleryBatch(Intent capture, long pages) {
    return capture == null && pages > 1;
  }

  /** The two halves take the page's place as new photos, so marks drawn on it can't come along: asked first. */
  void splitStoredSpread(Store.Page page) {
    if (page.ink == null || page.ink.isEmpty() || page.ink.equals("[]")) {
      splitSpread(page);
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle(getString(R.string.root_discard_title, getString(R.string.scan_caption_markup)))
        .setMessage(R.string.root_discard_body)
        .setPositiveButton(R.string.root_discard, (d, w) -> splitSpread(page))
        .setNegativeButton(R.string.scan_caption_cancel, null)
        .show();
  }

  private void splitSpread(Store.Page page) {
    job(ScanActivity.this.getString(R.string.scan_caption_opening_book_spread), () -> Images.readPage(new File(store.photos,page.file), 1000), preview ->
        CaptureScenes.bookDialog(this,preview,new File(store.photos,page.file),worker,shape -> {
          String tempName="capture-"+UUID.randomUUID()+".jpg";
          job(ScanActivity.this.getString(R.string.scan_caption_preparing_spread), () -> {
            File temp=TransferProvider.file(this,tempName);
            try(InputStream input=new FileInputStream(new File(store.photos,page.file));OutputStream out=new FileOutputStream(temp)){
              byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1)out.write(buffer,0,n);
            } catch(Exception e){temp.delete();throw e;}
            return TransferProvider.uri(tempName);
          }, uri -> {
            Intent geometry=new Intent().putExtra(CaptureScenes.EXTRA_MODE,CaptureScenes.BOOK).putExtra("fromStoredPage",true);
            geometry.putStringArrayListExtra(CaptureScenes.EXTRA_BOOK,new ArrayList<>(Collections.singletonList(shape)));
            replacePage=page.id;importImages(Collections.singletonList(uri),page.doc,true,geometry);
          });
        },()->{}));
  }

  void publishScansToGallery(long document, long page) {
    if (!ScanPreferences.gallery(this)) return;
    job(ScanActivity.this.getString(R.string.scan_caption_saving_scans_to_gallery), () -> GalleryOutput.publish(this, store, document, page),
        count -> {if (count > 0) Toast.makeText(this, ScanActivity.this.getString(R.string.scan_caption_saved_to_gallery), Toast.LENGTH_SHORT).show();});
  }

  void setGalleryEnabled(boolean enabled) {
    ScanPreferences.option(this, "save_gallery", enabled);
    draw();
  }

  void openScannedPdf() {
    if (busy || doc == 0) return;
    final long document = doc;
    if (store.firstPage(document) == null) {
      finish();
      return;
    }
    if (editor != null) editor.detach();
    job(getString(R.string.scan_caption_preparing_pdf), () -> {
      List<Store.Page> pages = store.pages(document);
      if (pages.isEmpty()) throw new ScanNotice(getString(R.string.scan_caption_there_are_no_pages_to_export));
      File dir = new File(getFilesDir(), "scan-pdfs");
      java.nio.file.Files.createDirectories(dir.toPath());
      // A PDF already opened in a host tab may have its own annotations and edits.
      File pdf = new File(dir, "Scan-" + document + "-" + UUID.randomUUID() + ".pdf");
      File temp = File.createTempFile("preparing-", ".pdf", dir);
      try {
        try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(temp))) {
          Images.pdf(store, pages, stream, this::readingPage);
        }
        java.nio.file.Files.move(temp.toPath(), pdf.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      } finally {
        temp.delete();
      }
      if (ScanPreferences.gallery(this) && pages.stream().anyMatch(p -> p.galleryPending)) {
        try { GalleryOutput.publish(this, store, document, 0); }
        catch (IOException failure) { handler.post(() -> Toast.makeText(this, ScanNotice.wordsOf(this, failure), Toast.LENGTH_LONG).show()); }
      }
      return androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".files",
          pdf, store.title(document) + ".pdf");
    }, this::returnPdf);
  }

  private void returnPdf(Uri uri) {
    boolean insert = getIntent().getBooleanExtra(EXTRA_INSERT, false);
    Intent result = new Intent().setDataAndType(uri, "application/pdf")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .putExtra(EXTRA_INSERT, insert)
        .putExtra(EXTRA_REOPEN_SCANNER_ON_VIEWER_EXIT, !insert);
    setResult(RESULT_OK, result);
    finish();
  }

  void savePdf(long id) {
    PdfOptions.choose(this,id,false,picked -> {
      if (getIntent().getBooleanExtra(EXTRA_INSERT, false)) {
        Uri uri = TransferProvider.uri(picked.files.get(0).getName());
        setResult(RESULT_OK, new Intent().setData(uri).putExtra(EXTRA_INSERT, true));
        finish();
        return;
      }
      pendingPdf = picked.files.get(0).getName();
      choosePdfDestination(id);
    });
  }

  private void choosePdfDestination(long id) {
    receivingDoc = id;
    Intent file =
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .setType("application/pdf")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE, store.title(id).replaceAll("[/\\\\]", "-") + ".pdf");
    try {
      startActivityForResult(file, EXPORT);
    } catch (ActivityNotFoundException e) {
      if (!pendingPdf.isEmpty()) {TransferProvider.file(this,pendingPdf).delete();pendingPdf="";}
      error(e);
    }
  }

  void saveOriginalImages(long id) {
    receivingDoc = id;
    Intent picker =
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/zip")
            .putExtra(Intent.EXTRA_TITLE, "pdfcraft-original-pages.zip");
    try {
      startActivityForResult(picker, EXPORT_SOURCES);
    } catch (ActivityNotFoundException e) {
      error(e);
    }
  }

  void sharePdf(long id) {
    sharePdf(id, false);
  }

  void sharePdf(long id, boolean separatePages) {
    sharePdf(id, null, separatePages);
  }

  void sharePdf(long id, Set<Long> only, boolean separatePages) {
    PdfOptions.choose(this,id,only,separatePages,picked -> {
      ArrayList<Uri> uris=new ArrayList<>();
      for(File f:picked.files)uris.add(TransferProvider.uri(f.getName()));
      Intent share = new Intent(separatePages ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND)
          .setType("application/pdf").putExtra(Intent.EXTRA_SUBJECT,store.title(id))
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      if(separatePages)share.putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris);
      else share.putExtra(Intent.EXTRA_STREAM,uris.get(0));
      ClipData clip=ClipData.newRawUri("PDF",uris.get(0));for(int i=1;i<uris.size();i++)clip.addItem(new ClipData.Item(uris.get(i)));
      share.setClipData(clip);startActivity(Intent.createChooser(share,separatePages?ScanActivity.this.getString(R.string.scan_caption_share_page_pdfs):ScanActivity.this.getString(R.string.scan_caption_share_pdf)));
    });
  }

  void shareImages(long id, boolean tall) {
    shareImages(id, null, tall);
  }

  void shareImages(long id, Set<Long> only, boolean tall) {
    job(
        ScanActivity.this.getString(R.string.scan_caption_preparing_images),
        () -> ImageExport.make(this, store, PdfOptions.pages(this, id, only), tall),
        items -> {
          Intent send =
              new Intent(items.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
                  .setType("image/jpeg")
                  .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
          if (items.size() == 1) send.putExtra(Intent.EXTRA_STREAM, items.get(0));
          else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, items);
          ClipData clip = ClipData.newRawUri("Scanned pages", items.get(0));
          for (int i = 1; i < items.size(); i++) clip.addItem(new ClipData.Item(items.get(i)));
          send.setClipData(clip);
          startActivity(Intent.createChooser(send, ScanActivity.this.getString(R.string.scan_caption_share_scan)));
        });
  }

  void chooseOcrLanguage() {
    String[] installed=OfflineOcr.languages(this);
    String[] labels=new String[installed.length+1];for(int i=0;i<installed.length;i++)labels[i]=OfflineOcr.label(this,installed[i]);labels[installed.length]=ScanActivity.this.getString(R.string.scan_caption_import_local_language_model);
    new AlertDialog.Builder(this).setTitle(ScanActivity.this.getString(R.string.scan_caption_ocr_language)).setItems(labels,(dialog,index)->{
      if(index<installed.length){ScanPreferences.ocrLanguage(this,installed[index]);draw();}
      else startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),OCR_MODEL);
    }).show();
  }

  void openSavedText(Store.Page page) {
    openSavedText(page,false);
  }

  /** With [onPage] (Edit Text, #1043), a changed line is changed on the page too. */
  void openSavedText(Store.Page page,boolean onPage) {
    if(page.ocrLayout!=null&&!page.ocrLayout.isEmpty())OcrRegions.show(this,page,onPage);
    else showText(page.ocr);
  }

  /** Edit Text (#1043): the page's lines to change on the page, read first when they are not yet. */
  void editText(Store.Page p) {
    if(p.ocr.isEmpty()||p.ocrLayout==null||p.ocrLayout.isEmpty()||ScanTextLayer.outdated(p.ocrLayout,ScanPreferences.ocrLanguage(this)))readText(p,true);
    else openSavedText(p,true);
  }

  void readText(Store.Page p) {
    readText(p,false);
  }

  void readText(Store.Page p,boolean onPage) {
    job(ScanActivity.this.getString(R.string.scan_caption_reading_text_on_this_device), () -> {
      Bitmap bitmap=Images.render(store,p,2450);
      try {
        org.json.JSONObject result=OfflineOcr.recognize(this,bitmap);
        p.ocr=result.getString("text");p.ocrLayout=result.toString();store.edit(p);return p;
      } finally {bitmap.recycle();}
    }, page -> {draw();openSavedText(page,onPage);if(page.galleryPending)publishScansToGallery(page.doc,page.id);});
  }

  void showText(String value) {
    TextView tv =
        text(
            value.isEmpty()
                ? ScanActivity.this.getString(R.string.scan_caption_no_text_recognized_try_a_tighter_crop_a_different_ocr_language_or_another_filter)
                : value,
            16,
            theme.ink,
            false);
    tv.setTextIsSelectable(true);
    tv.setPadding(dp(18), dp(12), dp(18), dp(12));
    ScrollView scroll = new ScrollView(this);
    scroll.addView(tv);
    AlertDialog.Builder dlg =
        new AlertDialog.Builder(this)
            .setTitle(ScanActivity.this.getString(R.string.scan_caption_recognized_text))
            .setView(scroll)
            .setNegativeButton(ScanActivity.this.getString(R.string.scan_caption_close), null);
    if (!value.isEmpty()) {
      dlg.setPositiveButton(
          ScanActivity.this.getString(R.string.scan_caption_copy),
          (d, w) -> {
            android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("Page text", value));
          });
      dlg.setNeutralButton(
          ScanActivity.this.getString(R.string.scan_caption_share),
          (d, w) ->
              startActivity(
                  Intent.createChooser(
                      new Intent(Intent.ACTION_SEND)
                          .setType("text/plain")
                          .putExtra(Intent.EXTRA_TEXT, value),
                      ScanActivity.this.getString(R.string.scan_caption_share_text))));
    }
    dlg.show();
  }

  @Override
  public void onBackPressed() {
    if (importing != null) {
      importing.cancel();
      return;
    }
    if (busy) return;
    if (editor != null) {
      editor.back();
    } else if (active != 0) {
      active = 0;
      draw();
    } else if (picking && docSurface != null) {
      docSurface.endPicking();
    } else if (doc != 0) {
      if (embeddedScan() && !getIntent().getBooleanExtra(EXTRA_INSERT, false)) finish();
      else if (ACTION_EDIT_DRAFT.equals(getIntent().getAction()) && !getIntent().getBooleanExtra(EXTRA_INSERT, false)) finish();
      else openScannedPdf();
    } else super.onBackPressed();
  }
}
