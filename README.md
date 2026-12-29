<p align="center">
  <img src="assets/app-icon/pdfcraft-x-512.png" alt="PdfCraft X app icon: an engraved lion in front of gold rays that make an X" width="128">
</p>

<h1 align="center">PdfCraft X</h1>

<p align="center">
  <b>An unofficial, independent fork of <a href="https://github.com/bearcraft-studios/pdfcraft-android">PdfCraft Android</a>: a native, open-source PDF reader, pen annotator, editor and document scanner, built on the Rust engine of the desktop <a href="https://github.com/storytold/pdfcraft">PdfCraft</a>, with a Kotlin/Jetpack Compose UI.</b><br>
  Not affiliated with or endorsed by the ArtCraft Team. Many credits to the original authors, <a href="https://github.com/storytold">storytold</a> and the PdfCraft Android maintainers.
</p>

<p align="center">
  <a href="https://f-droid.org/packages/io.github.mohamedref.pdfcraft/"><img src="https://f-droid.org/badge/get-it-on.png" alt="Get it on F-Droid" height="60"></a>
  <a href="https://github.com/MohamedRef/pdfcraft-android/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="60"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MohamedRef/pdfcraft-android"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="60"></a>
  <br><sub>Installed as <b>PdfCraft X</b> and signed with this fork’s own key. F-Droid and GitHub carry the same signed app, so you can move between them without uninstalling. New versions reach F-Droid a few days after GitHub, for 64-bit ARM phones and tablets.</sub>
  <br><sub>Installed from F-Droid: update through F-Droid. Installed from GitHub: use <b>Settings › About › Check for updates</b>.</sub>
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
  <a href="#edit-and-redact">Edit &amp; redact</a> ·
  <a href="#document-scanner">Scanner</a> ·
  <a href="#study-tools">Study</a> ·
  <a href="#3d-models">3D models</a> ·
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

The **lasso** moves handwriting, and copies or duplicates it: tap an empty spot on any page to paste. With nothing copied, tapping an empty spot selects everything on the page. The **zoom writing box** gives small notes more room, and can write from right to left.

<br>

## Reading

Tap the **book icon** to start **Continuous reading**. Text fits the screen, illustrations stay with the text and paragraphs can continue across page breaks. Tap the book again to return to the original PDF.

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/reading-original.png" alt="Two pages of Morning on the lake. The first ends with photo- and the next starts with graphs." width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/reading-continuous.png" alt="The same lake illustration and caption in a single column, with photographs joined into one word and A quiet crossing below." width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub><b>Original PDF</b><br>One page ends with “photo-” and the next starts with “graphs”.</sub></td>
<td align="center" width="50%"><sub><b>Continuous reading</b><br>The same sentence shows “photographs” as one word.</sub></td>
</tr>
</table>

Tap **T** to adjust text size and spacing. Open the **reading index** to jump to a chapter or page. Scans without a text layer appear as images. [Reading guide and limits](docs/ANDROID_READING.md)

<details>
<summary>Reading preferences and chapter index</summary>

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/reading-preferences.png" alt="Reading preferences with text size set to 19 and line spacing to 165%." width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/reading-index.png" alt="The reading index lists Morning on the lake, A quiet crossing and Notes at dusk with their page numbers." width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Adjust text size, line spacing and Latin letter spacing.</sub></td>
<td align="center" width="50%"><sub>Jump to a chapter or choose a page in PDFs without an outline.</sub></td>
</tr>
</table>

</details>

<details>
<summary>Page-by-page reading and Night mode</summary>

Open **View settings** to read one page at a time or switch to Night mode.

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/reading-mode.png" alt="Reading Mode: the foreword reflowed in large type to the width of the screen" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/night-mode.png" alt="Night Mode: the Scripts of the World page as light text on black" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Reading mode keeps each page separate.</sub></td>
<td align="center" width="50%"><sub>Choose Night mode in View settings.</sub></td>
</tr>
</table>

</details>

**Read aloud** uses the voices installed on the phone, picks one that matches the language of the text, and pauses for calls or when headphones are unplugged.

<br>

## Search

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/search-document.png" alt="Find in a document: the word mitochondria is highlighted everywhere on the page, the current match in red, with 1 of 6 and arrows to move between matches" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/search-arabic.png" alt="The Search tab: a word typed without vowel marks finds the same word written with them, inside an Arabic PDF, with the page number and the line around it" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Every match on the page, with a count</sub></td>
<td align="center" width="50%"><sub>An Arabic word typed without vowel marks, found inside a PDF that has them</sub></td>
</tr>
</table>

- **In a document:** Find moves from match to match, and Find and Replace changes the text.
- **In every file:** the Search tab also looks inside saved scans and, with **Search inside documents** turned on, inside the PDFs on the device. Each result opens at its page.
- **In Arabic:** a word is found with or without vowel marks, tatweel or hamza, and Arabic and Western digits match each other.

<sub>Search reads text that is already in the file. Locked files and files over 300 MB are found by name only. Find and Replace matches Arabic letters exactly.</sub>

<br>

## Navigate long documents

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/pages.png" alt="The Pages grid: page thumbnails in two columns, with Edit PDF, Crop pages and Split in the bar" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/pages-drag.gif" alt="Organize pages: holding page 5 and sliding to page 6 selects both, then they are held and dragged together as a small stack with a count badge; a blue drop line follows the finger and the two pages land after page 1" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Pages: every page at a glance</sub></td>
<td align="center" width="50%"><sub>Slide to select pages, then drag them together to a new place</sub></td>
</tr>
</table>

<p align="center"><sub>Contents from the outline or suggested from headings, and bookmarks of your own.</sub></p>

**Organize pages** moves, turns, inserts, extracts and deletes pages:

- Hold a page and slide to tick a range, or pick odd, even or landscape pages, or a typed range.
- **Split pages in half** cuts the landscape pages of a scanned book in two, where the preview shows the cut.

**Select all** works in every list: Home, Search, Scanner, Library, comments, bookmarks and attachments.

Each tab keeps its own reading position. **On device** shows folder names so you can tell files with the same name apart. You can select individual folders without granting access to all files.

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

## Edit and redact

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/redact-marks.png" alt="A made-up rental agreement with red outlines around the name, phone numbers, email addresses and card number" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/redact-applied.png" alt="The same page after applying: black boxes where the name, phone numbers, email addresses and card number were" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Marked for redaction, to review first</sub></td>
<td align="center" width="50%"><sub>Applied: the text under the boxes is removed</sub></td>
</tr>
</table>

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/edit-text.png" alt="Edit PDF: a paragraph is selected with handles at its corners, a menu with Edit text, Select all and Delete, and text style buttons below" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/compare.png" alt="Compare files: 5 replaced, 0 inserted, 0 deleted, then each change with its old and new words" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Edit PDF: change, move or restyle a paragraph</sub></td>
<td align="center" width="50%"><sub>Compare files: each change, old and new</sub></td>
</tr>
</table>

- **Edit PDF** changes text, adds text and images, and moves, resizes and turns pictures.
- **Redaction** removes text and images for good. **Find and mark** covers a word, or patterns such as phone numbers, dates and cards, and can match Arabic however it is written. Every mark can be reviewed before it is applied.
- **Check for fake redactions** looks for boxes that only hide text which can still be read.
- **Compare files** shows what changed between two versions of a PDF.
- **Bates numbering** numbers the pages of several PDFs in one sequence, as new copies.

<sub>Redaction can miss text. Check the pages after applying it and before sharing the file.</sub>

<br>

## Document scanner

Share pictures from your gallery to **Scan to PDF**, or choose **Scan from photos** from the launcher. When you import several photos, the grid shows each page’s preview and progress.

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

- **Searchable PDF** reads Arabic and English on the device and adds the text to the saved PDF. It is off by default, because each page takes time.
- **Open books:** rotate the photo until the pages sit side by side. Tap **Auto** to find the fold, then drag the guides along the edges to adjust the split.
- **Recovery:** if the app closes before the camera pages are saved, Scan offers to bring them back.
- **PDF pages** imported into a scan stay as they are, with no crop or filter.

<br>

## Study tools

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/study-quiz.png" alt="A biology page in a quiz: the highlighted words are covered with striped boxes, one is uncovered, and the bar asks whether the answer was known" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/flashcards.png" alt="A flashcard with its question and answer, a link to its page, and the buttons Again, Hard, Good and Easy with when the card comes back" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Quiz: highlights are covered until tapped</sub></td>
<td align="center" width="50%"><sub>Flashcards come back on a schedule</sub></td>
</tr>
</table>

- **Notebooks** with ruled, grid, dotted, Cornell, music or engineering paper, or a page saved as a template.
- **Quiz** covers the highlights on a page, or in the whole document, and keeps count of the ones you knew.
- **Flashcards** made from selected text and reviewed on a schedule.
- **Lecture recordings** tied to the notes: tap a comment during playback to hear what was said when it was written. A live waveform shows the sound, and a recording survives if the app closes.
- **Study time**, counted and kept on the device.
- **Backup folder:** after each save, a dated copy of the PDF goes to a folder of your choice, with the library, flashcards and notebooks.

<br>

## 3D models

PDF pages with PRC or U3D models, such as engineering drawings, open as live 3D. Drag to turn, pinch to zoom, move with two fingers and double-tap for the first view.

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/model-3d.gif" alt="A gear set in a PDF page comes alive, turns under a finger, opens in full screen and its gears start to move" width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/model-3d-cut.png" alt="The gear set cut in half along the X axis, with the cut plane shown and a slider to move it" width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>Turn the model on its page, then play its motion in full screen</sub></td>
<td align="center" width="50%"><sub>Cut through the model along any axis</sub></td>
</tr>
</table>

In full screen:

- choose a saved view, and show or hide parts and engineering annotations
- change the light and the drawing style, or cut through the model
- measure distances, edges and radii
- play the animations of supported U3D models
- export to GLB, OBJ or STL

<p align="center">
  <img src="docs/images/readme/model-3d-parts.png" alt="The gear set on a tablet with its carrier hidden, showing the gears inside, and the list of parts with a tick box for each" width="820">
  <br>
  <sub>Hide a part to see what is behind it.</sub>
</p>

<sub>Measurements are approximate. Some models open with only part of their geometry or scripts, and the viewer says so when it detects this.</sub>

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

Choose **English**, **العربية** or **Español** in **Settings › App › Language**. Arabic paragraphs keep their right-to-left direction in Continuous reading, whichever interface language you choose.

Pages can turn from right to left too. Most Arabic documents that contain text are detected, and **View settings › Pages right to left** covers the rest, such as a scanned book.

<table align="center" width="100%">
<tr>
<td align="center" width="50%"><img src="docs/images/readme/arabic.gif" alt="Home, Tools, Scanner and Draw with the Arabic interface mirrored right to left." width="100%"></td>
<td align="center" width="50%"><img src="docs/images/readme/reading-arabic.png" alt="A story about a morning on the Nile in Continuous reading, with right-aligned Arabic paragraphs, Arabic numerals and the Latin letters PDF." width="100%"></td>
</tr>
<tr>
<td align="center" width="50%"><sub>The Arabic interface mirrors menus and toolbars.</sub></td>
<td align="center" width="50%"><sub>Arabic text flows across two PDF pages.</sub></td>
</tr>
</table>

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
| Pens: six pens with stylus pressure and hover, an oval nib that follows the pen's lean, Tip and Steady lines, three favourite pens, lasso with copy and paste, zoom writing box, shapes and guides | ✅ |
| [Reading](#reading) with original pages or reflowed text, Night mode, Find and Replace, links, attachments, tabs and Read aloud | ✅ |
| [Search](#search) inside documents and saved scans, with Arabic found however it is written | ✅ |
| Pages that turn from right to left | ✅ |
| Navigation: Pages, the outline, Suggest headings, bookmarks of your own; Select all in every list | ✅ |
| Comments: highlight, underline, strikethrough, notes, voice comments, text boxes; the Comment List and threads | ✅ |
| Forms, Fill & Sign, digital signatures with a .p12 / .pfx ID | ✅ |
| Edit PDF: edit text, add text and images, move, resize and turn pictures; organize, rotate, crop, split, insert and extract pages; split scanned spreads in half | ✅ |
| [Redaction, Compare files, Bates numbering](#edit-and-redact); measuring on drawings | ✅ |
| Compress, combine, set password, create PDFs; export to Word, RTF, Excel, PowerPoint, JPEG and PNG | ✅ |
| Recognize text | ✅ Latin script in documents; Arabic and English in the scanner, other languages from an imported Tesseract file |
| Document scanner: live page tracking, trained corner finder, curved-page flattening, finger removal, looks, Markup, page grid, folders, optional sync, searchable PDFs, recovery of unsaved pages | ✅ |
| [Study tools](#study-tools): notebooks, flashcards, lecture recordings, study time, backup folder | ✅ |
| [3D models](#3d-models) (PRC and U3D): views, parts, cuts, measuring, animations, export | ✅ |
| Tablet layout: three columns, file preview, floating pen case, side panels, resizable columns | ✅ |
| Diagnostics log of open, render and save timings, exportable from Settings | ✅ |
| Direct installs verify the APK’s SHA-256 and signing certificate before updating; a version history in Settings | ✅ |
| 32-bit ARM (armeabi-v7a) APK, available for testing on phones with 32-bit Android | 🚧 Experimental |
| [Interface languages](#right-to-left-languages) · [Add a language](#translating) | ✅ |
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

**New languages are welcome.** The source strings are in [`apps/pdfcraft-android/android/app/src/main/res/values/`](apps/pdfcraft-android/android/app/src/main/res/values/).

* copy the `strings*.xml` files to a `values-<language>` folder beside it: `values-fr` for French, `values-pt-rBR` for Brazilian Portuguese
* translate the text between the tags; keep each `name`, the placeholders (`%1$s`, `%2$d`, which you may move) and escapes such as `\'`
* check it with `python3 scripts/translation_status.py`
* open a pull request; a partial translation is welcome as a draft

The new language then appears in Settings › App › Language by itself. The full guide is [docs/TRANSLATING.md](docs/TRANSLATING.md).

<br>

## About this project

PdfCraft X is a **personal, independent project**. It is an unofficial fork of [PdfCraft Android](https://github.com/bearcraft-studios/pdfcraft-android), and its PDF engine comes from the desktop [PdfCraft](https://github.com/storytold/pdfcraft). It is developed separately from both, is not affiliated with or endorsed by the ArtCraft Team or the upstream maintainers, and its builds are not official PdfCraft releases. Many thanks to the upstream authors for the engine and the original app.

The project is open to development and **contributions are welcome**:

- **Bugs and ideas:** open an [issue](https://github.com/MohamedRef/pdfcraft-android/issues). A diagnostics log (Settings › About › Diagnostics › Share) makes a bug much easier to fix.
- **Code:** read [AGENTS.md](AGENTS.md) first, then open a pull request. Titles follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`…), and every check must pass before merge.
- **Translations:** see [Translating](#translating).

<br>

## License

The code is under [MIT](LICENSE-MIT) OR [Apache-2.0](LICENSE-APACHE), at your option. Third-party code, fonts and models listed in [ATTRIBUTION.md](ATTRIBUTION.md) and [NOTICE](NOTICE) keep their own licences, and the upstream brand assets are not covered by these licences.

<br>

<p align="center">
  <b>A ⭐ on GitHub helps other people find PdfCraft X.</b>
</p>
