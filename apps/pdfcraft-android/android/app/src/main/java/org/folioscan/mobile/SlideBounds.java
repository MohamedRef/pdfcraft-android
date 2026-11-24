package org.folioscan.mobile;

/** A Slides preview border in sensor stream coordinates, captured before JPEG orientation. */
final class SlideBounds {
  private final int[] points = new int[8];
  private final int width, height;

  SlideBounds(float[] detected, CameraPreviewFrame frame) {
    width = frame.streamWidth;
    height = frame.streamHeight;
    for (int i = 0; i < 8; i += 2) {
      points[i] = frame.left + Math.round(detected[i] * frame.width);
      points[i+1] = frame.top + Math.round(detected[i+1] * frame.height);
    }
  }

  float[] onPage(PageJpeg page, int rotation) {
    int w = page.displayWidth, h = page.displayHeight;
    if (Math.max(w, h) >= 7500) return null;
    int[] upright = new int[8];
    int turns = rotation / 90;
    float scale = (float)Math.min(w, h) / Math.min(width, height);
    for (int i = 0; i < 4; i++) {
      int x = points[2*i], y = points[2*i+1];
      int u = x, v = y;
      if (turns == 1) { u = height - y; v = x; }
      else if (turns == 2) { u = width - x; v = height - y; }
      else if (turns == 3) { u = y; v = width - x; }
      int index = 2 * ((i + turns) & 3);
      upright[index] = (int)(u * scale);
      upright[index+1] = (int)(v * scale);
      if (upright[index] < 0 || upright[index] > w || upright[index+1] < 0 || upright[index+1] > h)
        return null;
    }
    try {
      if (!CertificateBounds.validShape(ClassicRectifier.canonical(upright), Math.min(w, h))) return null;
    } catch (IllegalArgumentException degenerate) { return null; }
    float[] result = new float[8];
    for (int i = 0; i < 8; i++) result[i] = (float)upright[i] / ((i & 1) == 0 ? w : h);
    return result;
  }
}
