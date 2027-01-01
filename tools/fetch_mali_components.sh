#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
"$ROOT/tools/fetch_components.sh" "${1:-}"

# Use the same NDK as RealmDeck's pinned, data-only no-OpenGL control.
NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/ndk/24.0.8215888}"
CLANG="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
if [ ! -x "$CLANG" ]; then
    echo 'Set ANDROID_NDK_HOME to NDK 24.0.8215888 (Linux x86_64) to reproduce the no-OpenGL control.' >&2
    exit 1
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
fetch() {
    local file="$1" url="$2" hash="$3"
    curl -fL --retry 3 -o "$WORK/$file" "$url"
    echo "$hash  $WORK/$file" | sha256sum -c -
}
fetch panvk-27.zip 'https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v27.0.0/Mesa-PanVK-Android-v27.0.0-521d5e60aa.adpkg.zip' '7e9244484483cc4bc59532c7bfc9d95b351b37a3df555bcd9c41667df93207ec'
fetch panvk-jimvulkan.zip 'https://github.com/JimVulkan/mali-panvk/releases/download/v1.7.0/mali-panvk-27.0.0-devel-r11.zip' 'fb2ddaa2456988e458fc39ece5ede507729c22f138477f481e185d38596b8dc3'
"$CLANG" -shared -fPIC -nostdlib \
    -Wl,--no-undefined -Wl,--build-id=none -Wl,-soname,libGL.so.1 \
    -o "$WORK/libGL.so.1" "$ROOT/tools/no_opengl_shim.c"
python3 "$ROOT/tools/stage_mali_components.py" \
    "$WORK/panvk-27.zip" "$WORK/panvk-jimvulkan.zip" \
    "$WORK/libGL.so.1"
