#!/usr/bin/env python3
"""Renders the Android themed-icon (monochrome) layer from the master app icon (#1105).

Android 13+ "Themed icons" paints only the alpha of the adaptive icon's <monochrome> layer, in a
wallpaper colour, on a background the launcher picks. Light mode paints a dark colour on a light
background, dark mode the reverse. So that the lion keeps its look in both (light paper, dark
engraving), two layers are rendered from assets/app-icon/pdfcraft.svg:

  drawable-nodpi/ic_launcher_monochrome.png        the engraving lines (ink), drawn dark in light mode
  drawable-night-nodpi/ic_launcher_monochrome.png  the lion (paper) with the lines cut out, drawn light in dark mode

Neither has the red field. Both are the full 512 px tile, which ic_launcher.xml insets like the
foreground. Needs python3 with cairosvg, numpy and Pillow:

  python3 scripts/make_android_monochrome_icon.py
"""
import io
import re
from pathlib import Path

import cairosvg
import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
MASTER = ROOT / "assets/app-icon/pdfcraft.svg"
RES = ROOT / "apps/pdfcraft-android/android/app/src/main/res"
SIZE = 512
OVERSAMPLE = 4
PAPER = "#efe9dc"
INK = "#0b0b0c"


def coverage(svg: str, fill: str) -> np.ndarray:
    paths = [p for p in re.findall(r"<path[^>]*/>", svg) if f'fill="{fill}"' in p]
    if len(paths) != 1:
        raise SystemExit(f"expected one {fill} path in {MASTER}, found {len(paths)}")
    n = SIZE * OVERSAMPLE
    # the master's clip (a 512 px rounded square, rx 112) is kept so the layer matches the tile
    doc = (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" width="{n}" height="{n}">'
        '<defs><clipPath id="t"><rect width="512" height="512" rx="112"/></clipPath></defs>'
        f'<g clip-path="url(#t)">{paths[0]}</g></svg>'
    )
    png = cairosvg.svg2png(bytestring=doc.encode())
    return np.asarray(Image.open(io.BytesIO(png)).convert("RGBA"))[..., 3].astype(np.float64) / 255


def save(alpha: np.ndarray, out: Path) -> None:
    img = Image.fromarray(np.round(np.clip(alpha, 0, 1) * 255).astype(np.uint8), "L")
    img = img.resize((SIZE, SIZE), Image.LANCZOS)
    white = Image.new("L", img.size, 255)
    out.parent.mkdir(parents=True, exist_ok=True)
    Image.merge("LA", (white, img)).save(out, optimize=True)
    print(out.relative_to(ROOT), out.stat().st_size, "bytes")


def main() -> None:
    svg = MASTER.read_text()
    paper = coverage(svg, PAPER)
    ink = coverage(svg, INK)
    save(ink, RES / "drawable-nodpi/ic_launcher_monochrome.png")
    save(paper - ink, RES / "drawable-night-nodpi/ic_launcher_monochrome.png")


if __name__ == "__main__":
    main()
