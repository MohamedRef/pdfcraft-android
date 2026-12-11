<p align="center">
  <img src="assets/app-icon/pdfcraft-1024.png" alt="PdfCraft's app icon" width="112">
</p>

<h1 align="center">PdfCraft for Android</h1>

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

<p align="center">
  <img src="docs/images/readme/pens.gif" alt="Writing on a PDF page: handwriting, a circled word, an arrow and a highlighted line appear stroke by stroke" width="240">
  &nbsp;
  <img src="docs/images/readme/scanner.gif" alt="The Scanner tab, a photo of a page picked from the gallery, and the page's edges found by the scanner on its own" width="240">
  &nbsp;
  <img src="docs/images/readme/arabic.gif" alt="The app in Arabic, right to left: Home, Tools, the Scanner tab, a PDF open and the Draw bar" width="240">
</p>

| | |
|---|---|
| **Release** | [Latest release](https://github.com/MohamedRef/pdfcraft-android/releases/latest) · [All releases and notes](https://github.com/MohamedRef/pdfcraft-android/releases) · [Release notes in the repository](docs/releases) |
| **Requires** | Android 10 or newer, 64-bit ARM (`arm64-v8a`) |
| **Engine** | The Rust engine of the desktop [PdfCraft](https://github.com/storytold/pdfcraft) (v0.23.0), with Android adaptations recorded in [docs/android-engine-provenance-lock.json](docs/android-engine-provenance-lock.json) |
| **Privacy** | Everything runs on the device. No account, no cloud service, no ads, no analytics, no Google Play services |
| **Languages** | English and Arabic (full right-to-left layout), switchable inside the app |
| **Status** | Active development, a new release most weeks. An independent, unofficial fork: see [About this project](#about-this-project) |

<br>

## Strengths

- **Handwriting first.** Pressure-sensitive stylus ink with six pens (ballpoint, fountain, calligraphy, pencil, brush, highlighter), an oval nib on the fountain pen and brush that follows the pen's lean, a Tip setting per pen and a Steady lines setting for all of them.
- **Large books, opened in place.** A 352 MB, 869-page book opens straight from where it is stored, with no copy into the app, and edits are saved back into the same file. The numbers are [below](#large-pdfs-measured).
- **A full document scanner.** Live page tracking, a page-corner finder, curved-page flattening, finger removal and looks such as Pro Scan, Color Boost and Remove Shadows, all on models trained for this app and running on the device.
- **Private by design.** No network is needed to read, write, edit or scan. Releases are signed with one permanent key, and the in-app updater checks each APK's SHA-256 and signing certificate before installing.
- **Arabic and English.** Every string is translated into Arabic and the whole interface mirrors right to left.
- **Free and open source.** MIT or Apache-2.0, no paid tier, no watermark, no locked features.

<br>

## Large PDFs, measured

All numbers below come from the app's own diagnostics log (Settings › About › Diagnostics), recorded on one Android phone with the same real book: 352 MB, 869 pages, about 28,000 links. Each row links to the issue that holds the log lines.

| Measure | Before | Now | Source |
|---|--:|--:|---|
| First page on screen, reopening the book | 0.31–0.64 s (0.0.23-beta) | 0.17–0.36 s | [#212](https://github.com/MohamedRef/pdfcraft-android/issues/212) |
| Ready to edit (whole book prepared) | 2.7–3.0 s (0.0.23-beta) | 1.4–2.0 s | [#212](https://github.com/MohamedRef/pdfcraft-android/issues/212) |
| Opening a file from another app | 1.13 s spent copying it, and the copy kept 391 MB of app storage | opened in place in 11–17 ms, no copy | [#211](https://github.com/MohamedRef/pdfcraft-android/issues/211) |
| Readable after opening | waits for the copy | 0.11–0.13 s on reopen, 0.52 s on first open | [#211](https://github.com/MohamedRef/pdfcraft-android/issues/211) |
| Native memory for the 352 MB book | | 226 MB at most: the file is mapped, not loaded | [#212](https://github.com/MohamedRef/pdfcraft-android/issues/212) |
| Slowest page (a large CMYK photo) | 504–738 ms a render | 323–468 ms | [#236](https://github.com/MohamedRef/pdfcraft-android/issues/236) |
| Save after drawing | 17.8 s | 1.4–1.6 s | [#595](https://github.com/MohamedRef/pdfcraft-android/issues/595) |
| Leaving Draw with 20 new strokes | 14.1 s | 1.8 s | [#595](https://github.com/MohamedRef/pdfcraft-android/issues/595) |

How the work was done, stage by stage, is in [docs/performance](docs/performance). Every speed change is measured on a realistic fixture first, and phone results are only stated when a diagnostics log shows them.

<br>

## Features

### Handwriting and annotation

<table align="center">
<tr>
<td align="center"><img src="docs/images/readme/pens-bar.png" alt="The Draw bar with the six pens, eraser, lasso, shapes, colour and pen settings, over a page with handwriting and a highlighted line" width="240"></td>
<td align="center"><img src="docs/images/comment-panel.png" alt="A sticky note selected, with its comment thread and a Reply box" width="240"></td>
<td align="center"><img src="docs/images/fill-sign.png" alt="Fill and Sign: a drawn signature placed in a form's signature field" width="240"></td>
</tr>
<tr>
<td align="center"><sub>Pens, eraser, lasso and shapes</sub></td>
<td align="center"><sub>Comments with threads and replies</sub></td>
<td align="center"><sub>Fill &amp; Sign</sub></td>
</tr>
</table>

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

<table align="center">
<tr>
<td align="center"><img src="docs/images/viewer.png" alt="A PDF open on its cover with the top bar and the quick toolbar" width="190"></td>
<td align="center"><img src="docs/images/reading-mode.png" alt="Reading Mode: text reflowed in large type" width="190"></td>
<td align="center"><img src="docs/images/pages.png" alt="The Pages grid of thumbnails" width="190"></td>
<td align="center"><img src="docs/images/night-mode.png" alt="Night Mode: light text on black" width="190"></td>
</tr>
<tr>
<td align="center"><sub>Viewer and quick toolbar</sub></td>
<td align="center"><sub>Reading Mode</sub></td>
<td align="center"><sub>Pages</sub></td>
<td align="center"><sub>Night Mode</sub></td>
</tr>
</table>

| Feature | State |
|---|---|
| Continuous and single-page views, Reading Mode, Night Mode, links, attachments, tabs | ✓ |
| Find, and Find and Replace across a page or the whole document | ✓ Replace since 2026.12.3 |
| Bookmarks of your own; the document's outline imported, exported and copied | ✓ |
| Contents from heading styles, or Suggest headings from tags or text size, with levels, a folding tree and a flash on the heading after a jump | ✓ since 2026.11.32–2026.11.35 |
| Tablets: Pages, Contents and Bookmarks in a side panel beside the page | ✓ since 0.0.42-beta |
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

<table align="center">
<tr>
<td align="center"><img src="docs/images/readme/scanner-home.png" alt="The Scanner tab: Scan a document, Photos, Import files, Scanner settings, Sync scans and Scan drafts" width="240"></td>
<td align="center"><img src="docs/images/readme/scanner-crop.png" alt="Crop: a photo of a page on a wooden table, with the page's four corners found by the scanner and handles to adjust them" width="240"></td>
</tr>
<tr>
<td align="center"><sub>Camera, photos or files</sub></td>
<td align="center"><sub>Page edges found automatically</sub></td>
</tr>
</table>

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
- **Translations:** the interface is in English and Arabic. Every English string in [`res/values/`](apps/pdfcraft-android/android/app/src/main/res/values/) needs its Arabic twin in `res/values-ar/` (`TranslationCompletenessTest` checks this).

<br>

## Docs

| Doc | What |
|---|---|
| [docs/releases](docs/releases) | Notes for every release: new features, fixes, known limits |
| [docs/performance](docs/performance) | Speed work, with host and phone measurements |
| [ANDROID_HANDOVER.md](docs/ANDROID_HANDOVER.md) | Where the project stands and how to continue |
| [ANDROID_SCAN_HANDOVER.md](docs/ANDROID_SCAN_HANDOVER.md), [ANDROID_SCAN_TESTING.md](docs/ANDROID_SCAN_TESTING.md) | The scanner: status, design and how to test it |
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
