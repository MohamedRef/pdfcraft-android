package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import com.googlecode.tesseract.android.TessBaseAPI;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class OfflineOcr {
  private OfflineOcr() {}

  static org.json.JSONObject recognize(Context context, Bitmap bitmap) throws Exception {
    String language = ScanPreferences.ocrLanguage(context);
    File modelHome = prepareEnglishModel(context.getApplicationContext());
    TessBaseAPI engine = new TessBaseAPI();
    try {
      if (!engine.init(modelHome.getAbsolutePath(), language))
        throw new IOException("Unable to open local OCR model " + language);
      engine.setImage(bitmap);
      String full = engine.getUTF8Text();
      org.json.JSONArray lines = new org.json.JSONArray();
      com.googlecode.tesseract.android.ResultIterator iterator = engine.getResultIterator();
      if (iterator != null)
        try {
          int level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE;
          iterator.begin();
          do {
            String text = iterator.getUTF8Text(level);
            int[] bounds = iterator.getBoundingBox(level);
            if (text == null || text.trim().isEmpty() || bounds == null || bounds.length != 4)
              continue;
            org.json.JSONArray box = new org.json.JSONArray();
            for (int i = 0; i < 4; i++)
              box.put(
                  Math.max(
                      0,
                      Math.min(
                          1,
                          bounds[i]
                              / (double) ((i % 2 == 0) ? bitmap.getWidth() : bitmap.getHeight()))));
            lines.put(
                new org.json.JSONObject()
                    .put("text", text.trim())
                    .put("box", box)
                    .put("confidence", (double) iterator.confidence(level)));
          } while (iterator.next(level));
        } finally {
          iterator.delete();
        }
      return new org.json.JSONObject()
          .put("text", full == null ? "" : full.trim())
          .put("language", language)
          .put("pageWidth", bitmap.getWidth())
          .put("pageHeight", bitmap.getHeight())
          .put("lines", lines);
    } finally {
      engine.recycle();
    }
  }

  static String[] languages(Context context) {
    File dir = new File(context.getNoBackupFilesDir(), "ocr-eng-v1/tessdata");
    java.util.TreeSet<String> names = new java.util.TreeSet<>();
    names.add("eng");
    File[] list = dir.listFiles();
    if (list != null)
      for (File f : list) {
        String name = f.getName();
        if (name.matches("[A-Za-z0-9_]{2,40}\\.traineddata"))
          names.add(name.substring(0, name.length() - 12));
      }
    return names.toArray(new String[0]);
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
    File dir = new File(prepareEnglishModel(context), "tessdata");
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

  private static synchronized File prepareEnglishModel(Context context) throws IOException {
    File home = new File(context.getNoBackupFilesDir(), "ocr-eng-v1");
    File data = new File(home, "tessdata");
    File model = new File(data, "eng.traineddata");
    if (model.isFile() && model.length() > 0) return home;
    if (!data.mkdirs() && !data.isDirectory()) {
      throw new IOException("Cannot create the OCR model directory.");
    }
    File pending = File.createTempFile("eng-", ".tmp", data);
    try {
      try (InputStream input = context.getAssets().open("eng.traineddata");
          FileOutputStream output = new FileOutputStream(pending)) {
        byte[] buffer = new byte[65536];
        int count;
        while ((count = input.read(buffer)) != -1) {
          output.write(buffer, 0, count);
        }
        output.getFD().sync();
      }
      if (pending.length() == 0 || !pending.renameTo(model)) {
        throw new IOException("Cannot install the offline English OCR model.");
      }
      return home;
    } finally {
      if (pending.exists()) pending.delete();
    }
  }
}
