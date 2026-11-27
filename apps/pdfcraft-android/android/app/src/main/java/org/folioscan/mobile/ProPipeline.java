package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;

/** The classifier and two learned color branches, up to the separately applied page deformation. */
final class ProPipeline {
    private static final int BACKGROUND = 480;
    private static final int COARSE = 360;
    private static final int FINE = 1024;

    private ProPipeline() {}

    /** Defaults from the local AppConfigJson constructor used by ImageScannerViewModel. */
    static Bitmap magicPro(Context context, Bitmap original) {
        return magicPro(context, original, MagicProOptions.DEFAULT);
    }

    static Bitmap magicPro(Context context, Bitmap original, int magicOptions) {
        return magicPro(context, original, 1, 0, magicOptions);
    }

    static Bitmap magicPro(Context context, Bitmap original, int engineSuperfilterDewarp,
                           int androidClearAndCorrect) {
        return magicPro(context, original, engineSuperfilterDewarp, androidClearAndCorrect, MagicProOptions.DEFAULT);
    }

    private static Bitmap magicPro(Context context, Bitmap original, int engineSuperfilterDewarp,
                                   int androidClearAndCorrect, int options) {
        // Look for fingers on the cropped photo, before the lighting network whitens the skin
        // colour the search needs (#826). The earlier scanner filled them at this point too.
        Bitmap cleaned = (options & MagicProOptions.FINGERS) != 0 ? FolioRust.removeFingersCopy(original) : null;
        try {
            return enhance(context, cleaned != null ? cleaned : original, engineSuperfilterDewarp,
                androidClearAndCorrect, options);
        } finally {
            if (cleaned != null) cleaned.recycle();
        }
    }

    private static Bitmap enhance(Context context, Bitmap original, int engineSuperfilterDewarp,
                                  int androidClearAndCorrect, int options) {
        Bitmap enhanced;
        if ((options & MagicProOptions.FLATTEN) == 0) {
            enhanced = enhanceBeforeDewarp(context, original);
        } else if (engineSuperfilterDewarp != 1) {
            enhanced = enhanceAndWarp(context, original, true);
        } else {
            PagePrewarp.Result surface = PagePrewarp.correct(context, original, androidClearAndCorrect == 2, 1,
                    (options & MagicProOptions.FILL) != 0);
            try {
                enhanced = enhancePointer(context, surface.image, surface.status != 4);
            } finally {
                if (surface.image != original) surface.image.recycle();
            }
        }
        return enhanced;
    }

    // The pointer JNI writes the enhanced pixels back into its existing image structure.
    private static Bitmap enhancePointer(Context context, Bitmap source, boolean applyFinalWarp) {
        Bitmap result = enhanceAndWarp(context, source, applyFinalWarp);
        if (result.getWidth() == source.getWidth() && result.getHeight() == source.getHeight()) return result;
        try {
            return LegacyShadow.resize(result, source.getWidth(), source.getHeight(), 0);
        } finally {
            result.recycle();
        }
    }

    private static Bitmap enhanceAndWarp(Context context, Bitmap source, boolean applyFinalWarp) {
        Bitmap enhanced = enhanceBeforeDewarp(context, source);
        if (!applyFinalWarp) return enhanced;
        try {
            float[] pixels = ProCpu.samplePixels(enhanced, COARSE, COARSE, true, 3);
            for (int i=0; i<pixels.length; i++) pixels[i] /= 255.0f;
            float[] field = RustImageNetworks.forward(context, "dewarp", pixels, 2 * COARSE * COARSE, 1);
            Bitmap warped = ProCpu.applyDewarpField(enhanced, field);
            if (warped != enhanced) enhanced.recycle();
            return warped;
        } catch (RuntimeException | Error failure) {
            enhanced.recycle();
            throw failure;
        }
    }

    static Bitmap magicColor(Context context, Bitmap original, boolean newerDeshadowJNI) {
        return enhanceColor(context, original, false, newerDeshadowJNI);
    }

    /** Internal mode 1 of the learned −11 entry, when its shadow-only flag is true. */
    static Bitmap magicColorShadowOnly(Context context, Bitmap original) {
        float[] pixels=ProCpu.rgbPixels(original,BACKGROUND,BACKGROUND,false);
        scale(pixels,1.0f/255.0f);
        float[] bg=backgroundField(context, pixels, "magic_color_shadow_only");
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
    static Bitmap enhanceBeforeDewarp(Context context, Bitmap original) {
        return enhanceColor(context, original, true, true);
    }

    private static Bitmap enhanceColor(Context context, Bitmap original, boolean pro, boolean classify) {
        if (original == null || original.getConfig() != Bitmap.Config.ARGB_8888) {
            throw new IllegalArgumentException("Expected an ARGB_8888 page");
        }
        int kind = classify ? classifyPage(context, original) : -1;
        float[] backgroundInput = ProCpu.rgbPixels(original, BACKGROUND, BACKGROUND, false);
        scale(backgroundInput, 1.0f / 255.0f);
        float[] background = backgroundField(context, backgroundInput, "enhance_color");
        float[] corrected = normalized(original, background);
        Bitmap output = original.copy(Bitmap.Config.ARGB_8888, true);
        if (output == null) throw new OutOfMemoryError("Unable to allocate page");
        try {
            boolean useCoarse = kind == 0 || kind == 5 || (pro && kind == 1);
            if (useCoarse) {
                float[] coarseInput = ProCpu.resizePlanes(corrected, FINE, COARSE, 3);
                float[] coarse = RustImageNetworks.forward(context, "coarse", coarseInput, samples(COARSE), 1);
                addResized(corrected, coarse);
                float[] fine = RustImageNetworks.forward(context, "fine", corrected, samples(FINE), 1);
                ProCpu.composeNew(output, background, coarse, fine);
            } else {
                float[] residual = RustImageNetworks.forward(context, "legacy", corrected, samples(FINE), 1);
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

    private static float[] backgroundField(Context context, float[] input, String pipeline) {
        float[] field = RustIllumination.fieldIfAvailable(context, input, pipeline);
        if (field == null) throw RustImageNetworks.missing("background");
        return field;
    }

    private static int classifyPage(Context context, Bitmap source) {
        Integer kind = RustRadar.classifyIfAvailable(context, source);
        if (kind == null) throw RustImageNetworks.missing("radar");
        return kind;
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
