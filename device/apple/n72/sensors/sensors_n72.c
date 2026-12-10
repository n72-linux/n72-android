/*
 * sensors_n72.cpp - Accelerometer Sensors HAL for Apple iPod touch 2G (ST LIS3LV02DL)
 */

#define LOG_TAG "sensors.n72"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include <cutils/log.h>
#include <hardware/hardware.h>
#include <hardware/sensors.h>

#define ACCEL_HANDLE 1
#ifndef GRAVITY_EARTH
#define GRAVITY_EARTH 9.80665f
#endif
#define SYSFS_POSITION "/sys/devices/faux/lis3lv02d/position"
#define SYSFS_RATE "/sys/devices/faux/lis3lv02d/rate"
#define MIN_DELAY_MS 20
#define MAX_DELAY_MS 500
#define DEFAULT_DELAY_MS 100

static const struct sensor_t sSensorList[] = {
    {
        "ST LIS3LV02DL Accelerometer",
        "STMicroelectronics",
        1,
        ACCEL_HANDLE,
        SENSOR_TYPE_ACCELEROMETER,
        2.0f * GRAVITY_EARTH,
        0.018f * GRAVITY_EARTH,
        0.3f,
        20000,
        { 0 }
    }
};

struct n72_sensors_device_t {
    struct sensors_poll_device_t device;
    pthread_mutex_t lock;
    int enabled;
    int delay_ms;
    int evdev_fd;
    int pipe_fds[2];
};

static int64_t now_ns(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0)
        return 0;
    return (int64_t)ts.tv_sec * 1000000000LL + (int64_t)ts.tv_nsec;
}

static void wake_poll(struct n72_sensors_device_t *ctx)
{
    char b = 1;
    if (ctx->pipe_fds[1] >= 0) {
        if (write(ctx->pipe_fds[1], &b, 1) < 0) {
            /* Best-effort wakeup */
        }
    }
}

static int find_accel_evdev(void)
{
    DIR *d = opendir("/dev/input");
    struct dirent *de;

    if (!d)
        return -1;
    while ((de = readdir(d)) != NULL) {
        char path[256];
        char name[128];
        int fd;

        if (strncmp(de->d_name, "event", 5) != 0)
            continue;
        snprintf(path, sizeof(path), "/dev/input/%s", de->d_name);
        fd = open(path, O_RDONLY | O_NONBLOCK);
        if (fd < 0)
            continue;
        memset(name, 0, sizeof(name));
        if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) >= 0 &&
            strstr(name, "LIS3LV02DL") != NULL) {
            closedir(d);
            return fd;
        }
        close(fd);
    }
    closedir(d);
    return -1;
}

static void write_rate_sysfs(const char *val)
{
    int fd = open(SYSFS_RATE, O_WRONLY);
    if (fd >= 0) {
        if (write(fd, val, strlen(val)) < 0) {
            /* Best-effort sysfs rate hint */
        }
        close(fd);
    }
}

static int read_position_mg(int *rx, int *ry, int *rz)
{
    int fd = open(SYSFS_POSITION, O_RDONLY);
    char buf[64];
    ssize_t n;

    if (fd < 0)
        return -errno;
    n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0)
        return -EIO;
    buf[n] = '\0';
    if (sscanf(buf, "(%d,%d,%d)", rx, ry, rz) != 3)
        return -EINVAL;
    return 0;
}

static int sensor_activate(struct sensors_poll_device_t *dev, int handle, int enabled)
{
    struct n72_sensors_device_t *ctx = (struct n72_sensors_device_t *)dev;
    if (handle != ACCEL_HANDLE)
        return -EINVAL;

    pthread_mutex_lock(&ctx->lock);
    ctx->enabled = enabled ? 1 : 0;
    if (ctx->enabled && ctx->evdev_fd < 0)
        ctx->evdev_fd = find_accel_evdev();
    write_rate_sysfs(ctx->enabled ? "100" : "40");
    pthread_mutex_unlock(&ctx->lock);

    wake_poll(ctx);
    return 0;
}

static int sensor_set_delay(struct sensors_poll_device_t *dev, int handle, int64_t ns)
{
    struct n72_sensors_device_t *ctx = (struct n72_sensors_device_t *)dev;
    if (handle != ACCEL_HANDLE)
        return -EINVAL;

    int ms = (int)(ns / 1000000LL);
    if (ms < MIN_DELAY_MS)
        ms = MIN_DELAY_MS;
    if (ms > MAX_DELAY_MS)
        ms = MAX_DELAY_MS;

    pthread_mutex_lock(&ctx->lock);
    ctx->delay_ms = ms;
    pthread_mutex_unlock(&ctx->lock);

    wake_poll(ctx);
    return 0;
}

static int sensor_poll(struct sensors_poll_device_t *dev, sensors_event_t *data, int count)
{
    struct n72_sensors_device_t *ctx = (struct n72_sensors_device_t *)dev;
    if (!data || count <= 0)
        return -EINVAL;

    for (;;) {
        pthread_mutex_lock(&ctx->lock);
        int enabled = ctx->enabled;
        int delay_ms = ctx->delay_ms;
        int evfd = ctx->evdev_fd;
        pthread_mutex_unlock(&ctx->lock);

        struct pollfd pfds[2];
        int nfds = 1;
        pfds[0].fd = ctx->pipe_fds[0];
        pfds[0].events = POLLIN;
        pfds[0].revents = 0;

        if (enabled && evfd >= 0) {
            pfds[1].fd = evfd;
            pfds[1].events = POLLIN;
            pfds[1].revents = 0;
            nfds = 2;
        }

        int rc = poll(pfds, nfds, enabled ? delay_ms : -1);
        if (rc < 0) {
            if (errno == EINTR)
                continue;
            return -errno;
        }

        if (pfds[0].revents & POLLIN) {
            char drain[32];
            while (read(ctx->pipe_fds[0], drain, sizeof(drain)) > 0) {
            }
        }

        if (nfds == 2 && (pfds[1].revents & POLLIN)) {
            struct input_event iev;
            while (read(evfd, &iev, sizeof(iev)) == (ssize_t)sizeof(iev)) {
            }
        }

        pthread_mutex_lock(&ctx->lock);
        enabled = ctx->enabled;
        pthread_mutex_unlock(&ctx->lock);

        if (!enabled)
            continue;

        int rx = 0, ry = 0, rz = -1000;
        if (read_position_mg(&rx, &ry, &rz) != 0)
            continue;

        const float scale = GRAVITY_EARTH / 1000.0f;
        memset(&data[0], 0, sizeof(sensors_event_t));
        data[0].version = sizeof(sensors_event_t);
        data[0].sensor = ACCEL_HANDLE;
        data[0].type = SENSOR_TYPE_ACCELEROMETER;
        data[0].timestamp = now_ns();
        data[0].acceleration.x = -(float)rx * scale;
        data[0].acceleration.y = -(float)ry * scale;
        data[0].acceleration.z = -(float)rz * scale;
        data[0].acceleration.status = SENSOR_STATUS_ACCURACY_HIGH;
        return 1;
    }
}

static int sensor_close(struct hw_device_t *dev)
{
    struct n72_sensors_device_t *ctx = (struct n72_sensors_device_t *)dev;
    if (ctx) {
        if (ctx->evdev_fd >= 0)
            close(ctx->evdev_fd);
        if (ctx->pipe_fds[0] >= 0)
            close(ctx->pipe_fds[0]);
        if (ctx->pipe_fds[1] >= 0)
            close(ctx->pipe_fds[1]);
        pthread_mutex_destroy(&ctx->lock);
        free(ctx);
    }
    return 0;
}

static int open_sensors(const struct hw_module_t *module,
                        const char *name,
                        struct hw_device_t **device)
{
    (void)name;
    struct n72_sensors_device_t *ctx =
        (struct n72_sensors_device_t *)calloc(1, sizeof(struct n72_sensors_device_t));
    if (!ctx)
        return -ENOMEM;

    pthread_mutex_init(&ctx->lock, NULL);
    ctx->delay_ms = DEFAULT_DELAY_MS;
    ctx->evdev_fd = find_accel_evdev();
    if (pipe(ctx->pipe_fds) == 0) {
        fcntl(ctx->pipe_fds[0], F_SETFL, O_NONBLOCK);
        fcntl(ctx->pipe_fds[1], F_SETFL, O_NONBLOCK);
    } else {
        ctx->pipe_fds[0] = -1;
        ctx->pipe_fds[1] = -1;
    }

    ctx->device.common.tag = HARDWARE_DEVICE_TAG;
    ctx->device.common.version = 0;
    ctx->device.common.module = (struct hw_module_t *)module;
    ctx->device.common.close = sensor_close;
    ctx->device.activate = sensor_activate;
    ctx->device.setDelay = sensor_set_delay;
    ctx->device.poll = sensor_poll;

    *device = &ctx->device.common;
    LOGI("Opened ST LIS3LV02DL Accelerometer HAL (evdev_fd=%d)", ctx->evdev_fd);
    return 0;
}

static int get_sensors_list(struct sensors_module_t *module,
                            struct sensor_t const **list)
{
    (void)module;
    *list = sSensorList;
    return (int)(sizeof(sSensorList) / sizeof(sSensorList[0]));
}

static struct hw_module_methods_t sensors_module_methods = {
    .open = open_sensors,
};

struct sensors_module_t HAL_MODULE_INFO_SYM = {
    .common = {
        .tag = HARDWARE_MODULE_TAG,
        .version_major = 1,
        .version_minor = 0,
        .id = SENSORS_HARDWARE_MODULE_ID,
        .name = "Apple iPod touch 2G (N72) Sensors HAL",
        .author = "n72-linux",
        .methods = &sensors_module_methods,
        .dso = 0,
        .reserved = { 0 },
    },
    .get_sensors_list = get_sensors_list,
};
