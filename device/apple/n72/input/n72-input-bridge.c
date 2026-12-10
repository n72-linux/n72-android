/*
 * n72-input-bridge.c - Input bridge for Android 2.3 (Gingerbread) on iPod touch 2G
 *
 * 1. Converts "Apple Zephyr2 multi-touch" (MT Protocol B) into a virtual
 *    uinput device "n72-touchscreen" speaking MT Protocol A (SYN_MT_REPORT),
 *    which Android 2.3's InputReader expects for multi-touch & pinch-to-zoom.
 * 2. Converts "gpio-keys" (Home, Power, Vol+, Vol-) into "n72-navkeys":
 *      - Single Home tap           -> KEY_BACK
 *      - Double Home tap           -> KEY_HOME
 *      - Double Home tap + hold    -> KEY_HOME (held -> Recent Apps)
 *      - Single Home hold (>=450ms)-> KEY_MENU
 *      - Power / Vol+ / Vol-       -> passthrough
 *
 * Build target binary: Android.mk (static sbin binary) or runtime Makefile
 * Build & run host selftest: cc -O2 -Wall -Wextra -DN72_INPUT_HOST_TEST n72-input-bridge.c -o test && ./test
 */

#define _GNU_SOURCE
#include <errno.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#ifdef N72_INPUT_HOST_TEST
/* Minimal Linux input constants for macOS host unit testing */
struct input_event {
	int64_t tv_sec;
	int64_t tv_usec;
	uint16_t type;
	uint16_t code;
	int32_t value;
};
#define EV_SYN			0x00
#define EV_KEY			0x01
#define EV_ABS			0x03
#define SYN_REPORT		0
#define SYN_MT_REPORT		2
#define KEY_HOME		102
#define KEY_VOLUMEDOWN		114
#define KEY_VOLUMEUP		115
#define KEY_POWER		116
#define KEY_MENU		139
#define KEY_BACK		158
#define KEY_HOMEPAGE		172
#define BTN_TOUCH		0x14a
#define ABS_X			0x00
#define ABS_Y			0x01
#define ABS_MT_SLOT		0x2f
#define ABS_MT_TOUCH_MAJOR	0x30
#define ABS_MT_WIDTH_MAJOR	0x32
#define ABS_MT_POSITION_X	0x35
#define ABS_MT_POSITION_Y	0x36
#define ABS_MT_TRACKING_ID	0x39
#else
#include <dirent.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <poll.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <unistd.h>

/* Android 2.3 Bionic headers predate MT Protocol B & input properties */
#ifndef SYN_MT_REPORT
#define SYN_MT_REPORT 2
#endif
#ifndef ABS_MT_SLOT
#define ABS_MT_SLOT 0x2f
#endif
#ifndef ABS_MT_TOUCH_MAJOR
#define ABS_MT_TOUCH_MAJOR 0x30
#endif
#ifndef ABS_MT_WIDTH_MAJOR
#define ABS_MT_WIDTH_MAJOR 0x32
#endif
#ifndef ABS_MT_POSITION_X
#define ABS_MT_POSITION_X 0x35
#endif
#ifndef ABS_MT_POSITION_Y
#define ABS_MT_POSITION_Y 0x36
#endif
#ifndef ABS_MT_TRACKING_ID
#define ABS_MT_TRACKING_ID 0x39
#endif
#ifndef BUS_VIRTUAL
#define BUS_VIRTUAL 0x06
#endif
#ifndef INPUT_PROP_DIRECT
#define INPUT_PROP_DIRECT 0x01
#endif
#ifndef UI_SET_PROPBIT
#define UI_SET_PROPBIT _IOW(UINPUT_IOCTL_BASE, 110, int)
#endif
#endif

#define MAX_MT_SLOTS		16
#define HOME_HOLD_MS		450
#define HOME_DOUBLE_TAP_MS	250
#define SYNTH_RELEASE_MS	25

typedef void (*emit_fn_t)(void *ctx, uint16_t type, uint16_t code, int32_t value);

struct mt_slot {
	bool active;
	int32_t tracking_id;
	int32_t x;
	int32_t y;
	int32_t touch_major;
	int32_t width_major;
};

struct touch_bridge_state {
	int current_slot;
	bool was_down;
	struct mt_slot slots[MAX_MT_SLOTS];
};

struct key_bridge_state {
	bool home_phys_down;
	bool home_hold_fired;
	bool home_in_double;
	bool pending_single_tap;
	int64_t hold_deadline_ms;
	int64_t tap_deadline_ms;
	uint16_t pending_release_code;
	int64_t release_deadline_ms;
};

#ifndef N72_INPUT_HOST_TEST
static int64_t now_monotonic_ms(void)
{
	struct timespec ts;
	if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0)
		return 0;
	return (int64_t)ts.tv_sec * 1000LL + (int64_t)(ts.tv_nsec / 1000000LL);
}
#endif

static void touch_bridge_init(struct touch_bridge_state *st)
{
	memset(st, 0, sizeof(*st));
	for (int i = 0; i < MAX_MT_SLOTS; i++)
		st->slots[i].tracking_id = -1;
}

static void touch_bridge_handle(struct touch_bridge_state *st,
				const struct input_event *ev,
				emit_fn_t emit, void *ctx)
{
	if (ev->type == EV_ABS) {
		if (ev->code == ABS_MT_SLOT) {
			if (ev->value >= 0 && ev->value < MAX_MT_SLOTS)
				st->current_slot = ev->value;
			return;
		}
		struct mt_slot *s = &st->slots[st->current_slot];
		switch (ev->code) {
		case ABS_MT_TRACKING_ID:
			if (ev->value < 0) {
				s->active = false;
				s->tracking_id = -1;
			} else {
				s->active = true;
				s->tracking_id = ev->value;
			}
			break;
		case ABS_MT_POSITION_X:
			s->x = ev->value;
			break;
		case ABS_MT_POSITION_Y:
			s->y = ev->value;
			break;
		case ABS_MT_TOUCH_MAJOR:
			s->touch_major = ev->value;
			break;
		case ABS_MT_WIDTH_MAJOR:
			s->width_major = ev->value;
			break;
		default:
			break;
		}
		return;
	}

	if (ev->type == EV_SYN && ev->code == SYN_REPORT) {
		int active_count = 0;
		int first_idx = -1;

		for (int i = 0; i < MAX_MT_SLOTS; i++) {
			if (!st->slots[i].active)
				continue;
			if (first_idx < 0)
				first_idx = i;
			active_count++;

			emit(ctx, EV_ABS, ABS_MT_TRACKING_ID, st->slots[i].tracking_id);
			emit(ctx, EV_ABS, ABS_MT_POSITION_X, st->slots[i].x);
			emit(ctx, EV_ABS, ABS_MT_POSITION_Y, st->slots[i].y);
			emit(ctx, EV_ABS, ABS_MT_TOUCH_MAJOR,
			     st->slots[i].touch_major > 0 ? st->slots[i].touch_major : 16);
			emit(ctx, EV_ABS, ABS_MT_WIDTH_MAJOR,
			     st->slots[i].width_major > 0 ? st->slots[i].width_major : 16);
			emit(ctx, EV_SYN, SYN_MT_REPORT, 0);
		}

		if (active_count > 0) {
			emit(ctx, EV_KEY, BTN_TOUCH, 1);
			emit(ctx, EV_ABS, ABS_X, st->slots[first_idx].x);
			emit(ctx, EV_ABS, ABS_Y, st->slots[first_idx].y);
			st->was_down = true;
		} else if (st->was_down) {
			emit(ctx, EV_KEY, BTN_TOUCH, 0);
			emit(ctx, EV_SYN, SYN_MT_REPORT, 0);
			st->was_down = false;
		} else {
			return;
		}

		emit(ctx, EV_SYN, SYN_REPORT, 0);
	}
}

static void key_bridge_init(struct key_bridge_state *st)
{
	memset(st, 0, sizeof(*st));
}

static void flush_pending_release(struct key_bridge_state *st,
				  emit_fn_t emit, void *ctx)
{
	if (st->pending_release_code != 0) {
		uint16_t code = st->pending_release_code;
		st->pending_release_code = 0;
		st->release_deadline_ms = 0;
		emit(ctx, EV_KEY, code, 0);
		emit(ctx, EV_SYN, SYN_REPORT, 0);
	}
}

static void key_bridge_tick(struct key_bridge_state *st, int64_t now_ms,
			    emit_fn_t emit, void *ctx)
{
	if (st->pending_release_code != 0 && now_ms >= st->release_deadline_ms)
		flush_pending_release(st, emit, ctx);

	if (st->home_phys_down && !st->home_hold_fired && !st->home_in_double &&
	    now_ms >= st->hold_deadline_ms) {
		st->home_hold_fired = true;
		flush_pending_release(st, emit, ctx);
		emit(ctx, EV_KEY, KEY_MENU, 1);
		emit(ctx, EV_SYN, SYN_REPORT, 0);
	}

	if (st->pending_single_tap && !st->home_phys_down &&
	    now_ms >= st->tap_deadline_ms) {
		st->pending_single_tap = false;
		flush_pending_release(st, emit, ctx);
		emit(ctx, EV_KEY, KEY_BACK, 1);
		emit(ctx, EV_SYN, SYN_REPORT, 0);
		st->pending_release_code = KEY_BACK;
		st->release_deadline_ms = now_ms + SYNTH_RELEASE_MS;
	}
}

static int key_bridge_next_timeout_ms(const struct key_bridge_state *st,
				      int64_t now_ms)
{
	int64_t best = -1;

	if (st->pending_release_code != 0)
		best = st->release_deadline_ms;

	if (st->home_phys_down && !st->home_hold_fired && !st->home_in_double) {
		if (best < 0 || st->hold_deadline_ms < best)
			best = st->hold_deadline_ms;
	}

	if (st->pending_single_tap && !st->home_phys_down) {
		if (best < 0 || st->tap_deadline_ms < best)
			best = st->tap_deadline_ms;
	}

	if (best < 0)
		return 500;

	int64_t diff = best - now_ms;
	if (diff < 1)
		return 1;
	if (diff > 500)
		return 500;
	return (int)diff;
}

static void key_bridge_handle(struct key_bridge_state *st,
			      const struct input_event *ev,
			      int64_t now_ms,
			      emit_fn_t emit, void *ctx)
{
	key_bridge_tick(st, now_ms, emit, ctx);

	if (ev->type != EV_KEY)
		return;

	if (ev->code == KEY_HOMEPAGE || ev->code == KEY_HOME) {
		if (ev->value == 1) {
			st->home_phys_down = true;
			st->home_hold_fired = false;
			if (st->pending_single_tap && now_ms < st->tap_deadline_ms) {
				st->pending_single_tap = false;
				st->home_in_double = true;
				flush_pending_release(st, emit, ctx);
				emit(ctx, EV_KEY, KEY_HOME, 1);
				emit(ctx, EV_SYN, SYN_REPORT, 0);
			} else {
				st->home_in_double = false;
				st->hold_deadline_ms = now_ms + HOME_HOLD_MS;
			}
		} else if (ev->value == 0) {
			if (st->home_in_double) {
				st->home_in_double = false;
				emit(ctx, EV_KEY, KEY_HOME, 0);
				emit(ctx, EV_SYN, SYN_REPORT, 0);
			} else if (st->home_hold_fired) {
				st->home_hold_fired = false;
				emit(ctx, EV_KEY, KEY_MENU, 0);
				emit(ctx, EV_SYN, SYN_REPORT, 0);
			} else if (st->home_phys_down) {
				st->pending_single_tap = true;
				st->tap_deadline_ms = now_ms + HOME_DOUBLE_TAP_MS;
			}
			st->home_phys_down = false;
		}
		/* Ignore kernel key-repeat (ev->value == 2) on Home */
		return;
	}

	if (ev->code == KEY_VOLUMEUP || ev->code == KEY_VOLUMEDOWN ||
	    ev->code == KEY_POWER) {
		if (ev->value == 0 || ev->value == 1 || ev->value == 2) {
			emit(ctx, EV_KEY, ev->code, ev->value);
			emit(ctx, EV_SYN, SYN_REPORT, 0);
		}
	}
}

/* -------------------- Self-Test -------------------- */

struct rec_buf {
	struct input_event evs[128];
	int count;
};

static void record_emit(void *ctx, uint16_t type, uint16_t code, int32_t value)
{
	struct rec_buf *rb = ctx;
	if (rb->count < 128) {
		rb->evs[rb->count].type = type;
		rb->evs[rb->count].code = code;
		rb->evs[rb->count].value = value;
		rb->count++;
	}
}

static int run_selftest(void)
{
	struct touch_bridge_state tst;
	struct key_bridge_state kst;
	struct rec_buf rb;
	struct input_event ev;

	touch_bridge_init(&tst);
	key_bridge_init(&kst);

	/* 1. Two-finger pinch frame */
	memset(&rb, 0, sizeof(rb));
	struct input_event touch_seq[] = {
		{ .type = EV_ABS, .code = ABS_MT_SLOT, .value = 0 },
		{ .type = EV_ABS, .code = ABS_MT_TRACKING_ID, .value = 10 },
		{ .type = EV_ABS, .code = ABS_MT_POSITION_X, .value = 100 },
		{ .type = EV_ABS, .code = ABS_MT_POSITION_Y, .value = 200 },
		{ .type = EV_ABS, .code = ABS_MT_SLOT, .value = 1 },
		{ .type = EV_ABS, .code = ABS_MT_TRACKING_ID, .value = 11 },
		{ .type = EV_ABS, .code = ABS_MT_POSITION_X, .value = 220 },
		{ .type = EV_ABS, .code = ABS_MT_POSITION_Y, .value = 300 },
		{ .type = EV_SYN, .code = SYN_REPORT, .value = 0 },
	};
	for (size_t i = 0; i < sizeof(touch_seq) / sizeof(touch_seq[0]); i++)
		touch_bridge_handle(&tst, &touch_seq[i], record_emit, &rb);

	int mt_reports = 0, btn_down = 0;
	for (int i = 0; i < rb.count; i++) {
		if (rb.evs[i].type == EV_SYN && rb.evs[i].code == SYN_MT_REPORT)
			mt_reports++;
		if (rb.evs[i].type == EV_KEY && rb.evs[i].code == BTN_TOUCH && rb.evs[i].value == 1)
			btn_down++;
	}
	if (mt_reports != 2 || btn_down != 1) {
		fprintf(stderr, "FAIL[1]: expected 2 MT reports & 1 BTN_TOUCH=1, got %d/%d\n",
			mt_reports, btn_down);
		return 1;
	}

	/* 2. Release both fingers */
	memset(&rb, 0, sizeof(rb));
	struct input_event touch_up[] = {
		{ .type = EV_ABS, .code = ABS_MT_SLOT, .value = 0 },
		{ .type = EV_ABS, .code = ABS_MT_TRACKING_ID, .value = -1 },
		{ .type = EV_ABS, .code = ABS_MT_SLOT, .value = 1 },
		{ .type = EV_ABS, .code = ABS_MT_TRACKING_ID, .value = -1 },
		{ .type = EV_SYN, .code = SYN_REPORT, .value = 0 },
	};
	for (size_t i = 0; i < sizeof(touch_up) / sizeof(touch_up[0]); i++)
		touch_bridge_handle(&tst, &touch_up[i], record_emit, &rb);

	if (rb.count != 3 || rb.evs[0].code != BTN_TOUCH || rb.evs[0].value != 0) {
		fprintf(stderr, "FAIL[2]: touch up sequence mismatch (count=%d)\n", rb.count);
		return 1;
	}

	/* 3. Single tap Home -> KEY_BACK DOWN after 250ms, UP after 25ms */
	key_bridge_init(&kst);
	memset(&rb, 0, sizeof(rb));
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 };
	key_bridge_handle(&kst, &ev, 1000, record_emit, &rb);
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 };
	key_bridge_handle(&kst, &ev, 1050, record_emit, &rb);
	if (rb.count != 0) {
		fprintf(stderr, "FAIL[3a]: expected no immediate key on single tap release (count=%d)\n", rb.count);
		return 1;
	}
	key_bridge_tick(&kst, 1300, record_emit, &rb);
	if (rb.count != 2 || rb.evs[0].code != KEY_BACK || rb.evs[0].value != 1) {
		fprintf(stderr, "FAIL[3b]: expected KEY_BACK DOWN at +250ms (count=%d)\n", rb.count);
		return 1;
	}
	key_bridge_tick(&kst, 1325, record_emit, &rb);
	if (rb.count != 4 || rb.evs[2].code != KEY_BACK || rb.evs[2].value != 0) {
		fprintf(stderr, "FAIL[3c]: expected KEY_BACK UP at +25ms (count=%d)\n", rb.count);
		return 1;
	}

	/* 4. Double tap Home (within 250ms) -> KEY_HOME DOWN/UP and NO KEY_BACK */
	key_bridge_init(&kst);
	memset(&rb, 0, sizeof(rb));
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 };
	key_bridge_handle(&kst, &ev, 2000, record_emit, &rb);
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 };
	key_bridge_handle(&kst, &ev, 2050, record_emit, &rb);
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 };
	key_bridge_handle(&kst, &ev, 2180, record_emit, &rb);
	if (rb.count != 2 || rb.evs[0].code != KEY_HOME || rb.evs[0].value != 1) {
		fprintf(stderr, "FAIL[4a]: expected KEY_HOME DOWN on 2nd press (count=%d)\n", rb.count);
		return 1;
	}
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 };
	key_bridge_handle(&kst, &ev, 2230, record_emit, &rb);
	key_bridge_tick(&kst, 2600, record_emit, &rb);
	if (rb.count != 4 || rb.evs[2].code != KEY_HOME || rb.evs[2].value != 0) {
		fprintf(stderr, "FAIL[4b]: expected KEY_HOME UP and no BACK (count=%d)\n", rb.count);
		return 1;
	}

	/* 5. Hold Home (>= 450ms) -> KEY_MENU DOWN at 450ms, UP on release, NO BACK */
	key_bridge_init(&kst);
	memset(&rb, 0, sizeof(rb));
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 };
	key_bridge_handle(&kst, &ev, 3000, record_emit, &rb);
	key_bridge_tick(&kst, 3449, record_emit, &rb);
	if (rb.count != 0) {
		fprintf(stderr, "FAIL[5a]: MENU fired before 450ms\n");
		return 1;
	}
	key_bridge_tick(&kst, 3450, record_emit, &rb);
	if (rb.count != 2 || rb.evs[0].code != KEY_MENU || rb.evs[0].value != 1) {
		fprintf(stderr, "FAIL[5b]: expected KEY_MENU DOWN at 450ms (count=%d)\n", rb.count);
		return 1;
	}
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 };
	key_bridge_handle(&kst, &ev, 3700, record_emit, &rb);
	key_bridge_tick(&kst, 4100, record_emit, &rb);
	if (rb.count != 4 || rb.evs[2].code != KEY_MENU || rb.evs[2].value != 0) {
		fprintf(stderr, "FAIL[5c]: expected KEY_MENU UP on release (count=%d)\n", rb.count);
		return 1;
	}

	/* 6. Double-tap-and-hold (>= 600ms on 2nd press) -> KEY_HOME stays DOWN for Recent Apps */
	key_bridge_init(&kst);
	memset(&rb, 0, sizeof(rb));
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 };
	key_bridge_handle(&kst, &ev, 5000, record_emit, &rb);
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 };
	key_bridge_handle(&kst, &ev, 5040, record_emit, &rb);
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 };
	key_bridge_handle(&kst, &ev, 5150, record_emit, &rb);
	key_bridge_tick(&kst, 5750, record_emit, &rb);
	if (rb.count != 2 || rb.evs[0].code != KEY_HOME || rb.evs[0].value != 1) {
		fprintf(stderr, "FAIL[6a]: expected KEY_HOME to stay DOWN across 600ms hold (count=%d)\n", rb.count);
		return 1;
	}
	ev = (struct input_event){ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 };
	key_bridge_handle(&kst, &ev, 5800, record_emit, &rb);
	if (rb.count != 4 || rb.evs[2].code != KEY_HOME || rb.evs[2].value != 0) {
		fprintf(stderr, "FAIL[6b]: expected KEY_HOME UP after hold release (count=%d)\n", rb.count);
		return 1;
	}

	/* 7. Standalone Power / VolumeUp / VolumeDown passthrough */
	key_bridge_init(&kst);
	memset(&rb, 0, sizeof(rb));
	struct input_event pass_seq[] = {
		{ .type = EV_KEY, .code = KEY_POWER, .value = 1 },
		{ .type = EV_KEY, .code = KEY_POWER, .value = 0 },
		{ .type = EV_KEY, .code = KEY_VOLUMEUP, .value = 1 },
		{ .type = EV_KEY, .code = KEY_VOLUMEUP, .value = 0 },
		{ .type = EV_KEY, .code = KEY_VOLUMEDOWN, .value = 1 },
		{ .type = EV_KEY, .code = KEY_VOLUMEDOWN, .value = 0 },
	};
	for (size_t i = 0; i < 6; i++)
		key_bridge_handle(&kst, &pass_seq[i], 6000 + (int64_t)i * 20, record_emit, &rb);
	if (rb.count != 12 ||
	    rb.evs[0].code != KEY_POWER || rb.evs[4].code != KEY_VOLUMEUP ||
	    rb.evs[8].code != KEY_VOLUMEDOWN) {
		fprintf(stderr, "FAIL[7]: Power/Volume passthrough mismatch (count=%d)\n", rb.count);
		return 1;
	}

	/* Verify timeout helper returns bounded positive wait */
	key_bridge_init(&kst);
	if (key_bridge_next_timeout_ms(&kst, 1000) != 500) {
		fprintf(stderr, "FAIL[8]: idle timeout mismatch\n");
		return 1;
	}

	printf("n72-input-bridge selftest: ALL 7 CASES PASSED\n");
	return 0;
}

#ifndef N72_INPUT_HOST_TEST

static volatile sig_atomic_t g_stop = 0;

static void on_signal(int sig)
{
	(void)sig;
	g_stop = 1;
}

static void uinput_emit(void *ctx, uint16_t type, uint16_t code, int32_t value)
{
	int fd = *(int *)ctx;
	struct input_event ev;

	memset(&ev, 0, sizeof(ev));
	ev.type = type;
	ev.code = code;
	ev.value = value;
	if (write(fd, &ev, sizeof(ev)) < 0) {
		/* Ignore transient EINTR */
	}
}

static int find_evdev_by_name(const char *target)
{
	DIR *d = opendir("/dev/input");
	struct dirent *de;

	if (!d)
		return -1;

	while ((de = readdir(d)) != NULL) {
		char path[300];
		char name[128];
		int fd;

		if (strncmp(de->d_name, "event", 5) != 0)
			continue;
		snprintf(path, sizeof(path), "/dev/input/%s", de->d_name);
		fd = open(path, O_RDONLY | O_NONBLOCK);
		if (fd < 0)
			continue;
		memset(name, 0, sizeof(name));
		if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) >= 0) {
			if (strcmp(name, target) == 0) {
				closedir(d);
				return fd;
			}
		}
		close(fd);
	}
	closedir(d);
	return -1;
}

static int setup_uinput_touch(int src_fd)
{
	int ufd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
	struct uinput_user_dev uud;
	struct input_absinfo abs_x = { .minimum = 0, .maximum = 319 };
	struct input_absinfo abs_y = { .minimum = 0, .maximum = 479 };
	struct input_absinfo abs_maj = { .minimum = 0, .maximum = 480 };

	if (ufd < 0)
		return -1;

	if (src_fd >= 0) {
		ioctl(src_fd, EVIOCGABS(ABS_MT_POSITION_X), &abs_x);
		ioctl(src_fd, EVIOCGABS(ABS_MT_POSITION_Y), &abs_y);
		ioctl(src_fd, EVIOCGABS(ABS_MT_TOUCH_MAJOR), &abs_maj);
		if (abs_x.maximum <= abs_x.minimum)
			abs_x.maximum = 319;
		if (abs_y.maximum <= abs_y.minimum)
			abs_y.maximum = 479;
		if (abs_maj.maximum <= abs_maj.minimum)
			abs_maj.maximum = 480;
	}

	ioctl(ufd, UI_SET_EVBIT, EV_SYN);
	ioctl(ufd, UI_SET_EVBIT, EV_KEY);
	ioctl(ufd, UI_SET_KEYBIT, BTN_TOUCH);
	ioctl(ufd, UI_SET_EVBIT, EV_ABS);
	ioctl(ufd, UI_SET_PROPBIT, INPUT_PROP_DIRECT);

	ioctl(ufd, UI_SET_ABSBIT, ABS_X);
	ioctl(ufd, UI_SET_ABSBIT, ABS_Y);
	ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID);
	ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_X);
	ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_Y);
	ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TOUCH_MAJOR);
	ioctl(ufd, UI_SET_ABSBIT, ABS_MT_WIDTH_MAJOR);

	memset(&uud, 0, sizeof(uud));
	snprintf(uud.name, UINPUT_MAX_NAME_SIZE, "n72-touchscreen");
	uud.id.bustype = BUS_VIRTUAL;
	uud.id.vendor = 0x05ac;
	uud.id.product = 0x0072;
	uud.id.version = 1;

	uud.absmin[ABS_X] = abs_x.minimum;
	uud.absmax[ABS_X] = abs_x.maximum;
	uud.absmin[ABS_Y] = abs_y.minimum;
	uud.absmax[ABS_Y] = abs_y.maximum;
	uud.absmin[ABS_MT_TRACKING_ID] = 0;
	uud.absmax[ABS_MT_TRACKING_ID] = 65535;
	uud.absmin[ABS_MT_POSITION_X] = abs_x.minimum;
	uud.absmax[ABS_MT_POSITION_X] = abs_x.maximum;
	uud.absmin[ABS_MT_POSITION_Y] = abs_y.minimum;
	uud.absmax[ABS_MT_POSITION_Y] = abs_y.maximum;
	uud.absmin[ABS_MT_TOUCH_MAJOR] = 0;
	uud.absmax[ABS_MT_TOUCH_MAJOR] = abs_maj.maximum;
	uud.absmin[ABS_MT_WIDTH_MAJOR] = 0;
	uud.absmax[ABS_MT_WIDTH_MAJOR] = abs_maj.maximum;

	if (write(ufd, &uud, sizeof(uud)) < 0 || ioctl(ufd, UI_DEV_CREATE) < 0) {
		close(ufd);
		return -1;
	}
	return ufd;
}

static int setup_uinput_keys(void)
{
	int ufd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
	struct uinput_user_dev uud;

	if (ufd < 0)
		return -1;

	ioctl(ufd, UI_SET_EVBIT, EV_SYN);
	ioctl(ufd, UI_SET_EVBIT, EV_KEY);
	ioctl(ufd, UI_SET_KEYBIT, KEY_HOME);
	ioctl(ufd, UI_SET_KEYBIT, KEY_BACK);
	ioctl(ufd, UI_SET_KEYBIT, KEY_MENU);
	ioctl(ufd, UI_SET_KEYBIT, KEY_POWER);
	ioctl(ufd, UI_SET_KEYBIT, KEY_VOLUMEUP);
	ioctl(ufd, UI_SET_KEYBIT, KEY_VOLUMEDOWN);

	memset(&uud, 0, sizeof(uud));
	snprintf(uud.name, UINPUT_MAX_NAME_SIZE, "n72-navkeys");
	uud.id.bustype = BUS_VIRTUAL;
	uud.id.vendor = 0x05ac;
	uud.id.product = 0x0073;
	uud.id.version = 1;

	if (write(ufd, &uud, sizeof(uud)) < 0 || ioctl(ufd, UI_DEV_CREATE) < 0) {
		close(ufd);
		return -1;
	}
	return ufd;
}

int main(int argc, char **argv)
{
	int touch_fd, keys_fd, utouch_fd, ukeys_fd;
	struct touch_bridge_state tst;
	struct key_bridge_state kst;
	struct pollfd pfds[2];

	if (argc > 1 && strcmp(argv[1], "--selftest") == 0)
		return run_selftest();

	signal(SIGINT, on_signal);
	signal(SIGTERM, on_signal);

	touch_fd = find_evdev_by_name("Apple Zephyr2 multi-touch");
	keys_fd = find_evdev_by_name("gpio-keys");
	if (touch_fd < 0 && keys_fd < 0) {
		fprintf(stderr, "n72-input-bridge: no Zephyr2 or gpio-keys evdev found\n");
		return 1;
	}

	utouch_fd = (touch_fd >= 0) ? setup_uinput_touch(touch_fd) : -1;
	ukeys_fd = (keys_fd >= 0) ? setup_uinput_keys() : -1;

	if (touch_fd >= 0 && utouch_fd >= 0)
		ioctl(touch_fd, EVIOCGRAB, 1);
	if (keys_fd >= 0 && ukeys_fd >= 0)
		ioctl(keys_fd, EVIOCGRAB, 1);

	touch_bridge_init(&tst);
	key_bridge_init(&kst);

	pfds[0].fd = (utouch_fd >= 0) ? touch_fd : -1;
	pfds[0].events = POLLIN;
	pfds[1].fd = (ukeys_fd >= 0) ? keys_fd : -1;
	pfds[1].events = POLLIN;

	fprintf(stderr, "n72-input-bridge: active (touch=%d keys=%d)\n",
		pfds[0].fd >= 0, pfds[1].fd >= 0);

	while (!g_stop) {
		int64_t now_ms = now_monotonic_ms();
		int timeout_ms = key_bridge_next_timeout_ms(&kst, now_ms);
		int rc = poll(pfds, 2, timeout_ms);
		if (rc < 0) {
			if (errno == EINTR)
				continue;
			break;
		}
		now_ms = now_monotonic_ms();
		if (pfds[0].fd >= 0 && (pfds[0].revents & POLLIN)) {
			struct input_event ev;
			while (read(pfds[0].fd, &ev, sizeof(ev)) == (ssize_t)sizeof(ev))
				touch_bridge_handle(&tst, &ev, uinput_emit, &utouch_fd);
		}
		if (pfds[1].fd >= 0 && (pfds[1].revents & POLLIN)) {
			struct input_event ev;
			while (read(pfds[1].fd, &ev, sizeof(ev)) == (ssize_t)sizeof(ev))
				key_bridge_handle(&kst, &ev, now_ms, uinput_emit, &ukeys_fd);
		}
		key_bridge_tick(&kst, now_ms, uinput_emit, &ukeys_fd);
	}

	flush_pending_release(&kst, uinput_emit, &ukeys_fd);

	if (touch_fd >= 0) {
		ioctl(touch_fd, EVIOCGRAB, 0);
		close(touch_fd);
	}
	if (keys_fd >= 0) {
		ioctl(keys_fd, EVIOCGRAB, 0);
		close(keys_fd);
	}
	if (utouch_fd >= 0) {
		ioctl(utouch_fd, UI_DEV_DESTROY);
		close(utouch_fd);
	}
	if (ukeys_fd >= 0) {
		ioctl(ukeys_fd, UI_DEV_DESTROY);
		close(ukeys_fd);
	}
	return 0;
}
#else
int main(void)
{
	return run_selftest();
}
#endif
