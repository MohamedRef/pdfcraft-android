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
# Public builds link the small static OpenCV that scripts/build_android_opencv.sh builds from
# the pinned 4.14.0 source (#832): only the code these libraries reach ships. The optional
# scanner pack supplies data only.
ifeq ($(PDFCRAFT_OPENCV_DIR),)
$(error PDFCRAFT_OPENCV_DIR is not set: the Gradle build passes it after building OpenCV)
endif
PDFCRAFT_OPENCV_LIBS := $(PDFCRAFT_OPENCV_DIR)/lib/arm64-v8a
PDFCRAFT_OPENCV_LINK := -Wl,--start-group \
    $(addprefix $(PDFCRAFT_OPENCV_LIBS)/,libopencv_photo.a libopencv_calib3d.a libopencv_features2d.a \
        libopencv_flann.a libopencv_imgcodecs.a libopencv_imgproc.a libopencv_core.a) \
    $(filter-out $(PDFCRAFT_OPENCV_LIBS)/libopencv_%,$(wildcard $(PDFCRAFT_OPENCV_LIBS)/*.a)) \
    -Wl,--end-group -lz -ldl -lm -llog
PDFCRAFT_OPENCV_FLAGS := -std=c++17 -fexceptions -frtti -ffp-contract=off -DPDFCRAFT_PUBLIC_OPENCV \
    -ffunction-sections -fdata-sections -I$(PDFCRAFT_OPENCV_DIR)/include

include $(CLEAR_VARS)
LOCAL_MODULE := folio_pro_cpu
LOCAL_SRC_FILES := pro/pro_pixels.cpp pro/border_pixels.cpp pro/book_dewarp.cpp \
    pro/curve_outline.cpp pro/page_prewarp.cpp pro/page_warp.cpp pro/page_background.cpp \
    pro/shadow_regions.cpp pro/shadow_render.cpp
LOCAL_CPPFLAGS := $(PDFCRAFT_OPENCV_FLAGS)
LOCAL_LDFLAGS := -Wl,--gc-sections
LOCAL_LDLIBS := -ljnigraphics $(PDFCRAFT_OPENCV_LINK)
include $(BUILD_SHARED_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := pdfcraft_page_warp
LOCAL_SRC_FILES := pro/unfilled_page_warp.cpp pro/page_warp.cpp pro/page_background.cpp
LOCAL_CPPFLAGS := $(PDFCRAFT_OPENCV_FLAGS)
LOCAL_LDFLAGS := -Wl,--gc-sections
LOCAL_LDLIBS := -ljnigraphics $(PDFCRAFT_OPENCV_LINK)
include $(BUILD_SHARED_LIBRARY)
endif
endif
