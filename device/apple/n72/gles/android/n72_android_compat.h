/* SPDX-License-Identifier: MIT */
/*
 * n72_android_compat.h - Gingerbread Bionic + GCC 4.4.3 compatibility layer
 * Force-included via -include for device/apple/n72/gles.
 */
#ifndef N72_ANDROID_COMPAT_H
#define N72_ANDROID_COMPAT_H

#if !defined(__ASSEMBLER__) && !defined(__ASSEMBLY__)

#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>

#ifndef O_CLOEXEC
#define O_CLOEXEC 02000000
#endif

#if defined(__arm__)
static __inline__ void n72_dmb(void)
{
	__asm__ __volatile__("mcr p15, 0, %0, c7, c10, 5" : : "r"(0) : "memory");
}

static __inline__ uint32_t n72_add_fetch_u32(volatile uint32_t *ptr, uint32_t val)
{
	uint32_t res, tmp;
	__asm__ __volatile__(
		"1: ldrex %0, [%2]\n"
		"   add   %0, %0, %3\n"
		"   strex %1, %0, [%2]\n"
		"   cmp   %1, #0\n"
		"   bne   1b\n"
		: "=&r"(res), "=&r"(tmp)
		: "r"(ptr), "r"(val)
		: "cc", "memory");
	return res;
}

static __inline__ uint32_t n72_fetch_or_u32(volatile uint32_t *ptr, uint32_t val)
{
	uint32_t old, nval, tmp;
	__asm__ __volatile__(
		"1: ldrex %0, [%3]\n"
		"   orr   %1, %0, %4\n"
		"   strex %2, %1, [%3]\n"
		"   cmp   %2, #0\n"
		"   bne   1b\n"
		: "=&r"(old), "=&r"(nval), "=&r"(tmp)
		: "r"(ptr), "r"(val)
		: "cc", "memory");
	return old;
}
#else
static __inline__ void n72_dmb(void)
{
	__sync_synchronize();
}

static __inline__ uint32_t n72_add_fetch_u32(volatile uint32_t *ptr, uint32_t val)
{
	return __sync_add_and_fetch(ptr, val);
}

static __inline__ uint32_t n72_fetch_or_u32(volatile uint32_t *ptr, uint32_t val)
{
	return __sync_fetch_and_or(ptr, val);
}
#endif

#if defined(__GNUC__) && (__GNUC__ < 4 || (__GNUC__ == 4 && __GNUC_MINOR__ < 7))
#ifndef __ATOMIC_RELAXED
#define __ATOMIC_RELAXED 0
#define __ATOMIC_CONSUME 1
#define __ATOMIC_ACQUIRE 2
#define __ATOMIC_RELEASE 3
#define __ATOMIC_ACQ_REL 4
#define __ATOMIC_SEQ_CST 5
#endif

#define __atomic_load_n(ptr, memorder) \
	({ \
		__typeof__(*(ptr)) _v = *(const volatile __typeof__(*(ptr)) *)(ptr); \
		if ((memorder) != __ATOMIC_RELAXED) \
			n72_dmb(); \
		_v; \
	})

#define __atomic_store_n(ptr, val, memorder) \
	do { \
		if ((memorder) != __ATOMIC_RELAXED) \
			n72_dmb(); \
		*(volatile __typeof__(*(ptr)) *)(ptr) = (val); \
	} while (0)

#define __atomic_add_fetch(ptr, val, memorder) \
	({ \
		uint32_t _r; \
		if ((memorder) != __ATOMIC_RELAXED) \
			n72_dmb(); \
		_r = n72_add_fetch_u32((volatile uint32_t *)(void *)(ptr), (uint32_t)(val)); \
		if ((memorder) != __ATOMIC_RELAXED) \
			n72_dmb(); \
		_r; \
	})

#define __atomic_fetch_or(ptr, val, memorder) \
	({ \
		uint32_t _r; \
		if ((memorder) != __ATOMIC_RELAXED) \
			n72_dmb(); \
		_r = n72_fetch_or_u32((volatile uint32_t *)(void *)(ptr), (uint32_t)(val)); \
		if ((memorder) != __ATOMIC_RELAXED) \
			n72_dmb(); \
		_r; \
	})
#endif

struct n72_tls_state {
	void *f_gl_cur;
	void *f_gl_cur_int;
	void *f_cur_egl_ctx;
	int f_egl_error;
	int f_tls_null_init;
	void *f_tls_null_ctx;
};

struct n72_tls_state *n72_tls_get(void);
void *n72_tls_ensure_null(void);

#define gl_cur        (*(struct gl_context **)&n72_tls_get()->f_gl_cur)
#define gl_cur_int    (*(struct gl_context **)&n72_tls_get()->f_gl_cur_int)
#define tls_null_ctx  (*(struct gl_context *)n72_tls_ensure_null())
#define tls_null_init (n72_tls_get()->f_tls_null_init)

#endif /* !__ASSEMBLER__ && !__ASSEMBLY__ */

#endif /* N72_ANDROID_COMPAT_H */
