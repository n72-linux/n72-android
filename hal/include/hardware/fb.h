#ifndef N72_HAL_FB_H
#define N72_HAL_FB_H

#include <hardware/hardware.h>
#include <hardware/native_window.h>

struct framebuffer_device_t {
	struct hw_device_t common;
	const uint32_t flags;
	const uint32_t width;
	const uint32_t height;
	const int stride;
	const int format;
	const float xdpi;
	const float ydpi;
	const float fps;
	const int minSwapInterval;
	const int maxSwapInterval;
	int (*setSwapInterval)(struct framebuffer_device_t *window, int interval);
	int (*setUpdateRect)(struct framebuffer_device_t *window, int l, int t, int w, int h);
	int (*post)(struct framebuffer_device_t *dev, buffer_handle_t buffer);
	int (*compositionComplete)(struct framebuffer_device_t *dev);
};

#endif
