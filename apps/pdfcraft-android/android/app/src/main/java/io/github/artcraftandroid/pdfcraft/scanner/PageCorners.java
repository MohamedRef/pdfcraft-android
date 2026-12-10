package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;

/** Estimates the boundary of one sheet. Coordinates follow the preview's upright pixel axes. */
final class PageCorners {
  private PageCorners() {}

  static float[] preview(android.content.Context context, Bitmap frame, boolean useModel) {
    return preview(context, frame, useModel, useModel);
  }

  static float[] preview(android.content.Context context, Bitmap frame, boolean document, boolean useModel) {
    PreviewEstimate estimate = estimate(context, frame, document);
    if (useModel && estimate.needsModel) {
      float[] learned = ScanRust.modelCorners(context, frame, true);
      if (learned != null && (!document || !rejectAperture(frame, learned))) return learned;
    }
    return estimate.corners;
  }

  static final class PreviewEstimate {
    final float[] corners;
    final boolean needsModel;

    PreviewEstimate(float[] corners, boolean needsModel) {
      this.corners = corners;
      this.needsModel = needsModel;
    }
  }

  static PreviewEstimate estimate(android.content.Context context, Bitmap frame, boolean document) {
    ScanRust.SheetPixels pixels = document ? ScanRust.sheetPixels(frame) : null;
    if (pixels != null) {
      float[] outer = pixels.outerSheet();
      if (outer != null) return new PreviewEstimate(outer, false);
    }
    float[] parent = detect(frame);
    if (pixels != null && parent != null && pixels.isAperture(parent)) parent = null;
    if (parent != null && Images.valid(parent)) {
      float[] front = ForegroundSheet.find(context, frame, parent);
      if (front != null && (pixels == null || !pixels.isAperture(front))) return new PreviewEstimate(front, false);
    }
    if (document) {
      float[] surface = ScanRust.foregroundPage(frame, parent, true);
      if (surface != null && (pixels == null || !pixels.isAperture(surface))) return new PreviewEstimate(surface, false);
    }
    return new PreviewEstimate(parent, true);
  }

  static boolean rejectAperture(Bitmap frame, float[] corners) {
    ScanRust.SheetPixels pixels = corners == null ? null : ScanRust.sheetPixels(frame);
    return pixels != null && pixels.isAperture(corners);
  }

  // An almost uniform exposure contains no paper boundary. Check before expensive inference.
  static boolean featureless(Bitmap image) {
    Bitmap grid = Bitmap.createScaledBitmap(image, 24, 24, true);
    int[] pixels = new int[24 * 24];
    try {
      grid.getPixels(pixels, 0, 24, 0, 0, 24, 24);
    } finally {
      if (grid != image) grid.recycle();
    }
    int low = 255, high = 0;
    for (int color : pixels) {
      int luma = (77 * ((color >> 16) & 255) + 150 * ((color >> 8) & 255) + 29 * (color & 255)) >> 8;
      low = Math.min(low, luma);
      high = Math.max(high, luma);
      if (high - low >= 5) return false;
    }
    return true;
  }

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
    return ScanRust.corners(rgb, w, h);
  }
}
