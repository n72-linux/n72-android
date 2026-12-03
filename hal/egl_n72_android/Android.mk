LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := libGLES_n72_shim
LOCAL_SRC_FILES := egl_android_shim.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)/../include $(LOCAL_PATH)/../../../n72-gles/include
LOCAL_SHARED_LIBRARIES := libEGL_n72 libGLESv1_CM_n72
include $(BUILD_SHARED_LIBRARY)
