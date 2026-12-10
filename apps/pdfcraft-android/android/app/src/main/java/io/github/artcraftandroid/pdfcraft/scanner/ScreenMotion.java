package io.github.artcraftandroid.pdfcraft.scanner;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;

/**
 * How the scanner moves from one screen to the next (#1061). Each screen is built in code and
 * handed to {@link ScanActivity#setContentView}; before this every hand-over cut straight to the
 * new screen. Rebuilding the same screen (a tick, a slider, a new look) still swaps at once.
 */
final class ScreenMotion {
  static final int NONE = 0, FORWARD = 1, BACK = 2, NEXT_PAGE = 3, PREVIOUS_PAGE = 4, FADE = 5;
  static final long MOVE_MS = 220, FADE_MS = 150;

  private ScreenMotion() {}

  /**
   * The movement from the screen [fromKey] (at [fromDepth], showing page [fromPage], -1 for none)
   * to [toKey]. A null key is a screen nobody named (a blank frame, the capture preview): no movement.
   */
  static int between(String fromKey, int fromDepth, int fromPage, String toKey, int toDepth, int toPage) {
    if (fromKey == null || toKey == null) return NONE;
    if (fromKey.equals(toKey)) {
      if (fromPage < 0 || toPage < 0 || fromPage == toPage) return NONE;
      return toPage > fromPage ? NEXT_PAGE : PREVIOUS_PAGE;
    }
    if (toDepth > fromDepth) return FORWARD;
    if (toDepth < fromDepth) return BACK;
    return FADE;
  }

  /** Whether the phone runs animations at all (Developer options or Remove animations can stop them). */
  static boolean enabled() {
    return ValueAnimator.areAnimatorsEnabled();
  }

  /** The window's one content view; screens come and go inside it. Input waits while one moves. */
  static final class Host extends FrameLayout {
    private static final Interpolator EASE = new DecelerateInterpolator(1.6f);
    private boolean moving;
    private int frames;

    /** Told when a movement ends: its kind, its time from start to end and the frames drawn. */
    interface Moved {
      void moved(int motion, long ms, long plannedMs, int frames);
    }

    Moved onMoved;

    Host(Context context) {
      super(context);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
      return moving || super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
      return moving || super.onTouchEvent(event);
    }

    @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
      if (moving) frames++;
      super.dispatchDraw(canvas);
    }

    /** Show [next] in place of [old] (null at first) with [motion]. */
    void show(View next, View old, int motion) {
      settle(old);
      LayoutParams fill = new LayoutParams(-1, -1);
      if (old == null || motion == NONE || getWidth() == 0) {
        removeAllViews();
        addView(next, fill);
        moving = false;
        return;
      }
      moving = true;
      frames = 0;
      long started = android.os.SystemClock.uptimeMillis();
      long planned = motion == FADE ? FADE_MS : MOVE_MS;
      // deeper screens come in from the end side: the right, or the left in Arabic
      int end = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -1 : 1;
      float width = getWidth();
      Runnable done = () -> {
        if (old.getParent() == this) removeView(old);
        moving = false;
        if (onMoved != null) onMoved.moved(motion, android.os.SystemClock.uptimeMillis() - started, planned, frames);
      };
      switch (motion) {
        case BACK:
          addView(next, 0, fill);
          next.setTranslationX(-end * width * 0.03f);
          next.animate().translationX(0f).setDuration(MOVE_MS).setInterpolator(EASE);
          old.animate().alpha(0f).translationX(end * width * 0.08f)
              .setDuration(MOVE_MS).setInterpolator(EASE).withEndAction(done);
          break;
        case NEXT_PAGE:
        case PREVIOUS_PAGE:
          // as the swipe goes: the next page comes from the right whatever the language
          float side = motion == NEXT_PAGE ? 1f : -1f;
          addView(next, fill);
          next.setAlpha(0f);
          next.setTranslationX(side * width * 0.2f);
          old.animate().translationX(-side * width * 0.06f).setDuration(MOVE_MS).setInterpolator(EASE);
          next.animate().alpha(1f).translationX(0f).setDuration(MOVE_MS).setInterpolator(EASE).withEndAction(done);
          break;
        case FADE:
          addView(next, fill);
          next.setAlpha(0f);
          next.animate().alpha(1f).setDuration(FADE_MS).withEndAction(done);
          break;
        default: // FORWARD
          addView(next, fill);
          next.setAlpha(0f);
          next.setTranslationX(end * width * 0.08f);
          old.animate().translationX(-end * width * 0.03f).setDuration(MOVE_MS).setInterpolator(EASE);
          next.animate().alpha(1f).translationX(0f).setDuration(MOVE_MS).setInterpolator(EASE).withEndAction(done);
          break;
      }
    }

    /** Finish any movement still running at once, leaving [keep] alone in place. */
    private void settle(View keep) {
      for (int i = getChildCount() - 1; i >= 0; i--) {
        View child = getChildAt(i);
        child.animate().setListener(null).cancel();
        child.setAlpha(1f);
        child.setTranslationX(0f);
        if (child != keep) removeViewAt(i);
      }
      moving = false;
    }
  }
}
