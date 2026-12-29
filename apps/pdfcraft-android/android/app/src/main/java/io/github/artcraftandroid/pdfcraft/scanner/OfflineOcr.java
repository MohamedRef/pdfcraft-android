package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import com.googlecode.tesseract.android.TessBaseAPI;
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
    engine.setImage(bitmap);
    return readImage(bitmap.getWidth(), bitmap.getHeight());
  }

  /** Reads a grey picture: one byte a pixel, row by row. */
  org.json.JSONObject read(byte[] gray, int width, int height) throws Exception {
    engine.setImage(gray, width, height, 1, width);
    return readImage(width, height);
  }

  private org.json.JSONObject readImage(int width, int height) throws Exception {
    try {
      String full = engine.getUTF8Text();
      org.json.JSONArray lines = new org.json.JSONArray();
      com.googlecode.tesseract.android.ResultIterator iterator = engine.getResultIterator();
      if (iterator != null)
        try {
          int level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE;
          int word = TessBaseAPI.PageIteratorLevel.RIL_WORD;
          iterator.begin();
          boolean more = true;
          while (more) {
            // the line first: moving on by words ends at the next line's first one
            String text = iterator.getUTF8Text(level);
            int[] bounds = iterator.getBoundingBox(level);
            double confidence = iterator.confidence(level);
            java.util.List<String> words = new java.util.ArrayList<>();
            java.util.List<org.json.JSONArray> boxes = new java.util.ArrayList<>();
            java.util.List<Double> sure = new java.util.ArrayList<>();
            do {
              String one = iterator.getUTF8Text(word);
              int[] at = iterator.getBoundingBox(word);
              if (one != null && !one.trim().isEmpty() && at != null && at.length == 4) {
                words.add(ScanTextLayer.clean(one).trim());
                boxes.add(box(at, width, height));
                sure.add((double) iterator.confidence(word));
              }
              more = iterator.next(word);
            } while (more && !iterator.isAtBeginningOf(level));
            if (text == null || text.trim().isEmpty() || bounds == null || bounds.length != 4)
              continue;
            text = ScanTextLayer.clean(text).trim();
            org.json.JSONArray known = ScanTextLayer.words(text, words, boxes);
            if (known != null)
              for (int i = 0; i < known.length(); i++) known.getJSONObject(i).put("confidence", sure.get(i));
            lines.put(
                new org.json.JSONObject()
                    .put("text", text)
                    .put("box", box(bounds, width, height))
                    .put("confidence", confidence)
                    .putOpt("words", known));
          }
        } finally {
          iterator.delete();
        }
      return new org.json.JSONObject()
          .put("text", full == null ? "" : ScanTextLayer.clean(full).trim())
          .put("language", language)
          .put("model", ScanTextLayer.ARABIC_MODEL)
          .put("pageWidth", width)
          .put("pageHeight", height)
          .put("lines", lines);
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
      throw new IOException("Choose a language-code.traineddata model.");
    File dir = new File(prepareModels(context), "tessdata");
    String language = name.substring(0, name.length() - 12);
    File destination = new File(dir, name);
    if (destination.exists()) throw new IOException("This language model is already available.");
    File temp = File.createTempFile("model-", ".part", dir);
    boolean installed = false;
    try {
      try (InputStream in = context.getContentResolver().openInputStream(uri);
          FileOutputStream output = new FileOutputStream(temp)) {
        if (in == null) throw new IOException("Cannot read this model.");
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) output.write(buffer, 0, n);
      }
      if (temp.length() == 0 || !temp.renameTo(destination))
        throw new IOException("Cannot store the model.");
      TessBaseAPI check = new TessBaseAPI();
      try {
        if (!check.init(dir.getParent(), language))
          throw new IOException("The selected file is not a compatible language model.");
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
