package org.folioscan.mobile;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class)
public final class LocalScanPackTest {
    @Test public void malformedArchiveIsRejectedWithoutPublishing() throws Exception {
        Context context = isolatedContext();
        assertThrows(IOException.class, () -> LocalScanPack.install(context, new ByteArrayInputStream(new byte[] {1, 2, 3, 4})));
        assertFalse(LocalScanPack.installed(context));
    }

    @Test public void archiveTruncatedAfterPayloadButBeforeCentralDirectoryIsRejected() throws Exception {
        Context context = isolatedContext();
        byte[] complete = zip("pro-graphs/radar.onnx", new byte[] {1, 2, 3});
        byte[] centralDirectory = new byte[] {0x50, 0x4b, 0x01, 0x02};
        int centralOffset = indexOf(complete, centralDirectory);
        if (centralOffset < 0) throw new AssertionError("test ZIP did not contain a central directory");
        byte[] truncated = Arrays.copyOf(complete, centralOffset);
        assertThrows(IOException.class, () -> LocalScanPack.install(context, new ByteArrayInputStream(truncated)));
        assertFalse(LocalScanPack.installed(context));
    }

    @Test public void executableOrUnknownZipMemberIsRejectedWithoutPublishing() throws Exception {
        Context context = isolatedContext();
        byte[] zip = zip("classes.dex", new byte[] {0x64, 0x65, 0x78});
        assertThrows(IOException.class, () -> LocalScanPack.install(context, new ByteArrayInputStream(zip)));
        assertFalse(LocalScanPack.installed(context));
    }

    @Test public void allowlistedNameWithWrongDataIsRejectedWithoutPublishing() throws Exception {
        Context context = isolatedContext();
        byte[] zip = zip("pro-graphs/background.mnn", new byte[] {9, 8, 7});
        assertThrows(IOException.class, () -> LocalScanPack.install(context, new ByteArrayInputStream(zip)));
        assertFalse(LocalScanPack.installed(context));
    }

    private static Context isolatedContext() {
        Context app = RuntimeEnvironment.getApplication();
        File root = new File(app.getCacheDir(), "local-pack-test-" + UUID.randomUUID());
        return new ContextWrapper(app) {
            @Override public File getNoBackupFilesDir() { return new File(root, "no-backup"); }
        };
    }

    private static byte[] zip(String name, byte[] body) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry(name));
            out.write(body);
            out.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static int indexOf(byte[] input, byte[] pattern) {
        outer: for (int i = 0; i <= input.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) if (input[i + j] != pattern[j]) continue outer;
            return i;
        }
        return -1;
    }
}
