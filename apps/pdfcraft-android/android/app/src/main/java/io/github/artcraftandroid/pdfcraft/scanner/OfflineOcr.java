package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import com.googlecode.tesseract.android.TessBaseAPI;
import io.github.artcraftandroid.pdfcraft.R;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class OfflineOcr implements AutoCloseable {
  /** Both bundled languages at once: about as fast as one, and each word is read as what it is (#1220). */
  static final String ARABIC_AND_ENGLISH = "ara+eng";
  private static final String[] BUNDLED = {"eng", "ara"};

  final String language;
  private final TessBaseAPI engine = new TessBaseAPI();

  /** Opens the scanner's chosen language's model, to read one page or several. */
  OfflineOcr(Context context) throws IOException {
    this(context, ScanPreferences.ocrLanguage(context));
  }

  OfflineOcr(Context context, String language) throws IOException {
    this.language = language;
    File modelHome = prepareModels(context.getApplicationContext());
    if (!engine.init(modelHome.getAbsolutePath(), language)) {
      engine.recycle();
      throw new IOException("Unable to open local OCR model " + language);
    }
    // find the columns and blocks first; the default takes the page for one block and reads across columns
    engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
  }

  @Override
  public void close() {
    engine.recycle();
  }

  static org.json.JSONObject recognize(Context context, Bitmap bitmap) throws Exception {
    try (OfflineOcr reader = new OfflineOcr(context)) {
      return reader.read(bitmap);
    }
  }

  private static org.json.JSONArray box(int[] bounds, int width, int height) throws org.json.JSONException {
    org.json.JSONArray box = new org.json.JSONArray();
    for (int i = 0; i < 4; i++)
      box.put(Math.max(0, Math.min(1,
          bounds[i] / (double) ((i % 2 == 0) ? width : height))));
    return box;
  }

  org.json.JSONObject read(Bitmap bitmap) throws Exception {
    int width = bitmap.getWidth(), height = bitmap.getHeight();
    byte[] gray = new byte[width * height];
    int[] row = new int[width];
    for (int y = 0; y < height; y++) {
      bitmap.getPixels(row, 0, width, 0, y, width, 1);
      for (int x = 0; x < width; x++) {
        int c = row[x];
        gray[y * width + x] = (byte) ((299 * (c >> 16 & 255) + 587 * (c >> 8 & 255) + 114 * (c & 255)) / 1000);
      }
    }
    return read(gray, width, height);
  }

  /** Reads a grey picture: one byte a pixel, row by row. */
  org.json.JSONObject read(byte[] gray, int width, int height) throws Exception {
    java.util.List<OcrLines.Line> lines = lines(gray, width, height);
    TextInk ink = new TextInk(gray, width, height);
    byte[] textOnly = ink.textOnly();
    // photos, barcodes and rules hide the text around them from the recognizer: read again without
    if (textOnly != null) {
      lines = OcrLines.combine(lines, lines(textOnly, width, height), ink.pictures);
      // a rule along a number would fill the spaces between its digits
      ink = new TextInk(textOnly, width, height);
    }
    OcrLines.joinNumbers(lines, ink);
    engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE);
    try {
      OcrLines.checkNumbers(lines, ink, strip -> OcrLines.oneNumber(lines(strip.gray, strip.width, strip.height)));
    } finally {
      engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
    }
    OcrLines.separate(lines);
    StringBuilder text = new StringBuilder();
    org.json.JSONArray found = new org.json.JSONArray();
    for (OcrLines.Line line : lines) {
      if (text.length() > 0) text.append(line.newBlock ? "\n\n" : "\n");
      text.append(line.text);
      org.json.JSONArray words = null;
      if (line.words != null) {
        words = new org.json.JSONArray();
        for (OcrLines.Word w : line.words)
          words.put(new org.json.JSONObject().put("text", w.text).put("box", box(w.box, width, height)).put("confidence", w.confidence));
      }
      found.put(
          new org.json.JSONObject()
              .put("text", line.text)
              .put("box", box(line.box, width, height))
              .put("confidence", line.confidence)
              .putOpt("words", words));
    }
    return new org.json.JSONObject()
        .put("text", text.toString())
        .put("language", language)
        .put("model", ScanTextLayer.ARABIC_MODEL)
        .put("pageWidth", width)
        .put("pageHeight", height)
        .put("lines", found);
  }

  private java.util.List<OcrLines.Line> lines(byte[] gray, int width, int height) {
    java.util.List<OcrLines.Line> lines = new java.util.ArrayList<>();
    engine.setImage(gray, width, height, 1, width);
    try {
      engine.getUTF8Text();
      com.googlecode.tesseract.android.ResultIterator iterator = engine.getResultIterator();
      if (iterator == null) return lines;
      try {
        int block = TessBaseAPI.PageIteratorLevel.RIL_PARA;
        int level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE;
        int word = TessBaseAPI.PageIteratorLevel.RIL_WORD;
        iterator.begin();
        boolean more = true;
        while (more) {
          // the line first: moving on by words ends at the next line's first one
          boolean newBlock = iterator.isAtBeginningOf(block);
          String text = iterator.getUTF8Text(level);
          int[] bounds = iterator.getBoundingBox(level);
          double confidence = iterator.confidence(level);
          java.util.List<OcrLines.Word> words = new java.util.ArrayList<>();
          do {
            String one = iterator.getUTF8Text(word);
            int[] at = iterator.getBoundingBox(word);
            if (one != null && !one.trim().isEmpty() && at != null && at.length == 4)
              words.add(new OcrLines.Word(ScanTextLayer.clean(one).trim(), at, iterator.confidence(word)));
            more = iterator.next(word);
          } while (more && !iterator.isAtBeginningOf(level));
          if (text == null || text.trim().isEmpty() || bounds == null || bounds.length != 4) continue;
          text = ScanTextLayer.clean(text).trim();
          OcrLines.Line line = new OcrLines.Line(text, bounds, confidence, OcrLines.matched(text, words));
          line.newBlock = newBlock;
          lines.add(line);
        }
      } finally {
        iterator.delete();
      }
      return lines;
    } finally {
      engine.clear();
    }
  }

  /** What [language] is called on screen: "Arabic and English" for the pair, else the language's name where Android knows it. */
  static String label(Context context, String language) {
    if (language.equals(ARABIC_AND_ENGLISH)) return context.getString(io.github.artcraftandroid.pdfcraft.R.string.scan_ocr_arabic_english);
    if (language.equals("ara")) return context.getString(io.github.artcraftandroid.pdfcraft.R.string.scan_ocr_arabic);
    if (language.equals("eng")) return context.getString(io.github.artcraftandroid.pdfcraft.R.string.scan_ocr_english);
    java.util.Locale here = context.getResources().getConfiguration().getLocales().get(0);
    String name = java.util.Locale.forLanguageTag(language.split("_", 2)[0]).getDisplayLanguage(here);
    // "French (fra)": two models can share a language, such as chi_sim and chi_tra
    return name.isEmpty() || name.equalsIgnoreCase(language) ? language : name + " (" + language + ")";
  }

  static String[] languages(Context context) {
    File dir = new File(context.getNoBackupFilesDir(), "ocr-eng-v1/tessdata");
    java.util.TreeSet<String> names = new java.util.TreeSet<>();
    java.util.Collections.addAll(names, BUNDLED);
    File[] list = dir.listFiles();
    if (list != null)
      for (File f : list) {
        String name = f.getName();
        if (name.matches("[A-Za-z0-9_]{2,40}\\.traineddata"))
          names.add(name.substring(0, name.length() - 12));
      }
    java.util.ArrayList<String> all = new java.util.ArrayList<>(names);
    all.add(0, ARABIC_AND_ENGLISH);
    return all.toArray(new String[0]);
  }

  static String install(Context context, android.net.Uri uri) throws IOException {
    String name = null;
    try (android.database.Cursor c =
        context
            .getContentResolver()
            .query(
                uri,
                new String[] {android.provider.OpenableColumns.DISPLAY_NAME},
                null,
                null,
                null)) {
      if (c != null && c.moveToFirst()) name = c.getString(0);
    }
    if (name == null || !name.matches("[A-Za-z0-9_]{2,40}\\.traineddata"))
      throw new ScanNotice(context.getString(R.string.scan_model_wrong_name));
    File dir = new File(prepareModels(context), "tessdata");
    String language = name.substring(0, name.length() - 12);
    File destination = new File(dir, name);
    if (destination.exists()) throw new ScanNotice(context.getString(R.string.scan_model_present));
    File temp = File.createTempFile("model-", ".part", dir);
    boolean installed = false;
    try {
      try (InputStream in = context.getContentResolver().openInputStream(uri);
          FileOutputStream output = new FileOutputStream(temp)) {
        if (in == null) throw new ScanNotice(context.getString(R.string.scan_model_unreadable));
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) output.write(buffer, 0, n);
      }
      if (temp.length() == 0 || !temp.renameTo(destination))
        throw new ScanNotice(context.getString(R.string.scan_model_not_stored));
      TessBaseAPI check = new TessBaseAPI();
      try {
        if (!check.init(dir.getParent(), language))
          throw new ScanNotice(context.getString(R.string.scan_model_not_usable));
      } finally {
        check.recycle();
      }
      installed = true;
      return language;
    } finally {
      temp.delete();
      if (!installed) destination.delete();
    }
  }

  /**
   * The bundled models on disk, where the engine can open them, beside any the person added. They
   * are copied again after an app update, which may bring better ones.
   */
  static synchronized File prepareModels(Context context) throws IOException {
    File home = new File(context.getNoBackupFilesDir(), "ocr-eng-v1");
    File data = new File(home, "tessdata");
    if (!data.isDirectory() && !data.mkdirs() && !data.isDirectory())
      throw new IOException("Cannot create the OCR model directory.");
    File stamp = new File(home, "bundled-" + updated(context));
    boolean current = stamp.exists();
    for (String language : BUNDLED) {
      File model = new File(data, language + ".traineddata");
      if (model.isFile() && model.length() > 0 && current) continue;
      File pending = File.createTempFile(language + "-", ".tmp", data);
      try {
        try (InputStream input = context.getAssets().open(language + ".traineddata");
            FileOutputStream output = new FileOutputStream(pending)) {
          byte[] buffer = new byte[65536];
          int count;
          while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
          output.getFD().sync();
        }
        if (pending.length() == 0 || !pending.renameTo(model))
          throw new IOException("Cannot install the offline OCR model " + language + ".");
      } finally {
        if (pending.exists()) pending.delete();
      }
    }
    if (!current) {
      File[] old = home.listFiles((dir, name) -> name.startsWith("bundled-"));
      if (old != null) for (File f : old) f.delete();
      stamp.createNewFile();
    }
    return home;
  }

  /** When this app was last installed or updated. */
  private static long updated(Context context) {
    try {
      return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
    } catch (android.content.pm.PackageManager.NameNotFoundException e) {
      return 0;
    }
  }
}
