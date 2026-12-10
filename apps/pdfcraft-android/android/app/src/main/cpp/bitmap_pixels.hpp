#pragma once

#include <jni.h>
#include <android/bitmap.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <new>
#include <stdexcept>
#include <vector>

namespace pdfcraft {
inline void require(bool okay, const char* reason) { if (!okay) throw std::runtime_error(reason); }
inline void report(JNIEnv* env, const char* message) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}
inline size_t area(int w, int h) {
    require(w > 0 && h > 0 && int64_t(w)*h <= std::numeric_limits<jsize>::max() / 4, "Invalid pixel dimensions");
    return size_t(w)*h;
}
inline std::vector<float> floats(JNIEnv* env, jfloatArray array, size_t count) {
    require(array && size_t(env->GetArrayLength(array)) == count, "Unexpected tensor shape");
    std::vector<float> result(count);
    env->GetFloatArrayRegion(array, 0, jsize(count), result.data());
    require(!env->ExceptionCheck(), "Cannot read tensor");
    return result;
}
inline jfloatArray toJava(JNIEnv* env, const std::vector<float>& values) {
    jfloatArray result = env->NewFloatArray(jsize(values.size()));
    if (result) env->SetFloatArrayRegion(result, 0, jsize(values.size()), values.data());
    return result;
}
struct BitmapPixels {
    JNIEnv* env;
    jobject image;
    AndroidBitmapInfo info{};
    void* data = nullptr;
    BitmapPixels(JNIEnv* e, jobject image): env(e), image(image) {
        require(image && AndroidBitmap_getInfo(env,image,&info)==0 && info.format==ANDROID_BITMAP_FORMAT_RGBA_8888,
                "Expected RGBA_8888 bitmap pixels");
        area(info.width, info.height);
        require(AndroidBitmap_lockPixels(env,image,&data)==0, "Cannot lock page pixels");
    }
    ~BitmapPixels() { AndroidBitmap_unlockPixels(env, image); }
    uint8_t* row(int y) const { return static_cast<uint8_t*>(data) + size_t(y)*info.stride; }
    BitmapPixels(const BitmapPixels&) = delete;
};
}
