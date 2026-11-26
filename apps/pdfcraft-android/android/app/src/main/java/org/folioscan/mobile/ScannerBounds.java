package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;

/** Managed scanner bounds and no-border correction used by the regular page writer. */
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

    /** Returns a separately owned corrected bitmap, or null if an actual trim is needed. */
    static Bitmap correctFullFrame(Context context, Bitmap source, float[] quad) {
        return correctFullFrame(context, source, quad, true);
    }

    static Bitmap correctFullFrame(Context context, Bitmap source, float[] quad, boolean fillMargins) {
        int w = source.getWidth(), h = source.getHeight();
        int[] q = pixels(quad, w, h);
        if (q == null || needsTrim(q, w, h)) return null;
        Bitmap warped = PagePrewarp.correct(context.getAssets(), source, false, 1, fillMargins).image;
        if (warped == source) return source.copy(Bitmap.Config.ARGB_8888, true);
        if (warped.getWidth() == w && warped.getHeight() == h) return warped;
        try {
            return LegacyShadow.resize(warped, w, h, 0);
        } finally {
            warped.recycle();
        }
    }
}
