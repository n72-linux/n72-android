# Cross-build n72_android_selftest against the Linux 7.3.6 uapi headers

W := $(abspath $(dir $(lastword $(MAKEFILE_LIST)))/../..)
KBUILD := $(W)/linux-build-mac
KSRC := $(W)/linux-s5l87xx

CFLAGS ?= -O2 -Wall -Wextra -Werror
CPPFLAGS += -idirafter $(KBUILD)/usr/include -idirafter $(KSRC)/include/uapi

TARGET := n72_android_selftest

.PHONY: all clean

all: $(TARGET)

$(TARGET): n72_android_selftest.c
	$(CC) $(CFLAGS) $(CPPFLAGS) $(LDFLAGS) -o $@ $<

clean:
	rm -f $(TARGET)
