package org.folioscan.mobile;

import android.graphics.Bitmap;

/** Estimates the boundary of one sheet. Coordinates follow the preview's upright pixel axes. */
final class PageCorners {
  private PageCorners() {}

  static float[] detect(Bitmap image) {
    int ow = image.getWidth(), oh = image.getHeight();
    float ratio = Math.min(1f, 224f / Math.max(ow, oh));
    int w = Math.max(1, Math.round(ow * ratio)), h = Math.max(1, Math.round(oh * ratio));
    if (w < 12 || h < 12) return null;
    Bitmap small = Bitmap.createScaledBitmap(image, w, h, true);
    int[] rgb = new int[w * h];
    try {
      small.getPixels(rgb, 0, w, 0, 0, w, h);
    } finally {
      if (small != image) small.recycle();
    }
    return detectPixels(rgb, w, h);
  }

  static float[] detectPixels(int[] rgb, int w, int h) {
    return FolioRust.corners(rgb, w, h);
  }
}
