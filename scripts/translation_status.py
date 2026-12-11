#!/usr/bin/env python3
"""How complete each interface language is, and which keys are missing.

Usage, from the repository root:
    python3 scripts/translation_status.py            # a table of every language
    python3 scripts/translation_status.py fr         # also the keys values-fr still needs

English (res/values) is the source. Strings marked translatable="false" are left out, the same
rule as TranslationCompletenessTest. See docs/TRANSLATING.md.
"""
import re
import sys
from pathlib import Path

RES = Path(__file__).resolve().parent.parent / "apps/pdfcraft-android/android/app/src/main/res"
ENTRY = re.compile(r'<(string|plurals) name="([^"]+)"([^>]*)>', re.S)
LANG = re.compile(r"values-([a-z]{2,3})(-r[A-Z]{2})?")


def keys(folder: Path) -> set[str]:
    found = set()
    for file in sorted(folder.glob("strings*.xml")) + sorted(folder.glob("scanner_captions.xml")):
        text = re.sub(r"<!--.*?-->", "", file.read_text(encoding="utf-8"), flags=re.S)
        found |= {m.group(2) for m in ENTRY.finditer(text) if 'translatable="false"' not in m.group(3)}
    return found


def main() -> int:
    english = keys(RES / "values")
    folders = sorted(f for f in RES.iterdir() if f.is_dir() and LANG.fullmatch(f.name) and any(f.glob("strings*.xml")))
    print(f"English (source): {len(english)} strings\n")
    print(f"{'folder':<16}{'done':>8}{'missing':>9}{'stale':>7}")
    for folder in folders:
        have = keys(folder)
        missing, stale = english - have, have - english
        done = 100 * (len(english) - len(missing)) / len(english)
        print(f"{folder.name:<16}{done:>7.1f}%{len(missing):>9}{len(stale):>7}")
    for wanted in sys.argv[1:]:
        folder = RES / (wanted if wanted.startswith("values-") else f"values-{wanted}")
        missing = sorted(english - (keys(folder) if folder.is_dir() else set()))
        print(f"\n{folder.name} still needs {len(missing)} keys:")
        for key in missing:
            print(f"  {key}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
