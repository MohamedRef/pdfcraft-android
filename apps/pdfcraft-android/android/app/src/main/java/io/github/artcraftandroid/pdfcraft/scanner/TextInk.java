package io.github.artcraftandroid.pdfcraft.scanner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The ink of a page before it is read. Photos, emblems, signatures, barcodes and ruled lines make
 * the recognizer misplace the lines of text around them: on a card it can drop the whole upper
 * half and read bars as letters. {@link #textOnly()} is the same picture without them, for the
 * recognizer only; the page itself never changes.
 */
final class TextInk {
  /** The fewest separate marks a page needs for its letter height to be known. */
  private static final int ENOUGH_MARKS = 20;
  /** The fewest bars side by side that make a barcode. */
  private static final int BARCODE_BARS = 12;
  /** How many times as tall as wide a bar is, at least. */
  private static final double BAR = 2.2;

  final int width;
  final int height;
  /** The pictures {@link #textOnly()} left out: left, top, right, bottom in pixels. */
  final List<int[]> pictures = new ArrayList<>();
  /** The barcodes it left out. */
  final List<int[]> barcodes = new ArrayList<>();
  /** The height of a typical letter with its strokes above and below, or 0 when there is too little ink. */
  int letter;

  private final byte[] gray;
  private final int threshold;
  // the ink as runs along the rows: run i covers x0[i] until x1[i] of row y[i]
  private int[] x0 = new int[4096], x1 = new int[4096], y = new int[4096];
  private int runs;
  /** The first run of each row, and one past the last. */
  private final int[] row;
  /** The mark (connected ink) each run is part of. */
  private int[] mark;
  // each mark's box and how many pixels it has
  private int marks;
  private int[] mx0, my0, mx1, my1, area;

  /** The ink of [gray]: one byte a pixel, row by row. */
  TextInk(byte[] gray, int width, int height) {
    this.gray = gray;
    this.width = width;
    this.height = height;
    row = new int[height + 1];
    threshold = threshold(gray);
    findRuns();
    findMarks();
    letter = letterHeight();
  }

  /** The picture with only its text left, or null when there is nothing to leave out. */
  byte[] textOnly() {
    pictures.clear();
    barcodes.clear();
    if (letter == 0) return null;
    boolean[] gone = new boolean[marks];
    findBarcodes(gone);
    byte[] out = gray.clone();
    findPictures(gone, out);
    long covered = 0;
    for (int[] b : pictures) covered += (long) (b[2] - b[0]) * (b[3] - b[1]);
    // a page that is mostly a photo, or lies in shadow: its text would go with it
    if (covered > .6 * width * height) {
      pictures.clear();
      barcodes.clear();
      return null;
    }
    List<int[]> rules = rules(gone);
    if (pictures.isEmpty() && barcodes.isEmpty() && rules.isEmpty()) return null;
    for (int i = 0; i < runs; i++) if (gone[mark[i]]) wipe(out, x0[i] - 2, y[i] - 2, x1[i] + 2, y[i] + 3);
    // wiping reaches a little past the ink, for its soft edge: put back the letters it touched
    for (int i = 0; i < runs; i++)
      if (!gone[mark[i]]) System.arraycopy(gray, y[i] * width + x0[i], out, y[i] * width + x0[i], x1[i] - x0[i]);
    for (int[] r : rules) wipe(out, r[0], r[1], r[2], r[3]);
    return out;
  }

  private void wipe(byte[] out, int fromX, int fromY, int toX, int toY) {
    int a = Math.max(0, fromX), b = Math.min(width, toX);
    if (a >= b) return;
    for (int r = Math.max(0, fromY); r < Math.min(height, toY); r++) Arrays.fill(out, r * width + a, r * width + b, (byte) 255);
  }

  /**
   * Whether the space between two neighbours on a line, [a] on the left and [b] on the right (each
   * left, top, right, bottom), is one between digits and not one between words: no wider than
   * about twice the usual space inside them. Numbers printed wide apart are read in pieces.
   */
  boolean sameNumber(int[] a, int[] b) {
    int from = Math.max(0, a[0]), to = Math.min(width, b[2]);
    int top = Math.max(0, Math.min(a[1], b[1])), bottom = Math.min(height, Math.max(a[3], b[3]));
    if (to <= from || bottom <= top) return false;
    boolean[] inked = new boolean[to - from];
    for (int i = row[top]; i < row[bottom]; i++)
      for (int x = Math.max(from, x0[i]); x < Math.min(to, x1[i]); x++) inked[x - from] = true;
    int middle = (a[2] + b[0]) / 2 - from;
    List<Integer> gaps = new ArrayList<>();
    int between = 0, start = -1;
    for (int x = 0; x < inked.length; x++) {
      if (inked[x]) {
        if (start >= 0 && x - start > 1) {
          if (start <= middle && middle < x) between = x - start;
          else gaps.add(x - start);
        }
        start = x + 1;
      }
    }
    if (gaps.size() < 2) return false;
    java.util.Collections.sort(gaps);
    return between <= 2 * gaps.get(gaps.size() / 2);
  }

  /** Drops small marks from [row] that stand much closer to a neighbour than digits do. */
  private static void dropSpecks(List<int[]> row, int tall) {
    if (row.size() < 4) return;
    List<Integer> steps = new ArrayList<>();
    for (int i = 1; i < row.size(); i++) steps.add(step(row.get(i - 1), row.get(i)));
    java.util.Collections.sort(steps);
    int usual = steps.get(steps.size() / 2);
    for (int i = row.size() - 1; i > 0; i--) {
      int[] a = row.get(i - 1), b = row.get(i);
      if (2 * step(a, b) >= usual) continue;
      int[] small = a[3] - a[1] < b[3] - b[1] ? a : b;
      if (2 * (small[3] - small[1]) < tall) row.remove(small == a ? i - 1 : i);
    }
  }

  private static int step(int[] a, int[] b) {
    return (b[0] + b[2] - a[0] - a[2]) / 2;
  }

  /**
   * The digits and slashes of the number in [box] (left, top, right, bottom), each a mark of its
   * own as a box, from left to right. It goes on past [box] as long as the spaces stay alike, for
   * the recognizer may leave out the last digit, but not past [least] and [most], where other
   * words stand. Empty where the marks can't be told apart.
   */
  List<int[]> figures(int[] box, int least, int most) {
    int tall = box[3] - box[1];
    List<int[]> row = new ArrayList<>();
    for (int m = 0; m < marks; m++) {
      int h = my1[m] - my0[m], middle = (my0[m] + my1[m]) / 2;
      // a zero is a dot, larger than a speck; a mark reaching far out of the line is no digit
      if (middle < box[1] || middle >= box[3] || h > 1.4 * tall || h < tall / 9 || mx1[m] - mx0[m] < tall / 12) continue;
      if (mx0[m] + mx1[m] < 2 * least || mx0[m] + mx1[m] >= 2 * most) continue;
      row.add(new int[] {mx0[m], my0[m], mx1[m], my1[m]});
    }
    row.sort((a, b) -> Integer.compare(a[0] + a[2], b[0] + b[2]));
    // a digit in two pieces: one over the other, or parted at a thin joint
    for (int i = row.size() - 1; i > 0; i--) {
      int[] a = row.get(i - 1), b = row.get(i);
      int shared = Math.min(a[2], b[2]) - Math.max(a[0], b[0]), apart = Math.max(a[1], b[1]) - Math.min(a[3], b[3]);
      boolean parted = apart >= 0 && apart <= tall / 6 && shared >= -tall / 8;
      // a leaning slash also stands over its neighbour, beside it
      boolean over = apart >= -tall / 4 && 2 * shared > Math.min(a[2] - a[0], b[2] - b[0]);
      if (!parted && !over) continue;
      row.set(i - 1, new int[] {Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[2], b[2]), Math.max(a[3], b[3])});
      row.remove(i);
    }
    dropSpecks(row, tall);
    int from = -1, to = -1;
    for (int i = 0; i < row.size(); i++) {
      int middle = (row.get(i)[0] + row.get(i)[2]) / 2;
      if (middle < box[0] || middle >= box[2]) continue;
      if (from < 0) from = i;
      to = i + 1;
    }
    if (to - from < 3) return new ArrayList<>();
    List<Integer> gaps = new ArrayList<>();
    for (int i = from + 1; i < to; i++) gaps.add(row.get(i)[0] - row.get(i - 1)[2]);
    java.util.Collections.sort(gaps);
    int usual = gaps.get(gaps.size() / 2);
    // set close, digits and letters alike touch or overlap
    if (usual < tall / 12) return new ArrayList<>();
    while (from > 0 && row.get(from)[0] - row.get(from - 1)[2] <= 2.2 * usual) from--;
    while (to < row.size() && row.get(to)[0] - row.get(to - 1)[2] <= 2.2 * usual) to++;
    // two digits that touch are one mark
    for (int[] f : row.subList(from, to))
      if (f[3] - f[1] > tall / 2 && f[2] - f[0] > 1.25 * (f[3] - f[1])) return new ArrayList<>();
    return new ArrayList<>(row.subList(from, to));
  }

  /** A picture of [figures] alone on one line, no two more than [space] apart. */
  Strip strip(List<int[]> figures, int space) {
    int top = Integer.MAX_VALUE, bottom = 0;
    for (int[] f : figures) {
      top = Math.min(top, f[1]);
      bottom = Math.max(bottom, f[3]);
    }
    int edge = (bottom - top) / 2 + 2, right = edge;
    int[] at = new int[figures.size()];
    for (int i = 0; i < at.length; i++) {
      at[i] = i == 0 ? edge : right + Math.min(space, figures.get(i)[0] - figures.get(i - 1)[2]);
      right = at[i] + figures.get(i)[2] - figures.get(i)[0];
    }
    Strip out = new Strip(right + edge, bottom - top + 2 * edge);
    Arrays.fill(out.gray, (byte) 255);
    for (int i = 0; i < at.length; i++) {
      int[] f = figures.get(i);
      for (int r = Math.max(0, f[1] - 1); r < Math.min(height, f[3] + 1); r++)
        for (int x = Math.max(0, f[0] - 1); x < Math.min(width, f[2] + 1); x++) {
          int to = (r - top + edge) * out.width + at[i] + x - f[0];
          if (to % out.width == 0 || (gray[r * width + x] & 255) >= (out.gray[to] & 255)) continue;
          out.gray[to] = gray[r * width + x];
        }
    }
    return out;
  }

  static final class Strip {
    final int width, height;
    final byte[] gray;

    Strip(int width, int height) {
      this.width = width;
      this.height = height;
      gray = new byte[width * height];
    }
  }

  /** The grey level that best parts ink from paper (Otsu), as the recognizer finds it. */
  private static int threshold(byte[] gray) {
    long[] count = new long[256];
    for (byte b : gray) count[b & 255]++;
    double sum = 0;
    for (int i = 0; i < 256; i++) sum += i * (double) count[i];
    double dark = 0, darkSum = 0, best = -1;
    int at = 127;
    for (int i = 0; i < 255; i++) {
      dark += count[i];
      darkSum += i * (double) count[i];
      double light = gray.length - dark;
      if (dark == 0 || light == 0) continue;
      double apart = darkSum / dark - (sum - darkSum) / light;
      double score = dark * light * apart * apart;
      if (score > best) {
        best = score;
        at = i;
      }
    }
    return at;
  }

  private void findRuns() {
    for (int r = 0; r < height; r++) {
      row[r] = runs;
      int at = r * width;
      for (int x = 0; x < width; x++) {
        if ((gray[at + x] & 255) > threshold) continue;
        int from = x;
        while (x < width && (gray[at + x] & 255) <= threshold) x++;
        if (runs == y.length) {
          x0 = Arrays.copyOf(x0, runs * 2);
          x1 = Arrays.copyOf(x1, runs * 2);
          y = Arrays.copyOf(y, runs * 2);
        }
        x0[runs] = from;
        x1[runs] = x;
        y[runs++] = r;
      }
    }
    row[height] = runs;
  }

  private void findMarks() {
    int[] parent = new int[runs];
    for (int i = 0; i < runs; i++) parent[i] = i;
    for (int r = 1; r < height; r++) {
      int above = row[r - 1];
      for (int i = row[r]; i < row[r + 1]; i++) {
        // touching at a corner counts
        while (above < row[r] && x1[above] < x0[i]) above++;
        for (int k = above; k < row[r] && x0[k] <= x1[i]; k++) {
          int a = root(parent, i), b = root(parent, k);
          if (a != b) parent[Math.max(a, b)] = Math.min(a, b);
        }
      }
    }
    mark = new int[runs];
    for (int i = 0; i < runs; i++) mark[i] = parent[i] == i ? marks++ : mark[root(parent, i)];
    mx0 = new int[marks];
    my0 = new int[marks];
    mx1 = new int[marks];
    my1 = new int[marks];
    area = new int[marks];
    Arrays.fill(mx0, Integer.MAX_VALUE);
    Arrays.fill(my0, Integer.MAX_VALUE);
    for (int i = 0; i < runs; i++) {
      int m = mark[i];
      mx0[m] = Math.min(mx0[m], x0[i]);
      mx1[m] = Math.max(mx1[m], x1[i]);
      my0[m] = Math.min(my0[m], y[i]);
      my1[m] = Math.max(my1[m], y[i] + 1);
      area[m] += x1[i] - x0[i];
    }
  }

  private static int root(int[] parent, int i) {
    while (parent[i] != i) i = parent[i] = parent[parent[i]];
    return i;
  }

  /**
   * Half of all the marks' height lies in marks at least this tall: dots count for little. Bars
   * are not letters, and a barcode has more of them than a card has letters.
   */
  private int letterHeight() {
    int[] tall = new int[marks];
    int n = 0;
    long sum = 0;
    for (int m = 0; m < marks; m++) {
      int h = my1[m] - my0[m];
      if (h < 8 || h >= BAR * (mx1[m] - mx0[m]) || h > height / 8) continue;
      tall[n++] = h;
      sum += h;
    }
    if (n < ENOUGH_MARKS) return 0;
    Arrays.sort(tall, 0, n);
    long seen = 0;
    for (int i = 0; i < n; i++) if ((seen += tall[i]) * 2 >= sum) return tall[i];
    return tall[n - 1];
  }

  /** Bars of one height, side by side. */
  private void findBarcodes(boolean[] gone) {
    List<Integer> bars = new ArrayList<>();
    for (int m = 0; m < marks; m++) {
      int w = mx1[m] - mx0[m], h = my1[m] - my0[m];
      if (h >= 1.25 * letter && h >= BAR * w && area[m] >= .7 * w * h) bars.add(m);
    }
    bars.sort((a, b) -> Integer.compare(mx0[a], mx0[b]));
    boolean[] used = new boolean[bars.size()];
    for (int i = 0; i < bars.size(); i++) {
      if (used[i]) continue;
      int last = bars.get(i);
      int[] box = {mx0[last], my0[last], mx1[last], my1[last]};
      List<Integer> taken = new ArrayList<>();
      taken.add(i);
      for (int k = i + 1; k < bars.size(); k++) {
        int m = bars.get(k), h = my1[last] - my0[last];
        // a bar may be missing: broken, or run together with the next
        if (mx0[m] - mx1[last] > h) break;
        if (used[k] || Math.abs(my0[m] - my0[last]) > .12 * h || Math.abs(my1[m] - my1[last]) > .12 * h) continue;
        last = m;
        taken.add(k);
        join(box, m);
      }
      if (taken.size() < BARCODE_BARS) continue;
      for (int k : taken) used[k] = true;
      int reach = letter / 2, slack = letter / 8;
      for (int m = 0; m < marks; m++)
        if (mx0[m] >= box[0] - reach && mx1[m] <= box[2] + reach && my0[m] >= box[1] - slack && my1[m] <= box[3] + slack
            && (my1[m] - my0[m] > (box[3] - box[1]) / 2 || mx0[m] >= box[0] && mx1[m] <= box[2])) gone[m] = true;
      barcodes.add(box);
    }
  }

  private void join(int[] box, int m) {
    box[0] = Math.min(box[0], mx0[m]);
    box[1] = Math.min(box[1], my0[m]);
    box[2] = Math.max(box[2], mx1[m]);
    box[3] = Math.max(box[3], my1[m]);
  }

  /**
   * Photos, emblems and signatures: ink far too tall for a letter, or a scribble much longer than
   * a word and taller than a line, with what lies inside it. Frames and the grid of a table are
   * mostly empty and stay, for the recognizer finds the cells by them.
   */
  private void findPictures(boolean[] gone, byte[] out) {
    List<Integer> big = new ArrayList<>();
    for (int m = 0; m < marks; m++) {
      if (gone[m]) continue;
      int w = mx1[m] - mx0[m], h = my1[m] - my0[m];
      double full = area[m] / ((double) w * h);
      boolean picture = h > 3 * letter && w > letter && full >= .15;
      boolean scribble = h > 1.5 * letter && w > 5 * letter && full >= .1 && full < .25;
      if (!picture && !scribble) continue;
      gone[m] = true;
      big.add(m);
      pictures.add(new int[] {mx0[m], my0[m], mx1[m], my1[m]});
    }
    for (int m : big) {
      // a photo or a dark band fills its box: all of it goes, its greys too
      if (area[m] >= .5 * (mx1[m] - mx0[m]) * (my1[m] - my0[m])) {
        wipe(out, mx0[m], my0[m], mx1[m], my1[m]);
        for (int k = 0; k < marks; k++)
          if (mx0[k] >= mx0[m] && mx1[k] <= mx1[m] && my0[k] >= my0[m] && my1[k] <= my1[m]) gone[k] = true;
        continue;
      }
      // how far the picture reaches along each row and down each column
      int bx = mx0[m], by = my0[m], w = mx1[m] - bx, h = my1[m] - by;
      int[] rowFrom = new int[h], rowTo = new int[h], from = new int[w], to = new int[w];
      Arrays.fill(rowFrom, Integer.MAX_VALUE);
      Arrays.fill(from, Integer.MAX_VALUE);
      for (int i = row[by]; i < row[by + h]; i++) {
        if (mark[i] != m) continue;
        int r = y[i] - by;
        rowFrom[r] = Math.min(rowFrom[r], x0[i]);
        rowTo[r] = Math.max(rowTo[r], x1[i]);
        for (int x = x0[i] - bx; x < x1[i] - bx; x++) {
          from[x] = Math.min(from[x], y[i]);
          to[x] = Math.max(to[x], y[i] + 1);
        }
      }
      for (int k = 0; k < marks; k++) {
        if (gone[k] || mx0[k] < bx || mx1[k] > bx + w || my0[k] < by || my1[k] > by + h) continue;
        int x = (mx0[k] + mx1[k]) / 2, r = (my0[k] + my1[k]) / 2;
        if (rowFrom[r - by] < x && x < rowTo[r - by] && from[x - bx] < r && r < to[x - bx]) gone[k] = true;
      }
    }
  }

  /**
   * Straight thin lines across the page, as pieces to wipe (left, top, right, bottom). Where a
   * letter or a digit touches the line, its strokes are taller than the line and stay. The lines
   * of a table or a frame stay whole.
   */
  private List<int[]> rules(boolean[] gone) {
    int thin = Math.max(3, letter / 6), gap = letter, length = 8 * letter;
    List<int[]> out = new ArrayList<>();
    if (width < length) return out;
    // the ink column by column: a rule is a short stretch that goes on at about the same height
    int[][] tops = new int[width][], bottoms = new int[width][];
    int[] n = new int[width];
    int[] open = new int[width];
    Arrays.fill(open, -1);
    for (int r = 0; r <= height; r++) {
      int i = r < height ? row[r] : 0, end = r < height ? row[r + 1] : 0;
      for (int x = 0; x < width; x++) {
        while (i < end && (x1[i] <= x || gone[mark[i]] || my1[mark[i]] - my0[mark[i]] > 3 * letter)) i++;
        boolean ink = i < end && x0[i] <= x;
        if (ink && open[x] < 0) open[x] = r;
        else if (!ink && open[x] >= 0) {
          if (r - open[x] <= thin) {
            if (tops[x] == null) {
              tops[x] = new int[4];
              bottoms[x] = new int[4];
            } else if (n[x] == tops[x].length) {
              tops[x] = Arrays.copyOf(tops[x], n[x] * 2);
              bottoms[x] = Arrays.copyOf(bottoms[x], n[x] * 2);
            }
            tops[x][n[x]] = open[x];
            bottoms[x][n[x]++] = r;
          }
          open[x] = -1;
        }
      }
    }
    List<Rule> going = new ArrayList<>();
    for (int x = 0; x <= width; x++) {
      for (int k = going.size() - 1; k >= 0; k--) {
        Rule rule = going.get(k);
        if (x < width && x - rule.last <= gap) continue;
        going.remove(k);
        // letters may hide it here and there, but no row of letters has a stretch as long as this
        if (rule.last - rule.first >= length && rule.pieces.size() >= .5 * (rule.last - rule.first) && rule.longest >= 3 * letter) out.addAll(rule.pieces);
      }
      if (x == width) break;
      for (int j = 0; j < n[x]; j++) {
        double middle = (tops[x][j] + bottoms[x][j]) / 2.0;
        Rule on = null;
        for (Rule rule : going)
          if (rule.last < x && Math.abs(rule.middle - middle) <= 2 + thin / 4.0
              && (on == null || rule.pieces.size() > on.pieces.size())) on = rule;
        if (on == null) going.add(on = new Rule(x, middle));
        on.stretch = x - on.last <= 1 ? on.stretch + 1 : 1;
        on.longest = Math.max(on.longest, on.stretch);
        on.last = x;
        on.middle += (middle - on.middle) / 8;
        on.pieces.add(new int[] {x, tops[x][j] - 1, x + 1, bottoms[x][j] + 1});
      }
    }
    return out;
  }

  private static final class Rule {
    final int first;
    int last;
    double middle;
    /** How many columns it has gone on without a break, and the most it did. */
    int stretch, longest;
    final List<int[]> pieces = new ArrayList<>();

    Rule(int x, double middle) {
      first = x;
      this.middle = middle;
    }
  }
}
