<p align="center">
  <img src="assets/app-icon/pdfcraft-1024.png" alt="PdfCraft's app icon" width="112">
</p>

<h1 align="center">PdfCraft for Android</h1>

<p align="center">
  <b>Unofficial build.</b> An independent fork of <a href="https://github.com/bearcraft-studios/pdfcraft-android">PdfCraft Android</a>, with its PDF engine from the upstream desktop <a href="https://github.com/storytold/pdfcraft">PdfCraft</a>.<br>
  Not affiliated with or endorsed by the ArtCraft Team.
</p>

<p align="center">
  <b>A fast, private PDF reader, pen annotator, editor and document scanner for Android.</b><br>
  Built on a native Rust PDF engine. Works offline, with no account, no ads, no analytics and no Google Play services.
</p>

<p align="center">
  <a href="https://github.com/MohamedRef/pdfcraft-android/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="60"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MohamedRef/pdfcraft-android"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="60"></a>
</p>

<p align="center">
  <a href="https://github.com/MohamedRef/pdfcraft-android/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/MohamedRef/pdfcraft-android?label=release&color=2b6cb0"></a>
  <a href="https://github.com/MohamedRef/pdfcraft-android/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/MohamedRef/pdfcraft-android/total?color=2b6cb0"></a>
  <a href="https://github.com/MohamedRef/pdfcraft-android/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/MohamedRef/pdfcraft-android?style=flat&color=2b6cb0"></a>
  <img alt="Android 10 and newer" src="https://img.shields.io/badge/Android-10%2B-3ddc84?logo=android&logoColor=white">
  <img alt="Rust engine" src="https://img.shields.io/badge/engine-Rust-b7410e?logo=rust&logoColor=white">
  <img alt="License: MIT OR Apache-2.0" src="https://img.shields.io/badge/license-MIT%20%2F%20Apache--2.0-blue">
</p>

| | |
|---|---|
| **Release** | [Latest release](https://github.com/MohamedRef/pdfcraft-android/releases/latest) · [All releases and notes](https://github.com/MohamedRef/pdfcraft-android/releases) · [Release notes in the repository](docs/releases) |
| **Requires** | Android 10 or newer, 64-bit ARM (`arm64-v8a`) |
| **Engine** | The Rust engine of the desktop [PdfCraft](https://github.com/storytold/pdfcraft) (v0.23.0), with Android adaptations recorded in [docs/android-engine-provenance-lock.json](docs/android-engine-provenance-lock.json) |
| **Privacy** | Everything runs on the device. No account, no cloud service, no ads, no analytics, no Google Play services |
| **Languages** | English and Arabic (full right-to-left layout), switchable inside the app. [More languages welcome](#translations) |
| **Status** | Active development, a new release most weeks. An independent, unofficial fork: see [About this project](#about-this-project) |

<br>

## Main features

- **Handwriting first.** Pressure-sensitive stylus ink with six pens (ballpoint, fountain, calligraphy, pencil, brush, highlighter), an oval nib on the fountain pen and brush that follows the pen's lean, a Tip setting per pen and a Steady lines setting for all of them.
- **Large books, opened in place.** A 352 MB, 869-page book opens straight from where it is stored, with no copy into the app, and edits are saved back into the same file.
- **A full document scanner.** Live page tracking, a page-corner finder, curved-page flattening, finger removal and looks such as Pro Scan, Color Boost and Remove Shadows, all on models trained for this app and running on the device.
- **Made for tablets too.** Three columns with a file preview, a floating pen case and side panels on a wide screen. See [Tablet layout](#tablet-layout).
- **Private by design.** No network is needed to read, write, edit or scan. Releases are signed with one permanent key, and the in-app updater checks each APK's SHA-256 and signing certificate before installing.
- **Arabic and English.** Every string is translated into Arabic and the whole interface mirrors right to left. New languages need only a folder of translated strings.
- **Free and open source.** MIT or Apache-2.0, no paid tier, no watermark, no locked features.

<br>

## Screens

<table align="center">
<tr>
<td align="center"><img src="docs/images/readme/viewer.png" alt="A PDF open on its cover with the top bar and the quick toolbar" width="190"><br><sub>Viewer and quick toolbar</sub></td>
<td align="center"><img src="docs/images/readme/pages.png" alt="The Pages grid of thumbnails, with Edit PDF, Crop pages and Split" width="190"><br><sub>Pages</sub></td>
<td align="center"><img src="docs/images/readme/reading-mode.png" alt="Reading Mode: text reflowed in large type" width="190"><br><sub>Reading Mode</sub></td>
<td align="center"><img src="docs/images/readme/night-mode.png" alt="Night Mode: light text on black" width="190"><br><sub>Night Mode</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/images/readme/pens-bar.png" alt="The Draw bar with the six standing pens, eraser, lasso, shapes, colour and pen settings, over a page with handwriting and a highlighted line" width="190"><br><sub>Pens, eraser, lasso and shapes</sub></td>
<td align="center"><img src="docs/images/readme/comment-panel.png" alt="A sticky note selected, with its comment thread and a Reply box" width="190"><br><sub>Comments with replies</sub></td>
<td align="center"><img src="docs/images/readme/fill-sign.png" alt="Fill and Sign: a drawn signature placed in a form's signature field" width="190"><br><sub>Fill &amp; Sign</sub></td>
<td align="center"><img src="docs/images/readme/scanner-crop.png" alt="Crop: a photo of a page on a wooden table, with the page's four corners found by the scanner and handles to adjust them" width="190"><br><sub>Scanner: page edges found</sub></td>
</tr>
</table>

<br>

## Features in motion

<table align="center">
<tr>
<td align="center"><img src="docs/images/readme/pens.gif" alt="Writing on a PDF page: a highlighted line, handwriting, a circled word, an arrow and an underline appear stroke by stroke" width="240"><br><sub>Pens and highlighter</sub></td>
<td align="center"><img src="docs/images/readme/scanner.gif" alt="A photo of a page on a table, the page found by the scanner, then the straightened page in Original, Pro Scan, Color Boost, Remove Shadows and B&W" width="240"><br><sub>Document scanner</sub></td>
<td align="center"><img src="docs/images/readme/arabic.gif" alt="The app in Arabic, right to left: Home, Tools, the Scanner tab, a PDF open and the Draw bar" width="240"><br><sub>Arabic, right to left</sub></td>
</tr>
</table>

<p align="center">
  <img src="docs/images/readme/scanner-before-after.png" alt="Left: a photo of a printed page on a wooden table, lit unevenly. Right: the same page after the scanner, straightened, with white paper and dark print (Pro Scan)" width="600">
  <br>
  <sub>A photo and its Pro Scan page, made by the app's own scanner code and models.</sub>
</p>

<br>

## Tablet layout

On a tablet the app uses the wide screen: the navigation rail, the file list and a preview of the selected file side by side, with columns that can be resized. In a document, the pens sit in a floating pen case, and file actions and pen settings open in a panel beside the page instead of covering it.

<table align="center">
<tr>
<td align="center"><img src="docs/images/readme/tablet-home.png" alt="Tablet Home: navigation rail, Start with a tool, Continue reading and Recent files, with a preview of the selected PDF and an Open button" width="420"><br><sub>Home with a file preview</sub></td>
<td align="center"><img src="docs/images/readme/tablet-pen-case.png" alt="A document on a tablet with the floating pen case at the bottom: pens, highlighter, eraser, lasso and text markup tools" width="420"><br><sub>Floating pen case</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/images/readme/tablet-file-panel.png" alt="Tablet Home with the file's actions in a side panel: category, Edit PDF, Read aloud, Export, Compress, Share and more" width="420"><br><sub>File actions in a side panel</sub></td>
<td align="center"><img src="docs/images/readme/tablet-home-dark-arabic.png" alt="Tablet Home in Arabic and dark mode, mirrored right to left" width="420"><br><sub>Arabic and dark mode</sub></td>
</tr>
</table>

<br>

## Large PDFs, measured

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

## Full feature list

### Handwriting and annotation

| Feature | State |
|---|---|
| Six pens with pressure, hover and the stylus button (hold for highlighter or eraser); three favourite pens | ✓ |
| Oval nib for fountain pen and brush that follows the pen's lean; Tip per pen; Steady lines | ✓ since 2026.11.32 |
| Eraser for whole strokes, or for highlighter strokes only | ✓ |
| Lasso to select, move, recolour or delete ink; snap to shape; shapes and guides | ✓ |
| Highlight, underline and strikethrough on text; sticky notes, voice comments, text boxes | ✓ |
| Comment List with threads and replies | ✓ |
| Everything saved as standard PDF annotations, readable by other PDF software | ✓ |

### Reading and navigation

| Feature | State |
|---|---|
| Continuous and single-page views, Reading Mode, Night Mode, links, attachments, tabs | ✓ |
| Find, and Find and Replace across a page or the whole document | ✓ Replace since 2026.12.3 |
| Bookmarks of your own; the document's outline imported, exported and copied | ✓ |
| Contents from heading styles, or Suggest headings from tags or text size, with levels, a folding tree and a flash on the heading after a jump | ✓ since 2026.11.32–2026.11.35 |
| Tablets: Pages, Contents and Bookmarks in a side panel beside the page; see [Tablet layout](#tablet-layout) | ✓ since 0.0.42-beta |
| Read aloud with the device's voice, the words marked as they are read | ✓ |
| Mouse and keyboard: wheel scroll and zoom, drag to select, shortcuts | ✓ |

### Forms, editing and conversion

| Feature | State |
|---|---|
| Form filling with the form's own calculations and checks; Fill &amp; Sign | ✓ |
| Digital signatures with a `.p12` / `.pfx` ID, signature checks and trusted signers | ✓ |
| Edit text, add text and images, move, resize and turn pictures | ✓ |
| Organize, rotate, crop, insert and extract pages | ✓ |
| Compress, combine, password-protect; create PDFs from images, text or office documents | ✓ |
| Export to Word, RTF, Excel, PowerPoint, JPEG and PNG | ✓ |
| Recognize text (OCR) | ✓ Latin script in documents; English built into the scanner, other languages from an imported Tesseract file |
| Rename the open file and edit its title, author, subject and keywords | ✓ since 2026.11.32 |

### Document scanner

| Feature | State |
|---|---|
| Camera with live page tracking; import from the photo gallery or files | ✓ |
| Page-corner finder trained for this app, with a second finder for hard still photos; crop with a magnifier | ✓ since 2026.12.9 |
| Curved pages and book spreads flattened along their text lines | ✓ since 2026.12.9 |
| Looks: Pro Scan, Color Boost, Remove Shadows, Remove Watermark, Eco, B&amp;W and more, for one page or all | ✓ |
| Finger removal | ✓ |
| Markup: pens, highlighter, text, stamps, shapes, watermark; Page Title; Edit Text | ✓ |
| Page grid with drag to reorder and Organize pages | ✓ since 2026.12.5 |
| Folders, and optional sync to any folder picked in the system folder picker | ✓ since 2026.12.8, sync off by default |

Each release's notes list which scanner changes have not been tried on a phone yet.

<br>

## Install

**GitHub Releases:** download the APK from the [latest release](https://github.com/MohamedRef/pdfcraft-android/releases/latest). Every release has the signed APK, a `.sha256` file and notes that list its changes, its source commit and what was not verified on a device.

**Obtainium:** [add the repository](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MohamedRef/pdfcraft-android) to receive each new release from GitHub.

**Updates:** once installed, Settings › About › Check for updates finds new releases, checks the download and installs it with your approval.

On the device the app is named **PdfCraft Custom**.

> [!NOTE]
> This fork's APKs are signed with its own key. Builds from the upstream projects, including any F-Droid build, are a different app and cannot update this one.

<br>

## Build from source

One Gradle command builds the app: it compiles the Rust engine with [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) and generates the Kotlin bindings with UniFFI.

```sh
git clone https://github.com/MohamedRef/pdfcraft-android.git
cd pdfcraft-android/apps/pdfcraft-android/android
./gradlew assembleRelease        # or open this folder in Android Studio and press Run
```

<details>
<summary>Required tools</summary>

```
rustup            (installs the Rust version and Android targets named in rust-toolchain.toml)
cargo install cargo-ndk --version 4.1.2 --locked
Android SDK (API 37) and NDK 29.0.14206865
JDK 17 or newer
about 3 GB of free disk space
```

The text-recognition models (12 MB, CC-BY-SA-4.0) are in `assets/models/`; `apps/pdfcraft-android/fetch-models.sh` downloads them again if needed.
</details>

**Architecture:** a Kotlin / Jetpack Compose app on top of the Rust engine, joined by UniFFI 0.32 bindings ([diagram](docs/images/architecture.png)). Any change under `crates/` or `vendor/` is recorded in the provenance lock and checked by `scripts/verify_android_engine_source.py`.

<br>

## About this project

PdfCraft for Android is a **personal, independent project**. It is an unofficial fork of [PdfCraft Android](https://github.com/bearcraft-studios/pdfcraft-android), and its PDF engine comes from the desktop [PdfCraft](https://github.com/storytold/pdfcraft). It is developed separately from both, is not affiliated with or endorsed by the ArtCraft Team or the upstream maintainers, and its builds are not official PdfCraft releases. Many thanks to the upstream authors for the engine and the original app.

The project is open to development and **contributions are welcome**:

- **Bugs and ideas:** open an [issue](https://github.com/MohamedRef/pdfcraft-android/issues). A diagnostics log (Settings › About › Diagnostics › Share) makes a bug much easier to fix.
- **Code:** read [AGENTS.md](AGENTS.md) first, then open a pull request. Titles follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`…), and every check must pass before merge.
- **Translations:** see [Translations](#translations) below.

<br>

## Translations

The interface is available today in:

| Language | Status |
|---|---|
| English | Complete (source language) |
| العربية Arabic | Complete, with a full right-to-left layout |

**Help with more languages is welcome.** A new language needs no code: add one folder of translated strings and the language appears in Settings › App › Language by itself. The steps, the rules for placeholders and plurals, and how to check a translation are in [docs/TRANSLATING.md](docs/TRANSLATING.md). A partial translation is welcome too: open a draft pull request and it can be finished together.

<br>

## Docs

| Doc | What |
|---|---|
| [docs/releases](docs/releases) | Notes for every release: new features, fixes, known limits |
| [docs/performance](docs/performance) | Speed work, with host and phone measurements |
| [ANDROID_HANDOVER.md](docs/ANDROID_HANDOVER.md) | Where the project stands and how to continue |
| [ANDROID_SCAN_HANDOVER.md](docs/ANDROID_SCAN_HANDOVER.md), [ANDROID_SCAN_TESTING.md](docs/ANDROID_SCAN_TESTING.md) | The scanner: status, design and how to test it |
| [TRANSLATING.md](docs/TRANSLATING.md) | How to add or improve a language |
| [ANDROID_DIAGNOSTICS_LOG.md](docs/ANDROID_DIAGNOSTICS_LOG.md) | What the diagnostics log records |
| [ANDROID_ENGINE_0.23.0_UPGRADE.md](docs/ANDROID_ENGINE_0.23.0_UPGRADE.md) | The current engine baseline and its Android changes |
| [ANDROID_RELEASE_WORKFLOW.md](docs/ANDROID_RELEASE_WORKFLOW.md) | How a release is built, signed and published |

<br>

## License

The code is under [MIT](LICENSE-MIT) OR [Apache-2.0](LICENSE-APACHE), at your option. Third-party code, fonts and models listed in [ATTRIBUTION.md](ATTRIBUTION.md) and [NOTICE](NOTICE) keep their own licences, and the upstream brand assets are not covered by these licences.

<br>

<p align="center">
  <b>A ⭐ on GitHub helps other people find PdfCraft for Android.</b>
</p>
