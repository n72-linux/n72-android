#!/bin/bash
# Build & verify Gingerbread (API 10, DEX v035, v1 JAR-signed) Sense 3.5 APKs
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
OUT_DIR=$(cd "$HERE/.." && pwd)/out
BUILD_DIR="$HERE/build"
SDK=${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}
BT=${BT:-$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1)}
ANDROID_JAR=${ANDROID_JAR:-$(ls "$SDK"/platforms/*/android.jar 2>/dev/null | sort -V | tail -n 1)}
KEYSTORE="$HERE/debug.keystore"

[ -x "$BT/aapt2" ] || { echo "missing $BT/aapt2" >&2; exit 1; }
[ -x "$BT/d8" ] || { echo "missing $BT/d8" >&2; exit 1; }
[ -x "$BT/zipalign" ] || { echo "missing $BT/zipalign" >&2; exit 1; }
[ -x "$BT/apksigner" ] || { echo "missing $BT/apksigner" >&2; exit 1; }
[ -f "$ANDROID_JAR" ] || { echo "missing $ANDROID_JAR" >&2; exit 1; }

mkdir -p "$OUT_DIR" "$BUILD_DIR"

if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android \
        -alias androiddebugkey -keypass android \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=n72 Sense,O=n72-linux,C=US" >/dev/null 2>&1
fi

ALL_CLASS_DIRS=()

build_one() {
    local name="$1"
    local pkg_dir="$HERE/$name"
    local work="$BUILD_DIR/$name"
    rm -rf "$work"
    mkdir -p "$work/gen" "$work/classes" "$work/dex"

    echo "=== Building $name (API 10 / DEX v035) ==="
    local res_args=""
    if [ -d "$pkg_dir/res" ]; then
        "$BT/aapt2" compile --dir "$pkg_dir/res" -o "$work/res.zip"
        res_args="$work/res.zip"
    fi
    "$BT/aapt2" link \
        --manifest "$pkg_dir/AndroidManifest.xml" \
        -I "$ANDROID_JAR" \
        --min-sdk-version 10 \
        --target-sdk-version 10 \
        --java "$work/gen" \
        -o "$work/unsigned-unaligned.apk" \
        $res_args

    find "$pkg_dir/src" "$work/gen" -name '*.java' > "$work/sources.list"
    javac -source 1.8 -target 1.8 -Xlint:-options \
        -bootclasspath "$ANDROID_JAR" \
        -d "$work/classes" \
        @"$work/sources.list"

    ALL_CLASS_DIRS+=("$work/classes")

    "$BT/d8" --min-api 10 --lib "$ANDROID_JAR" --output "$work/dex" \
        $(find "$work/classes" -name '*.class')

    # Check DEX v035 magic: 64 65 78 0a 30 33 35 00
    local magic
    magic=$(xxd -p -l 8 "$work/dex/classes.dex")
    if [ "$magic" != "6465780a30333500" ]; then
        echo "FAIL: $name classes.dex magic is $magic, expected 6465780a30333500 (DEX v035)" >&2
        exit 1
    fi

    # Inject classes.dex into APK
    cp "$work/unsigned-unaligned.apk" "$work/with-dex.apk"
    (cd "$work/dex" && zip -q -j "$work/with-dex.apk" classes.dex)

    "$BT/zipalign" -f 4 "$work/with-dex.apk" "$work/aligned.apk"

    local out_apk="$OUT_DIR/$name.apk"
    "$BT/apksigner" sign \
        --ks "$KEYSTORE" --ks-pass pass:android \
        --ks-key-alias androiddebugkey --key-pass pass:android \
        --min-sdk-version 10 \
        --v1-signing-enabled true \
        --v2-signing-enabled false \
        --v3-signing-enabled false \
        --v4-signing-enabled false \
        --out "$out_apk" \
        "$work/aligned.apk"

    "$BT/apksigner" verify --min-sdk-version 10 "$out_apk"
    "$BT/aapt2" dump badging "$out_apk" | grep -E "^(package:|sdkVersion:|targetSdkVersion:|launchable-activity:|uses-permission:)"
}

build_one SenseRosie
build_one SenseLockScreen
build_one SenseMusic

python3 "$HERE/check_api10.py" "${ALL_CLASS_DIRS[@]}"
echo "=== ALL 3 SENSE 3.5 APKS BUILT & VERIFIED ==="
ls -lh "$OUT_DIR"/*.apk
