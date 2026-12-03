LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := gralloc.n72
LOCAL_MODULE_RELATIVE_PATH := hw
LOCAL_SRC_FILES := gralloc_n72.c
LOCAL_SHARED_LIBRARIES := libcutils
include $(BUILD_SHARED_LIBRARY)
