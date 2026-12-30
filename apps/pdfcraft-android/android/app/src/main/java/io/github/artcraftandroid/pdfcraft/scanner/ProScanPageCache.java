package io.github.artcraftandroid.pdfcraft.scanner;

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
final class ProScanPageCache {
    private static final long DISK_LIMIT = 500L * 1024 * 1024;
    static final String VERSION = "trim3000-prewarp-q3-trellis-pointer-size-fingers-even-v16-lookopts";
    private ProScanPageCache() {}

    /** Every cut-out page, flattened or not, is made once and then only read (opening, Enhance, save, PDF). */
    static boolean useMaster(Store store, Store.Page page) {
        return !CaptureScenes.preserveSource(page.corners);
    }

    private static boolean flattened(Store.Page page) {
        return ProScanOptions.flattenGeometry(page.filter, page.curvedCrop, page.lookOptions);
    }

    static Bitmap before(Store store, Store.Page neutral, int limit) throws IOException {
        if (!useMaster(store, neutral)) return Images.renderBase(store, neutral, limit);
        return Images.orientPage(read(store, neutral, limit, false), neutral.turns);
    }

    static Bitmap preview(Store store, Store.Page neutral, int limit) throws IOException {
        if (useMaster(store, neutral))
            return Images.orientPage(read(store, neutral, limit, true), neutral.turns);
        Store.Page copy = new Store.Page();
        copy.file = neutral.file;
        copy.corners = neutral.corners;
        copy.curvedCrop = neutral.curvedCrop;
        copy.turns = neutral.turns;
        copy.lookOptions = neutral.lookOptions;
        copy.filter = 3;
        return Images.renderBase(store, copy, limit);
    }

    static Bitmap read(Store store, Store.Page page, int limit, boolean enhanced) throws IOException {
        return fromMaster(store, page, enhanced, file ->
            Images.decode(ImageDecoder.createSource(file), limit > 0 ? limit : Integer.MAX_VALUE));
    }

    static Bitmap readAdjustment(Store store, Store.Page page, AdjustmentPreview preview) throws IOException {
        Bitmap result = fromMaster(store, page, true, file -> preview.decode(file, false));
        if (result == null && preview.multiPage)
            result = fromMaster(store, page, false, file -> preview.decode(file, true));
        if (result == null) throw new IOException("Unable to decode adjustment preview");
        return result;
    }

    static byte[] trimmedMaster(Store store, Store.Page page) throws IOException {
        return fromMaster(store, page, false, file -> Files.readAllBytes(file.toPath()));
    }

    static byte[] unmodifiedMaster(Store store, Store.Page page) throws IOException {
        if (page.filter != 3 || page.turns % 4 != 0 || page.brightness != 0 || page.contrast != 0 ||
            page.sharpness != Store.NEUTRAL_DETAIL || !(page.ink == null || page.ink.isEmpty() || page.ink.equals("[]")) ||
            !useMaster(store, page)) return null;
        // The cached master already includes this page's active geometry and cleanup choices.
        return fromMaster(store, page, true, file -> {
            byte[] jpeg = Files.readAllBytes(file.toPath());
            int end = jpeg.length;
            if (end < 4 || (jpeg[0] & 255) != 255 || (jpeg[1] & 255) != 216 ||
                (jpeg[end-2] & 255) != 255 || (jpeg[end-1] & 255) != 217)
                throw new IOException("Incomplete cached JPEG");
            return jpeg;
        });
    }

    private interface Reader<T> { T read(File file) throws IOException; }

    /** This page's cached masters: {trim, pro}. The name changes with anything that changes them. */
    private static File[] masters(Store store, Store.Page page) throws IOException {
        File keyDir = new File(store.context.getCacheDir(), "pro-scan");
        File source = new File(store.photos, page.file);
        if (!source.isFile()) throw new IOException("Missing source page");
        // Store gives each source JPEG its own immutable name. A crop edit selects a different master.
        String key = digest(VERSION + "|" + source.getName() + "|" + source.length() + "|" +
                            source.lastModified() + "|" + page.corners + "|" + ProScanOptions.forFilter(3, page.lookOptions) + ScanFilters.portableRecipe(store.context, 3)
                            + ProScanFinishOption.recipe(store.context) + (flattened(page) ? "|flat-trim-v2" + CurvedPage.recipe() : "|top-v1"));
        return new File[] {new File(keyDir, key + "-trim.jpg"), new File(keyDir, key + "-pro.jpg")};
    }

    /** Whether this page's finished Pro Scan master is already on disk, so showing it is a decode. */
    static boolean ready(Store store, Store.Page page) {
        try {
            return page.filter == 3 && useMaster(store, page) && masters(store, page)[1].isFile();
        } catch (IOException | RuntimeException missing) {
            return false;
        }
    }

    /**
     * A master already on disk is read without waiting for the lock (#849): masters are written
     * to a temporary file and moved into place, so one that exists is whole. While a batch is being
     * made, opening a finished page no longer waits behind the next page's 2 to 3 s master.
     */
    private static <T> T fromMaster(Store store, Store.Page page, boolean enhanced,
                                    Reader<T> reader) throws IOException {
        File[] files = masters(store, page);
        File ready = enhanced ? files[1] : files[0];
        if (ready.isFile()) {
            try {
                T out = reader.read(ready);
                ready.setLastModified(System.currentTimeMillis());
                return out;
            } catch (IOException pruned) {
                // made again below, under the lock
            }
        }
        return fromMasterLocked(store, page, enhanced, reader);
    }

    private static synchronized <T> T fromMasterLocked(Store store, Store.Page page, boolean enhanced,
                                                       Reader<T> reader) throws IOException {
        File keyDir = new File(store.context.getCacheDir(), "pro-scan");
        Files.createDirectories(keyDir.toPath());
        File source = new File(store.photos, page.file);
        File[] files = masters(store, page);
        File trim = files[0], pro = files[1];
        File wanted = enhanced ? pro : trim;
        IOException invalid = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (!wanted.isFile()) {
                    if (!trim.isFile() && flattened(page)) writeFlatTrim(store, page, trim);
                    float[] corners = Images.corners(page.corners == null ? Store.FULL : page.corners);
                    if (prepare(corners, PageJpeg.describe(source), trim, pro, enhanced, page.lookOptions, ProScanFinishOption.sharpTrim(store.context), ProScanFinishOption.masterQuality(store.context)))
                        ProMasterFacts.record(store.context, source, corners, trim, pro);
                    prune(keyDir, trim, pro);
                }
                T out = reader.read(wanted);
                wanted.setLastModified(System.currentTimeMillis());
                return out;
            } catch (IOException corrupt) {
                invalid = corrupt;
                Files.deleteIfExists(wanted.toPath());
            }
        }
        throw invalid;
    }

    static synchronized File render(android.content.Context context, File source, float[] corners, int preset, int strength, int brightness, int contrast, int detail) throws IOException {
        File directory = new File(context.getCacheDir(), "scan-page-masters");
        Files.createDirectories(directory.toPath());
        String key = digest(VERSION + "|" + source.getCanonicalPath() + "|" + source.length() + "|" + source.lastModified() + "|top-v1|" + Arrays.toString(corners));
        String treatment = ScanFilters.portableRecipe(context, preset) + ProScanFinishOption.recipe(context);
        if (!treatment.isEmpty()) key = digest(key + treatment);
        File trim = new File(directory, key + "-trim.jpg");
        File result = new File(directory, key + "-" + preset + "-" + strength + "-" + brightness + "-" + contrast + "-" + detail + ".jpg");
        if (!result.isFile()) {
            if (preset == 3 && strength == 100) {
                File master = new File(directory, key + "-3-100-0-0-100.jpg");
                if (prepare(corners, PageJpeg.describe(context, source), trim, master, true, ProScanOptions.DEFAULT, ProScanFinishOption.sharpTrim(context), ProScanFinishOption.masterQuality(context)))
                    ProMasterFacts.record(context, source, corners, trim, master);
                if (!master.equals(result)) {
                    Bitmap decoded = decodeMaster(master);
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
            page = ClassicRectifier.render(photo, corners, 0);
        } finally { photo.recycle(); }
        if (!page.isMutable() || page.getConfig() != Bitmap.Config.ARGB_8888) {
            Bitmap mutable = page.copy(Bitmap.Config.ARGB_8888, true);
            page.recycle();
            page = mutable;
        }
        Bitmap original = strength < 100 ? page.copy(Bitmap.Config.ARGB_8888, false) : null;
        try {
            Bitmap filtered = ScanFilters.apply(page, preset, brightness, contrast, detail, null, ProScanOptions.DEFAULT);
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

    private static Bitmap decodeMaster(File file) throws IOException {
        android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
        options.inMutable = true;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap image = android.graphics.BitmapFactory.decodeFile(file.getPath(), options);
        if (image == null) throw new IOException("Cannot decode rectified page");
        return image;
    }

    /** A flattened page's trim: cut out along its text lines at full size, the base its looks start from. */
    private static void writeFlatTrim(Store store, Store.Page page, File trim) throws IOException {
        File temp = File.createTempFile("encode-", ".jpg", trim.getParentFile());
        try {
            Bitmap flat = Images.renderFlatTrim(store, page);
            try { Files.write(temp.toPath(), ScanRust.encodePageJpeg(flat, 95, false)); }
            finally { flat.recycle(); }
            Files.move(temp.toPath(), trim.toPath(), StandardCopyOption.ATOMIC_MOVE,
                       StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp.toPath()); }
    }

    /** Makes the trimmed page and, when `enhanced`, its look; true when a new look was saved. */
    private static boolean prepare(float[] corners, PageJpeg header,
                                File trim, File pro, boolean enhanced, int lookOptions, boolean sharpTrim, int largeQuality) throws IOException {
        long started = android.os.SystemClock.uptimeMillis(), trimMs = 0;
        if (!trim.isFile()) {
            File temp = File.createTempFile("encode-", ".jpg", trim.getParentFile());
            try {
                Bitmap image = header.read(Integer.MAX_VALUE);
                try {
                    int[] geometry = trimGeometry(corners, image.getWidth(), image.getHeight());
                    Files.write(temp.toPath(), ScanRust.encodeTrimJpeg(image, geometry, sharpTrim));
                } finally { image.recycle(); }
                Files.move(temp.toPath(), trim.toPath(), StandardCopyOption.ATOMIC_MOVE,
                           StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(temp.toPath()); }
            trimMs = android.os.SystemClock.uptimeMillis() - started;
        }
        if (!enhanced || pro.isFile()) return false;
        long decodeStart = android.os.SystemClock.uptimeMillis();
        Bitmap decoded;
        try { decoded = decodeMaster(trim); }
        catch (IllegalStateException | IOException corrupt) {
            Files.deleteIfExists(trim.toPath());
            throw new IOException("Cannot decode rectified page", corrupt);
        }
        Bitmap output = decoded;
        try {
            long lookStart = android.os.SystemClock.uptimeMillis();
            // Every route runs PdfCraft's own Pro Scan network, finished inside ScanFilters (#1041).
            output = ScanFilters.apply(decoded, 3, 0, 0, Store.NEUTRAL_DETAIL, null, lookOptions);
            long pixels = (long) output.getWidth() * output.getHeight();
            long saveStart = android.os.SystemClock.uptimeMillis();
            // the master is the PDF's page image too: quality 75 with masterQuality on (text sharpness)
            int quality = pixels <= 2_000_000L ? Math.max(70, largeQuality) : largeQuality;
            save(pro, output, quality);
            long end = android.os.SystemClock.uptimeMillis();
            // #828: where a page's 2-3 s go on the phone, measured before anything is made faster.
            ScanTileFacts.masterStages(trimMs, lookStart - decodeStart, saveStart - lookStart, end - saveStart,
                end - started, output.getWidth(), output.getHeight(), sharpTrim, quality);
            return true;
        } finally {
            if (output != decoded) output.recycle();
            decoded.recycle();
        }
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
    /**
     * The corners from the page's top left, clockwise, with the same top edge as every other look
     * (ClassicRectifier): a narrow page lying tilted came out turned a quarter.
     */
    static int[] trimOrder(int[] xy) {
        int[] angled = BorderGeometry.orderForDewarp(xy), top;
        try { top = ClassicRectifier.canonical(xy); }
        catch (IllegalArgumentException notConvex) { return angled; }
        // canonical runs the other way: top right, top left, bottom left, bottom right
        return new int[] {top[2], top[3], top[0], top[1], top[6], top[7], top[4], top[5]};
    }

    // The corners in [trimOrder], in source pixels, then the page's size.
    private static int[] trimGeometry(float[] normalized, int width, int height) {
        if (normalized == null || normalized.length != 8) throw new IllegalArgumentException("Four page corners are required");
        int[] xy = new int[8];
        int[] dims = {width, height};
        for (int i = 0; i < xy.length; ++i) {
            int bound = dims[i & 1];
            // A crop coordinate is on a page boundary, including its right and bottom edges.
            xy[i] = Math.max(0, Math.min(bound, Math.round(normalized[i] * bound)));
        }
        int[] geometry = Arrays.copyOf(trimOrder(xy), 10);
        int[] size = BorderGeometry.trimSize(geometry);
        if (size == null) throw new IllegalArgumentException("Invalid page trim");
        geometry[8] = size[0]; geometry[9] = size[1];
        return geometry;
    }
}
