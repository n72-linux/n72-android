/* SPDX-License-Identifier: MIT */
#ifndef N72_HWUI_BATCH_H
#define N72_HWUI_BATCH_H

#include <GLES/gl.h>
#include <stdint.h>

struct N72Vertex {
    float x;
    float y;
    uint8_t r;
    uint8_t g;
    uint8_t b;
    uint8_t a;
    float u;
    float v;
};

struct N72DrawBucket {
    GLuint tex;
    GLenum blendSrc;
    GLenum blendDst;
    int sx;
    int sy;
    int sw;
    int sh;
    uint32_t firstVertex;
    uint32_t vertexCount;
    bool indexedQuads;
};

struct N72BatchStats {
    uint32_t frames;
    uint32_t totalDrawCalls;
    uint32_t totalQuads;
    uint64_t totalFlushUs;
    uint32_t lastDrawCalls;
    uint32_t lastQuads;
    uint32_t lastFlushUs;
};

class N72Batcher {
public:
    N72Batcher();
    ~N72Batcher();

    void beginFrame(int vw, int vh, int ox, int oy);

    bool addQuad(GLuint tex, GLenum src, GLenum dst,
                 int sx, int sy, int sw, int sh,
                 const float xy[8], const float uv[8], const uint8_t rgba[4]);

    bool addQuadColors(GLuint tex, GLenum src, GLenum dst,
                       int sx, int sy, int sw, int sh,
                       const float xy[8], const float uv[8], const uint8_t rgba[16]);

    bool addTriangles(GLuint tex, GLenum src, GLenum dst,
                      int sx, int sy, int sw, int sh,
                      const N72Vertex* verts, uint32_t count);

    void flush();
    void remapTexture(GLuint oldTex, GLuint newTex);

    bool empty() const { return mVertexCount == 0; }
    int viewWidth() const { return mViewW; }
    int viewHeight() const { return mViewH; }
    int originX() const { return mOriginX; }
    int originY() const { return mOriginY; }
    const N72BatchStats& stats() const { return mStats; }

private:
    bool ensureCapacity(uint32_t addVerts, uint32_t addBuckets);
    N72DrawBucket* getBucket(GLuint tex, GLenum src, GLenum dst,
                             int sx, int sy, int sw, int sh,
                             bool indexedQuads);

    N72Vertex* mVertices;
    uint32_t mVertexCount;
    uint32_t mVertexCap;

    N72DrawBucket* mBuckets;
    uint32_t mBucketCount;
    uint32_t mBucketCap;

    int mViewW;
    int mViewH;
    int mOriginX;
    int mOriginY;
    bool mStatsLog;

    N72BatchStats mStats;

    N72Batcher(const N72Batcher&);
    N72Batcher& operator=(const N72Batcher&);
};

#endif /* N72_HWUI_BATCH_H */
