package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;

/**
 * Pro Scan's last step (#1041): paper that is nearly white becomes white, and print is pulled
 * darker, so a photocopy's grey mottling goes and thin strokes read as solid black. One tone curve
 * on each pixel's lightness; the colour offsets of each channel from that lightness are kept, so
 * stamps and coloured ink keep their hue. Runs after either Pro Scan route (portable or learned)
 * and before the page's own Contrast, Brightness and Details. Scanner testing's "Pro Scan: white
 * paper and darker print" turns it off.
 *
 * <p>With "Pro Scan: sharper text edges" on (#1052), the lightness the curve reads is first
 * sharpened with a small unsharp mask, so the grey fringe of a soft stroke edge is pushed to ink or
 * paper instead of staying grey.
 */
final class ProScanFinish {
  /** At or above this lightness a pixel is paper. */
  static final int WHITE = 225;
  /** At or below this lightness a pixel is full ink. */
  static final int BLACK = 90;
  /** Above 1 the curve leans dark: mid greys (thin strokes, JPEG-softened edges) darken. */
  static final double GAMMA = 1.4;
  /** Below this spread between the strongest and weakest channel a pixel counts as grey. */
  static final int NEUTRAL = 40;

  /** How much of a pixel's difference from its neighbourhood is added back (unsharp mask). */
  static final double SHARP_AMOUNT = 1.0;
  /** Long edge in pixels per step of the sharpening radius: about 2 px on a 3000 px page. */
  static final int SHARP_SCALE = 1500;

  private static final int[] CURVE = curve();

  private ProScanFinish() {}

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
    return pixel(argb, light(argb));
  }

  private static int light(int argb) {
    return (((argb >> 16) & 255) * 77 + ((argb >> 8) & 255) * 150 + (argb & 255) * 29) >> 8;
  }

  /** The finished colour of one ARGB pixel whose curve reads [sharp] (its lightness, maybe sharpened). */
  static int pixel(int argb, int sharp) {
    int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
    int light = (r * 77 + g * 150 + b * 29) >> 8;
    int target = CURVE[clamp(sharp)];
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

  /** The sharpening radius for a page of this size, at least 1. */
  static int sharpRadius(int width, int height) {
    return Math.max(1, Math.round(Math.max(width, height) / (float) SHARP_SCALE));
  }

  /** [image] finished in place when it can be changed, else a finished copy (the input is then left alone). */
  static Bitmap apply(Bitmap image) {
    return apply(image, 0);
  }

  /**
   * As {@link #apply(Bitmap)}, the curve reading lightness sharpened over a (2 [radius] + 1) square
   * box; 0 leaves it unsharpened.
   */
  static Bitmap apply(Bitmap image, int radius) {
    Bitmap out = image.isMutable() && image.getConfig() == Bitmap.Config.ARGB_8888
        ? image : image.copy(Bitmap.Config.ARGB_8888, true);
    int w = out.getWidth(), h = out.getHeight();
    if (radius > 0 && w > 2 * radius && h > 2 * radius) {
      sharpened(out, radius);
      return out;
    }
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

  /** The finish with an unsharp-masked lightness; one byte of lightness per pixel is kept aside. */
  private static void sharpened(Bitmap out, int radius) {
    int w = out.getWidth(), h = out.getHeight();
    byte[] light = new byte[w * h];
    int[] row = new int[w];
    for (int y = 0; y < h; y++) {
      out.getPixels(row, 0, w, 0, y, w, 1);
      for (int x = 0, at = y * w; x < w; x++) light[at + x] = (byte) light(row[x]);
    }
    int k = 2 * radius + 1;
    int area = k * k;
    // Column sums of the horizontal box sums over the k rows around the current row.
    int[] columns = new int[w];
    int[][] horizontal = new int[k][w];
    for (int i = 0; i < k; i++) {
      horizontalSums(light, w, reflect(i - radius, h), radius, horizontal[i]);
      for (int x = 0; x < w; x++) columns[x] += horizontal[i][x];
    }
    for (int y = 0; y < h; y++) {
      out.getPixels(row, 0, w, 0, y, w, 1);
      for (int x = 0, at = y * w; x < w; x++) {
        int own = light[at + x] & 255;
        int blurred = (columns[x] + area / 2) / area;
        int sharp = (int) Math.round(own + SHARP_AMOUNT * (own - blurred));
        row[x] = pixel(row[x], sharp);
      }
      out.setPixels(row, 0, w, 0, y, w, 1);
      if (y + 1 < h) {
        int[] oldest = horizontal[y % k];
        for (int x = 0; x < w; x++) columns[x] -= oldest[x];
        horizontalSums(light, w, reflect(y + radius + 1, h), radius, oldest);
        for (int x = 0; x < w; x++) columns[x] += oldest[x];
      }
    }
  }

  private static void horizontalSums(byte[] light, int w, int y, int radius, int[] sums) {
    int at = y * w;
    int sum = 0;
    for (int i = -radius; i <= radius; i++) sum += light[at + reflect(i, w)] & 255;
    for (int x = 0; x < w; x++) {
      sums[x] = sum;
      sum += (light[at + reflect(x + radius + 1, w)] & 255) - (light[at + reflect(x - radius, w)] & 255);
    }
  }

  // Reflect-101 at the border: the edge pixel is not repeated.
  private static int reflect(int coordinate, int size) {
    if (coordinate >= 0 && coordinate < size) return coordinate;
    if (size == 1) return 0;
    int period = 2 * (size - 1);
    int position = coordinate % period;
    if (position < 0) position += period;
    return position < size ? position : period - position;
  }

  /** Whether Scanner testing's option is on (on by default). */
  static boolean on(android.content.Context context) {
    return ProScanFinishOption.on(context);
  }
}
