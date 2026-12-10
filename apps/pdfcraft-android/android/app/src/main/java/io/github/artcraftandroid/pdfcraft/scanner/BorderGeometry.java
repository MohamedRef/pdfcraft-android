package io.github.artcraftandroid.pdfcraft.scanner;

import java.util.Arrays;
import java.util.Comparator;

/** Converts a clockwise page proposal into source-frame corners at the observed trim distance. */
final class BorderGeometry {
  private BorderGeometry() {}

  static float[] trim(float[] proposed, int width, int height, float distance) {
    int[] point = new int[8];
    for (int k = 0; k < 8; k++) {
      int dimension = (k & 1) == 0 ? width : height;
      point[k] = Math.round(proposed[k] * dimension);
    }
    adjust(point, distance);
    return scanBounds(point, width, height);
  }

  static void adjust(int[] point, float distance) {
    ScanRust.offsetBorder(point, distance);
  }

  /** The corners as shares of the photo, each held inside it (0 to the full width or height). */
  static float[] scanBounds(int[] point, int width, int height) {
    float[] result = new float[8];
    for (int i = 0; i < result.length; i++) {
      int dimension = (i & 1) == 0 ? width : height;
      result[i] = Math.max(0, Math.min(dimension, point[i])) / (float) dimension;
    }
    return result;
  }

  /** The corners in drawing order: by angle around their centre, from the upper of the two leftmost. */
  static int[] orderForDewarp(int[] xy) {
    float centerX = (xy[0] + xy[2] + xy[4] + xy[6]) * .25f;
    float centerY = (xy[1] + xy[3] + xy[5] + xy[7]) * .25f;
    Integer[] byX = {0,1,2,3}, byAngle = {0,1,2,3};
    float[] angles = new float[4];
    for (int i = 0; i < 4; i++) angles[i] = (float)Math.atan2(xy[2*i+1]-centerY, xy[2*i]-centerX);
    Arrays.sort(byX, Comparator.comparingInt(i -> xy[2*i]));
    Arrays.sort(byAngle, Comparator.comparingDouble(i -> angles[i]));
    int start = xy[2*byX[1]+1] <= xy[2*byX[0]+1] ? byX[1] : byX[0];
    int offset = Arrays.asList(byAngle).indexOf(start);
    int[] geometry = new int[8];
    for (int i = 0; i < 4; i++) {
        int j = byAngle[(i+offset)&3];
        geometry[2*i] = xy[2*j];
        geometry[2*i+1] = xy[2*j+1];
    }
    return geometry;
  }

  /** Normalized corners (x, y pairs) in pixels of a `w` × `h` image. */
  static int[] pixels(float[] reference, int w, int h) {
    int[] crop = new int[8];
    for (int i = 0; i < 8; i++) crop[i] = Math.round(reference[i] * ((i & 1) == 0 ? w : h));
    return crop;
  }

  private static float edgeLength(int[] crop, int a, int b) {
    float dx = crop[2 * a] - crop[2 * b];
    float dy = crop[2 * a + 1] - crop[2 * b + 1];
    return (float)Math.sqrt(dx * dx + dy * dy);
  }

  /**
   * The page size a crop is drawn at: the longer of each pair of opposite edges, kept to the
   * shorter edges' proportion, rounded up to a multiple of 4, and enlarged to 3000 pixels on its
   * long side.
   */
  static int[] trimSize(int[] crop) {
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
    if (Math.max(w, h) < 3000) {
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
}
