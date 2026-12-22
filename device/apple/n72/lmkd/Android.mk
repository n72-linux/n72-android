LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_SRC_FILES := n72_lmkd.c
LOCAL_SHARED_LIBRARIES := libcutils
LOCAL_MODULE := n72-lmkd
LOCAL_MODULE_TAGS := optional
include $(BUILD_EXECUTABLE)
