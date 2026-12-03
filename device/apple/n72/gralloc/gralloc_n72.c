/*
 * gralloc_n72.c - Android 2.3 (Gingerbread) gralloc HAL for iPod touch 2G (N72)
 *
 * Framebuffer device: /dev/fb0 or /dev/graphics/fb0 (320x480)
 * Buffer allocator:   cutils ashmem_create_region (64-byte stride aligned)
 */

#include <errno.h>
#include <fcntl.h>
#include <linux/fb.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cutils/ashmem.h>
#include <cutils/log.h>
#include <hardware/gralloc.h>
#include "gralloc_priv.h"

struct n72_fb_context {
	struct framebuffer_device_t device;
	int fb_fd;
	void *fb_map;
	size_t fb_size;
	struct fb_var_screeninfo vi;
	struct fb_fix_screeninfo fi;
};

static int bpp_for_format(int format)
{
	switch (format) {
	case HAL_PIXEL_FORMAT_RGB_565:
		return 2;
	case HAL_PIXEL_FORMAT_RGB_888:
		return 3;
	case HAL_PIXEL_FORMAT_RGBA_8888:
	case HAL_PIXEL_FORMAT_RGBX_8888:
	case HAL_PIXEL_FORMAT_BGRA_8888:
	default:
		return 4;
	}
}

static int n72_gralloc_register_buffer(struct gralloc_module_t const *module,
				       buffer_handle_t handle)
{
	const struct n72_private_handle_t *hnd = (const struct n72_private_handle_t *)handle;
	(void)module;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;
	return 0;
}

static int n72_gralloc_unregister_buffer(struct gralloc_module_t const *module,
					 buffer_handle_t handle)
{
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)handle;
	(void)module;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;
	if (hnd->cpu_base && !(hnd->flags & N72_BUF_FLAG_FB)) {
		munmap(hnd->cpu_base, (size_t)hnd->size);
		hnd->cpu_base = NULL;
	}
	return 0;
}

static int n72_gralloc_lock(struct gralloc_module_t const *module,
			    buffer_handle_t handle, int usage,
			    int l, int t, int w, int h, void **vaddr)
{
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)handle;
	(void)module; (void)usage; (void)l; (void)t; (void)w; (void)h;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;
	if (!hnd->cpu_base && hnd->fd >= 0) {
		void *p = mmap(NULL, (size_t)hnd->size, PROT_READ | PROT_WRITE,
			       MAP_SHARED, hnd->fd, 0);
		if (p == MAP_FAILED)
			return -errno;
		hnd->cpu_base = p;
	}
	*vaddr = (uint8_t *)hnd->cpu_base + hnd->offset;
	return 0;
}

static int n72_gralloc_unlock(struct gralloc_module_t const *module,
			      buffer_handle_t handle)
{
	(void)module; (void)handle;
	return 0;
}

static int n72_gralloc_alloc(struct alloc_device_t *dev, int w, int h,
			     int format, int usage,
			     buffer_handle_t *pHandle, int *pStride)
{
	struct n72_private_handle_t *hnd;
	int bpp = bpp_for_format(format);
	int stride_px = (w + 15) & ~15; /* 16-pixel alignment = 64B at 32bpp */
	size_t size = (size_t)stride_px * (size_t)h * (size_t)bpp;
	size_t aligned_size = (size + 4095u) & ~4095u;
	int fd;
	(void)dev;

	fd = ashmem_create_region("n72-gralloc", aligned_size);
	if (fd < 0)
		return -errno;

	hnd = calloc(1, sizeof(*hnd));
	if (!hnd) {
		close(fd);
		return -ENOMEM;
	}

	hnd->base.version = sizeof(native_handle_t);
	hnd->base.numFds = N72_HANDLE_NUM_FDS;
	hnd->base.numInts = N72_HANDLE_NUM_INTS;
	hnd->fd = fd;
	hnd->magic = N72_GRALLOC_MAGIC;
	hnd->flags = N72_BUF_FLAG_ASHMEM | ((usage & GRALLOC_USAGE_HW_FB) ? N72_BUF_FLAG_FB : 0);
	hnd->size = (int)aligned_size;
	hnd->width = w;
	hnd->height = h;
	hnd->stride_px = stride_px;
	hnd->format = format;

	*pHandle = &hnd->base;
	*pStride = stride_px;
	return 0;
}

static int n72_gralloc_free(struct alloc_device_t *dev, buffer_handle_t handle)
{
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)handle;
	(void)dev;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;
	if (hnd->cpu_base)
		munmap(hnd->cpu_base, (size_t)hnd->size);
	if (hnd->fd >= 0)
		close(hnd->fd);
	free(hnd);
	return 0;
}

static int n72_alloc_close(struct hw_device_t *device)
{
	free(device);
	return 0;
}

static int n72_fb_post(struct framebuffer_device_t *dev, buffer_handle_t buffer)
{
	struct n72_fb_context *ctx = (struct n72_fb_context *)dev;
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)buffer;

	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;

	if ((hnd->flags & N72_BUF_FLAG_ASHMEM) || !(hnd->flags & N72_BUF_FLAG_FB) || !hnd->cpu_base) {
		void *src = hnd->cpu_base;
		int unmap_src = 0;
		if (!src && hnd->fd >= 0) {
			src = mmap(NULL, (size_t)hnd->size, PROT_READ, MAP_SHARED, hnd->fd, 0);
			if (src == MAP_FAILED)
				return -errno;
			unmap_src = 1;
		}
		if (src && ctx->fb_map) {
			size_t copy_bytes = ctx->fi.line_length * ctx->vi.yres;
			if (copy_bytes > (size_t)hnd->size)
				copy_bytes = (size_t)hnd->size;
			if (ctx->vi.bits_per_pixel == 32 &&
			    ctx->vi.red.offset == 16 &&
			    ctx->vi.blue.offset == 0 &&
			    (((unsigned long)src | (unsigned long)ctx->fb_map | copy_bytes) & 3UL) == 0) {
				const uint32_t *s32 = (const uint32_t *)src;
				uint32_t *d32 = (uint32_t *)ctx->fb_map;
				size_t n = copy_bytes >> 2;
				size_t i;
				for (i = 0; i < n; i++) {
					uint32_t px = s32[i];
					d32[i] = (px & 0xFF00FF00u) |
						 ((px & 0x00FF0000u) >> 16) |
						 ((px & 0x000000FFu) << 16);
				}
			} else {
				memcpy(ctx->fb_map, src, copy_bytes);
			}
		}
		if (unmap_src)
			munmap(src, (size_t)hnd->size);
	} else {
		ctx->vi.yoffset = (uint32_t)(hnd->offset / ctx->fi.line_length);
		ioctl(ctx->fb_fd, FBIOPAN_DISPLAY, &ctx->vi);
	}
	return 0;
}

static int n72_fb_set_swap_interval(struct framebuffer_device_t *window, int interval)
{
	(void)window; (void)interval;
	return 0;
}

static int n72_fb_close(struct hw_device_t *device)
{
	struct n72_fb_context *ctx = (struct n72_fb_context *)device;
	if (ctx->fb_map && ctx->fb_map != MAP_FAILED)
		munmap(ctx->fb_map, ctx->fb_size);
	if (ctx->fb_fd >= 0)
		close(ctx->fb_fd);
	free(ctx);
	return 0;
}

static int n72_gralloc_device_open(const struct hw_module_t *module,
				   const char *name, struct hw_device_t **device)
{
	if (strcmp(name, GRALLOC_HARDWARE_GPU0) == 0) {
		struct alloc_device_t *dev = calloc(1, sizeof(*dev));
		if (!dev)
			return -ENOMEM;
		dev->common.tag = HARDWARE_DEVICE_TAG;
		dev->common.version = 0;
		dev->common.module = (struct hw_module_t *)module;
		dev->common.close = n72_alloc_close;
		dev->alloc = n72_gralloc_alloc;
		dev->free = n72_gralloc_free;
		*device = &dev->common;
		return 0;
	}

	if (strcmp(name, GRALLOC_HARDWARE_FB0) == 0) {
		struct n72_fb_context *ctx = calloc(1, sizeof(*ctx));
		int fd;
		if (!ctx)
			return -ENOMEM;
		fd = open("/dev/graphics/fb0", O_RDWR);
		if (fd < 0)
			fd = open("/dev/fb0", O_RDWR);
		if (fd < 0) {
			int err = -errno;
			free(ctx);
			return err;
		}
		if (ioctl(fd, FBIOGET_VSCREENINFO, &ctx->vi) < 0 ||
		    ioctl(fd, FBIOGET_FSCREENINFO, &ctx->fi) < 0) {
			int err = -errno;
			close(fd);
			free(ctx);
			return err;
		}
		ctx->fb_fd = fd;
		ctx->fb_size = ctx->fi.smem_len;
		ctx->fb_map = mmap(NULL, ctx->fb_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
		if (ctx->fb_map == MAP_FAILED) {
			int err = -errno;
			close(fd);
			free(ctx);
			return err;
		}

		ctx->device.common.tag = HARDWARE_DEVICE_TAG;
		ctx->device.common.version = 0;
		ctx->device.common.module = (struct hw_module_t *)module;
		ctx->device.common.close = n72_fb_close;
		*(uint32_t *)&ctx->device.width = ctx->vi.xres;
		*(uint32_t *)&ctx->device.height = ctx->vi.yres;
		*(int *)&ctx->device.stride = (int)(ctx->fi.line_length / (ctx->vi.bits_per_pixel / 8));
		*(int *)&ctx->device.format = (ctx->vi.bits_per_pixel == 16)
			? HAL_PIXEL_FORMAT_RGB_565 : HAL_PIXEL_FORMAT_RGBX_8888;
		*(float *)&ctx->device.xdpi = 163.0f;
		*(float *)&ctx->device.ydpi = 163.0f;
		*(float *)&ctx->device.fps = 60.0f;
		*(int *)&ctx->device.minSwapInterval = 1;
		*(int *)&ctx->device.maxSwapInterval = 1;
		ctx->device.setSwapInterval = n72_fb_set_swap_interval;
		ctx->device.post = n72_fb_post;

		*device = &ctx->device.common;
		return 0;
	}
	return -EINVAL;
}

static struct hw_module_methods_t n72_gralloc_methods = {
	.open = n72_gralloc_device_open,
};

struct gralloc_module_t HAL_MODULE_INFO_SYM = {
	.common = {
		.tag = HARDWARE_MODULE_TAG,
		.version_major = 1,
		.version_minor = 0,
		.id = GRALLOC_HARDWARE_MODULE_ID,
		.name = "Apple N72 Gralloc Module",
		.author = "n72-linux",
		.methods = &n72_gralloc_methods,
	},
	.registerBuffer = n72_gralloc_register_buffer,
	.unregisterBuffer = n72_gralloc_unregister_buffer,
	.lock = n72_gralloc_lock,
	.unlock = n72_gralloc_unlock,
};
