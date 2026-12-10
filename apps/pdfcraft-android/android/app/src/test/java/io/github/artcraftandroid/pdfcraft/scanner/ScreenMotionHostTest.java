package io.github.artcraftandroid.pdfcraft.scanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The scanner's screen host (#1061): one screen stays once a movement ends, touches wait meanwhile. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class)
public class ScreenMotionHostTest {
  private ScreenMotion.Host host() {
    android.app.Activity activity = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup().get();
    ScreenMotion.Host host = new ScreenMotion.Host(activity);
    activity.setContentView(host);
    host.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
    host.layout(0, 0, 1080, 1920);
    return host;
  }

  private static boolean touchTaken(ScreenMotion.Host host) {
    long t = SystemClock.uptimeMillis();
    MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 10f, 10f, 0);
    try {
      return host.onInterceptTouchEvent(down);
    } finally {
      down.recycle();
    }
  }

  private static void finish() {
    org.robolectric.shadows.ShadowLooper.idleMainLooper(ScreenMotion.MOVE_MS + 200, java.util.concurrent.TimeUnit.MILLISECONDS);
  }

  @Test public void eachMovementEndsWithTheNewScreenAloneInPlace() {
    for (int motion : new int[] {ScreenMotion.FORWARD, ScreenMotion.BACK, ScreenMotion.NEXT_PAGE,
        ScreenMotion.PREVIOUS_PAGE, ScreenMotion.FADE}) {
      ScreenMotion.Host host = host();
      View first = new View(host.getContext()), second = new View(host.getContext());
      int[] told = {-1};
      host.onMoved = (kind, ms, planned, frames) -> told[0] = kind;
      host.show(first, null, ScreenMotion.NONE);
      assertEquals(1, host.getChildCount());
      host.show(second, first, motion);
      assertEquals("both while moving", 2, host.getChildCount());
      assertTrue("touches wait while moving", touchTaken(host));
      finish();
      assertEquals(1, host.getChildCount());
      assertSame(second, host.getChildAt(0));
      assertEquals(1f, second.getAlpha(), 0f);
      assertEquals(0f, second.getTranslationX(), 0f);
      assertFalse(touchTaken(host));
      assertEquals(motion, told[0]);
    }
  }

  @Test public void aScreenArrivingMidMoveFinishesTheOldMoveAtOnce() {
    ScreenMotion.Host host = host();
    View a = new View(host.getContext()), b = new View(host.getContext()), c = new View(host.getContext());
    host.show(a, null, ScreenMotion.NONE);
    host.show(b, a, ScreenMotion.FORWARD);
    host.show(c, b, ScreenMotion.NONE);
    assertEquals(1, host.getChildCount());
    assertSame(c, host.getChildAt(0));
    assertFalse(touchTaken(host));
  }

  @Test public void aRebuildSwapsAtOnce() {
    ScreenMotion.Host host = host();
    View a = new View(host.getContext()), b = new View(host.getContext());
    host.show(a, null, ScreenMotion.NONE);
    host.show(b, a, ScreenMotion.NONE);
    assertEquals(1, host.getChildCount());
    assertSame(b, host.getChildAt(0));
  }
}
