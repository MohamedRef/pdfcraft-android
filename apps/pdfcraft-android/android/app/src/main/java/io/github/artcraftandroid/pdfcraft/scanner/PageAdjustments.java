package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;

final class PageAdjustments {
    private PageAdjustments() {}

    static void apply(Bitmap page, int brightness, int contrast, int detail, boolean packed) {
        ScanRust.adjust(page, brightness, contrast, detail, packed, false);
    }

    static void quantizePreview(Bitmap image) {
        ScanRust.adjust(image, 0, 0, 100, true, true);
    }
}
