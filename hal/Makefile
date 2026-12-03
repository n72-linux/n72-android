W := $(abspath $(dir $(lastword $(MAKEFILE_LIST)))/../..)
KBUILD := $(W)/linux-build-mac
KSRC := $(W)/linux-s5l87xx
GLES := $(W)/n72-gles

CFLAGS ?= -O2 -Wall -Wextra -Werror
CPPFLAGS += -Iinclude -I$(GLES)/include -idirafter $(KBUILD)/usr/include -idirafter $(KSRC)/include/uapi

.PHONY: all clean

all: gralloc_n72/gralloc_n72.o egl_n72_android/egl_android_shim.o

gralloc_n72/gralloc_n72.o: gralloc_n72/gralloc_n72.c gralloc_n72/gralloc_priv.h
	$(CC) $(CFLAGS) $(CPPFLAGS) -fPIC -c $< -o $@

egl_n72_android/egl_android_shim.o: egl_n72_android/egl_android_shim.c gralloc_n72/gralloc_priv.h
	$(CC) $(CFLAGS) $(CPPFLAGS) -fPIC -c $< -o $@

clean:
	rm -f gralloc_n72/*.o egl_n72_android/*.o
