package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.function.Consumer;

/**
 * Local, user-adjustable book and card layouts. Coordinates are normalized to the captured spread.
 */
final class CaptureScenes {
  static final int SINGLE = 0,
      BATCH = 1,
      CARD = 2,
      TEXT = 3,
      BOOK = 4,
      BOARD = 5,
      SLIDES = 6,
      CERTIFICATE = 7;
  static final String[] NAMES = {
    "Single", "Batch", "ID Cards", "Extract Text", "Book", "Whiteboard", "Slides", "Certificate"
  };
  static final String EXTRA_MODE = "pdfcraft.scan.CAPTURE_MODE";
  static final String EXTRA_CORNERS = "pdfcraft.scan.CAPTURE_CORNERS";
  static final String EXTRA_BOOK = "pdfcraft.scan.BOOK_SHAPES";

  // The numeric prefix remains editable as the outer rectangle. The optional suffix records
  // that this scene already supplied final geometry or explicitly declined to trim the source.
  static final String PRESERVE_SOURCE = Store.FULL + ",source";

  static final String BOOK_LEAF = Store.FULL + ",book";

  static boolean preserveSource(String crop) {
    return OverlapCrop.REVIEW.equals(crop) || PRESERVE_SOURCE.equals(crop) || BOOK_LEAF.equals(crop) || CertificateBounds.UNCROPPED.equals(crop);
  }

  static String editedCrop(String previous, float[] crop) {
    if (preserveSource(previous) && Arrays.equals(crop, Images.corners(Store.FULL))) return OverlapCrop.REVIEW.equals(previous) ? PRESERVE_SOURCE : previous;
    String edited = Images.encode(crop);
    return CertificateBounds.isCertificate(previous) ? edited + CertificateBounds.TAG : edited;
  }

  private CaptureScenes() {}

  static void cropDialog(
      Activity host, Bitmap preview, float[] initial, Consumer<float[]> accept, Runnable discard) {
    CropView view = new CropView(host, preview, initial);
    FrameLayout frame = new FrameLayout(host);
    frame.addView(
        view,
        new FrameLayout.LayoutParams(
            -1, Math.max(220, (int) (host.getResources().getDisplayMetrics().heightPixels * .53))));
    AlertDialog dialog =
        new AlertDialog.Builder(host)
            .setTitle(host.getString(R.string.scan_caption_adjust_page_borders))
            .setView(frame)
            .setNegativeButton(host.getString(R.string.scan_caption_retake), (d, w) -> discard.run())
            .setPositiveButton(host.getString(R.string.scan_caption_use_page), (d, w) -> accept.accept(view.q.clone()))
            .create();
    dialog.setOnCancelListener(d -> discard.run());
    dialog.setOnDismissListener(d -> preview.recycle());
    dialog.show();
  }

  static void bookDialog(Activity host, Bitmap preview, File original, java.util.concurrent.Executor worker, Consumer<String> accept, Runnable discard) {
    BookReview.show(host, preview, original, worker, accept, discard);
  }

  private static Bitmap turnClockwise(Bitmap image) {
    Matrix m = new Matrix();
    m.setRotate(90);
    return Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), m, false);
  }

  private static float seam(float[] q, float y) {
    return Math.max(
        .12f,
        Math.min(
            .88f,
            2 * (y - .5f) * (y - 1) * q[0] + 4 * y * (1 - y) * q[1] + 2 * y * (y - .5f) * q[2]));
  }

  static List<Bitmap> split(Bitmap source, String recipe) {
    String[] values = recipe.split(",");
    if (values.length < 4 || values.length > 6) throw new IllegalArgumentException("Invalid book gutter");
    float[] q = new float[4];
    for (int i = 0; i < 4; i++) q[i] = Float.parseFloat(values[i]);
    if (values.length >= 5 && Float.parseFloat(values[4]) == 1) {
      Bitmap turned = turnClockwise(source);
      try { return splitUpright(turned, q); }
      finally { if (turned != source) turned.recycle(); }
    }
    return splitUpright(source, q);
  }

  static List<Bitmap> bookPages(Context context, Bitmap source, String recipe, BookScanFacts facts) {
    String[] fields = recipe.split(",");
    boolean automatic = (fields.length == 6 || (fields.length >= 22 && fields.length <= 24)) && Float.parseFloat(fields[5]) == 1f;
    if (!automatic) return split(source, recipe);
    int splitTurns = fields.length >= 23 ? Math.floorMod(Math.round(Float.parseFloat(fields[22])), 4) : 0;
    facts.setSplitTurns(splitTurns);
    facts.setMovedFromPrint(fields.length == 24 && Float.parseFloat(fields[23]) == 1f);
    List<Bitmap> leaves = new ArrayList<>(2);
    try {
      float[][] quads;
      if (fields.length >= 22) {
        quads = new float[2][8];
        for (int side = 0; side < 2; side++)
          for (int i = 0; i < 8; i++) quads[side][i] = Float.parseFloat(fields[6+8*side+i]);
      } else {
        // No review was accepted. Keep the original automatic crop.
        BookSpread detected = BookSpread.detect(context, source, false);
        quads = detected == null ? null : detected.pages;
      }
      if (quads != null) {
        for (float[] leaf : quads) {
          if (leaf == null) continue;
          int[] pixels = BorderGeometry.orderForDewarp(
              BorderGeometry.pixels(leaf, source.getWidth(), source.getHeight()));
          // the leaf straightened by the page route, as measured on Book100 and the owner's album
          CurvedPage.Fit fit = CurvedPage.leaf(context, source, pixels);
          Bitmap out = ClassicRectifier.renderPixels(source, pixels, Integer.MAX_VALUE, fit.getGrid());
          leaves.add(out);
          ScanRust.finishBookLeaf(out, facts, fit.getReason());
        }
      }
      if (!leaves.isEmpty()) {
        int turns = Math.floorMod(Math.round(Float.parseFloat(fields[4])),4);
        for (int i=0; i<leaves.size(); i++) leaves.set(i,Images.orientPage(leaves.get(i),turns));
        return leaves;
      }
    } catch (RuntimeException | LinkageError unavailable) {
      for (Bitmap leaf : leaves) leaf.recycle();
      android.util.Log.w("PdfCraftScan", "The source-coordinate book crop was unavailable", unavailable);
    } catch (OutOfMemoryError exceeded) {
      for (Bitmap leaf : leaves) leaf.recycle();
      throw exceeded;
    }
    // BookReview stores the split in source coordinates. The fifth field is the turn
    // of each finished leaf, unlike the legacy recipe's pre-split clockwise flag.
    if (splitTurns != 0) {
      List<Bitmap> halves = turnedHalves(source, splitTurns, Math.round(Float.parseFloat(fields[4])));
      facts.reset();
      for (int i = 0; i < halves.size(); i++) facts.processed("halves", 0);
      return halves;
    }
    List<Bitmap> fallbackLeaves = split(source, String.join(",", Arrays.copyOf(fields, 4)));
    try {
      int turns = Math.floorMod(Math.round(Float.parseFloat(fields[4])), 4);
      for (int i = 0; i < fallbackLeaves.size(); i++) {
        fallbackLeaves.set(i, Images.orientPage(fallbackLeaves.get(i), turns));
      }
      // Discard any partial decisions from a failed crop, including its proposed divider.
      facts.reset();
      for (int i = 0; i < fallbackLeaves.size(); i++) facts.processed("halves", 0);
      return fallbackLeaves;
    } catch (RuntimeException | OutOfMemoryError failed) {
      for (Bitmap leaf : fallbackLeaves) leaf.recycle();
      throw failed;
    }
  }

  // Invalid manual quads still need the selected axis. Cut the two halves directly
  // so even a large photo needs no second full-resolution rotated bitmap.
  static List<Bitmap> turnedHalves(Bitmap source, int splitTurns, int turns) {
    int w = source.getWidth(), h = source.getHeight();
    boolean horizontal = (splitTurns & 1) != 0;
    int size = horizontal ? h : w;
    if (size < 2) throw new IllegalArgumentException("Book spread too small");
    Matrix rotation = new Matrix();
    rotation.setRotate(90 * Math.floorMod(turns, 4));
    List<Bitmap> pages = new ArrayList<>(2);
    try {
      for (int i = 0; i < 2; i++) {
        boolean secondHalf = (i == 0) == (splitTurns == 1 || splitTurns == 2);
        int start = secondHalf ? size / 2 : 0;
        int length = secondHalf ? size - start : size / 2;
        pages.add(Bitmap.createBitmap(source, horizontal ? 0 : start, horizontal ? start : 0,
            horizontal ? w : length, horizontal ? length : h, rotation, false));
      }
      return pages;
    } catch (RuntimeException | OutOfMemoryError failed) {
      for (Bitmap page : pages) page.recycle();
      throw failed;
    }
  }

  private static List<Bitmap> splitUpright(Bitmap source, float[] q) {
    int w = source.getWidth(), h = source.getHeight();
    int[] pixels = new int[w * h];
    source.getPixels(pixels, 0, w, 0, 0, w, h);
    List<Bitmap> result = new ArrayList<>();
    try {
      for (int side = 0; side < 2; side++) {
        float edge = (q[0] + 2 * q[1] + q[2]) / 4;
        int dw = Math.max(2, Math.round(w * (side == 0 ? edge : 1 - edge)));
        Bitmap page = Bitmap.createBitmap(dw, h, Bitmap.Config.ARGB_8888);
        result.add(page);
        int[] row = new int[dw];
        for (int y = 0; y < h; y++) {
          float v = y / (float) Math.max(1, h - 1);
          for (int x = 0; x < dw; x++) {
            float u = x / (float) (dw - 1);
            float sy =
                Math.max(
                    0, Math.min(1, v + q[3] * (float) Math.sin(Math.PI * u) * 4 * v * (1 - v)));
            float gutter = seam(q, sy);
            float sx = side == 0 ? u * gutter : gutter + u * (1 - gutter);
            row[x] = pixels[Math.round(sy * (h - 1)) * w + Math.round(sx * (w - 1))];
          }
          page.setPixels(row, 0, dw, 0, y, dw, 1);
        }
      }
      return result;
    } catch (RuntimeException | OutOfMemoryError e) {
      for (Bitmap b : result) b.recycle();
      throw e;
    }
  }

  static Bitmap cardSheet(List<Bitmap> sides, boolean landscape) {
    int w = landscape ? 1754 : 1240, h = landscape ? 1240 : 1754;
    Bitmap sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(sheet);
    canvas.drawColor(Color.WHITE);
    Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    float cw = 85.6f / 210f * 1240, ch = 53.98f / 210f * 1240;
    for (int i = 0; i < sides.size(); i++) {
      Bitmap image = sides.get(i);
      float cx = landscape ? (sides.size() == 1 ? w * .5f : w * (i == 0 ? .28f : .72f)) : w * .5f;
      float cy = landscape ? h * .5f : (sides.size() == 1 ? h * .5f : h * (i == 0 ? .34f : .66f));
      float scale = Math.min(cw / image.getWidth(), ch / image.getHeight());
      float aw = image.getWidth() * scale, ah = image.getHeight() * scale;
      canvas.drawBitmap(
          image, null, new RectF(cx - aw / 2, cy - ah / 2, cx + aw / 2, cy + ah / 2), paint);
    }
    return sheet;
  }
}
