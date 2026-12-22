/* SPDX-License-Identifier: MIT */
/*
 * n72_hwui.h - Hardware-accelerated OpenGL ES 1.1 2D UI Canvas for CM7 on N72
 * (Apple iPod touch 2G, PowerVR MBX Lite).
 */
#ifndef N72_HWUI_H
#define N72_HWUI_H

#include <stdint.h>

class SkCanvas;

#ifdef __cplusplus
extern "C" {
#endif

SkCanvas* n72_hwui_create_canvas(void);
void n72_hwui_flush_canvas(SkCanvas* canvas);
void n72_hwui_free_caches(void);
void n72_hwui_free_context(int dropShared);
void n72_hwui_abandon_caches(void);
void n72_hwui_register_linear_gradient(const void* shader,
                                       float x0, float y0, float x1, float y1,
                                       const uint32_t* colors, const float* pos,
                                       int count, int tileMode);
void n72_hwui_unregister_shader(const void* shader);

#ifdef __cplusplus
}
#endif

#endif /* N72_HWUI_H */
