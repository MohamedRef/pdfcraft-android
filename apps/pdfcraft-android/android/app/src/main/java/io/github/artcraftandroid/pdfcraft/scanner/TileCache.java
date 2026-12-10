package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;

/**
 * The document grid's finished tiles on disk (#849), by render token. Coming back to the grid,
 * even while other pages are still being made, shows every finished page at once from here
 * instead of making it again behind the pages still in the queue. The token names everything that
 * changes a tile, so an edited page gets a new file and only that page is made again.
 */
final class TileCache {
  private static final long LIMIT = 80L * 1024 * 1024;
  private TileCache() {}

  static File file(Context context, String token) {
    return new File(new File(context.getCacheDir(), "scan-tiles"), digest(token) + ".jpg");
  }

  static boolean has(Context context, String token) {
    return file(context, token).isFile();
  }

  /** The finished tile, or null when there is none or it cannot be read. */
  static Bitmap read(Context context, String token) {
    File f = file(context, token);
    if (!f.isFile()) return null;
    Bitmap b = BitmapFactory.decodeFile(f.getPath());
    if (b == null) {
      f.delete();
      return null;
    }
    f.setLastModified(System.currentTimeMillis());
    return b;
  }

  /** Keeps a finished tile; a failure only means it is made again next time. */
  static void write(Context context, String token, Bitmap tile) {
    File f = file(context, token);
    File dir = f.getParentFile();
    try {
      Files.createDirectories(dir.toPath());
      File temp = new File(dir, f.getName() + ".part");
      try (FileOutputStream out = new FileOutputStream(temp)) {
        if (!tile.compress(Bitmap.CompressFormat.JPEG, 85, out)) throw new IOException("tile not encoded");
      }
      Files.move(temp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      prune(dir);
    } catch (IOException | RuntimeException failed) {
      f.delete();
    }
  }

  private static void prune(File dir) {
    File[] all = dir.listFiles((d, name) -> name.endsWith(".jpg"));
    if (all == null) return;
    long total = 0;
    for (File f : all) total += f.length();
    if (total <= LIMIT) return;
    Arrays.sort(all, Comparator.comparingLong(File::lastModified));
    for (File f : all) {
      if (total <= LIMIT * 3 / 4) break;
      total -= f.length();
      f.delete();
    }
  }

  private static String digest(String text) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < 16; i++) out.append(String.format("%02x", hash[i]));
      return out.toString();
    } catch (NoSuchAlgorithmException impossible) {
      return Integer.toHexString(text.hashCode());
    }
  }
}
