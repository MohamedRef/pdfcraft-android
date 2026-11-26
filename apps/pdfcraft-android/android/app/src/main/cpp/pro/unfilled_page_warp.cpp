#include "page_warp.hpp"

extern "C" JNIEXPORT jobject JNICALL
Java_org_folioscan_mobile_UnfilledPageWarp_apply(JNIEnv* env, jclass type, jobject original, jfloatArray field, jintArray status) {
    return folio_page::applyWarp(env, type, original, field, status, false);
}
