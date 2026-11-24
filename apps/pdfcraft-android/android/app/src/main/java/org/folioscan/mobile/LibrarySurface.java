package org.folioscan.mobile;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.text.DateFormat;
import java.util.*;

final class LibrarySurface {
  static final int ME = 3, SCAN_SETTINGS = 4;
  final ScanActivity a;
  LinearLayout content;
  static final int BLACK = 0xff212121, GRAY = 0xff858585, TEAL = 0xff00ae95, WHITE = Color.WHITE;

  LibrarySurface(ScanActivity a) {
    this.a = a;
  }

  int dp(int n) {
    return a.dp(n);
  }

  TextView label(String text, int size, int color) {
    TextView t = a.text(text, size, color, false);
    t.setGravity(Gravity.CENTER);
    return t;
  }

  void screen() {
    a.getWindow().setStatusBarColor(WHITE);
    a.getWindow().setNavigationBarColor(WHITE);
    a.getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    LinearLayout frame = a.col();
    frame.setBackgroundColor(WHITE);
    a.setContentView(frame);
    FrameLayout surface = new FrameLayout(a);
    frame.addView(surface, new LinearLayout.LayoutParams(-1, 0, 1));
    ScrollView scroll = new ScrollView(a);
    surface.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    content = a.col();
    content.setPadding(dp(16), dp(12), dp(16), dp(62));
    scroll.addView(content);
    if (a.libraryTab == ME || a.libraryTab == SCAN_SETTINGS) {
      showPreferences();
      if (a.libraryTab == ME) navigation(frame);
      return;
    }
    TextView search =
        a.text(a.query.isEmpty() ? a.getString(R.string.scan_caption_search) : a.query, 15, a.query.isEmpty() ? GRAY : BLACK, false);
    search.setGravity(Gravity.CENTER_VERTICAL);
    search.setPadding(dp(13), 0, dp(12), 0);
    search.setBackground(a.bg(0xfff5f5f5, 5));
    search.setContentDescription(a.getString(R.string.scan_caption_search_documents));
    search.setFocusable(true);
    search.setOnClickListener(
        v ->
            a.input(
                a.getString(R.string.scan_caption_search_documents),
                a.query,
                q -> {
                  a.query = q;
                  if (!q.isEmpty()) a.libraryTab = 1;
                  a.draw();
                }));
    content.addView(search, new LinearLayout.LayoutParams(-1, dp(40)));
    if (a.libraryTab != 1) {
      a.space(content, 10);
      String[][] keys = {
        {"Smart Scan", "PDF Tools", "Import Images", "Import Files"},
        {"Read Text", "Filter", "Crop", "All"}
      };
      int[][] colors = {
        {0xff13b6aa, 0xfffa795f, 0xff13b6aa, 0xff4b88f4},
        {0xff13b6aa, 0xff4b88f4, 0xff4b88f4, 0xff37b481}
      };
      for (int r = 0; r < keys.length; r++) {
        LinearLayout row = a.row(content);
        for (int k = 0; k < keys[r].length; k++) {
          String item = keys[r][k];
          LinearLayout tile = a.col();
          tile.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
          row.addView(tile, new LinearLayout.LayoutParams(0, dp(82), 1));
          tile.addView(
              new UiIcon(a, item, colors[r][k], true),
              new LinearLayout.LayoutParams(dp(43), dp(43)));
          a.space(tile, 4);
          tile.addView(label(ScanCaption.label(a, item), 13, BLACK));
          tile.setContentDescription(ScanCaption.label(a, item));
          tile.setFocusable(true);
          tile.setOnClickListener(v -> tool(item));
        }
      }
    }
    List<Store.Doc> docs = a.store.docs(a.query);
    String header = a.libraryTab == 1 ? a.getString(R.string.scan_caption_files) : a.libraryTab == 2 ? a.getString(R.string.scan_caption_local_tools) : a.getString(R.string.scan_caption_recents);
    LinearLayout heading = a.row(content);
    TextView name = a.text(header, 21, BLACK, true);
    heading.addView(name, new LinearLayout.LayoutParams(0, dp(50), 1));
    name.setGravity(Gravity.CENTER_VERTICAL);
    if (a.libraryTab == 0) {
      TextView all = label(a.getString(R.string.scan_caption_view_all), 13, GRAY);
      all.setOnClickListener(
          v -> {
            a.libraryTab = 1;
            a.draw();
          });
      heading.addView(all, new LinearLayout.LayoutParams(-2, dp(50)));
    }
    if (a.libraryTab == 2) {
      for (String item :
          new String[] {
            "Smart Scan",
            "Import Images",
            "Import Files",
            "PDF Tools",
            "Read Text",
            "Filter",
            "Crop"
          }) {
        TextView itemView = a.text(ScanCaption.label(a, item), 17, BLACK, false);
        itemView.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(itemView, new LinearLayout.LayoutParams(-1, dp(48)));
        itemView.setOnClickListener(v -> tool(item));
      }
    } else if (docs.isEmpty()) {
      LinearLayout empty = a.col();
      empty.setGravity(Gravity.CENTER);
      content.addView(empty);
      a.space(empty, 45);
      empty.addView(
          new UiIcon(a, "Empty", 0xff7caaa7, false), new LinearLayout.LayoutParams(dp(88), dp(88)));
      a.space(empty, 10);
      empty.addView(
          label(a.query.isEmpty() ? a.getString(R.string.scan_caption_no_recent_file) : a.getString(R.string.scan_caption_no_matching_documents), 17, GRAY));
      a.space(empty, 12);
      TextView newScan = label(a.query.isEmpty() ? a.getString(R.string.scan_caption_scan_new_docs) : a.getString(R.string.scan_caption_clear_search), 15, TEAL);
      newScan.setOnClickListener(
          v -> {
            if (!a.query.isEmpty()) {
              a.query = "";
              a.draw();
            } else a.launchCamera(0);
          });
      empty.addView(newScan, new LinearLayout.LayoutParams(-2, dp(42)));
    } else {
      int shown = 0;
      for (Store.Doc d : docs) {
        if (a.libraryTab == 0 && shown++ >= 8) break;
        LinearLayout card = a.row(content);
        card.setPadding(0, dp(5), 0, dp(5));
        ImageView pic = new ImageView(a);
        pic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        card.addView(pic, new LinearLayout.LayoutParams(dp(47), dp(63)));
        List<Store.Page> pages = a.store.pages(d.id);
        if (!pages.isEmpty()) loadThumbnail(pic, d, pages.get(0));
        LinearLayout info = a.col();
        info.setPadding(dp(12), 0, 0, 0);
        card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        info.addView(a.text(d.title, 17, BLACK, true));
        info.addView(
            a.text(
                a.pageCount(d.count)
                    + "   "
                    + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(d.updated)),
                13,
                GRAY,
                false));
        card.setContentDescription(d.title);
        card.setFocusable(true);
        card.setOnClickListener(
            v -> {
              a.doc = d.id;
              a.active = 0;
              a.draw();
            });
      }
    }
    UiIcon shot = new UiIcon(a, "Camera", WHITE, false);
    shot.setBackground(a.bg(TEAL, 36));
    shot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    shot.setPadding(dp(12), dp(12), dp(12), dp(12));
    shot.setContentDescription(a.getString(R.string.scan_caption_scan_with_camera));
    shot.setFocusable(true);
    shot.setOnClickListener(v -> a.launchCamera(0));
    FrameLayout.LayoutParams fab =
        new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.RIGHT | Gravity.BOTTOM);
    fab.rightMargin = dp(20);
    fab.bottomMargin = dp(15);
    surface.addView(shot, fab);
    navigation(frame);
  }

  private void loadThumbnail(ImageView pic, Store.Doc doc, Store.Page page) {
    String key = doc.id + "/" + doc.updated + "/" + page.id;
    android.graphics.Bitmap cached = a.documentThumbnails.get(key);
    if (cached != null) {
      pic.setImageBitmap(cached);
      return;
    }
    // Queue the expensive learned filter only after the row enters the view hierarchy.
    pic.post(() -> {
      if (!pic.isAttachedToWindow() || a.worker.isShutdown()) return;
      java.util.concurrent.atomic.AtomicBoolean present = new java.util.concurrent.atomic.AtomicBoolean(true);
      pic.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
        public void onViewAttachedToWindow(View v) { present.set(true); }
        public void onViewDetachedFromWindow(View v) { present.set(false); }
      });
      a.worker.execute(() -> {
        if (!present.get()) return;
        try {
          android.graphics.Bitmap image = a.documentThumbnails.get(key);
          if (image == null) {
            image = Images.render(a.store, page, 124);
            a.documentThumbnails.put(key, image);
          }
          final android.graphics.Bitmap result = image;
          a.handler.post(() -> {
            if (pic.isAttachedToWindow()) pic.setImageBitmap(result);
          });
        } catch (Exception | OutOfMemoryError failure) {
          android.util.Log.w("PdfCraftScan", "Could not render document thumbnail", failure);
        }
      });
    });
  }

  private void showPreferences() {
    boolean scan = a.libraryTab == SCAN_SETTINGS;
    LinearLayout header = a.row(content);
    if (scan) {
      TextView back = label("←", 24, BLACK);
      back.setContentDescription(a.getString(R.string.scan_caption_back));
      back.setOnClickListener(v -> a.onBackPressed());
      header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(54)));
    }
    TextView name = a.text(scan ? a.getString(R.string.scan_caption_scan) : a.getString(R.string.scan_caption_me), 21, BLACK, true);
    name.setGravity(Gravity.CENTER_VERTICAL);
    header.addView(name, new LinearLayout.LayoutParams(-1, dp(54)));
    LinearLayout settingsRow = a.col();
    settingsRow.setGravity(Gravity.CENTER_VERTICAL);
    content.addView(settingsRow, new LinearLayout.LayoutParams(-1, dp(70)));
    settingsRow.addView(a.text(scan ? a.getString(R.string.scan_caption_enhance_mode) : a.getString(R.string.scan_caption_scan), 16, BLACK, false));
    if (scan) settingsRow.addView(a.text(ScanCaption.label(a, ScanFilters.NAMES[ScanPreferences.enhanceMode(a)]), 14, GRAY, false));
    if (scan) {
      scanSwitch(a.getString(R.string.scan_caption_high_resolution_gallery_imports), ScanPreferences.highResolution(a),
          v -> ScanPreferences.option(a, PageJpeg.HIGH_RESOLUTION, v));
      scanSwitch(a.getString(R.string.scan_caption_auto_adjust_borders), ScanPreferences.autoBorders(a), v -> ScanPreferences.option(a,"batch_borders",v));
      scanSwitch(a.getString(R.string.scan_caption_adjust_after_each_scan), ScanPreferences.reviewEach(a), v -> ScanPreferences.option(a,"batch_review",v));
      scanSwitch(a.getString(R.string.scan_caption_save_scans_to_gallery_after_scanning), ScanPreferences.gallery(a), a::setGalleryEnabled);
      TextView language = a.text(a.getString(R.string.scan_caption_language_setting, ScanPreferences.ocrLanguage(a)),16,BLACK,false);
      language.setGravity(Gravity.CENTER_VERTICAL);
      content.addView(language,new LinearLayout.LayoutParams(-1,dp(60)));
      language.setOnClickListener(v -> a.chooseOcrLanguage());
    }
    settingsRow.setFocusable(true);
    settingsRow.setOnClickListener(v -> {
      if (scan) ScanPreferences.chooseEnhanceMode(a, a::draw);
      else {
        a.libraryTab = SCAN_SETTINGS;
        a.draw();
      }
    });
  }

  private void scanSwitch(String title, boolean current, java.util.function.Consumer<Boolean> changed) {
    Switch control = new Switch(a);
    control.setText(title);
    control.setTextSize(16);
    control.setTextColor(BLACK);
    control.setChecked(current);
    control.setOnCheckedChangeListener((button, value) -> changed.accept(value));
    content.addView(control, new LinearLayout.LayoutParams(-1, dp(60)));
  }

  private void navigation(LinearLayout frame) {
    View divider = new View(a);
    divider.setBackgroundColor(0xffececec);
    frame.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    LinearLayout nav = a.row(frame);
    String[] tabs = {"Home", "Files", "Tools", "Me"};
    for (int i = 0; i < tabs.length; i++) {
      final int tab = i;
      int color = a.libraryTab == i ? TEAL : GRAY;
      LinearLayout b = a.col();
      b.setGravity(Gravity.CENTER);
      nav.addView(b, new LinearLayout.LayoutParams(0, dp(54), 1));
      b.addView(
          new UiIcon(a, tabs[i], color, false), new LinearLayout.LayoutParams(dp(31), dp(29)));
      b.addView(label(ScanCaption.label(a, tabs[i]), 12, color));
      b.setContentDescription(ScanCaption.label(a, tabs[i]));
      b.setFocusable(true);
      b.setOnClickListener(
          v -> {
            a.libraryTab = tab;
            a.query = "";
            a.draw();
          });
    }
  }

  void tool(String item) {
    switch (item) {
      case "Smart Scan":
        a.launchCamera(0);
        break;
      case "Import Images":
        a.pick(0, "image/*");
        break;
      case "Import Files":
        a.pickImages(0);
        break;
      case "All":
        a.libraryTab = 2;
        a.draw();
        break;
      default:
        List<Store.Doc> available = new ArrayList<>();
        for (Store.Doc d : a.store.docs("")) if (d.count > 0) available.add(d);
        if (available.isEmpty()) {
          new AlertDialog.Builder(a)
              .setTitle(a.getString(R.string.scan_caption_choose_a_document))
              .setMessage(a.getString(R.string.scan_caption_choose_action, ScanCaption.label(a, item)))
              .setNegativeButton(a.getString(R.string.scan_caption_cancel), null)
              .setPositiveButton(a.getString(R.string.scan_caption_import), (dlg, w) -> a.pickImages(0))
              .show();
          return;
        }
        String[] titles = new String[available.size()];
        for (int i = 0; i < titles.length; i++) titles[i] = available.get(i).title;
        new AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.scan_caption_choose_a_document))
            .setItems(
                titles,
                (dlg, index) -> {
                  a.doc = available.get(index).id;
                  List<Store.Page> pages = a.store.pages(a.doc);
                  if (item.equals("PDF Tools")) {
                    a.active = 0;
                    a.draw();
                    return;
                  }
                  a.active = pages.get(0).id;
                  a.nextEditor =
                      item.equals("Filter")
                          ? EditorSurface.FILTER
                          : item.equals("Crop") ? EditorSurface.CROP : EditorSurface.EDIT;
                  a.draw();
                  if (item.equals("Read Text")) a.readText(pages.get(0));
                })
            .show();
    }
  }
}
