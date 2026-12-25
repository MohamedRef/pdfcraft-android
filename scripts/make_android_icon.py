#!/usr/bin/env python3
"""Renders the PdfCraft X launcher icon: the engraved lion in front of gold rays that make an X.

The lion is the one in assets/app-icon/pdfcraft.svg (MIT OR Apache-2.0), recoloured and moved; the rays
are drawn here. Everything the Android app and its store pages show comes from this script:

  assets/app-icon/pdfcraft-x.svg                      the whole tile, as a vector
  assets/app-icon/pdfcraft-x-512.png                  the tile in the app (drawable/ic_launcher_tile) and README
  fastlane/metadata/android/en-US/images/icon.png     the store icon (the same picture)
  drawable/ic_launcher_rays.xml                       the adaptive icon's background, all 108 dp of it
  drawable-nodpi/ic_launcher_lion.png                 its foreground, the lion alone
  drawable[-night]-nodpi/ic_launcher_monochrome.png   Android 13+ "Themed icons" (#1105)

Themed icons paint only the alpha of the monochrome layer, in a wallpaper colour, on a background the
launcher picks: a dark colour on light in light mode, the reverse in dark mode. So that the lion keeps
its look in both, light mode gets the engraving's lines and dark mode the lion with its lines cut out.
Both get the X, with a gap between it and the lion.

Needs python3 with cairosvg, numpy and Pillow:

  python3 scripts/make_android_icon.py
"""
import io
import math
import re
from pathlib import Path

import cairosvg
import numpy as np
from PIL import Image, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
MASTER = ROOT / "assets/app-icon/pdfcraft.svg"
APP_ICON = ROOT / "assets/app-icon"
RES = ROOT / "apps/pdfcraft-android/android/app/src/main/res"
STORE = ROOT / "fastlane/metadata/android/en-US/images/icon.png"

FIELD, THIN_RAY, GOLD, PAPER, INK = "#5F1025", "#8E2A33", "#F1BE4B", "#FFE9B0", "#2A0610"
LION = "translate(-14 26) scale(1.02)"  # in the 512 px tile
HUB = (290, 232)  # where the rays meet, behind the lion's brow
TILE, MARGIN = 512, 128  # a launcher shows 72 of an adaptive icon's 108 dp: the tile plus 128 px a side
FULL = TILE + 2 * MARGIN
OVERSAMPLE = 3


def master_path(svg: str, fill: str) -> str:
    paths = [p for p in re.findall(r"<path[^>]*/>", svg) if f'fill="{fill}"' in p]
    if len(paths) != 1:
        raise SystemExit(f"expected one {fill} path in {MASTER}, found {len(paths)}")
    return re.search(r' d="([^"]+)"', paths[0]).group(1)


def rays() -> list[tuple[str, str]]:
    """(colour, path) of each ray: thin ones all round, and wide gold ones along the X's four arms."""
    out, length = [], 900
    for i in range(48):
        angle = i * 7.5
        off = min(abs((angle - arm + 180) % 360 - 180) for arm in (45, 135, 225, 315))
        gold = off < 14
        half = 3.6 if gold else 0.9
        ends = [math.radians(angle + side * half) for side in (-1, 1)]
        points = [f"{HUB[0] + length * math.cos(a):.0f} {HUB[1] + length * math.sin(a):.0f}" for a in ends]
        out.append((GOLD if gold else THIN_RAY, f"M{HUB[0]} {HUB[1]}L{points[0]}L{points[1]}Z"))
    return out


def lion(paper: str, ink: str, paper_fill: str = PAPER, ink_fill: str = INK) -> str:
    return (
        f'<g transform="{LION}"><path fill="{paper_fill}" fill-rule="evenodd" d="{paper}"/>'
        f'<path fill="{ink_fill}" fill-rule="evenodd" d="{ink}"/></g>'
    )


def render(body: str, view: str, size: int) -> Image.Image:
    doc = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{view}" width="{size}" height="{size}">{body}</svg>'
    return Image.open(io.BytesIO(cairosvg.svg2png(bytestring=doc.encode()))).convert("RGBA")


def coverage(body: str) -> Image.Image:
    return render(body, f"0 0 {TILE} {TILE}", TILE * OVERSAMPLE).getchannel("A")


def write(path: Path, image: Image.Image) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)
    print(path.relative_to(ROOT), path.stat().st_size, "bytes")


def write_text(path: Path, text: str) -> None:
    path.write_text(text)
    print(path.relative_to(ROOT), path.stat().st_size, "bytes")


def main() -> None:
    svg = MASTER.read_text()
    paper, ink = master_path(svg, "#efe9dc"), master_path(svg, "#0b0b0c")

    ray_paths = "".join(f'<path fill="{c}" d="{d}"/>' for c, d in rays())
    tile = (
        '<defs><clipPath id="t"><rect width="512" height="512" rx="112"/></clipPath></defs>'
        f'<g clip-path="url(#t)"><rect width="512" height="512" fill="{FIELD}"/>{ray_paths}{lion(paper, ink)}</g>'
    )
    write_text(APP_ICON / "pdfcraft-x.svg", f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">{tile}</svg>\n')
    picture = render(tile, "0 0 512 512", TILE).quantize(96)
    write(APP_ICON / "pdfcraft-x-512.png", picture)
    write(STORE, picture)

    vector = "".join(f'    <path android:fillColor="{c}" android:pathData="{d}" />\n' for c, d in rays())
    write_text(
        RES / "drawable/ic_launcher_rays.xml",
        "<!-- Written by scripts/make_android_icon.py: the X of rays behind the launcher icon's lion. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n    android:height="108dp"\n'
        f'    android:viewportWidth="{FULL}"\n    android:viewportHeight="{FULL}">\n'
        f'    <path android:fillColor="{FIELD}" android:pathData="M0 0H{FULL}V{FULL}H0Z" />\n'
        f'  <group android:translateX="{MARGIN}" android:translateY="{MARGIN}">\n{vector}  </group>\n</vector>\n',
    )
    write(RES / "drawable-nodpi/ic_launcher_lion.png", render(lion(paper, ink), f"{-MARGIN} {-MARGIN} {FULL} {FULL}", FULL).quantize(64))

    arms = coverage("".join(f'<path d="{d}"/>' for c, d in rays() if c == GOLD))
    body = coverage(lion(paper, paper))
    lines = coverage(f'<g transform="{LION}"><path fill-rule="evenodd" d="{ink}"/></g>')
    around = body.filter(ImageFilter.MaxFilter(12 * OVERSAMPLE + 1))
    part = {k: np.asarray(v).astype(np.float64) / 255 for k, v in dict(arms=arms, body=body, lines=lines, around=around).items()}
    cross = part["arms"] * (1 - part["around"])
    corner = coverage('<rect width="512" height="512" rx="112"/>')
    for folder, alpha in (("drawable-nodpi", part["lines"] + cross), ("drawable-night-nodpi", part["body"] - part["lines"] + cross)):
        alpha = np.clip(alpha, 0, 1) * np.asarray(corner) / 255
        mask = Image.fromarray(np.round(alpha * 255).astype(np.uint8)).resize((TILE, TILE), Image.LANCZOS)
        write(RES / folder / "ic_launcher_monochrome.png", Image.merge("LA", (Image.new("L", mask.size, 255), mask)))


if __name__ == "__main__":
    main()
