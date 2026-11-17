#!/usr/bin/env bash
set -euo pipefail

# Build upstream Mesa's Vulkan-on-Vulkan wrapper for Android arm64.
OUT="${VULKAN_WRAPPER_OUT:-/tmp/opencode/vulkan-wrapper-upstream}"
HOST_TOOLS="$OUT/bootstrap/hostdeb/root/usr/bin"
HOST_LIBS="$OUT/bootstrap/hostdeb/root/usr/lib/x86_64-linux-gnu"
export PATH="$OUT/bootstrap/fresh/bin:$HOST_TOOLS:$OUT/bin:$PATH"
export LD_LIBRARY_PATH="$HOST_LIBS${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$NDK" && -f "$PWD/local.properties" ]]; then
    SDK="$(sed -n 's/^sdk\.dir=//p' "$PWD/local.properties" | head -1)"
    [[ -n "$SDK" ]] && NDK="$SDK/ndk/28.2.13676358"
fi
if [[ -z "$NDK" || ! -x "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang" ]]; then
    echo "Set ANDROID_NDK_HOME to an NDK containing the Android arm64 toolchain" >&2
    exit 2
fi
MESON="${MESON:-meson}"
NINJA="${NINJA:-ninja}"
PKG_CONFIG="${PKG_CONFIG:-pkg-config}"
CMAKE="${CMAKE:-$(dirname "$(dirname "$NDK")")/cmake/3.22.1/bin/cmake}"
command -v "$MESON" >/dev/null || { echo "meson is required" >&2; exit 2; }
command -v "$NINJA" >/dev/null || { echo "ninja is required" >&2; exit 2; }
command -v "$PKG_CONFIG" >/dev/null || { echo "pkg-config is required" >&2; exit 2; }
[[ -x "$CMAKE" ]] || { echo "CMake is required: $CMAKE" >&2; exit 2; }
SYSROOT="${VULKAN_WRAPPER_SYSROOT:-$OUT/android-sysroot}"
RUNTIME_LIBDIR="${VULKAN_WRAPPER_RUNTIME_LIBDIR:-/tmp/opencode/vulkan-wrapper-trial/android-runtime/lib}"
export PKG_CONFIG_LIBDIR="$SYSROOT/usr/lib/pkgconfig"
export PKG_CONFIG_SYSROOT_DIR="$SYSROOT"

# Use the target's Android runtime libraries, never host x86_64 development libraries.
mkdir -p "$SYSROOT/usr/lib"
for lib in libXrandr.so libxshmfence.so libXext.so libXrender.so; do
    [[ -f "$RUNTIME_LIBDIR/$lib" ]] || { echo "Missing target runtime library: $RUNTIME_LIBDIR/$lib" >&2; exit 2; }
    cp "$RUNTIME_LIBDIR/$lib" "$SYSROOT/usr/lib/$lib"
done
ln -sfn libXrandr.so "$SYSROOT/usr/lib/libXrandr.so.2"
ln -sfn libxshmfence.so "$SYSROOT/usr/lib/libxshmfence.so.1"
ln -sfn libXext.so "$SYSROOT/usr/lib/libXext.so.6"
ln -sfn libXrender.so "$SYSROOT/usr/lib/libXrender.so.1"

REV=3abf48704a4d9303967a0811c0dc8ff8567d613b
SPIRV_TOOLS_REV=20a5b4305f22d94f78281d7fd9a185ae89590d4f
SRC="$OUT/src"
BUILD="$OUT/build"
SPIRV_TOOLS="$OUT/SPIRV-Tools"
mkdir -p "$OUT"
if [[ ! -d "$SRC/.git" ]]; then
    git clone --filter=blob:none --no-checkout https://github.com/leegao/bionic-vulkan-wrapper.git "$SRC"
fi
git -C "$SRC" fetch --depth=1 origin "$REV"
git -C "$SRC" checkout --detach "$REV"
if [[ ! -d "$SPIRV_TOOLS/.git" ]]; then
    git clone --filter=blob:none --no-checkout https://github.com/leegao/SPIRV-Tools.git "$SPIRV_TOOLS"
fi
git -C "$SPIRV_TOOLS" fetch --depth=1 https://github.com/leegao/SPIRV-Tools.git "$SPIRV_TOOLS_REV"
git -C "$SPIRV_TOOLS" checkout --detach FETCH_HEAD
python3 "$SPIRV_TOOLS/utils/git-sync-deps"
SPIRV_BUILD="$SPIRV_TOOLS/build-cmake-android"
"$CMAKE" -S "$SPIRV_TOOLS" -B "$SPIRV_BUILD" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 \
    -DCMAKE_BUILD_TYPE=Release -DSPIRV_SKIP_EXECUTABLES=ON \
    -DSPIRV_SKIP_TESTS=ON -DSPIRV_TOOLS_BUILD_STATIC=ON \
    -DSKIP_SPIRV_TOOLS_INSTALL=ON \
    -DSPIRV-Headers_SOURCE_DIR="$SPIRV_TOOLS/external/spirv-headers"
"$CMAKE" --build "$SPIRV_BUILD" --target SPIRV-Tools-static SPIRV-Tools-opt -j8
mkdir -p "$SRC/src/vulkan/wrapper/lib" "$SRC/src/vulkan/wrapper/include"
cp "$SPIRV_BUILD/source/libSPIRV-Tools.a" "$SRC/src/vulkan/wrapper/lib/"
cp "$SPIRV_BUILD/source/opt/libSPIRV-Tools-opt.a" "$SRC/src/vulkan/wrapper/lib/"
rm -rf "$SRC/src/vulkan/wrapper/include/spirv-tools"
cp -r "$SPIRV_TOOLS/include" "$SRC/src/vulkan/wrapper/include/spirv-tools"

cat > "$OUT/android-aarch64.ini" <<EOF
[binaries]
ar = '$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar'
c = '$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang'
cpp = '$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang++'
c_ld = 'lld'
cpp_ld = 'lld'
strip = '$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip'
pkg-config = '$PKG_CONFIG'

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'

[properties]
needs_exe_wrapper = true

EOF

if [[ -f "$BUILD/meson-private/coredata.dat" ]]; then
    "$MESON" setup --wipe "$BUILD" "$SRC" --cross-file "$OUT/android-aarch64.ini" \
        --prefix /usr --libdir lib --buildtype release \
        -Dplatforms=android,x11 -Dandroid-stub=true -Degl=disabled -Dgles1=disabled -Dgles2=disabled \
        -Dopengl=false -Dglx=disabled -Dgbm=disabled -Dzstd=disabled -Dgallium-drivers=[] \
        -Dvulkan-drivers=wrapper -Dvulkan-layers=[] -Dbuild-tests=false \
        -Dandroid-strict=false '-Dc_args=-D__TERMUX__ -UHAVE_GETRANDOM -include fcntl.h' \
        '-Dcpp_args=-D__TERMUX__ -include fcntl.h' \
        "-Dcpp_link_args=-Wl,--no-as-needed,-L$SYSROOT/usr/lib,-ladrenotools"
else
    "$MESON" setup "$BUILD" "$SRC" --cross-file "$OUT/android-aarch64.ini" \
    --prefix /usr --libdir lib --buildtype release \
    -Dplatforms=android,x11 -Dandroid-stub=true -Degl=disabled -Dgles1=disabled -Dgles2=disabled \
    -Dopengl=false -Dglx=disabled -Dgbm=disabled -Dzstd=disabled -Dgallium-drivers=[] \
    -Dvulkan-drivers=wrapper -Dvulkan-layers=[] -Dbuild-tests=false \
    -Dandroid-strict=false '-Dc_args=-D__TERMUX__ -UHAVE_GETRANDOM -include fcntl.h' \
    '-Dcpp_args=-D__TERMUX__ -include fcntl.h' \
    "-Dcpp_link_args=-Wl,--no-as-needed,-L$SYSROOT/usr/lib,-ladrenotools"
fi
"$MESON" compile -C "$BUILD" vulkan_wrapper
cp "$BUILD/src/vulkan/wrapper/libvulkan_wrapper.so" "$OUT/libvulkan_wrapper.so"
printf 'source_commit=%s\n' "$REV"
sha256sum "$OUT/libvulkan_wrapper.so"
