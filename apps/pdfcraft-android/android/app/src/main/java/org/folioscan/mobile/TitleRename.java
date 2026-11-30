package org.folioscan.mobile;

import io.github.artcraftandroid.pdfcraft.R;

import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Toast;

/**
 * The scanner's document title renames on a double tap, not a single one, so a stray touch
 * never opens the name box (#912). A single tap says how; with TalkBack on, its own double tap
 * (a click) renames, since TalkBack takes the screen's taps itself.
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
    title.setOnTouchListener(
        (v, event) -> {
          if (touchExploring(context)) return false;
          boolean handled = detector.onTouchEvent(event);
          if (event.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
          return handled;
        });
    // reached only by TalkBack (or a keyboard): the touch listener takes plain taps
    title.setOnClickListener(
        v -> {
          if (touchExploring(context)) rename.run();
        });
    title.setFocusable(true);
  }

  private static boolean touchExploring(Context context) {
    AccessibilityManager am = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
    return am != null && am.isEnabled() && am.isTouchExplorationEnabled();
  }
}
