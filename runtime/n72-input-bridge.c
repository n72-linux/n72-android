/*
 * n72-input-bridge.c - Input bridge for Android 2.3 (Gingerbread) on iPod touch 2G
 *
 * 1. Converts "Apple Zephyr2 multi-touch" (MT Protocol B) into a virtual
 *    uinput device "n72-touchscreen" speaking MT Protocol A (SYN_MT_REPORT),
 *    which Android 2.3's InputReader expects for multi-touch & pinch-to-zoom.
 * 2. Converts "gpio-keys" (Home, Power, Vol+, Vol-) into "n72-navkeys":
 *      - Tap Home               -> KEY_HOME
 *      - Home + Vol Down        -> KEY_BACK
 *      - Home + Vol Up          -> KEY_MENU
 *      - Power / Vol+ / Vol-    -> passthrough
 *
 * Build target binary: make
 * Build & run host selftest: make test
 */

#define _GNU_SOURCE
#include <errno.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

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
#include <unistd.h>
#endif

#define MAX_MT_SLOTS 16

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
	bool home_used_as_mod;
	bool volup_suppressed;
	bool voldown_suppressed;
};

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

static void key_bridge_handle(struct key_bridge_state *st,
			      const struct input_event *ev,
			      emit_fn_t emit, void *ctx)
{
	if (ev->type != EV_KEY)
		return;

	if (ev->code == KEY_HOMEPAGE || ev->code == KEY_HOME) {
		if (ev->value == 1) {
			st->home_phys_down = true;
			st->home_used_as_mod = false;
		} else if (ev->value == 0) {
			if (st->home_phys_down && !st->home_used_as_mod) {
				emit(ctx, EV_KEY, KEY_HOME, 1);
				emit(ctx, EV_SYN, SYN_REPORT, 0);
				emit(ctx, EV_KEY, KEY_HOME, 0);
				emit(ctx, EV_SYN, SYN_REPORT, 0);
			}
			st->home_phys_down = false;
			st->home_used_as_mod = false;
		}
		return;
	}

	if (ev->code == KEY_VOLUMEDOWN) {
		if (ev->value == 1 && st->home_phys_down) {
			st->home_used_as_mod = true;
			st->voldown_suppressed = true;
			emit(ctx, EV_KEY, KEY_BACK, 1);
			emit(ctx, EV_SYN, SYN_REPORT, 0);
		} else if (ev->value == 0 && st->voldown_suppressed) {
			st->voldown_suppressed = false;
			emit(ctx, EV_KEY, KEY_BACK, 0);
			emit(ctx, EV_SYN, SYN_REPORT, 0);
		} else if (ev->value == 0 || ev->value == 1 || ev->value == 2) {
			emit(ctx, EV_KEY, KEY_VOLUMEDOWN, ev->value);
			emit(ctx, EV_SYN, SYN_REPORT, 0);
		}
		return;
	}

	if (ev->code == KEY_VOLUMEUP) {
		if (ev->value == 1 && st->home_phys_down) {
			st->home_used_as_mod = true;
			st->volup_suppressed = true;
			emit(ctx, EV_KEY, KEY_MENU, 1);
			emit(ctx, EV_SYN, SYN_REPORT, 0);
		} else if (ev->value == 0 && st->volup_suppressed) {
			st->volup_suppressed = false;
			emit(ctx, EV_KEY, KEY_MENU, 0);
			emit(ctx, EV_SYN, SYN_REPORT, 0);
		} else if (ev->value == 0 || ev->value == 1 || ev->value == 2) {
			emit(ctx, EV_KEY, KEY_VOLUMEUP, ev->value);
			emit(ctx, EV_SYN, SYN_REPORT, 0);
		}
		return;
	}

	if (ev->code == KEY_POWER) {
		emit(ctx, EV_KEY, KEY_POWER, ev->value);
		emit(ctx, EV_SYN, SYN_REPORT, 0);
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
		fprintf(stderr, "FAIL: expected 2 MT reports & 1 BTN_TOUCH=1, got %d/%d\n",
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
		fprintf(stderr, "FAIL: touch up sequence mismatch (count=%d)\n", rb.count);
		return 1;
	}

	/* 3. Home short tap -> KEY_HOME */
	memset(&rb, 0, sizeof(rb));
	struct input_event tap[] = {
		{ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 },
		{ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 },
	};
	for (size_t i = 0; i < 2; i++)
		key_bridge_handle(&kst, &tap[i], record_emit, &rb);
	if (rb.count != 4 || rb.evs[0].code != KEY_HOME || rb.evs[0].value != 1 ||
	    rb.evs[2].code != KEY_HOME || rb.evs[2].value != 0) {
		fprintf(stderr, "FAIL: Home tap mismatch\n");
		return 1;
	}

	/* 4. Home + VolDown -> KEY_BACK (and Home release suppressed) */
	memset(&rb, 0, sizeof(rb));
	struct input_event back_chord[] = {
		{ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 },
		{ .type = EV_KEY, .code = KEY_VOLUMEDOWN, .value = 1 },
		{ .type = EV_KEY, .code = KEY_VOLUMEDOWN, .value = 0 },
		{ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 },
	};
	for (size_t i = 0; i < 4; i++)
		key_bridge_handle(&kst, &back_chord[i], record_emit, &rb);
	if (rb.count != 4 || rb.evs[0].code != KEY_BACK || rb.evs[0].value != 1 ||
	    rb.evs[2].code != KEY_BACK || rb.evs[2].value != 0) {
		fprintf(stderr, "FAIL: Home+VolDown chord mismatch\n");
		return 1;
	}

	/* 5. Home + VolUp -> KEY_MENU */
	memset(&rb, 0, sizeof(rb));
	struct input_event menu_chord[] = {
		{ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 1 },
		{ .type = EV_KEY, .code = KEY_VOLUMEUP, .value = 1 },
		{ .type = EV_KEY, .code = KEY_VOLUMEUP, .value = 0 },
		{ .type = EV_KEY, .code = KEY_HOMEPAGE, .value = 0 },
	};
	for (size_t i = 0; i < 4; i++)
		key_bridge_handle(&kst, &menu_chord[i], record_emit, &rb);
	if (rb.count != 4 || rb.evs[0].code != KEY_MENU || rb.evs[0].value != 1 ||
	    rb.evs[2].code != KEY_MENU || rb.evs[2].value != 0) {
		fprintf(stderr, "FAIL: Home+VolUp chord mismatch\n");
		return 1;
	}

	/* 6. Standalone VolDown -> KEY_VOLUMEDOWN */
	memset(&rb, 0, sizeof(rb));
	struct input_event voldn[] = {
		{ .type = EV_KEY, .code = KEY_VOLUMEDOWN, .value = 1 },
		{ .type = EV_KEY, .code = KEY_VOLUMEDOWN, .value = 0 },
	};
	for (size_t i = 0; i < 2; i++)
		key_bridge_handle(&kst, &voldn[i], record_emit, &rb);
	if (rb.count != 4 || rb.evs[0].code != KEY_VOLUMEDOWN || rb.evs[2].code != KEY_VOLUMEDOWN) {
		fprintf(stderr, "FAIL: Standalone VolDown mismatch\n");
		return 1;
	}

	printf("n72-input-bridge selftest: ALL 6 CASES PASSED\n");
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
		int rc = poll(pfds, 2, 500);
		if (rc < 0) {
			if (errno == EINTR)
				continue;
			break;
		}
		if (pfds[0].fd >= 0 && (pfds[0].revents & POLLIN)) {
			struct input_event ev;
			while (read(pfds[0].fd, &ev, sizeof(ev)) == (ssize_t)sizeof(ev))
				touch_bridge_handle(&tst, &ev, uinput_emit, &utouch_fd);
		}
		if (pfds[1].fd >= 0 && (pfds[1].revents & POLLIN)) {
			struct input_event ev;
			while (read(pfds[1].fd, &ev, sizeof(ev)) == (ssize_t)sizeof(ev))
				key_bridge_handle(&kst, &ev, uinput_emit, &ukeys_fd);
		}
	}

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
