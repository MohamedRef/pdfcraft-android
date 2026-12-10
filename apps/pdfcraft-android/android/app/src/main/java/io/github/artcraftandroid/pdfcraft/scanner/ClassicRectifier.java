package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;
import java.util.Arrays;

/**
 * Four-point planar correction, independently implemented from observed integer image operations.
 */
final class ClassicRectifier {
  private static final int GRID = 4096;
  private static final int SOURCE_FRACTION = 16;

  private ClassicRectifier() {}

  static Bitmap render(Bitmap source, float[] normalized, int outputLimit) {
    return render(source, normalized, outputLimit, null);
  }

  static Bitmap render(Bitmap source, float[] normalized, int outputLimit, AdjustmentPreview preview) {
    return render(source, normalized, outputLimit, preview, null);
  }

  static Bitmap render(Bitmap source, float[] normalized, int outputLimit, AdjustmentPreview preview, CurveGrid curve) {
    return render(source, normalized, outputLimit, preview, curve, true);
  }

  static Bitmap render(Bitmap source, float[] normalized, int outputLimit, AdjustmentPreview preview,
                       CurveGrid curve, boolean fillMargins) {
    int width = source.getWidth(), height = source.getHeight();
    if (normalized == null && curve != null) {
      int[] full = {width, 0, 0, 0, 0, height, width, height};
      return renderPixels(source, full, outputLimit, preview, curve, true, fillMargins);
    }
    if (normalized == null || normalized.length != 8)
      throw new IllegalArgumentException("Four corners are required");
    int[] points = new int[8];
    for (int i = 0; i < 8; i++) {
      if (!Float.isFinite(normalized[i])) throw new IllegalArgumentException("Invalid crop coordinate");
      int dimension = (i & 1) == 0 ? width : height;
      // The detector and editor store source coordinates divided by the full dimension. A value
      // of 1 is the outer edge. The sampler handles the last row/column and outside points.
      points[i] = Math.round(normalized[i] * dimension);
    }
    return renderPixels(source, points, outputLimit, preview, curve, false, fillMargins);
  }

  static Bitmap renderPixels(Bitmap source, int[] sourceCorners, int outputLimit) {
    return renderPixels(source, sourceCorners, outputLimit, null, null, false, true);
  }

  static Bitmap renderPixels(Bitmap source, int[] sourceCorners, int outputLimit, CurveGrid curve) {
    return renderPixels(source, sourceCorners, outputLimit, null, curve, false, true);
  }

  private static Bitmap renderPixels(Bitmap source, int[] sourceCorners, int outputLimit, AdjustmentPreview preview, CurveGrid curve, boolean whole, boolean fillMargins) {
    int width = source.getWidth(), height = source.getHeight();
    int[] q = canonical(sourceCorners);
    int[] dimensions = whole ? new int[] {width, height} : targetSize(q);
    int outW = dimensions[0], outH = dimensions[1];
    if (preview != null) {
      int sample = preview.sample(outW, outH);
      outW = (outW + sample - 1) / sample;
      outH = (outH + sample - 1) / sample;
    } else if (outputLimit > 0 && Math.max(outW, outH) > outputLimit) {
      int longest = Math.max(outW, outH);
      outW = (int)((long)outW * outputLimit / longest);
      outH = (int)((long)outH * outputLimit / longest);
    }
    if (outW < 1 || outH < 1) throw new IllegalArgumentException("Crop has no output area");

    // trimImageS allocates the requested canvas first. The precision probe then visits this grid.
    MatrixCoefficients matrix = new MatrixCoefficients(q);
    Projection projection = new Projection(matrix, 7);
    if (needsWideProjection(projection, width, height, outW, outH)) {
      projection = new Projection(matrix, 16);
    }
    Bitmap target = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
    SourceRows pixels = new SourceRows(source);
    int[] xs = new int[outW], row = new int[outW];
    for (int x = 0; x < outW; x++) xs[x] = GRID * x / outW;
    // Evaluate just one mesh row per scanline. The mesh maps into the selected crop's
    // plane, so the source photo supplies each output pixel with only one interpolation.
    float[] meshRow = curve == null ? null : new float[curve.cols * 2];
    for (int y = 0; y < outH; y++) {
      if (curve != null) curve.interpolateRow((float)y / outH, meshRow);
      int v = GRID * y / outH;
      for (int x = 0; x < outW; x++) {
        int u = xs[x], mappedV = v;
        if (curve != null) {
          float gx = (float)x / outW * (curve.cols - 1);
          int cell = Math.min((int)gx, curve.cols - 2);
          float frac = gx - cell;
          int i = cell * 2;
          u = Math.round(GRID * (meshRow[i] + frac * (meshRow[i + 2] - meshRow[i])));
          mappedV = Math.round(GRID * (meshRow[i + 1] + frac * (meshRow[i + 3] - meshRow[i + 1])));
          if (u < 0 || u > GRID || mappedV < 0 || mappedV > GRID) {
            if (fillMargins) {
              row[x] = 0xffffffff;
              continue;
            }
            u = Math.max(0, Math.min(GRID, u));
            mappedV = Math.max(0, Math.min(GRID, mappedV));
          }
        }
        long point = projection.at(u, mappedV);
        int sx = (int) (point >> 32), sy = (int) point;
        if (!inside(sx, sy, width, height)) {
          if (fillMargins) {
            row[x] = 0xffffffff;
          } else {
            int edgeX = Math.max(0, Math.min((width - 1) * SOURCE_FRACTION, sx));
            int edgeY = Math.max(0, Math.min((height - 1) * SOURCE_FRACTION, sy));
            int left = edgeX >> 4, right = Math.min(width - 1, left + 1);
            int line = edgeY >> 4;
            int[] top = pixels.row(line), bottom = pixels.row(Math.min(height - 1, line + 1));
            row[x] = blend(top[left], top[right], bottom[left], bottom[right], edgeX & 15, edgeY & 15);
          }
          continue;
        }
        int col = sx >> 4, line = sy >> 4;
        int[] top = pixels.row(line), bottom = pixels.row(line + 1);
        row[x] = blend(top[col], top[col + 1], bottom[col], bottom[col + 1], sx & 15, sy & 15);
      }
      target.setPixels(row, 0, outW, 0, y, outW, 1);
    }
    return target;
  }

  /** Native canonical order starts on the right side of the most horizontal right-to-left edge. */
  static int[] canonical(int[] input) {
    if (input == null || input.length != 8) throw new IllegalArgumentException("Four corners are required");
    int[] q = input.clone();
    // Each of the four points must lie strictly outside the triangle of the other three.
    for (int i = 0; i < 4; i++) {
      int j = (i + 1) & 3, k = (i + 2) & 3, l = (i + 3) & 3;
      int a = cross(q, j, k, i), b = cross(q, k, l, i), c = cross(q, l, j, i);
      if (a == 0 || b == 0 || c == 0 || ((a < 0) == (b < 0) && (b < 0) == (c < 0)))
        throw new IllegalArgumentException("Crop must contain four convex corners");
    }
    int side2 = cross(q, 0, 1, 2), side3 = cross(q, 0, 1, 3);
    if ((side2 < 0) != (side3 < 0)) swap(q, 1, 2);
    if (cross(q, 0, 1, 2) > 0) swap(q, 1, 3);
    int start = 0, best = Integer.MAX_VALUE;
    for (int i = 0; i < 4; i++) {
      int next = (i + 1) & 3;
      long dx = (long)q[i * 2] - q[next * 2];
      if (dx <= 0) continue;
      int dy = q[next * 2 + 1] - q[i * 2 + 1];
      int slope = (int)((Math.abs(dy) << 10) / dx);
      if (slope < best) {
        best = slope;
        start = i;
      }
    }
    int[] ordered = new int[8];
    for (int i = 0; i < 4; i++) {
      int from = (start + i) & 3;
      ordered[2 * i] = q[2 * from];
      ordered[2 * i + 1] = q[2 * from + 1];
    }
    return ordered;
  }

  private static int cross(int[] q, int a, int b, int c) {
    return (q[2 * b] - q[2 * a]) * (q[2 * c + 1] - q[2 * a + 1])
        - (q[2 * b + 1] - q[2 * a + 1]) * (q[2 * c] - q[2 * a]);
  }

  private static void swap(int[] q, int a, int b) {
    for (int i = 0; i < 2; i++) {
      int saved = q[2 * a + i];
      q[2 * a + i] = q[2 * b + i];
      q[2 * b + i] = saved;
    }
  }

  /** Edge lengths are calculated on a quarter-pixel grid by the observed integer root procedure. */
  private static float length(int[] q, int a, int b) {
    int dx = q[2 * a] - q[2 * b], dy = q[2 * a + 1] - q[2 * b + 1];
    long scaled = (long) (16f * (float) (dx * dx + dy * dy));
    if (scaled < 1) return 0;
    long previous, estimate = (scaled >> 3) + 1;
    do {
      previous = estimate;
      estimate = ((previous + 1) >> 1) + ((scaled / previous) >> 1);
    } while (previous - estimate > 1);
    long remainder = (scaled + (4 - estimate) * estimate) / estimate;
    return (estimate + (remainder >> 2) - 1) / 4f;
  }

  static int[] targetSize(int[] q) {
    float top = length(q, 0, 1), bottom = length(q, 2, 3);
    float right = length(q, 0, 3), left = length(q, 1, 2);
    if (Math.min(Math.min(top, bottom), Math.min(left, right)) <= 0)
      throw new IllegalArgumentException("Crop edge has no length");
    float ratio = Math.min(top, bottom) / Math.min(left, right);
    int width, height;
    if (Math.abs(top - bottom) > Math.abs(right - left)) {
      width = (int) Math.max(top, bottom);
      height = (int) ((double) (width / ratio) + .5);
    } else {
      height = (int) Math.max(right, left);
      width = (int) ((double) (height * ratio) + .5);
    }
    width = (width + 3) & ~3;
    height = (height + 3) & ~3;
    if (width > 6000) {
      height = (int) (((float)(6000.0 / width)) * height + .5);
      width = 6000;
    }
    if (height > 6000) {
      width = (int) (((float)(6000.0 / height)) * width + .5);
      height = 6000;
    }
    return new int[] {width, height};
  }

  /** Normalized source points for each vertex of the Rust line fit's regular output grid. */
  static final class CurveGrid {
    final int cols, rows;
    final float[] xy;

    CurveGrid(int cols, int rows, float[] xy) {
      this.cols = cols;
      this.rows = rows;
      this.xy = xy;
    }

    void interpolateRow(float v, float[] dest) {
      float gy = v * (rows - 1);
      int top = Math.min((int)gy, rows - 2);
      float fraction = gy - top;
      int stride = cols * 2;
      for (int i = 0; i < stride; i++) {
        int from = top * stride + i;
        dest[i] = xy[from] + fraction * (xy[from + stride] - xy[from]);
      }
    }
  }

  private static final class MatrixCoefficients {
    final float ax, ay, bx, by, originX, originY, g, h;

    MatrixCoefficients(int[] q) {
      float rightX = q[0], rightY = q[1], leftX = q[2], leftY = q[3];
      float lowerLeftX = q[4], lowerLeftY = q[5], lowerRightX = q[6], lowerRightY = q[7];
      float dx = (rightX + lowerLeftX) - leftX - lowerRightX;
      float dy = (rightY + lowerLeftY) - leftY - lowerRightY;
      float a = lowerRightX - rightX, b = lowerRightY - rightY;
      float c = lowerRightX - lowerLeftX, d = lowerRightY - lowerLeftY;
      float det = a * d - c * b;
      if (det == 0) throw new IllegalArgumentException("Crop has no projective solution");
      g = (dx * d - c * dy) / det;
      h = (a * dy - dx * b) / det;
      ax = (g + 1) * rightX - leftX;
      ay = (g + 1) * rightY - leftY;
      bx = (h + 1) * lowerLeftX - leftX;
      by = (h + 1) * lowerLeftY - leftY;
      originX = leftX;
      originY = leftY;
    }
  }

  private static final class Projection {
    final long a, b, c, d, tx, ty, g, h, unit;
    final boolean wide;

    Projection(MatrixCoefficients m, int bits) {
      int scale = 1 << bits;
      wide = bits == 16;
      unit = (long) scale * GRID;
      a = fixed(m.ax, scale);
      b = fixed(m.bx, scale);
      c = fixed(m.ay, scale);
      d = fixed(m.by, scale);
      g = fixed(m.g, scale);
      h = fixed(m.h, scale);
      tx = GRID * fixed(m.originX, scale);
      ty = GRID * fixed(m.originY, scale);
    }

    private long fixed(float v, int scale) {
      float scaled = v * scale;
      double rounded = (double)scaled + (v < 0 ? -.5 : .5);
      return wide ? (long)rounded : (int)rounded;
    }

    long at(int u, int v) {
      long denominator = unit + g * u + h * v;
      long nx = tx + a * u + b * v, ny = ty + c * u + d * v;
      if (!wide) {
        denominator = (int) denominator;
        nx = (int) nx;
        ny = (int) ny;
      }
      long divisor = denominator / 16;
      if (divisor == 0) return -1L;
      int x = (int) (nx / divisor), y = (int) (ny / divisor);
      return ((long) x << 32) | (y & 0xffffffffL);
    }
  }

  private static boolean needsWideProjection(Projection initial, int w, int h, int outW, int outH) {
    for (int y = 0; y < outH; y += 100) {
      for (int x = 0; x < outW; x += 100) {
        long point = initial.at(GRID * x / outW, GRID * y / outH);
        if (!inside((int) (point >> 32), (int) point, w, h)) return true;
      }
    }
    return false;
  }

  private static boolean inside(int x, int y, int width, int height) {
    return x >= 0
        && y >= 0
        && x < (width - 1) * SOURCE_FRACTION
        && y < (height - 1) * SOURCE_FRACTION;
  }

  private static int blend(int a, int b, int c, int d, int fx, int fy) {
    int w00 = (16 - fx) * (16 - fy), w10 = fx * (16 - fy), w01 = (16 - fx) * fy, w11 = fx * fy;
    int sum = 0xff000000;
    for (int shift = 0; shift <= 16; shift += 8) {
      int value =
          ((a >>> shift) & 255) * w00
              + ((b >>> shift) & 255) * w10
              + ((c >>> shift) & 255) * w01
              + ((d >>> shift) & 255) * w11;
      sum |= (value >> 8) << shift;
    }
    return sum;
  }

  /** A bounded row cache avoids a second, full-resolution integer copy of the decoded source. */
  private static final class SourceRows {
    final Bitmap image;
    final int[] indices;
    final int[][] rows;

    SourceRows(Bitmap image) {
      this.image = image;
      int count =
          Math.min(image.getHeight(), Math.max(2, Math.min(512, 2000000 / image.getWidth())));
      rows = new int[count][];
      indices = new int[count];
      Arrays.fill(indices, -1);
    }

    int[] row(int y) {
      int slot = y % rows.length;
      if (indices[slot] != y) {
        if (rows[slot] == null) rows[slot] = new int[image.getWidth()];
        image.getPixels(rows[slot], 0, image.getWidth(), 0, y, image.getWidth(), 1);
        indices[slot] = y;
      }
      return rows[slot];
    }
  }
}
