package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.util.LayoutDirection;
import androidx.core.graphics.PathParser;

/**
 * A Lucide line icon (ISC, Lucide Contributors; assets/icons/LICENSE-lucide.txt) for the scanner's
 * View screens (#829): the same 24-unit outlines, 1.6-unit stroke and round ends the rest of the app
 * draws through LucideIcons. Path data is copied from assets/icons by name.
 */
final class LineIcon extends Drawable {
  private final Path path = new Path();
  private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Matrix scale = new Matrix();
  private final Path drawn = new Path();
  private final boolean mirrored;

  LineIcon(String name, int color) {
    for (String data : paths(name)) path.addPath(PathParser.createPathFromPathData(data));
    pen.setStyle(Paint.Style.STROKE);
    pen.setStrokeCap(Paint.Cap.ROUND);
    pen.setStrokeJoin(Paint.Join.ROUND);
    pen.setColor(color);
    mirrored = directional(name);
  }

  /** Icons that point along the reading direction are drawn mirrored in right-to-left layouts. */
  static boolean directional(String name) {
    switch (name) {
      case "arrow-left": case "chevron-left": case "chevron-right": case "move-right":
      case "undo-2": case "redo-2":
        return true;
      default:
        return false;
    }
  }

  /** The Lucide icon for one of the scanner's old text glyphs, or null when there is none. */
  static String forGlyph(String glyph) {
    switch (glyph) {
      case "＋": case "▣": return "plus";
      case "◉": return "camera";
      case "↶": return "rotate-ccw";
      case "↷": return "rotate-cw";
      case "◐": return "wand-sparkles";
      case "⌗": return "crop";
      case "⛶": return "scan";
      case "×": return "x";
      case "→": return "move-right";
      case "T": return "type";
      case "H": return "heading";
      case "✏": return "pencil-line";
      case "✐": return "signature";
      case "✎": return "file-markup";
      case "◑": return "contrast";
      case "☀": return "sun";
      case "◇": return "details";
      case "❖": return "batch-edit";
      case "▤": return "file-text";
      case "♧": return "share-2";
      case "⋮": return "ellipsis-vertical";
      case "←": return "arrow-left";
      case "‹": return "chevron-left";
      case "›": return "chevron-right";
      case "⌫": return "trash-2";
      case "▧": return "image";
      case "⊞": return "file-plus-2";
      default: return null;
    }
  }

  static String[] paths(String name) {
    switch (name) {
      case "arrow-left": return new String[] {"m12 19-7-7 7-7", "M19 12H5"};
      case "blend": return new String[] {"M8 9a7 7 0 1 0 14 0a7 7 0 1 0 -14 0", "M2 15a7 7 0 1 0 14 0a7 7 0 1 0 -14 0"};
      case "brush-cleaning": return new String[] {"m16 22-1-4", "M19 14a1 1 0 0 0 1-1v-1a2 2 0 0 0-2-2h-3a1 1 0 0 1-1-1V4a2 2 0 0 0-4 0v5a1 1 0 0 1-1 1H6a2 2 0 0 0-2 2v1a1 1 0 0 0 1 1", "M19 14H5l-1.973 6.767A1 1 0 0 0 4 22h16a1 1 0 0 0 .973-1.233z", "m8 22 1-4"};
      case "camera": return new String[] {"M13.997 4a2 2 0 0 1 1.76 1.05l.486.9A2 2 0 0 0 18.003 7H20a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2h1.997a2 2 0 0 0 1.759-1.048l.489-.904A2 2 0 0 1 10.004 4z", "M9 13a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"};
      case "check": return new String[] {"M20 6 9 17l-5-5"};
      case "chevron-left": return new String[] {"m15 18-6-6 6-6"};
      case "chevron-right": return new String[] {"m9 18 6-6-6-6"};
      case "crop": return new String[] {"M6 2v14a2 2 0 0 0 2 2h14", "M18 22V8a2 2 0 0 0-2-2H2"};
      case "ellipsis-vertical": return new String[] {"M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0", "M11 5a1 1 0 1 0 2 0a1 1 0 1 0 -2 0", "M11 19a1 1 0 1 0 2 0a1 1 0 1 0 -2 0"};
      case "pencil-line": return new String[] {"M13 21h8", "m15 5 4 4", "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z"};
      case "heading": return new String[] {"M6 12h12", "M6 20V4", "M18 20V4"};
      case "droplet": return new String[] {"M12 22a7 7 0 0 0 7-7c0-2-1-3.9-3-5.5s-3.5-4-4-6.5c-.5 2.5-2 4.9-4 6.5C6 11.1 5 13 5 15a7 7 0 0 0 7 7z"};
      // The scanner's own icons in the same style, so no two of its tools share one (2026-12-11).
      case "contrast": return new String[] {"M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", "M12 3a9 9 0 0 1 0 18z", "M14 8h2.5", "M14 12h4", "M14 16h2.5"};
      case "sun": return new String[] {"M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0", "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41", "m17.66 17.66 1.41 1.41", "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41"};
      case "details": return new String[] {"M12 3 21 12 12 21 3 12z", "M12 8v8", "M8 12h8"};
      case "batch-edit": return new String[] {"M8 3h11a2 2 0 0 1 2 2v11", "M3 9a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "m8 11 1 2.2 2.2.8-2.2 1-1 2.2-1-2.2-2.2-1 2.2-.8z", "M13.5 17.5h1"};
      case "file-markup": return new String[] {"M4 3h10l5 5v4", "M14 3v5h5", "M4 3v18h6", "m19.6 13.4 1 1a1.4 1.4 0 0 1 0 2L15.2 21.8l-3 .7.7-3 5.4-5.4a1.4 1.4 0 0 1 2 0z"};
      case "whiteout": return new String[] {"M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z", "M8 9h8a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1z"};
      case "eraser": return new String[] {"M21 21H8a2 2 0 0 1-1.42-.587l-3.994-3.999a2 2 0 0 1 0-2.828l10-10a2 2 0 0 1 2.829 0l5.999 6a2 2 0 0 1 0 2.828L12.834 21", "m5.082 11.09 8.828 8.828"};
      case "file-text": return new String[] {"M6 22a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.704.706l3.588 3.588A2.4 2.4 0 0 1 20 8v12a2 2 0 0 1-2 2z", "M14 2v5a1 1 0 0 0 1 1h5", "M10 9H8", "M16 13H8", "M16 17H8"};
      case "file-plus-2": return new String[] {"M11.35 22H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h8a2.4 2.4 0 0 1 1.706.706l3.588 3.588A2.4 2.4 0 0 1 20 8v5.35", "M14 2v5a1 1 0 0 0 1 1h5", "M14 19h6", "M17 16v6"};
      case "image": return new String[] {"M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M7 9a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", "m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21"};
      case "highlighter": return new String[] {"m9 11-6 6v3h9l3-3", "m22 12-4.6 4.6a2 2 0 0 1-2.8 0l-5.2-5.2a2 2 0 0 1 0-2.8L14 4"};
      case "move-right": return new String[] {"M18 8L22 12L18 16", "M2 12H22"};
      case "palette": return new String[] {"M12 22a1 1 0 0 1 0-20 10 9 0 0 1 10 9 5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z", "M13 6.5a.5 .5 0 1 0 1 0a.5 .5 0 1 0 -1 0", "M17 10.5a.5 .5 0 1 0 1 0a.5 .5 0 1 0 -1 0", "M6 12.5a.5 .5 0 1 0 1 0a.5 .5 0 1 0 -1 0", "M8 7.5a.5 .5 0 1 0 1 0a.5 .5 0 1 0 -1 0"};
      case "pen-line": return new String[] {"M13 21h8", "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z"};
      case "pipette": return new String[] {"m12 9-8.414 8.414A2 2 0 0 0 3 18.828v1.344a2 2 0 0 1-.586 1.414A2 2 0 0 1 3.828 21h1.344a2 2 0 0 0 1.414-.586L15 12", "m18 9 .4.4a1 1 0 1 1-3 3l-3.8-3.8a1 1 0 1 1 3-3l.4.4 3.4-3.4a1 1 0 1 1 3 3z", "m2 22 .414-.414"};
      case "plus": return new String[] {"M5 12h14", "M12 5v14"};
      case "redo-2": return new String[] {"m15 14 5-5-5-5", "M20 9H9.5A5.5 5.5 0 0 0 4 14.5A5.5 5.5 0 0 0 9.5 20H13"};
      case "rotate-ccw": return new String[] {"M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5"};
      case "rotate-cw": return new String[] {"M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8", "M21 3v5h-5"};
      case "save": return new String[] {"M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7", "M7 3v4a1 1 0 0 0 1 1h7"};
      case "scan": return new String[] {"M3 7V5a2 2 0 0 1 2-2h2", "M17 3h2a2 2 0 0 1 2 2v2", "M21 17v2a2 2 0 0 1-2 2h-2", "M7 21H5a2 2 0 0 1-2-2v-2"};
      case "shapes": return new String[] {"M8.3 10a.7.7 0 0 1-.626-1.079L11.4 3a.7.7 0 0 1 1.198-.043L16.3 8.9a.7.7 0 0 1-.572 1.1Z", "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z", "M14 17.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0"};
      case "share-2": return new String[] {"M15 5a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M3 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M15 19a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M8.59 13.51L15.42 17.49", "M15.41 6.51L8.59 10.49"};
      case "signature": return new String[] {"m21 17-2.156-1.868A.5.5 0 0 0 18 15.5v.5a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1c0-2.545-3.991-3.97-8.5-4a1 1 0 0 0 0 5c4.153 0 4.745-11.295 5.708-13.5a2.5 2.5 0 1 1 3.31 3.284", "M3 21h18"};
      case "sliders-horizontal": return new String[] {"M10 5H3", "M12 19H3", "M14 3v4", "M16 17v4", "M21 12h-9", "M21 19h-5", "M21 5h-7", "M8 10v4", "M8 12H3"};
      case "square-dashed": return new String[] {"M5 3a2 2 0 0 0-2 2", "M19 3a2 2 0 0 1 2 2", "M21 19a2 2 0 0 1-2 2", "M5 21a2 2 0 0 1-2-2", "M9 3h1", "M9 21h1", "M14 3h1", "M14 21h1", "M3 9v1", "M21 9v1", "M3 14v1", "M21 14v1"};
      case "stamp": return new String[] {"M14 13V8.5C14 7 15 7 15 5a3 3 0 0 0-6 0c0 2 1 2 1 3.5V13", "M20 15.5a2.5 2.5 0 0 0-2.5-2.5h-11A2.5 2.5 0 0 0 4 15.5V17a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1z", "M5 22h14"};
      case "trash-2": return new String[] {"M10 11v6", "M14 11v6", "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6", "M3 6h18", "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"};
      case "type": return new String[] {"M12 4v16", "M4 7V5a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v2", "M9 20h6"};
      case "undo-2": return new String[] {"M9 14 4 9l5-5", "M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5a5.5 5.5 0 0 1-5.5 5.5H11"};
      case "wand-sparkles": return new String[] {"m21.64 3.64-1.28-1.28a1.21 1.21 0 0 0-1.72 0L2.36 18.64a1.21 1.21 0 0 0 0 1.72l1.28 1.28a1.2 1.2 0 0 0 1.72 0L21.64 5.36a1.2 1.2 0 0 0 0-1.72", "m14 7 3 3", "M5 6v4", "M19 14v4", "M10 2v2", "M7 8H3", "M21 16h-4", "M11 3H9"};
      case "zap": return new String[] {"M15.914 4a 1.5 1.5 0 0 0 -2.474 -1.561l -9 9A 1.5 1.5 0 0 0 5.5 14h 4.002a .5 .5 0 0 1 .471 .666L 8.086 20a 1.5 1.5 0 0 0 2.475 1.56l 9 -9A 1.5 1.5 0 0 0 18.5 10h -3.997a .5 .5 0 0 1 -.472 -.667z"};
      case "zap-off": return new String[] {"M10.768 5.111 13.44 2.44a 1.5 1.5 0 0 1 2.474 1.561l -1.633 4.625", "m18.889 13.232 .672 -.672A 1.5 1.5 0 0 0 18.5 10h -2.844", "m2 2 20 20", "m7.94 7.94 -3.5 3.499A 1.5 1.5 0 0 0 5.5 14h 4.002a .5 .5 0 0 1 .471 .666L 8.086 20a 1.5 1.5 0 0 0 2.475 1.56l 5.5 -5.5"};
      case "folder-open": return new String[] {"m6 14 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2"};
      case "layout-grid": return new String[] {"M4 3H9A1 1 0 0 1 10 4V9A1 1 0 0 1 9 10H4A1 1 0 0 1 3 9V4A1 1 0 0 1 4 3Z", "M15 3H20A1 1 0 0 1 21 4V9A1 1 0 0 1 20 10H15A1 1 0 0 1 14 9V4A1 1 0 0 1 15 3Z", "M15 14H20A1 1 0 0 1 21 15V20A1 1 0 0 1 20 21H15A1 1 0 0 1 14 20V15A1 1 0 0 1 15 14Z", "M4 14H9A1 1 0 0 1 10 15V20A1 1 0 0 1 9 21H4A1 1 0 0 1 3 20V15A1 1 0 0 1 4 14Z"};
      case "x": return new String[] {"M18 6 6 18", "m6 6 12 12"};
      default: throw new IllegalArgumentException("No line icon " + name);
    }
  }

  @Override
  public void draw(Canvas canvas) {
    android.graphics.Rect b = getBounds();
    float size = Math.min(b.width(), b.height());
    if (size <= 0) return;
    float unit = size / 24f;
    scale.reset();
    scale.setScale(unit, unit);
    scale.postTranslate(b.left + (b.width() - size) / 2f, b.top + (b.height() - size) / 2f);
    if (mirrored && getLayoutDirection() == LayoutDirection.RTL) scale.postScale(-1f, 1f, b.exactCenterX(), b.exactCenterY());
    path.transform(scale, drawn);
    pen.setStrokeWidth(1.6f * unit); // the app's ICON_STROKE (#1089)
    canvas.drawPath(drawn, pen);
  }

  @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); invalidateSelf(); }
  @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); invalidateSelf(); }
  @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
  @Override public boolean onLayoutDirectionChanged(int direction) { return mirrored; }
}
