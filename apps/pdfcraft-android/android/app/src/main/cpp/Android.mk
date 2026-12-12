LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := pdfcraft_foreground
LOCAL_SRC_FILES := foreground_sheet.cpp
LOCAL_CPPFLAGS := -std=c++17 -fexceptions -ffp-contract=off
# Reproducible (#1110): the checkout's and the NDK's folders never reach the library (debug info and
# build ID), so F-Droid's build, elsewhere, matches the published APK byte for byte.
PDFCRAFT_ROOT := $(abspath $(LOCAL_PATH)/../../../../../../..)
LOCAL_CPPFLAGS += -ffile-prefix-map=$(PDFCRAFT_ROOT)=/pdfcraft -ffile-prefix-map=$(abspath $(NDK_ROOT))=/ndk
LOCAL_LDLIBS := -ljnigraphics
include $(BUILD_SHARED_LIBRARY)
