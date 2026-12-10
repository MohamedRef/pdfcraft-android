package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Bitmap;

/** Two quads measured on the same upright source image. Coordinates are TL, TR, BR, BL. */
final class BookSpread {
  private BookSpread() {}

  static float[][] detect(Context context, Bitmap source) {
    int width = source.getWidth(), height = source.getHeight();
    double scale = Math.min(1., 600. / Math.max(width, height));
    int w = width >= height ? Math.min(600, width) : (int)(width * scale);
    int h = height >= width ? Math.min(600, height) : (int)(height * scale);
    if (w < 10 || h < 10) return null;
    return ScanRust.bookLeaves(source, w, h, BookScanFacts.options(context).getBookGutter());
  }
}
