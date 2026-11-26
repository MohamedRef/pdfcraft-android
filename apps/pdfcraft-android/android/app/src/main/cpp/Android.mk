LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := pdfcraft_foreground
LOCAL_SRC_FILES := foreground_sheet.cpp
LOCAL_CPPFLAGS := -std=c++17 -fexceptions -ffp-contract=off
LOCAL_LDLIBS := -ljnigraphics
include $(BUILD_SHARED_LIBRARY)

ifeq ($(TARGET_ARCH_ABI),arm64-v8a)
ifneq ($(PDFCRAFT_WARP_OPENCV),)
include $(CLEAR_VARS)
LOCAL_MODULE := pdfcraft_page_warp
LOCAL_SRC_FILES := pro/page_warp.cpp pro/unfilled_page_warp.cpp pro/page_background.cpp
LOCAL_CPPFLAGS := -std=c++17 -fexceptions -ffp-contract=off
LOCAL_LDLIBS := -ljnigraphics "$(PDFCRAFT_WARP_OPENCV)"
include $(BUILD_SHARED_LIBRARY)
endif
endif
