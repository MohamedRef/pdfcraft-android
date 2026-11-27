#!/usr/bin/env python3
"""Build the pinned, data-only scanner pack from the approved local 50012 APK."""
from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import re
import zipfile

APPROVED_APK_SHA256 = "caea4ae74063cf1e2a61b461d2692445777c608516a5526724ef5d54756a92d3"
ASSET_RE = re.compile(r'new Asset\("([^\"]+)",\s*(\d+)L,\s*"([0-9a-f]{64})"\)')
DEFAULT_ALLOWLIST = pathlib.Path(__file__).resolve().parents[2] / "apps/pdfcraft-android/android/app/src/main/java/org/folioscan/mobile/LocalScanPack.java"


def sha256_file(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_allowlist(path: pathlib.Path) -> dict[str, tuple[int, str]]:
    records = ASSET_RE.findall(path.read_text(encoding="utf-8"))
    allowlist = {name: (int(size), digest) for name, size, digest in records}
    if len(allowlist) != len(records) or len(allowlist) != 24:
        raise SystemExit(f"expected 24 unique Java asset pins, found {len(allowlist)}")
    if sum(name.endswith(".onnx") for name in allowlist) != 11:
        raise SystemExit("allowlist must contain all 11 ONNX graphs")
    if any(not name.startswith("pro-graphs/") for name in allowlist):
        raise SystemExit("allowlist contains a non pro-graphs path")
    return allowlist


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=pathlib.Path, help="approved local PDF Craft 50012 APK")
    parser.add_argument("zip", type=pathlib.Path, help="destination data-only ZIP")
    parser.add_argument("--allowlist", type=pathlib.Path, default=DEFAULT_ALLOWLIST, help="LocalScanPack.java path")
    args = parser.parse_args()

    source_hash = sha256_file(args.apk)
    if source_hash != APPROVED_APK_SHA256:
        raise SystemExit(f"unexpected APK SHA-256: {source_hash}")
    allowlist = read_allowlist(args.allowlist)

    selected: dict[str, bytes] = {}
    with zipfile.ZipFile(args.apk) as source:
        for name, (size, expected_hash) in allowlist.items():
            member = "assets/" + name
            try:
                info = source.getinfo(member)
            except KeyError as error:
                raise SystemExit(f"missing source asset: {member}") from error
            data = source.read(member)
            if info.file_size != size or len(data) != size or hashlib.sha256(data).hexdigest() != expected_hash:
                raise SystemExit(f"source asset does not match Java pins: {name}")
            selected[name] = data

    args.zip.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.zip, "w", compression=zipfile.ZIP_STORED, allowZip64=True) as output:
        for name in sorted(selected):
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_STORED
            info.external_attr = 0o100600 << 16
            output.writestr(info, selected[name])

    with zipfile.ZipFile(args.zip) as check:
        if check.namelist() != sorted(allowlist):
            raise SystemExit("generated ZIP member list differs from the exact allowlist")
        for name, (size, expected_hash) in allowlist.items():
            data = check.read(name)
            if len(data) != size or hashlib.sha256(data).hexdigest() != expected_hash:
                raise SystemExit(f"generated ZIP verification failed: {name}")

    manifest = {
        "source_apk": str(args.apk.resolve()),
        "source_apk_sha256": source_hash,
        "members": len(allowlist),
        "uncompressed_bytes": sum(size for size, _ in allowlist.values()),
        "entries": [
            {"path": name, "size": size, "sha256": digest}
            for name, (size, digest) in sorted(allowlist.items())
        ],
        "pack_sha256": sha256_file(args.zip),
        "pack_bytes": args.zip.stat().st_size,
    }
    args.zip.with_suffix(args.zip.suffix + ".manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
