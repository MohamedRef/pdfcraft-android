package com.intsig.scanner;
import android.content.Context;

/** Narrow, file-based image API exposed by the optional local scanner library. */
public final class ScannerEngine {
    private ScannerEngine() {}
    public static native int initEngine(Context context, String registration);
    public static native int decodeImageS(String source, int size);
    public static native byte[] getImageSPixels(int image);
    public static native long getImageStructPointer(int image);
    public static native int getImageWidth(int image);
    public static native int getImageHeight(int image);
    public static native int encodeImageS(int image, String destination, int quality, boolean rotate);
    public static synchronized native int initThreadContext();
    public static native int destroyThreadContext(int session);
    public static native int trimImageS(int session, int image, int[] corners, int mode, int flags);
    public static native int enhanceBitmap(int session, android.graphics.Bitmap image, int mode);
    public static native int releaseImageS(int image);
}
