package org.folioscan.mobile;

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
  public static final String ACTION_CAMERA = "pdfcraft.scan.CAMERA";
  public static final String ACTION_PHOTOS = "pdfcraft.scan.PHOTOS";
  static final int INK = 0xff202020;
  static final int CAMERA = 11, IMPORT = 12, EXPORT = 13, EXPORT_SOURCES = 14, OCR_MODEL = 15;
  private static final int IMPORT_CERTIFICATE = 16, IMPORT_WHITEBOARD = 17;
  Store store;
  long doc = 0, active = 0;
  String cameraFile = "", query = "", pendingPdf = "";
  long receivingDoc, replacePage;
  int[] replacementLook;
  boolean extractAfterScan = false;
  boolean busy = false;
  EditorSurface editor;
  int libraryTab = 0, docTab = 0;
  DocumentSurface docSurface;
  int nextEditor = EditorSurface.EDIT;
  Bundle restoredEditor;
  final ExecutorService worker = Executors.newSingleThreadExecutor();
  final android.util.LruCache<String, Bitmap> documentThumbnails = new android.util.LruCache<>(48);
  final Handler handler = new Handler(Looper.getMainLooper());

  interface Job<T> {
    T run() throws Exception;
  }

  interface Done<T> {
    void accept(T value);
  }

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    PageJpeg.configure(this);
    ScanFilters.initialize(this);
    SuppliedPro.initialize(this);
    SuppliedClassic.initialize(this);
    store = new Store(this);
    if (b != null) {
      doc = b.getLong("doc");
      pendingPdf=b.getString("pendingPdf","");
      active = b.getLong("active");
      receivingDoc = b.getLong("receivingDoc");
      cameraFile = b.getString("capture", "");
      query = b.getString("query", "");
      replacePage = b.getLong("replacePage");
      replacementLook = b.getIntArray("replacementLook");
      restoredEditor = b.getBundle("editor");
      libraryTab = b.getInt("libraryTab");
      docTab = b.getInt("docTab");
      extractAfterScan = b.getBoolean("extractAfterScan");
    }
    for (File file : Optional.ofNullable(getCacheDir().listFiles()).orElse(new File[0]))
      if (file.getName().matches("(?:scan|capture)-[a-f0-9-]{36}(?:-page-[0-9]{4,})?[.](?:jpg|pdf)")
          && System.currentTimeMillis() - file.lastModified() > 7L * 24 * 3600 * 1000)
        file.delete();
    draw();
    if (b == null) {
      String action = getIntent().getAction();
      if (ACTION_CAMERA.equals(action)) launchCamera(0);
      else if (ACTION_PHOTOS.equals(action)) pick(0, "image/*");
      else external(getIntent());
    }
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    worker.shutdown();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putLong("doc", doc);
    b.putString("pendingPdf",pendingPdf);
    b.putLong("active", active);
    b.putLong("receivingDoc", receivingDoc);
    b.putString("capture", cameraFile);
    b.putString("query", query);
    b.putLong("replacePage", replacePage);
    b.putIntArray("replacementLook",replacementLook);
    b.putInt("libraryTab", libraryTab);
    b.putInt("docTab", docTab);
    b.putBoolean("extractAfterScan", extractAfterScan);
    if (editor != null) b.putBundle("editor", editor.save());
  }

  void external(Intent intent) {
    if (intent == null || intent.getType() == null || !intent.getType().startsWith("image/"))
      return;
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
  }

  @Override public void setContentView(View view) {
    if (Build.VERSION.SDK_INT >= 35) {
      view.setOnApplyWindowInsetsListener((v,insets)->{
        android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()
            | android.view.WindowInsets.Type.displayCutout());
        v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
        return insets;
      });
    }
    super.setContentView(view);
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

  void space(LinearLayout parent, int n) {
    View v = new View(this);
    parent.addView(v, new LinearLayout.LayoutParams(1, dp(n)));
  }

  TextView text(String s, int sp, int color, boolean strong) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextColor(color);
    t.setTextSize(sp);
    if (strong) t.setTypeface(Typeface.create("sans-serif-medium", 0));
    return t;
  }

  void draw() {
    if (isDestroyed()) return;
    docSurface = null;
    if (editor != null) editor.generation.incrementAndGet();
    editor = null;
    if (doc != 0 && active != 0) {
      List<Store.Page> items = store.pages(doc);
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
      new LibrarySurface(this).screen();
      return;
    }
    docSurface = new DocumentSurface(this);
    docSurface.show();
  }

  String pageCount(int count) {
    return count + " " + (count == 1 ? "page" : "pages");
  }

  void addMenu() {
    new AlertDialog.Builder(this)
        .setItems(
            new String[] {ScanActivity.this.getString(R.string.scan_caption_scan_with_camera), ScanActivity.this.getString(R.string.scan_caption_import_images_or_pdf)},
            (dialog, n) -> {
              if (n == 0) launchCamera(doc);
              else pickImages(doc);
            })
        .show();
  }

  void retake(Store.Page p) {
    replacePage = p.id;
    replacementLook = new int[]{p.filter,p.brightness,p.contrast,p.sharpness};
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
          .setMessage(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
          .setPositiveButton(ScanActivity.this.getString(R.string.scan_caption_ok), null)
          .show();
  }

  <T> void job(String label, Job<T> task, Done<T> done) {
    if (busy) return;
    busy = true;
    int prior = getRequestedOrientation();
    setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
    ProgressDialog progress = new ProgressDialog(this);
    progress.setMessage(label);
    progress.setCancelable(false);
    progress.show();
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
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                busy = false;
                try {
                  if (problem != null) error(problem);
                  else done.accept(out);
                } finally {
                  setRequestedOrientation(prior);
                }
              });
        });
  }

  void launchCamera(long dest) {
    replacePage = 0;
    openCamera(dest);
  }

  void openCamera(long dest) {
    receivingDoc = dest;
    cameraFile = "capture-" + UUID.randomUUID() + ".jpg";
    Uri u = TransferProvider.uri(cameraFile);
    Intent shot =
        new Intent(this, CameraActivity.class)
            .putExtra(MediaStore.EXTRA_OUTPUT, u)
            .putExtra("replacePage", replacePage != 0)
            .addFlags(
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
    shot.setClipData(ClipData.newRawUri("Camera output", u));
    try {
      startActivityForResult(shot, CAMERA);
    } catch (ActivityNotFoundException e) {
      cameraFile = "";
      error(new Exception(ScanActivity.this.getString(R.string.scan_caption_no_camera_application_is_available_you_can_import_images_instead)));
    }
  }

  void pickImages(long dest) {
    pick(dest, "*/*");
  }

  void pick(long dest, String mime) {
    pick(dest, mime, IMPORT);
  }

  private void pick(long dest, String mime, int request) {
    receivingDoc = dest;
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
    } catch (ActivityNotFoundException e) {
      error(e);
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
        importImages(all, receivingDoc, reviewedBatch, data == null ? new Intent() : data);
      } else {
        TransferProvider.file(this, name).delete();
        if (result == RESULT_FIRST_USER) {
          int mode = data == null ? CaptureScenes.SINGLE : data.getIntExtra(CaptureScenes.EXTRA_MODE, CaptureScenes.SINGLE);
          int request = mode == CaptureScenes.CERTIFICATE ? IMPORT_CERTIFICATE
              : mode == CaptureScenes.BOARD ? IMPORT_WHITEBOARD : IMPORT;
          pick(receivingDoc, "image/*", request);
        } else if (result == CameraActivity.RESULT_IMPORT_FILE) pickImages(receivingDoc);
        else replacePage = 0;
      }
      return;
    }
    if (result != RESULT_OK || data == null) {
      if (code == EXPORT && !pendingPdf.isEmpty()) {TransferProvider.file(this,pendingPdf).delete();pendingPdf="";}
      replacePage = 0;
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
            if (pages.isEmpty()) throw new IOException(ScanActivity.this.getString(R.string.scan_caption_this_document_has_no_pages));
            try (OutputStream stream = getContentResolver().openOutputStream(output, "wt")) {
              if (stream == null) throw new IOException(ScanActivity.this.getString(R.string.scan_caption_could_not_open_the_zip_destination));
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
              if (stream == null) throw new IOException(ScanActivity.this.getString(R.string.scan_caption_document_provider_did_not_open_this_file));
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
            setResult(RESULT_OK, new Intent().setData(output).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            finish();
          });
    }
  }

  void importImages(List<Uri> uris, long dest) {
    importImages(uris, dest, false);
  }

  private void importImages(List<Uri> uris, long dest, boolean openDocument) {
    importImages(uris, dest, openDocument, null);
  }

  private void importImages(List<Uri> uris, long dest, boolean openDocument, Intent capture) {
    final int preferred = ScanPreferences.enhanceMode(this);
    final SceneOutput scene = new SceneOutput(capture);
    final int defaultMode = scene.pageFilter(this, preferred);
    final boolean saveGallery = capture != null && !capture.getBooleanExtra("fromStoredPage",false) && !capture.getBooleanExtra("fromGallery",false) && ScanPreferences.gallery(this);
    long replace = replacePage;
    int[] look = replace == 0 ? null : replacementLook;
    replacementLook = null;
    replacePage = 0;
    job(
        ScanActivity.this.getString(R.string.scan_caption_adding_pages),
        () -> {
          ArrayList<String> inputs = new ArrayList<>();
          List<String> files = scene.files;
          boolean committed = false;
          Store.Page old = null;
          try {
            for (Uri u : uris) {
              if ("application/pdf".equalsIgnoreCase(getContentResolver().getType(u)))
                inputs.addAll(PdfImport.read(this, store, u));
              else inputs.add(Images.ingest(this, store, u));
            }
            scene.prepare(store, inputs, preferred);
            if (files.isEmpty()) throw new IOException(ScanActivity.this.getString(R.string.scan_caption_there_are_no_pages_in_this_selection));
            for (Store.Page p : store.pages(dest)) if (p.id == replace) old = p;
            String title =
                new SimpleDateFormat("'Scan' · MMM d, HH:mm", Locale.getDefault())
                    .format(new Date());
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
                for (Store.Page p : store.pages(used))
                  if (p.file.equals(files.get(0))) {
                    first = p.id;
                    break;
                  }
              }
              for (int i = 0; i < files.size(); i++)
                db.execSQL(
                    "UPDATE pages SET corners=?,filter=?,gallery_pending=?,batch_render=? WHERE file=?",
                    new Object[] {scene.crops.get(i), defaultMode, saveGallery ? 1 : 0, files.size() > 1 || (old != null && old.batchRender) ? 1 : 0, files.get(i)});
              if (old != null && look != null) {
                db.execSQL("UPDATE pages SET filter=?,brightness=?,contrast=?,sharpness=? WHERE id=?",
                    new Object[]{look[0],look[1],look[2],look[3],old.id});
              }
              store.rememberSources(used, scene.originals);
              db.setTransactionSuccessful();
            } finally {
              db.endTransaction();
            }
            committed = true;
            if (old != null) new File(store.photos, old.file).delete();
            return new long[] {used, first};
          } finally {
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
                  if (new File(getCacheDir(), "capture").getCanonicalFile().equals(local.getParentFile()))
                    local.delete();
                } catch (IOException e) {
                  android.util.Log.w("PdfCraftScan", "Could not locate temporary capture", e);
                }
              }
            }
          }
        },
        ids -> {
          doc = ids[0];
          boolean modify = capture != null && capture.getBooleanExtra("modifyBatch", false);
          if (modify) {
            List<Store.Page> saved = store.pages(doc);
            active = saved.get(saved.size()-1).id;
          } else active = openDocument ? 0 : ids[1];
          docTab = 0;
          boolean cameraSingle = capture != null && capture.getIntExtra(CaptureScenes.EXTRA_MODE, -1) == CaptureScenes.SINGLE;
          nextEditor = cameraSingle || modify ? EditorSurface.FILTER : openDocument ? EditorSurface.EDIT : EditorSurface.CROP;
          draw();
          if (openDocument && saveGallery) publishScansToGallery(doc, 0);
        });
  }

  void splitStoredSpread(Store.Page page) {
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
    if (enabled && Build.VERSION.SDK_INT < 29
        && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 27);
      return;
    }
    ScanPreferences.option(this, "save_gallery", enabled);
    draw();
  }

  @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
    super.onRequestPermissionsResult(request, permissions, grants);
    if (request == 27) {
      ScanPreferences.option(this,"save_gallery", grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
      draw();
    }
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
    PdfOptions.choose(this,id,separatePages,picked -> {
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
    job(
        ScanActivity.this.getString(R.string.scan_caption_preparing_images),
        () -> ImageExport.make(this, store, store.pages(id), tall),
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
    String[] labels=Arrays.copyOf(installed,installed.length+1);labels[installed.length]=ScanActivity.this.getString(R.string.scan_caption_import_local_language_model);
    new AlertDialog.Builder(this).setTitle(ScanActivity.this.getString(R.string.scan_caption_ocr_language)).setItems(labels,(dialog,index)->{
      if(index<installed.length){ScanPreferences.ocrLanguage(this,installed[index]);draw();}
      else startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),OCR_MODEL);
    }).show();
  }

  void openSavedText(Store.Page page) {
    if(page.ocrLayout!=null&&!page.ocrLayout.isEmpty())OcrRegions.show(this,page);
    else showText(page.ocr);
  }

  void readText(Store.Page p) {
    job(ScanActivity.this.getString(R.string.scan_caption_reading_text_on_this_device), () -> {
      Bitmap bitmap=Images.render(store,p,2450);
      try {
        org.json.JSONObject result=OfflineOcr.recognize(this,bitmap);
        p.ocr=result.getString("text");p.ocrLayout=result.toString();store.edit(p);return p;
      } finally {bitmap.recycle();}
    }, page -> {draw();openSavedText(page);if(page.galleryPending)publishScansToGallery(page.doc,page.id);});
  }

  void showText(String value) {
    TextView tv =
        text(
            value.isEmpty()
                ? ScanActivity.this.getString(R.string.scan_caption_no_text_recognized_try_a_tighter_crop_a_different_ocr_language_or_another_filter)
                : value,
            16,
            INK,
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
    if (busy) return;
    if (editor != null) {
      editor.back();
    } else if (active != 0) {
      active = 0;
      draw();
    } else if (doc != 0) {
      doc = 0;
      draw();
    } else if (libraryTab != 0) {
      libraryTab = libraryTab == LibrarySurface.SCAN_SETTINGS ? LibrarySurface.ME : 0;
      query = "";
      draw();
    } else super.onBackPressed();
  }
}
