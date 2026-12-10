package io.github.artcraftandroid.pdfcraft.scanner;

/** Pixel budgets for the transient, rectified page shown between capture and editing. */
final class CapturePreviewSize {
    private static final int MAX_CARD_PIXELS = 1_600_000;
    private static final int MAX_SOURCE_PIXELS = 4_000_000;
    final int sourceLongEdge, cropLongEdge;

    private CapturePreviewSize(int sourceLongEdge, int cropLongEdge) {
        this.sourceLongEdge = sourceLongEdge;
        this.cropLongEdge = cropLongEdge;
    }

    static CapturePreviewSize fit(int sourceWidth, int sourceHeight, int cropWidth, int cropHeight,
            int viewportWidth, int viewportHeight) {
        double fit = Math.min(viewportWidth / (double) cropWidth, viewportHeight / (double) cropHeight);
        double cardScale = Math.min(fit, Math.sqrt(MAX_CARD_PIXELS / ((double) cropWidth * cropHeight)));
        double sourceScale = Math.min(cardScale, Math.sqrt(MAX_SOURCE_PIXELS / ((double) sourceWidth * sourceHeight)));
        return new CapturePreviewSize(longEdge(sourceWidth, sourceHeight, sourceScale),
                longEdge(cropWidth, cropHeight, sourceScale));
    }

    private static int longEdge(int width, int height, double scale) {
        return Math.max(1, (int) Math.floor(Math.max(width, height) * scale));
    }
}
