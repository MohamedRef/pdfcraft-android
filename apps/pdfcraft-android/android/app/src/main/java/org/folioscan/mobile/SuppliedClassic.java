package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import com.intsig.nativelib.MagicEnhancer;
import com.intsig.scanner.ScannerEngine;

/** Classic 7.29 scanner modes measured in the local offline reference configuration. */
final class SuppliedClassic {
    private static Context app;

    private SuppliedClassic() {}

    static void initialize(Context context) {
        app = context.getApplicationContext();
    }

    static boolean apply(Bitmap image, int preset) {
        if (app == null || !SuppliedPro.available()) return false;
        int mode;
        switch (preset) {
            case 1: mode = 15; break;
            case 2: mode = 17; break;
            case 4: mode = 10; break;
            case 5: mode = 19; break;
            case 8: mode = 16; break;
            case 7: mode = -10; break;
            default: return false;
        }
        if (!SuppliedGeometry.available(app)) return false;
        if (mode == -10) {
            int shadowType = MagicEnhancer.classifyShadowTypeBitmap(image);
            return shadowType >= 0 && MagicEnhancer.deshadowBitmap(image, shadowType) >= 0;
        }
        int session = ScannerEngine.initThreadContext();
        if (session <= 0) return false;
        try {
            return ScannerEngine.enhanceBitmap(session, image, mode) >= 0;
        } finally {
            ScannerEngine.destroyThreadContext(session);
        }
    }
}
