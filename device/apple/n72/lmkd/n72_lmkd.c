/* SPDX-License-Identifier: MIT */
/*
 * n72_lmkd.c - Lightweight userspace low-memory killer daemon for iPod touch 2G (128 MB RAM).
 * Replaces Android's missing kernel lowmemorykiller driver on mainline Linux 7.3.6.
 * Receives (pid, adj) datagrams over /dev/socket/n72_lmkd from Process.setOomAdj(),
 * updates /proc/<pid>/oom_adj as root, and reaps highest-adj background processes when
 * MemAvailable drops below tuned thresholds.
 */
#define LOG_TAG "n72-lmkd"

#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/un.h>
#include <unistd.h>

#include <cutils/log.h>
#include <cutils/sockets.h>

#define MAX_SLOTS 128
#define SOCK_NAME "n72_lmkd"
#define SOCK_PATH "/dev/socket/n72_lmkd"

/* 128 MB RAM thresholds (in kB) */
#define AVAIL_KILL_ADJ11 40960L
#define AVAIL_KILL_ADJ7  32768L
#define AVAIL_KILL_ADJ5  20480L
#define AVAIL_KILL_ADJ4  12288L
#define AVAIL_ALLOW_HOME 10240L

struct n72_lmk_msg {
    int32_t pid;
    int32_t adj;
};

struct proc_slot {
    pid_t pid;
    int adj;
    int in_use;
};

static struct proc_slot g_slots[MAX_SLOTS];

static int setup_socket(void)
{
    int fd = android_get_control_socket(SOCK_NAME);
    if (fd < 0) {
        struct sockaddr_un addr;
        fd = socket(AF_UNIX, SOCK_DGRAM, 0);
        if (fd < 0) {
            LOGE("socket() failed: %s", strerror(errno));
            return -1;
        }
        memset(&addr, 0, sizeof(addr));
        addr.sun_family = AF_UNIX;
        strncpy(addr.sun_path, SOCK_PATH, sizeof(addr.sun_path) - 1);
        unlink(SOCK_PATH);
        if (bind(fd, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
            LOGE("bind(%s) failed: %s", SOCK_PATH, strerror(errno));
            close(fd);
            return -1;
        }
        chown(SOCK_PATH, 0, 1000);
        chmod(SOCK_PATH, 0660);
    }

    int flags = fcntl(fd, F_GETFL, 0);
    if (flags >= 0) {
        fcntl(fd, F_SETFL, flags | O_NONBLOCK);
    }
    return fd;
}

static int write_oom_adj(pid_t pid, int adj)
{
    char path[64];
    char val[16];
    int fd, len, ret = 0;

    snprintf(path, sizeof(path), "/proc/%d/oom_adj", (int)pid);
    fd = open(path, O_WRONLY);
    if (fd < 0) {
        return (errno == ENOENT) ? -ENOENT : -errno;
    }
    len = snprintf(val, sizeof(val), "%d", adj);
    if (len > 0) {
        if (write(fd, val, (size_t)len) < 0) {
            ret = -errno;
        }
    }
    close(fd);
    return ret;
}

static int is_pid_alive(pid_t pid)
{
    char path[64];
    struct stat st;
    snprintf(path, sizeof(path), "/proc/%d", (int)pid);
    return stat(path, &st) == 0;
}

static int is_protected_pid(pid_t pid)
{
    char path[64];
    char buf[128];
    int fd;
    ssize_t n;

    if (pid <= 1) {
        return 1;
    }
    snprintf(path, sizeof(path), "/proc/%d/cmdline", (int)pid);
    fd = open(path, O_RDONLY);
    if (fd < 0) {
        return 1;
    }
    n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) {
        return 0;
    }
    buf[n] = '\0';
    if (strstr(buf, "system_server") ||
        strstr(buf, "zygote") ||
        strstr(buf, "servicemanager") ||
        strstr(buf, "n72-lmkd")) {
        return 1;
    }
    return 0;
}

static long read_mem_available_kb(void)
{
    char buf[1024];
    int fd = open("/proc/meminfo", O_RDONLY);
    ssize_t n;
    long mem_avail = -1, mem_free = 0, cached = 0;
    char *p;

    if (fd < 0) {
        return -1;
    }
    n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) {
        return -1;
    }
    buf[n] = '\0';

    p = strstr(buf, "MemAvailable:");
    if (p) {
        if (sscanf(p, "MemAvailable: %ld", &mem_avail) == 1 && mem_avail >= 0) {
            return mem_avail;
        }
    }
    p = strstr(buf, "MemFree:");
    if (p) {
        sscanf(p, "MemFree: %ld", &mem_free);
    }
    p = strstr(buf, "Cached:");
    if (p) {
        sscanf(p, "Cached: %ld", &cached);
    }
    return mem_free + cached;
}

static long read_vm_rss_kb(pid_t pid)
{
    char path[64];
    char buf[1024];
    int fd;
    ssize_t n;
    char *p;
    long rss = 0;

    snprintf(path, sizeof(path), "/proc/%d/status", (int)pid);
    fd = open(path, O_RDONLY);
    if (fd < 0) {
        return -1;
    }
    n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) {
        return -1;
    }
    buf[n] = '\0';
    p = strstr(buf, "VmRSS:");
    if (!p) {
        return 0;
    }
    sscanf(p, "VmRSS: %ld", &rss);
    return rss;
}

static void record_pid_adj(pid_t pid, int adj)
{
    int i, free_idx = -1;

    if (pid <= 1) {
        return;
    }
    if (write_oom_adj(pid, adj) == -ENOENT) {
        for (i = 0; i < MAX_SLOTS; i++) {
            if (g_slots[i].in_use && g_slots[i].pid == pid) {
                g_slots[i].in_use = 0;
            }
        }
        return;
    }

    for (i = 0; i < MAX_SLOTS; i++) {
        if (g_slots[i].in_use && g_slots[i].pid == pid) {
            g_slots[i].adj = adj;
            return;
        }
        if (!g_slots[i].in_use && free_idx < 0) {
            free_idx = i;
        }
    }

    if (free_idx < 0) {
        for (i = 0; i < MAX_SLOTS; i++) {
            if (g_slots[i].in_use && !is_pid_alive(g_slots[i].pid)) {
                g_slots[i].in_use = 0;
                if (free_idx < 0) {
                    free_idx = i;
                }
            }
        }
    }
    if (free_idx >= 0) {
        g_slots[free_idx].pid = pid;
        g_slots[free_idx].adj = adj;
        g_slots[free_idx].in_use = 1;
    }
}

static int min_adj_for_avail(long avail_kb)
{
    if (avail_kb < AVAIL_KILL_ADJ4) {
        return 4;
    }
    if (avail_kb < AVAIL_KILL_ADJ5) {
        return 5;
    }
    if (avail_kb < AVAIL_KILL_ADJ7) {
        return 7;
    }
    if (avail_kb < AVAIL_KILL_ADJ11) {
        return 11;
    }
    return 999;
}

static void check_and_reap(void)
{
    int pass;
    for (pass = 0; pass < 4; pass++) {
        long avail = read_mem_available_kb();
        int min_adj, i;
        int best_idx = -1, best_adj = -1;
        long best_rss = -1;

        if (avail < 0) {
            return;
        }
        min_adj = min_adj_for_avail(avail);
        if (min_adj > 15) {
            return;
        }

        for (i = 0; i < MAX_SLOTS; i++) {
            int adj;
            long rss;
            if (!g_slots[i].in_use) {
                continue;
            }
            adj = g_slots[i].adj;
            if (adj < min_adj || adj < 4) {
                continue;
            }
            if (adj == 6 && avail >= AVAIL_ALLOW_HOME) {
                continue;
            }
            rss = read_vm_rss_kb(g_slots[i].pid);
            if (rss < 0) {
                g_slots[i].in_use = 0;
                continue;
            }
            if (is_protected_pid(g_slots[i].pid)) {
                continue;
            }
            if (adj > best_adj || (adj == best_adj && rss > best_rss)) {
                best_idx = i;
                best_adj = adj;
                best_rss = rss;
            }
        }

        if (best_idx < 0) {
            return;
        }

        {
            pid_t victim = g_slots[best_idx].pid;
            if (kill(victim, SIGKILL) == 0) {
                LOGI("n72-lmkd: killed pid=%d adj=%d rss=%ldkB avail=%ldkB",
                     (int)victim, best_adj, best_rss, avail);
            }
            g_slots[best_idx].in_use = 0;
        }
        usleep(100000);
    }
}

int main(void)
{
    int sock_fd;
    struct pollfd pfd;

    sock_fd = setup_socket();
    if (sock_fd < 0) {
        return 1;
    }
    LOGI("n72-lmkd: started (thresholds: 40M/11, 32M/7, 20M/5, 12M/4, home<10M)");

    pfd.fd = sock_fd;
    pfd.events = POLLIN;

    for (;;) {
        int pr = poll(&pfd, 1, 1000);
        if (pr > 0 && (pfd.revents & POLLIN)) {
            struct n72_lmk_msg msg;
            for (;;) {
                ssize_t n = recv(sock_fd, &msg, sizeof(msg), 0);
                if (n < 0) {
                    if (errno == EAGAIN || errno == EWOULDBLOCK) {
                        break;
                    }
                    if (errno == EINTR) {
                        continue;
                    }
                    break;
                }
                if (n == (ssize_t)sizeof(msg)) {
                    record_pid_adj((pid_t)msg.pid, (int)msg.adj);
                }
            }
        }
        check_and_reap();
    }
}
