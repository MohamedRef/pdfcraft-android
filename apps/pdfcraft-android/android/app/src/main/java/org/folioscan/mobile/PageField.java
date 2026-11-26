package org.folioscan.mobile;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

final class PageField {
    private static final int SIZE = 240;
    private PageField() {}

    static float[] predict(AssetManager assets, Bitmap image, boolean trueModel, int threads) {
        float[] bgr = ProCpu.samplePixels(image, SIZE, SIZE, true, 3);
        for (int i = 0; i < bgr.length; i++) bgr[i] /= 255f;
        String graph = trueModel ? "page-dewarp-true" : "page-dewarp-false";
        return RustImageNetworks.forward(assets, graph, bgr, 2 * SIZE * SIZE, threads);
    }
}
