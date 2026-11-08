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
URL='https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/Mesa-PanVK-Android-v26.3.1-795ca7ff.adpkg.zip'
curl -fL --retry 3 -o "$WORK/panvk.zip" "$URL"
echo "0c61ef0cdd5c9314715c4a0cc34a5929dbd727ce7a30545b947577e83600b900  $WORK/panvk.zip" | sha256sum -c -
unzip -p "$WORK/panvk.zip" libvulkan_panfrost.so > "$WORK/libvulkan_panfrost.so"
"$CLANG" -shared -fPIC -nostdlib \
    -Wl,--no-undefined -Wl,--build-id=none -Wl,-soname,libGL.so.1 \
    -o "$WORK/libGL.so.1" "$ROOT/tools/no_opengl_shim.c"
python3 "$ROOT/tools/stage_mali_components.py" "$WORK/libvulkan_panfrost.so" "$WORK/libGL.so.1"
