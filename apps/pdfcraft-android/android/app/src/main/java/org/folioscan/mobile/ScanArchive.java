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
