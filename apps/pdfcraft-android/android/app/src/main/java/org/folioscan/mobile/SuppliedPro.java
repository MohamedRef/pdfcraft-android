package org.folioscan.mobile;

import android.content.Context;
import android.content.ContentProviderClient;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.RemoteException;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;

/** Optional ARM64 local engine. Each render uses private files and an isolated app process. */
final class SuppliedPro {
    static final String AUTHORITY = io.github.artcraftandroid.pdfcraft.BuildConfig.APPLICATION_ID + ".scan.proengine";
    private static Context app;
    private static boolean available;

    private SuppliedPro() {}

    static void initialize(Context context) {
        app = context.getApplicationContext();
        available = new File(app.getApplicationInfo().nativeLibraryDir, "libmagicenhancer.so").isFile();
    }

    static boolean available() { return available; }

    static Bitmap render(Bitmap image) {
        if (!available || app == null) return null;
        File dir = new File(app.getCacheDir(), "local-pro");
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        String id = UUID.randomUUID().toString();
        File src = new File(dir, id + ".input.png"), dst = new File(dir, id + ".output.png");
        try {
            try (FileOutputStream out = new FileOutputStream(src)) {
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, out)) return null;
            }
            Bundle reply;
            try (ContentProviderClient client = app.getContentResolver().acquireUnstableContentProviderClient(
                    Uri.parse("content://" + AUTHORITY))) {
                if (client == null) return null;
                reply = client.call("render", id, null);
            }
            if (reply == null || reply.getInt("returnCode", -1) < 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inMutable = true;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(dst.getPath(), options);
        } catch (IOException | RemoteException | RuntimeException failure) {
            Log.w("PdfCraftScan", "Local image engine could not render this page", failure);
            return null;
        } finally {
            src.delete();
            dst.delete();
        }
    }
}
