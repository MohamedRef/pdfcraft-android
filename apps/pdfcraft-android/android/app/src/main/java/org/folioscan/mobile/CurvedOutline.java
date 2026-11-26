package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;

/** Fitted curved leaf outline and the independent straight crop that accepted it. */
final class CurvedOutline {
  private static final String GRAPH = "book-curve-outline";
  private static final int SIDE = 240, DENSE_PER_SIDE = 20;
  private final int[] dense, crop;

  private CurvedOutline(int[] dense, int[] crop) {
    this.dense = dense;
    this.crop = crop;
  }

  static Bitmap correctScanner(Context context, Bitmap source, float[] reference) {
    return correctScanner(context, source, reference, true);
  }

  static Bitmap correctScanner(Context context, Bitmap source, float[] reference, boolean fillMargins) {
    if (reference == null || reference.length != 8 || !Images.valid(reference)) return null;
    if (!LearnedCorners.available(context)) return null;
    int[] crop = BorderGeometry.orderForDewarp(
        sourceCorners(reference, source.getWidth(), source.getHeight()));
    CurvedOutline outline = detect(context, source, crop);
    if (outline != null) {
      Bitmap result = outline.render(context, source, fillMargins);
      if (result != source) return result;
    }
    return unmasked(context, source, crop, true, fillMargins);
  }

  static int[] sourceCorners(float[] reference, int w, int h) {
    int[] crop = new int[8];
    for (int i = 0; i < 8; i++) crop[i] = Math.round(reference[i] * ((i & 1) == 0 ? w : h));
    return crop;
  }

  static Bitmap unmasked(Context context, Bitmap source, int[] crop, boolean enlarge) {
    return unmasked(context, source, crop, enlarge, true);
  }

  static Bitmap unmasked(Context context, Bitmap source, int[] crop, boolean enlarge, boolean fillMargins) {
    int[] size = targetSize(crop, enlarge);
    if (size == null) return null;
    Bitmap flat = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
    Bitmap result = null;
    try {
      if (!rectifyPage(source, crop, flat)) return null;
      result = PagePrewarp.correct(context.getAssets(), flat, false, enlarge ? 1 : 4, fillMargins).image;
      return result;
    } finally {
      if (result != flat) flat.recycle();
    }
  }

  private static CurvedOutline detect(Context context, Bitmap leaf, int[] crop) {
    int w = leaf.getWidth(), h = leaf.getHeight();
    float scale = (float)Math.min(1.0, 400.0 / Math.max(w, h));
    int mw = Math.round(w * scale), mh = Math.round(h * scale);
    if (mw < 2 || mh < 2) return null;
    float[] input = prepare(leaf, mw, mh);
    if (input == null) return null;
    float[] mask = RustBookNetwork.curveOutlineIfAvailable(context.getAssets(), input);
    if (mask == null) mask = ProCpu.forward(context.getAssets(), GRAPH, input, SIDE * SIDE);
    int[] contour = extract(mask, mw, mh, scale, w, h);
    if (contour == null) return null;
    byte[] paper = raster(projectForOverlap(contour, w, h), SIDE, SIDE, false);
    byte[] quad = raster(projectForOverlap(crop, w, h), SIDE, SIDE, false);
    int common = 0, union = 0;
    for (int i = 0; i < paper.length; i++) {
      if (paper[i] == 0 && quad[i] == 0) continue;
      union++;
      if (paper[i] != 0 && quad[i] != 0) common++;
    }
    if (union == 0 || common / (float) union <= .93f) return null;
    return new CurvedOutline(contour, crop);
  }

  private static int[] projectForOverlap(int[] source, int w, int h) {
    int[] result = new int[source.length];
    for (int i = 0; i < result.length; i++) result[i] = source[i] * SIDE / ((i & 1) == 0 ? w : h);
    return result;
  }

  private static float edgeLength(int[] crop, int a, int b) {
    float dx = crop[2 * a] - crop[2 * b];
    float dy = crop[2 * a + 1] - crop[2 * b + 1];
    return (float)Math.sqrt(dx * dx + dy * dy);
  }

  /** getWidthHeight2 followed by getTargetPointsForPerspectiveTransform2(false, true, 0). */
  static int[] targetSize(int[] crop) {
    return targetSize(crop, true);
  }

  private static int[] targetSize(int[] crop, boolean enlarge) {
    float top = edgeLength(crop, 0, 1), bottom = edgeLength(crop, 2, 3);
    float left = edgeLength(crop, 0, 3), right = edgeLength(crop, 1, 2);
    if (Math.min(Math.min(top, bottom), Math.min(left, right)) <= 0) return null;
    float ratio = Math.min(top, bottom) / Math.min(left, right);
    int w, h;
    if (Math.abs(top - bottom) > Math.abs(left - right)) {
      w = (int)Math.max(top, bottom);
      h = (int)((double)(w / ratio) + .5);
    } else {
      h = (int)Math.max(left, right);
      w = (int)((double)(h * ratio) + .5);
    }
    w = (w + 3) & ~3;
    h = (h + 3) & ~3;
    if (w / Math.max(top, bottom) > 2.5f || h / Math.max(left, right) > 2.5f) {
      w = (int)((top + bottom) * .5f);
      h = (int)((left + right) * .5f);
    }
    if (w < 2 || h < 2) return null;
    if (enlarge && Math.max(w, h) < 3000) {
      if (w > h) {
        h = (int)(h / (double)w * 3000.);
        w = 3000;
      } else {
        w = (int)(w / (double)h * 3000.);
        h = 3000;
      }
    }
    return new int[]{w, h};
  }

  Bitmap render(Context context, Bitmap leaf, boolean fillMargins) {
    int[] size = targetSize(crop);
    if (size == null) return leaf;
    Bitmap rectified = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
    Bitmap result = null;
    try {
      byte[] outside = rectify(leaf, crop, dense, rectified);
      if (outside == null) return leaf;
      // Fresh local configuration selects the old Java session, which calls the FALSE model
      // constructor through InitDewarpContext.
      result = BookDewarp.apply(context, rectified, outside, false, fillMargins);
      return result;
    } finally {
      if (result != rectified) rectified.recycle();
    }
  }

  private static native boolean rectifyPage(Bitmap source, int[] crop, Bitmap dest);
  private static native byte[] rectify(Bitmap leaf, int[] crop, int[] dense, Bitmap dest);
  private static native float[] prepare(Bitmap leaf, int workWidth, int workHeight);
  private static native int[] extract(float[] map, int mw, int mh, float scale, int width, int height);
  private static native byte[] raster(int[] points, int w, int h, boolean outside);
}
