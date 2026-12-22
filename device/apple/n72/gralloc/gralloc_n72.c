/*
 * gralloc_n72.c - Android 2.3 (Gingerbread) gralloc HAL for iPod touch 2G (N72)
 *
 * Allocates buffers as Apple MBX GEM objects shared across processes via
 * DRM PRIME DMA-buf fds (falling back to ashmem if renderD* is unavailable),
 * syncs ARM1176 non-aliasing D-cache via DRM_IOCTL_APPLE_MBX_GEM_SYNC, and
 * presents HW_FB surfaces via DRM KMS page flips on n72-clcd (/dev/dri/card0)
 * with /dev/graphics/fb0 copy/swizzle fallback.
 */

#include <errno.h>
#include <fcntl.h>
#ifndef O_CLOEXEC
#define O_CLOEXEC 02000000
#endif
#include <linux/fb.h>
#include <poll.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cutils/ashmem.h>
#include <cutils/log.h>
#include <cutils/properties.h>
#include <hardware/gralloc.h>
#include <drm/drm.h>
#include <drm/drm_fourcc.h>
#include <drm/drm_mode.h>
#include <drm/apple_mbx_drm.h>
#include "gralloc_priv.h"

#define N72_KMS_MAX_FBS 8

struct n72_kms_fb_entry {
	uint32_t prime_key;
	uint32_t fb_id;
};

struct n72_fb_context {
	struct framebuffer_device_t device;
	int fb_fd;
	void *fb_map;
	void *shadow_fb;
	int shadow_valid;
	size_t fb_size;
	struct fb_var_screeninfo vi;
	struct fb_fix_screeninfo fi;
	/* DRM KMS (/dev/dri/card0, driver n72-clcd) */
	int kms_fd;
	uint32_t crtc_id;
	uint32_t conn_id;
	struct drm_mode_modeinfo mode;
	int mode_set;
	int flip_pending;
	struct n72_kms_fb_entry fb_cache[N72_KMS_MAX_FBS];
};

static pthread_mutex_t g_mbx_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_mbx_fd = -1;

static int bpp_for_format(int format);

#define N72_LOCK_RANGE_SLOTS 16
struct n72_lock_range {
	const struct n72_private_handle_t *hnd;
	uint32_t off;
	uint32_t len;
};
static pthread_mutex_t g_lock_range_mtx = PTHREAD_MUTEX_INITIALIZER;
static struct n72_lock_range g_lock_ranges[N72_LOCK_RANGE_SLOTS];

static void record_lock_range(const struct n72_private_handle_t *hnd, int t, int h)
{
	uint32_t off, len;
	int bpp, stride_bytes, i, free_slot = -1;

	if (!hnd || h <= 0 || t < 0 || t + h > hnd->height || h >= hnd->height) {
		pthread_mutex_lock(&g_lock_range_mtx);
		for (i = 0; i < N72_LOCK_RANGE_SLOTS; i++) {
			if (g_lock_ranges[i].hnd == hnd)
				g_lock_ranges[i].hnd = NULL;
		}
		pthread_mutex_unlock(&g_lock_range_mtx);
		return;
	}
	bpp = bpp_for_format(hnd->format);
	stride_bytes = hnd->stride_px * bpp;
	if (stride_bytes <= 0)
		return;
	off = (uint32_t)hnd->offset + (uint32_t)t * (uint32_t)stride_bytes;
	len = (uint32_t)h * (uint32_t)stride_bytes;
	if (off >= (uint32_t)hnd->size)
		return;
	if (off + len > (uint32_t)hnd->size)
		len = (uint32_t)hnd->size - off;

	pthread_mutex_lock(&g_lock_range_mtx);
	for (i = 0; i < N72_LOCK_RANGE_SLOTS; i++) {
		if (g_lock_ranges[i].hnd == hnd) {
			g_lock_ranges[i].off = off;
			g_lock_ranges[i].len = len;
			pthread_mutex_unlock(&g_lock_range_mtx);
			return;
		}
		if (g_lock_ranges[i].hnd == NULL && free_slot < 0)
			free_slot = i;
	}
	if (free_slot >= 0) {
		g_lock_ranges[free_slot].hnd = hnd;
		g_lock_ranges[free_slot].off = off;
		g_lock_ranges[free_slot].len = len;
	}
	pthread_mutex_unlock(&g_lock_range_mtx);
}

static int take_lock_range(const struct n72_private_handle_t *hnd, uint32_t *off, uint32_t *len)
{
	int i;

	pthread_mutex_lock(&g_lock_range_mtx);
	for (i = 0; i < N72_LOCK_RANGE_SLOTS; i++) {
		if (g_lock_ranges[i].hnd == hnd) {
			*off = g_lock_ranges[i].off;
			*len = g_lock_ranges[i].len;
			g_lock_ranges[i].hnd = NULL;
			pthread_mutex_unlock(&g_lock_range_mtx);
			return 1;
		}
	}
	pthread_mutex_unlock(&g_lock_range_mtx);
	return 0;
}

static int mbx_is_apple_mbx(int fd)
{
	char name[16] = "";
	struct drm_version v;

	if (fd < 0)
		return 0;
	memset(&v, 0, sizeof(v));
	v.name = name;
	v.name_len = sizeof(name) - 1;
	return ioctl(fd, DRM_IOCTL_VERSION, &v) == 0 && strcmp(name, "apple-mbx") == 0;
}

static int n72_get_mbx_fd(void)
{
	int fd, i;

	pthread_mutex_lock(&g_mbx_lock);
	if (g_mbx_fd >= 0) {
		fd = g_mbx_fd;
		pthread_mutex_unlock(&g_mbx_lock);
		return fd;
	}
	for (i = 128; i < 136; i++) {
		char path[32];
		snprintf(path, sizeof(path), "/dev/dri/renderD%d", i);
		fd = open(path, O_RDWR | O_CLOEXEC);
		if (fd < 0)
			continue;
		if (mbx_is_apple_mbx(fd)) {
			g_mbx_fd = fd;
			LOGI("Opened MBX render node %s (fd=%d)", path, fd);
			pthread_mutex_unlock(&g_mbx_lock);
			return fd;
		}
		close(fd);
	}
	pthread_mutex_unlock(&g_mbx_lock);
	return -1;
}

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

static int n72_gralloc_ensure_mapped(struct n72_private_handle_t *hnd)
{
	void *p;

	if (hnd->cpu_base)
		return 0;
	if (hnd->fd < 0)
		return -EINVAL;
	p = mmap(NULL, (size_t)hnd->size, PROT_READ | PROT_WRITE, MAP_SHARED, hnd->fd, 0);
	if (p == MAP_FAILED)
		return -errno;
	hnd->cpu_base = p;
	return 0;
}

static void n72_gem_sync(int mbx_fd, uint32_t handle, uint32_t op, uint32_t offset, uint32_t size)
{
	struct drm_apple_mbx_gem_sync g;

	if (mbx_fd < 0 || !handle || size == 0)
		return;
	memset(&g, 0, sizeof(g));
	g.handle = handle;
	g.op = op;
	g.offset = offset;
	g.size = size;
	ioctl(mbx_fd, DRM_IOCTL_APPLE_MBX_GEM_SYNC, &g);
}

static int n72_gralloc_register_buffer(struct gralloc_module_t const *module,
				       buffer_handle_t handle)
{
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)handle;
	(void)module;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;

	/* cpu_base and handle belonged to the exporting process */
	hnd->cpu_base = NULL;
	hnd->mbx_handle = 0;
	hnd->gpu_addr = 0;

	if ((hnd->flags & N72_BUF_FLAG_MBX) && hnd->fd >= 0) {
		int mfd = n72_get_mbx_fd();
		if (mfd >= 0) {
			struct drm_prime_handle ph;
			memset(&ph, 0, sizeof(ph));
			ph.fd = hnd->fd;
			if (ioctl(mfd, DRM_IOCTL_PRIME_FD_TO_HANDLE, &ph) == 0) {
				struct drm_apple_mbx_gem_info gi;
				hnd->mbx_handle = ph.handle;
				memset(&gi, 0, sizeof(gi));
				gi.handle = ph.handle;
				if (ioctl(mfd, DRM_IOCTL_APPLE_MBX_GEM_INFO, &gi) == 0)
					hnd->gpu_addr = gi.gpu_addr;
			} else {
				LOGW("PRIME_FD_TO_HANDLE failed on registerBuffer: %s", strerror(errno));
			}
		}
	}
	return 0;
}

static int n72_gralloc_unregister_buffer(struct gralloc_module_t const *module,
					 buffer_handle_t handle)
{
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)handle;
	(void)module;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;
	if (hnd->cpu_base) {
		munmap(hnd->cpu_base, (size_t)hnd->size);
		hnd->cpu_base = NULL;
	}
	if ((hnd->flags & N72_BUF_FLAG_MBX) && hnd->mbx_handle) {
		int mfd = n72_get_mbx_fd();
		if (mfd >= 0) {
			struct drm_gem_close cl = { .handle = hnd->mbx_handle };
			ioctl(mfd, DRM_IOCTL_GEM_CLOSE, &cl);
		}
		hnd->mbx_handle = 0;
		hnd->gpu_addr = 0;
	}
	return 0;
}

static int n72_gralloc_lock(struct gralloc_module_t const *module,
			    buffer_handle_t handle, int usage,
			    int l, int t, int w, int h, void **vaddr)
{
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)handle;
	volatile struct n72_buf_meta *meta;
	int err;
	(void)module; (void)l; (void)w;

	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;

	err = n72_gralloc_ensure_mapped(hnd);
	if (err)
		return err;

	meta = n72_handle_meta(hnd);
	if ((hnd->flags & (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) ==
	    (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) {
		int mfd = n72_get_mbx_fd();
		if (meta) {
			n72_gem_sync(mfd, hnd->mbx_handle, MBX_SYNC_FLUSH,
				     (uint32_t)hnd->meta_off, sizeof(*meta));
		}
		if ((hnd->flags & N72_BUF_FLAG_GPU_WRITTEN) ||
		    (meta && meta->writer == N72_WRITER_GPU) ||
		    (usage & GRALLOC_USAGE_SW_READ_MASK)) {
			n72_gem_sync(mfd, hnd->mbx_handle, MBX_SYNC_FLUSH,
				     0, (uint32_t)hnd->meta_off + (uint32_t)sizeof(*meta));
		}
	}

	if (usage & GRALLOC_USAGE_SW_WRITE_MASK) {
		hnd->flags |= N72_BUF_FLAG_SW_WRITTEN;
		hnd->flags &= ~(N72_BUF_FLAG_GPU_WRITTEN | N72_BUF_FLAG_BGRA);
		if (meta)
			meta->writer = N72_WRITER_CPU;
		record_lock_range(hnd, t, h);
	}

	*vaddr = (uint8_t *)hnd->cpu_base + hnd->offset;
	return 0;
}

static int n72_gralloc_unlock(struct gralloc_module_t const *module,
			      buffer_handle_t handle)
{
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)handle;
	(void)module;

	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;

	if (hnd->flags & N72_BUF_FLAG_SW_WRITTEN) {
		volatile struct n72_buf_meta *meta = n72_handle_meta(hnd);
		uint32_t off = 0, len = 0;
		int partial = take_lock_range(hnd, &off, &len);
		if (meta) {
			meta->writer = N72_WRITER_CPU;
			meta->seq++;
		}
		if ((hnd->flags & (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) ==
		    (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) {
			int mfd = n72_get_mbx_fd();
			if (partial) {
				n72_gem_sync(mfd, hnd->mbx_handle, MBX_SYNC_CLEAN, off, len);
				if (meta) {
					n72_gem_sync(mfd, hnd->mbx_handle, MBX_SYNC_CLEAN,
						     (uint32_t)hnd->meta_off, (uint32_t)sizeof(*meta));
				}
			} else {
				n72_gem_sync(mfd, hnd->mbx_handle, MBX_SYNC_CLEAN,
					     0, (uint32_t)hnd->size);
			}
		}
		hnd->flags &= ~N72_BUF_FLAG_SW_WRITTEN;
	}
	return 0;
}

static int n72_gralloc_alloc(struct alloc_device_t *dev, int w, int h,
			     int format, int usage,
			     buffer_handle_t *pHandle, int *pStride)
{
	struct n72_private_handle_t *hnd;
	int bpp = bpp_for_format(format);
	int align_px = (bpp <= 2) ? 31 : 15; /* >= 64B byte stride for MBX TA */
	int stride_px = (w + align_px) & ~align_px;
	size_t pixel_bytes = (size_t)stride_px * (size_t)h * (size_t)bpp;
	size_t meta_off = (pixel_bytes + 63u) & ~63u;
	size_t aligned_size = (meta_off + sizeof(struct n72_buf_meta) + 4095u) & ~4095u;
	int fd = -1;
	int flags = (usage & GRALLOC_USAGE_HW_FB) ? N72_BUF_FLAG_FB : 0;
	uint32_t mbx_handle = 0, gpu_addr = 0;
	int mfd;
	(void)dev;

	if (w <= 0 || h <= 0)
		return -EINVAL;

	mfd = n72_get_mbx_fd();
	if (mfd >= 0) {
		struct drm_apple_mbx_gem_create c;
		uint32_t gem_flags = (usage & GRALLOC_USAGE_HW_FB)
			? APPLE_MBX_BO_CONTIG : APPLE_MBX_BO_CACHED;

		memset(&c, 0, sizeof(c));
		c.size = aligned_size;
		c.flags = gem_flags;
		if (ioctl(mfd, DRM_IOCTL_APPLE_MBX_GEM_CREATE, &c) == 0) {
			struct drm_prime_handle ph;
			memset(&ph, 0, sizeof(ph));
			ph.handle = c.handle;
			ph.flags = DRM_RDWR | DRM_CLOEXEC;
			if (ioctl(mfd, DRM_IOCTL_PRIME_HANDLE_TO_FD, &ph) == 0) {
				fd = ph.fd;
				mbx_handle = c.handle;
				gpu_addr = c.gpu_addr;
				flags |= N72_BUF_FLAG_MBX;
				if (gem_flags & APPLE_MBX_BO_CACHED)
					flags |= N72_BUF_FLAG_CACHED;
				if (gem_flags & APPLE_MBX_BO_CONTIG)
					flags |= N72_BUF_FLAG_CONTIG;
			} else {
				struct drm_gem_close cl = { .handle = c.handle };
				ioctl(mfd, DRM_IOCTL_GEM_CLOSE, &cl);
			}
		} else {
			LOGW("APPLE_MBX_GEM_CREATE(%zu, flags=0x%x) failed: %s; falling back to ashmem",
			     aligned_size, gem_flags, strerror(errno));
		}
	}

	if (fd < 0) {
		fd = ashmem_create_region("n72-gralloc", aligned_size);
		if (fd < 0)
			return -errno;
		flags |= N72_BUF_FLAG_ASHMEM;
	}

	hnd = calloc(1, sizeof(*hnd));
	if (!hnd) {
		if (mbx_handle && mfd >= 0) {
			struct drm_gem_close cl = { .handle = mbx_handle };
			ioctl(mfd, DRM_IOCTL_GEM_CLOSE, &cl);
		}
		close(fd);
		return -ENOMEM;
	}

	hnd->base.version = sizeof(native_handle_t);
	hnd->base.numFds = N72_HANDLE_NUM_FDS;
	hnd->base.numInts = N72_HANDLE_NUM_INTS;
	hnd->fd = fd;
	hnd->magic = N72_GRALLOC_MAGIC;
	hnd->flags = flags;
	hnd->size = (int)aligned_size;
	hnd->meta_off = (int)meta_off;
	hnd->gpu_addr = gpu_addr;
	hnd->mbx_handle = mbx_handle;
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
	if ((hnd->flags & N72_BUF_FLAG_MBX) && hnd->mbx_handle) {
		int mfd = n72_get_mbx_fd();
		if (mfd >= 0) {
			struct drm_gem_close cl = { .handle = hnd->mbx_handle };
			ioctl(mfd, DRM_IOCTL_GEM_CLOSE, &cl);
		}
	}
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

static uint32_t n72_kms_get_fb(struct n72_fb_context *ctx, struct n72_private_handle_t *hnd)
{
	struct drm_prime_handle ph;
	struct drm_mode_fb_cmd2 fc;
	struct drm_gem_close cl;
	int i, ret;

	for (i = 0; i < N72_KMS_MAX_FBS; i++) {
		if (ctx->fb_cache[i].fb_id && ctx->fb_cache[i].prime_key == hnd->mbx_handle)
			return ctx->fb_cache[i].fb_id;
	}

	memset(&ph, 0, sizeof(ph));
	ph.fd = hnd->fd;
	if (ioctl(ctx->kms_fd, DRM_IOCTL_PRIME_FD_TO_HANDLE, &ph) != 0)
		return 0;

	memset(&fc, 0, sizeof(fc));
	fc.width = (uint32_t)hnd->width;
	fc.height = (uint32_t)hnd->height;
	fc.pixel_format = DRM_FORMAT_XRGB8888;
	fc.handles[0] = ph.handle;
	fc.pitches[0] = (uint32_t)hnd->stride_px * 4u;
	ret = ioctl(ctx->kms_fd, DRM_IOCTL_MODE_ADDFB2, &fc);

	cl.handle = ph.handle;
	ioctl(ctx->kms_fd, DRM_IOCTL_GEM_CLOSE, &cl);
	if (ret != 0)
		return 0;

	for (i = 0; i < N72_KMS_MAX_FBS; i++) {
		if (!ctx->fb_cache[i].fb_id) {
			ctx->fb_cache[i].prime_key = hnd->mbx_handle;
			ctx->fb_cache[i].fb_id = fc.fb_id;
			break;
		}
	}
	return fc.fb_id;
}

static void n72_kms_wait_flip(struct n72_fb_context *ctx)
{
	struct pollfd pfd;
	char evbuf[256];
	int pr;

	if (!ctx->flip_pending || ctx->kms_fd < 0)
		return;
	pfd.fd = ctx->kms_fd;
	pfd.events = POLLIN;
	pr = poll(&pfd, 1, 200);
	if (pr > 0) {
		(void)read(ctx->kms_fd, evbuf, sizeof(evbuf));
		ctx->flip_pending = 0;
	} else if (pr == 0) {
		LOGW("n72_kms_wait_flip: vblank poll timeout");
	}
}

static void n72_kms_flip(struct n72_fb_context *ctx, uint32_t fb_id)
{
	static int s_kms_async = -1;

	if (s_kms_async < 0) {
		char prop[16] = "0";
		property_get("debug.n72.kms_async", prop, "0");
		s_kms_async = (prop[0] == '1') ? 1 : 0;
	}

	n72_kms_wait_flip(ctx);

	if (!ctx->mode_set) {
		struct drm_mode_crtc set;
		memset(&set, 0, sizeof(set));
		set.crtc_id = ctx->crtc_id;
		set.fb_id = fb_id;
		set.mode = ctx->mode;
		set.mode_valid = 1;
		set.set_connectors_ptr = (uintptr_t)&ctx->conn_id;
		set.count_connectors = 1;
		if (ioctl(ctx->kms_fd, DRM_IOCTL_MODE_SETCRTC, &set) == 0) {
			ctx->mode_set = 1;
			return;
		}
	}

	{
		struct drm_mode_crtc_page_flip pf;
		int tries;

		memset(&pf, 0, sizeof(pf));
		pf.crtc_id = ctx->crtc_id;
		pf.fb_id = fb_id;
		pf.flags = DRM_MODE_PAGE_FLIP_EVENT;

		for (tries = 0; tries < 10; tries++) {
			if (ioctl(ctx->kms_fd, DRM_IOCTL_MODE_PAGE_FLIP, &pf) == 0) {
				ctx->flip_pending = 1;
				if (!s_kms_async)
					n72_kms_wait_flip(ctx);
				return;
			}
			if (errno != EBUSY)
				break;
			usleep(1000);
		}
	}
}

static void n72_kms_init(struct n72_fb_context *ctx)
{
	struct drm_mode_card_res res;
	struct drm_mode_get_connector conn;
	struct drm_mode_modeinfo modes[4];
	uint32_t crtcs[2], conns[2], encs[2];
	int fd;

	ctx->kms_fd = -1;
	fd = open("/dev/dri/card0", O_RDWR | O_CLOEXEC);
	if (fd < 0)
		return;

	ioctl(fd, DRM_IOCTL_SET_MASTER, 0);
	memset(&res, 0, sizeof(res));
	res.crtc_id_ptr = (uintptr_t)crtcs;
	res.connector_id_ptr = (uintptr_t)conns;
	res.encoder_id_ptr = (uintptr_t)encs;
	res.count_crtcs = 2;
	res.count_connectors = 2;
	res.count_encoders = 2;
	if (ioctl(fd, DRM_IOCTL_MODE_GETRESOURCES, &res) != 0 ||
	    res.count_crtcs == 0 || res.count_connectors == 0) {
		close(fd);
		return;
	}

	memset(&conn, 0, sizeof(conn));
	conn.connector_id = conns[0];
	conn.modes_ptr = (uintptr_t)modes;
	conn.count_modes = 4;
	if (ioctl(fd, DRM_IOCTL_MODE_GETCONNECTOR, &conn) != 0 || conn.count_modes == 0) {
		close(fd);
		return;
	}

	ctx->kms_fd = fd;
	ctx->crtc_id = crtcs[0];
	ctx->conn_id = conns[0];
	ctx->mode = modes[0];
	LOGI("KMS page-flip initialized on /dev/dri/card0 (%ux%u)",
	     ctx->mode.hdisplay, ctx->mode.vdisplay);
}

static int n72_fb_post(struct framebuffer_device_t *dev, buffer_handle_t buffer)
{
	struct n72_fb_context *ctx = (struct n72_fb_context *)dev;
	struct n72_private_handle_t *hnd = (struct n72_private_handle_t *)buffer;
	int is_bgra;

	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;

	if (!hnd->cpu_base && hnd->fd >= 0)
		(void)n72_gralloc_ensure_mapped(hnd);

	is_bgra = (hnd->flags & N72_BUF_FLAG_BGRA) != 0;
	if (!is_bgra) {
		volatile struct n72_buf_meta *meta = n72_handle_meta(hnd);
		if (meta) {
			if ((hnd->flags & (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) ==
			    (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) {
				n72_gem_sync(n72_get_mbx_fd(), hnd->mbx_handle, MBX_SYNC_FLUSH,
					     (uint32_t)hnd->meta_off, sizeof(*meta));
			}
			if (meta->writer == N72_WRITER_GPU)
				is_bgra = 1;
		}
	}

	if (ctx->kms_fd >= 0 &&
	    (hnd->flags & N72_BUF_FLAG_MBX) &&
	    (hnd->flags & N72_BUF_FLAG_CONTIG) &&
	    is_bgra) {
		uint32_t fb_id = n72_kms_get_fb(ctx, hnd);
		if (fb_id) {
			static int s_kms_snap = -1;
			n72_kms_flip(ctx, fb_id);
			if (s_kms_snap < 0) {
				char prop[16] = "0";
				property_get("debug.n72.kms_snap", prop, "0");
				s_kms_snap = (prop[0] == '1') ? 1 : 0;
			}
			if (s_kms_snap && access("/dev/.kms_snap_req", F_OK) == 0 && hnd->cpu_base) {
				int sfd = open("/data/local/tmp/kms_snap.raw",
					       O_WRONLY | O_CREAT | O_TRUNC, 0644);
				if (sfd >= 0) {
					size_t bytes = (size_t)hnd->stride_px * 4u * (size_t)hnd->height;
					(void)write(sfd, hnd->cpu_base, bytes);
					close(sfd);
				}
				unlink("/dev/.kms_snap_req");
			}
			return 0;
		}
	}

	if (hnd->cpu_base && ctx->fb_map) {
		const void *src = hnd->cpu_base;
		size_t row_bytes = ctx->fi.line_length;
		size_t total_bytes = row_bytes * ctx->vi.yres;
		size_t rows = ctx->vi.yres;

		if (total_bytes > (size_t)hnd->size) {
			total_bytes = (size_t)hnd->size;
			rows = (row_bytes > 0) ? (total_bytes / row_bytes) : 0;
		}
		if (is_bgra) {
			memcpy(ctx->fb_map, src, total_bytes);
		} else if (ctx->vi.bits_per_pixel == 32 &&
			   ctx->vi.red.offset == 16 &&
			   ctx->vi.blue.offset == 0 &&
			   row_bytes > 0 &&
			   (((unsigned long)src | (unsigned long)ctx->fb_map | row_bytes) & 3UL) == 0) {
			size_t px_per_row = row_bytes >> 2;
			const uint8_t *srow = (const uint8_t *)src;
			uint8_t *drow = (uint8_t *)ctx->fb_map;
			uint8_t *shrow = (uint8_t *)ctx->shadow_fb;
			size_t y;
			for (y = 0; y < rows; y++, srow += row_bytes, drow += row_bytes) {
				const uint32_t *s32;
				uint32_t *d32;
				size_t x = 0;
				if (shrow && ctx->shadow_valid &&
				    memcmp(srow, shrow + y * row_bytes, row_bytes) == 0) {
					continue;
				}
				if (shrow)
					memcpy(shrow + y * row_bytes, srow, row_bytes);
				s32 = (const uint32_t *)srow;
				d32 = (uint32_t *)drow;
				for (; x + 3 < px_per_row; x += 4) {
					uint32_t p0 = s32[x];
					uint32_t p1 = s32[x + 1];
					uint32_t p2 = s32[x + 2];
					uint32_t p3 = s32[x + 3];
					d32[x]     = (p0 & 0xFF00FF00u) | ((p0 & 0x00FF0000u) >> 16) | ((p0 & 0x000000FFu) << 16);
					d32[x + 1] = (p1 & 0xFF00FF00u) | ((p1 & 0x00FF0000u) >> 16) | ((p1 & 0x000000FFu) << 16);
					d32[x + 2] = (p2 & 0xFF00FF00u) | ((p2 & 0x00FF0000u) >> 16) | ((p2 & 0x000000FFu) << 16);
					d32[x + 3] = (p3 & 0xFF00FF00u) | ((p3 & 0x00FF0000u) >> 16) | ((p3 & 0x000000FFu) << 16);
				}
				for (; x < px_per_row; x++) {
					uint32_t px = s32[x];
					d32[x] = (px & 0xFF00FF00u) | ((px & 0x00FF0000u) >> 16) | ((px & 0x000000FFu) << 16);
				}
			}
			if (shrow)
				ctx->shadow_valid = 1;
		} else {
			memcpy(ctx->fb_map, src, total_bytes);
		}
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
	int i;

	if (ctx->kms_fd >= 0) {
		n72_kms_wait_flip(ctx);
		for (i = 0; i < N72_KMS_MAX_FBS; i++) {
			if (ctx->fb_cache[i].fb_id)
				ioctl(ctx->kms_fd, DRM_IOCTL_MODE_RMFB, &ctx->fb_cache[i].fb_id);
		}
		close(ctx->kms_fd);
	}
	if (ctx->shadow_fb)
		free(ctx->shadow_fb);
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
		ctx->kms_fd = -1;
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
		ctx->shadow_fb = malloc((size_t)ctx->fi.line_length * (size_t)ctx->vi.yres);
		ctx->shadow_valid = 0;
		n72_kms_init(ctx);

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
		.name = "Apple N72 Gralloc Module (MBX PRIME + KMS)",
		.author = "n72-linux",
		.methods = &n72_gralloc_methods,
	},
	.registerBuffer = n72_gralloc_register_buffer,
	.unregisterBuffer = n72_gralloc_unregister_buffer,
	.lock = n72_gralloc_lock,
	.unlock = n72_gralloc_unlock,
};
