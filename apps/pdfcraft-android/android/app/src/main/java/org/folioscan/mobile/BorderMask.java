package org.folioscan.mobile;

import io.github.artcraftandroid.pdfcraft.core.Pdfcraft_androidKt;
import java.util.Arrays;
import java.util.List;

/** Adapts Android's learned confidence maps to the shared Rust border decoder. */
final class BorderMask {
  private BorderMask() {}

  static float[] corners(byte[] mask, int width, int height) {
    if (mask == null || width < 2 || height < 2 || (long) width * height != mask.length) return null;
    float[] points = decode(mask, width, height, false);
    // Preserve the input mask's frame marking for callers that keep the analyzed byte array.
    Arrays.fill(mask, 0, width, (byte) 103);
    Arrays.fill(mask, mask.length - width, mask.length, (byte) 103);
    for (int y = 1; y < height - 1; y++) {
      mask[y * width] = 103;
      mask[y * width + width - 1] = 103;
    }
    return points;
  }

  static float[] bookGutter(byte[] map, int width, int height) {
    if (map == null || width < 5 || height < 5 || (long) width * height != map.length) return null;
    return decode(map, width, height, true);
  }

  private static float[] decode(byte[] mask, int width, int height, boolean book) {
    List<Float> coordinates = Pdfcraft_androidKt.folioDecodeBorder(mask, width, height, book);
    if (coordinates.isEmpty()) return null;
    float[] result = new float[coordinates.size()];
    for (int i = 0; i < result.length; i++) result[i] = coordinates.get(i);
    return result;
  }
}
