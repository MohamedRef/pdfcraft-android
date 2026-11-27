package org.folioscan.mobile;

import android.content.Context;
import android.system.Os;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.Enumeration;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Installs the pinned, data-only scanner graph pack into private app storage. */
public final class LocalScanPack {
    private static final String ROOT = "local-scan-pack";
    private static final String VERIFIED_MARKER = ".verified-50012";
    private static final String VERSION = "50012-" + "458053f9eb30d722";
    private static final long MAX_ARCHIVE_BYTES = 96L * 1024 * 1024;
    private static final long TOTAL_BYTES = 33018146L;
    private static final Asset[] ASSETS = new Asset[] {
        new Asset("pro-graphs/background.mnn", 926496L, "510129b077aa56dc249450745538c84b1e643ade1469c46795e2139276018db5"),
        new Asset("pro-graphs/background.onnx", 907969L, "fa6c08d7e0bcb817432c5d64ce044b22b465262db0f59d1ad619371dfe0dedef"),
        new Asset("pro-graphs/book-curve-outline.mnn", 847300L, "b2046d3a8d3004822c5d22d0c37b4232b903081516d868e4d32f81c51f9f9dbe"),
        new Asset("pro-graphs/book-curve-outline.onnx", 2971238L, "dc57c7224db2a5e29d0abb8a1564e8403760cdefe26f779f11ec7ceaa1ee3535"),
        new Asset("pro-graphs/book-turn.mnn", 1107848L, "3a0f3a3994f817e412a6221ec80b1d8521337ac07ec6df189aa0c84abdb88f2b"),
        new Asset("pro-graphs/book-turn.onnx", 1079341L, "4ed8b10f8986bd38a025395a86ea3b5328b91d4b6111aa77f7e30a0b5a8a6c3f"),
        new Asset("pro-graphs/coarse.mnn", 866732L, "3df415c62595af08aedd2f097ecdd0ea2a580bc2b8f5e4afa5d48f81c423a8ff"),
        new Asset("pro-graphs/coarse.onnx", 3160266L, "2cfa0bc300ea68b0b52358b8da73adc2e27ff533110f4de272a6c09de49f8c38"),
        new Asset("pro-graphs/dewarp.mnn", 875928L, "6d521b36bda97fb9c51f9ca3c6fd4accf75093012c774e099c870c04e3d6f9c6"),
        new Asset("pro-graphs/dewarp.onnx", 2972115L, "3bc94622d377712b38d7399273fb855aba9f4965f66b27c2e821ce17bcbe77cc"),
        new Asset("pro-graphs/fine.mnn", 61224L, "74403d63cfffeb90b0787b860eba4a47f193a94c20383574282f3c1d3b53a4cb"),
        new Asset("pro-graphs/fine.onnx", 46553L, "13d28a548668a62ab29011d3a56c3e7fa2d4aad629092871e2cf1a544ab7f23c"),
        new Asset("pro-graphs/legacy.mnn", 51892L, "3915980ba0c001efdd0e11027aacdbf3adad61fe960666113cc6bb7391ee4444"),
        new Asset("pro-graphs/legacy.onnx", 46555L, "ba95283c3c5cd5d0bd5ccdbbdf2bd3b2f0b32ad3d14398abd2ccc5734347af0f"),
        new Asset("pro-graphs/no-shadow.param.bin", 3008L, "25f64512d5bd78029d844b6a01402ea66e779c58ee6792d4908e5a9393291dce"),
        new Asset("pro-graphs/no-shadow.weights.bin", 361428L, "31ee084edaba99cb6f8857567ebdd088edae4fac59185b73be9cc0e4cfc86d64"),
        new Asset("pro-graphs/page-border.mnn", 1631904L, "245172dd18d995c6e65f0dec8359e129036808cfaf654fbcdca5f6eeaa1f2807"),
        new Asset("pro-graphs/page-border.onnx", 5587225L, "0a7a4157d0569a1dcb00dfee89636599ecfabd6d786d50c8044a2997a44b61a0"),
        new Asset("pro-graphs/page-dewarp-false.mnn", 847392L, "c6a53ea51aa0e9f17279715667121bbc9619bc0ef63d1ca14ad311c4006f86db"),
        new Asset("pro-graphs/page-dewarp-false.onnx", 2971548L, "1efee58f9ad7555d535c94b697b0289d636095466d3e8fab8a289a60971ccc3f"),
        new Asset("pro-graphs/page-dewarp-true.mnn", 875784L, "09fc77bee2831c6c8d451ab21d0d403ae6462000127e872e6441edb49e248776"),
        new Asset("pro-graphs/page-dewarp-true.onnx", 2972125L, "170643d25c432210b8609477384f2fcbbc511844e9b86f6cf8555c968e34ba94"),
        new Asset("pro-graphs/radar.mnn", 623756L, "4bc39e3f8f857eb876f37a01aaae14a7a66ce6fda491d311100bfaceda43eefe"),
        new Asset("pro-graphs/radar.onnx", 1222519L, "fc469c350bf4736c884a691279517cb258c9aca86eadf8de0dcb9c6ec6d78d5f"),
    };

    private LocalScanPack() {}

    private static final class Asset {
        final String path;
        final long size;
        final String sha256;
        Asset(String path, long size, String sha256) { this.path = path; this.size = size; this.sha256 = sha256; }
    }

    /** Installs exactly the allowlisted DATA files; failed imports never change the active pack. */
    public static synchronized void install(Context context, InputStream source) throws IOException {
        if (context == null || source == null) throw new IllegalArgumentException("context and source are required");
        File base = new File(context.getNoBackupFilesDir(), ROOT);
        File versions = new File(base, "versions");
        if (!versions.isDirectory() && !versions.mkdirs()) throw new IOException("Cannot create pack directory");
        cleanAbandoned(base, versions);
        File active = new File(base, "current");
        File finalDir = new File(versions, VERSION);
        File stage = new File(versions, ".stage-" + UUID.randomUUID().toString());
        File archive = new File(base, ".archive-" + UUID.randomUUID().toString() + ".zip");
        if (!stage.mkdir()) throw new IOException("Cannot create staging directory");
        boolean committed = false;
        try {
            copyBounded(source, archive);
            File graphs = new File(stage, "pro-graphs");
            if (!graphs.mkdir()) throw new IOException("Cannot create graph staging directory");
            Set<String> seen = new HashSet<>();
            long expanded = 0L;
            try (ZipFile zip = new ZipFile(archive)) {
                if (zip.size() != ASSETS.length) throw new IOException("Unexpected ZIP entry count");
                byte[] buffer = new byte[32 * 1024];
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || entry.getSize() < 0 || entry.getCrc() < 0) throw new IOException("Unexpected ZIP entry type or size");
                    Asset spec = asset(name);
                    if (spec == null || entry.getSize() != spec.size || !seen.add(name)) throw new IOException("Unexpected, duplicate, or incorrectly sized pack entry: " + name);
                    File target = new File(stage, name);
                    File parent = target.getParentFile();
                    if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create entry directory");
                    MessageDigest digest = sha256();
                    CRC32 crc = new CRC32();
                    long count = 0;
                    try (InputStream in = zip.getInputStream(entry); FileOutputStream out = new FileOutputStream(target)) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            count += read;
                            expanded += read;
                            if (count > spec.size || expanded > TOTAL_BYTES) throw new IOException("Pack entry exceeds pinned size");
                            digest.update(buffer, 0, read);
                            crc.update(buffer, 0, read);
                            out.write(buffer, 0, read);
                        }
                        out.getFD().sync();
                    }
                    if (count != spec.size || crc.getValue() != entry.getCrc() || !hex(digest.digest()).equals(spec.sha256)) throw new IOException("Pack entry failed size/CRC/hash verification: " + name);
                }
            }
            if (seen.size() != ASSETS.length) throw new IOException("Pack is incomplete");
            writeSynced(new File(stage, VERIFIED_MARKER), VERSION + "\n");
            if (finalDir.exists()) {
                if (!finalDir.isDirectory() || !validateVersion(finalDir)) throw new IOException("Immutable pack version exists but is invalid");
                deleteTree(stage);
            } else {
                atomicRename(stage, finalDir, "Atomic version install failed");
            }
            syncDirectory(versions);
            writeCurrentAtomically(base, active);
            committed = true;
        } finally {
            if (!committed) deleteTree(stage);
            archive.delete();
        }
    }

    public static boolean installed(Context context) {
        if (context == null) return false;
        File base = new File(context.getNoBackupFilesDir(), ROOT);
        if (!VERSION.equals(readCurrent(new File(base, "current")))) return false;
        File marker = new File(new File(new File(base, "versions"), VERSION), VERIFIED_MARKER);
        return marker.isFile() && VERSION.equals(readCurrent(marker));
    }

    /** Returns a verified file only for an allowlisted path in the active immutable pack. */
    static File file(Context context, String assetRelativePath) {
        if (context == null || asset(assetRelativePath) == null || !installed(context)) return null;
        File root = new File(new File(new File(context.getNoBackupFilesDir(), ROOT), "versions"), VERSION);
        File file = new File(root, assetRelativePath);
        Asset spec = asset(assetRelativePath);
        if (!file.isFile() || file.length() != spec.size) return null;
        return file;
    }

    private static void writeCurrentAtomically(File base, File active) throws IOException {
        File temporary = new File(base, "current.tmp-" + UUID.randomUUID().toString());
        writeSynced(temporary, VERSION + "\n");
        try {
            atomicRename(temporary, active, "Cannot atomically activate scanner pack");
            syncDirectory(base);
        } catch (IOException e) {
            temporary.delete();
            throw e;
        }
    }

    private static void atomicRename(File from, File to, String message) throws IOException {
        try { Os.rename(from.getAbsolutePath(), to.getAbsolutePath()); }
        catch (android.system.ErrnoException e) { throw new IOException(message, e); }
    }

    private static void writeSynced(File file, String contents) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(contents.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            out.getFD().sync();
        }
    }

    private static void copyBounded(InputStream source, File archive) throws IOException {
        BoundedInputStream bounded = new BoundedInputStream(new NonClosingInputStream(source), MAX_ARCHIVE_BYTES);
        byte[] buffer = new byte[32 * 1024];
        try (FileOutputStream out = new FileOutputStream(archive)) {
            int read;
            while ((read = bounded.read(buffer)) != -1) out.write(buffer, 0, read);
            out.getFD().sync();
        } catch (IOException e) {
            archive.delete();
            throw e;
        }
    }

    private static void cleanAbandoned(File base, File versions) {
        File[] temporary = base.listFiles((dir, name) -> name.startsWith(".archive-") && name.endsWith(".zip"));
        if (temporary != null) for (File file : temporary) deleteTree(file);
        File[] staging = versions.listFiles((dir, name) -> name.startsWith(".stage-"));
        if (staging != null) for (File file : staging) deleteTree(file);
    }

    private static String readCurrent(File file) {
        if (!file.isFile() || file.length() > 128) return null;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int pos = 0, n;
            while (pos < data.length && (n = in.read(data, pos, data.length - pos)) > 0) pos += n;
            if (pos != data.length) return null;
            return new String(data, java.nio.charset.StandardCharsets.US_ASCII).trim();
        } catch (IOException e) { return null; }
    }

    private static boolean validateVersion(File root) {
        if (!root.isDirectory()) return false;
        for (Asset spec : ASSETS) {
            File file = new File(root, spec.path);
            if (!file.isFile() || file.length() != spec.size || !matches(file, spec)) return false;
        }
        return true;
    }

    private static boolean matches(File file, Asset spec) {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest digest = sha256();
            byte[] buffer = new byte[32 * 1024];
            long count = 0;
            int n;
            while ((n = in.read(buffer)) != -1) { count += n; digest.update(buffer, 0, n); }
            return count == spec.size && hex(digest.digest()).equals(spec.sha256);
        } catch (IOException e) { return false; }
    }

    private static Asset asset(String name) {
        if (name == null || name.indexOf('\\') >= 0 || name.startsWith("/") || name.contains("..")) return null;
        for (Asset asset : ASSETS) if (asset.path.equals(name)) return asset;
        return null;
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }
    private static void syncDirectory(File directory) {
        try {
            java.io.FileDescriptor fd = Os.open(directory.getAbsolutePath(), android.system.OsConstants.O_RDONLY, 0);
            try { Os.fsync(fd); } finally { Os.close(fd); }
        } catch (Exception ignored) { /* directory fsync is best-effort on filesystems that reject it */ }
    }
    private static void deleteTree(File file) {
        if (file.isDirectory()) { File[] children = file.listFiles(); if (children != null) for (File child : children) deleteTree(child); }
        file.delete();
    }

    private static final class BoundedInputStream extends InputStream {
        private final InputStream in;
        private final long max;
        private long read;
        BoundedInputStream(InputStream in, long max) { this.in = in; this.max = max; }
        @Override public int read() throws IOException { int value = in.read(); if (value >= 0) check(1); return value; }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, (int) Math.min(len, Math.max(1, max - read + 1)));
            if (n > 0) check(n);
            return n;
        }
        private void check(int n) throws IOException { read += n; if (read > max) throw new IOException("Pack archive exceeds compressed-input limit"); }
        @Override public void close() throws IOException { in.close(); }
    }

    private static final class NonClosingInputStream extends FilterInputStream {
        NonClosingInputStream(InputStream in) { super(in); }
        @Override public void close() { /* stream ownership stays with the caller */ }
    }
}
