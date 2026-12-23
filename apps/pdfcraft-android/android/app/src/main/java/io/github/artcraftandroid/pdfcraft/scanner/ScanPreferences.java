package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;

/**
 * Defaults shared by camera, picker and Android share imports. Page recipes store their own choice.
 */
final class ScanPreferences {
  private static final int COLOR_BOOST = 2;
  private static final int PRO_SCAN = 3;
  private static final int[] OFFLINE_MODES = {0, 1, COLOR_BOOST, PRO_SCAN, 7, 5, 8, 4, 6};

  private ScanPreferences() {}

  private static SharedPreferences preferences(Context context) {
    return context.getSharedPreferences("scan_defaults", Context.MODE_PRIVATE);
  }

  static boolean autoBorders(Context context) {
    return preferences(context).getBoolean("batch_borders", true);
  }

  static boolean reviewEach(Context context) {
    return preferences(context).getBoolean("batch_review", false);
  }

  static boolean highResolution(Context context) {
    return preferences(context).getBoolean(PageJpeg.HIGH_RESOLUTION, false);
  }

  static boolean gallery(Context context) {
    return preferences(context).getBoolean("save_gallery", false);
  }

  /** Enhance's Apply to All Pages (#825): on until the user turns it off, then remembered. */
  static boolean applyFilterToAll(Context context) {
    return preferences(context).getBoolean("apply_filter_to_all", true);
  }

  static void applyFilterToAll(Context context, boolean value) {
    preferences(context).edit().putBoolean("apply_filter_to_all", value).apply();
  }

  static void option(Context context, String key, boolean value) {
    preferences(context).edit().putBoolean(key, value).apply();
  }

  static String ocrLanguage(Context context) {
    String chosen = preferences(context).getString("ocr_language", null);
    if (chosen != null) return chosen;
    // until one is chosen: Arabic too for whoever reads it (#1220)
    android.os.LocaleList locales = context.getResources().getConfiguration().getLocales();
    for (int i = 0; i < locales.size(); i++)
      if ("ar".equals(locales.get(i).getLanguage())) return OfflineOcr.ARABIC_AND_ENGLISH;
    return "eng";
  }

  /** Read every page's text when a PDF is made, so it can be searched (#1220). Off until asked for: it takes seconds a page. */
  static boolean searchablePdf(Context context) {
    return ScanTextLayer.offered(context) && preferences(context).getBoolean("searchable_pdf", false);
  }

  static void ocrLanguage(Context context, String language) {
    preferences(context).edit().putString("ocr_language", language).apply();
  }

  static int certificateFilter(Context context) {
    int preset = preferences(context).getInt("certificate_filter", 1);
    return preset >= 0 && preset < ScanFilters.NAMES.length ? preset : 1;
  }

  static void certificateFilter(Context context, int preset) {
    preferences(context).edit().putInt("certificate_filter", preset).apply();
  }

  static int enhanceMode(Context context) {
    int saved = preferences(context).getInt("enhance_mode", PRO_SCAN);
    for (int mode : OFFLINE_MODES) if (saved == mode) return mode;
    return PRO_SCAN;
  }

  static void chooseEnhanceMode(Activity activity, Runnable onChanged) {
    String[] names = new String[OFFLINE_MODES.length];
    int current = enhanceMode(activity);
    int selected = 0;
    for (int i = 0; i < OFFLINE_MODES.length; i++) {
      names[i] = ScanCaption.label(activity, ScanFilters.NAMES[OFFLINE_MODES[i]]);
      if (OFFLINE_MODES[i] == current) selected = i;
    }
    new AlertDialog.Builder(activity)
        .setTitle(activity.getString(R.string.scan_caption_enhance_mode))
        .setSingleChoiceItems(
            names,
            selected,
            (dialog, which) -> {
              preferences(activity).edit().putInt("enhance_mode", OFFLINE_MODES[which]).apply();
              dialog.dismiss();
              onChanged.run();
            })
        .setNegativeButton(activity.getString(R.string.scan_caption_cancel), null)
        .show();
  }
}
