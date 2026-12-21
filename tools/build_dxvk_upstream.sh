#!/usr/bin/env bash
set -euo pipefail

REPO_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$REPO_DIR/app/src/main/assets/bundled_components"
LLVM_MINGW_DIR="${LLVM_MINGW_DIR:?Set LLVM_MINGW_DIR to LLVM-MinGW 20261104}"
mkdir -p "$DEST"
DXVK_RELEASE="${1:-3.2}"
case "$DXVK_RELEASE" in
    3.1.1)
        REV=c6f453f710a6be3246e893068b44ec5136929d8e
        VERSION=3.1.1-upstream-arm64-c6f453f
        DESCRIPTION="DXVK upstream doitsujin/dxvk master commit $REV, built for Windows ARM64 with LLVM-MinGW 20261104."
        ;;
    3.2)
        REV=1011dd97474a1c8c2608f3466429e4df45b36b7c
        VERSION=3.2-upstream-arm64-1011dd9
        DESCRIPTION="DXVK upstream doitsujin/dxvk release v3.2 commit $REV, built for Windows ARM64 with LLVM-MinGW 20261104."
        ;;
    *)
        echo "Usage: $0 [3.1.1|3.2]" >&2
        exit 2
        ;;
esac
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

git clone --no-checkout https://github.com/doitsujin/dxvk.git "$TMP/src"
git -C "$TMP/src" checkout --detach "$REV"
git -C "$TMP/src" submodule update --init --recursive

cat > "$TMP/aarch64-windows.ini" <<EOF
[binaries]
c = '$LLVM_MINGW_DIR/bin/aarch64-w64-mingw32-clang'
cpp = '$LLVM_MINGW_DIR/bin/aarch64-w64-mingw32-clang++'
ar = '$LLVM_MINGW_DIR/bin/aarch64-w64-mingw32-llvm-ar'
strip = '$LLVM_MINGW_DIR/bin/aarch64-w64-mingw32-strip'
windres = '$LLVM_MINGW_DIR/bin/aarch64-w64-mingw32-windres'

[properties]
needs_exe_wrapper = true

[host_machine]
system = 'windows'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

meson setup "$TMP/build" "$TMP/src" \
    --cross-file "$TMP/aarch64-windows.ini" \
    --buildtype release --strip --prefix "$TMP/install"
meson compile -C "$TMP/build"
meson install -C "$TMP/build" --skip-subprojects

mkdir -p "$TMP/package/system32"
cp "$TMP/install/bin/dxgi.dll" "$TMP/package/system32/"
cp "$TMP/install/bin/d3d11.dll" "$TMP/package/system32/"
cp "$TMP/src/LICENSE" "$TMP/package/LICENSE"
cat > "$TMP/package/profile.json" <<EOF
{
  "type": "DXVK",
  "versionName": "$VERSION",
  "versionCode": 1,
  "description": "$DESCRIPTION",
  "files": [
    {"source": "system32/dxgi.dll", "target": "\${system32}/dxgi.dll"},
    {"source": "system32/d3d11.dll", "target": "\${system32}/d3d11.dll"}
  ]
}
EOF

ASSET="$DEST/dxvk-$VERSION.wcp"
tar --zstd --sort=name --mtime='UTC 1970-01-01' --owner=0 --group=0 --numeric-owner \
    -cf "$ASSET" -C "$TMP/package" LICENSE profile.json system32
HASH="$(sha256sum "$ASSET" | cut -d ' ' -f 1)"
awk -v hash="$HASH" -v file="$(basename "$ASSET")" \
    '$2 == file { print hash "  " file; found=1; next } { print } END { if (!found) print hash "  " file }' \
    "$REPO_DIR/tools/components.sha256" > "$TMP/components.sha256"
mv "$TMP/components.sha256" "$REPO_DIR/tools/components.sha256"
echo "$HASH  $ASSET"
