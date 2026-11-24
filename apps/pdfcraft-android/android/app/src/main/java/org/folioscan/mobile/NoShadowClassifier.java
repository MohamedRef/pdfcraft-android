package org.folioscan.mobile;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

/** The binary classifier used before the separate selector −10 shadow-processing branches. */
final class NoShadowClassifier {
    private NoShadowClassifier() {}
    /** Expects the 1600-long-edge working page used by the outer filter. */
    static int documentClass(AssetManager assets, Bitmap workingPage) {
        if (workingPage.getWidth()<5 || workingPage.getHeight()<5) return 4;
        if (selectsClassTwo(assets, workingPage)) return 2;
        int max = Math.max(workingPage.getWidth(), workingPage.getHeight());
        double scale = Math.min(1.0, 800.0 / max);
        int w = Math.max(1, (int)Math.rint(workingPage.getWidth()*scale));
        int h = Math.max(1, (int)Math.rint(workingPage.getHeight()*scale));
        Bitmap scene=scale<1 ? LegacyShadow.resize(workingPage,w,h,scale) : workingPage;
        try { return sceneFromHsv(ProCpu.rgbPixels(scene,w,h,true),w,h); }
        finally { if (scene!=workingPage) scene.recycle(); }
    }
    private static boolean selectsClassTwo(AssetManager assets, Bitmap workingPage) {
        float[] samples = ProCpu.rgbPixels(workingPage, 224, 224, true);
        for (int i=0; i<samples.length; i++) samples[i] = (samples[i]-128.0f)/128.0f;
        float[] scores = classify(assets, samples);
        return scores[0] > 0.5f && scores[0] > scores[1];
    }
    private static native int sceneFromHsv(float[] bgr, int width, int height);
    private static native float[] classify(AssetManager assets, float[] bgr);
}
