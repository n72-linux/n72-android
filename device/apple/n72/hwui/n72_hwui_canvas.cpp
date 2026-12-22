/* SPDX-License-Identifier: MIT */
#include "n72_hwui.h"
#include "n72_hwui_atlas.h"
#include "n72_hwui_batch.h"

#include <EGL/egl.h>
#include <GLES/gl.h>
#include <GLES/glext.h>
#include <math.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "SkBitmap.h"
#include "SkCanvas.h"
#include "SkColor.h"
#include "SkColorFilter.h"
#include "SkColorPriv.h"
#include "SkDevice.h"
#include "SkDrawLooper.h"
#include "SkGlyphCache.h"
#include "SkMaskFilter.h"
#include "SkMatrix.h"
#include "SkPaint.h"
#include "SkPath.h"
#include "SkPathEffect.h"
#include "SkPicture.h"
#include "SkRect.h"
#include "SkRegion.h"
#include "SkScalar.h"
#include "SkShader.h"
#include "SkXfermode.h"

#include <cutils/log.h>

/* Resolved lazily via eglGetProcAddress to stay binary-compatible with CM7 libGLESv1_CM */
typedef void (GL_APIENTRY *PFN_glBindFramebufferOES)(GLenum target, GLuint framebuffer);
typedef void (GL_APIENTRY *PFN_glDeleteFramebuffersOES)(GLsizei n, const GLuint* framebuffers);
typedef void (GL_APIENTRY *PFN_glGenFramebuffersOES)(GLsizei n, GLuint* framebuffers);
typedef void (GL_APIENTRY *PFN_glFramebufferTexture2DOES)(GLenum target, GLenum attachment,
                                                          GLenum textarget, GLuint texture, GLint level);
typedef GLenum (GL_APIENTRY *PFN_glCheckFramebufferStatusOES)(GLenum target);

static pthread_once_t g_fbo_once = PTHREAD_ONCE_INIT;
static PFN_glBindFramebufferOES p_glBindFramebufferOES = NULL;
static PFN_glDeleteFramebuffersOES p_glDeleteFramebuffersOES = NULL;
static PFN_glGenFramebuffersOES p_glGenFramebuffersOES = NULL;
static PFN_glFramebufferTexture2DOES p_glFramebufferTexture2DOES = NULL;
static PFN_glCheckFramebufferStatusOES p_glCheckFramebufferStatusOES = NULL;
static bool g_fbo_avail = false;

static void init_fbo_procs(void)
{
    p_glBindFramebufferOES = (PFN_glBindFramebufferOES)eglGetProcAddress("glBindFramebufferOES");
    p_glDeleteFramebuffersOES = (PFN_glDeleteFramebuffersOES)eglGetProcAddress("glDeleteFramebuffersOES");
    p_glGenFramebuffersOES = (PFN_glGenFramebuffersOES)eglGetProcAddress("glGenFramebuffersOES");
    p_glFramebufferTexture2DOES = (PFN_glFramebufferTexture2DOES)eglGetProcAddress("glFramebufferTexture2DOES");
    p_glCheckFramebufferStatusOES = (PFN_glCheckFramebufferStatusOES)eglGetProcAddress("glCheckFramebufferStatusOES");
    g_fbo_avail = (p_glBindFramebufferOES && p_glDeleteFramebuffersOES &&
                   p_glGenFramebuffersOES && p_glFramebufferTexture2DOES &&
                   p_glCheckFramebufferStatusOES);
}

static bool map_xfermode(const SkPaint* paint, GLenum* outSrc, GLenum* outDst, bool* outSkip)
{
    *outSkip = false;
    SkXfermode* xm = paint ? paint->getXfermode() : NULL;
    if (!xm) {
        *outSrc = GL_ONE;
        *outDst = GL_ONE_MINUS_SRC_ALPHA;
        return true;
    }
    SkXfermode::Mode mode;
    if (!SkXfermode::IsMode(xm, &mode)) {
        return false;
    }
    switch (mode) {
    case SkXfermode::kClear_Mode:
        *outSrc = GL_ZERO;
        *outDst = GL_ZERO;
        return true;
    case SkXfermode::kSrc_Mode:
        *outSrc = GL_ONE;
        *outDst = GL_ZERO;
        return true;
    case SkXfermode::kDst_Mode:
        *outSkip = true;
        *outSrc = GL_ZERO;
        *outDst = GL_ONE;
        return true;
    case SkXfermode::kSrcOver_Mode:
        *outSrc = GL_ONE;
        *outDst = GL_ONE_MINUS_SRC_ALPHA;
        return true;
    case SkXfermode::kDstOver_Mode:
        *outSrc = GL_ONE_MINUS_DST_ALPHA;
        *outDst = GL_ONE;
        return true;
    case SkXfermode::kSrcIn_Mode:
        *outSrc = GL_DST_ALPHA;
        *outDst = GL_ZERO;
        return true;
    case SkXfermode::kSrcOut_Mode:
        *outSrc = GL_ONE_MINUS_DST_ALPHA;
        *outDst = GL_ZERO;
        return true;
    case SkXfermode::kDstIn_Mode:
        *outSrc = GL_ZERO;
        *outDst = GL_SRC_ALPHA;
        return true;
    case SkXfermode::kDstOut_Mode:
        *outSrc = GL_ZERO;
        *outDst = GL_ONE_MINUS_SRC_ALPHA;
        return true;
    case SkXfermode::kPlus_Mode:
        *outSrc = GL_ONE;
        *outDst = GL_ONE;
        return true;
    default:
        return false;
    }
}

static void color_to_premul(SkColor c, uint8_t rgba[4])
{
    uint32_t a = SkColorGetA(c);
    uint32_t r = SkColorGetR(c);
    uint32_t g = SkColorGetG(c);
    uint32_t b = SkColorGetB(c);
    rgba[0] = (uint8_t)((r * a + 127u) / 255u);
    rgba[1] = (uint8_t)((g * a + 127u) / 255u);
    rgba[2] = (uint8_t)((b * a + 127u) / 255u);
    rgba[3] = (uint8_t)a;
}

static uint64_t hash_bytes_64(uint64_t h, const void* data, size_t len)
{
    const uint8_t* p = (const uint8_t*)data;
    for (size_t i = 0; i < len; i++) {
        h ^= p[i];
        h *= 1099511628211ULL;
    }
    return h;
}

enum { MAX_GRADIENTS = 256, MAX_GRAD_STOPS = 8 };

struct N72LinearGrad {
    const void* shader;
    float x0, y0, x1, y1;
    uint32_t colors[MAX_GRAD_STOPS];
    float pos[MAX_GRAD_STOPS];
    int count;
    int tileMode;
    uint32_t useSeq;
};

static pthread_mutex_t g_gradLock = PTHREAD_MUTEX_INITIALIZER;
static N72LinearGrad g_grads[MAX_GRADIENTS];
static uint32_t g_gradSeq = 0;

static bool lookup_linear_gradient(const void* shader, N72LinearGrad* out)
{
    if (!shader) {
        return false;
    }
    pthread_mutex_lock(&g_gradLock);
    for (int i = 0; i < MAX_GRADIENTS; i++) {
        if (g_grads[i].shader == shader) {
            g_grads[i].useSeq = ++g_gradSeq;
            *out = g_grads[i];
            pthread_mutex_unlock(&g_gradLock);
            return true;
        }
    }
    pthread_mutex_unlock(&g_gradLock);
    return false;
}

struct N72AxisGrad {
    bool vertical;
    int count;
    float stops[MAX_GRAD_STOPS];
    uint32_t cols[MAX_GRAD_STOPS];
};

static bool prepare_axis_linear_grad(const SkPaint& paint, N72AxisGrad* out)
{
    SkShader* shader = paint.getShader();
    if (!shader || paint.getStyle() != SkPaint::kFill_Style ||
        paint.getColorFilter() || paint.getMaskFilter() || paint.getPathEffect()) {
        return false;
    }

    N72LinearGrad grad;
    if (!lookup_linear_gradient(shader, &grad)) {
        return false;
    }
    if (grad.tileMode != SkShader::kClamp_TileMode ||
        grad.count < 2 || grad.count > MAX_GRAD_STOPS) {
        return false;
    }

    float gx0 = grad.x0, gy0 = grad.y0;
    float gx1 = grad.x1, gy1 = grad.y1;
    SkMatrix lm;
    if (shader->getLocalMatrix(&lm)) {
        if (lm.getType() & SkMatrix::kPerspective_Mask) {
            return false;
        }
        SkPoint pts[2];
        pts[0].set(SkFloatToScalar(gx0), SkFloatToScalar(gy0));
        pts[1].set(SkFloatToScalar(gx1), SkFloatToScalar(gy1));
        lm.mapPoints(pts, 2);
        gx0 = SkScalarToFloat(pts[0].fX);
        gy0 = SkScalarToFloat(pts[0].fY);
        gx1 = SkScalarToFloat(pts[1].fX);
        gy1 = SkScalarToFloat(pts[1].fY);
    }

    bool vertical = (fabsf(gx1 - gx0) < 1e-3f && fabsf(gy1 - gy0) > 1e-3f);
    bool horizontal = (!vertical && fabsf(gy1 - gy0) < 1e-3f && fabsf(gx1 - gx0) > 1e-3f);
    if (!vertical && !horizontal) {
        return false;
    }

    float a0 = vertical ? gy0 : gx0;
    float a1 = vertical ? gy1 : gx1;
    float span = a1 - a0;
    int n = grad.count;
    out->vertical = vertical;
    out->count = n;
    if (span > 0.0f) {
        for (int i = 0; i < n; i++) {
            out->stops[i] = a0 + grad.pos[i] * span;
            out->cols[i] = grad.colors[i];
        }
    } else {
        for (int i = 0; i < n; i++) {
            int srcIdx = (n - 1) - i;
            out->stops[i] = a0 + grad.pos[srcIdx] * span;
            out->cols[i] = grad.colors[srcIdx];
        }
    }
    return true;
}

static void eval_grad_color(float axisPos, const float stops[], const uint32_t colors[],
                            int count, uint32_t paintAlpha,
                            uint8_t outRgba[4], uint8_t* outStraightAlpha)
{
    uint32_t a, r, g, b;
    if (axisPos <= stops[0] || count <= 1) {
        uint32_t c = colors[0];
        a = SkColorGetA(c);
        r = SkColorGetR(c);
        g = SkColorGetG(c);
        b = SkColorGetB(c);
    } else if (axisPos >= stops[count - 1]) {
        uint32_t c = colors[count - 1];
        a = SkColorGetA(c);
        r = SkColorGetR(c);
        g = SkColorGetG(c);
        b = SkColorGetB(c);
    } else {
        int k = 0;
        while (k + 2 < count && axisPos > stops[k + 1]) {
            k++;
        }
        float span = stops[k + 1] - stops[k];
        float t = (span > 1e-6f) ? ((axisPos - stops[k]) / span) : 0.0f;
        if (t < 0.0f) t = 0.0f;
        if (t > 1.0f) t = 1.0f;
        uint32_t c0 = colors[k];
        uint32_t c1 = colors[k + 1];
        a = (uint32_t)((float)SkColorGetA(c0) + ((float)SkColorGetA(c1) - (float)SkColorGetA(c0)) * t + 0.5f);
        r = (uint32_t)((float)SkColorGetR(c0) + ((float)SkColorGetR(c1) - (float)SkColorGetR(c0)) * t + 0.5f);
        g = (uint32_t)((float)SkColorGetG(c0) + ((float)SkColorGetG(c1) - (float)SkColorGetG(c0)) * t + 0.5f);
        b = (uint32_t)((float)SkColorGetB(c0) + ((float)SkColorGetB(c1) - (float)SkColorGetB(c0)) * t + 0.5f);
    }
    uint32_t fa = (a * paintAlpha + 127u) / 255u;
    if (outStraightAlpha) {
        *outStraightAlpha = (uint8_t)fa;
    }
    outRgba[0] = (uint8_t)((r * fa + 127u) / 255u);
    outRgba[1] = (uint8_t)((g * fa + 127u) / 255u);
    outRgba[2] = (uint8_t)((b * fa + 127u) / 255u);
    outRgba[3] = (uint8_t)fa;
}

struct N72SharedCaches {
    N72GlyphAtlas glyphAtlas;
    N72TexCache texCache;
    N72OpCache opCache;

    void freeGl() {
        glyphAtlas.freeGl();
        texCache.freeGl();
        opCache.freeGl();
    }
    void abandonGl() {
        glyphAtlas.abandonGl();
        texCache.abandonGl();
        opCache.abandonGl();
    }
};

class N72HwuiCanvas : public SkCanvas {
public:
    N72HwuiCanvas();
    virtual ~N72HwuiCanvas();

    void flush();
    void freeGlResources();
    void abandonGlResources();
    static void freeContextCaches(bool dropShared);
    static void freeAllCaches();
    static void abandonAllCaches();

    virtual bool getViewport(SkIPoint* size) const;
    virtual bool setViewport(int width, int height);

    virtual int saveLayer(const SkRect* bounds, const SkPaint* paint,
                          SaveFlags flags = kARGB_ClipLayer_SaveFlag);
    virtual void restore();

    virtual void drawPaint(const SkPaint& paint);
    virtual void drawPoints(PointMode mode, size_t count, const SkPoint pts[],
                            const SkPaint& paint);
    virtual void drawRect(const SkRect& rect, const SkPaint& paint);
    virtual void drawPath(const SkPath& path, const SkPaint& paint);
    virtual void drawBitmap(const SkBitmap& bitmap, SkScalar left, SkScalar top,
                            const SkPaint* paint = NULL);
    virtual void drawBitmapRect(const SkBitmap& bitmap, const SkIRect* src,
                                const SkRect& dst, const SkPaint* paint = NULL);
    virtual void drawBitmapMatrix(const SkBitmap& bitmap, const SkMatrix& m,
                                  const SkPaint* paint = NULL);
    virtual void drawSprite(const SkBitmap& bitmap, int left, int top,
                            const SkPaint* paint = NULL);
    virtual void drawText(const void* text, size_t byteLength, SkScalar x,
                          SkScalar y, const SkPaint& paint);
    virtual void drawPosText(const void* text, size_t byteLength,
                             const SkPoint pos[], const SkPaint& paint);
    virtual void drawPosTextH(const void* text, size_t byteLength,
                              const SkScalar xpos[], SkScalar constY,
                              const SkPaint& paint);
    virtual void drawTextOnPath(const void* text, size_t byteLength,
                                const SkPath& path, const SkMatrix* matrix,
                                const SkPaint& paint);
    virtual void drawPicture(SkPicture& picture);
    virtual void drawVertices(VertexMode vmode, int vertexCount,
                              const SkPoint vertices[], const SkPoint texs[],
                              const SkColor colors[], SkXfermode* xmode,
                              const uint16_t indices[], int indexCount,
                              const SkPaint& paint);

private:
    enum { MAX_LAYERS = 16, FBO_POOL_SIZE = 4 };

    struct LayerRec {
        int saveCount;
        bool active;
        bool isFbo;
        int fboIdx;
        GLuint prevFbo;
        int prevVw, prevVh, prevOx, prevOy;
        SkIRect bounds;
        uint8_t alpha;
        GLenum blendSrc;
        GLenum blendDst;
        SkPaint* swPaint;
        SkCanvas* swCanvas;
        SkBitmap swBitmap;
    };

    struct FboSlot {
        GLuint fbo;
        GLuint tex;
        int w;
        int h;
        bool inUse;
    };

    void emitClippedQuad(GLuint tex, GLenum src, GLenum dst,
                         const float xy[8], const float uv[8], const uint8_t rgba[4]);
    void emitClippedQuadColors(GLuint tex, GLenum src, GLenum dst,
                               const float xy[8], const float uv[8], const uint8_t rgba[16]);
    void emitClippedQuadInternal(GLuint tex, GLenum src, GLenum dst,
                                 const float xy[8], const float uv[8],
                                 const uint8_t* rgba, bool perVertexColor);
    void emitClippedTriangles(GLuint tex, GLenum src, GLenum dst,
                              const N72Vertex* verts, uint32_t count);

    void mapRectCorners(const SkMatrix& m, float l, float t, float r, float b, float xy[8]);
    bool tryDrawLinearGradientRect(float l, float t, float r, float b,
                                   const SkPaint& paint, GLenum bsrc, GLenum bdst);
    bool tryDrawConvexFillPath(const SkPath& path, const SkPaint& paint);
    void drawRectSinglePass(const SkRect& rect, const SkPaint& paint);
    void drawPaintSinglePass(const SkPaint& paint);
    void drawBitmapQuad(const SkBitmap& bitmap, const SkIRect* src,
                        const SkRect& dst, const SkMatrix& m, const SkPaint* paint);
    void drawTextCore(const void* text, size_t byteLength,
                      SkScalar x, SkScalar y, const SkPoint* pos,
                      const SkScalar* xpos, SkScalar constY,
                      int textKind, const SkPaint& paint,
                      bool inLooper = false);

    enum FallbackKind {
        FB_PAINT = 1,
        FB_RECT = 2,
        FB_POINTS = 3,
        FB_PATH = 4,
        FB_BITMAP = 5,
        FB_TEXT = 6,
        FB_TEXT_POS = 7,
        FB_TEXT_POSH = 8,
        FB_TEXT_PATH = 9,
        FB_VERTICES = 10
    };

    struct FallbackArgs {
        const SkRect* rect;
        const SkIRect* isrc;
        const SkPath* path;
        const SkBitmap* bitmap;
        const SkMatrix* matrix;
        PointMode pointMode;
        size_t pointCount;
        const SkPoint* points;
        const void* text;
        size_t byteLength;
        SkScalar x, y;
        const SkScalar* xpos;
        VertexMode vmode;
        int vertexCount;
        const SkPoint* texs;
        const SkColor* colors;
        SkXfermode* xmode;
        const uint16_t* indices;
        int indexCount;
    };

    void runFallback(FallbackKind kind, const SkRect* localBounds,
                     const SkPaint* paint, const FallbackArgs& args,
                     uint64_t cacheKey);
    int allocFboSlot(int w, int h);
    uint8_t* ensureSwScratch(size_t bytes);
    void flushBatcher() {
        bool hadWork = !mBatcher.empty();
        sSharedCaches.glyphAtlas.commitUploads();
        mBatcher.flush();
        if (hadWork) {
            sSharedCaches.glyphAtlas.markSubmitted();
        }
        mScratchPending = 0;
    }
    static void beforeAtlasResetCb(void* ctx) {
        static_cast<N72HwuiCanvas*>(ctx)->flushBatcher();
    }
    static void onAtlasFlipCb(GLuint oldTex, GLuint newTex, void* ctx) {
        static_cast<N72HwuiCanvas*>(ctx)->mBatcher.remapTexture(oldTex, newTex);
    }
    bool isInFboLayer() const {
        return mLayerDepth > 0 && mLayers[mLayerDepth - 1].active &&
               mLayers[mLayerDepth - 1].isFbo;
    }
    bool isInSwLayer() const {
        return mLayerDepth > 0 && mLayers[mLayerDepth - 1].active &&
               !mLayers[mLayerDepth - 1].isFbo && mLayers[mLayerDepth - 1].swCanvas != NULL;
    }
    SkCanvas* prepareSwLayerCanvas();

    int mWidth;
    int mHeight;
    bool mInitialized;
    EGLContext mOwnerCtx;

    N72Batcher mBatcher;

    static N72SharedCaches sSharedCaches;

    LayerRec mLayers[MAX_LAYERS];
    int mLayerDepth;
    FboSlot mFboPool[FBO_POOL_SIZE];
    GLuint mCurrentFbo;
    int mScratchPending;

    uint8_t* mSwScratch;
    size_t mSwScratchCap;

    N72HwuiCanvas* mPrev;
    N72HwuiCanvas* mNext;

    static pthread_mutex_t sListLock;
    static N72HwuiCanvas* sListHead;
};

N72SharedCaches N72HwuiCanvas::sSharedCaches;
pthread_mutex_t N72HwuiCanvas::sListLock = PTHREAD_MUTEX_INITIALIZER;
N72HwuiCanvas* N72HwuiCanvas::sListHead = NULL;

N72HwuiCanvas::N72HwuiCanvas()
    : mWidth(0),
      mHeight(0),
      mInitialized(false),
      mOwnerCtx(eglGetCurrentContext()),
      mLayerDepth(0),
      mCurrentFbo(0),
      mScratchPending(0),
      mSwScratch(NULL),
      mSwScratchCap(0),
      mPrev(NULL),
      mNext(NULL)
{
    pthread_once(&g_fbo_once, init_fbo_procs);
    memset(mLayers, 0, sizeof(mLayers));
    memset(mFboPool, 0, sizeof(mFboPool));

    pthread_mutex_lock(&sListLock);
    mNext = sListHead;
    if (sListHead) {
        sListHead->mPrev = this;
    }
    sListHead = this;
    pthread_mutex_unlock(&sListLock);
}

N72HwuiCanvas::~N72HwuiCanvas()
{
    for (int i = mLayerDepth - 1; i >= 0; i--) {
        delete mLayers[i].swCanvas;
        mLayers[i].swCanvas = NULL;
        delete mLayers[i].swPaint;
        mLayers[i].swPaint = NULL;
    }
    mLayerDepth = 0;

    pthread_mutex_lock(&sListLock);
    if (mPrev) {
        mPrev->mNext = mNext;
    } else if (sListHead == this) {
        sListHead = mNext;
    }
    if (mNext) {
        mNext->mPrev = mPrev;
    }
    mPrev = NULL;
    mNext = NULL;
    pthread_mutex_unlock(&sListLock);

    abandonGlResources();
    free(mSwScratch);
    mSwScratch = NULL;
}

uint8_t* N72HwuiCanvas::ensureSwScratch(size_t bytes)
{
    if (bytes > mSwScratchCap) {
        uint8_t* p = (uint8_t*)realloc(mSwScratch, bytes);
        if (!p) {
            return NULL;
        }
        mSwScratch = p;
        mSwScratchCap = bytes;
    }
    return mSwScratch;
}

void N72HwuiCanvas::freeGlResources()
{
    for (int i = 0; i < FBO_POOL_SIZE; i++) {
        if (mFboPool[i].fbo && g_fbo_avail) {
            p_glDeleteFramebuffersOES(1, &mFboPool[i].fbo);
        }
        if (mFboPool[i].tex) {
            glDeleteTextures(1, &mFboPool[i].tex);
        }
        memset(&mFboPool[i], 0, sizeof(mFboPool[i]));
    }
    mBatcher.beginFrame(mWidth, mHeight, 0, 0);
}

void N72HwuiCanvas::abandonGlResources()
{
    memset(mFboPool, 0, sizeof(mFboPool));
    mBatcher.beginFrame(mWidth, mHeight, 0, 0);
}

bool N72HwuiCanvas::getViewport(SkIPoint* size) const
{
    if (size) {
        size->set(mWidth, mHeight);
    }
    return true;
}

bool N72HwuiCanvas::setViewport(int width, int height)
{
    if (width < 0) width = 0;
    if (height < 0) height = 0;
    mWidth = width;
    mHeight = height;

    /* Zero-pixel backing store: maintains SkCanvas transform + clip stacks with 0 RAM */
    SkBitmap dummy;
    dummy.setConfig(SkBitmap::kARGB_8888_Config, width, height);
    dummy.setIsOpaque(false);
    SkDevice* dev = new SkDevice(dummy);
    this->setDevice(dev)->unref();

    mBatcher.beginFrame(width, height, 0, 0);
    mInitialized = true;
    return true;
}

void N72HwuiCanvas::flush()
{
    mOwnerCtx = eglGetCurrentContext();
    flushBatcher();
    mBatcher.beginFrame(mWidth, mHeight, 0, 0);
}

SkCanvas* N72HwuiCanvas::prepareSwLayerCanvas()
{
    LayerRec& rec = mLayers[mLayerDepth - 1];
    SkRegion localClip(this->getTotalClip());
    localClip.translate(-rec.bounds.fLeft, -rec.bounds.fTop);
    rec.swCanvas->clipRegion(localClip, SkRegion::kReplace_Op);
    SkMatrix lm;
    lm.setTranslate(SkIntToScalar(-rec.bounds.fLeft), SkIntToScalar(-rec.bounds.fTop));
    lm.preConcat(this->getTotalMatrix());
    rec.swCanvas->setMatrix(lm);
    return rec.swCanvas;
}

void N72HwuiCanvas::mapRectCorners(const SkMatrix& m, float l, float t, float r, float b,
                                   float xy[8])
{
    SkPoint src[4];
    SkPoint dst[4];
    src[0].set(SkFloatToScalar(l), SkFloatToScalar(t));
    src[1].set(SkFloatToScalar(r), SkFloatToScalar(t));
    src[2].set(SkFloatToScalar(r), SkFloatToScalar(b));
    src[3].set(SkFloatToScalar(l), SkFloatToScalar(b));
    m.mapPoints(dst, src, 4);
    for (int i = 0; i < 4; i++) {
        xy[i * 2 + 0] = SkScalarToFloat(dst[i].fX);
        xy[i * 2 + 1] = SkScalarToFloat(dst[i].fY);
    }
}

static float bilerp_corner(float c0, float c1, float c2, float c3, float tx, float ty)
{
    float top = c0 + (c1 - c0) * tx;
    float bot = c3 + (c2 - c3) * tx;
    return top + (bot - top) * ty;
}

static bool clip_axis_aligned_quad(float xy[8], float uv[8], bool hasUv,
                                   uint8_t rgba[16], bool perVertexColor,
                                   float cl, float ct, float cr, float cb)
{
    if (fabsf(xy[1] - xy[3]) >= 1e-4f || fabsf(xy[5] - xy[7]) >= 1e-4f ||
        fabsf(xy[0] - xy[6]) >= 1e-4f || fabsf(xy[2] - xy[4]) >= 1e-4f ||
        xy[2] <= xy[0] || xy[5] <= xy[1]) {
        return false;
    }

    float x0 = xy[0], y0 = xy[1], x1 = xy[2], y1 = xy[5];
    float nx0 = fmaxf(x0, cl), ny0 = fmaxf(y0, ct);
    float nx1 = fminf(x1, cr), ny1 = fminf(y1, cb);
    if (nx1 <= nx0 || ny1 <= ny0) {
        return false;
    }

    float invW = 1.0f / (x1 - x0);
    float invH = 1.0f / (y1 - y0);
    float tx0 = (nx0 - x0) * invW;
    float tx1 = (nx1 - x0) * invW;
    float ty0 = (ny0 - y0) * invH;
    float ty1 = (ny1 - y0) * invH;

    xy[0] = nx0; xy[1] = ny0;
    xy[2] = nx1; xy[3] = ny0;
    xy[4] = nx1; xy[5] = ny1;
    xy[6] = nx0; xy[7] = ny1;

    if (hasUv && uv) {
        float srcUv[8];
        memcpy(srcUv, uv, sizeof(srcUv));
        const float tx[4] = { tx0, tx1, tx1, tx0 };
        const float ty[4] = { ty0, ty0, ty1, ty1 };
        for (int i = 0; i < 4; i++) {
            uv[i * 2 + 0] = bilerp_corner(srcUv[0], srcUv[2], srcUv[4], srcUv[6], tx[i], ty[i]);
            uv[i * 2 + 1] = bilerp_corner(srcUv[1], srcUv[3], srcUv[5], srcUv[7], tx[i], ty[i]);
        }
    }

    if (perVertexColor && rgba) {
        uint8_t srcRgba[16];
        memcpy(srcRgba, rgba, sizeof(srcRgba));
        const float tx[4] = { tx0, tx1, tx1, tx0 };
        const float ty[4] = { ty0, ty0, ty1, ty1 };
        for (int i = 0; i < 4; i++) {
            for (int ch = 0; ch < 4; ch++) {
                float v = bilerp_corner((float)srcRgba[0 + ch], (float)srcRgba[4 + ch],
                                        (float)srcRgba[8 + ch], (float)srcRgba[12 + ch],
                                        tx[i], ty[i]);
                int iv = (int)(v + 0.5f);
                if (iv < 0) iv = 0;
                if (iv > 255) iv = 255;
                rgba[i * 4 + ch] = (uint8_t)iv;
            }
        }
    }

    return true;
}

void N72HwuiCanvas::emitClippedQuadInternal(GLuint tex, GLenum src, GLenum dst,
                                            const float xy[8], const float uv[8],
                                            const uint8_t* rgba, bool perVertexColor)
{
    const SkRegion& clip = this->getTotalClip();
    if (clip.isEmpty()) {
        return;
    }

    int ox = mBatcher.originX();
    int oy = mBatcher.originY();
    int vw = mBatcher.viewWidth();
    int vh = mBatcher.viewHeight();

    float minX = xy[0], maxX = xy[0], minY = xy[1], maxY = xy[1];
    for (int i = 1; i < 4; i++) {
        if (xy[i * 2] < minX) minX = xy[i * 2];
        if (xy[i * 2] > maxX) maxX = xy[i * 2];
        if (xy[i * 2 + 1] < minY) minY = xy[i * 2 + 1];
        if (xy[i * 2 + 1] > maxY) maxY = xy[i * 2 + 1];
    }

    if (clip.isRect()) {
        SkIRect r = clip.getBounds();
        if (!r.intersect(ox, oy, ox + vw, oy + vh)) {
            return;
        }
        if (maxX <= (float)r.fLeft || minX >= (float)r.fRight ||
            maxY <= (float)r.fTop  || minY >= (float)r.fBottom) {
            return;
        }
        if (minX >= (float)r.fLeft && maxX <= (float)r.fRight &&
            minY >= (float)r.fTop  && maxY <= (float)r.fBottom) {
            if (perVertexColor) {
                mBatcher.addQuadColors(tex, src, dst, ox, oy, vw, vh, xy, uv, rgba);
            } else {
                mBatcher.addQuad(tex, src, dst, ox, oy, vw, vh, xy, uv, rgba);
            }
            return;
        }

        float cxy[8];
        float cuv[8];
        uint8_t crgba[16];
        memcpy(cxy, xy, sizeof(cxy));
        if (uv) {
            memcpy(cuv, uv, sizeof(cuv));
        }
        if (perVertexColor) {
            memcpy(crgba, rgba, sizeof(crgba));
        }
        if (clip_axis_aligned_quad(cxy, uv ? cuv : NULL, uv != NULL,
                                   perVertexColor ? crgba : NULL, perVertexColor,
                                   (float)r.fLeft, (float)r.fTop,
                                   (float)r.fRight, (float)r.fBottom)) {
            if (perVertexColor) {
                mBatcher.addQuadColors(tex, src, dst, ox, oy, vw, vh,
                                       cxy, uv ? cuv : NULL, crgba);
            } else {
                mBatcher.addQuad(tex, src, dst, ox, oy, vw, vh,
                                 cxy, uv ? cuv : NULL, rgba);
            }
        } else {
            if (perVertexColor) {
                mBatcher.addQuadColors(tex, src, dst, r.fLeft, r.fTop, r.width(), r.height(),
                                       xy, uv, rgba);
            } else {
                mBatcher.addQuad(tex, src, dst, r.fLeft, r.fTop, r.width(), r.height(),
                                 xy, uv, rgba);
            }
        }
        return;
    }

    SkIRect qBounds;
    qBounds.set((int)floorf(minX), (int)floorf(minY),
                (int)ceilf(maxX), (int)ceilf(maxY));

    SkRegion::Iterator it(clip);
    for (; !it.done(); it.next()) {
        SkIRect r = it.rect();
        if (r.intersect(ox, oy, ox + vw, oy + vh) && SkIRect::Intersects(r, qBounds)) {
            if (perVertexColor) {
                mBatcher.addQuadColors(tex, src, dst, r.fLeft, r.fTop, r.width(), r.height(),
                                       xy, uv, rgba);
            } else {
                mBatcher.addQuad(tex, src, dst, r.fLeft, r.fTop, r.width(), r.height(),
                                 xy, uv, rgba);
            }
        }
    }
}

void N72HwuiCanvas::emitClippedQuad(GLuint tex, GLenum src, GLenum dst,
                                    const float xy[8], const float uv[8],
                                    const uint8_t rgba[4])
{
    emitClippedQuadInternal(tex, src, dst, xy, uv, rgba, false);
}

void N72HwuiCanvas::emitClippedQuadColors(GLuint tex, GLenum src, GLenum dst,
                                          const float xy[8], const float uv[8],
                                          const uint8_t rgba[16])
{
    emitClippedQuadInternal(tex, src, dst, xy, uv, rgba, true);
}

void N72HwuiCanvas::emitClippedTriangles(GLuint tex, GLenum src, GLenum dst,
                                         const N72Vertex* verts, uint32_t count)
{
    const SkRegion& clip = this->getTotalClip();
    if (clip.isEmpty() || count == 0) {
        return;
    }
    int ox = mBatcher.originX();
    int oy = mBatcher.originY();
    int vw = mBatcher.viewWidth();
    int vh = mBatcher.viewHeight();

    if (clip.isRect()) {
        SkIRect r = clip.getBounds();
        if (!r.intersect(ox, oy, ox + vw, oy + vh)) {
            return;
        }
        float minX = verts[0].x, maxX = verts[0].x;
        float minY = verts[0].y, maxY = verts[0].y;
        for (uint32_t i = 1; i < count; i++) {
            if (verts[i].x < minX) minX = verts[i].x;
            if (verts[i].x > maxX) maxX = verts[i].x;
            if (verts[i].y < minY) minY = verts[i].y;
            if (verts[i].y > maxY) maxY = verts[i].y;
        }
        if (maxX <= (float)r.fLeft || minX >= (float)r.fRight ||
            maxY <= (float)r.fTop  || minY >= (float)r.fBottom) {
            return;
        }
        if (minX >= (float)r.fLeft && maxX <= (float)r.fRight &&
            minY >= (float)r.fTop  && maxY <= (float)r.fBottom) {
            mBatcher.addTriangles(tex, src, dst, ox, oy, vw, vh, verts, count);
        } else {
            mBatcher.addTriangles(tex, src, dst, r.fLeft, r.fTop, r.width(), r.height(),
                                  verts, count);
        }
        return;
    }
    SkRegion::Iterator it(clip);
    for (; !it.done(); it.next()) {
        SkIRect r = it.rect();
        if (r.intersect(ox, oy, ox + vw, oy + vh)) {
            mBatcher.addTriangles(tex, src, dst, r.fLeft, r.fTop, r.width(), r.height(),
                                  verts, count);
        }
    }
}

int N72HwuiCanvas::allocFboSlot(int w, int h)
{
    if (!g_fbo_avail || w <= 0 || h <= 0 || w > 1024 || h > 1024) {
        return -1;
    }
    int slot = -1;
    for (int i = 0; i < FBO_POOL_SIZE; i++) {
        if (!mFboPool[i].inUse) {
            slot = i;
            break;
        }
    }
    if (slot < 0) {
        return -1;
    }
    FboSlot& f = mFboPool[slot];
    if (f.fbo == 0) {
        p_glGenFramebuffersOES(1, &f.fbo);
        glGenTextures(1, &f.tex);
        if (!f.fbo || !f.tex) {
            if (f.fbo) p_glDeleteFramebuffersOES(1, &f.fbo);
            if (f.tex) glDeleteTextures(1, &f.tex);
            f.fbo = 0;
            f.tex = 0;
            return -1;
        }
    }
    if (f.w < w || f.h < h) {
        int bw = (w < 64) ? 64 : ((w + 63) & ~63);
        int bh = (h < 64) ? 64 : ((h + 63) & ~63);
        if (bw > 1024) bw = 1024;
        if (bh > 1024) bh = 1024;
        int nw = (bw > f.w) ? bw : f.w;
        int nh = (bh > f.h) ? bh : f.h;
        glBindTexture(GL_TEXTURE_2D, f.tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, nw, nh, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
        f.w = nw;
        f.h = nh;
    }
    p_glBindFramebufferOES(GL_FRAMEBUFFER_OES, f.fbo);
    p_glFramebufferTexture2DOES(GL_FRAMEBUFFER_OES, GL_COLOR_ATTACHMENT0_OES,
                                GL_TEXTURE_2D, f.tex, 0);
    if (p_glCheckFramebufferStatusOES(GL_FRAMEBUFFER_OES) != GL_FRAMEBUFFER_COMPLETE_OES) {
        p_glBindFramebufferOES(GL_FRAMEBUFFER_OES, mCurrentFbo);
        return -1;
    }
    f.inUse = true;
    return slot;
}

int N72HwuiCanvas::saveLayer(const SkRect* bounds, const SkPaint* paint, SaveFlags flags)
{
    bool clipToLayer = (flags & kClipToLayer_SaveFlag) != 0;
    if (!paint || (paint->getAlpha() == 255 && !paint->getXfermode() &&
                   !paint->getColorFilter() && !paint->getMaskFilter())) {
        int count = this->SkCanvas::save(flags);
        if (clipToLayer && bounds != NULL) {
            this->SkCanvas::clipRect(*bounds, SkRegion::kIntersect_Op);
        }
        return count;
    }

    int count = this->SkCanvas::save(flags);
    int mySaveCount = this->getSaveCount();

    SkIRect ir = this->getTotalClip().getBounds();
    if (bounds) {
        SkRect mapped;
        this->getTotalMatrix().mapRect(&mapped, *bounds);
        SkIRect mappedI;
        mapped.roundOut(&mappedI);
        if (!ir.intersect(mappedI)) {
            ir.setEmpty();
        }
        if (clipToLayer) {
            this->SkCanvas::clipRect(*bounds, SkRegion::kIntersect_Op);
        }
    }

    int curOx = mBatcher.originX();
    int curOy = mBatcher.originY();
    int curVw = mBatcher.viewWidth();
    int curVh = mBatcher.viewHeight();
    if (!ir.intersect(curOx, curOy, curOx + curVw, curOy + curVh)) {
        ir.setEmpty();
    }

    if (mLayerDepth >= MAX_LAYERS) {
        return count;
    }

    LayerRec& rec = mLayers[mLayerDepth++];
    memset(&rec, 0, sizeof(rec));
    rec.saveCount = mySaveCount;
    rec.bounds = ir;
    rec.alpha = paint ? (uint8_t)paint->getAlpha() : 255;

    if (ir.isEmpty()) {
        rec.active = false;
        return count;
    }

    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    bool simpleBlend = map_xfermode(paint, &bsrc, &bdst, &skip) && !skip &&
                       (!paint || (!paint->getColorFilter() && !paint->getMaskFilter()));
    if (skip) {
        rec.active = false;
        return count;
    }

    rec.blendSrc = bsrc;
    rec.blendDst = bdst;
    rec.prevFbo = mCurrentFbo;
    rec.prevVw = curVw;
    rec.prevVh = curVh;
    rec.prevOx = curOx;
    rec.prevOy = curOy;

    /* Flush parent target BEFORE allocating/switching FBO or SW layer */
    flushBatcher();

    if (simpleBlend) {
        int slot = allocFboSlot(ir.width(), ir.height());
        if (slot >= 0) {
            GLuint newFbo = mFboPool[slot].fbo;
            p_glBindFramebufferOES(GL_FRAMEBUFFER_OES, newFbo);
            glEnable(GL_SCISSOR_TEST);
            glScissor(0, 0, ir.width(), ir.height());
            glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            glClear(GL_COLOR_BUFFER_BIT);

            mCurrentFbo = newFbo;
            mBatcher.beginFrame(ir.width(), ir.height(), ir.fLeft, ir.fTop);
            rec.active = true;
            rec.isFbo = true;
            rec.fboIdx = slot;
            return count;
        }
    }

    /* Software offscreen layer fallback for unsupported filters or >4 nested layers */
    rec.swBitmap.setConfig(SkBitmap::kARGB_8888_Config, ir.width(), ir.height());
    if (rec.swBitmap.allocPixels()) {
        rec.swBitmap.eraseColor(0);
        rec.swCanvas = new SkCanvas(rec.swBitmap);
        rec.active = (rec.swCanvas != NULL);
        rec.isFbo = false;
        rec.swPaint = paint ? new SkPaint(*paint) : NULL;
    } else {
        rec.active = false;
    }
    return count;
}

void N72HwuiCanvas::restore()
{
    if (mLayerDepth <= 0 || mLayers[mLayerDepth - 1].saveCount != this->getSaveCount()) {
        this->SkCanvas::restore();
        return;
    }
    LayerRec rec = mLayers[--mLayerDepth];

    if (!rec.active) {
        this->SkCanvas::restore();
        return;
    }

    if (rec.isFbo) {
        flushBatcher();
        p_glBindFramebufferOES(GL_FRAMEBUFFER_OES, rec.prevFbo);
        mCurrentFbo = rec.prevFbo;
        mBatcher.beginFrame(rec.prevVw, rec.prevVh, rec.prevOx, rec.prevOy);

        GLuint fboTex = mFboPool[rec.fboIdx].tex;
        this->SkCanvas::restore();

        float u1 = (float)rec.bounds.width() / (float)mFboPool[rec.fboIdx].w;
        float v1 = (float)rec.bounds.height() / (float)mFboPool[rec.fboIdx].h;
        float xy[8] = {
            (float)rec.bounds.fLeft,  (float)rec.bounds.fTop,
            (float)rec.bounds.fRight, (float)rec.bounds.fTop,
            (float)rec.bounds.fRight, (float)rec.bounds.fBottom,
            (float)rec.bounds.fLeft,  (float)rec.bounds.fBottom
        };
        /* GL FBO texture has bottom=0, top=v1 relative to Y-down parent ortho */
        float uv[8] = {
            0.0f, v1,
            u1,   v1,
            u1,   0.0f,
            0.0f, 0.0f
        };
        uint8_t a = rec.alpha;
        uint8_t rgba[4] = { a, a, a, a };
        emitClippedQuad(fboTex, rec.blendSrc, rec.blendDst, xy, uv, rgba);
        /* Composite immediately before returning FBO slot to the pool */
        flushBatcher();
        mFboPool[rec.fboIdx].inUse = false;
        return;
    }

    /* Software fallback layer restore */
    delete rec.swCanvas;
    rec.swCanvas = NULL;
    this->SkCanvas::restore();
    mBatcher.beginFrame(rec.prevVw, rec.prevVh, rec.prevOx, rec.prevOy);

    int w = rec.swBitmap.width();
    int h = rec.swBitmap.height();
    if (w > 0 && h > 0) {
        SkAutoLockPixels alp(rec.swBitmap);
        const uint32_t* px = (const uint32_t*)rec.swBitmap.getPixels();
        if (px) {
            if (mScratchPending >= N72OpCache::SCRATCH_SLOTS) {
                flushBatcher();
            }
            GLuint tex = sSharedCaches.opCache.uploadScratch(w, h, px);
            if (tex) {
                mScratchPending++;
                float xy[8] = {
                    (float)rec.bounds.fLeft,  (float)rec.bounds.fTop,
                    (float)(rec.bounds.fLeft + w), (float)rec.bounds.fTop,
                    (float)(rec.bounds.fLeft + w), (float)(rec.bounds.fTop + h),
                    (float)rec.bounds.fLeft,  (float)(rec.bounds.fTop + h)
                };
                static const float uv[8] = { 0, 0, 1, 0, 1, 1, 0, 1 };
                uint8_t a = rec.swPaint ? (uint8_t)rec.swPaint->getAlpha() : 255;
                uint8_t rgba[4] = { a, a, a, a };
                emitClippedQuad(tex, rec.blendSrc, rec.blendDst, xy, uv, rgba);
            }
        }
    }
    delete rec.swPaint;
}

void N72HwuiCanvas::runFallback(FallbackKind kind, const SkRect* localBounds,
                                const SkPaint* paint, const FallbackArgs& args,
                                uint64_t cacheKey)
{
    const SkRegion& clip = this->getTotalClip();
    if (clip.isEmpty()) {
        return;
    }

    int ox = mBatcher.originX();
    int oy = mBatcher.originY();
    int vw = mBatcher.viewWidth();
    int vh = mBatcher.viewHeight();

    SkIRect viewport = clip.getBounds();
    if (!viewport.intersect(ox, oy, ox + vw, oy + vh)) {
        return;
    }

    SkIRect target = viewport;
    bool useFullUncachedBounds = false;
    SkIRect fullDevI;
    if (localBounds) {
        SkRect devR;
        this->getTotalMatrix().mapRect(&devR, *localBounds);
        float margin = 3.0f;
        if (paint && paint->getStyle() != SkPaint::kFill_Style) {
            margin += SkScalarToFloat(paint->getStrokeWidth()) * 0.75f + 2.0f;
        }
        if (paint && paint->getMaskFilter()) {
            margin += 16.0f;
        }
        devR.inset(SkFloatToScalar(-margin), SkFloatToScalar(-margin));
        devR.roundOut(&fullDevI);
        if (!target.intersect(fullDevI)) {
            return;
        }
        if (cacheKey != 0 && clip.isRect() &&
            fullDevI.width() > 0 && fullDevI.height() > 0 &&
            fullDevI.width() <= 384 && fullDevI.height() <= 384) {
            /* Cache the full unclipped drawable so sliding cards reuse 1 GPU quad without thrashing */
            target = fullDevI;
            useFullUncachedBounds = true;
        } else {
            /* Never poison N72OpCache with viewport-clipped partial bitmaps */
            cacheKey = 0;
        }
    } else {
        cacheKey = 0;
    }

    int w = target.width();
    int h = target.height();
    if (w <= 0 || h <= 0) {
        return;
    }
    if (w > 1024) w = 1024;
    if (h > 1024) h = 1024;

    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    if (!map_xfermode(paint, &bsrc, &bdst, &skip)) {
        /* Complex xfermodes composite over transparent scratch bitmap cleanly as SrcOver */
        bsrc = GL_ONE;
        bdst = GL_ONE_MINUS_SRC_ALPHA;
    }
    if (skip) {
        return;
    }

    int cachedW = 0, cachedH = 0;
    GLuint tex = (cacheKey != 0) ? sSharedCaches.opCache.lookup(cacheKey, &cachedW, &cachedH) : 0;
    if (tex != 0 && cachedW == w && cachedH == h) {
        float xy[8] = {
            (float)target.fLeft,  (float)target.fTop,
            (float)(target.fLeft + w), (float)target.fTop,
            (float)(target.fLeft + w), (float)(target.fTop + h),
            (float)target.fLeft,  (float)(target.fTop + h)
        };
        static const float uv[8] = { 0, 0, 1, 0, 1, 1, 0, 1 };
        uint8_t rgba[4] = { 255, 255, 255, 255 };
        emitClippedQuad(tex, bsrc, bdst, xy, uv, rgba);
        return;
    }

    uint8_t* pixels = ensureSwScratch((size_t)w * (size_t)h * 4u);
    if (!pixels) {
        return;
    }

    SkBitmap bm;
    bm.setConfig(SkBitmap::kARGB_8888_Config, w, h, w * 4);
    bm.setPixels(pixels);
    memset(pixels, 0, (size_t)w * (size_t)h * 4u);

    SkCanvas sw(bm);
    if (!useFullUncachedBounds && !clip.isRect()) {
        SkRegion localClip(clip);
        localClip.translate(-target.fLeft, -target.fTop);
        sw.clipRegion(localClip, SkRegion::kReplace_Op);
    }
    sw.translate(SkIntToScalar(-target.fLeft), SkIntToScalar(-target.fTop));
    sw.concat(this->getTotalMatrix());

    SkPaint fallbackPaint;
    SkPaint p(paint ? *paint : fallbackPaint);
    p.setLooper(NULL);
    if (bsrc != GL_ONE || bdst != GL_ONE_MINUS_SRC_ALPHA) {
        p.setXfermode(NULL);
    }

    switch (kind) {
    case FB_PAINT:
        sw.drawPaint(p);
        break;
    case FB_RECT:
        sw.drawRect(*args.rect, p);
        break;
    case FB_POINTS:
        sw.drawPoints(args.pointMode, args.pointCount, args.points, p);
        break;
    case FB_PATH:
        sw.drawPath(*args.path, p);
        break;
    case FB_BITMAP:
        if (args.matrix) {
            sw.drawBitmapMatrix(*args.bitmap, *args.matrix, &p);
        } else if (args.rect) {
            sw.drawBitmapRect(*args.bitmap, args.isrc, *args.rect, &p);
        }
        break;
    case FB_TEXT:
        sw.drawText(args.text, args.byteLength, args.x, args.y, p);
        break;
    case FB_TEXT_POS:
        sw.drawPosText(args.text, args.byteLength, args.points, p);
        break;
    case FB_TEXT_POSH:
        sw.drawPosTextH(args.text, args.byteLength, args.xpos, args.y, p);
        break;
    case FB_TEXT_PATH:
        sw.drawTextOnPath(args.text, args.byteLength, *args.path, args.matrix, p);
        break;
    case FB_VERTICES:
        sw.drawVertices(args.vmode, args.vertexCount, args.points, args.texs,
                        args.colors, args.xmode, args.indices, args.indexCount, p);
        break;
    }

    if (cacheKey != 0) {
        tex = sSharedCaches.opCache.uploadCached(cacheKey, w, h, (const uint32_t*)pixels,
                                                 beforeAtlasResetCb, this);
    } else {
        if (mScratchPending >= N72OpCache::SCRATCH_SLOTS) {
            flushBatcher();
        }
        tex = sSharedCaches.opCache.uploadScratch(w, h, (const uint32_t*)pixels);
        if (tex) {
            mScratchPending++;
        }
    }
    if (!tex) {
        return;
    }

    float xy[8] = {
        (float)target.fLeft,  (float)target.fTop,
        (float)(target.fLeft + w), (float)target.fTop,
        (float)(target.fLeft + w), (float)(target.fTop + h),
        (float)target.fLeft,  (float)(target.fTop + h)
    };
    static const float uv[8] = { 0, 0, 1, 0, 1, 1, 0, 1 };
    uint8_t rgba[4] = { 255, 255, 255, 255 };
    emitClippedQuad(tex, bsrc, bdst, xy, uv, rgba);
}

void N72HwuiCanvas::drawPaintSinglePass(const SkPaint& paint)
{
    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    if (!map_xfermode(&paint, &bsrc, &bdst, &skip)) {
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        runFallback(FB_PAINT, NULL, &paint, a, 0);
        return;
    }
    if (skip) {
        return;
    }

    if (paint.getShader() || paint.getColorFilter() ||
        paint.getMaskFilter() || paint.getPathEffect()) {
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        runFallback(FB_PAINT, NULL, &paint, a, 0);
        return;
    }

    SkColor c = paint.getColor();
    if (SkColorGetA(c) == 0 && bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA) {
        return;
    }
    if (bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA && SkColorGetA(c) == 255) {
        bdst = GL_ZERO;
    }

    SkIRect cb = this->getTotalClip().getBounds();
    int ox = mBatcher.originX();
    int oy = mBatcher.originY();
    int vw = mBatcher.viewWidth();
    int vh = mBatcher.viewHeight();
    if (!cb.intersect(ox, oy, ox + vw, oy + vh)) {
        return;
    }

    float xy[8] = {
        (float)cb.fLeft,  (float)cb.fTop,
        (float)cb.fRight, (float)cb.fTop,
        (float)cb.fRight, (float)cb.fBottom,
        (float)cb.fLeft,  (float)cb.fBottom
    };
    uint8_t rgba[4];
    color_to_premul(c, rgba);
    emitClippedQuad(0, bsrc, bdst, xy, NULL, rgba);
}

void N72HwuiCanvas::drawPaint(const SkPaint& paint)
{
    if (!this->getDevice()) {
        this->SkCanvas::drawPaint(paint);
        return;
    }
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawPaint(paint);
        return;
    }
    if (SkDrawLooper* looper = paint.getLooper()) {
        SkPaint tmp(paint);
        tmp.setLooper(NULL);
        looper->init(this, &tmp);
        while (looper->next()) {
            drawPaintSinglePass(tmp);
        }
        looper->restore();
        return;
    }
    drawPaintSinglePass(paint);
}

bool N72HwuiCanvas::tryDrawLinearGradientRect(float l, float t, float r, float b,
                                              const SkPaint& paint, GLenum bsrc, GLenum bdst)
{
    N72AxisGrad ag;
    if (!prepare_axis_linear_grad(paint, &ag)) {
        return false;
    }

    float rStart = ag.vertical ? t : l;
    float rEnd = ag.vertical ? b : r;
    if (rEnd <= rStart) {
        return true;
    }

    float cuts[MAX_GRAD_STOPS + 2];
    int nCuts = 0;
    cuts[nCuts++] = rStart;
    for (int i = 0; i < ag.count; i++) {
        if (ag.stops[i] > cuts[nCuts - 1] + 1e-3f && ag.stops[i] < rEnd - 1e-3f) {
            cuts[nCuts++] = ag.stops[i];
        }
    }
    cuts[nCuts++] = rEnd;

    const SkMatrix& m = this->getTotalMatrix();
    uint32_t paintAlpha = (uint32_t)paint.getAlpha();

    for (int s = 0; s + 1 < nCuts; s++) {
        float c0 = cuts[s];
        float c1 = cuts[s + 1];
        uint8_t rgba0[4], rgba1[4];
        uint8_t aStart = 0, aEnd = 0;
        eval_grad_color(c0, ag.stops, ag.cols, ag.count, paintAlpha, rgba0, &aStart);
        eval_grad_color(c1, ag.stops, ag.cols, ag.count, paintAlpha, rgba1, &aEnd);

        if (bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA &&
            aStart == 0 && aEnd == 0) {
            continue;
        }
        GLenum bandSrc = bsrc;
        GLenum bandDst = bdst;
        if (bandSrc == GL_ONE && bandDst == GL_ONE_MINUS_SRC_ALPHA &&
            aStart == 255 && aEnd == 255) {
            bandDst = GL_ZERO;
        }

        float xy[8];
        uint8_t cornerRgba[16];
        if (ag.vertical) {
            mapRectCorners(m, l, c0, r, c1, xy);
            memcpy(cornerRgba + 0, rgba0, 4);
            memcpy(cornerRgba + 4, rgba0, 4);
            memcpy(cornerRgba + 8, rgba1, 4);
            memcpy(cornerRgba + 12, rgba1, 4);
        } else {
            mapRectCorners(m, c0, t, c1, b, xy);
            memcpy(cornerRgba + 0, rgba0, 4);
            memcpy(cornerRgba + 4, rgba1, 4);
            memcpy(cornerRgba + 8, rgba1, 4);
            memcpy(cornerRgba + 12, rgba0, 4);
        }
        emitClippedQuadColors(0, bandSrc, bandDst, xy, NULL, cornerRgba);
    }
    return true;
}

void N72HwuiCanvas::drawRectSinglePass(const SkRect& rect, const SkPaint& paint)
{
    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    if (!map_xfermode(&paint, &bsrc, &bdst, &skip)) {
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        a.rect = &rect;
        runFallback(FB_RECT, &rect, &paint, a, 0);
        return;
    }
    if (skip) {
        return;
    }

    if (paint.getShader() && bsrc == GL_ZERO && bdst == GL_ONE_MINUS_SRC_ALPHA && !isInFboLayer()) {
        /* Unclipped View fadingEdge pass over screen framebuffer: avoid erasing background */
        return;
    }

    float l = SkScalarToFloat(rect.fLeft);
    float t = SkScalarToFloat(rect.fTop);
    float r = SkScalarToFloat(rect.fRight);
    float b = SkScalarToFloat(rect.fBottom);
    if (l > r) { float tmp = l; l = r; r = tmp; }
    if (t > b) { float tmp = t; t = b; b = tmp; }

    if (paint.getShader() && tryDrawLinearGradientRect(l, t, r, b, paint, bsrc, bdst)) {
        return;
    }

    if (paint.getShader() || paint.getColorFilter() ||
        paint.getMaskFilter() || paint.getPathEffect()) {
        uint64_t key = 14695981039346656037ULL;
        if (paint.getShader()) {
            float dims[4] = {
                SkScalarToFloat(rect.fLeft), SkScalarToFloat(rect.fTop),
                SkScalarToFloat(rect.fRight), SkScalarToFloat(rect.fBottom)
            };
            SkColor c = paint.getColor();
            void* sh = paint.getShader();
            uint32_t st = (uint32_t)paint.getStyle();
            key = hash_bytes_64(key, dims, sizeof(dims));
            key = hash_bytes_64(key, &c, sizeof(c));
            key = hash_bytes_64(key, &sh, sizeof(sh));
            key = hash_bytes_64(key, &st, sizeof(st));
            key = hash_bytes_64(key, &bsrc, sizeof(bsrc));
            key = hash_bytes_64(key, &bdst, sizeof(bdst));
            SkMatrix lm;
            if (paint.getShader()->getLocalMatrix(&lm)) {
                float lmVals[9];
                for (int mi = 0; mi < 9; mi++) {
                    lmVals[mi] = SkScalarToFloat(lm.get(mi));
                }
                key = hash_bytes_64(key, lmVals, sizeof(lmVals));
            }
        } else {
            key = 0;
        }
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        a.rect = &rect;
        runFallback(FB_RECT, &rect, &paint, a, key);
        return;
    }

    SkColor col = paint.getColor();
    if (SkColorGetA(col) == 0 && bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA) {
        return;
    }
    if (bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA && SkColorGetA(col) == 255) {
        bdst = GL_ZERO;
    }

    uint8_t rgba[4];
    color_to_premul(col, rgba);
    const SkMatrix& m = this->getTotalMatrix();

    SkPaint::Style style = paint.getStyle();
    if (style == SkPaint::kFill_Style || style == SkPaint::kStrokeAndFill_Style) {
        float xy[8];
        mapRectCorners(m, l, t, r, b, xy);
        emitClippedQuad(0, bsrc, bdst, xy, NULL, rgba);
    }
    if (style == SkPaint::kStroke_Style || style == SkPaint::kStrokeAndFill_Style) {
        float hw = SkScalarToFloat(paint.getStrokeWidth()) * 0.5f;
        if (hw < 0.5f) hw = 0.5f;
        float topXy[8], botXy[8], leftXy[8], rightXy[8];
        mapRectCorners(m, l - hw, t - hw, r + hw, t + hw, topXy);
        mapRectCorners(m, l - hw, b - hw, r + hw, b + hw, botXy);
        mapRectCorners(m, l - hw, t + hw, l + hw, b - hw, leftXy);
        mapRectCorners(m, r - hw, t + hw, r + hw, b - hw, rightXy);
        emitClippedQuad(0, bsrc, bdst, topXy, NULL, rgba);
        emitClippedQuad(0, bsrc, bdst, botXy, NULL, rgba);
        if (b - hw > t + hw) {
            emitClippedQuad(0, bsrc, bdst, leftXy, NULL, rgba);
            emitClippedQuad(0, bsrc, bdst, rightXy, NULL, rgba);
        }
    }
}

void N72HwuiCanvas::drawRect(const SkRect& rect, const SkPaint& paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawRect(rect, paint);
        return;
    }
    if (SkDrawLooper* looper = paint.getLooper()) {
        SkPaint tmp(paint);
        tmp.setLooper(NULL);
        looper->init(this, &tmp);
        while (looper->next()) {
            drawRectSinglePass(rect, tmp);
        }
        looper->restore();
        return;
    }
    drawRectSinglePass(rect, paint);
}

void N72HwuiCanvas::drawPoints(PointMode mode, size_t count, const SkPoint pts[],
                               const SkPaint& paint)
{
    if (count == 0 || !pts) {
        return;
    }
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawPoints(mode, count, pts, paint);
        return;
    }

    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    if (!map_xfermode(&paint, &bsrc, &bdst, &skip) ||
        paint.getShader() || paint.getColorFilter() ||
        paint.getMaskFilter() || paint.getPathEffect() || paint.getLooper()) {
        SkRect b;
        b.set(pts, (int)count);
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        a.pointMode = mode;
        a.pointCount = count;
        a.points = pts;
        runFallback(FB_POINTS, &b, &paint, a, 0);
        return;
    }
    if (skip) {
        return;
    }

    uint8_t rgba[4];
    color_to_premul(paint.getColor(), rgba);
    float sw = SkScalarToFloat(paint.getStrokeWidth());
    if (sw < 1.0f) sw = 1.0f;
    float hw = sw * 0.5f;
    const SkMatrix& m = this->getTotalMatrix();

    if (mode == kPoints_PointMode) {
        for (size_t i = 0; i < count; i++) {
            SkPoint dp;
            m.mapPoints(&dp, &pts[i], 1);
            float cx = SkScalarToFloat(dp.fX);
            float cy = SkScalarToFloat(dp.fY);
            float xy[8] = {
                cx - hw, cy - hw,
                cx + hw, cy - hw,
                cx + hw, cy + hw,
                cx - hw, cy + hw
            };
            emitClippedQuad(0, bsrc, bdst, xy, NULL, rgba);
        }
        return;
    }

    size_t step = (mode == kLines_PointMode) ? 2 : 1;
    size_t limit = (mode == kLines_PointMode) ? (count & ~1u) : (count - 1);
    for (size_t i = 0; i < limit; i += step) {
        SkPoint src[2] = { pts[i], pts[i + 1] };
        SkPoint dst[2];
        m.mapPoints(dst, src, 2);
        float x0 = SkScalarToFloat(dst[0].fX);
        float y0 = SkScalarToFloat(dst[0].fY);
        float x1 = SkScalarToFloat(dst[1].fX);
        float y1 = SkScalarToFloat(dst[1].fY);
        float dx = x1 - x0;
        float dy = y1 - y0;
        float len = sqrtf(dx * dx + dy * dy);
        if (len < 1e-4f) {
            float xy[8] = {
                x0 - hw, y0 - hw, x0 + hw, y0 - hw,
                x0 + hw, y0 + hw, x0 - hw, y0 + hw
            };
            emitClippedQuad(0, bsrc, bdst, xy, NULL, rgba);
            continue;
        }
        float nx = (-dy / len) * hw;
        float ny = (dx / len) * hw;
        float xy[8] = {
            x0 + nx, y0 + ny,
            x1 + nx, y1 + ny,
            x1 - nx, y1 - ny,
            x0 - nx, y0 - ny
        };
        emitClippedQuad(0, bsrc, bdst, xy, NULL, rgba);
    }
}

static inline bool push_poly_point(SkPoint poly[96], int* nPoly, float x, float y)
{
    if (*nPoly > 0) {
        float dx = x - SkScalarToFloat(poly[*nPoly - 1].fX);
        float dy = y - SkScalarToFloat(poly[*nPoly - 1].fY);
        if (fabsf(dx) + fabsf(dy) < 1e-3f) {
            return true;
        }
    }
    if (*nPoly >= 96) {
        return false;
    }
    poly[*nPoly].set(SkFloatToScalar(x), SkFloatToScalar(y));
    (*nPoly)++;
    return true;
}

bool N72HwuiCanvas::tryDrawConvexFillPath(const SkPath& path, const SkPaint& paint)
{
    if (paint.getStyle() != SkPaint::kFill_Style || !path.isConvex() ||
        paint.getColorFilter() || paint.getMaskFilter() ||
        paint.getPathEffect() || paint.getLooper()) {
        return false;
    }

    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    if (!map_xfermode(&paint, &bsrc, &bdst, &skip)) {
        return false;
    }
    if (skip) {
        return true;
    }

    bool useGrad = false;
    N72AxisGrad ag;
    uint8_t solidRgba[4] = { 0, 0, 0, 0 };
    if (paint.getShader()) {
        if (!prepare_axis_linear_grad(paint, &ag)) {
            return false;
        }
        useGrad = true;
    } else {
        SkColor col = paint.getColor();
        if (SkColorGetA(col) == 0 && bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA) {
            return true;
        }
        if (bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA && SkColorGetA(col) == 255) {
            bdst = GL_ZERO;
        }
        color_to_premul(col, solidRgba);
    }

    SkPoint poly[96];
    int nPoly = 0;
    int contours = 0;
    SkPath::Iter iter(path, true);
    SkPoint pts[4];
    SkPath::Verb verb;
    while ((verb = iter.next(pts)) != SkPath::kDone_Verb) {
        switch (verb) {
        case SkPath::kMove_Verb:
            contours++;
            if (contours > 1) {
                return false;
            }
            if (!push_poly_point(poly, &nPoly, SkScalarToFloat(pts[0].fX), SkScalarToFloat(pts[0].fY))) {
                return false;
            }
            break;
        case SkPath::kLine_Verb:
            if (!push_poly_point(poly, &nPoly, SkScalarToFloat(pts[1].fX), SkScalarToFloat(pts[1].fY))) {
                return false;
            }
            break;
        case SkPath::kQuad_Verb: {
            float x0 = SkScalarToFloat(pts[0].fX), y0 = SkScalarToFloat(pts[0].fY);
            float x1 = SkScalarToFloat(pts[1].fX), y1 = SkScalarToFloat(pts[1].fY);
            float x2 = SkScalarToFloat(pts[2].fX), y2 = SkScalarToFloat(pts[2].fY);
            float d = fabsf(x2 - x0) + fabsf(y2 - y0);
            int steps = (d <= 12.0f) ? 4 : 6;
            for (int s = 1; s <= steps; s++) {
                float t = (float)s / (float)steps;
                float u = 1.0f - t;
                float qx = u * u * x0 + 2.0f * u * t * x1 + t * t * x2;
                float qy = u * u * y0 + 2.0f * u * t * y1 + t * t * y2;
                if (!push_poly_point(poly, &nPoly, qx, qy)) {
                    return false;
                }
            }
            break;
        }
        case SkPath::kCubic_Verb:
            return false;
        case SkPath::kClose_Verb:
        case SkPath::kDone_Verb:
            break;
        }
    }

    if (nPoly > 2) {
        float dx = SkScalarToFloat(poly[nPoly - 1].fX) - SkScalarToFloat(poly[0].fX);
        float dy = SkScalarToFloat(poly[nPoly - 1].fY) - SkScalarToFloat(poly[0].fY);
        if (fabsf(dx) + fabsf(dy) < 1e-3f) {
            nPoly--;
        }
    }
    if (nPoly < 3) {
        return true;
    }

    float sumX = 0.0f, sumY = 0.0f;
    for (int i = 0; i < nPoly; i++) {
        sumX += SkScalarToFloat(poly[i].fX);
        sumY += SkScalarToFloat(poly[i].fY);
    }
    float cx = sumX / (float)nPoly;
    float cy = sumY / (float)nPoly;

    SkPoint localCenter;
    localCenter.set(SkFloatToScalar(cx), SkFloatToScalar(cy));
    SkPoint devCenter;
    SkPoint devPoly[96];
    const SkMatrix& m = this->getTotalMatrix();
    m.mapPoints(&devCenter, &localCenter, 1);
    m.mapPoints(devPoly, poly, nPoly);

    uint8_t centerRgba[4];
    uint8_t edgeRgba[96][4];
    bool allOpaque = true;
    if (useGrad) {
        uint32_t paintAlpha = (uint32_t)paint.getAlpha();
        uint8_t aCenter = 0;
        eval_grad_color(ag.vertical ? cy : cx, ag.stops, ag.cols, ag.count,
                        paintAlpha, centerRgba, &aCenter);
        if (aCenter != 255) {
            allOpaque = false;
        }
        for (int i = 0; i < nPoly; i++) {
            float pos = ag.vertical ? SkScalarToFloat(poly[i].fY) : SkScalarToFloat(poly[i].fX);
            uint8_t aEdge = 0;
            eval_grad_color(pos, ag.stops, ag.cols, ag.count, paintAlpha, edgeRgba[i], &aEdge);
            if (aEdge != 255) {
                allOpaque = false;
            }
        }
        if (bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA && allOpaque) {
            bdst = GL_ZERO;
        }
    } else {
        memcpy(centerRgba, solidRgba, 4);
    }

    N72Vertex verts[288];
    float dcx = SkScalarToFloat(devCenter.fX);
    float dcy = SkScalarToFloat(devCenter.fY);
    int vIdx = 0;
    for (int i = 0; i < nPoly; i++) {
        int j = (i + 1 < nPoly) ? (i + 1) : 0;
        const uint8_t* c1 = useGrad ? edgeRgba[i] : solidRgba;
        const uint8_t* c2 = useGrad ? edgeRgba[j] : solidRgba;

        verts[vIdx].x = dcx;
        verts[vIdx].y = dcy;
        verts[vIdx].u = 0.0f;
        verts[vIdx].v = 0.0f;
        verts[vIdx].r = centerRgba[0];
        verts[vIdx].g = centerRgba[1];
        verts[vIdx].b = centerRgba[2];
        verts[vIdx].a = centerRgba[3];
        vIdx++;

        verts[vIdx].x = SkScalarToFloat(devPoly[i].fX);
        verts[vIdx].y = SkScalarToFloat(devPoly[i].fY);
        verts[vIdx].u = 0.0f;
        verts[vIdx].v = 0.0f;
        verts[vIdx].r = c1[0];
        verts[vIdx].g = c1[1];
        verts[vIdx].b = c1[2];
        verts[vIdx].a = c1[3];
        vIdx++;

        verts[vIdx].x = SkScalarToFloat(devPoly[j].fX);
        verts[vIdx].y = SkScalarToFloat(devPoly[j].fY);
        verts[vIdx].u = 0.0f;
        verts[vIdx].v = 0.0f;
        verts[vIdx].r = c2[0];
        verts[vIdx].g = c2[1];
        verts[vIdx].b = c2[2];
        verts[vIdx].a = c2[3];
        vIdx++;
    }

    emitClippedTriangles(0, bsrc, bdst, verts, (uint32_t)vIdx);
    return true;
}

void N72HwuiCanvas::drawPath(const SkPath& path, const SkPaint& paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawPath(path, paint);
        return;
    }

    SkRect bounds = path.getBounds();
    if (bounds.isEmpty() && !path.isInverseFillType()) {
        return;
    }

    SkRect pathRect;
    if (!path.isInverseFillType() && path.isRect(&pathRect)) {
        this->drawRect(pathRect, paint);
        return;
    }
    if (!path.isInverseFillType() && tryDrawConvexFillPath(path, paint)) {
        return;
    }

    uint64_t key = 14695981039346656037ULL;
    float dims[2] = { SkScalarToFloat(bounds.width()), SkScalarToFloat(bounds.height()) };
    const SkMatrix& m = this->getTotalMatrix();
    float matPart[4] = {
        SkScalarToFloat(m.getScaleX()), SkScalarToFloat(m.getSkewX()),
        SkScalarToFloat(m.getSkewY()), SkScalarToFloat(m.getScaleY())
    };
    SkColor col = paint.getColor();
    uint32_t sty = (uint32_t)paint.getStyle();
    float sw = SkScalarToFloat(paint.getStrokeWidth());
    int npts = path.countPoints();
    key = hash_bytes_64(key, dims, sizeof(dims));
    key = hash_bytes_64(key, matPart, sizeof(matPart));
    key = hash_bytes_64(key, &col, sizeof(col));
    key = hash_bytes_64(key, &sty, sizeof(sty));
    key = hash_bytes_64(key, &sw, sizeof(sw));
    key = hash_bytes_64(key, &npts, sizeof(npts));
    if (paint.getShader() || paint.getMaskFilter() || paint.getLooper()) {
        void* sh = paint.getShader();
        void* mf = paint.getMaskFilter();
        void* lp = paint.getLooper();
        key = hash_bytes_64(key, &sh, sizeof(sh));
        key = hash_bytes_64(key, &mf, sizeof(mf));
        key = hash_bytes_64(key, &lp, sizeof(lp));
    }

    /* Quick geometry signature of first 12 normalized points to avoid hash collisions */
    if (npts > 0 && npts <= 64) {
        SkPoint pts[64];
        int got = path.getPoints(pts, npts);
        float ox = SkScalarToFloat(bounds.fLeft);
        float oy = SkScalarToFloat(bounds.fTop);
        int lim = got < 12 ? got : 12;
        for (int i = 0; i < lim; i++) {
            float rel[2] = { SkScalarToFloat(pts[i].fX) - ox, SkScalarToFloat(pts[i].fY) - oy };
            key = hash_bytes_64(key, rel, sizeof(rel));
        }
    } else if (npts > 64) {
        key = 0;
    }

    FallbackArgs a;
    memset(&a, 0, sizeof(a));
    a.path = &path;
    runFallback(FB_PATH, path.isInverseFillType() ? NULL : &bounds, &paint, a, key);
}

void N72HwuiCanvas::drawBitmapQuad(const SkBitmap& bitmap, const SkIRect* src,
                                   const SkRect& dst, const SkMatrix& m,
                                   const SkPaint* paint)
{
    if (bitmap.empty() || bitmap.width() <= 0 || bitmap.height() <= 0) {
        return;
    }

    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    if (!map_xfermode(paint, &bsrc, &bdst, &skip)) {
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        a.bitmap = &bitmap;
        a.isrc = src;
        a.rect = &dst;
        runFallback(FB_BITMAP, &dst, paint, a, 0);
        return;
    }
    if (skip) {
        return;
    }

    if (paint && (paint->getShader() || paint->getColorFilter() ||
                  paint->getMaskFilter() || paint->getLooper())) {
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        a.bitmap = &bitmap;
        a.isrc = src;
        a.rect = &dst;
        runFallback(FB_BITMAP, &dst, paint, a, 0);
        return;
    }

    N72TexInfo ti;
    if (!sSharedCaches.texCache.acquire(bitmap, &ti, beforeAtlasResetCb, this)) {
        return;
    }

    float u0 = 0.0f, v0 = 0.0f, u1 = ti.uScale, v1 = ti.vScale;
    if (src) {
        float bw = (float)bitmap.width();
        float bh = (float)bitmap.height();
        u0 = ((float)src->fLeft / bw) * ti.uScale;
        v0 = ((float)src->fTop / bh) * ti.vScale;
        u1 = ((float)src->fRight / bw) * ti.uScale;
        v1 = ((float)src->fBottom / bh) * ti.vScale;
    }

    float xy[8];
    mapRectCorners(m,
                   SkScalarToFloat(dst.fLeft), SkScalarToFloat(dst.fTop),
                   SkScalarToFloat(dst.fRight), SkScalarToFloat(dst.fBottom),
                   xy);
    float uv[8] = { u0, v0, u1, v0, u1, v1, u0, v1 };

    uint8_t rgba[4];
    uint8_t pa = paint ? (uint8_t)paint->getAlpha() : 255;
    if (ti.isAlphaOnly && paint) {
        SkColor col = paint->getColor();
        rgba[0] = (uint8_t)(((uint32_t)SkColorGetR(col) * pa + 127u) / 255u);
        rgba[1] = (uint8_t)(((uint32_t)SkColorGetG(col) * pa + 127u) / 255u);
        rgba[2] = (uint8_t)(((uint32_t)SkColorGetB(col) * pa + 127u) / 255u);
        rgba[3] = pa;
    } else {
        rgba[0] = pa;
        rgba[1] = pa;
        rgba[2] = pa;
        rgba[3] = pa;
    }

    if (bsrc == GL_ONE && bdst == GL_ONE_MINUS_SRC_ALPHA && pa == 255 && !ti.isAlphaOnly &&
        (bitmap.isOpaque() || bitmap.getConfig() == SkBitmap::kRGB_565_Config)) {
        bdst = GL_ZERO;
    }

    emitClippedQuad(ti.tex, bsrc, bdst, xy, uv, rgba);
}

void N72HwuiCanvas::drawBitmap(const SkBitmap& bitmap, SkScalar left, SkScalar top,
                               const SkPaint* paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawBitmap(bitmap, left, top, paint);
        return;
    }
    SkRect dst;
    dst.set(left, top,
            left + SkIntToScalar(bitmap.width()),
            top + SkIntToScalar(bitmap.height()));
    drawBitmapQuad(bitmap, NULL, dst, this->getTotalMatrix(), paint);
}

void N72HwuiCanvas::drawBitmapRect(const SkBitmap& bitmap, const SkIRect* src,
                                   const SkRect& dst, const SkPaint* paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawBitmapRect(bitmap, src, dst, paint);
        return;
    }
    drawBitmapQuad(bitmap, src, dst, this->getTotalMatrix(), paint);
}

void N72HwuiCanvas::drawBitmapMatrix(const SkBitmap& bitmap, const SkMatrix& m,
                                     const SkPaint* paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawBitmapMatrix(bitmap, m, paint);
        return;
    }
    SkMatrix combined;
    combined.setConcat(this->getTotalMatrix(), m);
    SkRect dst;
    dst.set(0, 0, SkIntToScalar(bitmap.width()), SkIntToScalar(bitmap.height()));
    drawBitmapQuad(bitmap, NULL, dst, combined, paint);
}

void N72HwuiCanvas::drawSprite(const SkBitmap& bitmap, int left, int top,
                               const SkPaint* paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawSprite(bitmap, left, top, paint);
        return;
    }
    SkMatrix id;
    id.reset();
    SkRect dst;
    dst.set(SkIntToScalar(left), SkIntToScalar(top),
            SkIntToScalar(left + bitmap.width()),
            SkIntToScalar(top + bitmap.height()));
    drawBitmapQuad(bitmap, NULL, dst, id, paint);
}

struct N72LazyGlyphCache {
    const SkPaint& paint;
    SkAutoGlyphCache* ac;
    N72LazyGlyphCache(const SkPaint& p) : paint(p), ac(NULL) {}
    ~N72LazyGlyphCache() { delete ac; }
    SkGlyphCache* get() {
        if (!ac) {
            ac = new SkAutoGlyphCache(paint, NULL);
        }
        return ac->getCache();
    }
};

void N72HwuiCanvas::drawTextCore(const void* text, size_t byteLength,
                                 SkScalar x, SkScalar y, const SkPoint* pos,
                                 const SkScalar* xpos, SkScalar constY,
                                 int textKind, const SkPaint& paint,
                                 bool inLooper)
{
    if (!text || byteLength == 0) {
        return;
    }

    bool skip = false;
    GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
    float textPx = SkScalarToFloat(paint.getTextSize());

    if (!map_xfermode(&paint, &bsrc, &bdst, &skip) ||
        paint.getStyle() != SkPaint::kFill_Style ||
        paint.getShader() || paint.getColorFilter() ||
        paint.getMaskFilter() || paint.getPathEffect() ||
        textPx <= 0.0f || textPx > 96.0f ||
        SkScalarToFloat(paint.getTextScaleX()) <= 0.0f) {
        SkRect textBounds;
        const SkRect* boundsPtr = NULL;
        if (textKind == 0 && textPx > 0.0f && SkScalarToFloat(paint.getTextScaleX()) > 0.0f) {
            SkScalar adv = paint.measureText(text, byteLength);
            SkPaint::FontMetrics fm;
            paint.getFontMetrics(&fm);
            float pad = 4.0f;
            if (paint.getStyle() != SkPaint::kFill_Style) {
                pad += SkScalarToFloat(paint.getStrokeWidth()) + 2.0f;
            }
            float ox0 = SkScalarToFloat(x);
            float oy0 = SkScalarToFloat(y);
            float advF = SkScalarToFloat(adv);
            float leftX = ox0;
            if (paint.getTextAlign() == SkPaint::kCenter_Align) {
                leftX = ox0 - advF * 0.5f;
            } else if (paint.getTextAlign() == SkPaint::kRight_Align) {
                leftX = ox0 - advF;
            }
            textBounds.set(SkFloatToScalar(leftX - pad),
                           SkFloatToScalar(oy0 + SkScalarToFloat(fm.fTop) - pad),
                           SkFloatToScalar(leftX + advF + pad),
                           SkFloatToScalar(oy0 + SkScalarToFloat(fm.fBottom) + pad));
            boundsPtr = &textBounds;
        }
        FallbackArgs a;
        memset(&a, 0, sizeof(a));
        a.text = text;
        a.byteLength = byteLength;
        a.x = x;
        a.y = (textKind == 2) ? constY : y;
        a.points = pos;
        a.xpos = xpos;
        runFallback(textKind == 0 ? FB_TEXT : (textKind == 1 ? FB_TEXT_POS : FB_TEXT_POSH),
                    boundsPtr, &paint, a, 0);
        return;
    }
    if (skip) {
        return;
    }

    uint16_t stackGlyphs[128];
    uint16_t* glyphs = stackGlyphs;
    int count;
    if (byteLength <= 128) {
        count = paint.textToGlyphs(text, byteLength, stackGlyphs);
        if (count <= 0) {
            return;
        }
    } else {
        count = paint.textToGlyphs(text, byteLength, NULL);
        if (count <= 0) {
            return;
        }
        glyphs = (uint16_t*)malloc((size_t)count * sizeof(uint16_t));
        if (!glyphs) {
            return;
        }
        paint.textToGlyphs(text, byteLength, glyphs);
    }

    const SkRegion& clip = this->getTotalClip();
    if (clip.isEmpty()) {
        if (glyphs != stackGlyphs) free(glyphs);
        return;
    }
    bool fastClip = clip.isRect();
    SkIRect fastClipRect;
    if (fastClip) {
        fastClipRect = clip.getBounds();
        if (!fastClipRect.intersect(mBatcher.originX(), mBatcher.originY(),
                                    mBatcher.originX() + mBatcher.viewWidth(),
                                    mBatcher.originY() + mBatcher.viewHeight())) {
            if (glyphs != stackGlyphs) free(glyphs);
            return;
        }
    }
    N72LazyGlyphCache lazyGc(paint);
    N72GlyphKeyHeader glyphHdr;
    N72GlyphAtlas::makeKeyHeader(paint, &glyphHdr);

    float fx = SkScalarToFloat(x);
    float fy = (textKind == 2) ? SkScalarToFloat(constY) : SkScalarToFloat(y);

    if (textKind == 0 && paint.getTextAlign() != SkPaint::kLeft_Align) {
        float advX = 0.0f, advY = 0.0f;
        for (int i = 0; i < count; i++) {
            const N72GlyphEntry* ent = sSharedCaches.glyphAtlas.lookupFast(glyphHdr, glyphs[i]);
            if (!ent) {
                SkGlyphCache* gc = lazyGc.get();
                if (!gc) {
                    if (glyphs != stackGlyphs) free(glyphs);
                    return;
                }
                ent = sSharedCaches.glyphAtlas.lookupOrUploadFast(glyphHdr, gc, glyphs[i],
                                                                  beforeAtlasResetCb, this, onAtlasFlipCb);
            }
            if (ent) {
                advX += ent->advanceX;
                advY += ent->advanceY;
            }
        }
        float factor = (paint.getTextAlign() == SkPaint::kCenter_Align) ? 0.5f : 1.0f;
        fx -= advX * factor;
        fy -= advY * factor;
    }

    uint8_t rgba[4];
    color_to_premul(paint.getColor(), rgba);
    const SkMatrix& m = this->getTotalMatrix();
    bool pureTrans = (m.getType() <= SkMatrix::kTranslate_Mask);
    float tx = pureTrans ? SkScalarToFloat(m.getTranslateX()) : 0.0f;
    float ty = pureTrans ? SkScalarToFloat(m.getTranslateY()) : 0.0f;

    for (int i = 0; i < count; i++) {
        uint16_t gid = glyphs[i];
        const N72GlyphEntry* ent = sSharedCaches.glyphAtlas.lookupFast(glyphHdr, gid);
        if (!ent) {
            SkGlyphCache* gc = lazyGc.get();
            if (!gc) {
                break;
            }
            ent = sSharedCaches.glyphAtlas.lookupOrUploadFast(glyphHdr, gc, gid,
                                                              beforeAtlasResetCb, this, onAtlasFlipCb);
        }

        float gxOrigin, gyOrigin;
        if (textKind == 1) {
            gxOrigin = SkScalarToFloat(pos[i].fX);
            gyOrigin = SkScalarToFloat(pos[i].fY);
        } else if (textKind == 2) {
            gxOrigin = SkScalarToFloat(xpos[i]);
            gyOrigin = fy;
        } else {
            gxOrigin = fx;
            gyOrigin = fy;
            if (ent) {
                fx += ent->advanceX;
                fy += ent->advanceY;
            }
        }

        if (!ent || ent->empty) {
            continue;
        }
        GLuint atlasTex = sSharedCaches.glyphAtlas.texture();

        float l = gxOrigin + (float)ent->left;
        float t = gyOrigin + (float)ent->top;
        float r = l + (float)ent->width;
        float b = t + (float)ent->height;
        float uv[8] = {
            ent->u0, ent->v0,
            ent->u1, ent->v0,
            ent->u1, ent->v1,
            ent->u0, ent->v1
        };
        float xy[8];
        if (pureTrans) {
            float sx0 = floorf(l + tx + 0.5f);
            float sy0 = floorf(t + ty + 0.5f);
            float sx1 = sx0 + (float)ent->width;
            float sy1 = sy0 + (float)ent->height;
            xy[0] = sx0; xy[1] = sy0;
            xy[2] = sx1; xy[3] = sy0;
            xy[4] = sx1; xy[5] = sy1;
            xy[6] = sx0; xy[7] = sy1;
            if (fastClip) {
                if (sx1 <= (float)fastClipRect.fLeft || sx0 >= (float)fastClipRect.fRight ||
                    sy1 <= (float)fastClipRect.fTop  || sy0 >= (float)fastClipRect.fBottom) {
                    continue;
                }
                if (sx0 < (float)fastClipRect.fLeft || sx1 > (float)fastClipRect.fRight ||
                    sy0 < (float)fastClipRect.fTop  || sy1 > (float)fastClipRect.fBottom) {
                    if (!clip_axis_aligned_quad(xy, uv, true, NULL, false,
                                                (float)fastClipRect.fLeft, (float)fastClipRect.fTop,
                                                (float)fastClipRect.fRight, (float)fastClipRect.fBottom)) {
                        continue;
                    }
                }
                mBatcher.addQuad(atlasTex, bsrc, bdst,
                                 mBatcher.originX(), mBatcher.originY(),
                                 mBatcher.viewWidth(), mBatcher.viewHeight(),
                                 xy, uv, rgba);
                continue;
            }
        } else {
            mapRectCorners(m, l, t, r, b, xy);
            if (fastClip) {
                emitClippedQuad(atlasTex, bsrc, bdst, xy, uv, rgba);
                continue;
            }
        }
        emitClippedQuad(atlasTex, bsrc, bdst, xy, uv, rgba);
    }

    if (glyphs != stackGlyphs) {
        free(glyphs);
    }
}

void N72HwuiCanvas::drawText(const void* text, size_t byteLength, SkScalar x,
                             SkScalar y, const SkPaint& paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawText(text, byteLength, x, y, paint);
        return;
    }
    if (SkDrawLooper* looper = paint.getLooper()) {
        SkPaint tmp(paint);
        tmp.setLooper(NULL);
        looper->init(this, &tmp);
        while (looper->next()) {
            tmp.setMaskFilter(NULL);
            drawTextCore(text, byteLength, x, y, NULL, NULL, 0, 0, tmp, true);
        }
        looper->restore();
        return;
    }
    drawTextCore(text, byteLength, x, y, NULL, NULL, 0, 0, paint);
}

void N72HwuiCanvas::drawPosText(const void* text, size_t byteLength,
                                const SkPoint pos[], const SkPaint& paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawPosText(text, byteLength, pos, paint);
        return;
    }
    if (SkDrawLooper* looper = paint.getLooper()) {
        SkPaint tmp(paint);
        tmp.setLooper(NULL);
        looper->init(this, &tmp);
        while (looper->next()) {
            tmp.setMaskFilter(NULL);
            drawTextCore(text, byteLength, 0, 0, pos, NULL, 0, 1, tmp, true);
        }
        looper->restore();
        return;
    }
    drawTextCore(text, byteLength, 0, 0, pos, NULL, 0, 1, paint);
}

void N72HwuiCanvas::drawPosTextH(const void* text, size_t byteLength,
                                 const SkScalar xpos[], SkScalar constY,
                                 const SkPaint& paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawPosTextH(text, byteLength, xpos, constY, paint);
        return;
    }
    if (SkDrawLooper* looper = paint.getLooper()) {
        SkPaint tmp(paint);
        tmp.setLooper(NULL);
        looper->init(this, &tmp);
        while (looper->next()) {
            tmp.setMaskFilter(NULL);
            drawTextCore(text, byteLength, 0, 0, NULL, xpos, constY, 2, tmp, true);
        }
        looper->restore();
        return;
    }
    drawTextCore(text, byteLength, 0, 0, NULL, xpos, constY, 2, paint);
}

void N72HwuiCanvas::drawTextOnPath(const void* text, size_t byteLength,
                                   const SkPath& path, const SkMatrix* matrix,
                                   const SkPaint& paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawTextOnPath(text, byteLength, path, matrix, paint);
        return;
    }
    SkRect b = path.getBounds();
    b.inset(SkFloatToScalar(-32.0f), SkFloatToScalar(-32.0f));
    FallbackArgs a;
    memset(&a, 0, sizeof(a));
    a.text = text;
    a.byteLength = byteLength;
    a.path = &path;
    a.matrix = matrix;
    runFallback(FB_TEXT_PATH, &b, &paint, a, 0);
}

void N72HwuiCanvas::drawPicture(SkPicture& picture)
{
    int sc = this->save();
    picture.draw(this);
    this->restoreToCount(sc);
}

void N72HwuiCanvas::drawVertices(VertexMode vmode, int vertexCount,
                                 const SkPoint vertices[], const SkPoint texs[],
                                 const SkColor colors[], SkXfermode* xmode,
                                 const uint16_t indices[], int indexCount,
                                 const SkPaint& paint)
{
    if (isInSwLayer()) {
        prepareSwLayerCanvas()->drawVertices(vmode, vertexCount, vertices, texs,
                                             colors, xmode, indices, indexCount, paint);
        return;
    }
    if (vmode == kTriangles_VertexMode && vertices != NULL && vertexCount > 0 &&
        !paint.getColorFilter() && !paint.getMaskFilter() &&
        !paint.getPathEffect() && !paint.getLooper()) {
        bool skip = false;
        GLenum bsrc = GL_ONE, bdst = GL_ONE_MINUS_SRC_ALPHA;
        if (map_xfermode(&paint, &bsrc, &bdst, &skip)) {
            if (skip) {
                return;
            }
            if (texs != NULL && paint.getShader() != NULL) {
                SkBitmap bm;
                SkMatrix shaderM;
                if (paint.getShader()->asABitmap(&bm, &shaderM, NULL) &&
                    shaderM.isIdentity() && !bm.empty() &&
                    bm.width() > 0 && bm.height() > 0) {
                    N72TexInfo ti;
                    if (sSharedCaches.texCache.acquire(bm, &ti, beforeAtlasResetCb, this)) {
                        int triIndices = (indices && indexCount > 0)
                                             ? (indexCount - (indexCount % 3))
                                             : (vertexCount - (vertexCount % 3));
                        if (triIndices <= 0) {
                            return;
                        }
                        N72Vertex stackVerts[96];
                        N72Vertex* heapVerts = NULL;
                        N72Vertex* out = stackVerts;
                        if (triIndices > 96) {
                            heapVerts = (N72Vertex*)malloc((size_t)triIndices * sizeof(N72Vertex));
                            out = heapVerts;
                        }
                        if (out) {
                            float invW = ti.uScale / (float)bm.width();
                            float invH = ti.vScale / (float)bm.height();
                            uint8_t pa = (uint8_t)paint.getAlpha();
                            const SkMatrix& m = this->getTotalMatrix();
                            uint8_t baseRgba[4];
                            if (ti.isAlphaOnly) {
                                SkColor col = paint.getColor();
                                baseRgba[0] = (uint8_t)(((uint32_t)SkColorGetR(col) * pa + 127u) / 255u);
                                baseRgba[1] = (uint8_t)(((uint32_t)SkColorGetG(col) * pa + 127u) / 255u);
                                baseRgba[2] = (uint8_t)(((uint32_t)SkColorGetB(col) * pa + 127u) / 255u);
                                baseRgba[3] = pa;
                            } else {
                                baseRgba[0] = pa;
                                baseRgba[1] = pa;
                                baseRgba[2] = pa;
                                baseRgba[3] = pa;
                            }
                            bool ok = true;
                            for (int i = 0; i < triIndices; i++) {
                                int vi = (indices && indexCount > 0) ? (int)indices[i] : i;
                                if (vi < 0 || vi >= vertexCount) {
                                    ok = false;
                                    break;
                                }
                                SkPoint dp;
                                m.mapPoints(&dp, &vertices[vi], 1);
                                out[i].x = SkScalarToFloat(dp.fX);
                                out[i].y = SkScalarToFloat(dp.fY);
                                out[i].u = SkScalarToFloat(texs[vi].fX) * invW;
                                out[i].v = SkScalarToFloat(texs[vi].fY) * invH;
                                if (colors != NULL) {
                                    uint32_t ca = ((uint32_t)SkColorGetA(colors[vi]) * (uint32_t)pa + 127u) / 255u;
                                    out[i].r = (uint8_t)(((uint32_t)SkColorGetR(colors[vi]) * ca + 127u) / 255u);
                                    out[i].g = (uint8_t)(((uint32_t)SkColorGetG(colors[vi]) * ca + 127u) / 255u);
                                    out[i].b = (uint8_t)(((uint32_t)SkColorGetB(colors[vi]) * ca + 127u) / 255u);
                                    out[i].a = (uint8_t)ca;
                                } else {
                                    out[i].r = baseRgba[0];
                                    out[i].g = baseRgba[1];
                                    out[i].b = baseRgba[2];
                                    out[i].a = baseRgba[3];
                                }
                            }
                            if (ok) {
                                emitClippedTriangles(ti.tex, bsrc, bdst, out, (uint32_t)triIndices);
                                free(heapVerts);
                                return;
                            }
                            free(heapVerts);
                        }
                    }
                }
            }
        }
    }
    SkRect b;
    if (vertexCount > 0 && vertices) {
        b.set(vertices, vertexCount);
    } else {
        b.setEmpty();
    }
    FallbackArgs a;
    memset(&a, 0, sizeof(a));
    a.vmode = vmode;
    a.vertexCount = vertexCount;
    a.points = vertices;
    a.texs = texs;
    a.colors = colors;
    a.xmode = xmode;
    a.indices = indices;
    a.indexCount = indexCount;
    runFallback(FB_VERTICES, vertexCount > 0 ? &b : NULL, &paint, a, 0);
}

/* ----------------------------------------------------- Public C ABI */

void N72HwuiCanvas::freeContextCaches(bool dropShared)
{
    EGLContext cur = eglGetCurrentContext();
    pthread_mutex_lock(&sListLock);
    for (N72HwuiCanvas* c = sListHead; c; c = c->mNext) {
        if (cur != EGL_NO_CONTEXT && c->mOwnerCtx == cur) {
            c->freeGlResources();
        }
    }
    if (dropShared && cur != EGL_NO_CONTEXT) {
        sSharedCaches.freeGl();
    }
    pthread_mutex_unlock(&sListLock);
}

void N72HwuiCanvas::freeAllCaches()
{
    freeContextCaches(true);
}

void N72HwuiCanvas::abandonAllCaches()
{
    pthread_mutex_lock(&sListLock);
    for (N72HwuiCanvas* c = sListHead; c; c = c->mNext) {
        c->abandonGlResources();
    }
    sSharedCaches.abandonGl();
    pthread_mutex_unlock(&sListLock);
}

extern "C" {

SkCanvas* n72_hwui_create_canvas(void)
{
    return new N72HwuiCanvas();
}

void n72_hwui_flush_canvas(SkCanvas* canvas)
{
    if (!canvas) {
        return;
    }
    N72HwuiCanvas* hc = static_cast<N72HwuiCanvas*>(canvas);
    hc->flush();
}

void n72_hwui_free_caches(void)
{
    N72HwuiCanvas::freeAllCaches();
}

void n72_hwui_free_context(int dropShared)
{
    N72HwuiCanvas::freeContextCaches(dropShared != 0);
}

void n72_hwui_abandon_caches(void)
{
    N72HwuiCanvas::abandonAllCaches();
}

void n72_hwui_register_linear_gradient(const void* shader,
                                       float x0, float y0, float x1, float y1,
                                       const uint32_t* colors, const float* pos,
                                       int count, int tileMode)
{
    if (!shader || !colors || count < 2 || count > MAX_GRAD_STOPS) {
        return;
    }
    pthread_mutex_lock(&g_gradLock);
    int slot = -1;
    int lruSlot = 0;
    for (int i = 0; i < MAX_GRADIENTS; i++) {
        if (g_grads[i].shader == shader) {
            slot = i;
            break;
        }
        if (g_grads[i].shader == NULL && slot < 0) {
            slot = i;
        }
        if (g_grads[i].useSeq < g_grads[lruSlot].useSeq) {
            lruSlot = i;
        }
    }
    if (slot < 0) {
        slot = lruSlot;
    }
    N72LinearGrad& dst = g_grads[slot];
    dst.shader = shader;
    dst.x0 = x0;
    dst.y0 = y0;
    dst.x1 = x1;
    dst.y1 = y1;
    dst.count = count;
    dst.tileMode = tileMode;
    dst.useSeq = ++g_gradSeq;
    for (int i = 0; i < count; i++) {
        dst.colors[i] = colors[i];
        dst.pos[i] = pos ? pos[i] : ((float)i / (float)(count - 1));
    }
    pthread_mutex_unlock(&g_gradLock);
}

void n72_hwui_unregister_shader(const void* shader)
{
    if (!shader) {
        return;
    }
    pthread_mutex_lock(&g_gradLock);
    for (int i = 0; i < MAX_GRADIENTS; i++) {
        if (g_grads[i].shader == shader) {
            g_grads[i].shader = NULL;
            g_grads[i].useSeq = 0;
            break;
        }
    }
    pthread_mutex_unlock(&g_gradLock);
}

}
