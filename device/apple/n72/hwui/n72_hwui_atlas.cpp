/* SPDX-License-Identifier: MIT */
#include "n72_hwui_atlas.h"

#include <stdlib.h>
#include <string.h>

#include "SkBitmap.h"
#include "SkCanvas.h"
#include "SkGlyphCache.h"
#include "SkMask.h"
#include "SkPaint.h"
#include "SkRect.h"
#include "SkScalar.h"
#include "SkTypeface.h"

#ifndef N72_HWUI_HOST_TEST
#include <cutils/log.h>
#else
#define LOGW(...) do {} while (0)
#endif

static uint32_t float_bits(float f)
{
    uint32_t u = 0;
    memcpy(&u, &f, sizeof(u));
    return u;
}

N72GlyphAtlas::N72GlyphAtlas()
    : mCurSlot(0),
      mShadowLA(NULL),
      mShelfX(1),
      mShelfY(1),
      mShelfH(0),
      mHits(0),
      mMisses(0)
{
    mTex[0] = mTex[1] = 0;
    mSlotSubmitted[0] = mSlotSubmitted[1] = false;
    mDirtyTop[0] = mDirtyTop[1] = ATLAS_H;
    mDirtyBot[0] = mDirtyBot[1] = 0;
    memset(mEntries, 0, sizeof(mEntries));
}

N72GlyphAtlas::~N72GlyphAtlas()
{
    abandonGl();
    free(mShadowLA);
    mShadowLA = NULL;
}

bool N72GlyphAtlas::ensureTexture()
{
    size_t bytes = (size_t)ATLAS_W * (size_t)ATLAS_H * 2u;
    if (!mShadowLA) {
        mShadowLA = (uint8_t*)calloc(1, bytes);
        if (!mShadowLA) {
            return false;
        }
    }
    if (mTex[0] != 0 && mTex[1] != 0) {
        return true;
    }

    bool createdAny = false;
    for (int s = 0; s < 2; s++) {
        if (mTex[s] != 0) {
            continue;
        }
        glGenTextures(1, &mTex[s]);
        if (mTex[s] == 0) {
            freeGl();
            return false;
        }
        glBindTexture(GL_TEXTURE_2D, mTex[s]);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_LUMINANCE_ALPHA, ATLAS_W, ATLAS_H, 0,
                     GL_LUMINANCE_ALPHA, GL_UNSIGNED_BYTE, mShadowLA);
        createdAny = true;
    }
    if (createdAny) {
        memset(mEntries, 0, sizeof(mEntries));
        mShelfX = 1;
        mShelfY = 1;
        mShelfH = 0;
        memset(mShadowLA, 0, bytes);
        mCurSlot = 0;
        mSlotSubmitted[0] = mSlotSubmitted[1] = false;
        mDirtyTop[0] = mDirtyTop[1] = ATLAS_H;
        mDirtyBot[0] = mDirtyBot[1] = 0;
    }
    return true;
}

void N72GlyphAtlas::resetPacking()
{
    memset(mEntries, 0, sizeof(mEntries));
    mShelfX = 1;
    mShelfY = 1;
    mShelfH = 0;
    if (mShadowLA) {
        memset(mShadowLA, 0, (size_t)ATLAS_W * (size_t)ATLAS_H * 2u);
    }
    mDirtyTop[0] = mDirtyTop[1] = 0;
    mDirtyBot[0] = mDirtyBot[1] = ATLAS_H;
}

bool N72GlyphAtlas::allocRect(int w, int h, int* outX, int* outY)
{
    if (w + 2 > ATLAS_W || h + 2 > ATLAS_H) {
        return false;
    }
    if (mShelfX + w + 1 > ATLAS_W) {
        mShelfX = 1;
        mShelfY += mShelfH + 1;
        mShelfH = 0;
    }
    if (mShelfY + h + 1 > ATLAS_H) {
        return false;
    }
    *outX = mShelfX;
    *outY = mShelfY;
    mShelfX += w + 1;
    if (h > mShelfH) {
        mShelfH = h;
    }
    return true;
}

void N72GlyphAtlas::makeKeyHeader(const SkPaint& paint, N72GlyphKeyHeader* out)
{
    out->fontId = SkTypeface::UniqueID(paint.getTypeface());
    out->sizeBits = float_bits(SkScalarToFloat(paint.getTextSize()));
    out->scaleBits = float_bits(SkScalarToFloat(paint.getTextScaleX()));
    out->skewBits = float_bits(SkScalarToFloat(paint.getTextSkewX()));
    out->flags = (uint16_t)(paint.getFlags() & 0xFFFFu);
    uint32_t h = 2166136261u;
    h = (h ^ out->fontId) * 16777619u;
    h = (h ^ out->sizeBits) * 16777619u;
    h = (h ^ out->scaleBits) * 16777619u;
    h = (h ^ out->skewBits) * 16777619u;
    out->baseHash = h;
}

const N72GlyphEntry* N72GlyphAtlas::lookupFast(const N72GlyphKeyHeader& hdr,
                                               uint16_t glyphId)
{
    if (mTex[mCurSlot] == 0) {
        return NULL;
    }

    uint32_t slot = ((hdr.baseHash ^ ((uint32_t)hdr.flags << 16 | glyphId)) * 16777619u) & (HASH_CAP - 1);
    for (uint32_t probe = 0; probe < HASH_CAP; probe++) {
        const N72GlyphEntry& e = mEntries[slot];
        if (!e.occupied) {
            return NULL;
        }
        if (e.fontId == hdr.fontId &&
            e.sizeBits == hdr.sizeBits &&
            e.scaleBits == hdr.scaleBits &&
            e.skewBits == hdr.skewBits &&
            e.flags == hdr.flags &&
            e.glyphId == glyphId) {
            mHits++;
            return &e;
        }
        slot = (slot + 1) & (HASH_CAP - 1);
    }
    return NULL;
}

const N72GlyphEntry* N72GlyphAtlas::lookupOrUploadFast(const N72GlyphKeyHeader& hdr,
                                                       SkGlyphCache* cache,
                                                       uint16_t glyphId,
                                                       void (*onBeforeReset)(void*),
                                                       void* ctx,
                                                       void (*onAtlasFlip)(GLuint, GLuint, void*))
{
    if (!cache || !ensureTexture()) {
        return NULL;
    }

    N72GlyphEntry key;
    memset(&key, 0, sizeof(key));
    key.fontId = hdr.fontId;
    key.sizeBits = hdr.sizeBits;
    key.scaleBits = hdr.scaleBits;
    key.skewBits = hdr.skewBits;
    key.flags = hdr.flags;
    key.glyphId = glyphId;

    uint32_t start = ((hdr.baseHash ^ ((uint32_t)hdr.flags << 16 | glyphId)) * 16777619u) & (HASH_CAP - 1);
    uint32_t slot = start;
    bool foundFree = false;
    uint32_t freeSlot = 0;

    for (uint32_t probe = 0; probe < HASH_CAP; probe++) {
        N72GlyphEntry& e = mEntries[slot];
        if (!e.occupied) {
            if (!foundFree) {
                foundFree = true;
                freeSlot = slot;
            }
            break;
        }
        if (e.fontId == key.fontId &&
            e.sizeBits == key.sizeBits &&
            e.scaleBits == key.scaleBits &&
            e.skewBits == key.skewBits &&
            e.flags == key.flags &&
            e.glyphId == key.glyphId) {
            mHits++;
            return &e;
        }
        slot = (slot + 1) & (HASH_CAP - 1);
    }

    mMisses++;
    if (!foundFree) {
        if (onBeforeReset) {
            onBeforeReset(ctx);
        }
        resetPacking();
        freeSlot = start;
    }

    const SkGlyph& glyph = cache->getGlyphIDMetrics(glyphId);
    float advX = SkFixedToFloat(glyph.fAdvanceX);
    float advY = SkFixedToFloat(glyph.fAdvanceY);
    if (glyph.fWidth == 0 || glyph.fHeight == 0) {
        N72GlyphEntry& dst = mEntries[freeSlot];
        dst = key;
        dst.advanceX = advX;
        dst.advanceY = advY;
        dst.empty = 1;
        dst.occupied = 1;
        return &dst;
    }

    const void* img = cache->findImage(glyph);
    if (!img) {
        N72GlyphEntry& dst = mEntries[freeSlot];
        dst = key;
        dst.advanceX = advX;
        dst.advanceY = advY;
        dst.empty = 1;
        dst.occupied = 1;
        return &dst;
    }

    int gw = (int)glyph.fWidth;
    int gh = (int)glyph.fHeight;
    int ax = 0, ay = 0;
    if (!allocRect(gw, gh, &ax, &ay)) {
        if (onBeforeReset) {
            onBeforeReset(ctx);
        }
        resetPacking();
        freeSlot = start;
        if (!allocRect(gw, gh, &ax, &ay)) {
            return NULL;
        }
    }

    if (mSlotSubmitted[mCurSlot]) {
        int next = mCurSlot ^ 1;
        GLuint oldTex = mTex[mCurSlot];
        mCurSlot = next;
        mSlotSubmitted[mCurSlot] = false;
        if (onAtlasFlip) {
            onAtlasFlip(oldTex, mTex[mCurSlot], ctx);
        }
    }

    const uint8_t* src = (const uint8_t*)img;
    unsigned srcRb = glyph.rowBytes();
    if (glyph.fMaskFormat == SkMask::kBW_Format) {
        for (int y = 0; y < gh; y++) {
            const uint8_t* srow = src + (size_t)y * srcRb;
            uint8_t* drow = mShadowLA + ((size_t)(ay + y) * ATLAS_W + (size_t)ax) * 2u;
            for (int x = 0; x < gw; x++) {
                uint8_t a = (srow[x >> 3] & (0x80 >> (x & 7))) ? 0xFF : 0x00;
                drow[x * 2 + 0] = a;
                drow[x * 2 + 1] = a;
            }
        }
    } else {
        for (int y = 0; y < gh; y++) {
            const uint8_t* srow = src + (size_t)y * srcRb;
            uint8_t* drow = mShadowLA + ((size_t)(ay + y) * ATLAS_W + (size_t)ax) * 2u;
            for (int x = 0; x < gw; x++) {
                uint8_t a = srow[x];
                drow[x * 2 + 0] = a;
                drow[x * 2 + 1] = a;
            }
        }
    }

    if (ay < mDirtyTop[0]) mDirtyTop[0] = ay;
    if (ay + gh > mDirtyBot[0]) mDirtyBot[0] = ay + gh;
    if (ay < mDirtyTop[1]) mDirtyTop[1] = ay;
    if (ay + gh > mDirtyBot[1]) mDirtyBot[1] = ay + gh;

    N72GlyphEntry& dst = mEntries[freeSlot];
    dst = key;
    dst.left = glyph.fLeft;
    dst.top = glyph.fTop;
    dst.width = (uint16_t)gw;
    dst.height = (uint16_t)gh;
    dst.advanceX = advX;
    dst.advanceY = advY;
    dst.u0 = (float)ax / (float)ATLAS_W;
    dst.v0 = (float)ay / (float)ATLAS_H;
    dst.u1 = (float)(ax + gw) / (float)ATLAS_W;
    dst.v1 = (float)(ay + gh) / (float)ATLAS_H;
    dst.empty = 0;
    dst.occupied = 1;
    return &dst;
}

const N72GlyphEntry* N72GlyphAtlas::lookupOrUpload(const SkPaint& paint,
                                                   SkGlyphCache* cache,
                                                   uint16_t glyphId,
                                                   void (*onBeforeReset)(void*),
                                                   void* ctx,
                                                   void (*onAtlasFlip)(GLuint, GLuint, void*))
{
    N72GlyphKeyHeader hdr;
    makeKeyHeader(paint, &hdr);
    return lookupOrUploadFast(hdr, cache, glyphId, onBeforeReset, ctx, onAtlasFlip);
}

void N72GlyphAtlas::commitUploads()
{
    int s = mCurSlot;
    if (mTex[s] == 0 || !mShadowLA || mDirtyTop[s] >= mDirtyBot[s]) {
        return;
    }
    int top = mDirtyTop[s] & ~3;
    int bot = (mDirtyBot[s] + 3) & ~3;
    if (top < 0) top = 0;
    if (bot > ATLAS_H) bot = ATLAS_H;
    if (bot <= top) {
        return;
    }
    glBindTexture(GL_TEXTURE_2D, mTex[s]);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, top, ATLAS_W, bot - top,
                    GL_LUMINANCE_ALPHA, GL_UNSIGNED_BYTE,
                    mShadowLA + (size_t)top * (size_t)ATLAS_W * 2u);
    mDirtyTop[s] = ATLAS_H;
    mDirtyBot[s] = 0;
}

void N72GlyphAtlas::markSubmitted()
{
    if (mTex[mCurSlot] != 0) {
        mSlotSubmitted[mCurSlot] = true;
    }
}

void N72GlyphAtlas::freeGl()
{
    for (int s = 0; s < 2; s++) {
        if (mTex[s] != 0) {
            glDeleteTextures(1, &mTex[s]);
            mTex[s] = 0;
        }
        mSlotSubmitted[s] = false;
        mDirtyTop[s] = ATLAS_H;
        mDirtyBot[s] = 0;
    }
    mCurSlot = 0;
    resetPacking();
    mDirtyTop[0] = mDirtyTop[1] = ATLAS_H;
    mDirtyBot[0] = mDirtyBot[1] = 0;
}

void N72GlyphAtlas::abandonGl()
{
    mTex[0] = mTex[1] = 0;
    mCurSlot = 0;
    mSlotSubmitted[0] = mSlotSubmitted[1] = false;
    resetPacking();
    mDirtyTop[0] = mDirtyTop[1] = ATLAS_H;
    mDirtyBot[0] = mDirtyBot[1] = 0;
}

/* ----------------------------------------------------- N72TexCache */

N72TexCache::N72TexCache()
    : mHead(NULL),
      mBytesUsed(0),
      mSeq(0),
      mHits(0),
      mMisses(0),
      mPackBuf(NULL),
      mPackCap(0)
{
    memset(mBuckets, 0, sizeof(mBuckets));
}

N72TexCache::~N72TexCache()
{
    abandonGl();
    free(mPackBuf);
    mPackBuf = NULL;
}

uint32_t N72TexCache::bucketFor(const void* ref, size_t off)
{
    uintptr_t v = (uintptr_t)ref ^ ((uintptr_t)off * 2654435761u);
    return (uint32_t)((v ^ (v >> 7) ^ (v >> 14)) & (BUCKETS - 1));
}

void N72TexCache::removeFromHash(Node* victim)
{
    if (!victim || !victim->pixelRef) {
        return;
    }
    uint32_t b = bucketFor(victim->pixelRef, victim->offset);
    Node** pp = &mBuckets[b];
    while (*pp) {
        if (*pp == victim) {
            *pp = victim->hashNext;
            victim->hashNext = NULL;
            return;
        }
        pp = &(*pp)->hashNext;
    }
}

void N72TexCache::removeNode(Node* victim, void (*onBeforeDelete)(void*), void* ctx, bool* flushed)
{
    if (!victim) {
        return;
    }
    Node** pp = &mHead;
    while (*pp) {
        if (*pp == victim) {
            *pp = victim->next;
            break;
        }
        pp = &(*pp)->next;
    }
    removeFromHash(victim);
    if (victim->tex) {
        if (onBeforeDelete && !*flushed) {
            onBeforeDelete(ctx);
            *flushed = true;
        }
        glDeleteTextures(1, &victim->tex);
    }
    mBytesUsed -= victim->bytes;
    free(victim);
}

void N72TexCache::evictIfNeeded(size_t needed, void (*onBeforeDelete)(void*), void* ctx, bool* flushed)
{
    while (mBytesUsed + needed > MAX_BYTES && mHead) {
        Node* victim = NULL;
        Node* victimPrev = NULL;
        Node* prev = NULL;
        for (Node* cur = mHead; cur; prev = cur, cur = cur->next) {
            if (!victim || cur->lruSeq < victim->lruSeq) {
                victim = cur;
                victimPrev = prev;
            }
        }
        if (!victim) {
            break;
        }
        if (victimPrev) {
            victimPrev->next = victim->next;
        } else {
            mHead = victim->next;
        }
        removeFromHash(victim);
        if (victim->tex) {
            if (onBeforeDelete && !*flushed) {
                onBeforeDelete(ctx);
                *flushed = true;
            }
            glDeleteTextures(1, &victim->tex);
        }
        mBytesUsed -= victim->bytes;
        free(victim);
    }
}

bool N72TexCache::acquire(const SkBitmap& bitmap, N72TexInfo* out,
                          void (*onBeforeDelete)(void*), void* ctx)
{
    if (bitmap.empty() || bitmap.width() <= 0 || bitmap.height() <= 0) {
        return false;
    }

    const void* ref = bitmap.pixelRef();
    size_t refOff = bitmap.pixelRefOffset();
    uint32_t gen = bitmap.getGenerationID();
    uint16_t w = (uint16_t)bitmap.width();
    uint16_t h = (uint16_t)bitmap.height();
    uint8_t cfg = (uint8_t)bitmap.getConfig();

    Node* staleMatch = NULL;
    if (ref != NULL) {
        uint32_t b = bucketFor(ref, refOff);
        for (Node* cur = mBuckets[b]; cur; cur = cur->hashNext) {
            if (cur->pixelRef == ref && cur->offset == refOff) {
                if (cur->genId == gen && cur->w == w && cur->h == h && cur->cfg == cfg) {
                    cur->lruSeq = ++mSeq;
                    mHits++;
                    out->tex = cur->tex;
                    out->width = cur->w;
                    out->height = cur->h;
                    out->uScale = cur->uScale;
                    out->vScale = cur->vScale;
                    out->isAlphaOnly = cur->isAlphaOnly;
                    return true;
                }
                staleMatch = cur;
                break;
            }
        }
    }

    mMisses++;

    SkAutoLockPixels alp(bitmap);
    if (!bitmap.getPixels()) {
        return false;
    }

    const SkBitmap* srcBm = &bitmap;
    SkBitmap convBm;
    SkBitmap scaledBm;

    /* Clamp to PowerVR MBX GL_MAX_TEXTURE_SIZE (1024) */
    if (srcBm->width() > 1024 || srcBm->height() > 1024) {
        int dw = srcBm->width();
        int dh = srcBm->height();
        if (dw > 1024) {
            dh = (dh * 1024) / dw;
            dw = 1024;
        }
        if (dh > 1024) {
            dw = (dw * 1024) / dh;
            dh = 1024;
        }
        if (dw < 1) dw = 1;
        if (dh < 1) dh = 1;
        scaledBm.setConfig(SkBitmap::kARGB_8888_Config, dw, dh);
        if (!scaledBm.allocPixels()) {
            return false;
        }
        scaledBm.eraseColor(0);
        SkCanvas sc(scaledBm);
        SkRect dstRect = { 0, 0, SkIntToScalar(dw), SkIntToScalar(dh) };
        sc.drawBitmapRect(*srcBm, NULL, dstRect, NULL);
        srcBm = &scaledBm;
    }

    SkBitmap::Config scfg = srcBm->getConfig();
    if (scfg != SkBitmap::kARGB_8888_Config &&
        scfg != SkBitmap::kRGB_565_Config &&
        scfg != SkBitmap::kA8_Config) {
        if (!srcBm->copyTo(&convBm, SkBitmap::kARGB_8888_Config)) {
            return false;
        }
        srcBm = &convBm;
        scfg = SkBitmap::kARGB_8888_Config;
    }

    int uw = srcBm->width();
    int uh = srcBm->height();
    int rb = srcBm->rowBytes();
    const uint8_t* pixels = (const uint8_t*)srcBm->getPixels();
    GLenum glFmt = GL_RGBA;
    GLenum glType = GL_UNSIGNED_BYTE;
    size_t texBytes = (size_t)uw * (size_t)uh * 4u;
    uint8_t isAlphaOnly = 0;

    const void* uploadPtr = pixels;
    if (scfg == SkBitmap::kRGB_565_Config) {
        glFmt = GL_RGB;
        glType = GL_UNSIGNED_SHORT_5_6_5;
        texBytes = (size_t)uw * (size_t)uh * 2u;
        int tightRb = uw * 2;
        if (rb != tightRb) {
            if ((size_t)tightRb * (size_t)uh > mPackCap) {
                uint8_t* p = (uint8_t*)realloc(mPackBuf, (size_t)tightRb * (size_t)uh);
                if (!p) return false;
                mPackBuf = p;
                mPackCap = (size_t)tightRb * (size_t)uh;
            }
            for (int y = 0; y < uh; y++) {
                memcpy(mPackBuf + (size_t)y * tightRb, pixels + (size_t)y * rb, tightRb);
            }
            uploadPtr = mPackBuf;
        }
    } else if (scfg == SkBitmap::kA8_Config) {
        glFmt = GL_LUMINANCE_ALPHA;
        glType = GL_UNSIGNED_BYTE;
        texBytes = (size_t)uw * (size_t)uh * 2u;
        isAlphaOnly = 1;
        if (texBytes > mPackCap) {
            uint8_t* p = (uint8_t*)realloc(mPackBuf, texBytes);
            if (!p) return false;
            mPackBuf = p;
            mPackCap = texBytes;
        }
        for (int y = 0; y < uh; y++) {
            const uint8_t* srow = pixels + (size_t)y * rb;
            uint8_t* drow = mPackBuf + (size_t)y * (size_t)uw * 2u;
            for (int x = 0; x < uw; x++) {
                drow[x * 2 + 0] = srow[x];
                drow[x * 2 + 1] = srow[x];
            }
        }
        uploadPtr = mPackBuf;
    } else {
        int tightRb = uw * 4;
        if (rb != tightRb) {
            if ((size_t)tightRb * (size_t)uh > mPackCap) {
                uint8_t* p = (uint8_t*)realloc(mPackBuf, (size_t)tightRb * (size_t)uh);
                if (!p) return false;
                mPackBuf = p;
                mPackCap = (size_t)tightRb * (size_t)uh;
            }
            for (int y = 0; y < uh; y++) {
                memcpy(mPackBuf + (size_t)y * tightRb, pixels + (size_t)y * rb, tightRb);
            }
            uploadPtr = mPackBuf;
        }
    }

    bool flushed = false;
    size_t extraBytes = 0;
    if (staleMatch) {
        extraBytes = (texBytes > staleMatch->bytes) ? (texBytes - staleMatch->bytes) : 0;
    } else {
        extraBytes = texBytes;
    }
    evictIfNeeded(extraBytes, onBeforeDelete, ctx, &flushed);

    GLuint tex = 0;
    if (staleMatch && staleMatch->tex) {
        /* Flush queued quads using old generation before reusing texture name */
        if (onBeforeDelete && !flushed) {
            onBeforeDelete(ctx);
            flushed = true;
        }
        tex = staleMatch->tex;
    } else {
        glGenTextures(1, &tex);
        if (tex == 0) {
            return false;
        }
    }
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glPixelStorei(GL_UNPACK_ALIGNMENT, (glType == GL_UNSIGNED_SHORT_5_6_5) ? 2 : 1);
    glTexImage2D(GL_TEXTURE_2D, 0, glFmt, uw, uh, 0, glFmt, glType, uploadPtr);

    Node* node = staleMatch;
    if (node) {
        mBytesUsed -= node->bytes;
    } else {
        node = (Node*)calloc(1, sizeof(Node));
        if (!node) {
            glDeleteTextures(1, &tex);
            return false;
        }
        node->pixelRef = ref;
        node->offset = refOff;
        node->next = mHead;
        mHead = node;
        if (ref != NULL) {
            uint32_t b = bucketFor(ref, refOff);
            node->hashNext = mBuckets[b];
            mBuckets[b] = node;
        }
    }
    node->genId = gen;
    node->w = w;
    node->h = h;
    node->cfg = cfg;
    node->isAlphaOnly = isAlphaOnly;
    node->tex = tex;
    node->uScale = 1.0f;
    node->vScale = 1.0f;
    node->bytes = texBytes;
    node->lruSeq = ++mSeq;
    mBytesUsed += texBytes;

    out->tex = tex;
    out->width = w;
    out->height = h;
    out->uScale = 1.0f;
    out->vScale = 1.0f;
    out->isAlphaOnly = isAlphaOnly;
    return true;
}

void N72TexCache::freeGl()
{
    Node* cur = mHead;
    while (cur) {
        Node* nxt = cur->next;
        if (cur->tex) {
            glDeleteTextures(1, &cur->tex);
        }
        free(cur);
        cur = nxt;
    }
    mHead = NULL;
    memset(mBuckets, 0, sizeof(mBuckets));
    mBytesUsed = 0;
}

void N72TexCache::abandonGl()
{
    Node* cur = mHead;
    while (cur) {
        Node* nxt = cur->next;
        free(cur);
        cur = nxt;
    }
    mHead = NULL;
    memset(mBuckets, 0, sizeof(mBuckets));
    mBytesUsed = 0;
}

/* ----------------------------------------------------- N72OpCache */

N72OpCache::N72OpCache()
    : mHead(NULL),
      mBytesUsed(0),
      mSeq(0),
      mScratchIdx(0)
{
    memset(mScratchTex, 0, sizeof(mScratchTex));
}

N72OpCache::~N72OpCache()
{
    abandonGl();
}

void N72OpCache::evictIfNeeded(size_t needed, void (*onBeforeDelete)(void*), void* ctx)
{
    bool flushed = false;
    while (mBytesUsed + needed > MAX_BYTES && mHead) {
        Entry* victim = NULL;
        Entry* victimPrev = NULL;
        Entry* prev = NULL;
        for (Entry* cur = mHead; cur; prev = cur, cur = cur->next) {
            if (!victim || cur->lruSeq < victim->lruSeq) {
                victim = cur;
                victimPrev = prev;
            }
        }
        if (!victim) {
            break;
        }
        if (victimPrev) {
            victimPrev->next = victim->next;
        } else {
            mHead = victim->next;
        }
        if (victim->tex) {
            if (onBeforeDelete && !flushed) {
                onBeforeDelete(ctx);
                flushed = true;
            }
            glDeleteTextures(1, &victim->tex);
        }
        mBytesUsed -= victim->bytes;
        free(victim);
    }
}

GLuint N72OpCache::lookup(uint64_t key, int* outW, int* outH)
{
    if (key == 0) {
        return 0;
    }
    Entry* prev = NULL;
    for (Entry* cur = mHead; cur; prev = cur, cur = cur->next) {
        if (cur->key == key) {
            cur->lruSeq = ++mSeq;
            if (prev != NULL) {
                prev->next = cur->next;
                cur->next = mHead;
                mHead = cur;
            }
            if (outW) *outW = cur->w;
            if (outH) *outH = cur->h;
            return cur->tex;
        }
    }
    return 0;
}

GLuint N72OpCache::uploadCached(uint64_t key, int w, int h, const uint32_t* pixels,
                                void (*onBeforeDelete)(void*), void* ctx)
{
    if (key == 0 || !pixels || w <= 0 || h <= 0) {
        return 0;
    }
    bool flushed = false;
    for (Entry* prev = NULL, *cur = mHead; cur; ) {
        if (cur->key == key) {
            Entry* dup = cur;
            cur = cur->next;
            if (prev) {
                prev->next = cur;
            } else {
                mHead = cur;
            }
            if (dup->tex) {
                if (onBeforeDelete && !flushed) {
                    onBeforeDelete(ctx);
                    flushed = true;
                }
                glDeleteTextures(1, &dup->tex);
            }
            mBytesUsed -= dup->bytes;
            free(dup);
        } else {
            prev = cur;
            cur = cur->next;
        }
    }
    size_t bytes = (size_t)w * (size_t)h * 4u;
    evictIfNeeded(bytes, onBeforeDelete, ctx);

    GLuint tex = 0;
    glGenTextures(1, &tex);
    if (tex == 0) {
        return 0;
    }
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);

    Entry* e = (Entry*)calloc(1, sizeof(Entry));
    if (!e) {
        glDeleteTextures(1, &tex);
        return 0;
    }
    e->key = key;
    e->tex = tex;
    e->w = w;
    e->h = h;
    e->bytes = bytes;
    e->lruSeq = ++mSeq;
    e->next = mHead;
    mHead = e;
    mBytesUsed += bytes;
    return tex;
}

GLuint N72OpCache::uploadScratch(int w, int h, const uint32_t* pixels)
{
    if (!pixels || w <= 0 || h <= 0) {
        return 0;
    }
    int idx = mScratchIdx;
    mScratchIdx = (mScratchIdx + 1) % SCRATCH_SLOTS;
    if (mScratchTex[idx] == 0) {
        glGenTextures(1, &mScratchTex[idx]);
    }
    GLuint tex = mScratchTex[idx];
    if (tex == 0) {
        return 0;
    }
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    return tex;
}

void N72OpCache::freeGl()
{
    Entry* cur = mHead;
    while (cur) {
        Entry* nxt = cur->next;
        if (cur->tex) {
            glDeleteTextures(1, &cur->tex);
        }
        free(cur);
        cur = nxt;
    }
    mHead = NULL;
    mBytesUsed = 0;

    for (int i = 0; i < SCRATCH_SLOTS; i++) {
        if (mScratchTex[i]) {
            glDeleteTextures(1, &mScratchTex[i]);
            mScratchTex[i] = 0;
        }
    }
}

void N72OpCache::abandonGl()
{
    Entry* cur = mHead;
    while (cur) {
        Entry* nxt = cur->next;
        free(cur);
        cur = nxt;
    }
    mHead = NULL;
    mBytesUsed = 0;
    memset(mScratchTex, 0, sizeof(mScratchTex));
}
