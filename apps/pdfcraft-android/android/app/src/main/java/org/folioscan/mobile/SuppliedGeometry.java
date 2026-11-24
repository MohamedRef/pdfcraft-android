package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.media.ExifInterface;
import android.net.Uri;
import com.intsig.nativelib.PageScanner;
import com.intsig.scanner.ScannerEngine;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;

/** Local page geometry for the optional build containing the original ARM64 imaging libraries. */
final class SuppliedGeometry {
  private static Boolean ready;
  private SuppliedGeometry() {}

  static synchronized boolean available(Context context) {
    if (ready == null) {
      try {
        System.loadLibrary("pagescanner");
        System.loadLibrary("scannercs");
        ready = ScannerEngine.initEngine(context.getApplicationContext(), "") >= 0;
      } catch (LinkageError error) {
        ready = false;
      }
    }
    return ready;
  }

  static synchronized float[] detect(Context ctx, File source) {
    if (!available(ctx)) return null;
    int image = ScannerEngine.decodeImageS(source.toString(), 0);
    if (image < 0) return null;
    try {
      int session = PageScanner.initDetectBorder(2);
      if (session <= 0) return null;
      try {
        int width = ScannerEngine.getImageWidth(image), height = ScannerEngine.getImageHeight(image);
        int[] pixel = new int[8];
        int result = PageScanner.DetectBorder(ScannerEngine.getImageStructPointer(image), pixel, session, 5);
        if (result < 0 || width <= 0 || height <= 0) return null;
        float[] corners = new float[8];
        for (int k = 0; k < 8; k++) {
          int edge = (k & 1) == 0 ? width : height;
          corners[k] = Math.max(0, Math.min(1, pixel[k] / (float) edge));
        }
        return Images.valid(corners) ? corners : null;
      } finally {
        PageScanner.releaseDetectBorder(session);
      }
    } finally {
      ScannerEngine.releaseImageS(image);
    }
  }

  static synchronized Bitmap rectify(Context ctx, File source, String recipe, int limit)
      throws IOException {
    if (!available(ctx)) return null;
    File cache = new File(ctx.getCacheDir(), "local-page-geometry-classic-v1");
    if (!cache.isDirectory() && !cache.mkdirs()) throw new IOException("Cannot create page cache");
    File target = new File(cache, key(source, recipe) + ".png");
    if (!target.isFile()) {
      if (!rectifyFile(source, Images.corners(recipe), target)) return null;
      prune(cache, target);
    } else {
      target.setLastModified(System.currentTimeMillis());
    }
    return Images.decode(ImageDecoder.createSource(target), limit);
  }

  private static boolean rectifyFile(File source, float[] q, File target) throws IOException {
    int image = ScannerEngine.decodeImageS(source.toString(), 0);
    if (image < 0) return false;
    Bitmap bitmap;
    try {
      int width = ScannerEngine.getImageWidth(image), height = ScannerEngine.getImageHeight(image);
      int[] pixels = new int[8];
      for (int k = 0; k < 8; k++) {
        int edge = (k & 1) == 0 ? width : height;
        pixels[k] = Math.max(0, Math.min(edge - 1, Math.round(q[k] * edge)));
      }
      int session = ScannerEngine.initThreadContext();
      if (session < 0) return false;
      try {
        if (ScannerEngine.trimImageS(session, image, pixels, 10, 0) < 0) return false;
      } finally {
        ScannerEngine.destroyThreadContext(session);
      }
      bitmap = readBitmap(image);
      if (bitmap == null) return false;
    } finally {
      ScannerEngine.releaseImageS(image);
    }
    File tmp = new File(target.getParentFile(), target.getName() + ".part");
    try {
      try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp))) {
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return false;
      }
      if (!tmp.renameTo(target)) throw new IOException("Unable to cache rectified page");
      return true;
    } finally {
      bitmap.recycle();
      tmp.delete();
    }
  }

  static Bitmap readBitmap(int image) throws IOException {
    int width = ScannerEngine.getImageWidth(image), height = ScannerEngine.getImageHeight(image);
    byte[] raw = ScannerEngine.getImageSPixels(image);
    if (width <= 0 || height <= 0 || raw == null || raw.length != 3L * width * height) return null;
    Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    int[] row = new int[width];
    int offset = 0;
    for (int y = 0; y < height; y++) {
      for (int x = 0; x < width; x++, offset += 3) {
        row[x] = 0xff000000 | ((raw[offset + 2] & 255) << 16)
            | ((raw[offset + 1] & 255) << 8) | (raw[offset] & 255);
      }
      bitmap.setPixels(row, 0, width, 0, y, width, 1);
    }
    return bitmap;
  }

  private static String key(File file, String corners) {
    String key = file.getName() + "/" + file.length() + "/" + file.lastModified() + "/" + corners;
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder(64);
      for (byte b : digest) hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
      return hex.toString();
    } catch (NoSuchAlgorithmException impossible) {
      throw new AssertionError(impossible);
    }
  }

  private static void prune(File dir, File current) {
    File[] files = dir.listFiles((parent, name) -> name.endsWith(".png"));
    if (files == null) return;
    Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
    long total = 0;
    for (File file : files) {
      total += file.length();
      if (total > 64000000 && !file.equals(current)) file.delete();
    }
  }
}
