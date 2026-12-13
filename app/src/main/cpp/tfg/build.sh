#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="${ROOT_DIR}/build"
APP_DIR="$(cd "${ROOT_DIR}/../../../.." && pwd)"
OUT="${APP_DIR}/src/main/jniLibs/arm64-v8a/libtfg.so"
API_LEVEL="${API_LEVEL:-33}"

if [[ -z "${NDK_HOME:-}" || ! -d "${NDK_HOME}" ]]; then
  echo "Set NDK_HOME to an installed Android NDK" >&2
  exit 1
fi

HOST_TAG="$(uname -s | tr '[:upper:]' '[:lower:]')-$(uname -m)"
TOOLCHAIN="${NDK_HOME}/toolchains/llvm/prebuilt/${HOST_TAG}/bin"
CXX="${TOOLCHAIN}/aarch64-linux-android${API_LEVEL}-clang++"
STRIP="${TOOLCHAIN}/llvm-strip"
GLSLANG_VALIDATOR="${GLSLANG_VALIDATOR:-glslangValidator}"
mkdir -p "${BUILD_DIR}" "$(dirname "${OUT}")"

run_glslang() {
  if [[ -x "${GLSLANG_VALIDATOR}" ]]; then
    "${GLSLANG_VALIDATOR}" "$@"
  elif [[ -f "${GLSLANG_VALIDATOR}" && -x /lib64/ld-linux-x86-64.so.2 ]]; then
    /lib64/ld-linux-x86-64.so.2 "${GLSLANG_VALIDATOR}" "$@"
  else
    echo "glslangValidator not found or not executable: ${GLSLANG_VALIDATOR}" >&2
    exit 1
  fi
}

for shader in downsample_luma optical_flow flow_smooth interpolate_warp; do
  run_glslang -V --target-env vulkan1.1 -o "${BUILD_DIR}/${shader}.spv" \
    "${ROOT_DIR}/shaders/${shader}.comp"
done

python3 - "${BUILD_DIR}" <<'PY'
import struct
import sys
from pathlib import Path

build = Path(sys.argv[1])
for name in ("downsample_luma", "optical_flow", "flow_smooth", "interpolate_warp"):
    data = (build / f"{name}.spv").read_bytes()
    words = struct.unpack(f"<{len(data) // 4}I", data)
    with (build / f"{name}_spv.h").open("w") as output:
        output.write(f"static const uint32_t {name}_spv[] = {{\n")
        for i in range(0, len(words), 8):
            output.write("  " + ", ".join(f"0x{word:08x}" for word in words[i:i + 8]) + ",\n")
        output.write("};\n")
PY

"${CXX}" -std=c++17 -O2 -shared -fPIC -fvisibility=hidden -static-libstdc++ \
  -Wl,--exclude-libs,ALL -I"${BUILD_DIR}" \
  "${ROOT_DIR}/src/tfg_layer.cpp" -llog -o "${OUT}"
"${STRIP}" --strip-unneeded "${OUT}"
echo "Built ${OUT} (arm64-v8a, API ${API_LEVEL})"
