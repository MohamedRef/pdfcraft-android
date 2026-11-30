# Android engine v0.23.0

The mobile workspace moves from the desktop v0.22.0 release to v0.23.0 at
`1a9af03b0756077909455741bfb8534655007cce` (tagged 2026-11-30). Its shared PDF crates and Hayro
sources come from `storytold/craft-libs` at `0a6e42b80bfd586aee6ee1144aa98cf1ea37a844`, which is
now also the Hayro PostScript revision. Every craft-libs dependency of the workspace is pinned to
that one revision, as upstream pins it.

## What changed upstream that reaches Android

- **Renderer and writer: no code change.** Between the two craft-libs revisions, `hayro`,
  `hayro-interpret`, `hayro-syntax` and `hayro-cmap` are identical, `hayro-jbig2` is reformatted
  only, and `craft-pdf` gains PDF export settings (`settings`) plus documentation. So this update
  does not change how pages are drawn, how fast files open, or how saves are written.
- **Text extraction** (`crates/render/src/text`): a glyph that a later pass draws again at the same
  place (fake bold, overprinted numbers) is kept once; word gaps beside sub- and superscripts,
  combining marks, halfwidth Hangul and in Chinese and Japanese text are measured as upstream now
  measures them. The Android viewer's page text (search, copy, text selection, text markups) comes
  from this code.
- **Page boxes** (`crates/model`): degenerate or overflowing page boxes and a non-finite
  `/UserUnit` are refused or clipped instead of producing empty or huge pages.
- **Suggested outline** (`crates/engine/src/suggest_outline.rs`, `pdfcraft_a11y::heading_levels`):
  a bookmark tree inferred from how the text looks, or from the document's tags. The app uses it
  in the existing "Create contents from headings" screen (Bookmarks, from text styles) as a manual
  **Suggest headings** button, as the owner asked: it never runs on its own, shows the page being
  read with Cancel, lists the headings indented by level with their page, all ticked, and adds
  only the ticked ones, nested as suggested, after the existing bookmarks (one undo step). A left
  out heading lifts its sub-headings one level instead of dropping them.
- Smaller engine fixes: form flatten removes `/CO` and `/SigFlags` correctly, signatures of a
  signed XFA form are validated against the file as read (#2759 upstream), glyphless OCR text gets
  a visible font when edited, inserted attachments keep their name-tree key encoding, image
  arrange and crop refuse no-op changes, redaction refusals name their page.
- Desktop-only work (egui UI, print marks UI, Wayland pinch, XFA layout) is outside the Android
  workspace or unused by the app.

## Method

Per-file three-way merge for every file under the selected `crates/` and `vendor/` paths: base
v0.22.0 (and craft-libs `9eb02be8`, PostScript `e7873217`), ours the Android tree, theirs v0.23.0
(craft-libs `0a6e42b8`). Files Android had not changed take v0.23.0; files upstream had not
changed keep the Android version; the rest were merged with `git merge-file`. 152 files were taken,
36 merged, 8 removed with upstream; 11 merges conflicted and were resolved by hand.

## Android adaptations added in this sync

Each is recorded in `android-engine-provenance-lock.json`:

- `crates/automation`: crash-safe writes use `craft-atomic` directly instead of the `craft`
  facade, which would have brought desktop theme, i18n (ICU) and egui colour crates into the APK.
- `vendor/craft-pdf/Cargo.toml`: `thiserror` and `serde` are plain dependencies, since `vendor/`
  is outside the workspace and cannot inherit workspace dependencies.
- `crates/engine/src/open.rs`, `history.rs`: the file-as-read record for signed XFA forms holds
  the shared `PdfBytes` source and passes through the Android open prework (#212).
- `crates/engine/src/session/files.rs`, `crates/automation/src/printing.rs`: printer marks and the
  Android print progress and stop (#634) share one function.
- `crates/engine/src/text_style_bookmarks.rs`: upstream's whole-document line reader is built from
  the Android page-by-page reader, so the bookmarks action keeps its progress and stop (#652, #723).
- `crates/automation/src/documents.rs`: open warnings from form scripts sit beside the Android
  open timings; the in-place save keeps the Android traced publish (#595) with upstream's "save a
  copy with Save As" hint when the file cannot be replaced.

## Checks

- `scripts/verify_android_engine_source.py`: passes (exact upstream files and reviewed
  adaptations listed there).
- The Rust suites CI runs, on the host: see the pull request.
- Differential page text, v0.22.0 engine against v0.23.0 engine, below.

### Differential page text

A scratch tool (not committed) read the text layer the Android viewer uses (`PageRenderer`,
`RequestKind::Text`, as `MobileSession::page_text` does) from the first 30 pages of 1,111 PDFs:
the pdf.js test corpus (`mozilla/pdf.js` `test/pdfs`, files up to 3 MB), the repository's own PDFs
and the #236 page. The same tool was built from `main` (engine v0.22.0) and from this branch, on
the same host (x86_64 Linux, release build).

- 2,700 pages read; 2,678 give exactly the same text and glyph count, 22 pages (18 files) differ.
  No file failed to open or panicked in either build.
- Time to extract the text of all 2,700 pages: 24.8 s before, 24.7 s after (no measurable change).
- What differs, read page by page:
  - Duplicates removed (19 pages): words drawn twice at the same place now read once, for example
    `org  a nisme` → `organisme`, `com plète` → `complète`, `globalCompositeO peration` →
    `globalCompositeOperation`, a doubled `3` in a table, dotted leaders without stray gaps.
  - Word gaps moved (a few pages): a space added between symbols and letters in Thai maths text
    and after bullets (`•111` → `• 111`); a space lost in some synthetic pdf.js performance files
    (`Puhonk alofi` → `Puhonkalofi`) and in one form (`This This agreement` →
    `This Thisagreement`).
  - One synthetic performance file with transformed text lists two blocks of lines in another
    order; the text itself is the same.
- Outside text, nothing the viewer draws changed: the renderer sources are identical.

## Not verified

Nothing in this sync has run on a phone. Before calling it good on a device: open timings on the
large test book against the previous build, search and text selection on a few real books, S Pen
ink and eraser, SAF write-back and an install-over upgrade.
