package org.folioscan.mobile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Recovers straight boundaries from a page-border confidence map in working-image coordinates. */
final class BorderMask {
  private static final class Line {
    double a, b, c, length, x0, y0, x1, y1;
    boolean frame;
    float angle, rho;

    Line(double a, double b, double c, double length) {
      this.a = a;
      this.b = b;
      this.c = c;
      this.length = length;
    }

    static Line frame(double a, double b, double c) {
      Line l = new Line(a, b, c, 0);
      l.frame = true;
      l.setPolar((float) -c, a == 0 ? (float)(Math.PI / 2) : 0f);
      return l;
    }
    void setPolar(float distance, float theta) {
      rho = distance;
      angle = theta;
      a = Math.cos(theta);
      b = Math.sin(theta);
      c = -distance;
    }

    void polarFromEndpoints() {
      int ax = (int)x0, ay = (int)y0, bx = (int)x1, by = (int)y1;
      int nx = ay - by, ny = bx - ax, intercept = by * ax - bx * ay;
      float theta = (float)(intercept < 0 ? Math.atan2(ny, nx) : Math.atan2(-1.0 * ny, -1.0 * nx));
      setPolar((float)(Math.abs(intercept) / Math.sqrt((double)nx * nx + (double)ny * ny)), theta);
    }

  }

  private static final class Segment {
    final int x, y, sx, sy, major, minor;
    final boolean horizontal;

    Segment(float x0, float y0, float x1, float y1) {
      int ax = (int) x0, ay = (int) y0, bx = (int) x1, by = (int) y1;
      horizontal = Math.abs(bx - ax) >= Math.abs(by - ay);
      if (horizontal ? ax > bx : ay > by) {
        int t = ax;
        ax = bx;
        bx = t;
        t = ay;
        ay = by;
        by = t;
      }
      x = ax;
      y = ay;
      sx = Integer.compare(bx, ax);
      sy = Integer.compare(by, ay);
      major = horizontal ? bx - ax : by - ay;
      minor = horizontal ? Math.abs(by - ay) : Math.abs(bx - ax);
    }

    int d, offset;
    double residual;

    void advanceFive() {
      residual += 5.0 * minor / major;
      int move = residual < .5 ? 0 : residual < 1.5 ? 1 : residual < 2.5 ? 2
          : residual < 3.5 ? 3 : residual < 4.5 ? 4 : 5;
      residual -= move;
      offset += move;
      d += 5;
    }

    int sampleX() { return x + sx * (horizontal ? d : offset); }
    int sampleY() { return y + sy * (horizontal ? offset : d); }

  }

  private static final class Fit {
    double n, x, y, xx, xy, yy;

    void add(int px, int py) {
      n++;
      x += px;
      y += py;
      xx += px * px;
      xy += px * py;
      yy += py * py;
    }

    Line axisRegression(boolean exchangeAxes) {
      double variance = exchangeAxes ? n * yy - y * y : n * xx - x * x;
      if (variance == 0) return line();
      double slope = (n * xy - x * y) / variance;
      double intercept = exchangeAxes ? (x - slope * y) / n : (y - slope * x) / n;
      double scale = 1 / Math.hypot(1, slope);
      return new Line(
          exchangeAxes ? scale : -slope * scale,
          exchangeAxes ? -slope * scale : scale,
          -intercept * scale,
          0);
    }

    Line line() {
      double angle = .5 * Math.atan2(2 * (xy - x * y / n), xx - x * x / n - yy + y * y / n);
      double a = -Math.sin(angle), b = Math.cos(angle);
      return new Line(a, b, -(a * x + b * y) / n, 0);
    }
  }

  private final int width, height;
  private final byte[] mask, peak;
  private final List<Line> candidates = new ArrayList<>();
  private float bestScore = -1;
  private final EdgeScoreOrder scores = new EdgeScoreOrder();
  private final List<Winner> leaders = new ArrayList<>();

  private static final class Winner {
    final int index;
    final float[] corners;
    final Line[] sides;
    Winner(int index, float[] corners, Line[] sides) {
      this.index = index;
      this.corners = corners;
      this.sides = sides;
    }
  }

  private BorderMask(byte[] mask, int width, int height) {
    this.width = width;
    this.height = height;
    this.mask = mask;
    peak = new byte[mask.length];
  }

  static float[] corners(byte[] mask, int width, int height) {
    if (mask == null || mask.length != width * height || width < 2 || height < 2) return null;
    return new BorderMask(mask, width, height).select();
  }

  /** Three normalized gutter positions and a clockwise quarter turn for horizontal spreads. */
  static float[] bookGutter(byte[] map, int w, int h) {
    EdgeChains edges = new EdgeChains(map, w, h);
    edges.trace();
    int shorter = Math.min(w, h);
    for (int[] run : edges.chains)
      if (run.length >= shorter / 2) edges.splitLines(run, 0, run.length);
    mergeFragments(edges.lines, w, h);
    List<Line> possible = new ArrayList<>();
    for (Line line : edges.lines) {
      fromEndpoints(line, (int)line.x0, (int)line.y0, (int)line.x1, (int)line.y1);
      if (line.length > .25f * shorter) addDistinct(possible, line);
    }
    Line longest = null;
    for (Line line : possible)
      if (longest == null || line.length > longest.length) longest = line;
    if (longest == null) return null;
    double x0 = longest.x0, x1 = longest.x1, y0 = longest.y0, y1 = longest.y1;
    boolean horizontal = Math.abs(y1-y0) <= Math.abs(x1-x0);
    if (horizontal) {
      double a = h - y0, b = h - y1;
      y0 = x0; y1 = x1; x0 = a; x1 = b;
      int oldW = w; w = h; h = oldW;
    }
    double mx = .5 * (x0+x1), my = .5 * (y0+y1);
    if (mx < .1*w || mx > .9*w || my < .1*h || my > .9*h || y0==y1) return null;
    float[] result = new float[4];
    for (int i = 0; i < 3; i++) {
      double x = x0 + (.5*i*(h-1)-y0)*(x1-x0)/(y1-y0);
      result[i] = (float)Math.max(.10, Math.min(.90, x/w));
    }
    result[3] = horizontal ? 1 : 0;
    return result;
  }

  private float[] select() {
    List<Line> segments = EdgeChains.lines(mask, width, height);
    mergeFragments(segments, width, height);
    for (Line segment : segments) {
      // The original truncates all four fitted endpoints before checking length and duplicates.
      fromEndpoints(segment, (int)segment.x0, (int)segment.y0, (int)segment.x1, (int)segment.y1);
      if ((float)segment.length > .05f * Math.min(width, height)) addDistinct(candidates, segment);
    }
    for (Line line : candidates) line.polarFromEndpoints();
    candidates.add(Line.frame(1, 0, 0));
    candidates.add(Line.frame(1, 0, 1 - width));
    candidates.add(Line.frame(0, 1, 0));
    candidates.add(Line.frame(0, 1, 1 - height));
    Arrays.fill(mask, 0, width, (byte) 103);
    Arrays.fill(mask, (height - 1) * width, height * width, (byte) 103);
    for (int y = 0; y < height; y++) {
      mask[y * width] = (byte) 103;
      mask[y * width + width - 1] = (byte) 103;
    }
    buildPeaks();
    float[] points = new float[8];
    int n = candidates.size();
    float[][] angles = new float[n][n];
    boolean[][] opposite = new boolean[n][n], adjacent = new boolean[n][n];
    for (int i = 0; i < n; i++)
      for (int j = i + 1; j < n; j++) {
        Line a = candidates.get(i), b = candidates.get(j);
        float diff = Math.abs(a.angle - b.angle);
        float angle = Math.min(diff, Math.abs((Math.max(a.angle, b.angle) - (float)Math.PI)
            - Math.min(a.angle, b.angle)));
        angles[i][j] = angles[j][i] = angle;
        adjacent[i][j] = adjacent[j][i] = angle > .7853981f && angle < 2.3561945f;
        if (angle < .7853982f) {
          if (Math.min(diff, (float)Math.PI - diff) < .08726646f
              && Math.abs(a.rho - b.rho) < .1f * Math.min(width, height)) continue;
          float ax = (float)a.a, ay = (float)a.b, bx = (float)b.a, by = (float)b.b;
          float det = ax * by - ay * bx;
          if (Math.abs(det) >= 1e-6f) {
            float x = (a.rho * by - ay * b.rho) / det;
            float y = (ax * b.rho - a.rho * bx) / det;
            if (x >= 0 && x <= width && y >= 0 && y <= height) continue;
          }
          opposite[i][j] = opposite[j][i] = true;
        }
      }
    // The original enumerates the sorted four line indices before deciding which sides oppose.
    for (int i = 0; i < n - 3; i++)
      for (int j = i + 1; j < n - 2; j++) {
        if (!adjacent[i][j] && !opposite[i][j]) continue;
        for (int k = j + 1; k < n - 1; k++) {
          boolean ij = opposite[i][j] && adjacent[i][k] && adjacent[j][k];
          boolean ik = opposite[i][k] && adjacent[i][j] && adjacent[j][k];
          boolean jk = opposite[j][k] && adjacent[i][j] && adjacent[i][k];
          if (!ij && !ik && !jk) continue;
          for (int l = k + 1; l < n; l++) {
            if ((ij && opposite[k][l] && adjacent[i][l] && adjacent[j][l])
                || (ik && opposite[j][l] && adjacent[i][l] && adjacent[k][l])
                || (jk && opposite[i][l] && adjacent[j][l] && adjacent[k][l])) {
              if (angles[j][l] < angles[i][k])
                considerByAngle(j, k, l, i, angles, points);
              else considerByAngle(i, j, k, l, angles, points);
            }
          }
        }
      }
    if (leaders.isEmpty()) return null;
    Winner winner = leaders.get(0);
    if (leaders.size() > 1) {
      int index = scores.last();
      for (Winner tied : leaders) if (tied.index == index) {
        winner = tied;
        break;
      }
    }
    float[] polar = new float[8];
    int frameMask = 0;
    for (int i = 0; i < 4; i++) {
      Line side = winner.sides[i];
      polar[i * 2] = side.rho;
      polar[i * 2 + 1] = side.angle;
      if (side.frame) frameMask |= 1 << i;
    }
    float[] result = refineWinner(mask, width, height, polar, frameMask);
    return clockwise(result != null ? result : winner.corners);
  }

  private static void addDistinct(List<Line> family, Line line) {
    for (int i = 0; i < family.size(); ) {
      Line old = family.get(i);
      int oldDx = (int)(old.x1 - old.x0), oldDy = (int)(old.y1 - old.y0);
      int dx = (int)(line.x1 - line.x0), dy = (int)(line.y1 - line.y0);
      float dot = (oldDx * dx + oldDy * dy) / ((float)old.length * (float)line.length);
      float distance = (float)Math.abs(-dx * old.y0 + dy * old.x0
              + (float)(line.y0 * line.x1 - line.x0 * line.y1)) / (float)line.length;
      if (Math.abs(dot) <= .996f || distance >= 20) { i++; continue; }
      if (dx * dx + dy * dy <= oldDx * oldDx + oldDy * oldDy) return;
      family.remove(i);
    }
    family.add(line);
  }

  private static float[] clockwise(float[] q) {
    float minX = q[0], maxX = q[0], minY = q[1], maxY = q[1];
    for (int i = 2; i < 8; i += 2) {
      minX = Math.min(minX, q[i]);
      maxX = Math.max(maxX, q[i]);
      minY = Math.min(minY, q[i + 1]);
      maxY = Math.max(maxY, q[i + 1]);
    }
    float cx = (minX + maxX) * .5f, cy = (minY + maxY) * .5f;
    for (int i = 2; i < 8; i += 2) {
      float x = q[i], y = q[i + 1];
      double angle = Math.atan2(y - cy, x - cx);
      int j = i;
      while (j >= 2 && Math.atan2(q[j - 1] - cy, q[j - 2] - cx) > angle) {
        q[j] = q[j - 2];
        q[j + 1] = q[j - 1];
        j -= 2;
      }
      q[j] = x;
      q[j + 1] = y;
    }
    return q;
  }

  private static double projectedRange(Line l, double x, double y) {
    double dx = x - l.x0, dy = y - l.y0;
    double endX = x - l.x1, endY = y - l.y1;
    if (dx * endX + dy * endY >= 0)
      return Math.abs(endX) + Math.abs(endY) <= Math.abs(dx) + Math.abs(dy) ? l.length : 0;
    return Math.abs(dx * (l.x1 - l.x0) / l.length + dy * (l.y1 - l.y0) / l.length);
  }

  private static void mergeFragments(List<Line> lines, int w, int h) {
    if (lines.size() < 2) return;
    int stride = w + 4;
    int[] endpoints = new int[stride * (h + 4)];
    Arrays.fill(endpoints, -1);
    int[] offsets = {0, -stride, 1, stride, -1, 1 - stride, stride + 1, stride - 1,
        -stride - 1, -2 * stride, 2, 2 * stride, -2};
    for (int i = 0; i < lines.size(); i++) {
      Line line = lines.get(i);
      for (int e = 0; e < 2; e++) {
        int x = (int)((e == 0 ? line.x0 : line.x1) + 2.5);
        int y = (int)((e == 0 ? line.y0 : line.y1) + 2.5);
        int base = x + y * stride;
        for (int offset : offsets) {
          int p = base + offset;
          if (p >= 0 && p < endpoints.length && endpoints[p] < 0) {
            endpoints[p] = i;
            break;
          }
        }
      }
    }
    boolean[] consumed = new boolean[lines.size()];
    for (int i = 0; i < lines.size(); i++) {
      if (consumed[i]) continue;
      Line line = lines.get(i);
      for (int e = 0; e < 2; e++) {
        int match;
        do {
          int x = (int)((e == 0 ? line.x0 : line.x1) + .5);
          int y = (int)((e == 0 ? line.y0 : line.y1) + .5);
          match = joinNearEndpoint(lines, consumed, endpoints, i, x, y, w, h);
          if (match >= 0) consumed[match] = true;
        } while (match >= 0);
      }
    }
    int kept = 0;
    for (int i = 0; i < lines.size(); i++)
      if (!consumed[i]) lines.set(kept++, lines.get(i));
    lines.subList(kept, lines.size()).clear();
  }

  private static int joinNearEndpoint(List<Line> lines, boolean[] consumed, int[] endpoints,
      int owner, int cx, int cy, int w, int h) {
    for (int r = 1; r <= 20; r++) {
      for (int dx = -r; dx <= r; dx++) {
        int x = cx + dx;
        if (x < 0 || x >= w) continue;
        int increment = Math.abs(dx) == r ? 1 : 2 * r;
        for (int dy = -r; dy <= r; dy += increment) {
          int y = cy + dy;
          if (y < 0 || y >= h) continue;
          int other = endpoints[(y + 2) * (w + 4) + x + 2];
          if (other > owner && !consumed[other] && join(lines.get(owner), lines.get(other)))
            return other;
        }
      }
    }
    return -1;
  }

  private static boolean join(Line a, Line b) {
    double[] x = {a.x0, a.x1, b.x0, b.x1}, y = {a.y0, a.y1, b.y0, b.y1};
    double near = Double.MAX_VALUE, far = -1;
    int ia = 0, ib = 2;
    for (int i = 0; i < 2; i++)
      for (int j = 2; j < 4; j++) {
        near = Math.min(near, Math.hypot(x[i] - x[j], y[i] - y[j]));
        double apart = Math.abs(x[i] - x[j]) + Math.abs(y[i] - y[j]);
        if (apart > far) {
          far = apart;
          ia = i;
          ib = j;
        }
      }
    if (near > 20) return false;
    Line longer = a.length > b.length ? a : b, shorter = longer == a ? b : a;
    double alignment = Math.abs(a.a * b.a + a.b * b.b);
    if (alignment < (shorter.length < 5 ? .707 : shorter.length < 10 ? .94 : .984)) return false;
    double d0 = longer.a * shorter.x0 + longer.b * shorter.y0 + longer.c;
    double d1 = longer.a * shorter.x1 + longer.b * shorter.y1 + longer.c;
    if ((Math.abs(d0) + Math.abs(d1) + Math.abs((d0 + d1) / 2)) / 3 > 10) return false;
    // The overlap test is asymmetric: the shorter segment is projected onto the longer one.
    double overlap = Math.abs(projectedRange(longer, shorter.x0, shorter.y0)
        - projectedRange(longer, shorter.x1, shorter.y1)) / shorter.length;
    if (overlap > .7)
      return false;
    if (ia == 0) fromEndpoints(a, x[ia], y[ia], x[ib], y[ib]);
    else fromEndpoints(a, x[ib], y[ib], x[ia], y[ia]);
    return true;
  }

  private static void fromEndpoints(Line l, double x0, double y0, double x1, double y1) {
    l.x0 = x0;
    l.y0 = y0;
    l.x1 = x1;
    l.y1 = y1;
    l.length = Math.hypot(x1 - x0, y1 - y0);
    if (l.length == 0) return;
    l.a = (y0 - y1) / l.length;
    l.b = (x1 - x0) / l.length;
    l.c = -l.a * x0 - l.b * y0;
  }

  private void considerByAngle(int base, int a, int b, int c, float[][] angles, float[] points) {
    // Stable three-index argsort. The middle angle is the next side; the smallest lies opposite.
    float[] row = angles[base];
    if (row[b] < row[a]) { int t = a; a = b; b = t; }
    if (row[c] < row[b]) { int t = b; b = c; c = t; }
    if (row[b] < row[a]) { int t = a; a = b; b = t; }
    consider(candidates.get(base), candidates.get(b), candidates.get(a), candidates.get(c), points);
  }

  private static boolean pixelIntersection(Line u, Line v, float[] q, int offset) {
    double det = u.a * v.b - v.a * u.b;
    if (det == 0) return false;
    q[offset] = (int)((u.b * v.c - v.b * u.c) / det);
    q[offset + 1] = (int)((u.c * v.a - v.c * u.a) / det);
    return true;
  }

  private void consider(Line top, Line right, Line bottom, Line left, float[] q) {
    if (!pixelIntersection(top, left, q, 0)
        || !pixelIntersection(top, right, q, 2)
        || !pixelIntersection(bottom, right, q, 4)
        || !pixelIntersection(bottom, left, q, 6)) return;
    for (int i = 0; i < 8; i += 2)
      if (q[i] < -.2 * width || q[i] > 1.2 * width
          || q[i + 1] < -.2 * height || q[i + 1] > 1.2 * height) return;
    // q[2],q[3] is the intersection of the first and second lines (the native first corner).
    float tri1 = (q[4] - q[2]) * (q[1] - q[3]) - (q[5] - q[3]) * (q[0] - q[2]);
    float tri2 = (q[4] - q[6]) * (q[1] - q[7]) - (q[5] - q[7]) * (q[0] - q[6]);
    if ((Math.abs(tri1) + Math.abs(tri2)) * .5f / (width * height) < .01) return;
    int strong = 0;
    float total = 0;
    for (int i = 0; i < 8; i += 2) {
      int j = (i + 2) & 7;
      Segment side = new Segment(q[i], q[i + 1], q[j], q[j + 1]);
      if (side.major < 50) return;
      float sum = 0;
      for (; side.d <= side.major; side.advanceFive()) {
        int x = side.sampleX(), y = side.sampleY();
        if (x >= 0 && x < width && y >= 0 && y < height)
          sum += confidence(peak[y * width + x] & 255);
      }
      float support = sum * 5f / side.major;
      if (support < .2f) return;
      if (support > .6f) strong++;
      total += support * side.major;
    }
    if (strong < 2) return;
    int index = scores.add(total);
    if (total < bestScore) return;
    if ((q[2] - q[0]) * (q[5] - q[3]) - (q[3] - q[1]) * (q[4] - q[2]) < 0) {
      float x = q[2], y = q[3];
      q[2] = q[6];
      q[3] = q[7];
      q[6] = x;
      q[7] = y;
      Line swap = top;
      top = left;
      left = swap;
      swap = right;
      right = bottom;
      bottom = swap;
    }
    if (total > bestScore) leaders.clear();
    bestScore = total;
    leaders.add(new Winner(index, q.clone(), new Line[] {top, right, bottom, left}));
  }

  private static float confidence(int v) {
    if (v < 103) return 0;
    if (v < 128) return .2f;
    if (v < 154) return .4f;
    return v < 205 ? .8f : 1.6f;
  }

  private void buildPeaks() {
    byte[] rowMax = new byte[mask.length];
    for (int y = 0; y < height; y++)
      for (int x = 0; x < width; x++) {
        int m = 0;
        for (int xx = Math.max(0, x - 3); xx <= Math.min(width - 1, x + 3); xx++)
          m = Math.max(m, mask[y * width + xx] & 255);
        rowMax[y * width + x] = (byte) m;
      }
    for (int y = 0; y < height; y++)
      for (int x = 0; x < width; x++) {
        int m = 0;
        for (int yy = Math.max(0, y - 3); yy <= Math.min(height - 1, y + 3); yy++)
          m = Math.max(m, rowMax[yy * width + x] & 255);
        peak[y * width + x] = (byte) m;
      }
  }

  private static native float[] refineWinner(byte[] mask, int width, int height, float[] polar, int frameMask);
  private static native byte[] blurForEdges(byte[] source, int w, int h);

  /** Edge drawing, false-alarm rejection, and piecewise straight-line fitting. */
  private static final class EdgeChains {
    final int w, h;
    final int[] magnitude, raw;
    final byte[] tangent;
    private static final byte ANCHOR = 1, VISITED = 2;
    final byte[] marks;
    final List<int[]> chains = new ArrayList<>();
    final List<Line> lines = new ArrayList<>();
    double[] tail;
    int intervals;

    EdgeChains(byte[] mask, int w, int h) {
      this.w = w;
      this.h = h;
      magnitude = new int[mask.length];
      raw = new int[mask.length];
      tangent = new byte[mask.length];
      marks = new byte[mask.length];
      gradient(blurForEdges(mask, w, h), magnitude, tangent);
      gradient(mask, raw, null);
      Arrays.fill(magnitude, 0, w, 10);
      Arrays.fill(magnitude, (h - 1) * w, h * w, 10);
      for (int y = 1; y < h - 1; y++) {
        magnitude[y * w] = 10;
        magnitude[y * w + w - 1] = 10;
      }
    }

    static List<Line> lines(byte[] mask, int w, int h) {
      if (w < 5 || h < 5) return new ArrayList<>();
      EdgeChains e = new EdgeChains(mask, w, h);
      e.trace();
      e.validateChains();
      return e.lines;
    }

    private void gradient(byte[] pixels, int[] out, byte[] direction) {
      for (int y = 1; y < h - 1; y++)
        for (int x = 1; x < w - 1; x++) {
          int p = y * w + x;
          int diagonal = (pixels[p + w + 1] & 255) - (pixels[p - w - 1] & 255);
          int anti = (pixels[p - w + 1] & 255) - (pixels[p + w - 1] & 255);
          int gx = Math.abs(diagonal + anti + (pixels[p + 1] & 255) - (pixels[p - 1] & 255));
          int gy = Math.abs(diagonal - anti + (pixels[p + w] & 255) - (pixels[p - w] & 255));
          out[p] = gx + gy;
          if (direction != null) direction[p] = (byte) (gx >= gy ? 1 : 2);
        }
    }

    private void trace() {
      int[] counts = new int[1532];
      for (int y = 2; y < h - 2; y++)
        for (int x = 2; x < w - 2; x++) {
          int p = y * w + x, d = tangent[p] == 1 ? 1 : w, g = magnitude[p];
          if (g >= 11 && g - magnitude[p - d] >= 3 && g - magnitude[p + d] >= 3) {
            marks[p] = ANCHOR;
            counts[g]++;
          }
        }
      int n = 0;
      for (int g = counts.length - 1; g >= 0; g--) {
        int count = counts[g];
        counts[g] = n;
        n += count;
      }
      int[] anchors = new int[n];
      for (int p = 0; p < marks.length; p++)
        if (marks[p] == ANCHOR) anchors[counts[magnitude[p]]++] = p;
      for (int seed : anchors)
        if (marks[seed] == ANCHOR) traceTree(seed);
    }

    private static final class Pixels {
      int[] data = new int[16];
      int size;
      void add(int p) {
        if (size == data.length) data = Arrays.copyOf(data, size * 2);
        data[size++] = p;
      }
    }

    // Children of a turn start at the same junction. Negative is left/up, positive right/down.
    private static final class Run {
      final int start, step;
      Run negative, positive, longest;
      int offset, length, pathLength;
      Run(int start, int step) {
        this.start = start;
        this.step = step;
      }
    }

    private void fork(Run parent, int p, int axis, ArrayDeque<Run> pending) {
      parent.positive = new Run(p, axis);
      parent.negative = new Run(p, -axis);
      pending.push(parent.positive);
      pending.push(parent.negative);
    }

    private int nextPixel(int p, int step, int normal) {
      int ahead = p + step, low = ahead - normal, high = ahead + normal;
      if (marks[ahead] != 0) return ahead;
      int first = step < 0 ? low : high;
      int second = step < 0 ? high : low;
      if (marks[first] != 0) return first;
      if (marks[second] != 0) return second;
      int center = magnitude[ahead], lower = magnitude[low], upper = magnitude[high];
      if (center >= lower && center >= upper) return ahead;
      return lower > upper ? low : high;
    }

    private void traceTree(int seed) {
      Run root = new Run(seed, 0);
      ArrayDeque<Run> pending = new ArrayDeque<>();
      ArrayList<Run> runs = new ArrayList<>();
      Pixels samples = new Pixels();
      fork(root, seed, tangent[seed] == 1 ? w : 1, pending);
      int freshStarts = 0;
      while (!pending.isEmpty()) {
        Run run = pending.pop();
        runs.add(run);
        int p = run.start, normal = Math.abs(run.step) == 1 ? w : 1;
        if (marks[p] != VISITED) freshStarts++;
        run.offset = samples.size;
        while (true) {
          samples.add(p);
          marks[p] = VISITED;
          if (marks[p - normal] == ANCHOR) marks[p - normal] = 0;
          if (marks[p + normal] == ANCHOR) marks[p + normal] = 0;
          int next = nextPixel(p, run.step, normal);
          if (marks[next] == VISITED || magnitude[next] < 11) break;
          if (tangent[next] != tangent[p]) {
            fork(run, next, normal, pending);
            break;
          }
          p = next;
        }
        run.length = samples.size - run.offset;
      }
      if (samples.size - freshStarts < 10) {
        for (int i = 0; i < samples.size; i++) marks[samples.data[i]] = 0;
        return;
      }
      for (int i = runs.size() - 1; i >= 0; i--) {
        Run run = runs.get(i);
        if (run.negative != null) {
          run.longest = run.negative.pathLength >= run.positive.pathLength ? run.negative : run.positive;
        }
        run.pathLength = run.length + (run.longest == null ? 0 : run.longest.pathLength);
      }
      Pixels contour = new Pixels();
      ArrayDeque<Run> reverse = new ArrayDeque<>();
      for (Run run = root.positive; run != null; run = run.longest) reverse.push(run);
      while (!reverse.isEmpty()) appendRun(contour, samples, reverse.pop(), true, 0);
      if (root.negative.pathLength > 1)
        for (Run run = root.negative; run != null; run = run.longest)
          appendRun(contour, samples, run, false, run == root.negative ? 1 : 0);
      int skip = contour.size > 1 && adjacent(contour.data[1], contour.data[contour.size - 1]) ? 1 : 0;
      saveContour(contour, skip);
      for (int i = 1; i < runs.size(); i++) {
        Run start = runs.get(i);
        if (start.length <= 1 || start.pathLength < 10) continue;
        contour.size = 0;
        for (Run run = start; run != null; run = run.longest)
          appendRun(contour, samples, run, false, 0);
        saveContour(contour, 0);
      }
    }

    private boolean adjacent(int a, int b) {
      return Math.abs(a % w - b % w) <= 1 && Math.abs(a / w - b / w) <= 1;
    }

    private void appendRun(Pixels out, Pixels samples, Run run, boolean reverse, int skip) {
      int size = run.length - skip;
      run.length = 0;
      if (size <= 0) return;
      int pos = reverse ? run.offset + size - 1 : run.offset + skip;
      int stride = reverse ? -1 : 1;
      while (out.size >= 2 && adjacent(samples.data[pos], out.data[out.size - 2])) out.size--;
      if (out.size > 0 && size > 1 && adjacent(samples.data[pos + stride], out.data[out.size - 1])) {
        pos += stride;
        size--;
      }
      for (int i = 0; i < size; i++, pos += stride) out.add(samples.data[pos]);
    }

    private void saveContour(Pixels pixels, int skip) {
      int length = pixels.size - skip;
      if (length <= 0) return;
      chains.add(Arrays.copyOfRange(pixels.data, skip, pixels.size));
      intervals += length * (length - 1) / 2;
    }

    private void validateChains() {
      tail = new double[1532];
      for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) tail[raw[y * w + x]]++;
      double cumulative = 0, scale = 1 / ((w - 2.) * (h - 2.));
      for (int i = tail.length - 1; i >= 0; i--) {
        cumulative += tail[i];
        tail[i] = cumulative * scale;
      }
      // The native pass first marks significant pixels from all contours. Runs are reconstructed
      // from this common bitmap before applying the line fitter's separate forty-point gate.
      Arrays.fill(marks, (byte) 0);
      for (int[] chain : chains) {
        if (chain.length < 10) continue;
        int[] starts = new int[chain.length], stops = new int[chain.length];
        int pending = 1;
        stops[0] = chain.length;
        while (pending > 0) {
          int start = starts[--pending], stop = stops[pending];
          int weakest = start;
          for (int j = start + 1; j < stop; j++)
            if (raw[chain[j]] < raw[chain[weakest]]) weakest = j;
          int m = raw[chain[weakest]], exponent = (int)((stop - start) / 2.25);
          double nfa = intervals;
          for (int i = 0; i < exponent && nfa > 1; i++) nfa *= tail[m];
          if (nfa <= 1) {
            for (int i = start; i < stop; i++) marks[chain[i]] = VISITED;
          } else {
            int a = weakest, b = weakest + 1;
            while (a > start && raw[chain[a - 1]] == m) a--;
            while (b < stop && raw[chain[b]] == m) b++;
            if (a - start >= 10) {
              starts[pending] = start;
              stops[pending++] = a;
            }
            if (stop - b >= 10) {
              starts[pending] = b;
              stops[pending++] = stop;
            }
          }
        }
      }
      for (int[] chain : chains) {
        int i = 0;
        while (i < chain.length) {
          while (i < chain.length && marks[chain[i]] == 0) i++;
          int start = i;
          while (i < chain.length && marks[chain[i]] != 0) i++;
          // The validated contour copies [firstMarked, lastMarked), before the 40-pixel test.
          int stop = i - 1;
          if (stop - start >= 40) splitLines(chain, start, stop);
        }
      }
    }

    private double distance(Line line, int p) {
      return Math.abs(line.a * (p % w) + line.b * (p / w) + line.c);
    }

    private void splitLines(int[] chain, int start, int stop) {
      for (int begin = start; begin + 10 < stop; ) {
        Fit initial = new Fit();
        for (int k = begin; k < begin + 10; k++) initial.add(chain[k] % w, chain[k] / w);
        boolean inverse =
            initial.n * initial.xx - initial.x * initial.x
                < initial.n * initial.yy - initial.y * initial.y;
        Line seed = initial.axisRegression(inverse);
        double error = 0;
        boolean flat = seed.a == 0 || seed.b == 0;
        for (int k = begin; k < begin + 10; k++) {
          int p = chain[k];
          double d = seed.a * (p % w) + seed.b * (p / w) + seed.c;
          error += flat ? Math.abs(d) : d * d;
        }
        if ((flat ? error / 10 : Math.sqrt(error / 10)) > .5) {
          begin++;
          continue;
        }
        int end = begin + 10, accepted = end;
        while (end < stop) {
          int before = accepted, misses = 0, added = 0;
          for (; end < stop; end++) {
            int p = chain[end];
            if (Math.abs(seed.a * (p % w) + seed.b * (p / w) + seed.c) <= 2) {
              misses = 0;
              added++;
              accepted = end + 1;
            } else if (++misses >= 5) break;
          }
          if (added < 2) break;
          for (int k = before; k < accepted; k++) initial.add(chain[k] % w, chain[k] / w);
          seed = initial.axisRegression(inverse);
          end = accepted;
        }
        int firstGood = begin, lastGood = accepted - 1;
        while (firstGood < lastGood && distance(seed, chain[firstGood]) > 2) firstGood++;
        while (lastGood > firstGood && distance(seed, chain[lastGood]) > 2) lastGood--;
        int first = chain[firstGood], last = chain[lastGood];
        double x0 = first % w, y0 = first / w, x1 = last % w, y1 = last / w;
        double e0 = seed.a * x0 + seed.b * y0 + seed.c, e1 = seed.a * x1 + seed.b * y1 + seed.c;
        fromEndpoints(seed, x0 - e0 * seed.a, y0 - e0 * seed.b, x1 - e1 * seed.a, y1 - e1 * seed.b);
        if (seed.length > 0) lines.add(seed);
        begin = lastGood + 1;
      }
    }
  }
}
