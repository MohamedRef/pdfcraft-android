package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.*;
import android.view.View;

final class UiIcon extends View {
  final String kind;
  private final Path stroke = new Path();
  final int ink;
  final boolean ring;
  final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

  UiIcon(Context c, String name, int color, boolean circle) {
    super(c);
    kind = name;
    ink = color;
    ring = circle;
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void path(Canvas c, float... pts) {
    stroke.rewind();
    stroke.moveTo(pts[0], pts[1]);
    for (int i = 2; i < pts.length; i += 2) stroke.lineTo(pts[i], pts[i + 1]);
    c.drawPath(stroke, paint);
  }

  protected void onDraw(Canvas c) {
    super.onDraw(c);
    float s = Math.min(getWidth(), getHeight()) / 48f;
    c.save();
    c.translate((getWidth() - 48 * s) / 2, (getHeight() - 48 * s) / 2);
    c.scale(s, s);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
    paint.setStrokeWidth(2.5f);
    if (ring) {
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(0xffffffff);
      c.drawCircle(24, 24, 23, paint);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(.6f);
      paint.setColor(0xffe6e6e6);
      c.drawCircle(24, 24, 23, paint);
    }
    paint.setColor(ink);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(2.5f);
    switch (kind) {
      case "Crop left":
      case "Crop right":
        if (kind.equals("Crop right")) c.scale(-1, 1, 24, 24);
        c.drawRoundRect(9, 22, 31, 40, 2, 2, paint);
        c.drawArc(14, 9, 41, 38, -93, 151, false, paint);
        path(c, 23, 4, 17, 10, 24, 16);
        break;
      case "Whole page":
        for (int j = 0; j < 4; j++) {
          path(c, 8, 18, 8, 8, 18, 8);
          c.drawLine(8, 8, 19, 19, paint);
          c.rotate(90, 24, 24);
        }
        break;
      case "Page next":
        paint.setStrokeWidth(3.5f);
        path(c, 6, 24, 41, 24);
        path(c, 26, 9, 41, 24, 26, 39);
        break;
      case "Rotate page":
        paint.setStrokeWidth(3.5f);
        c.drawArc(6, 9, 41, 43, -93, 251, false, paint);
        path(c, 26, 2, 17, 10, 26, 17);
        break;
      case "Markup pen":
        path(c, 9, 33, 12, 23, 31, 4, 38, 10, 19, 29, 9, 33);
        path(c, 27, 9, 34, 16);
        paint.setStrokeWidth(3.5f);
        path(c, 6, 40, 41, 40);
        break;
      case "Extract selection":
        for (int j = 0; j < 4; j++) {
          path(c, 5, 15, 5, 6, 14, 6);
          c.rotate(90, 24, 24);
        }
        path(c, 14, 17, 34, 17); path(c, 24, 17, 24, 34);
        break;
      case "Sign page":
        stroke.rewind();
        stroke.moveTo(5, 36);
        stroke.cubicTo(13, 12, 48, 0, 40, 12);
        stroke.cubicTo(32, 23, 11, 23, 15, 29);
        stroke.cubicTo(19, 35, 33, 23, 38, 27);
        c.drawPath(stroke, paint);
        path(c, 12, 40, 42, 40);
        break;
      case "Confirm page":
        paint.setStrokeWidth(3.4f); path(c, 7, 24, 19, 35, 41, 12);
        break;
      case "Smart Scan":
      case "Crop":
        path(c, 13, 20, 13, 14, 19, 14);
        path(c, 29, 14, 35, 14, 35, 20);
        path(c, 35, 28, 35, 34, 29, 34);
        path(c, 19, 34, 13, 34, 13, 28);
        c.drawLine(12, 24, 36, 24, paint);
        break;
      case "PDF Tools":
      case "Text":
        c.drawRoundRect(15, 12, 33, 35, 2, 2, paint);
        c.drawLine(19, 20, 29, 20, paint);
        c.drawLine(19, 25, 29, 25, paint);
        c.drawLine(19, 30, 26, 30, paint);
        break;
      case "Import Images":
        c.drawRoundRect(12, 15, 36, 33, 2, 2, paint);
        c.drawCircle(19, 21, 1.5f, paint);
        path(c, 14, 31, 21, 24, 26, 29, 30, 23, 35, 30);
        break;
      case "Import Files":
      case "Files":
        path(c, 12, 32, 12, 16, 20, 16, 23, 19, 36, 19, 36, 32, 12, 32);
        break;
      case "Filter":
        c.drawCircle(24, 24, 11, paint);
        paint.setStyle(Paint.Style.FILL);
        c.drawArc(13, 13, 35, 35, -90, 180, true, paint);
        break;
      case "Read Text":
        path(c, 13, 18, 13, 14, 20, 14);
        path(c, 28, 14, 35, 14, 35, 18);
        path(c, 35, 30, 35, 34, 28, 34);
        path(c, 20, 34, 13, 34, 13, 30);
        path(c, 18, 20, 30, 20);
        path(c, 24, 20, 24, 29);
        break;
      case "Home":
        path(c, 12, 24, 24, 13, 36, 24);
        path(c, 16, 23, 16, 35, 32, 35, 32, 23);
        break;
      case "Camera":
        c.drawRoundRect(9, 16, 39, 35, 3, 3, paint);
        path(c, 16, 16, 19, 12, 28, 12, 31, 16);
        c.drawCircle(24, 25, 6, paint);
        break;
      case "Empty":
        paint.setStrokeWidth(.8f);
        c.drawRoundRect(8, 3, 40, 45, 1, 1, paint);
        for (int y = 12; y <= 33; y += 7) c.drawLine(13, y, 34, y, paint);
        break;
      case "Me":
        c.drawCircle(24, 15, 6, paint);
        c.drawArc(11, 24, 37, 44, 184, 172, false, paint);
        break;
      default:
        paint.setStyle(Paint.Style.FILL);
        c.drawRoundRect(12, 12, 22, 22, 2, 2, paint);
        c.drawRoundRect(26, 12, 36, 22, 2, 2, paint);
        c.drawRoundRect(12, 26, 22, 36, 2, 2, paint);
        c.drawRoundRect(26, 26, 36, 36, 2, 2, paint);
    }
    c.restore();
  }
}
