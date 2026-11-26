package org.folioscan.mobile;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

final class PagePrewarp {
    static final class Result {
        final Bitmap image;
        final int status;

        Result(Bitmap image, int status) {
            this.image = image;
            this.status = status;
        }
    }

    private PagePrewarp() {}

    static Result correct(AssetManager assets, Bitmap original, boolean useNewSession) {
        return correct(assets, original, useNewSession, 1);
    }

    static Result correct(AssetManager assets, Bitmap original, boolean useNewSession, int threads) {
        return correct(assets, original, useNewSession, threads, true);
    }

    static Result correct(AssetManager assets, Bitmap original, boolean useNewSession, int threads, boolean fillMargins) {
        float[] field = PageField.predict(assets, original, useNewSession, threads);
        int[] status = new int[1];
        Bitmap image = fillMargins ? applyField(original, field, status) : UnfilledPageWarp.apply(original, field, status);
        return new Result(image, status[0]);
    }

    // Called from native after computing the adjusted output dimensions.
    private static Bitmap allocate(int width, int height) {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    }

    private static native Bitmap applyField(Bitmap original, float[] field, int[] status);
}
