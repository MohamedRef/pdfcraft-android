package org.folioscan.mobile;

import android.graphics.Bitmap;

/** Independent image treatments for camera and imported pages. Original pixels remain on disk. */
public final class ScanFilters {
    static final String[] NAMES = {
        "Original", "Lighten", "Magic Color", "Magic Pro", "Grayscale",
        "B&W", "Invert", "No Shadow", "Eco", "No Watermark"
    };
    /** No Watermark (#1043): Magic Color with a light watermark taken off. */
    static final int NO_WATERMARK = 9;
    // The stored editor preset is always 2. The negative ID selects its faster-device RGB renderer.
    private static final int CLASSIC_MAGIC_COLOR = 17;
    private static final int FAST_MAGIC_COLOR = -11;
    static String portableRecipe(android.content.Context context, int preset) {
        if (preset == 8) return "|pdfcraft-eco-v2";
        if (preset == NO_WATERMARK) return "|pdfcraft-no-watermark-v1";
        if ((preset != 2 && preset != 3 && preset != 7) || LearnedCorners.available(context)) return "";
        if (preset == 2) return magicColorRecipe(magicColorSelector(fastestCpuKHz()));
        return preset == 3 ? "|pdfcraft-magic-tone-v2" : "|pdfcraft-shadow-background-v3";
    }
    static final int[] DISPLAY_ORDER = {0, 1, 2, 3, NO_WATERMARK, 7, 5, 8, 4, 6};

    /**
     * Whether the filter strip shows [preset]: No Watermark only with its testing option on
     * (#1043), or on a page that already uses it.
     */
    static boolean offered(int preset, int pageFilter, boolean noWatermark) {
        return preset != NO_WATERMARK || noWatermark || pageFilter == NO_WATERMARK;
    }

    private static android.content.Context app;

    private ScanFilters() {}

    /** The strip only needs a small preview. Full resolution is reserved for the selected page. */
    public static Bitmap thumbnail(Bitmap source, float[] corners, int preset, int side) {
        Bitmap crop = ClassicRectifier.render(source, corners, side);
        try {
            Bitmap result = apply(crop, preset, 0, 0, 100);
            if (result != crop) crop.recycle();
            return result;
        } catch (RuntimeException | LinkageError failure) {
            crop.recycle();
            throw failure;
        }
    }

    public static void initialize(android.content.Context context) {
        app = context.getApplicationContext();
        AdjustmentPreview.initialize(app);
    }

    private static boolean learnedAvailable() {
        return app != null && LearnedCorners.available(app);
    }

    private static long fastestCpuKHz() {
        long fastest = 0;
        for (int index = 0; ; index++) {
            java.io.File core = new java.io.File("/sys/devices/system/cpu/cpu" + index);
            try {
                if (!core.exists()) break;
            } catch (SecurityException inaccessible) { break; }
            java.io.File source = new java.io.File(core, "cpufreq/cpuinfo_max_freq");
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(source))) {
                String line = reader.readLine();
                if (line != null) fastest = Math.max(fastest, Long.parseLong(line));
            } catch (java.io.IOException | NumberFormatException | SecurityException ignored) { }
        }
        return fastest;
    }

    static int magicColorSelector(long fastestKHz) {
        return fastestKHz > 1_710_000L ? FAST_MAGIC_COLOR : CLASSIC_MAGIC_COLOR;
    }

    static String magicColorRecipe(int selector) {
        return selector == FAST_MAGIC_COLOR ? "|pdfcraft-magic-color-fast-v2" : "";
    }

    static Bitmap applyMagicColor(Bitmap image, int selector) {
        // An unset local preference reads AppConfigJson.enhance_with_sharpen, initially 0.
        if (selector == FAST_MAGIC_COLOR && learnedAvailable()) return ProPipeline.magicColor(app, image, false);
        FolioRust.apply(image, selector);
        return image;
    }

    /** The transient single-shot card uses the compact Rust look while the editor owns the master. */
    static Bitmap captureCard(Bitmap image, int preset, int brightness, int contrast, int detail) {
        return captureCard(image, preset, brightness, contrast, detail, MagicProOptions.DEFAULT);
    }

    static Bitmap captureCard(Bitmap image, int preset, int brightness, int contrast, int detail, int options) {
        if (preset != 3) return apply(image, preset, brightness, contrast, detail, null, options);
        FolioRust.applyMagicPro(image, MagicProOptions.removeFingers(preset, options), shadowGrey());
        image = finishMagicPro(image);
        return applyAdjustments(image, brightness, contrast, detail, null, false);
    }

    static Bitmap apply(Bitmap image, int preset, int brightness, int contrast, int detail) {
        return apply(image, preset, brightness, contrast, detail, null);
    }

    static Bitmap apply(Bitmap image, int preset, int brightness, int contrast, int detail,
                        AdjustmentPreview preview) {
        return apply(image, preset, brightness, contrast, detail, preview, MagicProOptions.DEFAULT);
    }

    static Bitmap apply(Bitmap image, int preset, int brightness, int contrast, int detail,
                        AdjustmentPreview preview, int magicOptions) {
        if (preset < 0 || preset >= NAMES.length) throw new IllegalArgumentException("Unknown filter");
        // Skin evidence is available before B&W, grayscale or invert discard the original color.
        Bitmap cleaned = preset != 3 && MagicProOptions.removeFingers(preset, magicOptions)
                ? FolioRust.removeFingersCopy(image) : null;
        if (cleaned == null) return applyLook(image, preset, brightness, contrast, detail, preview, magicOptions);
        try {
            Bitmap result = applyLook(cleaned, preset, brightness, contrast, detail, preview, magicOptions);
            if (result == cleaned) cleaned = null;
            return result;
        } finally {
            if (cleaned != null) cleaned.recycle();
        }
    }

    /** Portable Magic Pro greys the colour noise of shadowed paper (#1054) unless Scanner testing turns it off. */
    static boolean shadowGrey() {
        return app == null || MagicProFinishOption.shadowGrey(app);
    }

    /** White paper and darker print after Magic Pro (#1041), when Scanner testing leaves it on. */
    static Bitmap finishMagicPro(Bitmap image) {
        if (app == null || !MagicProFinish.on(app)) return image;
        long started = android.os.SystemClock.uptimeMillis();
        // A copy is made only for a bitmap that cannot be changed; the caller still owns the original.
        int radius = MagicProFinishOption.sharpen(app)
                ? MagicProFinish.sharpRadius(image.getWidth(), image.getHeight()) : 0;
        Bitmap out = MagicProFinish.apply(image, radius);
        if ((long) out.getWidth() * out.getHeight() >= 1_000_000L)
            MagicProFinishOption.applied(android.os.SystemClock.uptimeMillis() - started, out.getWidth(), out.getHeight(), radius);
        return out;
    }

    private static Bitmap applyLook(Bitmap image, int preset, int brightness, int contrast, int detail,
                                    AdjustmentPreview preview, int magicOptions) {
        boolean packed = preview != null && preview.packed();
        if (packed) PageAdjustments.quantizePreview(image);
        switch (preset) {
            case 0: break;
            case 1: case 4: case 5: case 6: case 8:
                FolioRust.apply(image, preset);
                break;
            case 2:
                image = applyMagicColor(image, magicColorSelector(fastestCpuKHz()));
                break;
            case 3:
                if (learnedAvailable()) image = ProPipeline.magicPro(app, image, magicOptions);
                else FolioRust.applyMagicPro(image, MagicProOptions.removeFingers(preset, magicOptions), shadowGrey());
                image = finishMagicPro(image);
                break;
            case NO_WATERMARK:
                FolioRust.applyNoWatermark(image);
                break;
            case 7:
                Bitmap recovered = learnedAvailable() ? LegacyShadow.renderRecoveredClass(app, image) : null;
                if (recovered != null) image = recovered;
                else FolioRust.apply(image, preset);
                break;
        }
        return applyAdjustments(image, brightness, contrast, detail, preview, packed);
    }

    private static Bitmap applyAdjustments(Bitmap image, int brightness, int contrast, int detail,
                                          AdjustmentPreview preview, boolean packed) {
        // Convert through the displayed position so legacy odd values use the same slot as the slider.
        int light = (bound(brightness) + 100) / 2 - 50;
        int contrastIndex = (bound(contrast) + 100) / 2 - 50;
        int detailIndex = Math.min(100, Math.max(0, detail));
        if ((preview != null && preview.multiPage) || light != 0 || contrastIndex != 0 || detailIndex != 100)
            PageAdjustments.apply(image, light, contrastIndex, detailIndex, packed);
        else if (packed) PageAdjustments.quantizePreview(image);
        return image;
    }

    private static int bound(int x) { return Math.min(100, Math.max(-100, x)); }
}
