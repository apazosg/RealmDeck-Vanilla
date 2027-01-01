#!/usr/bin/env bash
set -euo pipefail

REPO_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$REPO_DIR/app/src/main/assets/bundled_components"
RELEASE_URL="${COMPONENTS_URL:-https://github.com/jaredgei/wow-forever-android/releases/download/components-v1}"
FILES=(
    DroidDeck-proton-11.0-14.1-arm64ec.wcp
    dxvk-2.4.1-wow-aarch64-test.wcp
    dxvk-3.1.1-upstream-arm64-c6f453f.wcp
    dxvk-3.2-upstream-arm64-1011dd9.wcp
    turnip-wow-scheduler-test.zip
    turnip-V32-RP6sched.zip
    Turnip-v27.0.0-20270101.zip
    Turnip-v27.0.0-20270101-A8xx.zip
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
        elif [ "$f" = "Turnip-v27.0.0-20270101.zip" ] || [ "$f" = "Turnip-v27.0.0-20270101-A8xx.zip" ]; then
            curl -fL --retry 3 -o "$DEST/$f.part" "https://github.com/The412Banner/Banners-Turnip/releases/download/v27.0.0-20270101/$f"
        elif [ "$f" = "DroidDeck-proton-11.0-14.1-arm64ec.wcp" ]; then
            curl -fL --retry 3 -o "$DEST/$f.part" "https://github.com/The412Banner/proton-wine/releases/download/build-bionic-layers-20261124-v18/$f"
        elif [ "$f" = "dxvk-3.1.1-upstream-arm64-c6f453f.wcp" ]; then
            "$REPO_DIR/tools/build_dxvk_upstream.sh" 3.1.1
            echo "built $f"
            continue
        elif [ "$f" = "dxvk-3.2-upstream-arm64-1011dd9.wcp" ]; then
            "$REPO_DIR/tools/build_dxvk_upstream.sh" 3.2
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
