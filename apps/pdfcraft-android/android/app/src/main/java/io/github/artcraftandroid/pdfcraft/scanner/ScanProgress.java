package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** The same bottom status line for photo import and for rendering the editable pages. */
final class ScanProgress extends LinearLayout {
  private final TextView label;
  private final ProgressBar bar;

  ScanProgress(ScanActivity a) {
    super(a);
    setOrientation(VERTICAL);
    setBackgroundColor(a.theme.surface);
    bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
    ColorStateList accent = ColorStateList.valueOf(DocumentSurface.TEAL);
    bar.setProgressTintList(accent);
    bar.setIndeterminateTintList(accent);
    bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    addView(bar, new LayoutParams(-1, a.dp(6)));
    label = a.text("", 14, a.theme.ink, true);
    label.setGravity(Gravity.CENTER);
    label.setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(8));
    addView(label, new LayoutParams(-1, -2));
  }

  void update(String message, int done, int total) {
    label.setText(message);
    bar.setIndeterminate(total <= 1);
    if (total > 1) {
      bar.setMax(total);
      bar.setProgress(done);
    }
    setVisibility(VISIBLE);
  }
}
