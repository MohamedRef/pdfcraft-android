package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/** Removes, once per run, files earlier versions kept in app storage that nothing reads any more. */
final class LeftoverFiles {
  /** Scanner data an earlier version could import; the scanner now runs only its own models. */
  private static final String IMPORTED_SCAN_DATA = "local-scan-pack";
  private static volatile boolean checked;

  private LeftoverFiles() {}

  static void remove(Context context) {
    if (checked) return;
    checked = true;
    File[] folders = {
      new File(context.getNoBackupFilesDir(), IMPORTED_SCAN_DATA),
      new File(context.getCacheDir(), StoredNames.OLD_PAGE_CACHE),
    };
    if (!folders[0].exists() && !folders[1].exists()) return;
    new Thread(() -> {
      for (File folder : folders) if (folder.exists()) delete(folder.toPath());
    }, "pdfcraft-leftovers").start();
  }

  private static void delete(Path folder) {
    try (Stream<Path> paths = Files.walk(folder)) {
      paths.sorted(Comparator.reverseOrder()).forEach(path -> {
        try {
          Files.deleteIfExists(path);
        } catch (IOException ignored) {
          // removed on a later start
        }
      });
    } catch (IOException | RuntimeException ignored) {
      // removed on a later start
    }
  }
}
