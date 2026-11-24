package com.intsig.nativelib;

/** JNI declarations of the image-only entry points in the locally supplied library. */
public final class MagicEnhancer {
    static { System.loadLibrary("magicenhancer"); }
    private MagicEnhancer() {}
    public static native int classifyShadowTypeBitmap(android.graphics.Bitmap image);
    public static native int deshadowBitmap(android.graphics.Bitmap image, int shadowType);
    public static native int ImageSilverBulletFile(String original, String result, int threads, int dewarp, int mode);
    public static native int ImageSilverBulletBitmap(android.graphics.Bitmap image, int threads, int dewarp, int mode);
}
