package io.github.artcraftandroid.pdfcraft.scanner;

import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import java.util.function.IntConsumer;

/**
 * Moving between pages in the scanner's page editor by swiping (#1208). The page follows the
 * finger while it is dragged sideways, then slides off and the neighbour slides in from the other
 * side, or springs back when the swipe was short. The way forward follows the layout direction: a
 * swipe to the left goes forward in left-to-right languages and a swipe to the right goes forward
 * in Arabic, as the ‹ › buttons and the screen moves already do.
 */
final class PageSwipe implements View.OnTouchListener {
  /** Pages before the one shown, and pages in all. */
  private final int index;
  private final int count;
  private final IntConsumer go;
  /** Called with the side (-1 left, 1 right) the next page should slide in from. */
  private final IntConsumer enterFrom;
  /** Whether the page follows the finger (ScanLab `pageDrag`); off, it changes at once on release. */
  private final boolean follow;

  private final int slop;
  private final int minFling;
  private final float minTravel;
  private VelocityTracker velocity;
  private float downX;
  private float downY;
  private boolean dragging;
  private boolean gone;

  PageSwipe(View view, int index, int count, boolean follow, IntConsumer enterFrom, IntConsumer go) {
    this.follow = follow;
    this.index = index;
    this.count = count;
    this.go = go;
    this.enterFrom = enterFrom;
    ViewConfiguration c = ViewConfiguration.get(view.getContext());
    slop = c.getScaledTouchSlop();
    minFling = c.getScaledMinimumFlingVelocity() * 4;
    minTravel = 24 * view.getResources().getDisplayMetrics().density;
  }

  /**
   * Which page a swipe moves to: +1 the next page, -1 the previous one, 0 stay. [dx] is how far the
   * finger went (pixels, right is positive), [vx] its speed at lift (pixels a second), [width] the
   * page's width. A swipe goes on past a third of the width, or when it is quick and went at least
   * [minTravel] the same way.
   */
  static int step(float dx, float vx, float width, boolean rtl, float minTravel, float minFling) {
    boolean far = Math.abs(dx) > width / 3f;
    boolean flung = Math.abs(vx) > minFling && Math.abs(dx) > minTravel && Math.signum(vx) == Math.signum(dx);
    if (!far && !flung) return 0;
    int toLeft = dx < 0 ? 1 : -1;
    return rtl ? -toLeft : toLeft;
  }

  /** Whether page [index] + [step] is a page of [count]. */
  static boolean exists(int index, int step, int count) {
    int to = index + step;
    return step != 0 && to >= 0 && to < count;
  }

  /** How far the page moves for a drag of [dx] toward a side with no page: a third, as a stretch. */
  static float resisted(float dx, boolean pageThatWay) {
    return pageThatWay ? dx : dx / 3f;
  }

  private boolean rtl(View v) {
    return v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
  }

  @Override
  public boolean onTouch(View v, MotionEvent e) {
    if (gone) return true;
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        downX = e.getRawX();
        downY = e.getRawY();
        dragging = false;
        if (velocity != null) velocity.recycle();
        velocity = VelocityTracker.obtain();
        velocity.addMovement(e);
        v.animate().cancel();
        return true;
      case MotionEvent.ACTION_MOVE: {
        if (velocity != null) velocity.addMovement(e);
        float dx = e.getRawX() - downX;
        float dy = e.getRawY() - downY;
        if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > 1.4f * Math.abs(dy)) {
          dragging = true;
          if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (dragging && follow) {
          int toLeft = dx < 0 ? 1 : -1;
          int s = rtl(v) ? -toLeft : toLeft;
          v.setTranslationX(resisted(dx, exists(index, s, count)));
        }
        return true;
      }
      case MotionEvent.ACTION_UP: {
        float dx = e.getRawX() - downX;
        float vx = 0;
        if (velocity != null) {
          velocity.addMovement(e);
          velocity.computeCurrentVelocity(1000);
          vx = velocity.getXVelocity();
        }
        release();
        int s = dragging ? step(dx, vx, v.getWidth(), rtl(v), minTravel, minFling) : 0;
        if (exists(index, s, count) && !follow) {
          gone = true;
          go.accept(index + s);
        } else if (exists(index, s, count)) {
          gone = true;
          float off = dx < 0 ? -v.getWidth() : v.getWidth();
          enterFrom.accept(dx < 0 ? 1 : -1);
          v.animate().translationX(off).setDuration(140).withEndAction(() -> go.accept(index + s)).start();
        } else settle(v);
        dragging = false;
        return true;
      }
      case MotionEvent.ACTION_CANCEL:
        release();
        dragging = false;
        settle(v);
        return true;
      default:
        return true;
    }
  }

  private void release() {
    if (velocity != null) {
      velocity.recycle();
      velocity = null;
    }
  }

  private static void settle(View v) {
    if (v.getTranslationX() != 0f) v.animate().translationX(0f).setDuration(160).start();
  }

  /**
   * Slides [v] in from [side] (-1 left, 1 right) on its first frame, for the page a swipe moved
   * to. Nothing for side 0.
   */
  static void enter(View v, int side) {
    if (side == 0) return;
    v.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
      @Override
      public boolean onPreDraw() {
        v.getViewTreeObserver().removeOnPreDrawListener(this);
        v.setTranslationX(side * (float) v.getWidth());
        v.animate().translationX(0f).setDuration(160).start();
        return true;
      }
    });
  }
}
