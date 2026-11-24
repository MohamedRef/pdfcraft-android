package org.folioscan.mobile;
import android.graphics.*;
import java.io.IOException;

final class Images {
  static Bitmap decode(ImageDecoder.Source src, int max) throws IOException {
    return ImageDecoder.decodeBitmap(
        src,
        (decoder, info, source) -> {
          int w = info.getSize().getWidth(), h = info.getSize().getHeight();
          double scale = Math.min(1.0, (double) max / Math.max(w, h));
          decoder.setTargetSize(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
          decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
          decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
        });
  }

  static boolean valid(float[] q) {
    for (int i = 0; i < 4; i++) {
      int a = 2 * i, b = 2 * ((i + 1) % 4), c = 2 * ((i + 2) % 4);
      float cross = (q[b] - q[a]) * (q[c + 1] - q[b + 1]) - (q[b + 1] - q[a + 1]) * (q[c] - q[b]);
      if (cross < .005f) return false;
    }
    return true;
  }

}
