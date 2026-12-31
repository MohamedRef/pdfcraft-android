package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

final class EditorSurface {
  static final int DARK = 0xff1c1c1e,
      BAR = 0xff2c2c2e,
      LIGHT = 0xfff7f7f7,
      TEXT = 0xff212121,
      TEAL = 0xff00b796,
      WHITE = 0xffffffff;
  static final int EDIT = 0, CROP = 1, FILTER = 2, ADJUST = 3;
  final ScanActivity a;
  final List<Store.Page> pages;
  final int index;
  final Store.Page page;
  int screen;
  int channel = 0;
  /** The page editor's tab (#1043): EditorTabs.IMAGES, MARKUP or PAGE. */
  int toolsTab = EditorTabs.IMAGES;
  boolean applyAll;
  /** Apply to All Pages was ticked on this visit, so Done may copy an unchanged look (#849). */
  boolean allTickedHere;
  boolean batchEdit;
  /** Undo or Redo was used on this visit: leaving keeps the page as it is now, not copied over. */
  boolean stepped;
  /** This screen's Undo and Redo, kept to mark whether each can be used after every save. */
  View undoButton, redoButton;
  int cropTurns;
  int cropReturn = EDIT;
  boolean cropFullTapped;
  int[] adjustmentBackup;
  float[] cropOriginal;
  final AtomicInteger generation = new AtomicInteger();
  final AtomicInteger surfaceGeneration = new AtomicInteger();
  int[] snapshot;
  String snapshotCorners, snapshotInk, snapshotOcr, snapshotOcrLayout;
  boolean snapshotCurvedCrop;
  boolean held;
  CropView cropper;
  boolean draftCurve;
  int draftLookOptions = ProScanOptions.DEFAULT;
  Bitmap source;
  LinearLayout layout, panel;
  ImageView photo;
  ProgressBar renderProgress;
  Runnable filterThumbnails;
  String displayGeometry;
  TextView sliderText, compareButton;
  Bitmap compareBitmap;
  String compareKey;

  EditorSurface(
      ScanActivity activity, List<Store.Page> items, int selected, int start, Bundle state) {
    a = activity;
    pages = items;
    index = selected;
    page = items.get(selected);
    // older marks are on the page as it is stored, before anything here changes it
    for (Store.Page p : items) p.ink = MarkPlace.tagged(p.ink, p);
    batchEdit = activity.batch != null && activity.batch.doc == page.doc;
    applyAll = batchEdit || ScanPreferences.applyFilterToAll(activity);
    screen = start;
    if (state != null && state.getLong("page") == page.id) {
      screen = state.getInt("screen");
      cropReturn = state.getInt("cropReturn", EDIT);
      channel = state.getInt("channel");
      applyAll = state.getBoolean("applyAll", batchEdit);
      allTickedHere = state.getBoolean("allTickedHere", false);
      snapshot = state.getIntArray("snapshot");
      snapshotCorners = state.getString("snapshotCorners", page.corners);
      snapshotInk = state.getString("snapshotInk", page.ink);
      snapshotOcr = state.getString("snapshotOcr", page.ocr);
      snapshotOcrLayout = state.getString("snapshotOcrLayout", page.ocrLayout);
      snapshotCurvedCrop = state.getBoolean("snapshotCurvedCrop", page.curvedCrop);
      toolsTab = state.getInt("toolsTab", EditorTabs.IMAGES); // the chosen tab survives a rotation (#1043)
      page.corners = state.getString("corners", page.corners);
      page.ink = state.getString("ink", page.ink);
      page.ocr = state.getString("ocr", page.ocr);
      page.ocrLayout = state.getString("ocrLayout", page.ocrLayout);
      page.curvedCrop = state.getBoolean("curvedCrop", page.curvedCrop);
      adjustmentBackup = state.getIntArray("adjustmentBackup");
      cropFullTapped = state.getBoolean("cropFullTapped");
      draftCurve = state.getBoolean("draftCurve", page.curvedCrop);
      page.lookOptions = state.getInt("lookOptions", page.lookOptions);
      draftLookOptions = state.getInt("draftLookOptions", page.lookOptions);
      page.turns = state.getInt("turns", page.turns);
      page.filter = state.getInt("filter");
      page.brightness = state.getInt("brightness");
      page.contrast = state.getInt("contrast");
      page.sharpness = state.getInt("sharpness", Store.NEUTRAL_DETAIL);
      if (snapshot != null && snapshot.length < 6) {
        snapshot = Arrays.copyOf(snapshot, 6);
        snapshot[5] = page.lookOptions;
      }
      if (!state.getBoolean("nativeDetailScale")) {
        page.sharpness = Store.migrateLegacyDetail(state.getInt("sharpness"));
        if (snapshot != null && snapshot.length >= 4) snapshot[3] = Store.migrateLegacyDetail(snapshot[3]);
        if (adjustmentBackup != null && adjustmentBackup.length >= 3) adjustmentBackup[2] = Store.migrateLegacyDetail(adjustmentBackup[2]);
      }
      cropTurns = state.getInt("cropTurns");
      cropOriginal = state.getFloatArray("crop");
    }
    if (screen == CROP && cropOriginal == null) {
      draftCurve = page.curvedCrop;
      draftLookOptions = page.lookOptions;
      cropTurns = page.turns;
      cropOriginal = Images.corners(page.corners);
    }
    if (screen == FILTER && snapshot == null) remember();
    show();
  }

  Bundle save() {
    Bundle b = new Bundle();
    b.putLong("page", page.id);
    b.putInt("screen", screen);
    b.putInt("cropReturn", cropReturn);
    b.putInt("channel", channel);
    b.putBoolean("applyAll",applyAll);
    b.putBoolean("allTickedHere", allTickedHere);
    b.putBoolean("batchEdit", batchEdit);
    b.putIntArray("snapshot", snapshot);
    b.putString("snapshotCorners", snapshotCorners);
    b.putString("snapshotInk", snapshotInk);
    b.putString("snapshotOcr", snapshotOcr);
    b.putString("snapshotOcrLayout", snapshotOcrLayout);
    b.putBoolean("snapshotCurvedCrop", snapshotCurvedCrop);
    b.putInt("toolsTab", toolsTab);
    b.putIntArray("adjustmentBackup", adjustmentBackup);
    b.putBoolean("cropFullTapped", cropFullTapped);
    b.putInt("turns", page.turns);
    b.putInt("filter", page.filter);
    b.putInt("brightness", page.brightness);
    b.putInt("contrast", page.contrast);
    b.putInt("sharpness", page.sharpness);
    b.putInt("lookOptions", page.lookOptions);
    b.putInt("draftLookOptions", draftLookOptions);
    b.putString("corners", page.corners);
    b.putString("ink", page.ink);
    b.putString("ocr", page.ocr);
    b.putString("ocrLayout", page.ocrLayout);
    b.putBoolean("curvedCrop", page.curvedCrop);
    b.putBoolean("nativeDetailScale",true);
    b.putInt("cropTurns", cropTurns);
    b.putBoolean("draftCurve", draftCurve);
    if (cropper != null) b.putFloatArray("crop", remap(cropper.q, 4 - cropTurns));
    return b;
  }

  void remember() {
    snapshot = new int[] {page.filter, page.brightness, page.contrast, page.sharpness, page.turns, page.lookOptions};
    snapshotCorners = page.corners;
    snapshotCurvedCrop = page.curvedCrop;
    snapshotInk = page.ink;
    snapshotOcr = page.ocr;
    snapshotOcrLayout = page.ocrLayout;
  }

  void revert() {
    if (snapshot != null) {
      page.filter = snapshot[0];
      page.brightness = snapshot[1];
      page.contrast = snapshot[2];
      page.sharpness = snapshot[3];
      if (snapshot.length > 4) page.turns = snapshot[4];
      if (snapshot.length > 5) page.lookOptions = snapshot[5];
      page.corners = snapshotCorners;
      page.curvedCrop = snapshotCurvedCrop;
      page.ink = snapshotInk;
      page.ocr = snapshotOcr;
      page.ocrLayout = snapshotOcrLayout;
    }
    snapshot = null;
  }

  int dp(float n) {
    return a.dp(n);
  }

  LinearLayout line(int color) {
    LinearLayout l = new LinearLayout(a);
    l.setOrientation(LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER_VERTICAL);
    l.setBackgroundColor(color);
    return l;
  }

  TextView label(String text, int size, int color) {
    TextView t = a.text(text, size, color, false);
    t.setGravity(Gravity.CENTER);
    return t;
  }

  TextView action(LinearLayout bar, String icon, String caption, boolean light, Runnable r) {
    LinearLayout item = new LinearLayout(a);
    item.setOrientation(LinearLayout.VERTICAL);
    item.setGravity(Gravity.CENTER);
    item.setContentDescription(ScanCaption.label(a, caption));
    item.setFocusable(true);
    item.setOnClickListener(v -> r.run());
    String line = LineIcon.forGlyph(icon);
    String drawn = null;
    if (line == null) switch (caption) {
      case "Left": drawn = screen == CROP ? "Crop left" : "Rotate page"; break;
      case "Right": drawn = "Crop right"; break;
      case "All": case "Auto Detect": drawn = "Whole page"; break;
      case "Crop": drawn = "Whole page"; break;
      case "Next": drawn = "Page next"; break;
      case "Markup": drawn = "Markup pen"; break;
      case "Extract Text": drawn = "Extract selection"; break;
      case "Sign": drawn = "Sign page"; break;
    }
    if (line != null) {
      ImageView symbol = new ImageView(a);
      symbol.setImageDrawable(new LineIcon(line, light ? TEXT : 0xfff4f4f4));
      LinearLayout.LayoutParams iconArea = new LinearLayout.LayoutParams(dp(24), dp(24));
      iconArea.bottomMargin = dp(2);
      item.addView(symbol, iconArea);
    } else if (drawn == null) item.addView(label(icon, 23, light ? TEXT : WHITE),
        new LinearLayout.LayoutParams(-1, dp(26)));
    else {
      View symbol = new UiIcon(a, drawn, light ? TEXT : 0xfff4f4f4, false);
      LinearLayout.LayoutParams iconArea = new LinearLayout.LayoutParams(dp(24), dp(24));
      iconArea.bottomMargin = dp(2);
      item.addView(symbol, iconArea);
    }
    TextView text = label(ScanCaption.label(a, caption), 11, light ? TEXT : WHITE);
    text.setMaxLines(1);
    item.addView(text);
    if (screen == FILTER) {
      LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -1, 1);
      slot.rightMargin = dp(1);
      bar.addView(item, slot);
    } else bar.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
    return text;
  }

  /** The editor's tab bar (#1043): Images, Markup, Page; the chosen one underlined in teal. */
  private void tabBar() {
    LinearLayout bar = line(BAR);
    layout.addView(bar, new LinearLayout.LayoutParams(-1, dp(40)));
    for (int i = 0; i < EditorTabs.NAMES.length; i++) {
      final int tab = i;
      TextView t = label(ScanCaption.label(a, EditorTabs.NAMES[i]), 13, i == toolsTab ? TEAL : WHITE);
      t.setGravity(Gravity.CENTER);
      t.setFocusable(true);
      t.setSelected(i == toolsTab);
      if (i == toolsTab) {
        GradientDrawable underline = new GradientDrawable();
        underline.setColor(TEAL);
        android.graphics.drawable.LayerDrawable marked =
            new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {underline});
        marked.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        marked.setLayerHeight(0, dp(2));
        t.setBackground(marked);
      }
      t.setContentDescription(ScanCaption.label(a, EditorTabs.NAMES[i]));
      t.setOnClickListener(v -> {
        if (toolsTab == tab) return;
        toolsTab = tab;
        EditorTabs.chosen(tab);
        show();
      });
      bar.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
    }
  }

  /** Ask for this page's own title (#1043); blank removes it. */
  void titlePage() {
    a.input(a.getString(R.string.scan_caption_page_title), page.title, text -> {
      String title = PageTitles.clean(text);
      if (title.equals(page.title)) return;
      a.store.titlePage(page.id, title);
      page.title = title;
      PageTitles.logged(title.length());
      Toast.makeText(a, a.getString(title.isEmpty() ? R.string.scan_page_title_removed : R.string.scan_page_title_set), Toast.LENGTH_SHORT).show();
    });
  }

  void topButton(
      LinearLayout top, String icon, String description, Runnable click, boolean light) {
    View t = a.navigationIcon(icon, light ? TEXT : WHITE);
    t.setContentDescription(description);
    t.setFocusable(true);
    t.setOnClickListener(v -> click.run());
    top.addView(t, new LinearLayout.LayoutParams(dp(56), -1));
  }

  void done(LinearLayout bar, Runnable action) {
    LinearLayout box = new LinearLayout(a);
    box.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
    box.setPadding(0, 0, dp(2), 0);
    FrameLayout b = new FrameLayout(a);
    ImageView check = new ImageView(a);
    check.setImageDrawable(new LineIcon("check", WHITE));
    b.addView(check, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
    b.setContentDescription(a.getString(R.string.scan_caption_finish));
    b.setFocusable(true);
    b.setBackground(a.bg(TEAL, 4));
    b.setOnClickListener(v -> action.run());
    box.addView(b, new LinearLayout.LayoutParams(dp(56), dp(32)));
    bar.addView(box, new LinearLayout.LayoutParams(dp(74), -1));
  }

  void show() {
    detach();
    String geometry = page.corners + "|" + page.curvedCrop + "|" + page.turns;
    android.graphics.drawable.Drawable previous = photo != null && !held && geometry.equals(displayGeometry)
        ? photo.getDrawable() : null;
    displayGeometry = geometry;
    held = false;
    undoButton = redoButton = null;
    cropper = null;
    photo = null;
    filterThumbnails = null;
    compareButton = null;
    a.getWindow().setStatusBarColor(DARK);
    a.getWindow().setNavigationBarColor(DARK);
    a.getWindow().getDecorView().setSystemUiVisibility(0);
    layout = a.col();
    layout.setBackgroundColor(0xff000000);
    a.screen("editor:" + screen, screen == EDIT ? 2 : 3, index);
    a.setContentView(layout);
    LinearLayout top = line(DARK);
    layout.addView(top, new LinearLayout.LayoutParams(-1, dp(56)));
    topButton(top, "←", batchEdit ? a.getString(R.string.scan_caption_cancel) : a.getString(R.string.scan_caption_back), this::back, false);
    String position = a.getString(R.string.scan_photo_position, index + 1, pages.size());
    String heading = screen == CROP
        ? cropLabelText() + (batchCropNavigation() ? " " + position : "")
        : screen == FILTER ? a.getString(R.string.scan_caption_enhance) + " " + position : a.store.title(page.doc);
    TextView title = label(heading, 18, WHITE);
    title.setSingleLine(true);
    title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    if (screen == EDIT || screen == ADJUST) {
      title.setPaintFlags(title.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
      title.setContentDescription(a.getString(R.string.scan_caption_rename_document));
      TitleRename.attach(
          title,
          () ->
              a.input(
                  a.getString(R.string.scan_caption_document_name),
                  a.store.title(page.doc),
                  n -> {
                    if (!n.isEmpty()) {
                      a.store.rename(page.doc, n);
                      show();
                    }
                  }));
    }
    top.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
    if (screen == FILTER && pages.size()>1) {
      CheckBox all = new CheckBox(a);
      all.setText(a.getString(R.string.scan_caption_apply_to_all_pages));
      all.setTextColor(WHITE);
      all.setButtonTintList(android.content.res.ColorStateList.valueOf(TEAL));
      all.setChecked(applyAll);
      all.setEnabled(!batchEdit);
      all.setOnCheckedChangeListener((v, checked) -> {
        applyAll = checked;
        allTickedHere = checked;
        if (!batchEdit) ScanPreferences.applyFilterToAll(a, checked);
      });
      top.addView(all);
    }
    if (screen == FILTER && batchEdit) {
      TextView cancelBatch = label(a.getString(R.string.scan_caption_cancel), 13, WHITE);
      cancelBatch.setFocusable(true);
      cancelBatch.setOnClickListener(v -> back());
      top.addView(cancelBatch, new LinearLayout.LayoutParams(dp(60), -1));
    }
    if (screen == EDIT) topButton(top, "⋮", a.getString(R.string.scan_caption_page_options), this::options, false);
    if (screen == CROP) {
      undoButton = historyButton("undo-2", R.string.scan_caption_undo, () -> step(true));
      redoButton = historyButton("redo-2", R.string.scan_caption_redo, () -> step(false));
      top.addView(undoButton, new LinearLayout.LayoutParams(dp(48), -1));
      top.addView(redoButton, new LinearLayout.LayoutParams(dp(48), -1));
      refreshHistory();
      topButton(top, "⋮", a.getString(R.string.scan_caption_crop_options), () ->
          new AlertDialog.Builder(a).setTitle(a.getString(R.string.scan_caption_crop_options))
              .setMultiChoiceItems(new String[]{a.getString(R.string.scan_caption_flatten_page)},
                  new boolean[]{ProScanOptions.has(draftLookOptions, ProScanOptions.FLATTEN)},
                  (dialog, index, checked) -> draftLookOptions = ProScanOptions.set(draftLookOptions, ProScanOptions.FLATTEN, checked))
              .setPositiveButton(a.getString(R.string.scan_caption_done), null).show(), false);
      crop();
      return;
    }
    FrameLayout stage = new FrameLayout(a);
    stage.setBackgroundColor(0xff000000);
    android.content.res.Configuration shown = a.getResources().getConfiguration();
    // On a phone on its side the page switches go beside the page: a row would take a third of its height
    LinearLayout beside = (screen == FILTER || screen == ADJUST)
        && io.github.artcraftandroid.pdfcraft.ui.ComponentsKt.shortScreen(shown.screenWidthDp, shown.screenHeightDp)
        ? line(0xff000000) : null;
    if (beside == null) layout.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
    else {
      layout.addView(beside, new LinearLayout.LayoutParams(-1, 0, 1));
      beside.addView(stage, new LinearLayout.LayoutParams(0, -1, 1));
    }
    photo = new ImageView(a);
    photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
    if (screen == FILTER) photo.setPadding(dp(15), dp(15), dp(15), dp(15));
    else photo.setPadding(dp(5), dp(9), dp(5), dp(9));
    photo.setContentDescription(a.getString(R.string.scan_caption_processed_scan_preview));
    FrameLayout.LayoutParams imageArea = new FrameLayout.LayoutParams(-1, -1);
    if (screen == FILTER) imageArea.setMargins(dp(10), 0, dp(10), 0);
    stage.addView(photo, imageArea);
    if (a.openingCapturePreview != null) {
      Bitmap first = a.openingCapturePreview;
      if (page.turns % 4 != 0) {
        Matrix rotation = new Matrix();
        rotation.setRotate(90f * (page.turns % 4));
        first = Bitmap.createBitmap(first, 0, 0, first.getWidth(), first.getHeight(), rotation, true);
      }
      photo.setImageBitmap(first);
    } else if (previous != null) photo.setImageDrawable(previous);
    PageSwipe.enter(photo, a.pageEnter);
    a.pageEnter = 0;
    renderProgress = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
    renderProgress.setIndeterminate(true);
    stage.addView(renderProgress, new FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM));
    if ((screen == EDIT || batchFilterNavigation()) && pages.size() > 1) {
      final boolean filtering = screen == FILTER;
      // #1208: the page follows the finger and forward follows the layout direction (right in Arabic)
      final boolean follow = PageSwipes.follows(a);
      final ImageView swiped = photo;
      photo.setOnTouchListener(new PageSwipe(photo, index, pages.size(), follow, side -> a.pageEnter = side, to -> {
        PageSwipes.logMoved(index, to, swiped.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL, follow);
        if (filtering) jumpFilter(to);
        else jump(to);
      }));
    }
    if (screen != ADJUST) {
      LinearLayout cmp = line(0x00000000);
      FrameLayout.LayoutParams cp =
          new FrameLayout.LayoutParams(-2, dp(35), Gravity.RIGHT | Gravity.TOP);
      cp.topMargin = dp(6);
      cp.rightMargin = dp(8);
      stage.addView(cmp, cp);
      compare(cmp);
    }
    if (screen == EDIT || screen == FILTER) {
      FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, dp(36), Gravity.LEFT | Gravity.TOP);
      hp.topMargin = dp(6);
      hp.leftMargin = dp(8);
      stage.addView(historyButtons(), hp);
    }
    if (screen == FILTER || screen == ADJUST) pageOptions(beside, dp(shown.screenWidthDp / 2));
    photo.addOnLayoutChangeListener((view, left, topEdge, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
      if (view == photo && (right - left != oldRight - oldLeft ||
          bottom - topEdge != oldBottom - oldTop)) preview();
    });
    if (screen == EDIT) {
      pageNavigation(this::jump);
      LinearLayout bar = line(BAR);
      layout.addView(bar, new LinearLayout.LayoutParams(-1, dp(64)));
      action(bar, "＋", "Add", false, () -> a.addMenu());
      action(bar, "◉", "Retake", false, () -> a.retake(page));
      action(
          bar,
          "↶",
          "Left",
          false,
          () -> {
            page.turns = (page.turns + 3) % 4;
            storeEdit();
            preview();
          });
      action(
          bar,
          "◐",
          "Filter",
          false,
          () -> {
            remember();
            screen = FILTER;
            show();
          });
      action(
          bar,
          "⌗",
          cropLabel(),
          false,
          () -> {
            cropReturn = EDIT;
            draftCurve = page.curvedCrop;
            draftLookOptions = page.lookOptions;
            cropTurns = page.turns;
            cropOriginal = Images.corners(page.corners);
            screen = CROP;
            show();
          });
      done(bar, this::leave);
    } else if (screen == FILTER) {
      if (batchFilterNavigation()) pageNavigation(this::jumpFilter);
      filters();
    } else adjustments();
  }

  /** Undo and Redo for this page, always on screen: each page keeps its own steps. */
  private LinearLayout historyButtons() {
    LinearLayout pair = new LinearLayout(a);
    pair.setOrientation(LinearLayout.HORIZONTAL);
    pair.setBackground(a.bg(0xa9666666, 18));
    undoButton = historyButton("undo-2", R.string.scan_caption_undo, () -> step(true));
    redoButton = historyButton("redo-2", R.string.scan_caption_redo, () -> step(false));
    pair.addView(undoButton, new LinearLayout.LayoutParams(dp(48), -1));
    pair.addView(redoButton, new LinearLayout.LayoutParams(dp(48), -1));
    refreshHistory();
    return pair;
  }

  /**
   * Marks whether Undo and Redo can be used now. Crop's Undo is always open: a crop moved on
   * screen is not seen until it is taken.
   */
  void refreshHistory() {
    boolean draft = hasDraft();
    enableHistory(undoButton, screen == CROP || draft || PageHistory.canUndo(page.id));
    enableHistory(redoButton, !draft && PageHistory.canRedo(page.id));
  }

  private static void enableHistory(View button, boolean enabled) {
    if (button == null) return;
    button.setEnabled(enabled);
    button.setAlpha(enabled ? 1f : .35f);
  }

  private View historyButton(String icon, int caption, Runnable click) {
    ImageView b = new ImageView(a);
    b.setImageDrawable(new LineIcon(icon, WHITE));
    b.setScaleType(ImageView.ScaleType.FIT_CENTER);
    b.setPadding(dp(12), dp(7), dp(12), dp(7));
    b.setContentDescription(a.getString(caption));
    b.setFocusable(true);
    b.setOnClickListener(v -> click.run());
    return b;
  }

  /** A change on the Enhance screen that is not stored yet (Batch Edit stores it on leaving). */
  private boolean hasDraft() {
    return screen == FILTER && snapshot != null && filterChanged();
  }

  /** Whether the crop on screen differs from the page's stored one. */
  private boolean cropDrafted() {
    if (cropper == null) return false;
    if (cropTurns % 4 != page.turns % 4 || draftCurve != page.curvedCrop || draftLookOptions != page.lookOptions) return true;
    float[] shown = remap(cropper.q, 4 - cropTurns), stored = Images.corners(page.corners);
    for (int i = 0; i < 8; i++) if (Math.abs(shown[i] - stored[i]) > 1e-4f) return true;
    return false;
  }

  /**
   * Undo ([back]) or Redo on this page. A change still only on screen is stored first, so Undo takes
   * it back and Redo brings it again; a step stored on several pages goes back on all of them.
   */
  void step(boolean back) {
    if (a.busy) return;
    try {
      if (back) {
        if (screen == CROP && cropDrafted()) acceptCrop();
        else if (hasDraft()) storeEdit(false, true);
      }
      boolean moved = back ? PageHistory.undo(a.store, page.id) : PageHistory.redo(a.store, page.id);
      if (moved) {
        List<Long> ids = new ArrayList<>();
        for (Store.Page p : pages) ids.add(p.id);
        Map<Long, Store.Page> stored = a.store.pagesById(ids);
        for (Store.Page p : pages) {
          Store.Page now = stored.get(p.id);
          if (now == null) continue;
          PageHistory.recipe(now).into(p);
          p.ocr = now.ocr;
          p.ocrLayout = now.ocrLayout;
        }
        stepped = true;
        remember();
        draftCurve = page.curvedCrop;
        draftLookOptions = page.lookOptions;
        cropTurns = page.turns;
        cropOriginal = Images.corners(page.corners);
        cropFullTapped = false;
      }
      show();
    } catch (RuntimeException e) {
      a.error(e);
    }
  }

  void jump(int n) {
    if (n >= 0 && n < pages.size()) {
      a.active = pages.get(n).id;
      a.draw();
    }
  }

  void storeEdit() {
    storeEdit(false);
  }

  void storeEdit(boolean applyToAll) {
    storeEdit(applyToAll, true);
  }

  void storeEdit(boolean applyToAll, boolean clearCurrentOcr) {
    if (clearCurrentOcr) page.ocr = "";
    page.batchRender = pages.size() > 1;
    // A quarter turn reaches the other pages only in Batch Edit: Apply to All is about the look (#825).
    a.store.edit(page, applyToAll, applyToAll && batchEdit ? rotationDelta() : 0,
        batchEdit && a.batch != null ? a.batch.ids() : null);
    refreshHistory();
  }

  private int pageOptionMask() {
    return ProScanOptions.FLATTEN | ProScanOptions.FILL | ProScanOptions.fingerBit(page.filter);
  }

  private int rotationDelta() {
    if (snapshot == null || snapshot.length <= 4) return 0;
    int delta = page.turns - snapshot[4];
    if (delta > 2) delta -= 4;
    else if (delta < -2) delta += 4;
    return delta;
  }

  /** Whether the page was turned or cropped since the editor opened (#1043, Edit Text). */
  boolean geometryChanged() {
    return snapshot == null || (snapshot.length > 4 && page.turns != snapshot[4])
        || !Objects.equals(page.corners, snapshotCorners) || page.curvedCrop != snapshotCurvedCrop;
  }

  boolean filterChanged() {
    return snapshot == null || page.filter != snapshot[0]
        || page.brightness != snapshot[1] || page.contrast != snapshot[2]
        || page.sharpness != snapshot[3] || (snapshot.length > 4 && page.turns != snapshot[4])
        || (snapshot.length > 5 && page.lookOptions != snapshot[5])
        || !Objects.equals(page.corners, snapshotCorners) || page.curvedCrop != snapshotCurvedCrop
        || !Objects.equals(page.ink, snapshotInk) || !Objects.equals(page.ocr, snapshotOcr)
        || !Objects.equals(page.ocrLayout, snapshotOcrLayout);
  }

  /** Whether this visit changed the page's look: its filter, adjustments or options, not its marks, turn or crop. */
  private boolean lookChanged() {
    return snapshot == null || page.filter != snapshot[0]
        || page.brightness != snapshot[1] || page.contrast != snapshot[2] || page.sharpness != snapshot[3]
        || (snapshot.length > 5 && page.lookOptions != snapshot[5]);
  }

  /**
   * Stores what this visit to Enhance changed. The look goes to every page only when the look is
   * what changed (or Apply to All was ticked here): signing or turning one page used to give its
   * filter to all the others and clear their recognized text.
   */
  void storeVisit() {
    boolean changed = filterChanged();
    if (changed || leavePropagates())
      storeEdit(applyAll && (batchEdit || allTickedHere || lookChanged()), changed);
  }

  /**
   * Leaving a page copies its look to the others only when this visit changed the look or ticked
   * Apply to All Pages (#849). The box is remembered ticked, so opening one page and going back used
   * to copy that page's options onto every page that differed, and every master was made again.
   */
  private boolean leavePropagates() {
    return applyAll && allTickedHere && applyAllChanges();
  }

  boolean applyAllChanges() {
    if (pages.size() < 2) return false;
    if (batchEdit && rotationDelta() != 0) return true;
    int optionMask = pageOptionMask();
    for (Store.Page other : pages) {
      if (other.id != page.id && (other.filter != page.filter
          || other.brightness != page.brightness || other.contrast != page.contrast
          || other.sharpness != page.sharpness
          || ((other.lookOptions ^ page.lookOptions) & optionMask) != 0)) return true;
    }
    return false;
  }

  /** Batch Edit's Cancel (#824): every page goes back to how it was when the pass started. */
  void cancelBatch() {
    snapshot = null;
    batchEdit = false;
    if (a.batch != null) {
      a.batch.restore(a.store);
      a.batch = null;
    }
    a.active = 0;
    a.draw();
  }

  /** Batch Edit's Enhance step moves between all pages to see the one filter on each (#825). */
  boolean batchFilterNavigation() {
    return batchEdit && screen == FILTER && pages.size() > 1;
  }

  /** Batch Edit (#825): store this page's look for all pages and open page [n] on Enhance. */
  void jumpFilter(int n) {
    if (n < 0 || n >= pages.size() || n == index) return;
    // after Undo or Redo the page stays as it is: only a change made since reaches the others
    if (filterChanged() || (!stepped && applyAllChanges())) storeEdit(true, filterChanged());
    snapshot = null;
    a.active = pages.get(n).id;
    a.nextEditor = FILTER;
    a.draw();
  }

  /** Batch Edit's Crop step moves between all pages (#824). */
  boolean batchCropNavigation() {
    return batchEdit && screen == CROP && cropReturn != FILTER && pages.size() > 1;
  }

  void leave() {
    a.batch = null;
    NeighbourPreviews.clear();
    if (a.embeddedScan() && !a.extractAfterScan
        && a.getIntent().getBooleanExtra(ScanActivity.EXTRA_INSERT, false)) {
      a.openScannedPdf();
      return;
    }
    if (a.embeddedScan() && pages.stream().anyMatch(item -> item.galleryPending))
      a.publishScansToGallery(page.doc, 0);
    a.active = 0;
    a.draw();
  }

  void detach() {
    generation.incrementAndGet();
    surfaceGeneration.incrementAndGet();
  }

  boolean back() {
    if (a.busy) return true;
    if (screen == CROP && batchEdit && cropReturn != FILTER) {
      cancelBatch();
      return true;
    }
    if (screen == EDIT) {
      leave();
      return true;
    }
    if (screen == ADJUST) {
      if (adjustmentBackup != null) {
        page.contrast = adjustmentBackup[0];
        page.brightness = adjustmentBackup[1];
        page.sharpness = adjustmentBackup[2];
        if (adjustmentBackup.length > 3) page.lookOptions = adjustmentBackup[3];
      }
      adjustmentBackup = null;
      screen = FILTER;
      show();
      return true;
    }
    if (screen == FILTER) {
      if (batchEdit) {
        cancelBatch();
        return true;
      }
      if (a.embeddedScan()) {
        storeVisit();
        snapshot = null;
        if (a.getIntent().getBooleanExtra(ScanActivity.EXTRA_INSERT, false)) {
          a.openScannedPdf();
          return true;
        }
        screen = EDIT;
        show();
        return true;
      }
      revert();
      a.store.edit(page);
      draftCurve = page.curvedCrop;
      draftLookOptions = page.lookOptions;
      cropTurns = page.turns;
      cropOriginal = Images.corners(page.corners);
      screen = CROP;
      show();
      return true;
    }
    screen = cropReturn;
    show();
    return true;
  }

  void options() {
    String[] names = {a.getString(R.string.scan_caption_read_text), a.getString(R.string.scan_caption_view_saved_text), a.getString(R.string.scan_caption_move_earlier), a.getString(R.string.scan_caption_move_later), a.getString(R.string.scan_caption_remove_page), a.getString(R.string.scan_caption_split_book_spread)};
    new AlertDialog.Builder(a)
        .setItems(
            names,
            (dlg, i) -> {
              switch (i) {
                case 0:
                  a.readText(page);
                  break;
                case 1:
                  a.openSavedText(page);
                  break;
                case 2:
                  if (index > 0) {
                    a.store.swap(page, pages.get(index - 1));
                    a.draw();
                  }
                  break;
                case 3:
                  if (index + 1 < pages.size()) {
                    a.store.swap(page, pages.get(index + 1));
                    a.draw();
                  }
                  break;
                case 5:
                  a.splitStoredSpread(page);
                  break;
                case 4:
                  a.confirm(
                      a.getString(R.string.scan_caption_remove_this_page),
                      () -> {
                        a.store.remove(page);
                        leave();
                      });
                  break;
              }
            })
        .show();
  }

  void preview() {
    int id = generation.incrementAndGet();
    final ImageView dst = photo;
    if (dst == null || dst.getWidth() == 0 || dst.getHeight() == 0) return;
    int previewPixels = previewPixels(dst);
    Store.Page current = new Store.Page();
    current.file = page.file;
    current.curvedCrop = page.curvedCrop;
    current.batchRender = page.batchRender;
    current.turns = page.turns;
    current.filter = page.filter;
    current.corners = page.corners;
    current.brightness = page.brightness;
    current.contrast = page.contrast;
    current.sharpness = page.sharpness;
    current.lookOptions = page.lookOptions;
    current.ink = page.ink;
    boolean adjusting = screen == ADJUST;
    boolean pickingFilter = screen == FILTER;
    boolean multiPage = pages.size() > 1;
    final boolean needsFirstImage = dst.getDrawable() == null;
    final ProgressBar progress = renderProgress;
    // #1208: the page view keeps the pages either side made, so a swipe shows them at once
    final boolean keepNeighbours = screen == EDIT && pages.size() > 1;
    final String recipe = keepNeighbours ? ProScanFinishOption.recipe(a) : null;
    final String keptKey = keepNeighbours ? NeighbourPreviews.key(page, previewPixels, recipe) : null;
    Bitmap kept = keptKey == null || held ? null : NeighbourPreviews.get(keptKey);
    if (kept != null) {
      dst.setImageBitmap(kept);
      progress.setVisibility(View.GONE);
      makeNeighbours(id, previewPixels, recipe);
      if (filterThumbnails != null) {
        a.worker.execute(filterThumbnails);
        filterThumbnails = null;
      }
      return;
    }
    progress.setVisibility(View.VISIBLE);
    a.worker.execute(
        () -> {
          if (generation.get() != id) return;
          try {
            // #849: a page whose Pro Scan master is already made opens straight on it (a decode),
            // not on the unprocessed photo first, which looked like the page being made again
            if (needsFirstImage && !(!adjusting && ProScanPageCache.ready(a.store, current))) {
              Bitmap first = draftPreview(current);
              if (first != null) a.handler.post(() -> {
                if (generation.get() == id && !held && a.editor == this && !a.isDestroyed())
                  dst.setImageBitmap(first);
                else first.recycle();
              });
            }
            if (generation.get() != id) return;
            Bitmap result;
            if (adjusting) result = Images.renderAdjustmentPreview(a.store, current, multiPage);
            else if (pickingFilter) result = Images.renderLive(a.store, current, previewPixels);
            else result = Images.render(a.store, current, previewPixels);
            a.handler.post(
                () -> {
                  if (generation.get() == id && !held && a.editor == this && !a.isDestroyed()) {
                    dst.setImageBitmap(result);
                    progress.setVisibility(View.GONE);
                    if (keptKey != null) {
                      NeighbourPreviews.put(keptKey, result);
                      makeNeighbours(id, previewPixels, recipe);
                    }
                  } else result.recycle();
                });
          } catch (Exception | LinkageError | OutOfMemoryError e) {
            a.handler.post(
                () -> {
                  if (generation.get() == id && a.editor == this) {
                    progress.setVisibility(View.GONE);
                    a.error(e);
                  }
                });
          }
        });
    if (filterThumbnails != null) {
      a.worker.execute(filterThumbnails);
      filterThumbnails = null;
    }
  }

  /**
   * Makes the previews of the pages either side of this one, after its own, while it stays on
   * screen (#1208). A Pro Scan page whose master is not made yet is left to the page queue: making
   * it here would race the background work for the same page.
   */
  private void makeNeighbours(int id, int previewPixels, String recipe) {
    for (int n : new int[] {index + 1, index - 1}) {
      if (n < 0 || n >= pages.size()) continue;
      Store.Page q = copyLook(pages.get(n));
      String key = NeighbourPreviews.key(q, previewPixels, recipe);
      if (NeighbourPreviews.has(key)) continue;
      a.worker.execute(() -> {
        if (generation.get() != id || a.editor != this || a.isDestroyed()) return;
        try {
          if (q.filter == 3 && !ProScanPageCache.ready(a.store, q)) return;
          Bitmap made = Images.render(a.store, q, previewPixels);
          if (generation.get() == id) NeighbourPreviews.put(key, made);
          else made.recycle();
        } catch (Exception | LinkageError | OutOfMemoryError skipped) {
          // only a head start: the page is made as before when it is opened
        }
      });
    }
  }

  /** The fields of [p] a page preview is made from, apart from the editor's live page. */
  private static Store.Page copyLook(Store.Page p) {
    Store.Page c = new Store.Page();
    c.id = p.id;
    c.doc = p.doc;
    c.file = p.file;
    c.curvedCrop = p.curvedCrop;
    c.batchRender = p.batchRender;
    c.turns = p.turns;
    c.filter = p.filter;
    c.corners = p.corners;
    c.brightness = p.brightness;
    c.contrast = p.contrast;
    c.sharpness = p.sharpness;
    c.lookOptions = p.lookOptions;
    c.ink = p.ink;
    return c;
  }

  private Bitmap draftPreview(Store.Page current) {
    return Images.draftPreview(a.store, current, 512);
  }

  void compare(LinearLayout l) {
    TextView b = label(a.getString(R.string.scan_caption_compare), 14, WHITE);
    b.setContentDescription(a.getString(R.string.scan_caption_hold_to_compare_before_enhancement));
    compareButton = b;
    b.setVisibility(page.filter == 0 ? View.GONE : View.VISIBLE);
    b.setBackground(a.bg(0xa9666666, 15));
    l.addView(b, new LinearLayout.LayoutParams(dp(90), dp(28)));
    b.setOnTouchListener(
        (v, event) -> {
          switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
              held = true;
              v.setPressed(true);
              showUnfilteredCrop();
              return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
              held = false;
              v.setPressed(false);
              preview();
              v.performClick();
              return true;
            default:
              return true;
          }
        });
  }

  private static int previewPixels(ImageView view) {
    // Sample the saved page at the physical resolution of the available image area.
    return Math.max(1, Math.max(view.getWidth() - view.getPaddingLeft() - view.getPaddingRight(),
                               view.getHeight() - view.getPaddingTop() - view.getPaddingBottom()));
  }

  private void showUnfilteredCrop() {
    final int previewPixels = previewPixels(photo);
    final boolean proScan = page.filter == 3;
    String key = page.file + "|" + page.corners + "|" + page.turns + "|" + page.filter + "|" + page.curvedCrop + "|" + page.lookOptions + "|" + previewPixels + ProScanFinishOption.recipe(a);
    if (key.equals(compareKey) && compareBitmap != null) {
      photo.setImageBitmap(compareBitmap);
      return;
    }
    Store.Page neutral = new Store.Page();
    neutral.file = page.file;
    neutral.curvedCrop = page.curvedCrop;
    neutral.turns = page.turns;
    neutral.corners = page.corners;
    neutral.lookOptions = page.lookOptions & ~ProScanOptions.fingerBit(0);
    ImageView destination = photo;
    int request = generation.incrementAndGet();
    a.worker.execute(() -> {
      if (request != generation.get()) return;
      try {
        Bitmap result = proScan ? ProScanPageCache.before(a.store, neutral, previewPixels)
            : Images.renderBase(a.store, neutral, previewPixels);
        a.handler.post(() -> {
          if (request != generation.get() || !held || a.editor != this || a.isDestroyed()) {
            result.recycle();
            return;
          }
          compareKey = key;
          compareBitmap = result;
          destination.setImageBitmap(result);
        });
      } catch (Exception | LinkageError | OutOfMemoryError failure) {
        a.handler.post(() -> {
          if (held && request == generation.get() && a.editor == this) a.error(failure);
        });
      }
    });
  }

  private String cropLabelText() {
    return a.getString(ScanFlowFacts.needsReview(page.corners)
        ? R.string.scan_caption_review_crop : R.string.scan_caption_crop);
  }

  private String cropLabel() {
    return ScanFlowFacts.needsReview(page.corners) ? a.getString(R.string.scan_caption_review_crop) : "Crop";
  }

  void crop() {
    try {
      PageJpeg working = PageJpeg.describe(new File(a.store.photos, page.file));
      cropWorking = working;
      if (source == null && working.slowToRead()) {
        readForCrop(working);
        return;
      }
      if (source == null) source = working.read(1080);
      Bitmap display = source;
      if (cropTurns % 4 != 0) {
        Matrix m = new Matrix();
        m.setRotate(90 * (cropTurns % 4));
        display = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), m, true);
      }
      cropper = new CropView(a, display, remap(cropOriginal, cropTurns));
      cropper.setBackgroundColor(0xff000000);
      // The ordinary crop view has 10dp side and bottom margins and a 15dp image inset.
      LinearLayout.LayoutParams imageArea = new LinearLayout.LayoutParams(-1, 0, 1);
      imageArea.setMargins(dp(10), 0, dp(10), dp(10));
      cropper.setPadding(dp(15), dp(15), dp(15), dp(15));
      layout.addView(cropper, imageArea);
      if (batchCropNavigation()) {
        // a page turns the way the text runs, as on Edit and Enhance
        cropper.onSwipe = step ->
            jumpCrop(index + (cropper.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -step : step));
        pageNavigation(this::jumpCrop);
      }
      LinearLayout bar = line(BAR);
      bar.setPadding(dp(12), 0, dp(12), 0);
      layout.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));
      action(bar, "↶", "Left", false, () -> rotateCrop(3));
      action(bar, "↷", "Right", false, () -> rotateCrop(1));
      final TextView[] cropMode = new TextView[1];
      cropMode[0] =
          action(
              bar,
              "⛶",
              cropFullTapped ? "Auto Detect" : "All",
              false,
              () -> {
                cropper.q =
                    cropFullTapped
                        ? remap(Images.guess(a.store, new File(a.store.photos, page.file), source), cropTurns)
                        : Images.corners(Store.FULL);
                cropFullTapped = !cropFullTapped;
                cropMode[0].setText(cropFullTapped ? a.getString(R.string.scan_caption_auto_detect) : a.getString(R.string.scan_caption_all));
                ((View) cropMode[0].getParent())
                    .setContentDescription(cropFullTapped ? a.getString(R.string.scan_caption_auto_detect) : a.getString(R.string.scan_caption_all));
                cropper.invalidate();
              });
      action(bar, "×", a.getString(R.string.scan_caption_cancel), false, this::back);
      action(
          bar,
          "→",
          "Next",
          false,
          () -> {
            acceptCrop();
            screen = FILTER;
            show();
          });
    } catch (Exception e) {
      a.error(e);
    }
  }

  private PageJpeg cropWorking;

  /**
   * A large photo whose working copy is gone (Android clears caches) takes seconds to read: it is
   * read beside the screen, on a thread of its own so it does not wait for the grid's pages.
   */
  private void readForCrop(PageJpeg working) {
    ProgressBar wait = new ProgressBar(a);
    LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(-1, 0, 1);
    middle.setMargins(dp(10), 0, dp(10), dp(10));
    FrameLayout space = new FrameLayout(a);
    space.setBackgroundColor(0xff000000);
    space.addView(wait, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
    layout.addView(space, middle);
    int request = generation.incrementAndGet();
    new Thread(() -> {
      Bitmap read = null;
      Throwable failed = null;
      try {
        read = working.read(1080);
      } catch (Exception | LinkageError | OutOfMemoryError e) {
        failed = e;
      }
      final Bitmap photo = read;
      final Throwable problem = failed;
      a.handler.post(() -> {
        if (request != generation.get() || a.editor != this || screen != CROP || a.isDestroyed()) {
          if (photo != null) photo.recycle();
          return;
        }
        if (problem != null) {
          a.error(problem);
          return;
        }
        source = photo;
        show();
      });
    }, "crop-photo").start();
  }

  /** Takes the crop on screen into the page. Batch Edit stores it at once, so moving pages keeps it. */
  private void acceptCrop() {
    // What Enhance changed before Crop opened is only on this screen in Batch Edit. It is stored
    // first, with its reach, because [remember] below makes this state the one later changes are
    // compared with.
    if (cropReturn == FILTER && snapshot != null) storeVisit();
    String corners = page.corners;
    int turns = page.turns, options = page.lookOptions;
    boolean curved = page.curvedCrop;
    page.curvedCrop = draftCurve;
    page.lookOptions = draftLookOptions;
    float[] selected = confirmedCorners(corners, turns, cropTurns, cropper, cropWorking.displayWidth, cropWorking.displayHeight);
    page.corners = CaptureScenes.editedCrop(corners, selected);
    page.turns = cropTurns % 4;
    if (!Objects.equals(corners, page.corners))
      page.ink = PageInk.resized(page.ink, Images.corners(corners), Images.corners(page.corners),
          cropWorking.displayWidth, cropWorking.displayHeight);
    boolean moved = !Objects.equals(corners, page.corners) || turns != page.turns
        || options != page.lookOptions || curved != page.curvedCrop;
    if (!batchEdit || moved) storeEdit();
    remember();
  }

  /** Confirming an untouched crop must not round the same corners down to the pixel grid again. */
  static float[] confirmedCorners(String previous, int turns, int cropTurns, CropView cropper, int width, int height) {
    float[] stored = Images.corners(previous);
    if (cropTurns == turns && Arrays.equals(cropper.q, remap(stored, cropTurns))) return stored;

    float[] selected = cropper.q;
    if (!CaptureScenes.preserveSource(previous) && !CertificateBounds.isCertificate(previous)) {
      boolean quarterTurn = (cropTurns & 1) != 0;
      selected = cropper.reviewedCorners(quarterTurn ? height : width, quarterTurn ? width : height);
    }
    return remap(selected, 4 - cropTurns);
  }

  /** Batch Edit (#824): keep this page's crop and open page [n] on Crop. */
  void jumpCrop(int n) {
    if (n < 0 || n >= pages.size() || n == index || cropper == null) return;
    try {
      acceptCrop();
    } catch (RuntimeException e) {
      a.error(e);
      return;
    }
    a.active = pages.get(n).id;
    a.nextEditor = CROP;
    a.draw();
  }

  /** A ‹ n / N › row; [go] receives the page index to open. */
  private void pageNavigation(java.util.function.IntConsumer go) {
    LinearLayout nav = line(DARK);
    layout.addView(nav, new LinearLayout.LayoutParams(-1, dp(48)));
    View prev = a.navigationIcon("‹", WHITE);
    prev.setContentDescription(a.getString(R.string.scan_caption_previous_page));
    prev.setEnabled(index > 0);
    prev.setAlpha(index > 0 ? 1f : .3f);
    prev.setOnClickListener(v -> go.accept(index - 1));
    nav.addView(prev, new LinearLayout.LayoutParams(0, -1, 1));
    nav.addView(label(a.getString(R.string.scan_photo_position, index + 1, pages.size()), 15, WHITE),
        new LinearLayout.LayoutParams(dp(110), -1));
    View next = a.navigationIcon("›", WHITE);
    next.setContentDescription(a.getString(R.string.scan_caption_next_page));
    next.setEnabled(index + 1 < pages.size());
    next.setAlpha(index + 1 < pages.size() ? 1f : .3f);
    next.setOnClickListener(v -> go.accept(index + 1));
    nav.addView(next, new LinearLayout.LayoutParams(0, -1, 1));
  }

  void rotateCrop(int n) {
    cropOriginal = remap(cropper.q, 4 - cropTurns);
    cropTurns = (cropTurns + n) % 4;
    show();
  }

  static float[] remap(float[] input, int turns) {
    float[] out = input.clone();
    for (int iteration = 0; iteration < (turns % 4); iteration++) {
      float[] next = new float[8];
      for (int j = 0; j < 4; j++) {
        int to = (j + 1) % 4;
        next[to * 2] = 1 - out[2 * j + 1];
        next[to * 2 + 1] = out[2 * j];
      }
      out = next;
    }
    return out;
  }

  private final android.util.LruCache<String, Bitmap> thumbnails = new android.util.LruCache<>(24);

  void filters() {
    HorizontalScrollView viewport = new HorizontalScrollView(a);
    viewport.setFillViewport(false);
    viewport.setHorizontalScrollBarEnabled(false);
    viewport.setBackgroundColor(BAR);
    layout.addView(viewport, new LinearLayout.LayoutParams(-1, dp(65)));
    LinearLayout strip = line(0xff000000);
    viewport.addView(strip, new HorizontalScrollView.LayoutParams(-2, -1));
    Store.Page neutral = new Store.Page();
    neutral.file = page.file;
    neutral.curvedCrop = page.curvedCrop;
    neutral.corners = page.corners;
    neutral.turns = page.turns;
    neutral.lookOptions = page.lookOptions;
    Store.Page base = new Store.Page();
    base.file = neutral.file;
    base.curvedCrop = neutral.curvedCrop;
    base.corners = neutral.corners;
    base.turns = neutral.turns;
    base.lookOptions = neutral.lookOptions & ~ProScanOptions.fingerBit(0);
    Map<Integer, ImageView> missing = new LinkedHashMap<>();
    String key = neutral.file + "|" + neutral.corners + "|" + neutral.turns + "|" + neutral.curvedCrop + "|" + neutral.lookOptions + ProScanFinishOption.recipe(a) + "|";
    boolean removeWatermark = RemoveWatermarkOption.offered(a);
    for (int preset : ScanFilters.DISPLAY_ORDER) {
      if (!ScanFilters.offered(preset, page.filter, removeWatermark)) continue;
      FrameLayout tile = new FrameLayout(a);
      tile.setContentDescription(ScanCaption.label(a, Images.FILTERS[preset]));
      tile.setFocusable(true);
      LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(69.5f), dp(65));
      size.gravity = Gravity.CENTER_VERTICAL;
      size.setMarginStart(dp(3));
      size.setMarginEnd(dp(3));
      GradientDrawable outline = new GradientDrawable();
      outline.setCornerRadius(dp(4));
      outline.setColor(BAR);
      tile.setBackground(outline);
      tile.setClipToOutline(true);
      strip.addView(tile, size);
      ImageView iv = new ImageView(a);
      iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
      iv.setPadding(dp(1), dp(1), dp(1), dp(1));
      Bitmap cached = thumbnails.get(key + preset);
      if (cached != null) iv.setImageBitmap(cached);
      else missing.put(preset, iv);
      tile.addView(iv, new FrameLayout.LayoutParams(-1, -1));
      TextView mark = label("", 24, WHITE);
      mark.setTag(preset);
      tile.addView(mark, new FrameLayout.LayoutParams(-1, -1));
      TextView cap = label(ScanCaption.label(a, Images.FILTERS[preset]), 10, WHITE);
      cap.setSingleLine(true);
      cap.setEllipsize(android.text.TextUtils.TruncateAt.END);
      cap.setMinHeight(dp(21));
      cap.setPadding(0, dp(2), 0, dp(2));
      FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
      tile.addView(cap, lp);
      selectMark(tile, preset == page.filter);
      tile.setOnClickListener(
          v -> {
            if (page.filter == preset) {
              adjustmentBackup = new int[] {page.contrast, page.brightness, page.sharpness, page.lookOptions};
              screen = ADJUST;
              show();
              return;
            }
            for (int i = 0; i < strip.getChildCount(); i++) {
              FrameLayout other = (FrameLayout) strip.getChildAt(i);
              selectMark(other, other == tile);
            }
            page.filter = preset;
            if (CertificateBounds.isCertificate(page.corners)) ScanPreferences.certificateFilter(a, preset);
            if (batchEdit && pages.size() > 1) {
              // One choice for the whole batch (#825): every page gets it now, Cancel restores them.
              storeEdit(true, true);
              remember();
              Toast.makeText(a, a.getString(R.string.scan_caption_filter_applied_to_all, pages.size()), Toast.LENGTH_SHORT).show();
              BatchEditSession.filterApplied(preset, pages.size());
            }
            if (compareButton != null) compareButton.setVisibility(preset == 0 ? View.GONE : View.VISIBLE);
            show();
          });
      if (preset == page.filter)
        viewport.post(() -> {
          if (tile.getRight() > viewport.getWidth()) viewport.scrollTo(tile.getRight() - viewport.getWidth(), 0);
        });
    }
    if (!missing.isEmpty()) {
      // The first layout submits the page render before any swatches on the same worker.
      int surface = surfaceGeneration.get();
      filterThumbnails = () -> {
        Bitmap input = null;
        try {
          if (surfaceGeneration.get() != surface) return;
          input = Images.renderBase(a.store, base, 130);
          for (Map.Entry<Integer, ImageView> entry : missing.entrySet()) {
            if (surfaceGeneration.get() != surface) return;
            int preset = entry.getKey();
            ImageView target = entry.getValue();
            Bitmap result;
            if (preset == 3) {
              result = ProScanPageCache.preview(a.store, neutral, 130);
            } else {
              Bitmap copy = input.copy(Bitmap.Config.ARGB_8888, true);
              try {
                result = ScanFilters.apply(copy, preset, 0, 0, Store.NEUTRAL_DETAIL, null, neutral.lookOptions);
              } catch (RuntimeException | LinkageError failure) {
                copy.recycle();
                throw failure;
              }
              if (result != copy) copy.recycle();
            }
            a.handler.post(() -> {
              thumbnails.put(key + preset, result);
              if (a.editor == this && !a.isDestroyed()) target.setImageBitmap(result);
            });
          }
        } catch (Exception | LinkageError | OutOfMemoryError failure) {
          a.handler.post(() -> {
            if (a.editor == this && a.active != 0 && !a.isDestroyed()) a.error(failure);
          });
        } finally {
          if (input != null) input.recycle();
        }
      };
    }
    LinearLayout tools = line(BAR);
    tools.setPadding(dp(16), 0, dp(16), 0);
    layout.addView(tools, new LinearLayout.LayoutParams(-1, dp(56)));
    if (EditorTabs.offered(a)) tabBar();
    // Images / Markup / Page (#1043): each tab shows its own tools; off, every tool in one row as before
    boolean tabs = EditorTabs.offered(a);
    if (!EditorTabs.showsFilters(toolsTab, tabs)) viewport.setVisibility(View.GONE);
    for (String tool : EditorTabs.tools(toolsTab, tabs, PageTitles.offered(a), PageTextEdit.offered(a))) {
      switch (tool) {
        case EditorTabs.RETAKE: action(tools, "◉", "Retake", false, () -> a.retake(page)); break;
        case EditorTabs.ROTATE:
          action(
              tools,
              "↶",
              "Left",
              false,
              () -> {
                page.turns = (page.turns + 3) % 4;
                show();
              });
          break;
        case EditorTabs.CROP:
          action(tools, "⌗", cropLabel(), false, () -> {
            cropReturn=FILTER;
            draftCurve=page.curvedCrop;
            draftLookOptions=page.lookOptions;
            cropTurns=page.turns;
            cropOriginal=Images.corners(page.corners);
            screen=CROP;
            show();
          });
          break;
        case EditorTabs.EXTRACT_TEXT:
          action(
              tools,
              "T",
              "Extract Text",
              false,
              () -> {
                if (!batchEdit) storeEdit();
                a.readText(page);
              });
          break;
        case EditorTabs.EDIT_TEXT:
          // Edit Text (#1043): change a recognized line on the page itself
          action(
              tools,
              "✏",
              "Edit Text",
              false,
              () -> {
                // keep the recognized lines unless the page was turned or cropped since: their
                // boxes would no longer sit on the words
                boolean moved = geometryChanged();
                if (!batchEdit) storeEdit(false, moved);
                if (moved) a.readText(page, true);
                else a.editText(page);
              });
          break;
        case EditorTabs.SIGN:
          action(
              tools,
              "✐",
              "Sign",
              false,
              () -> {
                // the recognized text stays unless the page was turned or cropped: Sign may be cancelled
                if (!batchEdit) storeEdit(false, geometryChanged());
                PageInk.show(a, page, true, this::show);
              });
          break;
        case EditorTabs.MARKUP_PEN:
          action(tools, "✎", a.getString(R.string.scan_caption_markup), false, () -> PageInk.show(a, page, false, this::show));
          break;
        case EditorTabs.PAGE_TITLE:
          // Page Title (#1043): the page's own title, on its tile and as the PDF's bookmark
          action(tools, "H", "Page Title", false, this::titlePage);
          break;
        default: break;
      }
    }
    done(
        tools,
        () -> {
          storeVisit();
          snapshot = null;
          boolean wasBatch = batchEdit;
          batchEdit = false;
          if (a.batch != null) {
            a.batch.finished("filter");
            a.batch = null;
          }
          if (a.embeddedScan() && !a.getIntent().getBooleanExtra(ScanActivity.EXTRA_INSERT, false)) {
            // A picture shared from another app opens its document right away (#1042).
            boolean shared = ScanFlowFacts.sharedIn(a.getIntent().getAction());
            boolean toDocument = ScanFlowFacts.straightToDocument(shared, ScanFlowFacts.optionOn(a));
            ScanFlowFacts.afterEnhance(toDocument, shared);
            if (toDocument) leave();
            else if (wasBatch) {
              // This screen holds only the pages the pass edited, and Apply to All ticked for it:
              // the page opens afresh, or the next look would reach pages that were not selected.
              a.active = page.id;
              a.nextEditor = EDIT;
              a.draw();
            } else {
              screen = EDIT;
              show();
            }
          } else leave();
          if (!a.embeddedScan() && page.galleryPending && !a.extractAfterScan) a.publishScansToGallery(page.doc,page.id);
          if (a.extractAfterScan) {
            a.extractAfterScan = false;
            a.readText(a.editor != null && a.editor.page.id == page.id ? a.editor.page : page);
          }
        });
  }

  private void pageOptions(LinearLayout beside, int width) {
    PageOptionStrip strip = new PageOptionStrip(a, page.filter, page.lookOptions, options -> {
      page.lookOptions = options;
      show();
    });
    if (beside == null) strip.attachBelow(layout);
    else strip.attachBeside(beside, width);
  }

  void selectMark(FrameLayout tile, boolean selected) {
    TextView mark = (TextView) tile.getChildAt(1);
    TextView caption = (TextView) tile.getChildAt(2);
    GradientDrawable d = new GradientDrawable();
    d.setCornerRadius(dp(4));
    d.setColor(selected ? 0x8019bc9c : 0);
    int width = selected ? Math.round(1.5f * a.getResources().getDisplayMetrics().density) : dp(1);
    d.setStroke(width, selected ? 0xff19bc9c : 0xff3a3a3c);
    mark.setBackground(d);
    mark.setPadding(0, 0, 0, dp(20));
    mark.setText(selected ? "━●━" : "");
    caption.setBackgroundColor(selected ? 0x00000000 : 0x94000000);
    tile.setSelected(selected);
  }

  int value() {
    return channel == 0 ? page.contrast : channel == 1 ? page.brightness : page.sharpness;
  }

  int displayValue() {
    return channel == 2 ? page.sharpness : (value() + 100) / 2;
  }

  void setValue(int v) {
    if (channel == 0) page.contrast = v;
    else if (channel == 1) page.brightness = v;
    else page.sharpness = v;
  }

  /**
   * Colours an action's symbol, whatever view draws it: a line icon (ImageView), a text glyph
   * (TextView) or a drawn icon. Contrast's glyph became a line icon in #829, so casting it to a
   * TextView crashed the Adjust screen (#1039).
   */
  static void tintSymbol(View symbol, int color) {
    if (symbol instanceof TextView) ((TextView) symbol).setTextColor(color);
    else if (symbol instanceof ImageView)
      ((ImageView) symbol).setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
  }

  void adjustments() {
    LinearLayout row = line(0xff000000);
    layout.addView(row, new LinearLayout.LayoutParams(-1, dp(65)));
    SeekBar slider = new SeekBar(a);
    slider.setContentDescription(new String[] {a.getString(R.string.scan_caption_contrast), a.getString(R.string.scan_caption_brightness), a.getString(R.string.scan_caption_details)}[channel]);
    slider.setMax(100);
    android.content.res.ColorStateList accent = android.content.res.ColorStateList.valueOf(TEAL);
    slider.setProgressTintList(accent);
    slider.setThumbTintList(accent);
    slider.setProgress(displayValue());
    row.addView(slider, new LinearLayout.LayoutParams(0, -2, 1));
    sliderText = label("" + displayValue(), 14, WHITE);
    row.addView(sliderText, new LinearLayout.LayoutParams(dp(48), -1));
    slider.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onStartTrackingTouch(SeekBar s) {}

          public void onStopTrackingTouch(SeekBar s) {
            preview();
          }

          public void onProgressChanged(SeekBar s, int n, boolean user) {
            if (user) {
              setValue(channel == 2 ? n : 2 * n - 100);
              sliderText.setText("" + n);
              preview();
            }
          }
        });
    LinearLayout bar = line(0xff000000);
    layout.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));
    topButton(bar, "×", a.getString(R.string.scan_caption_cancel_adjustments), this::back, false);
    String[] icons = {"◑", "☀", "◇"}, names = {a.getString(R.string.scan_caption_contrast), a.getString(R.string.scan_caption_brightness), a.getString(R.string.scan_caption_details)};
    for (int i = 0; i < 3; i++) {
      final int k = i;
      TextView t =
          action(
              bar,
              icons[i],
              names[i],
              false,
              () -> {
                channel = k;
                show();
              });
      if (i == channel) {
        t.setTextColor(TEAL);
        LinearLayout control = (LinearLayout) t.getParent();
        tintSymbol(control.getChildAt(0), TEAL);
        control.setSelected(true);
      }
    }
    topButton(
        bar,
        "✓",
        a.getString(R.string.scan_caption_apply_adjustments),
        () -> {
          adjustmentBackup = null;
          screen = FILTER;
          show();
        },
        false);
  }
}
