package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.*;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.*;
import java.io.File;
import java.util.*;

final class Store extends SQLiteOpenHelper {
  static final int NEUTRAL_DETAIL = 100;
  static final String FULL = "0,0,1,0,1,1,0,1";
  final File photos;
  final Context context;

  Store(Context c) {
    super(c, StoredNames.database(c), null, 10);
    context = c.getApplicationContext();
    PageJpeg.configure(context);
    photos = new File(c.getFilesDir(), "pages");
    photos.mkdirs();
  }

  /**
   * Every Store opens the same file, and the scanner tab, its thumbnails and the scanner make their
   * own. SQLiteOpenHelper only locks within one instance: on a fresh install two instances opening
   * at once both read version 0 and the second onCreate failed on "table docs already exists". One
   * lock across instances lets the second see the finished database (#1093).
   */
  private static final Object OPEN_LOCK = new Object();
  /** Once this instance holds its connection, later calls skip the shared lock. */
  private volatile boolean opened;

  @Override
  public SQLiteDatabase getWritableDatabase() {
    if (opened) return super.getWritableDatabase();
    synchronized (OPEN_LOCK) {
      SQLiteDatabase db = super.getWritableDatabase();
      opened = true;
      return db;
    }
  }

  @Override
  public SQLiteDatabase getReadableDatabase() {
    if (opened) return super.getReadableDatabase();
    synchronized (OPEN_LOCK) {
      SQLiteDatabase db = super.getReadableDatabase();
      opened = true;
      return db;
    }
  }

  public void onConfigure(SQLiteDatabase db) {
    db.setForeignKeyConstraintsEnabled(true);
  }

  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE docs(id INTEGER PRIMARY KEY,title TEXT NOT NULL,updated INTEGER NOT NULL)");
    db.execSQL(
        "CREATE TABLE pages(id INTEGER PRIMARY KEY,doc INTEGER NOT NULL REFERENCES docs(id) ON"
            + " DELETE CASCADE,file TEXT NOT NULL UNIQUE,ord INTEGER NOT NULL,turns INTEGER NOT"
            + " NULL DEFAULT 0,filter INTEGER NOT NULL DEFAULT 0,corners TEXT NOT NULL DEFAULT"
            + " '0,0,1,0,1,1,0,1',ocr TEXT NOT NULL DEFAULT '',brightness INTEGER NOT NULL DEFAULT"
            + " 0,contrast INTEGER NOT NULL DEFAULT 0,sharpness INTEGER NOT NULL DEFAULT 100,ink TEXT"
            + " NOT NULL DEFAULT '[]')");
    db.execSQL("CREATE INDEX page_order ON pages(doc,ord)");
    addScannerFields(db);
    addPageCorrection(db);
    addSaveProfile(db);
    addLookOptions(db);
    addPageTitle(db);
  }

  /** A page's own title (#1043), shown in the document and written as the PDF's bookmark for it. */
  private static void addPageTitle(SQLiteDatabase db) {
    db.execSQL("ALTER TABLE pages ADD COLUMN title TEXT NOT NULL DEFAULT ''");
  }

  private void addPageCorrection(SQLiteDatabase db) {
    db.execSQL("ALTER TABLE pages ADD COLUMN curved_crop INTEGER NOT NULL DEFAULT 0");
  }

  private static void addSaveProfile(SQLiteDatabase db) {
    db.execSQL("ALTER TABLE pages ADD COLUMN batch_render INTEGER NOT NULL DEFAULT 0");
  }

  /** A page's look choices (#1041): flattening, margin fill, finger removal and the finish. */
  private static void addLookOptions(SQLiteDatabase db) {
    db.execSQL("ALTER TABLE pages ADD COLUMN look_options INTEGER NOT NULL DEFAULT 7");
  }

  /** Versions 8 and 9 kept the look choices under the old column name: copied, the old one left unread. */
  private static void moveLookOptions(SQLiteDatabase db) {
    addLookOptions(db);
    db.execSQL("UPDATE pages SET look_options=" + StoredNames.OLD_LOOK_COLUMN);
  }

  public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    if (oldVersion < 2)
      for (String col : new String[] {"brightness", "contrast", "sharpness"})
        db.execSQL("ALTER TABLE pages ADD COLUMN " + col + " INTEGER NOT NULL DEFAULT 0");
    if (oldVersion < 3) db.execSQL("ALTER TABLE pages ADD COLUMN ink TEXT NOT NULL DEFAULT '[]'");
    if (oldVersion < 4) addScannerFields(db);
    if (oldVersion < 6) addPageCorrection(db);
    if (oldVersion < 7) addSaveProfile(db);
    if (oldVersion < 8) addLookOptions(db);
    else if (oldVersion < 10) moveLookOptions(db);
    if (oldVersion < 9) addPageTitle(db);
    if (oldVersion < 5) {
      // Legacy zero was untouched; nonzero legacy values retain their old displayed slider position.
      db.execSQL("UPDATE pages SET sharpness=CASE WHEN sharpness=0 THEN 100 ELSE max(0,min(100,(sharpness+100)/2)) END");
    }
  }

  private static void addScannerFields(SQLiteDatabase db) {
    db.execSQL("ALTER TABLE pages ADD COLUMN gallery_pending INTEGER NOT NULL DEFAULT 0");
    db.execSQL("ALTER TABLE pages ADD COLUMN ocr_layout TEXT NOT NULL DEFAULT ''");
    db.execSQL("CREATE TABLE capture_sources(doc INTEGER NOT NULL REFERENCES docs(id) ON DELETE CASCADE, file TEXT PRIMARY KEY NOT NULL)");
  }

  void rememberSources(long doc, List<String> sources) {
    for (String file : sources) getWritableDatabase().execSQL("INSERT INTO capture_sources(doc,file) VALUES(?,?)", new Object[]{doc,file});
  }

  /**
   * A draft's id is never given out again (#1011): a PDF made from it names it (`draft-<id>`,
   * #877), and SQLite would hand a deleted newest draft's id to the next one. The highest id ever
   * used is kept beside the database.
   */
  static long nextDocId(long highestInTable, long highestEverUsed) {
    return Math.max(highestInTable, highestEverUsed) + 1;
  }

  private static final String IDS = StoredNames.IDS;
  static final String LAST_DOC_ID = "last_doc_id";

  private long freshDocId(SQLiteDatabase d) {
    long highest = DatabaseUtils.longForQuery(d, "SELECT ifnull(max(id),0) FROM docs", null);
    return nextDocId(highest, context.getSharedPreferences(IDS, Context.MODE_PRIVATE).getLong(LAST_DOC_ID, 0));
  }

  private void usedDocId(long id) {
    android.content.SharedPreferences prefs = context.getSharedPreferences(IDS, Context.MODE_PRIVATE);
    if (id > prefs.getLong(LAST_DOC_ID, 0)) prefs.edit().putLong(LAST_DOC_ID, id).commit();
  }

  static int migrateLegacyDetail(int signedValue) {
    return signedValue == 0 ? NEUTRAL_DETAIL : Math.max(0, Math.min(100, (signedValue + 100) / 2));
  }

  static final class Doc {
    long id, updated;
    String title;
    int count;
  }

  static final class Page {
    long id, doc;
    int ord, turns, filter, brightness, contrast, lookOptions = ProScanOptions.DEFAULT;
    int sharpness = NEUTRAL_DETAIL;
    String file, corners, ocr, ink = "[]", ocrLayout = "";
    /** The page's own title (#1043); empty for none. */
    String title = "";
    boolean galleryPending, curvedCrop, batchRender;
  }

  List<Doc> docs(String query) {
    ArrayList<Doc> out = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT d.id,d.title,d.updated,count(p.id) FROM docs d LEFT JOIN pages p ON p.doc=d.id"
                    + " GROUP BY d.id ORDER BY d.updated DESC,d.id DESC",
                null)) {
      while (c.moveToNext()) {
        Doc d = new Doc();
        d.id = c.getLong(0);
        d.title = c.getString(1);
        d.updated = c.getLong(2);
        d.count = c.getInt(3);
        if (d.title.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) out.add(d);
      }
    }
    return out;
  }

  /** Every page's recognized text, scan by scan (the newest first) in page order (#1230). */
  List<ScanArchive.PageText> texts() {
    ArrayList<ScanArchive.PageText> out = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT d.id,d.title,p.ocr FROM docs d JOIN pages p ON p.doc=d.id"
                    + " ORDER BY d.updated DESC,d.id DESC,p.ord,p.id",
                null)) {
      long doc = 0;
      int index = 0;
      while (c.moveToNext()) {
        index = c.getLong(0) == doc ? index + 1 : 0;
        doc = c.getLong(0);
        out.add(new ScanArchive.PageText(doc, c.getString(1), index, c.getString(2)));
      }
    }
    return out;
  }

  String title(long id) {
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT title FROM docs WHERE id=?", new String[] {"" + id})) {
      return c.moveToFirst() ? c.getString(0) : "";
    }
  }

  List<Page> pages(long doc) {
    return pages(doc, false);
  }

  Page firstPage(long doc) {
    List<Page> first = pages(doc, true);
    return first.isEmpty() ? null : first.get(0);
  }

  private List<Page> pages(long doc, boolean firstOnly) {
    return pagesWhere("doc=? ORDER BY ord,id" + (firstOnly ? " LIMIT 1" : ""), new String[] {"" + doc});
  }

  /** The pages with these ids, by id; a page that is gone is left out. */
  Map<Long, Page> pagesById(Collection<Long> ids) {
    HashMap<Long, Page> out = new HashMap<>();
    if (ids.isEmpty()) return out;
    StringBuilder where = new StringBuilder("id IN (");
    int i = 0;
    for (long id : ids) where.append(i++ == 0 ? "" : ",").append(id);
    for (Page p : pagesWhere(where.append(")").toString(), null)) out.put(p.id, p);
    return out;
  }

  /**
   * Characters of one column read together with its row. Android's cursor holds at most 2 MB a row:
   * a page with a lot of handwriting went past that and its scan could not be opened any more.
   */
  static final int ROW_TEXT = 150_000;

  private static String whenShort(String column) {
    return "CASE WHEN length(" + column + ")>" + ROW_TEXT + " THEN NULL ELSE " + column + " END";
  }

  /** A text too long for its row, read in parts. */
  private String longText(String column, long id) {
    StringBuilder all = new StringBuilder();
    // SQLite counts whole characters, Java counts some of them twice: the next start is SQLite's
    for (int start = 1; ; start += ROW_TEXT) {
      try (Cursor c = getReadableDatabase().rawQuery(
          "SELECT substr(" + column + "," + start + "," + ROW_TEXT + ") FROM pages WHERE id=" + id, null)) {
        String part = c.moveToFirst() ? c.getString(0) : "";
        if (part == null || part.isEmpty()) return all.toString();
        all.append(part);
      }
    }
  }

  private List<Page> pagesWhere(String where, String[] args) {
    ArrayList<Page> out = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT id,doc,file,ord,turns,filter,corners," + whenShort("ocr") + ",brightness,contrast,sharpness," + whenShort("ink") + "," + whenShort("ocr_layout") + ",gallery_pending,curved_crop,batch_render,look_options,title"
                    + " FROM pages WHERE " + where,
                args)) {
      while (c.moveToNext()) {
        Page p = new Page();
        p.id = c.getLong(0);
        p.doc = c.getLong(1);
        p.file = c.getString(2);
        p.ord = c.getInt(3);
        p.turns = c.getInt(4);
        p.filter = c.getInt(5);
        p.corners = c.getString(6);
        p.ocr = c.isNull(7) ? longText("ocr", p.id) : c.getString(7);
        p.brightness = c.getInt(8);
        p.contrast = c.getInt(9);
        p.sharpness = c.getInt(10);
        p.ink = c.isNull(11) ? longText("ink", p.id) : c.getString(11);
        p.ocrLayout = c.isNull(12) ? longText("ocr_layout", p.id) : c.getString(12);
        p.galleryPending = c.getInt(13) != 0;
        p.curvedCrop = c.getInt(14) != 0;
        p.batchRender = c.getInt(15) != 0;
        p.lookOptions = c.getInt(16);
        p.title = c.getString(17);
        out.add(p);
      }
    }
    return out;
  }

  long append(long doc, String title, List<String> files) {
    SQLiteDatabase d = getWritableDatabase();
    d.beginTransaction();
    try {
      if (doc == 0) {
        ContentValues cv = new ContentValues();
        cv.put("title", title);
        cv.put("updated", System.currentTimeMillis());
        cv.put("id", freshDocId(d));
        doc = d.insertOrThrow("docs", null, cv);
        usedDocId(doc);
      }
      int ord = 0;
      try (Cursor c =
          d.rawQuery(
              "SELECT coalesce(max(ord)+1,0) FROM pages WHERE doc=?", new String[] {"" + doc})) {
        if (c.moveToFirst()) ord = c.getInt(0);
      }
      for (String f : files) {
        ContentValues cv = new ContentValues();
        cv.put("doc", doc);
        cv.put("file", f);
        cv.put("ord", ord++);
        cv.put("sharpness", NEUTRAL_DETAIL);
        d.insertOrThrow("pages", null, cv);
      }
      touch(doc);
      d.setTransactionSuccessful();
      return doc;
    } finally {
      d.endTransaction();
    }
  }

  /** Move [ids] (in page order) out of [doc] into a new document named [title]; returns its id (#866). */
  long moveToNew(long doc, List<Long> ids, String title) {
    SQLiteDatabase d = getWritableDatabase();
    d.beginTransaction();
    try {
      ContentValues cv = new ContentValues();
      cv.put("title", title);
      cv.put("updated", System.currentTimeMillis());
      cv.put("id", freshDocId(d));
      long fresh = d.insertOrThrow("docs", null, cv);
      usedDocId(fresh);
      for (int i = 0; i < ids.size(); i++)
        d.execSQL("UPDATE pages SET doc=?,ord=? WHERE id=? AND doc=?", new Object[] {fresh, i, ids.get(i), doc});
      touch(doc);
      d.setTransactionSuccessful();
      return fresh;
    } finally {
      d.endTransaction();
    }
  }

  private void touch(long doc) {
    getWritableDatabase()
        .execSQL(
            "UPDATE docs SET updated=? WHERE id=?", new Object[] {System.currentTimeMillis(), doc});
  }

  /**
   * The edges and turn found for a page imported grid-first (#1207), written only while the page
   * still has [expected] as its corners, so a crop set in between is kept. True when written.
   */
  boolean foundEdges(long doc, long id, String expected, String crop, int turns) {
    android.content.ContentValues values = new android.content.ContentValues();
    values.put("corners", crop);
    values.put("turns", turns);
    boolean written = getWritableDatabase().update("pages", values, "id=? AND corners=?",
        new String[] {String.valueOf(id), expected}) > 0;
    if (written) touch(doc);
    return written;
  }

  /** Set page [id]'s own title (#1043); blank removes it. Nothing else of the page changes. */
  void titlePage(long id, String title) {
    getWritableDatabase().execSQL("UPDATE pages SET title=? WHERE id=?", new Object[] {PageTitles.clean(title), id});
  }

  void rename(long doc, String text) {
    getWritableDatabase()
        .execSQL(
            "UPDATE docs SET title=?,updated=? WHERE id=?",
            new Object[] {text, System.currentTimeMillis(), doc});
  }

  void edit(Page p) {
    edit(p, false);
  }

  void edit(Page p, boolean applyToAll) {
    edit(p, applyToAll, 0);
  }

  void edit(Page p, boolean applyToAll, int relativeTurns) {
    edit(p, applyToAll, relativeTurns, null);
  }

  /** As above; with [only], Apply to All reaches just those pages (Batch Edit on a selection). */
  /** Keep [p]'s recognized text, read while a PDF was made of it (#1220), unless the page changed meanwhile. Not an edit: no Undo step. */
  void text(Page p) {
    getWritableDatabase().execSQL(
        "UPDATE pages SET ocr=?,ocr_layout=? WHERE id=? AND file=? AND turns=? AND filter=? AND corners=? AND ink=?",
        new Object[] {p.ocr, p.ocrLayout, p.id, p.file, p.turns, p.filter, p.corners, p.ink});
  }

  void edit(Page p, boolean applyToAll, int relativeTurns, long[] only) {
    String scope = "";
    if (only != null) {
      StringBuilder ids = new StringBuilder(" AND id IN (");
      for (int i = 0; i < only.length; i++) ids.append(i == 0 ? "" : ",").append(only[i]);
      scope = only.length == 0 ? " AND 0" : ids.append(")").toString();
    }
    // the pages as they were, so Undo can put them back (one step, however many pages it reached)
    List<Page> before =
        !PageHistory.watching() ? null
            : applyToAll ? pages(p.doc) : new ArrayList<>(pagesById(Collections.singletonList(p.id)).values());
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.execSQL(
          "UPDATE pages SET"
              + " turns=?,filter=?,corners=?,ocr=?,brightness=?,contrast=?,sharpness=?,ink=?,ocr_layout=?,curved_crop=?,batch_render=?,look_options=? WHERE"
              + " id=?",
          new Object[] {
            p.turns, p.filter, p.corners, p.ocr, p.brightness, p.contrast, p.sharpness, p.ink, p.ocr.isEmpty() ? "" : p.ocrLayout, p.curvedCrop ? 1 : 0, p.batchRender ? 1 : 0, p.lookOptions, p.id
          });
      if (applyToAll) {
        int optionMask = ProScanOptions.FLATTEN | ProScanOptions.FILL | ProScanOptions.fingerBit(p.filter);
        int retainMask = ~optionMask;
        int selectedOptions = p.lookOptions & optionMask;
        // older marks don't say which page they were put on: it is the page as it was until now
        for (Page other : pages(p.doc)) {
          String kept = other.id == p.id ? other.ink : MarkPlace.tagged(other.ink, other);
          if (!java.util.Objects.equals(kept, other.ink))
            db.execSQL("UPDATE pages SET ink=? WHERE id=?" + scope, new Object[] {kept, other.id});
        }
        db.execSQL("UPDATE pages SET filter=?,brightness=?,contrast=?,sharpness=?,look_options=((look_options & ?) | ?),ocr='',ocr_layout='' WHERE doc=? AND id<>?"
                + " AND (filter<>? OR brightness<>? OR contrast<>? OR sharpness<>? OR (look_options & ?)<>?)" + scope,
            new Object[]{p.filter,p.brightness,p.contrast,p.sharpness,retainMask,selectedOptions,p.doc,p.id,p.filter,p.brightness,p.contrast,p.sharpness,optionMask,selectedOptions});
        int rotation = ((relativeTurns % 4) + 4) % 4;
        if (rotation != 0) {
          db.execSQL("UPDATE pages SET turns=((turns+?+4)%4),ocr='',ocr_layout='' WHERE doc=? AND id<>?" + scope,
              new Object[]{rotation,p.doc,p.id});
        }
      }
      touch(p.doc);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (before != null) PageHistory.stored(before, applyToAll ? pages(p.doc) : Collections.singletonList(p));
    ProScanOptionsDiagnostics.saved(p.filter, p.lookOptions);
  }

  void swap(Page a, Page b) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.execSQL("UPDATE pages SET ord=? WHERE id=?", new Object[] {b.ord, a.id});
      db.execSQL("UPDATE pages SET ord=? WHERE id=?", new Object[] {a.ord, b.id});
      touch(a.doc);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  /** Give [doc]'s pages the order of [ids], first to last (#1057); ids not in [doc] are left alone. */
  void reorder(long doc, List<Long> ids) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      for (int i = 0; i < ids.size(); i++)
        db.execSQL("UPDATE pages SET ord=? WHERE id=? AND doc=?", new Object[] {i, ids.get(i), doc});
      touch(doc);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  /**
   * A copy of page [p] with its own photo, everything it has (crop, filter, markup, text, title),
   * placed right after it (#1057). Returns the copy's id.
   */
  long duplicate(Page p) throws java.io.IOException {
    String ext = p.file.lastIndexOf('.') >= 0 ? p.file.substring(p.file.lastIndexOf('.')) : "";
    String name = "copy-" + UUID.randomUUID() + ext;
    File copy = new File(photos, name);
    try {
      java.nio.file.Files.copy(new File(photos, p.file).toPath(), copy.toPath());
    } catch (java.io.IOException full) {
      copy.delete(); // a part of a copy (no space left) belongs to no page
      throw full;
    }
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      db.execSQL("UPDATE pages SET ord=ord+1 WHERE doc=? AND ord>?", new Object[] {p.doc, p.ord});
      db.execSQL(
          "INSERT INTO pages(doc,file,ord,turns,filter,corners,ocr,brightness,contrast,sharpness,ink,ocr_layout,curved_crop,batch_render,look_options,title)"
              + " SELECT doc,?,ord+1,turns,filter,corners,ocr,brightness,contrast,sharpness,ink,ocr_layout,curved_crop,batch_render,look_options,title FROM pages WHERE id=?",
          new Object[] {name, p.id});
      long id;
      try (Cursor c = db.rawQuery("SELECT id FROM pages WHERE file=?", new String[] {name})) {
        id = c.moveToFirst() ? c.getLong(0) : 0;
      }
      touch(p.doc);
      db.setTransactionSuccessful();
      return id;
    } catch (RuntimeException e) {
      copy.delete();
      throw e;
    } finally {
      db.endTransaction();
    }
  }

  void replace(Page p, String file) {
    getWritableDatabase()
        .execSQL(
            "UPDATE pages SET"
                + " file=?,filter=0,brightness=0,contrast=0,sharpness=100,look_options=7,ink='[]',ocr='',ocr_layout='',gallery_pending=0,curved_crop=0,batch_render=0,corners=?"
                + " WHERE id=?",
            new Object[] {file, FULL, p.id});
    PageHistory.forget(p.id);
    touch(p.doc);
  }

  void remove(Page p) {
    getWritableDatabase().delete("pages", "id=?", new String[] {"" + p.id});
    PageHistory.forget(p.id);
    new File(photos, p.file).delete();
    PageJpeg.forget(Collections.singletonList(p.file));
    touch(p.doc);
  }

  void removeDoc(long id) {
    List<String> originals = new ArrayList<>();
    try (Cursor c = getReadableDatabase().rawQuery("SELECT file FROM capture_sources WHERE doc=?", new String[]{Long.toString(id)})) {
      while(c.moveToNext()) originals.add(c.getString(0));
    }
    List<Page> all = pages(id);
    usedDocId(id);
    getWritableDatabase().delete("docs", "id=?", new String[] {"" + id});
    for(String file:originals) new File(photos,file).delete();
    // the pages' ids can be given to a new scan's pages (SQLite reuses the highest): their
    // Undo steps go with them, or a new page would undo to a deleted page's crop and marks
    for (Page p : all) {
      PageHistory.forget(p.id);
      new File(photos, p.file).delete();
    }
    List<String> files = new ArrayList<>();
    for (Page p : all) files.add(p.file);
    PageJpeg.forget(files);
  }
}
