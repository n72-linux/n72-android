W := $(abspath $(dir $(lastword $(MAKEFILE_LIST)))/../../..)
GLES := $(W)/n72-gles

HOSTCC ?= cc
HOSTFLAGS ?= -O2 -Wall -Wextra -Wno-unused-parameter -std=gnu11 -I$(GLES)/include -I$(GLES)/src -DN72_HOST

.PHONY: host run clean

host: sense35_gles_preview_host

sense35_gles_preview_host: sense35_gles_preview.c $(GLES)/build/host/libGLESv1_CM_host.a
	$(HOSTCC) $(HOSTFLAGS) -o $@ $< $(GLES)/build/host/libGLESv1_CM_host.a -lm -lpthread

run: host
	mkdir -p $(W)/n72-android/out/preview
	./sense35_gles_preview_host $(W)/n72-android/out/preview

clean:
	rm -f sense35_gles_preview_host
