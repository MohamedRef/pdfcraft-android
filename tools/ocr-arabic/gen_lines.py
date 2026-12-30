"""Made-up lines of Arabic text and numbers, drawn in open fonts, to train the Arabic model on.

Usage: WORK=<folder> python3 gen_lines.py gt|ev <lines per file> [set number] [files per font]
`gt` is for training, `ev` for checking in fonts that training never sees. See README.md.
"""

import concurrent.futures
import os
import random
import re
import subprocess
import sys

WORK = os.path.abspath(os.environ.get("WORK", "work"))
KIND, PER_FILE = sys.argv[1], int(sys.argv[2])
SET = int(sys.argv[3]) if len(sys.argv) > 3 else 0
# sets from 2 on are for the last round: more numbers, and no lines too small to tell digits apart
CLEAR = SET >= 2
# set 3 is numbers and dates alone, printed with wide spaces between the digits as cards have them
WIDE = SET == 3
FILES = int(sys.argv[4]) if len(sys.argv) > 4 else 1

HELD_OUT = ("Almarai", "Cairo", "Markazi")
SKIPPED = ("Thin", "Ultra-Light", "Heavy", "Ultra-Bold", "Vibes", "Jomhuria", "Semi-Bold", "Medium")
CHECK_FONTS = ["Almarai", "Cairo", "Cairo Bold", "Markazi Text"]
CHECK_FONTS += [f"Kacst{name} Medium" for name in ("Book", "Naskh", "Office", "Letter")]
ARABIC_DIGITS = str.maketrans("0123456789", "٠١٢٣٤٥٦٧٨٩")


def read(path):
    with open(os.path.join(WORK, path), encoding="utf-8") as f:
        return [line.strip() for line in f if line.strip()]


# the most used words come first in the list
WORDS = [w for w in read("ld/ara/ara.wordlist") if re.fullmatch("[\u0621-\u064a]+", w)]
SENTENCES = read("ld/ara/ara.training_text")


def number(r):
    def d(n):
        return "".join(r.choice("0123456789") for _ in range(n))

    kinds = [
        lambda: d(r.randint(1, 4)),
        lambda: d(r.randint(5, 14)),
        lambda: f"{r.randint(1, 31)}/{r.randint(1, 12)}/{r.randint(1900, 2035)}",
        lambda: f"{r.randint(1900, 2035)}/{r.randint(1, 12):02}/{r.randint(1, 31):02}",
        lambda: f"{d(2)}-{d(2)}-{d(4)}",
        lambda: f"{r.randint(1, 999)},{d(3)}",
        lambda: f"{r.randint(1, 999)}.{d(2)}",
        lambda: f"{r.randint(1, 23)}:{d(2)}",
        lambda: d(r.randint(1, 2)) + "%",
        lambda: f"({d(r.randint(1, 4))})",
        lambda: f"{d(3)} {d(4)} {d(4)}",
        lambda: d(1),
    ]
    return r.choice(kinds)()


def wide_number(r):
    def d(n):
        return "".join(r.choice("0123456789") for _ in range(n))

    year, month, day = r.randint(1950, 2045), r.randint(1, 12), r.randint(1, 31)
    text = r.choice([d(r.randint(3, 7)), d(r.randint(8, 14)), f"{year}/{month:02}/{day:02}", f"{year}/{month}/{day}"])
    return text.translate(ARABIC_DIGITS) if r.random() < 0.85 else text


def line(r):
    if WIDE:
        return wide_number(r)
    kind = r.random()
    if kind < 0.12:
        return r.choice(SENTENCES)[:70]
    share = 0 if kind < (0.25 if CLEAR else 0.38) else r.choice([0.3, 0.4, 0.5] if CLEAR else [0.2, 0.4, 0.4, 0.8])
    arabic = r.random() < 0.72
    out = []
    for _ in range(r.randint(3, 8)):
        if r.random() < share:
            n = number(r)
            out.append(n.translate(ARABIC_DIGITS) if arabic else n)
        else:
            word = r.choice(WORDS[:20000]) if r.random() < 0.7 else r.choice(WORDS)
            out.append(word + (r.choice("،.:؛؟") if r.random() < 0.12 else ""))
    return " ".join(out)


def backwards(base):
    """Whether text2image wrote a page's letters in reading order: it stores Arabic as it is seen,
    but not on a page with more numbers than letters. Trained on, such pages undo the others."""
    with open(base + ".box", encoding="utf-8") as f:
        boxes = "".join(box.split(" ")[0] or " " for box in f).replace("\t", " ")
    with open(base + ".txt", encoding="utf-8") as f:
        words = re.findall("[\u0621-\u064a]{4,}", f.read())
    return sum(w in boxes for w in words) > sum(w[::-1] in boxes for w in words)


def make(job):
    i, font = job
    r = random.Random(f"{KIND}{i}{font}{SET}")
    base = os.path.join(WORK, KIND, f"{SET}_{i}_{font.replace(' ', '_')}")
    with open(base + ".txt", "w", encoding="utf-8") as f:
        f.write("\n".join(line(r) for _ in range(PER_FILE)) + "\n")
    cache = os.path.join(WORK, f"fontconfig{os.getpid()}")
    os.makedirs(cache, exist_ok=True)
    draw = [
        "text2image",
        f"--text={base}.txt",
        f"--outputbase={base}",
        f"--font={font}",
        f"--fonts_dir={WORK}/fonts",
        f"--fontconfig_tmpdir={cache}",
        "--max_pages=0",
        "--strip_unrenderable_words=true",
        "--leading=48",
        "--xsize=2550",
        "--ysize=3300",
        "--margin=100",
        f"--resolution={r.choice([200, 300, 300, 400] if CLEAR else [150, 200, 300, 300, 400])}",
        f"--ptsize={r.choice([11, 12, 14] if CLEAR else [9, 11, 12, 14])}",
        f"--exposure={r.choice([-1, 0, 0, 1])}",
        f"--char_spacing={r.choice([0.1, 0.2, 0.3, 0.45] if WIDE else [0, 0, 0, 0.02])}",
        "--writing_mode=horizontal",
    ]
    drawn = subprocess.run(draw, capture_output=True, text=True)
    if not os.path.exists(base + ".tif"):
        return font, drawn.stderr[-200:]
    if not WIDE and backwards(base):
        os.remove(base + ".tif")
        return font, "stored backwards"
    one_thread = {**os.environ, "OMP_THREAD_LIMIT": "1"}
    cut = ["tesseract", base + ".tif", base, "--psm", "6", "lstm.train"]
    lines = subprocess.run(cut, capture_output=True, text=True, env=one_thread)
    os.remove(base + ".tif")
    return font, "" if os.path.exists(base + ".lstmf") else lines.stderr[-200:]


def main():
    fonts = CHECK_FONTS
    if KIND == "gt":
        fonts = [f for f in read("fonts.txt") if not f.startswith(HELD_OUT) and not any(s in f for s in SKIPPED)]
    os.makedirs(os.path.join(WORK, KIND), exist_ok=True)
    jobs = [(i, f) for f in fonts for i in range(FILES)]
    with concurrent.futures.ProcessPoolExecutor() as pool:
        for font, problem in pool.map(make, jobs):
            if problem:
                print("not made:", font, problem)
    print(len(jobs), "files")


if __name__ == "__main__":
    main()
