package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.Window;

/**
 * The scanner's light or dark colours (#844), chosen as the rest of the app chooses them:
 * Preferences ▸ Theme (System, Light or Dark), where System follows the phone's dark mode. The
 * editor, crop and camera screens are dark either way; this covers the document screen, the
 * scanner settings and the scanner's dialogs.
 */
final class ScanTheme {
  final boolean dark;
  /** Text and line icons. */
  final int ink;
  /** Secondary text. */
  final int muted;
  /** Screens, bars and dialog boxes. */
  final int surface;
  /** The grid's background behind the page tiles. */
  final int sheet;

  private ScanTheme(boolean dark) {
    this.dark = dark;
    ink = dark ? 0xffe8e8e8 : 0xff202020;
    muted = dark ? 0xffa8a8a8 : 0xff444444;
    surface = dark ? 0xff121212 : 0xffffffff;
    sheet = dark ? 0xff1e1e1e : 0xfff5f5f5;
  }

  static ScanTheme of(Context context) {
    return new ScanTheme(dark(choice(context), context.getResources().getConfiguration().uiMode));
  }

  /** The app's Preferences ▸ Theme value (the `theme` key the Compose settings write). */
  static String choice(Context context) {
    String value = context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("theme", "System");
    return value == null ? "System" : value;
  }

  static boolean dark(String choice, int uiMode) {
    if ("Dark".equals(choice)) return true;
    if ("Light".equals(choice)) return false;
    return (uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
  }

  /** Status and navigation bars in the screen's colour, with icons that show on it. */
  void bars(Window window) {
    window.setStatusBarColor(surface);
    window.setNavigationBarColor(surface);
    window.getDecorView().setSystemUiVisibility(dark ? 0
        : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
  }
}
