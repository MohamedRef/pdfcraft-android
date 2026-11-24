package org.folioscan.mobile;

import android.app.AlertDialog;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;

/** Produce actual size alternatives using the same ordered render pipeline used for delivery. */
final class PdfOptions {
  final List<File> files = new ArrayList<>();
  long bytes, imageBytes;
  final String label;

  PdfOptions(String label) {
    this.label = label;
  }

  void remove() {
    for (File file : files) file.delete();
  }

  private static PdfOptions render(
      ScanActivity activity, List<Store.Page> pages, boolean separate, String label, PdfScanDocument.Size size)
      throws IOException {
    PdfOptions pack = new PdfOptions(label);
    String prefix = "scan-" + UUID.randomUUID();
    try {
      for (int i = 0; i < (separate ? pages.size() : 1); i++) {
        String suffix = separate ? String.format(Locale.ROOT, "-page-%04d", i + 1) : "";
        File file = TransferProvider.file(activity, prefix + suffix + ".pdf");
        pack.files.add(file);
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
          pack.imageBytes += PdfScanDocument.write(
              activity.store,
              separate ? Collections.singletonList(pages.get(i)) : pages,
              out,
              size);
        }
        pack.bytes += file.length();
      }
      return pack;
    } catch (IOException | RuntimeException | OutOfMemoryError e) {
      pack.remove();
      throw e;
    }
  }

  static void choose(
      ScanActivity activity, long doc, boolean separate, Consumer<PdfOptions> onChoose) {
    activity.job("Preparing PDF…", () -> {
      List<Store.Page> pages = activity.store.pages(doc);
      if (pages.isEmpty()) throw new IOException("There are no pages to export.");
      return render(activity, pages, separate, "Original size", PdfScanDocument.Size.ORIGINAL);
    }, original -> {
      long estimate = original.imageBytes + 8192;
      if (estimate <= 1024 * 1024) {
        onChoose.accept(original);
        return;
      }
      String[] labels = {"Original size", "Medium", "Compressed size"};
      PdfScanDocument.Size[] sizes = {PdfScanDocument.Size.ORIGINAL, PdfScanDocument.Size.MEDIUM, PdfScanDocument.Size.SMALL};
      String[] titles = new String[labels.length];
      for (int i = 0; i < labels.length; i++)
        titles[i] = String.format(Locale.getDefault(), "%s (%.2f MB)", labels[i],
            (double)(estimate * sizes[i].scale) / (1024 * 1024));
      AlertDialog dialog = new AlertDialog.Builder(activity)
          .setTitle("File size exceeds 1 MB. You can downsize it")
          .setItems(titles, (d, index) -> {
            if (index == 0) { onChoose.accept(original); return; }
            original.remove();
            activity.job("Preparing PDF…", () -> render(activity, activity.store.pages(doc),
                separate, labels[index], sizes[index]), onChoose::accept);
          })
          .setNegativeButton("Cancel", (d, w) -> original.remove())
          .create();
      dialog.setOnCancelListener(d -> original.remove());
      dialog.show();
    });
  }
}
