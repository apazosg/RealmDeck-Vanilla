#!/usr/bin/env python3
"""Package the exact RealmDeck Mali controls; never accept an unpinned driver."""

import argparse
import hashlib
import json
from pathlib import Path
import zipfile


PANVK_SHA256 = "5d9fdb881a66ddcd62dc06d3f6d9fe9c89b6740aaa94e3d7181d1dabab8284f9"
NO_GL_SHA256 = "36e36a7d3f1c6fffcaebe4c8ad3602fd72c974489bee469215fb9ed88c18124b"
DESTINATION = Path(__file__).resolve().parents[1] / "app/src/main/assets/bundled_components/panvk-mali.zip"


def verified(path: Path, size: int, sha256: str) -> bytes:
    if path.stat().st_size != size:
        raise ValueError(f"Unexpected size: {path}")
    payload = path.read_bytes()
    if hashlib.sha256(payload).hexdigest() != sha256:
        raise ValueError(f"SHA-256 mismatch: {path}")
    return payload


def stage(panvk: Path, no_gl: Path, destination: Path) -> None:
    driver = verified(panvk, 31_142_504, PANVK_SHA256)
    shim = verified(no_gl, 1944, NO_GL_SHA256)
    metadata = {
        "schemaVersion": 1,
        "name": "PanVK-Mali-beta17",
        "author": "panvk-kbase-android / Mesa contributors",
        "packageVersion": "0.1.0-beta.17",
        "vendor": "Mesa",
        "driverVersion": "Mesa 26.3.0-devel",
        # Preserve the producer's declaration, not a claim of broad API support.
        "minApi": 35,
        "description": "Experimental kbase/CSF driver; RealmDeck Mali-G610 control, not universal Mali support.",
        "libraryName": "libvulkan_panfrost.so",
        "sourceCommit": "5a07217f034b3e50d8c7c7794f97a2df1742613b",
        "sourceUrl": "https://github.com/zenithblue-oss/panvk-kbase-android",
    }
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_suffix(".zip.part")
    try:
        with zipfile.ZipFile(temporary, "w", compression=zipfile.ZIP_DEFLATED) as archive:
            for name, payload in (
                ("meta.json", json.dumps(metadata, indent=2).encode() + b"\n"),
                ("libvulkan_panfrost.so", driver),
                ("no-opengl/libGL.so.1", shim),
            ):
                entry = zipfile.ZipInfo(name, date_time=(2026, 10, 7, 0, 0, 0))
                entry.compress_type = zipfile.ZIP_DEFLATED
                entry.external_attr = 0o100644 << 16
                archive.writestr(entry, payload)
        temporary.replace(destination)
    finally:
        temporary.unlink(missing_ok=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("panvk", type=Path, help="Pinned beta17 libvulkan_panfrost.so")
    parser.add_argument("no_gl", type=Path, help="RealmDeck no-OpenGL libGL.so.1")
    parser.add_argument("--output", type=Path, default=DESTINATION)
    args = parser.parse_args()
    stage(args.panvk, args.no_gl, args.output)
    print(f"Verified and staged {args.output}")


if __name__ == "__main__":
    main()
