package io.github.artcraftandroid.pdfcraft.scanner;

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

  private static Bitmap scanInput(Context context, File file, PageJpeg header) throws IOException {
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
    PageInk.paint(store, image, p, MarkPlace.key(p));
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
    PageInk.paint(store, image, p, MarkPlace.key(p));
    return image;
  }

  static Bitmap renderBase(Store store, Store.Page p, int limit) throws IOException {
    return renderBase(store, p, limit, null);
  }

  private static Bitmap renderBase(Store store, Store.Page p, int limit, AdjustmentPreview preview) throws IOException {
    if (p.filter == 3 && ProScanPageCache.useMaster(store, p)) {
      Bitmap enhanced = preview == null ? ProScanPageCache.read(store, p, limit, true)
                                        : ProScanPageCache.readAdjustment(store, p, preview);
      return applyEdits(enhanced, p, 0, preview, p.turns);
    }
    return applyEdits(rectify(store, p, limit, preview), p, p.filter, preview, p.turns);
  }

  static Bitmap renderRegularSave(Store store, Store.Page p, boolean batch) throws IOException {
    Bitmap rectified = rectify(store, p, 0, null);
    if (batch) rectified = orientPage(rectified, p.turns);
    Bitmap result = applyEdits(rectified, p, p.filter, null, batch ? 0 : p.turns);
    PageInk.paint(store, result, p, MarkPlace.key(p));
    return result;
  }

  static Bitmap renderRegularTrim(Store store, Store.Page p) throws IOException {
    return orientPage(rectify(store, p, 0, null), p.turns);
  }

  /** The page cut out (and flattened when chosen) at full size, before any look or turn. */
  static Bitmap renderFlatTrim(Store store, Store.Page p) throws IOException {
    return rectify(store, p, 0, null);
  }

  private static Bitmap rectify(Store store, Store.Page p, int limit, AdjustmentPreview preview) throws IOException {
    File file = new File(store.photos, p.file);
    Bitmap source = scanInput(store.context, file, PageJpeg.describe(file));
    try {
      float[] quad = p.corners == null || CaptureScenes.preserveSource(p.corners) ? null : corners(p.corners);
      boolean flattenPage = ProScanOptions.flattenGeometry(p.filter, p.curvedCrop, p.lookOptions);
      if (flattenPage) {
        ClassicRectifier.CurveGrid grid = CurvedPage.fit(store.context, file, p.corners, source, quad, limit == 0 && preview == null);
        if (grid != null) return ClassicRectifier.render(source, quad, limit, preview, grid, ProScanOptions.fillMargins(p.filter, p.lookOptions));
      }
      Bitmap rectified;
      if (quad == null) {
        int w = source.getWidth(), h = source.getHeight();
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
        // a smaller picture is made straight from the photo, without a second full-size copy of it
        rectified = outW != w || outH != h ? Bitmap.createScaledBitmap(source, outW, outH, true)
            : source.copy(Bitmap.Config.ARGB_8888, true);
      } else rectified = ClassicRectifier.render(source, quad, limit, preview, null, ProScanOptions.fillMargins(p.filter, p.lookOptions));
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
    // A cached Pro Scan image already received its cleanup; the neutral pass only adjusts its tone.
    int options = preset == p.filter ? p.lookOptions : ProScanOptions.DEFAULT;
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

  /**
   * The grid's first picture of a page with its look (#1207): the photo decoded only as large as
   * the cut-out page needs, straightened, given its look by the same quick route as the camera's
   * capture card, then its markup and turn. A small copy takes a fraction of a second, where the
   * full-size page made for saving takes 2 to 3 s, so every tile shows its look almost at once and
   * the made page replaces it later. Null when it cannot be made.
   */
  static Bitmap lookDraft(Store store, Store.Page page, int limit) {
    Bitmap source = null, draft = null;
    try {
      File file = new File(store.photos, page.file);
      boolean whole = CaptureScenes.preserveSource(page.corners) || page.corners == null;
      float[] quad = whole ? null : corners(page.corners);
      PageJpeg header = PageJpeg.describe(file);
      int decodeLimit = draftDecodeLimit(quad, header.displayWidth, header.displayHeight, limit);
      source = decode(ImageDecoder.createSource(file), decodeLimit);
      if (whole) {
        draft = source.isMutable() && source.getConfig() == Bitmap.Config.ARGB_8888
            ? source : source.copy(Bitmap.Config.ARGB_8888, true);
      } else draft = ClassicRectifier.render(source, quad, limit);
      if (draft != source) {
        source.recycle();
        source = null;
      }
      if (!draft.isMutable() || draft.getConfig() != Bitmap.Config.ARGB_8888) {
        Bitmap mutable = draft.copy(Bitmap.Config.ARGB_8888, true);
        draft.recycle();
        draft = mutable;
      }
      Bitmap looked = ScanFilters.captureCard(draft, page.filter, page.brightness, page.contrast, page.sharpness, page.lookOptions);
      if (looked != draft) draft.recycle();
      draft = orientPage(looked, page.turns);
      // working out the page's curve would take longer than this picture is on screen
      PageInk.paint(draft, page);
      return draft;
    } catch (Exception | LinkageError | OutOfMemoryError unavailable) {
      if (draft != null && draft != source) draft.recycle();
      return null;
    } finally {
      if (source != null && source != draft) source.recycle();
    }
  }

  /**
   * How large to decode a photo so the page cut out of it is about [limit] pixels on its long
   * side (#1207): a page that fills a third of the photo needs a decode three times as large, up to
   * four times [limit], so a tiny crop never decodes the whole photo.
   */
  static int draftDecodeLimit(float[] quad, int width, int height, int limit) {
    if (quad == null || quad.length != 8 || width <= 0 || height <= 0) return limit;
    float minX = 1, maxX = 0, minY = 1, maxY = 0;
    for (int i = 0; i < 8; i += 2) {
      minX = Math.min(minX, quad[i]);
      maxX = Math.max(maxX, quad[i]);
      minY = Math.min(minY, quad[i + 1]);
      maxY = Math.max(maxY, quad[i + 1]);
    }
    float pageSide = Math.max(Math.max(0, maxX - minX) * width, Math.max(0, maxY - minY) * height);
    int photoSide = Math.max(width, height);
    if (pageSide <= 0) return limit;
    long wanted = (long) Math.ceil((double) limit * photoSide / pageSide);
    return (int) Math.max(limit, Math.min((long) limit * 4, Math.min(wanted, photoSide)));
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
    return guessCrop(context, file, sample, useModel, camera, null);
  }

  static String guessCrop(Context context, File file, Bitmap sample, boolean useModel, boolean camera,
                          PhotoFrameCheck frame) {
    PageJpeg header;
    try {
      header = PageJpeg.describe(file);
    } catch (IOException e) {
      return encode(guess(sample));
    }
    if (camera && useModel) {
      float[] outer = ScanRust.outerSheet(sample);
      if (outer != null) return encode(BorderGeometry.trim(outer, header.displayWidth, header.displayHeight, 5f));
    }
    float[] proposal = PageCorners.detect(sample);
    if (proposal != null && !valid(proposal)) proposal = null;
    float[] front = proposal == null ? null : ForegroundSheet.still(context, sample, proposal);
    // The colour detector can see the sheet beneath an aligned front page. Once the seam
    // check finds that front page, keep it even if the network favours the larger one.
    if (camera && useModel && front == null) front = ScanRust.foregroundPage(sample, proposal, false);
    if (useModel && front == null) {
      float[] learned = ScanRust.modelCorners(context, sample, false, file, frame, !camera);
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
    byte[] master = ProScanPageCache.unmodifiedMaster(store, page);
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
    pdf(store, pages, stream, null);
  }

  static void pdf(Store store, List<Store.Page> pages, OutputStream stream, PdfScanDocument.Reading reading) throws IOException {
    PdfScanDocument.write(store, pages, stream, PdfScanDocument.Size.ORIGINAL, reading);
  }
}
