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
	(*(const volatile __typeof__(*(ptr)) *)(ptr))

#define __atomic_store_n(ptr, val, memorder) \
	do { \
		if ((memorder) != __ATOMIC_RELAXED) \
			__sync_synchronize(); \
		*(volatile __typeof__(*(ptr)) *)(ptr) = (val); \
	} while (0)

#define __atomic_add_fetch(ptr, val, memorder) \
	__sync_add_and_fetch((ptr), (val))

#define __atomic_fetch_or(ptr, val, memorder) \
	__sync_fetch_and_or((ptr), (val))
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
