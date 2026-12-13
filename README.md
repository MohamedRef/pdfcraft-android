<p align="center">
  <img src="assets/app-icon/pdfcraft-1024.png" alt="PdfCraft's app icon" width="128">
</p>

<h1 align="center">PdfCraft for Android</h1>

<p align="center">
  <b>An unofficial, independent fork of <a href="https://github.com/bearcraft-studios/pdfcraft-android">PdfCraft Android</a>: a native, open-source PDF reader, pen annotator, editor and document scanner, built on the Rust engine of the desktop <a href="https://github.com/storytold/pdfcraft">PdfCraft</a>, with a Kotlin/Jetpack Compose UI.</b><br>
  Not affiliated with or endorsed by the ArtCraft Team. Many credits to the original authors, <a href="https://github.com/storytold">storytold</a> and the PdfCraft Android maintainers.
</p>

<p align="center">
  <a href="https://github.com/MohamedRef/pdfcraft-android/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="60"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MohamedRef/pdfcraft-android"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="60"></a>
  <br><sub>Installed as <b>PdfCraft Custom</b>. Signed with this fork's own key, so upstream or F-Droid builds cannot update it. Settings › About › Check for updates installs new releases after checking each APK.</sub>
</p>

<p align="center">
  <img alt="Rust engine" src="https://img.shields.io/badge/engine-Rust-lightblue?style=flat&logo=rust&logoColor=white">
  <img alt="Kotlin and Jetpack Compose" src="https://img.shields.io/badge/UI-Kotlin%20%C2%B7%20Jetpack%20Compose-blue?style=flat">
  <img alt="Minimum: Android 10 (API 29)" src="https://img.shields.io/badge/min-Android%2010%20%28API%2029%29-blue?style=flat">
  <img alt="Target: Android 16 (API 36)" src="https://img.shields.io/badge/target-Android%2016%20%28API%2036%29-blue?style=flat">
  <img alt="License: MIT OR Apache-2.0" src="https://img.shields.io/badge/license-MIT%20OR%20Apache--2.0-blue?style=flat">
  <img alt="Status: stable" src="https://img.shields.io/badge/status-stable-lightblue?style=flat">
</p>

<p align="center">
  <a href="#pens">Pens</a> ·
  <a href="#reading">Reading</a> ·
  <a href="#navigate-long-documents">Navigate</a> ·
  <a href="#comments">Comments</a> ·
  <a href="#forms--fill--sign">Forms &amp; Fill &amp; Sign</a> ·
  <a href="#document-scanner">Scanner</a> ·
  <a href="#tablet-layout">Tablet</a> ·
  <a href="#right-to-left-languages">Right-to-left</a> ·
  <a href="#large-pdfs">Large PDFs</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#planned-features">Planned features</a> ·
  <a href="#building-instructions">Building</a> ·
  <a href="#translating">Translating</a>
</p>

<br>

<p align="center">
  <img src="docs/images/readme/viewer.png" alt="A PDF open on its cover, with the top bar and the quick toolbar: Edit PDF, Comment, Highlight, Draw, Fill & Sign, Export and More tools" width="400">
  <br>
  <sub>A 13-page specimen PDF open on its cover. Everything runs on the device: no account, no ads, no analytics, no Google Play services.</sub>
</p>

<br>

## Pens

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/pens.gif" alt="Writing on a PDF page: a highlighted line, handwriting, a circled word, an arrow and an underline appear stroke by stroke" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/pens-bar.png" alt="The Draw bar with six standing pens, eraser, lasso, colour, settings, shapes and guides, over a page with handwriting" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Highlight, handwriting, a circle, an arrow and an underline</sub></td>
<td align="center" width="50%"><sub>Six pens, eraser, lasso, shapes and guides</sub></td>
</tr>
</table>

<br>

## Reading

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/reading-mode.png" alt="Reading Mode: the foreword reflowed in large type to the width of the screen" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/night-mode.png" alt="Night Mode: the Scripts of the World page as light text on black" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Reading Mode: text reflowed to the screen</sub></td>
<td align="center" width="50%"><sub>Night Mode, from View settings</sub></td>
</tr>
</table>

<br>

## Navigate long documents

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/pages.png" alt="The Pages grid: page thumbnails in two columns, with Edit PDF, Crop pages and Split in the bar" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/pages-drag.gif" alt="Organize pages: pages 5 and 6 are selected, held and dragged together as a small stack with a count badge; a blue drop line follows the finger and the two pages land after page 1" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Pages: every page at a glance</sub></td>
<td align="center" width="50%"><sub>Drag several selected pages at once, with a drop line that shows where they land</sub></td>
</tr>
</table>

<p align="center"><sub>Contents from the outline or suggested from headings, and bookmarks of your own.</sub></p>

<br>

## Comments

<p align="center">
  <img src="docs/images/readme/comment-panel.png" alt="The Review and Markup page with a sticky note selected and its comment thread below: 1 of 11, two comments and a Reply box" width="400">
  <br>
  <sub>Highlights, notes, shapes and ink, with threads and replies. All saved as standard PDF annotations.</sub>
</p>

<br>

## Forms & Fill & Sign

<p align="center">
  <img src="docs/images/readme/fill-sign.png" alt="Fill and Sign on an interactive form: filled fields, ticked boxes and a cursive signature placed in the signature field" width="400">
  <br>
  <sub>Form filling, a drawn signature, and digital signatures with a .p12 / .pfx ID.</sub>
</p>

<br>

## Document scanner

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/scanner.gif" alt="A photo of a page on a table, the page found by the scanner, then the straightened page in Original, Pro Scan, Color Boost, Remove Shadows and B&W" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/scanner-crop.png" alt="Crop: a photo of a page on a wooden table, with the page's four corners found and handles to adjust them" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>From photo to clean page</sub></td>
<td align="center" width="50%"><sub>Page edges found automatically</sub></td>
</tr>
</table>

<br>

<p align="center">
  <img src="docs/images/readme/scanner-before-after.png" alt="Left: a photo of a printed page on a wooden table, lit unevenly. Right: the same page straightened, with white paper and dark print (Pro Scan)" width="820">
  <br>
  <sub>A photo and its Pro Scan page, made by the app's own scanner code and models, on the device.</sub>
</p>

<br>

## Tablet layout

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/tablet-home.png" alt="Tablet Home: navigation rail, tools, Continue reading and Recent, with a preview of the selected PDF and an Open button" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/tablet-pen-case.png" alt="A document on a tablet with the floating pen case: pens, highlighter, eraser, lasso and text markup tools" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Home with a file preview</sub></td>
<td align="center" width="50%"><sub>Floating pen case</sub></td>
</tr>
</table>

<br>

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/tablet-file-panel.png" alt="File actions in a side panel: category, Edit PDF, Read aloud, Export, Compress, Share and more" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/tablet-home-dark-arabic.png" alt="Tablet Home in Arabic and dark mode, mirrored right to left" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>File actions in a side panel</sub></td>
<td align="center" width="50%"><sub>Right to left (Arabic) and dark mode</sub></td>
</tr>
</table>

<br>

## Right-to-left languages

<p align="center">
  <img src="docs/images/readme/arabic.gif" alt="The app in Arabic, mirrored right to left: Home, Tools, the Scanner tab, a PDF open and the Draw bar" width="400">
  <br>
  <sub>The whole interface mirrors for right-to-left languages: screens, toolbars, menus and the Draw bar. Arabic ships today, fully translated.<br>Hebrew, Persian, Urdu and other right-to-left languages get the same layout as soon as they are translated (<a href="#translating">how to add one</a>).</sub>
</p>

<br>

## Large PDFs

Times from the app's own diagnostics log, on a phone, with a 352 MB, 869-page book that holds about 28,000 links. The file is opened where it is stored, with no copy.

| On the phone | Time |
|---|--:|
| Open the file in place | 11–17 ms |
| First page on screen, reopening the book | 0.17–0.36 s |
| First page on screen, first open | 0.52 s |
| Ready to edit | 1.4–2.0 s |
| Slowest page to draw | 0.32–0.47 s |
| Finish a drawing session of 20 pen strokes | 1.8 s |
| Save after drawing, back into the same file | 1.4–1.6 s |
| Native memory while reading | 226 MB at most |

<sub>From diagnostics logs attached to [#211](https://github.com/MohamedRef/pdfcraft-android/issues/211), [#212](https://github.com/MohamedRef/pdfcraft-android/issues/212), [#236](https://github.com/MohamedRef/pdfcraft-android/issues/236) and [#595](https://github.com/MohamedRef/pdfcraft-android/issues/595). Times depend on the phone and the file.</sub>

The same work timed on a computer (4-core Linux, release build) with a 331 MB, 869-page book holding 27,808 links: open and show the first page in **0.47 s**, add 20 pen strokes in **0.50 s**, save in **0.67 s**. The script is [`examples/bench_open_save.rs`](apps/pdfcraft-android/examples/bench_open_save.rs).

<br>

## Architecture

<p align="center">
  <img src="docs/images/architecture.png" alt="Architecture diagram: the Android app calls the Rust engine through the UniFFI bridge; the engine handles rendering, parsing, editing, forms, annotations, signatures and office export" width="820">
  <br>
  <sub>A Kotlin / Jetpack Compose app on the Rust engine, joined by UniFFI 0.32 bindings. Engine changes are recorded in <a href="docs/android-engine-provenance-lock.json">the provenance lock</a>.</sub>
</p>

<br>

## Planned features

| Area | Status |
|---|---|
| Open PDFs in place from files and other apps, and save back into the same file; a copy for files shared from chat apps, with Save to Downloads | ✅ |
| Pens: six pens with stylus pressure and hover, an oval nib that follows the pen's lean, Tip and Steady lines, three favourite pens, lasso, shapes and guides | ✅ |
| Reading: continuous and single page, Reading Mode, [Continuous reading](docs/ANDROID_READING.md), Night Mode, find, Find and Replace, links, attachments, tabs, Read aloud | ✅ |
| Navigation: Pages, the outline, Suggest headings, bookmarks of your own | ✅ |
| Comments: highlight, underline, strikethrough, notes, voice comments, text boxes; the Comment List and threads | ✅ |
| Forms, Fill & Sign, digital signatures with a .p12 / .pfx ID | ✅ |
| Edit PDF: edit text, add text and images, move, resize and turn pictures; organize, rotate, crop, insert and extract pages | ✅ |
| Compress, combine, set password, create PDFs; export to Word, RTF, Excel, PowerPoint, JPEG and PNG | ✅ |
| Recognize text | ✅ Latin script in documents; English in the scanner, other languages from an imported Tesseract file |
| Document scanner: live page tracking, trained corner finder, curved-page flattening, finger removal, looks, Markup, page grid, folders, optional sync | ✅ |
| Tablet layout: three columns, file preview, floating pen case, side panels, resizable columns | ✅ |
| Diagnostics log of open, render and save timings, exportable from Settings | ✅ |
| In-app updates that check each APK's SHA-256 and signing certificate | ✅ |
| A 32-bit ARM (armeabi-v7a) APK | 🚧 |
| Translations: English, Arabic and Spanish ✅ · other languages ⬜ ([how](#translating)) | ✅ |
| AI assistant, cloud storage, accounts | 🚫 a local, private app |

<sub>✅ works today · 🚧 in progress · ⬜ not started · 🚫 not planned</sub>

<br>

## Building Instructions
*One Gradle command builds the whole app: it compiles the Rust engine with [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) and generates the Kotlin bindings.*

* Clone this repository
* Make sure you have at least 3 GB of free disk space
* Text-recognition models (12 MB, CC-BY-SA-4.0) are in `assets/models/`; `apps/pdfcraft-android/fetch-models.sh` downloads them again if needed
* Enter `apps/pdfcraft-android/android` and run `./gradlew assembleRelease`, or open that folder in Android Studio and press Run

Build time dependencies:

<details>
  <summary>required tools</summary>

  ```
      rustup (it installs the Rust release and Android targets rust-toolchain.toml names)
      cargo install cargo-ndk --version 4.1.2 --locked
      Android SDK (API 37) and NDK 29.0.14206865
      JDK 17 or newer
  ```
</details>

<br>

## Translating

The app is in English, Arabic and Spanish today, and **new languages are welcome**. All of the text is in [`apps/pdfcraft-android/android/app/src/main/res/values/`](apps/pdfcraft-android/android/app/src/main/res/values/). To add a language:

* copy the `strings*.xml` files to a `values-<language>` folder beside it: `values-fr` for French, `values-pt-rBR` for Brazilian Portuguese
* translate the text between the tags; keep each `name`, the placeholders (`%1$s`, `%2$d`, which you may move) and escapes such as `\'`
* check it with `python3 scripts/translation_status.py`
* open a pull request; a partial translation is welcome as a draft

The new language then appears in Settings › App › Language by itself. The full guide is [docs/TRANSLATING.md](docs/TRANSLATING.md).

<br>

## About this project

PdfCraft for Android is a **personal, independent project**. It is an unofficial fork of [PdfCraft Android](https://github.com/bearcraft-studios/pdfcraft-android), and its PDF engine comes from the desktop [PdfCraft](https://github.com/storytold/pdfcraft). It is developed separately from both, is not affiliated with or endorsed by the ArtCraft Team or the upstream maintainers, and its builds are not official PdfCraft releases. Many thanks to the upstream authors for the engine and the original app.

The project is open to development and **contributions are welcome**:

- **Bugs and ideas:** open an [issue](https://github.com/MohamedRef/pdfcraft-android/issues). A diagnostics log (Settings › About › Diagnostics › Share) makes a bug much easier to fix.
- **Code:** read [AGENTS.md](AGENTS.md) first, then open a pull request. Titles follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`…), and every check must pass before merge.
- **Translations:** see [Translating](#translating).

<br>

## License

The code is under [MIT](LICENSE-MIT) OR [Apache-2.0](LICENSE-APACHE), at your option. Third-party code, fonts and models listed in [ATTRIBUTION.md](ATTRIBUTION.md) and [NOTICE](NOTICE) keep their own licences, and the upstream brand assets are not covered by these licences.

<br>

<p align="center">
  <b>A ⭐ on GitHub helps other people find PdfCraft for Android.</b>
</p>
