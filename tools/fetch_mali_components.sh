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
fetch panvk-26.zip 'https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/Mesa-PanVK-Android-v26.3.1-795ca7ff.adpkg.zip' '0c61ef0cdd5c9314715c4a0cc34a5929dbd727ce7a30545b947577e83600b900'
fetch panvk-27.zip 'https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v27.0.0/Mesa-PanVK-Android-v27.0.0-521d5e60aa.adpkg.zip' '7e9244484483cc4bc59532c7bfc9d95b351b37a3df555bcd9c41667df93207ec'
fetch panvk-beta17.zip 'https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/g615-v11-csf-v0.1.0-beta.17/PanVK-Kbase-Android-g615-v11-csf-v0.1.0-beta.17-5a07217f.adpkg.zip' '5ade77270e5c51daa26979c98e31abcc30be9c70cdc79589576b5fcedc28d632'
fetch panvk-jimvulkan.zip 'https://github.com/JimVulkan/mali-panvk/releases/download/v1.6.0/mali-panvk-27.0.0-devel-r10.zip' '7e97db4d79d81ec9461d1e0676b62a865561cb56e21c151693aa25ffbe749f1c'
"$CLANG" -shared -fPIC -nostdlib \
    -Wl,--no-undefined -Wl,--build-id=none -Wl,-soname,libGL.so.1 \
    -o "$WORK/libGL.so.1" "$ROOT/tools/no_opengl_shim.c"
python3 "$ROOT/tools/stage_mali_components.py" \
    "$WORK/panvk-26.zip" "$WORK/panvk-27.zip" "$WORK/panvk-beta17.zip" "$WORK/panvk-jimvulkan.zip" \
    "$WORK/libGL.so.1"
