package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.*;
import java.util.Locale;
import java.util.Set;

final class GalleryOutput {
  private GalleryOutput() {}

  static int publish(Context ctx, Store store, long doc, long onlyPage) throws IOException {
    int count = 0;
    for (Store.Page page : store.pages(doc)) {
      if (!page.galleryPending || (onlyPage != 0 && onlyPage != page.id)) continue;
      write(ctx, store, doc, page);
      count++;
    }
    return count;
  }

  /** Save the pages selected in the grid to the photo gallery, as they look now (#866). */
  static int save(Context ctx, Store store, long doc, Set<Long> only) throws IOException {
    int count = 0;
    for (Store.Page page : store.pages(doc)) {
      if (!only.contains(page.id)) continue;
      write(ctx, store, doc, page);
      count++;
    }
    return count;
  }

  private static void write(Context ctx, Store store, long doc, Store.Page page) throws IOException {
    String name = String.format(Locale.ROOT, "PDF-Craft-%d-page-%04d.jpg", doc, page.ord + 1);
    ContentValues values = new ContentValues();
    values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
    values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
    values.put(
        MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PDF Craft");
    values.put(MediaStore.Images.Media.IS_PENDING, 1);
    Uri uri =
        ctx.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
    if (uri == null) throw new IOException("The shared photo gallery could not create " + name);
    boolean saved = false;
    try {
      try (OutputStream stream = ctx.getContentResolver().openOutputStream(uri, "w")) {
        if (stream == null) throw new IOException("Unable to save " + name);
        Images.writeSavedJpeg(store, page, stream);
      }
      values.clear();
      values.put(MediaStore.Images.Media.IS_PENDING, 0);
      ctx.getContentResolver().update(uri, values, null, null);
      store
          .getWritableDatabase()
          .execSQL("UPDATE pages SET gallery_pending=0 WHERE id=?", new Object[] {page.id});
      saved = true;
    } finally {
      if (!saved) ctx.getContentResolver().delete(uri, null, null);
    }
  }
}
