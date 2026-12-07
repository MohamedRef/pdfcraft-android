package org.folioscan.mobile;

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
  private static final String LINK_PREFIX = "folio-";

  /** The link value written into a PDF made from draft [id]. */
  public static String link(long id) { return LINK_PREFIX + id; }

  /** The draft a PDF's link value names, or 0 when it names none. */
  public static long linkedDraft(String value) {
    if (value == null) return 0;
    String v = value.trim();
    if (!v.startsWith(LINK_PREFIX) || v.length() > LINK_PREFIX.length() + 18) return 0;
    try {
      long id = Long.parseLong(v.substring(LINK_PREFIX.length()));
      return id > 0 ? id : 0;
    } catch (NumberFormatException notADraft) {
      return 0;
    }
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
      SuppliedPro.initialize(store.context);
      SuppliedClassic.initialize(store.context);
      Images.pdf(store, pages, out);
      return true;
    }
  }

  public static final class Entry {
    private final Store.Doc document;

    private Entry(Store.Doc document) { this.document = document; }
    public long getId() { return document.id; }
    public String getTitle() { return document.title; }
    public int getPageCount() { return document.count; }
    public long getUpdatedMillis() { return document.updated; }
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
      SuppliedPro.initialize(store.context);
      SuppliedClassic.initialize(store.context);
      bitmap = Images.render(store, first, 124);
      thumbnails.put(key, bitmap);
      return bitmap;
    } catch (IOException | OutOfMemoryError failure) {
      android.util.Log.w("PdfCraftScan", "Cannot render saved scan thumbnail", failure);
      return null;
    }
  }
}
