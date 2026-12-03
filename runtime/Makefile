W := $(abspath $(dir $(lastword $(MAKEFILE_LIST)))/../..)
KBUILD := $(W)/linux-build-mac
KSRC := $(W)/linux-s5l87xx

CFLAGS ?= -O2 -Wall -Wextra -Werror
CPPFLAGS += -idirafter $(KBUILD)/usr/include -idirafter $(KSRC)/include/uapi
HOSTCC ?= cc

.PHONY: all test clean

all: n72-input-bridge

n72-input-bridge: n72-input-bridge.c
	$(CC) $(CFLAGS) $(CPPFLAGS) $(LDFLAGS) -o $@ $<

test: n72-input-bridge.c
	$(HOSTCC) $(CFLAGS) -DN72_INPUT_HOST_TEST -o n72-input-bridge-host-test $<
	./n72-input-bridge-host-test
	rm -f n72-input-bridge-host-test

clean:
	rm -f n72-input-bridge n72-input-bridge-host-test
