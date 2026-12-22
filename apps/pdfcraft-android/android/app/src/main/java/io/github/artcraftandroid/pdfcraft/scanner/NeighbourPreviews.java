package io.github.artcraftandroid.pdfcraft.scanner;

import android.graphics.Bitmap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The page editor's previews of the pages either side of the one shown, made while the person looks
 * at it, so a swipe to the next page shows it at once instead of after its preview is made (#1208).
 * A few bitmaps, kept by the page's look (file, crop, turns, look, ink) and the preview size: any
 * edit to a page changes its key, so a stale preview is never shown. Bitmaps here are never
 * recycled by the editor; the garbage collector frees them once they leave the map and the screen.
 */
final class NeighbourPreviews {
  /** The pages shown and the two either side: enough to swipe back and forth. */
  static final int KEEP = 3;

  private static final Map<String, Bitmap> kept =
      new LinkedHashMap<String, Bitmap>(8, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
          return size() > KEEP;
        }
      };

  private NeighbourPreviews() {}

  /** What a preview of [p] at [pixels] looks like; [recipe] is Pro Scan's finish option. */
  static String key(Store.Page p, int pixels, String recipe) {
    return p.id + "|" + p.file + "|" + p.corners + "|" + p.curvedCrop + "|" + p.turns + "|" + p.filter
        + "|" + p.brightness + "|" + p.contrast + "|" + p.sharpness + "|" + p.lookOptions + "|"
        + p.ink + "|" + p.batchRender + "|" + pixels + "|" + recipe;
  }

  static synchronized Bitmap get(String key) {
    Bitmap b = kept.get(key);
    return b == null || b.isRecycled() ? null : b;
  }

  static synchronized boolean has(String key) {
    return get(key) != null;
  }

  static synchronized void put(String key, Bitmap b) {
    if (b != null && !b.isRecycled()) kept.put(key, b);
  }

  /** Forget every kept preview, when the editor closes. */
  static synchronized void clear() {
    kept.clear();
  }
}
