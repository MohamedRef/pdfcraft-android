package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;
import android.content.Intent;
import android.graphics.*;
import java.io.*;
import java.util.*;

/** Expand camera-specific layouts into ordinary editable local pages. */
final class SceneOutput {
  final ArrayList<String> files = new ArrayList<>(),
      crops = new ArrayList<>(),
      originals = new ArrayList<>();
  /** Each file's upright turn when it was found with the edges from the same read (#1207), else -1. */
  final ArrayList<Integer> turns = new ArrayList<>();
  final int mode;
  final ArrayList<String> reviewed, books;
  final boolean landscape, gallery;

  SceneOutput(Intent data) {
    gallery = data == null || data.getBooleanExtra("fromGallery", false);
    mode =
        data == null
            ? CaptureScenes.SINGLE
            : data.getIntExtra(CaptureScenes.EXTRA_MODE, CaptureScenes.SINGLE);
    landscape = data != null && "landscape".equals(data.getStringExtra("cardLayout"));
    reviewed = data == null ? null : data.getStringArrayListExtra(CaptureScenes.EXTRA_CORNERS);
    books = data == null ? null : data.getStringArrayListExtra(CaptureScenes.EXTRA_BOOK);
  }

  private static String at(List<String> list, int i) {
    return list != null && i < list.size() ? list.get(i) : "";
  }

  void prepare(Store store, List<String> inputs, int preferred) throws IOException {
    prepare(store, inputs, preferred, null);
  }

  void prepare(Store store, List<String> inputs, int preferred, PhotoImport stage) throws IOException {
    prepare(store, inputs, preferred, stage, Collections.emptySet());
  }

  void prepare(Store store, List<String> inputs, int preferred, PhotoImport stage, Set<String> asIs) throws IOException {
    prepare(store, inputs, preferred, stage, asIs, null);
  }

  /** The upright check of a page whose edges were just found, given the photo read once at 1120 px (#1207). */
  interface Upright {
    int turn(File file, String crop, Bitmap photo);
  }

  /**
   * [asIs]: pages of an imported PDF, kept whole without looking for edges (#1206). [upright], when
   * given, is asked for each single or batch page whose edges are found here, with the same 1120 px
   * read the edge finder's 350 px copy is made from, so a photo is decoded once, not twice (#1207).
   */
  void prepare(Store store, List<String> inputs, int preferred, PhotoImport stage, Set<String> asIs,
               Upright upright) throws IOException {
    if (stage != null) stage.pages(inputs.size());
    List<Bitmap> cards = new ArrayList<>();
    Bitmap photo = null;
    int readOnce = 0;
    long started = android.os.SystemClock.uptimeMillis();
    try {
      for (int i = 0; i < inputs.size(); i++) {
        String input = inputs.get(i);
        File file = new File(store.photos, input);
        String crop = at(reviewed, i);
        boolean kept = asIs.contains(input) && (mode == CaptureScenes.SINGLE || mode == CaptureScenes.BATCH);
        PhotoFrameCheck frame = stage == null || kept ? null : new PhotoFrameCheck(i + 1, inputs.size());
        if (kept) {
          // a PDF page is already flat: only its small picture for the import screen
          if (stage != null) {
            stage.step(R.string.scan_photo_edges, i, inputs.size());
            Bitmap small = Images.readPage(file, 350);
            try {
              stage.preview(i, small);
            } finally {
              small.recycle();
            }
          }
          crop = PdfImportFacts.startCrop(true, crop);
        } else if (mode != CaptureScenes.BOOK && crop.isEmpty()) {
          if (stage != null) stage.step(R.string.scan_photo_edges, i, inputs.size());
          boolean once = upright != null && (mode == CaptureScenes.SINGLE || mode == CaptureScenes.BATCH);
          if (once) {
            photo = Images.readPage(file, ImportReads.UPRIGHT_SIDE);
            readOnce++;
          }
          Bitmap small = once ? ImportReads.shrink(photo, ImportReads.EDGE_SIDE) : Images.readPage(file, ImportReads.EDGE_SIDE);
          try {
            if (stage != null) stage.preview(i, small);
            crop = guess(store, file, small, gallery || ((mode == CaptureScenes.SINGLE || mode == CaptureScenes.BATCH) && CameraCaptureDiagnostics.modelBounds(store.context)), !gallery, frame, i);
          } finally {
            if (small != photo) small.recycle();
          }
        }
        if (mode == CaptureScenes.BOOK) {
          String shape = at(books, i);
          if (shape.isEmpty()) shape = "0.5,0.5,0.5,0,0,1";
          BookScanFacts facts = new BookScanFacts(store.context);
          List<Bitmap> leaves;
          try {
            leaves = bookPages(store, file, shape, Integer.MAX_VALUE, facts);
          } catch (OutOfMemoryError fullResolution) {
            facts.reset();
            leaves = bookPages(store, file, shape, 2350, facts);
          }
          try {
            byte[] profile = JpegProfile.read(file);
            int first = files.size();
            for (Bitmap leaf : leaves) addBitmap(store, leaf, profile);
            facts.keep(file, store.photos, files.subList(first, files.size()), shape);
          } finally {
            for (Bitmap leaf : leaves) leaf.recycle();
          }
          originals.add(input);
        } else if (mode == CaptureScenes.CARD) {
          Store.Page page = new Store.Page();
          page.file = input;
          page.corners = crop;
          page.filter = preferred;
          cards.add(Images.renderBase(store, page, 1500));
          originals.add(input);
          if (cards.size() == 2 || i == inputs.size() - 1) {
            Bitmap sheet = CaptureScenes.cardSheet(cards, landscape);
            try {
              addBitmap(store, sheet, null);
            } finally {
              sheet.recycle();
              for (Bitmap b : cards) b.recycle();
              cards.clear();
            }
          }
        } else {
          if (mode == CaptureScenes.CERTIFICATE) {
            PageJpeg source = PageJpeg.describe(file);
            crop = CertificateBounds.check(crop, source.displayWidth, source.displayHeight);
          }
          files.add(input);
          String finished = crop;
          if (frame != null) try {
            finished = frame.finish(store.context, file, crop);
          } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
            ScanKeep.wholePhoto(i + 1, failure);
          }
          crops.add(finished);
          if (photo != null && !kept) {
            if (stage != null) stage.step(R.string.scan_photo_align, i, inputs.size());
            turns.add(upright.turn(file, finished, photo));
          } else turns.add(-1);
        }
        if (photo != null) {
          photo.recycle();
          photo = null;
        }
      }
    } finally {
      for (Bitmap b : cards) b.recycle();
      if (photo != null) photo.recycle();
    }
    if (upright != null) ImportReads.logged(inputs.size(), readOnce, android.os.SystemClock.uptimeMillis() - started);
  }

  /** The page's edges; a failure to look for them keeps the page as the whole photo, marked for a check, not lost. */
  private String guess(Store store, File file, Bitmap small, boolean model, boolean camera, PhotoFrameCheck frame, int index) {
    try {
      return Images.guessCrop(store.context, file, small, model, camera, frame);
    } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
      ScanKeep.wholePhoto(index + 1, failure);
      return mode == CaptureScenes.SINGLE || mode == CaptureScenes.BATCH ? ScanFlowFacts.flagFrame(Store.FULL) : Store.FULL;
    }
  }

  /**
   * #1207: the pages go in as they are, to have their edges found after the grid opens: each
   * photo with the pending whole-photo crop, a PDF page taken as it is with its own crop.
   */
  void defer(List<String> inputs, Set<String> asIs) {
    for (String input : inputs) {
      boolean kept = asIs.contains(input);
      files.add(input);
      crops.add(kept ? PdfImportFacts.startCrop(true, "") : GridFirst.PENDING);
      turns.add(kept ? -1 : 0);
    }
  }

  int pageFilter(android.content.Context context, int preferred) {
    switch (mode) {
      case CaptureScenes.CERTIFICATE: return ScanPreferences.certificateFilter(context);
      case CaptureScenes.SLIDES: return 2; // Color Boost, the fixed PPT scene selection.
      case CaptureScenes.BOARD: // No generated board image exists on a fresh offline capture.
      case CaptureScenes.CARD: return 0;
      default: return preferred;
    }
  }

  private List<Bitmap> bookPages(Store store, File file, String shape, int limit, BookScanFacts facts) throws IOException {
    Bitmap source = Images.readPage(file, limit);
    try {
      return CaptureScenes.bookPages(store.context, source, shape, facts);
    } finally {
      source.recycle();
    }
  }

  private void addBitmap(Store store, Bitmap image, byte[] profile) throws IOException {
    boolean book = mode == CaptureScenes.BOOK;
    String name = book ? "book-" + UUID.randomUUID() + ".png" : UUID.randomUUID() + ".jpg";
    File target = new File(store.photos, name);
    boolean ok = false;
    try {
      try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(target))) {
        if (!image.compress(book ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 96, stream))
          throw new IOException("Could not save composed page.");
      }
      if (book && profile != null) BookLeafProfile.attach(target, profile);
      files.add(name);
      crops.add(book ? CaptureScenes.BOOK_LEAF : CaptureScenes.PRESERVE_SOURCE);
      turns.add(-1);
      ok = true;
    } finally {
      if (!ok) target.delete();
    }
  }
}
