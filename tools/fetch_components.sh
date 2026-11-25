#!/usr/bin/env bash
set -euo pipefail

REPO_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$REPO_DIR/app/src/main/assets/bundled_components"
RELEASE_URL="${COMPONENTS_URL:-https://github.com/jaredgei/wow-forever-android/releases/download/components-v1}"
FILES=(
    proton-11.0-90624-arm64ec.wcp
    proton-11.0-2-arm64ec-sdk28.wcp
    DroidDeck-Proton-11.0-12.8-arm64ec.wcp
    dxvk-2.4.1-wow-aarch64-test.wcp
    dxvk-3.1.1-upstream-arm64-c6f453f.wcp
    turnip-wow-scheduler-test.zip
    turnip-V32-RP6sched.zip
)

mkdir -p "$DEST"
for f in "${FILES[@]}"; do
    if [ -s "$DEST/$f" ]; then
        echo "have $f"
    elif [ -n "${1:-}" ] && [ -s "$1/$f" ]; then
        cp "$1/$f" "$DEST/$f"
        echo "copied $f"
    else
        if [ "$f" = "turnip-V32-RP6sched.zip" ]; then
            curl -fL --retry 3 -o "$DEST/$f.part" "https://raw.githubusercontent.com/arusiasotto/wow-forever-a840/main/driver/turnip-V32-RP6sched.zip"
        elif [ "$f" = "proton-11.0-2-arm64ec-sdk28.wcp" ]; then
            curl -fL --retry 3 -o "$DEST/$f.part" "https://github.com/The412Banner/proton-wine/releases/download/build-p11-20260821/$f"
        elif [ "$f" = "DroidDeck-Proton-11.0-12.8-arm64ec.wcp" ]; then
            curl -fL --retry 3 -o "$DEST/$f.part" "https://github.com/The412Banner/proton-wine/releases/download/build-bionic-layers-20261118-v16-unwind/$f"
        elif [ "$f" = "dxvk-3.1.1-upstream-arm64-c6f453f.wcp" ]; then
            "$REPO_DIR/tools/build_dxvk_upstream.sh"
            echo "built $f"
            continue
        else
            curl -fL --retry 3 -o "$DEST/$f.part" "$RELEASE_URL/$f"
        fi
        mv "$DEST/$f.part" "$DEST/$f"
        echo "downloaded $f"
    fi
done

(cd "$DEST" && shasum -a 256 -c "$REPO_DIR/tools/components.sha256")
