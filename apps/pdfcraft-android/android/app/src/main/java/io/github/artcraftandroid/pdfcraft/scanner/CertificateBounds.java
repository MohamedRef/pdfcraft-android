package io.github.artcraftandroid.pdfcraft.scanner;

/** Selects the ordinary certificate scene's editable crop or its uncropped photo fallback. */
final class CertificateBounds {
  static final String TAG = ",certificate";
  static final String UNCROPPED = CaptureScenes.PRESERVE_SOURCE + TAG;

  static boolean isCertificate(String crop) { return crop != null && crop.endsWith(TAG); }

  private CertificateBounds() {}

  static String check(String crop, int width, int height) {
    float[] normalized = Images.corners(crop);
    int[] points = ScannerBounds.pixels(normalized, width, height);
    if (points == null) return UNCROPPED;
    for (int i = 0; i < 8; i++) {
      int dimension = (i & 1) == 0 ? width : height;
      points[i] = Math.max(0, Math.min(dimension, points[i]));
      normalized[i] = (float) points[i] / dimension;
    }
    if (!ScannerBounds.needsTrim(points, width, height)) return UNCROPPED;
    try {
      int[] ordered = ClassicRectifier.canonical(points);
      if (!validShape(ordered, Math.min(width, height))) return UNCROPPED;
      int[] size = ClassicRectifier.targetSize(ordered);
      if (size[0] > 0 && size[1] > 0 && Math.max(size[0], size[1]) < 7500)
        return Images.encode(normalized) + TAG;
    } catch (IllegalArgumentException degenerate) {
      // Four collinear or repeated points cannot define a perspective transform.
    }
    return UNCROPPED;
  }

  static boolean validShape(int[] points, int shortSide) {
    float[] bearings = new float[4];
    int shortest = Integer.MAX_VALUE, longest = 0;
    // Canonical point order is TR, TL, BL, BR. Traverse its edges clockwise in screen space.
    for (int i = 0; i < 4; i++) {
      int start = (5 - i) & 3, end = (4 - i) & 3;
      int dx = points[2 * end] - points[2 * start];
      int dy = points[2 * end + 1] - points[2 * start + 1];
      int length = integerLength(dx * dx + dy * dy);
      longest = Math.max(longest, length);
      shortest = Math.min(shortest, length);
      bearings[i] = bearing(dy, dx);
    }
    if (longest < shortSide / 10 || shortest < shortSide / 20) return false;
    if (!opposite(bearings[2] - bearings[0]) && !opposite(bearings[3] - bearings[1])) return false;
    for (int i = 0; i < 4; i++) {
      float corner = wrapped(bearings[(i + 1) & 3] - bearings[i]);
      if (corner <= .87266457f || corner >= 2.268928f) return false;
    }
    return true;
  }

  private static int integerLength(int squared) {
    if (squared <= 0) return 0;
    long last, next = ((long)squared >> 3) + 1;
    do {
      last = next;
      next = ((last + 1) >> 1) + ((squared / last) >> 1);
    } while (last - next > 1);
    return (int)(next + (((squared + (4 - next) * next) / next) >> 2) - 1);
  }

  private static boolean opposite(float delta) {
    float angle = wrapped(delta);
    return angle > 2.7925267f && angle < 3.4906585f;
  }

  private static float wrapped(float angle) {
    while (angle < 0) angle += 6.283185f;
    while (angle > 6.283185f) angle -= 6.283185f;
    return angle;
  }

  private static final float[] SLOPES = slopes();

  private static float[] slopes() {
    float[] samples = new float[512];
    for (int i = 0; i < samples.length; i++) {
      float radians = (float)(i * 1.5708 / samples.length);
      float slope = (float)Math.tan(radians);
      samples[i] = (float)(Math.rint((double)slope * 100000) / 100000);
    }
    return samples;
  }

  private static float bearing(int dy, int dx) {
    if (dx == 0) return dy == 0 ? 0 : Math.copySign(1.5708f, dy);
    if (dy == 0) return dx < 0 ? 3.1416f : 0;
    float ratio = (float)dy / dx, slope = Math.abs(ratio);
    int low = 0, high = SLOPES.length - 1;
    while (high - low > 1) {
      int mid = (low + high) >>> 1;
      if (slope < SLOPES[mid]) high = mid;
      else low = mid;
    }
    int bin = SLOPES[high] - slope > slope - SLOPES[low] ? low : high;
    float angle = Math.copySign(bin * 1.5708f / 512, ratio);
    return dx > 0 ? angle : angle + Math.copySign(3.1416f, dy);
  }
}
