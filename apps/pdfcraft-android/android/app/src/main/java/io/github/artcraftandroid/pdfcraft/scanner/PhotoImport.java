package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import io.github.artcraftandroid.pdfcraft.R;
import java.io.InterruptedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A read-only contact sheet until all the pages can be saved in a single transaction. */
final class PhotoImport {
  // The worker can outlive its first activity. Only the main thread touches
  // the attached views, progress snapshot, previews and pending result.
  private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
  private ScanActivity a;
  private GridView grid;
  private TextView cancel;
  private ScanProgress footer;
  private Bitmap[] photos;  // Main thread only, including when a PDF expands to several pages.
  private int pageCount;  // Worker after construction, used to budget the preview pixels.
  private BaseAdapter previews;
  private final int priorOrientation;
  private int message, index, total;
  private ScanActivity.Done<ScanActivity> completion;
  private boolean cancelled;
  private volatile boolean saving;

  /** The document the pages go into (Add pages, Insert page), or 0 for a new one (#1207). */
  private final long into;

  PhotoImport(ScanActivity activity, int count) {
    this(activity, count, 0);
  }

  PhotoImport(ScanActivity activity, int count, long into) {
    this.into = into;
    priorOrientation = activity.getRequestedOrientation();
    photos = new Bitmap[count];
    pageCount = count;
    attach(activity);
  }

  private void attach(ScanActivity activity) {
    a = activity;
    previews = new Previews();
    grid = new GridView(a);
    cancel = a.text(a.getString(R.string.scan_caption_cancel), 15, a.theme.ink, false);
    footer = new ScanProgress(a);
  }

  void detach(ScanActivity activity) {
    if (a != activity) return;
    grid.setAdapter(null);
    grid = null;
    cancel = null;
    footer = null;
    previews = null;
    a = null;
  }

  void resume(ScanActivity activity) {
    attach(activity);
    a.busy = true;
    a.importing = this;
    if (completion == null) show();
    else deliver();
  }

  void complete(ScanActivity.Done<ScanActivity> result) {
    completion = result;
    deliver();
  }

  private void deliver() {
    if (!current() || completion == null) return;
    ScanActivity target = a;
    ScanActivity.Done<ScanActivity> result = completion;
    completion = null;
    target.importing = null;
    target.busy = false;
    try {
      result.accept(target);
    } finally {
      target.setRequestedOrientation(priorOrientation);
      detach(target);
    }
  }

  private void progress() {
    if (!current()) return;
    if (saving) {
      cancel.setVisibility(View.INVISIBLE);
      footer.update(a.getString(R.string.scan_photo_saving), 0, 0);
    } else if (message != 0) {
      footer.update(a.getString(message, index + 1, total), index, total);
    } else {
      footer.update(a.getString(R.string.scan_caption_adding_pages), 0, 0);
    }
  }

  void show() {
    a.theme.bars(a.getWindow());
    LinearLayout panel = a.col();
    panel.setBackgroundColor(a.theme.surface);
    LinearLayout head = a.row(panel);
    TextView title = a.text(a.getString(into != 0 ? R.string.scan_caption_adding_pages : R.string.scan_share_label), 20, a.theme.ink, true);
    title.setGravity(Gravity.CENTER_VERTICAL);
    title.setPaddingRelative(a.dp(16), 0, 0, 0);
    head.addView(title, new LinearLayout.LayoutParams(0, a.dp(56), 1));
    cancel.setPaddingRelative(a.dp(16), 0, a.dp(16), 0);
    cancel.setGravity(Gravity.CENTER);
    cancel.setFocusable(true);
    cancel.setOnClickListener(v -> cancel());
    head.addView(cancel, new LinearLayout.LayoutParams(-2, a.dp(56)));
    grid.setBackgroundColor(a.theme.sheet);
    grid.setNumColumns(photos.length > 1 ? columns() : 1);
    grid.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(8));
    grid.setVerticalSpacing(a.dp(8));
    grid.setHorizontalSpacing(a.dp(8));
    grid.setAdapter(previews);
    panel.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
    panel.addView(footer);
    progress();
    a.screen("import_photos", 1, -1);
    a.setContentView(panel);
  }

  // Back and the button cancel only before the worker claims the transaction. Pages being added
  // to a document go back to that document (#1207); a new scan closes the scanner, as before.
  synchronized void cancel() {
    if (a != null && !saving && !cancelled) {
      cancelled = true;
      if (into == 0) {
        a.finish();
        return;
      }
      ScanActivity back = a;
      back.importing = null;
      back.busy = false;
      back.setRequestedOrientation(priorOrientation);
      detach(back);
      back.doc = into;
      back.draw();
    }
  }

  private synchronized void check() throws InterruptedIOException {
    if (cancelled) throw new InterruptedIOException();
  }

  synchronized void saving() throws InterruptedIOException {
    check();
    saving = true;
    main.post(this::progress);
  }

  private boolean current() {
    return a != null && !a.isDestroyed() && !a.isFinishing() && a.importing == this;
  }

  void step(int label, int index, int total) throws InterruptedIOException {
    check();
    main.post(() -> {
      this.message = label;
      this.index = index;
      this.total = total;
      progress();
    });
  }

  /** As many across as the pages have once they are in the scan. */
  private int columns() {
    return DocumentSurface.columnsFor(a.getResources().getConfiguration().screenWidthDp);
  }

  /** Called once after reading all files, before posting the first page preview. */
  void pages(int count) throws InterruptedIOException {
    check();
    if (count == pageCount) return;
    pageCount = count;
    main.post(() -> {
      if (a != null && !current()) return;
      photos = new Bitmap[count];
      if (a == null) return;
      grid.setNumColumns(count > 1 ? columns() : 1);
      previews.notifyDataSetChanged();
    });
  }

  /** Reuse the edge detector's small decode. A long batch never retains full-resolution photos. */
  void preview(int index, Bitmap sample) throws InterruptedIOException {
    check();
    int limit = pageCount == 1 ? 350 : Math.min(192, (int) Math.sqrt(3200000.0 / pageCount));
    float scale = Math.min(1f, (float) limit / Math.max(sample.getWidth(), sample.getHeight()));
    Bitmap scaled = Bitmap.createScaledBitmap(sample, Math.max(1, Math.round(sample.getWidth() * scale)),
        Math.max(1, Math.round(sample.getHeight() * scale)), true);
    // createScaledBitmap may return its input, which the detector is about to recycle.
    Bitmap copy = scaled == sample ? sample.copy(Bitmap.Config.ARGB_8888, false) : scaled;
    main.post(() -> {
      if (a != null && !current()) return;
      photos[index] = copy;
      if (a == null) return;
      // Scrolling binds from photos[]. Only touch the visible cell that still owns this index.
      View view = grid.getChildAt(index - grid.getFirstVisiblePosition());
      if (view instanceof FrameLayout && Integer.valueOf(index).equals(view.getTag()))
        bindPhoto((FrameLayout) view, copy);
    });
  }

  /** Transfer only the tiny pictures, keyed by file so a reorder cannot swap two previews. */
  Map<String, Bitmap> placeholders(List<String> files) {
    Map<String, Bitmap> pending = new HashMap<>();
    for (int i = 0; i < Math.min(photos.length, files.size()); i++) {
      if (photos[i] != null) pending.put(files.get(i), photos[i]);
    }
    return pending;
  }

  private static void bindPhoto(FrameLayout tile, Bitmap photo) {
    ((ImageView) tile.getChildAt(0)).setImageBitmap(photo);
    tile.getChildAt(2).setVisibility(photo == null ? View.VISIBLE : View.GONE);
  }

  private final class Previews extends BaseAdapter {
    @Override public int getCount() { return photos.length; }
    @Override public Bitmap getItem(int i) { return photos[i]; }
    @Override public long getItemId(int i) { return i; }
    @Override public boolean isEnabled(int position) { return false; }
    @Override public boolean areAllItemsEnabled() { return false; }

    @Override public View getView(int i, View convert, ViewGroup parent) {
      FrameLayout tile = (FrameLayout) convert;
      if (tile == null) {
        tile = new FrameLayout(a);
        tile.setBackground(a.bg(a.theme.surface, 6));
        ImageView image = new ImageView(a);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        tile.addView(image, new FrameLayout.LayoutParams(-1, -1));
        TextView number = a.text("", 13, Color.WHITE, true);
        number.setGravity(Gravity.CENTER);
        number.setPadding(a.dp(6), 0, a.dp(6), 0);
        number.setBackground(a.bg(0xb5242424, 4));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, a.dp(25), Gravity.TOP | Gravity.START);
        at.topMargin = a.dp(5);
        at.setMarginStart(a.dp(5));
        tile.addView(number, at);
        tile.addView(new SpokeSpinner(a, a.theme.dark),
            new FrameLayout.LayoutParams(a.dp(26), a.dp(26), Gravity.CENTER));
      }
      int height = photos.length > 1 ? Math.max(a.dp(120), (parent.getWidth() - a.dp(24) - a.dp(8) * (columns() - 1)) * 4 / (3 * columns()))
          : Math.max(a.dp(210), parent.getHeight() - a.dp(18));
      tile.setLayoutParams(new AbsListView.LayoutParams(-1, height));
      tile.setTag(i);
      bindPhoto(tile, photos[i]);
      ((TextView) tile.getChildAt(1)).setText(String.format(Locale.getDefault(), "%02d", i + 1));
      tile.setContentDescription(a.getString(R.string.scan_caption_page_number, i + 1));
      return tile;
    }
  }
}
