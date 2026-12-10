package io.github.artcraftandroid.pdfcraft.scanner;

/** Page corners in pixels, and whether they crop anything. */
final class ScannerBounds {
    private ScannerBounds() {}

    static int[] pixels(float[] quad, int width, int height) {
        if (quad == null || quad.length != 8) return null;
        int[] bounds = new int[8];
        for (int i = 0; i < 8; i++) {
            if (!Float.isFinite(quad[i])) return null;
            bounds[i] = Math.round(quad[i] * ((i & 1) == 0 ? width : height));
        }
        return bounds;
    }

    static boolean needsTrim(int[] q, int w, int h) {
        if (q == null || q.length != 8) return false;
        if (q[0] == 0 && q[1] == 0 && w - q[2] <= 4 && q[3] == 0 &&
            w - q[4] <= 4 && h - q[5] <= 4 && q[6] == 0 && h - q[7] <= 4) return false;
        for (int i = 0; i < 8; i += 2)
            for (int j = i + 2; j < 8; j += 2)
                if (q[i] == q[j] && q[i + 1] == q[j + 1]) return false;
        return true;
    }
}
