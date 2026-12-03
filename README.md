# Android 2.3.7 (Gingerbread) + Minimal HTC Sense 3.5 for iPod touch 2G (`n72`)

Everything below was built and verified off-device for the S5L8720 (`n72`, ARMv6, 128 MB RAM, 320×480 HVGA, PowerVR MBX Lite).

## Built Deliverables

| Component | Location | Status |
|---|---|---|
| Linux 7.3.6 Android compat kernel (`BINDER_IPC_32BIT` v7, `/dev/ashmem`, `/dev/log/*`, `/dev/alarm`, `PM_WAKELOCKS`, `PID_NS`) | [linux-build-mac/arch/arm/boot/zImage](file:///Users/kailashrs/ipodtouch2gmc/linux-build-mac/arch/arm/boot/zImage), [n72-android.itb](file:///Users/kailashrs/ipodtouch2gmc/n72-android/out/n72-android.itb) | Built (`#125`, `6,668,224` B, `mkimage` verified) |
| Kernel ABI self-test binary (`armhf`) | [n72_android_selftest](file:///Users/kailashrs/ipodtouch2gmc/n72-android/selftest/n72_android_selftest) | Cross-compiled (ARM EABI5 ELF) |
| Input bridge (`Zephyr2` MT-B → MT-A + `Home+Vol` → `Back/Menu`) | [n72-input-bridge](file:///Users/kailashrs/ipodtouch2gmc/n72-android/runtime/n72-input-bridge) | Host unit tests passed (6/6), ARM binary built |
| Alpine container launcher & Gingerbread configs | [n72-android-ctl](file:///Users/kailashrs/ipodtouch2gmc/n72-android/runtime/n72-android-ctl), [runtime/etc/](file:///Users/kailashrs/ipodtouch2gmc/n72-android/runtime/etc) | Syntax verified |
| Minimal HTC Sense 3.5 APKs (API 10, DEX v035, v1-signed) | [SenseRosie.apk](file:///Users/kailashrs/ipodtouch2gmc/n72-android/out/SenseRosie.apk), [SenseLockScreen.apk](file:///Users/kailashrs/ipodtouch2gmc/n72-android/out/SenseLockScreen.apk), [SenseMusic.apk](file:///Users/kailashrs/ipodtouch2gmc/n72-android/out/SenseMusic.apk) | Built, `apksigner` verified, API-10 bytecode audited (77 classes) |
| `n72-gles` GLES 1.1 visual previews + MBX TA test | [preview/](file:///Users/kailashrs/ipodtouch2gmc/n72-android/out/preview), [sense35_gles_preview.c](file:///Users/kailashrs/ipodtouch2gmc/n72-android/sense35/gles-preview/sense35_gles_preview.c) | Rendered 3 PNGs & verified `N72_HOST_MBX=1` |
| Gingerbread `gralloc.n72` & `n72-gles` EGL shim scaffolds | [hal/](file:///Users/kailashrs/ipodtouch2gmc/n72-android/hal) | Compiled cleanly (`-Wall -Wextra -Werror`) |
| Stripped ARMv6 CM7 rootfs packager | [prepare-cm7-rootfs.sh](file:///Users/kailashrs/ipodtouch2gmc/n72-android/rootfs/prepare-cm7-rootfs.sh) | Verified via mock CM7 dry-run |

---

## Morning On-Device Bring-Up Steps

### 1. Boot the Android-Compat Kernel & Run Kernel ABI Self-Test
From Alpine on the iPod (`192.168.7.2`), kexec into `n72-android.itb` (or copy `zImage` + `s5l8720-n72.dtb`), then run:

```sh
scp n72-android/out/n72-android.itb root@192.168.7.2:/tmp/
scp n72-android/selftest/n72_android_selftest root@192.168.7.2:/tmp/
scp n72-android/runtime/n72-input-bridge root@192.168.7.2:/usr/sbin/
scp n72-android/runtime/n72-android-ctl root@192.168.7.2:/usr/sbin/
```

On the iPod after booting the new kernel:

```sh
/tmp/n72_android_selftest
/usr/sbin/n72-input-bridge --selftest
```

### 2. Prepare a Stripped ARMv6 HVGA Gingerbread (CM7.2) Rootfs
Download any ARMv6 320×480 CyanogenMod 7.2 zip (e.g. HTC Wildfire S `marvel`, LG Optimus One `p500`, or Samsung Galaxy Ace `cooper`), extract its `boot.img` ramdisk (`/init`, `/sbin/ueventd`, `/sbin/adbd`) into the rootfs, and run:

```sh
./n72-android/rootfs/prepare-cm7-rootfs.sh /path/to/cm7-armv6-hvga.zip /tmp/n72-rootfs --tarball n72-android/out/cm7-sense35-rootfs.tar.gz
```

Then unpack onto the iPod under `/var/lib/n72-android/rootfs` and launch:

```sh
n72-android-ctl start
n72-android-ctl logcat
```

Button mapping via `n72-input-bridge`:
- **Tap Home** → `HOME`
- **Hold Home + Vol Down** → `BACK`
- **Hold Home + Vol Up** → `MENU` (opens Sense Personalize)
- **Power / Vol+ / Vol-** → `POWER` / `VOLUME_UP` / `VOLUME_DOWN`
