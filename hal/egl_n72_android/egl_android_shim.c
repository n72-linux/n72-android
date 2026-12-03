/*
 * egl_android_shim.c - Phase 3 Android ANativeWindow -> n72-gles pixmap adapter
 *
 * Bridges Gingerbread SurfaceFlinger/ANativeWindow buffers to n72-gles's
 * PowerVR MBX Lite backend via n72_native_pixmap + n72_egl_pixmap_retarget().
 */

#include <errno.h>
#include <stdint.h>
#include <stdlib.h>

#include <EGL/egl.h>
#include <n72egl.h>
#include <n72mbxmem.h>
#include <hardware/native_window.h>
#include "../gralloc_n72/gralloc_priv.h"

struct n72_android_egl_surface {
	struct ANativeWindow *window;
	struct android_native_buffer_t *current_buf;
	EGLDisplay dpy;
	EGLConfig cfg;
	EGLSurface pixmap_surf;
	int mbx_fd;
};

int n72_android_egl_init_mbx(struct n72_android_egl_surface *s)
{
	if (!s)
		return -EINVAL;
	s->mbx_fd = mbx_open();
	if (s->mbx_fd < 0)
		return -errno;
	n72_egl_set_mbx_fd(s->mbx_fd);
	return 0;
}

int n72_android_egl_begin_frame(struct n72_android_egl_surface *s)
{
	struct n72_private_handle_t *hnd;
	struct n72_native_pixmap pm;
	int rc;

	if (!s || !s->window)
		return -EINVAL;

	rc = s->window->dequeueBuffer(s->window, &s->current_buf);
	if (rc != 0 || !s->current_buf)
		return rc ? rc : -EIO;

	hnd = (struct n72_private_handle_t *)s->current_buf->handle;
	if (!hnd || hnd->magic != N72_GRALLOC_MAGIC)
		return -EINVAL;

	pm.gpu_addr = hnd->gpu_addr;
	pm.handle = hnd->mbx_handle;
	pm.cpu = hnd->cpu_base;
	pm.width = (uint32_t)s->current_buf->width;
	pm.height = (uint32_t)s->current_buf->height;
	pm.stride = (uint32_t)s->current_buf->stride * 4u;
	pm.format = N72_PIXMAP_ARGB8888;

	if (s->pixmap_surf == EGL_NO_SURFACE) {
		s->pixmap_surf = eglCreatePixmapSurface(s->dpy, s->cfg, &pm, NULL);
		return (s->pixmap_surf == EGL_NO_SURFACE) ? -EIO : 0;
	}
	return n72_egl_pixmap_retarget(s->pixmap_surf, &pm);
}

int n72_android_egl_end_frame(struct n72_android_egl_surface *s)
{
	if (!s || !s->window || !s->current_buf)
		return -EINVAL;
	eglSwapBuffers(s->dpy, s->pixmap_surf);
	return s->window->queueBuffer(s->window, s->current_buf);
}
