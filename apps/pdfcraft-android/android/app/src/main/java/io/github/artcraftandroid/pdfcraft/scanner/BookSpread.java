package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Bitmap;

/** Two quads measured on the same upright source image. Coordinates are TL, TR, BR, BL. */
final class BookSpread {
  final float[][] pages;
  final boolean movedFromPrint;

  BookSpread(float[][] pages, boolean movedFromPrint) {
    this.pages = pages;
    this.movedFromPrint = movedFromPrint;
  }

  static BookSpread detect(Context context, Bitmap source, boolean review) {
    int width = source.getWidth(), height = source.getHeight();
    double scale = Math.min(1., 600. / Math.max(width, height));
    int w = width >= height ? Math.min(600, width) : (int)(width * scale);
    int h = height >= width ? Math.min(600, height) : (int)(height * scale);
    if (w < 10 || h < 10) return null;
    io.github.artcraftandroid.pdfcraft.ui.ScanLab lab = BookScanFacts.options(context);
    return ScanRust.bookLeaves(source, w, h, lab.getBookGutter(), review && lab.getBookAvoidPrint());
  }
}
