package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;

/** Independent image treatments for camera and imported pages. Original pixels remain on disk. */
public final class ScanFilters {
    static final String[] NAMES = {
        "Original", "Lighten", "Color Boost", "Pro Scan", "Grayscale",
        "B&W", "Invert", "Remove Shadows", "Eco", "Remove Watermark"
    };
    /** Remove Watermark (#1043): Color Boost with a light watermark taken off. */
    static final int REMOVE_WATERMARK = 9;
    // The stored editor preset is always 2. The negative ID selects its faster-device RGB renderer.
    private static final int CLASSIC_COLOR_BOOST = 17;
    private static final int FAST_COLOR_BOOST = -11;
    static String portableRecipe(android.content.Context context, int preset) {
        if (preset == 8) return "|pdfcraft-eco-v2";
        if (preset == REMOVE_WATERMARK) return "|pdfcraft-remove-watermark-v1";
        // Bump a look's tag whenever its output changes (#1116): cached pages are keyed by it.
        // Pro Scan runs PdfCraft's own network with or without a scanner pack: pages made before
        // it (or by a pack) are made again.
        if (preset == 3) return ScanRust.getProScanNetwork() ? "|pdfcraft-pro-scan-net-v2" : "|pdfcraft-pro-scan-tone-v2";
        // Color Boost too, when its network's file is there.
        if (preset == 2 && ScanRust.getColorBoostNetwork()) return "|pdfcraft-color-boost-net-v1";
        // Remove Shadows is PdfCraft's own on every device, a scanner pack or not.
        // v2 (#1114, #1116): a softer white where the page was lit; v1 pages are made again.
        if (preset == 7) return "|pdfcraft-remove-shadows-v2";
        if (preset != 2) return "";
        return colorBoostRecipe(colorBoostSelector(fastestCpuKHz()));
    }
    static final int[] DISPLAY_ORDER = {0, 1, 2, 3, REMOVE_WATERMARK, 7, 5, 8, 4, 6};

    /**
     * Whether the filter strip shows [preset]: Remove Watermark only with its testing option on
     * (#1043), or on a page that already uses it.
     */
    static boolean offered(int preset, int pageFilter, boolean removeWatermark) {
        return preset != REMOVE_WATERMARK || removeWatermark || pageFilter == REMOVE_WATERMARK;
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
        // start unpacking the models now; whatever needs them waits for this (#1080)
        ScanRust.startPreparingModels(app);
    }

    /** The application context given to [initialize], or null before it. */
    static android.content.Context context() { return app; }

    private static volatile long fastestKHz = -1;

    /** The fastest core's top speed, read once: grid tiles ask for it on the main thread (#1123). */
    private static long fastestCpuKHz() {
        long known = fastestKHz;
        if (known >= 0) return known;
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
        fastestKHz = fastest;
        return fastest;
    }

    static int colorBoostSelector(long fastestKHz) {
        return fastestKHz > 1_710_000L ? FAST_COLOR_BOOST : CLASSIC_COLOR_BOOST;
    }

    static String colorBoostRecipe(int selector) {
        return selector == FAST_COLOR_BOOST ? "|pdfcraft-color-boost-fast-v2" : "";
    }

    static Bitmap applyColorBoost(Bitmap image, int selector) {
        // An unset local preference reads AppConfigJson.enhance_with_sharpen, initially 0.
        // PdfCraft's own network runs on every device when its file is there (both selectors reach
        // it in Rust).
        ScanRust.apply(image, selector);
        return image;
    }

    /** The transient single-shot card uses the compact Rust look while the editor owns the master. */
    static Bitmap captureCard(Bitmap image, int preset, int brightness, int contrast, int detail) {
        return captureCard(image, preset, brightness, contrast, detail, ProScanOptions.DEFAULT);
    }

    static Bitmap captureCard(Bitmap image, int preset, int brightness, int contrast, int detail, int options) {
        if (preset != 3) return apply(image, preset, brightness, contrast, detail, null, options);
        ScanRust.applyProScan(image, ProScanOptions.removeFingers(preset, options), shadowGrey(), printedFills(), flashGlare());
        image = finishProScan(image);
        return applyAdjustments(image, brightness, contrast, detail, null, false);
    }

    static Bitmap apply(Bitmap image, int preset, int brightness, int contrast, int detail) {
        return apply(image, preset, brightness, contrast, detail, null);
    }

    static Bitmap apply(Bitmap image, int preset, int brightness, int contrast, int detail,
                        AdjustmentPreview preview) {
        return apply(image, preset, brightness, contrast, detail, preview, ProScanOptions.DEFAULT);
    }

    static Bitmap apply(Bitmap image, int preset, int brightness, int contrast, int detail,
                        AdjustmentPreview preview, int lookOptions) {
        if (preset < 0 || preset >= NAMES.length) throw new IllegalArgumentException("Unknown filter");
        // Skin evidence is available before B&W, grayscale or invert discard the original color.
        Bitmap cleaned = preset != 3 && ProScanOptions.removeFingers(preset, lookOptions)
                ? ScanRust.removeFingersCopy(image) : null;
        if (cleaned == null) return applyLook(image, preset, brightness, contrast, detail, preview, lookOptions);
        try {
            Bitmap result = applyLook(cleaned, preset, brightness, contrast, detail, preview, lookOptions);
            if (result == cleaned) cleaned = null;
            return result;
        } finally {
            if (cleaned != null) cleaned.recycle();
        }
    }

    /** Portable Pro Scan greys the colour noise of shadowed paper (#1054) unless Scanner testing turns it off. */
    static boolean shadowGrey() {
        return app == null || ProScanFinishOption.shadowGrey(app);
    }

    /** Pro Scan's light step keeps printed fills grey (#1112) unless Scanner testing turns it off. */
    static boolean printedFills() {
        return app == null || ProScanFinishOption.printedFills(app);
    }

    /** Pro Scan's light step takes a flash's glare away (#1112) unless Scanner testing turns it off. */
    static boolean flashGlare() {
        return app == null || ProScanFinishOption.flashGlare(app);
    }

    /** White paper and darker print after Pro Scan (#1041), when Scanner testing leaves it on. */
    static Bitmap finishProScan(Bitmap image) {
        // The network's pages are finished already: the curve would thicken fine strokes and grey colour.
        if (app == null || !ProScanFinish.on(app) || ScanRust.getProScanNetwork()) return image;
        long started = android.os.SystemClock.uptimeMillis();
        // A copy is made only for a bitmap that cannot be changed; the caller still owns the original.
        int radius = ProScanFinishOption.sharpen(app)
                ? ProScanFinish.sharpRadius(image.getWidth(), image.getHeight()) : 0;
        Bitmap out = ProScanFinish.apply(image, radius);
        if ((long) out.getWidth() * out.getHeight() >= 1_000_000L)
            ProScanFinishOption.applied(android.os.SystemClock.uptimeMillis() - started, out.getWidth(), out.getHeight(), radius);
        return out;
    }

    /** Remove Shadows keeps a softer white where the page was lit (#1114) unless Scanner testing turns it off. */
    static boolean shadowsSoftWhite() {
        return app == null || RemoveShadowsOption.softWhite(app);
    }

    private static Bitmap applyLook(Bitmap image, int preset, int brightness, int contrast, int detail,
                                    AdjustmentPreview preview, int lookOptions) {
        // Pro Scan, Color Boost and the others run networks that Rust finds only once prepared (#1080)
        if (app != null) ScanRust.prepareModels(app);
        boolean packed = preview != null && preview.packed();
        if (packed) PageAdjustments.quantizePreview(image);
        switch (preset) {
            case 0: break;
            case 1: case 4: case 5: case 6: case 8:
                ScanRust.apply(image, preset);
                break;
            case 2:
                image = applyColorBoost(image, colorBoostSelector(fastestCpuKHz()));
                break;
            case 3:
                // Pro Scan is PdfCraft's own network on every device: an imported scanner pack
                // no longer takes part in it.
                ScanRust.applyProScan(image, ProScanOptions.removeFingers(preset, lookOptions), shadowGrey(), printedFills(), flashGlare());
                image = finishProScan(image);
                break;
            case REMOVE_WATERMARK:
                ScanRust.applyRemoveWatermark(image);
                break;
            case 7:
                // PdfCraft's own Remove Shadows: an imported scanner pack no longer takes part in it.
                ScanRust.applyRemoveShadows(image, shadowsSoftWhite());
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
