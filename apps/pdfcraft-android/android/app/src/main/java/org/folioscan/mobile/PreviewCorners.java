package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import io.github.artcraftandroid.pdfcraft.core.ScanBorderSearch;
import java.util.Arrays;
import java.util.List;

/** Run the page model on the region selected from the previous seven observations. */
final class PreviewCorners {
    private ScanBorderSearch regions;

    float[] detect(Context context, Bitmap frame, int logicalWidth, int logicalHeight) {
        int width = frame.getWidth();
        int height = frame.getHeight();
        if (regions == null) regions = new ScanBorderSearch();
        List<Integer> region = regions.begin(width, height, logicalWidth, logicalHeight);
        int left = region.get(0);
        int top = region.get(1);
        Bitmap crop = Bitmap.createBitmap(frame, left, top, region.get(2) - left, region.get(3) - top);
        int[] points;
        try {
            points = LearnedCorners.preview(context, crop);
        } finally {
            if (crop != frame) crop.recycle();
        }
        if (points == null) return null;
        for (int i = 0; i < points.length; i += 2) {
            points[i] += left;
            points[i + 1] += top;
        }
        regions.found(Arrays.asList(points[0], points[1], points[2], points[3], points[4], points[5], points[6], points[7]));
        BorderGeometry.adjust(points, 0f);
        // Keep the model's search window on the whole stack so both paper edges stay observable.
        float[] parent = BorderGeometry.scanBounds(points, width, height);
        float[] front = LearnedCorners.frontPage(context, frame, parent);
        return front == null ? parent : front;
    }
}
