LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_PRELINK_MODULE := false
LOCAL_MODULE_PATH := $(TARGET_OUT_SHARED_LIBRARIES)/hw
LOCAL_MODULE := sensors.n72
LOCAL_ARM_MODE := arm
LOCAL_MODULE_TAGS := optional
LOCAL_CFLAGS := -Wall -Wextra -Wno-unused-parameter
LOCAL_SRC_FILES := sensors_n72.c
LOCAL_SHARED_LIBRARIES := liblog libcutils
include $(BUILD_SHARED_LIBRARY)
