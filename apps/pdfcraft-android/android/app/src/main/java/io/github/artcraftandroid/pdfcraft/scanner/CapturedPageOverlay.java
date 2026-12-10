package io.github.artcraftandroid.pdfcraft.scanner;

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
    private static final long DROP_START_MS = 145;
    private static final long FILTER_REVEAL_START_MS = 28;
    private static final long FILTER_REVEAL_MS = 118;
    private final Bitmap crop, filtered;
    private final float[] guide;
    private final boolean batch;
    private final boolean standardScanMode;
    private final View thumbnailTarget;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF paper = new RectF(), frame = new RectF(), thumbnail = new RectF();
    private long started;
    private boolean thumbnailResolved, animationLocked;

    CapturedPageOverlay(Context context, Bitmap crop, Bitmap filtered, float[] guide, boolean batch,
            boolean standardScanMode, View thumbnailTarget) {
        super(context);
        this.crop = crop;
        this.filtered = filtered;
        this.guide = guide;
        this.batch = batch;
        this.standardScanMode = standardScanMode;
        this.thumbnailTarget = thumbnailTarget;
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

    /** Ease out quickly so the captured page begins moving as soon as the short reveal ends. */
    private static float dropProgress(float t) {
        t = Math.max(0f, Math.min(1f, t));
        float remaining = 1f - t;
        return 1f - remaining * remaining * remaining;
    }

    private boolean resolveThumbnail() {
        if (thumbnailResolved) return true;
        if (thumbnailTarget == null || thumbnailTarget.getVisibility() != VISIBLE
                || thumbnailTarget.getWidth() <= 0 || thumbnailTarget.getHeight() <= 0) return false;
        int[] overlayLocation = new int[2];
        int[] targetLocation = new int[2];
        getLocationInWindow(overlayLocation);
        thumbnailTarget.getLocationInWindow(targetLocation);
        float left = targetLocation[0] - overlayLocation[0];
        float top = targetLocation[1] - overlayLocation[1];
        float scale = Math.min(thumbnailTarget.getWidth() / (float) crop.getWidth(),
                thumbnailTarget.getHeight() / (float) crop.getHeight());
        float width = crop.getWidth() * scale;
        float height = crop.getHeight() * scale;
        thumbnail.set(left + (thumbnailTarget.getWidth() - width) * .5f,
                top + (thumbnailTarget.getHeight() - height) * .5f,
                left + (thumbnailTarget.getWidth() + width) * .5f,
                top + (thumbnailTarget.getHeight() + height) * .5f);
        thumbnailResolved = true;
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        if (started == 0) started = SystemClock.uptimeMillis();
        float elapsed = SystemClock.uptimeMillis() - started;
        if (standardScanMode && !animationLocked && elapsed < DROP_START_MS) resolveThumbnail();
        float slide = standardScanMode
                ? dropProgress((elapsed - DROP_START_MS) / (DURATION - DROP_START_MS))
                : progress((elapsed - 315f) / (DURATION - 315f));
        if (standardScanMode && elapsed >= DROP_START_MS) animationLocked = true;
        float density = getResources().getDisplayMetrics().density;
        float endX;
        float endY;
        float endHalfW;
        float endHalfH;
        if (!standardScanMode) {
            endX = !batch ? getWidth() / 2f : getLayoutDirection() == LAYOUT_DIRECTION_RTL
                    ? 55f * density : getWidth() - 55f * density;
            endY = batch ? getHeight() - 66f * density : getHeight();
            endHalfW = paper.width() * .07f;
            endHalfH = paper.height() * .07f;
        } else if (batch && thumbnailResolved) {
            endX = thumbnail.centerX();
            endY = thumbnail.centerY();
            endHalfW = thumbnail.width() * .5f;
            endHalfH = thumbnail.height() * .5f;
        } else if (batch) {
            endX = getLayoutDirection() == LAYOUT_DIRECTION_RTL
                    ? 55f * density : getWidth() - 55f * density;
            endY = getHeight() - 69f * density;
            endHalfW = paper.width() * .07f;
            endHalfH = paper.height() * .07f;
        } else {
            // Single capture drops straight down from the crop's actual on-screen position.
            endX = paper.centerX();
            endHalfW = paper.width() * .07f;
            endHalfH = paper.height() * .07f;
            endY = getHeight() + endHalfH;
        }
        float cx = paper.centerX() + (endX - paper.centerX()) * slide;
        float cy = paper.centerY() + (endY - paper.centerY()) * slide;
        float halfW = paper.width() * .5f + (endHalfW - paper.width() * .5f) * slide;
        float halfH = paper.height() * .5f + (endHalfH - paper.height() * .5f) * slide;
        frame.set(cx-halfW,cy-halfH,cx+halfW,cy+halfH);
        float fade = standardScanMode
                ? progress((elapsed - (DURATION - 70f)) / 70f)
                : progress((slide - .68f) / .32f);
        int alpha = Math.round(255 * (1f - fade));
        paint.setAlpha(alpha);
        canvas.drawBitmap(crop, null, frame, paint);
        if (filtered != null && filtered != crop) {
            int save = canvas.save();
            canvas.clipRect(frame.left,frame.top,frame.right,
                    frame.top + frame.height() * (standardScanMode
                            ? progress((elapsed - FILTER_REVEAL_START_MS) / (float) FILTER_REVEAL_MS)
                            : progress((elapsed - 70f) / 205f)));
            canvas.drawBitmap(filtered, null, frame, paint);
            canvas.restoreToCount(save);
        }
        if (elapsed < DURATION) postInvalidateOnAnimation();
    }
}
