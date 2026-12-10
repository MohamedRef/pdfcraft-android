package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;
import java.io.ByteArrayOutputStream;

/** JPEG encoding for the scanner and PDF export, done by the engine (#873). Tables use natural DCT order. */
final class LearnedJpeg {
    private LearnedJpeg() {}

    static byte[] encode(Bitmap image, int quality, int[] lumaBase, int[] chromaBase) {
        return encode(image, quality, lumaBase, chromaBase, false);
    }

    static byte[] encode(Bitmap image, int quality, int[] lumaBase, int[] chromaBase, boolean optimizeCoefficients) {
        if ((lumaBase == null) != (chromaBase == null) || (lumaBase != null &&
                (lumaBase.length != 64 || chromaBase.length != 64)))
            throw new IllegalArgumentException("Two complete JPEG tables are required");
        if (quality < 1 || quality > 100) throw new IllegalArgumentException("Invalid JPEG quality");
        if (lumaBase != null) return ScanRust.encodePageJpeg(image, quality, optimizeCoefficients);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!image.compress(Bitmap.CompressFormat.JPEG, quality, out))
            throw new IllegalStateException("Cannot encode scanned page");
        return out.toByteArray();
    }
}
