/* SPDX-License-Identifier: MIT */
#ifndef N72_HWUI_ATLAS_H
#define N72_HWUI_ATLAS_H

#include <GLES/gl.h>
#include <stddef.h>
#include <stdint.h>

class SkBitmap;
class SkGlyphCache;
class SkPaint;

struct N72GlyphEntry {
    uint32_t fontId;
    uint32_t sizeBits;
    uint32_t scaleBits;
    uint32_t skewBits;
    uint16_t flags;
    uint16_t glyphId;

    int16_t left;
    int16_t top;
    uint16_t width;
    uint16_t height;
    float advanceX;
    float advanceY;
    float u0, v0, u1, v1;
    uint8_t empty;
    uint8_t occupied;
};

struct N72GlyphKeyHeader {
    uint32_t fontId;
    uint32_t sizeBits;
    uint32_t scaleBits;
    uint32_t skewBits;
    uint32_t baseHash;
    uint16_t flags;
};

class N72GlyphAtlas {
public:
    enum {
        ATLAS_W = 512,
        ATLAS_H = 256,
        HASH_CAP = 1024
    };

    N72GlyphAtlas();
    ~N72GlyphAtlas();

    static void makeKeyHeader(const SkPaint& paint, N72GlyphKeyHeader* out);

    const N72GlyphEntry* lookupFast(const N72GlyphKeyHeader& hdr, uint16_t glyphId);

    const N72GlyphEntry* lookupOrUploadFast(const N72GlyphKeyHeader& hdr,
                                            SkGlyphCache* cache,
                                            uint16_t glyphId,
                                            void (*onBeforeReset)(void*) = NULL,
                                            void* ctx = NULL,
                                            void (*onAtlasFlip)(GLuint oldTex, GLuint newTex, void* ctx) = NULL);

    const N72GlyphEntry* lookupOrUpload(const SkPaint& paint,
                                        SkGlyphCache* cache,
                                        uint16_t glyphId,
                                        void (*onBeforeReset)(void*) = NULL,
                                        void* ctx = NULL,
                                        void (*onAtlasFlip)(GLuint oldTex, GLuint newTex, void* ctx) = NULL);

    void commitUploads();
    void markSubmitted();

    GLuint texture() const { return mTex[mCurSlot]; }
    uint32_t hits() const { return mHits; }
    uint32_t misses() const { return mMisses; }

    void freeGl();
    void abandonGl();

private:
    bool ensureTexture();
    void resetPacking();
    bool allocRect(int w, int h, int* outX, int* outY);

    GLuint mTex[2];
    int mCurSlot;
    bool mSlotSubmitted[2];
    int mDirtyTop[2];
    int mDirtyBot[2];
    uint8_t* mShadowLA;
    int mShelfX;
    int mShelfY;
    int mShelfH;
    uint32_t mHits;
    uint32_t mMisses;
    N72GlyphEntry mEntries[HASH_CAP];

    N72GlyphAtlas(const N72GlyphAtlas&);
    N72GlyphAtlas& operator=(const N72GlyphAtlas&);
};

struct N72TexInfo {
    GLuint tex;
    int width;
    int height;
    float uScale;
    float vScale;
    uint8_t isAlphaOnly;
};

class N72TexCache {
public:
    enum {
        MAX_BYTES = 4 * 1024 * 1024,
        BUCKETS = 128
    };

    N72TexCache();
    ~N72TexCache();

    bool acquire(const SkBitmap& bitmap, N72TexInfo* out,
                 void (*onBeforeDelete)(void*) = NULL, void* ctx = NULL);

    uint32_t hits() const { return mHits; }
    uint32_t misses() const { return mMisses; }
    size_t bytesUsed() const { return mBytesUsed; }

    void freeGl();
    void abandonGl();

private:
    struct Node {
        const void* pixelRef;
        size_t offset;
        uint32_t genId;
        uint16_t w;
        uint16_t h;
        uint8_t cfg;
        uint8_t isAlphaOnly;
        GLuint tex;
        float uScale;
        float vScale;
        size_t bytes;
        uint32_t lruSeq;
        Node* next;
        Node* hashNext;
    };

    static uint32_t bucketFor(const void* ref, size_t off);
    void removeFromHash(Node* victim);
    void removeNode(Node* victim, void (*onBeforeDelete)(void*), void* ctx, bool* flushed);
    void evictIfNeeded(size_t needed, void (*onBeforeDelete)(void*), void* ctx, bool* flushed);
    Node* mHead;
    Node* mBuckets[BUCKETS];
    size_t mBytesUsed;
    uint32_t mSeq;
    uint32_t mHits;
    uint32_t mMisses;
    uint8_t* mPackBuf;
    size_t mPackCap;

    N72TexCache(const N72TexCache&);
    N72TexCache& operator=(const N72TexCache&);
};

class N72OpCache {
public:
    enum {
        MAX_BYTES = 2560 * 1024,
        SCRATCH_SLOTS = 16
    };

    N72OpCache();
    ~N72OpCache();

    GLuint lookup(uint64_t key, int* outW, int* outH);
    GLuint uploadCached(uint64_t key, int w, int h, const uint32_t* pixels,
                        void (*onBeforeDelete)(void*) = NULL, void* ctx = NULL);
    GLuint uploadScratch(int w, int h, const uint32_t* pixels);

    void freeGl();
    void abandonGl();

private:
    struct Entry {
        uint64_t key;
        GLuint tex;
        int w;
        int h;
        size_t bytes;
        uint32_t lruSeq;
        Entry* next;
    };

    void evictIfNeeded(size_t needed, void (*onBeforeDelete)(void*), void* ctx);
    Entry* mHead;
    size_t mBytesUsed;
    uint32_t mSeq;
    GLuint mScratchTex[SCRATCH_SLOTS];
    int mScratchIdx;

    N72OpCache(const N72OpCache&);
    N72OpCache& operator=(const N72OpCache&);
};

#endif /* N72_HWUI_ATLAS_H */
