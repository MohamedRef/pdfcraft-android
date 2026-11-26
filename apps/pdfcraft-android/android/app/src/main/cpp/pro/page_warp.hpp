#pragma once
#include <jni.h>

namespace folio_page {
jobject applyWarp(JNIEnv* env, jclass type, jobject original, jfloatArray prediction, jintArray status, bool fillMargins);
}
