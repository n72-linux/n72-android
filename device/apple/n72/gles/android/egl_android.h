/* SPDX-License-Identifier: MIT */
#ifndef N72_EGL_ANDROID_H
#define N72_EGL_ANDROID_H

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES/gl.h>
#include <GLES/glext.h>
#include "gl_context.h"

struct egl_display;
struct egl_surface;

#pragma GCC visibility push(hidden)
int n72_android_win_create(struct egl_display *dp, struct egl_surface *s,
			   struct ANativeWindow *win, uint32_t *out_w, uint32_t *out_h);
int n72_android_win_prepare(struct be_target *t);
int n72_android_win_swap(struct egl_surface *s);
void n72_android_win_destroy(struct egl_display *dp, struct egl_surface *s);
#pragma GCC visibility pop

#endif
