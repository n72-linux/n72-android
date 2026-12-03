#ifndef N72_HAL_NATIVE_WINDOW_H
#define N72_HAL_NATIVE_WINDOW_H

#include <stdint.h>

typedef struct native_handle {
	int version;
	int numFds;
	int numInts;
	int data[0];
} native_handle_t;

typedef const native_handle_t *buffer_handle_t;

enum {
	HAL_PIXEL_FORMAT_RGBA_8888 = 1,
	HAL_PIXEL_FORMAT_RGBX_8888 = 2,
	HAL_PIXEL_FORMAT_RGB_888   = 3,
	HAL_PIXEL_FORMAT_RGB_565   = 4,
	HAL_PIXEL_FORMAT_BGRA_8888 = 5,
};

struct android_native_buffer_t {
	int width;
	int height;
	int stride;
	int format;
	int usage;
	buffer_handle_t handle;
	void *reserved_proc[8];
};

struct ANativeWindow {
	uint32_t flags;
	int minSwapInterval;
	int maxSwapInterval;
	float xdpi;
	float ydpi;
	int (*setSwapInterval)(struct ANativeWindow *window, int interval);
	int (*dequeueBuffer)(struct ANativeWindow *window,
			     struct android_native_buffer_t **buffer);
	int (*lockBuffer)(struct ANativeWindow *window,
			  struct android_native_buffer_t *buffer);
	int (*queueBuffer)(struct ANativeWindow *window,
			   struct android_native_buffer_t *buffer);
	int (*query)(const struct ANativeWindow *window, int what, int *value);
};

#endif
