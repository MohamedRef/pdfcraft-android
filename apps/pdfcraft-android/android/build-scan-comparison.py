"""Prepare this checkout's optional ARM64 scan runtime and build its normal PDF Craft APK."""
import argparse
from hashlib import sha256
from pathlib import Path
import subprocess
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

if not args.prepare_only:
    subprocess.run([str(project / "gradlew"), "-Ppdfcraft.abis=arm64-v8a", ":app:assembleDebug"],
                   cwd=project, check=True)
