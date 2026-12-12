package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;

/** Watches the open book in the viewfinder and fires the shutter after a page turn settles. */
final class BookTurn {
  private final io.github.artcraftandroid.pdfcraft.core.PortableBookTracker portable = new io.github.artcraftandroid.pdfcraft.core.PortableBookTracker();

  // A 16x16 grey sample of the view's middle three quarters (12.5 % to 87.5 % each way) (cheap: read it where the frame is read, on the UI thread).
  static byte[] sample(Bitmap image) {
    int w = image.getWidth(), h = image.getHeight();
    byte[] values = new byte[256];
    for (int y=0; y<16; y++) {
      int py = Math.max(0, Math.min(h-1, Math.round((y+2.5f)/20*(h-1))));
      for (int x=0; x<16; x++) {
        int px = Math.max(0, Math.min(w-1, Math.round((x+2.5f)/20*(w-1))));
        int pixel = image.getPixel(px, py);
        values[y*16+x] = (byte)((77*((pixel>>16)&255) + 150*((pixel>>8)&255) + 29*(pixel&255))>>8);
      }
    }
    return values;
  }

  // The tracker's page-ready networks say when a turned page lies ready. Runs the model: call it
  // off the UI thread (#1117).
  boolean observe(byte[] values, long now) { return portable.observe(values, now); }

  void reset() { portable.reset(); }
  // Scanner testing (#1113): off, the stillness rule takes the photo even with the networks' file there.
  void setNetworks(boolean on) { portable.setNetworks(on); }
  boolean networksAsked() { return portable.networksAsked(); }
  boolean networksFailed() { return portable.networksFailed(); }
  float chance() { return portable.chance(); }
  void shutterReleased() { portable.released(); }
  void close() { portable.close(); }
}
