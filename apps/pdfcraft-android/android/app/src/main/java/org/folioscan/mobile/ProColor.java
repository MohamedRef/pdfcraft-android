package org.folioscan.mobile;

import android.graphics.Bitmap;

/** Independent implementation of the local color finishing stage for a mutable sRGB page. */
final class ProColor {
    private ProColor() {}

    static void apply(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int[] row = new int[width];
        for (int y = 0; y < bitmap.getHeight(); y++) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                int pixel = row[x];
                int red = (pixel >>> 16) & 255;
                int green = (pixel >>> 8) & 255;
                int blue = pixel & 255;
                int gray = (38 * red + 75 * green + 15 * blue) >> 7;
                row[x] = (pixel & 0xff000000) | (expand(red, gray) << 16)
                        | (expand(green, gray) << 8) | expand(blue, gray);
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1);
        }
    }

    private static int expand(int channel, int gray) {
        return Math.min(255, Math.max(0, (3 * channel - gray) >> 1));
    }
}
