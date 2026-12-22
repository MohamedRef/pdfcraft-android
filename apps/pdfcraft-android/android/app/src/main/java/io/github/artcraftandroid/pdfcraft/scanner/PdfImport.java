package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class PdfImport {
    private PdfImport() {}

    /** Told before each page is drawn, so the import screen can count pages and Cancel can stop between them (#1206). */
    interface Pages {
        void page(int index, int total) throws InterruptedIOException;
    }

    static List<String> read(Context context, Store store, Uri uri) throws IOException {
        return read(context, store, uri, null);
    }

    static List<String> read(Context context, Store store, Uri uri, Pages pages) throws IOException {
        // Document providers can return pipes. PdfRenderer requires a seekable descriptor.
        File local = File.createTempFile("incoming-", ".pdf", context.getCacheDir());
        List<String> names = new ArrayList<>();
        boolean complete = false;
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new BufferedOutputStream(new FileOutputStream(local))) {
                if (in == null) throw new IOException(context.getString(R.string.scan_caption_cannot_open_the_chosen_pdf));
                byte[] buf = new byte[65536];
                int count;
                while ((count = in.read(buf)) != -1) out.write(buf, 0, count);
            }
            // PdfRenderer owns its descriptor after successful construction.
            ParcelFileDescriptor fd = ParcelFileDescriptor.open(local, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer renderer;
            try {
                renderer = new PdfRenderer(fd);
            } catch (SecurityException locked) {
                // a PDF locked with a password (#1206): say so, not the renderer's own words
                fd.close();
                throw new IOException(context.getString(R.string.scan_pdf_locked), locked);
            } catch (IOException | RuntimeException e) {
                fd.close();
                throw e;
            }
            try (PdfRenderer pdf = renderer) {
                if (pdf.getPageCount() == 0) throw new IOException(context.getString(R.string.scan_caption_this_pdf_has_no_pages));
                for (int i = 0; i < pdf.getPageCount(); i++) {
                    if (pages != null) pages.page(i, pdf.getPageCount());
                    try (PdfRenderer.Page page = pdf.openPage(i)) {
                        double scale = Math.min(2.5, 2600d / Math.max(1, Math.max(page.getWidth(), page.getHeight())));
                        int width = Math.max(1, (int) Math.round(page.getWidth() * scale));
                        int height = Math.max(1, (int) Math.round(page.getHeight() * scale));
                        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                        String name = UUID.randomUUID() + ".jpg";
                        names.add(name);
                        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(new File(store.photos, name)))) {
                            image.eraseColor(Color.WHITE);
                            page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                            if (!image.compress(Bitmap.CompressFormat.JPEG, 94, out)) {
                                throw new IOException("Could not save PDF page " + (i + 1));
                            }
                        } finally {
                            image.recycle();
                        }
                    }
                }
            }
            complete = true;
            return names;
        } finally {
            local.delete();
            if (!complete) for (String name : names) new File(store.photos, name).delete();
        }
    }
}
