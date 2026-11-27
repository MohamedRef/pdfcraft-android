package org.folioscan.mobile;

import android.graphics.Bitmap;
import java.io.ByteArrayOutputStream;

/** JPEG encoder used by the local scanner and PDF export. Tables use natural DCT order. */
final class LearnedJpeg {
    private static volatile boolean nativeEncoderMissing;
    private LearnedJpeg() {}

    static byte[] encode(Bitmap image, int quality, int[] lumaBase, int[] chromaBase) {
        return encode(image, quality, lumaBase, chromaBase, false);
    }

    static byte[] encode(Bitmap image, int quality, int[] lumaBase, int[] chromaBase, boolean optimizeCoefficients) {
        if ((lumaBase == null) != (chromaBase == null) || (lumaBase != null &&
                (lumaBase.length != 64 || chromaBase.length != 64)))
            throw new IllegalArgumentException("Two complete JPEG tables are required");
        if (quality < 1 || quality > 100) throw new IllegalArgumentException("Invalid JPEG quality");
        if (!nativeEncoderMissing) {
            try {
                ProCpu.ensureLoaded();
                return encodeRgb(image, quality, lumaBase, chromaBase, optimizeCoefficients);
            } catch (UnsatisfiedLinkError | NoClassDefFoundError missingNative) {
                nativeEncoderMissing = true;
            }
        }
        if (lumaBase != null) return FolioRust.encodePageJpeg(image, quality, optimizeCoefficients);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!image.compress(Bitmap.CompressFormat.JPEG, quality, out))
            throw new IllegalStateException("Cannot encode scanned page");
        return out.toByteArray();
    }

    private static native byte[] encodeRgb(Bitmap image, int quality, int[] lumaBase, int[] chromaBase, boolean optimizeCoefficients);
}
