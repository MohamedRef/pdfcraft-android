package org.folioscan.mobile;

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
    FolioRust.offsetBorder(point, distance);
  }

  // ScannerUtils.getScanBound's default overload includes the full width and height.
  static float[] scanBounds(int[] point, int width, int height) {
    float[] result = new float[8];
    for (int i = 0; i < result.length; i++) {
      int dimension = (i & 1) == 0 ? width : height;
      result[i] = Math.max(0, Math.min(dimension, point[i])) / (float) dimension;
    }
    return result;
  }

  /** Shared point ordering used by DewarpImagePos and BookCropDewarpImagePos. */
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
}
