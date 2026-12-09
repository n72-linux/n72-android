#ifndef N72_GRALLOC_PRIV_H
#define N72_GRALLOC_PRIV_H

#include <stdint.h>
#include <cutils/native_handle.h>

#define N72_GRALLOC_MAGIC 0x4e373247 /* "N72G" */

#define N72_WRITER_NONE 0x00000000u
#define N72_WRITER_CPU  0x43505531u /* "CPU1" */
#define N72_WRITER_GPU  0x47505531u /* "GPU1" */

enum {
	N72_BUF_FLAG_FB          = 1 << 0,
	N72_BUF_FLAG_ASHMEM      = 1 << 1,
	N72_BUF_FLAG_MBX         = 1 << 2,
	N72_BUF_FLAG_CACHED      = 1 << 3,
	N72_BUF_FLAG_BGRA        = 1 << 4,
	N72_BUF_FLAG_SW_WRITTEN  = 1 << 5,
	N72_BUF_FLAG_GPU_WRITTEN = 1 << 6,
	N72_BUF_FLAG_CONTIG      = 1 << 7,
};

struct n72_buf_meta {
	uint32_t writer;
	uint32_t seq;
	uint32_t reserved[14];
};

struct n72_private_handle_t {
	native_handle_t base;
	int fd;
	int magic;
	int flags;
	int size;
	int meta_off;
	int offset;
	uint32_t gpu_addr;
	uint32_t mbx_handle;
	int width;
	int height;
	int stride_px;
	int format;
	void *cpu_base;
};

#define N72_HANDLE_NUM_FDS 1
#define N72_HANDLE_NUM_INTS \
	((int)((sizeof(struct n72_private_handle_t) - sizeof(native_handle_t)) / sizeof(int)) - N72_HANDLE_NUM_FDS)

static inline volatile struct n72_buf_meta *
n72_handle_meta(const struct n72_private_handle_t *hnd)
{
	if (!hnd || !hnd->cpu_base || hnd->meta_off <= 0 ||
	    hnd->meta_off + (int)sizeof(struct n72_buf_meta) > hnd->size)
		return NULL;
	return (volatile struct n72_buf_meta *)((uint8_t *)hnd->cpu_base + hnd->meta_off);
}

#endif
