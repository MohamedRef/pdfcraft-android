package org.folioscan.mobile;

import android.graphics.Bitmap;

/** OpenCV pixel primitives used by the scan-pack Pro pipeline. Inference runs in the engine (#876). */
final class ProCpu {
    static { System.loadLibrary("folio_pro_cpu"); }
    private ProCpu() {}
    static void ensureLoaded() {}
    static float[] rgbPixels(Bitmap source, int width, int height, boolean blueFirst) {
        return samplePixels(source, width, height, blueFirst, 1);
    }
    static native float[] samplePixels(Bitmap source, int width, int height, boolean blueFirst, int interpolation);
    static native Bitmap applyDewarpField(Bitmap source, float[] planarDisplacements);
    static native void removeBackground(Bitmap mutablePage, float[] background);
    static native float[] resizePlanes(float[] planes, int sourceSide, int destSide, int channels);
    static native void composeNew(Bitmap mutablePage, float[] background, float[] coarse, float[] fine);
    static native void composeLegacy(Bitmap mutablePage, float[] background, float[] residual);
}
