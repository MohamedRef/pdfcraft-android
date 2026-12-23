package io.github.artcraftandroid.pdfcraft.scanner;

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
    show(activity, page, false);
  }

  /** With [onPage] (Edit Text, #1043), a changed line is changed on the page too unless unticked. */
  static void show(ScanActivity activity, Store.Page page, boolean onPage) {
    try {
      JSONObject result = new JSONObject(page.ocrLayout);
      JSONArray lines = result.getJSONArray("lines");
      if (lines.length() == 0) {
        activity.showText(page.ocr);
        return;
      }
      activity.job(activity.getString(R.string.scan_caption_opening_text_regions),
          () -> Images.render(activity.store, page, 1100),
          preview -> showOverlay(activity, page, result, lines, preview, onPage));
    } catch (Exception e) {
      activity.error(e);
    }
  }

  private static void showOverlay(ScanActivity activity, Store.Page page, JSONObject result,
                                  JSONArray lines, Bitmap preview, boolean onPage) {
    try {
      Dialog dialog = new Dialog(activity);
      LinearLayout layout = activity.col();
      TextView label =
          activity.text(
              activity.getString(R.string.scan_caption_text_regions_language, OfflineOcr.label(activity, result.getString("language"))), 18, ScanActivity.INK, true);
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
                editLine(activity, index + 1, line.optString("text"), onPage, (value, changePage) -> {
                      try {
                        String before = line.optString("text");
                        line.put("text", value);
                        StringBuilder joined = new StringBuilder();
                        for (int j = 0; j < lines.length(); j++) {
                          if (j > 0) joined.append('\n');
                          joined.append(lines.getJSONObject(j).optString("text"));
                        }
                        page.ocr = joined.toString();
                        result.put("text", page.ocr);
                        page.ocrLayout = result.toString();
                        float[] box = box(line);
                        boolean redraw = changePage && box != null && !value.equals(before);
                        if (redraw) {
                          // Edit Text (#1043): the line painted over and the new words written in its place
                          int colour = PageTextEdit.inkColour(pixels(preview, box));
                          page.ink = PageInk.replaceLine(page, box, value, colour, preview.getWidth(), preview.getHeight());
                          PageTextEdit.logged(before.length(), value.length(), Math.round((box[3] - box[1]) * preview.getHeight()));
                        }
                        activity.store.edit(page);
                        text.setText((index + 1) + ". " + value);
                        if (redraw) {
                          dialog.dismiss();
                          activity.draw();
                          show(activity, page, true);
                        }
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

  interface LineChosen { void chosen(String text, boolean onPage); }

  /** A line's words to edit, and (Edit Text, #1043) whether to change them on the page too. */
  private static void editLine(ScanActivity activity, int number, String value, boolean onPage, LineChosen done) {
    LinearLayout panel = activity.col();
    int pad = activity.dp(20);
    panel.setPadding(pad, pad / 2, pad, 0);
    EditText field = new EditText(activity);
    field.setSingleLine(true);
    field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    field.setText(value);
    field.setSelectAllOnFocus(true);
    panel.addView(field);
    CheckBox page = new CheckBox(activity);
    page.setText(activity.getString(R.string.scan_edit_text_on_page));
    page.setChecked(onPage);
    if (PageTextEdit.offered(activity)) panel.addView(page);
    new AlertDialog.Builder(activity)
        .setTitle(activity.getString(R.string.scan_caption_edit_line, number))
        .setView(panel)
        .setNegativeButton(activity.getString(R.string.scan_caption_cancel), null)
        .setPositiveButton(activity.getString(R.string.scan_caption_ok), (d, w) -> {
          String text = field.getText().toString().trim();
          done.chosen(text, page.isChecked() && PageTextEdit.offered(activity) && !text.isEmpty());
        })
        .show();
  }

  /** The line's box (left, top, right, bottom) as shares of the page, or null when it has none. */
  static float[] box(JSONObject line) {
    JSONArray b = line.optJSONArray("box");
    if (b == null || b.length() < 4) return null;
    float[] out = {(float) b.optDouble(0), (float) b.optDouble(1), (float) b.optDouble(2), (float) b.optDouble(3)};
    for (float v : out) if (Float.isNaN(v)) return null;
    return out[2] > out[0] && out[3] > out[1] ? out : null;
  }

  /** The pixels of [image] inside [box] (shares), every one on a small box and every few on a large one. */
  private static int[] pixels(Bitmap image, float[] box) {
    int w = image.getWidth(), h = image.getHeight();
    int x0 = Math.max(0, (int) (box[0] * w)), y0 = Math.max(0, (int) (box[1] * h));
    int x1 = Math.min(w, (int) Math.ceil(box[2] * w)), y1 = Math.min(h, (int) Math.ceil(box[3] * h));
    if (x1 <= x0 || y1 <= y0) return new int[0];
    int step = Math.max(1, (int) Math.sqrt((x1 - x0) * (y1 - y0) / 20000.0));
    java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
    for (int y = y0; y < y1; y += step) for (int x = x0; x < x1; x += step) out.add(image.getPixel(x, y));
    int[] values = new int[out.size()];
    for (int i = 0; i < values.length; i++) values[i] = out.get(i);
    return values;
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
