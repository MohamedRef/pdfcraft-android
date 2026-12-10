package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.util.*;

final class ImageExport {
  static ArrayList<Uri> make(Context context, Store store, List<Store.Page> pages, boolean strip)
      throws IOException {
    ArrayList<Uri> uris = new ArrayList<>();
    boolean complete = false;
    try {
      if (pages.isEmpty()) throw new IOException(context.getString(R.string.scan_caption_the_document_has_no_pages));
      if (strip) {
        String name = "scan-" + UUID.randomUUID() + ".jpg";
        File output = TransferProvider.file(context, name);
        try {
          LongScanImage.write(store, pages, output);
          uris.add(TransferProvider.uri(name));
        } finally {
          if (uris.isEmpty()) output.delete();
        }
      } else
        for (Store.Page p : pages) {
          String name = "scan-" + UUID.randomUUID() + ".jpg";
          File output = TransferProvider.file(context, name);
          boolean written = false;
          try {
            try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(output))) {
              Images.writeSavedJpeg(store, p, stream);
            }
            written = true;
          } finally {
            if (!written) output.delete();
          }
          uris.add(TransferProvider.uri(name));
        }
      complete = true;
      return uris;
    } finally {
      if (!complete)
        for (Uri u : uris) TransferProvider.file(context, u.getLastPathSegment()).delete();
    }
  }

}
