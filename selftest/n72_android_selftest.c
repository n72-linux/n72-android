/*
 * n72_android_selftest.c - On-device ABI verification for Linux 7.3.6 Android 2.3 compat layer
 *
 * Tests /dev/binder (v7 32-bit), /dev/ashmem, /dev/log/main, and /dev/alarm
 * using the exact Android 2.3 (Gingerbread) 32-bit kernel ABIs.
 */

#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/uio.h>
#include <unistd.h>

#define BINDER_IPC_32BIT 1
#include <linux/android/binder.h>
#include <linux/android/ashmem.h>
#include <linux/android/logger.h>
#include <linux/android/android_alarm.h>

static int failures = 0;

#define CHECK(cond, fmt, ...)                                                 \
	do {                                                                  \
		if (!(cond)) {                                                \
			fprintf(stderr, "FAIL [%s:%d]: " fmt " (errno=%d %s)\n", \
				__func__, __LINE__, ##__VA_ARGS__,            \
				errno, strerror(errno));                      \
			failures++;                                           \
			return -1;                                            \
		}                                                             \
	} while (0)

static int test_binder(void)
{
	int fd;
	struct binder_version ver = { 0 };
	void *map;

	printf("[1/4] Testing /dev/binder (32-bit protocol v7)...\n");
	fd = open("/dev/binder", O_RDWR | O_CLOEXEC);
	CHECK(fd >= 0, "open(/dev/binder)");

	CHECK(ioctl(fd, BINDER_VERSION, &ver) == 0, "ioctl(BINDER_VERSION)");
	printf("      binder protocol_version = %d\n", ver.protocol_version);
	CHECK(ver.protocol_version == 7,
	      "expected protocol_version 7, got %d", ver.protocol_version);

	map = mmap(NULL, 128 * 1024, PROT_READ, MAP_PRIVATE, fd, 0);
	CHECK(map != MAP_FAILED, "mmap(/dev/binder, 128 KiB)");

	munmap(map, 128 * 1024);
	close(fd);
	printf("      PASS\n");
	return 0;
}

static int test_ashmem(void)
{
	int fd;
	char name[ASHMEM_NAME_LEN];
	long size;
	void *p;
	void *p2;
	struct ashmem_pin pin = { 0, 4096 };
	int ret;

	printf("[2/4] Testing /dev/ashmem...\n");
	fd = open("/dev/ashmem", O_RDWR | O_CLOEXEC);
	CHECK(fd >= 0, "open(/dev/ashmem)");

	memset(name, 0, sizeof(name));
	snprintf(name, sizeof(name), "n72_selftest_region");
	CHECK(ioctl(fd, ASHMEM_SET_NAME, name) == 0, "ASHMEM_SET_NAME");
	CHECK(ioctl(fd, ASHMEM_SET_SIZE, 4096) == 0, "ASHMEM_SET_SIZE(4096)");

	memset(name, 0, sizeof(name));
	CHECK(ioctl(fd, ASHMEM_GET_NAME, name) == 0, "ASHMEM_GET_NAME");
	CHECK(strcmp(name, "n72_selftest_region") == 0,
	      "unexpected ASHMEM_GET_NAME '%s'", name);

	size = ioctl(fd, ASHMEM_GET_SIZE, 0);
	CHECK(size == 4096, "expected size 4096, got %ld", size);

	p = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
	CHECK(p != MAP_FAILED, "mmap(PROT_READ|PROT_WRITE)");
	memset(p, 0x5A, 4096);
	CHECK(((volatile unsigned char *)p)[123] == 0x5A, "ashmem readback");

	CHECK(ioctl(fd, ASHMEM_SET_PROT_MASK, PROT_READ) == 0,
	      "ASHMEM_SET_PROT_MASK(PROT_READ)");
	errno = 0;
	p2 = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
	CHECK(p2 == MAP_FAILED && errno == EPERM,
	      "expected EPERM on writable mmap after mask reduction, got %p", p2);

	CHECK(ioctl(fd, ASHMEM_UNPIN, &pin) == 0, "ASHMEM_UNPIN");
	ret = ioctl(fd, ASHMEM_GET_PIN_STATUS, &pin);
	CHECK(ret == ASHMEM_IS_UNPINNED,
	      "expected ASHMEM_IS_UNPINNED, got %d", ret);
	ret = ioctl(fd, ASHMEM_PIN, &pin);
	CHECK(ret == ASHMEM_NOT_PURGED,
	      "expected ASHMEM_NOT_PURGED, got %d", ret);

	munmap(p, 4096);
	close(fd);
	printf("      PASS\n");
	return 0;
}

static int test_logger(void)
{
	int wfd, rfd;
	unsigned char prio = 4; /* ANDROID_LOG_INFO */
	const char tag[] = "N72Test";
	const char msg[] = "sense-3.5-selftest";
	struct iovec iov[3];
	ssize_t n;
	int log_len;
	unsigned char buf[LOGGER_ENTRY_MAX_LEN];
	struct logger_entry *entry = (struct logger_entry *)buf;
	int found = 0;

	printf("[3/4] Testing /dev/log/main...\n");
	rfd = open("/dev/log/main", O_RDONLY | O_NONBLOCK | O_CLOEXEC);
	CHECK(rfd >= 0, "open(/dev/log/main, O_RDONLY)");
	wfd = open("/dev/log/main", O_WRONLY | O_CLOEXEC);
	CHECK(wfd >= 0, "open(/dev/log/main, O_WRONLY)");

	iov[0].iov_base = &prio;
	iov[0].iov_len = 1;
	iov[1].iov_base = (void *)tag;
	iov[1].iov_len = sizeof(tag);
	iov[2].iov_base = (void *)msg;
	iov[2].iov_len = sizeof(msg);

	n = writev(wfd, iov, 3);
	CHECK(n == (ssize_t)(1 + sizeof(tag) + sizeof(msg)),
	      "writev returned %zd", n);

	log_len = ioctl(rfd, LOGGER_GET_LOG_LEN, 0);
	CHECK(log_len > 0, "LOGGER_GET_LOG_LEN returned %d", log_len);

	while ((n = read(rfd, buf, sizeof(buf))) > 0) {
		CHECK((size_t)n >= sizeof(*entry), "short read %zd", n);
		CHECK((size_t)n == sizeof(*entry) + entry->len,
		      "entry->len mismatch: n=%zd entry->len=%u", n, entry->len);
		if (entry->len == 1 + sizeof(tag) + sizeof(msg) &&
		    entry->msg[0] == prio &&
		    memcmp(entry->msg + 1, tag, sizeof(tag)) == 0 &&
		    memcmp(entry->msg + 1 + sizeof(tag), msg, sizeof(msg)) == 0) {
			found = 1;
			break;
		}
	}
	CHECK(found, "did not read back written logger_entry");

	close(wfd);
	close(rfd);
	printf("      PASS\n");
	return 0;
}

static int test_alarm(void)
{
	int fd;
	struct android_alarm_timespec ts = { 0, 0 };
	int mask;

	printf("[4/4] Testing /dev/alarm...\n");
	fd = open("/dev/alarm", O_RDWR | O_CLOEXEC);
	CHECK(fd >= 0, "open(/dev/alarm)");

	CHECK(ioctl(fd, ANDROID_ALARM_GET_TIME(ANDROID_ALARM_ELAPSED_REALTIME), &ts) == 0,
	      "ANDROID_ALARM_GET_TIME");
	printf("      elapsed_realtime = %ld.%09ld s\n",
	       (long)ts.tv_sec, (long)ts.tv_nsec);
	CHECK(ts.tv_sec >= 0 && ts.tv_nsec >= 0 && ts.tv_nsec < 1000000000L,
	      "invalid timespec %ld.%09ld", (long)ts.tv_sec, (long)ts.tv_nsec);

	/* Arm an alarm 50 ms in the future */
	ts.tv_nsec += 50 * 1000 * 1000;
	if (ts.tv_nsec >= 1000000000L) {
		ts.tv_sec += 1;
		ts.tv_nsec -= 1000000000L;
	}
	CHECK(ioctl(fd, ANDROID_ALARM_SET(ANDROID_ALARM_ELAPSED_REALTIME), &ts) == 0,
	      "ANDROID_ALARM_SET");

	mask = ioctl(fd, ANDROID_ALARM_WAIT, 0);
	CHECK(mask > 0 && (mask & ANDROID_ALARM_ELAPSED_REALTIME_MASK),
	      "ANDROID_ALARM_WAIT returned 0x%x", mask);

	close(fd);
	printf("      PASS\n");
	return 0;
}

int main(void)
{
	printf("=== n72 Android 2.3 Kernel ABI Self-Test ===\n");
	test_binder();
	test_ashmem();
	test_logger();
	test_alarm();

	if (failures) {
		fprintf(stderr, "=== FAILED (%d failures) ===\n", failures);
		return 1;
	}
	printf("=== ALL 4 TESTS PASSED ===\n");
	return 0;
}
