package org.folioscan.mobile;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import java.io.*;
import java.util.*;

final class Images {
  static final String[] FILTERS = ScanFilters.NAMES;

  static Bitmap decode(ImageDecoder.Source src, int max) throws IOException {
    return ImageDecoder.decodeBitmap(
        src,
        (decoder, info, source) -> {
          int w = info.getSize().getWidth(), h = info.getSize().getHeight();
          double scale = Math.min(1.0, (double) max / Math.max(w, h));
          decoder.setTargetSize(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
          decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
          decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
        });
  }

  /** Preserves JPEG input byte-for-byte, including its original orientation and metadata. */
  private static BitmapFactory.Options stageInput(Context context, Uri uri, File destination)
      throws IOException {
    boolean keep = false;
    try {
      try (InputStream in = context.getContentResolver().openInputStream(uri);
          OutputStream out = new BufferedOutputStream(new FileOutputStream(destination))) {
        if (in == null) throw new IOException("Unable to read selected image");
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
      }
      BitmapFactory.Options opt = new BitmapFactory.Options();
      opt.inJustDecodeBounds = true;
      BitmapFactory.decodeFile(destination.toString(), opt);
      keep = ("image/jpeg".equals(opt.outMimeType) || isHeif(opt.outMimeType))
          && opt.outWidth > 0 && opt.outHeight > 0;
      return opt;
    } finally {
      if (!keep) destination.delete();
    }
  }

  private static boolean isHeif(String mime) {
    return "image/heif".equals(mime) || "image/heic".equals(mime)
        || "image/heif-sequence".equals(mime) || "image/heic-sequence".equals(mime);
  }

  private static String importHeif(Store store, File staged, BitmapFactory.Options header)
      throws IOException {
    String filename = "heif-" + UUID.randomUUID() + ".jpg";
    File page = new File(store.photos, filename);
    Bitmap bitmap = null;
    boolean complete = false;
    try {
      BitmapFactory.Options options = new BitmapFactory.Options();
      options.inPreferredConfig = Bitmap.Config.ARGB_8888;
      options.inScaled = false;
      options.inSampleSize = 1;
      long budget = PageJpeg.highBudget(store.context);
      while ((long) header.outWidth * header.outHeight / options.inSampleSize / options.inSampleSize > budget)
        options.inSampleSize *= 2;
      bitmap = BitmapFactory.decodeFile(staged.getPath(), options);
      if (bitmap == null) throw new IOException("Could not read HEIF photograph");
      // The imported master keeps the decoder's native color space, gain map and pixel axes.
      try (OutputStream output = new BufferedOutputStream(new FileOutputStream(page))) {
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output))
          throw new IOException("Could not save HEIF working image");
      }
      complete = true;
      return filename;
    } finally {
      if (bitmap != null) bitmap.recycle();
      staged.delete();
      if (!complete) page.delete();
    }
  }

  static boolean isHeifPage(String name) {
    return name.startsWith("heif-");
  }

  private static Bitmap scanInput(Context context, File file, PageJpeg header) throws IOException {
    if (isHeifPage(file.getName()) && LearnedCorners.available(context))
      return MagicProPageCache.readFull(file.getPath());
    return header.read(Integer.MAX_VALUE);
  }

  static Bitmap readPage(File file, int maximum) throws IOException {
    return PageJpeg.describe(file).read(maximum);
  }

  static String ingest(Context ctx, Store store, Uri uri) throws IOException {
    String name = PageJpeg.importName(ctx, uri);
    File file = new File(store.photos, name);
    BitmapFactory.Options header = stageInput(ctx, uri, file);
    if (header.outWidth > 0 && header.outHeight > 0) {
      if ("image/jpeg".equals(header.outMimeType)) return name;
      if (isHeif(header.outMimeType)) return importHeif(store, file, header);
    }
    Bitmap b = decode(ImageDecoder.createSource(ctx.getContentResolver(), uri), 2600);
    boolean ok = false;
    try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(file))) {
      if (!b.compress(Bitmap.CompressFormat.JPEG, 94, stream))
        throw new IOException("Could not write image");
      stream.flush();
      ok = true;
    } finally {
      b.recycle();
      if (!ok) file.delete();
    }
    return name;
  }

  static float[] corners(String value) {
    String[] pieces = value.split(",");
    float[] q = new float[8];
    for (int i = 0; i < 8; i++) q[i] = Float.parseFloat(pieces[i]);
    return q;
  }

  static String encode(float[] q) {
    StringJoiner out = new StringJoiner(",");
    for (float f : q) out.add(Float.toString(f));
    return out.toString();
  }

  static boolean valid(float[] q) {
    for (int i = 0; i < 4; i++) {
      int a = 2 * i, b = 2 * ((i + 1) % 4), c = 2 * ((i + 2) % 4);
      float cross = (q[b] - q[a]) * (q[c + 1] - q[b + 1]) - (q[b + 1] - q[a + 1]) * (q[c] - q[b]);
      if (cross < .005f) return false;
    }
    return true;
  }

  static Bitmap render(Store store, Store.Page p, int limit) throws IOException {
    if (p.filter != 3) return RegularPageMaster.read(store, p, limit);
    return renderLive(store, p, limit);
  }

  static Bitmap renderLive(Store store, Store.Page p, int limit) throws IOException {
    Bitmap image = renderBase(store, p, limit);
    PageInk.paint(image, p);
    return image;
  }

  static Bitmap renderAdjustmentPreview(Store store, Store.Page p, boolean multiPage)
      throws IOException {
    AdjustmentPreview preview = new AdjustmentPreview(store.context, multiPage);
    Bitmap image;
    if (multiPage && p.filter != 3) {
      Bitmap trimmed = RegularPageMaster.readAdjustmentTrim(store, p, preview);
      image = applyEdits(trimmed, p, p.filter, preview, 0);
    } else image = renderBase(store, p, 0, preview);
    PageInk.paint(image, p);
    return image;
  }

  static Bitmap renderBase(Store store, Store.Page p, int limit) throws IOException {
    return renderBase(store, p, limit, null);
  }

  private static Bitmap renderBase(Store store, Store.Page p, int limit, AdjustmentPreview preview) throws IOException {
    if (p.filter == 3 && MagicProPageCache.useMaster(store, p)) {
      Bitmap enhanced = preview == null ? MagicProPageCache.read(store, p, limit, true)
                                        : MagicProPageCache.readAdjustment(store, p, preview);
      return applyEdits(enhanced, p, 0, preview, p.turns);
    }
    return applyEdits(rectify(store, p, limit, preview), p, p.filter, preview, p.turns);
  }

  static Bitmap renderRegularSave(Store store, Store.Page p, boolean batch) throws IOException {
    Bitmap rectified = rectify(store, p, 0, null);
    if (batch) rectified = orientPage(rectified, p.turns);
    Bitmap result = applyEdits(rectified, p, p.filter, null, batch ? 0 : p.turns);
    PageInk.paint(result, p);
    return result;
  }

  static Bitmap renderRegularTrim(Store store, Store.Page p) throws IOException {
    return orientPage(rectify(store, p, 0, null), p.turns);
  }

  private static Bitmap rectify(Store store, Store.Page p, int limit, AdjustmentPreview preview) throws IOException {
    File file = new File(store.photos, p.file);
    Bitmap source = scanInput(store.context, file, PageJpeg.describe(file));
    try {
      float[] quad = p.corners == null || CaptureScenes.preserveSource(p.corners) ? null : corners(p.corners);
      boolean learned = LearnedCorners.available(store.context);
      boolean flattenPage = MagicProOptions.flattenGeometry(p.filter, p.curvedCrop, p.magicOptions);
      if (!learned && flattenPage) {
        ClassicRectifier.CurveGrid grid = CurvedPage.fit(store.context, file, p.corners, source, quad, limit == 0 && preview == null);
        if (grid != null) return ClassicRectifier.render(source, quad, limit, preview, grid, MagicProOptions.fillMargins(p.filter, p.magicOptions));
      }
      boolean fillMargins = MagicProOptions.fillMargins(p.filter, p.magicOptions);
      Bitmap rectified = learned && flattenPage && quad != null
          ? ScannerBounds.correctFullFrame(store.context, source, quad, fillMargins) : null;
      if (rectified == null && flattenPage && learned && quad != null)
        rectified = CurvedOutline.correctScanner(store.context, source, quad, fillMargins);
      if (rectified == null && quad == null) rectified = source.copy(Bitmap.Config.ARGB_8888, true);
      if (rectified != null) {
        int w = rectified.getWidth(), h = rectified.getHeight();
        int outW = w, outH = h;
        if (preview != null) {
          int sample = preview.sample(w, h);
          outW = (w + sample - 1) / sample;
          outH = (h + sample - 1) / sample;
        } else if (limit > 0 && Math.max(w, h) > limit) {
          float scale = (float) limit / Math.max(w, h);
          outW = Math.max(1, Math.round(w * scale));
          outH = Math.max(1, Math.round(h * scale));
        }
        if (outW != w || outH != h) {
          Bitmap limited = Bitmap.createScaledBitmap(rectified, outW, outH, true);
          rectified.recycle();
          rectified = limited;
        }
      } else rectified = ClassicRectifier.render(source, quad, limit, preview, null, MagicProOptions.fillMargins(p.filter, p.magicOptions));
      return rectified;
    } finally {
      source.recycle();
    }
  }

  private static Bitmap applyEdits(Bitmap dest, Store.Page p, int preset, AdjustmentPreview preview, int turns) {
    if (!dest.isMutable() || dest.getConfig() != Bitmap.Config.ARGB_8888) {
      Bitmap mutable = dest.copy(Bitmap.Config.ARGB_8888, true);
      dest.recycle();
      dest = mutable;
    }
    // A cached Magic Pro image already received its cleanup; the neutral pass only adjusts its tone.
    int options = preset == p.filter ? p.magicOptions : MagicProOptions.DEFAULT;
    Bitmap processed = ScanFilters.apply(dest, preset, p.brightness, p.contrast, p.sharpness, preview, options);
    if (processed != dest) {
      dest.recycle();
      dest = processed;
    }
    return orientPage(dest, turns);
  }

  /**
   * A quick first picture of a page: the archived photo decoded small and straightened by its
   * corners, with no filter and no network. Shown while the real page is made (#828), as the
   * earlier scanner's first picture did. Null when it cannot be made.
   */
  static Bitmap draftPreview(Store store, Store.Page page, int limit) {
    Bitmap source = null, draft = null;
    try {
      source = decode(ImageDecoder.createSource(new File(store.photos, page.file)), limit);
      draft = CaptureScenes.preserveSource(page.corners) || page.corners == null
          ? source : ClassicRectifier.render(source, corners(page.corners), limit);
      return orientPage(draft, page.turns);
    } catch (Exception | LinkageError | OutOfMemoryError unavailable) {
      return null;
    } finally {
      if (source != null && source != draft) source.recycle();
    }
  }

  static Bitmap orientPage(Bitmap dest, int turns) {
    if (turns % 4 != 0) {
      Matrix rotate = new Matrix();
      rotate.setRotate(90 * (turns % 4));
      Bitmap rot = Bitmap.createBitmap(dest, 0, 0, dest.getWidth(), dest.getHeight(), rotate, true);
      dest.recycle();
      dest = rot;
    }
    return dest;
  }

  static float[] guess(Store store, File file, Bitmap sample) {
    return guess(store.context, file, sample);
  }

  static float[] guess(Context context, File file, Bitmap sample) {
    return corners(guessCrop(context, file, sample));
  }

  static String guessCrop(Context context, File file, Bitmap sample) {
    return guessCrop(context, file, sample, false);
  }

  static String guessCrop(Context context, File file, Bitmap sample, boolean useModel) {
    return guessCrop(context, file, sample, useModel, true);
  }

  static String guessCrop(Context context, File file, Bitmap sample, boolean useModel, boolean camera) {
    PageJpeg header;
    try {
      header = PageJpeg.describe(file);
    } catch (IOException e) {
      return LearnedCorners.available(context) ? Store.FULL : encode(guess(sample));
    }
    if (LearnedCorners.available(context)) {
      try {
        Bitmap full = scanInput(context, file, header);
        String crop;
        try {
          crop = LearnedCorners.detectCrop(context, full, header.displayWidth, header.displayHeight);
        } finally {
          full.recycle();
        }
        if (crop == null) return Store.FULL;
        if (header.hasResizedWorkingCopy() && OverlapCrop.recheckImport(crop, header.displayWidth, header.displayHeight)
            && OverlapCrop.enabled(context)) {
          // The working JPEG can hide an extrapolated intersection. Compare the archived image
          // before committing a high-perspective crop. Both frames use upright normalized coordinates.
          try {
            Bitmap archived = header.readArchivedForBorders();
            try {
              String original = LearnedCorners.detectCrop(context, archived, archived.getWidth(), archived.getHeight());
              return OverlapCrop.reconcile(crop, original);
            } finally {
              archived.recycle();
            }
          } catch (IOException | RuntimeException | LinkageError | OutOfMemoryError unavailable) {
            return OverlapCrop.REVIEW;
          }
        }
        return crop;
      } catch (IOException | RuntimeException | LinkageError e) {
        android.util.Log.w("PdfCraftScan", "Border detection failed for this image", e);
        return Store.FULL;
      }
    }
    if (camera && useModel) {
      float[] outer = FolioRust.outerSheet(sample);
      if (outer != null) return encode(BorderGeometry.trim(outer, header.displayWidth, header.displayHeight, 5f));
    }
    float[] proposal = PageCorners.detect(sample);
    if (proposal != null && !valid(proposal)) proposal = null;
    float[] front = proposal == null ? null : ForegroundSheet.still(context, sample, proposal);
    // The colour detector can see the sheet beneath an aligned front page. Once the seam
    // check finds that front page, keep it even if the network favours the larger one.
    if (camera && useModel && front == null) front = FolioRust.foregroundPage(sample, proposal, false);
    if (useModel && front == null) {
      float[] learned = FolioRust.modelCorners(context, sample, false);
      // The seam selector is calibrated on the colour detector's enclosing sheet. A second
      // pass on a different outline can interpret a printed panel as a separate page.
      if (learned != null) proposal = learned;
    }
    float[] chosen = front == null ? proposal : front;
    if (chosen == null) return Store.FULL;
    return encode(BorderGeometry.trim(chosen, header.displayWidth, header.displayHeight, 5f)) +
        (front == null ? "" : OverlapCrop.RECOVERED);
  }

  static float[] guess(Bitmap source) {
    float[] corners = PageCorners.detect(source);
    return corners != null && valid(corners) ? corners : corners(Store.FULL);
  }

  static void writeSavedJpeg(Store store, Store.Page page, OutputStream stream) throws IOException {
    if (page.filter != 3) {
      RegularPageMaster.write(store, page, stream);
      return;
    }
    byte[] master = MagicProPageCache.unmodifiedMaster(store, page);
    if (master != null) {
      stream.write(master);
      return;
    }
    Bitmap edited = render(store, page, Integer.MAX_VALUE);
    try {
      long area = (long) edited.getWidth() * edited.getHeight();
      stream.write(PageQuantization.encode(edited, area <= 2_000_000L ? 70 : 60));
    } finally {
      edited.recycle();
    }
  }

  static void pdf(Store store, List<Store.Page> pages, OutputStream stream) throws IOException {
    PdfScanDocument.write(store, pages, stream, PdfScanDocument.Size.ORIGINAL);
  }
}
