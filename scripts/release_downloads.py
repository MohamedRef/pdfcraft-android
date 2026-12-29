#!/usr/bin/env python3
"""The "Downloads" table at the top of every PdfCraft release's notes.

    python3 scripts/release_downloads.py REPO TAG VERSION BUILD64 BUILD32 DIST > downloads.md

android-update.yml (publish-release) runs it and puts its output right under the notes' title,
the way RustDesk's release pages open with one table of every platform's files. PdfCraft has one
platform, Android, so the table has one row per processor: ARM64 (main) and the experimental
32-bit ARM build (#1090). Each row links its APK and its .sha256, and names its build number.
A last row links the app's F-Droid page, which gets the same signed ARM64 APK a few days later.

It fails when a file it links is missing from DIST, so the table never links a file the release
does not have. The asset names stay as they are: updaters before #1090 look for the exact name
pdfcraft-android-<version>.apk.

The app's update window reads only New features, Fixes, Improvements and Known limits
(UpdatePanel.kt updateNoteSections), so a Downloads section never shows there.
"""
import pathlib
import sys

FDROID = "https://f-droid.org/packages/io.github.mohamedref.pdfcraft/"


def rows(version: str, build64: str, build32: str) -> list[tuple[str, str, str, str]]:
    """(processor, file, build, who it is for) for each APK, main first."""
    return [
        ("ARM64 (arm64-v8a)", f"pdfcraft-android-{version}.apk", build64,
         "**Recommended.** Almost every Android phone and tablet"),
        ("32-bit ARM (armeabi-v7a)", f"pdfcraft-android-{version}-armeabi-v7a.apk", build32,
         "Experimental. Only for phones that can't install the ARM64 APK"),
    ]


def downloads(repo: str, tag: str, version: str, build64: str, build32: str) -> str:
    base = f"https://github.com/{repo}/releases/download/{tag}/"
    lines = [
        "## Downloads",
        "",
        "| Platform | Processor | Download | Checksum | Build | Who it is for |",
        "|---|---|---|---|---|---|",
    ]
    for processor, name, build, who in rows(version, build64, build32):
        lines.append(f"| Android 10+ | {processor} | [{name}]({base}{name}) | "
                     f"[SHA-256]({base}{name}.sha256) | {version} ({build}) | {who} |")
    lines.append(f"| Android 10+ | ARM64 (arm64-v8a) | [F-Droid]({FDROID}) | Checked by F-Droid | "
                 "A few days after GitHub | The same signed app, with updates through F-Droid |")
    lines += [
        "",
        "Not sure which? Take the ARM64 APK. If Android says the app isn't compatible with the "
        "phone, take the 32-bit one. If you installed PdfCraft from a store, update it there.",
    ]
    return "\n".join(lines) + "\n"


def missing(dist: str, version: str) -> list[str]:
    folder = pathlib.Path(dist)
    names = [n for _, apk, _, _ in rows(version, "", "") for n in (apk, apk + ".sha256")]
    return [n for n in names if not (folder / n).is_file()]


def main() -> None:
    if len(sys.argv) != 7:
        sys.exit("usage: release_downloads.py REPO TAG VERSION BUILD64 BUILD32 DIST")
    repo, tag, version, build64, build32, dist = sys.argv[1:]
    gone = missing(dist, version)
    if gone:
        sys.exit(f"download table links files that are not in {dist}: {', '.join(gone)}")
    sys.stdout.write(downloads(repo, tag, version, build64, build32))


if __name__ == "__main__":
    main()
