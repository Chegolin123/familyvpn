#!/usr/bin/env bash
# Сборка libwg-go.so: amneziawg-go (MIT) + JNI-обвязка amneziawg-android (Apache-2.0).
# Нужны: Go >= 1.25 в PATH и Android NDK r26b (clang).
# Использование:  ./scripts/build-native.sh [abi ...]   (по умолчанию: arm64-v8a x86_64)

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIB_DIR="$ROOT_DIR/native/libwg-go"
OUT_ROOT="$ROOT_DIR/awgtunnel/src/main/jniLibs"
API_LEVEL="${API_LEVEL:-26}"
PKG_NAME="${PKG_NAME:-ru.nexgate.vpnapp}"

find_ndk() {
    if [ -n "${ANDROID_NDK_ROOT:-}" ] && [ -d "$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt" ]; then
        echo "$ANDROID_NDK_ROOT"; return
    fi
    if [ -n "${ANDROID_NDK_HOME:-}" ] && [ -d "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" ]; then
        echo "$ANDROID_NDK_HOME"; return
    fi
    local candidates=(
        "/c/Users/Aleks/Android/ndk/android-ndk-r26b"
        "${LOCALAPPDATA:-/c/Users/Aleks/AppData/Local}/Android/Sdk/ndk/26.1.10909125"
        "$HOME/Android/Sdk/ndk/26.1.10909125"
    )
    local c
    for c in "${candidates[@]}"; do
        if [ -d "$c/toolchains/llvm/prebuilt" ]; then echo "$c"; return; fi
    done
    echo "NDK не найден — задайте ANDROID_NDK_ROOT" >&2
    exit 1
}

NDK="$(find_ndk)"
HOST_TAG="windows-x86_64"
if [ ! -d "$NDK/toolchains/llvm/prebuilt/$HOST_TAG" ]; then
    HOST_TAG="$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)"
fi
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG"
CC="$TOOLCHAIN/bin/clang.exe"
[ -f "$CC" ] || CC="$TOOLCHAIN/bin/clang"
SYSROOT="$TOOLCHAIN/sysroot"

# Go на Windows хочет Windows-пути: cygpath -m даёт C:/...
to_go_path() {
    if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi
}
CC_GO="$(to_go_path "$CC")"
SYSROOT_GO="$(to_go_path "$SYSROOT")"

ABIS=("$@")
if [ ${#ABIS[@]} -eq 0 ]; then ABIS=(arm64-v8a x86_64); fi

for ABI in "${ABIS[@]}"; do
    case "$ABI" in
        arm64-v8a)   GOARCH=arm64; TARGET="aarch64-linux-android$API_LEVEL" ;;
        armeabi-v7a) GOARCH=arm;   TARGET="armv7a-linux-androideabi$API_LEVEL" ;;
        x86_64)      GOARCH=amd64; TARGET="x86_64-linux-android$API_LEVEL" ;;
        x86)         GOARCH=386;   TARGET="i686-linux-android$API_LEVEL" ;;
        *) echo "Неизвестный ABI: $ABI" >&2; exit 1 ;;
    esac

    OUT_DIR="$OUT_ROOT/$ABI"
    mkdir -p "$OUT_DIR"
    echo "==> $ABI (GOARCH=$GOARCH, target=$TARGET)"
    (
        cd "$LIB_DIR"
        GOOS=android GOARCH="$GOARCH" CGO_ENABLED=1 CC="$CC_GO" \
            CGO_CFLAGS="--target=$TARGET --sysroot=$SYSROOT_GO" \
            CGO_LDFLAGS="--target=$TARGET --sysroot=$SYSROOT_GO -Wl,-z,max-page-size=16384 -Wl,-soname=libwg-go.so" \
            go build -tags linux -trimpath -buildvcs=false -buildmode=c-shared \
            -ldflags="-X github.com/amnezia-vpn/amneziawg-go/v3/ipc.socketDirectory=/data/data/$PKG_NAME/cache/amneziawg -buildid=" \
            -o "$OUT_DIR/libwg-go.so" .
    )
    rm -f "$OUT_DIR/libwg-go.h"
    ls -la "$OUT_DIR/libwg-go.so"
done

echo "Готово: $OUT_ROOT"
