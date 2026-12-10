package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

/** Normal-quality long image export of the saved page JPEGs. */
final class LongScanImage {
  private static final int WIDTH = 1000, OVERLAP = 3;

  private LongScanImage() {}

  static void write(Store store, List<Store.Page> pages, File destination) throws IOException {
    File directory = Files.createTempDirectory(store.context.getCacheDir().toPath(), "long-scan-").toFile();
    File[] sources = new File[pages.size()];
    float[] scales = new float[sources.length];
    int[] offsets = new int[sources.length];
    try {
      long height = 0;
      for (int i = 0; i < sources.length; i++) {
        File source = new File(directory, i + ".jpg");
        sources[i] = source;
        try (BufferedOutputStream stream = new BufferedOutputStream(new FileOutputStream(source))) {
          Images.writeSavedJpeg(store, pages.get(i), stream);
        }
        BitmapFactory.Options header = new BitmapFactory.Options();
        header.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getPath(), header);
        if (header.outWidth < 1 || header.outHeight < 1) throw new IOException("Unreadable saved page");
        scales[i] = (float) WIDTH / header.outWidth;
        if (i > 0) height -= OVERLAP;
        if (height < 0 || height > 65500) throw new IOException("Document exceeds the JPEG image dimensions");
        offsets[i] = (int) height;
        height += (int) (scales[i] * header.outHeight);
      }
      if (height < 1 || height > 65500) throw new IOException("Document exceeds the JPEG image dimensions");
      Bitmap strip = Bitmap.createBitmap(WIDTH, (int) height, Bitmap.Config.ARGB_8888);
      try {
        strip.eraseColor(Color.WHITE);
        for (int i = 0; i < sources.length; i++) draw(strip, sources[i], offsets[i], scales[i]);
        byte[] jpeg = PageQuantization.encodeStandard(strip, 60);
        Files.write(destination.toPath(), jpeg);
      } finally {
        strip.recycle();
      }
    } catch (OutOfMemoryError failure) {
      throw new IOException("Insufficient memory to combine these pages into one image", failure);
    } finally {
      for (File source : sources) if (source != null) source.delete();
      directory.delete();
    }
  }

  private static void draw(Bitmap strip, File file, int y, float scale) throws IOException {
    Bitmap input = BitmapFactory.decodeFile(file.getPath());
    if (input == null) throw new IOException("Unreadable saved page");
    Bitmap scaled = input;
    try {
      if (scale != 1f) {
        int w = ((int) (input.getWidth() * scale)) & ~3;
        int h = ((int) (input.getHeight() * scale)) & ~3;
        if (w < 1 || h < 1) return;
        scaled = PageJpeg.resize(input, w, h);
        if (scaled != input) input.recycle();
      }
      int width = Math.min(WIDTH, scaled.getWidth());
      int height = Math.min(strip.getHeight() - y, scaled.getHeight());
      int[] row = new int[width];
      for (int line = 0; line < height; line++) {
        scaled.getPixels(row, 0, width, 0, line, width, 1);
        strip.setPixels(row, 0, width, 0, y + line, width, 1);
      }
    } finally {
      if (scaled != input) scaled.recycle();
      if (!input.isRecycled()) input.recycle();
    }
  }
}
