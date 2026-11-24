package org.folioscan.mobile;

import android.graphics.Bitmap;

/** Applies the size-dependent local detail treatment to a mutable sRGB page image. */
final class ProDetail {
    private ProDetail() {}

    static void apply(Bitmap bitmap, int strength) {
        if (strength != 2 && strength != 4) {
            throw new IllegalArgumentException("Detail strength must be 2 or 4");
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int shortSide = Math.min(width, height);
        int kernel = strength * (shortSide > 400 ? 2 : 1) * (shortSide > 1600 ? 2 : 1) - 1;
        if (kernel == 1) return;

        int radius = kernel / 2;
        int area = kernel * kernel;
        int[] input = new int[width];
        int[] totals = new int[3 * width];
        int[][] horizontal = new int[kernel][totals.length];
        int[][] output = new int[radius + 1][width];
        for (int i = 0; i < kernel; i++) {
            int sourceY = reflect(i - radius, height);
            bitmap.getPixels(input, 0, width, 0, sourceY, width, 1);
            horizontalSums(input, radius, horizontal[i]);
            for (int j = 0; j < totals.length; j++) totals[j] += horizontal[i][j];
        }

        for (int y = 0; y < height; y++) {
            bitmap.getPixels(input, 0, width, 0, y, width, 1);
            int[] row = output[y % output.length];
            for (int x = 0; x < width; x++) {
                int pixel = input[x];
                int at = 3 * x;
                int red = sharpen((pixel >>> 16) & 255, totals[at], area);
                int green = sharpen((pixel >>> 8) & 255, totals[at + 1], area);
                int blue = sharpen(pixel & 255, totals[at + 2], area);
                row[x] = (pixel & 0xff000000) | (red << 16) | (green << 8) | blue;
            }
            if (y + 1 < height) {
                int[] oldest = horizontal[y % kernel];
                for (int j = 0; j < totals.length; j++) totals[j] -= oldest[j];
                int incoming = reflect(y + radius + 1, height);
                bitmap.getPixels(input, 0, width, 0, incoming, width, 1);
                horizontalSums(input, radius, oldest);
                for (int j = 0; j < totals.length; j++) totals[j] += oldest[j];
            }
            // Keep original rows available until the reflected lower border has finished reading them.
            if (y >= radius) {
                int completed = y - radius;
                bitmap.setPixels(output[completed % output.length], 0, width, 0, completed, width, 1);
            }
        }
        for (int y = Math.max(0, height - radius); y < height; y++) {
            bitmap.setPixels(output[y % output.length], 0, width, 0, y, width, 1);
        }
    }

    private static int sharpen(int value, int sum, int area) {
        int blurred = (sum + area / 2) / area;
        int detail = value - blurred;
        int correction = detail >> 1;
        if (detail < -20) correction = 2 * detail;
        else if (detail < -9) correction = detail;
        return Math.min(255, Math.max(0, value + correction));
    }

    private static void horizontalSums(int[] row, int radius, int[] sums) {
        int red = 0, green = 0, blue = 0;
        for (int i = -radius; i <= radius; i++) {
            int pixel = row[reflect(i, row.length)];
            red += (pixel >>> 16) & 255;
            green += (pixel >>> 8) & 255;
            blue += pixel & 255;
        }
        for (int x = 0; x < row.length; x++) {
            int at = 3 * x;
            sums[at] = red;
            sums[at + 1] = green;
            sums[at + 2] = blue;
            int leaving = row[reflect(x - radius, row.length)];
            int entering = row[reflect(x + radius + 1, row.length)];
            red += ((entering >>> 16) & 255) - ((leaving >>> 16) & 255);
            green += ((entering >>> 8) & 255) - ((leaving >>> 8) & 255);
            blue += (entering & 255) - (leaving & 255);
        }
    }

    // Reflect-101 mirrors at the boundary without repeating the boundary pixel.
    private static int reflect(int coordinate, int size) {
        if (coordinate >= 0 && coordinate < size) return coordinate;
        if (size == 1) return 0;
        int period = 2 * (size - 1);
        int position = coordinate % period;
        if (position < 0) position += period;
        return position < size ? position : period - position;
    }
}
