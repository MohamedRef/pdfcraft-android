package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;

final class DocumentSurface {
  final ScanActivity a;
  final List<Store.Page> pages;
  final Map<String, Bitmap> incoming;
  static final int TEAL = 0xff00b59c, WHITE = 0xffffffff;
  /** Text and icons, screen and grid colours, light or dark (#844). */
  final int INK, SURFACE, SHEET;
  LinearLayout container;
  AbsListView list;
  /** The grid tile of every page, so the whole document is made in order and progress shown. */
  String[] tokens;
  ScanProgress progress;
  long gridStarted;
  LinearLayout head, bar;
  boolean multi;
  /** Selection (#853): the count in the title row, and the drag that selects a run of pages. */
  TextView pickCount, pickAll;
  int dragAnchor = -1;
  float dragX, dragY;
  final Set<Long> dragBase = new LinkedHashSet<>();
  /**
   * Moving a page (#1057): a second long press on the one selected page lifts it. [moveAt] is its
   * place in the grid now (-1 when nothing is lifted), [moveFrom] where it was lifted from, and the
   * ghost is its picture following the finger, held at the point it was grabbed.
   */
  int moveFrom = -1, moveAt = -1;
  long moveId, moveStarted;
  float downX, downY, grabX, grabY;
  android.graphics.drawable.BitmapDrawable ghost;
  static final String PICK = "pick";

  /** Pages across in the grid; the screen is made again when its width changes. */
  private final int columns;

  DocumentSurface(ScanActivity a) {
    this.a = a;
    pages = a.store.pages(a.doc);
    columns = columnsFor(a.getResources().getConfiguration().screenWidthDp);
    incoming = a.openingPhotos;
    INK = a.theme.ink;
    SURFACE = a.theme.surface;
    SHEET = a.theme.sheet;
  }

  int dp(int n) {
    return a.dp(n);
  }

  TextView label(String s, int size, int color) {
    TextView t = a.text(s, size, color, false);
    t.setGravity(Gravity.CENTER);
    return t;
  }

  void button(LinearLayout row, String caption, String desc, int width, Runnable action) {
    View v = a.navigationIcon(caption, INK);
    v.setContentDescription(desc);
    v.setFocusable(true);
    v.setOnClickListener(x -> action.run());
    row.addView(v, new LinearLayout.LayoutParams(dp(Math.max(width, 48)), -1));
  }

  /** The document's own title row, or the selection's row while pages are selected (#853). */
  private void fillHead() {
    head.removeAllViews();
    if (a.picking) {
      button(head, "×", a.getString(R.string.scan_caption_clear_selection), 46, this::endPicking);
      pickCount = a.text("", 19, INK, false);
      pickCount.setGravity(Gravity.CENTER_VERTICAL);
      head.addView(pickCount, new LinearLayout.LayoutParams(0, -1, 1));
      TextView all = label(a.getString(R.string.scan_caption_select_all), 14, TEAL);
      all.setPadding(dp(12), 0, dp(14), 0);
      all.setFocusable(true);
      all.setOnClickListener(v -> {
        boolean every = a.picked.size() == pages.size();
        a.picked.clear();
        if (!every) for (Store.Page p : pages) a.picked.add(p.id);
        refreshPicks();
      });
      head.addView(all, new LinearLayout.LayoutParams(-2, -1));
      pickAll = all;
      // the viewer's Organize pages, for scanned pages (#1057)
      button(head, "⋮", a.getString(R.string.common_tool_organize), 40, this::organize);
      refreshCount();
      return;
    }
    pickCount = null;
    pickAll = null;
    button(
        head,
        "←",
        a.getString(a.embeddedScan() ? R.string.scan_caption_back_to_scanner : R.string.scan_caption_back_to_library),
        46,
        () -> {
          a.onBackPressed();
        });
    TextView title = a.text(a.store.title(a.doc), 19, INK, false);
    title.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    title.setTextDirection(View.TEXT_DIRECTION_LOCALE);
    title.setPaddingRelative(0, 0, dp(8), 0);
    title.setSingleLine(true);
    title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    title.setFocusable(true);
    head.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
    // a double tap renames (#912)
    TitleRename.attach(title, this::rename);
    if (multi) {
      TextView batch = label(a.getString(R.string.scan_caption_batch_edit), 13, a.theme.dark ? 0xff72e7d2 : 0xff00695c);
      batch.setBackground(a.bg(a.theme.dark ? 0xff103f39 : 0xffe0f6f2, 10));
      batch.setSingleLine(true);
      batch.setEllipsize(android.text.TextUtils.TruncateAt.END);
      batch.setContentDescription(a.getString(R.string.scan_caption_batch_edit));
      batch.setFocusable(true);
      batch.setOnClickListener(v -> batchEdit());
      head.addView(batch, new LinearLayout.LayoutParams(dp(92), dp(48)));
    }
    button(head, "⋮", a.getString(R.string.scan_caption_document_options), 40, this::more);
  }

  /** The document's tools, or what can be done to the selected pages (#853). */
  private void fillBar() {
    bar.removeAllViews();
    if (a.picking) {
      tool(bar, "♧", a.getString(R.string.scan_caption_share), this::sharePicked);
      tool(bar, "↷", a.getString(R.string.scan_caption_rotate), this::rotatePicked);
      tool(bar, "❖", a.getString(R.string.scan_caption_batch_edit), this::batchPicked);
      tool(bar, "⊞", a.getString(R.string.scan_caption_move_to_new_scan), this::movePicked);
      tool(bar, "▧", a.getString(R.string.scan_caption_save_to_gallery_short), this::galleryPicked);
      tool(bar, "⌫", a.getString(R.string.scan_caption_delete), this::deletePicked);
      return;
    }
    tool(bar, "▤", a.getString(R.string.scan_caption_open_pdf), () -> {
      if (!pages.isEmpty()) a.openScannedPdf();
    });
    tool(bar, "✎", "Markup", () -> {
      if (!pages.isEmpty() && !waitForEdges(java.util.Collections.singletonList(pages.get(current())))) PageInk.show(a, pages.get(current()), false, a::draw);
    });
    tool(bar, "▣", "Add", a::addMenu);
    tool(bar, "▧", a.getString(R.string.scan_caption_save_to_gallery_short), this::galleryAll);
    tool(bar, "♧", "Share", this::share);
    tool(bar, "⋮", "More", this::more);
  }

  void show() {
    a.theme.bars(a.getWindow());
    container = a.col();
    container.setBackgroundColor(SURFACE);
    a.screen("document:" + a.docTab, 1, -1);
    a.setContentView(container);
    head = new LinearLayout(a);
    head.setGravity(Gravity.CENTER_VERTICAL);
    container.addView(head, new LinearLayout.LayoutParams(-1, dp(54)));
    multi = a.docTab == 0 && pages.size() > 1;
    if (!multi) {
      a.picking = false;
      a.picked.clear();
    }
    fillHead();
    LinearLayout tabs = new LinearLayout(a);
    container.addView(tabs, new LinearLayout.LayoutParams(-1, dp(46)));
    for (int i = 0; i < 2; i++) {
      final int tab = i;
      LinearLayout holder = a.col();
      holder.setGravity(Gravity.CENTER_HORIZONTAL);
      tabs.addView(holder, new LinearLayout.LayoutParams(0, -1, 1));
      TextView item = label(i == 0 ? a.getString(R.string.scan_caption_image) : a.getString(R.string.scan_caption_word), 16, i == a.docTab ? TEAL : INK);
      holder.addView(item, new LinearLayout.LayoutParams(-1, 0, 1));
      View line = new View(a);
      line.setBackgroundColor(i == a.docTab ? TEAL : SURFACE);
      holder.addView(line, new LinearLayout.LayoutParams(dp(46), dp(3)));
      holder.setContentDescription(i == 0 ? a.getString(R.string.scan_caption_image) : a.getString(R.string.scan_caption_recognized_text));
      holder.setFocusable(true);
      holder.setOnClickListener(
          v -> {
            a.docTab = tab;
            a.draw();
          });
    }
    if (multi) {
      GridView grid = new GridView(a);
      grid.setNumColumns(columns);
      grid.setHorizontalSpacing(dp(8));
      grid.setVerticalSpacing(dp(8));
      list=grid;
    } else {
      ListView single=new ListView(a);
      single.setDivider(null);
      list=single;
    }
    list.setBackgroundColor(SHEET);
    list.setPadding(dp(12), dp(10), dp(12), dp(8));
    container.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    if (multi) {
      progress = new ScanProgress(a);
      progress.setVisibility(View.GONE);
      container.addView(progress, new LinearLayout.LayoutParams(-1, -2));
    }
    // after an import, and again on coming back while pages are still being made (#849), the grid
    // makes the rest in order and shows its progress; finished pages come from the tile cache
    boolean stillMaking;
    synchronized (a.tilesInFlight) {
      stillMaking = !a.tilesInFlight.isEmpty();
    }
    // #1207: pages imported grid-first whose edges are still to be found, also after a restart
    for (Store.Page p : pages)
      if (GridFirst.pending(p.corners)) {
        a.findPendingEdges(a.doc);
        break;
      }
    if (multi && (a.makeAllTiles || stillMaking)) {
      a.makeAllTiles = false;
      list.post(this::makeEveryPage);
    } else if (multi && PageOrder.remakeOffered(a)) list.post(this::remakeChangedPages);
    list.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return pages.size();
          }

          public Object getItem(int i) {
            return pages.get(i);
          }

          @Override public boolean hasStableIds() { return true; }

          public long getItemId(int i) {
            return pages.get(i).id;
          }

          public View getView(int i, View recycled, ViewGroup parent) {
            Store.Page p = pages.get(i);
            if (a.docTab == 1) {
              OcrPagePreview positioned = OcrPagePreview.from(a, p);
              if (positioned != null) return positioned;
              TextView tv =
                  label(p.ocr.isEmpty() ? a.getString(R.string.scan_caption_extract_number, i + 1) : p.ocr, 15, INK);
              tv.setPadding(dp(16), dp(18), dp(16), dp(18));
              tv.setBackgroundColor(SURFACE);
              tv.setGravity(Gravity.START);
              return tv;
            }
            FrameLayout tile =
                recycled instanceof FrameLayout ? (FrameLayout) recycled : new FrameLayout(a);
            // #1207: a tile bound again keeps its picture, so scrolling and redraws neither blank
            // it nor queue the same quick picture again; only the badges are made anew
            ImageView iv = tile.getChildCount() > 0 && tile.getChildAt(0) instanceof ImageView
                ? (ImageView) tile.getChildAt(0) : null;
            if (iv == null) {
              tile.removeAllViews();
              iv = new ImageView(a);
              iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
              iv.setBackgroundColor(WHITE);
              tile.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            } else if (tile.getChildCount() > 1) tile.removeViews(1, tile.getChildCount() - 1);
            int height = tileHeight(parent, multi);
            tile.setMinimumHeight(height);
            tile.setLayoutParams(new AbsListView.LayoutParams(-1, height));
            int previewPixels = previewPixels(parent, multi);
            String token = token(p, previewPixels);
            if (!token.equals(iv.getTag())) iv.setImageDrawable(null);
            iv.setTag(token);
            if (multi) visibleTiles.add(token);
            showTile(iv, p, token, previewPixels);
            if (failed(token)) {
              markFailed(tile);
            } else if (a.tiles.get(token) == null && !TileCache.has(a, token)) {
              SpokeSpinner busy = new SpokeSpinner(a, a.theme.dark);
              busy.setTag(BUSY);
              FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.BOTTOM | Gravity.END);
              corner.setMarginEnd(dp(6));
              corner.bottomMargin = dp(6);
              tile.addView(busy, corner);
            }
            TextView position = label(multi ? String.format(Locale.getDefault(), "%02d", i+1) : a.getString(R.string.scan_photo_position, i + 1, pages.size()), 13, WHITE);
            position.setBackground(a.bg(0xaa242424, 2));
            position.setPadding(dp(5), 0, dp(5), 0);
            FrameLayout.LayoutParams badge =
                new FrameLayout.LayoutParams(-2, dp(25), Gravity.TOP | Gravity.START);
            badge.setMarginStart(dp(5));
            badge.topMargin = dp(5);
            tile.addView(position, badge);
            String description = a.getString(R.string.scan_caption_page_number, i + 1);
            if (ScanFlowFacts.needsReview(p.corners)) {
              String review = a.getString(R.string.scan_caption_review_crop);
              position.append(a.getString(R.string.common_list_separator) + review);
              description += ", " + review;
            }
            // the page's own title (#1043), last so a long one cuts only itself, not Review crop
            if (!p.title.isEmpty()) {
              position.append(a.getString(R.string.common_list_separator) + p.title);
              position.setSingleLine(true);
              position.setEllipsize(android.text.TextUtils.TruncateAt.END);
              position.setMaxWidth(dp(150));
              description += ", " + p.title;
            }
            tile.setContentDescription(description);
            mark(tile, p.id);
            // the lifted page's place shows faintly under its picture (#1057)
            tile.setAlpha(moveAt >= 0 && p.id == moveId ? 0.3f : 1f);
            return tile;
          }
        });
    if (multi && a.gridState != null && a.gridDoc == a.doc) {
      list.onRestoreInstanceState(a.gridState);
      a.gridState = null;
    }
    if (multi) list.setRecyclerListener(view -> {
      if (view instanceof FrameLayout && ((FrameLayout) view).getChildCount() > 0
          && ((FrameLayout) view).getChildAt(0).getTag() instanceof String)
        visibleTiles.remove((String) ((FrameLayout) view).getChildAt(0).getTag());
    });
    list.setOnItemClickListener(
        (parent, view, i, id) -> {
          if (a.picking) {
            Long picked = pages.get(i).id;
            if (!a.picked.remove(picked)) a.picked.add(picked);
            if (a.picked.isEmpty()) endPicking();
            else refreshPicks();
          } else if (a.docTab == 1) {
            Store.Page p = pages.get(i);
            if (waitForEdges(java.util.Collections.singletonList(p))) return;
            if (p.ocr.isEmpty() || ScanTextLayer.outdated(p.ocrLayout, ScanPreferences.ocrLanguage(a))) a.readText(p);
            else a.openSavedText(p);
          } else open(i);
        });
    if (multi) {
      // #853: hold a page to start selecting, then slide over pages to select them too.
      // #1057: hold the one selected page again to lift it, and slide to move it.
      list.setOnItemLongClickListener((parent, view, i, id) -> {
        if (a.picking && a.picked.size() == 1 && a.picked.contains(pages.get(i).id) && PageOrder.dragOffered(a))
          startMove(i, view);
        else startDrag(i);
        return true;
      });
      list.setOnTouchListener((v, e) -> dragTouch(e));
    }
    if (pages.isEmpty()) {
      TextView text = label(a.getString(R.string.scan_caption_add_a_page_to_this_document), 16, INK);
      container.addView(text);
    }
    bar = new LinearLayout(a);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    container.addView(bar, new LinearLayout.LayoutParams(-1, dp(58)));
    fillBar();
  }

  /**
   * #828: a finished tile comes from the cache at once. Otherwise the tile shows a quick
   * straightened picture of the photo first, then the made page when it is ready. A page is made
   * once even though the grid asks for the same tile many times, and a failure is logged and
   * leaves the quick picture rather than a blank tile.
   */
  private void showTile(ImageView iv, Store.Page p, String token, int previewPixels) {
    Bitmap done = a.tiles.get(token);
    if (done != null && !done.isRecycled()) {
      iv.setImageBitmap(done);
      if (incoming != null) incoming.remove(p.file);
      return;
    }
    long started = android.os.SystemClock.uptimeMillis();
    Bitmap quick = a.draftTiles.get(token);
    if (quick != null && !quick.isRecycled()) iv.setImageBitmap(quick);
    else {
      // a tile bound again for the same page keeps what it shows until its quick picture comes
      if (iv.getDrawable() == null && incoming != null) iv.setImageBitmap(incoming.get(p.file));
      queueDraft(p, token, previewPixels, started);
    }
    if (!failed(token)) makeTile(p, token, previewPixels, started);
  }

  /** Tokens of the tiles on screen now (#1207); a quick picture for a tile scrolled away is skipped. */
  final java.util.Set<String> visibleTiles = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
  /** Quick pictures queued and not yet shown (#1207), main thread only: a token is queued once. */
  private final java.util.Set<String> draftsQueued = new java.util.HashSet<>();

  /**
   * The tile's quick picture on the drafts executor: the finished tile from disk when there is one
   * (#849), else the page with its look made from a small copy (#1207, {@link Images#lookDraft}),
   * or, with that testing option off, the straightened photo alone as before.
   */
  private void queueDraft(Store.Page p, String token, int previewPixels, long started) {
    if (!draftsQueued.add(token)) return;
    // a page whose edges are not found yet shows the photo alone until they are (#1207)
    boolean look = ScanTileFacts.lookDrafts(a) && !GridFirst.pending(p.corners);
    a.drafts.execute(() -> {
      Bitmap draft = null;
      boolean withLook = look;
      try {
        if (a.tiles.get(token) != null) return;
        // #849: a page made before (on this visit or an earlier one) shows at once from disk,
        // without waiting behind the pages still being made
        Bitmap kept = TileCache.read(a, token);
        if (kept != null) {
          synchronized (a.tilesMade) {
            a.tilesMade.add(token);
          }
          a.handler.post(() -> {
            a.tiles.put(token, kept);
            if (a.docSurface != null && a.docSurface.list != null) a.docSurface.refreshTile(token, kept);
          });
          return;
        }
        // scrolled past before its turn came: drawn again, it is queued again
        if (multi && !visibleTiles.contains(token)) return;
        int limit = Math.min(previewPixels, 512);
        draft = withLook ? Images.lookDraft(a.store, p, limit) : null;
        if (draft == null) {
          withLook = false;
          draft = Images.draftPreview(a.store, p, limit);
        }
      } finally {
        final Bitmap quick = draft;
        final boolean looked = withLook;
        a.handler.post(() -> {
          draftsQueued.remove(token);
          if (quick == null || a.tiles.get(token) != null) return;
          a.draftTiles.put(token, quick);
          if (a.docSurface == DocumentSurface.this && showDraft(token, quick)) {
            if (incoming != null) incoming.remove(p.file);
            ScanTileFacts.draft(android.os.SystemClock.uptimeMillis() - started, looked);
          }
        });
      }
    });
  }

  /** Puts a quick picture into the tiles on screen that still show this token and no made page. */
  private boolean showDraft(String token, Bitmap quick) {
    if (list == null) return false;
    boolean shown = false;
    for (int i = 0; i < list.getChildCount(); i++) {
      View child = list.getChildAt(i);
      if (!(child instanceof FrameLayout)) continue;
      FrameLayout tile = (FrameLayout) child;
      if (tile.getChildCount() == 0 || !(tile.getChildAt(0) instanceof ImageView)) continue;
      ImageView iv = (ImageView) tile.getChildAt(0);
      if (!token.equals(iv.getTag())) continue;
      iv.setImageBitmap(quick);
      shown = true;
    }
    return shown;
  }

  /**
   * #1207: a page whose edges are still being found is not opened, turned or batch edited yet;
   * the person is told it takes a moment. True when one of [chosen] is such a page.
   */
  private boolean waitForEdges(List<Store.Page> chosen) {
    for (Store.Page p : chosen)
      if (GridFirst.pending(p.corners)) {
        Toast.makeText(a, a.getString(R.string.scan_finding_page_edges), Toast.LENGTH_SHORT).show();
        a.findPendingEdges(a.doc);
        return true;
      }
    return false;
  }

  /**
   * #1207: a page's edges were found after the grid opened. Its tile shows the cut-out page (a new
   * token, so a new quick picture) and the page is made like the others, counted in the progress line.
   */
  void pageFound(Store.Page found) {
    int at = -1;
    for (int i = 0; i < pages.size(); i++) if (pages.get(i).id == found.id) at = i;
    if (at < 0 || list == null) return;
    pages.set(at, found);
    if (list.getAdapter() instanceof BaseAdapter) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
    if (!multi || tokens == null || tokens.length != pages.size() || list.getWidth() == 0) return;
    int previewPixels = previewPixels(list, true);
    tokens[at] = token(found, previewPixels);
    makeTile(found, tokens[at], previewPixels, gridStarted);
    showProgress();
  }

  /** Makes one page's tile on the tile worker, once per token, and puts it in the cache. */
  private void makeTile(Store.Page p, String token, int previewPixels, long started) {
    // #1207: a page whose edges are not found yet is made once they are (pageFound)
    if (GridFirst.pending(p.corners)) return;
    if (a.tiles.get(token) != null || failed(token)) return;
    synchronized (a.tilesInFlight) {
      if (!a.tilesInFlight.add(token)) return;
    }
    a.tileWorker.execute(() -> {
      Bitmap im = null;
      try {
        im = TileCache.read(a, token);
        if (im == null) {
          im = Images.render(a.store, p, previewPixels);
          if (im != null) TileCache.write(a, token, im);
        }
      } catch (Exception | LinkageError | OutOfMemoryError failure) {
        ScanTileFacts.failed(failure);
      } finally {
        synchronized (a.tilesInFlight) {
          a.tilesInFlight.remove(token);
        }
      }
      if (im == null) {
        // a page that can't be made counts as settled for this token: the progress line ends and
        // opening the grid again doesn't make it again until the page changes (#1123)
        synchronized (a.tilesMade) {
          a.tilesFailed.add(token);
        }
        a.handler.post(() -> {
          if (a.docSurface != null && a.docSurface.list != null) a.docSurface.refreshTile(token, null);
        });
        return;
      }
      final Bitmap made = im;
      ScanTileFacts.made(android.os.SystemClock.uptimeMillis() - started, p.filter);
      synchronized (a.tilesMade) {
        a.tilesMade.add(token);
      }
      a.handler.post(() -> {
        a.tiles.put(token, made);
        if (a.docSurface != null && a.docSurface.list != null) a.docSurface.refreshTile(token, made);
      });
    });
  }

  /**
   * Puts a page that finished making into its tile when that tile is still on screen, and takes
   * the tile's busy spinner away. A failed preview keeps the draft and explains what happened.
   */
  void refreshTile(String token, Bitmap made) {
    for (int i = 0; i < list.getChildCount(); i++) {
      View child = list.getChildAt(i);
      if (!(child instanceof FrameLayout)) continue;
      FrameLayout tile = (FrameLayout) child;
      if (tile.getChildCount() == 0 || !(tile.getChildAt(0) instanceof ImageView)) continue;
      ImageView iv = (ImageView) tile.getChildAt(0);
      if (!token.equals(iv.getTag())) continue;
      if (made != null) {
        if (incoming != null) {
          int index = list.getFirstVisiblePosition() + i;
          if (index >= 0 && index < pages.size()) incoming.remove(pages.get(index).file);
        }
        iv.setImageBitmap(made);
      }
      View busy = tile.findViewWithTag(BUSY);
      if (busy != null) tile.removeView(busy);
      if (made == null) markFailed(tile);
    }
    showProgress();
  }

  static final String BUSY = "busy";

  private boolean failed(String token) {
    synchronized (a.tilesMade) {
      return a.tilesFailed.contains(token);
    }
  }

  private void markFailed(FrameLayout tile) {
    if (tile.findViewWithTag("preview_failed") != null) return;
    TextView message = label(a.getString(R.string.scan_preview_failed), 12, WHITE);
    message.setTag("preview_failed");
    message.setBackgroundColor(0xcc242424);
    message.setPadding(dp(4), dp(5), dp(4), dp(5));
    tile.addView(message, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
  }

  /** Pages across for a screen [widthDp] wide: two on a phone, more on a tablet or a phone on its side. */
  static int columnsFor(int widthDp) {
    return Math.max(2, Math.min(6, widthDp / 200));
  }

  int tileHeight(View parent, boolean multi) {
    android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
    return multi ? Math.max(dp(120), (parent.getWidth()-dp(24)-dp(8)*(columns-1))*4/(3*columns)) : Math.max(dp(260), (int) (dm.heightPixels * .61));
  }

  int previewPixels(View parent, boolean multi) {
    int viewWidth = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
    return Math.max(tileHeight(parent, multi), multi ? viewWidth/columns : viewWidth);
  }

  String token(Store.Page p, int previewPixels) {
    return tileToken(p, previewPixels, ProScanFinishOption.recipe(a) + ScanFilters.portableRecipe(a, p.filter), CurvedPage.recipe());
  }

  /** Bump when a tile made before must be made again even though its page did not change. */
  static final String TILE_VERSION = "tile-v2";

  /**
   * Everything that changes the made page, so an edited page (crop, turn, markup) gets a new tile;
   * not its place, so a moved page keeps its tile (#1057). It holds what the page masters' own keys
   * hold too (#1123): the look's tag (a retrained Pro Scan or Remove Shadows, #1116), the curved
   * page recipe and Batch render, so a page the editor makes again never keeps its old tile.
   */
  static String tileToken(Store.Page p, int previewPixels, String lookRecipe, String curveRecipe) {
    boolean flatten = ProScanOptions.has(p.lookOptions, ProScanOptions.FLATTEN);
    return TILE_VERSION + ":" + p.file + ":" + p.filter + ":" + ProScanOptions.forFilter(p.filter, p.lookOptions) + ":" + p.brightness + ":" + p.contrast + ":" + p.sharpness + ":" + previewPixels
        + ":" + p.corners + ":" + p.turns + ":" + p.curvedCrop + ":" + p.batchRender + ":" + (p.ink == null ? 0 : p.ink.hashCode())
        + ":" + RegularPageMaster.VERSION + ":" + ProScanPageCache.VERSION + lookRecipe + (flatten || p.curvedCrop ? curveRecipe : "");
  }

  /**
   * After an import the grid makes every page in order, first page first, not only the tiles on
   * screen, so the user watches the pages get their crop and filter one after another and every
   * page is ready when they open an editor. Tiles already on screen asked first, so they come first.
   */
  void makeEveryPage() {
    if (a.docSurface != this) return;
    if (list.getWidth() == 0) {
      list.postDelayed(this::makeEveryPage, 50);
      return;
    }
    int previewPixels = previewPixels(list, true);
    String[] wanted = gridTokens(previewPixels);
    BitSet all = new BitSet(wanted.length);
    all.set(0, wanted.length);
    queueTiles(wanted, previewPixels, all);
  }

  private String[] gridTokens(int previewPixels) {
    String[] wanted = new String[pages.size()];
    for (int i = 0; i < pages.size(); i++) wanted[i] = token(pages.get(i), previewPixels);
    return wanted;
  }

  // Keep the full denominator for progress, but do not decode disk hits into memory off screen.
  private void queueTiles(String[] wanted, int previewPixels, BitSet pending) {
    tokens = wanted;
    gridStarted = android.os.SystemClock.uptimeMillis();
    for (int i = pending.nextSetBit(0); i >= 0; i = pending.nextSetBit(i + 1))
      makeTile(pages.get(i), tokens[i], previewPixels, gridStarted);
    showProgress();
  }

  static BitSet pendingTiles(String[] wanted, java.util.function.Predicate<String> settled) {
    BitSet pending = new BitSet(wanted.length);
    for (int i = 0; i < wanted.length; i++) if (!settled.test(wanted[i])) pending.set(i);
    return pending;
  }

  /**
   * #1123: coming back to the grid (from the page editor, or after an update changed a look), a
   * page whose tile was not made for its latest result is made again, every such page in order and
   * not only those on screen, each with its spinner and the progress line, and the new tile is kept.
   * The check reads the disk off the main thread; when every tile is made nothing shows.
   */
  void remakeChangedPages() {
    if (a.docSurface != this) return;
    if (list.getWidth() == 0) {
      list.postDelayed(this::remakeChangedPages, 50);
      return;
    }
    int previewPixels = previewPixels(list, true);
    String[] wanted = gridTokens(previewPixels);
    a.drafts.execute(() -> {
      BitSet pending = pendingTiles(wanted, t -> {
        synchronized (a.tilesMade) {
          if (a.tilesFailed.contains(t)) return true;
        }
        if (a.tiles.get(t) == null && !TileCache.has(a, t)) return false;
        synchronized (a.tilesMade) {
          a.tilesMade.add(t);
        }
        return true;
      });
      if (pending.isEmpty()) return;
      a.handler.post(() -> {
        if (a.docSurface != DocumentSurface.this) return;
        // The off-thread check used positions. A reorder, edit or resize needs a fresh snapshot.
        if (list.getWidth() == 0 || previewPixels != previewPixels(list, true)
            || !Arrays.equals(wanted, gridTokens(previewPixels))) {
          remakeChangedPages();
          return;
        }
        ScanTileFacts.remade(pending.cardinality(), wanted.length);
        queueTiles(wanted, previewPixels, pending);
      });
    });
  }

  /** Progress stays below the pictures so the first row does not jump when the line disappears. */
  void showProgress() {
    if (progress == null || tokens == null) return;
    int made = 0;
    synchronized (a.tilesMade) {
      for (String t : tokens) if (a.tilesMade.contains(t) || a.tilesFailed.contains(t)) made++;
    }
    if (made >= tokens.length) {
      if (progress.getVisibility() == View.VISIBLE)
        ScanTileFacts.gridReady(tokens.length, android.os.SystemClock.uptimeMillis() - gridStarted);
      progress.setVisibility(View.GONE);
      return;
    }
    progress.update(a.getString(R.string.scan_caption_processing_pages, made, tokens.length), made, tokens.length);
  }

  int current() {
    return Math.min(Math.max(0, list.getFirstVisiblePosition()), Math.max(0, pages.size() - 1));
  }

  /** Long press: start selecting (if not already) and select from this page as the finger slides. */
  void startDrag(int i) {
    if (!a.picking) {
      a.picking = true;
      a.picked.clear();
      fillHead();
      fillBar();
    }
    dragBase.clear();
    dragBase.addAll(a.picked);
    dragAnchor = i;
    dragTo(i);
    list.requestDisallowInterceptTouchEvent(true);
    list.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
  }

  /** Pages from the anchor to [i] join what was selected before this slide. */
  void dragTo(int i) {
    if (dragAnchor < 0 || i < 0 || i >= pages.size()) return;
    a.picked.clear();
    a.picked.addAll(dragBase);
    for (int k = Math.min(dragAnchor, i); k <= Math.max(dragAnchor, i); k++) a.picked.add(pages.get(k).id);
    refreshPicks();
  }

  private final Runnable edgeScroll = new Runnable() {
    @Override public void run() {
      if ((dragAnchor < 0 && moveAt < 0) || list == null) return;
      int edge = dp(72), step = 0;
      if (dragY < edge) step = -dp(14);
      else if (dragY > list.getHeight() - edge) step = dp(14);
      if (step == 0) return;
      list.scrollListBy(step);
      follow();
      list.postDelayed(this, 16);
    }
  };

  /** The finger moved: a lifted page follows it, else the selecting slide reaches its page. */
  private void follow() {
    if (moveAt >= 0) {
      placeGhost();
      int i = list.pointToPosition((int) dragX, (int) dragY);
      // below the last page (the grid's empty end) is the last place
      if (i < 0 && list.getLastVisiblePosition() == pages.size() - 1 && list.getChildCount() > 0
          && dragY > list.getChildAt(list.getChildCount() - 1).getBottom()) i = pages.size() - 1;
      moveTo(i);
    } else dragTo(list.pointToPosition((int) dragX, (int) dragY));
  }

  /**
   * Lift page [i] to move it (#1057): its picture follows the finger and the pages make room for
   * it as it passes; letting go puts it there.
   */
  void startMove(int i, View tile) {
    moveFrom = moveAt = i;
    moveId = pages.get(i).id;
    moveStarted = android.os.SystemClock.uptimeMillis();
    Bitmap shot = Bitmap.createBitmap(Math.max(1, tile.getWidth()), Math.max(1, tile.getHeight()), Bitmap.Config.ARGB_8888);
    tile.draw(new Canvas(shot));
    ghost = new android.graphics.drawable.BitmapDrawable(a.getResources(), shot);
    ghost.setAlpha(230);
    grabX = downX - tile.getLeft();
    grabY = downY - tile.getTop();
    dragX = downX;
    dragY = downY;
    placeGhost();
    list.getOverlay().add(ghost);
    tile.setAlpha(0.3f);
    list.requestDisallowInterceptTouchEvent(true);
    list.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
  }

  /** The lifted picture under the finger, a little bigger than its tile so it reads as held. */
  private void placeGhost() {
    if (ghost == null) return;
    int w = ghost.getBitmap().getWidth(), h = ghost.getBitmap().getHeight();
    int grow = dp(6);
    int left = (int) (dragX - grabX), top = (int) (dragY - grabY);
    ghost.setBounds(left - grow, top - grow * h / Math.max(1, w), left + w + grow, top + h + grow * h / Math.max(1, w));
    list.invalidate();
  }

  /** The lifted page takes place [i]; the pages between shift by one. */
  private void moveTo(int i) {
    if (i < 0 || i >= pages.size() || i == moveAt) return;
    List<Store.Page> next = PageOrder.moved(pages, moveAt, i);
    glide(() -> {
      pages.clear();
      pages.addAll(next);
      moveAt = i;
      ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
    });
  }

  static final long GLIDE_MS = 180;

  /**
   * Runs [change] (a new order in the grid) with every page on screen gliding from where it was
   * to its new place, instead of jumping there (owner, 2026-12-07). Pages are matched by id.
   */
  private void glide(Runnable change) {
    Map<Long, float[]> before = new HashMap<>();
    int first = list.getFirstVisiblePosition();
    for (int c = 0; c < list.getChildCount(); c++) {
      View v = list.getChildAt(c);
      before.put(list.getItemIdAtPosition(first + c), new float[] {v.getLeft() + v.getTranslationX(), v.getTop() + v.getTranslationY()});
    }
    change.run();
    list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
      @Override public boolean onPreDraw() {
        list.getViewTreeObserver().removeOnPreDrawListener(this);
        int top = list.getFirstVisiblePosition();
        for (int c = 0; c < list.getChildCount(); c++) {
          View v = list.getChildAt(c);
          v.animate().cancel();
          float[] was = before.get(list.getItemIdAtPosition(top + c));
          if (was == null) {
            v.setTranslationX(0);
            v.setTranslationY(0);
            continue;
          }
          v.setTranslationX(was[0] - v.getLeft());
          v.setTranslationY(was[1] - v.getTop());
          v.animate().translationX(0).translationY(0).setDuration(GLIDE_MS)
              .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        return true;
      }
    });
  }

  /** Let go: the new order is saved at once ([keep]), or a cancelled move puts the page back. */
  private void dropMove(boolean keep) {
    if (ghost != null) settle(ghost, keep ? moveAt : -1);
    ghost = null;
    int from = moveFrom, to = moveAt;
    moveFrom = moveAt = -1;
    if (!keep && from != to) {
      List<Store.Page> back = PageOrder.moved(pages, to, from);
      pages.clear();
      pages.addAll(back);
    } else if (from != to) {
      saveOrder();
      PageOrder.logMoved(from, to, pages.size(), android.os.SystemClock.uptimeMillis() - moveStarted);
      list.announceForAccessibility(a.getString(R.string.scan_grid_page_moved, to + 1));
    }
    // through glide, so a tile still sliding keeps sliding from where it is drawn now, and ends
    // at its laid-out place together with the settling picture (Gitar review on #1063)
    glide(() -> ((BaseAdapter) list.getAdapter()).notifyDataSetChanged());
  }

  /**
   * The lifted picture glides down into page [at]'s tile and then goes, so the drop is seen
   * rather than the picture vanishing; with no tile on screen (or a cancel) it goes at once.
   */
  private void settle(android.graphics.drawable.BitmapDrawable picture, int at) {
    View slot = at < 0 ? null : list.getChildAt(at - list.getFirstVisiblePosition());
    if (slot == null) {
      list.getOverlay().remove(picture);
      return;
    }
    Rect from = new Rect(picture.getBounds());
    Rect to = new Rect(slot.getLeft(), slot.getTop(), slot.getRight(), slot.getBottom());
    android.animation.ValueAnimator settle = android.animation.ValueAnimator.ofFloat(0f, 1f);
    settle.setDuration(GLIDE_MS);
    settle.setInterpolator(new android.view.animation.DecelerateInterpolator());
    settle.addUpdateListener(an -> {
      float f = (float) an.getAnimatedValue();
      picture.setBounds(
          (int) (from.left + (to.left - from.left) * f), (int) (from.top + (to.top - from.top) * f),
          (int) (from.right + (to.right - from.right) * f), (int) (from.bottom + (to.bottom - from.bottom) * f));
      picture.setAlpha((int) (230 + 25 * f));
      list.invalidate();
    });
    settle.addListener(new android.animation.AnimatorListenerAdapter() {
      @Override public void onAnimationEnd(android.animation.Animator an) {
        list.getOverlay().remove(picture);
        list.invalidate();
      }
    });
    settle.start();
  }

  /** Save the grid's order as the document's, and number the pages 0, 1, 2... as saved. */
  private void saveOrder() {
    List<Long> ids = new ArrayList<>();
    for (Store.Page p : pages) ids.add(p.id);
    a.store.reorder(a.doc, ids);
    for (int k = 0; k < pages.size(); k++) pages.get(k).ord = k;
  }

  /** While a slide is selecting or a page is lifted, the grid does not scroll by itself; near its edges it scrolls. */
  boolean dragTouch(MotionEvent e) {
    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
      downX = e.getX();
      downY = e.getY();
    }
    if (dragAnchor < 0 && moveAt < 0) return false;
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_MOVE:
        dragX = e.getX();
        dragY = e.getY();
        follow();
        list.removeCallbacks(edgeScroll);
        list.post(edgeScroll);
        return true;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        if (moveAt >= 0) dropMove(e.getActionMasked() == MotionEvent.ACTION_UP);
        dragAnchor = -1;
        list.removeCallbacks(edgeScroll);
        return false;
      default:
        return false;
    }
  }

  void endPicking() {
    a.picking = false;
    a.picked.clear();
    dragAnchor = -1;
    if (moveAt >= 0) dropMove(false);
    fillHead();
    fillBar();
    refreshPicks();
  }

  /** Redraw the marks on the pages on screen and the count. */
  void refreshPicks() {
    if (list == null) return;
    int first = list.getFirstVisiblePosition();
    for (int c = 0; c < list.getChildCount(); c++) {
      View child = list.getChildAt(c);
      int i = first + c;
      if (child instanceof FrameLayout && i < pages.size()) mark((FrameLayout) child, pages.get(i).id);
    }
    refreshCount();
  }

  private void refreshCount() {
    if (pickCount != null) pickCount.setText(a.getString(R.string.scan_caption_pages_selected, a.picked.size()));
    if (pickAll != null)
      pickAll.setText(a.getString(a.picked.size() == pages.size()
          ? R.string.scan_caption_clear_selection : R.string.scan_caption_select_all));
  }

  /** A selected page gets a teal frame and a ticked circle; while selecting, others get an empty one. */
  void mark(FrameLayout tile, long id) {
    View old = tile.findViewWithTag(PICK);
    if (old != null) tile.removeView(old);
    tile.setForeground(null);
    if (!a.picking) return;
    boolean on = a.picked.contains(id);
    if (on) {
      android.graphics.drawable.GradientDrawable frame = new android.graphics.drawable.GradientDrawable();
      frame.setColor(0x2200b59c);
      frame.setStroke(dp(3), TEAL);
      tile.setForeground(frame);
    }
    TextView tick = label(on ? "✓" : "", 15, WHITE);
    android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
    dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
    dot.setColor(on ? TEAL : 0x66000000);
    dot.setStroke(dp(2), WHITE);
    tick.setBackground(dot);
    tick.setTag(PICK);
    tick.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP | Gravity.END);
    corner.setMargins(0, dp(6), dp(6), 0);
    tile.addView(tick, corner);
  }

  /** The selected pages, in page order. */
  private List<Store.Page> pickedPages() {
    List<Store.Page> out = new ArrayList<>();
    for (Store.Page p : pages) if (a.picked.contains(p.id)) out.add(p);
    return out;
  }

  void sharePicked() {
    if (a.picked.isEmpty()) return;
    Set<Long> only = new LinkedHashSet<>(a.picked);
    String[] kinds = {
      a.getString(R.string.scan_caption_share_as_pdf),
      a.getString(R.string.scan_caption_share_as_images),
      a.getString(R.string.scan_caption_share_as_long_image)
    };
    new AlertDialog.Builder(a).setItems(kinds, (d, k) -> {
      if (k == 0) a.sharePdf(a.doc, only, false);
      else a.shareImages(a.doc, only, k == 2);
    }).show();
  }

  void rotatePicked() {
    List<Store.Page> picked = pickedPages();
    // a turn made before the page's edges are found would be lost when they are
    if (picked.isEmpty() || waitForEdges(picked)) return;
    // one step: Undo on any of them turns them all back
    PageHistory.together(() -> {
      for (Store.Page p : picked) {
        p.turns = (p.turns + 1) % 4;
        p.ocr = "";
        p.ocrLayout = "";
        a.store.edit(p);
      }
    });
    a.draw();
  }

  /**
   * The viewer's Organize pages for the selected pages (#1057), with its names: Insert page
   * (scan or import, placed after the last selected page), Duplicate, Reverse order and Rotate
   * left. Delete, Rotate, Share and New scan (the viewer's Extract) are already on the bar.
   */
  void organize() {
    if (a.picked.isEmpty()) return;
    String[] items = {
      a.getString(R.string.pages_insert_page),
      a.getString(R.string.pages_duplicate),
      a.getString(R.string.pages_reverse_order),
      a.getString(R.string.pages_rotate_left)
    };
    new AlertDialog.Builder(a).setTitle(R.string.common_tool_organize).setItems(items, (d, k) -> {
      // the saved order numbered 0, 1, 2... first, so places count the same for every action
      saveOrder();
      List<Store.Page> chosen = pickedPages();
      if (chosen.isEmpty()) return;
      if (k == 0) insertAfter(chosen.get(chosen.size() - 1));
      else if (k == 1) duplicatePicked(chosen);
      else if (k == 2) reversePicked();
      else rotateLeftPicked(chosen);
    }).show();
  }

  private void insertAfter(Store.Page last) {
    long after = last.id;
    // leave selecting through the usual path, so the title row and bar are redrawn even if the
    // Scan / Import choice is cancelled (Gitar review on #1058)
    endPicking();
    a.addMenu(after);
  }

  /** Each selected page gets a copy right after it; the copies are selected after. */
  private void duplicatePicked(List<Store.Page> chosen) {
    int total = pages.size();
    a.job(a.getString(R.string.scan_caption_adding_pages), () -> {
      List<Long> copies = new ArrayList<>();
      // last first, so the places of the pages before it stay as they are
      for (int k = chosen.size() - 1; k >= 0; k--) copies.add(a.store.duplicate(chosen.get(k)));
      return copies;
    }, copies -> {
      PageOrder.logOrganized("duplicate", chosen.size(), total);
      a.picked.clear();
      a.picked.addAll(copies);
      Toast.makeText(a, a.getResources().getQuantityString(R.plurals.msg_pages_duplicated, chosen.size(), chosen.size()), Toast.LENGTH_SHORT).show();
      a.draw();
    });
  }

  /** The selected pages in reverse among their places, or every page when one is selected. */
  private void reversePicked() {
    List<Long> ids = new ArrayList<>();
    for (Store.Page p : pages) ids.add(p.id);
    a.store.reorder(a.doc, PageOrder.reversed(ids, a.picked));
    PageOrder.logOrganized("reverse", a.picked.size(), pages.size());
    Toast.makeText(a, a.getString(R.string.msg_pages_reversed), Toast.LENGTH_SHORT).show();
    a.draw();
  }

  private void rotateLeftPicked(List<Store.Page> chosen) {
    if (waitForEdges(chosen)) return;
    PageHistory.together(() -> {
      for (Store.Page p : chosen) {
        p.turns = (p.turns + 3) % 4;
        p.ocr = "";
        p.ocrLayout = "";
        a.store.edit(p);
      }
    });
    PageOrder.logOrganized("rotate_left", chosen.size(), pages.size());
    a.draw();
  }

  /** Batch Edit on just the selected pages: their crop, then one filter for them all. */
  void batchPicked() {
    List<Store.Page> chosen = pickedPages();
    if (chosen.isEmpty() || waitForEdges(chosen)) return;
    a.picking = false;
    a.picked.clear();
    if (chosen.size() == 1) {
      open(pages.indexOf(chosen.get(0)));
      return;
    }
    Set<Long> only = new LinkedHashSet<>();
    for (Store.Page p : chosen) only.add(p.id);
    a.active = chosen.get(0).id;
    a.batch = BatchEditSession.start(a.store, a.doc, only);
    a.nextEditor = EditorSurface.CROP;
    a.draw();
  }

  /** Move the selected pages into a new scan of their own, named by the user (#866). */
  void movePicked() {
    List<Store.Page> chosen = pickedPages();
    if (chosen.isEmpty()) return;
    a.input(a.getString(R.string.scan_caption_document_name), a.store.title(a.doc) + " (2)", name -> {
      List<Long> ids = new ArrayList<>();
      for (Store.Page p : chosen) ids.add(p.id);
      a.store.moveToNew(a.doc, ids, name.isEmpty() ? a.store.title(a.doc) : name);
      a.picking = false;
      a.picked.clear();
      Toast.makeText(a, a.getString(R.string.scan_caption_moved_pages, ids.size()), Toast.LENGTH_SHORT).show();
      a.draw();
    });
  }

  /** Save the selected pages to the photo gallery as they look now (#866). */
  void galleryPicked() {
    if (a.picked.isEmpty()) return;
    Set<Long> only = new LinkedHashSet<>(a.picked);
    a.job(a.getString(R.string.scan_caption_saving_scans_to_gallery), () -> GalleryOutput.save(a, a.store, a.doc, only),
        count -> {
          if (count > 0) Toast.makeText(a, a.getString(R.string.scan_caption_saved_to_gallery), Toast.LENGTH_SHORT).show();
          endPicking();
        });
  }

  /** Save every page to the photo gallery as it looks now, in one tap (#1042). */
  void galleryAll() {
    if (pages.isEmpty()) return;
    Set<Long> all = new LinkedHashSet<>();
    for (Store.Page p : pages) all.add(p.id);
    a.job(a.getString(R.string.scan_caption_saving_scans_to_gallery), () -> GalleryOutput.save(a, a.store, a.doc, all),
        count -> {
          ScanFlowFacts.galleryAll(all.size(), count);
          if (count > 0) Toast.makeText(a, a.getString(R.string.scan_caption_saved_to_gallery), Toast.LENGTH_SHORT).show();
        });
  }

    void deletePicked() {
    List<Store.Page> chosen = pickedPages();
    if (chosen.isEmpty()) return;
    a.confirm(a.getString(R.string.scan_caption_delete_selected_pages), () -> {
      for (Store.Page p : chosen) a.store.remove(p);
      a.picking = false;
      a.picked.clear();
      a.draw();
    });
  }

  void batchEdit() {
    if (pages.size() < 2 || waitForEdges(pages)) return;
    a.active = pages.get(0).id;
    a.batch = BatchEditSession.start(a.store, a.doc);
    a.nextEditor = EditorSurface.CROP;
    a.draw();
  }

  void open(int index) {
    if (waitForEdges(java.util.Collections.singletonList(pages.get(index)))) return;
    a.active = pages.get(index).id;
    a.nextEditor = ScanFlowFacts.needsReview(pages.get(index).corners) ? EditorSurface.CROP : EditorSurface.EDIT;
    a.draw();
  }

  void rename() {
    a.input(
        a.getString(R.string.scan_caption_document_name),
        a.store.title(a.doc),
        n -> {
          if (!n.isEmpty()) {
            a.store.rename(a.doc, n);
            a.draw();
          }
        });
  }

  void tool(LinearLayout bar, String icon, String label, Runnable r) {
    LinearLayout cell = a.col();
    cell.setGravity(Gravity.CENTER);
    bar.addView(cell, new LinearLayout.LayoutParams(0, -1, 1));
    int tint = label.equals("Add") ? TEAL : INK;
    String line = LineIcon.forGlyph(icon);
    if (line != null) {
      ImageView glyph = new ImageView(a);
      glyph.setImageDrawable(new LineIcon(line, tint));
      LinearLayout.LayoutParams area = new LinearLayout.LayoutParams(dp(24), dp(24));
      area.bottomMargin = dp(3);
      cell.addView(glyph, area);
    } else cell.addView(label(icon, 24, tint));
    cell.addView(label(ScanCaption.label(a, label), 11, INK));
    cell.setFocusable(true);
    cell.setContentDescription(ScanCaption.label(a, label));
    cell.setOnClickListener(v -> r.run());
  }

  void more() {
    String[] ops = {a.getString(R.string.scan_caption_save_pdf), a.getString(R.string.scan_caption_import_images_from_gallery), a.getString(R.string.scan_caption_import_files_alt), a.getString(R.string.scan_caption_rename), a.getString(R.string.scan_caption_delete_document)};
    new AlertDialog.Builder(a)
        .setItems(
            ops,
            (d, i) -> {
              switch (i) {
                case 0:
                  if (!pages.isEmpty()) a.savePdf(a.doc);
                  break;
                case 1:
                  a.pickPhotos(a.doc);
                  break;
                case 2:
                  a.pickImages(a.doc);
                  break;
                case 3:
                  rename();
                  break;
                case 4:
                  a.confirm(
                      a.getString(R.string.scan_caption_delete_this_document_and_its_pages),
                      () -> {
                        a.store.removeDoc(a.doc);
                        a.finish();
                      });
              }
            })
        .show();
  }

  void share() {
    if (pages.isEmpty()) return;
    Dialog dialog = new Dialog(a);
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
    LinearLayout box = a.col();
    box.setBackgroundColor(SURFACE);
    box.setPadding(dp(15), dp(8), dp(15), dp(8));
    String[] kinds = {
      a.getString(R.string.scan_caption_share_as_pdf),
      a.getString(R.string.scan_caption_share_as_long_image),
      a.getString(R.string.scan_caption_share_as_images),
      a.getString(R.string.scan_caption_export_pages_as_separate_pdfs),
      a.getString(R.string.scan_caption_save_pdf_on_device),
      a.getString(R.string.scan_caption_save_original_page_images_zip)
    };
    for (int i = 0; i < kinds.length; i++) {
      final int k = i;
      if (k == 3 && pages.size() < 2) continue;
      TextView btn = a.text(kinds[i], 17, INK, false);
      btn.setGravity(Gravity.CENTER_VERTICAL);
      btn.setPadding(dp(16), 0, dp(16), 0);
      box.addView(btn, new LinearLayout.LayoutParams(-1, dp(56)));
      btn.setOnClickListener(
          v -> {
            dialog.dismiss();
            if (k == 0) a.sharePdf(a.doc);
            else if (k == 3) a.sharePdf(a.doc, true);
            else if (k == 4) a.savePdf(a.doc);
            else if (k == 5) a.saveOriginalImages(a.doc);
            else a.shareImages(a.doc, k == 1);
          });
    }
    dialog.setContentView(box);
    Window w = dialog.getWindow();
    if (w != null) {
      w.setGravity(Gravity.BOTTOM);
      w.setBackgroundDrawableResource(android.R.color.transparent);
      w.setLayout(-1, -2);
    }
    dialog.show();
  }
}
