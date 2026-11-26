package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import io.github.artcraftandroid.pdfcraft.core.Pdfcraft_androidKt;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Ordinary full-frame import detector using the selected APK's verified offline graph parameters.
 */
final class LearnedCorners {
  private static final String GRAPH = "page-border";
  private static final int IMPORT = 0, BOOK = 1, PREVIEW = 2;
  private static Boolean available;

  private LearnedCorners() {}

  static synchronized boolean available(Context context) {
    if (available == null) {
      try (InputStream graph = context.getAssets().open("pro-graphs/" + GRAPH + ".mnn")) {
        ProCpu.ensureLoaded();
        available = graph.read() >= 0;
      } catch (IOException | LinkageError e) {
        available = false;
      }
    }
    return available;
  }

  static float[] detect(Context context, Bitmap source, int fullWidth, int fullHeight) {
    String crop = detectCrop(context, source, fullWidth, fullHeight);
    return crop == null ? null : Images.corners(crop);
  }

  static int[] importPlane(Context context, Bitmap source) {
    return detectPlane(context, source, source.getWidth(), source.getHeight(), IMPORT);
  }

  static String detectCrop(Context context, Bitmap source, int fullWidth, int fullHeight) {
    int[] points = detectPlane(context, source, fullWidth, fullHeight, IMPORT);
    if (points == null) return null;
    boolean suspect = OverlapCrop.suspect(points, fullWidth, fullHeight);
    BorderGeometry.adjust(points, 5f);
    float[] normalized = BorderGeometry.scanBounds(points, fullWidth, fullHeight);
    if (suspect) return OverlapCrop.check(context, source, normalized, fullWidth, fullHeight);
    float[] front = ForegroundSheet.find(context, source, normalized);
    return front == null ? Images.encode(normalized)
        : Images.encode(BorderGeometry.trim(front, fullWidth, fullHeight, 5f)) + OverlapCrop.RECOVERED;
  }

  static int[] preview(Context context, Bitmap source) {
    return detectPlane(context, source, source.getWidth(), source.getHeight(), PREVIEW);
  }

  private static int[] detectPlane(Context context, Bitmap source, int fullWidth, int fullHeight, int mode) {
    int w = source.getWidth(), h = source.getHeight();
    float scale = (float) Math.min(1.0, 416.0 / Math.max(w, h));
    // ARM64 cardCut uses FCVTAS for the working dimensions.
    int mw = Math.round(w * scale), mh = Math.round(h * scale);
    if (mw < 2 || mh < 2) return null;
    float[] corners = geometry(context, source, mw, mh, mode);
    if (corners == null) return null;
    int[] points = new int[8];
    float reverseScale = 1f / scale;
    for (int k = 0; k < 8; k++) {
      int decoded = (k & 1) == 0 ? w : h;
      int fullSize = (k & 1) == 0 ? fullWidth : fullHeight;
      float workingToFull =
          decoded == fullSize ? reverseScale : reverseScale * (fullSize / (float) decoded);
      // cardCut multiplies in single precision, adds 0.5 in double, then truncates.
      points[k] = (int) ((double) (corners[k] * workingToFull) + .5);
    }
    return points;
  }

  static float[] bookGutter(Context context, Bitmap source) {
    int w = source.getWidth(), h = source.getHeight();
    double scale = Math.min(1.0, 600.0 / Math.max(w, h));
    int mw = (int)(scale * w), mh = (int)(scale * h);
    if (mw < 5 || mh < 5) return null;
    return geometry(context, source, mw, mh, BOOK);
  }

  private static float[] geometry(Context context, Bitmap source, int w, int h, int mode) {
    io.github.artcraftandroid.pdfcraft.core.ScanBorderNetwork rust = RustBorderNetwork.get(context);
    if (rust != null) return RustBorderNetwork.geometry(rust, source, w, h, mode);
    byte[] confidence = mask(context, source, w, h, mode);
    return mode == BOOK ? BorderMask.bookGutter(confidence, w, h) : BorderMask.corners(confidence, w, h);
  }

  private static byte[] mask(Context context, Bitmap source, int w, int h, int mode) {
    float[] input = prepare(source, w, h, mode);
    if (input == null) return null;
    float[] result = ProCpu.forward(context.getAssets(), GRAPH, input, 0);
    // The serialized prediction head has two NCHW planes. Ordinary cropping reads plane 0.
    // The book splitter reads plane 1 for the gutter even when the outside border is stronger.
    int side = (int)Math.sqrt(result.length / 2);
    if (side <= 0 || 2L * side * side != result.length)
      throw new IllegalStateException("Unexpected shape for the two border probability planes");
    return BorderConfidence.resize(result, side, w, h, mode == BOOK ? 1 : 0);
  }

  static float[] prepareBook(Bitmap source, int width, int height) {
    return prepare(source, width, height, BOOK);
  }

  private static float[] prepare(Bitmap source, int workWidth, int workHeight, int mode) {
    if (source.getConfig() != Bitmap.Config.ARGB_8888) {
      throw new IllegalStateException("Expected RGBA_8888 bitmap pixels");
    }
    ByteBuffer pixels = ByteBuffer.allocate(source.getByteCount());
    source.copyPixelsToBuffer(pixels);
    byte[] packed = Pdfcraft_androidKt.scanBorderInput(pixels.array(), source.getWidth(),
        source.getHeight(), source.getRowBytes(), workWidth, workHeight, mode);
    if (packed.length == 0) return null;
    float[] tensor = new float[packed.length / Float.BYTES];
    ByteBuffer.wrap(packed).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(tensor);
    return tensor;
  }
}
