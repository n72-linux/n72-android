# Product makefile for Apple iPod touch 2G (N72) - CM7.2 + Minimal HTC Sense 3.5

$(call inherit-product, build/target/product/core.mk)
$(call inherit-product, build/target/product/languages_small.mk)
$(call inherit-product, vendor/cyanogen/products/themes_common.mk)

PRODUCT_NAME := n72
PRODUCT_DEVICE := n72
PRODUCT_BRAND := Apple
PRODUCT_MODEL := iPod touch 2G
PRODUCT_MANUFACTURER := Apple
PRODUCT_LOCALES := en_US mdpi

# Core utilities, CM7 Theme Engine, ALSA, N72 Gralloc, and Minimal Sense 3.5 Suite
PRODUCT_PACKAGES += \
    SystemUI \
    Settings \
    CMParts \
    LatinIME \
    Browser \
    Gallery3D \
    Calculator \
    DeskClock \
    FileManager \
    AndroidTerm \
    SoundRecorder \
    Superuser \
    ThemeChooser \
    ThemeManager \
    gralloc.n72 \
    libGLES_n72 \
    libn72hwui \
    n72-lmkd \
    n72-input-bridge \
    lights.n72 \
    sensors.n72 \
    alsa.default \
    acoustics.default \
    alsa_amixer \
    alsa_aplay \
    wpa_supplicant \
    wpa_cli \
    SenseRosie \
    SenseLockScreen \
    SenseMusic

# Device init, keylayouts, touchscreen IDC, EGL, and ALSA configs
PRODUCT_COPY_FILES += \
    device/apple/n72/prebuilt/init.n72.rc:root/init.n72.rc \
    device/apple/n72/prebuilt/ueventd.n72.rc:root/ueventd.n72.rc \
    device/apple/n72/prebuilt/n72-navkeys.kl:system/usr/keylayout/n72-navkeys.kl \
    device/apple/n72/prebuilt/gpio-keys.kl:system/usr/keylayout/gpio-keys.kl \
    device/apple/n72/prebuilt/Apple_headset_remote.kl:system/usr/keylayout/Apple_headset_remote.kl \
    device/apple/n72/prebuilt/n72-touchscreen.idc:system/usr/idc/n72-touchscreen.idc \
    device/apple/n72/prebuilt/Apple_Zephyr2_multi-touch.idc:system/usr/idc/Apple_Zephyr2_multi-touch.idc \
    device/apple/n72/prebuilt/egl.cfg:system/lib/egl/egl.cfg \
    device/apple/n72/prebuilt/asound.conf:system/etc/asound.conf \
    device/apple/n72/prebuilt/n72-audio-init.sh:system/bin/n72-audio-init.sh \
    device/apple/n72/prebuilt/wpa_supplicant.conf:system/etc/wifi/wpa_supplicant.conf \
    device/apple/n72/prebuilt/dhcpcd.conf:system/etc/dhcpcd/dhcpcd.conf

PRODUCT_PROPERTY_OVERRIDES += \
    ro.sf.lcd_density=160 \
    dalvik.vm.heapsize=16m \
    dalvik.vm.heapgrowthlimit=16m \
    dalvik.vm.dexopt-flags=m=y \
    ro.carrier=wifi-only \
    wifi.interface=wlan0 \
    wifi.supplicant_scan_interval=15 \
    ro.radio.noril=yes \
    ro.config.nocheckin=1 \
    windowsmgr.max_events_per_sec=60 \
    persist.sys.scrollingcache=3 \
    persist.sys.strictmode.disable=1 \
    persist.sys.use_dithering=0

PRODUCT_PACKAGE_OVERLAYS := device/apple/n72/overlay
