package org.folioscan.mobile;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;

/** Full-resolution, encoded output of an ordinary local page and its saved edit recipe. */
final class RegularPageMaster {
    private static final String VERSION = "7.29-regular-save-v6-page-options";
    private static final long LIMIT = 500L * 1024 * 1024;

    private RegularPageMaster() {}

    static synchronized Bitmap readAdjustmentTrim(Store store, Store.Page page, AdjustmentPreview preview)
            throws IOException {
        File trim = master(store, page, true);
        Bitmap bitmap = preview.decode(trim, false);
        if (bitmap == null) bitmap = preview.decode(trim, true);
        if (bitmap == null) throw new IOException("Unable to decode trimmed adjustment image");
        return bitmap;
    }

    static synchronized Bitmap read(Store store, Store.Page page, int limit) throws IOException {
        File file = master(store, page, false);
        return Images.decode(ImageDecoder.createSource(file), limit > 0 ? limit : Integer.MAX_VALUE);
    }

    static synchronized void write(Store store, Store.Page page, OutputStream output) throws IOException {
        Files.copy(master(store, page, false).toPath(), output);
    }

    private static File master(Store store, Store.Page page, boolean trimOnly) throws IOException {
        Store.Page saved = snapshot(page);
        File source = new File(store.photos, saved.file);
        if (!source.isFile()) throw new IOException("Missing original page");
        File directory = new File(store.context.getCacheDir(), "regular-pages");
        Files.createDirectories(directory.toPath());
        // Store uses unique immutable source filenames; retaking a page creates a new source.
        boolean book = CaptureScenes.BOOK_LEAF.equals(saved.corners);
        boolean batch = saved.batchRender && !book;
        String packRecipe = ScanModelAssets.renderRecipe(store.context);
        String recipe = VERSION + "|" + saved.file + "|" + source.length() + "|" + source.lastModified()
                + "|" + saved.corners + "|" + saved.curvedCrop + "|" + saved.turns
                + "|" + MagicProOptions.forFilter(saved.filter, saved.magicOptions)
                + packRecipe;
        if (MagicProOptions.has(saved.magicOptions, MagicProOptions.FLATTEN) && !LearnedCorners.available(store.context))
            recipe += CurvedPage.recipe(store.context);
        recipe += trimOnly ? "|trim" : "|result|" + batch + "|" + saved.filter + "|" + saved.brightness
                + "|" + saved.contrast + "|" + saved.sharpness + "|" + saved.ink;
        if (!trimOnly) recipe += ScanFilters.portableRecipe(store.context, saved.filter);
        File jpeg = new File(directory, digest(recipe) + ".jpg");
        if (!valid(jpeg)) {
            File temp = File.createTempFile("render-", ".tmp", directory);
            try {
                Bitmap image = trimOnly ? Images.renderRegularTrim(store, saved)
                                        : Images.renderRegularSave(store, saved, batch);
                try {
                    long area = (long) image.getWidth() * image.getHeight();
                    int quality = book ? 80 : (!trimOnly && area <= 2_000_000L ? 70 : 60);
                    byte[] encoded = (batch || (trimOnly && !book)) ? PageQuantization.encodeStandard(image, quality)
                                                        : PageQuantization.encode(image, quality);
                    if (book) {
                        try (OutputStream output = Files.newOutputStream(temp.toPath())) {
                            JpegProfile.write(BookLeafProfile.read(source), encoded, output);
                        }
                    } else {
                        Files.write(temp.toPath(), encoded);
                    }
                } finally { image.recycle(); }
                if (!packRecipe.equals(ScanModelAssets.renderRecipe(store.context)))
                    throw new IOException("Imported scanner pack changed during rendering");
                if (!valid(temp)) throw new IOException("Failed to write the complete scan");
                Files.move(temp.toPath(), jpeg.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp.toPath()); }
            prune(directory, jpeg);
        }
        jpeg.setLastModified(System.currentTimeMillis());
        return jpeg;
    }

    private static Store.Page snapshot(Store.Page source) {
        Store.Page p = new Store.Page();
        p.file = source.file;
        p.corners = source.corners;
        p.curvedCrop = source.curvedCrop;
        p.batchRender = source.batchRender;
        p.turns = source.turns;
        p.filter = source.filter;
        p.magicOptions = source.magicOptions;
        p.brightness = source.brightness;
        p.contrast = source.contrast;
        p.sharpness = source.sharpness;
        p.ink = source.ink;
        return p;
    }

    private static boolean valid(File file) throws IOException {
        if (!file.isFile() || file.length() < 4) return false;
        try (RandomAccessFile bytes = new RandomAccessFile(file, "r")) {
            if (bytes.readUnsignedShort() != 0xffd8) return false;
            bytes.seek(bytes.length() - 2);
            if (bytes.readUnsignedShort() != 0xffd9) return false;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        return bounds.outWidth > 0 && bounds.outHeight > 0;
    }

    private static void prune(File directory, File keep) {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".jpg"));
        if (files == null) return;
        long bytes = 0;
        for (File f : files) bytes += f.length();
        if (bytes <= LIMIT) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (f.equals(keep)) continue;
            long size = f.length();
            if (f.delete()) bytes -= size;
            if (bytes <= LIMIT) break;
        }
    }

    private static String digest(String text) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : bytes) hex.append(Character.forDigit((b & 255) >>> 4, 16))
                                     .append(Character.forDigit(b & 15, 16));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
