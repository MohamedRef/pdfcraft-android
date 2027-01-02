# PdfCraft Android - development handover

## CURRENT STATE — 2026-12-12

- Engine: upstream PdfCraft v0.23.0 ([`ANDROID_ENGINE_0.23.0_UPGRADE.md`](ANDROID_ENGINE_0.23.0_UPGRADE.md)). Eight fixes from upstream main are taken early (#1292); the full sync waits for upstream 0.24 (#1025).
- Release target: 2027.1.1 (2027010012), stable channel. Next release: 2027.1.2.
- APKs: each release publishes the main `arm64-v8a` APK (`pdfcraft-android-<version>.apk`, build `base*10+2`) and, since #1090, an **experimental** 32-bit `armeabi-v7a` APK (`pdfcraft-android-<version>-armeabi-v7a.apk`, build `base*10+1`), each with a `.sha256`. The in-app updater offers each install only its own ABI's asset. Release notes' Installing section names both; their Known limits say the 32-bit APK has a smaller memory space (very large books, big saves and the scanner's models fail sooner) and has not run on a real 32-bit phone unless a document says so.
- Scanner: the scanner in `io.github.artcraftandroid.pdfcraft.scanner` (app code under `apps/pdfcraft-android/android/app/src/main/java/io/github/artcraftandroid/pdfcraft/scanner`, Rust in `apps/pdfcraft-android/scan`). The old Compose scanner was deleted in #898, and its tracking issue #286 was closed on 2026-11-30; it stays only as history. Scanner state and rules: [`ANDROID_SCAN_HANDOVER.md`](ANDROID_SCAN_HANDOVER.md).
- Languages (2026-12-11): English and Arabic ship; new languages are welcome and need only a `res/values-<code>` folder, which the build adds to Settings by itself (`BuildConfig.LANGUAGES`). Guide and rules: [`TRANSLATING.md`](TRANSLATING.md); agent rules in `AGENTS.md`.
- Sections below are newest first within each kind, and record what was true on their date.

## Saved drawings and own stamps (#1424, 2027-01-02)

Host tests, and the real app driven on a computer; nothing here was tried on a phone.

- **What is kept:** `SavedMarkStore` (`files/saved-marks`) holds a drawing as its comments' XFDF with a PNG of it, and a stamp as its PNG. Kind, id and size are in the file's name; there is no index to lose. Deleted ones wait in `removed` for Undo, until the next deletion or start of the app.
- **Saving (`SavedMarksController.saveDrawing`)** starts from the lasso's own clip (`clipOf`). Unsaved strokes and saved comments are put together on a blank page that is closed again, so the reader's document is never touched and placing is one `comments_paste`: one Undo step. Replies are left out.
- **Turned pages:** a drawing is kept upright, as it was seen, and turned again for a page with `/Rotate`. Rectangles, ovals, text boxes and stamps inside a drawing are not turned by the engine, so they stay as the file has them there.
- **Placing (`edit`)** keeps the mark inside the page and makes one larger than the page smaller. From Draw it goes through `documentEdit`, as every Draw edit must; from Comment's Stamp through `runTool`. Stamps use the engine's `stamp_custom`.
- **Light ink** made for dark paper gets a dark preview (`showsInk`).
- **The lasso's menus** use `menuAtScreen`, which moves a menu left when it would run past the right edge: with "Save for reuse" it has six buttons.
- Not part of the app's own backup file.

## Draw: open a space between written lines (#1422, 2027-01-02)

Host tests only, in the real app on a computer; nothing here was tried on a phone.

- **Where:** Draw > Lasso > Space (`ViewerController.spaceMode`, only with `lassoMode`; setting `lassoMode` always turns it off). `InkSpace.kt` has the rules, `DrawLayer` the gesture.
- **What moves:** what the lasso can take on that page (`lassoTargets`) and the drafts, when their middle is below the line (`inkBelow`). Text printed in the PDF, text markups, sticky notes, locked comments and Fill & Sign marks stay. Links put on handwriting stay too, as when the lasso moves it.
- **Where the line falls:** `inkSpaceLine` takes the widest gap within 12 dp of the touch that the fewest strokes cross, so Arabic letters keep their dots.
- **End of the page:** `InkSpacePlan.room` is what is left under the lowest stroke that moves; `InkSpace.by` never passes it, and the app says so.
- **One Undo:** drafts move through `drafted`, saved comments through `documentEdit` with that edit as `with`. What is below is planned again on lift when the document changed meanwhile.
- **While dragging:** saved ink is cut out of a render of the page and moved (`InkSpacePreview`), and stays until the edit's own page is drawn.
- `comments_edit_many` takes up to 4096 comments, since each stroke is one. `render_page_hiding` has the same limit.

## Split view: the same document at a second place (#1420, 2027-01-02)

Host tests, and the real app driven on a computer; nothing here was tried on a phone or a tablet.

- **One document, two places.** The split button offers the document in front as well as the other open ones. `OpenDocument.second` (`SecondPlace`) is a second `ViewerState` and a second `PageImages` over the same engine document: the file is never opened twice. Its images are kept up to half of a document's own budget, and `closeSecond` lets them go when the half closes, or the document leaves the front or closes.
- **Images are not shared between the halves.** A `PageImages` key has the page and the zoom level, not the width it was made for, so one cache under two widths would render the same pages over and over.
- **The second half is for reading.** No tools, no tap that moves editing, no Copy an area. Edits made in the first half show there, since both draw `pageGenerations`; what is drawn but not yet added (drafts) shows in the first half only. Go to page on its bar moves it alone.
- **Code that redraws pages without an edit** (layers, hidden comments) must call `OpenDocument.redrawPages`, not `images.invalidate`, or the second half keeps the old look.
- **Automatic two pages** count half the window while two documents, or two places, are side by side, so a half shows one readable page. Two pages chosen by hand stay.
- The page mode, side-by-side pages, direction and fit to width follow the first half. Trimmed margins do not: they are measured on the pages the first half shows.

## Reopen a closed tab, and the Files tab's order (#1421, 2027-01-02)

Host tests only; nothing here was tried on a phone.

- **Closing a tab by hand offers Reopen.** `TabsController.close` records the tab and its place (`ClosedTab`) and `offerReopen` raises the message. It has no owner on the message board, since the next tab or Home comes to the front under it. Anything that opens, renames or deletes that file calls `forgetClosed`, which takes the message away. Details: [`ANDROID_TABS_SPLIT_VIEW.md`](ANDROID_TABS_SPLIT_VIEW.md).
- **The clean-up of Recent keeps the closed tab's file** (`sourcesToKeep`): its access and copy must outlive the close for Reopen to work.
- **No offer** when changes were discarded or saved as a copy, when the app goes back to the one that sent the file, or after Close all and Close others.
- **The Files tab's order** is `HomeController.filesSort`, kept in the app's preferences like the Library's and Starred's.

## My details in forms (#1423, 2027-01-02)

Host tests, and the real app driven on a computer with an English and an Arabic form; nothing here was tried on a phone.

- **What is kept.** Name, phone, email and address (`SavedDetails`), in the app's private settings, which no backup or transfer includes. Their values are never logged: the log has only how many fields were filled. Deleting them also removes them, the name's parts and the unspaced phone number from the words typed before.
- **Where.** In Fill & Sign: above the keyboard while a field or a placed text is typed (`OfferBar`), and in the bar's My details. Also Settings > Forms. Nothing goes in without a tap, and reading is left alone (#1418).
- **What a field asks for** (`FormMeanings.kt`): the form's own description of it; else the words printed beside or above it (Arabic from the right, others from the left), then its name. English, Arabic, Spanish, French and German words. A word such as employer, father or emergency makes it somebody else's.
- **Fill all** uses the first field for each detail, only while blank, and stops at a second name, from where a form is about another person. A detail too long for its box is left out, never cut. It is one undo step; if the form refuses a value, the fields go in one by one and the message says how many were refused.
- **Known limits.** An emergency contact with a phone but no name looks like the reader's own phone. City and postcode on their own are not filled. At most 600 text fields are read.

## Form fields while reading (#1418, 2027-01-01)

Host tests, and the real app driven on a computer; nothing here was tried on a phone.

- **Reading shows the page as it is.** Fields are tinted and take taps in Fill & Sign only (`drawFieldTints`, `EditController.tapField`'s `filling`). While reading, a tap on a field is the page's; only a signed signature (its details) and a button that leads to a page or a web address still answer. A button that would change the form says to open Fill & Sign.
- **Ways in:** the Fill & Sign tool, and "Fill in form" in the long-press menu of a blank field, which opens that field.
- **The page's lines stay under the text.** `render_under_field` draws the page without the field's widgets, and `FieldEditor` types over that. A field with its own fill gets that colour; where dark text could not be read, the plain box is used as before. Night Mode inverts both.
- **One finger scrolls in Fill & Sign** (`OneFingerScroll`), since forms are now filled in there. Leaving the tool keeps what is typed in the open field.

## Read Aloud on scans, and four more (2027-01-01)

Host tests, and the real app driven on a computer; nothing here was tried on a phone.

- **Read Aloud on pages without text:** the view goes only to pages that have something to read. When there is none from the starting page to the end, `ReadAloud.onNoText` ends it where the reader is, says so and offers Recognize text (not for a file that can't be edited); once a page got its text, reading starts from the same page (`OcrState.then`). A book whose last pages are pictures or blank ends as before.
- **Read Aloud on encrypted files** follows the file's own permission to copy text (`allowsCopying`), as copying and export do, instead of refusing each one.
- **Reading mode's "‹ Page N"** reads the page again before it scrolls there: more than `ReaderTexts.KEPT` pages away its text was let go, and the place in it with it.
- **Link peek** wears Night Mode and the warm filter; the engine already draws the other reading colours.
- **Library search in Korean** compares whole syllables, also those written as separate letters. `KEY_VERSION` is 2: each document's key is made once more from its stored text, without reading the PDF.

## Reading mode as a place to work, and five more (#1404 to #1408, 2027-01-01)

Host tests, and the real app drawn on a computer; nothing here was tried on a phone.

- **Reading mode knows its page (#1404).** `ReaderLine.glyph_of_char` says which glyph of the page each character came from, and `ReadGlyphs` carries that through joined lines, paragraphs and pages. Everything else stands on it: a selection in reading mode is an ordinary `Selection` on the page, so copy, highlight, translate and the rest are the same code; links, highlights and Find's hits come back the other way through `glyphs_in` and are drawn by `ReaderInk`. Anything new to be shown in the text should go through `ReaderInk`, not a second overlay.
- **Places in it** are asked for with `ReaderState.target` (a page, a height or a glyph). A link leaves "‹ Page N" (`ReaderState.back`), which goes by itself once the reader is far from where the link led. A change of the document renews the text in place, so a highlight or Undo doesn't move the reader.
- **Find stays in reading mode.** Replace is not offered there: it edits the page, which isn't showing. A hit in a header that reading mode leaves out goes to its page.
- **A page that is a picture** offers to recognize its text (`AppViewModel.recognizePage`), in the language last chosen in Recognize text, and doesn't change those options.
- **Paragraphs:** a line that ended only because the next word had no room goes on in the next, however much of it is bold. Headers that hold the page number are compared with the pages up to two away. A number in an Arabic line no longer cuts it (`run_sides`): its first digit is its far side.
- **Export's tables (#1405)** come from the ruled lines first (`crates/export/src/grid.rs`, now shared with reading mode's `reader_tables.rs`), then from text that lines up as before.
- **Selection over pages (#1406):** `Selection` holds one run for each page. Highlighting one that covers several pages adds one comment to each, so each is its own Undo step; Replace and the other actions on one piece of text are left out.
- **Library (#1407):** rows show the first page, and the order (name, added, opened) is kept.
- **Read Aloud's stop timer (#1408)** is `StopTimer`: it goes by the clock, playing or paused, pauses the voice at the end so reading goes on from there next time, and is off again when Read Aloud closes.

## Tables in reading mode (#1399, 2026-12-31)

Host tests only; nothing here was tried on a phone.

- `reader_tables.rs` finds a table from the ruled lines the page draws (`Document::page_rules`): lines that touch are one grid, a missing line joins two cells, and a grid with hardly any text (a chart) is no table. The cells take the page's own glyphs, so mixed styles in a cell don't matter. The export's finder (`crates/export/src/layout.rs`, `tables`) goes by text that lines up instead and breaks on such cells.
- `ReaderTable.kt` shows it: across the screen where every word still fits on a line, else scrolled sideways, from the right for a right-to-left table. "Tables: a card for each row" in Reading preferences is the owner's second choice (`ReaderState.tableCards`, kept for the next file); the table is the default. A table whose rows would not make sense as cards (many columns, or unnamed ones) stays a table.
- Not covered on purpose: tables with no lines, or only horizontal ones. Text that lines up can be ordinary columns.

## Replace and other spellings (#1377, 2026-12-31)

Host tests only; nothing here was tried on a phone.

- Find passes over accents and Arabic spelling; Replace must not do so silently (علي and على are one spelling to Find). While Replace is open the hits are the letters as typed, and its bar lists the other spellings found with their counts. A chosen one is highlighted, counted and replaced with the rest, in the same undo step.
- Each hit carries how the page writes it (`SearchHit.spelling`, empty as typed). `SearchState` keeps every hit and shows those that would change; the engine gets the chosen spellings as `also` in `text_replace` and matches each as typed. Nothing is folded in the replacement itself.

## Page numbers in headers, flashcards and Find (#1371, 2026-12-31)

Host tests only; nothing here was tried on a phone.

- **Read Aloud:** a page number on the header's or footer's line is known by its distance from the page's index (`SpokenPages.numbered`): "12 The Nile" and "13 The Nile" on pages next to each other are one header. One word before a number ("Question 3") is said, unless a mark stands between them.
- **Flashcards:** their pages follow edits with the reader's bookmarks (`SettingsController.followPages` to `Flashcards.follow`). A deleted page's card stays without a page; `OpenDocument.lostCards` gives it back on Undo.
- **Anki:** the exported file is as before, so any Anki profile reads it. The import puts the blank back from front and back (`Flashcards.withBlanks`), only when the card then shows exactly the same, and skips Anki's columns for type, deck, tags and id.
- **Find:** accents are passed over in the page and in the query (`plain_letters`), also with Match case. Redaction still takes the letters as typed; for Replace see #1377.
- Library search read a Korean syllable as its first consonant only; done on 2027-01-01.

## Reading mode, Read Aloud, bookmarks and quizzes (#1346, #1348, #1349, #1351, 2026-12-30)

Found by reading the code and covered by host tests; none of it has been tried on a phone yet.

- **Bookmarks (#1346):** `page_objects` gives each page a number that stays with it. `AppViewModel.refresh` compares the numbers after every edit that may touch pages, so the reader's bookmarks follow without a rule for each page tool. A deleted page's bookmark waits in `OpenDocument.lostBookmarks` for Undo; closing without the changes goes back to `filePageObjects`.
- **Reading mode (#1348):** `ReaderTexts` reads pages before they are scrolled to; one that comes in while it is on the screen leaves the page under it in place. The type chosen last is the next file's too. `FollowVoice` keeps the paragraph Read Aloud is on in view and marks it, and leaves a reader who scrolled away alone until the next paragraph. The Contents mark uses how far down the page the reader is (`outlineCurrent` with `tops` and `down`).
- **Read Aloud (#1349):** `SpokenPages` leaves out headers, footers and page numbers that come back on a page nearby, and says a sentence that goes on over the page in one go (`turnPage` moves the reading on when the voice gets there). A saved place counts the paragraphs that are said, so one from before may be a paragraph off, once. From Android 13 the notification's buttons are the media session's: a new one goes in `ReadAloudService.playbackState` too. Listening counts as study time.
- **Study (#1351):** a quiz covers a highlight's own lines (`StudyMask.boxes`). Anki's `{{c1::answer::hint}}` and answers over several lines are blanks. The place to go to in a file about to open names its file (`PendingSearch`).

## Arabic typed into a PDF (#1359, #1363, #1367, 2026-12-31)

Host tests only; nothing here was tried on a phone.

- **The face:** `assets/craft-fonts` is a small craft-fonts checkout with two faces, Noto Sans Arabic Regular and Bold (OFL-1.1, 190 KB each). `.cargo/config.toml` points `CRAFT_FONTS_DIR` at it, so every build has it; a `CRAFT_FONTS_DIR` in the environment wins. There is no Japanese, Thai or Hebrew face, so a test that needs one asks for that face, not for `CRAFT_FONTS.is_empty()`.
- **Where it draws:** Add text, edited paragraphs and Replace already shaped Arabic when a face is there. Form fields (also list boxes and combs, whose cells fill from the right), text boxes, Fill & Sign text, headers, footers, watermarks, typed signatures and the text of a visible signature now do too, through `is_shaped` in `crates/fonts/src/shaped_text.rs`. A form's own font is never used for Arabic: it would leave the letters apart and backwards.
- **Order:** each line follows the bidirectional algorithm. A wrapped line of a right-to-left paragraph that starts in Latin gets a U+200F from `wrap_with`, which is never drawn.
- **Side (#1363):** a PDF's alignment 0 means both "left" and "nobody chose", so Arabic that reads right to left (`starts_at_right`) starts at the right there: form fields, list and combo boxes, text boxes and the text of a visible signature. Each paragraph goes by its own first letter. Centre and right are kept. Add text (`page_add_text`) keeps the alignment it is given.
- **Bold (#1363):** the functions ending in `_weighted` take whether the font beside the Arabic is bold, and then shape it with `ShapedScript::ArabicBold`. Measure and draw with the same weight, or lines wrap in the wrong place. Headers, watermarks, labels and signatures have no bold.
- **Labels (#1363):** a line's caption, a measurement's label, a stamp's "By" line and a push button's caption go through `show_label` or `draw_lines`. A redaction's overlay text gets Type 3 fonts of its own on the page (`PCRed…`, `overlay::prepare`), prepared before anything changes and counted in the overlay budget; the check after a redaction knows the overlay stream by its digest, as before.
- **Fonts are objects (#1363):** `store_streams` stores each Type 3 font as an object of its own. Written in place, as the first version did, it made a redaction refuse any page whose form fields or text boxes held Arabic, or whose flattened content did.
- **Page information beside printer marks (#1367):** the name and the date go in directional isolates when they hold Arabic, so name, page and date stay in that order from the left. `PrinterMarks::content` is the standard font's part only; `add_printer_marks` adds the fonts, shared by the marked pages.
- **XFA text (#1367):** `Face::width` in `crates/xfa/src/text.rs` measures Arabic as it is shaped, so a form wraps, sizes and scales it by its real width. A right-to-left paragraph starts at the right unless it is centred, and its first-line and hanging indents are at the right. A line in one face is one span, put in order when it is written; a line in several faces is split into runs from the left (`visual_parts`), each with a direction mark when its own first letter would mislead. The whole form shares one set of Type 3 fonts (`PCXf…`). An Arabic caption to the right of a check box stays beside the box.
- **XFA limits:** the shaped words are remembered per thread (`SHAPED_WIDTHS`), and a shaped character counts 32 times in the draw budget, because each has a place of its own in the page. An XFA form that an older version laid out and saved keeps its `?` until something lays it out again (a script, an added row): a saved layout isn't made again on opening.

## Right-to-left export, Edit PDF, forms, Compare and Combine (#1357, #1358, 2026-12-30)

Host tests only; nothing here was tried on a phone, and no real Word, Excel or PowerPoint has opened the Arabic files yet.

- **Office export in Arabic (#1357):** a page most of whose letters are right-to-left is laid out as its mirror image (`reading_side` in `crates/export/src/layout.rs`), so everything that follows text from the left follows it from the right. A page with turned text is left as it was. Left-to-right pages take the old path untouched. The rows come in reading order from `right_to_left_row` (`crates/edit/src/text_regions/grouping.rs`), which only reading blocks use: Edit text keeps its runs.
- **Coordinates:** engine rectangles named `rect` with "origin bottom-left" are the page's own and wrong to draw on a cropped or turned page. Compare and Detect fields now read `view_rects` / `view_rect`. `text_edit`'s `dx`/`dy` are the page's own too: `onPage` turns a drag on screen into them.
- **Refused text:** `runTool` has `onRefused`; whoever clears what was typed before the engine answered must give it back there. A form field keeps refused text in `EditController.refusedText` and doesn't send it again unchanged, so the field can always be left.
- **Digits in forms:** a value the form refuses is tried once more with `plainDigits`. A value it takes is never changed.
- **Check boxes:** turned on by their own export value, not `true`: Yes and No can be one field.
- **Pictures:** `Pictures.shownSize` is the size after the camera's rotation, as the engine draws it. Replace fits the new picture inside the old one's box (`replacedRect`), as a second undo step; a cropped or stretched picture keeps the box.
- **Passwords:** Combine asks before it starts (`passwordFor`); Insert pages takes them from an unlocked temporary copy (`unlockedPages`), only when the file allows copying.
- Formatting kept per paragraph (`editFont`, `editAlign`, `editUnderline`, spacing) is forgotten on undo, redo and when another document shows.
- Not done: in Prepare form, several boxes under one name act as the first.

## Draw, notes and lectures: faults found by reading (2026-12-30)

Most were reproduced in the real app on a computer (Robolectric with the host engine) before and after the fix; none of it has been tried on a phone yet.

- **Undo in Draw:** a change to saved ink made while drafts wait is a `DraftInkEdit.OfDocument` among the drafts' edits, so Undo goes newest first. Any new Draw edit goes through `documentEdit` (pass `with` when the same gesture changed drafts) and any change to drafts through `drafted`.
- **Lasso:** saved ink and shapes are tested by their line (`inkLassoHitsSaved`), not their box; the ink's lines come from the engine, so a loop is answered through `whenLoopKnown`, which also waits for an edit under way.
- **Eraser:** shapes drawn in Draw are annotations, not ink. It removes them whole when it touches their line (`shapeOutline`), never study tape. `CommentInfo.points` has the corners or ends of polygons, connected lines and lines.
- **Zoom pad:** touches come through `eachPadTouch`; it erases with the eraser, and a resting palm no longer blocks the pen.
- **Lectures:** a stroke keeps the moment it was begun (`InkStroke.lecture`; copies of a stroke must carry it) and `lectureWritten` marks it on save, also after the recording has ended.
- **Typed notes and voice comments:** leaving the bar or the sheet posts what is there. Only an empty note, or Delete, throws it away.
- **Voice recorder:** an error from the microphone or a full storage ends the recording by itself (`VoiceRecorder.capturePcm`, `failures`), and what was recorded until then can be heard and posted.

## Saving, Home and sharing (#1318 to #1328, 2026-12-30)

Found by reading the code, host-tested only; nothing here ran on a phone.

- A save never writes over another app's changes: `OpenDocument.originalPrint` is what the original held when it was opened or last written, and `DocumentFiles.writeOriginal` compares it first. A mismatch leaves the file alone, keeps the changes in PdfCraft (`WriteAccess.CHANGED_ELSEWHERE`) and offers Save a copy. Anything new that writes a document's original goes through it.
- One file opened under two addresses goes to the tab it is open in (`DocumentFiles.sameFileAmong`: same path in shared storage and same bytes). Chat and mail files keep their own copy.
- A copy the viewer goes on in waits for the edits on their way (`AppViewModel.awaitPendingEdits`) and takes in what was drawn while it was written.
- A file with changes only PdfCraft has stays in Recent, and a rename takes those changes and the ink journal along.
- `OpenDocument.backupOwed` gives each change one backup. Versions waiting to be copied out have a `.base` note in `cache/backup`, so the next start finishes them.
- A failed save is tried again by the next one instead of staying read-only for the visit.
- A folder's grant stays while On this device (`LocalFiles.isAdded`), backups or scan sync use it. Folders added before this change are known only once they are picked again.
- Up to five PDFs shared together open, each in its tab.

## Organize pages: Export as (#1308, #1309, 2026-12-29)

Covered by host tests; none of it has been tried on a phone yet.

- **More > Export as…** exports the ticked pages, with Save and Share: one new PDF or a PDF for each page, JPEG, PNG, WebP or TIFF at a chosen resolution, or Word, Excel, PowerPoint, RTF, a web page, Markdown or plain text. It opens on the choice used last. Extract to new PDF stays as the one-tap way. The ticks and the grid stay after an export.
- `PageExport` (`ExportPages.kt`) is the one list of formats; Tools > Export PDF reads its pictures and documents from it too. `ToolsController.exportPages` hands each to the code that already made it.
- **WebP** isn't an engine format: the page's PNG is drawn on white and turned into WebP on the phone (`pagesToWebp`), smaller when a page is past WebP's 16,383 pixels a side or 40 million pixels, which the "lower resolution" message says.
- `doc_export_office` takes `pages` as `doc_export_text` does. **Excel** was listed in Export PDF but the engine had no such format, so it always failed; `crates/export/src/xlsx.rs` now writes it: a sheet per page, tables as cells, other text a row each, no pictures. Only a number that can be read one way (`12.50`, not `1,234`) becomes a number; the rest is text, never a formula.

## Engine fixes taken early from upstream main (#1292, 2026-12-27)

The engine stays on v0.23.0. Eight defects fixed on upstream main after it were shown here with upstream's own tests, then fixed by taking those commits. Each changed file names its commits in `android-engine-provenance-lock.json`; at the 0.24 sync, drop these entries and take upstream's files. None of it has run on a phone yet.

- **Redaction:** a drawing with a colour operator inside its path, or split across content streams, no longer survives under an applied mark.
- **Edit text:** sizes and ranges on Arabic and Hebrew lines (`900 × 2100`, `1.5-2.5`) read back in the order typed.
- **Copy and search:** a stamp or label over text of another size no longer mixes its letters into it.
- **Delete pages:** bookmarks of deleted pages go, headings with other children stay; a field or signature another page still shows stays in the form.
- **Compress:** a resized image gets its own transparency mask instead of changing one that another image shares.
- **Viewer:** bitmap (1-bit Type 3) fonts are averaged when shown small, so thin strokes stay.
- **Page labels:** a style or start given by reference is kept.

Old and new builds were compared on the 1,135 PDFs of the pdf.js test set, the first three pages of each at 100%: 1,269 pages. 12 pages draw differently, all of them bitmap-font pages. 11 pages read differently: most separate a stamp or label from the text under it, but two put a small part of a word or a formula on a line of its own (`perf_text_transformed`, `issue13211`).

## Redaction in Arabic, lectures, backups, printing (#1281 to #1286, 2026-12-27)

Found by reading the code and covered by host tests; none of it has been tried on a phone yet.

- **Redaction (#1281):** Find and mark shows **Arabic however it is written** when the words typed have Arabic (on to begin with; `plain_arabic` of `redact_mark`). The marks are looked over before Apply as always. Patterns (phone, date, card) read Arabic and Persian digits too. `allow_none` lets the app say "no matches" in the reader's language.
- **Lectures (#1282):** sound is recorded as ADTS AAC (`<id>.aac`), which can be read however recording ends, and `Lectures.finish` puts it in an `.m4a` as it is. `Lectures.recover` finishes at the next start what the app was closed in the middle of. Never record straight into an MPEG-4 file again: it is unreadable until `stop()`.
- **Waveforms (#1286):** `<id>.levels` keeps a byte of loudness for each quarter second of a lecture. `SeekWaveform` draws and seeks lectures and voice comments; lectures from before have no levels and keep the slider. Settings > About shows the GitHub page near the top.
- **Backups (#1283):** `BackupOwners` says which document each backup folder belongs to, so two files of one name keep their versions apart. Anything that needs a document's folder asks `BackupController.folderOf`, not `BackupNames.base`.
- **Print and Compare (#1284):** `AppViewModel.withPassword` asks for the password of a file that isn't being opened. Print from Home asks for it, respects "printing not allowed" and prints an unlocked temporary copy. The copy for Android's print system is made off the main thread.
- **Numbers (#1285):** decimal fields are read with `decimalOf`, never `toDoubleOrNull`: people type Arabic digits, `٫` and commas.

## Organize pages: split in half, slide to select, quick selection (#1290, 2026-12-27)

- **Split pages in half** (More): engine tool `page_split_half` (`Edit::SplitPages`, `crates/organize/src/halves.rs`). Both halves draw the same content with a crop box each, so a scan isn't recompressed; the hidden side stays in the file, as with Crop. Comments, links and fields go to the half they are on (a shape across the cut is on both), and bookmarks, links and page labels follow. Applying redactions on one half also clears the marked place from the other half, where it is hidden, unless that half's content was edited since the split.
- **Slide to select:** while organizing, holding a page that isn't ticked selects from it to the finger; holding a ticked one moves the ticked pages as before. **Quick choices:** `PageSelect.kt`; a second tap on the lit one clears the selection (owner's request).
- `PagesSelectScreenTest` drives the real screen with touches and no engine. Set `PDFCRAFT_PICTURES=<folder>` to have it save pictures.

## Everyday basics: crop, Organize pages, signature, forms, Create PDF (#1273 to #1277, 2026-12-26)

Found by reading the code and covered by host tests; none of it has been tried on a phone yet.

- **Crop (#1273):** the app sends the frame as `fractions` of the page as shown, and `page_set_box` applies them to pages of any size and rotation in one Undo step. The frame's drag is `cropDrag` in `CropFrame.kt`: only the held sides move.
- **Organize pages (#1274):** ticks are page numbers, so any new page tool on that screen must keep them right: `ticksAfter` in `PageTicks.kt` handles every change of the document, and a tool that reorders pages calls `tick(...)` from its `onDone`. A step that can't be followed clears the ticks. Columns follow the width; documents of 30 pages or more get a handle to drag.
- **Signature (#1275):** the pad and the saved picture draw with the same `SignatureInk`. A signature from a picture goes through `cutOutSignature`, which measures the paper's brightness around each spot.
- **Forms (#1276):** anything that leaves the front document calls `editor.commitField(doc)` first, so what is typed in the open field is kept.
- **Pictures and files (#1277):** files the engine makes pages from are read with `copyInForEngine`, which converts HEIC, HEIF, AVIF and WebP. Word, Excel and PowerPoint are no longer offered for Create PDF and Combine: converting them needs LibreOffice.

## Choosing several rows and Select all (#1271, 2026-12-26)

Every list that holds files, scans or marks now chooses rows the same way (`ui/Selection.kt`): a long press ticks a row, a tap ticks more, the bar at the top counts them with **Select all / Select none**, and the actions sit along the bottom with their names. Select all covers what the list shows (its tab, search, folder or filter), and a row that leaves the list is unticked, so no action reaches a row out of sight.

- Home (Recent, Starred, On device; list and grid), On this device and Search: Share, Combine, Star, Remove from recent, Delete. The list's ⋮ also has Select all.
- Scanner tab: Share, Move to folder, Delete (see the scan handover). Library: Share, Collections, Remove from library.
- In a document: Comments (Copy, Delete; locked ones stay), Bookmarks, Attachments and Edit contents (Delete). The lasso's tap on an empty spot offers Select all for the page. Detected form fields have Select all / none.
- Engine tools `comments_delete`, `bookmarks_delete` and `attachments_delete` delete several as **one Undo step**. Deleting a comment takes its replies and pop-ups with it and moves the places after it, so `plan_deletions` works the places out together; `comments_edit_many` with `delete` uses it too (it could delete the wrong comment before).
- A new list should use `Ticks`, `SelectionTopBar` and `SelectionActions` rather than its own.

## Read aloud, flashcards and Find corrections (#1253, #1254, #1255, 2026-12-25)

- `ReadAloud`: every change of place (next paragraph, skip, a tapped word) goes through `move`, one after another, and speaks at its end only if reading is still on. Don't call `speakCurrent` after a page load any other way: a pause pressed meanwhile would be undone. A run longer than a voice takes is cut by `VoiceScripts.fitting`. The place is kept at every paragraph. Reading holds audio focus and pauses when headphones come off.
- `ReadingBlock.glyph_of_char` has one entry for each UTF-16 unit. `reading_blocks` joins a word divided at a line end and Chinese or Japanese lines. `ArabicForms` turns presentation forms into letters for the voice, Copy, Share and flashcards; Find from a selection keeps the page's own characters (`pageText`), because Replace is exact.
- `Flashcards.putAll` changes a card in its place in the file; the review queue goes on through `requeue`, which keeps the cards answered Again. Import follows Anki's `#separator` and `#html` lines.
- Find brings a hit into view with `ViewerState.reveal` in every page mode, and searches again (`SearchState.again`) when a change is not limited to one page.
- Host tests only: the voice, audio focus and headphones were not tried on a phone.

## Search in Arabic (#1228, 2026-12-23)

- Find reads Arabic as one spelling: marks and tatweel are passed over, the forms of alef, yeh, heh and waw are one letter each, presentation forms are their letters and Arabic digits are digits. Engine: `crates/render/src/text/arabic.rs` through `PageText::find_plain_arabic`. Everything in the app outside an open document (Library index, file names, the marked words in a results list) uses `SearchFold.kt`, which must keep the same rules; `SearchFoldTest` and `the_find_bar_reads_arabic_however_it_is_written` hold the same pairs.
- Find and Replace and redaction must stay on `find_opts`: they change what they match. While the Replace row is open the find bar searches exactly too (`SearchState.exact`).
- Both page search keys (#812) are folded, so a page is never skipped for a query the freer search would find. Host tests only, not tried on a phone.

## Search inside every file and scan (#1230, 2026-12-23)

- The Search tab lists files by name, then what is inside: saved scans (title and recognized text, always) and, with Search inside documents on, every PDF of this device, Recent and Library (`indexTargets`, each once). There is one index, Library's (`LibraryIndex`), and one switch; nothing else builds a second one.
- Each document has a `.json` (text as written) and a `.key` (signature, folded text). A search reads the keys and opens the JSON only of documents with the words. Raise `KEY_VERSION` when `SearchFold` changes: keys are made again from the JSON, without reading the PDFs. A key without JSON is a locked, damaged or over 300 MB file, not tried again until it changes. Indexing stops at 500 MB in all.
- A scanned PDF without a text layer, and a scan whose text was never recognized, are found by name only: nothing runs text recognition in the background.
- A scan hit opens the scanner at its page (`ScanActivity.EXTRA_PAGE_INDEX`). Host tests only, not tried on a phone; the time of a first pass over a full phone is unknown (`library_index` in the log has it).

## 3D first-frame scripts (2026-12-17)

- Preserve the original parser and preflight. Only a syntax failure permits the two legacy forms in `crates/js/src/scene3d_legacy.rs`. Recheck translated input and never repeat a script after execution starts. This applies only to 3D view setup.
- The XML adapter accepts small read-only element lists and attribute strings. Keep DTDs disabled, the input, node, attribute, depth and call limits, and the null-prototype dictionaries. An annotation can query only its own simulated scene.
- Keep the binding of the opening or script-selected camera. A Min view spans the shorter side in both orientations. Apply the binding separately from position and zoom to avoid clipping a wide model after switching to portrait full screen.
- The Android GPU viewer accepts up to eight fixed directional lights when the user chooses the model's lighting. The separate CPU renderer uses the existing preset fallback.
- Initial render handlers run once. A single directional light aligned with the camera can use the native Headlamp as the model turns. Test it with saved views and reset. Full document actions, custom menus and subsequent JavaScript events remain outside the viewer. Use the native lighting, parts and section tools when the file permits them.

## 3D viewer and saved projections (#1201, 2026-12-17)

- When rebasing the engine, preserve the named PDF projection bindings from `crates/annot` through `FrameAxis` in `crates/prc-render/src/nav`. The renderer recomputes the vertical field of view or orthographic span for the current viewport. Test a landscape annotation in portrait full screen, a saved view and pointer zoom. Numeric PS and Absolute OB still use the fallback scale.
- The vendored PRC walk can follow compact status arrays and reject a continuation that would reuse a closed edge at the next referenced vertex. Keep the traversal, array-consumption and allocation checks. When this walk fails, the fallback uses normal data and checks every edge and array. Its only retry changes the side of a collinear fork. The Android viewer warns about any remaining incomplete geometry and about unsupported scripts.
- The orientation fallback follows [Caly.Rendering.Scene3D at bc36ce58](https://github.com/CalyPdf/Caly.Rendering.Scene3D/blob/bc36ce584c08a3e701a77e61032adaa1e673f110/docs/prc-compressed-tessellation.md). Retain the MIT notice from `crates/prc-brep/LICENSE-Caly.Rendering.Scene3D` in source and APKs. The normal history is temporary. Mesh shading still uses recalculated normals.
- In exact geometry, some writers count nested surfaces. Detect this per context when a numbered reference to the most recently stored surface cannot fit the primary table. When joining coedges on a cone, keep a seam or the tip from turning a sector into a full ring. Check the bounds and inspect the result even if all faces were counted.
- A PRC instance with no explicit location inherits the first location in its prototype chain. Apply it once, under the parent. Preserve an explicit instance location even when it is identity. Check placement and size as well as counts in multi-structure assemblies.
- Some view node names end in a binary PRC path encoded as hex. Use the file structure, entity type, id and, when available, immediate product occurrence to distinguish repeated items. An isolated assembly can hide the root and explicitly show descendants. Check the initial and saved views for both triangle content and PMI visibility. The file may also use plain names or older numeric suffixes.
- Exercise both the PRC crate tests and Android model tests during upgrades. Check RTL placement, full-screen controls, home and saved views, visibility, measurements and exports against the original files. Keep third-party test PDFs outside the repository.

## Android signature verification (#1028)

- The Android build uses RustCrypto `rsa` 0.10.0 for public-key verification. Private-key operations still use `aws-lc-rs`. This change leaves the APK signing identity and the F-Droid recipe untouched.
- The pinned `craft-libs` revision requires the RSA release candidate. The local `vendor/craft-pkcs7` copy uses the same revision recorded in `android-engine-source.json`, with standalone manifest fields and the stable `PublicKey` type name. The upstream blob hashes and adaptations are in `android-engine-provenance-lock.json`.
- When the shared upstream revision supports stable RSA, restore the git dependency in `crates/sign`, remove this copy and its provenance and notice entries, and refresh the lockfile. Check the Android dependency tree for both ABIs, run the signature and Android tests (including the OpenSSL fixture and tamper check), and compare the unsigned builds again.

## ENGINE v0.23.0 — 2026-11-30

- The Rust engine moves from upstream v0.22.0 to v0.23.0, with every craft-libs dependency on upstream's single revision. Method, conflicts, new adaptations and the old-vs-new page text comparison: [`ANDROID_ENGINE_0.23.0_UPGRADE.md`](ANDROID_ENGINE_0.23.0_UPGRADE.md). Owner chose the full sync on 2026-11-30.
- The renderer and the PDF writer are unchanged upstream, so this brings no open, render or save speed change. The suggested-outline engine code arrives unused; the owner wants it later as an improvement of the manual "Bookmarks from text styles" action, in its own PR, never automatic.
- Not yet run on a phone. Before calling it good: open timings on the large test book, search and text selection, S Pen ink and eraser, SAF write-back, install-over.

## ENGINE v0.21.1 — 2026-11-12

- The Rust engine moves from upstream v0.20.0 to v0.21.1 (v0.21.0 included). Method, conflicts, new adaptations and tools: [`ANDROID_ENGINE_0.21.1_UPGRADE.md`](ANDROID_ENGINE_0.21.1_UPGRADE.md). Owner chose to ship it in the next release.
- Not yet run on a phone. Before calling it good: open timings on the large test PDF against 0.0.24-beta's, S Pen ink and eraser, SAF write-back, and an install-over upgrade.

## DOCUMENT SCANNER — 2026-11-12 (history: this rebuild was replaced by the current scanner, the old one deleted in #898, #286 closed 2026-11-30)

- The scanner was being rebuilt under tracking issue #286 (`Scan S01`–`S22`). Its own handover is [`ANDROID_SCAN_HANDOVER.md`](ANDROID_SCAN_HANDOVER.md): the state of every issue, the remaining work in order, the rules, and what was learned. Read that file for scanner work; this one does not repeat it.
- Merged so far: the `pdfcraft-scan` crate and single-pass pipeline (#331, #346), the Auto look (#346), true proportions (#353), edge refinement (#356), 1-bit black and white (#359), the detector network (#360), Flatten page (#365), testing options and kept scans (#367), upright pages (#370), grain and sharpening (#373), the native preview (#376).
- **The scanner has run on the owner's phone since 13 November 2026** (0.0.27 and 0.0.28-beta, SM-S928B); what his logs showed is in [`ANDROID_SCAN_HANDOVER.md`](ANDROID_SCAN_HANDOVER.md#1a-what-has-run-on-the-owners-phone). He tests with the options and kept scans described in [`ANDROID_SCAN_TESTING.md`](ANDROID_SCAN_TESTING.md). Release 0.0.25-beta (25012) is the first to contain it.

## RELEASE 2026.12.13 (2026120132) — 2026-12-12

- The device list uses the provider authority and document ID together (#1125). Distinct providers can reuse IDs. Overlapping folders from a single provider still list a file once.
- The ARM64 build is 2026.12.13 (2026120132). Experimental 32-bit ARM is 2026.12.13 (2026120131). The package and signer are unchanged. The release title includes the verified ARM64 build number.
- Two identity tests and a JVM fixture with two synthetic providers covered matching IDs and overlapping folders. No physical phone test.

## RELEASE 2026.12.12 (2026120122) — 2026-12-12 (the owner asked to push the finished scan work and release it: "it's ok just push")

- Release PR publishes `2026.12.12` / ARM64 build `2026120122` (`pdfcraft.versionCode=202612012`), and the experimental 32-bit build `2026120121`, same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.12 (2026120122)`.
- Included since 2026.12.11: #1112 Pro Scan retrained on phone photos (grain and texture dots, coloured pens, grey fills, flash glare); #1113 book auto-capture with the app's own page-ready networks (`scan-book-ready.onnx`); #1114 Remove Shadows keeps thin print where the page was lit; #1086 per-page Undo and Redo; #1087 (#1078) reading spot kept on swipe-away; #1088 (#1079) the not-in-your-files notice once; #1091 (#1089) standing pens and one icon per tool; #1092 (#1090) experimental 32-bit APK; #1094 (#1093) Scanner database opened once on a fresh install; #1096 (#1095) Studio tablet layout; #1098 (#1097) viewer bottom bar icons; #1101 (#1100) Draw bar captions with a large font; #1103 (#1102) Home tile colours; #1104 (#1099) multi-page drag; #1106 hand icon 5% smaller; #1107 (#1105) Themed icon; #1108 and #1109 README.
- #1112, #1113 and #1114 were measured on the host on held-out photos and videos; the UI changes were tried on emulators. None run on a phone, and the 32-bit APK has not run on a real 32-bit phone. Next release: 2026.12.13.

## RELEASE 2026.12.11 (2026120112) — 2026-12-10 (the owner asked: "ادمج الجاهز على طول وصلح واعمل ريليز لو كله تمام")

- Release PR publishes `2026.12.11` / ARM64 build `2026120112` (`pdfcraft.versionCode=202612011`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.11 (2026120112)`.
- Included since 2026.12.10: #1083 (#1077) Home thumbnails drawn from the same source the viewer opens, sharp at the cell's size, tab row sticky; #1082 (#1081) Remove fingers fills a finger beside print and keeps the print; #1084 (#1080) the scanner's models are prepared before a reopened scan is flattened or enhanced.
- #1083 tried on an emulator; #1082 and #1084 measured on the host on the owner's photos and log. None run on a phone. Next release: 2026.12.12.

## RELEASE 2026.12.10 (2026120102) — 2026-12-10 (the owner asked: "ريليز جديد بقا")

- Release PR publishes `2026.12.10` / ARM64 build `2026120102` (`pdfcraft.versionCode=202612010`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.10 (2026120102)`.
- Included since 2026.12.9: #1074 (#1073) Photos opens the system photo picker or a gallery app instead of the file manager; #1075 a flattened page is flattened and enhanced once, then only read.
- #1074 was tried on an emulator only; #1075 has unit tests only. Next release: 2026.12.11.

## RELEASE 2026.12.9 (2026120092) — 2026-12-10 (the owner asked: "اعمل push لكل حاجة للريبو العام … وخليه يعملي ريليز جديد على جيتهب")

- Release PR from the terminal, one commit squash-merged as `chore(release): publish 2026.12.9 (2026120092)`, which the one-time trigger signs and publishes. `pdfcraft.versionCode=202612009`, same package ID and signer, stable channel.
- Included since 2026.12.8: PdfCraft's own Pro Scan and Color Boost networks and a from-scratch Remove Shadows; a fine-tuned page-corner network; the page route for the Curved crop and book leaves; the imported scanner pack and OpenCV removed; the scanner's package, Rust names and looks renamed, with stored data moved by `StoredNames` (see [`ANDROID_SCAN_HANDOVER.md`](ANDROID_SCAN_HANDOVER.md)).
- Measured on a Mac only (1621 Rust tests, 1274 Android unit tests, a debug APK). Not tried on a phone. Next release: 2026.12.10.

## RELEASE 2026.12.8 (2026120082) — 2026-12-07 (the owner asked: "ريليز بقا")

- Release PR publishes `2026.12.8` / ARM64 build `2026120082` (`pdfcraft.versionCode=202612008`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.8 (2026120082)`.
- Included since 2026.12.7: #1070 (#1069) folders for scans and optional sync to a picked folder (SAF, off by default; runs on opening the Scanner tab or Sync now).
- Open issues at release: #1041 (Pro Scan, owner's phone check), #1025, #1026, #1028.
- Sync was tried only on an emulator with a local folder, not on a phone or a real cloud provider. Next release: 2026.12.9.

## RELEASE 2026.12.7 (2026120072) — 2026-12-07 (the owner asked: "اعمل اصدار ليه")

- Release PR publishes `2026.12.7` / ARM64 build `2026120072` (`pdfcraft.versionCode=202612007`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.7 (2026120072)`.
- Included since 2026.12.6: #1067 (#1066) Remove fingers finds a thumb on paper tinted warm by sunlit sand.
- Open issues at release: #1041 (Pro Scan, owner's phone check), #1025, #1026, #1028.
- Not tried on a phone or tablet. Next release: 2026.12.8.

## RELEASE 2026.12.6 (2026120062) — 2026-12-07 (owner rule: no test APKs, one release after all work is done)

- Release PR publishes `2026.12.6` / ARM64 build `2026120062` (`pdfcraft.versionCode=202612006`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.6 (2026120062)`.
- Included since 2026.12.5: #1063 (#1062) drag glide in the scanner grid, #1064 (#1061) screen moves in the scanner and the app.
- Open issues at release: #1041 (Pro Scan, owner's phone check), #1025, #1026, #1028.
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.7.

## RELEASE 2026.12.5 (2026120052) — 2026-12-07 (the owner asked for a new release once all finished work was merged)

- Release PR publishes `2026.12.5` / ARM64 build `2026120052` (`pdfcraft.versionCode=202612005`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.5 (2026120052)`.
- Included since 2026.12.4: #1053 (#1052) Pro Scan sharper text edges, #1056 (#1054) no colour speckles in shadow, #1058 (#1057) drag to reorder and Organize pages in the scanner grid, #1059 (#1055) DocAligner second page finder for still photos (+~2.5 MB).
- GitHub Actions was off on 2026-12-06; #1056 and #1058 got their first runs on 2026-12-07 (dispatch plus a PR edit for the title check, then a main merge for the Merge gate).
- Open issues at release: #1041 (Pro Scan, owner's phone check), #1025, #1026, #1028.
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.6.

## RELEASE 2026.12.4 (2026120042) — 2026-12-05 (the owner asked: "اعمل ريليز لو كله تمام")

- Release PR publishes `2026.12.4` / ARM64 build `2026120042` (`pdfcraft.versionCode=202612004`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.4 (2026120042)`.
- Included since 2026.12.3: #1040 (#1039) Adjust screen crash, #1044 (#1042) shared picture opens the document and Gallery in one tap, #1045 (refs #1041) Pro Scan white paper and darker print, #1046 Remove Watermark filter, #1047 Markup Watermark, #1048 Page Title, #1049 editor tabs, #1050 Edit Text (#1046-#1050 close #1043).
- Open issues at release: #1041 (Pro Scan result waits for the owner's phone check), #1025, #1026, #1028.
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.5.

## RELEASE 2026.12.3 (2026120032) — 2026-12-05 (the owner asked: "release stable after all fijnishes")

- Release PR publishes `2026.12.3` / ARM64 build `2026120032` (`pdfcraft.versionCode=202612003`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.3 (2026120032)`.
- Included since 2026.12.2: #1037 (#1033) Find and Replace in the viewer, #1036 (#1035) dead old-scanner code and unused strings removed, #1030 (part of #1028) url and curve25519-dalek RustSec fixes, #1031 (#1029) CI tests every engine crate, #1027 (#1024) handover docs.
- Open issues at release: #1025 (waits for upstream PdfCraft 0.24), #1026 (branch cleanup, owner's hands), #1028 (rsa advisory waits for upstream).
- Find and Replace was not tried on a phone or tablet. Next release: 2026.12.4.

## RELEASE 2026.12.2 (2026120022) — 2026-12-01 (the owner asked: "اعمل اصدار على طول")

- Release PR publishes `2026.12.2` / ARM64 build `2026120022` (`pdfcraft.versionCode=202612002`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.12.2 (2026120022)`.
- Included since 2026.12.1: #1021 (#1020, #1022): in-app language switch.
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.3.

## RELEASE 2026.12.1 (2026120012) — 2026-12-01 (the owner asked: "ريليز بقا بعد ما كله يتصلح")

- Release PR publishes `2026.12.1` / ARM64 build `2026120012` (`pdfcraft.versionCode=202612001`), same package ID and signer, stable channel. First December release, so N restarts at 1. Trigger matches only `chore(release): publish 2026.12.1 (2026120012)`.
- Included since 2026.11.35: #1006 (#973), #1007 (#974), #1008 (#975), #1012 (#1009), #1013 (#1010), #1014 (#1011), #1017 (part of #1015), #1018 (#1016). All from the review of the last 30 merged PRs.
- Open issues at release: #1015 (lean-tip jump and oval tail wait for a phone test), #595 (save time, waits for the owner's phone log), #950 (SonarQube experiment, kept off main).
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.2.

## RELEASE 2026.11.35 (2026110352) — 2026-11-30 (the owner asked: "بعد ما كل حاجة تخلص اعمل ريليز واتاكد ان مفيش ايشيوز مفتوحة")

- Release PR publishes `2026.11.35` / ARM64 build `2026110352` (`pdfcraft.versionCode=202611035`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.11.35 (2026110352)`.
- Included since 2026.11.34: #946 (#945), #949 (#947, #948), #960 (Gitar findings rule), #961 (#957), #962 (#958), #966 (#965), #967 (#952), #968 (#959), #969 (#963), #970 (#964, Gradle dependency verification).
- Open issues at release: #595 (save time, waits for the owner's phone log; the working file is still rewritten in full) and #950 (SonarQube experiment, kept off main).
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.1 in December (Cairo time).

## RELEASE 2026.11.34 (2026110342) — 2026-11-30 (the owner asked: "yes new release")

- Release PR publishes `2026.11.34` / ARM64 build `2026110342` (`pdfcraft.versionCode=202611034`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.11.34 (2026110342)`.
- Included since 2026.11.33: #941 (#940), #943 (#942).
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.1 in December (Cairo time), else 2026.11.35.

## RELEASE 2026.11.33 (2026110332) — 2026-11-30 (the owner asked: "ريليز بعد كله بقا")

- Release PR publishes `2026.11.33` / ARM64 build `2026110332` (`pdfcraft.versionCode=202611033`), same package ID and signer, stable channel. Trigger matches only `chore(release): publish 2026.11.33 (2026110332)`.
- First release that 2026.11.32's Check for updates can offer in the app.
- Included since 2026.11.32: #929 (CI Gradle cache), #932 (#930, #931), #934 (#933), #936 (#935), #937 (part of #595).
- Nothing in it was tried on a phone or tablet. Next release: 2026.12.1 in December (Cairo time), else 2026.11.34.

## RELEASE 2026.11.32 (2026110322) — 2026-11-30 (the owner asked: "اعمل ريليز بعد كله يخلص", then held it for the pen, ink, Organize pages, save-speed, engine sync and bookmarks work)

- Release PR publishes `2026.11.32` / ARM64 build `2026110322` (`pdfcraft.versionCode=202611032`), same package ID and signer. Trigger matches only `chore(release): publish 2026.11.32 (2026110322)`.
- **Versioning changed (owner, 2026-11-30):** calendar versions like Batna, Steps and Kabar (`YEAR.MONTH.N`, N continuing the release titles 2026.11.29 to 2026.11.31). The version is the title, the tag (`v2026.11.32`), the APK name and the app's versionName. Base code = (YEAR*100+MONTH)*1000+N, arm64 versionCode = base*10+2. The channel is `pdfcraft.channel` (beta sets GitHub's pre-release flag). The owner made 2026.11.32 the first **stable** release (`pdfcraft.channel=stable`, GitHub latest), though nothing in it was tried on a device. The updater in 0.0.61 and older cannot read a calendar version, so this one release is installed by hand; later ones arrive in the app. Next release: 2026.11.33 (or 2026.12.1 in December, Cairo time).
- Included since 0.0.61-beta: #913 (#912, #916), #915 (#914), #917 (#506), #918 (#236), #920 (#893), #922 (#921), #924 (#923), #925 (#569), #926 (part of #595), #927 (engine v0.23.0 sync), #928 (Suggest headings).
- Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.61-beta (61012) — 2026-11-29 (the owner asked: "ريليز بعد ما تخلص")

- Release PR publishes `0.0.61-beta` / ARM64 build `61012` (`pdfcraft.versionCode=6101`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.61-beta (61012)`.
- Included since 0.0.60-beta: #910 (#909).
- Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.56-beta (56012) — 2026-11-27 (coordinator's go-ahead: batch ready)

- Release PR publishes `0.0.56-beta` / ARM64 build `56012` (`pdfcraft.versionCode=5601`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.56-beta (56012)`.
- Included since 0.0.55-beta: #895 (#891), #898 (#877), #899 (#892), #900 (part of #881), #901 (#894), #902 (#896).
- Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.55-beta (55012) — 2026-11-27 (coordinator's go-ahead: batch ready)

- Release PR publishes `0.0.55-beta` / ARM64 build `55012` (`pdfcraft.versionCode=5501`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.55-beta (55012)`.
- Included since 0.0.54-beta: #871 (#856), #878 (#859), #879 (#861), #880 (#860), #882 (#872), #883 (#862), #885 (#863), #886 (#876), #888 (#887), #889 (#864), #884 (#881), #890 (part of #877).
- Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.54-beta (54012) — 2026-11-27 (coordinator's go-ahead while the owner tests the scanner)

- Release PR publishes `0.0.54-beta` / ARM64 build `54012` (`pdfcraft.versionCode=5401`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.54-beta (54012)`.
- Included since 0.0.53-beta: #854 (#853), #865 (#855), #867 (#866), #868 (#858), #869 (#857).
- Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.53-beta (53012) — 2026-11-27 (coordinator's go-ahead while the owner tests the scanner)

- Release PR publishes `0.0.53-beta` / ARM64 build `53012` (`pdfcraft.versionCode=5301`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.53-beta (53012)`.
- Included since 0.0.52-beta: #848 (#847), #850 (#849, #851).
- Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.52-beta (52012) — 2026-11-27 (coordinator's go-ahead: the owner wants a beta when a batch is ready)

- Release PR publishes `0.0.52-beta` / ARM64 build `52012` (`pdfcraft.versionCode=5201`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.52-beta (52012)`.
- Included since 0.0.51-beta: #841 (#840), #843 (#842), #845 (#844).
- Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.51-beta (51012) — 2026-11-27 (the owner asked: "فين البيتا")

- Release PR publishes `0.0.51-beta` / ARM64 build `51012` (`pdfcraft.versionCode=5101`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.51-beta (51012)`.
- Included since 0.0.50-beta: #823, #830 (#824), #831 (#825), #833 (#826), #835 (#832), #836 (#829), #837 (#834), #839 (timings for #828, which stays open).
- Nothing in it was tried on a phone or tablet. The APK size in the notes comes from a local build.

## RELEASE 0.0.49-beta (49012) — 2026-11-26 (the owner's go-ahead: "طلع بيتا جديد")

- Release PR publishes `0.0.49-beta` / ARM64 build `49012` (`pdfcraft.versionCode=4901`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.49-beta (49012)`.
- Included since 0.0.48-beta: #811 (#810, open all search results from the match counter) and #813 (#812, Find skips pages that cannot match and searches pages in parallel).
- Nothing in it was tried on a phone or tablet. The Find timings in the notes come from a 4-core computer only.

## RELEASE 0.0.47-beta (47012) — 2026-11-21 (the owner's go-ahead: release as soon as the scanner fixes from his 21 November scan are merged)

- Release PR publishes `0.0.47-beta` / ARM64 build `47012` (`pdfcraft.versionCode=4701`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.47-beta (47012)`.
- Included: the scanner work of tracker #778: #788 (#787), #791, #792, #793, #794, #795, #796, #797, #798, #799, #800, #801, #802, #803, #804; and #789, #790.
- Measured on a computer only: drawn pages, the owner's diagnostics log and his kept scan of 2026-11-21 (numbers only; his photos stay outside the repository). Nothing in it was tried on a phone or tablet; issues #779 to #786 stay open for that.

## RELEASE 0.0.46-beta (46012) — 2026-11-20 (the owner's go-ahead after the fixes from his 20 November scan)

- Release PR publishes `0.0.46-beta` / ARM64 build `46012` (`pdfcraft.versionCode=4601`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.46-beta (46012)`.
- Included: #772 (#296), #774 (#773), #775 (#290), #776 (#549).
- Measured on the owner's diagnostics log of 2026-11-20 and his kept photos of 2026-11-19 on the Mac (numbers only; his photos stay outside the repository). Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.45-beta (45012) — 2026-11-20 (the owner's go-ahead: fix what his 19 November scan showed, then release)

- Release PR publishes `0.0.45-beta` / ARM64 build `45012` (`pdfcraft.versionCode=4501`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.45-beta (45012)`.
- Included: #760 (#758), #766 (#759), #765 (#764), #770 (#295), #761 (#549), and the #730 moves #757, #762, #763, #767, #768, #769.
- Measured on the owner's diagnostics log and kept scan of 2026-11-19 on the Mac (numbers only; his photos stay outside the repository) and on drawn pages. Nothing in it was tried on a phone or tablet.

## RELEASE 0.0.44-beta (44012) — 2026-11-19 (prepared; published only on the owner's go-ahead)

- Release PR publishes `0.0.44-beta` / ARM64 build `44012` (`pdfcraft.versionCode=4401`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.44-beta (44012)`.
- Included: #698 (#697), #700 (#699), #702 (#701), #707 (#706), #710 (#705), #711 (#708), #713 (#712), #714 (#709), #717 (#655), #718 (#190), #715 (#704), #722 (#652), #728 (#723), #725 (#720), #729 (#724), #727 (#719), #726 (#721), #731 (#595), #732 (#703), #734 (#716), #733 (#595), #736 (#735), #743 (#737), #745 (#740), #746 (#741), #747 (#742), #748 (#739), #750 (#749), #751 (#738). See [`releases/0.0.44-beta.md`](releases/0.0.44-beta.md).
- Checked on the owner's tablet with a debug build of `main`: #716, #703, #627, #190, #735 and the #595 timings. Not on the phone. Found in the tablet run and fixed after it, not yet tried on a device: #739, #740, #741, #742.

## RELEASE 0.0.43-beta (43012) — 2026-11-18 (owner requested)

- Release PR publishes `0.0.43-beta` / ARM64 build `43012` (`pdfcraft.versionCode=4301`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.43-beta (43012)`.
- The owner asked for it in the session that merged the pen spec's PRs (tracking issue #684), once all ten were merged.
- Included: #675 (#674), #677 (#676), #679 (#678), #681 (#680), #683 (#682), #686 (#685), #688 (#687), #690 (#689), #692 (#691), #694 (#693, #695). See [`releases/0.0.43-beta.md`](releases/0.0.43-beta.md).
- Open: nothing tried on a device. What to check first is in the release notes' Known limits.

## RELEASE 0.0.42-beta (42012) — 2026-11-16 (owner requested)

- Release PR publishes `0.0.42-beta` / ARM64 build `42012` (`pdfcraft.versionCode=4201`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.42-beta (42012)`.
- Owner chose on a decision card (18:27 UTC) to publish once #671 merged.
- Included: #664 (#663), #658 (#656), #665 (#657), #666 (#661), #667 (#659), #668 (#654), #670 (#660), #671 (#662), #672 (#669). See [`releases/0.0.42-beta.md`](releases/0.0.42-beta.md).
- Open: nothing tried on a device.

## RELEASE 0.0.41-beta (41012) — 2026-11-16 (owner requested)

- Release PR publishes `0.0.41-beta` / ARM64 build `41012` (`pdfcraft.versionCode=4101`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.41-beta (41012)`.
- Owner asked for the review notes of #641–#644 to be fixed, for the contents to be one tap away and for the Highlight tool to learn from a recording of another reader, and then for a release.
- Included: #648 (Cancel inside long steps, Enhance scanned pages counted; #646), #649 (Contents button, the contents as a tree, the tablet's side panel; #647), #651 (the new markup in hand in the Highlight tool, quick colours; #650). See [`releases/0.0.41-beta.md`](releases/0.0.41-beta.md).
- Open: nothing tried on a device; the top bar, the contents list, the side panel and the Highlight tool's bar have not been seen on one. #652 (Contents from headings has no count and no Cancel).

## RELEASE 0.0.40-beta (40012) — 2026-11-16 (owner requested)

- Release PR publishes `0.0.40-beta` / ARM64 build `40012` (`pdfcraft.versionCode=4001`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.40-beta (40012)`.
- Owner asked to finish the rest of #634 and release.
- Included: #641 (Split, Extract), #642 (Export), #643 (Print, Compare), #644 (Combine, Create PDF, Set a password; closes #634). See [`releases/0.0.40-beta.md`](releases/0.0.40-beta.md).
- Open: nothing tried on a device.

## RELEASE 0.0.39-beta (39012) — 2026-11-16 (owner requested)

- Release PR publishes `0.0.39-beta` / ARM64 build `39012` (`pdfcraft.versionCode=3901`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.39-beta (39012)`.
- Owner asked for the three 0.0.38-beta review follow-ups to ship, with a correction of the 0.0.38 line about long jobs.
- Included: #637 (#635), #638 (#636), #639 (part of #634). See [`releases/0.0.39-beta.md`](releases/0.0.39-beta.md).
- Open: nothing tried on a device; #634 continues for Split, Extract, Export, Print, Compare and Protect.

## RELEASE 0.0.38-beta (38012) — 2026-11-16 (owner requested)

- Release PR publishes `0.0.38-beta` / ARM64 build `38012` (`pdfcraft.versionCode=3801`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.38-beta (38012)`.
- Pen batch under the owner's "a beta per batch", plus #618 which the owner asked to ship in the next beta.
- Included: #612 (#607), #619 and #632 (#609), #620 (Jetpack Ink trial removed), #621 (#615), #622 (#618), #623 (#608), #624 (#617), #625 (#616), #628 (#614), #629 (#613), #630 (#610), #631 (#611). See [`releases/0.0.38-beta.md`](releases/0.0.38-beta.md).
- Open: nothing tried on a device.

## RELEASE 0.0.37-beta (37012) — 2026-11-15 (owner requested)

- Release PR publishes `0.0.37-beta` / ARM64 build `37012` (`pdfcraft.versionCode=3701`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.37-beta (37012)`.
- Next pen batch under the owner's "do all of it to the end" (12:59 UTC).
- Included: #602 (#601 mid-stroke blob, bounded pen widths; part of #569), #606 (#604 Jetpack Ink trial switched off once, #605 pencil tail lightness). Old Pen lab dial values reset once. See [`releases/0.0.37-beta.md`](releases/0.0.37-beta.md).
- Open: not run on a device; the owner's pens set to 13.8 pt and 15.2 pt need setting back down.

## RELEASE 0.0.36-beta (36012) — 2026-11-15 (owner requested)

- Release PR publishes `0.0.36-beta` / ARM64 build `36012` (`pdfcraft.versionCode=3601`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.36-beta (36012)`.
- Next pen batch under the owner's "do all of it to the end" (12:59 UTC).
- Included: #588 (#521), #589 (#582), #593 (#592 Jetpack Ink crash, #597 ink lost on close), #599 (#596 update download resumes after the background). Published by manual dispatch on main: the push run on #590 failed a timing-sensitive test fixed by #591. See [`releases/0.0.36-beta.md`](releases/0.0.36-beta.md).
- Open: not run on a device; #589's speed-up is measured on a computer only.

## RELEASE 0.0.35-beta (35012) — 2026-11-15 (owner requested)

- Release PR publishes `0.0.35-beta` / ARM64 build `35012` (`pdfcraft.versionCode=3501`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.35-beta (35012)`.
- Owner asked (12:59 UTC) for the pens to be done to the end, with a beta for each batch that lands.
- Included: #585 (Jetpack Ink trial), #586 (pencil grain), both part of #569. See [`releases/0.0.35-beta.md`](releases/0.0.35-beta.md).
- Open: not run on a device yet.

## RELEASE 0.0.34-beta (34012) — 2026-11-15 (owner requested)

- Release PR publishes `0.0.34-beta` / ARM64 build `34012` (`pdfcraft.versionCode=3401`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.34-beta (34012)`.
- Owner chose on a card (~12:30 UTC) a beta with the #581 fixes to try.
- Included: #580 (#569 marker), #583 (#581). See [`releases/0.0.34-beta.md`](releases/0.0.34-beta.md).
- Open: not run on a device yet; big-file edit cost is #582.

## RELEASE 0.0.33-beta (33012) — 2026-11-15 (owner requested)

- Release PR publishes `0.0.33-beta` / ARM64 build `33012` (`pdfcraft.versionCode=3301`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.33-beta (33012)`.
- Owner asked at 07:56 UTC for a release so the pens can be tried on his phone and tablet.
- Included: #576, #577, #578 (all part of #569). See [`releases/0.0.33-beta.md`](releases/0.0.33-beta.md).
- Open: not run on a device yet.

## RELEASE 0.0.32-beta (32012) — 2026-11-15 (owner requested)

- Release PR publishes `0.0.32-beta` / ARM64 build `32012` (`pdfcraft.versionCode=3201`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.32-beta (32012)`.
- Owner chose (04:35 UTC) to release once the #572 eraser fix and the #128 low-latency ink removal merged.
- Included: #567 (#566), #568 (#118), #570 (#476), #571 (#569 step 1), #573 (#572), #574 (#128). See [`releases/0.0.32-beta.md`](releases/0.0.32-beta.md).
- Open: not run on a phone yet.

## RELEASE 0.0.31-beta (31012) — 2026-11-14 (owner requested)

- Release PR publishes `0.0.31-beta` / ARM64 build `31012` (`pdfcraft.versionCode=3101`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.31-beta (31012)`.
- Owner asked at 17:02 UTC for a release with the latest work; the CI speed-up (#565, #562) merged first at his request.
- Included: #563 (#560). See [`releases/0.0.31-beta.md`](releases/0.0.31-beta.md).
- Open: not run on a phone yet.

## RELEASE 0.0.30-beta (30012) — 2026-11-14 (owner requested)

- Release PR publishes `0.0.30-beta` / ARM64 build `30012` (`pdfcraft.versionCode=3001`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.30-beta (30012)`.
- Owner asked at 13:24 UTC, held it at 13:46 until in-flight work merged (the first release run from #548 was cancelled before publishing), and gave the go at 16:32 UTC.
- Included: #534 (#526), #541 and #547 (#520), #544 (#538), #545 (#528), #546 (#531), #543 (#539), #552, #551 #556 #558 #559 (#549), #553 (#236), #554 (#550), #555, #557 (#521). See [`releases/0.0.30-beta.md`](releases/0.0.30-beta.md).
- Open: not run on a phone yet.

## RELEASE 0.0.29-beta (29012) — 2026-11-14 (owner requested)

- Release PR publishes `0.0.29-beta` / ARM64 build `29012` (`pdfcraft.versionCode=2901`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.29-beta (29012)`.
- Owner asked at 11:32 UTC for a release from current main, with open PRs (#534 and later) left for the next one.
- Included: #518 (#513), #519 (#514), #527 (#515), #540 (#516), #536 (#517), #533 (#522), #530 (#523), #532 (#524), #529 (#525), #537 (#535). See [`releases/0.0.29-beta.md`](releases/0.0.29-beta.md).
- Open: not run on a phone yet.

## RELEASE 0.0.28-beta (28012) — 2026-11-13 (owner requested)

- Release PR publishes `0.0.28-beta` / ARM64 build `28012` (`pdfcraft.versionCode=2801`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.28-beta (28012)`.
- Owner asked at 20:15 UTC for a release once the PRs in flight had merged.
- Included: #508 (fixes #502 and #507, plus the lint NewApi check), #509 (#504, Save at once, OCR only when asked), #510 (#503, Markup colours), #511 (#505, size choices and per-page encoding). See [`releases/0.0.28-beta.md`](releases/0.0.28-beta.md).
- Open: not run on a phone yet.

## RELEASE 0.0.27-beta (27012) — 2026-11-13 (owner requested)

- Release PR publishes `0.0.27-beta` / ARM64 build `27012` (`pdfcraft.versionCode=2701`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.27-beta (27012)`.
- Owner asked for it on 2026-11-13 at 14:33 UTC and at 14:37 held it until #492–#495 were fixed (#498, #500, #499, #501).
- Included: scan markup (#495), finger removal redo (#492), Enhance notes in one line (#493), grid shows made pages (#494), and #496 (fixes #491): the read-only prompt says why, a failed in-place append no longer makes the document read-only, and saving into originals lent read-only works with opt-in All files access. See [`releases/0.0.27-beta.md`](releases/0.0.27-beta.md).
- Open: not run on a phone yet.

## RELEASE 0.0.26-beta (26012) — 2026-11-13 (owner requested)

- Release PR publishes `0.0.26-beta` / ARM64 build `26012` (`pdfcraft.versionCode=2601`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.26-beta (26012)`.
- Owner asked on 2026-11-13 for a release once the PRs in flight had merged (#471, #482, #484, #485, #486, #487, #490).
- Included: the fixes from the 0.0.25-beta phone log, the automatic scanner (looks, finger removal and flattening on by default), background pages, Scan screens in steps (Adjust borders, Enhance, the pages grid), Save to gallery, Recent scans, opening PDFs in place, the regrouped Settings, and the open and save speed-ups; see [`releases/0.0.26-beta.md`](releases/0.0.26-beta.md).
- Open: none of these changes has run on a phone yet. #211, #212, #235 and #236 wait on this build's diagnostics log; #466 is partly done.

## RELEASE 0.0.25-beta (25012) — 2026-11-12 (owner requested)

- Release PR publishes `0.0.25-beta` / ARM64 build `25012` (`pdfcraft.versionCode=2501`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.25-beta (25012)`.
- Owner approved it on 2026-11-12, to go out once the scanner review fixes and the queued scanner PRs had merged.
- Included: everything merged since 0.0.24-beta, with the rebuilt in-app scanner (testing), study tools, viewer and editing features, the engine sync to v0.21.1 and the diagnostics log; see [`releases/0.0.25-beta.md`](releases/0.0.25-beta.md).
- Open: nothing in it has run on a phone. The owner's diagnostics log from this build is needed for #97, #211, #212 and #236.

## RELEASE 0.0.24-beta (24012) — 2026-11-11 (owner requested)

- Release PR publishes `0.0.24-beta` / ARM64 build `24012` (`pdfcraft.versionCode=2401`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.24-beta (24012)`.
- Owner's 0.0.23 timings (S24 Ultra): mapped input, first page 0.31–0.38 s; editing ready 2.7–3.0 s; Recent thumbnail of the 336 MB file missing (regression from #230's 100 MiB preview cap).
- Included: #233 thumbnail mapping fix, parallel inspection read-ahead, parallel timestamp scan, display-copy read-ahead hint.
- Open: the full display copy for comments without appearances (0.43–0.57 s and a second in-memory copy of the file); device measurement of 0.0.24.

## RELEASE 0.0.23-beta (23012) — 2026-11-11 (owner requested)

- Release PR publishes `0.0.23-beta` / ARM64 build `23012` (`pdfcraft.versionCode=2301`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.23-beta (23012)`.
- Owner's 0.0.22-beta timings (S24 Ultra, 352 MB / 869 pages, 9 opens): first page 0.47–0.78 s via the reading stage every time; editing ready 2.1–2.3 s. Remaining first-page parts: file read 0.16–0.38 s, reading preparation 0.13–0.21 s, first render 0.13–0.21 s.
- Included: #230 shared mapped input (completed and integrated with #231 in this session) and the reading-stage parse reuse / parallel geometry / sub-stage tracing.
- Open: device measurement of 0.0.23; full-preparation inspection (~1.2 s) and signature discovery (~0.9 s) on the phone.

## RELEASE 0.0.22-beta (22012) — 2026-11-11 (owner requested)

- Release PR #229 publishes `0.0.22-beta` / ARM64 build `22012` (`pdfcraft.versionCode=2201`), same package ID and signer. Trigger matches only `chore(release): publish 0.0.22-beta (22012)`.
- Owner's 0.0.21-beta timings (S24 Ultra, 352 MB / 869 pages): `native_open` 3.1–3.6 s; the reading stage never engaged; `native_inspect_lazy`, `native_signatures` and `native_display` each ~1 s.
- Included: #225 reading-stage coverage, #226 visible-page overlays, #227 render priority/memory, #228 atomic working-copy replacement, #231 reading stage on annotated pages plus faster complete open (host: prepare 611–729 → 419–442 ms on a 2-core x86 fixture).
- Not included: #230 shared mapped input (draft). Physical-device measurement of 0.0.22 still needed.

## RELEASE 0.0.18-beta (18012) — 2026-11-10 (owner requested)

- Release PR stages `0.0.18-beta` / ARM64 build `18012` (`pdfcraft.versionCode=1801`), same package ID and signer. The publish trigger matches only `chore(release): publish 0.0.18-beta (18012)`.
- Owner's 0.0.17-beta timings (S24 Ultra): a 352 MB / 869-page PDF spent 3.2 s in `native_open`; the copy was only 0.23 s. Locally only a file needing cross-reference repair reproduced that (3.7 s).
- Included: reuse unchanged working copies (#210, PR #214); faster repair scans and parallel cos/inspect open plus `native_repairs` in the timings (#212, PR #216).
- Open: confirm `native_repairs` on the owner's file; hayro fallback and lopdf eager load on repaired files; #211 (first page before the copy).

## RELEASE 0.0.17-beta (17012) — 2026-11-10 (owner requested)

- Release PR stages `0.0.17-beta` / ARM64 build `17012` (`pdfcraft.versionCode=1701`), same package ID and signer. The publish trigger matches only `chore(release): publish 0.0.17-beta (17012)`.
- Included on main: in-app open-timing recording and sharing (#209, PR #213), so the owner can measure the slow ~300 MB open without adb.
- Open-speed follow-ups filed: #210 (reuse unchanged working copy), #211 (first page before the copy finishes), #212 (engine reads the whole file into memory).

## RELEASE 0.0.16-beta (16012) — 2026-11-10 (owner requested)

- Release PR stages `0.0.16-beta` / ARM64 build `16012` (`pdfcraft.versionCode=1601`), same package ID and signer. The publish trigger matches only `chore(release): publish 0.0.16-beta (16012)`.
- Included on main: engine v0.20.0 (#65), cached smooth draft ink (#63), per-page render generations (#67), single-annotation pressure ink (#66), squiggly/arrow/cloud/stamps/callout (#68), real historical pressure + predicted tail (#69), updater retries (#62), high-priority fixes #70/#71/#100/#112 (#186), security fixes for attachments and private `file://` (#136), lasso on saved annotations (#137).
- #66 was merged while a cancelled run still showed a failing check (#206). Policy from now on: merge only when every check on the head is green and the state is clean.
- Physical S Pen, saved-lasso, page-edit and provider-save checks remain outstanding. Open reviewer issues: #70–#205; checkpoint #207.

## RELEASE CHECKPOINT - 2026-11-08 (after PR #59 merge)

- PR #59 merged into main at `1515ffac5b84771186c99bf5ae52fbe88be694f7` after Rust, Android JVM and merge gate passed on exact head `f8c33b4874e88b426631b83dc0f65a6fc6de9e81` (run 42470402789).
- PR #61 remains draft until reconciled with merged main and its own exact-head CI passes. It must publish only one owner-signed `0.0.15-beta (15012)` release, never an unsigned APK or duplicate tag.
- Open with Samsung hardware reproduction and Logcat validation remain pending; passing JVM tests does not establish a physical-device fix.


## RELEASE 0.0.15-beta SIGNER PARSER INCIDENT — 2026-11-08

- **Build artifact verified, release not published:** owner-approved [workflow run 42461307429](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42461307429), source `c3cbc0222b5b54a21f1c67c8f0522ac1f66f9f19`: Rust tests, Android JVM tests, PKCS12 preflight and signed ARM64 APK build **succeeded**. Final publish job failed at `scripts/verify_android_apk_certificate.py` with “APK signer mismatch”; the tag `v0.0.15-beta` was not created. The last publicly verified beta remains `0.0.14-beta (14012)`. **Update:** the controlled retry later published [`v0.0.15-beta`](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.15-beta) on 2026-11-08; see GitHub Releases for every later build.
- **Confirmed root cause:** build job verified that actual APK certificate matched the owner PKCS12 and pinned GitHub variable `PDFCRAFT_CERT_SHA256`. The signed APK's V2 X509 certificate was independently inspected and its SHA256 is `0cb9f18f2e41e2cf0b0f1866b409adff798c1d83dfe6325d03fbb0b13ee051c1`, the exact expected permanent signer. The publishing Python parser demanded the older `Signer #1 certificate SHA-256 digest:` label, but Android Build Tools 37 emits `V2 Signer: certificate SHA-256 digest:` (or V3 variant), producing a **false-negative signer mismatch**, not an invalid or rotated signing key.
- **Fix branch:** `fix/android37-signer-certificate-parser`; adjust only the trusted `apksigner verify --print-certs` output parser to accept `Signer #n`, `V2 Signer`, `V3.0 Signer`, `V3.1 Signer` and SDK-range variants. The workflow still requires `apksigner verify` success, every signer certificate SHA256 to equal the pinned owner identity, the configured variable, APK SHA256, package name, versionCode and release notes. Tests reject mixed/different signers, public-key digests and missing certificate lines. **Never remove/bypass this security gate or rotate the key.**
- **Release continuation:** merge the parser-fix PR *only when exact-head CI is green*. Use the exact squash commit title `chore(release): publish 0.0.15-beta (15012)` for a controlled retry on `main`. Check signed build, metadata, checksums, public tag/release and updater availability. Do not publish the failed first attempt as an official GitHub Release. Fix PR #59 (Open with crash) and eraser #58 remain separate, and neither is in the already built 0.0.15-beta artifact.
- **Traceability:** CI artifact `pdfcraft-custom-signed-apks` contains `pdfcraft-android-0.0.15-beta.apk`; SHA256 of this signed *unpublished* build is `9527eaba420ff44c790db23eeaa4bc02364cdbe8ee9c655235d4226ef751c85d`. This is not a public release URL and must not be presented as the current installed update.

## NEXT ANNOTATION BATCH — Adjustable eraser (after 0.0.15-beta release prep)

- Branch `feat/android-adjustable-eraser` is separate from the already merged and signed-release-queued `0.0.15-beta (15012)` source. It must not change or republish that release tag/APK.
- Draw has contextual Eraser size controls (second-row access or tapping the selected Eraser again), a persistent 2–32 pt radius, and matching zoom-correct circle overlays. Size is captured at the gesture start and passed to the existing safe native `comment_erase` command, including opted-in freehand marker Ink.
- See [implementation and device QA](ANDROID_ADJUSTABLE_ERASER.md). New pure JVM radius and command-boundary tests were added. **No claim of merged code or measured Samsung UX performance until exact-head gates and device testing.**
- Continue separately monitoring the queued signed release job; the last publicly verified APK remains 0.0.14-beta until the v0.0.15-beta public release and verified assets exist.

## HIGH PRIORITY REGRESSION — Android "Open with" crashes (2026-11-08; USER-REPORTED, NOT FIXED)

**Report:** Opening a PDF from another app / Samsung My Files using **Open with > PdfCraft** can crash PdfCraft. User requested an extensive investigation across many different scenarios, not a narrow exception swallow. **No Android crash stack trace, reproducible test, fix or device validation has yet been obtained.** Treat this as a release-quality blocker for the next *fix* batch, not as a proven root cause, and do not claim it was solved by CI.

### Reviewed entry points and current implementation

- `MainActivity.kt`: exported `singleTask` activity with PDF `ACTION_VIEW` (`content://` and `file://`) and `ACTION_SEND` / `ACTION_SEND_MULTIPLE` filters. `onCreate` only calls `openFromIntent(intent)` when `savedInstanceState == null`; `onNewIntent` calls `openFromIntent`, but currently does not call `setIntent(intent)`. `ACTION_VIEW` reads `intent.data`; `ACTION_SEND` reads `EXTRA_STREAM`. Unexpected/malformed/unsupported external intents and activity recreation need safe handling.
- `AppViewModel.open`: waits for a lazily initialized native engine; copies the incoming URI on `Dispatchers.IO`; opens through the Rust engine; and marks files as launched from another app so Back returns to the source. `otherAppUri`, `openStartedAt`, `opening` are shared mutable fields, and each external `open` starts a separate coroutine without a centralized request lock or latest-request policy. **Possible overlapping-open/race risk**, not proven to explain the user's crash.
- `DocumentFiles.workingCopy`: the engine needs a local path, so external provider input is copied into a private working file. It first attempts a seekable `AssetFileDescriptor` copy, falls back to an input stream for unsupported/non-seekable/cloud providers, and protects `.writeback-pending` recovery copies. Permission grants from `Open with` are typically temporary, unlike persisted SAF picker access. Some providers return absent/reordered metadata, unknown sizes, pipes, partial reads, or throw when queried.
- Existing catches handle some `FileNotFoundException`, `SecurityException`, `MobileException`, and ordinary `Exception` paths. **This does not prove that all lifecycle, provider or native exceptions are caught or that recovery preserves every open state.** Never blanket-catch errors, delete recovery data, bypass native validation or automatically overwrite a provider file to hide a crash.
- `OpenTiming` logs elapsed stages with a debug opt-in and deliberately omits document names, URIs and contents. Add non-sensitive failure-stage breadcrumbs and sanitized exception classes to diagnosis if needed. Do not log document contents, full URI, credentials or private paths.

### Diagnostic matrix (test independently; expected result is open successfully or show a useful non-fatal error)

| Axis | Scenarios to reproduce |
| --- | --- |
| Launch state | App killed/cold start; warm with Home; viewer already open; viewer has unsaved annotations; app in background; process death and recreated Activity; rotate/DeX split screen; repeated rapid Open with / double taps |
| Incoming action | `ACTION_VIEW` data; `ACTION_SEND` stream; `ACTION_SEND_MULTIPLE` first valid PDF; missing data; `ClipData`-only provider; unexpected MIME; missing/bad parcelable; new intent into `singleTask` |
| Scheme and grants | `content://` temporary read grant; SAF persisted access; read-only grant; revoked grant; `file://` own/app-external path; provider refuses write; grant lost after process recreation |
| Source application | Samsung My Files; Android Files/DocumentsUI; Downloads; WhatsApp/Telegram attachment; Gmail/email; Google Drive/OneDrive/cloud placeholder; third-party PDF/file manager; recently saved PdfCraft PDF |
| Provider shape | Seekable file descriptor with start offset; pipe/non-seekable stream; unknown/incorrect length; reordered/missing `DISPLAY_NAME` or size; null stream; transient I/O exception; provider death/cancel; slow offline/cloud read |
| PDF data | Small valid PDF; 0-byte/truncated/corrupt/not-really-PDF; password-protected/incorrect password; signed/annotated/form PDFs; huge/many-page image PDF; non-ASCII filename; filename with separators/duplicate name; low-disk copy |
| State and durability | Open same URI twice; open different URI while first opening; open with unsaved edits; Back returns to source; read-only Save a copy; Recent after permission expiration; interruption mid-copy; failed save/writeback retains private recovery copy |
| Platform | Current Samsung S24 Ultra / One UI Android build; API 29 minSdk; API 35/36+ scoped-storage and URI permission differences; mobile/tablet/DeX; updated versus freshly installed app |

### Current implementation checkpoint — PR #59 (review pending, 2026-11-08)

- [PR #59](https://github.com/MohamedRef/pdfcraft-android/pull/59), branch `fix/android-open-with-crash`, is **open and not merged**. It implements a defensive external Intent/ClipData URI router and scheme validation, `singleTask` `setIntent` behavior, recreation handling, serialized source copy/native opens and close, request-local external origin through password/permission recovery, plus deterministic routing tests. Details: [fix scope and QA](ANDROID_OPEN_WITH_CRASH_FIX.md).
- These are source-review risk mitigations, **not a proven reproduction-specific crash fix**; no device Logcat or confirmed root-cause stack trace was available when authored. Test actual S24 Ultra Open with, cloud and read-only providers, double launches, old unsaved annotations, encrypted and corrupt PDFs. Exact PR-head Android/Rust/Merge Gate must pass before merge.
- Provider hardening follow-up: `DocumentFiles.workingCopy` now retries non-seekable or vendor-misreported asset descriptor failures through a fresh `openInputStream` copy, retaining the existing recovery file and leaving `SecurityException`/fatal errors unmasked. The pure Kotlin `PdfSnapshotCopyTest` checks recoverable versus denied/fatal provider conditions. Device cloud-provider/pipe tests remain pending.
- Keep signing, app package, existing local PDF recovery and the isolated `0.0.15-beta` pipeline unchanged; any subsequent device-proven fixes need separate reviewed commits and checks.

### Implementation work — next isolated crash-fix PR, separate from pen/eraser and release work

1. Capture reproducible **AndroidRuntime FATAL EXCEPTION + sanitized stack trace** from real `Open with`, including app build, Android version, source app, launch state, URI scheme (not the URI), and whether the same PDF opens with PdfCraft's internal picker. Logcat capture, with secrets/document data removed: `adb logcat -c`, reproduce, then `adb logcat -d -b crash -v time > pdfcraft-openwith-crash.txt`; optionally enable `adb shell setprop log.tag.PdfCraftOpen DEBUG` for sanitized stage timings.
2. Add a small, testable external-intent router that validates action, URI scheme/MIME, grant flags, `ClipData` fallback when appropriate, and malformed parcelables; preserve permission grants, update the activity's latest intent in `onNewIntent`, and handle Activity recreation explicitly without accidental duplicate opens. Do not accept arbitrary external paths or invent access rights.
3. Serialize or reject superseded document-open requests; snapshot request-specific `fromOtherApp` / timing fields instead of sharing mutable state between asynchronous opens. Never overwrite a live working copy or close an unsaved document until prior save/recovery is safe. Evaluate cancellation and memory carefully rather than changing engine ownership blindly.
4. Harden `DocumentFiles` for provider metadata query failures, null/expired/remote streams, mismatched asset ranges and interrupted copies. Keep bounded-memory streaming, recovery markers and safe temporary-file replacement; treat unsupported/corrupt PDFs as non-fatal errors where safe, and avoid caching unvalidated partials as successful opens.
5. Add automated JVM/Android tests for intent routing, malformed input and recreation, simultaneous open requests, temporary URI permissions, providers with pipes/offsets/unknown sizes, and preserved pending-writeback. On-device reproduction on Samsung **remains mandatory**; pass current-head Rust/provenance, Android JVM, aggregate merge gate and verify existing PDF save/export/annotations.
6. Record the actual crash signature, reproducible case, exact code fix, PR and test evidence here when known. **No fix PR exists for this issue at this checkpoint**; do not label it resolved or ship an unvalidated hotfix.

### Parallel-work boundary (status at this checkpoint)

- The owner-signed `0.0.15-beta (15012)` release-trigger commit `c3cbc0222b5b54a21f1c67c8f0522ac1f66f9f19` is merged, but [publishing run 42461307429](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42461307429) was still **in progress**, and public `v0.0.15-beta` assets were **not verified as published** at the last check. `v0.0.14-beta (14012)` remains the last verified public APK.
- [PR #58](https://github.com/MohamedRef/pdfcraft-android/pull/58) (adjustable eraser) is a separate open feature PR with Android/Rust checks running. It is **not a fix for Open with**, not in the 0.0.15 source, and must not be conflated with this crash investigation.
- A newly observed external-file crash is a reason to validate/repair before declaring the *next* release stable; do not replace an already signed/tagged APK or rotate its signing key. Keep all fixes in reviewed PRs and record CI/device evidence here.

## NEXT COMBINED BETA — 0.0.15-beta (15012), 2026-11-08

- **Latest published:** [0.0.14-beta (14012)](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.14-beta), signed ARM64 owner build. Do not present unbuilt or unverified 0.0.15-beta as downloadable.
- **Merged after the previous beta:** [#53 OCR confidence review](https://github.com/MohamedRef/pdfcraft-android/pull/53) on current page, and [#55 direct pen UI and marker erase](https://github.com/MohamedRef/pdfcraft-android/pull/55) with two visible rows, revised nib illustrations, tap dots, and highlighter-safe native Ink eraser. PR #54 was superseded by #55 and not merged.
- **#55 validation:** exact-head Rust engine and provenance, Android JVM/UI, title and aggregate Merge Gate passed on head `68f0e38c3e2a35c8c916c95b6240e35ebe4ddd78` before squash merge `7898503e4bd9404c42e7ee53a8d903c71102261f`.
- **Proposed release:** one `0.0.15-beta (15012)`, `pdfcraft.versionCode=1501` (ARM64 ABI digit 2), with curated `docs/releases/0.0.15-beta.md` and one exact-title release trigger. Do not tag or merge release preparation until fresh Rust/provenance, Android JVM, merge gate, and main branch verification are green.
- **Publication requirement:** release commit must use exact squash title `chore(release): publish 0.0.15-beta (15012)` to invoke the existing one-time signed main workflow. Verify PKCS12 signer, package ID, ABI, manifest versionCode, APK SHA-256, public tag and matching published `.apk` + `.sha256` before claiming published.
- **Device work still pending:** real Samsung S24 Ultra / tablet S Pen pressure and hover, cursor accuracy, marker-erase continuity, handwriting latency and save/reopen; low storage, resumable update and in-place installation. CI evidence does not prove real-device parity.


## PEN UX REPAIR — 2026-11-08 (pending review)

- Working branch: `fix/android-pen-ux-after-ocr`, based on current main. User reported ugly nibs/icons and controls not doing what they appear to do. All code is still unmerged and no APK is published for this repair.
- Five distinct custom nib silhouettes and live ink previews, separate Pen/Highlighter actions, primary Eraser/Lasso/settings ordering, stable selected states without competing auto-scroll, explicit Pen-only and Snap switches, and restore writing mode on preset application.
- A one-tap freehand stroke previously vanished because the native PDF path expects at least two points; an adapted two-point round-capped dot is now covered by unit tests.
- See [implementation and physical-device QA](ANDROID_PEN_UX_REPAIR.md). Run exact-PR-head Rust/provenance, Android JVM/unit and merge gates; manually test Samsung pressure, tap persistence after save/reopen, lasso, eraser, zoom, tablet and DeX. No version/signing changes.



## CURRENT PARITY PROPOSAL — OCR word-confidence inspection (2026-11-08)

- Branch `feat/android-ocr-confidence-review`, pending PR and exact-head CI. Upstream engine remains released v0.19.0 and current APK remains `0.0.14-beta (14012)`; do not publish per-feature APKs.
- Adds a read-only, current-page More > Review OCR confidence sheet over native `ocr_words`, without retained correction handles or PDF edits. Low-confidence words appear first in a bounded list and the full native word count remains visible. See [scope and device QA](ANDROID_OCR_CONFIDENCE_REVIEW.md).
- Pending Rust/provenance, Android JVM, title and merge-gate tests. Physical Samsung and large scanned PDF/permission checks remain outstanding.


## 0.0.13-beta (13012) — release preparation (2026-11-07, not yet published)

- Current public version before this batch: `0.0.12-beta (12012)`, tag `v0.0.12-beta`. Never append `.1` after `beta`.
- Features in batch: merged #41 draft ink lasso select/move; merged #43 reliable Highlight/selection; merged #44 scanned page enhancement; merged #45 persistent selection-menu preview; pending #46 optional draggable left/right quick rail with snap and haptics.
- Proposed release PR is **stacked on PR #46**, and must **not be merged** until #46 passes exact-head Rust, Android JVM and merge-gate checks, merges to main and source is verified. Then retarget release PR to main, verify latest-head CI and merge with squash **title exactly** `chore(release): publish 0.0.13-beta (13012)`.
- One-time automation in `.github/workflows/android-update.yml` allows that *exact* main push to run the existing signed publishing job. Every other push remains tests-only; manual dispatch still works for normal future releases. The release job validates `pdfcraft.version=0.0.13-beta`, `pdfcraft.versionCode=1301`, Rust/provenance/Android tests, the original PKCS#12 signing certificate, ARM64 package/manifest and SHA-256 before publishing tag `v0.0.13-beta`. Do not rotate keys. No separate tag push or duplicate APK pipeline.
- Per-version owner-reviewed notes are `docs/releases/0.0.13-beta.md`; check the completed signed main Actions run and *actual* public GitHub Release + signed APK/sidecar before declaring download available. Device upgrade, S Pen haptics, tablet/DeX and Xodo speed remain physically unverified.


## XODO INSPIRED VERTICAL QUICK TOOLBAR — 2026-11-07 (PR pending)

- Current main includes Highlight preview PR #45, merged `09f71fbe5422d58359f4cb12ecb5462bd784d442` after exact-head Rust, Android, title and aggregate CI. Native engine remains upstream v0.19.0.
- Proposed standalone `feat/android-optional-vertical-quick-toolbar` adds an opt-in left/right dock in More tools, using the existing saved QuickToolbarPrefs bar order and the same tool actions. A dedicated drag handle gives one haptic pulse at pickup and one at release/snap (respects device haptics); the bar snaps to its nearest edge, retains vertical placement and resets a cancelled drag. No continual vibration while moving. Bottom dock remains default; active-tool sub-toolbars stay on the bottom. No duplication of the existing drag-to-arrange customization, and no changes to PDF native editing, release version, permissions, updater or signing.
- Must check exact-head Rust/provenance + Android JVM/ARM64 + PR title + aggregate CI before merge; physical phone, tablet, DeX, accessibility and touch/scroll QA pending. Follow-up work, not in this PR: customized sub-tool grouping, precise Xodo-style text drag and native Freehand Highlight. Do not claim full Xodo parity.


## Highlight / Xodo parity — in review, not released

- Upstream PdfCraft v0.19.0 uses native text-layer geometry and PDF QuadPoints. Android previously dismissed a text-selection menu immediately on Highlight/Underline/Strikeout, leaving a blank visual gap before native refresh. The proposed `fix/android-highlight-selection-preview-parity` bridge keeps the selected quads visible until the existing native `comment_add`/refresh operation settles. It changes no Rust engine, PDF encoding, provider paths, signing or release version.
- Next isolated follow-up after this lands: character-accurate drag adjustment vs Xodo-style word snapping; then interactive performance/text cache and Freehand Highlight with S Pen. Desktop provides glyph-level selection and a separate freehand highlight tool, while touch affordances require Android adaptation.
- Tests/physical Samsung gesture QA still required. Do not merge without current-head Android, Rust and aggregate gate success. PR #44 already passed and merged before this change.


## PROPOSED NEXT PARITY INCREMENT — Scan enhancement (2026-11-07)

- The Android mobile engine is already stable upstream v0.19.0, with 193/195 shared tool names plus two intentional 3D deferrals; the remaining important gap is Android UI/runtime exposure, not engine reimport.
- A focused follow-up branch `feat/android-scan-enhancement-parity` is stacked on pending Highlight PR #43, **not merged**. It exposes native `page_enhance_scan` from More, with single/current-plus-up-to-11 page scope, cleanup strength, edge shadow and speckle options, explicit confirm, permission/unsigned guards and preserved Undo semantics. See [scope and QA](ANDROID_SCAN_ENHANCEMENT.md). No new version or APK.
- Status: feature PR needs current-head Rust/provenance, Android JVM/ARM64, title and merge-gate checks. Parent Highlight PR #43 must first pass and merge; then retarget parity PR to main, verify no conflicts and rerun any changed-source checks. Additional manual same-file Samsung, signed, encrypted, scan/OCR, provider recovery and saved result checks are **not verified**.
- Other v0.19.0 UI candidates after this: OCR word-confidence review/corrections and safe ordinary comment copy/paste. Preserve embedded Sound/FileAttachment refusal; no Xodo full-parity assertion.


## HIGHLIGHT SELECTION FIX — 2026-11-07 (proposed, not merged)

- A source review found the Markup touch anchor and drag rectangle preview race native text queries. Fast taps can do nothing; finger-up may use stale, incomplete preview. A separate fix based on lasso PR #41 introduces bounded word-at-pointer hit testing, whole-word tap, forward/reverse word drags, immediate touch feedback, conflated preview, persistent preview through native commit, stable text-selection handles, and independent final selection from release coordinates.
- [Feature/QA note](ANDROID_HIGHLIGHT_SELECTION.md); focused JVM regressions for word ranges, strict geometry and nearby text tolerance, plus full Rust/provenance/Android CI required. This is not device-verified, merged, or released; do not describe it as a fix in an APK until gates and batch publication succeed.
- Current published version remains **0.0.12-beta (12012)**, issued before either the lasso or the highlight fix. Lasso PR #41 passed exact-head CI and merged as `f4dc5b78b2405d4bbf8b8f42d25763209292cb9b`; highlight PR #43 now targets main and is awaiting its own latest-head checks. No per-PR APK.


## ACTIVE NEXT BATCH — draft ink lasso and movement (2026-11-07)

- **Current product source:** merged upstream v0.19.0 (#37), multi-document Bates (#38), favorite pens (#39) and release-preparation (#40); main `69c40cfadd3d0763d9bb940587658fc584d6d2c3` passed push CI 42369115173. There were no open PRs at batch start.
- **Previous batch now published:** [PdfCraft 0.0.12-beta (12012)](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.12-beta), public prerelease published 2026-11-07T12:12:36Z from main after full signed [workflow 42370494659](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42370494659) **success**. GitHub release reports the signed ARM64 APK asset `pdfcraft-android-0.0.12-beta.apk` (49,143,604 bytes), `.sha256` sidecar and APK asset SHA-256 `107c9abc93e8b06120f2ad3db5064b90b1d3fddffafc67becf11adf82c581b36`. Release title and notes state actual manifest build 12012; independent downloaded APK/aapt/apksigner validation is still a distinct optional external verification, and physical install/upgrade remains unverified.
- **Next feature branch:** `feat/android-draft-ink-lasso-move`, based on the tested main source; adds a Draw lasso mode to select and move **uncommitted** ink only. Does not yet select embedded/saved PDF ink annotations, resize ink, or edit engine data. Existing pen/eraser/stylus/pressure/favorites/save behavior is intentionally retained. New draft edits have ordered Undo/Redo and bounded same-page moves; cancel discards unfinished selections/moves without native edits.
- **Verification pending:** new lasso geometry JVM regressions plus existing full Android JVM and Rust/provenance/current-head aggregate CI; real S Pen/gesture/multi-window/device and save/reopen QA remain necessary. No per-PR APK, no version change or extra release while the previous batch is publishing. After checks, merge this PR alone, then start subsequent stylus feature work as a separate PR.
- **Next planned pieces:** safe resize of unsaved ink, then a separate assessed native edit workflow for saved PDF Ink annotations. Large PDF opening versus Xodo is still unmeasured on the actual owner's same-file Samsung setup. Protect private files and provider recovery; never claim a speedup from host-only results.


## VERIFIED MERGE CHECKPOINT — 2026-11-07, next beta awaiting signed publication

- **Upstream engine:** PR [#37](https://github.com/MohamedRef/pdfcraft-android/pull/37) merged into main at `552aed9504b0764b0818bdeb72543abdc227f768`; exact-head Rust/provenance and Android JVM CI [42355818983](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42355818983) passed. Current source pins stable PdfCraft v0.19.0, with reviewed Android adaptations.
- **Feature 2/3 — Bates:** PR [#38](https://github.com/MohamedRef/pdfcraft-android/pull/38) passed all required PR checks [42362446411](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42362446411), merged `2b81a8dff4b1ad2577f0f2fe00c46209ec8bd4f6`. Its resulting merge tree `b6e0cacf1ae40498047e4a06271ceef7f9e993e9` exactly matches its tested head tree. The intermediate post-main workflow [42369003195](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42369003195) was superseded/cancelled, **not green**.
- **Feature 3/3 — favorite pens:** PR [#39](https://github.com/MohamedRef/pdfcraft-android/pull/39), retargeted to main after #38, had no conflicts and passed Rust/provenance, Android JVM and merge gate [42362518861](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42362518861). Merged `3e1f139b55641d205ae0db9b32f7351da6a85b1a`. Merge tree `1fcabbc4b3f9424045c2ca7bcc1b8b8b952f2aae` equals the tested head tree.
- **One release-preparation PR:** [#40](https://github.com/MohamedRef/pdfcraft-android/pull/40) passed Rust/provenance, Android JVM and merge gate [42362630460](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42362630460), merged `fc5d8c352912fa0916e204c0b18b77da9fcdde2b`, and has identical tested and merged tree `85d67553fa1bf61a8b7e77eb5c74ac2d6c6fdf5d`. All three release-batch changes are now on `main`; no open PRs at this check.
- **Next release staged, NOT PUBLISHED:** `0.0.12-beta` (Gradle base code `1201`, expected signed ARM64 Android manifest code **12012**) with curated [release notes](releases/0.0.12-beta.md). Latest independently confirmed public download remains [0.0.11-beta (11012)](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.11-beta). A new post-merge main CI [42369092124](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42369092124) was pending at this checkpoint. Do not label it green until checked. Required next step: run `android-update.yml` via manual `workflow_dispatch` on final `main`, wait for Rust and Android tests and permanent-signing/package/cert/ABI gates, verify public Release and independent SHA-256 before promising an APK. **Do not create extra release tags or a per-feature APK**.
- **Outstanding on-device verification:** Samsung S24 Ultra/Tab/DeX stylus pressure, eraser, hover and favorites; media provider/SAF cancellation/recovery and Bates Downloads output; document edit/save/reopen, signatures, upgrade/data preservation and actual large-PDF opening versus Xodo. CI is not physical-device evidence. Keep edits on a separate PR for each feature; release only after the full approved batch.
- This is a current-status preface. Older `ACTIVE BATCH` and other checkpoint sections below are historical snapshots; their earlier pending or candidate claims do not override this verified merged state.


## ACTIVE BATCH — engine, Bates, favorite pens and one next release (2026-11-07)

- Engine [#37](https://github.com/MohamedRef/pdfcraft-android/pull/37) merged as `552aed9504b0764b0818bdeb72543abdc227f768`, same tree as tested `e493d17`. Exact-head [42355818983](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42355818983) and post-main [42360494031](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42360494031) success. Source pins v0.19.0, 989 exact files / 27 explicit adaptations / two 3D omissions; local workspace 4,392 passed, 13 reported ignores. Android/stylus/voice/recovery/updater behavior retained.
- [#38 Bates](https://github.com/MohamedRef/pdfcraft-android/pull/38), candidate head `3e72c0dbd446ec2a732a39036e5534dfe521049a`, [CI 42362446411](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42362446411) running at this snapshot; earlier 5557e95 [42361992692](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42361992692) passed, then metadata loading was made an explicit export/selection guard. Read-only SAF staging, 20 PDFs / 512 MiB aggregate, signed/read-only guards, validated numbering intervals and separate new Downloads rows. Six JVM regressions exercise validation, cancellation/rollback and committed-result ownership. Initial 0950783 run failed a test's generic Unit inference; explicitly typed the String fixture, without weakening production URI typing. See [feature scope](ANDROID_MULTI_DOCUMENT_BATES.md).
- [#39 favorite pens](https://github.com/MohamedRef/pdfcraft-android/pull/39), candidate head `1239b741a1613b889343a2b6a6661c4727abb0b2`, [CI 42362518861](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42362518861) running at this snapshot; earlier 4ea0e62 [42362026182](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42362026182) passed, with the latest Bates guard now inherited, stacked on #38. Three persisted color/width/opacity slots; author/input routing/pressure/eraser/snap and existing strokes stay independent. Three parser/storage/locale JVM regressions. See [feature scope](ANDROID_INK_PRESETS.md).
- Separate release preparation branch `chore/release-0.0.12-beta`, stacked on #39, plans `0.0.12-beta`, Gradle base `1201`, **expected** ARM64 manifest `12012`. This is not a built or published APK. Curated [release notes](releases/0.0.12-beta.md) categorize behavior and known limits. Follow latest PR checks and append-only audit for actual final heads/merge SHAs; snapshot checks above must not be treated as green before completion.

Merge #38 → retarget/recheck #39 → release preparation; verify tested merge trees and actual final-source checks. Dispatch one `android-update.yml` on verified main after the complete batch, preserving permanent key and app ID. Verify actual manifest `versionName (versionCode)`, certificate, ARM64 ABI and independent digest/public assets before calling it downloadable. No per-PR APK and no replacement of old releases. Published 0.0.11-beta (11012) still uses the earlier v0.18.2 engine. Physical Samsung/Xodo latency, S Pen/provider/Downloads/save/upgrade and runtime parity remain open.

## LIVE CHECKPOINT — 2026-11-07 (Cairo): combined beta published and verified

- **Published:** [PdfCraft Android 0.0.11-beta (11012)](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.11-beta), public ARM64 prerelease, published `2026-11-07T06:20:23Z`. One signed APK and its SHA-256 sidecar cover the complete integration batch. Earlier candidate/unpublished statements below are historical.
- **Immutable release source:** `d81ef5d9060a0008d798b7a1f26e571274655c4c`; [signed publishing CI 42345606702](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42345606702) completed success for Rust/provenance, Android JVM and permanent-key signed APK verification. Later documentation commits do not change the released binary.
- **Independent downloaded-artifact checks:** aapt reads package `io.github.mohamedref.pdfcraft`, versionName `0.0.11-beta`, manifest versionCode **11012**. apksigner verification succeeded with the existing certificate `0cb9f18f2e41e2cf0b0f1866b409adff798c1d83dfe6325d03fbb0b13ee051c1`. ZIP native libraries contain only `arm64-v8a`.
- **APK:** 48,475,356 bytes; SHA-256 `946d20b542f17d87e4b3dbc78e3822212cca562f83b7a3fbdbaf8ac50a60cccc`, equal to both the downloaded sidecar and GitHub asset digest. Exact asset name/URL, public prerelease status and increasing build number satisfy the updater's source-level discovery conditions; physical updater/install/upgrade/data-retention tests remain unverified.
- **Merged product work:** #24 opening diagnostics; #25/#26/#28 embedded outline JSON export/import/cross-PDF copy; #27 tablet/DeX rail and resize-state preservation; #30 page-background inspection; #31 heading-style contents; #32 selected text superscript/subscript; #34 named provider metadata columns. #33 prepared the version and #35 reconciled release notes plus the upstream review. All required current-head PR checks passed before merging; no per-PR APK was packaged.
- Merge records: #30 `9933697`, #31 `eb1718f`, #32 `50f972a`, #34 `1989d89`, #35 `d81ef5d9060a0008d798b7a1f26e571274655c4c`. Each merge tree matched its tested head. #30/#31 post-main runs passed; superseded intermediate main runs #32 `42345060768`, #34 `42345256554` and #35 `42345587911` were **cancelled**, not green. The final-source release dispatch above passed its own full Rust/JVM stages before building.
- Existing `0.0.10-beta (10012)` APK remains unchanged. Read [categorized release notes](releases/0.0.11-beta.md) for features, fixes, improvements and limits.

### Unresolved behavior and next work

- **Large-PDF opening is still unresolved.** The owner's same-file Samsung report remains about five seconds before the viewer versus about one second in Xodo. This beta now contains #24's diagnostic stages; follow [the profiling protocol](PDF_OPEN_PROFILING.md). Host timings and successful CI are not device speed evidence. Never upload the private fixture.
- The provider metadata test reproduces reordered columns with `_id=2`, but the owner's actual filename “2” case needs same-provider confirmation. Samsung/S Pen/DeX, SAF failure/recovery, forms/XFA, OCR, comments/voice, signatures, physical install/upgrade and edit/save/reopen checks remain outstanding. Do not claim full Xodo parity.
- Latest desktop stable reviewed: [v0.19.0](https://github.com/storytold/pdfcraft/releases/tag/v0.19.0), immutable `8c572792d6760bdc903d6f9a032e3e38e8f71cb8`. [Impact review](UPSTREAM_0.19.0_REVIEW.md) records 235 commits, 243 changed paths, 147 selected mobile paths, twelve overlapping adaptations and six added commands. **No v0.19.0 engine was imported into this release.** Android remains on reviewed v0.18.2 `7faa4f35cefb0dea04137ec475bdc770945c22cd` (32 suitable crates, nine vendor patches), with old command-name statistics applying only to that baseline.
- Continue with a dedicated reviewed v0.19.0 engine-upgrade PR, provider-safe multi-document Bates, remaining runtime/schema/SAF parity and stylus lasso/move/resize/presets/handwriting. Preserve owner AGENTS, package/signing identity, recovery, updater integrity and all native features. One feature/fix per PR; Rust/provenance, Android JVM, title and aggregate gate before merging. One signed APK release after each owner-selected batch.
- GitHub's disabled-fork Actions gate was re-enabled successfully. No support complaint was submitted. The owner stopped computer/browser UI control; subsequent repository work does not authorize resuming UI automation. #34's accidental closing-keyword auto-close was corrected and it is now genuinely merged.

Maintain the [mandatory append-only audit](https://github.com/MohamedRef/pdfcraft-android/blob/sync/storytold-0182-android-safe/docs/android-desktop-engine-parity-0.18.2.md) after significant work. Publication evidence above supersedes the preparation snapshots below.

---

## Historical preparation checkpoint — 2026-11-07: combined release and Actions recovery

The owner explicitly requested **all open integrations merged and one signed release**. Earlier next-batch/exclusion statements are superseded. Keep `0.0.11-beta (11012)` as the candidate (expected ARM64 manifest code until signed verification); do not publish an earlier subset or replace existing APKs.

### Published binary versus current source

- Latest verified public APK remains [0.0.10-beta (10012)](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.10-beta), source `da4bc2881214080bd55eaf96a6a781808fb33093`, [signed release CI 42271041345](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42271041345) success. Independently downloaded APK SHA-256 `3b83a41628fa8d908ec1171aca498f94db69d6fc8db5fcbacb1af1000c648463`, 48,419,760 bytes, ARM64 native libraries only.
- Signing identity stays `io.github.mohamedref.pdfcraft`; certificate SHA-256 `0cb9f18f2e41e2cf0b0f1866b409adff798c1d83dfe6325d03fbb0b13ee051c1`. CI verified prior manifest/cert/package; a physical upgrade/data-retention test is not claimed.
- Main at integration start: `e3473b537d91ac7183615fb8b95f611a6995d05b`, the merge of preparation #33, whose exact head `6d7ed8c` passed [42289694173](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42289694173). Gradle version is 0.0.11-beta, base 1101, expected ARM64 code 11012. **Not yet signed/published/manifest-verified** at this checkpoint.
- #24 opening diagnostics, #25 outline export, #26 SAF JSON import, #28 cross-PDF outline copy and #27 adaptive tablet reader are already merged in source, with their successful PR/main evidence retained in the append-only audit. They are absent from the published 0.0.10-beta APK because its source predates them.

### Integration checkpoint — 2026-11-07 06:00 UTC

| PR | Current tested/source head at this snapshot | Current CI |
| --- | --- | --- |
| [#30 page backgrounds](https://github.com/MohamedRef/pdfcraft-android/pull/30) | Tested `095efb1`, merged `9933697b7cda59158277f1733f03cb72b023fa8f` | [PR 42343644547](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42343644547) and [main 42344186704](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42344186704) success |
| [#31 heading-style contents](https://github.com/MohamedRef/pdfcraft-android/pull/31) | Tested `2d0f6e6`, merged `eb1718fd318ddb293335ff6fd6b2ba066d6e1d17` | [PR 42343681464](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42343681464) and [main 42344622220](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42344622220) success |
| [#32 superscript/subscript](https://github.com/MohamedRef/pdfcraft-android/pull/32) | Tested `74bbfcc`, merged `50f972a73508e80f189faf68de23070a7f5e9422` | [PR 42343783621](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42343783621) success; [main 42345060768](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42345060768) running |
| [#34 provider metadata](https://github.com/MohamedRef/pdfcraft-android/pull/34) | `ad31d54e172909a52b3f6f39c7b79dfdaa0fe8be`, now targets main | [PR 42343815189](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42343815189) success, merge pending |

All four are inside the intended combined release scope. Current-head remote Rust/provenance, Android JVM, title and aggregate merge gates passed for each. The combined #35 source also passed [42344123479](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42344123479) before this documentation refresh, including **23 Android bridge tests** for backgrounds, heading bookmarks, selected text script, save/reopen, source preservation and existing signatures/forms/voice/ink paths. The refresh requires its own checks. Merged #30/#31 trees exactly match their tested heads; verify remaining merge trees and post-main runs. Native/JVM results are not physical Samsung or real-provider validation.

### Actions outage and accidental closure: resolved operational causes

- The API reported repository Actions enabled and workflow active, but dispatch returned HTTP 422, “Actions has been disabled for this repository”. Browser inspection showed **Workflows on this fork have been disabled**, with GitHub explaining fork compute reduction. The owner authorized reactivation; the browser’s re-enable button produced **Actions Enabled**. New PR checks are running again. This was the observed fork gate, not a proven billing failure. The user cancelled a support complaint once solved and requested browser/computer UI control stop; **no complaint was submitted and no further UI automation is authorized**.
- #34 was automatically closed when #33 merged because its description accidentally used an issue-closing keyword before the PR reference. The description was corrected and #34 reopened; its code was retained and is in the combined stack. Avoid GitHub closing-keyword syntax when merely discussing a deferred PR.

### Merge and publish sequence

1. Finish current-head checks; resolve failures on the same feature branches. Merge #30 → retarget/recheck #31 → #32 → #34, checking tested source-tree identity and post-merge main. Do not label skipped, cancelled or superseded runs green.
2. Merge the combined release-note/handover reconciliation after its checks; retain Gradle 0.0.11-beta / base 1101. Final main must include every intended feature and pass its actual tests.
3. Dispatch `android-update.yml` on verified main **once** for permanent-key signed ARM64 build and publication. Confirm source/tag, cert/package/ABI, actual manifest `0.0.11-beta (11012)`, independent digest/sidecar, public assets and updater discovery before advertising a download. No per-PR APK, signing rotation or replacement of prior releases.
4. Append exact merge/source/run/hash evidence to the mandatory audit and replace this live checkpoint after publication. Curated [release notes](releases/0.0.11-beta.md) cover features/fixes/improvements/known limits. Hardware and provider checkboxes stay pending until actually tested.

### Known behavior and outstanding tests

- Large PDF opening **not solved**: owner reported ~5 seconds before the viewer for a private encrypted ~340 MB, 869-page PDF versus ~1 second in Xodo; the .8 beta did not show a noticeable improvement. Earlier host/lazy-link/copy/timestamp changes do not establish a Samsung speedup. #24 timers are in source after the 0.0.10-beta release; [profiling protocol](PDF_OPEN_PROFILING.md) requires same-file cold/warm first-visible-page trials. Canvas submission is not GPU presentation. Never upload the private fixture.
- Filename “2” is not proven fixed on the actual Samsung/provider. #34 reproduces and corrects the class of reordered metadata-column misread; real-provider confirmation is still needed.
- Outline JSON import cap 16 MiB; source PDF copy cap 512 MiB; encrypted copy sources currently fail without a password prompt. Import/copy append with native Undo and preserve private reader bookmarks. Unmapped/truncated destinations are reported. Cooperative cancellation cannot interrupt a provider already blocked inside a read.
- Native heading analysis first 5,000 pages / largest 200 styles; Android exposes the complete native list, selecting up to nine levels. Superscript/subscript uses supported Unicode forms, protects changed drafts/IME and validates selection byte ranges and native text/generation. Background inspection is opt-in, bounded to 24-page groups and rejects structurally unavailable documents.
- Samsung S24 Ultra / Tab S11 S Pen pressure, button/eraser, hover, palm rejection, tablet/DeX/mouse/keyboard, RTL/accessibility, install/upgrade, SAF revoked/cloud/nonseekable providers, forms/XFA, OCR/search, comments/voice, signatures and edit/save/reopen remain device QA. Full Xodo/runtime parity is not claimed.

### Upstream release and next work

Latest published desktop stable is now [v0.19.0](https://github.com/storytold/pdfcraft/releases/tag/v0.19.0), immutable `8c572792d6760bdc903d6f9a032e3e38e8f71cb8`, published 2026-11-06 20:21:58 UTC. [Android impact review](UPSTREAM_0.19.0_REVIEW.md): 235 commits / 243 changed paths from the current baseline; 147 mobile core/vendor paths, twelve overlapping Android adaptations; six new headless commands for comment copy/paste, OCR words/review/dictionary and scan enhancement. This review does not import that engine or establish a speed fix.

Android remains pinned to reviewed stable v0.18.2 `7faa4f35cefb0dea04137ec475bdc770945c22cd`: 32 suitable crates, 9 vendor patches; lock 970 upstream paths, 24 adaptations, 2 omissions, 0 local additions in that lock table. Internal Rust package version remains 0.14.0. Against v0.18.2, 187/189 tool names are present and 186/187 shared definitions match ignoring whitespace; comment_add has the Android Sound/WAV adaptation. Against newer v0.19.0, six additional commands are missing; do not reuse the old 98.9% name coverage as a v0.19.0/runtime claim. Keep 3D/PRC and desktop egui/OS integration deferred.

After the combined release: dedicated reviewed engine-upgrade work for v0.19.0, provider-safe multi-document Bates integration, remaining runtime/schema/SAF parity and stylus lasso/move/resize/presets/handwriting backlog. Preserve owner AGENTS/signing, safe recovery, updater integrity, native annotations/forms/OCR/audio and bounded memory.

Maintain [mandatory append-only audit](https://github.com/MohamedRef/pdfcraft-android/blob/sync/storytold-0182-android-safe/docs/android-desktop-engine-parity-0.18.2.md) after significant steps. Source presence, a release-candidate version or a green host test is not evidence a feature shipped or worked on hardware.

---

## Historical checkpoints — retained for audit, superseded by the live sections above

The snapshots below describe earlier states. Their “next”, “unpublished”, “draft”, “0 open PRs” and pre-policy APK instructions are historical, not the current queue. Use the live checkpoint and `.github/ANDROID_SIGNING.md` for present gates.

## Historical release-number correction — 2026-11-06 (then unpublished)

- **Final owner-confirmed naming:** `0.0.10-beta (10012)`, with **no `.1` suffix after beta**. The Kotlin Gradle version parser deliberately maps the bare `-beta` to prerelease code 1, so `pdfcraft.versionCode=1001` and ARM64 manifest code `10012` are unchanged. `v0.0.10-beta` is the intended tag, without any numbered beta suffix. PR #23 has been corrected in place; superseded CI on older heads must not be used for merging.


- The owner explicitly requires **`0.0.10-beta (10012)`**, not another `0.0.9` prerelease. Verified Gradle code: base = `((major*100+minor)*100+patch)*100+prereleaseNumber`; `0.0.10-beta` gives base `1001`, ARM64 ABI digit `2` makes Android manifest versionCode **10012**. This strictly increases above public `0.0.9-beta.1 (9012)`.
- PR #22 release-preparation merged cleanly into `main` as `de7b44b23081e0f19c4669fdcfca4827c93bbfc1`; its `0.0.9-beta.2` value was **incorrect and never published**. Correct within branch `chore/release-0.0.10-beta` using a new independent PR with an exact-head CI gate. Rename curated release notes to `docs/releases/0.0.10-beta.md`. Keep release workflow signing identity, APK naming and source provenance unchanged.
- **At this documentation checkpoint, no new APK or prerelease is confirmed.** Wait for exact-current-head Rust/provenance + Android JVM + merge gate and post-merge main checks. Signed build/release must use `v0.0.10-beta`, not the obsolete tag. Manually dispatch one verified main workflow and validate signer, APK manifest/ABI, package ID, SHA-256 and public release assets.
- The owner also requested a refreshed README with live parity documentation and correct fork/download URLs; include it in this documentation/release correction PR. Avoid false F-Droid availability or 32-bit APK claims. Large-PDF opening latency vs Xodo and Samsung stylus hardware behavior remain unresolved/unverified.

## Historical checkpoint — S Pen batch prepared before publication

- **Last published beta:** [`0.0.9-beta.1 (9012)`](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.9-beta.1), permanently signed ARM64. It **does not include** this S Pen feature batch. **Next correct candidate `0.0.10-beta (10012)` is being prepared in the numbering-correction PR, NOT publicly downloadable yet.** Gradle base `pdfcraft.versionCode=1001` yields ARM64 manifest build `10012`; verify this actual value in the signed APK before publishing.
- **All 3 features already merged into main:** [PR #19](https://github.com/MohamedRef/pdfcraft-android/pull/19) pressure-sensitive S Pen appearance, merge `4e711efb37db0f5436f8904140ffc5b158051ee6`; [PR #20](https://github.com/MohamedRef/pdfcraft-android/pull/20) real editable Ink Eraser, merge `5f2dabd06c7ebbc70208193235993a009662fb84`; [PR #21](https://github.com/MohamedRef/pdfcraft-android/pull/21) historical stylus input and display-only hover cursor, merge `4c852ea20fdb42565998f812b840efff977980b2`. Feature #21 includes bounded snapshot fix `8a5ff08850e799b200cfb9bef3ab97ff586f0d46`.
- **Latest feature head CI:** [PR #21 workflow 42258022781](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42258022781) passed Rust/provenance, Android JVM and `Merge gate (Rust and Android)` on exact `5df209fd2905fd2f7191ac92ba3d718e224d9183`. No conflicts, unresolved reviews or PR blocker. **Post-merge main CI:** [workflow 42260164077](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42260164077) completed **success** at `4c852ea20fdb42565998f812b840efff977980b2` for Rust/provenance and Android JVM; signed APK and PR-only aggregate gate skipped intentionally on push. Source provenance desktop stable v0.18.2 unchanged.
- **Release preparation:** [PR #22](https://github.com/MohamedRef/pdfcraft-android/pull/22) was green on `1067deb` (workflow `42262846476`) and merged as `de7b44b23081e0f19c4669fdcfca4827c93bbfc1`. Its `0.0.9-beta.2 (9022)` version was superseded **before any release** by the owner's next-version request. On `chore/release-0.0.10-beta`, correct Gradle/notes/README to `0.0.10-beta (10012)`, run fresh Rust/provenance, Android JVM and merge gate, merge only when clean, and verify new main CI. **Then** dispatch one manual `PdfCraft Custom - tests and APK` workflow on main (not tag-based Release workflow) to build a permanent-key signed ARM64 APK, confirm manifest/version/signing cert/hash, publish public GitHub prerelease with APK + `.sha256` and categorized notes. Check actual release assets and links, then record verified source SHA, actions URL, signer fingerprint and APK hash. Never create multiple betas for one feature PR.
- **Outstanding Performance Issue — STILL NOT SOLVED:** owner continues to see significantly slower PDF opening than Xodo, especially large PDFs. No verified device before/after performance data; previous copy/parse/lazy links PRs have **not** met opening-speed objective. After publishing the one beta, investigate in **separate performance PR**: device staging from ContentResolver/SAF, durable copy vs direct seekable FD when safe, native PDF parse/decrypt, overlay extraction, first page Canvas/render and actual first paint. Compare identical small, large, encrypted and multipage files against Xodo under cold/warm conditions; preserve pending working-copy recovery, source file and signatures; no unbounded memory loads. GitHub Issues are disabled (HTTP 410); track here and in parity audit until proven improved.
- **Unverified on Samsung:** S Pen pressure/eraser buttons/hover/cancellation, palm rejection and integration on S24 Ultra and Tab S11; JVM/Rust CI is not real hardware validation. No installed device or SAF save/reopen proof claimed. Audit: https://github.com/MohamedRef/pdfcraft-android/blob/sync/storytold-0182-android-safe/docs/android-desktop-engine-parity-0.18.2.md.

## Historical checkpoint — 0.0.9-beta.1 (9012)

- **Official release:** [PdfCraft `0.0.9-beta.1 (9012)`](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.9-beta.1), published 2026-11-06 16:04:11 UTC. ARM64 permanent-key signed APK and `.sha256` are attached. Release APK SHA-256: `f1c4f57608e5a34c2f72468c51affa01735f715dfdb0c81e907b2c70a0332739`.
- **Published source:** `bee4f80a4825c7b5ee4f289592c5b96332e66935` on `main`, including PRs [#16](https://github.com/MohamedRef/pdfcraft-android/pull/16) (native open), [#13](https://github.com/MohamedRef/pdfcraft-android/pull/13) (seekable-copy), [#14](https://github.com/MohamedRef/pdfcraft-android/pull/14) (stylus routing) and [#15](https://github.com/MohamedRef/pdfcraft-android/pull/15) (stroke style/order), with [#17](https://github.com/MohamedRef/pdfcraft-android/pull/17) CI policy and [#18](https://github.com/MohamedRef/pdfcraft-android/pull/18) notes.
- **Published release tests:** [workflow 42246678785](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42246678785) completed success: Rust/provenance, Android JVM and signed ARM64 APK. PR-only merge gate skipped by design on manual dispatch. Existing PR #15 head checks were green before its merge at `bee4f80`. User has not reported on-device installation or benchmark results yet.
- **Open PRs at the checkpoint:** zero. A new independent feature branch `feat/stylus-pressure-ink` has been started, with a PR and CI to follow. Do not mistake branch work for merged product or a new release.
- **Required workflow:** finish each feature in one PR, wait for Rust/provenance + Android JVM + aggregate merge gate, resolve conflicts, merge sequentially; **one signed Beta only after the complete 3-feature batch**, not one APK per PR. After every milestone update this handover and the mandatory audit at `sync/storytold-0182-android-safe`. Treat older release and PR status below as historical checkpoints.

**Snapshot: 2026-11-06.** This is a living handover. Before making any changes, recheck GitHub `main`, open PRs, Actions, releases, and the mandatory audit document. Historical snapshots are not a substitute for live checks.

## Repository and source of truth

- Android repository: https://github.com/MohamedRef/pdfcraft-android
- Mandatory append-only audit: https://github.com/MohamedRef/pdfcraft-android/blob/sync/storytold-0182-android-safe/docs/android-desktop-engine-parity-0.18.2.md
- This handover: `docs/ANDROID_HANDOVER.md` on `main`.
- Desktop upstream: https://github.com/storytold/pdfcraft , pinned at **v0.18.2**, source commit `7faa4f35cefb0dea04137ec475bdc770945c22cd` in `docs/android-engine-source.json`; Android provenance allowlist in `docs/android-engine-provenance-lock.json`.
- Latest *release-source* commit verified in `main` at this snapshot: `d2baefdd064554766b1be281209060687c23033e`. A documentation-only handover commit can advance `main` beyond that SHA without changing the released binary; do not confuse the two.
- Open PRs at snapshot: **0**. PRs #5 to #11 are all merged, including stacked #9 and #10 into the #8 foundation branch before #8 landed in `main`. No new performance feature PR has been opened yet.
- Device targets: **Samsung Galaxy S24 Ultra** and **Galaxy Tab S11**, Android APK **arm64-v8a** only by default; `x86_64` opt-in for emulator builds, not a distributed extra ABI. Respect responsive Compose layouts, One UI multi-window and S Pen.
- Application ID: `io.github.mohamedref.pdfcraft`.

## Completed work (verified merged)

| PR | Result |
| --- | --- |
| [#5](https://github.com/MohamedRef/pdfcraft-android/pull/5) | Protect local PDF recovery copies when SAF/provider save fails; no data-sacrificing overwrite for test convenience. |
| [#6](https://github.com/MohamedRef/pdfcraft-android/pull/6) | Backport Android-safe PDF validation fixes from upstream v0.18.2. |
| [#7](https://github.com/MohamedRef/pdfcraft-android/pull/7) | FormCalc/XFA safety and numeric/hex regression fixes; integrated into the modular engine. |
| [#9](https://github.com/MohamedRef/pdfcraft-android/pull/9) | Android native bridge preserves voice, sticky notes and comment formatting; merged into #8 foundation. |
| [#10](https://github.com/MohamedRef/pdfcraft-android/pull/10) | Source provenance pin/checker for stable engine with documented Android exceptions; merged into #8 foundation. |
| [#11](https://github.com/MohamedRef/pdfcraft-android/pull/11) | About > Check for Updates, published Alpha/Beta/Preview/Stable GitHub Release discovery, monotonically newer `versionCode`, APK SHA-256/package/signing-certificate verification, user-approved Android installation, no silent install. Merge `deaf3676140dd2cd6c76bd7c195faa670115329b`. |
| [#8](https://github.com/MohamedRef/pdfcraft-android/pull/8) | Merge suitable stable desktop v0.18.2 Rust engine into Android, retaining mobile bridge, Forms/XFA safety and #11 updater; merge `72083071ac3395b0c3a8a378041f23a8cb714d4f`. |

**Integration checks:** [PR #8 Actions 42218541208](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42218541208) passed Rust (including provenance), Android JVM, release-mode ARM64 APK smoke and aggregate merge gate for exact head `5ea3f72e19f72a7c2545cda05e1cd2f91f3ed1bd`. The merge commit used the same source tree. The intermediate post-merge `main` [run 42221318495](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42221318495) was **cancelled** by a later push; never label it green.

## Historical release checkpoint: 0.0.7-beta.4 (7042)

- **PdfCraft 0.0.7-beta.4 (7042)**, [public non-draft prerelease](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.7-beta.4), signed ARM64 APK.
- [Direct APK](https://github.com/MohamedRef/pdfcraft-android/releases/download/v0.0.7-beta.4/pdfcraft-android-0.0.7-beta.4.apk); 48,372,020 bytes; asset SHA-256 `b8c967665383bd5641339577dd22635af696b85df08d425c406dd9efc65a475c` (GitHub release asset metadata). A `.sha256` file accompanies it.
- [Release-source CI 42221831656](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42221831656): Rust/provenance, Android JVM and **permanently signed APK job** all completed **success** for source SHA `d2baefdd064554766b1be281209060687c23033e`. On a `main` push, PR-only ARM64 smoke/merge gate jobs are **skipped by design**.
- Signing workflow verified package ID and APK cert. Certificate SHA-256 `0cb9f18f2e41e2cf0b0f1866b409adff798c1d83dfe6325d03fbb0b13ee051c1` matches earlier public **0.0.7-beta.3 (7032)** signing logs. This supports signature-compatible upgrades but **does not prove** an upgrade was performed or that user data survived one.
- The predecessor [0.0.7-beta.3 (7032)](https://github.com/MohamedRef/pdfcraft-android/releases/tag/v0.0.7-beta.3) was published *before* the complete v0.18.2 engine import. Do not confuse it with beta.4.
- Gradle: `apps/pdfcraft-android/android/gradle.properties` has `pdfcraft.version=0.0.7-beta.4`, `pdfcraft.versionCode=704`, `pdfcraft.abis=arm64-v8a`. `app/build.gradle.kts` computes the actual single-ABI manifest `versionCode=7042` by appending ABI digit `2`.

## Historical initial performance investigation — before PRs #12, #13 and #16

**User observation:** PdfCraft takes noticeably longer than Xodo to open large PDFs. There is **no collected side-by-side timing or device trace yet**, and **no performance fix has been coded or tested**. Treat the following as code-confirmed potential bottlenecks, not measured causal attribution:

1. `apps/pdfcraft-android/android/app/src/main/java/io/github/artcraftandroid/pdfcraft/engine/DocumentFiles.kt` > `workingCopy(uri)`: non-app-owned `content://` / external documents are streamed in full to an app-private PDF before opening. `dropCopyIfReachable` can delete reusable copies when the original is reachable; opening again can repeat the full copy. The existing `PendingWorkingCopy` recovery marker takes priority and **must never be bypassed**.
2. `.../ui/AppViewModel.kt` > `open()`, `openFile()`, `loadLinks()`: after the source copy and native `eng.command { open(...) }`, the app loads widgets, comments, **links for every page** in one blocking command, and signatures before setting `document = doc` and showing the viewer. This introduces work that scales with page count before the first visible page.
3. `apps/pdfcraft-android/src/lib.rs` > `MobileSession::open`: the JNI/UniFFI bridge currently passes an absolute path into `doc_open`; the Rust engine reads/parses the file into memory. Removing the Android copy by itself **does not eliminate parsing and memory costs**.
4. `.../engine/LocalFiles.kt` thumbnail generation for `content:` inputs also copies the file when an uncached thumbnail is required. Rendering has its own queue (`PageImages.kt`), so measure **time to first paint** separately from **time until viewer UI**.

**Desired behavior:** read from the original source *when safe and supported*, show the first page quickly, keep editing/voice/annotations/forms/signatures/SAF save protections intact. Android SAF `content://` is not necessarily a seekable filesystem path. `ParcelFileDescriptor` and direct read-only access can be investigated for supported providers, with an explicit fallback to protected local working copy for cloud/non-seekable sources. If enabling direct read, keep the descriptor valid across native access and still use copy-on-write/rollback for edits; do not write directly to the provider as an unsafe shortcut.

## Historical initial next actions — superseded by current owner batch policy

1. **Recheck** `main`, PR list, CI jobs, Release metadata, required signing workflow, and audit file. Never assume the above snapshot is current.
2. Start a **single focused performance change**, not multiple parallel features: instrument `pick/open -> content provider copy -> Rust open -> widgets/comments/links/signatures -> viewer shown -> first page render`, using elapsed monotonic time and size/page count without logging user file names, PDF contents or private URI tokens. Benchmark identical PDFs in PdfCraft and Xodo on the target Samsung phones/tablets, local vs SAF/cloud when possible. Do not fabricate results.
3. Address **eager all-pages link scanning** as a low-risk first optimization: lazy per-visible-page/on-demand link hydration or background fetching without blocking first paint; make sure link taps, search, forms, comments, signatures, audio and cancellation remain correct. Test PDFs with thousands of pages, embedded links, forms, XFA, encrypted files and signatures.
4. Investigate **read-only in-place/seekable file descriptor support** and **safe reuse of unchanged working copies**, including cloud fallbacks; preserve `PendingWorkingCopy`, provider permission loss recovery, crash-safe write-back and all existing Android capabilities. Never silently reuse stale copies or trust size/mtime alone when a provider gives unreliable metadata.
5. Run relevant Rust, Android JVM, provenance, ARM64 release-mode APK, aggregate merge gate, and regression tests **against the latest `main`**, fix on the same feature branch, and only merge when everything required is green and conflict-free. Verify the new `main` after each merge. No new feature until the prior one has been fully merged/verified.
6. For a new user-approved release: preserve the permanent PKCS12 signing identity, confirm package/versionCode/digest, publish a **public non-draft** GitHub Release with direct signed ARM64 APK and a `.sha256`, verify the release API and updater discovery. Do not publish a debug-signed test artifact as a release.
7. Device regression gates outstanding: install/update beta.3 -> beta.4 and beyond without loss of app data, open/switch/scroll/zoom large PDFs and measure first paint, edit/save/SAF revoked and failed write, OCR, bookmarks, links, comments/voice/sticky notes, FormCalc/XFA, digital signing, multi-window and S Pen. **None of these physical-device end-to-end tests is verified yet**.

## Release numbering and project rules

- Display every build as **`versionName (actualManifestVersionCode)`** as required by `AGENTS.md`, e.g. `0.0.7-beta.4 (7042)`.
- The owner explicitly chose to **keep beta.4 numbering unchanged**. Starting with *future* updates: SemVer `MAJOR.MINOR.PATCH` with beta labels; e.g. small bug fixes may move `0.0.8-beta.1` then `0.0.9-beta.1`, larger backward-compatible enhancements `0.1.0-beta.1`, a major milestone `1.0.0`. Update both `pdfcraft.version` and **matching computed** `pdfcraft.versionCode` according to `app/build.gradle.kts`; check the resulting manifest integer increases across all existing published channels.
- Never delete or disable Android functions to make CI green. Preserve signer certificate, user's documents, recovery paths, render/edit/sign/audio/comments/OCR and Android responsive support. Never claim real-device tests or faster-than-Xodo results without measurements.
- Required progress logging: append commits, CI URLs, pass/fail/skipped jobs, merge SHAs, limitations and device-unverified notes to the **mandatory branch audit document** linked at the top; update this handover at meaningful milestones.

## Archived starting instruction (earlier baseline)

Read this file and the full mandatory audit. Inspect live GitHub. The last confirmed published product is **0.0.7-beta.4 (7042)**, all earlier PRs are merged, and the *newest unresolved request* is **large-PDF opening latency vs Xodo**. Make a measured, safe, Android-focused performance improvement through one PR, not just a plan. Keep all functionality and publish a signed version only after verified merge and release gates.

### Large PDF performance — PR #12 review checkpoint (2026-11-06)

- Refreshed live state: main `05963db9a69901cc4b7a9ff38524b81163e9ae69`, latest release unchanged **0.0.7-beta.4 (7042)**, one existing draft PR [#12](https://github.com/MohamedRef/pdfcraft-android/pull/12) at `ccf8a519`. Continued that PR and merged latest main into its branch; no second feature PR.
- Narrowed change to lazy visible-page links plus opt-in monotonic instrumentation. Removed metadata-only working-copy cache: provider size/mtime cannot guarantee unchanged contents. Recovery/full-copy safety retained. Direct seekable/provider reading and thumbnail copy elimination are deferred pending safe lifetime/copy-on-write tests; native parsing unchanged.
- Links load in batches of at most 12, drain the visible range, invalidate on generation changes, discard stale results after document switch/edit and propagate coroutine cancellation. Link map is Compose observable. Widgets/comments/signatures still load before display to preserve interactive behavior.
- Enable timing: `adb shell setprop log.tag.PdfCraftOpen DEBUG`, then `adb logcat -s PdfCraftOpen:D`. Fixed-stage durations: provider metadata/copy, native open, widgets/comments/signatures, visible links and page rendering. `viewer_frame_ms` and `first_page_canvas_ms` are elapsed since open request (including copy/native); Canvas submission is not proof of GPU display. Disable with `adb shell setprop log.tag.PdfCraftOpen INFO`. No URI, password, file name or contents in these timing records.
- Tests added for 10,000-page selection, multiple batches, invalidation and extreme viewport bounds. CI pending on the new head. No Samsung/emulator execution, 100/500 MB sample benchmark or Xodo comparison available locally; **no measured speed improvement claimed**. Release/version unchanged until verified merge.

- Follow-up review: hydrate a tapped page before dispatching the first link tap if viewport loading has not finished; abandon the tap if the document/generation changes while waiting. Existing field/comment precedence retained.

- Release preparation on the same PR: next patch beta `0.0.8-beta.1` with base code `801`, expected ARM64 **0.0.8-beta.1 (8012)**. Actual APK manifest must confirm 8012. Existing **0.0.7-beta.4 (7042)** and its public asset remain unchanged. On verified merge, the existing main workflow builds with the permanent key and publishes the new version only after Rust/Android tests and signing/package checks. Do not report publication until that run and Release API succeed.

### Owner policy: tests per PR, signed APK per merged batch (2026-11-06)

- Separate CI-only change: Rust/provenance and Android JVM/regressions plus `Merge gate (Rust and Android)` on each PR. No separate APK packaging job per PR. Android JVM still compiles matching native UniFFI bindings as necessary.
- Ordinary main pushes run tests without signed publication. After merging the batch, manually dispatch `android-update.yml` on main once to run tests and build/verify/publish the permanent-key signed ARM64 APK. Certificate, package, manifest, versionCode and digest gates remain. This owner instruction supersedes historical per-PR APK requirements.
- GitHub reported main was not branch-protected at inspection. If protection is configured, require the new `Merge gate (Rust and Android)` status and title check, retiring the old ABI-APK gate name. Release-note improvements are in a separate PR. No product behavior or native engine change in this CI PR.

### Categorized release notes — separate change

Owner requires every release to explain features, fixes and improvements. Enable GitHub generated notes grouped by enhancement/bug/performance labels; preserve source/build identity, signing/hash gates and manual-batch release policy inherited from the CI PR. Durable rule added to AGENTS.md. Supplement generated notes with actual behavior, known issues and evidence limits before user handoff. No product/native change; no APK rebuild needed for notes alone. Public beta.8 notes already record owner's negative large-file performance result, with unchanged APK bytes.

### Measured native opening work on the supplied encrypted PDF

- Local profiling found standalone document-timestamp discovery decrypting unrelated image stream payloads. Added a bounded raw-metadata scan using the existing parser and stream-boundary validation; names/keys (not encrypted PDF strings) identify candidates. Every match is then loaded/decrypted and validated through the original path. Compressed, edited, repaired and uncertain objects retain the normal reader; no signature/security feature disabled.
- Initial direct-value-only prototype failed the existing incomplete-stream-cache regression and was corrected **before publication** to use the original raw stream parser. Malformed stream boundaries still report errors and cannot be cached as a complete scan. Added differential escaped-name/AES128/AES256 and unreadable timestamp stream regressions.
- Local `cargo +1.99.0 test --locked -p pdfcraft-sign -p pdfcraft-cos`: **333 passed, 0 failed, 5 ignored** (7 test/doctest result groups). Updated only three narrow engine-source provenance exceptions with reasons; stable upstream SHA unchanged. New exact-head CI and final host timings still required before merge.
- The supplied file is encrypted with no repair notes; host native opens before this fix were roughly 2.5–4.4 seconds, while raster generation was around 0.07–0.12 seconds. These are host dev/optimized timings, not controlled Android benchmark results. Original file bytes are never committed or redistributed. Android provider file-name discrepancy is not reproduced in native host API.

- This native fix is isolated from provider copying, stylus, ink appearance and CI policy per owner instruction. Final local host probe on supplied encrypted file: MobileSession open 1848/1871/1918 ms, first raster 74/72/76 ms; prior uncontrolled host samples roughly 2.5–4.4 s. No Samsung speed-up claim.

- Native PR updated against main `a6968a3` after verified CI-policy #17 and notes #18 merges. Current required gates are Rust/provenance + Android JVM + Merge gate (Rust and Android); no per-PR APK. Native code remains isolated from provider/stylus/ink features.

### Next sequential performance increment: seekable provider snapshots — 2026-11-06

- Owner explicitly requested the next feature after #12 merge, while #12 post-merge signed publication continues. Started from main `172be4b10daa1ff98f848074d07b799b40d6d21a`; no outstanding feature PR at start. PR #12 exact-head tests passed; its main run is [42235100637](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42235100637), currently Rust success/Android pending.
- In-place opening is **not enabled**: save, print, share, signing and encrypted-copy paths require a durable local file; removing it before a full lifecycle redesign risks data loss. This increment instead transfers seekable regular provider asset ranges to a fresh local snapshot through `FileChannel.transferTo`, preserving the full working-copy/recovery design. Asset offset/declared length respected; unknown/nonregular sources stream, unsupported descriptor paths retry the original provider stream into a truncated temporary file. Source is read-only. No metadata-only cache.
- Transfer handles partial progress, switches to a bounded 256 KiB buffer when zero/unsupported transfer occurs, rejects unexpected EOF/overflow and zero progress, and cleans up partial temporary files before returning errors. Added JVM regressions for asset subranges, short transfers, zero-transfer fallback and truncation/overflow. Tests pending; **no device speed claim**.
- API references: https://developer.android.com/reference/java/nio/channels/FileChannel and https://developer.android.com/reference/android/content/res/AssetFileDescriptor . Timing adds `provider_descriptor_copy` and `provider_stream_fallback`; no paths/content logged.
- Prepared next sequential patch **0.0.9-beta.1 (expected ARM64 9012)** to avoid reusing #12's intended **0.0.8-beta.1 (8012)** release number. Actual manifest and permanent signer require CI verification. No merge or second release yet. First Aid 2026 owner baseline remains approximately 5 s PdfCraft / 1 s Xodo, not an instrumented measurement.

- Provider-only PR now stacked on standalone native fix #16, so its CI validates native+provider integration without mixing the source diff. Retarget to main only after #16 merges and verify tested merge tree is unchanged. New CI policy inherited from main: no per-PR APK.

### Batch 1 of three PRs — stylus and annotations

Owner requests batches of three PRs and Xodo-like stylus/annotation capabilities. Current batch: #13 seekable provider snapshots; second PR adds stylus/finger routing; third preserves per-stroke ink appearance. Each needs Rust/provenance, Android JVM, ARM64 and aggregate checks; merges remain sequential against latest main. Existing #12 signed release continues independently.

Stylus scope: pen input owns its pointer, palm/finger contact does not cancel or extend that pen stroke; a pen arriving after a finger cancels provisional finger ink and takes over. After using the pen, fingers navigate for the tool session; explicit persisted Pen only option works before first contact. Two fingers still navigate in finger-drawing mode. Eraser tips are ignored (never accidentally draw); erasing behavior, pressure, hover/button shortcuts, lasso and handwriting are **not implemented in this increment**. Cancellation discards provisional ink. Requires real S Pen testing; JVM policy tests are not device evidence.

Reference behavior: https://feedback.xodo.com/support/solutions/articles/35000202905-stylus-and-fingers and https://feedback.xodo.com/support/solutions/articles/35000202835-adding-an-ink-annotation . Pressure reference: https://feedback.xodo.com/support/solutions/articles/35000202927-how-to-enable-pressure-for-ink- . Long-term parity must be tracked feature by feature; no claim to all Xodo capabilities or assets.

- Stylus-only PR updated on provider #13 → standalone native #16 → current main with merged CI #17 / release notes #18. Source diff remains stylus routing/preferences/tests only. No per-PR APK; full signed packaging once after merged features.

### Batch 1 third increment — ink appearance persistence (2026-11-06)

- Current mobile ink preview and export used the latest global pen style for all uncommitted strokes. Capture color, opacity, width and author at stroke start instead; preview and saved PDF annotations use that immutable appearance through undo/redo.
- Export groups only adjacent same-page/same-appearance strokes, keeping red/blue/red overlap order intact; global grouping by style would reorder overlapping ink. Existing native Ink annotation tools remain unchanged and editable; no flattening or pressure claim. Added JVM regressions for consecutive grouping, multi-page/style boundaries and immutable style transitions.
- Based on main `172be4b` as an independent third PR alongside #13 and #14. Integration must merge latest main into each remaining PR and rerun gates after earlier batch merges. No new version branding in this PR: preserve the release version selected by integrated main.
- Next stylus backlog: pressure-preserving PDF appearances, real stroke eraser + physical eraser/button mapping, hover, historical/coalesced input and cancellation/device traces; then lasso/move/resize, favorites and handwriting. Existing text markup, notes, voice, forms/signatures and undo are retained. Xodo parity is a roadmap, not a verified current claim.

- Integrated #13 and #14 into the third PR; CI now validates all three increments together. Retarget to main after prior sequential merges only if the resulting tested source tree is unchanged; otherwise rerun checks.

- Ink-only PR updated to the complete current stack: #16 native → #13 provider → #14 stylus → #15 ink appearance, inheriting already merged CI #17 and release notes #18. Each source diff remains separate. Required current-head gates are Rust/provenance + Android JVM + Merge gate (Rust and Android). No additional APK until this complete stack is merged; then manually dispatch one signed ARM64 release.

### Next batch — S Pen improvements (in progress, 2026-11-06)

**Owner-approved order:** (1) pressure-aware ink appearance in PDF, (2) real eraser with stylus eraser/button handling, (3) hover and high-frequency/historical stylus input + cancellation regression tests. One PR at a time: finish/merge/test the preceding PR before starting the next, then publish one new Beta with monotonically increasing `versionName (manifest versionCode)`. Lasso/transform, favorite pens and handwriting polish remain later backlog.

**Feature 1 technical scope:** `feat/stylus-pressure-ink` starts from published `bee4f80`. Android Compose pointer events expose stylus pressure; capture synchronized page points and pressure samples. A PDF Ink annotation has one stroke width (`/BS /W`) rather than per-point width, so approximate variable-pressure appearance with adjacent ordered sub-strokes in discrete width bands. Keep source pen styles, original paint order, redo cancellation and existing native engine immutable. Bound number of exported segments to prevent unbounded PDF annotation growth. Normal finger ink and snapped shapes use a constant selected width. Test touch vs pen, missing/invalid pressure, low-to-high strokes, contiguous segments and annotation limits. Batching must avoid one UI refresh per segment. **Physical Samsung S Pen correctness, SVG-style smooth pressure, edit-as-one-stroke, and Xodo parity are not yet verified.**

**Acceptance gates for feature 1:** compile/run Android JVM tests, Rust/source provenance and merge gate on the exact current PR head. Verify no loss of forms, voice/comments, saved PDF, native signing, SAF recovery and ink undo/redo. Device-specific pressure traces and re-opened PDF visual checks are still outstanding; do not claim on-device success without data. No release build during individual PR development.

### Batch 2 progress — pressure ink integrated (2026-11-06)

- Feature 1/3 [PR #19](https://github.com/MohamedRef/pdfcraft-android/pull/19) pressure-aware saved PDF Ink was implemented on its own branch, passed [exact-head Rust/provenance + Android JVM + aggregate merge gate CI 42250792199](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42250792199), had no merge conflicts, and merged to `main` as `4e711efb37db0f5436f8904140ffc5b158051ee6`.
- [Post-merge main CI 42251765098](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42251765098) passed both Rust and Android tests. Non-PR Merge gate and signed APK jobs skipped as designed. This is **not yet a published build**; released `0.0.9-beta.1 (9012)` predates PR #19.
- The first PR's initial Android compile failed because shared gesture callbacks changed; the same PR corrected callers in DigitalSign, FillSign and Markup. Superseding head CI was green. Preserve native PDF ink editability with the documented pressure approximation, not single-object pressure serialization.
- Next, feature 2/3: use already-implemented native `Edit::EraseInk` / `pdfcraft_annot::erase_ink` to erase **parts** of ink without touching signatures, text markup or other annotations. Expose a bounded, permission-checked Android eraser command and Draw toolbar interaction for eraser mode, stylus eraser tip and pen button where reported by Compose. Preserve local in-progress ink, undo/redo, existing SAF recovery and no-APK-per-PR policy. Device S Pen button/eraser signals cannot be verified on CI; only claim real-device behavior after Samsung testing.
- Feature 3/3 hover and historical/coalesced input follows **only after feature 2 PR passes and merges with a clean post-merge main**. A single owner-signed beta follows only after all three are verified and merged.

### Batch 2 progress — real eraser merged, feature 3 next (2026-11-06)

- Feature 2/3 [PR #20](https://github.com/MohamedRef/pdfcraft-android/pull/20) implements a local Draw eraser plus S Pen eraser-tip/button routing, bound to the existing native `Edit::EraseInk` and validated Android-only `comment_erase` wrapper. Normal comment/annotation editing, stylus pressure, signatures, SAF recovery, and Draw/local/native undo behaviors remain in place. Input coordinates are transformed for rotated/cropped pages; only ordinary unlocked Ink annotations are targeted. Tests include partial erasure, no-hit, unrelated annotations, undo/redo and invalid inputs.
- [PR #20 CI 42254360818](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42254360818) passed Rust/provenance, Android JVM and the aggregate Merge gate on exact head `fcf63403130f8635ffdeb45dbc6b4012ba2b4bb7`. No conflicts or unresolved review threads. Merge commit to `main`: **`5f2dabd06c7ebbc70208193235993a009662fb84`**. [Post-merge `main` CI 42255258593](https://github.com/MohamedRef/pdfcraft-android/actions/runs/42255258593) passed Rust/provenance and Android JVM; signed APK and PR-only gate skipped by design. **2/3 features merged, no release built**.
- Feature 3/3 will add a non-mutating pen hover cursor and capture valid high-frequency Compose `PointerInputChange.historical` samples with monotonic ordering, finite coordinate filters, bounded work, and pressure interpolation (historical events do not include pressure). Stylus/palm/finger routing, cancellation, signatures and existing annotation workflows must remain unchanged. Android JVM unit tests for noisy/duplicate/out-of-order history and bounds required. Hardware S Pen hover, button mapping, true historical pressure and real-device display latency remain unverified.
- Finish feature 3 in its own PR, verify Rust + Android JVM + merge gate, merge only if clean, then verify post-merge `main`. Only after all three feature PRs pass and merge prepare **one** permanently signed ARM64 Beta with increasing version code and accurate generated release notes. Still no device benchmark/Xodo parity claim.


### Adaptive tablet layout and desktop input audit — 2026-11-06

- Branch `feat/android-adaptive-tablet-reader`, separate from draft perf PR #24 and embedded bookmark export PR #25, based on main `da4bc288`. See [detailed implementation and QA checklist](ANDROID_TABLET_DESKTOP_INPUT.md).
- **Existing before this branch:** mouse wheel scrolling and Ctrl+wheel zoom, mouse drag text selection, DeX/ChromeOS hover zoom buttons, and opt-in keyboard shortcuts (N/P/Page Up/Down/arrows/Ctrl+P/Ctrl+plus/minus). No duplicated renderer or native engine changes.
- **Added:** expanded-window adaptive reader with collapsible virtualized page navigation pane, selected page, direct page jump, zoom and fit-width controls. Tablet breakpoint requires width >=840dp and smallest width >=600dp, or desktop detection. Compact and Reading Mode preserve old one-pane view. New tests cover breakpoints and navigation through window resize.
- **Pending:** exact-head CI merge gate and manual tablet/DeX/Chromebook, accessibility, multiwindow, mouse, keyboard, stylus/form input regression. No beta built; do not claim on-device tests or PDF-open speed gains.

### Direct-access ink toolbar follow-up (2026-11-08, still unmerged)
- New `DrawToolbar.kt` replaces only Draw's single-row subtoolbar with an immediate two-row, pen-first surface. First row: 5 real pen style actions + Eraser/Lasso. Second row: 3 saved pens, Color, Settings and 3 shapes. On narrow devices rows scroll independently but no auto-navigation hides the active primary controls.
- Nib silhouettes reused from the app's own `InkPresetsPicker.kt` and short captions have full accessibility descriptions. All ink operations still use the existing v0.19.0 PDF-native engine and signed APK remains unchanged.
- Viewer bottom padding and property-sheet offset now use the 112dp drawing toolbar height to prevent obscuring the PDF. Exact-head Android JVM/Rust and merge-gate tests plus real S Pen/device testing remain REQUIRED before merging.
- Source audit: Tratto MIT, Folio Apache 2.0, xnotes MIT reviewed. Direct toolbar composition is original code; no external code/assets were copied. See [Pen UX repair](ANDROID_PEN_UX_REPAIR.md).

## APK DOWNLOAD FAILURE - CHROME SUCCEEDS, IN-APP STALLS (2026-11-08, history)

- **User reproduction:** GitHub Release APK downloads normally in Chrome, while the PdfCraft in-app update downloader spins and eventually fails. Account access and repo signing are not evidence of an outage. This isolates investigation to the Android client/CDN network flow, but no on-device HTTP trace has been collected.
- **New user evidence, 2026-11-08:** The same in-app download **succeeds as soon as the user enables Cloudflare 1.1.1.1**. It also succeeds in Chrome without that workaround. This strongly suggests a device/app-network-stack + ISP/DNS/CDN-route interaction rather than a universally missing or corrupt Release asset. **Now resolved by follow-up below:** DNS-only fails; full WARP works. Do not call the timeout/retry implementation the proven root cause.
- **Follow-up device result, 2026-11-08:** User confirmed **1.1.1.1 DNS-only FAILS**, but **WARP SUCCEEDS** for the in-app APK download; Chrome succeeds without WARP. The VPN/tunnel path rather than resolver-only change is the discriminator. This strongly favors routing/peering/filtering or transport-specific behavior on the original network path. It does **not** prove the ISP, CDN, Android TLS implementation, or client User-Agent is individually at fault. Collect sanitized network exception/status/redirect-host + elapsed time to isolate.
- **Browser fallback now in PR #62:** The Update panel presents `Download APK in browser instead` using the *already validated* exact GitHub Release asset URL. This lets users leverage Chrome's successful network path. Pause any in-app transfer before switching. Browser downloads are installed manually; the app's built-in SHA-256 verification **does not** cover the browser file. Android still enforces signing identity when upgrading a package; don't claim equivalent in-app integrity verification. Browser fallback is not an automatic network cure and does not need WARP.
- **Code finding:** In-app `HttpsURLConnection` had a 20s read timeout and did not automatically retry transient network errors; it retained a digest-named partial for a *manual* Resume instead. This can explain the reported stall/failure, but device root cause is not proven.
- **Proposed isolated fix:** branch `fix/android-release-download-retries`: 20s connect, 40s read, at most three delayed automatic attempts on socket timeout/reset, DNS interruption, truncated response or retryable GitHub CDN HTTP 408/429/5xx. Resume from the exact saved byte offset using strictly verified HTTP Range metadata. Never retry invalid ranges, bad certificates, wrong hash, incorrect package/signature or storage failures; cancellation stays immediate. Existing final SHA256/Android package/signature validation remains mandatory.
- **Verification:** JVM tests cover retryability classes, bounded backoff and existing 200/206/416 resume invariants. **Do not claim tested or merged until exact-head Rust, Android JVM and merge gate pass.** Real Galaxy S24 Ultra test with Wi-Fi interruption, retry after 20-40s stall, HTTP 206, Android install and release CDN remains pending.
- **Release:** This fix belongs to a later tested release batch; do not alter or republish `0.0.15-beta` or its signing key.
