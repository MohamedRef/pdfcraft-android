LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := pdfcraft_foreground
LOCAL_SRC_FILES := foreground_sheet.cpp
LOCAL_CPPFLAGS := -std=c++17 -fexceptions -ffp-contract=off
LOCAL_LDLIBS := -ljnigraphics
include $(BUILD_SHARED_LIBRARY)
