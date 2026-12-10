package io.github.artcraftandroid.pdfcraft.scanner;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.zip.CRC32;

/** Preserve the source JPEG's ICC payload alongside the unchanged, lossless private Book raster. */
final class BookLeafProfile {
    // A private ancillary PNG chunk is ignored by raster decoders. Interpreting the source
    // ICC here would color-convert an already rendered leaf before the saved JPEG is made.
    private static final int TYPE = 0x66735063; // fsPc
    private static final int END = 0x49454e44; // IEND
    private static final long PNG = 0x89504e470d0a1a0aL;
    private static final int MAX = 255 * (65533 - 14);

    private BookLeafProfile() {}

    private static int checksum(byte[] profile) {
        CRC32 crc = new CRC32();
        for (int shift = 24; shift >= 0; shift -= 8) crc.update(TYPE >>> shift);
        crc.update(profile, 0, profile.length);
        return (int) crc.getValue();
    }

    static void attach(File leaf, byte[] profile) throws IOException {
        if (profile.length == 0 || profile.length > MAX) throw new IOException("Invalid Book color profile");
        try (RandomAccessFile file = new RandomAccessFile(leaf, "rw")) {
            long end = file.length() - 12;
            if (end < 8 || file.readLong() != PNG) throw new IOException("Incomplete Book PNG");
            file.seek(end);
            if (file.readInt() != 0 || file.readInt() != END) throw new IOException("Incomplete Book PNG");
            int endCrc = file.readInt();
            file.seek(end);
            file.writeInt(profile.length);
            file.writeInt(TYPE);
            file.write(profile);
            file.writeInt(checksum(profile));
            file.writeInt(0);
            file.writeInt(END);
            file.writeInt(endCrc);
        }
    }

    static byte[] read(File leaf) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(leaf, "r")) {
            long end = file.length();
            if (end < 20 || file.readLong() != PNG) return null;
            while (file.getFilePointer() <= end - 12) {
                long length = Integer.toUnsignedLong(file.readInt());
                int type = file.readInt();
                long next = file.getFilePointer() + length + 4;
                if (next > end || type == END) return null;
                if (type == TYPE && length > 0 && length <= MAX) {
                    byte[] profile = new byte[(int) length];
                    file.readFully(profile);
                    return file.readInt() == checksum(profile) ? profile : null;
                }
                file.seek(next);
            }
            return null;
        }
    }
}
