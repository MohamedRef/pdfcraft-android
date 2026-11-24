package org.folioscan.mobile;

import android.graphics.Bitmap;
import java.util.Arrays;

/** Source reconstruction of the three-channel, full-grid branch of classic enhancement mode 17. */
final class ClassicColor {
    private final int width, height, side, cols, rows;
    private final int[][] primary, alternative;
    private static final byte[][] TRANSFER = transfer();
    private static final int[] BINARY_TONE = binaryTone();

    private static int[] binaryTone() {
        int[] lut = new int[256];
        for (int i = 151; i < 256; i++) {
            lut[i] = i > 240 ? 255 : (int)(255 * Math.pow((i - 150) / 90.0, 0.8333333002196431) + 0.5);
        }
        return lut;
    }

    private ClassicColor(Bitmap bitmap) {
        width = bitmap.getWidth();
        height = bitmap.getHeight();
        side = Math.max(10, Math.max(width, height) / 40);
        cols = (width + side - 1) / side;
        rows = (height + side - 1) / side;
        primary = new int[3][rows * cols];
        alternative = new int[3][rows * cols];
    }

    static void apply(Bitmap bitmap, boolean blackAndWhite) {
        ClassicColor pass = new ClassicColor(bitmap);
        pass.measure(bitmap, blackAndWhite);
        pass.render(bitmap, pass.paperGrid(), blackAndWhite);
        if (!blackAndWhite) enhanceDetail(bitmap);
    }

    private void measure(Bitmap bitmap, boolean blackAndWhite) {
        int[] pixels = new int[side * side];
        int[] samples = new int[pixels.length];
        int[] horizontal = new int[pixels.length];
        int[] histogram = new int[256], smoothed = new int[256];
        for (int y = 0; y < rows; y++) {
            int h = Math.min(side, height - y * side);
            for (int x = 0; x < cols; x++) {
                int w = Math.min(side, width - x * side);
                int index = y * cols + x;
                bitmap.getPixels(pixels, 0, w, x * side, y * side, w, h);
                for (int channel = 0; channel < 3; channel++) {
                    Arrays.fill(histogram, 0);
                    int shift = blackAndWhite ? 8 : (2 - channel) * 8;
                    for (int i = 0; i < w * h; i++) samples[i] = (pixels[i] >>> shift) & 255;
                    if (h >= 16) boxHistogram(samples, w, h, horizontal, histogram);
                    else for (int i = 0; i < w * h; i++) histogram[samples[i]]++;
                    int candidates = estimate(histogram, smoothed);
                    primary[channel][index] = Math.max(0, (candidates >>> 8) - (channel == 0 ? 12 : 6));
                    alternative[channel][index] = candidates & 255;
                }
            }
        }
    }

    // The native summed-area pass averages a replicated 32 by 32 window with an even anchor.
    private static void boxHistogram(int[] src, int w, int h, int[] tmp, int[] hist) {
        for (int y = 0; y < h; y++) {
            int row = y * w, sum = 0;
            for (int k = -16; k < 16; k++) sum += src[row + clamp(k, w)];
            for (int x = 0; x < w; x++) {
                tmp[row + x] = sum;
                sum += src[row + clamp(x + 16, w)] - src[row + clamp(x - 16, w)];
            }
        }
        for (int x = 0; x < w; x++) {
            int sum = 0;
            for (int k = -16; k < 16; k++) sum += tmp[clamp(k, h) * w + x];
            for (int y = 0; y < h; y++) {
                hist[sum >>> 10]++;
                sum += tmp[clamp(y + 16, h) * w + x] - tmp[clamp(y - 16, h) * w + x];
            }
        }
    }

    private static int clamp(int x, int length) {
        return Math.min(length - 1, Math.max(0, x));
    }

    /** The high byte encodes the first candidate and the low byte the alternative. */
    private static int estimate(int[] raw, int[] freq) {
        int first = -1, last = -1, peak = 0, peakBin = 0, mass = 0, occupied = 0;
        for (int i = 0; i < 256; i++) {
            int n = raw[i];
            if (i > 0 && i < 255 && n > 0 && raw[i - 1] > 0 && raw[i + 1] > 0)
                n = (raw[i - 1] + 2 * n + raw[i + 1]) / 4;
            freq[i] = n;
            mass += n;
            if (n == 0) continue;
            if (first == -1) first = i;
            last = i;
            occupied++;
            if (n > peak) { peak = n; peakBin = i; }
        }
        if (first < 0) return 0;
        if (first == last) return first * 257;
        int dense = 0;
        for (int n : freq) if (n > 3 * peakBin / 4) dense++;
        int high = last - (last - first) / 5;
        int p = 255, tail = freq[p];
        while (p > 0 && freq[p] < peak / 4) tail += freq[--p];
        if (dense > occupied / 2 || 2 * (p - first) < last - p) {
            int white = 255;
            while (white > 0 && freq[white] < peak / 20) white--;
            return Math.max(white, high) * 257;
        }
        for (int i = p; i >= 6; i--) {
            int n = freq[i];
            tail += n;
            int shoulder = n - peak / 10 - 1;
            if (n > 0 && tail > mass / 10 &&
                    (n < peak / 5 || (freq[i - 1] < shoulder && freq[i - 2] < shoulder)))
                return i > 9 ? (((i + 2) & 255) << 8) | Math.max(high, i) : 0;
        }
        return 0;
    }

    private int[][] paperGrid() {
        for (int c = 0; c < 3; c++) {
            rejectBrightOutliers(primary[c]);
            rejectBrightOutliers(alternative[c]);
        }
        capAtBrightest(primary);
        maskPaper(primary);
        int empty = 0;
        for (int i = 0; i < rows * cols; i++)
            if ((primary[0][i] | primary[1][i] | primary[2][i]) == 0) empty++;
        int[][] grid = empty > rows * cols / 2 ? alternative : primary;
        maskPaper(grid);
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < 3; i++) {
                rejectDarkNeighbors(grid[c]);
                grid[c] = fillGrid(grid[c]);
            }
            grid[c] = smooth(grid[c]);
        }
        normalize(grid[0], grid[1]);
        normalize(grid[2], grid[1]);
        normalize(grid[0], grid[0]);
        return grid;
    }

    private static int brightDecile(int[] hist, int count) {
        int total = 0;
        for (int i = 255; i >= 0; i--) {
            total += hist[i];
            if (total > count) return i;
        }
        return -1;
    }

    private void rejectBrightOutliers(int[] values) {
        int[] hist = new int[256];
        for (int value : values) hist[value]++;
        int threshold = Math.max(200, brightDecile(hist, values.length / 10) + 30);
        for (int i = 0; i < values.length; i++) if (values[i] > threshold) values[i] = 0;
    }

    private static int luma(int[][] grid, int i) {
        return (307 * grid[0][i] + 604 * grid[1][i] + 113 * grid[2][i]) >>> 10;
    }

    private static void capAtBrightest(int[][] grid) {
        int best = -1, peak = -1;
        for (int i = 0; i < grid[0].length; i++) {
            if (grid[0][i] == 0 || grid[1][i] == 0 || grid[2][i] == 0) continue;
            int v = luma(grid, i);
            if (v > peak) { peak = v; best = i; }
        }
        if (best < 0) return;
        for (int[] channel : grid) {
            int white = channel[best];
            for (int i = 0; i < channel.length; i++) channel[i] = Math.min(white, channel[i]);
        }
    }

    private void maskPaper(int[][] grid) {
        int n = rows * cols;
        int[] hist = new int[256], queue = new int[n];
        boolean[] seen = new boolean[n], valid = new boolean[n];
        for (int i = 0; i < n; i++) hist[luma(grid, i)]++;
        int floor = brightDecile(hist, n / 10 + 1) - 25;
        int count = 0;
        for (int i = 0; i < n; i++) if (luma(grid, i) >= floor) {
            queue[count++] = i;
            seen[i] = true;
        }
        for (int head = 0; head < count; head++) {
            int from = queue[head], x = from % cols;
            if (grid[0][from] < 60 || grid[1][from] < 60 || grid[2][from] < 60) continue;
            valid[from] = true;
            for (int d = 0; d < 4; d++) {
                if ((d == 0 && from < cols) || (d == 1 && x == cols - 1) ||
                    (d == 2 && from >= n - cols) || (d == 3 && x == 0)) continue;
                int to = from + (d == 0 ? -cols : d == 1 ? 1 : d == 2 ? cols : -1);
                if (seen[to] || grid[0][from] - grid[0][to] >= 18 ||
                    grid[1][from] - grid[1][to] >= 18 || grid[2][from] - grid[2][to] >= 18) continue;
                queue[count++] = to;
                seen[to] = true;
            }
        }
        for (int i = 0; i < n; i++) if (!valid[i]) grid[0][i] = grid[1][i] = grid[2][i] = 0;
    }

    private void rejectDarkNeighbors(int[] values) {
        for (int y = 1; y < rows - 1; y++) for (int x = 1; x < cols - 1; x++) {
            int index = y * cols + x, limit = values[index] - 18;
            for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
                int next = index + j * cols + i;
                if (values[next] < limit) values[next] = 0;
            }
        }
    }

    private int[] fillGrid(int[] src) {
        int[] xy = src.clone(), yx = src.clone();
        fillLines(xy, true);
        fillLines(xy, false);
        fillLines(yx, false);
        fillLines(yx, true);
        return jumps(xy) <= jumps(yx) ? xy : yx;
    }

    private void fillLines(int[] values, boolean across) {
        int count = across ? rows : cols, length = across ? cols : rows, step = across ? 1 : cols;
        for (int line = 0; line < count; line++) {
            int start = across ? line * cols : line, prior = -1;
            for (int i = 0; i < length; i++) {
                int value = values[start + i * step];
                if (value == 0) continue;
                int left = prior < 0 ? value : values[start + prior * step];
                for (int j = prior + 1; j < i; j++)
                    values[start + j * step] = (left * (i - j) + value * (j - prior)) / (i - prior);
                prior = i;
            }
            if (prior >= 0) for (int j = prior + 1; j < length; j++)
                values[start + j * step] = values[start + prior * step];
        }
    }

    private int jumps(int[] values) {
        int n = 0;
        for (int i = 0; i < values.length; i++) {
            if (i % cols > 0 && Math.abs(values[i] - values[i - 1]) > 20) n++;
            if (i >= cols && Math.abs(values[i] - values[i - cols]) > 20) n++;
        }
        return n;
    }

    private int[] smooth(int[] grid) {
        int[] result = new int[grid.length];
        for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
            int i = y * cols + x;
            result[i] = (2 * grid[i] + grid[y * cols + clamp(x - 1, cols)]
                    + grid[y * cols + clamp(x + 1, cols)] + grid[clamp(y - 1, rows) * cols + x]
                    + grid[clamp(y + 1, rows) * cols + x]) / 6;
        }
        return result;
    }

    private static void normalize(int[] channel, int[] reference) {
        int sum = 0;
        for (int i = 0; i < channel.length; i++) if (channel[i] != 0 && reference[i] != 0)
            sum += (channel[i] << 10) / reference[i];
        int average = sum / channel.length;
        for (int i = 0; i < channel.length; i++) if (channel[i] != 0 && reference[i] != 0 &&
                Math.abs((channel[i] << 10) / reference[i] - average) > 200)
            channel[i] = Math.min(255, average * reference[i] / 1024);
    }

    private static byte[][] transfer() {
        byte[][] lut = new byte[256][256];
        for (int w = 31; w < 256; w++) for (int v = 31; v < 256; v++)
            lut[w][v] = (byte)Math.min(255, (v - 30) * 255 / (w - 30));
        return lut;
    }

    // A sliding replicated-edge box average preserves unprocessed rows while writing in place.
    private static void enhanceDetail(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight(), shortSide = Math.min(w, h);
        int size = shortSide <= 400 ? 4 : shortSide <= 1600 ? 8 : 16;
        int half = size / 2, area = size * size;
        if (h < half) return;
        int[][] ring = new int[size][3 * w];
        int[] vertical = new int[3 * w], line = new int[w];
        for (int slot = 0; slot < size; slot++) {
            bitmap.getPixels(line, 0, w, 0, clamp(slot - half, h), w, 1);
            sumRow(line, ring[slot], half);
            for (int j = 0; j < vertical.length; j++) vertical[j] += ring[slot][j];
        }
        for (int y = 0; y < h; y++) {
            bitmap.getPixels(line, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int pixel = line[x], out = pixel & 0xff000000;
                for (int c = 0; c < 3; c++) {
                    int shift = 8 * c, v = (pixel >>> shift) & 255;
                    int difference = v - vertical[3 * x + c] / area;
                    int amount = difference < -20 ? 2 * difference : difference < -9 ? difference : difference / 2;
                    out |= clamp(v + amount, 256) << shift;
                }
                line[x] = out;
            }
            bitmap.setPixels(line, 0, w, 0, y, w, 1);
            if (y + 1 == h) break;
            int[] oldest = ring[y % size];
            for (int j = 0; j < vertical.length; j++) vertical[j] -= oldest[j];
            bitmap.getPixels(line, 0, w, 0, Math.min(h - 1, y + half), w, 1);
            sumRow(line, oldest, half);
            for (int j = 0; j < vertical.length; j++) vertical[j] += oldest[j];
        }
    }

    private static void sumRow(int[] pixels, int[] sums, int half) {
        int w = pixels.length;
        for (int c = 0; c < 3; c++) {
            int sum = 0, shift = 8 * c;
            for (int k = -half; k < half; k++) sum += (pixels[clamp(k, w)] >>> shift) & 255;
            for (int x = 0; x < w; x++) {
                sums[3 * x + c] = sum;
                sum += ((pixels[clamp(x + half, w)] >>> shift) & 255)
                        - ((pixels[clamp(x - half, w)] >>> shift) & 255);
            }
        }
    }

    private void render(Bitmap bitmap, int[][] grid, boolean blackAndWhite) {
        int[] line = new int[width];
        for (int y = 0; y < height; y++) {
            bitmap.getPixels(line, 0, width, 0, y, width, 1);
            int gy = y / side, dy = y % side, h = Math.min(side, height - gy * side);
            for (int gx = 0; gx < cols; gx++) {
                int i = gy * cols + gx, x0 = gx * side, w = Math.min(side, width - x0);
                for (int c = blackAndWhite ? 2 : 0; c < 3; c++) {
                    int[] ch = grid[c];
                    int center = ch[i], shift = (2 - c) * 8;
                    int left = gx > 0 ? ch[i - 1] - center : 0;
                    int right = gx + 1 < cols ? ch[i + 1] - center : 0;
                    int above = gy > 0 ? ch[i - cols] - center : 0;
                    int below = gy + 1 < rows ? ch[i + cols] - center : 0;
                    int vert = (above * (h - dy) + below * dy) / h;
                    for (int dx = 0; dx < w; dx++) {
                        int white = center + (vert + (left * (w - dx) + right * dx) / w) / 2;
                        int p = line[x0 + dx];
                        int v = TRANSFER[white][(p >>> (blackAndWhite ? 8 : shift)) & 255] & 255;
                        if (blackAndWhite) line[x0 + dx] = (p & 0xff000000) | (BINARY_TONE[v] * 0x010101);
                        else line[x0 + dx] = (p & ~(255 << shift)) | (v << shift);
                    }
                }
            }
            bitmap.setPixels(line, 0, width, 0, y, width, 1);
        }
    }
}
