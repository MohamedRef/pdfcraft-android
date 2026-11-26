"""Prepare this checkout's optional ARM64 scan runtime and build its normal PDF Craft APK."""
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

# Build Radar's RTen/ONNX graph into debug assets only. The runtime folder retains the
# pinned MNN source graph for comparison; the public APK never sees the converted model.
compiled = target / "debug-assets/pro-graphs/radar.onnx"
expected_onnx = "fc469c350bf4736c884a691279517cb258c9aca86eadf8de0dcb9c6ec6d78d5f"
if not compiled.is_file() or sha256(compiled.read_bytes()).hexdigest() != expected_onnx:
    compiler = project.parents[2] / "tools/scan-models/compile_scan_graph.py"
    source = target / "assets/pro-graphs/radar.mnn"
    compiled.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=parent) as temp:
        output = Path(temp) / compiled.name
        subprocess.run([sys.executable, str(compiler), str(source), str(output), "--graph", "radar"], check=True)
        if sha256(output.read_bytes()).hexdigest() != expected_onnx:
            raise RuntimeError("Converted radar graph differs from the verified Rust model")
        output.replace(compiled)

if not args.prepare_only:
    subprocess.run([str(project / "gradlew"), "-Ppdfcraft.abis=arm64-v8a", ":app:assembleDebug"],
                   cwd=project, check=True)
