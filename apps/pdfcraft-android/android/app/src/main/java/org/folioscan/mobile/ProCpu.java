package org.folioscan.mobile;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

/** Generic MNN inference and OpenCV pixel primitives used by the reconstructed Pro pipeline. */
final class ProCpu {
    static { System.loadLibrary("folio_pro_cpu"); }
    private ProCpu() {}
    static void ensureLoaded() {}
    static float[] forward(AssetManager assets, String graph, float[] input, int outputCount) {
        return forwardCpu(assets, graph, input, outputCount, 1);
    }
    static native float[] forwardCpu(AssetManager assets, String graph, float[] input, int outputCount, int threads);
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
