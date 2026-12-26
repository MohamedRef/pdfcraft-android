package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.LruCache;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Saved, editable scanner documents for the PDF Craft scanner tab. */
public final class ScanArchive {
  private static final LruCache<String, Bitmap> thumbnails = new LruCache<>(48);
  private ScanArchive() {}

  /** The custom document property naming the draft a scanner PDF was made from (#877). */
  public static final String LINK_KEY = "PdfCraftScan";
  /** A link value naming a draft, as a regular expression: the current prefix or the old one. */
  public static final String LINK_PATTERN =
      "(?:" + StoredNames.LINK_PREFIX + "[0-9]{1,18}(?:-" + StoredNames.TAG_PATTERN + ")?|"
          + StoredNames.OLD_LINK_PREFIX + "[0-9]{1,18})";

  /** The link value written into a PDF made from draft [id] on this install. */
  public static String link(Context context, long id) { return StoredNames.link(context, id); }

  /** The draft id a PDF's link value names, or 0 when it names none; it may be another install's. */
  public static long linkedDraft(String value) { return StoredNames.linkedDraft(value); }

  /** The draft of this install a PDF's link value names, or 0. Call off the UI thread. */
  public static long ownDraft(Context context, String value) {
    return StoredNames.ownDraft(context.getApplicationContext(), value);
  }

  /** Whether draft [id] still exists with pages. Call off the UI thread. */
  public static boolean exists(Context context, long id) {
    if (id <= 0) return false;
    try (Store store = new Store(context.getApplicationContext())) {
      return store.firstPage(id) != null;
    }
  }

  /** How many pages draft [id] has now, 0 when it is gone. Call off the UI thread. */
  public static int pageCount(Context context, long id) {
    if (id <= 0) return 0;
    try (Store store = new Store(context.getApplicationContext())) {
      return store.pages(id).size();
    }
  }

  /**
   * Write draft [id] as a PDF into [out] (#1069 sync): the same writer and original size as Save,
   * with the draft link (#877). False when the draft has no pages. Call off the UI thread.
   */
  public static boolean writePdf(Context context, long id, java.io.OutputStream out) throws IOException {
    try (Store store = new Store(context.getApplicationContext())) {
      List<Store.Page> pages = store.pages(id);
      if (pages.isEmpty()) return false;
      ScanFilters.initialize(store.context);
      Images.pdf(store, pages, out);
      return true;
    }
  }

  /**
   * Delete the drafts [ids] with their pages (#1271), as the page grid's own Delete does. PDFs
   * saved or synced from them stay. Returns how many are gone. Call off the UI thread.
   */
  public static int delete(Context context, java.util.Collection<Long> ids) {
    int deleted = 0;
    try (Store store = new Store(context.getApplicationContext())) {
      for (long id : ids) {
        try {
          store.removeDoc(id);
          deleted++;
        } catch (RuntimeException failure) {
          android.util.Log.w("PdfCraftScan", "Cannot delete a saved scan", failure);
        }
      }
    }
    return deleted;
  }

  public static final class Entry {
    private final Store.Doc document;

    private Entry(Store.Doc document) { this.document = document; }
    public long getId() { return document.id; }
    public String getTitle() { return document.title; }
    public int getPageCount() { return document.count; }
    public long getUpdatedMillis() { return document.updated; }
  }

  /** One page's recognized text ("" when none was read), for search (#1230). */
  public static final class PageText {
    private final long document;
    private final String title;
    private final int index;
    private final String text;

    public PageText(long document, String title, int index, String text) {
      this.document = document;
      this.title = title;
      this.index = index;
      this.text = text;
    }

    public long getDocument() { return document; }
    public String getTitle() { return title; }
    public int getIndex() { return index; }
    public String getText() { return text; }
  }

  /** Every saved scan's pages with their recognized text, the newest scan first. Call off the UI thread. */
  public static List<PageText> texts(Context context) {
    try (Store store = new Store(context.getApplicationContext())) {
      return store.texts();
    }
  }

  /** Call off the UI thread. Existing installations use the same database and page order. */
  public static List<Entry> entries(Context context) {
    try (Store store = new Store(context.getApplicationContext())) {
      List<Entry> entries = new ArrayList<>();
      for (Store.Doc document : store.docs("")) entries.add(new Entry(document));
      return entries;
    }
  }

  /** The edited first page, generated only when the host displays this draft's row. */
  public static Bitmap thumbnail(Context context, Entry entry) {
    if (entry.getPageCount() == 0) return null;
    try (Store store = new Store(context.getApplicationContext())) {
      Store.Page first = store.firstPage(entry.getId());
      if (first == null) return null;
      String key = first.file + "/" + entry.getUpdatedMillis();
      Bitmap bitmap = thumbnails.get(key);
      if (bitmap != null) return bitmap;
      ScanFilters.initialize(store.context);
      bitmap = Images.render(store, first, 124);
      thumbnails.put(key, bitmap);
      return bitmap;
    } catch (IOException | OutOfMemoryError failure) {
      android.util.Log.w("PdfCraftScan", "Cannot render saved scan thumbnail", failure);
      return null;
    }
  }
}
