package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Toast;

/**
 * The scanner's document title renames on a double tap, not a single one, so a stray touch
 * never opens the name box (#912). A single tap says how. Any click that is not a touch (TalkBack's
 * double tap, a keyboard's Enter, Switch Access, Voice Access) renames at once (#959).
 */
final class TitleRename {
  private TitleRename() {}

  static void attach(View title, Runnable rename) {
    Context context = title.getContext();
    GestureDetector detector =
        new GestureDetector(
            context,
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(MotionEvent e) {
                return true;
              }

              @Override
              public boolean onSingleTapConfirmed(MotionEvent e) {
                Toast.makeText(context, R.string.rename_open_hint, Toast.LENGTH_SHORT).show();
                return true;
              }

              @Override
              public boolean onDoubleTap(MotionEvent e) {
                rename.run();
                return true;
              }
            });
    // set while the touch listener's own performClick runs, so that click is told apart (#959)
    boolean[] fromTouch = {false};
    title.setOnTouchListener(
        (v, event) -> {
          if (touchExploring(context)) return false;
          boolean handled = detector.onTouchEvent(event);
          if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            fromTouch[0] = true;
            try {
              v.performClick();
            } finally {
              fromTouch[0] = false;
            }
          }
          return handled;
        });
    // TalkBack, a keyboard's Enter, Switch Access and Voice Access click without a touch: they
    // rename; the plain tap's click is left to the gesture detector above (#959)
    title.setOnClickListener(
        v -> {
          if (!fromTouch[0]) rename.run();
        });
    title.setFocusable(true);
  }

  private static boolean touchExploring(Context context) {
    AccessibilityManager am = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
    return am != null && am.isEnabled() && am.isTouchExplorationEnabled();
  }
}
