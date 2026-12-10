package io.github.artcraftandroid.pdfcraft.scanner;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** ICC APP2 markers carried across the native gallery JPEG scaler. */
final class JpegProfile {
    private static final byte[] ID = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);
    private static final int HEADER = 14, MAX_DATA = 65533 - HEADER;

    private JpegProfile() {}

    static byte[] read(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readUnsignedShort() != 0xffd8) return null;
            byte[][] pieces = null;
            int stored = 0, total = 0;
            while (in.readUnsignedByte() == 255) {
                int marker;
                do { marker = in.readUnsignedByte(); } while (marker == 255);
                if (marker == 0xda || marker == 0xd9) break;
                if (marker == 1 || (marker >= 0xd0 && marker <= 0xd7)) continue;
                int length = in.readUnsignedShort() - 2;
                if (length < 0) return null;
                byte[] contents = new byte[length];
                in.readFully(contents);
                if (marker != 0xe2 || length < HEADER) continue;
                boolean icc = true;
                for (int i = 0; i < ID.length; i++) if (contents[i] != ID[i]) { icc = false; break; }
                if (!icc) continue;
                int index = contents[12] & 255, count = contents[13] & 255;
                if (index < 1 || index > count) return null;
                if (pieces == null) pieces = new byte[count][];
                if (pieces.length != count || pieces[index - 1] != null) return null;
                pieces[index - 1] = Arrays.copyOfRange(contents, HEADER, length);
                stored++;
                total += length - HEADER;
            }
            if (pieces == null || stored != pieces.length || total == 0) return null;
            byte[] profile = new byte[total];
            int offset = 0;
            for (byte[] piece : pieces) {
                System.arraycopy(piece, 0, profile, offset, piece.length);
                offset += piece.length;
            }
            return profile;
        } catch (EOFException incompleteHeader) {
            return null;
        }
    }

    static void write(File source, byte[] encoded, OutputStream stream) throws IOException {
        write(read(source), encoded, stream);
    }

    static void write(byte[] profile, byte[] encoded, OutputStream stream) throws IOException {
        if (profile == null) {
            stream.write(encoded);
            return;
        }
        int offset = 2;
        while (offset + 4 <= encoded.length && encoded[offset] == (byte) 255 &&
               (encoded[offset + 1] == (byte) 0xe0 || encoded[offset + 1] == (byte) 0xee)) {
            int len = ((encoded[offset + 2] & 255) << 8) | (encoded[offset + 3] & 255);
            if (len < 2 || offset + len + 2 > encoded.length) throw new IOException("Invalid encoded JPEG marker");
            offset += len + 2;
        }
        stream.write(encoded, 0, offset);
        DataOutputStream data = new DataOutputStream(stream);
        int count = (profile.length + MAX_DATA - 1) / MAX_DATA;
        for (int i = 0; i < count; i++) {
            int start = i * MAX_DATA, n = Math.min(MAX_DATA, profile.length - start);
            data.writeShort(0xffe2);
            data.writeShort(n + HEADER + 2);
            data.write(ID);
            data.writeByte(i + 1);
            data.writeByte(count);
            data.write(profile, start, n);
        }
        data.write(encoded, offset, encoded.length - offset);
    }
}
