package org.folioscan.mobile;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

/** Source reconstruction of the recovered scene routes in the selector −10 legacy processor. */
final class LegacyShadow {
    private LegacyShadow() {}

    /** Reconstructs the ordinary automatic selector on a decoded image. The caller owns the new page. */
    static Bitmap renderRecoveredClass(AssetManager assets, Bitmap source) {
        ProCpu.ensureLoaded();
        int width=source.getWidth(),height=source.getHeight();
        double scale=Math.min(1.0,1600.0/Math.max(width,height));
        Bitmap work=source;
        if (scale<1) work=resize(source, Math.max(1,(int)Math.rint(width*scale)), Math.max(1,(int)Math.rint(height*scale)),scale);
        try {
            int scene=NoShadowClassifier.documentClass(assets,work);
            Bitmap result=work.copy(Bitmap.Config.ARGB_8888,true);
            if (result==null) throw new OutOfMemoryError("Cannot allocate processed page");
            try {
                if (scene!=4) restoreColor(result,scene);
                detail(result);
                if (work==source) return result;
                Bitmap full=resize(result,width,height,0);
                result.recycle();
                return full;
            } catch (RuntimeException | Error failure) {
                result.recycle();
                throw failure;
            }
        } finally {
            if (work!=source) work.recycle();
        }
    }
    private static native void restoreColor(Bitmap image,int kind);
    private static native void detail(Bitmap mutablePage);
    static native Bitmap resize(Bitmap source,int width,int height,double factor);
}
