#!/usr/bin/env bash
set -euo pipefail

# Reusable local CM7.2 + Sense 3.5 builder for Apple Silicon / Docker (Colima).
# Uses native ext4 Docker volumes (n72-cm7-src, n72-cm7-ccache) so Linux
# case-sensitivity is preserved and git/make run at full VM disk speed.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
OUT_DIR="$REPO_ROOT/out/local"

SRC_VOL="${SRC_VOL:-n72-cm7-src}"
CCACHE_VOL="${CCACHE_VOL:-n72-cm7-ccache}"
BUILDER_IMG="${BUILDER_IMG:-n72-cm7-builder}"
SYNC_IMG="${SYNC_IMG:-n72-cm7-sync}"
VARIANT="eng"
JOBS="12"
SKIP_SYNC=0
TARGETS=()

while [ $# -gt 0 ]; do
    case "$1" in
        --skip-sync) SKIP_SYNC=1; shift ;;
        --variant) VARIANT="$2"; shift 2 ;;
        --jobs|-j) JOBS="$2"; shift 2 ;;
        -h|--help)
            cat <<EOF
Usage: $0 [--skip-sync] [--variant eng|userdebug] [--jobs N] [make targets...]
Default targets: systemimage ramdisk
EOF
            exit 0
            ;;
        *) TARGETS+=("$1"); shift ;;
    esac
done

if [ ${#TARGETS[@]} -eq 0 ]; then
    TARGETS=(systemimage ramdisk)
fi

docker volume inspect "$SRC_VOL" >/dev/null 2>&1 || docker volume create "$SRC_VOL" >/dev/null
docker volume inspect "$CCACHE_VOL" >/dev/null 2>&1 || docker volume create "$CCACHE_VOL" >/dev/null

# Ensure native arm64 sync/packaging helper image exists (fast git + repo sync)
if ! docker image inspect "$SYNC_IMG" >/dev/null 2>&1; then
    echo "=== Building $SYNC_IMG (native arch helper for repo sync & packaging) ==="
    docker build -t "$SYNC_IMG" - <<'DOCKERFILE'
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update -qq \
    && apt-get install -y --no-install-recommends \
        ca-certificates curl git python3 tar gzip \
    && rm -rf /var/lib/apt/lists/* \
    && curl -fsSL https://storage.googleapis.com/git-repo-downloads/repo -o /usr/local/bin/repo \
    && chmod +x /usr/local/bin/repo \
    && git config --system user.name "n72-linux local" \
    && git config --system user.email "local@n72-linux.local" \
    && git config --system color.ui false
WORKDIR /cm7
DOCKERFILE
fi

# Ensure Ubuntu 14.04 amd64 CM7 builder image exists
if ! docker image inspect "$BUILDER_IMG" >/dev/null 2>&1; then
    echo "=== Building $BUILDER_IMG (linux/amd64 Ubuntu 14.04) ==="
    docker build --platform linux/amd64 -t "$BUILDER_IMG" "$SCRIPT_DIR"
fi

if [ "$SKIP_SYNC" -eq 0 ]; then
    echo "=== Syncing CyanogenMod 7 (gingerbread) into volume $SRC_VOL ==="
    docker run --rm \
        -v "$SRC_VOL:/cm7" \
        -v "$REPO_ROOT:/src:ro" \
        -w /cm7 \
        "$SYNC_IMG" \
        bash -c '
            set -euo pipefail
            if [ ! -d .repo ]; then
                repo init -u https://github.com/CyanogenMod/android.git -b gingerbread --depth=1 --no-repo-verify
            fi
            mkdir -p .repo/local_manifests
            cp /src/cm7/local_manifests/n72_prune.xml .repo/local_manifests/n72_prune.xml
            repo sync -c --no-clone-bundle --no-tags -j6 --fail-fast || \
                repo sync -c --no-clone-bundle --no-tags -j2 --fail-fast
        '
fi

echo "=== Staging device/apple/n72 and Sense 3.5 APKs ==="
docker run --rm \
    -v "$SRC_VOL:/cm7" \
    -v "$REPO_ROOT:/src:ro" \
    -w /cm7 \
    "$SYNC_IMG" \
    bash -c '
        set -euo pipefail
        mkdir -p /cm7/device/apple
        rm -rf /cm7/device/apple/n72
        cp -a /src/device/apple/n72 /cm7/device/apple/n72

        for app in SenseRosie SenseLockScreen SenseMusic; do
            cp "/src/sense35/$app/AndroidManifest.xml" "/cm7/device/apple/n72/apps/$app/"
            rm -rf "/cm7/device/apple/n72/apps/$app/src" "/cm7/device/apple/n72/apps/$app/res"
            cp -a "/src/sense35/$app/src" "/cm7/device/apple/n72/apps/$app/src"
            cp -a "/src/sense35/$app/res" "/cm7/device/apple/n72/apps/$app/res"
        done

        rm -f /cm7/vendor/cyanogen/products/AndroidProducts.mk \
              /cm7/vendor/cyanogen/vendorsetup.sh
    '

echo "=== Building n72-${VARIANT} (${TARGETS[*]}) with -j${JOBS} ==="
T0=$(date +%s)
docker run --rm --platform linux/amd64 \
    -v "$SRC_VOL:/cm7" \
    -v "$CCACHE_VOL:/root/.ccache" \
    -w /cm7 \
    "$BUILDER_IMG" \
    bash -c "
        set -eo pipefail
        export USER=root
        export LOGNAME=root
        export HOSTNAME=n72-builder
        export CCACHE_DIR=/root/.ccache
        ccache -M 10G >/dev/null 2>&1 || true
        source build/envsetup.sh
        lunch n72-${VARIANT}
        make -j${JOBS} ${TARGETS[*]}
    "
T1=$(date +%s)
echo "=== Build finished in $((T1 - T0))s ==="

# Package rootfs tarball and copy outputs back to macOS out/local/
mkdir -p "$OUT_DIR"
rm -rf "$OUT_DIR/rootfs"
mkdir -p "$OUT_DIR/rootfs"
docker run --rm \
    -v "$SRC_VOL:/cm7" \
    -v "$REPO_ROOT:/src:ro" \
    -v "$OUT_DIR:/out" \
    -w /cm7 \
    "$SYNC_IMG" \
    bash -c '
        set -euo pipefail
        PROD=/cm7/out/target/product/n72
        if [ ! -d "$PROD/system" ] || [ ! -d "$PROD/root" ]; then
            echo "Skipping rootfs packaging (no full system/root tree built yet)"
            exit 0
        fi
        PKG=/tmp/n72-rootfs-pkg
        rm -rf "$PKG"
        mkdir -p "$PKG"

        cp -a "$PROD/root/." "$PKG/"
        mkdir -p "$PKG/system" "$PKG/data" "$PKG/cache" "$PKG/dev" "$PKG/proc" "$PKG/sys" "$PKG/mnt/sdcard"
        cp -a "$PROD/system/." "$PKG/system/"

        rm -f "$PKG/system/app/Home.apk" \
              "$PKG/system/app/Phone.apk" \
              "$PKG/system/app/Mms.apk" \
              "$PKG/system/app/TelephonyProvider.apk" \
              "$PKG/system/app/Stk.apk" \
              "$PKG/system/app/VoiceDialer.apk" \
              "$PKG/system/bin/rild" \
              "$PKG/system/lib"/libril*.so \
              "$PKG/system/lib/libreference-ril.so"

        cp /src/runtime/etc/init.n72.rc "$PKG/init.rc"
        cp /src/runtime/etc/default.prop "$PKG/default.prop"

        tar --owner=0 --group=0 -czf /out/n72-cm7-sense35-rootfs.tar.gz -C "$PKG" .
        [ -f "$PROD/system.img" ] && cp -f "$PROD/system.img" /out/system.img
        [ -f "$PROD/ramdisk.img" ] && cp -f "$PROD/ramdisk.img" /out/ramdisk.img
        ls -lh /out/n72-cm7-sense35-rootfs.tar.gz /out/system.img /out/ramdisk.img 2>/dev/null || true
    '

if [ -f "$OUT_DIR/n72-cm7-sense35-rootfs.tar.gz" ]; then
    tar -xzf "$OUT_DIR/n72-cm7-sense35-rootfs.tar.gz" -C "$OUT_DIR/rootfs"
    echo "=== Extracted local rootfs to $OUT_DIR/rootfs ==="
fi
