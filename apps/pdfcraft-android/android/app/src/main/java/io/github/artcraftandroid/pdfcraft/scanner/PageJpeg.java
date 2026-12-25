package io.github.artcraftandroid.pdfcraft.scanner;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/** An immutable source JPEG, its gallery working recipe, and dimensions in edit coordinates. */
final class PageJpeg {
  static final String HIGH_RESOLUTION = "gallery_high_resolution";
  private static final int STANDARD = 8_000_000, MAX_EDGE = 8000;
  private static volatile File cacheRoot;
  private static final Object[] locks = new Object[16];
  static {
    for (int i = 0; i < locks.length; i++) locks[i] = new Object();
  }

  final int width, height, orientation;
  final int displayWidth, displayHeight;
  private final File source;
  private final int budget, sample, targetW, targetH;
  private final boolean oversizedEdge, requiresWork;

  static void configure(Context context) {
    cacheRoot = new File(context.getApplicationContext().getCacheDir(), "gallery-jpeg-v3");
  }

  /** Persist the import's two budgets in its unique filename so cache eviction is reversible. */
  static String importName(Context context, Uri uri) {
    String id = UUID.randomUUID() + ".jpg";
    if (TransferProvider.AUTH.equals(uri.getAuthority())) {
      String name = uri.getLastPathSegment();
      return (name != null && name.startsWith("capture-") ? "camera-" : "derived-") + id;
    }
    if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
      File folder = new File(uri.getPath()).getParentFile();
      if (new File(context.getCacheDir(), "capture").equals(folder)) return "camera-" + id;
    }
    int memoryLimit = highBudget(context);
    boolean high = context.getSharedPreferences("scan_defaults", Context.MODE_PRIVATE)
        .getBoolean(HIGH_RESOLUTION, false);
    return "gallery-" + (high ? memoryLimit : STANDARD) + "-" + memoryLimit + "-" + id;
  }

  static int highBudget(Context context) {
    ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
    if (manager == null) return STANDARD;
    ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
    manager.getMemoryInfo(memory);
    long mib = memory.totalMem / (1024L * 1024);
    if (mib < 256) return 8_000_000;
    if (mib < 512) return 12_000_000;
    if (mib < 1024) return memory.availMem > 192_000_000L ? 16_000_000 : 12_000_000;
    return mib < 3072 ? 22_000_000 : 32_000_000;
  }

  private static boolean supportedBudget(int n) {
    return n == STANDARD || n == 12_000_000 || n == 16_000_000 || n == 22_000_000 || n == 32_000_000;
  }

  private PageJpeg(File file, int w, int h, int tag, boolean jpeg, int hostBudget) {
    source = file;
    width = w;
    height = h;
    orientation = tag;
    int importedBudget = 0, beforeBudget = 0;
    String[] name = file.getName().split("-", 4);
    if (jpeg && hostBudget > 0) {
      importedBudget = STANDARD;
      beforeBudget = hostBudget;
    } else if (jpeg && name.length == 4 && name[0].equals("gallery")) {
      try {
        int cap = Integer.parseInt(name[1]), first = Integer.parseInt(name[2]);
        if (supportedBudget(cap) && supportedBudget(first) && cap <= first) {
          importedBudget = cap;
          beforeBudget = first;
        }
      } catch (NumberFormatException ignored) { }
    }
    budget = importedBudget;
    oversizedEdge = budget > 0 && Math.max(w, h) > MAX_EDGE;
    int factor = 1;
    if (oversizedEdge) {
      while ((long)w * h / ((long)factor * factor) > beforeBudget ||
          Math.max(w, h) / factor > MAX_EDGE) factor *= 2;
    }
    sample = factor;
    int sw = (w + factor - 1) / factor, sh = (h + factor - 1) / factor;
    float scale = budget > 0 ? Math.min(1f, (float)Math.sqrt(budget / ((float)sw * sh))) : 1f;
    targetW = scale == 1f ? sw : Math.max(1, (int)(sw * scale) & ~3);
    targetH = scale == 1f ? sh : Math.max(1, (int)(sh * scale) & ~3);
    requiresWork = budget > 0 && (oversizedEdge || (long)w * h > budget);
    displayWidth = tag >= 5 ? targetH : targetW;
    displayHeight = tag >= 5 ? targetW : targetH;
  }

  static PageJpeg describe(File file) throws IOException {
    return describe(null, file);
  }

  static PageJpeg describe(Context context, File file) throws IOException {
    BitmapFactory.Options header = header(file);
    boolean jpeg = "image/jpeg".equals(header.outMimeType);
    int tag = 1;
    if (jpeg) {
      try {
        tag = new ExifInterface(file.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
      } catch (IOException ignored) { }
    }
    return new PageJpeg(file, header.outWidth, header.outHeight, tag >= 1 && tag <= 8 ? tag : 1, jpeg, context == null ? 0 : highBudget(context));
  }

  private static BitmapFactory.Options header(File file) throws IOException {
    BitmapFactory.Options info = new BitmapFactory.Options();
    info.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(file.getPath(), info);
    if (info.outWidth < 1 || info.outHeight < 1) throw new IOException("Unable to read image dimensions");
    return info;
  }

  /** File-based consumers use the same gallery private JPEG as bitmap-based consumers. */
  File workingFile() throws IOException {
    if (!requiresWork) return source;
    File root = cacheRoot;
    if (root == null) throw new IOException("Gallery JPEG cache unavailable");
    String key = workingName();
    File working = new File(root, key);
    synchronized (locks[(key.hashCode() & 0x7fffffff) % locks.length]) {
      if (!hasSize(working, displayWidth, displayHeight)) {
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory())
          throw new IOException("Cannot create gallery cache");
        writeWorking(root, working);
        prune(root, working, WORKING_LIMIT);
      } else working.setLastModified(System.currentTimeMillis()); // used now, so among the last to go
      return working;
    }
  }

  /** The working copies kept at most: they are made again from the photo when needed. */
  static final long WORKING_LIMIT = 500L * 1024 * 1024;

  /** Deletes the copies unused the longest until the rest fit [limit]; never [kept], just made, or one being written. */
  static void prune(File root, File kept, long limit) {
    File[] files = root.listFiles((dir, name) -> name.endsWith(".jpg") && !name.startsWith("creating-"));
    if (files == null) return;
    long total = 0;
    java.util.HashMap<File, Long> used = new java.util.HashMap<>();
    for (File f : files) {
      total += f.length();
      used.put(f, f.lastModified()); // read once: another thread may touch it while they are sorted
    }
    if (total <= limit) return;
    java.util.Arrays.sort(files, java.util.Comparator.comparingLong(used::get));
    for (File f : files) {
      if (total <= limit) return;
      if (f.equals(kept)) continue;
      long size = f.length();
      if (f.delete()) total -= size;
    }
  }

  /** The working copies of photos that are gone. */
  static void forget(java.util.Collection<String> photos) {
    File root = cacheRoot;
    if (root == null || photos.isEmpty()) return;
    File[] files = root.listFiles();
    if (files == null) return;
    java.util.HashSet<String> gone = new java.util.HashSet<>(photos);
    for (File f : files) {
      int end = f.getName().indexOf(".jpg-");
      if (end > 0 && gone.contains(f.getName().substring(0, end + 4))) f.delete();
    }
  }

  /** Whether reading this photo first has to make its working copy, which takes much longer than a read. */
  boolean slowToRead() {
    File root = cacheRoot;
    return requiresWork && root != null && !new File(root, workingName()).isFile();
  }

  private String workingName() {
    return source.getName() + "-" + source.length() + "-" + source.lastModified() + ".jpg";
  }

  Bitmap read(int maximum) throws IOException {
    maximum = Math.max(1, maximum);
    if (!requiresWork) return readOriginal(maximum);
    File working = null;
    try {
      working = workingFile();
      return Images.decode(ImageDecoder.createSource(working), maximum);
    } catch (IOException | RuntimeException error) {
      if (working != null) working.delete();
      android.util.Log.w("PdfCraftScan", "Using original JPEG for working image", error);
    } catch (OutOfMemoryError error) {
      android.util.Log.w("PdfCraftScan", "Using sampled original JPEG after memory limit", error);
    }
    // Cache/storage/decoder failure still permits viewing and editing the archived original.
    return readUpright(source, orientation, displayWidth, displayHeight, maximum);
  }

  boolean hasResizedWorkingCopy() {
    return requiresWork;
  }

  Bitmap readArchivedForBorders() throws IOException {
    int uprightWidth = orientation >= 5 ? height : width;
    int uprightHeight = orientation >= 5 ? width : height;
    return readUpright(source, orientation, uprightWidth, uprightHeight, 4096);
  }

  private Bitmap readOriginal(int maximum) throws IOException {
    // Older private filenames carry no origin or working recipe. Preserve their saved crop coordinates.
    File parent = source.getParentFile();
    boolean legacy = budget == 0 && parent != null && "pages".equals(parent.getName())
        && source.getName().matches("[0-9a-fA-F-]{36}\\.jpg");
    if (legacy && (long)width * height > 24_000_000L) maximum = Math.min(2600, maximum);
    return readUpright(source, orientation, displayWidth, displayHeight, maximum);
  }

  private static boolean hasSize(File file, int w, int h) {
    if (!file.isFile()) return false;
    try {
      BitmapFactory.Options hInfo = header(file);
      return "image/jpeg".equals(hInfo.outMimeType) && hInfo.outWidth == w && hInfo.outHeight == h;
    } catch (IOException corrupt) {
      return false;
    }
  }

  private void writeWorking(File root, File destination) throws IOException {
    File temp = File.createTempFile("creating-", ".jpg", root);
    Bitmap raw = null, scaled = null, upright = null;
    try {
      raw = decodeRaw(source, sample);
      if (oversizedEdge) {
        encode(raw, temp, 85, false);
        raw.recycle();
        raw = decodeRaw(temp, 1);
      }
      scaled = targetW == raw.getWidth() && targetH == raw.getHeight() ? raw : resize(raw, targetW, targetH);
      if (scaled != raw) { raw.recycle(); raw = null; }
      if (oversizedEdge && (long)width * height > budget && orientation > 1) {
        // The long-edge route can compress followed by a separate orientation write.
        encode(scaled, temp, 80, true);
        if (scaled == raw) raw = null;
        scaled.recycle();
        scaled = decodeRaw(temp, 1);
      }
      upright = orient(scaled, orientation);
      int quality = oversizedEdge && ((long)width * height <= budget || orientation > 1) ? 85 : 80;
      // An unrotated prepass already has the final JPEG when its input passed the area check.
      if (!(oversizedEdge && (long)width * height <= budget && orientation == 1)) {
        if (!oversizedEdge) {
          try (OutputStream output = new BufferedOutputStream(new FileOutputStream(temp))) {
            JpegProfile.write(source, PageQuantization.encodeStandard(upright, quality), output);
          }
        } else {
          encode(upright, temp, quality, true);
        }
      }
      if (!hasSize(temp, displayWidth, displayHeight)) throw new IOException("Incomplete working JPEG");
      Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } finally {
      if (upright != null && upright != scaled) upright.recycle();
      if (scaled != null && scaled != raw) scaled.recycle();
      if (raw != null) raw.recycle();
      temp.delete();
    }
  }

  private static Bitmap decodeRaw(File file, int sample) throws IOException {
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inPreferredConfig = Bitmap.Config.ARGB_8888;
    options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB);
    options.inScaled = false;
    options.inSampleSize = sample;
    Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
    if (bitmap == null) throw new IOException("Could not decode working image");
    return bitmap;
  }

  private static void encode(Bitmap image, File file, int quality, boolean nativeFileRoute) throws IOException {
    try (BufferedOutputStream output = new BufferedOutputStream(new FileOutputStream(file))) {
      if (nativeFileRoute) output.write(PageQuantization.encodeStandard(image, quality));
      else if (!image.compress(Bitmap.CompressFormat.JPEG, quality, output)) throw new IOException("JPEG encoding failed");
    }
  }

  private static Bitmap readUpright(File file, int tag, int w, int h, int limit) throws IOException {
    double scale = Math.min(1., (double)limit / Math.max(w, h));
    int dw = Math.max(1,(int)(w * scale)), dh = Math.max(1,(int)(h * scale));
    if (tag == 1) {
      return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, src) -> {
        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
        decoder.setTargetSize(dw, dh);
      });
    }
    BitmapFactory.Options info = header(file);
    int originalMax = Math.max(info.outWidth, info.outHeight), sample = 1;
    while (originalMax / (2L * sample) >= Math.max(dw, dh)) sample *= 2;
    Bitmap raw = decodeRaw(file, sample);
    Bitmap upright = null;
    try {
      upright = orient(raw,tag);
      if (dw == upright.getWidth() && dh == upright.getHeight()) {
        Bitmap out = upright;
        if (out == raw) raw = null;
        upright = null;
        return out;
      }
      return Bitmap.createScaledBitmap(upright,dw,dh,true);
    } finally {
      if (upright != null && upright != raw) upright.recycle();
      if (raw != null) raw.recycle();
    }
  }

  private static Bitmap orient(Bitmap source,int tag) {
    if (tag == 1) return source;
    int a = 1, b = 0, c = 0, d = 1;
    switch (tag) {
      case 2: a = -1; break;
      case 3: a = -1; d = -1; break;
      case 4: d = -1; break;
      case 5: a = 0; b = 1; c = 1; d = 0; break;
      case 6: a = 0; b = -1; c = 1; d = 0; break;
      case 7: a = 0; b = -1; c = -1; d = 0; break;
      case 8: a = 0; b = 1; c = -1; d = 0; break;
      default: return source;
    }
    Matrix matrix = new Matrix();
    matrix.setValues(new float[]{a,b,0,c,d,0,0,0,1});
    return Bitmap.createBitmap(source,0,0,source.getWidth(),source.getHeight(),matrix,false);
  }

  /** File-scale path uses center-aligned coordinates and two 10-bit fixed-point weights. */
  static Bitmap resize(Bitmap source, int w, int h) {
    int sw = source.getWidth(), sh = source.getHeight();
    if (w == sw && h == sh) {
      Bitmap copy = source.copy(Bitmap.Config.ARGB_8888, true);
      if (copy == null) throw new IllegalStateException("Could not copy page raster");
      return copy;
    }
    if (sw < 2 || sh < 2) return Bitmap.createScaledBitmap(source,w,h,true);
    int[] ix = new int[w], wx = new int[w], iy = new int[h], wy = new int[h];
    sampling(sw,w,ix,wx);
    sampling(sh,h,iy,wy);
    int[] a = new int[sw], b = new int[sw], row = new int[w];
    Bitmap result = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
    boolean complete = false;
    try {
      for (int y = 0; y < h; y++) {
        source.getPixels(a,0,sw,0,iy[y],sw,1);
        source.getPixels(b,0,sw,0,iy[y]+1,sw,1);
        for (int x = 0; x < w; x++) {
          int j = ix[x], value = 0xff000000;
          for (int shift = 0; shift <= 16; shift += 8) {
            int p = (a[j] >>> shift) & 255, q = (a[j+1] >>> shift) & 255;
            int r = (b[j] >>> shift) & 255, s = (b[j+1] >>> shift) & 255;
            int upper = p * 1024 + (q-p)*wx[x], lower = r * 1024 + (s-r)*wx[x];
            value |= ((upper * 1024 + (lower-upper)*wy[y] + 524288) >>> 20) << shift;
          }
          row[x] = value;
        }
        result.setPixels(row,0,w,0,y,w,1);
      }
      complete = true;
      return result;
    } finally {
      if (!complete) result.recycle();
    }
  }

  private static void sampling(int src, int dst, int[] index, int[] weight) {
    float ratio = src / (float)dst;
    for (int i = 0; i < dst; i++) {
      float pos = (float)((i + .5) * ratio - .5);
      int base = (int)Math.floor(pos);
      index[i] = Math.max(0, Math.min(src-2,base));
      weight[i] = base < 0 ? 0 : base >= src-1 ? 512 : Math.round((pos - base) * 1024f);
    }
  }
}
