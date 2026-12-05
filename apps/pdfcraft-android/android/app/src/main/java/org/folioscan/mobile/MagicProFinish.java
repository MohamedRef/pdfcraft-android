package org.folioscan.mobile;

import android.graphics.Bitmap;

/**
 * Magic Pro's last step (#1041): paper that is nearly white becomes white, and print is pulled
 * darker, so a photocopy's grey mottling goes and thin strokes read as solid black. One tone curve
 * on each pixel's lightness; the colour offsets of each channel from that lightness are kept, so
 * stamps and coloured ink keep their hue. Runs after either Magic Pro route (portable or learned)
 * and before the page's own Contrast, Brightness and Details. Scanner testing's "Magic Pro: white
 * paper and darker print" turns it off.
 */
final class MagicProFinish {
  /** At or above this lightness a pixel is paper. */
  static final int WHITE = 225;
  /** At or below this lightness a pixel is full ink. */
  static final int BLACK = 90;
  /** Above 1 the curve leans dark: mid greys (thin strokes, JPEG-softened edges) darken. */
  static final double GAMMA = 1.4;
  /** Below this spread between the strongest and weakest channel a pixel counts as grey. */
  static final int NEUTRAL = 40;

  private static final int[] CURVE = curve();

  private MagicProFinish() {}

  static int[] curve() {
    int[] out = new int[256];
    for (int v = 0; v < 256; v++) {
      double t = Math.max(0, Math.min(1, (v - BLACK) / (double) (WHITE - BLACK)));
      out[v] = (int) Math.round(255 * Math.pow(t, GAMMA));
    }
    return out;
  }

  /** The finished colour of one ARGB pixel. */
  static int pixel(int argb) {
    int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
    int light = (r * 77 + g * 150 + b * 29) >> 8;
    int target = CURVE[light];
    int alpha = argb & 0xff000000;
    // Only a near-neutral pixel snaps to white: a highlighter or pastel stamp keeps its colour, lifted.
    int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    if (target == 255 && chroma < NEUTRAL) return alpha | 0xffffff;
    int shift = target - light;
    return alpha | (clamp(r + shift) << 16) | (clamp(g + shift) << 8) | clamp(b + shift);
  }

  private static int clamp(int v) {
    return v < 0 ? 0 : Math.min(v, 255);
  }

  /** [image] finished in place when it can be changed, else a finished copy (the input is then left alone). */
  static Bitmap apply(Bitmap image) {
    Bitmap out = image.isMutable() && image.getConfig() == Bitmap.Config.ARGB_8888
        ? image : image.copy(Bitmap.Config.ARGB_8888, true);
    int w = out.getWidth(), h = out.getHeight();
    int band = Math.max(1, Math.min(h, 65536 / Math.max(1, w)));
    int[] row = new int[w * band];
    for (int y = 0; y < h; y += band) {
      int rows = Math.min(band, h - y);
      out.getPixels(row, 0, w, 0, y, w, rows);
      for (int i = 0, n = w * rows; i < n; i++) row[i] = pixel(row[i]);
      out.setPixels(row, 0, w, 0, y, w, rows);
    }
    return out;
  }

  /** Whether Scanner testing's option is on (on by default). */
  static boolean on(android.content.Context context) {
    return MagicProFinishOption.on(context);
  }
}
