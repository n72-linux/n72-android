LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_PRELINK_MODULE := false
LOCAL_MODULE_PATH := $(TARGET_OUT_SHARED_LIBRARIES)/egl
LOCAL_MODULE := libGLES_n72
LOCAL_ARM_MODE := arm
LOCAL_MODULE_TAGS := optional

LOCAL_C_INCLUDES := \
	$(LOCAL_PATH)/include \
	$(LOCAL_PATH)/src \
	$(LOCAL_PATH)/android \
	$(LOCAL_PATH)/../include \
	$(LOCAL_PATH)/../gralloc \
	frameworks/base/include \
	frameworks/base/native/include \
	frameworks/base/opengl/include

LOCAL_CFLAGS := \
	-std=gnu99 \
	-O3 \
	-fomit-frame-pointer \
	-fno-stack-protector \
	-ffunction-sections \
	-fdata-sections \
	-D__ANDROID__ \
	-D__user= \
	-DGL_GLEXT_PROTOTYPES \
	-DEGL_EGLEXT_PROTOTYPES \
	-DLOG_TAG=\"libGLES_n72\" \
	-Wno-unused-parameter \
	-include $(LOCAL_PATH)/android/n72_android_compat.h

LOCAL_SRC_FILES := \
	src/gl_state.c \
	src/gl_matrix.c \
	src/gl_light.c \
	src/gl_array.c \
	src/gl_draw.c \
	src/gl_vgp.c \
	src/gl_texture.c \
	src/gl_fbo.c \
	src/be_mbx.c \
	src/be_mbx_tnl.c \
	src/mbxmem.c \
	src/egl.c \
	src/egl_plat_mbx.c \
	src/tex_blocks_arm.S \
	android/egl_android.c

LOCAL_SHARED_LIBRARIES := libcutils liblog libhardware
LOCAL_LDLIBS := -lm

include $(BUILD_SHARED_LIBRARY)
