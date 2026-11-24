package org.folioscan.mobile;

import android.content.Context;
import android.graphics.Bitmap;

final class BookDewarp {
    private BookDewarp() {}

    static Bitmap apply(Context context, Bitmap leaf, byte[] outsideMask, boolean trueModel, boolean fillBackground) {
        ProCpu.ensureLoaded();
        if (outsideMask == null || (long) leaf.getWidth() * leaf.getHeight() != outsideMask.length)
            throw new IllegalArgumentException("A paper mask must cover the entire rectified leaf");
        Bitmap prepared = leaf.copy(Bitmap.Config.ARGB_8888, true);
        if (prepared == null) throw new IllegalStateException("Cannot allocate a book leaf");
        try {
            prepare(prepared, outsideMask);
            float[] planes = PageField.predict(context.getAssets(), prepared, trueModel, 1);
            return transform(prepared, outsideMask, planes, fillBackground);
        } finally {
            prepared.recycle();
        }
    }

    private static native void prepare(Bitmap leaf, byte[] outsideMask);
    private static native Bitmap transform(Bitmap leaf, byte[] outsideMask, float[] field, boolean fillBackground);
}
