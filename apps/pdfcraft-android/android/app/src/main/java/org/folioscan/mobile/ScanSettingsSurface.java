package org.folioscan.mobile;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import io.github.artcraftandroid.pdfcraft.R;
import java.util.function.Consumer;

/** Capture preferences reached from the scanner tab in PDF Craft. */
final class ScanSettingsSurface {
  private final ScanActivity a;
  private LinearLayout content;

  ScanSettingsSurface(ScanActivity activity) { a = activity; }

  void show() {
    a.getWindow().setStatusBarColor(Color.WHITE);
    a.getWindow().setNavigationBarColor(Color.WHITE);
    a.getWindow().getDecorView().setSystemUiVisibility(
        View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    LinearLayout frame = a.col();
    frame.setBackgroundColor(Color.WHITE);
    a.setContentView(frame);
    LinearLayout bar = a.row(frame);
    TextView back = a.text("←", 24, ScanActivity.INK, false);
    back.setContentDescription(a.getString(R.string.scan_caption_back));
    back.setGravity(Gravity.CENTER);
    back.setOnClickListener(v -> a.finish());
    bar.addView(back, new LinearLayout.LayoutParams(a.dp(48), a.dp(54)));
    TextView title = a.text(a.getString(R.string.scan_caption_scan), 21, ScanActivity.INK, true);
    title.setGravity(Gravity.CENTER_VERTICAL);
    bar.addView(title, new LinearLayout.LayoutParams(-1, a.dp(54)));
    ScrollView scroll = new ScrollView(a);
    frame.addView(scroll);
    content = a.col();
    content.setPadding(a.dp(16), 0, a.dp(16), a.dp(16));
    scroll.addView(content);

    LinearLayout filter = a.col();
    filter.setGravity(Gravity.CENTER_VERTICAL);
    content.addView(filter, new LinearLayout.LayoutParams(-1, a.dp(70)));
    filter.addView(a.text(a.getString(R.string.scan_caption_enhance_mode), 16, ScanActivity.INK, false));
    filter.addView(a.text(ScanCaption.label(a, ScanFilters.NAMES[ScanPreferences.enhanceMode(a)]),
        14, Color.DKGRAY, false));
    filter.setFocusable(true);
    filter.setOnClickListener(v -> ScanPreferences.chooseEnhanceMode(a, a::draw));
    option(R.string.scan_caption_high_resolution_gallery_imports, ScanPreferences.highResolution(a),
        v -> ScanPreferences.option(a, PageJpeg.HIGH_RESOLUTION, v));
    option(R.string.scan_caption_auto_adjust_borders, ScanPreferences.autoBorders(a),
        v -> ScanPreferences.option(a, "batch_borders", v));
    option(R.string.scan_caption_adjust_after_each_scan, ScanPreferences.reviewEach(a),
        v -> ScanPreferences.option(a, "batch_review", v));
    option(R.string.scan_caption_save_scans_to_gallery_after_scanning, ScanPreferences.gallery(a), a::setGalleryEnabled);
    TextView language = a.text(a.getString(R.string.scan_caption_language_setting,
        ScanPreferences.ocrLanguage(a)), 16, ScanActivity.INK, false);
    language.setGravity(Gravity.CENTER_VERTICAL);
    language.setOnClickListener(v -> a.chooseOcrLanguage());
    content.addView(language, new LinearLayout.LayoutParams(-1, a.dp(60)));
  }

  private void option(int title, boolean current, Consumer<Boolean> changed) {
    Switch control = new Switch(a);
    control.setText(title);
    control.setTextSize(16);
    control.setTextColor(ScanActivity.INK);
    control.setChecked(current);
    control.setOnCheckedChangeListener((button, checked) -> changed.accept(checked));
    content.addView(control, new LinearLayout.LayoutParams(-1, a.dp(60)));
  }
}
