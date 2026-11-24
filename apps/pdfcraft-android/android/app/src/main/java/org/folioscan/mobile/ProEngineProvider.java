package org.folioscan.mobile;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import com.intsig.nativelib.MagicEnhancer;
import java.io.File;
import java.util.UUID;

/** Private IPC boundary keeps native allocation or decoder failures out of the editor process. */
public final class ProEngineProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public synchronized Bundle call(String method, String id, Bundle extras) {
        if (!"render".equals(method) || id == null || !UUID.fromString(id).toString().equals(id))
            throw new IllegalArgumentException("Invalid image job");
        File dir = new File(getContext().getCacheDir(), "local-pro");
        File src = new File(dir, id + ".input.png"), dst = new File(dir, id + ".output.png");
        Bundle reply = new Bundle();
        int rc = -1;
        if (src.isFile()) {
            try { rc = MagicEnhancer.ImageSilverBulletFile(src.getPath(), dst.getPath(), 1, 1, 1); }
            catch (LinkageError unavailable) { android.util.Log.w("PdfCraftScan", "Local engine unavailable", unavailable); }
        }
        reply.putInt("returnCode", rc);
        return reply;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri u) { return null; }
}
