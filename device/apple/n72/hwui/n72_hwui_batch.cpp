/* SPDX-License-Identifier: MIT */
#include "n72_hwui_batch.h"

#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

enum { MAX_INDEXED_QUADS = 1024 };
static uint16_t sQuadIndices[MAX_INDEXED_QUADS * 6];
static pthread_once_t sQuadIndicesOnce = PTHREAD_ONCE_INIT;

static void init_quad_indices(void)
{
    for (uint32_t q = 0; q < MAX_INDEXED_QUADS; q++) {
        uint16_t base = (uint16_t)(q * 4u);
        sQuadIndices[q * 6 + 0] = base + 0;
        sQuadIndices[q * 6 + 1] = base + 1;
        sQuadIndices[q * 6 + 2] = base + 2;
        sQuadIndices[q * 6 + 3] = base + 0;
        sQuadIndices[q * 6 + 4] = base + 2;
        sQuadIndices[q * 6 + 5] = base + 3;
    }
}

#ifndef N72_HWUI_HOST_TEST
#include <cutils/log.h>
#include <cutils/properties.h>
#else
#include <stdio.h>
#define LOGI(...) do {} while (0)
#define property_get(k, v, d) (strcpy((v), (d)), 1)
#endif

static uint64_t n72_now_us(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000ULL + (uint64_t)(ts.tv_nsec / 1000ULL);
}

N72Batcher::N72Batcher()
    : mVertices(NULL),
      mVertexCount(0),
      mVertexCap(0),
      mBuckets(NULL),
      mBucketCount(0),
      mBucketCap(0),
      mViewW(0),
      mViewH(0),
      mOriginX(0),
      mOriginY(0),
      mStatsLog(false)
{
    memset(&mStats, 0, sizeof(mStats));
    ensureCapacity(4096, 256);
}

N72Batcher::~N72Batcher()
{
    free(mVertices);
    free(mBuckets);
    mVertices = NULL;
    mBuckets = NULL;
}

bool N72Batcher::ensureCapacity(uint32_t addVerts, uint32_t addBuckets)
{
    if (mVertexCount + addVerts > mVertexCap) {
        uint32_t newCap = mVertexCap ? mVertexCap : 4096;
        while (newCap < mVertexCount + addVerts) {
            newCap *= 2;
        }
        N72Vertex* nv = (N72Vertex*)realloc(mVertices, newCap * sizeof(N72Vertex));
        if (!nv) {
            return false;
        }
        mVertices = nv;
        mVertexCap = newCap;
    }

    if (mBucketCount + addBuckets > mBucketCap) {
        uint32_t newCap = mBucketCap ? mBucketCap : 256;
        while (newCap < mBucketCount + addBuckets) {
            newCap *= 2;
        }
        N72DrawBucket* nb = (N72DrawBucket*)realloc(mBuckets, newCap * sizeof(N72DrawBucket));
        if (!nb) {
            return false;
        }
        mBuckets = nb;
        mBucketCap = newCap;
    }
    return true;
}

void N72Batcher::beginFrame(int vw, int vh, int ox, int oy)
{
    mViewW = vw;
    mViewH = vh;
    mOriginX = ox;
    mOriginY = oy;
    mVertexCount = 0;
    mBucketCount = 0;
}

void N72Batcher::remapTexture(GLuint oldTex, GLuint newTex)
{
    if (oldTex == 0 || oldTex == newTex) {
        return;
    }
    for (uint32_t i = 0; i < mBucketCount; i++) {
        if (mBuckets[i].tex == oldTex) {
            mBuckets[i].tex = newTex;
        }
    }
}

N72DrawBucket* N72Batcher::getBucket(GLuint tex, GLenum src, GLenum dst,
                                     int sx, int sy, int sw, int sh,
                                     bool indexedQuads)
{
    if (mBucketCount > 0) {
        N72DrawBucket* prev = &mBuckets[mBucketCount - 1];
        if (prev->tex == tex &&
            prev->blendSrc == src &&
            prev->blendDst == dst &&
            prev->sx == sx &&
            prev->sy == sy &&
            prev->sw == sw &&
            prev->sh == sh &&
            prev->indexedQuads == indexedQuads &&
            prev->firstVertex + prev->vertexCount == mVertexCount) {
            return prev;
        }
    }

    if (!ensureCapacity(0, 1)) {
        return NULL;
    }
    N72DrawBucket* b = &mBuckets[mBucketCount++];
    b->tex = tex;
    b->blendSrc = src;
    b->blendDst = dst;
    b->sx = sx;
    b->sy = sy;
    b->sw = sw;
    b->sh = sh;
    b->firstVertex = mVertexCount;
    b->vertexCount = 0;
    b->indexedQuads = indexedQuads;
    return b;
}

bool N72Batcher::addQuad(GLuint tex, GLenum src, GLenum dst,
                         int sx, int sy, int sw, int sh,
                         const float xy[8], const float uv[8], const uint8_t rgba[4])
{
    if (sw <= 0 || sh <= 0) {
        return true;
    }
    if (!ensureCapacity(4, 1)) {
        return false;
    }
    N72DrawBucket* b = getBucket(tex, src, dst, sx, sy, sw, sh, true);
    if (!b) {
        return false;
    }

    N72Vertex* v = &mVertices[mVertexCount];
    for (int i = 0; i < 4; i++) {
        v[i].x = xy[i * 2];
        v[i].y = xy[i * 2 + 1];
        v[i].u = uv ? uv[i * 2] : 0.0f;
        v[i].v = uv ? uv[i * 2 + 1] : 0.0f;
        v[i].r = rgba[0];
        v[i].g = rgba[1];
        v[i].b = rgba[2];
        v[i].a = rgba[3];
    }

    mVertexCount += 4;
    b->vertexCount += 4;
    return true;
}

bool N72Batcher::addQuadColors(GLuint tex, GLenum src, GLenum dst,
                               int sx, int sy, int sw, int sh,
                               const float xy[8], const float uv[8], const uint8_t rgba[16])
{
    if (sw <= 0 || sh <= 0) {
        return true;
    }
    if (!ensureCapacity(4, 1)) {
        return false;
    }
    N72DrawBucket* b = getBucket(tex, src, dst, sx, sy, sw, sh, true);
    if (!b) {
        return false;
    }

    N72Vertex* v = &mVertices[mVertexCount];
    for (int i = 0; i < 4; i++) {
        v[i].x = xy[i * 2];
        v[i].y = xy[i * 2 + 1];
        v[i].u = uv ? uv[i * 2] : 0.0f;
        v[i].v = uv ? uv[i * 2 + 1] : 0.0f;
        v[i].r = rgba[i * 4 + 0];
        v[i].g = rgba[i * 4 + 1];
        v[i].b = rgba[i * 4 + 2];
        v[i].a = rgba[i * 4 + 3];
    }

    mVertexCount += 4;
    b->vertexCount += 4;
    return true;
}

bool N72Batcher::addTriangles(GLuint tex, GLenum src, GLenum dst,
                              int sx, int sy, int sw, int sh,
                              const N72Vertex* verts, uint32_t count)
{
    if (!verts || count == 0 || sw <= 0 || sh <= 0) {
        return true;
    }
    if (!ensureCapacity(count, 1)) {
        return false;
    }
    N72DrawBucket* b = getBucket(tex, src, dst, sx, sy, sw, sh, false);
    if (!b) {
        return false;
    }

    memcpy(&mVertices[mVertexCount], verts, count * sizeof(N72Vertex));
    mVertexCount += count;
    b->vertexCount += count;
    return true;
}

void N72Batcher::flush()
{
    if (mVertexCount == 0 || mBucketCount == 0 || mViewW <= 0 || mViewH <= 0) {
        mVertexCount = 0;
        mBucketCount = 0;
        return;
    }

    pthread_once(&sQuadIndicesOnce, init_quad_indices);

    uint64_t t0 = n72_now_us();

    glViewport(0, 0, mViewW, mViewH);
    glMatrixMode(GL_PROJECTION);
    glLoadIdentity();
    glOrthof((GLfloat)mOriginX, (GLfloat)(mOriginX + mViewW),
             (GLfloat)(mOriginY + mViewH), (GLfloat)mOriginY,
             -1.0f, 1.0f);
    glMatrixMode(GL_MODELVIEW);
    glLoadIdentity();

    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_LIGHTING);
    glDisable(GL_ALPHA_TEST);
    glDisable(GL_FOG);
    glDisable(GL_DITHER);
    glShadeModel(GL_SMOOTH);

    glEnableClientState(GL_VERTEX_ARRAY);
    glEnableClientState(GL_COLOR_ARRAY);
    glDisableClientState(GL_NORMAL_ARRAY);

    glTexEnvi(GL_TEXTURE_ENV, GL_TEXTURE_ENV_MODE, GL_MODULATE);

    const N72Vertex* curVtxBase = NULL;
    GLuint curTex = (GLuint)-1;
    int texEnabled = -1;
    int blendEnabled = -1;
    int scissorEnabled = -1;
    GLenum curSrc = 0;
    GLenum curDst = 0;
    int curSx = -1, curSy = -1, curSw = -1, curSh = -1;

    uint32_t emittedQuads = 0;
    for (uint32_t i = 0; i < mBucketCount; i++) {
        const N72DrawBucket& b = mBuckets[i];
        if (b.vertexCount == 0) {
            continue;
        }

        bool fullViewport = (b.sx <= mOriginX && b.sy <= mOriginY &&
                             b.sx + b.sw >= mOriginX + mViewW &&
                             b.sy + b.sh >= mOriginY + mViewH);
        if (fullViewport) {
            if (scissorEnabled != 0) {
                glDisable(GL_SCISSOR_TEST);
                scissorEnabled = 0;
            }
        } else {
            if (scissorEnabled != 1) {
                glEnable(GL_SCISSOR_TEST);
                scissorEnabled = 1;
            }
            if (b.sx != curSx || b.sy != curSy || b.sw != curSw || b.sh != curSh) {
                /* GL scissor uses bottom-left Y in target pixels relative to origin */
                int localX = b.sx - mOriginX;
                int localYBottom = (mOriginY + mViewH) - (b.sy + b.sh);
                glScissor(localX, localYBottom, b.sw, b.sh);
                curSx = b.sx;
                curSy = b.sy;
                curSw = b.sw;
                curSh = b.sh;
            }
        }

        if (b.blendSrc == GL_ONE && b.blendDst == GL_ZERO) {
            if (blendEnabled != 0) {
                glDisable(GL_BLEND);
                blendEnabled = 0;
            }
        } else {
            if (blendEnabled != 1) {
                glEnable(GL_BLEND);
                blendEnabled = 1;
            }
            if (b.blendSrc != curSrc || b.blendDst != curDst) {
                glBlendFunc(b.blendSrc, b.blendDst);
                curSrc = b.blendSrc;
                curDst = b.blendDst;
            }
        }

        if (b.tex == 0) {
            if (texEnabled != 0) {
                glDisable(GL_TEXTURE_2D);
                glDisableClientState(GL_TEXTURE_COORD_ARRAY);
                texEnabled = 0;
            }
        } else {
            if (texEnabled != 1) {
                glEnable(GL_TEXTURE_2D);
                glEnableClientState(GL_TEXTURE_COORD_ARRAY);
                texEnabled = 1;
            }
            if (b.tex != curTex) {
                glBindTexture(GL_TEXTURE_2D, b.tex);
                curTex = b.tex;
            }
        }

        if (b.indexedQuads) {
            uint32_t totalQuads = b.vertexCount / 4;
            uint32_t qOff = 0;
            while (qOff < totalQuads) {
                uint32_t chunk = totalQuads - qOff;
                if (chunk > MAX_INDEXED_QUADS) {
                    chunk = MAX_INDEXED_QUADS;
                }
                const N72Vertex* base = &mVertices[b.firstVertex + qOff * 4];
                if (base != curVtxBase) {
                    glVertexPointer(2, GL_FLOAT, sizeof(N72Vertex), &base->x);
                    glColorPointer(4, GL_UNSIGNED_BYTE, sizeof(N72Vertex), &base->r);
                    glTexCoordPointer(2, GL_FLOAT, sizeof(N72Vertex), &base->u);
                    curVtxBase = base;
                }
                glDrawElements(GL_TRIANGLES, (GLsizei)(chunk * 6), GL_UNSIGNED_SHORT, sQuadIndices);
                qOff += chunk;
            }
            emittedQuads += totalQuads;
        } else {
            const N72Vertex* base = &mVertices[0];
            if (base != curVtxBase) {
                glVertexPointer(2, GL_FLOAT, sizeof(N72Vertex), &base->x);
                glColorPointer(4, GL_UNSIGNED_BYTE, sizeof(N72Vertex), &base->r);
                glTexCoordPointer(2, GL_FLOAT, sizeof(N72Vertex), &base->u);
                curVtxBase = base;
            }
            glDrawArrays(GL_TRIANGLES, (GLint)b.firstVertex, (GLsizei)b.vertexCount);
            emittedQuads += b.vertexCount / 6;
        }
    }

    if (scissorEnabled == 1) {
        glDisable(GL_SCISSOR_TEST);
    }
    if (texEnabled == 1) {
        glDisableClientState(GL_TEXTURE_COORD_ARRAY);
        glDisable(GL_TEXTURE_2D);
    }
    glDisableClientState(GL_COLOR_ARRAY);
    glDisableClientState(GL_VERTEX_ARRAY);

    uint32_t dt = (uint32_t)(n72_now_us() - t0);
    mStats.frames++;
    mStats.lastDrawCalls = mBucketCount;
    mStats.lastQuads = emittedQuads;
    mStats.lastFlushUs = dt;
    mStats.totalDrawCalls += mBucketCount;
    mStats.totalQuads += emittedQuads;
    mStats.totalFlushUs += dt;

    if (mStats.frames == 1 || (mStats.frames % 120) == 0) {
        char prop[32] = "0";
        property_get("debug.n72.hwui.stats", prop, "0");
        mStatsLog = (prop[0] == '1');
    }
    if (mStats.frames == 1 || (mStats.frames % 120) == 0 || mStatsLog) {
        LOGI("n72-hwui flush: frame=%u calls=%u quads=%u flush=%uus (avg_calls=%u)",
             mStats.frames, mBucketCount, emittedQuads, dt,
             mStats.totalDrawCalls / mStats.frames);
    }

    mVertexCount = 0;
    mBucketCount = 0;
}
