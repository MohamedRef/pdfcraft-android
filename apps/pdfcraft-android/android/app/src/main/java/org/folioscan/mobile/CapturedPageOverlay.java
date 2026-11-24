package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** Reveal the rectified still over the paper as the camera hands the capture to the editor. */
final class CapturedPageOverlay extends View {
    private final Bitmap page;
    private final float[] guide;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF target = new RectF();
    private final long started = SystemClock.uptimeMillis();

    CapturedPageOverlay(Context context, Bitmap page, float[] guide) {
        super(context);
        this.page = page;
        this.guide = guide;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        target.set(w * .1f, h * .15f, w * .9f, h * .85f);
        if (guide != null && guide.length == 8) {
            RectF bounds = new RectF(guide[0] * w, guide[1] * h, guide[0] * w, guide[1] * h);
            for (int i = 2; i < 8; i += 2) bounds.union(guide[i] * w, guide[i + 1] * h);
            if (bounds.intersect(0, 0, w, h) && !bounds.isEmpty()) target.set(bounds);
        }
        float scale = Math.min(target.width() / page.getWidth(), target.height() / page.getHeight());
        target.inset((target.width() - page.getWidth() * scale) / 2f,
                (target.height() - page.getHeight() * scale) / 2f);
    }

    @Override protected void onDraw(Canvas canvas) {
        float progress = Math.min(1f, (SystemClock.uptimeMillis() - started) / 160f);
        float edge = target.top + target.height() * progress;
        canvas.save();
        canvas.clipRect(target.left, target.top, target.right, edge);
        paint.setColor(0xffffffff);
        canvas.drawBitmap(page, null, target, paint);
        if (progress < 1f) {
            paint.setColor(0xff00ccbd);
            canvas.drawRect(target.left, edge - 2f * getResources().getDisplayMetrics().density, target.right, edge, paint);
            postInvalidateOnAnimation();
        }
        canvas.restore();
    }
}
