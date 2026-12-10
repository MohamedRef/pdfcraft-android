package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.ImageView;
import android.widget.Magnifier;

final class CropView extends ImageView {
  static final int TEAL = 0xff00b796;
  final Bitmap bitmap;
  float[] q;
  int drag = -1;
  float previousX, previousY;
  final Magnifier magnifier;
  final RectF bounds = new RectF();
  private final RectF pill = new RectF();
  private final Path outline = new Path();
  final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
  final float density;
  /** Batch Edit (#824): a horizontal swipe away from the handles moves to the next (+1) or previous (-1) page. */
  java.util.function.IntConsumer onSwipe;
  private boolean swiping;
  private float swipeX, swipeY;

  CropView(Context c, Bitmap b, float[] coords) {
    super(c);
    magnifier = new Magnifier(this);
    bitmap = b;
    q = coords;
    density = getResources().getDisplayMetrics().density;
    int padding = Math.round(22 * density);
    setPadding(padding, padding, padding, padding);
    setBackgroundColor(Color.BLACK);
    setScaleType(ScaleType.FIT_CENTER);
    setImageBitmap(b);
    setContentDescription(getContext().getString(R.string.scan_caption_crop_corners_or_edges_drag_a_handle_to_adjust_the_page));
  }

  float x(int i) {
    return bounds.left + q[2 * i] * bounds.width();
  }

  float y(int i) {
    return bounds.top + q[2 * i + 1] * bounds.height();
  }

  float handleX(int i) {
    return i < 4 ? x(i) : (x(i - 4) + x((i - 3) % 4)) / 2;
  }

  float handleY(int i) {
    return i < 4 ? y(i) : (y(i - 4) + y((i - 3) % 4)) / 2;
  }

  protected void onDraw(Canvas c) {
    super.onDraw(c);
    bounds.set(0, 0, getDrawable().getIntrinsicWidth(), getDrawable().getIntrinsicHeight());
    getImageMatrix().mapRect(bounds);
    bounds.offset(getPaddingLeft(), getPaddingTop());
    outline.rewind();
    for (int i = 0; i < 4; i++) {
      if (i == 0) outline.moveTo(x(i), y(i));
      else outline.lineTo(x(i), y(i));
    }
    outline.close();
    c.save();
    c.clipRect(bounds);
    c.clipOutPath(outline);
    c.drawColor(0x66000000);
    c.restore();
    pen.setStyle(Paint.Style.STROKE);
    pen.setStrokeWidth(2 * density);
    pen.setColor(TEAL);
    c.drawPath(outline, pen);
    for (int i = 0; i < 4; i++) {
      pen.setStyle(Paint.Style.FILL);
      pen.setColor(Color.WHITE);
      c.drawCircle(x(i), y(i), 6.7f * density, pen);
      pen.setColor(TEAL);
      pen.setStyle(Paint.Style.STROKE);
      c.drawCircle(x(i), y(i), 6.7f * density, pen);
      float cx = handleX(4 + i), cy = handleY(4 + i);
      float angle =
          (float) Math.toDegrees(Math.atan2(y((i + 1) % 4) - y(i), x((i + 1) % 4) - x(i)));
      c.save();
      c.rotate(angle, cx, cy);
      pill.set(cx - 13 * density, cy - 4.5f * density, cx + 13 * density, cy + 4.5f * density);
      pen.setStyle(Paint.Style.FILL);
      pen.setColor(Color.WHITE);
      c.drawRoundRect(pill, 5 * density, 5 * density, pen);
      pen.setStyle(Paint.Style.STROKE);
      pen.setColor(TEAL);
      c.drawRoundRect(pill, 5 * density, 5 * density, pen);
      c.restore();
    }
  }

  /** Read the on-screen selection back on the working image grid when the user confirms it. */
  float[] reviewedCorners(int imageWidth, int imageHeight) {
    if (getWidth() <= getPaddingLeft() + getPaddingRight() ||
        getHeight() <= getPaddingTop() + getPaddingBottom()) return q.clone();
    float scale = Math.min(3f, Math.min(
        (getWidth() - getPaddingLeft() - getPaddingRight()) / (float) imageWidth,
        (getHeight() - getPaddingTop() - getPaddingBottom()) / (float) imageHeight));
    Matrix display = new Matrix(), inverse = new Matrix();
    display.setScale(scale, scale);
    display.postTranslate((getWidth() - imageWidth * scale) * .5f,
                          (getHeight() - imageHeight * scale) * .5f);
    if (!display.invert(inverse)) return q.clone();
    float[] points = q.clone();
    for (int i = 0; i < points.length; i++) points[i] *= (i % 2 == 0 ? imageWidth : imageHeight);
    display.mapPoints(points);
    inverse.mapPoints(points);
    for (int i = 0; i < points.length; i++) {
      int dimension = i % 2 == 0 ? imageWidth : imageHeight;
      points[i] = clamp((int) points[i] / (float) dimension);
    }
    return Images.valid(points) ? points : q.clone();
  }

  static float clamp(float val) {
    return Math.max(0f, Math.min(1f, val));
  }

  public boolean onTouchEvent(MotionEvent e) {
    if (bounds.width() <= 0) return false;
    float x = e.getX(), y = e.getY();
    if (e.getAction() == MotionEvent.ACTION_DOWN) {
      double best = 40 * density;
      drag = -1;
      for (int i = 0; i < 8; i++) {
        double d = Math.hypot(x - handleX(i), y - handleY(i));
        if (d < best) {
          best = d;
          drag = i;
        }
      }
      previousX = x;
      previousY = y;
      swiping = drag < 0 && onSwipe != null;
      swipeX = x;
      swipeY = y;
      return drag >= 0 || swiping;
    }
    if (swiping) {
      if (e.getAction() == MotionEvent.ACTION_UP) {
        swiping = false;
        int step = swipeStep(x - swipeX, y - swipeY, density);
        if (step != 0) onSwipe.accept(step);
        else performClick();
      } else if (e.getAction() == MotionEvent.ACTION_CANCEL) swiping = false;
      return true;
    }
    if (drag >= 0 && e.getAction() == MotionEvent.ACTION_MOVE) {
      float[] next = q.clone();
      if (drag < 4) {
        next[drag * 2] = clamp((x - bounds.left) / bounds.width());
        next[drag * 2 + 1] = clamp((y - bounds.top) / bounds.height());
      } else {
        int a = drag - 4, b = (a + 1) % 4;
        float dx = (x - previousX) / bounds.width(), dy = (y - previousY) / bounds.height();
        dx =
            Math.max(-Math.min(q[2 * a], q[2 * b]), Math.min(1 - Math.max(q[2 * a], q[2 * b]), dx));
        dy =
            Math.max(
                -Math.min(q[2 * a + 1], q[2 * b + 1]),
                Math.min(1 - Math.max(q[2 * a + 1], q[2 * b + 1]), dy));
        next[2 * a] += dx;
        next[2 * b] += dx;
        next[2 * a + 1] += dy;
        next[2 * b + 1] += dy;
      }
      if (Images.valid(next)) q = next;
      previousX = x;
      previousY = y;
      magnifier.show(x, y);
      invalidate();
      return true;
    }
    if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
      drag = -1;
      magnifier.dismiss();
      performClick();
      return true;
    }
    return false;
  }

  /** +1 for a leftward swipe, -1 for a rightward one, 0 when the move is short or mostly vertical. */
  static int swipeStep(float dx, float dy, float density) {
    if (Math.abs(dx) < 48 * density || Math.abs(dx) < 1.4f * Math.abs(dy)) return 0;
    return dx < 0 ? 1 : -1;
  }

  protected void onDetachedFromWindow() {
    magnifier.dismiss();
    super.onDetachedFromWindow();
  }

  public boolean performClick() {
    super.performClick();
    return true;
  }
}
