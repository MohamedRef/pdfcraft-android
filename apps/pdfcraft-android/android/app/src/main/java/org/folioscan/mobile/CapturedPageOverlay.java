package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** Display the captured crop, reveal its selected treatment and send it to the page tray. */
final class CapturedPageOverlay extends View {
    static final long DURATION = 620;
    private final Bitmap crop, filtered;
    private final float[] guide;
    private final boolean batch;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF paper = new RectF(), frame = new RectF();
    private long started;

    CapturedPageOverlay(Context context, Bitmap crop, Bitmap filtered, float[] guide, boolean batch) {
        super(context);
        this.crop = crop;
        this.filtered = filtered;
        this.guide = guide;
        this.batch = batch;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        paper.set(w * .12f, h * .14f, w * .88f, h * .82f);
        if (guide != null && guide.length == 8) {
            RectF bounds = new RectF(guide[0] * w, guide[1] * h, guide[0] * w, guide[1] * h);
            for (int i = 2; i < 8; i += 2) bounds.union(guide[i] * w, guide[i + 1] * h);
            if (bounds.intersect(0, 0, w, h) && !bounds.isEmpty()) paper.set(bounds);
        }
        float scale = .84f * Math.min(paper.width() / crop.getWidth(), paper.height() / crop.getHeight());
        paper.inset((paper.width() - crop.getWidth() * scale) / 2,
                (paper.height() - crop.getHeight() * scale) / 2);
    }

    private static float progress(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (started == 0) started = SystemClock.uptimeMillis();
        float elapsed = SystemClock.uptimeMillis() - started;
        float slide = progress((elapsed - 315) / (DURATION - 315));
        float density = getResources().getDisplayMetrics().density;
        float endX = !batch ? getWidth() / 2f : getLayoutDirection() == LAYOUT_DIRECTION_RTL
                ? 55f * density : getWidth() - 55f * density;
        float endY = batch ? getHeight() - 66f * density : getHeight();
        float cx = paper.centerX() + (endX - paper.centerX()) * slide;
        float cy = paper.centerY() + (endY - paper.centerY()) * slide;
        float halfW = paper.width() * .5f * (1 - .86f * slide);
        float halfH = paper.height() * .5f * (1 - .86f * slide);
        frame.set(cx-halfW,cy-halfH,cx+halfW,cy+halfH);
        int alpha = Math.round(255 * (1 - progress((slide - .68f) / .32f)));
        paint.setAlpha(alpha);
        canvas.drawBitmap(crop, null, frame, paint);
        if (filtered != null && filtered != crop) {
            int save = canvas.save();
            canvas.clipRect(frame.left,frame.top,frame.right,
                    frame.top + frame.height() * progress((elapsed - 70) / 205f));
            canvas.drawBitmap(filtered, null, frame, paint);
            canvas.restoreToCount(save);
        }
        if (elapsed < DURATION) postInvalidateOnAnimation();
    }
}
