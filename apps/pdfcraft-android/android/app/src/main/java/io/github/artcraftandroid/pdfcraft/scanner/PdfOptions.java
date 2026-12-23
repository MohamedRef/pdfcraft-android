package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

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
              size,
              separate ? null : activity::readingPage);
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
    choose(activity, doc, null, separate, onChoose);
  }

  /** The document's pages, or with [only] just the pages selected in the grid (#853). */
  static List<Store.Page> pages(ScanActivity activity, long doc, java.util.Set<Long> only) {
    List<Store.Page> pages = activity.store.pages(doc);
    if (only != null) pages.removeIf(p -> !only.contains(p.id));
    return pages;
  }

  static void choose(
      ScanActivity activity, long doc, java.util.Set<Long> only, boolean separate, Consumer<PdfOptions> onChoose) {
    activity.job(activity.getString(R.string.scan_caption_preparing_pdf), () -> {
      List<Store.Page> pages = pages(activity, doc, only);
      if (pages.isEmpty()) throw new IOException(activity.getString(R.string.scan_caption_there_are_no_pages_to_export));
      return render(activity, pages, separate, activity.getString(R.string.scan_caption_original_size), PdfScanDocument.Size.ORIGINAL);
    }, original -> {
      long estimate = original.imageBytes + 8192;
      if (estimate <= 1024 * 1024) {
        onChoose.accept(original);
        return;
      }
      String[] labels = {activity.getString(R.string.scan_caption_original_size), activity.getString(R.string.scan_caption_medium), activity.getString(R.string.scan_caption_compressed_size)};
      PdfScanDocument.Size[] sizes = {PdfScanDocument.Size.ORIGINAL, PdfScanDocument.Size.MEDIUM, PdfScanDocument.Size.SMALL};
      String[] titles = new String[labels.length];
      for (int i = 0; i < labels.length; i++)
        titles[i] = String.format(Locale.getDefault(), "%s (%.2f MB)", labels[i],
            (double)(estimate * sizes[i].scale) / (1024 * 1024));
      AlertDialog dialog = new AlertDialog.Builder(activity)
          .setTitle(activity.getString(R.string.scan_caption_file_size_exceeds_1_mb_you_can_downsize_it))
          .setItems(titles, (d, index) -> {
            if (index == 0) { onChoose.accept(original); return; }
            original.remove();
            activity.job(activity.getString(R.string.scan_caption_preparing_pdf), () -> render(activity, pages(activity, doc, only),
                separate, labels[index], sizes[index]), onChoose::accept);
          })
          .setNegativeButton(activity.getString(R.string.scan_caption_cancel), (d, w) -> original.remove())
          .create();
      dialog.setOnCancelListener(d -> original.remove());
      dialog.show();
    });
  }
}
