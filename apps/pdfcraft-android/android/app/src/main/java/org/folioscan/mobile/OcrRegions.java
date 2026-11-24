package org.folioscan.mobile;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import org.json.*;

/** Editable reading-order text lines and page-relative rectangles from the local OCR engine. */
final class OcrRegions {
  private OcrRegions() {}

  static void show(ScanActivity activity, Store.Page page) {
    try {
      JSONObject result = new JSONObject(page.ocrLayout);
      JSONArray lines = result.getJSONArray("lines");
      if (lines.length() == 0) {
        activity.showText(page.ocr);
        return;
      }
      activity.job(activity.getString(R.string.scan_caption_opening_text_regions),
          () -> Images.render(activity.store, page, 1100),
          preview -> showOverlay(activity, page, result, lines, preview));
    } catch (Exception e) {
      activity.error(e);
    }
  }

  private static void showOverlay(ScanActivity activity, Store.Page page, JSONObject result,
                                  JSONArray lines, Bitmap preview) {
    try {
      Dialog dialog = new Dialog(activity);
      LinearLayout layout = activity.col();
      TextView label =
          activity.text(
              activity.getString(R.string.scan_caption_text_regions_language, result.getString("language")), 18, ScanActivity.INK, true);
      layout.addView(label);
      Overlay layer = new Overlay(activity, preview, lines);
      layout.addView(layer, new LinearLayout.LayoutParams(-1, 0, 1));
      ScrollView scroll = new ScrollView(activity);
      LinearLayout list = activity.col();
      scroll.addView(list);
      layout.addView(scroll, new LinearLayout.LayoutParams(-1, activity.dp(150)));
      View.OnClickListener full = v -> activity.showText(page.ocr);
      Button all = new Button(activity);
      all.setText(activity.getString(R.string.scan_caption_full_text));
      all.setOnClickListener(full);
      layout.addView(all);
      for (int i = 0; i < lines.length(); i++) {
        JSONObject line = lines.getJSONObject(i);
        final int index = i;
        TextView text =
            activity.text((i + 1) + ". " + line.getString("text"), 15, ScanActivity.INK, false);
        text.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8));
        list.addView(text);
        text.setOnClickListener(
            v ->
                activity.input(
                    activity.getString(R.string.scan_caption_edit_line, index + 1),
                    line.optString("text"),
                    value -> {
                      try {
                        line.put("text", value);
                        StringBuilder joined = new StringBuilder();
                        for (int j = 0; j < lines.length(); j++) {
                          if (j > 0) joined.append('\n');
                          joined.append(lines.getJSONObject(j).optString("text"));
                        }
                        page.ocr = joined.toString();
                        result.put("text", page.ocr);
                        page.ocrLayout = result.toString();
                        activity.store.edit(page);
                        text.setText((index + 1) + ". " + value);
                      } catch (Exception err) {
                        activity.error(err);
                      }
                    }));
      }
      layer.onHit = i -> list.getChildAt(i).performClick();
      dialog.setContentView(layout);
      dialog.setOnDismissListener(d -> preview.recycle());
      dialog.show();
      Window window = dialog.getWindow();
      if (window != null) window.setLayout(-1, -1);
    } catch (Exception e) {
      activity.error(e);
    }
  }

  private static final class Overlay extends View {
    final Bitmap image;
    final JSONArray lines;
    final RectF display = new RectF();
    final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    java.util.function.IntConsumer onHit;

    Overlay(Context context, Bitmap image, JSONArray lines) {
      super(context);
      this.image = image;
      this.lines = lines;
      setContentDescription(getContext().getString(R.string.scan_caption_recognized_text_regions_tap_a_line_to_edit));
    }

    RectF rect(JSONObject line) {
      JSONArray box = line.optJSONArray("box");
      return new RectF(
          display.left + (float) box.optDouble(0) * display.width(),
          display.top + (float) box.optDouble(1) * display.height(),
          display.left + (float) box.optDouble(2) * display.width(),
          display.top + (float) box.optDouble(3) * display.height());
    }

    @Override
    protected void onDraw(Canvas c) {
      float sc =
          Math.min(getWidth() / (float) image.getWidth(), getHeight() / (float) image.getHeight());
      float w = image.getWidth() * sc, h = image.getHeight() * sc;
      display.set(
          (getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
      c.drawColor(Color.BLACK);
      ink.setStyle(Paint.Style.FILL);
      ink.setColor(Color.WHITE);
      c.drawBitmap(image, null, display, ink);
      ink.setColor(0xff00a993);
      ink.setStrokeWidth(2);
      ink.setStyle(Paint.Style.STROKE);
      for (int i = 0; i < lines.length(); i++) c.drawRect(rect(lines.optJSONObject(i)), ink);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      if (e.getActionMasked() == MotionEvent.ACTION_UP) {
        for (int i = 0; i < lines.length(); i++) {
          if (rect(lines.optJSONObject(i)).contains(e.getX(), e.getY())) {
            if (onHit != null) onHit.accept(i);
            break;
          }
        }
        performClick();
      }
      return true;
    }

    @Override
    public boolean performClick() {
      super.performClick();
      return true;
    }
  }
}
