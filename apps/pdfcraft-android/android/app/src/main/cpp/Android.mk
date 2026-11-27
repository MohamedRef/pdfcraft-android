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
else
# Public builds use the released OpenCV SDK. The optional scanner pack supplies data only.
include $(CLEAR_VARS)
LOCAL_MODULE := folio_pro_cpu
LOCAL_SRC_FILES := pro/pro_pixels.cpp pro/border_pixels.cpp pro/book_dewarp.cpp \
    pro/curve_outline.cpp pro/page_prewarp.cpp pro/page_warp.cpp pro/page_background.cpp \
    pro/shadow_regions.cpp pro/shadow_render.cpp
LOCAL_CPPFLAGS := -std=c++17 -fexceptions -frtti -ffp-contract=off -DPDFCRAFT_PUBLIC_OPENCV
LOCAL_LDLIBS := -ljnigraphics
LOCAL_SHARED_LIBRARIES := opencv_java4
include $(BUILD_SHARED_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := pdfcraft_page_warp
LOCAL_SRC_FILES := pro/unfilled_page_warp.cpp pro/page_warp.cpp pro/page_background.cpp
LOCAL_CPPFLAGS := -std=c++17 -fexceptions -frtti -ffp-contract=off -DPDFCRAFT_PUBLIC_OPENCV
LOCAL_LDLIBS := -ljnigraphics
LOCAL_SHARED_LIBRARIES := opencv_java4
include $(BUILD_SHARED_LIBRARY)
$(call import-module,prefab/OpenCV)
endif
endif
