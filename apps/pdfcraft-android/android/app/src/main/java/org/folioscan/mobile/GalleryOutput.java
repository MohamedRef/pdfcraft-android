package org.folioscan.mobile;

import android.content.*;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.*;
import java.util.Locale;

final class GalleryOutput {
  private GalleryOutput() {}

  static int publish(Context ctx, Store store, long doc, long onlyPage) throws IOException {
    int count = 0;
    for (Store.Page page : store.pages(doc)) {
      if (!page.galleryPending || (onlyPage != 0 && onlyPage != page.id)) continue;
      String name = String.format(Locale.ROOT, "PDF-Craft-%d-page-%04d.jpg", doc, page.ord + 1);
      ContentValues values = new ContentValues();
      values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
      values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
      if (Build.VERSION.SDK_INT >= 29) {
        values.put(
            MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PDF Craft");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
      }
      Uri uri =
          ctx.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
      if (uri == null) throw new IOException("The shared photo gallery could not create " + name);
      boolean saved = false;
      try {
        try (OutputStream stream = ctx.getContentResolver().openOutputStream(uri, "w")) {
          if (stream == null) throw new IOException("Unable to save " + name);
          Images.writeSavedJpeg(store, page, stream);
        }
        if (Build.VERSION.SDK_INT >= 29) {
          values.clear();
          values.put(MediaStore.Images.Media.IS_PENDING, 0);
          ctx.getContentResolver().update(uri, values, null, null);
        }
        store
            .getWritableDatabase()
            .execSQL("UPDATE pages SET gallery_pending=0 WHERE id=?", new Object[] {page.id});
        saved = true;
        count++;
      } finally {
        if (!saved) ctx.getContentResolver().delete(uri, null, null);
      }
    }
    return count;
  }
}
