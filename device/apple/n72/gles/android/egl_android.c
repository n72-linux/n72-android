/* SPDX-License-Identifier: MIT */
/*
 * egl_android.c - Android 2.3 (Gingerbread) Bionic TLS, ANativeWindow,
 * EGL_KHR_image_base / EGL_ANDROID_image_native_buffer, and
 * GL_OES_EGL_image implementation for n72-gles on PowerVR MBX Lite.
 */

#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cutils/log.h>
#include <cutils/properties.h>
#include <hardware/gralloc.h>
#include <ui/android_native_buffer.h>
#include <ui/egl/android_natives.h>
#include <drm/drm.h>
#include <drm/apple_mbx_drm.h>

#include "gralloc_priv.h"
#include "egl_plat.h"
#include "gl_context.h"
#include "n72mbxmem.h"
#include "egl_android.h"

/* ----------------------------------------------------- Bionic pthread TLS */

static pthread_key_t g_tls_key;
static pthread_once_t g_tls_once = PTHREAD_ONCE_INIT;

static void tls_destructor(void *ptr)
{
	struct n72_tls_state *st = (struct n72_tls_state *)ptr;
	if (!st)
		return;
	if (st->f_tls_null_ctx) {
		if (st->f_tls_null_init) {
			struct gl_context *nc = (struct gl_context *)st->f_tls_null_ctx;
			if (nc->sh)
				gl_context_destroy(nc);
		}
		free(st->f_tls_null_ctx);
	}
	free(st);
}

static void tls_init_key(void)
{
	pthread_key_create(&g_tls_key, tls_destructor);
}

struct n72_tls_state *n72_tls_get(void)
{
	struct n72_tls_state *st;

	pthread_once(&g_tls_once, tls_init_key);
	st = (struct n72_tls_state *)pthread_getspecific(g_tls_key);
	if (!st) {
		st = (struct n72_tls_state *)calloc(1, sizeof(*st));
		if (st) {
			void *fb = n72_fallback_ctx_ptr();
			st->f_gl_cur = fb;
			st->f_gl_cur_int = fb;
			st->f_egl_error = EGL_SUCCESS;
			pthread_setspecific(g_tls_key, st);
		}
	}
	return st;
}

void *n72_tls_ensure_null(void)
{
	struct n72_tls_state *st = n72_tls_get();
	if (st && !st->f_tls_null_ctx)
		st->f_tls_null_ctx = calloc(1, sizeof(struct gl_context));
	return st ? st->f_tls_null_ctx : n72_fallback_ctx_ptr();
}

/* ------------------------------ minimal mirror of egl.c internal headers */

#define N72_WIN_SLOTS 8

struct n72_win_slot {
	struct android_native_buffer_t *abuf;
	int fd;
	int size;
	uint32_t mbx_handle;
	uint32_t gpu_addr;
	void *cpu_map;
};

struct n72_android_win_priv {
	struct egl_display *dpy;
	struct ANativeWindow *win;
	struct android_native_buffer_t *cur_abuf;
	struct n72_win_slot slots[N72_WIN_SLOTS];
};

/*
 * Keep struct layout visibility clean by calling back via offsets/accessors
 * defined in egl.c, or inspect only the egl_surface fields we declare below.
 * Rather than duplicating egl_surface, declare an accessor in egl_android_glue.
 */
extern int n72_egl_is_valid_dpy(EGLDisplay d, struct egl_display **out_dp, int *out_fd);
extern void n72_egl_set_error(EGLint err);
extern struct gl_context *n72_egl_current_gl(void);
extern int n72_egl_surface_need_buffer(struct egl_surface *s);
extern void n72_egl_surface_set_need_buffer(struct egl_surface *s, int need);
extern struct be_target *n72_egl_surface_target(struct egl_surface *s);
extern int n72_egl_surface_preserved(struct egl_surface *s, struct be_target *dst);
extern struct gl_context *n72_egl_surface_ctx(struct egl_surface *s);
extern void *n72_egl_surface_win_priv(struct egl_surface *s);
extern void n72_egl_surface_set_win_priv(struct egl_surface *s, void *priv);
extern void n72_egl_bump_window_gen(void);
extern int n72_egl_surface_native_visual(struct egl_surface *s);
extern void n72_egl_surface_set_size(struct egl_surface *s, uint32_t w, uint32_t h);

static int gem_import_prime(int mbx_fd, int prime_fd, uint32_t *out_handle, uint32_t *out_gpu)
{
	struct drm_prime_handle ph;
	struct drm_apple_mbx_gem_info gi;
	struct drm_gem_close cl;

	if (mbx_fd < 0 || prime_fd < 0)
		return -EINVAL;
	memset(&ph, 0, sizeof(ph));
	ph.fd = prime_fd;
	if (ioctl(mbx_fd, DRM_IOCTL_PRIME_FD_TO_HANDLE, &ph) != 0)
		return -errno;

	memset(&gi, 0, sizeof(gi));
	gi.handle = ph.handle;
	if (ioctl(mbx_fd, DRM_IOCTL_APPLE_MBX_GEM_INFO, &gi) != 0 || !gi.gpu_addr) {
		cl.handle = ph.handle;
		ioctl(mbx_fd, DRM_IOCTL_GEM_CLOSE, &cl);
		return -EINVAL;
	}
	*out_handle = ph.handle;
	*out_gpu = gi.gpu_addr;
	return 0;
}

static void gem_sync_range(int mbx_fd, uint32_t handle, uint32_t op, uint32_t off, uint32_t size)
{
	struct drm_apple_mbx_gem_sync g;
	if (mbx_fd < 0 || !handle || size == 0)
		return;
	memset(&g, 0, sizeof(g));
	g.handle = handle;
	g.op = op;
	g.offset = off;
	g.size = size;
	ioctl(mbx_fd, DRM_IOCTL_APPLE_MBX_GEM_SYNC, &g);
}

static void slot_clear(int mbx_fd, struct n72_win_slot *sl)
{
	if (sl->cpu_map && sl->size > 0)
		munmap(sl->cpu_map, (size_t)sl->size);
	if (mbx_fd >= 0 && sl->mbx_handle) {
		struct drm_gem_close cl = { .handle = sl->mbx_handle };
		ioctl(mbx_fd, DRM_IOCTL_GEM_CLOSE, &cl);
	}
	memset(sl, 0, sizeof(*sl));
	sl->fd = -1;
}

static struct n72_win_slot *slot_for_buf(struct n72_android_win_priv *wp,
					 struct android_native_buffer_t *abuf,
					 const struct n72_private_handle_t *hnd)
{
	int mbx_fd = -1;
	struct n72_win_slot *free_sl = NULL;
	int i;

	n72_egl_is_valid_dpy((EGLDisplay)wp->dpy, NULL, &mbx_fd);
	if (mbx_fd < 0 || !(hnd->flags & N72_BUF_FLAG_MBX) || hnd->fd < 0)
		return NULL;

	for (i = 0; i < N72_WIN_SLOTS; i++) {
		struct n72_win_slot *sl = &wp->slots[i];
		if (sl->abuf == abuf && sl->mbx_handle) {
			if (sl->fd == hnd->fd && sl->size == hnd->size)
				return sl;
			slot_clear(mbx_fd, sl);
		}
		if (!sl->abuf && !free_sl)
			free_sl = sl;
	}
	if (!free_sl) {
		free_sl = &wp->slots[0];
		slot_clear(mbx_fd, free_sl);
	}

	if (gem_import_prime(mbx_fd, hnd->fd, &free_sl->mbx_handle, &free_sl->gpu_addr) != 0)
		return NULL;

	free_sl->cpu_map = mmap(NULL, (size_t)hnd->size, PROT_READ | PROT_WRITE,
				MAP_SHARED, hnd->fd, 0);
	if (free_sl->cpu_map == MAP_FAILED)
		free_sl->cpu_map = NULL;

	free_sl->abuf = abuf;
	free_sl->fd = hnd->fd;
	free_sl->size = hnd->size;
	return free_sl;
}

static int win_acquire_buffer(struct egl_surface *s, struct n72_android_win_priv *wp)
{
	struct android_native_buffer_t *abuf = NULL;
	const struct n72_private_handle_t *hnd;
	struct n72_win_slot *sl;
	struct be_target *tgt = n72_egl_surface_target(s);
	int rc;

	if (!wp || !wp->win || !tgt)
		return -EINVAL;
	if (wp->cur_abuf)
		return 0;

	rc = wp->win->dequeueBuffer(wp->win, &abuf);
	if (rc != 0 || !abuf)
		return rc ? rc : -EIO;

	if (wp->win->lockBuffer) {
		rc = wp->win->lockBuffer(wp->win, abuf);
		if (rc != 0) {
			if (wp->win->cancelBuffer)
				wp->win->cancelBuffer(wp->win, abuf);
			else
				wp->win->queueBuffer(wp->win, abuf);
			return rc;
		}
	}

	hnd = (const struct n72_private_handle_t *)abuf->handle;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC ||
	    abuf->format == HAL_PIXEL_FORMAT_RGB_565) {
		if (wp->win->cancelBuffer)
			wp->win->cancelBuffer(wp->win, abuf);
		else
			wp->win->queueBuffer(wp->win, abuf);
		return -EINVAL;
	}

	sl = slot_for_buf(wp, abuf, hnd);
	if (!sl) {
		if (wp->win->cancelBuffer)
			wp->win->cancelBuffer(wp->win, abuf);
		else
			wp->win->queueBuffer(wp->win, abuf);
		return -ENOMEM;
	}

	wp->cur_abuf = abuf;
	tgt->cpu = sl->cpu_map;
	tgt->gpu = sl->gpu_addr;
	tgt->handle = sl->mbx_handle;
	tgt->width = (uint32_t)abuf->width;
	tgt->height = (uint32_t)abuf->height;
	tgt->stride = (uint32_t)hnd->stride_px * 4u;
	tgt->cached = (hnd->flags & N72_BUF_FLAG_CACHED) != 0;
	n72_egl_surface_set_size(s, tgt->width, tgt->height);
	if (n72_egl_surface_preserved(s, tgt))
		tgt->undefined = 0;
	else
		tgt->undefined = 1;
	n72_egl_surface_set_need_buffer(s, 0);
	return 0;
}

int n72_android_win_create(struct egl_display *dp, struct egl_surface *s,
			   struct ANativeWindow *win, uint32_t *out_w, uint32_t *out_h)
{
	struct n72_android_win_priv *wp;
	int w = 0, h = 0, i;

	if (!win || win->common.magic != ANDROID_NATIVE_WINDOW_MAGIC)
		return -EINVAL;

	if (win->query(win, NATIVE_WINDOW_WIDTH, &w) != 0 ||
	    win->query(win, NATIVE_WINDOW_HEIGHT, &h) != 0 ||
	    w <= 0 || h <= 0 || w > 1024 || h > 1024) {
		return -EINVAL;
	}

	wp = (struct n72_android_win_priv *)calloc(1, sizeof(*wp));
	if (!wp)
		return -ENOMEM;
	for (i = 0; i < N72_WIN_SLOTS; i++)
		wp->slots[i].fd = -1;

	wp->dpy = dp;
	wp->win = win;
	win->common.incRef(&win->common);
	if (win->perform) {
		(void)win->perform(win, NATIVE_WINDOW_CONNECT, NATIVE_WINDOW_API_EGL);
		(void)win->perform(win, NATIVE_WINDOW_SET_USAGE,
				   GRALLOC_USAGE_HW_RENDER | GRALLOC_USAGE_HW_TEXTURE);
		(void)win->perform(win, NATIVE_WINDOW_SET_BUFFERS_GEOMETRY,
				   0, 0, n72_egl_surface_native_visual(s));
	}

	n72_egl_surface_set_win_priv(s, wp);
	if (win_acquire_buffer(s, wp) != 0) {
		if (win->perform)
			(void)win->perform(win, NATIVE_WINDOW_DISCONNECT, NATIVE_WINDOW_API_EGL);
		win->common.decRef(&win->common);
		n72_egl_surface_set_win_priv(s, NULL);
		free(wp);
		return -ENOMEM;
	}

	*out_w = (uint32_t)w;
	*out_h = (uint32_t)h;
	return 0;
}

int n72_android_win_prepare(struct be_target *t)
{
	struct egl_surface *s;
	struct n72_android_win_priv *wp;
	int rc;

	/* target is at a non-zero offset inside egl_surface; passed back from egl.c helper */
	extern struct egl_surface *n72_egl_surface_from_target(struct be_target *t);
	s = n72_egl_surface_from_target(t);
	wp = (struct n72_android_win_priv *)n72_egl_surface_win_priv(s);
	if (!n72_egl_surface_need_buffer(s))
		return 0;
	rc = win_acquire_buffer(s, wp);
	if (rc == 0)
		n72_egl_bump_window_gen();
	return rc;
}

int n72_android_win_swap(struct egl_surface *s)
{
	struct n72_android_win_priv *wp =
		(struct n72_android_win_priv *)n72_egl_surface_win_priv(s);
	struct gl_context *gl = n72_egl_surface_ctx(s);
	struct n72_private_handle_t *hnd;
	int mbx_fd = -1;

	if (!wp || !wp->win || !gl)
		return -EINVAL;

	/* Ensure the buffer is acquired even if no draw occurred this frame */
	if (n72_egl_surface_need_buffer(s) && n72_android_win_prepare(n72_egl_surface_target(s)) != 0)
		return -ENOMEM;

	gl_end_frame(gl, 0);
	{
		static int s_sync_swap = -1;
		if (s_sync_swap < 0) {
			char prop[16] = "0";
			property_get("debug.n72.sync_swap", prop, "0");
			s_sync_swap = (prop[0] == '1') ? 1 : 0;
		}
		if (s_sync_swap)
			gl_gpu_sync(gl);
	}

	if (wp->cur_abuf) {
		hnd = (struct n72_private_handle_t *)wp->cur_abuf->handle;
		n72_egl_is_valid_dpy((EGLDisplay)wp->dpy, NULL, &mbx_fd);
		if (hnd && hnd->magic == N72_GRALLOC_MAGIC) {
			struct be_target *tgt = n72_egl_surface_target(s);
			hnd->flags |= N72_BUF_FLAG_GPU_WRITTEN | N72_BUF_FLAG_BGRA;
			hnd->flags &= ~N72_BUF_FLAG_SW_WRITTEN;
			if (tgt && tgt->cpu && hnd->meta_off > 0 &&
			    hnd->meta_off + (int)sizeof(struct n72_buf_meta) <= hnd->size) {
				volatile struct n72_buf_meta *meta =
					(volatile struct n72_buf_meta *)((uint8_t *)tgt->cpu + hnd->meta_off);
				meta->writer = N72_WRITER_GPU;
				meta->seq++;
				if (hnd->flags & N72_BUF_FLAG_CACHED) {
					gem_sync_range(mbx_fd, tgt->handle, MBX_SYNC_CLEAN,
						       (uint32_t)hnd->meta_off,
						       (uint32_t)sizeof(struct n72_buf_meta));
				}
			}
		}
		wp->win->queueBuffer(wp->win, wp->cur_abuf);
		wp->cur_abuf = NULL;
	}
	n72_egl_surface_set_need_buffer(s, 1);
	return 0;
}

void n72_android_win_destroy(struct egl_display *dp, struct egl_surface *s)
{
	struct n72_android_win_priv *wp =
		(struct n72_android_win_priv *)n72_egl_surface_win_priv(s);
	int mbx_fd = -1, i;
	(void)dp;

	if (!wp)
		return;
	n72_egl_is_valid_dpy((EGLDisplay)wp->dpy, NULL, &mbx_fd);
	if (wp->cur_abuf) {
		if (wp->win->cancelBuffer)
			wp->win->cancelBuffer(wp->win, wp->cur_abuf);
		else
			wp->win->queueBuffer(wp->win, wp->cur_abuf);
		wp->cur_abuf = NULL;
	}
	for (i = 0; i < N72_WIN_SLOTS; i++)
		slot_clear(mbx_fd, &wp->slots[i]);
	if (wp->win) {
		if (wp->win->perform)
			(void)wp->win->perform(wp->win, NATIVE_WINDOW_DISCONNECT, NATIVE_WINDOW_API_EGL);
		wp->win->common.decRef(&wp->win->common);
	}
	n72_egl_surface_set_win_priv(s, NULL);
	free(wp);
}

/* ------------------------------------------- EGLImageKHR & GL_OES_EGL_image */

#define N72_EGL_IMAGE_MAGIC 0x4e37494du /* "N7IM" */

struct n72_egl_image {
	uint32_t magic;
	int refs;
	struct egl_display *dpy;
	struct android_native_buffer_t *abuf;
	uint32_t mbx_handle;
	uint32_t gpu_addr;
	void *cpu_map;
	size_t map_size;
	uint32_t width, height, stride_px;
	int format;
	struct mbx_buf swiz_buf;
	uint32_t swiz_seq;
	int swiz_valid;
};

static void swizzle_rgba_to_bgra(const uint32_t *src, uint32_t *dst,
				 uint32_t w, uint32_t h, uint32_t stride_px, int opaque)
{
	uint32_t y;
	uint32_t alpha_or = opaque ? 0xFF000000u : 0u;

	for (y = 0; y < h; y++) {
		const uint32_t *s = src + (size_t)y * stride_px;
		uint32_t *d = dst + (size_t)y * stride_px;
		uint32_t x = 0;
		for (; x + 3 < w; x += 4) {
			uint32_t p0 = s[x];
			uint32_t p1 = s[x + 1];
			uint32_t p2 = s[x + 2];
			uint32_t p3 = s[x + 3];
			d[x]     = (p0 & 0xFF00FF00u) | ((p0 & 0x00FF0000u) >> 16) | ((p0 & 0x000000FFu) << 16) | alpha_or;
			d[x + 1] = (p1 & 0xFF00FF00u) | ((p1 & 0x00FF0000u) >> 16) | ((p1 & 0x000000FFu) << 16) | alpha_or;
			d[x + 2] = (p2 & 0xFF00FF00u) | ((p2 & 0x00FF0000u) >> 16) | ((p2 & 0x000000FFu) << 16) | alpha_or;
			d[x + 3] = (p3 & 0xFF00FF00u) | ((p3 & 0x00FF0000u) >> 16) | ((p3 & 0x000000FFu) << 16) | alpha_or;
		}
		for (; x < w; x++) {
			uint32_t px = s[x];
			d[x] = (px & 0xFF00FF00u) | ((px & 0x00FF0000u) >> 16) | ((px & 0x000000FFu) << 16) | alpha_or;
		}
	}
}

EGLAPI EGLImageKHR EGLAPIENTRY eglCreateImageKHR(EGLDisplay dpy, EGLContext ctx, EGLenum target,
						 EGLClientBuffer buffer, const EGLint *attrib_list)
{
	struct egl_display *dp = NULL;
	struct android_native_buffer_t *abuf = (struct android_native_buffer_t *)buffer;
	const struct n72_private_handle_t *hnd;
	struct n72_egl_image *img;
	int mbx_fd = -1;
	(void)ctx; (void)attrib_list;

	if (!n72_egl_is_valid_dpy(dpy, &dp, &mbx_fd))
		return EGL_NO_IMAGE_KHR;
	if (target != EGL_NATIVE_BUFFER_ANDROID || !abuf ||
	    abuf->common.magic != ANDROID_NATIVE_BUFFER_MAGIC) {
		n72_egl_set_error(EGL_BAD_PARAMETER);
		return EGL_NO_IMAGE_KHR;
	}
	hnd = (const struct n72_private_handle_t *)abuf->handle;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC) {
		n72_egl_set_error(EGL_BAD_PARAMETER);
		return EGL_NO_IMAGE_KHR;
	}
	if (abuf->width <= 0 || abuf->height <= 0 || abuf->width > 1024 || abuf->height > 1024) {
		n72_egl_set_error(EGL_BAD_PARAMETER);
		return EGL_NO_IMAGE_KHR;
	}

	img = (struct n72_egl_image *)calloc(1, sizeof(*img));
	if (!img) {
		n72_egl_set_error(EGL_BAD_ALLOC);
		return EGL_NO_IMAGE_KHR;
	}
	img->magic = N72_EGL_IMAGE_MAGIC;
	img->refs = 1;
	img->dpy = dp;
	img->abuf = abuf;
	img->width = (uint32_t)abuf->width;
	img->height = (uint32_t)abuf->height;
	img->stride_px = (uint32_t)hnd->stride_px;
	img->format = abuf->format;
	abuf->common.incRef(&abuf->common);

	if ((hnd->flags & N72_BUF_FLAG_MBX) && hnd->fd >= 0 && mbx_fd >= 0) {
		if (gem_import_prime(mbx_fd, hnd->fd, &img->mbx_handle, &img->gpu_addr) != 0) {
			img->mbx_handle = 0;
			img->gpu_addr = 0;
		}
	}
	return (EGLImageKHR)img;
}

void n72_egl_image_unref(void *img_ptr)
{
	struct n72_egl_image *img = (struct n72_egl_image *)img_ptr;
	int mbx_fd = -1;

	if (!img || img->magic != N72_EGL_IMAGE_MAGIC)
		return;
	if (--img->refs > 0)
		return;
	n72_egl_is_valid_dpy((EGLDisplay)img->dpy, NULL, &mbx_fd);
	if (img->swiz_buf.cpu && mbx_fd >= 0)
		mbx_free(mbx_fd, &img->swiz_buf);
	if (img->cpu_map && img->map_size > 0)
		munmap(img->cpu_map, img->map_size);
	if (img->mbx_handle && mbx_fd >= 0) {
		struct drm_gem_close cl = { .handle = img->mbx_handle };
		ioctl(mbx_fd, DRM_IOCTL_GEM_CLOSE, &cl);
	}
	if (img->abuf)
		img->abuf->common.decRef(&img->abuf->common);
	img->magic = 0;
	free(img);
}

EGLAPI EGLBoolean EGLAPIENTRY eglDestroyImageKHR(EGLDisplay dpy, EGLImageKHR image)
{
	struct n72_egl_image *img = (struct n72_egl_image *)image;
	struct egl_display *dp = NULL;
	int mbx_fd = -1;

	if (!n72_egl_is_valid_dpy(dpy, &dp, &mbx_fd))
		return EGL_FALSE;
	if (!img || img->magic != N72_EGL_IMAGE_MAGIC) {
		n72_egl_set_error(EGL_BAD_PARAMETER);
		return EGL_FALSE;
	}
	n72_egl_image_unref(img);
	return EGL_TRUE;
}

void n72_android_tex_sync(struct gl_context *c, struct gl_texture *t)
{
	struct n72_egl_image *img;
	const struct n72_private_handle_t *hnd;
	volatile struct n72_buf_meta *meta = NULL;
	int mbx_fd = -1;
	int is_gpu = 0;
	uint32_t old_gpu;

	if (!c || !t || !t->ext_img)
		return;
	img = (struct n72_egl_image *)t->ext_img;
	if (img->magic != N72_EGL_IMAGE_MAGIC || !img->abuf)
		return;
	hnd = (const struct n72_private_handle_t *)img->abuf->handle;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return;

	n72_egl_is_valid_dpy((EGLDisplay)img->dpy, NULL, &mbx_fd);

	if (!img->cpu_map && hnd->fd >= 0 && hnd->size > 0) {
		void *p = mmap(NULL, (size_t)hnd->size, PROT_READ | PROT_WRITE,
			       MAP_SHARED, hnd->fd, 0);
		if (p != MAP_FAILED) {
			img->cpu_map = p;
			img->map_size = (size_t)hnd->size;
		}
	}
	if (img->cpu_map && hnd->meta_off > 0 &&
	    hnd->meta_off + (int)sizeof(struct n72_buf_meta) <= (int)img->map_size) {
		meta = (volatile struct n72_buf_meta *)((uint8_t *)img->cpu_map + hnd->meta_off);
		if ((hnd->flags & (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) ==
		    (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED) && img->mbx_handle && mbx_fd >= 0) {
			gem_sync_range(mbx_fd, img->mbx_handle, MBX_SYNC_FLUSH,
				       (uint32_t)hnd->meta_off, (uint32_t)sizeof(*meta));
		}
		if (meta->writer == N72_WRITER_GPU)
			is_gpu = 1;
	}
	if (hnd->flags & N72_BUF_FLAG_BGRA)
		is_gpu = 1;

	old_gpu = t->gpu;

	if (img->format == HAL_PIXEL_FORMAT_RGB_565 && img->gpu_addr) {
		t->fmt = BE_TEX_RGB565;
		t->texclass = BE_TEXCLASS_RGB;
		t->gl_format = GL_RGB;
		t->has_alpha = 0;
		t->gpu = img->gpu_addr;
		t->handle = img->mbx_handle;
		if (old_gpu != t->gpu) {
			t->gen++;
			c->state_dirty |= 2;
		}
	} else if ((img->format == HAL_PIXEL_FORMAT_BGRA_8888 || is_gpu) && img->gpu_addr) {
		t->fmt = BE_TEX_ARGB8888;
		t->texclass = (img->format == HAL_PIXEL_FORMAT_RGBX_8888)
			? BE_TEXCLASS_RGB : BE_TEXCLASS_RGBA;
		t->gl_format = GL_RGBA;
		t->has_alpha = (img->format != HAL_PIXEL_FORMAT_RGBX_8888);
		t->gpu = img->gpu_addr;
		t->handle = img->mbx_handle;
		if (old_gpu != t->gpu) {
			t->gen++;
			c->state_dirty |= 2;
		}
	} else {
		uint32_t buf_bytes = (img->stride_px * img->height * 4u + 4095u) & ~4095u;
		uint32_t cur_seq = meta ? meta->seq : 0;

		if (!img->cpu_map || mbx_fd < 0) {
			gl_set_error(GL_INVALID_OPERATION);
			return;
		}
		if (!img->swiz_buf.cpu || img->swiz_buf.size < buf_bytes) {
			if (img->swiz_buf.cpu)
				mbx_free(mbx_fd, &img->swiz_buf);
			if (mbx_alloc(mbx_fd, buf_bytes, MBX_ALLOC_CACHED, &img->swiz_buf) != 0) {
				gl_set_error(GL_OUT_OF_MEMORY);
				return;
			}
			img->swiz_valid = 0;
		}
		if (!img->swiz_valid || !meta || img->swiz_seq != cur_seq) {
			gl_tex_before_modify(c, t);
			if ((hnd->flags & (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED)) ==
			    (N72_BUF_FLAG_MBX | N72_BUF_FLAG_CACHED) && img->mbx_handle) {
				gem_sync_range(mbx_fd, img->mbx_handle, MBX_SYNC_FLUSH,
					       0, (uint32_t)hnd->meta_off);
			}
			swizzle_rgba_to_bgra((const uint32_t *)img->cpu_map,
					     (uint32_t *)img->swiz_buf.cpu,
					     img->width, img->height, img->stride_px,
					     img->format == HAL_PIXEL_FORMAT_RGBX_8888);
			mbx_clean(mbx_fd, &img->swiz_buf, 0, img->stride_px * img->height * 4u);
			img->swiz_seq = cur_seq;
			img->swiz_valid = 1;
			t->gen++;
			c->state_dirty |= 2;
		}
		t->fmt = BE_TEX_ARGB8888;
		t->texclass = (img->format == HAL_PIXEL_FORMAT_RGBX_8888)
			? BE_TEXCLASS_RGB : BE_TEXCLASS_RGBA;
		t->gl_format = GL_RGBA;
		t->has_alpha = (img->format != HAL_PIXEL_FORMAT_RGBX_8888);
		t->gpu = img->swiz_buf.gpu;
		t->handle = img->swiz_buf.handle;
		if (old_gpu != t->gpu) {
			t->gen++;
			c->state_dirty |= 2;
		}
	}
}

GL_API void GL_APIENTRY glEGLImageTargetTexture2DOES(GLenum target, GLeglImageOES image)
{
	struct gl_context *c = n72_egl_current_gl();
	struct n72_egl_image *img = (struct n72_egl_image *)image;
	const struct n72_private_handle_t *hnd;
	struct gl_texture *t;
	int unit;
	uint32_t sw = 8, sh = 8, lw = 3, lh = 3;

	if (!c)
		return;
	if (target != GL_TEXTURE_2D || !img || img->magic != N72_EGL_IMAGE_MAGIC) {
		gl_set_error(GL_INVALID_OPERATION);
		return;
	}
	hnd = (const struct n72_private_handle_t *)img->abuf->handle;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC) {
		gl_set_error(GL_INVALID_OPERATION);
		return;
	}

	unit = c->active_texture - GL_TEXTURE0;
	t = c->bound[unit];
	if (!t || !t->name) {
		gl_set_error(GL_INVALID_OPERATION);
		return;
	}
	t->gen_only = 0;
	gl_tex_release_store(c, t);

	while (sw < img->width) { sw <<= 1; lw++; }
	while (sh < img->height) { sh <<= 1; lh++; }

	img->refs++;
	t->ext_img = img;
	t->w = (int)img->width;
	t->h = (int)img->height;
	t->sw = (int)sw;
	t->sh = (int)sh;
	t->lw = (int)lw;
	t->lh = (int)lh;
	t->u_scale = (float)img->width / (float)sw;
	t->v_scale = (float)img->height / (float)sh;
	t->levels = 1;
	t->mip_mask = 1u;
	t->twiddled = 0;
	t->linear_stride = (int)img->stride_px;
	t->external = 1;
	t->complete = 1;
	t->dirty = 0;
	t->gen++;
	c->state_dirty |= 2;

	n72_android_tex_sync(c, t);
}
