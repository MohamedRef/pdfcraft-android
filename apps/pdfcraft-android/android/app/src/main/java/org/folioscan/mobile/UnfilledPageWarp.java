package org.folioscan.mobile;

import android.graphics.Bitmap;

/** Uses the same displacement field and edge sampling as the packed warp. */
final class UnfilledPageWarp {
    static { System.loadLibrary("pdfcraft_page_warp"); }

    private UnfilledPageWarp() {}

    static native Bitmap apply(Bitmap original, float[] field, int[] status);

    private static Bitmap allocate(int width, int height) {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    }
}
