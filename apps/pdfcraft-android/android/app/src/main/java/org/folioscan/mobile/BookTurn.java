package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import io.github.artcraftandroid.pdfcraft.core.BookShutterTracker;

/** Observes the engine's book/page-turn graph and keeps the original ten-frame decision history. */
final class BookTurn {
  private final io.github.artcraftandroid.pdfcraft.core.PortableBookTracker portable = new io.github.artcraftandroid.pdfcraft.core.PortableBookTracker();
  private final BookShutterTracker shutter = new BookShutterTracker();


  private static native float[] prepare(Bitmap image, double[] blur);

  static final class Observation {
    final int[] box;
    final double blur;
    final boolean ready, turning;

    Observation(int[] box, double blur, boolean ready, boolean turning) {
      this.box = box;
      this.blur = blur;
      this.ready = ready;
      this.turning = turning;
    }
  }

  static Observation observe(Context context, Bitmap image) {
    double[] blur = new double[1];
    float[] input = prepare(image, blur);
    RustBookNetwork.TurnResult result =
        RustBookNetwork.observeTurnIfAvailable(context, input, image.getWidth(), image.getHeight());
    if (result == null) throw RustImageNetworks.missing("book-turn");
    var observation = result.getObservation();
    if (observation == null) return null;
    var bounds = observation.getBounds();
    int[] rect = {bounds.get(0), bounds.get(1), bounds.get(2), bounds.get(3)};
    return new Observation(rect, blur[0], observation.getReady(), observation.getTurning());
  }

  // Sample the same interior positions as the phone moves around the spread.
  boolean capturePortable(Bitmap image, float[] q) {
    if (q == null || q.length != 8 || !Images.valid(q))
      return portable.observe(new byte[0], java.util.Collections.emptyList());
    int w = image.getWidth(), h = image.getHeight();
    byte[] values = new byte[256];
    float left = 1, top = 1, right = 0, bottom = 0;
    for (int i = 0; i < 8; i += 2) {
      left = Math.min(left,q[i]); right = Math.max(right,q[i]);
      top = Math.min(top,q[i+1]); bottom = Math.max(bottom,q[i+1]);
    }
    for (int y=0; y<16; y++) {
      float v = (y+2.5f)/20;
      for (int x=0; x<16; x++) {
        float u = (x+2.5f)/20;
        float px = (1-v)*((1-u)*q[0]+u*q[2]) + v*((1-u)*q[6]+u*q[4]);
        float py = (1-v)*((1-u)*q[1]+u*q[3]) + v*((1-u)*q[7]+u*q[5]);
        int pixel = image.getPixel(Math.max(0, Math.min(w-1, Math.round(px*(w-1)))),
                Math.max(0, Math.min(h-1, Math.round(py*(h-1)))));
        values[y*16+x] = (byte)((77*((pixel>>16)&255) + 150*((pixel>>8)&255) + 29*(pixel&255))>>8);
      }
    }
    return portable.observe(values, java.util.Arrays.asList(Math.round(left*320),Math.round(top*320),
            Math.round(right*320),Math.round(bottom*320)));
  }

  void reset() { shutter.reset(); portable.reset(); }
  void shutterReleased() { shutter.released(); portable.released(); }
  void close() { shutter.close(); portable.close(); }

  boolean capture(Observation current) {
    if (current == null) return false;
    int[] bounds = current.box;
    return shutter.observe(java.util.Arrays.asList(bounds[0], bounds[1], bounds[2], bounds[3]), current.blur, current.ready, current.turning);
  }
}
