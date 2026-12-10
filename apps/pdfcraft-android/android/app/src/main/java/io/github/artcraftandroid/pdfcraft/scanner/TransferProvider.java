package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

public final class TransferProvider extends ContentProvider {
  static final String AUTH = io.github.artcraftandroid.pdfcraft.BuildConfig.APPLICATION_ID + ".scan.transfer";

  static Uri uri(String name) {
    return new Uri.Builder().scheme("content").authority(AUTH).appendPath(name).build();
  }

  static File file(Context context, String name) {
    if (!name.matches("(capture-[a-f0-9-]{36}\\.jpg|scan-[a-f0-9-]{36}(?:\\.(?:pdf|jpg)|-page-[0-9]{4,}\\.pdf))"))
      throw new IllegalArgumentException("Unknown transfer file");
    return new File(context.getCacheDir(), name);
  }

  public boolean onCreate() {
    return true;
  }

  private String name(Uri uri) {
    if (uri.getPathSegments().size() != 1) throw new IllegalArgumentException("Invalid path");
    String n = uri.getLastPathSegment();
    file(getContext(), n);
    return n;
  }

  public String getType(Uri uri) {
    return name(uri).endsWith(".pdf") ? "application/pdf" : "image/jpeg";
  }

  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    String n = name(uri);
    if (!mode.equals("r")
        && (!n.startsWith("capture-")
            || !(mode.equals("w") || mode.equals("wt") || mode.equals("rw") || mode.equals("rwt"))))
      throw new FileNotFoundException("Unsupported mode");
    return ParcelFileDescriptor.open(file(getContext(), n), ParcelFileDescriptor.parseMode(mode));
  }

  public Cursor query(Uri uri, String[] cols, String sel, String[] args, String sort) {
    File file = file(getContext(), name(uri));
    if (cols == null) cols = new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
    MatrixCursor cursor = new MatrixCursor(cols);
    Object[] values = new Object[cols.length];
    for (int i = 0; i < cols.length; i++) {
      if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
        String filename = file.getName();
        int pageName = filename.lastIndexOf("-page-");
        values[i] = pageName >= 0 ? filename.substring(pageName + 1) : filename;
      }
      if (OpenableColumns.SIZE.equals(cols[i])) values[i] = file.length();
    }
    cursor.addRow(values);
    return cursor;
  }

  public Uri insert(Uri u, ContentValues values) {
    throw new UnsupportedOperationException();
  }

  public int delete(Uri u, String w, String[] a) {
    throw new UnsupportedOperationException();
  }

  public int update(Uri u, ContentValues v, String w, String[] a) {
    throw new UnsupportedOperationException();
  }
}
