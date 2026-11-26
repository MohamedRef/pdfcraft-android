package org.folioscan.mobile;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.Image;
import io.github.artcraftandroid.pdfcraft.core.Pdfcraft_androidKt;
import java.nio.ByteBuffer;

/** Owns one sensor-oriented camera frame after its ImageReader slot has been released. */
final class CameraPreviewFrame {
  final int width, height, left, top, streamWidth, streamHeight;
  private final byte[] nv21;

  private CameraPreviewFrame(Rect crop, int streamWidth, int streamHeight) {
    width = crop.width();
    height = crop.height();
    left = crop.left;
    top = crop.top;
    this.streamWidth = streamWidth;
    this.streamHeight = streamHeight;
    int luma = Math.multiplyExact(width, height);
    nv21 = new byte[Math.addExact(luma, luma / 2)];
  }

  /** Sample the luminance plane in place, before queuing a full-frame model inference. */
  static boolean featureless(Image image) {
    Rect crop = image.getCropRect();
    if (crop.isEmpty()) return false;
    Image.Plane yPlane = image.getPlanes()[0];
    ByteBuffer luma = yPlane.getBuffer();
    int low = 255, high = 0;
    for (int row = 0; row < 24; row++) {
      int y = crop.top + (2 * row + 1) * crop.height() / 48;
      int base = luma.position() + y * yPlane.getRowStride();
      for (int col = 0; col < 24; col++) {
        int x = crop.left + (2 * col + 1) * crop.width() / 48;
        int value = luma.get(base + x * yPlane.getPixelStride()) & 255;
        low = Math.min(low, value);
        high = Math.max(high, value);
        if (high - low >= 5) return false;
      }
    }
    return true;
  }

  static CameraPreviewFrame copy(Image image) {
    Rect crop = image.getCropRect();
    int w = crop.width(), h = crop.height();
    if (((crop.left | crop.top | w | h) & 1) != 0 || w < 2 || h < 2)
      throw new IllegalArgumentException("NV21 requires an even crop");
    CameraPreviewFrame frame = new CameraPreviewFrame(crop, image.getWidth(), image.getHeight());
    Image.Plane[] planes = image.getPlanes();
    frame.copyPlane(planes[0], crop.left, crop.top, w, h, 0, 1);
    frame.copyPlane(planes[2], crop.left / 2, crop.top / 2, w / 2, h / 2, w * h, 2);
    frame.copyPlane(planes[1], crop.left / 2, crop.top / 2, w / 2, h / 2, w * h + 1, 2);
    return frame;
  }

  private void copyPlane(Image.Plane plane, int left, int top, int w, int h,
                         int outputOffset, int outputStep) {
    ByteBuffer source = plane.getBuffer().duplicate();
    int rowStride = plane.getRowStride(), pixelStride = plane.getPixelStride();
    int base = source.position() + top * rowStride + left * pixelStride;
    int rowLength = (w - 1) * pixelStride + 1;
    boolean packed = pixelStride == 1 && outputStep == 1;
    byte[] row = packed ? null : new byte[rowLength];
    for (int y = 0; y < h; y++, outputOffset += w * outputStep) {
      source.position(base + y * rowStride);
      if (packed) source.get(nv21, outputOffset, w);
      else {
        source.get(row, 0, rowLength);
        for (int x = 0; x < w; x++) nv21[outputOffset + x * outputStep] = row[x * pixelStride];
      }
    }
  }

  Bitmap bitmap() {
    Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    try {
      decodeNv21(nv21, result);
      return result;
    } catch (RuntimeException | Error e) {
      result.recycle();
      throw e;
    }
  }

  private static void decodeNv21(byte[] data, Bitmap target) {
    byte[] rgba = Pdfcraft_androidKt.scanDecodeNv21(data, target.getWidth(), target.getHeight(), target.getRowBytes());
    if (rgba.length != target.getByteCount()) throw new IllegalArgumentException("Invalid NV21 camera frame");
    target.copyPixelsFromBuffer(ByteBuffer.wrap(rgba));
  }
}
