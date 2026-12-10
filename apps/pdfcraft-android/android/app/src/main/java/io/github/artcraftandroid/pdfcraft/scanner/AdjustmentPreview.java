package io.github.artcraftandroid.pdfcraft.scanner;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.DisplayMetrics;
import java.io.File;

/** Decoder settings of the two JPEG adjustment panels. A new instance belongs to one preview. */
final class AdjustmentPreview {
    private static boolean defaultPacked;
    final boolean multiPage;
    private final int minSide;
    private final long pixelBudget;
    private boolean packed;

    static void initialize(Context app) {
        ActivityManager manager = app.getSystemService(ActivityManager.class);
        if (manager == null) return;
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);
        long minimum = 48L * 1024 * 1024;
        defaultPacked = memory.availMem < minimum || Runtime.getRuntime().maxMemory() < minimum;
    }

    AdjustmentPreview(Context context, boolean multiPage) {
        this.multiPage = multiPage;
        packed = defaultPacked;
        DisplayMetrics display = context.getResources().getDisplayMetrics();
        minSide = Math.max(960, Math.min(display.widthPixels, display.heightPixels));
        pixelBudget = multiPage ? (long) display.widthPixels * display.heightPixels
                : (long) minSide * Math.max(1280, Math.max(display.widthPixels, display.heightPixels));
    }

    boolean packed() { return packed; }

    int sample(int width, int height) {
        return sample(width, height, pixelBudget);
    }

    private int sample(int width, int height, long budget) {
        double areaRatio = Math.sqrt((double) width * height / Math.max(1, budget));
        float shortRatio = (float)((double) Math.min(width, height) / minSide);
        int lower = (int)Math.ceil(areaRatio);
        int upper = Math.min(width, height) / minSide;
        if (upper == 0 && (float) areaRatio >= .7f && shortRatio <= .3f) return 2;
        int requested = Math.max(lower, upper);
        if (requested > 8) return (requested + 7) / 8 * 8;
        int result = 1;
        while (result < requested) result *= 2;
        return result;
    }

    Bitmap decode(File file, boolean fallback) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        if (bounds.outWidth < 1 || bounds.outHeight < 1) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        long budget = fallback ? (long) (pixelBudget * .8 * .8) : pixelBudget;
        options.inSampleSize = sample(bounds.outWidth, bounds.outHeight, budget);
        options.inPreferredConfig = fallback || packed ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
        options.inMutable = true;
        try {
            Bitmap out = BitmapFactory.decodeFile(file.getPath(), options);
            if (out != null) packed = out.getConfig() == Bitmap.Config.RGB_565;
            return out;
        } catch (OutOfMemoryError cannotDecode) {
            // The original helper returns an empty result so the panel can retry a smaller source.
            return null;
        }
    }
}
