package com.intsig.nativelib;

/** Java signatures for the user-supplied, optional local page geometry library. */
public final class PageScanner {
    private PageScanner() {}
    public static native int initDetectBorder(int threads);
    public static native int DetectBorder(long image, int[] corners, int session, int trimPixels);
    public static native int releaseDetectBorder(int session);
    public static native int DewarpImagePosPtrInplace(long image, int[] corners, boolean surface);
}
