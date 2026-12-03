#!/bin/bash
# prepare-cm7-rootfs.sh — Strip an ARMv6 HVGA Android 2.3.7 (CM7.2) ROM zip for
# iPod touch 2G (N72) and install the minimal HTC Sense 3.5 APK suite + n72 configs.
#
# Usage:
#   ./prepare-cm7-rootfs.sh <cm7-armv6-hvga.zip> <output-dir> [--tarball <out.tar.gz>]
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
BASE=$(cd "$HERE/.." && pwd)
ETC_DIR="$BASE/runtime/etc"
OUT_DIR="$BASE/out"

if [ $# -lt 2 ]; then
    echo "Usage: $0 <cm7-armv6-hvga.zip> <output-dir> [--tarball <out.tar.gz>]" >&2
    exit 2
fi

ROM_ZIP="$1"
DEST="$2"
TARBALL=""
if [ "${3:-}" = "--tarball" ] && [ -n "${4:-}" ]; then
    TARBALL="$4"
fi

[ -f "$ROM_ZIP" ] || { echo "Missing ROM zip: $ROM_ZIP" >&2; exit 1; }
for apk in SenseRosie.apk SenseLockScreen.apk SenseMusic.apk; do
    [ -f "$OUT_DIR/$apk" ] || { echo "Missing $OUT_DIR/$apk (run sense35/build_apks.sh)" >&2; exit 1; }
done

rm -rf "$DEST"
mkdir -p "$DEST/system" "$DEST/data" "$DEST/cache" "$DEST/dev" "$DEST/proc" "$DEST/sys" "$DEST/mnt/sdcard" "$DEST/sbin"

echo "Extracting /system from $ROM_ZIP..."
unzip -q -o "$ROM_ZIP" "system/*" -d "$DEST"

# Strip telephony, radio/RIL, SMS/MMS, heavy GApps, and stock launcher
BLOAT_APKS=(
    Phone.apk
    Mms.apk
    TelephonyProvider.apk
    Stk.apk
    VpnServices.apk
    VoiceDialer.apk
    ADWLauncher.apk
    Launcher2.apk
    CMUpdateNotify.apk
    CMStats.apk
    GoogleServicesFramework.apk
    GoogleFeedback.apk
    GooglePartnerSetup.apk
    MarketUpdater.apk
    Vending.apk
    GenieWidget.apk
    Talk.apk
    Email.apk
    LiveWallpapers.apk
    MagicSmokeWallpapers.apk
    VisualizationWallpapers.apk
)
for apk in "${BLOAT_APKS[@]}"; do
    rm -f "$DEST/system/app/$apk"
done

BLOAT_BINS=(rild ppd racoon mtpd)
for b in "${BLOAT_BINS[@]}"; do
    rm -f "$DEST/system/bin/$b"
done
rm -f "$DEST"/system/lib/libril*.so "$DEST/system/lib/libreference-ril.so"

# Install n72 runtime configs & input mappings
mkdir -p "$DEST/system/usr/keylayout" "$DEST/system/usr/idc" "$DEST/system/lib/egl" "$DEST/system/etc"
cp "$ETC_DIR/init.n72.rc" "$DEST/init.n72.rc"
cp "$ETC_DIR/init.n72.rc" "$DEST/init.rc"
cp "$ETC_DIR/ueventd.n72.rc" "$DEST/ueventd.rc"
cp "$ETC_DIR/default.prop" "$DEST/default.prop"
cp "$ETC_DIR/n72-navkeys.kl" "$DEST/system/usr/keylayout/n72-navkeys.kl"
cp "$ETC_DIR/gpio-keys.kl" "$DEST/system/usr/keylayout/gpio-keys.kl"
cp "$ETC_DIR/n72-touchscreen.idc" "$DEST/system/usr/idc/n72-touchscreen.idc"
cp "$ETC_DIR/Apple_Zephyr2_multi-touch.idc" "$DEST/system/usr/idc/Apple_Zephyr2_multi-touch.idc"
cp "$ETC_DIR/egl.cfg" "$DEST/system/lib/egl/egl.cfg"
cp "$ETC_DIR/asound.conf" "$DEST/system/etc/asound.conf"

# Tune build.prop for 128 MB RAM + HVGA mdpi + Wi-Fi-only iPod touch
if [ -f "$DEST/system/build.prop" ]; then
    sed -i.bak -E \
        -e 's/^ro\.sf\.lcd_density=.*/ro.sf.lcd_density=160/' \
        -e 's/^dalvik\.vm\.heapsize=.*/dalvik.vm.heapsize=24m/' \
        "$DEST/system/build.prop"
    rm -f "$DEST/system/build.prop.bak"
fi
cat >> "$DEST/system/build.prop" <<'EOF'

# Apple iPod touch 2G (N72) overrides
ro.product.model=iPod touch 2G
ro.product.board=n72
ro.sf.lcd_density=160
ro.carrier=wifi-only
ro.radio.noril=yes
ro.config.nocheckin=1
dalvik.vm.heapsize=24m
dalvik.vm.heapgrowthlimit=16m
EOF

# Install minimal HTC Sense 3.5 APK suite
mkdir -p "$DEST/system/app"
cp "$OUT_DIR/SenseRosie.apk" "$DEST/system/app/"
cp "$OUT_DIR/SenseLockScreen.apk" "$DEST/system/app/"
cp "$OUT_DIR/SenseMusic.apk" "$DEST/system/app/"

echo "Prepared stripped CM7 + Sense 3.5 rootfs at $DEST"
if [ -n "$TARBALL" ]; then
    tar -czf "$TARBALL" -C "$DEST" .
    echo "Packed rootfs tarball: $TARBALL"
fi
