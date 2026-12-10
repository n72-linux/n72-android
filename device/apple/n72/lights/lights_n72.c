/*
 * lights_n72.c - Backlight HAL for Apple iPod touch 2G (n72-backlight)
 */

#define LOG_TAG "lights.n72"

#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include <cutils/log.h>
#include <hardware/hardware.h>
#include <hardware/lights.h>

#define BACKLIGHT_PATH "/sys/class/backlight/n72-backlight/brightness"
#define BL_POWER_PATH "/sys/class/backlight/n72-backlight/bl_power"
#define MAX_BRIGHTNESS_PATH "/sys/class/backlight/n72-backlight/max_brightness"
#define DEFAULT_MAX_BRIGHTNESS 245

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_max_brightness = DEFAULT_MAX_BRIGHTNESS;
static int g_last_brightness = -1;

static int read_int(const char *path, int fallback)
{
    int fd = open(path, O_RDONLY);
    char buf[32];
    ssize_t n;

    if (fd < 0)
        return fallback;
    n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0)
        return fallback;
    buf[n] = '\0';
    int val = atoi(buf);
    return val > 0 ? val : fallback;
}

static int write_int(const char *path, int value)
{
    int fd = open(path, O_WRONLY);
    char buf[32];
    int len;

    if (fd < 0) {
        int err = errno;
        LOGE("write_int failed to open %s (%s)", path, strerror(err));
        return -err;
    }
    len = snprintf(buf, sizeof(buf), "%d\n", value);
    ssize_t written = write(fd, buf, len);
    int err = (written < 0) ? -errno : 0;
    close(fd);
    return err;
}

static void write_int_optional(const char *path, int value)
{
    int fd = open(path, O_WRONLY);
    char buf[16];
    int len;

    if (fd < 0)
        return;
    len = snprintf(buf, sizeof(buf), "%d\n", value);
    if (write(fd, buf, len) < 0) {
        /* Best-effort sysfs hint */
    }
    close(fd);
}

static int rgb_to_brightness(struct light_state_t const *state)
{
    unsigned int c = state->color;
    return (int)(((77U * ((c >> 16) & 0xffU)) +
                  (150U * ((c >> 8) & 0xffU)) +
                  (29U * (c & 0xffU))) >> 8);
}

static int set_light_backlight(struct light_device_t *dev,
                               struct light_state_t const *state)
{
    (void)dev;
    if (!state)
        return -EINVAL;

    int luma = rgb_to_brightness(state);
    int scaled = (luma * g_max_brightness + 127) / 255;
    if (luma > 0 && scaled == 0)
        scaled = 1;
    if (scaled > g_max_brightness)
        scaled = g_max_brightness;

    pthread_mutex_lock(&g_lock);
    if (scaled == g_last_brightness) {
        pthread_mutex_unlock(&g_lock);
        return 0;
    }
    int was_off = (g_last_brightness <= 0);
    int rc = write_int(BACKLIGHT_PATH, scaled);
    if (rc == 0) {
        if (scaled > 0 && was_off)
            write_int_optional(BL_POWER_PATH, 0);
        g_last_brightness = scaled;
    }
    pthread_mutex_unlock(&g_lock);
    return rc;
}

static int close_lights(struct hw_device_t *dev)
{
    free(dev);
    return 0;
}

static int open_lights(const struct hw_module_t *module,
                       const char *name,
                       struct hw_device_t **device)
{
    if (strcmp(LIGHT_ID_BACKLIGHT, name) != 0)
        return -EINVAL;

    struct light_device_t *dev =
        (struct light_device_t *)calloc(1, sizeof(struct light_device_t));
    if (!dev)
        return -ENOMEM;

    g_max_brightness = read_int(MAX_BRIGHTNESS_PATH, DEFAULT_MAX_BRIGHTNESS);

    dev->common.tag = HARDWARE_DEVICE_TAG;
    dev->common.version = 0;
    dev->common.module = (struct hw_module_t *)module;
    dev->common.close = close_lights;
    dev->set_light = set_light_backlight;

    *device = (struct hw_device_t *)dev;
    return 0;
}

static struct hw_module_methods_t lights_module_methods = {
    .open = open_lights,
};

struct hw_module_t HAL_MODULE_INFO_SYM = {
    .tag = HARDWARE_MODULE_TAG,
    .version_major = 1,
    .version_minor = 0,
    .id = LIGHTS_HARDWARE_MODULE_ID,
    .name = "Apple iPod touch 2G (N72) Lights HAL",
    .author = "n72-linux",
    .methods = &lights_module_methods,
};
