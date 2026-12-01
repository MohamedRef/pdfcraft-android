package org.folioscan.mobile;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/**
 * Ordinary full-frame import detector using the selected APK's verified offline graph parameters.
 */
final class LearnedCorners {
  private static final String GRAPH = "page-border";
  private static final int IMPORT = 0, BOOK = 1, PREVIEW = 2;
  private static final String RUST_GRAPH = "pro-graphs/" + GRAPH + ".onnx";
  private static AssetManager checkedPackagedAssets;
  private static boolean packagedGraphPresent;

  private static final class PixelRuntime {
    static final boolean LOADED = load();
    private static boolean load() {
      try {
        ProCpu.ensureLoaded();
        return true;
      } catch (LinkageError unavailable) {
        android.util.Log.w("PdfCraftScan", "Learned scanner pixel runtime unavailable", unavailable);
        return false;
      }
    }
  }

  private LearnedCorners() {}

  static String importedPackVersion(Context context) {
    if (!ScanModelAssets.enableImported(context)) return null;
    File border = LocalScanPack.file(context, RUST_GRAPH);
    return border != null && PixelRuntime.LOADED ? border.getParentFile().getParentFile().getName() : null;
  }

  static boolean available(Context context) {
    return importedPackVersion(context) != null || embeddedAvailable(context);
  }

  static boolean embeddedAvailable(Context context) {
    return packagedGraphPresent(context) && PixelRuntime.LOADED;
  }

  private static synchronized boolean packagedGraphPresent(Context context) {
    Context app = context.getApplicationContext();
    AssetManager assets = (app == null ? context : app).getAssets();
    if (checkedPackagedAssets != assets) {
      // the graph inference loads (#886): a pack with only the older .mnn cannot run it (#1010)
      try (InputStream graph = assets.open(RUST_GRAPH)) {
        packagedGraphPresent = graph.read() >= 0;
      } catch (IOException e) {
        packagedGraphPresent = false;
      }
      checkedPackagedAssets = assets;
    }
    return packagedGraphPresent;
  }

  static float[] detect(Context context, Bitmap source, int fullWidth, int fullHeight) {
    String crop = detectCrop(context, source, fullWidth, fullHeight);
    return crop == null ? null : Images.corners(crop);
  }

  static int[] importPlane(Context context, Bitmap source) {
    return detectPlane(context, source, source.getWidth(), source.getHeight(), IMPORT);
  }

  static String detectCrop(Context context, Bitmap source, int fullWidth, int fullHeight) {
    int[] points = detectPlane(context, source, fullWidth, fullHeight, IMPORT);
    if (points == null) return null;
    boolean suspect = OverlapCrop.suspect(points, fullWidth, fullHeight);
    BorderGeometry.adjust(points, 5f);
    float[] normalized = BorderGeometry.scanBounds(points, fullWidth, fullHeight);
    if (suspect) return OverlapCrop.check(context, source, normalized, fullWidth, fullHeight);
    float[] front = ForegroundSheet.find(context, source, normalized);
    return front == null ? Images.encode(normalized)
        : Images.encode(BorderGeometry.trim(front, fullWidth, fullHeight, 5f)) + OverlapCrop.RECOVERED;
  }

  static int[] preview(Context context, Bitmap source) {
    return detectPlane(context, source, source.getWidth(), source.getHeight(), PREVIEW);
  }

  private static int[] detectPlane(Context context, Bitmap source, int fullWidth, int fullHeight, int mode) {
    int w = source.getWidth(), h = source.getHeight();
    float scale = (float) Math.min(1.0, 416.0 / Math.max(w, h));
    // ARM64 cardCut uses FCVTAS for the working dimensions.
    int mw = Math.round(w * scale), mh = Math.round(h * scale);
    if (mw < 2 || mh < 2) return null;
    float[] corners = geometry(context, source, mw, mh, mode);
    if (corners == null) return null;
    int[] points = new int[8];
    float reverseScale = 1f / scale;
    for (int k = 0; k < 8; k++) {
      int decoded = (k & 1) == 0 ? w : h;
      int fullSize = (k & 1) == 0 ? fullWidth : fullHeight;
      float workingToFull =
          decoded == fullSize ? reverseScale : reverseScale * (fullSize / (float) decoded);
      // cardCut multiplies in single precision, adds 0.5 in double, then truncates.
      points[k] = (int) ((double) (corners[k] * workingToFull) + .5);
    }
    return points;
  }

  static float[] bookGutter(Context context, Bitmap source) {
    int w = source.getWidth(), h = source.getHeight();
    double scale = Math.min(1.0, 600.0 / Math.max(w, h));
    int mw = (int)(scale * w), mh = (int)(scale * h);
    if (mw < 5 || mh < 5) return null;
    return geometry(context, source, mw, mh, BOOK);
  }

  private static float[] geometry(Context context, Bitmap source, int w, int h, int mode) {
    io.github.artcraftandroid.pdfcraft.core.ScanBorderNetwork rust = RustBorderNetwork.get(context);
    if (rust == null) throw RustImageNetworks.missing(GRAPH);
    return RustBorderNetwork.geometry(rust, source, w, h, mode);
  }
}
