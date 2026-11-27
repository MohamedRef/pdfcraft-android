package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;

/** The scan-pack No Shadow route and the pack runtime's page resize. */
final class LegacyShadow {
    private LegacyShadow() {}

    /** No Shadow on the scan-pack route, rendered by the engine (#872). The caller owns the new page. */
    static Bitmap renderRecoveredClass(Context context, Bitmap source) {
        return FolioRust.noShadowLearned(context, source);
    }
    static native Bitmap resize(Bitmap source,int width,int height,double factor);
}
