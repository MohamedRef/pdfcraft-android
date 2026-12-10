package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/**
 * The grid's "page still being made" sign (#851): eight rounded spokes, the leading one darkest
 * and the rest fading, stepping round once a second. Drawn here rather than from an image, on a
 * small round backing so it reads on a white page in light and dark mode.
 */
final class SpokeSpinner extends View {
  private static final int SPOKES = 8;
  private static final long TURN_MS = 1000;
  private final Paint spoke = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint backing = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final int ink;

  SpokeSpinner(Context context, boolean dark) {
    super(context);
    ink = dark ? 0xffeeeeee : 0xff1c1c1e;
    backing.setColor(dark ? 0xcc2c2c2e : 0xccffffff);
    spoke.setStyle(Paint.Style.STROKE);
    spoke.setStrokeCap(Paint.Cap.ROUND);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  /** Spoke i's opacity when spoke `lead` is the darkest: 1, then fading to a quarter. */
  static float alpha(int i, int lead) {
    int behind = ((lead - i) % SPOKES + SPOKES) % SPOKES;
    return 1f - 0.75f * behind / (SPOKES - 1);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float size = Math.min(getWidth(), getHeight());
    if (size <= 0) return;
    float cx = getWidth() / 2f, cy = getHeight() / 2f, r = size / 2f;
    canvas.drawCircle(cx, cy, r, backing);
    float inner = r * 0.36f, outer = r * 0.78f;
    spoke.setStrokeWidth(r * 0.17f);
    int lead = (int) (SystemClock.uptimeMillis() % TURN_MS * SPOKES / TURN_MS);
    for (int i = 0; i < SPOKES; i++) {
      double angle = Math.toRadians(-90 + i * 360.0 / SPOKES);
      float dx = (float) Math.cos(angle), dy = (float) Math.sin(angle);
      spoke.setColor(ink);
      spoke.setAlpha(Math.round(255 * alpha(i, lead)));
      canvas.drawLine(cx + dx * inner, cy + dy * inner, cx + dx * outer, cy + dy * outer, spoke);
    }
    if (isAttachedToWindow() && getVisibility() == VISIBLE) postInvalidateDelayed(TURN_MS / SPOKES);
  }
}
