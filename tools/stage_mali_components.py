#!/usr/bin/env python3
"""Package the pinned PanVK releases with the no-OpenGL control."""

import argparse
import hashlib
import json
from pathlib import Path
import zipfile


NO_GL_SHA256 = "36e36a7d3f1c6fffcaebe4c8ad3602fd72c974489bee469215fb9ed88c18124b"
DESTINATION = Path(__file__).resolve().parents[1] / "app/src/main/assets/bundled_components"
DRIVERS = (
    ("PanVK-Mali-26.3.1", "panvk-mali.zip", 34_850_936, "62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348", "https://github.com/zenithblue-oss/panvk-kbase-android"),
    ("PanVK-Mali-27.0.0", "panvk-mali-27.0.0.zip", 31_221_680, "96529f74c4e7d2eb0200c557e50c887157823b50ef68b264abf36a5c70f63388", "https://github.com/zenithblue-oss/panvk-kbase-android"),
    ("PanVK-Mali-beta17", "panvk-mali-beta17.zip", 31_142_504, "5d9fdb881a66ddcd62dc06d3f6d9fe9c89b6740aaa94e3d7181d1dabab8284f9", "https://github.com/zenithblue-oss/panvk-kbase-android"),
    ("PanVK-Mali-JimVulkan-1.7.0", "panvk-mali-jimvulkan-1.7.0.zip", 18_916_896, "7ec4ffa9cfd141f3e38f9b1999a9ed8e17d4acce4fa0cce88edb1567fe926482", "https://github.com/JimVulkan/mali-panvk/releases/tag/v1.7.0"),
)


def digest(payload: bytes) -> str:
    return hashlib.sha256(payload).hexdigest()


def stage(sources: list[Path], no_gl: Path, destination: Path) -> None:
    shim = no_gl.read_bytes()
    if len(shim) != 1944 or digest(shim) != NO_GL_SHA256:
        raise ValueError(f"Unexpected no-OpenGL shim: {no_gl}")
    if len(sources) != len(DRIVERS):
        raise ValueError("Expected source archives for all four PanVK versions")

    for source, (driver_id, asset_name, expected_size, expected_hash, source_url) in zip(sources, DRIVERS):
        with zipfile.ZipFile(source) as archive:
            driver = archive.read("libvulkan_panfrost.so")
            metadata = json.loads(archive.read("meta.json"))
        if len(driver) != expected_size or digest(driver) != expected_hash:
            raise ValueError(f"Unexpected PanVK binary: {source}")
        metadata["upstreamName"] = metadata.get("name", "")
        metadata["name"] = driver_id
        metadata["sourceUrl"] = source_url
        output = destination / asset_name
        output.parent.mkdir(parents=True, exist_ok=True)
        temporary = output.with_suffix(".zip.part")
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
            temporary.replace(output)
        finally:
            temporary.unlink(missing_ok=True)
        print(f"Verified and staged {output}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("panvk", nargs=len(DRIVERS), type=Path, help="Pinned PanVK 26.3.1, 27.0.0, beta.17 and JimVulkan 1.7.0 archives")
    parser.add_argument("no_gl", type=Path, help="RealmDeck no-OpenGL libGL.so.1")
    parser.add_argument("--output", type=Path, default=DESTINATION)
    args = parser.parse_args()
    stage(args.panvk, args.no_gl, args.output)


if __name__ == "__main__":
    main()
