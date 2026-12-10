LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_PRELINK_MODULE := false
LOCAL_MODULE := libn72hwui
LOCAL_ARM_MODE := arm
LOCAL_MODULE_TAGS := optional

LOCAL_C_INCLUDES := \
	$(LOCAL_PATH) \
	external/skia/include/core \
	external/skia/include/effects \
	external/skia/include/utils \
	external/skia/src/core \
	frameworks/base/opengl/include

LOCAL_CFLAGS := \
	-O3 \
	-ffast-math \
	-DLOG_TAG=\"n72-hwui\" \
	-Wno-unused-parameter

LOCAL_SRC_FILES := \
	n72_hwui_batch.cpp \
	n72_hwui_atlas.cpp \
	n72_hwui_canvas.cpp

LOCAL_SHARED_LIBRARIES := \
	libskia \
	libGLESv1_CM \
	libEGL \
	liblog \
	libcutils

include $(BUILD_SHARED_LIBRARY)
