#!/usr/bin/env python3
"""
Idempotent patcher hooking libn72hwui into CM7 Gingerbread frameworks/base.
"""
import os
import sys


def patch_file(path, marker, replacements):
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()

    if marker in text:
        print(f"SKIP (already patched): {path}")
        return

    for idx, (old, new) in enumerate(replacements):
        count = text.count(old)
        assert count == 1, f"{path} hunk #{idx}: expected 1 match, got {count} for:\n{old[:160]}"
        text = text.replace(old, new, 1)

    assert marker in text, f"{path}: marker missing after patch"
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    print(f"PATCHED: {path}")


def main():
    if len(sys.argv) != 2:
        print(f"Usage: {sys.argv[0]} <cm7-root>", file=sys.stderr)
        sys.exit(2)

    cm7 = os.path.abspath(sys.argv[1])

    # 1. frameworks/base/core/jni/Android.mk
    patch_file(
        os.path.join(cm7, "frameworks/base/core/jni/Android.mk"),
        "libn72hwui",
        [
            (
                "\texternal/skia/include/core \\\n\texternal/skia/include/effects \\",
                "\tdevice/apple/n72/hwui \\\n\texternal/skia/include/core \\\n\texternal/skia/include/effects \\",
            ),
            (
                "\tlibskiagl \\\n\tlibskia \\",
                "\tlibskiagl \\\n\tlibn72hwui \\\n\tlibskia \\",
            ),
        ],
    )

    # 2. frameworks/base/core/jni/android/graphics/Canvas.cpp
    patch_file(
        os.path.join(cm7, "frameworks/base/core/jni/android/graphics/Canvas.cpp"),
        "n72_hwui_flush_canvas",
        [
            (
                '#include "SkGLCanvas.h"\n',
                '#include "SkGLCanvas.h"\n#include "n72_hwui.h"\n',
            ),
            (
                "    static SkCanvas* initGL(JNIEnv* env, jobject) {\n"
                "        return new SkGLCanvas;\n"
                "    }\n"
                "    \n"
                "    static void freeCaches(JNIEnv* env, jobject) {\n"
                "        // these are called in no particular order\n"
                "        SkGLCanvas::DeleteAllTextures();",
                "    static SkCanvas* initGL(JNIEnv* env, jobject) {\n"
                "        return n72_hwui_create_canvas();\n"
                "    }\n"
                "    \n"
                "    static void freeCaches(JNIEnv* env, jobject) {\n"
                "        // these are called in no particular order\n"
                "        n72_hwui_free_caches();\n"
                "        SkGLCanvas::DeleteAllTextures();",
            ),
            (
                "        if (canvas->getViewport(NULL)) {\n"
                "            return true;\n"
                "        }",
                "        if (canvas->getViewport(NULL)) {\n"
                "            return false;\n"
                "        }",
            ),
            (
                "    static int getWidth(JNIEnv* env, jobject jcanvas) {\n"
                "        NPE_CHECK_RETURN_ZERO(env, jcanvas);\n"
                "        SkCanvas* canvas = GraphicsJNI::getNativeCanvas(env, jcanvas);\n"
                "        return canvas->getDevice()->accessBitmap(false).width();\n"
                "    }",
                "    static int getWidth(JNIEnv* env, jobject jcanvas) {\n"
                "        NPE_CHECK_RETURN_ZERO(env, jcanvas);\n"
                "        SkCanvas* canvas = GraphicsJNI::getNativeCanvas(env, jcanvas);\n"
                "        SkIPoint pt;\n"
                "        if (canvas->getViewport(&pt)) return pt.fX;\n"
                "        return canvas->getDevice()->accessBitmap(false).width();\n"
                "    }",
            ),
            (
                "    static int getHeight(JNIEnv* env, jobject jcanvas) {\n"
                "        NPE_CHECK_RETURN_ZERO(env, jcanvas);\n"
                "        SkCanvas* canvas = GraphicsJNI::getNativeCanvas(env, jcanvas);\n"
                "        return canvas->getDevice()->accessBitmap(false).height();\n"
                "    }",
                "    static int getHeight(JNIEnv* env, jobject jcanvas) {\n"
                "        NPE_CHECK_RETURN_ZERO(env, jcanvas);\n"
                "        SkCanvas* canvas = GraphicsJNI::getNativeCanvas(env, jcanvas);\n"
                "        SkIPoint pt;\n"
                "        if (canvas->getViewport(&pt)) return pt.fY;\n"
                "        return canvas->getDevice()->accessBitmap(false).height();\n"
                "    }",
            ),
            (
                "    static void setViewport(JNIEnv* env, jobject, SkCanvas* canvas,\n"
                "                            int width, int height) {\n"
                "        canvas->setViewport(width, height);\n"
                "    }",
                "    static void setViewport(JNIEnv* env, jobject, SkCanvas* canvas,\n"
                "                            int width, int height) {\n"
                "        canvas->setViewport(width, height);\n"
                "    }\n\n"
                "    static void flushGL(JNIEnv*, jobject, SkCanvas* canvas) {\n"
                "        if (canvas) n72_hwui_flush_canvas(canvas);\n"
                "    }",
            ),
            (
                '    {"nativeSetViewport", "(III)V", (void*) SkCanvasGlue::setViewport},\n',
                '    {"nativeSetViewport", "(III)V", (void*) SkCanvasGlue::setViewport},\n'
                '    {"native_flushGL", "(I)V", (void*) SkCanvasGlue::flushGL},\n',
            ),
        ],
    )

    # 3. frameworks/base/core/jni/android_view_ViewRoot.cpp
    patch_file(
        os.path.join(cm7, "frameworks/base/core/jni/android_view_ViewRoot.cpp"),
        "n72_hwui_abandon_caches",
        [
            (
                '#include <utils/SkGLCanvas.h>\n',
                '#include <utils/SkGLCanvas.h>\n#include "n72_hwui.h"\n',
            ),
            (
                "static void android_view_ViewRoot_abandonGlCaches(JNIEnv* env, jobject) {\n"
                "    SkGLCanvas::AbandonAllTextures();\n"
                "}",
                "static void android_view_ViewRoot_abandonGlCaches(JNIEnv* env, jobject) {\n"
                "    n72_hwui_abandon_caches();\n"
                "    SkGLCanvas::AbandonAllTextures();\n"
                "}",
            ),
        ],
    )

    # 4. frameworks/base/graphics/java/android/graphics/Canvas.java
    patch_file(
        os.path.join(cm7, "frameworks/base/graphics/java/android/graphics/Canvas.java"),
        "native_flushGL",
        [
            (
                "    public void setViewport(int width, int height) {\n"
                "        if (mGL != null) {\n"
                "            nativeSetViewport(mNativeCanvas, width, height);\n"
                "        }\n"
                "    }",
                "    public void setViewport(int width, int height) {\n"
                "        if (mGL != null) {\n"
                "            nativeSetViewport(mNativeCanvas, width, height);\n"
                "        }\n"
                "    }\n\n"
                "    /** @hide */\n"
                "    public void flushGL() {\n"
                "        if (mGL != null) {\n"
                "            native_flushGL(mNativeCanvas);\n"
                "        }\n"
                "    }",
            ),
            (
                "    private static native void nativeSetViewport(int nCanvas, int w, int h);\n",
                "    private static native void nativeSetViewport(int nCanvas, int w, int h);\n"
                "    private static native void native_flushGL(int nCanvas);\n",
            ),
        ],
    )

    # 5. frameworks/base/core/java/android/view/ViewRoot.java
    patch_file(
        os.path.join(cm7, "frameworks/base/core/java/android/view/ViewRoot.java"),
        "n72-hwui: GLES1.1 hardware UI enabled",
        [
            (
                "    private void initializeGLInner() {\n"
                "        final EGL10 egl = (EGL10) EGLContext.getEGL();\n"
                "        mEgl = egl;\n"
                "\n"
                "        /*\n"
                "         * Get to the default display.\n"
                "         */\n"
                "        final EGLDisplay eglDisplay = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);\n"
                "        mEglDisplay = eglDisplay;\n"
                "\n"
                "        /*\n"
                "         * We can now initialize EGL for that display\n"
                "         */\n"
                "        int[] version = new int[2];\n"
                "        egl.eglInitialize(eglDisplay, version);\n"
                "\n"
                "        /*\n"
                "         * Specify a configuration for our opengl session\n"
                "         * and grab the first configuration that matches is\n"
                "         */\n"
                "        final int[] configSpec = {\n"
                "                EGL10.EGL_RED_SIZE,      5,\n"
                "                EGL10.EGL_GREEN_SIZE,    6,\n"
                "                EGL10.EGL_BLUE_SIZE,     5,\n"
                "                EGL10.EGL_DEPTH_SIZE,    0,\n"
                "                EGL10.EGL_NONE\n"
                "        };\n"
                "        final EGLConfig[] configs = new EGLConfig[1];\n"
                "        final int[] num_config = new int[1];\n"
                "        egl.eglChooseConfig(eglDisplay, configSpec, configs, 1, num_config);\n"
                "        final EGLConfig config = configs[0];\n"
                "\n"
                "        /*\n"
                "         * Create an OpenGL ES context. This must be done only once, an\n"
                "         * OpenGL context is a somewhat heavy object.\n"
                "         */\n"
                "        final EGLContext context = egl.eglCreateContext(eglDisplay, config,\n"
                "                EGL10.EGL_NO_CONTEXT, null);\n"
                "        mEglContext = context;\n"
                "\n"
                "        /*\n"
                "         * Create an EGL surface we can render into.\n"
                "         */\n"
                "        final EGLSurface surface = egl.eglCreateWindowSurface(eglDisplay, config, mHolder, null);\n"
                "        mEglSurface = surface;\n"
                "\n"
                "        /*\n"
                "         * Before we can issue GL commands, we need to make sure\n"
                "         * the context is current and bound to a surface.\n"
                "         */\n"
                "        egl.eglMakeCurrent(eglDisplay, surface, surface, context);\n"
                "\n"
                "        /*\n"
                "         * Get to the appropriate GL interface.\n"
                "         * This is simply done by casting the GL context to either\n"
                "         * GL10 or GL11.\n"
                "         */\n"
                "        final GL11 gl = (GL11) context.getGL();\n"
                "        mGL = gl;\n"
                "        mGlCanvas = new Canvas(gl);\n"
                "        mUseGL = true;\n"
                "    }\n"
                "\n"
                "    private void destroyGL() {\n"
                "        // inform skia that the context is gone\n"
                "        nativeAbandonGlCaches();\n"
                "\n"
                "        mEgl.eglMakeCurrent(mEglDisplay, EGL10.EGL_NO_SURFACE,\n"
                "                EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT);\n"
                "        mEgl.eglDestroyContext(mEglDisplay, mEglContext);\n"
                "        mEgl.eglDestroySurface(mEglDisplay, mEglSurface);\n"
                "        mEgl.eglTerminate(mEglDisplay);",
                "    private void initializeGLInner() {\n"
                "        final EGL10 egl = (EGL10) EGLContext.getEGL();\n"
                "        mEgl = egl;\n"
                "        if (mSurface == null || !mSurface.isValid()) {\n"
                "            return;\n"
                "        }\n\n"
                "        final EGLDisplay eglDisplay = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);\n"
                "        if (eglDisplay == null || eglDisplay == EGL10.EGL_NO_DISPLAY) {\n"
                "            Log.w(TAG, \"n72-hwui: eglGetDisplay failed\");\n"
                "            return;\n"
                "        }\n"
                "        mEglDisplay = eglDisplay;\n\n"
                "        int[] version = new int[2];\n"
                "        if (!egl.eglInitialize(eglDisplay, version)) {\n"
                "            Log.w(TAG, \"n72-hwui: eglInitialize failed\");\n"
                "            return;\n"
                "        }\n\n"
                "        final int alphaSize = PixelFormat.formatHasAlpha(mWindowAttributes.format) ? 8 : 0;\n"
                "        final int[] configSpec = {\n"
                "                EGL10.EGL_RED_SIZE,      8,\n"
                "                EGL10.EGL_GREEN_SIZE,    8,\n"
                "                EGL10.EGL_BLUE_SIZE,     8,\n"
                "                EGL10.EGL_ALPHA_SIZE,    alphaSize,\n"
                "                EGL10.EGL_DEPTH_SIZE,    0,\n"
                "                EGL10.EGL_STENCIL_SIZE,  0,\n"
                "                EGL10.EGL_NONE\n"
                "        };\n"
                "        final EGLConfig[] configs = new EGLConfig[1];\n"
                "        final int[] num_config = new int[1];\n"
                "        if (!egl.eglChooseConfig(eglDisplay, configSpec, configs, 1, num_config)\n"
                "                || num_config[0] <= 0 || configs[0] == null) {\n"
                "            Log.w(TAG, \"n72-hwui: eglChooseConfig failed for alpha=\" + alphaSize);\n"
                "            return;\n"
                "        }\n"
                "        final EGLConfig config = configs[0];\n\n"
                "        final EGLContext context = egl.eglCreateContext(eglDisplay, config,\n"
                "                EGL10.EGL_NO_CONTEXT, null);\n"
                "        if (context == null || context == EGL10.EGL_NO_CONTEXT) {\n"
                "            Log.w(TAG, \"n72-hwui: eglCreateContext failed\");\n"
                "            return;\n"
                "        }\n"
                "        mEglContext = context;\n\n"
                "        final EGLSurface surface;\n"
                "        try {\n"
                "            surface = egl.eglCreateWindowSurface(eglDisplay, config, mHolder, null);\n"
                "        } catch (IllegalArgumentException e) {\n"
                "            Log.w(TAG, \"n72-hwui: eglCreateWindowSurface invalid surface\", e);\n"
                "            egl.eglDestroyContext(eglDisplay, context);\n"
                "            mEglContext = null;\n"
                "            return;\n"
                "        }\n"
                "        if (surface == null || surface == EGL10.EGL_NO_SURFACE) {\n"
                "            Log.w(TAG, \"n72-hwui: eglCreateWindowSurface failed\");\n"
                "            egl.eglDestroyContext(eglDisplay, context);\n"
                "            mEglContext = null;\n"
                "            return;\n"
                "        }\n"
                "        mEglSurface = surface;\n\n"
                "        if (!egl.eglMakeCurrent(eglDisplay, surface, surface, context)) {\n"
                "            Log.w(TAG, \"n72-hwui: eglMakeCurrent failed\");\n"
                "            egl.eglDestroySurface(eglDisplay, surface);\n"
                "            egl.eglDestroyContext(eglDisplay, context);\n"
                "            mEglSurface = null;\n"
                "            mEglContext = null;\n"
                "            return;\n"
                "        }\n\n"
                "        final GL11 gl = (GL11) context.getGL();\n"
                "        mGL = gl;\n"
                "        mGlCanvas = new Canvas(gl);\n"
                "        mUseGL = true;\n"
                "        Log.i(TAG, \"n72-hwui: GLES1.1 hardware UI enabled for \"\n"
                "                + mWindowAttributes.getTitle() + \" (alpha=\" + alphaSize + \")\");\n"
                "    }\n\n"
                "    private void destroyGL() {\n"
                "        // inform n72-hwui and skia that the context is gone\n"
                "        nativeAbandonGlCaches();\n\n"
                "        if (mEgl != null && mEglDisplay != null && mEglDisplay != EGL10.EGL_NO_DISPLAY) {\n"
                "            mEgl.eglMakeCurrent(mEglDisplay, EGL10.EGL_NO_SURFACE,\n"
                "                    EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT);\n"
                "            if (mEglContext != null && mEglContext != EGL10.EGL_NO_CONTEXT) {\n"
                "                mEgl.eglDestroyContext(mEglDisplay, mEglContext);\n"
                "            }\n"
                "            if (mEglSurface != null && mEglSurface != EGL10.EGL_NO_SURFACE) {\n"
                "                mEgl.eglDestroySurface(mEglDisplay, mEglSurface);\n"
                "            }\n"
                "        }",
            ),
            (
                "                if (mWindowAttributes.memoryType == WindowManager.LayoutParams.MEMORY_TYPE_GPU) {\n"
                "                    if (params == null) {\n"
                "                        params = mWindowAttributes;\n"
                "                    }\n"
                "                    mGlWanted = true;\n"
                "                }",
                "                if (mWindowAttributes.memoryType == WindowManager.LayoutParams.MEMORY_TYPE_GPU\n"
                "                        || (SystemProperties.getBoolean(\"persist.sys.n72.hwui\", true)\n"
                "                        && mSurfaceHolder == null\n"
                "                        && mWindowAttributes.type != WindowManager.LayoutParams.TYPE_WALLPAPER\n"
                "                        && mWindowAttributes.memoryType != WindowManager.LayoutParams.MEMORY_TYPE_PUSH_BUFFERS)) {\n"
                "                    if (mWindowAttributes.memoryType == WindowManager.LayoutParams.MEMORY_TYPE_GPU && params == null) {\n"
                "                        params = mWindowAttributes;\n"
                "                    }\n"
                "                    mGlWanted = true;\n"
                "                }",
            ),
            (
                "            if (initialized) {\n"
                "                mGlCanvas.setViewport((int) (mWidth * appScale + 0.5f),\n"
                "                        (int) (mHeight * appScale + 0.5f));\n"
                "            }",
                "            if (mUseGL && mGlCanvas != null) {\n"
                "                final int glW = (int) (mWidth * appScale + 0.5f);\n"
                "                final int glH = (int) (mHeight * appScale + 0.5f);\n"
                "                if (initialized || mGlCanvas.getWidth() != glW || mGlCanvas.getHeight() != glH) {\n"
                "                    mGlCanvas.setViewport(glW, glH);\n"
                "                }\n"
                "            }",
            ),
            (
                "        if (mUseGL) {\n"
                "            if (!dirty.isEmpty()) {\n"
                "                Canvas canvas = mGlCanvas;\n"
                "                if (mGL != null && canvas != null) {\n"
                "                    mGL.glDisable(GL_SCISSOR_TEST);\n"
                "                    mGL.glClearColor(0, 0, 0, 0);\n"
                "                    mGL.glClear(GL_COLOR_BUFFER_BIT);\n"
                "                    mGL.glEnable(GL_SCISSOR_TEST);\n\n"
                "                    mAttachInfo.mDrawingTime = SystemClock.uptimeMillis();\n"
                "                    mAttachInfo.mIgnoreDirtyState = true;\n"
                "                    mView.mPrivateFlags |= View.DRAWN;\n\n"
                "                    int saveCount = canvas.save(Canvas.MATRIX_SAVE_FLAG);\n"
                "                    try {\n"
                "                        canvas.translate(0, -yoff);\n"
                "                        if (mTranslator != null) {\n"
                "                            mTranslator.translateCanvas(canvas);\n"
                "                        }\n"
                "                        canvas.setScreenDensity(scalingRequired\n"
                "                                ? DisplayMetrics.DENSITY_DEVICE : 0);\n"
                "                        mView.draw(canvas);\n"
                "                        if (Config.DEBUG && ViewDebug.consistencyCheckEnabled) {\n"
                "                            mView.dispatchConsistencyCheck(ViewDebug.CONSISTENCY_DRAWING);\n"
                "                        }\n"
                "                    } finally {\n"
                "                        canvas.restoreToCount(saveCount);\n"
                "                    }\n\n"
                "                    mAttachInfo.mIgnoreDirtyState = false;\n\n"
                "                    mEgl.eglSwapBuffers(mEglDisplay, mEglSurface);\n"
                "                    checkEglErrors();\n\n"
                "                    if (SHOW_FPS || Config.DEBUG && ViewDebug.showFps) {\n"
                "                        int now = (int)SystemClock.elapsedRealtime();\n"
                "                        if (sDrawTime != 0) {\n"
                "                            nativeShowFPS(canvas, now - sDrawTime);\n"
                "                        }\n"
                "                        sDrawTime = now;\n"
                "                    }\n"
                "                }\n"
                "            }\n"
                "            if (scrolling) {\n"
                "                mFullRedrawNeeded = true;\n"
                "                scheduleTraversals();\n"
                "            }\n"
                "            return;\n"
                "        }",
                "        if (mUseGL) {\n"
                "            if (fullRedrawNeeded) {\n"
                "                mAttachInfo.mIgnoreDirtyState = true;\n"
                "                dirty.union(0, 0, (int) (mWidth * appScale + 0.5f),\n"
                "                        (int) (mHeight * appScale + 0.5f));\n"
                "            }\n"
                "            if (!dirty.isEmpty() || mIsAnimating) {\n"
                "                Canvas canvas = mGlCanvas;\n"
                "                if (mGL != null && canvas != null) {\n"
                "                    final int vw = (int) (mWidth * appScale + 0.5f);\n"
                "                    final int vh = (int) (mHeight * appScale + 0.5f);\n"
                "                    if (!mEgl.eglMakeCurrent(mEglDisplay, mEglSurface, mEglSurface, mEglContext)) {\n"
                "                        checkEglErrors();\n"
                "                        return;\n"
                "                    }\n"
                "                    if (canvas.getWidth() != vw || canvas.getHeight() != vh) {\n"
                "                        canvas.setViewport(vw, vh);\n"
                "                    }\n"
                "                    mGL.glDisable(GL_SCISSOR_TEST);\n"
                "                    mGL.glClearColor(0, 0, 0, 0);\n"
                "                    mGL.glClear(GL_COLOR_BUFFER_BIT);\n"
                "                    mGL.glEnable(GL_SCISSOR_TEST);\n\n"
                "                    dirty.setEmpty();\n"
                "                    mIsAnimating = false;\n"
                "                    mAttachInfo.mDrawingTime = SystemClock.uptimeMillis();\n"
                "                    mAttachInfo.mIgnoreDirtyState = true;\n"
                "                    mView.mPrivateFlags |= View.DRAWN;\n\n"
                "                    int saveCount = canvas.save(Canvas.MATRIX_SAVE_FLAG);\n"
                "                    try {\n"
                "                        canvas.translate(0, -yoff);\n"
                "                        if (mTranslator != null) {\n"
                "                            mTranslator.translateCanvas(canvas);\n"
                "                        }\n"
                "                        canvas.setScreenDensity(scalingRequired\n"
                "                                ? DisplayMetrics.DENSITY_DEVICE : 0);\n"
                "                        mView.draw(canvas);\n"
                "                        if (Config.DEBUG && ViewDebug.consistencyCheckEnabled) {\n"
                "                            mView.dispatchConsistencyCheck(ViewDebug.CONSISTENCY_DRAWING);\n"
                "                        }\n"
                "                    } finally {\n"
                "                        canvas.restoreToCount(saveCount);\n"
                "                    }\n\n"
                "                    mAttachInfo.mIgnoreDirtyState = false;\n\n"
                "                    canvas.flushGL();\n"
                "                    mEgl.eglSwapBuffers(mEglDisplay, mEglSurface);\n"
                "                    checkEglErrors();\n\n"
                "                    if (SHOW_FPS || Config.DEBUG && ViewDebug.showFps) {\n"
                "                        int now = (int)SystemClock.elapsedRealtime();\n"
                "                        if (sDrawTime != 0) {\n"
                "                            nativeShowFPS(canvas, now - sDrawTime);\n"
                "                        }\n"
                "                        sDrawTime = now;\n"
                "                    }\n"
                "                }\n"
                "            }\n"
                "            if (scrolling) {\n"
                "                mFullRedrawNeeded = true;\n"
                "                scheduleTraversals();\n"
                "            }\n"
                "            return;\n"
                "        }",
            ),
            (
                "                    if (mGlWanted) {\n"
                "                        checkEglErrors();\n"
                "                        // we lost the gl context, so recreate it.\n"
                "                        if (mGlWanted && !mUseGL) {\n"
                "                            initializeGL();",
                "                    if (mGlWanted && mSurface != null && mSurface.isValid()) {\n"
                "                        if (mEgl != null) {\n"
                "                            checkEglErrors();\n"
                "                        }\n"
                "                        // we lost the gl context, so recreate it.\n"
                "                        if (mGlWanted && !mUseGL) {\n"
                "                            initializeGL();",
            ),
        ],
    )

    # 6. frameworks/base/core/jni/android/graphics/NinePatchImpl.cpp
    patch_file(
        os.path.join(cm7, "frameworks/base/core/jni/android/graphics/NinePatchImpl.cpp"),
        "n72-hwui: SkNinePatch::DrawMesh",
        [
            (
                "    // if our canvas is GL, draw this as a mesh, which will be faster than\n"
                "    // in parts (which is faster for raster)\n"
                "    if (canvas && canvas->getViewport(NULL)) {\n"
                "        SkNinePatch::DrawMesh(canvas, bounds, bitmap,\n"
                "                              chunk.xDivs, chunk.numXDivs,\n"
                "                              chunk.yDivs, chunk.numYDivs,\n"
                "                              paint);\n"
                "        return;\n"
                "    }",
                "    // n72-hwui: SkNinePatch::DrawMesh strips leading 0 divs and inverts\n"
                "    // fixed vs. stretchable bands on 9-patches with xDivs[0]==0 or\n"
                "    // yDivs[0]==0 (e.g. popup_bottom_medium.9.png). Fall through to\n"
                "    // drawStretchyPatch, which emits batched drawBitmapRect/drawRect\n"
                "    // calls cleanly in libn72hwui.\n"
                "    if (false && canvas && canvas->getViewport(NULL)) {\n"
                "        SkNinePatch::DrawMesh(canvas, bounds, bitmap,\n"
                "                              chunk.xDivs, chunk.numXDivs,\n"
                "                              chunk.yDivs, chunk.numYDivs,\n"
                "                              paint);\n"
                "        return;\n"
                "    }",
            ),
        ],
    )

    # 7. frameworks/base/packages/SettingsProvider/src/com/android/providers/settings/DatabaseHelper.java
    patch_file(
        os.path.join(
            cm7,
            "frameworks/base/packages/SettingsProvider/src/com/android/providers/settings/DatabaseHelper.java",
        ),
        "n72: default DEVICE_PROVISIONED=1",
        [
            (
                "            loadBooleanSetting(stmt, Settings.Secure.MOUNT_UMS_NOTIFY_ENABLED,\n"
                "                    R.bool.def_mount_ums_notify_enabled);",
                "            loadBooleanSetting(stmt, Settings.Secure.MOUNT_UMS_NOTIFY_ENABLED,\n"
                "                    R.bool.def_mount_ums_notify_enabled);\n\n"
                "            // n72: default DEVICE_PROVISIONED=1 (no SetupWizard)\n"
                "            loadSetting(stmt, Settings.Secure.DEVICE_PROVISIONED, 1);",
            ),
        ],
    )

    # 8. frameworks/base/services/java/com/android/server/MountService.java
    patch_file(
        os.path.join(cm7, "frameworks/base/services/java/com/android/server/MountService.java"),
        "n72: treat writable /mnt/sdcard",
        [
            (
                "                        if (st == VolumeState.NoMedia) {\n"
                "                            state = Environment.MEDIA_REMOVED;\n"
                "                        } else if (st == VolumeState.Idle) {",
                "                        if (st == VolumeState.NoMedia) {\n"
                "                            // n72: treat writable /mnt/sdcard bind-mount as MEDIA_MOUNTED\n"
                "                            if (\"/mnt/sdcard\".equals(path) && new java.io.File(path).canWrite()) {\n"
                "                                state = Environment.MEDIA_MOUNTED;\n"
                "                            } else {\n"
                "                                state = Environment.MEDIA_REMOVED;\n"
                "                            }\n"
                "                        } else if (st == VolumeState.Idle) {",
            ),
        ],
    )

    # 9. frameworks/base/core/java/android/hardware/SensorManager.java
    patch_file(
        os.path.join(cm7, "frameworks/base/core/java/android/hardware/SensorManager.java"),
        "n72: ignore SecurityException on setThreadPriority",
        [
            (
                "                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);",
                "                // n72: ignore SecurityException on setThreadPriority (mainline Linux RLIMIT_NICE)\n"
                "                try {\n"
                "                    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);\n"
                "                } catch (SecurityException ignored) {\n"
                "                }",
            ),
        ],
    )

    # 10. packages/apps/Settings/src/com/android/settings/DeviceInfoSettings.java
    patch_file(
        os.path.join(cm7, "packages/apps/Settings/src/com/android/settings/DeviceInfoSettings.java"),
        "n72: guard null DEFAULT_INPUT_METHOD",
        [
            (
                "        String currentIme = Settings.Secure.getString(getContentResolver(),\n"
                "                Settings.Secure.DEFAULT_INPUT_METHOD);\n"
                "        ComponentName component = ComponentName.unflattenFromString(currentIme);\n"
                "        Intent imeIntent = new Intent(component.getPackageName() + \".tutorial\");\n"
                "        PackageManager pm = getPackageManager();\n"
                "        List<ResolveInfo> tutorials = pm.queryIntentActivities(imeIntent, 0);\n"
                "        if(tutorials == null || tutorials.isEmpty()) {\n"
                "            getPreferenceScreen().removePreference(findPreference(\"system_tutorial\"));\n"
                "        }",
                "        // n72: guard null DEFAULT_INPUT_METHOD\n"
                "        String currentIme = Settings.Secure.getString(getContentResolver(),\n"
                "                Settings.Secure.DEFAULT_INPUT_METHOD);\n"
                "        ComponentName component = (currentIme != null)\n"
                "                ? ComponentName.unflattenFromString(currentIme) : null;\n"
                "        List<ResolveInfo> tutorials = null;\n"
                "        if (component != null) {\n"
                "            Intent imeIntent = new Intent(component.getPackageName() + \".tutorial\");\n"
                "            PackageManager pm = getPackageManager();\n"
                "            tutorials = pm.queryIntentActivities(imeIntent, 0);\n"
                "        }\n"
                "        if (tutorials == null || tutorials.isEmpty()) {\n"
                "            getPreferenceScreen().removePreference(findPreference(\"system_tutorial\"));\n"
                "        }",
            ),
        ],
    )


if __name__ == "__main__":
    main()
