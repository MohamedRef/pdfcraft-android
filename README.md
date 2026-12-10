<p align="center">
  <img src="assets/app-icon/pdfcraft-1024.png" alt="PdfCraft's app icon" width="112">
</p>

<h1 align="center">PdfCraft for Android</h1>

<p align="center">
  <b>Write on your PDFs like it's paper.</b><br>
  A free, open-source PDF reader, annotator, editor and document scanner for Android.<br>
  Everything runs on your phone: no account, no cloud, no ads, no Google services.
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
  <img src="docs/images/readme/pens.gif" alt="Writing on a PDF page with the pens: handwriting, a circled word and a highlighted line appear stroke by stroke" width="240">
  &nbsp;
  <img src="docs/images/readme/scanner.gif" alt="The Scanner tab, a photo of a page picked from the gallery, and the page's edges found by the scanner on its own" width="240">
  &nbsp;
  <img src="docs/images/readme/arabic.gif" alt="The app in Arabic, right to left: Home, Tools, the Scanner tab, a PDF open and the Draw bar with a highlighter line and a brush tick" width="240">
</p>

<p align="center">
  <a href="#why-pdfcraft">Why PdfCraft</a> ·
  <a href="#handwriting-and-annotation">Handwriting</a> ·
  <a href="#big-books-opened-in-place">Big books</a> ·
  <a href="#document-scanner">Scanner</a> ·
  <a href="#everything-else-a-pdf-app-should-do">All features</a> ·
  <a href="#how-it-compares">Compare</a> ·
  <a href="#install">Install</a> ·
  <a href="#build-from-source">Build</a>
</p>

<br>

## Why PdfCraft

- ✍️ **Made for the pen.** Pressure-sensitive S Pen ink with ballpoint, fountain, calligraphy, pencil, brush and highlighter, an oval nib that follows how you hold the pen, and a Steady lines setting. The goal is the feel of the best note-taking apps, inside any PDF.
- 📚 **Big books, opened in place.** A native Rust engine reads the file where it lives, without copying it, and saves your ink back into the original file.
- 📷 **A real document scanner.** Live page tracking, curved-page flattening, finger removal and clean looks such as Pro Scan, all running on PdfCraft's own models, on the phone.
- 🔒 **Private by design.** No account, no cloud, no ads, no analytics and no Google Play services. The app works fully offline.
- 🌍 **English and Arabic.** Every screen is translated into Arabic and laid out right to left, with an in-app language switch.
- 🆓 **Free and open source.** MIT or Apache-2.0. No paid tier, no watermark, no feature locked behind a subscription.

<br>

## Handwriting and annotation

<table align="center">
<tr>
<td align="center"><img src="docs/images/readme/pens-bar.png" alt="The Draw bar with the pens, eraser, lasso, shapes and colours" width="240"></td>
<td align="center"><img src="docs/images/comment-panel.png" alt="A sticky note selected on the Review and Markup page, with its comment thread and a Reply box" width="240"></td>
<td align="center"><img src="docs/images/fill-sign.png" alt="Fill and Sign: a drawn signature placed in a form's signature field" width="240"></td>
</tr>
<tr>
<td align="center"><sub>Pens, eraser, lasso and shapes</sub></td>
<td align="center"><sub>Comments with threads and replies</sub></td>
<td align="center"><sub>Fill &amp; Sign</sub></td>
</tr>
</table>

- **Pens:** ballpoint, fountain, calligraphy, pencil, brush and highlighter, each with its own Tip setting. Fountain and brush use an oval nib, and the brush follows the pen's lean.
- **Steady lines** smooths shaky strokes, **snap to shape** turns a rough circle or arrow into a clean one, and the **lasso** moves what you drew.
- **Eraser** that removes whole strokes, or only highlighter strokes when you want to keep your writing.
- **S Pen** pressure and hover, and hold the pen's button for the highlighter or the eraser. Mouse and keyboard work too, on DeX and Chromebooks.
- **Text markup:** highlight, underline and strikethrough on the text itself. Sticky notes, voice comments, text boxes and the Comment List.
- Everything is saved as standard PDF annotations, so other PDF apps can show it.

<br>

## Big books, opened in place

PdfCraft is built for textbooks and scanned books of hundreds of megabytes.

- The file is opened **where it is**, not copied into the app, and your changes are saved **back into the same file**. Files shared from chat apps such as WhatsApp are copied once, and you can save them to Downloads.
- Measured on the maintainer's Galaxy S24 Ultra with a 349 MB, 869-page book holding about 28,000 links: after drawing 20 strokes, saving took about 1.4 s (from the app's own diagnostics log, see [#595](https://github.com/MohamedRef/pdfcraft-android/issues/595)).
- Settings › About › Diagnostics records open and save timings you can share, so speed work is based on real phone measurements, not guesses.

<br>

## Document scanner

<table align="center">
<tr>
<td align="center"><img src="docs/images/readme/scanner-home.png" alt="The Scanner tab: Scan a document, Photos, Import files, Scanner settings, Sync scans and Scan drafts" width="240"></td>
<td align="center"><img src="docs/images/readme/scanner-crop.png" alt="Crop: a photo of a page on a wooden table, with the page's four corners found by the scanner and handles to adjust them" width="240"></td>
</tr>
<tr>
<td align="center"><sub>Scan from the camera, your photos or files</sub></td>
<td align="center"><sub>The page's edges, found on their own</sub></td>
</tr>
</table>

- **Camera** with live page tracking, or **import** photos and files.
- **Finds the page** with PdfCraft's own corner model, including close-ups and long receipts; fix the corners by hand with a magnifier.
- **Flattens** curved pages and book spreads along their text lines.
- **Looks:** Pro Scan, Color Boost, Remove Shadows, Eco, B&amp;W, Remove Watermark and more, for one page or every page at once.
- **Finger removal**, Markup (pens, highlighter, text, stamps, shapes), Page Title, folders, and optional sync to a folder you choose.
- **Recognize text** (OCR) with Tesseract: English built in, other languages (Arabic too) from a language file you import.
- The models are trained by PdfCraft and ship inside the app. Nothing is uploaded.

<br>

## Everything else a PDF app should do

<table align="center">
<tr>
<td align="center"><img src="docs/images/viewer.png" alt="A PDF open on its cover with the top bar and the quick toolbar" width="190"></td>
<td align="center"><img src="docs/images/reading-mode.png" alt="Reading Mode: text reflowed in large type" width="190"></td>
<td align="center"><img src="docs/images/edit-pdf.png" alt="Edit PDF: a paragraph selected with the formatting bar" width="190"></td>
<td align="center"><img src="docs/images/read-aloud.png" alt="Read aloud with the current words marked and the player below" width="190"></td>
</tr>
<tr>
<td align="center"><sub>Viewer and quick toolbar</sub></td>
<td align="center"><sub>Reading Mode</sub></td>
<td align="center"><sub>Edit PDF</sub></td>
<td align="center"><sub>Read aloud</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/images/forms.png" alt="An interactive form with every fillable field tinted blue" width="190"></td>
<td align="center"><img src="docs/images/pages.png" alt="The Pages grid of thumbnails" width="190"></td>
<td align="center"><img src="docs/images/night-mode.png" alt="Night Mode: light text on black" width="190"></td>
<td align="center"><img src="docs/images/tools.png" alt="The Tools tab with every tool by what it does" width="190"></td>
</tr>
<tr>
<td align="center"><sub>Forms</sub></td>
<td align="center"><sub>Organize pages</sub></td>
<td align="center"><sub>Night Mode</sub></td>
<td align="center"><sub>All the tools</sub></td>
</tr>
</table>

- **Read:** continuous or single page, Reading Mode, Night Mode, find and replace, links, bookmarks and contents (also suggested from headings), attachments, and tablets with a side panel.
- **Read aloud** with the phone's voice, the words marked as they're read.
- **Forms and signatures:** fill forms (with their calculations), Fill &amp; Sign, and digital signatures with a `.p12` / `.pfx` ID.
- **Edit:** change text, add text and images, move and resize pictures; organize, rotate, crop, insert and extract pages.
- **Convert:** compress, combine, password-protect, create PDFs from images, text or office documents, and export to Word, RTF, Excel, PowerPoint, JPEG and PNG.
- **Updates in the app:** Check for updates downloads the next GitHub release, checks its SHA-256 and signing certificate, and installs it with your approval.

<details>
<summary><b>Detailed feature status</b> (what works, what is still being improved)</summary>

<br>

| Area | Status |
|---|---|
| Open PDFs from files, other apps and Recent; Starred, On device, Files and Search; rename the open file from its name; save a file shared from a chat app to Downloads | ✅ |
| Reading: continuous and single page, Reading Mode, Night Mode, find, text selection, links, bookmarks and contents, attachments | ✅ · Find and Replace since 2026.12.3 (2026120032), not yet tried on a device |
| Contents from headings: by text style, or Suggest headings from the document's tags or text size, run only when you ask | ✅ · Suggest headings since 2026.11.32 (2026110322), Levels menu and open-a-heading-and-come-back since 2026.11.33 (2026110332), folding tree since 2026.11.34 (2026110342), per-heading level and heading flash on jump since 2026.11.35 (2026110352), not yet tried on a device |
| Read aloud with the phone's voice, the words marked as they're read, and a full player | ✅ |
| Comments: notes, voice comments, highlight, underline, strikethrough, drawing (snap to shape), text; the Comment List and threads | ✅ |
| Forms, and Fill & Sign: text, marks and a drawn or imported signature; form JavaScript (calculations, field checks, buttons) | ✅ |
| Digital signatures: sign with a digital ID (a .p12 / .pfx file, or one made in the app), check a document's signatures, trust signers | ✅ |
| Edit PDF: edit text, add text and images, move, resize and turn pictures | ✅ · cropping a picture ⬜ |
| Organize and crop pages | ✅ |
| Compress, combine, set password, create PDF (images, text, office documents) | ✅ |
| Document scanner: camera with live page tracking, crop with a magnifier, filters (Pro Scan, Color Boost, Remove Shadows, Eco and more), finger removal, Batch Edit and one filter for every page, a page grid for imported photos, page finding, flattening and looks on PdfCraft's own built-in models; Markup with pens, highlighter, text, stamps, shapes, smudge, Remove marks, zoom and erase fills (Continue lines and patterns behind a testing switch) | ✅ · still being improved 🚧; Remove Watermark filter, Markup Watermark, Page Title, Edit Text and editor tabs since 2026.12.4 (2026120042), drag to reorder, Organize pages in the grid and a second page finder for still photos since 2026.12.5 (2026120052), not yet tried on a device; each release's notes list what has not been tried on a device |
| Export to Word, RTF, Excel, PowerPoint, JPEG and PNG | ✅ · Word 97 ⬜ |
| Recognize text | ✅ · in documents: the Latin alphabet without accents · in the scanner: English built in, other languages (Arabic too) from a Tesseract `.traineddata` file you import, not yet tried on a device |
| A customizable quick toolbar, upright and sideways layouts, light and dark themes | ✅ |
| S Pen pressure-sensitive ink, editable eraser (also highlighter only), hover and historical input; pen profiles with oval fountain and brush tips, Tip and Steady lines settings, shapes and the lasso | ✅ since 0.0.10-beta (10012) · pen feel on par with the best note apps 🚧 |
| About › Check for updates: finds newer GitHub Releases, checks the APK's checksum and signing certificate, installs with your approval | ✅ · if the download in the app fails on your network, "Download in the browser instead" opens the same release (that file is installed by hand and not checked by the app) |
| A mouse and a keyboard: the wheel scrolls and zooms, a drag selects text, shortcuts; zoom buttons on DeX and Chromebooks | ✅ |
| Tablets: Pages, Contents and Bookmarks in a side panel beside the page | ✅ since 0.0.42-beta (42012) |
| Extra Features in Preferences, off until you turn them on: the status bar in documents, the number of search results | ✅ |
| Translations: all of the app's text is ready to translate ([how](#translating)) | ✅ · English and Arabic only: every string translated into Arabic, with an in-app language switch since 2026.12.2 (2026120022). Other interface languages are not planned for now |
| AI assistant, cloud storage, sharing for review | 🚫 PdfCraft is a local app |

<sub>✅ works today · 🚧 in progress · ⬜ not started · 🚫 not planned</sub>

</details>

<br>

## How it compares

Only facts you can check on each app's own pages. We don't claim speed wins against other apps, because we have not measured them on the same phone and the same file.

| | **PdfCraft** | Xodo | Squid | Flexcil |
| --- | :---: | :---: | :---: | :---: |
| Source code you can read and build | ✅ MIT / Apache-2.0 | ❌ | ❌ | ❌ |
| Price | Free, no paid tier | Free plan with limited tool use and a watermark; paid plans from $11.99 a month <sup>[1]</sup> | Importing PDFs needs Squid Premium, a subscription <sup>[2]</sup> | Free with in-app purchases <sup>[3]</sup> |
| Works with no account and no internet | ✅ | | | |
| Needs Google Play services | ❌ No | | | |
| Ads or analytics | ❌ None | | | |
| Document scanner | ✅ Built in | ✅ | ❌ | ❌ |
| Arabic interface | ✅ Full, right to left | | | |

<sub>Blank cells: not checked yet. [1] <a href="https://xodo.com/blog/xodo-plans-explained">Xodo plans explained</a> · [2] <a href="https://help.squidnotes.com/article/697-what-is-squid-premium">What is Squid Premium?</a> · [3] <a href="https://apps.apple.com/us/app/flexcil-note-pdf-reader/id1531466462">Flexcil on the App Store</a>. Checked December 2026.</sub>

<br>

## Install

**GitHub Releases:** download the APK from the [latest release](https://github.com/MohamedRef/pdfcraft-android/releases/latest). Each release has the APK (`arm64-v8a`, for nearly every phone from the last several years), a `.sha256` file to check it, and notes that say what changed and what has not been tried on a phone yet.

**Obtainium:** [add PdfCraft to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MohamedRef/pdfcraft-android) to get every new release straight from GitHub.

**Updates:** once installed, Settings › About › Check for updates finds new releases by itself.

> [!NOTE]
> This app is a fork of the desktop [PdfCraft](https://github.com/storytold/pdfcraft). Its APKs are signed with this fork's own key, so the upstream project's F-Droid builds and APKs are a different app and cannot update this one.

Requirements: Android 10 or newer, 64-bit ARM. On your phone the app shows up as **PdfCraft Custom**.

<br>

## Build from source

One Gradle command builds the whole app: it compiles the Rust engine with [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) and generates the Kotlin bindings with UniFFI.

```sh
git clone https://github.com/MohamedRef/pdfcraft-android.git
cd pdfcraft-android/apps/pdfcraft-android/android
./gradlew assembleRelease        # or open this folder in Android Studio and press Run
```

<details>
<summary>Tools you need</summary>

```
rustup            (installs the Rust version and Android targets that rust-toolchain.toml names)
cargo install cargo-ndk --version 4.1.2 --locked
Android SDK (API 37) and NDK 29.0.14206865
JDK 17 or newer
about 3 GB of free disk space
```

The text-recognition models (12 MB, CC-BY-SA-4.0) are in `assets/models/`; `apps/pdfcraft-android/fetch-models.sh` downloads them again if needed.
</details>

**How it's built:** a Kotlin / Jetpack Compose app on top of the Rust PDF engine shared with the desktop PdfCraft, joined by UniFFI bindings. See the [architecture diagram](docs/images/architecture.png), the [Android engine notes](docs/ANDROID_ENGINE_0.23.0_UPGRADE.md) and [AGENTS.md](AGENTS.md) for the rules every change follows.

<br>

## Contributing

Bug reports, ideas and pull requests are welcome in [Issues](https://github.com/MohamedRef/pdfcraft-android/issues). The most helpful bug report includes the diagnostics log from Settings › About › Diagnostics › Share.

**Translations:** the interface is in English and Arabic. English text is in [`res/values/`](apps/pdfcraft-android/android/app/src/main/res/values/) and Arabic in `res/values-ar/`; every English string needs its Arabic twin (`TranslationCompletenessTest` checks this). Other interface languages are not planned for now.

Commits follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `chore:`…).

<br>

## Credits and license

PdfCraft for Android is built on the Rust engine of **[PdfCraft](https://github.com/storytold/pdfcraft)** by [storytold](https://github.com/storytold). Many thanks to its maintainers. Third-party code and models are listed in [ATTRIBUTION.md](ATTRIBUTION.md) and [NOTICE](NOTICE).

Licensed under [MIT](LICENSE-MIT) OR [Apache-2.0](LICENSE-APACHE), at your option.

PdfCraft is not affiliated with Adobe, Apryse (Xodo), Steadfast Innovation (Squid) or Flexcil. Their names are trademarks of their owners.

<br>

<p align="center">
  <b>If PdfCraft is useful to you, a ⭐ on GitHub helps other people find it.</b>
</p>
