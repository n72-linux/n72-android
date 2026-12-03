#ifndef N72_GRALLOC_PRIV_H
#define N72_GRALLOC_PRIV_H

#include <stdint.h>
#include <hardware/native_window.h>

#define N72_GRALLOC_MAGIC 0x4e373247 /* "N72G" */

enum {
	N72_BUF_FLAG_FB     = 1 << 0,
	N72_BUF_FLAG_ASHMEM = 1 << 1,
	N72_BUF_FLAG_MBX    = 1 << 2,
};

struct n72_private_handle_t {
	native_handle_t base;
	int fd;         /* ashmem or dma-buf fd */
	int magic;
	int flags;
	int size;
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

#endif
