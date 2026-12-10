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
#define PANEL_POWER_PATH "/sys/devices/platform/soc/38900000.lcd/panel_power"
#define DEFAULT_MAX_BRIGHTNESS 245

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_max_brightness = DEFAULT_MAX_BRIGHTNESS;
static int g_last_brightness = -1;
static int g_panel_off = 0;

static int read_int_exact(const char *path, int fallback)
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
    return atoi(buf);
}

static int read_int(const char *path, int fallback)
{
    int val = read_int_exact(path, fallback);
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

static int write_int_optional_rc(const char *path, int value)
{
    int fd = open(path, O_WRONLY);
    char buf[16];
    int len;
    int err = 0;

    if (fd < 0) {
        err = -errno;
        if (errno != ENOENT)
            LOGW("optional write failed to open %s=%d (%s)", path, value, strerror(errno));
        return err;
    }
    len = snprintf(buf, sizeof(buf), "%d\n", value);
    if (write(fd, buf, len) < 0) {
        err = -errno;
        LOGW("optional write failed on %s=%d (%s)", path, value, strerror(errno));
    }
    close(fd);
    return err;
}

static void write_int_optional(const char *path, int value)
{
    (void)write_int_optional_rc(path, value);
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

    int rc;
    if (scaled == 0) {
        rc = write_int(BACKLIGHT_PATH, 0);
        int panel_rc = write_int_optional_rc(PANEL_POWER_PATH, 0);
        if (panel_rc != 0)
            write_int_optional(BL_POWER_PATH, 4);
        if (rc == 0) {
            g_last_brightness = 0;
            g_panel_off = 1;
            LOGI("screen off (panel_power=%s)", panel_rc == 0 ? "0" : "fallback-bl_power");
        }
    } else if (g_panel_off || g_last_brightness == 0) {
        rc = write_int(BACKLIGHT_PATH, scaled);
        int panel_rc = write_int_optional_rc(PANEL_POWER_PATH, 1);
        write_int_optional(BL_POWER_PATH, 0);
        if (panel_rc != 0)
            rc = write_int(BACKLIGHT_PATH, scaled);
        if (rc == 0) {
            g_last_brightness = scaled;
            g_panel_off = 0;
            LOGI("screen on (brightness=%d panel_power=%s)",
                 scaled, panel_rc == 0 ? "1" : "fallback-bl_power");
        }
    } else {
        rc = write_int(BACKLIGHT_PATH, scaled);
        if (rc == 0)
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
    pthread_mutex_lock(&g_lock);
    g_panel_off = (read_int_exact(PANEL_POWER_PATH, 1) == 0);
    pthread_mutex_unlock(&g_lock);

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
