/* SPDX-License-Identifier: MIT */
/*
 * n72_hwui.h - Hardware-accelerated OpenGL ES 1.1 2D UI Canvas for CM7 on N72
 * (Apple iPod touch 2G, PowerVR MBX Lite).
 */
#ifndef N72_HWUI_H
#define N72_HWUI_H

class SkCanvas;

#ifdef __cplusplus
extern "C" {
#endif

SkCanvas* n72_hwui_create_canvas(void);
void n72_hwui_flush_canvas(SkCanvas* canvas);
void n72_hwui_free_caches(void);
void n72_hwui_abandon_caches(void);

#ifdef __cplusplus
}
#endif

#endif /* N72_HWUI_H */
