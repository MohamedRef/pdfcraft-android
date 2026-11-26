package org.folioscan.mobile;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

/** The classifier and two learned color branches, up to the separately applied page deformation. */
final class ProPipeline {
    private static final int RADAR = 448;
    private static final int BACKGROUND = 480;
    private static final int COARSE = 360;
    private static final int FINE = 1024;

    private ProPipeline() {}

    /** Defaults from the local AppConfigJson constructor used by ImageScannerViewModel. */
    static Bitmap magicPro(AssetManager assets, Bitmap original) {
        return magicPro(assets, original, MagicProOptions.DEFAULT);
    }

    static Bitmap magicPro(AssetManager assets, Bitmap original, int magicOptions) {
        return magicPro(assets, original, 1, 0, magicOptions);
    }

    static Bitmap magicPro(AssetManager assets, Bitmap original, int engineSuperfilterDewarp,
                           int androidClearAndCorrect) {
        return magicPro(assets, original, engineSuperfilterDewarp, androidClearAndCorrect, MagicProOptions.DEFAULT);
    }

    private static Bitmap magicPro(AssetManager assets, Bitmap original, int engineSuperfilterDewarp,
                                   int androidClearAndCorrect, int options) {
        Bitmap enhanced;
        if ((options & MagicProOptions.FLATTEN) == 0) {
            enhanced = enhanceBeforeDewarp(assets, original);
        } else if (engineSuperfilterDewarp != 1) {
            enhanced = enhanceAndWarp(assets, original, true);
        } else {
            PagePrewarp.Result surface = PagePrewarp.correct(assets, original, androidClearAndCorrect == 2, 1,
                    (options & MagicProOptions.FILL) != 0);
            try {
                enhanced = enhancePointer(assets, surface.image, surface.status != 4);
            } finally {
                if (surface.image != original) surface.image.recycle();
            }
        }
        // Evaluate the fingertip on the flattened, whitened page. Editing before the
        // lighting network changes the background and text even far outside its mask.
        if ((options & MagicProOptions.FINGERS) == 0) return enhanced;
        Bitmap cleaned = FolioRust.removeFingersCopy(enhanced);
        if (cleaned == null) return enhanced;
        enhanced.recycle();
        return cleaned;
    }

    // The pointer JNI writes the enhanced pixels back into its existing image structure.
    private static Bitmap enhancePointer(AssetManager assets, Bitmap source, boolean applyFinalWarp) {
        Bitmap result = enhanceAndWarp(assets, source, applyFinalWarp);
        if (result.getWidth() == source.getWidth() && result.getHeight() == source.getHeight()) return result;
        try {
            return LegacyShadow.resize(result, source.getWidth(), source.getHeight(), 0);
        } finally {
            result.recycle();
        }
    }

    private static Bitmap enhanceAndWarp(AssetManager assets, Bitmap source, boolean applyFinalWarp) {
        Bitmap enhanced = enhanceBeforeDewarp(assets, source);
        if (!applyFinalWarp) return enhanced;
        try {
            float[] pixels = ProCpu.samplePixels(enhanced, COARSE, COARSE, true, 3);
            for (int i=0; i<pixels.length; i++) pixels[i] /= 255.0f;
            float[] field = RustImageNetworks.forward(assets, "dewarp", pixels, 2 * COARSE * COARSE, 1);
            Bitmap warped = ProCpu.applyDewarpField(enhanced, field);
            if (warped != enhanced) enhanced.recycle();
            return warped;
        } catch (RuntimeException | Error failure) {
            enhanced.recycle();
            throw failure;
        }
    }

    static Bitmap magicColor(AssetManager assets, Bitmap original, boolean newerDeshadowJNI) {
        return enhanceColor(assets, original, false, newerDeshadowJNI);
    }

    /** Internal mode 1 of the learned −11 entry, when its shadow-only flag is true. */
    static Bitmap magicColorShadowOnly(AssetManager assets, Bitmap original) {
        float[] pixels=ProCpu.rgbPixels(original,BACKGROUND,BACKGROUND,false);
        scale(pixels,1.0f/255.0f);
        float[] bg=backgroundField(assets, pixels, "magic_color_shadow_only");
        Bitmap out=original.copy(Bitmap.Config.ARGB_8888,true);
        if (out==null) throw new OutOfMemoryError("Unable to allocate page");
        try {
            ProCpu.removeBackground(out,bg);
            ProDetail.apply(out,4);
            return out;
        } catch (RuntimeException | Error failure) {
            out.recycle();
            throw failure;
        }
    }

    /** The caller owns the new mutable ARGB page. All graph inputs and outputs are planar floats. */
    static Bitmap enhanceBeforeDewarp(AssetManager assets, Bitmap original) {
        return enhanceColor(assets, original, true, true);
    }

    private static Bitmap enhanceColor(AssetManager assets, Bitmap original, boolean pro, boolean classify) {
        if (original == null || original.getConfig() != Bitmap.Config.ARGB_8888) {
            throw new IllegalArgumentException("Expected an ARGB_8888 page");
        }
        int kind = classify ? classifyPage(assets, original) : -1;
        float[] backgroundInput = ProCpu.rgbPixels(original, BACKGROUND, BACKGROUND, false);
        scale(backgroundInput, 1.0f / 255.0f);
        float[] background = backgroundField(assets, backgroundInput, "enhance_color");
        float[] corrected = normalized(original, background);
        Bitmap output = original.copy(Bitmap.Config.ARGB_8888, true);
        if (output == null) throw new OutOfMemoryError("Unable to allocate page");
        try {
            boolean useCoarse = kind == 0 || kind == 5 || (pro && kind == 1);
            if (useCoarse) {
                float[] coarseInput = ProCpu.resizePlanes(corrected, FINE, COARSE, 3);
                float[] coarse = RustImageNetworks.forward(assets, "coarse", coarseInput, samples(COARSE), 1);
                addResized(corrected, coarse);
                float[] fine = RustImageNetworks.forward(assets, "fine", corrected, samples(FINE), 1);
                ProCpu.composeNew(output, background, coarse, fine);
            } else {
                float[] residual = RustImageNetworks.forward(assets, "legacy", corrected, samples(FINE), 1);
                ProCpu.composeLegacy(output, background, residual);
            }
            ProColor.apply(output);
            ProDetail.apply(output, useCoarse ? 2 : 4);
            return output;
        } catch (RuntimeException | Error failure) {
            output.recycle();
            throw failure;
        }
    }

    private static int samples(int side) { return 3 * side * side; }

    private static float[] backgroundField(AssetManager assets, float[] input, String pipeline) {
        float[] field = RustIllumination.fieldIfAvailable(assets, input, pipeline);
        return field != null ? field : ProCpu.forward(assets, "background", input, samples(BACKGROUND));
    }

    private static int classifyPage(AssetManager assets, Bitmap source) {
        Integer kind = RustRadar.classifyIfAvailable(assets, source);
        if (kind != null) return kind;
        return documentClass(ProCpu.forward(assets, "radar", radarInput(source), 9));
    }

    private static int documentClass(float[] scores) {
        if (scores.length != 9) throw new IllegalArgumentException("Expected nine class scores");
        int best = 0;
        for (int i = 1; i < scores.length; i++) if (scores[i] > scores[best]) best = i;
        return best;
    }

    private static float[] radarInput(Bitmap source) {
        int sw = source.getWidth(), sh = source.getHeight();
        float factor = Math.min((float) RADAR / sw, (float) RADAR / sh);
        int w = (int) (factor * sw), h = (int) (factor * sh);
        if (w < 1 || h < 1) throw new IllegalArgumentException("Classifier input is too narrow");
        float[] reduced = ProCpu.rgbPixels(source, w, h, true);
        int left = (RADAR - w) / 2, top = (RADAR - h) / 2;
        // Padding is BGR (128,128,128), which becomes exactly zero.
        float[] out = new float[samples(RADAR)];
        for (int c = 0; c < 3; c++) for (int y = 0; y < h; y++) {
            int from = (c * h + y) * w;
            int to = (c * RADAR + y + top) * RADAR + left;
            for (int x = 0; x < w; x++) out[to+x] = (reduced[from+x] - 128.0f) / 128.0f;
        }
        return out;
    }

    private static void scale(float[] values, float multiplier) {
        for (int i = 0; i < values.length; i++) values[i] *= multiplier;
    }

    private static float[] normalized(Bitmap source, float[] background) {
        float[] base = ProCpu.resizePlanes(background, BACKGROUND, FINE, 3);
        float[] raw = ProCpu.rgbPixels(source, FINE, FINE, false);
        for (int i = 0; i < raw.length; i++) {
            float ratio = raw[i] / (255.0f * base[i]);
            // ARM FCMP/FCSEL chooses 1 for an unordered division or a value above 1.
            raw[i] = ratio <= 1.0f ? Math.max(ratio, 0.0f) : 1.0f;
        }
        return raw;
    }

    private static void addResized(float[] corrected, float[] coarse) {
        float[] up = ProCpu.resizePlanes(coarse, COARSE, FINE, 3);
        for (int i = 0; i < corrected.length; i++) corrected[i] += up[i];
    }
}
