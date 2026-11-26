"""Prepare the private ARM64 scanner comparison pack and optionally build a debug APK.

The converted page-border and radar weights belong under debug-assets/pro-graphs.
An external pdfcraftLocalDebugScanRuntime pack uses assets/pro-graphs for both.
Public builds from a clean checkout use the portable scanner without these weights.
"""
import argparse
from hashlib import sha256
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("reference_apk", type=Path)
parser.add_argument("--prepare-only", action="store_true")
args = parser.parse_args()
fingerprint = "bbca2404195646e4f069a1c7596d9abdd16179fca14da3e20c6125049c92ad0e"
if sha256(args.reference_apk.read_bytes()).hexdigest() != fingerprint:
    parser.error("The source APK does not match the pinned scanner build")

project = Path(__file__).resolve().parent
parent = project / "local-scan-runtime"
target = parent / fingerprint[:12]
parent.mkdir(exist_ok=True)
native = ("libMNN.so", "libopencv.so", "libfolio_pro_cpu.so", "libjpeg.so")
with ZipFile(args.reference_apk) as archive, TemporaryDirectory(dir=parent) as temp:
    staged = Path(temp) / "runtime"
    entries = {f"lib/arm64-v8a/{name}": Path("jni/arm64-v8a") / name for name in native}
    for name in archive.namelist():
        if name.startswith("assets/pro-graphs/") and not name.endswith("/"):
            entries[name] = Path("assets/pro-graphs") / Path(name).name
    entries["assets/licenses/libjpeg.txt"] = Path("assets/licenses/libjpeg.txt")
    for name, relative in entries.items():
        data = archive.read(name)
        output = staged / relative
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_bytes(data)
    # Android builds only see the directory once all codecs and graphs are present.
    if not target.exists():
        try:
            staged.rename(target)
        except OSError:
            if not target.is_dir():
                raise
    # Repair a missing or damaged generated file from the verified APK.
    for name, relative in entries.items():
        cached = target / relative
        if not cached.is_file() or cached.read_bytes() != archive.read(name):
            cached.parent.mkdir(parents=True, exist_ok=True)
            (staged / relative).replace(cached)

# Keep the MNN graphs available for older packs and direct comparison on the same inputs.
compiler = project.parents[2] / "tools/scan-models/compile_scan_graph.py"
compiled_hashes = {
    "page-border": "0a7a4157d0569a1dcb00dfee89636599ecfabd6d786d50c8044a2997a44b61a0",
    "radar": "fc469c350bf4736c884a691279517cb258c9aca86eadf8de0dcb9c6ec6d78d5f",
}
for name, expected in compiled_hashes.items():
    compiled = target / "debug-assets/pro-graphs" / f"{name}.onnx"
    if compiled.is_file() and sha256(compiled.read_bytes()).hexdigest() == expected:
        continue
    compiled.parent.mkdir(parents=True, exist_ok=True)
    source = target / "assets/pro-graphs" / f"{name}.mnn"
    with TemporaryDirectory(dir=parent) as temp:
        output = Path(temp) / compiled.name
        subprocess.run([sys.executable, str(compiler), str(source), str(output), "--graph", name], check=True)
        if sha256(output.read_bytes()).hexdigest() != expected:
            raise RuntimeError(f"Converted {name} graph differs from the verified Rust model")
        output.replace(compiled)

if not args.prepare_only:
    subprocess.run([str(project / "gradlew"), "-Ppdfcraft.abis=arm64-v8a", ":app:assembleDebug"],
                   cwd=project, check=True)
