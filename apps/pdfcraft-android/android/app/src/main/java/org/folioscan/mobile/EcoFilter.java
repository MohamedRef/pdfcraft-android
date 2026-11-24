package org.folioscan.mobile;

import android.graphics.Bitmap;
import java.util.Arrays;

/** Independent reconstruction of the Eco document filter for decoded three-channel pages. */
final class EcoFilter {
    private EcoFilter() {}

    static void apply(Bitmap image) {
        int w = image.getWidth(), h = image.getHeight();
        byte[] gray = new byte[w * h], green = new byte[gray.length];
        int[] line = new int[w];
        for (int y = 0; y < h; y++) {
            image.getPixels(line, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = line[x], g = (p >>> 8) & 255;
                gray[y * w + x] = (byte)((4898 * (p & 255) + 9617 * g + 1867 * ((p >>> 16) & 255)) >>> 14);
                green[y * w + x] = (byte)g;
            }
        }
        byte[] flat = paperMask(green, w, h);
        soften(gray, w, h);
        int tw = Math.max(1, w / 3), th = Math.max(1, h / 3);
        byte[] third = resize(gray, w, h, tw, th, false);
        int high = brightEndpoint(third, tw, th);
        for (int y = 0; y + 2 < th; y += 2) for (int x = 0; x + 2 < tw; x += 2) {
            int i = y * tw + x;
            byte peak = (byte)Math.max(Math.max(u(third[i]), u(third[i + 1])),
                    Math.max(u(third[i + tw]), u(third[i + tw + 1])));
            third[i] = third[i + 1] = third[i + tw] = third[i + tw + 1] = peak;
        }
        int sw = Math.max(1, w / 6), sh = Math.max(1, h / 6);
        byte[] sixth = resize(third, tw, th, sw, sh, false);
        byte[] field = sixth.clone();
        for (int y = 1; y + 1 < sh; y++) for (int x = 1; x + 1 < sw; x++) {
            int max = high / 6;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++)
                max = Math.max(max, u(sixth[(y + dy) * sw + x + dx]));
            field[y * sw + x] = (byte)max;
        }
        if (w > 17 && h > 17) gaussian(field, sw, sh, Math.min(w, h) < 96 ? 1 : 3);
        int hw = (w + 1) / 2, hh = (h + 1) / 2;
        byte[] paper = resize(field, sw, sh, hw, hh, true);
        int[] tone = new int[256];
        for (int i = 159; i < 256; i++)
            tone[i] = i > 230 ? 255 : (int)(253 * Math.pow((i - 158) / 72.0, 0.5555555702727522) + 1.5);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x, white = u(paper[(y / 2) * hw + x / 2]);
                int v = tone[Math.min(255, 243 * u(gray[i]) / (white < 8 ? 1 : white - 6))];
                if (v > 160 && u(flat[i]) > 10) v = 255;
                line[x] = 0xff000000 | (v * 0x010101);
            }
            image.setPixels(line, 0, w, 0, y, w, 1);
        }
    }

    private static int u(byte b) { return b & 255; }

    private static int reflect(int i, int n) {
        if (n == 1) return 0;
        int period = 2 * (n - 1);
        i %= period;
        if (i < 0) i += period;
        return i < n ? i : period - i;
    }

    private static byte[] paperMask(byte[] green, int w, int h) {
        int threshold = Math.max(40, Math.min(70, (brightEndpoint(green, w, h) * 70 - 3500) / 150));
        byte[] horizontal = new byte[green.length], mask = new byte[green.length];
        Arrays.fill(mask, (byte)255);
        if (Math.min(w, h) < 6) return mask;
        for (int y = 0; y < h; y++) {
            int start = y * w;
            for (int x = 0; x < w; x++) {
                int sum = 0;
                for (int k = -2; k <= 2; k++) sum += u(green[start + reflect(x + k, w)]);
                horizontal[start + x] = (byte)(sum / 5);
            }
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int sum = 0;
            for (int k = -2; k <= 2; k++) sum += u(horizontal[reflect(y + k, h) * w + x]);
            green[y * w + x] = (byte)(sum / 5);
        }
        // The native vertical scratch starts writing at row 1. Fresh Android pages give row 0 zeroes.
        Arrays.fill(green, 0, w, (byte)0);
        int[][] gradients = new int[3][w];
        int[] columns = new int[w];
        for (int x = 1; x < w - 1; x++) {
            gradients[1][x] = gradient(green, w, w + x);
            gradients[2][x] = gradient(green, w, 2 * w + x);
            columns[x] = gradients[1][x] + gradients[2][x];
        }
        for (int y = 2; y < h - 2; y++) {
            // The first update repeats row 2. The two outermost gradient columns keep their seed.
            int[] previous = gradients[(y - 2) % 3];
            for (int x = 2; x < w - 2; x++) {
                int current = gradient(green, w, y * w + x);
                columns[x] += current - previous[x];
                previous[x] = current;
            }
            for (int x = 2; x < w - 2; x++) {
                int energy = columns[x - 1] + columns[x] + columns[x + 1];
                mask[y * w + x] = energy < threshold ? (byte)255 : 0;
            }
        }
        markSmallPaperIslands(mask, w, h);
        return mask;
    }

    private static int gradient(byte[] values, int width, int i) {
        return Math.abs(u(values[i+1]) - u(values[i-1])) +
                Math.abs(u(values[i+width]) - u(values[i-width]));
    }

    // The native mask follows the four directions in clockwise order, starting one turn left.
    // Labels 0/1 surround ink, 2 is a working paper boundary, 3 is a small paper island.
    // Only labels 254 and 255 may whiten the finished page.
    private static int neighbor(int index, int direction, int w, int length) {
        switch (direction) {
            case 0: return index % w + 1 < w ? index + 1 : -1;
            case 1: return index < length - w ? index + w : -1;
            case 2: return index % w != 0 ? index - 1 : -1;
            default: return index >= w ? index - w : -1;
        }
    }

    private static void follow(byte[] mask, int w, int start, int first, int direction,
                               boolean paper, int[] left, int[] right) {
        int current = start;
        // A directed boundary step can visit each pixel along at most four directions.
        for (long steps = 0; steps <= 4L * mask.length; steps++) {
            mask[current] = (byte)(paper ? 2 : 1);
            if (left != null) {
                int y = current / w, x = current % w;
                left[y] = Math.min(left[y], x);
                right[y] = Math.max(right[y], x);
            }
            direction = (direction + 3) & 3;
            int next = current;
            for (int turn = 0; turn < 4; turn++) {
                int candidate = neighbor(current, direction, w, mask.length);
                if (candidate >= 0) {
                    int value = u(mask[candidate]);
                    if (paper ? value == 2 || value == 255 : value <= 1) {
                        next = candidate;
                        break;
                    }
                    mask[candidate] = (byte)(paper ? 1 : 254);
                }
                direction = (direction + 1) & 3;
            }
            if (current == start && next == first && u(mask[first]) == (paper ? 2 : 1)) return;
            if (current == next) return;
            current = next;
        }
    }

    private static int firstNeighbor(byte[] mask, int start, int w, int required) {
        if (u(mask[start + 1]) == required) return start + 1;
        if (u(mask[start + w]) == required) return start + w;
        return start;
    }

    private static void markSmallPaperIslands(byte[] mask, int w, int h) {
        int[] left = new int[h], right = new int[h];
        Arrays.fill(left, w);
        Arrays.fill(right, -1);
        for (int y = 2; y < h - 2; y++) for (int x = 2; x < w - 2; x++) {
            int current = y * w + x;
            if (mask[current] == 0 && u(mask[current - w]) >= 254)
                follow(mask, w, current, firstNeighbor(mask, current, w, 0), 0, false, null, null);
            int start = current + w;
            if (u(mask[current]) > 1 || u(mask[start]) != 255) continue;
            follow(mask, w, start, firstNeighbor(mask, start, w, 255), 0, true, left, right);
            int top = y + 1, bottom = top, minX = left[top], maxX = right[top];
            while (bottom + 1 < h && right[bottom + 1] >= 0) {
                bottom++;
                minX = Math.min(minX, left[bottom]);
                maxX = Math.max(maxX, right[bottom]);
            }
            boolean small = bottom - top <= 200 && maxX - minX <= 200;
            if (small) {
                for (int row = top; row <= bottom; row++) {
                    for (int col = left[row]; col <= right[row]; col++) {
                        int i = row * w + col;
                        if (u(mask[i]) == 255 && col > 0 && mask[i - 1] == 2) mask[i] = 2;
                        if (mask[i] == 2 && col > 0 && row + 1 < h && mask[i + w] == 0)
                            followInner(mask, w, i);
                    }
                }
            }
            for (int row = top; row <= bottom; row++) {
                for (int col = left[row]; col <= right[row]; col++) {
                    int i = row * w + col;
                    if (mask[i] == 2) mask[i] = (byte)(small ? 3 : 254);
                }
                left[row] = w;
                right[row] = -1;
            }
        }
    }

    private static void followInner(byte[] mask, int w, int seed) {
        int first = seed - 1, current = first, direction = 2;
        for (long steps = 0; steps <= 4L * mask.length; steps++) {
            mask[current] = 2;
            direction = (direction + 3) & 3;
            int next = current;
            for (int turn = 0; turn < 4; turn++) {
                int candidate = neighbor(current, direction, w, mask.length);
                if (candidate >= 0) {
                    int value = u(mask[candidate]);
                    if (value == 2 || value == 255) { next = candidate; break; }
                    mask[candidate] = 1;
                }
                direction = (direction + 1) & 3;
            }
            if ((current == seed && next == first) || current == next) return;
            current = next;
        }
    }

    private static void soften(byte[] gray, int w, int h) {
        byte[] tmp = gray.clone();
        for (int y = 0; y < h; y++) for (int x = 1; x + 1 < w; x++) {
            int i = y * w + x;
            tmp[i] = (byte)((u(gray[i - 1]) + 6 * u(gray[i]) + u(gray[i + 1])) >>> 3);
        }
        for (int y = 1; y + 1 < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            gray[i] = (byte)((u(tmp[i - w]) + 6 * u(tmp[i]) + u(tmp[i + w])) >>> 3);
        }
    }

    private static int brightEndpoint(byte[] data, int w, int h) {
        int[] counts = new int[256];
        for (int y = 0; y < h; y += 2) for (int x = 0; x < w; x += 2) counts[u(data[y * w + x])]++;
        int tail = Math.max(1, (int)(w * (long)h * 0.41 / 4096.0)), n = 0;
        // The native scanner initializes the high endpoint to 255. The low endpoint is found first.
        int low = 0;
        while (low < 256 && (n += counts[low]) <= tail) low++;
        if (low >= 255) return 255;
        n = 0;
        for (int i = 255; i > low; i--) if ((n += counts[i]) > tail) return i;
        return 255;
    }

    // The Gaussian illumination pass omits the first edge sample on the negative side, but
    // includes the last sample on the positive side. Its lookup tables differ from the mask blur.
    private static int gaussianIndex(int position, int size) {
        if (position < 0) return -position;
        return position < size ? position : 2 * size - 1 - position;
    }

    private static void gaussian(byte[] field, int w, int h, int radius) {
        float sum = 0;
        float[] weights = new float[2 * radius + 1];
        for (int i = -radius; i <= radius; i++) {
            weights[i + radius] = (float)Math.exp(-i * i / 8.0);
            sum += weights[i + radius];
        }
        for (int i = 0; i < weights.length; i++) weights[i] /= sum;
        byte[] tmp = new byte[field.length];
        for (int pass = 0; pass < 2; pass++) {
            byte[] src = pass == 0 ? field : tmp, out = pass == 0 ? tmp : field;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                float v = 0;
                for (int k = -radius; k <= radius; k++) {
                    int index = pass == 0 ? y * w + gaussianIndex(x + k, w) : gaussianIndex(y + k, h) * w + x;
                    v += weights[k + radius] * u(src[index]);
                }
                out[y * w + x] = (byte)(int)v;
            }
        }
    }

    private static int[] coordinates(int input, int output) {
        int[] packed = new int[output];
        if (input == 1) return packed;
        float scale = (float)input / output;
        for (int i = 0; i < output; i++) {
            float position = (i + 0.5f) * scale - 0.5f;
            int base = (int)position, fraction = (int)((position - base) * 255.0f) & 255;
            if (base < 0) { base = 0; fraction = 0; }
            if (base >= input - 1) { base = input - 2; fraction = 127; }
            packed[i] = (base << 8) | fraction;
        }
        return packed;
    }

    private static byte[] resize(byte[] src, int w, int h, int nw, int nh, boolean interpolate) {
        int[] xs = coordinates(w, nw), ys = coordinates(h, nh);
        byte[] out = new byte[nw * nh];
        for (int y = 0; y < nh; y++) {
            int top = (ys[y] >>> 8) * w, below = Math.min(top + w, (h - 1) * w), fy = ys[y] & 255;
            for (int x = 0; x < nw; x++) {
                int left = xs[x] >>> 8, right = Math.min(w - 1, left + 1), fx = xs[x] & 255;
                if (!interpolate) out[y * nw + x] = src[top + left];
                else {
                    int a = u(src[top + left]) * (256 - fx) + u(src[top + right]) * fx;
                    int b = u(src[below + left]) * (256 - fx) + u(src[below + right]) * fx;
                    out[y * nw + x] = (byte)((a * (256 - fy) + b * fy) >>> 16);
                }
            }
        }
        return out;
    }
}
