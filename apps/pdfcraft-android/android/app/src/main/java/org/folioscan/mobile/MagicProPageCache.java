package org.folioscan.mobile;

import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;

/** Store the rectified source and enhanced master once; all view sizes derive from those masters. */
final class MagicProPageCache {
    private static final long DISK_LIMIT = 500L * 1024 * 1024;
    private static final String VERSION = "7.29-trim3000-prewarp-q3-trellis-pointer-size-v6";
    private MagicProPageCache() {}

    static synchronized File render(android.content.Context context, File source, float[] corners, int preset, int strength, int brightness, int contrast, int detail) throws IOException {
        File directory = new File(context.getCacheDir(), "scan-page-masters");
        Files.createDirectories(directory.toPath());
        String key = digest(VERSION + "|" + source.getCanonicalPath() + "|" + source.length() + "|" + source.lastModified() + "|" + Arrays.toString(corners));
        File trim = new File(directory, key + "-trim.jpg");
        File result = new File(directory, key + "-" + preset + "-" + strength + "-" + brightness + "-" + contrast + "-" + detail + ".jpg");
        if (!result.isFile()) {
            if (preset == 3 && strength == 100 && LearnedCorners.available(context)) {
                File master = new File(directory, key + "-3-100-0-0-100.jpg");
                prepare(context, corners, source, trim, master);
                if (!master.equals(result)) {
                    Bitmap decoded = readFull(master.getPath());
                    try {
                        PageAdjustments.apply(decoded, (brightness + 100)/2-50, (contrast + 100)/2-50, detail, false);
                        save(result, decoded, (long)decoded.getWidth()*decoded.getHeight() <= 2_000_000L ? 70 : 60);
                    } finally { decoded.recycle(); }
                }
            } else {
                renderPreset(context, corners, source, result, preset, strength, brightness, contrast, detail);
            }
            prune(directory,trim,result);
        }
        result.setLastModified(System.currentTimeMillis());
        return result;
    }

    private static void renderPreset(android.content.Context context, float[] corners, File source, File result, int preset, int strength, int brightness, int contrast, int detail) throws IOException {
        Bitmap photo = PageJpeg.describe(context, source).read(Integer.MAX_VALUE);
        Bitmap page;
        try {
            page = LearnedCorners.available(context) ? ScannerBounds.correctFullFrame(context, photo, corners) : null;
            if (page == null) page = ClassicRectifier.render(photo, corners, 0);
        } finally { photo.recycle(); }
        if (!page.isMutable() || page.getConfig() != Bitmap.Config.ARGB_8888) {
            Bitmap mutable = page.copy(Bitmap.Config.ARGB_8888, true);
            page.recycle();
            page = mutable;
        }
        Bitmap original = strength < 100 ? page.copy(Bitmap.Config.ARGB_8888, false) : null;
        try {
            Bitmap filtered = ScanFilters.apply(page, preset, brightness, contrast, detail);
            if (filtered != page) { page.recycle(); page = filtered; }
            if (original != null) {
                if (original.getWidth() != page.getWidth() || original.getHeight() != page.getHeight()) {
                    Bitmap scaled = Bitmap.createScaledBitmap(original,page.getWidth(),page.getHeight(),true);
                    original.recycle(); original=scaled;
                }
                android.graphics.Paint paint=new android.graphics.Paint();
                paint.setAlpha(Math.round(255 * (100-strength) / 100f));
                new android.graphics.Canvas(page).drawBitmap(original,0f,0f,paint);
            }
            save(result, page, (long)page.getWidth()*page.getHeight() <= 2_000_000L ? 70 : 60);
        } finally { page.recycle(); if (original != null) original.recycle(); }
    }

    private static void prepare(android.content.Context context, float[] corners, File source, File trim, File pro) throws IOException {
        if (!trim.isFile()) {
            File temp = File.createTempFile("encode-", ".jpg", trim.getParentFile());
            try {
                File input = PageJpeg.describe(context, source).workingFile();
                trimFile(input.getPath(), temp.getPath(), corners);
                Files.move(temp.toPath(), trim.toPath(), StandardCopyOption.ATOMIC_MOVE,
                           StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp.toPath()); }
        }
        if (pro.isFile()) return;
        Bitmap decoded;
        try { decoded = readFull(trim.getPath()); }
        catch (IllegalStateException corrupt) {
            Files.deleteIfExists(trim.toPath());
            throw new IOException("Cannot decode rectified page", corrupt);
        }
        Bitmap output;
        try { output = ProPipeline.magicPro(context.getAssets(), decoded); }
        finally { decoded.recycle(); }
        try {
            long pixels = (long) output.getWidth() * output.getHeight();
            save(pro, output, pixels <= 2_000_000L ? 70 : 60);
        } finally { output.recycle(); }
    }

    private static void save(File target, Bitmap page, int quality) throws IOException {
        File temporary = File.createTempFile("encode-", ".jpg", target.getParentFile());
        try {
            Files.write(temporary.toPath(), PageQuantization.encode(page, quality));
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                       StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temporary.toPath()); }
    }

    private static void prune(File directory, File trim, File pro) {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".jpg") && !name.startsWith("encode-"));
        if (files == null) return;
        long total = 0;
        for (File file : files) total += file.length();
        if (total <= DISK_LIMIT) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File file : files) {
            if (file.equals(trim) || file.equals(pro)) continue;
            long size = file.length();
            if (file.delete()) total -= size;
            if (total <= DISK_LIMIT) break;
        }
    }

    private static String digest(String key) {
        try {
            byte[] raw = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder str = new StringBuilder(64);
            for (byte v : raw) { str.append(Character.forDigit((v & 255) >>> 4, 16)); str.append(Character.forDigit(v & 15, 16)); }
            return str.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static Bitmap allocate(int w, int h) { return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); }
    // DewarpImagePos sorts by angle around the centroid, then starts at the upper of the two leftmost points.
    private static int[] trimGeometry(float[] normalized, int width, int height) {
        int[] xy = new int[8];
        int[] dims = {width, height};
        for (int i = 0; i < xy.length; ++i) {
            int bound = dims[i & 1];
            // A crop coordinate is on a page boundary, including its right and bottom edges.
            xy[i] = Math.max(0, Math.min(bound, Math.round(normalized[i] * bound)));
        }
        int[] geometry = Arrays.copyOf(BorderGeometry.orderForDewarp(xy), 10);
        int[] size = CurvedOutline.targetSize(geometry);
        if (size == null) throw new IllegalArgumentException("Invalid page trim");
        geometry[8] = size[0]; geometry[9] = size[1];
        return geometry;
    }
    private static native void trimFile(String source, String dest, float[] normalized);
    static native Bitmap readFull(String path);
}
