# Scanner: handover

## Page buttons below the page (#1401, 2026-12-31)

- In Enhance and Adjust, Flatten page, Fill margins and Remove fingers have a row of their own under the page (`PageOptionStrip.attachBelow`); they used to float over its last lines. The page preview is a little smaller. On a phone on its side they sit beside the page (`attachBeside`), which keeps its height. The blur of the page behind the buttons went with it. Markup already left room for them and is unchanged.
- No testing option: layout only. JVM test: `PageOptionRoomTest`. Not run on a phone.

## Colors called by name (#1376, 2026-12-31)

- TalkBack, tooltips and the eraser's settings line say a color's name rather than its code: its swatch's name, or "Gray 14%" by how dark it is (`MarkupColours.nameOf`). A picked color that is neither keeps its code.
- No testing option: wording only. JVM test: `MarkupColoursTest`. Not run on a phone.

## Marks on flattened pages, and a photo under review (#1368, #1369, 2026-12-31)

- **Marks stay on their print** when Flatten is switched on or off for one page or for all, in Enhance, Crop or Markup, and when a flattened page is cropped again (#1368). Each mark keeps the page it was put on (`placed` in the saved marks: `photo`, or `flat|` and the crop; written only where it changes from the mark before). It is moved through the two pages' curves when the page is drawn or Markup opens (`MarkPlace.settle`); the saved numbers change only at Markup's Done. Undo needs nothing of its own. Log: `markup_moved`.
- Marks from before this take the page as it is when it is next opened in the editor, or when a look is given to all pages (`MarkPlace.tagged`). Marks that had already shifted stay where they are.
- Working out where marks go may need the page's curve again: once per page in each run of the app, only for pages with marks from the other state. The grid's quick first picture skips it, so marks can sit slightly off there until the made page replaces it.
- **A photo under review comes back** (#1369). In the camera's crop and book review the photo and its crop are saved with the screen and named in the batch's record (`ReviewedShot`), so the review opens again, or the photo is offered back with the batch. Corners being dragged when the app was closed start again from the crop found. Log: `camera_review_restored`.

No testing option: these are repairs. JVM tests: `MarkPlaceTest` (made-up curves), `ReviewedShotTest`. The camera screen itself can't run in the host tests, so its part is only compiled. Not run on a phone.

## Editor, camera and markup repairs (#1331, #1332, #1333, 2026-12-30)

From a code review of the existing scanner; nothing here was reported from a phone.

**Editor and Batch Edit (#1331)**
- Signing, turning or cropping one page no longer gives its look to every page or clears their recognized text. The look goes to all only when the look changed, or Apply to All was ticked on that visit (`EditorSurface.storeVisit`). Batch Edit is as before.
- What Enhance changed is stored before Crop, opened from it, closes.
- After Batch Edit's tick the page opens afresh, so the next look can't reach pages that were not selected.
- Batch Edit's Cancel leaves a page alone if Retake gave it another photo (`BatchEditSession.restore`); it used to put the old crop and marks on the new one.
- Undo of changed marks clears the recognized text read with them (`PageHistory.move`).
- A long receipt lying at a slant keeps its top edge in Pro Scan (`ProScanPageCache.trimOrder`). Cache key: `|top-v1`, so these pages are made again once.
- Long marks and text are kept in a file instead of the saved screen state, which Android limits to about 1 MB for the whole app (`StateTexts`). Log: `editing_state_in_file`.
- Retake and Split turn the new pages correctly; Split asks first when the page has marks. Swiping between pages in Batch Edit's Crop follows the text direction.

**Camera (#1332)**
- In a batch, Auto takes each page once: it waits until the view changes, or the page is gone for 1.5 s (`AutoOnce`). Testing option `cameraAutoOnce` (on). Log: `camera_auto_next`.
- A shot that failed or was turned down can be taken again, by Auto and in Book. Nothing is taken behind a photo under review.
- A camera taken by another app in split screen opens again on a tap or when the app is back in front.
- The preview is not stretched on tablets whose camera is mounted sideways, or after turning straight from one landscape side to the other (`CameraActivity.previewMatrix`). Dark mode or resizing the window no longer restarts the camera screen.
- A failure while looking for edges keeps the photo whole, marked for a check.

**Markup (#1333)**
- Words, stamps and shapes turn with the page. New marks store the page's turn (`quarter`); older ones are drawn as before.
- Cropping again keeps the size of marks on the print (`PageInk.resized`), so what an eraser covered stays covered.
- A signature is placed when the finger lifts, so a pinch doesn't drop it, and moves whole inside the page near an edge. A dragged mark stays under the finger where it was taken.
- Done with nothing changed keeps the recognized text. Editing words keeps their size unless another is picked.
- Switching Flatten in Markup draws the page again, so marks are placed on the page as it will be.

**Looked at, nothing changed:** PDF, long image, gallery and PDF import code. The filters, edge finders, trim and JPEG writer were run on 16 picture sizes from 1 × 1 to 413 × 311 (white, noise and lines) on a host, without the trained models: no crash and no wrong output size.

The two limits first noted here are gone: see #1368 and #1369 above.

JVM tests: `EditorVisitTest`, `StateTextsTest`, `AutoOnceTest`, `MarkupTurnCropTest`. Not run on a phone or emulator.

## More pages across on wide screens (#1335, 2026-12-30)

- The page grid and the import screen had two columns on every screen. On a 1280 dp tablet one page was about 830 dp tall, so less than one row fitted. Now there is a column for every 200 dp, from two to six (`DocumentSurface.columnsFor`); a phone held upright keeps two, with the same tile size and the same kept tiles. Tiles are made at the size they are shown.
- No testing option: a layout repair, nothing changes in a page. JVM test: `GridColumnsTest`. Not run on a phone or tablet.

## Messages in the app's language (#1334, 2026-12-30)

- **Error boxes** (`ScanActivity.error`) showed the internal English reason, or a Java class name, in every language. A message written for the person is now a `ScanNotice` and is shown as it is. Anything else starts with a sentence in the app's language and keeps the reason after it; a full phone is said to be full (`ScanNotice.wordsOf`). **New failures a person can do something about should be thrown as `ScanNotice` with a string resource.**
- **Adding a language file**, and the Markup eraser's color and size line with its color names for TalkBack, are translated.
- No testing option: wording only. JVM test: `ScanNoticeTest`. Not run on a phone.

## Less lost work, fewer freezes, bounded cache (#1260, #1261, #1262, 2026-12-25)

From a code review of the existing scanner; nothing here was reported from a phone.

**Work that was lost**
- A photo already written is kept when the camera closes under it (phone locked or app left right after the shutter). Only a closed camera screen drops it (`LiveCapture.keepShot`). Log: `camera_late_shot`.
- In an import of several picked files, a file that can't be read is left out and the person is told how many. A single file still says why, Cancel still stops, and a camera photo is never dropped (`ScanKeep.leaveOut`). Log: `import_files_left_out`.
- An error or low memory while looking for edges keeps the page as the whole photo, marked for a check, as the grid-first path did. Log: `import_edges_failed`.
- `Store` reads marks and recognized text longer than 150,000 characters in parts (`Store.longText`). Android's cursor holds at most 2 MB a row, so a page past that made its scan impossible to open.
- Rotate, Markup and reading text from the Word tab wait for a page's edges, as Open and Batch Edit already did.
- Markup's unsaved marks come back when Android makes the screen again (`PageInk.keepOpen`, `reopen`); they are kept in memory only, not through the app being killed. Back with changed marks asks before discarding them. Log: `markup_kept`.

**Freezes and memory**
- Markup's page is made on the worker under the usual progress box. Crop reads on its own thread, with a spinner, only when a large photo's working copy has to be made again; otherwise it opens as before.
- Finding edges after an import reads one page from the database, not the whole scan twice per page.
- Low memory in the editor's preview, compare and filter thumbnails shows an error instead of closing the app.
- A page without a crop is made smaller straight from the photo, without a second full-size copy.

**Space**: the working copies in `cache/gallery-jpeg-v3` are held to 500 MB, the longest unused going first, and go with their page or scan.

No testing option: these are repairs of failures, with no other look or behaviour to compare. JVM tests: `ScanKeepTest`. Not run on a phone or emulator, and no time or memory was measured.

## Cards: every digit of a wide-spaced number (#1381, 2026-12-31)

- **Digits are counted.** The recognizer drops or repeats a digit when they stand far apart. `TextInk.figures` counts the marks of such a number on the page. When the text has more or fewer signs, `OcrLines.checkNumbers` has the marks alone, brought closer, read again as one line, whole or in halves, and takes a reading only when its count is right. A point or comma that stands above the foot of the line is an Arabic zero. A speck close beside a digit is not counted.
- **Left as it was** when no reading has the right count or it is unsure of it, when digits touch or stand close, or when the new reading would lose a slash or a comma. At most 60 short readings a page.
- **Measured** on a host with Tesseract 5.3.4, Arabic and English together, before against after. 120 made-up cards in ten fonts, 480 wide numbers and dates: right 358 against 405 (75 % against 84 %), other words the same, wrong or invented words 444 against 397. 55 ordinary drawn pages: Arabic numbers right 691 of 780 against 694, numbers written 0-9 and words the same.
- **More training was tried and not used.** 45 more minutes on 1,299 files, half of them wide numbers, gave 415 of 480 with the same counting, but 11 fewer of the 3,150 other words on the cards and, on other drawn pages, fewer numbers written 0-9 right (88 % against 91 %). The model in the app is unchanged.
- **Known limits.** About one wide number in six still has a wrong digit, mostly one digit taken for another, which counting can't find. `ScanTextLayer.ARABIC_MODEL` is 4, so scans not corrected by hand are read again by themselves; documents need **Read again**.
- No testing option: a repair. JVM tests: `TextInkTest`, `OcrLinesTest`. Not run on a phone, and the added reading time was not measured there.

## Cards: missing lines and scrambled copies (#1316, 2026-12-30)

- **Read twice when something is in the way.** `TextInk` finds photos, emblems, signatures, barcodes and ruled lines by the shape of their ink. When there are any, the page is read again without them and the two readings are put together (`OcrLines.combine`): the second finds the lines around them, the first keeps words on a picture it was sure of (a white title on a dark band). If the result says clearly less than the first reading, the first is kept. Frames and tables are not touched. Only the picture given to the recognizer changes. A page with such things takes about twice as long to read.
- **Numbers printed wide apart** come back in one piece and in order (`OcrLines.joinNumbers`).
- **Lines and words don't overlap** any more (`OcrLines.separate`), so two lines are not selected and copied as one. A wide gap inside a line is written as a space (`ScanTextLayer.runs`), so a label and its value are copied together.
- **The Arabic model** is trained further on numbers and dates printed with wide spaces (set 3 in `tools/ocr-arabic`).
- **Measured** on a host with Tesseract 5.3.4, Arabic and English together, before against after. 16 drawn cards with a photo, an emblem, a barcode and wide numbers: whole numbers and dates right 6 of 64 against 51 of 64; words right 362 of 486 against 413; wrong or invented words 101 against 42. Ordinary drawn pages: Arabic numbers in fonts never trained on 92 % against 93 %, in lines mixing two languages 89 % against 94 %, words 98 % both; numbers written 0-9 in Arabic text 93 % against 91 %. Of 103 drawn pages, only the 4 with a picture on them were read twice.
- **Known limits.** One wide number in five still has a wrong digit (better since #1381). Outlined or shadowed titles are still misread, and so is text that touches an emblem. Pages read before need **Read again**; scans not corrected by hand are read again by themselves (`ScanTextLayer.ARABIC_MODEL` was raised to 3).
- No testing option: these are repairs. JVM tests: `TextInkTest`, `OcrLinesTest`, `ScanTextLayerTest`. Not run on a phone, and the longer reading time was not measured there.

## Arabic digits (#1312, 2026-12-29)

- **Cause.** The published Arabic model's alphabet has only ٠ and ١ of the ten Arabic digits, so ٢ to ٩ came out as other signs. The other published models that know them (Persian, Urdu, the Arabic script model) got at most 36 % of the numbers right.
- **Our own model.** `assets/ara.traineddata` is now trained further from the published one, on made-up lines in open fonts (`tools/ocr-arabic`). It is as small (1.4 MB).
- **Measured** on a host with Tesseract 5.3.4, Arabic and English together, on 36 to 55 drawn pages, old model against new: whole Arabic numbers right 0.5 % against 87 % (in fonts never trained on, 1 % against 90 %); words on those pages 90 % against 96 %; lines mixing Arabic, English and Arabic numbers 69 % against 85 % of words in order; numbers written 0-9 in Arabic text 98 % against 97 %; wrong characters in plain Arabic paragraphs, 110 to 300 dpi, 2.5 % against 2.3 %.
- **After an update** the app copies its bundled models out again (`OfflineOcr.prepareModels`); it kept the first ones for good before. Added language files stay. A page read with the older Arabic model, and not corrected by hand, is read again (`ScanTextLayer.ARABIC_MODEL`).
- No testing option: the old model can't write these digits at all.

Known limits: about one Arabic number in ten still has a wrong digit, often ٢ for ٣ or a lost ٠ or /. Not run on a phone.

## Text recognition starts with Arabic and English (#1307, 2026-12-29)

- **Starting language.** Until one is chosen in Scan settings it is **Arabic and English** for everyone; before, only when the phone or the app was set to Arabic, so a phone in English read Arabic pages as Latin letters. Host, Tesseract 5.3.4 with the bundled models, drawn pages: the English pages (clean serif and sans, and one blurred and turned 0.8°) had 0 to 0.2 % wrong characters with the pair and 0 % with English alone; the Arabic page had 0 % with the pair, and 86 % with English alone.
- **Another language, read again.** Extract Text, Edit Text and a searchable PDF save read a page again when it was read in another language than the one chosen now (`ScanTextLayer.outdated`). A page with a line corrected by hand, or read before words were kept with the page, keeps its text.
- **Page layout.** The recognizer now looks for columns and blocks first (`PSM_AUTO`); it took the page for one block and read across columns. On a drawn two-column Arabic page the words found in reading order rose from 54 % to 88-100 %. On a drawn card with scattered lines the two were about equal (74-91 % against 78-83 % of words).
- The same recognizer reads open documents (`DocumentText`, called by the engine through `page_reader.rs`), and a language file added in either place is there for both.
- No new testing option: the language is itself a setting, and `textLayer` still turns the PDF text off. Log: `text_layer_read` names the language, as before.

Known limits: the Arabic digits ٢ to ٩ were never read (fixed in #1312), and on one drawn page at 2400 px wide it missed two of six lines that it read at 1800 px. Not run on a phone.

## Arabic text recognition and searchable PDFs (#1220, 2026-12-23)

- **Arabic is bundled.** `assets/ara.traineddata` (tessdata_fast then, our own since #1312; 1.4 MB, Apache-2.0) sits beside the English model, and **Arabic and English** (`ara+eng`) reads both at once. On one drawn page of both languages (host, Tesseract 5.5.4), English alone lost the Arabic, Arabic alone lost the English, and the pair read every word, in 0.28 s against 0.24 s. The pair is the default until a language is chosen in Scan settings (#1307).
- **Searchable PDF** (Scan settings, off): each page not read yet is read while the PDF is made ("Reading text: page 3 of 12"), and its text is kept with the page, so the next save is quick. Pages already read with Extract Text bring their text along even with it off. A page that can't be read is saved without text.
- **The layer** (`ScanTextLayer`): one invisible run (`3 Tr`) per word, stretched to its box; a line corrected by hand, or read before this change, is one run over its line. The font is Tesseract's empty `pdf.ttf` (`assets/ocr-text-layer.ttf`, 572 bytes), whose codes are UTF-16 units. Arabic is written in the order it is seen: of three ways tried, it is the one the app's own search, pdftotext, MuPDF and PDFium all find.
- Testing option `textLayer` (key `text_layer`, on): off hides the setting and writes no text. Log: `text_layer_read` (page, time, language, counts, error) and `text_layer_saved` (pages, with text, read now). The text is made when a PDF is saved, not when a page is captured, so a kept scan's page file has nothing new.

JVM tests: `ScanTextLayerTest`. Not run on a phone: recognition of real Arabic photos, and how long a page takes there, are unchecked.

## Pro Scan pages straightened with bicubic sampling (text sharpness, 2026-12-22)

The owner asked to review the sharpness of text from live capture. The camera's default photo is about 8 MP, so an A4 page is about 2,000 to 2,400 px tall in it, and the Pro Scan trim (`BorderGeometry.trimSize`) magnifies it to 3000 px on its long side. `geometry::file_trim` sampled that bilinearly, which softens a stroke's edge by the magnification; the finish (#1041, #1052) then draws the soft edge as grey fringe. The engine already had a better sampler for the same job, `warp.rs` (Catmull-Rom where magnified, a grid of samples where shrunk), used by `rectify`. `geometry::file_trim_sharp` straightens the trim with it (`warp::rectify_corners`, same page boundary; output pixels sampled at their centres), on up to four threads.

Measured on the host on a drawn A4 page of 8 to 12 pt text (Liberation Sans and DejaVu Serif, drawn at 3x and averaged down), photographed at 2000, 2300 and 2600 px tall (area average, Gaussian blur 0.7 px, noise 2.5, JPEG 95), magnified to 3000 px, then the finish curve with its sharpening: grey fringe pixels (lightness 41 to 214) per ink pixel 0.429 / 0.375 / 0.329 bilinear against 0.378 / 0.335 / 0.297 bicubic (the drawn page: 0.141); PSNR of the magnified page against the drawn one +0.7 to +0.8 dB. Time for a 2742 × 3000 trim from an 8 MP photo on the host: 164 ms bilinear, 233 ms bicubic (4 threads, with the photo's copy). No file size change.

Testing option `sharpTrim` (key `sharp_trim`, on; Scanner testing › "Pro Scan: straighten the page with sharper sampling (bicubic)"); off is `file_trim` as before. Render recipe adds `|trim-sharp-v1`, so cached masters are made again. Log: `pro_master_stages` gains `sharp_trim`. Rust tests `the_sharp_trim_copies_a_frontal_page_and_refuses_what_file_trim_refuses`, `the_sharp_trim_keeps_magnified_strokes_steeper` (squared error and grey pixels below bilinear's); JVM test `ScanLabTest.theProScanTrimIsStraightenedSharpUnlessSwitchedOff`. Not yet seen on a phone.

**The Pro Scan master is saved at quality 75.** The master is also the PDF's page image (`PdfScanDocument.Raster.master` takes it unchanged), and it was saved by `jpeg::encode_saved_page` at quality 60 over 2 MP (70 at or under). On the finished drawn page: quality 60 560 KB, mean error on ink and edges 21.9 levels; 70 653 KB, 17.6; 75 712 KB, 15.6; 80 798 KB, 13.3; 85 903 KB, 11.0. It is now 75 at any size (+27 % bytes on that page, edge error −29 %), the quality the other looks' PDF pages already use. Testing option `masterQuality75` (key `master_q75`, on; "Pro Scan: save pages at JPEG quality 75 instead of 60"); off is 60/70 as before. Render recipe adds `|master-q75`. Log: `pro_master_stages` gains `jpeg_quality`. Chosen 2026-12-22 as easy to change later; the owner can still pick another quality.

## Saved scans in Search (#1230, 2026-12-23)

The Search tab finds saved scans by title and by the text recognized in their pages (`ScanArchive.texts`, read from the database on each search, no index), and opens the editor at the page found (`ACTION_EDIT_DRAFT` with `EXTRA_PAGE_INDEX`; Back goes to the scan's pages). Only text already kept with a page is found: Extract Text or a searchable PDF save puts it there. How a scan is made does not change, so there is no testing option.

## Camera pages survive a crash or a swiped-away app (#1221, 2026-12-23)

Pages taken in a camera batch lived in `cache/capture` and the activity's saved state until Done. A crash left them unreachable, swiping the app away deleted them, and nothing removed orphans.

- `CameraBatch` keeps a record beside the photos (`batch-<id>.json`: scene, card layout, and each page's photo, trim and book shape together), written after every page. It goes when the pages are committed to a scan or discarded in the camera. A failed import now keeps the photos too.
- The next time **Scan** opens the camera, an unfinished batch is offered: **Recover** (the same import as Done, into a new scan), **Delete** or **Later**. Not offered when scanning into an open PDF.
- Photos no record names are removed once they are a day old.
- After the activity is restored, a missing photo takes its own trim and book shape with it; before, the next pages got the wrong ones.

Testing option `batchRecovery` (key `batch_recovery`, on; Scanner testing › Camera). Log: `camera_batch_found`, `camera_batch_answer`, `camera_batch_discarded`, `camera_batch_orphans`, `camera_batch_unwritten`. A kept scan's page file has nothing new: the pages come in through the ordinary import.

JVM tests: `CameraBatchTest`. The crash, the swipe and the offer itself were not run on a phone.

## Camera live capture: focus before the shot, outline on the page (#1212, 2026-12-22)

The owner asked to improve the camera's live capture. A code reading of `CameraActivity` found six gaps; each fix has its own switch under Scanner testing › Camera, all on.

- **The shot waits for focus** (`camera_steady_shot`). `capture()` sent the still at once, so a page shot while continuous autofocus was still searching (just moved, or fired by Auto) could come out soft, and Flash Auto ran no AE precapture. Now the preview's results (`CONTROL_AF_STATE`, `CONTROL_AE_STATE`, read on `io`) go through `ShotReadiness` (`LiveCapture.kt`): a passive-focused or locked focus is taken as it is; otherwise the lens is asked to lock once (`AF_TRIGGER_START`) and waited for up to 900 ms. With Flash Auto the precapture metering runs once and is waited for; without it a still-searching exposure is waited for up to 500 ms. The shot always goes at 1.2 s. Results made before a trigger's own frame are ignored. After the shot the lock is cancelled so continuous focus resumes. The still keeps the preview's focus mode (a tapped focus is no longer searched again by `CONTINUOUS_PICTURE`), and optical stabilisation is asked for where the camera lists it. Off: the shot at once, as before. Log: `camera_shot_ready` (waited_ms, af_first, ae_first, focus_asked, exposure_asked, timed_out, ois) each shot.
- **A tapped focus lets go** (`camera_focus_release`). A tap set `AF_MODE_AUTO` and its metering spot until the camera reopened, so the next page at another distance stayed out of focus. Now after 5 s (`LiveCapture.FOCUS_HOLD_MS`; later if a shot is being taken) the spot is cleared and continuous focus resumes. Log: `camera_focus_released`.
- **The outline sits on the page** (`camera_outline_on_view`). The frame copy (`TextureView.getBitmap` or `PixelCopy`) is the whole camera picture stretched over the view, without the view's matrix (HWUI `Readback::copyLayerInto` draws the layer with `useLayerTransform` false). The preview itself is shown through `transform()`'s crop, about 1.23 times wider than the view on a 20:9 phone with a 4:3 picture. The outline was drawn in frame shares straight on the view, so its sides sat up to about 9 % of the width inside the page's real edges. `Guides` now keeps the frame-share outline (`quad`, for the shutter and the live filter) and draws `shown`, mapped through the preview's matrix (`LiveCapture.onView`); the capture card starts from `shown`. Log: `camera_preview` (width, height, sharp, view_crop_x, view_crop_y, outline_on_view) once a session; `view_crop_x` above 1 is how much the old outline was off.
- **A sharper viewfinder** (`camera_sharp_preview`). The preview buffer aimed at about 1.2 MP (1280 × 960). It now aims at the 1080p area (`LiveCapture.choosePreview`, sizes over 1920 × 1080 left out while one fits, the size every camera must stream beside a full-size JPEG), e.g. 1600 × 1200 for a 4:3 picture.
- **Book mode and the live filter off the screen thread** (under `camera_frames_off_ui`). Book's 224 px frame every 100 ms (corners every 550 ms, the 16 × 16 sample for the page-turn networks) and the live filter's 360 px frame are now copied on `io` like the outline's; the live filter still renders on its own thread.

JVM tests: `LiveCaptureTest` (readiness rules, the outline mapping and its inverse, the preview choice), `ScanLabTest.theCamerasLiveCaptureFixesAreOnUnlessSwitchedOff`. Not run on a phone or an emulator (owner rule 2026-12-15): the wait's real length, whether the outline now lies on the page edges, and the viewfinder's look are unchecked; the logs above say what happened on a phone.

## Imported PDF pages come in as they are (2026-12-22)

Issue #1206, from a code review. **Import files**, **Add > Import images or PDF**
and a PDF inside a photo share rendered each PDF page (`PdfImport`) and then sent
it down the photo path: the edge finder with the learned model, the upright check
and the default look (Magic Pro). On a digital page the finder could take a table
border, a framed box or a coloured header for the sheet and cut the page down to
it; a page of landscape tables could be turned; clean print was re-drawn through
shadow removal.

- PDF pages now start kept whole (`CaptureScenes.PRESERVE_SOURCE`), not turned,
  in the **Original** look (`PdfImportFacts.startCrop` / `startLook`). Crop, turn
  and every look stay available by hand. Camera scenes and photos are unchanged.
- A PDF is known by its type, or by `%PDF-` in its first 1024 bytes when the
  provider reports no type, a generic one, or anything that isn't a picture
  (`PdfImportFacts.isPdf`). Before, such a PDF reached the image decoder and the
  person saw its raw error.
- A PDF locked with a password says so (`scan_pdf_locked`) instead of showing the
  renderer's `SecurityException` text.
- The live import screen counts PDF pages ("Reading PDF page · 3/120") and Cancel
  is checked before every page, not only between files (`PdfImport.Pages`).
  Imports that still use the modal "Adding pages" box are #1207.

Testing option: Scanner testing, "Imported PDFs: keep each page as it is"
(`pdf_pages_as_is`, on; off sends PDF pages through the photo path as before).
Log: `[scan] pdf_import pages files as_is ms` once per import that held a PDF; the
option is in the scanner options line and kept scans. JVM test
`PdfImportFactsTest` (header search, which types are sniffed, a typeless PDF known
by its bytes, the start crop and look, the option). Read from the code and tested
on the host only: not run on a phone or emulator, and the edge finder's cuts on
digital pages were not measured.

## The camera's outline frames are read off the screen thread (#1207, part 4)

The live outline copied the camera preview (`TextureView.getBitmap`, a GPU readback) on the UI thread every 160 ms at up to 960 px (350 px on the portable route), holding up drawing while the person aimed. `CameraActivity.onFrame` now asks for the frame on the camera's `io` worker with `PixelCopy` from the camera's preview output surface (`CameraFrames.copy`) and runs the outline there as before; the result reaches the UI as before. The copy is the same picture (the buffer turned upright by its transform and scaled into the same size, without the view's matrix, like `getBitmap`). After three failed copies in a row the camera goes back to the UI-thread copy. Book mode's 224 px frames and the live filter's 360 px frames still used the UI-thread copy (moved off it by #1212).

Testing option: "Camera: read the live outline's frames off the screen thread" (`camera_frames_off_ui`, on; off: as before). Log: `camera_frames` (off_ui, failures, error) once per camera screen and when it falls back. JVM test: `ScanLabTest`. Not run on a phone: whether the copied frame matches the preview on every camera (orientation, crop) is unchecked, and the time saved on the UI thread is not measured.

## Several imported pages open the grid first (#1207, part 3)

An import of several pages kept the person on the import screen until every page's edges and upright turn were found, then opened the grid. Now, from the live import screen, a fresh import of two or more pages (Photos, Share, Import files, Add pages) stores the pages as soon as their files are copied and opens the grid (`GridFirst.applies`, `SceneOutput.defer`). A photo is stored as the whole photo with the mark `,edges_pending` after its corners (`GridFirst.PENDING`): every reader of the corners sees a whole-photo crop, and the mark survives the scanner being closed. `ScanActivity.findPendingEdges` then finds each page's edges and upright turn on `worker`, page 1 first, with one 1120 px read as in part 2, and `Store.foundEdges` writes them only while the page still has the pending corners, so a crop set in between is kept. The tile switches to the cut-out page with its look (`DocumentSurface.pageFound`) and the page is made and counted in "Processing pages n/N"; a pending page gets no master. A page whose edges can't be found is stored as the whole photo flagged for a check, as before.

While a page is pending, opening it, Batch Edit and Rotate left say "Finding this page's edges…" instead (a fraction of a second a page). Save PDF, Share and the other jobs run on the same `worker`, so they start after the pending pages are found. The grid queues pending pages whenever it opens, so pages left pending by a closed scanner are found the next time the scan opens. A PDF page taken as it is (#1206) is stored with its own crop at once. One page still has its edges found first and opens Enhance or Crop.

Testing option: "Several imported pages: open the grid at once and find their edges after" (`import_grid_first`, on; off: the grid opens when every page is found, as before). Log: `import_grid_first` (pages, pending, ms from the import's start to the grid), `page_edges_found` (page, pages, ms, turned, failed) and `edges_all_found` (pages, ms). JVM test: `GridFirstTest`. Not run on a phone or emulator. Not handled: the page editor's swipe to a neighbouring page can show a page still pending as the whole photo; scan sync (#1069) running in the seconds before the edges are found would copy whole photos, and copies the scan again once it changes.

## Every import shows its pages, and a photo is read once (#1207, part 2)

Only Photos and Share had the live import screen (`PhotoImport`: each picture as it is read, a count, Cancel). Import files from Home, the camera's Import, and Add pages or Insert page in a document still showed the modal "Adding pages" dialog with nothing to watch and no way out. They now use the same screen (`ScanFlowFacts.quickImport`); pages going into a document show "Adding pages" as its title, and Cancel there goes back to that document instead of closing the scanner. Camera scenes, retakes and inserting into a PDF from the viewer keep their flow. After the screen, several pages open the grid and one sure page opens Enhance, as for Photos.

Each imported photo was decoded twice: at 350 px for the edge finder and again at 1120 px for the upright check, after all pages' edges. `SceneOutput.prepare` now reads the 1120 px copy once, makes the edge finder's 350 px copy from it by halving steps (`ImportReads.shrink`, a 2 x 2 average each step, as a decoder's scaling does) and runs the upright check on the same copy right after that page's edges (`SceneOutput.turns`). The edge finder's input is therefore a little different from before (resampled instead of decoded at 350 px); its outlines were not compared on photos.

Testing options: "Every import shows its pages as they are read, with Cancel" (`import_screen_all`, on; off: Photos and Share only, as before) and "Imported photos: read each photo once for its edges and upright check" (`import_read_once`, on; off: two reads, as before). Log: `import_screen` (route, files) and `import_reads` (pages, read_once, ms). JVM tests: `ScanFlowFactsTest`, `ImportReadsTest`, `ScanLabTest`. Not run on a phone or emulator.

## Grid tiles show their look at once (#1207, part 1)

A code review (2026-12-22) found the grid's Magic Pro tiles waiting for the full-size master, 2 to 3 s a page one after another, so a 20-page import showed the plain straightened photo on most tiles for half a minute. The tile's quick picture now has the page's look: `Images.lookDraft` decodes the photo only as large as the cut-out page needs (`draftDecodeLimit`: about 512 px of page, at most four times that, never the whole photo), straightens it, gives it its look through the camera card's quick route (`ScanFilters.captureCard`, Pro Scan's network on the small copy), then its turn and markup. The made page still replaces it when ready, and the spinner and "Processing pages n/N" still count made pages only. Quick pictures stay in a small memory cache (`ScanActivity.draftTiles`), so scrolling back shows them at once.

Scrolling no longer repeats work: a tile bound again keeps its picture view instead of a new blank one, a token's quick picture is queued once (`draftsQueued`), and a queued quick picture whose tile has scrolled away (`visibleTiles`, kept by the grid's recycler listener) is skipped and queued again only when the tile is drawn again.

Testing option: Scanner testing, "Document grid: show each page with its look at once, from a small copy" (`grid_look_draft`, on; off shows the straightened photo, as before). Log: `tile_draft` gains `look` (true when the quick picture had the look). JVM tests: `ScanTileTest` (`draftDecodeLimit`, a missing photo), `ScanLabTest`. Not measured on a phone; the small Pro Scan copy's time is not yet in a log beyond `tile_draft ms`.

## Scan links, the sync folder and Undo after a delete (2026-12-17)

Three fixes from a code review. None changes how a page looks.

- **A PDF from another install no longer opens a draft here.** Draft ids start
  again at 1 after the app's data is cleared, and every phone or tablet counts its
  own, so a PDF carrying only `draft-5` could open an unrelated scan with Edit, and
  Done could write its pages over the PDF. Save PDF now writes `draft-<id>-<tag>`,
  where the tag is 16 random hex digits made once per install
  (`StoredNames.installTag`, kept in `scan_store_ids`). Edit follows a link only
  when its tag is this install's (`ScanArchive.ownDraft`); otherwise it edits the
  page's picture and logs `viewer_edit_draft_skipped why=other_install`. Links
  with no tag (PDFs saved before this change) are still followed on an install that
  already had drafts when the tag was made, and never on a new or cleared one.
  Limit: on such an older install, an untagged PDF from another phone is still
  taken for one of its own drafts, as before.
- **The sync folder keeps knowing which files are its copies.** The shelf now
  stores the folder its copies were written to (`syncRoot`). Picking the same
  folder again (sync off and on) keeps the copies' file names, so they are
  overwritten in place rather than written again as `Name (1).pdf`; another folder
  starts with none. A sync still writing into the old folder after a new one was
  picked no longer marks its copies as being in the new one
  (`ScanShelfData.recorded`). On storage that ignores case, a scan renamed only in
  case finds its existing file and renames it instead of making a second one
  (`BackupFolder.named`). Log `scan_sync_on` `same_folder`. Limit: a shelf saved
  before this change has no `syncRoot`, so the first re-pick after updating, with
  sync off in between, still writes the copies once more.
- **Undo can't bring back a deleted scan's page.** SQLite gives a deleted page's
  id to the next new page, and the Undo steps (`PageHistory`, kept in memory) were
  keyed by id only. Deleting a scan now forgets its pages' steps, and Undo skips
  and forgets steps kept for another photo file under the same id.

No testing option was added: each fix keeps the user's files or edits from being
replaced, and turning it off would only bring the fault back. Measured: the JVM
tests in `StoredNamesTest`, `ViewerScanEditTest`, `ScanShelfTest` and
`PageHistoryTest` (run by CI). Not checked: anything on a phone; a cloud app's
folder provider; storage that keeps case apart.

## Preserve red lettering and graphics at photo edges (2026-12-13)

Finger removal can mistake red lettering at a photo edge for a thumb.
The photo guard now checks the original colours for separated strokes
and solid crimson graphics before filling an area. It can still remove
a separate finger. A finger touching print may remain visible. If a
finger obscures the page, retake the photo. The [detection rules](ANDROID_SCAN_DEFECTS.md)
describe the thresholds. The Book filter keeps its existing behaviour.

Under **Scanner testing → Looks**, turn off **Protect printed graphics
when removing fingers** to compare the unguarded fill. With protection
on, the photo render key uses `finger-print-guard-v3`. The
`finger_removal` diagnostics and a kept `page-01.json` record
`finger_print_guard`, `finger_print_guard_version` (3 enabled, 0 disabled),
`found`, `filled` and `protected_regions`. An area skipped by more than
one rule counts once. To keep a record, enable kept scans and run a
full render with both dimensions at least 600 pixels. The record stores
the decision without copying the photo.

A rule based only on crimson area stopped removing fingers in 96 of
108 generated cases with painted nails. We discarded that rule. With
the surrounding colour check, all 108 fills matched the previous photo
filter. Another 240 generated cases gave the same output as before,
including nine where the filter had left the finger in place.

We compared the photo filter directly on a Mac against `4edb0ed9`.
Two of 69 development crops from 23 receipts changed. Both showed
the same receipt. In a separate set of 1,315 camera photos, no full
image changed. We cropped 879 of these photos to place red content
near a border. Two crops from different sources changed. Across the
four crops, visual review found that the filter kept the lettering
and graphics that it had previously filled. We used these cases to
refine the rules. These examples cannot establish overall accuracy.

The outputs also matched the earlier filter on 196 other receipt
images and 87 photos with shadows. Of 4,916 rendered pages screened
for red content, 864 qualified for comparison. Those pages and 762
edge crops from them were unchanged. Images longer than 2,450 pixels
on one side were scaled down for the photo comparison.

All 9,881 sampled page-turn frames from 37 videos matched the previous
photo filter. Frames from a video and crops of a page are correlated.
Matching the previous output does not establish that every finger was
removed or every original mark was kept.

For 120 inputs with protection on and off, output hashes and decision
counts matched between the Mac and an Android 15 ARM64 emulator in
all 240 comparisons. This tested the filter directly. We have no
physical phone test, camera measurements or real painted nail study.

## Keep the photo import visible across configuration changes (2026-12-13)

In Scanner testing, leave the option for progress on shared and picked
photos enabled. Share eight photos and change the Android font size
while **Finding edges** is visible. Previously the replacement screen
could stay blank. It now reconnects to the same job, redraws the small
previews and restores the current progress. Only the attached screen
receives the outcome. Back can cancel until the save transaction starts.

Android can recreate the main screen while returning from the scanner.
The main screen saves a digest of the launch it handled, including
the ordered image URIs from streams and clip data. During restoration
it skips only a matching request. A different batch with the same
image type can still launch. A new intent delivered to the running
activity always starts a fresh request, including the same pictures.
PDF opens keep their recovery checks. If the process dies during import, the
worker is lost and the scanner closes the interrupted import. Check
the draft list before trying again.

This repairs the existing quick photo flow for a fresh share or gallery
selection. It keeps the existing crop review rules, photo diagnostics
and saved page format. Camera results and retakes keep their own flow.

On an Android 15 ARM64 emulator, eight numbered pages stayed in order
after two font size changes during one import. All eight previews from
a separate import of real photos matched their respective originals
after one change. Some visible cells were missing from the Android UI
dump, so verification included both scroll positions and a comparison
of preview pixels. Cancelling a 16-photo import returned to Home once.
A fresh single share opened Enhance. Three photos opened the grid.

In another run, Batch Edit advanced from the first to the second page.
After returning to the grid, Save PDF wrote all eight pages in order.
The viewer opened the saved file and could open it again after a cold
start. These checks cover delivery and order. Physical phone behavior,
camera capture and process death during import remain unverified.

## Keeping the Book divider off printed text (2026-12-13)

In **Scanner testing**, enable **Try to keep the book divider between
printed pages (experimental)**. The switch defaults to off. In Book
review, check the line before accepting the pages. You can still drag
either end. A decorative border, a photograph, a narrow heading or a
wide gap between columns can mislead the detector.

The extra check uses the existing spread and binding estimate. It looks
for repeated strokes along the proposed cut and a clearer strip near the
middle with print on both sides. It rejects a move of 20% or more of
the rectified width at either end. It keeps all four outer corners and
requires an existing pair of pages. It only runs for the review guides.
The camera trigger and the automatic cut without review keep their
existing logic.

- The setting is `book_avoid_print`. The `book_leaf` diagnostic and
  kept page file include that setting and `moved_from_print`.
- Accepting the correction without dragging a handle appends a flag to
  the 23-field record. Manual edits and unchanged suggestions keep
  their existing formats. The reader also accepts earlier records.
- If the reviewed crop fails, the fallback clears any partial decisions.
  Both page records report `halves` and clear `moved_from_print`.

On the Mac, an earlier experiment made 93 adjustments in 6,131
inputs. The tighter limit left 77. The wider limit had placed the
divider close to a heading. These inputs include related frames.
The counts measure how often a suggestion changed.

On an Android 15 ARM64 emulator, the review controls were tested with
the option off and on. For 185 manually marked photos, a close match
required the displayed line to lie within 3% of the photo width at both
marked endpoints and cover at least 80% of the marked height. A large
error meant over 10% horizontal error or less than half the height.

| Photos | Count | Close, off | Close, on | Large error, off | Large error, on |
| --- | ---: | ---: | ---: | ---: | ---: |
| Development | 52 | 29 | 35 | 12 | 7 |
| Earlier check | 65 | 29 | 34 | 12 | 11 |
| Additional check | 68 | 35 | 38 | 18 | 17 |
| All labelled photos | 185 | 93 | 107 | 42 | 35 |

The two settings gave different suggestions on 16 of the marked
photos. None had a larger endpoint error with the option on. The
remaining 392 photos had no reference line. The suggestions matched
with the option off and on for all 392, including the tight heading.
The last check reused the same photos after tightening the movement
limit. Several photos can show the same book. These checks cover
review geometry on this sample. They do not establish general
accuracy, physical phone speed or live camera performance.

## Preserving red marks at Book page edges (2026-12-13)

When Book mode removes a finger from a straightened page, a cluster of
red strokes at the edge can resemble a fingertip. A check on the original
colours now looks for separated warm strokes with lighter paper on both
sides. It leaves that region alone. Other regions on the same page can
still be filled. A finger touching the strokes may remain visible. A
single mark can still be missed. Retake a photo if a finger covers text.

In **Scanner testing → Looks**, turn off **Protect printed graphics when
removing fingers** to restore the previous Book fill. Turning off removal
itself still leaves the page unchanged. The existing protection switch
defaults to on. The Book decision uses the pixels before the page look.
This check started in Book mode. The photo guard now shares the
stroke test as described above. The `book_leaf`
diagnostic and the kept page record include `finger_print_guard`,
`protected_regions` and `fingers_filled`.

Local checks on the Mac reproduced a lost red notebook annotation and
preserved it with protection on. With the rule fixed, the Book step was
also run directly on these inputs.

| Inputs | Tested | Previously filled | Changed |
| --- | ---: | ---: | ---: |
| Additional full document photos | 1,315 | 24 | 1 |
| Edge crops from the same set | 919 | 94 | 26 |
| Sampled original frames from 37 videos | 9,881 | 1,622 | 0 |

The changed full photo retained a heading. Its source also appears among
the 26 changed crops. The crops deliberately placed existing red marks at
the boundary. All 26 retained printed details on inspection. On 24 the
output matched the input exactly. Two still had separate fills. Successive
video frames are related and can show the same page. The identical video
outputs establish stability only on those samples. These counts do not
estimate everyday accuracy or performance on a physical phone.

A local Android 15 ARM64 emulator ran the Book finishing step through
the app on 183 inputs with a previous fill, including all 28 changed
cases above and in development. The sample contains both full photos
and crops. Ten larger album photos were excluded as a group. Each output
matched the reference pixels and counts from the Mac in both modes.
The kept page metadata recorded both decisions for the notebook case
using a placeholder file. The check did not cover live camera capture,
a physical phone or a finger obscuring a signature.

## Adjusting Book guides at the photo edge (2026-12-13)

A guide endpoint can sit at exactly the width or height of a photo.
Dragging along that edge could leave the endpoint stuck. If a finger
went just outside the photo, the old bounds check also discarded the
movement along the edge.

Book review now follows the displacement from the first touch in source
coordinates. Each coordinate stops at its own edge. Returning from
outside the photo retains the original finger offset. When touch targets
overlap, the closest handle within the existing hit boxes wins. **Auto**
still restores the detected guides. Opening a photo without dragging
uses the same detector and recipe as before.

Scanner testing can restore the old drag behaviour. The option
`book_edge_drag` defaults to on and appears in the scan options,
`book_leaf` diagnostics and kept page records. The saved
`reviewed_spread` includes the final shared fold.

Local checks used an Android 15 ARM64 emulator and injected motion
events on the Book review view. The first set had 100 printed spreads
and 79 notebook photos, including repeated views. A separate set had
65 open-book photos. Each input used one of four preview orientations,
cycling through the set. While detection was queued, each gesture started
with the centred guides. A pass required moving the requested point by
7% along the edge and leaving all other points in place (0.05 screen
pixel tolerance). The overshoot check measured only the requested point.

| Gesture | First set before | After | Separate set before | After |
| --- | ---: | ---: | ---: | ---: |
| Upper fold along the top | 172/179 | 179/179 | 51/65 | 65/65 |
| Lower fold along the bottom | 74/179 | 179/179 | 16/65 | 65/65 |
| Top right corner along the side | 8/179 | 179/179 | 3/65 | 65/65 |
| Lower fold with a slight overshoot | 0/179 | 179/179 | 0/65 | 65/65 |

The last manual fold survived completion of the queued request on all
244 inputs. After returning upright, Auto produced identical recipes
before and after on all 244. Disabling the option reproduced the original
results on 12 controls. After detection finished, moving the lower fold
inward and accepting preserved the other coordinates on all 65 inputs
in the separate set (47 detected pairs and 18 centred defaults).

These checks measure guide placement. Automatic fold accuracy, physical
touch on a phone and live capture were outside this test.

## Auto in a rotated Book preview (2026-12-13)

A sideways photograph of an open book can have the fold running across
the image. Turning the preview also turns the three guides. Previously
Auto then restored the original guides, which could split each line of
text between the two output pages.

Turn the book so the pages appear side by side, then press **Auto**.
The preview immediately shows a centred split in that orientation. The
existing detector runs on a rotated thumbnail on the worker. If it finds
a pair, the review maps the points back to the source, retaining the
left and right order seen on screen. Earlier requests cannot replace a
newer selection or a manual drag. Rotation alone keeps the original
behaviour. Opening a photo does not search multiple orientations.

- Scanner testing has a switch for this action, enabled by default.
  Switch off `book_turn_auto` to restore the old reset action.
- The displayed guides and both stored quads remain in source coordinates.
  The new 23-field record appends the Auto orientation in quarter turns.
  It can differ from the final page rotation if the user turns again.
  Earlier recipes are still accepted. If the reviewed crop cannot be
  rendered, the fallback cuts along the selected axis before turning
  the pages. It does not rotate a full-resolution copy of the spread.
- `book_leaf` diagnostics and kept page files include `book_turn_auto`
  and `split_turns`. The new fallback records `halves` as its geometry.

Local Android 15 ARM64 emulator checks used downscaled photos up to
1,200 pixels on the long edge. The test drove the review controls and
inspected both page quads after accepting. The table measures whether
the split runs in the intended direction, independently of its position.

| Input and action | Original | New |
| --- | ---: | ---: |
| 48 sideways notebook photos, turn then Auto | 0/48 | 48/48 |
| 100 Book100 photos turned sideways for testing, turn back then Auto | 0/100 | 100/100 |
| 31 upright controls, Auto without turning | 31/31 | 31/31 |

Seven of the 100 printed spreads used the centred guides. Initial and
rotation-only records were unchanged on all 179 inputs. The accepted coordinates matched the
upright detector on independently rotated pixels to within 0.000001 on
all inputs. Separate checks covered the disabled option, manual drags
during detection, reversed worker completion and clockwise rotation
on ten cases each. Several photos show the same notebook. The tests do not establish accuracy on other
books, live camera performance or physical phone behaviour. On visual
inspection of 20 rendered pages, two printed spreads still had a guide
crossing text or graphics. Review and adjust the guide before accepting.
The underlying binding detector and the camera are unchanged.

## Book review rotation when no spread is found (2026-12-13)

Book review records the binding in source coordinates. Turning the
preview rotates the picture and the split guides together. When detection
returned no pair, the six-field automatic recipe went through the older
pre-split clockwise flag. One turn changed which part of the source
belonged to each page. Two or three turns had no effect.

The automatic fallback now splits the source first and turns each leaf
as in the normal rendering path. The legacy clockwise flag still applies
before splitting. The fallback also releases its pages if a turn fails.
This preserves the existing review controls and page order. Detection,
the binding estimate, ScanLab settings and diagnostic fields are unchanged.

`BookFallbackTest` covers all four orientations and the older flag with a
small generated spread below the detector's minimum dimensions.

A local Android 15 ARM64 emulator test used 100 Book100 photographs
resized to 600 × 450 and a clockwise copy of each. The detector returned
no pair in 7 original and 94 rotated inputs from 96 source photographs.
For each of these cases the test generated four recipes with BookReview,
rendered both pages through the app and compared all pixels against the
source split with the specified turn applied to each output.

| Comparison | Before | After |
| --- | ---: | ---: |
| No turn | 101/101 | 101/101 |
| One, two or three quarter turns | 0/303 | 303/303 |

Both settings of the legacy flag retained the same page hashes in 202
comparisons. With a detected spread, the output sizes and SHA-256 hashes
of 64 rendered pages also matched across four photographs, four rotations
and two automatic recipe formats. These are correlated replay cases.
The checks cover page orientation and compatibility. They do not measure
binding accuracy or exercise a physical phone or live camera.

## Preserving untouched crop corners (2026-12-13)

In Batch Edit, pressing Next on Crop could move a saved corner by one
source pixel. The preview transform and integer conversion in
`CropView.reviewedCorners` ran even when the user left the handles alone.

`EditorSurface.confirmedCorners` now returns the original coordinates when
the rotation and all displayed corners still match the saved selection.
It compares in display orientation to avoid a lossy inverse rotation.
Actual edits and rotations retain the existing conversion rules.
`CaptureScenes.editedCrop` still handles review and certificate markers.
This fixes confirmation of an existing crop without changing detection,
ScanLab settings or the diagnostic format.

`BatchEditSessionTest` covers confirming and moving a corner at each of
the four orientations. A separate local Android 15 ARM64 emulator run
used the JPEG dimensions and saved import corners of 384 frames from 100
MIDV-2020 videos and 94 stills. It exercised the crop geometry in a
1028 × 1700 view with a placeholder bitmap. Before the fix, 446 of 478
upright selections and 1,775 of 1,912 selections across four orientations
shifted by about one pixel. After the fix all coordinates matched exactly.
Output hashes matched the previous implementation for 1,912 simulated
inward edits and 1,912 quarter turns.

In a separate Arabic UI run with three generated pages, the saved corners
and processing settings stayed unchanged after Next, page navigation and
returning to the grid. These checks cover confirmation only. Detection
accuracy, fresh HEIF imports and physical phone behavior were not tested.

## Markup colour picker gradients (2026-12-13)

The hue bar and the brightness gradient depend on the size of the control.
The square also depends on the pure hue. The picker now reuses these
gradients until the relevant input changes. Selecting a swatch before
the first layout still sets the initial colour. No scan processing,
diagnostics, saved page settings or colour calculations changed.

The Android 15 ARM64 emulator rendered the same sequence before and after
the change. A local test counted distinct shader objects passed to the
canvas for the square and hue bar. It also hashed the rendered pixels and
accessibility descriptions together for each sequence.

| Sequence | Draws | Before | After |
| --- | ---: | ---: | ---: |
| Swatches, drags, redraws and resizes | 112 | 224 | 56 |
| Eyedropper samples from 32 document photos, two draws per sample | 320 | 640 | 163 |

Both sequences matched their original hashes. The second used five
samples per photo and both layout directions. The counts describe the
shaders submitted for drawing. Frame time, memory use and physical-device
rendering were not measured. The JVM regression checks reuse when only
saturation and brightness change, and refresh on hue or size changes.

## Small cards near the photo boundary (2026-12-13)

A card over a printed page can have a faint edge or too little space for
a full check along one side. The existing three-sided check still accepts
the same candidates. For corners scoring at least 0.90 with skew below
0.15, a second rule allows a weaker perimeter if there is print beyond
**all four sides**. It uses the number of samples inside the photo.
A blank side or too little visible background rules out this alternative.
Both checks share the same corner prediction and the same probes.

This runs under the existing experimental **Look for small colored documents
in imported photos** switch (`small_sheets`, off by default). It requires
both the second finder and edge adjustment. An accepted crop still records
`chosen_view=card` and `inner_sheet=true` in `still_corner_model` and the
kept page. The live camera, saved crops and model weights are unchanged.

### Import check against ecae205

On an Android 15 ARM64 emulator, the test passed original JPEGs through
`Images.readPage` and the import branch of `Images.guessCrop`, with
edge adjustment enabled and fast passes disabled. A hit requires at least
90% intersection over union with the annotated card. Both builds had the
experimental switch enabled for these MIDV-2020 printed mock documents.

| Sample | Earlier crop | Updated crop |
| --- | ---: | ---: |
| 216 frames from 40 clips set aside for this rule | 189 | 198 |
| Clips in that group with a hit on every eligible frame | 25 | 28 |
| 168 frames from 60 development clips | 145 | 156 |
| Development photos with printed backgrounds | 93 of 94 | 94 of 94 |

The 40 clips include 109 frames seen during earlier experiments and 107
later frames from the same clips. The later frames went from 94 to 97 hits.
The nine improvements across the 216 frames came from five clips.
The ten layouts recur across groups. Frames from a clip are correlated.
We excluded 36 frames with corners outside the image before scoring.
All 21 changed outlines were closer to the reference and crossed the hit
threshold. We visually reviewed each change. The eight coordinates stayed
the same on 82 digital page controls, and on all 560 inputs with the
switch off. Unchanged controls can still have incorrect initial crops.

Dense illustrations printed without a gutter can resemble a separate card.
Thirty of 384 frames still missed the threshold. Review the proposed edges.
The test covers crop selection, with no physical phone, live camera, UI
timing or general accuracy claim.

## Protect sparse lettering during finger removal (2026-12-13)

Version 2 added checks for light or dark strokes spread across a
candidate, including prices and labels with too little texture for the old
check. Each stroke needs two similar flanks inside the same region. See
[the detection rules](ANDROID_SCAN_DEFECTS.md) for the thresholds.
Separate fingers can still be removed. If a fingertip and print form one
region the scanner may keep both. It cannot reconstruct covered text.

The existing **Protect printed graphics when removing fingers** option
controls this check with the other print checks. That change used the render
key `finger-print-guard-v2` and recorded `finger_print_guard_version`
as 2 when enabled. See the version 3 entry above for current values. Skipped
regions count toward `protected_regions`. Book leaf processing is unchanged.

On a Mac, we retested ten DocLayNet pages selected because finger removal
at 47f72bf had changed them. The new rule left three of them untouched.
The old and new outputs matched byte for byte on 44 sampled PUCIT
page-turn frames with fills and on 16 receipt crops with fingers. Another 660 rotated or
resized versions of the frames and 525 variants of receipt crops also
matched. These variants reuse the same sources.

In a wider PUCIT check, 9,881 frames had fills. A broader stroke test
identified 425 frames where the stricter rule could change a decision.
Rechecking those frames changed one. The rule retained text and a finger
in the same region. Adjacent frames are correlated. These checks do not
measure overall finger-removal accuracy or performance on physical phones.

A standalone run of the updated Rust filter on an Android 15 ARM64
emulator matched the Mac on 24 inputs with protection on and off. SHA-256
covered the RGB bytes and counts of found, filled, protected and
over-print regions. The check excludes elapsed time and the app UI.

## Reduce time and peak allocations in Remove Shadows (2026-12-12)

The print pass reflects the ends of a row once, accumulates the Gaussian
in tap order across whole rows and reuses the padded row for vertical sums.
The rolling cache still holds only the rows needed for the blur. Each coarse
colour share becomes its gain in place. The three channel light fields and
the lift are released before allocating the full-size output.

This changes how the existing filter is computed. The Scanner testing
settings, saved page metadata, diagnostics and cache keys are unchanged.
A test compares block minima to an independent full-plane Gaussian on
11 shapes including single-pixel edges and incomplete blocks.

On a Mac, paired calls to the old and new Rust filters produced identical
RGB bytes and identical deep-shadow and white-level reports for both
soft-white settings on 416 inputs. A standalone ARM64 comparison on the
Android 15 emulator matched on 12 of those photos and four generated
edge cases in both modes.

For 20 full-resolution photos (9.6–12.8 MP), two additional passes on the
Mac alternated which version ran first across photos. With soft white on,
the median filter time went from 472.5 to 361.0 ms. The median paired time
reduction was 21.5%. The median reduction in peak live bytes requested by
the filter was 4.16 MiB, measured above the preallocated input. Timing
excludes decoding. Smaller photos saw smaller gains. Whole-app memory,
physical phone performance and battery impact remain unmeasured.

## Preserve printed graphics during finger removal (2026-12-12)

A printed panel can look like skin after uneven lighting is corrected. On
cropped photos, check each otherwise fillable region on the original working
RGB copy first. Leave long strips, bands across a margin, nearly rectangular
panels, patches with dense contrast changes and predominantly blue patches
alone. A separate fingertip on the same page can still be filled. The existing
ragged-edge check and restoration of neighboring print still run. This only
narrows where the editor may fill. It cannot recover print under a hand.

In Settings → Diagnostics → Scanner testing, **Protect printed graphics when
removing fingers** (`finger_print_guard`, on by default) controls this check
in Pro Scan and the other photo looks. Turn it off to compare with the previous
rule. The per-look removal choice is independent. Changing the guard changes
the render cache key. The book leaf path is unchanged.

The `finger_removal` event and kept full-render `page-01.json` record
`pro_scan`, `finger_print_guard`, candidates found, regions filled,
`protected_regions`, `over_print`, size and elapsed milliseconds. A protected
candidate counts as found. It does not count as a filled finger or an obscured
line. The decision file is saved without a second image when keeping scans is
on and the shorter side is at least 600 pixels. Preview renders skip saving.

Host comparisons against 6467e0b used identical RGB inputs and measured
whether the finger step changed any pixels. On 2,200 DocLayNet pages without
hands, touched pages fell from 33 to 5. On 1,000 other pages they fell from
10 to 2. On Real5 photos rectified with fixed, previously estimated corners,
the counts went from 34 to 21 of 421 development photos and from 27 to 15 of
415 held-out photos. Some crops include background. These are intervention
counts. They do not measure hand-removal accuracy. All 718 sampled page-turn
frames from 37 PUCIT videos had identical output, including 44 frames with
fills. Frames from the same recording are correlated. A long or rectangular
finger could be skipped. No physical phone measurements or hand masks.

## Small colored documents on printed backgrounds (2026-12-12)

In Settings → Diagnostics → Scanner testing, turn on the second page finder
and still-photo edge adjustment to show **Look for small colored documents
in imported photos (experimental)**. The new `small_sheets` switch defaults
to off. The faster passes option is independent.

A colored card on another sheet can be missed when the print on the lower
sheet makes the whole frame look like one page. After the ordinary adjustment,
one more pass of the existing second finder is allowed on the RGB thumbnail
(350 px maximum side). No extra pass runs when the option is off.

- For an absent or frame-like proposal, check a distant, isolated patch of
  color beside light paper or look for a smaller tilted document. A frame-like
  proposal covers at least 65% of the frame and retains at least six of its
  eight corner coordinates.
- On densely printed backgrounds, the original outline can follow a tilted
  edge of the backing sheet. If it still covers at least 60% of the image and
  at least two corners reach the frame, check for print near the frame before
  running the finder. The new path accepts an aligned or tilted card only
  with strong corner and edge scores and frequent strokes just beyond at
  least three sides. White gutters should protect inset figures and tables.
- Keep the earlier proposal on an uncertain result. The seam selector,
  camera paths, model weights and previously saved pages are unchanged.

Dense patterns can resemble print. Glare, similar paper colors, weak edges
and overlapping white pages remain difficult. Review the crop. The optional
pass costs time on ambiguous photos. See ANDROID_DIAGNOSTICS_LOG.md and
ANDROID_SCAN_TESTING.md.

### Local import checks

Compared the same proposals with the option off, with the previous version
of the option, and with the updated version. On macOS the 350 px replay
covered 315 MIDV-2020 photos, 1,840 MIDV-LAIT frames, 949 SmartDoc frames and
1,067 Dizaj photos. Of 4,171 labeled inputs, the updated option improved 52
over off and 9 over the previous option. No labeled input lost overlap.
Mean intersection over union was 93.82%, 94.65% and 94.81%, respectively.
A missing proposal counts as the full image. Some frames repeat a document
or scene. These are regression checks on known cases.

On 5,260 Real5-OmniDocBench controls (scanning, illumination, warping and
skew) and 400 additional DocLayNet pages, enabling the option changed no
outlines. These controls have no reference corners here. An unchanged crop
does not establish that the original outline was correct.

On an Android 15 ARM64 emulator, imported the same 315 MIDV-2020 originals
through the gallery path with EXIF rotation and trimming. With the option
off, 260 reached 90% overlap. With the previous and updated versions enabled,
290 and 311 did. The 94 photos with text behind the document went from 43
to 72 to 93 at that threshold. Their mean overlap rose from 54.66% to 79.35%
to 96.52%. All 147 Real5 control pages, including seven earlier failures,
retained all eight coordinates. The default path reproduced the earlier
default crops. No physical phone or live camera test.

## Import photos directly into the scanner (2026-12-12)

Use **Scan to PDF** when sharing pictures or **Scan from photos** from the launcher. The new
`quick_photo_scan` option in Scanner testing defaults to on. New scans show the photos as
the edge detector reads them, with the current stage at the bottom. Cancel or Back stops the
import before saving. The worker checks cancellation between files and claims the save before
the transaction. The grid becomes editable only after the transaction succeeds.
Reading counts files. Before detection the grid switches to the expanded page count, including
when a provider reports several PDF pages for one item in a photo share. The diagnostics event
`photo_frame_check` reports the page position and decision. With scan keeping enabled, the same
decision is in `check_frame` alongside the model facts, without making another photo copy.

- One detected page opens Enhance with the saved filter. Crop remains available. An outline
  within 1% of the frame in all eight coordinates starts in Crop for review. The hint uses
  a `,check_frame` suffix. The coordinates stay unchanged, processing still uses the chosen
  filter and accepting the crop clears the hint. A batch shows **Review crop** on those tiles.
- Several photos open the existing grid. It retains small temporary previews until draft or
  finished tiles arrive and shows rendering progress above the bottom tools. The grid restores
  its scroll position after editing. A failed preview keeps its draft and shows a label.
- Camera scenes, page replacement, adding to a document, opening a PDF and the viewer's
  **Edit as scan** entry retain their routes. Neither of the previous experimental image
  processing options is enabled by this change.

The frame check was explored on the two previous Android gallery runs, 235 and 290 photos.
Three outlines in each run matched, all six with polygon IoU below 0.40. This is a review
prompt, not a new detector. A correctly framed photo can also trigger it. No new crop accuracy
or physical device speed measurement. On an Android 15 ARM64 emulator, synthetic page shares
opened Enhance for one photo and the grid for ten. The PDFs opened with one and ten pages,
respectively. Tested Batch Edit, cancellation and returning to the scrolled grid. Test real
gallery providers, low memory and physical devices next.

## Two opt-in checks for still photos and Remove Shadows (2026-12-12)

Both switches in Scanner testing default to off. Existing preferences are valid. Neither option requires a new model, changes the live camera detector or rewrites stored crops.

- `fast_still_edges` skips redundant views and can stop when different views agree on all four corners relative to the sheet size. It needs both still-photo adjustment and the second finder. The measured benefit is fewer calls. Early stopping sometimes misses a better outline. Keep the ordinary search as the default.
- `shadows_speckles` reduces isolated colour in dark input pixels lifted by Remove Shadows. It compares the local 5 by 5 neighbourhood with three pending rows and accepts a change only if both integer luma and rounded grey stay unchanged. The switch changes the cache key. A real colour can still lose saturation. Pro Scan and the existing soft-white control are unchanged.

The third evaluation used the next 300 shuffled pairs in Shima Dizaj, Mendeley Data V3 (https://data.mendeley.com/datasets/x3nm4cxr83/3, CC BY 4.0). Excluded two identical files, seven out-of-bounds labels and one invalid quadrilateral. The detector and option were frozen before scoring. The two orientations below use the same 290 images, with 82 EXIF rotations. Scores are mean polygon IoU clipped to the frame. A missing outline counts as the full frame.

| Host comparison | Default | Fewer passes | Extra views, default | Extra views, option |
|---|---:|---:|---:|---:|
| Stored JPEG orientation | 0.9133 | 0.9147 | 334 | 240 |
| Upright before detection | 0.9151 | 0.9147 | 358 | 259 |
| Stored orientation, 64 files with at least four extra views by default | 0.7925 | 0.7982 | 285 | 194 |

On stored pixels the paired change was +0.13 percentage points with a 95% bootstrap interval from −0.08 to +0.50. On upright input the mean changed by −0.04 points. There is no established accuracy gain. An independent overlapping-sheet experiment helped 15 of 240 drawn cases but picked the wrong sheet in one real image. It was excluded.

The Android 15 ARM64 emulator ran the gallery crop path on each of the 290 files with the previous APK, the new defaults and the optional search. With defaults, 290/290 sets of eight coordinates matched exactly. With fewer passes the mean IoU changed from 0.906025 to 0.906017, with 7 gains and 8 losses above 0.000001 in absolute value. These emulator checks do not measure device latency or live camera behaviour. No physical phone was tested.

The colour check used 40 shadowed, 60 lit and 32 other aligned pages. Eight of 40 benchmark pairs had under 30% usable alignment and were excluded. Mean chroma in reference-neutral regions fell from 3.116 to 3.003 on the 40 shadowed pages and from 1.139 to 1.125 on the 32 benchmark pages. Grayscale pixels matched throughout all 132 comparisons. The mean error in benchmark coloured regions rose slightly from 26.3523 to 26.3525. This is a targeted option for colour noise. Stronger Pro Scan gain reduced haze but lost ink and was discarded. On a generated 680 by 800 shadow gradient in the emulator the old and default pixel hashes matched. The option reduced 3,299 isolated tints with zero changes in either grey conversion. The kept count matched the measured changes.

See ANDROID_SCAN_TESTING.md for the switches and ANDROID_DIAGNOSTICS_LOG.md for the per-page fields.

## Verify ambiguous still-photo outlines (2026-12-12)

In Scanner testing use “Check for smaller sheets and adjust corners in still photos” (`fit_still_edges`, on by default). Turning it off restores the original network proposal. The second finder has its own switch. Turning it off changes the label to “Adjust corners in still photos” and limits the feature to a small correction to four well-supported straight sides. The saved preference stays the same. See ANDROID_SCAN_TESTING.md and ANDROID_DIAGNOSTICS_LOG.md.

- `scan/src/still.rs` checks clipped, very oblique and missing proposals. It scores alternative views from the existing second finder using its weakest corner, contrast relative to texture on all four sides, area and corner geometry. It can stop on a strong proposal. A small central crop can help with a distant card. This adds up to six views on a hard still. Strong interior proposals skip this search. No live preview, manual edit, model weight or filter changes.
- A light page with dense print or a large coloured inset is protected by a thumbnail check. It can still lose an outer page in clutter or retain too much desk. The final straight-edge fit needs support on all four sides, at most four pixels of motion in the thumbnail and an area change of at most 6%. The scanner log and saved test page include option, selected view, extra view count, recovery and fit flags. Source copies in private test storage require the existing explicit keep option.
- Tests cover rotation and crop mapping, repetition at image borders, a missing side, close-up panels, tiny photos and bad buffers, disabling the second finder, retaining the initial proposal, fit bounds, persisted options and saved metadata. The gallery path was exercised through the debug application on an isolated Android 15 ARM64 emulator. No physical phone or camera was tested.

Host benchmark on the raw JPEGs from [Shima Dizaj, V3](https://data.mendeley.com/datasets/x3nm4cxr83/3), CC BY 4.0. Shuffle sorted paired numeric IDs with Python Random(20261212). The first 260 records are now development data, including the 137-image test from round 1. We fixed the next 240 for evaluation, discarding three out-of-frame labels and two exact duplicate images. The mean polygon IoU is clipped to the frame. A missing proposal counts as the whole image. The reference is a prior local import-border component. No training on its outputs.

| Check | Count | Original | First round | Current | Reference |
|---|---:|---:|---:|---:|---:|
| Held out, raw JPEG coordinates | 235 | 0.7931 | 0.8780 | 0.8996 | 0.9126 |
| Same set after EXIF rotation | 235 | 0.8007 | 0.8801 | 0.8966 | 0.9138 |
| Subset covering less than a quarter of the frame | 66 | 0.6604 | 0.8175 | 0.8538 | 0.8185 |
| Android gallery proposal on the same set | 235 | 0.8027 | 0.8855 | 0.8998 | — |
| Earlier SmartDoc frames | 67 | 0.9564 | 0.9631 | 0.9631 | 0.8731 |
| Earlier close-up test | 24 | 0.9717 | 0.9717 | 0.9717 | 0.9471 |

On the 235 raw host images, 172 → 183 reached 0.90 (reference 196). The 95% image-paired bootstrap interval for the mean gain over the first round is 0.0066–0.0382. The gap against the reference remains inconclusive. The small-sheet subgroup is exploratory. Of the 235 images, 228 report the same phone model. An extra view helped recover the tiny document in image 1105 while retaining the initial proposal in image 515 admitted too much background. Review near-border cases and extra passes on phones next.

The Android rows use Images.readPage and Images.guessCrop in gallery mode, including EXIF handling, foreground selection and trim. They measure the initial crop before editing. The raw benchmark compares only the networks and still checks, with a 350 px maximum side for our input. Neither measures final export or live shutter quality.

On the Android 15 ARM64 emulator, 70 initial crops improved over the original, 154 were unchanged within 0.000001 IoU and 11 got worse. Two lost more than 0.10 IoU. Recheck photos containing several sheets or a sheet close to the border. Across the paired host runs, median processing time rose from 34.64 ms in the first round to 35.94 ms in the second. The 95th percentile rose from 135.78 to 160.68 ms. No physical phone timings are available.

## Queue only the missing grid tiles (#1123, 2026-12-12)

The automatic grid remake check used to count the missing tiles and then request every page. A single edit could decode the other pages from disk again and retry failed tokens. The check now passes only missing positions to the worker, in document order. It rechecks page identities and size before using those positions. Progress still covers the whole document. First imports still request every page. The existing `grid_remake` testing switch, diagnostics, kept settings and `tiles_remade` event apply.

A synthetic JVM test with 100 pages, 99 disk hits and one changed page selects one position instead of visiting all 100 in the enqueue loop. A mixed grid confirms that settled failures and cache hits are skipped. These are queue counts. No phone timing or memory measurement.

## Grid tiles show the page's latest result (#1123, 2026-12-12)

The owner on 2026.12.12 (2026120122) remade page 3 of a scan in the page editor (new Pro Scan look, finger removed); back in the grid its tile still showed the old look and the finger. The grid tile's token (`DocumentSurface.tileToken`) held the page's own choices but not the look's tag (`ScanFilters.portableRecipe`, bumped by #1116), the curved-page recipe, Batch render or the page-master versions, which the masters' keys do hold. So the masters were made again while `TileCache` still returned the old tile. The token now carries all of those plus `TILE_VERSION`; bump that only when every tile must be made again. Each time the grid opens (from the editor, or after an update) `remakeChangedPages` checks off the main thread which tiles are not made for their latest result and makes them all in order, not only those on screen: each shows its quick picture and spinner, the "Processing pages n/N" line counts them, and the new tile is kept on disk. Nothing shows when every tile is made. A page whose tile can't be made counts as settled for that token (`tilesFailed`), so the progress line ends and it isn't tried again on every visit. The fastest core's speed (part of Color Boost's tag) is now read once. Log: `[scan] tiles_remade pages total`. Testing option: Scanner testing, "Document grid: make old page images again when it opens" (`grid_remake`, on; off makes only the tiles on screen as they are drawn, as before; the new token stays either way). JVM test: `ScanTileTokenTest`. Not yet seen on a phone.

## Book mode takes each spread with the app's own page-ready networks (#1113, 2026-12-12)

The book scene's shutter looked every 550 ms and needed nine of ten "ready" frames (about 5 s still), then wanted the page sample to differ by 16 from the last photo, which two text pages rarely do: on 763 pages of page-turning videos it caught 2. Now `BookTurn.java` takes a 16 × 16 grey sample of the view's middle three quarters (12.5 % to 87.5 % each way) every 100 ms (corner finding keeps its 550 ms pace), and `scan/src/book_ready.rs` reads it with two small networks of the app's own (`assets/models/scan-book-ready.onnx`, 690 KB, MIT OR Apache-2.0): a frame network that sees where the view moves, and a sequence network that remembers the last 3 s (a turn's sweep, then the page settling). The shutter fires when their smoothed chance stays at 0.7 or more for 4 samples, the view differs from the last photo, and they have seen a turn since it (`SETTINGS`). Without the model file, or with the testing option off, the stillness rule decides (`PortableBookShutter`: the view still for 0.6 s and different from the last photo). Trained on 27 of the 37 PUCIT Page Turns videos (Tariq and Khan, CBDAR 2017; not redistributed), the settings chosen on those; on the 10 held-out videos (208 pages), run one sample at a time as in the app: 195 pages caught (stillness rule 155, a reference scanner's network at the same pace 97), 7 photos outside the marked still spans (22, 19), 2 second photos of a page (5, 1). The Rust gives the training code's chances to within 3e-7. Testing option `bookReadyNet` (key `book_ready_net`, on; Scanner testing › "Book mode: the app's own networks take the photo"); off is the stillness rule, read when the book monitor resets (a new session, Auto on or off). Log: `book_shutter` each time the book scene fires by itself (`rule` = `networks` or `stillness`, `networks_option`, `chance` = the networks' smoothed chance, -1 when they gave none); the option is in the scanner options line and kept scans. Rust tests: `book_ready_takes_each_page_once_and_nothing_blank`, `book_ready_forgets_on_reset_and_on_a_missing_sample`, `switched_off_the_stillness_rule_decides_as_before`; JVM test `ScanLabTest.bookModeAsksThePageReadyNetworksUnlessSwitchedOff`. Threading and fallback (#1117): only the 16 × 16 sample is read on the UI thread; the networks run on the book shutter's own thread (`pdfcraft-book-shutter`, one sample in flight, later samples skipped while it runs) and only a "fire" comes back to the UI thread, which checks the session is still the same. The model is looked up once per session (found or missing), so a missing file is not read every 100 ms and the shared model lock is not taken each sample. If the file is there but the networks give no answer, the stillness rule takes over for the rest of the session (log `book_networks_failed`, once) instead of auto capture stopping. `book_shutter` also logs `sample_ms`, the time of the sample that fired. Rust tests `a_model_that_does_not_answer_hands_over_to_the_stillness_rule`, `a_missing_model_is_looked_for_once_a_session`. Not yet seen on a phone.

## Remove Shadows keeps thin print where the page was lit (#1114, 2026-12-12)

Paper at 75 % of its light came out white all over the page. That keeps a lifted shadow's grain away, but where the page was lit it also ate the grey edges of thin print: small newspaper text came out broken (0.10 word F1 on one test page; a reference scanner 0.71). Now the white point follows the lift (`scan/src/remove_shadows.rs`): `WHITE_LIT` 90 % where the page was lit, `WHITE` 75 % where a shadow was lifted `LIFT_DEEP` (2) times or more, in proportion between. Chosen on 40 held-out shadowed photos and 60 held-out lit ones (one page per document, never the test pages): word F1 0.530 → 0.563 and 0.438 → 0.515. On the 40 test pages (reference scanner in brackets): words 0.596 → 0.646 (0.641), ink inside light streaks 0.664 → 0.694 (0.690), inside flash spots 0.670 → 0.675 (0.648), ink F1 0.801 → 0.787 (0.751), paper noise 0.003 → 0.015 (0.662). The parity statements under "All nine scanner presets and output encoding" describe an earlier Remove Shadows, not this one. Testing option `shadowsSoftWhite` (key `shadows_soft_white`, on; Scanner testing › "Remove Shadows: a softer white where the page was lit"); off is 75 % all over, as before. Render recipe adds `|shadows-soft-white-off` when off. Log: `remove_shadows` for each full page (`soft_white`, `white_lit_pct`, `deep_pct` = share of the page lifted twice or more, `ms`); the option is in the scanner options line and kept scans. Rust test: `thin_print_keeps_its_edges_where_lit_and_grain_goes_white_in_a_deep_shadow` (also with the switch off); the pinned Remove Shadows digest is updated; JVM test `ScanLabTest.removeShadowsKeepsASofterWhiteWhereLitUnlessSwitchedOff`. Not yet seen on a phone.

## Pro Scan trained on phone photos: no grain dots, coloured pens, printed fills, flash glare (#1112, 2026-12-12)

Pro Scan's own networks (`assets/models/scan-pro-grid.onnx`, `scan-pro-edge.onnx`, MIT OR Apache-2.0) are retrained and its light step (`scan/src/pro_light.rs`) does two new things. No other scanner app's output or weights were used. Numbers are through the app's own Rust on held-out test pages (never used for tuning); `tools/scan-models/README.md` has them all.
- **Grain and paper texture.** The edge network ran on the full-size photo but had learnt on 512 px pages, where the camera's grain and the paper's relief were averaged away, so the steep tone curve turned them into dots. It is now trained with grain, paper fibres and JPEG put on its input (the flat-bed scan stays the goal), and has a second branch on a 4 × 4 averaged copy (about 20 px of view), run in bands of 256 rows padded to multiples of 4. Dots off the page per 1,000 marks of print: 43 → 30 on photos, 1,033 → 290 on phone-like full-size copies; page 4's side-lit texture patch, dark pixels: 5.42 % → 0.11 % (a reference scanner's matching filter 5.89 %); paper noise 0.117 → 0.010. A 12 MP page takes 0.8 s → 1.2 s on an M-series Mac.
- **Coloured pens.** Training now punishes coloured ink that goes darker than the scan as well as lighter, and colour on neutral black ink: coloured ink's median lightness 15.5 → 23.1 (scan 44.5, reference scanner 2.9); black ink that comes out coloured stays 0.3 %.
- **Printed fills.** The light step's closing hides anything narrower than 15 px of its 512 × 512 copy; a grey band or shaded column wider than that was taken for shadow and lifted to white. Now `fills` keeps out of the light every patch enclosed all round by sharp steps, darker than the light just outside it (under 93 %), clear of the page's edge and no larger than 3 % of the page, and fills it from the paper around it, as pictures. Colour difference from the scan on the four test pages it changes: 33.7 → 23.7, 30.2 → 24.6, 25.1 → 18.3, 25.0 → 29.6. Larger patches are left as before.
- **Flash glare.** Where the light passes 1 / 0.6 of the paper's level (wholly from 1 / 0.45), each channel's light over the paper outside the spot and its halo is carried in under it, the difference subtracted and the rest evened, which also takes the flash's colour away. Paper left grey 0.62 % → 0.45 % (reference scanner 4.59 %); characters equal. Faint print under a flash comes out lighter than before (page 22: 0.81 → 0.69 of its faint strokes kept).

Testing options: `proScanFills` (key `pro_scan_fills`, on; Scanner testing › "Pro Scan: printed grey fills stay grey") and `proScanGlare` (key `pro_scan_glare`, on; "Pro Scan: take a flash's glare away"); off, the light step lifts fills with the light, or darkens a flash spot by its gain alone, as before. The retrained networks have no switch (the old files are not shipped). Render recipe adds `|pro-scan-fills-off` and `|pro-scan-glare-off` when off. Log: `pro_scan_light` for each full page (`network`, `printed_fills`, `fills_pct`, `flash_glare`, `flash_pct`, `glare_taken`, `ms`); the options are in the scanner options line and kept scans. Rust tests: `pro_light::tests::a_printed_grey_band_stays_grey_and_a_soft_shadow_lifts` and `a_flash_spot_goes_back_to_the_paper_with_its_ink` (both also with their switch off), the guide test that white paper is read from the grid's two lightest levels; JVM test `ScanLabTest.proScanKeepsPrintedFillsAndTakesFlashGlareUnlessSwitchedOff`. Known: a light face in a newspaper photo can come out white. Not yet seen on a phone.

## Undo and Redo for each page (#1086, 2026-12-11)

Every change stored to a page's crop, turn, look or marks is a step of that page (`PageHistory.kt`, steps kept by `Store`). A change stored on several pages at once (Apply to All, Batch Edit's Enhance, turning picked pages, Batch Edit's Cancel) is one step on each of them, and Undo or Redo on any of them takes it back or brings it back on all of them. Undoing a turn or crop drops the recognized text (its boxes would no longer fit); undoing a look keeps it. Undo and Redo are always on screen: on the photo's top corner opposite Compare in the editor and on Enhance, and in the top bar on Crop. `PageHistoryTest` (10 tests) covers the rules. Not yet tried on a phone.

## One icon per scanner tool (#1089, 2026-12-11)

Icons only, no change to what any tool does. `LineIcon` gained `contrast`, `sun`, `details`, `batch-edit`, `file-markup` and `whiteout` in the same Lucide line style: Batch Edit and Contrast no longer draw Filter's wand, Brightness and Details are icons instead of text symbols, Markup is a page with a pen (not the Pen inside it), and Erase (whiteout) no longer draws the Draw eraser. `LineIconTest` checks the six draw and that none of these tools share one. Checked on an Android 30 emulator only for the app's Draw bar; the scanner screens were not opened there.

- The camera screen's buttons (close, flash, filter, gallery, import files, scan modes, more, done) draw the same line icons through `LineIcon` instead of hand-drawn shapes (`CameraActivity.CameraButton.icon`, cached per icon and colour). Shutter and the HD badge are unchanged. Checked on an Android 30 emulator only (TCG, no phone).

## Models are prepared before a scan opened again is drawn (#1080, 2026-12-10)

- Rust finds the scanner's models only through `PDFCRAFT_MODELS`, set by `Engine.prepareModels`.
  The camera, an import and the corner finder called it; the Curved crop (`CurvedPage`), book
  leaves and the looks (`ScanFilters`) did not. A scan opened again in a new process was drawn
  without `scan-flatten.onnx` (pages `flat` or only turned) and with Pro Scan's fitted curves
  plus the finish, and since #1075 that page was kept on disk.
- Now `ScanRust.prepareModels(context)` runs once per process before any of them uses a model
  (off the main thread; on it, it only reports). `proScanNetwork`/`colorBoostNetwork` are kept
  only once the models are prepared, and a Curved crop grid made without them is not cached.
- Keys bumped so wrong pages are made again: `CurvedPage` `page-grid-v2` (also in the regular
  master's recipe) and the flattened trim's `|flat-trim-v2`.
- Log: `editor_curve` has `models` (true when the models were prepared first).
- Measured: the owner's diagnostics log of 2026.12.10 (first `editor_curve geometry=flat` 4 s
  after `process_start`, before any `model_files` line) and a host replay of
  `page::editor_page_grid` on his three photos with the app's corners: with the model the sheets
  are flattened, without it they are `flat` / level-only, as on his phone. Not run on a phone.

## Remove fingers next to print, with a strip past the sheet in the crop (#1081)

2026.12.10, the owner's signature page (kept outside the repository): a finger from the left edge just above the signature block stayed. On the phone the log had no `finger_removal` (pages made before the models loaded, #1080). On the host, on the photo cropped as the phone's page, the finger was found but not filled (`ragged` 0.215: a thin strip of the dark lap past the sheet's bottom edge read as the rest of the hand), and once filled the fill took the line of print under the finger with it (the region spread through the hand's shade). Photo route only (`remove_fingers_on_photo`): the raggedness test leaves out `EDGE_STRIP` (2 % of the short side) along the page's edges; "not paper" is measured against the brightest paper within `LOCAL_PAPER` (3 %); and `keep_print` puts back every pixel the fill changed that was dark neutral print on the photo (under `INK_SHARE` of the paper near it, Cb and Cr within 10 of grey), so skin stays filled. Testing option: the existing Scanner testing › Remove fingers (`fingers`). Log: the existing `finger_removal`. Measured on the host on the owner's photo (three crops: found and filled, print kept), on the saved results of #1066 and this page, and the #1066 crops (all filled). Rust test: `tests_document_pixels::a_finger_beside_print_with_a_strip_of_lap_below_is_filled_and_the_print_kept` (fails on main: the print is wiped). Known: the filled patch is a little brighter than shaded paper around it until Magic Pro evens the page. Not yet seen on a phone.

## Photos opens the photo gallery (#1073)

Owner report on 2026.12.9 (2026120092): the Scanner tab's Photos button opened the file manager (DocumentsUI, "Images in Downloads"), not the photo gallery. `ScanActivity.pick(…, "image/*", …)` always sent `ACTION_OPEN_DOCUMENT`. Every image-only pick (Photos, the camera's gallery import, Certificate and Whiteboard from the gallery) now goes through `pickFromGallery`: the system Photo Picker through AndroidX `PickMultipleVisualMedia` (images only, many at once; no Play services, the picker is part of Android) where `isPhotoPickerAvailable`, otherwise `ACTION_PICK` on `MediaStore.Images` (any gallery app), otherwise the file manager as before. `ScanActivity` is a plain `Activity`, so the contract only builds the intent; its `ClipData` result goes through the existing `onActivityResult`. Import files (pictures and PDFs) still opens the file manager.

Testing option `galleryPicker` (key `gallery_picker`, on; Scanner testing › "Photos opens the photo gallery, not the file manager"); off, Photos opens the file manager as before. Log: `import_picker` (`picker` = `photo_picker`, `action_pick` or `documents`; `request` = the request code). JVM test: `ScanLabTest.photosOpenTheGalleryUnlessSwitchedOff`. Checked on an Android 14 emulator: Photos opened `PhotoPickerActivity`, two photos picked came back and were copied into the scan byte for byte. Not yet seen on a phone.

## Add pages from Photos, and swiping pages in the editor (#1208, 2026-12-22)

Found in a code review on main `224eaa7`; nothing here has run on a phone or an emulator (owner rule 2026-12-15: host tests and CI only).

- **Add pages from Photos.** A document's Add menu (the grid's + and the editor's Add) is now Scan with camera / Import images from gallery / Import images or PDF, and More has Import images from gallery beside Import files. The gallery entry calls `ScanActivity.pickPhotos`, the same `pick(…, "image/*")` the Scanner tab's Photos uses, so it opens the Photo Picker (many at once) under the existing `galleryPicker` option and logs `import_picker`. The files entry still opens the file manager for pictures and PDFs.
- **Forward follows the layout direction.** The editor's swipe used to map a left swipe to the next page always; in Arabic a right swipe now goes forward, as the ‹ › buttons and screen moves already do (`PageSwipe.step`).
- **The page follows the finger.** `PageSwipe` replaces the fling-only `GestureDetector`: the page moves with a sideways drag (a third as far toward a side with no page), goes on past a third of the width or on a quick swipe of at least 24 dp, slides off, and the next page slides in from the other side (`ScanActivity.pageEnter`); a short swipe springs back. Works on Edit and on Batch Edit's Enhance step.
- **Neighbour pages made ahead.** On Edit, once a page's preview is shown, the previews of the pages either side are made on the worker at the same size (`NeighbourPreviews`, three kept, keyed by everything a preview is made from, cleared when the editor closes), so a swipe shows the next page at once. A Pro Scan page whose master isn't made yet is skipped and left to the page queue.

Testing option `pageDrag` (key `page_drag`, on; Scanner testing › "Page follows the finger when swiping between pages"); off, the page changes at once when the swipe ends (direction rule still applies). Log: `editor_page_swipe` (`from`, `to`, `rtl`, `follow`). JVM test: `PageSwipeTest`. Not verified: feel and memory on a phone, and that a preview made ahead matches the one made on opening (same call, same size, so it should).

## The scanner runs only its own code and names (2026-12-10)

- **Removed:** the optional imported scanner data pack and everything that ran it (its networks'
  loaders in Rust and the engine, the camera path that used them, its settings and Scan testing
  switch), and the C++ pixel code that linked OpenCV, with OpenCV's build and licence files. The
  only C++ left is `foreground_sheet.cpp`, which needs no library. A pack an earlier version
  imported is deleted from app storage on the next start (`LeftoverFiles`).
- **Flattening:** the editor's Curved crop and every book leaf use the page route
  (`page::editor_page_grid`; `ANDROID_SCAN_FLATTEN.md`). The old line fit of a cut leaf and the
  `line_flatten` testing option are gone.
- **Names:** the scanner's Kotlin and Java package is `io.github.artcraftandroid.pdfcraft.scanner`;
  the Rust exports are `scan_*`; the looks are **Pro Scan**, **Color Boost**, **Remove Shadows**
  and **Remove Watermark** (Arabic: مسح احترافي، تعزيز الألوان، إزالة الظلال، إزالة العلامة المائية).
- **Stored data moves by itself** (`StoredNames`, the only place the old names are kept): the
  drafts' database and its side files are renamed once (all or none), the highest draft id is
  carried over, database version 10 copies each page's look choices to `look_options`, Scan
  testing's renamed options are still read, and the old page cache is deleted. New PDFs name their
  draft `draft-<id>`; PDFs saved before still open in Edit as scan.
- Not run on a phone yet.

## Folders for scans and optional sync (#1069)

Owner asked (2026-12-07) for scans in folders like Personal documents and Work, and for an optional sync with a per-file choice. The Scanner tab's saved scans now have folder chips (All, each folder holding scans, Not in a folder; the pencil edits the folders) and a ⋮ on each row: its folder and, with sync on, Sync this file. The folders are the document categories from #560 (one list; renaming or adding one on Home shows here too). A scan's folder and sync choices live in the app's `scan-shelf.json` (`ScanShelfData`, keyed by draft id, which is never reused since #1011), not in the drafts database (`scans.db`).

Sync is OFF until the person turns it on in the Scanner tab's Sync scans row and picks a folder in the system picker; any app with a document provider works (Dropbox, OneDrive, Nextcloud, Drive). No cloud library is in the app. Each synced scan is kept there as `<folder name>/<title>.pdf` (a scan in no folder: the picked folder itself), written with `ScanArchive.writePdf` (the same writer and original size as Save, with the #877 draft link), over the same file when it is there (`BackupFolder.put`). It runs when the Scanner tab shows and on Sync now, and writes only scans changed, renamed or moved since their last copy; a renamed or moved scan's old copy is removed (never a name another scan takes now). A name already in the folder that is not one of our copies is someone else's file and is never written over: the copy takes the next number (`Passport (1).pdf`). Nothing else there is ever deleted: Don't sync, deleting a scan, or turning sync off leave the copies. "Sync new scans" (on) decides for scans with no choice of their own. The plan is pure (`ScanSync.plan`, JVM test `ScanShelfTest`).

Testing option: the feature's own switch (off by default). Log: `scan_sync` (`why`, `scans`, `written`, `removed`, `failed`, `bytes`, `ms`), `scan_sync_copy` failures, `scan_sync_on` (`provider` authority only), `scan_sync_off`, `scan_folder` (`folder`: built-in id or `custom`), `scan_sync_file`, `scan_sync_new`. No titles or paths are logged. Tested on an emulator with its own Downloads provider; not yet with a cloud app's provider or on a phone.

## Choosing several saved scans (#1271, 2026-12-26)

The Scanner tab's saved scans (list, and grid on a wide tablet) can be ticked: a long press starts it, Select all takes the scans the search and folder chip show, and the bar at the bottom has Share (each scan a PDF, `ScanArchive.writePdf`), Move to folder and Delete (asks first). A scan's own ⋮ has Delete too; before, a scan could only be deleted from inside its page grid. `ScanArchive.delete` uses `Store.removeDoc`, so ids are still never reused; PDFs saved or synced stay. No scanner decision changes, so there is no testing option. Log: `scans_deleted` (`asked`, `deleted`); `scan_folder` also has `scans`. Not yet seen on a phone.

## Remove fingers on paper tinted by sunlit sand (#1066)

The owner's photo (2026.12.6; a table sheet held over sand in the sun; kept outside the repository) kept the thumb tip at the page's edge: `finger_removal found=0` on every run. `remove_fingers_on_photo` evened only the paper's luminance and tested skin against one paper colour for the whole page; light off the sand made the bottom of the sheet warm (Cr +10.7, Cb −8 from the page's paper), which passed the skin test, and the warm paper and the thumb made one region along the edge too wide to be a finger. Now `even_lit` also fits the paper's tint (`paper_tint`: quadratic Cb and Cr surfaces over pixels as bright as the paper there and within 18 of its colour, refitted twice without what is more than 6 off) and takes it off the working copy, so skin is read against the paper beside it. Only the working copy changes. Testing option: the existing Scanner testing › Remove fingers (`fingers`). Log: the existing `finger_removal` (`found`, `filled`). Measured on the host on the owner's photo cropped as the phone's result shows it, and on the saved result: found 0 before, the thumb found and filled after; on a few crops that reached into the hand below the sheet it is still not found (the hand joins the thumb along the edge). JVM-free Rust test: `tests_document_pixels::a_thumb_on_paper_warmed_by_sunlit_sand_is_found_and_filled` (fails before the fix). Not yet seen on a phone.

## Screens move from one to the next (#1061)

Owner report on 2026.12.5 (2026120052): moving between screens cut straight to the next one. Every scanner screen is built in code and handed to `ScanActivity.setContentView`, which used to replace the window's content at once. It now puts each screen in one `ScreenMotion.Host` and moves between them: a screen further in (document grid → page editor → Crop / Enhance / Adjust) slides a little in from the end side (the left in Arabic) and fades in over 220 ms; going back slides the old screen out the other way; the next or previous page in the editor (arrows or a swipe) slides sideways as the swipe goes; the grid's Image / Word tabs fade (150 ms). Each screen names itself with `ScanActivity.screen(key, depth, page)` just before it is shown; a rebuild of the same screen on the same page (a tick, a slider, a new look) still swaps at once, and so does any screen that names nothing (the capture preview, the blank frame). Touches wait while a screen moves; a new screen arriving mid-move finishes the old move at once. Nothing moves when the phone's animations are off. The choice is `ScreenMotion.between` (JVM test `ScreenMotionTest`).

Testing option `screenMotion` (key `screen_motion`, on; Scanner testing › "Move smoothly between scanner screens"); off, screens swap at once as before. Log: `screen_moved` (`from`, `to`, `motion`, `ms` from start to end, `planned_ms`, `frames` drawn meanwhile: few frames for the time means it stuttered). JVM tests: `ScreenMotionTest`, `ScanLabTest.scannerScreensMoveUnlessSwitchedOff`. Not yet seen on a phone.

## A second page finder for still photos (#1055)

On a still photo (gallery picture, shared picture, camera still), when DocQuadNet (`scan-edges.onnx`) finds no page or is unsure (confidence under 0.7), a second network now looks too: DocAligner's small heat map model `lcnet100` (DocsaidLab, Apache-2.0, bundled as `assets/models/scan-corners.onnx`, 2.47 MB fp16, `scan/src/aligner.rs`). It sees the photo stretched to 256 × 256 and gives one 128 × 128 map per corner; each corner is the value-weighted centre of the patch over 0.3 around the map's peak. Its page is taken when its least sure corner is at least 0.4 (over nothing found) or 0.6 (over an unsure page), the page covers at least `LEAST_AREA` and, unless a corner is on the border, passes the sheet check (`detect::with_second_network`, `QuadSource::Aligner`). It is never asked in the viewfinder. Measured on the host (`scan-eval --finder network --no-refine`): 160 drawn photos of white paper on a light desk, within IoU 0.9 78.1 % → 88.1 %, pages not found 16 → 2, wrong pages (IoU under 0.5) 9 → 1; the 897 SmartDoc 2015 frames: two pages changed, both closer to the truth (IoU 0.966 → 0.983 and 0.949 → 0.987), none worse. Raw on the host: about 70 ms a look. The eval's line-detector second look treats the second network's page as unsure (its peak is not the first network's confidence). Testing option `secondFinder` (key `second_finder`, on; Scanner testing › "A second page finder when the first is unsure"); off is DocQuadNet alone, as before. Log: `still_corner_model` gains `second_finder` (true when the second network's page was used). APK about +2.5 MB. Rust tests: `tests_aligner.rs` (map reading, a drawn sheet, asked only when the first is unsure), `tests_eval` second-look case updated (the receipt the first network missed is now found); JVM test `ScanLabTest.theSecondFinderIsOnUnlessSwitchedOff`. Not yet seen on a phone.

## Drag a page to a new place, and Organize pages in the grid (#1057)

Owner request (2026-12-06). In the document grid a long press selects a page and sliding selects a run (#853). Now, when exactly one page is selected, a second long press **on that same page** lifts it: its picture follows the finger, the other pages make room as it passes, the grid scrolls near its top and bottom edges, and letting go saves the new order at once (`Store.reorder`, which also numbers the pages 0, 1, 2... again). A cancelled touch puts the page back. Any other long press selects as before. Before this, pages could only move one step at a time from the page editor's menu (`Store.swap`); the viewer's Organize pages drag (Compose `detectDragGesturesAfterLongPress` + engine `page_move`) can't be reused for scanned pages, which are photos in the scanner's own store. A grid tile's cache key no longer holds the page's place, so a moved page keeps its made tile instead of being made again.

The selection's title row gets **⋮ Organize pages**, with the viewer's own names (and translations): **Insert page** (scan or import, the new pages placed right after the last selected page; `ScanActivity.insertAfter`, kept across recreation), **Duplicate** (`Store.duplicate`: a copy of the photo and of everything set on the page, right after it), **Reverse order** (the selected pages among their places, or the whole document with one selected, as the viewer) and **Rotate left**. Delete, Rotate, Share and New scan (the viewer's Extract) were already on the bar. Order logic is in `PageOrder` (JVM-tested).

Owner on 2026.12.5 (2026-12-07): the move "cuts" from place to place instead of moving smoothly. Now (#1062) every page on screen glides from its old place to its new one (180 ms, decelerating; `DocumentSurface.glide`, matched by page id) each time the lifted page passes another, and on letting go the lifted picture glides into its tile before it goes (`settle`). A cancel still puts the page back at once. Compiled only; not yet seen on a phone.

Testing option `gridMove` (key `grid_move`, on; Scanner testing › "Document grid: hold the selected page again to drag it"); off, a long press only selects. Log: `grid_page_moved` (`from`, `to`, `pages`, `ms`) and `grid_pages_organized` (`action` = `insert`, `duplicate`, `reverse`, `rotate_left`; `count`, `pages`). JVM tests: `PageOrderTest`, `ScanLabTest.theGridOffersDraggingAPageUnlessSwitchedOff`. Not yet seen on a phone.

## Pro Scan: no colour speckles on shadowed paper (#1054)

Pro Scan divides each channel by its own local paper estimate. Where the paper is in deep shadow that multiplies the sensor's noise 1.4–6 times, separately per channel, so the paper came out speckled in colour; the finish (#1041) keeps any pixel with a channel spread of 40 or more, so the speckles stayed after it. Now `pro_scan::apply` measures how dark the local paper is (`DARK_FROM` 180 to `DARK_FULL` 80, paper luma) and, only for pixels that are already near their paper's lightness after the division (`PAPER_FROM` 150 to `PAPER_FULL` 210), pulls the colour offsets towards the pixel's own lightness by that much. Print and a dark photograph's tones keep their colour; lit pages are untouched (the golden Pro Scan test's bytes are unchanged). Measured on the host on 40 real phone photos with uneven light (Real5-OmniDocBench "Illumination", Apache-2.0, kept outside the repository), perspective-straightened, Rust tone then a Python copy of `ProScanFinish`: colour spread on paper 6.05 → 3.69 (−39 %), OCR character error against the flatbed scan on the 22 text pages 0.372 → 0.346 (median). On the 40 flatbed scans of the same pages (no shadow): 0.44 % of pixels changed on average, at most 5.6 % of one page by more than 8 levels (light parts of dark areas such as photographs). The grain (grey noise) in very dark corners is not changed. Testing option `proScanShadowGrey` (key `pro_scan_shadow_grey`, on; Scanner testing › "Pro Scan: no colour speckles in shadow"); off gives the tone as before. Render recipe adds `|pro-scan-shadow-grey-v1` (with the finish on), so cached pages are remade. The option is in the scanner options log line and kept scans. Rust test: `portable_pro_scan_does_not_colour_the_noise_of_shadowed_paper` (fails on the old code); JVM test `ScanLabTest.proScanShadowGreyIsOnUnlessSwitchedOff`. The learned route (scan pack) is unchanged. Not yet seen on a phone.

## Pro Scan sharpens text edges (#1052)

On a Pro Scan page of a photocopied typed letter (owner's, 2026.12.4; kept outside the repository) every stroke had a grey fringe 2–4 px wide, so letters looked faded at their borders. The finish (#1041) maps each pixel's own lightness, so a blurred edge pixel only moves partway. Now, before the curve, `ProScanFinish` sharpens the lightness it reads with an unsharp mask: a box blur of radius `max(1, round(long edge / 1500))` (2 on a 3000 px page), amount 1; the colour offsets are still taken from the pixel's own lightness, so hue is kept, and flat paper and flat ink are unchanged. Memory: one byte per pixel of lightness plus a few rows of sums. Measured on the host (Java, same code) on the owner's page: grey edge pixels (lightness 41–214) fell from 13 % to 9.5 % of the ink area against the finish alone, from 33 % against the page as received; ink area −2.5 %; 135 ms for 6.6 MP on the host. Testing option `proScanSharp` (key `pro_scan_sharp`, on; Scanner testing › "Pro Scan: sharper text edges"); off gives the #1041 finish alone. Render recipe adds `|pro-scan-sharp-v1`. Log: `pro_scan_finish` gains `sharpen_radius` (0 when off). JVM tests: `ProScanFinishTest.sharpeningNarrowsASoftEdge`, `theRadiusFollowsThePageSize`, `ScanLabTest.proScanSharpIsOnUnlessSwitchedOff`. Risk: a dot of dust next to a stroke darkens a little more; thin light strokes darken. Not yet seen on a phone.

## Markup Watermark (#1043)

Markup has a Watermark tool (droplet icon, after Shapes): see-through words across the page, drawn into the page like the other marks (`PageInk`, effect `watermark`), so they are in the saved PDF and pictures. Its defaults are the engine's PDF watermark's (`pdfcraft_edit::Watermark::default`): grey 0.6, opacity 0.5, 45° from bottom-left to top-right, words about half the page's diagonal wide. Choosing the tool opens the page's watermark, or adds one at the page's centre; a tap elsewhere adds another there; a drag moves it. Its dialog sets the words, Small / Medium / Large (0.3, 0.5, 0.75 of the diagonal), opacity (10–100 %), diagonal or level, and Remove watermark. A mark keeps `angle` (degrees counter-clockwise from the source picture's x axis, so it turns with the page) and `alpha`. A tap hits the turned box (`MarkupWatermark.hits`), for editing and Remove marks. Testing option: Scanner testing, "Markup: offer Watermark" (`markup_watermark`, on; off hides the tool, watermarks already made stay). Log: `[scan] markup_watermark change=added|edited|removed chars width_pct opacity_pct angle` (never the words). JVM tests: `MarkupWatermarkTest`, `MarkupWatermarkDrawTest` (drawn see-through along the diagonal only). Not yet seen on a phone.

## Edit Text on the page (#1043)

The page editor's Images tab has Edit Text beside Extract Text. It reads the page's text first if it has not been read, then opens the text regions; a line's edit dialog has "Change it on the page too" (ticked when opened from Edit Text). Ticked, the line is changed on the page with what Markup already has: an Erase rectangle with the edge fill (`MarkupFill.EDGE`, the engine's `erase_edge`) over the line's box grown by 12 % of its height, and a text box with the new words at the box's centre, 0.8 of its height (smaller if wider than 1.05 of the box), in the line's own ink colour (the mean of its darkest sixth). Both are ordinary marks (`PageInk.replaceLine`), so Markup's Undo and Remove marks reach them; the recognized text keeps the new words. Testing option: Scanner testing, "Editor: offer Edit Text on the page" (`edit_text`, on; off hides the button and the tick, and lines change only as text, as before). Log: `[scan] edit_text_on_page chars_before chars_after line_px` (never the words). JVM test: `PageTextEditTest`. The font is the phone's own, not the page's; a line on a photograph or on patterned paper shows the fill. Not yet seen on a phone.

## Page editor tools in tabs (#1043)

The page editor (Enhance) shows a tab bar under its tools: Images (the filter strip, Retake, Crop, Extract Text), Markup (Sign, Markup) and Page (Rotate, Page Title). Only Images shows the filter strip; the page picture takes the room on the other two. The chosen tab stays while the editor is open (`EditorSurface.toolsTab`); the lists are in `EditorTabs.tools`. Testing option: Scanner testing, "Editor: tools in tabs" (`editor_tabs`, on; off is every tool in one row, as before). Log: `[scan] editor_tab tab=images|markup|page` when a tab is chosen. JVM test: `EditorTabsTest`. Not yet seen on a phone, nor drawn in a test.

## Page Title (#1043)

The page editor (Enhance) has Page Title after Markup: a page's own title, one line of at most 80 characters (`PageTitles.clean`), kept in the new `pages.title` column (database version 9; nothing else of the page changes when it is set, and Apply to All leaves it alone). The document grid shows it after the page number on the tile, and the saved PDF gets one bookmark per titled page, in page order, going to the top of that page (`PdfScanDocument` writes the outline after the pages' objects; titles as UTF-16BE so Arabic reads right). A blank title removes it. Testing option: Scanner testing, "Editor: offer Page title" (`page_title`, on; off hides the button, titles already set stay). Log: `[scan] page_title change=set|removed chars`, and `[scan] page_titles_saved pages titled` when a PDF is saved with bookmarks (never the words). JVM test: `PageTitlesTest`. Not yet seen on a phone; the PDF's bookmarks were checked as objects, not opened in a viewer.

## Pro Scan ends with white paper and darker print (#1041)

On the owner's WhatsApp picture of a photocopy (1280 × 960, heavily compressed) Pro Scan left faint grey mottling and specks on the paper and kept thin strokes dark grey, where the other scanner app gives white paper and solid black print. The 3000-pixel upscale was not the cause (host run with and without it looked the same). `ProScanFinish` now runs after either Pro Scan route and before the page's Contrast, Brightness and Details: one tone curve on each pixel's lightness (at or above 225 is paper and becomes white; at or below 90 is full ink; gamma 1.4 between, so mid greys darken), keeping each channel's offset from the lightness so coloured ink keeps its hue; only a near-neutral pixel (channels within 40 of each other) snaps to white, so a yellow highlighter or pastel stamp stays coloured (Gitar review). Hooks: `ScanFilters.applyLook` and `captureCard` (portable route and previews) and `ProScanPageCache.prepare` (learned master). `ScanModelAssets.renderRecipe` carries `|pro-scan-finish-v1` while it is on, so turning the option over remakes cached pages. Testing option `proScanCrisp` (key `pro_scan_finish`, on; Scanner testing › "Pro Scan: white paper and darker print"). Log: `pro_scan_finish` (`ms`, `width`, `height`, `white`, `black`) for pages of a megapixel or more. Measured: only on the host, with the portable route, on the owner's one picture (kept outside the repository); the learned route was not run (its pack is private). Risk: very light print (pencil, light grey text) can vanish, as it does in the other app. JVM test: `ProScanFinishTest`. Not compiled locally; not yet seen on a phone.

## Remove Watermark filter (#1043)

A new filter, Remove Watermark (id 9, shown after Pro Scan), is Color Boost with a light watermark taken off: `scan/src/remove_watermark.rs`, reached through `scan_filter_rgb` preset 9 and `scan_remove_watermark_rgb`. After Color Boost whitens the paper, the page's most common tone between print and paper (when it holds at least 1.2 % of the page) sets where paper begins (that tone + 14, kept within 196–238; 212 without one). Pixels lighter than that become paper, pixels 62 levels darker stay as Color Boost made them, and between the two they are lifted smoothly, so letters keep a soft edge and print the watermark crosses stays dark. A pale colour counts lighter than its grey (0.55 × chroma, only when its darkest channel is at least 16 and fully from 48), so a light red or blue watermark goes while saturated ink (a red pen, a stamp, a coloured heading) and dark coloured ink stay. Photographs found by `photo_mask` (on a copy no longer than 1000 px) are kept as Color Boost made them. Testing option: Scanner testing, "Filters: offer Remove Watermark" (`remove_watermark`, on; off hides it except on a page that already uses it). Log: `[scan] remove_watermark` with `white`, `tone_found`, `cleared_pct`, `photo_pct`, `ms` for a full page (not the strip's thumbnails). Render recipe `|pdfcraft-remove-watermark-v1`. Measured only on a drawn page in `tests_remove_watermark.rs` (grey and pale red watermark gone, print, a dark blue signature, saturated red, green and blue ink and a photograph kept). Known limits: a watermark as dark as the print stays; light print (a pale form's labels, pencil) goes with it; a watermark over a photograph stays. Not yet seen on a phone or on a real watermarked page.

## Shared pictures open the document, and Save to Gallery in one tap (#1042)

The owner compared the scanner with another scanner app on a picture shared from WhatsApp (screen recording, 2026-12-05). There, the filter screen's tick opens the document and the page offers Save to Gallery. Ours went Enhance → tick → page review (Add, Retake, Left, Filter, Crop) → tick → document, and saving to the gallery needed a long press to select pages or the "Save Scans to Gallery After Scanning" setting. Now a picture shared from another app (`ACTION_SEND`, `ACTION_SEND_MULTIPLE`) goes from Enhance's tick straight to the document; tapping a page there still opens the review screen. Camera and in-app imports are unchanged. The document bar gets **Gallery**, which saves every page as it looks now through `GalleryOutput.save` (#866) with the existing "Saved to gallery" toast. Testing option `sharedToDocument` (key `shared_to_document`, on; Scanner testing › "Shared images: open the document right after Enhance"); off gives the review screen as before. Log: `scan_after_enhance` (`next` = `document` or `review`, `shared`) and `scan_gallery_all` (`pages`, `saved`). JVM tests: `ScanFlowFactsTest`, `ScanLabTest.sharedPicturesGoStraightToTheDocumentUnlessSwitchedOff`. Not compiled locally; not yet seen on a phone.

## Adjust screen no longer crashes (#1039)

Tapping the filter that is already selected opens Adjust (Contrast, Brightness, Details). Since the line icons (#829) the Contrast glyph is an `ImageView`, and `EditorSurface.adjustments()` cast it to a `TextView` to colour the chosen channel, so Adjust crashed every time (`ClassCastException`, owner's log on 2026.12.2 (2026120022), a WhatsApp picture with Pro Scan). `EditorSurface.tintSymbol` now colours the symbol by its real view type. No scanner decision, testing option or log field changes; the crash already shows in the log as `[error] crash`. JVM test: `AdjustSymbolTest`. Not yet seen on a phone.

## Old scanner's native calls removed (#1035)

The old Compose scanner (deleted in #898) was the only Kotlin caller of 28 native exports, which stayed in the library unused. These 26 were removed: `scan_find_document`, `scan_find_document_with`, `scan_find_document_near`, `scan_refine_quad`, `scan_catch_quad`, `scan_release_catch`, `scan_process_page`, `scan_process_page_sizes`, `scan_size_options`, `scan_preview_page`, `scan_preview_page_with`, `scan_release_previews`, `scan_can_flatten`, `scan_sharpness`, `scan_merge_frames`, `scan_settle_turns`, `scan_split_spread`, `scan_first_page`, `scan_inspect_page`, `scan_time_model`, `scan_time_model_outcome`, `scan_write_a4_pdf`, `scan_border_input`, `scan_border_mask`, `scan_decode_border` and `scan_pdf_placement`, with the code only they used and its tests (`scan_first.rs`, `scan_inspect.rs`, `scan_model_timing.rs`, `scan_pdf.rs`, `scan_export_tests.rs`, `examples/scan_sharpness.rs`). `scan_detect_frame_at` and `scan_detect_frame_by` are no longer exported; `scan_detect_frame` (the camera outline, `ScanRust`) still calls them. The `pdfcraft-scan` crate under `apps/pdfcraft-android/scan` is unchanged. No scanner decision, testing option or log field changes; the new scanner calls none of the removed functions. Sections below that name them describe the old scanner.

## Markup touch fixes (#1009)

Review findings in Markup's touch handling, fixed in `PageInk.java`. Remove marks and a text or stamp move, change or delete now rebuild the baked preview, so Whiteout and Erase keep showing as they will be saved (before, the live stand-in showed until something else rebaked). A text move is rebaked once the finger lifts, not on every step. A pinch that drops what the first finger started leaves Redo as it was before that finger came down. A text move cut short by a second finger or a cancel puts the box back without adding a Redo step. A Remove marks drag cut short by a second finger puts back the marks it had taken. A first finger landing beside the fitted page now keeps the gesture, so a second finger can pinch. A text box or stamp keeps its own colour when it is opened with the other tool (`PageInk.colourAfterEdit`). No new testing option or log field: these change no scanner decision. JVM test: `MarkupTextTest.aBoxOrStampEditedWithTheOtherToolKeepsItsOwnColour`; the touch paths were not run. Not yet seen on a phone.

## Draft ids are never reused (#1011)

A PDF made from a draft names it (`draft-<id>`, #877), and Edit as scan opens that draft. The `docs` table's plain `INTEGER PRIMARY KEY` let SQLite give a deleted newest draft's id to the next draft, so an older PDF could open an unrelated one. `Store` now gives each new draft an id above every id ever used (`Store.nextDocId`), keeping the highest in its own preferences file (`scan_store_ids`); deleting a draft records its id there too. Ids already reused before this change stay as they are. No testing option or log field: no scanner decision changes. JVM test: `StoreDocIdTest`. Not compiled locally; not yet seen on a phone.

## Learned detector gate follows the ONNX graph (#1010)

## Rename by double-tapping the title (#912)

The document title in the editor (Edit and Adjust) and on the page grid renames on a double tap (`TitleRename.java`); a single tap only shows a short hint, so a stray touch never opens the name box. Any click that is not a touch renames at once: TalkBack's double tap, a keyboard's Enter, Switch Access and Voice Access (#959). Robolectric `TitleRenameTest` covers a click, a single tap and a double tap. Not tried on a phone yet, nor with a keyboard or Switch Access.

## Markup Remove marks (#864)

Markup's eraser paints over the scan (Whiteout, #858), so a wrong pen line could only be undone in order or painted over. A Remove marks tool (Lucide `brush-cleaning`, the earlier scanner's name and words) now rubs away your own marks: a drag takes away every mark it comes within 14 dp of, whatever kind it is. Pen and highlighter lines and Whiteout and Smudge strokes are hit along their line plus half their width, shapes along their outline, text and stamps by their box, and an Erase rectangle anywhere inside it (`PageInk.touches`). The page under the marks is never touched. One drag is one step: it leaves a mark with effect `none` (not saved) that holds the marks it took and where each was, so one Undo puts them all back in their places (`PageInk.putBack`) and Redo takes them again. Colour and the eyedropper are off for this tool. JVM test: `MarkupRemoveTest`. Not yet seen on a phone.

## Markup zoom and stylus-only drawing (#863)

Markup showed the page fitted to the screen with no zoom. Two fingers now pinch to zoom (up to 6×) and move the page. The page point under the fingers stays under them, and a zoomed page keeps its edges at the screen's edges (`PageInk.placed`). A second finger landing drops whatever the first one had started (a stroke, a shape, a text being moved), so a pinch never leaves a mark. With the app's Draw with stylus only setting on (`tools` preferences, `ink.stylusOnly`), one finger moves the page and only the stylus draws. Every mark is mapped through the page's place on the screen, so marks land where they are drawn at any zoom. The pen's speed is measured on the glass, and the eraser's brush keeps its size on the screen, so it rubs finer when zoomed. The zoomed picture is the 1200-pixel preview scaled up, so it gets soft at high zoom. A hint toast says how to draw and zoom when Markup opens. JVM test: `MarkupZoomTest`. Not yet seen on a phone.

## Markup shapes (#862)

Markup has a Shapes tool (Lucide `shapes`). A drag draws the chosen shape from where it began to where it ends: line, arrow, double arrow, rectangle, oval, triangle, right triangle, diamond, pentagon or hexagon. `MarkupShapes` takes each from the viewer's shape geometry (`inkShapeGeometry`, `arrowPreview`, `catalogShapeParts`, #693) in pen points (as Markup's pens), and `PageInk.drawShape` strokes it with round ends at its width. A second tap on the tool picks the shape and a width from 0.5 to 12 pt. Colour comes from the colour sheet. All three are remembered. A shape is a mark with effect `shape`, its kind in `style`, `widthPt`, and two points. A tap draws nothing. JVM test: `MarkupShapesTest`. Not yet seen on a phone.

## Markup stamps (#860)

Markup has a Stamp tool (Lucide `stamp`). Choosing it lists the viewer's 17 standard stamps as they read in the viewer (`STANDARD_STAMPS`, `stampLabel`), then today's date in the phone's format, then Your own words. The next tap places the chosen stamp. A tap on a stamp changes or deletes it, and a drag moves it, as with text (#861). A stamp is a mark with effect `stamp`: bold words in a rounded frame, red by default, its colour from the colour sheet and remembered. It is drawn the same on the screen and on the saved page. A second tap on the Stamp icon chooses another stamp. JVM test: `MarkupTextTest.stampsAreTheViewersStandardOnesAndDrawInAFrame`. Not yet seen on a phone.

## Markup text (#861)

The new scanner's Markup had no text tool (the earlier scanner had one, #495). The Text icon (Lucide `type`) is a tool: a tap on the page asks for the words and a size (the earlier scanner's small, medium and large: 1.8, 2.6 and 4 % of the page's longer side). A tap on a text box opens it to change or delete, and a drag moves it. Text takes its colour from the colour sheet like the pens, and the colour is remembered. A box is a mark with effect `text`, its words, its size and one point at its centre (in source-photo shares). It is drawn centred line by line on the screen and on the saved page alike (`PageInk.textLayout`, `drawText`). A change, a move or a delete puts a new mark in the old one's place (`replaces`; a deleted box becomes effect `none`, which is not saved), so one Undo brings the old box back where it was. JVM test: `MarkupTextTest`. Not yet seen on a phone.

## Smudge blurs the real page (#859)

Smudge painted with a copy of the page scaled down to at most 85 pixels wide, so it smeared big blocks of colour with a hard edge. The scan crate's markup now has `Tool::Smudge` (`"smudge"` in `ScanStroke.tool`). Under the brush the page moves toward a blurred copy of itself: three box passes with a radius of half the brush's radius (`SMUDGE_BLUR`), read from beyond the brush so the edge pulls in no dark rim. Each pixel moves by the eraser's soft weight (`eraser_cover`). Consecutive smudges blur the page as it was before them, once. On a black-and-white page a smudge is left out and counted in `skipped`. New Markup smudges carry `fill: "blur"` and go to the engine through `MarkupFill` like the eraser fills. Older smudges draw as before, and the old picture-based look is the stand-in until the engine's preview is made. Rust test `the_smudge_blurs_under_the_brush_only` passes (all 14 markup tests pass locally). The app-side `scan` crate is not under `crates/`, so no provenance entry is needed. Not yet seen on a phone, and the time on a 12 MP page has not been measured.

## Markup pens are the app's pens (#856)

Markup drew its pens as polylines of one width, with no pressure and no smoothing. In Markup (not Sign), the two pens and the highlighter now write through the viewer's pen engine (`MarkupPen`). `newInkStroke` / `finishInkStroke` give them `PenDynamics`: stylus pressure with the owner's Pen lab calibration (`pen_lab` preferences), or pressure made from speed for a finger, plus smoothing, start and end taper, the fountain and calligraphy nib, and the pencil's grain. `drawInkStroke` draws the outline, through `CanvasDrawScope` on the View canvas or on the page bitmap. A stroke is worked out on a page 842 points on its longer side, so widths mean what they mean in the viewer. Its points (source-photo shares, like every Markup stroke), width multiples and pencil densities are saved in the page's `ink` JSON (effect `pen`, with `style`, `widthPt`, `varies`, `scales`, `densities`), so the saved page draws the same line at full size. A second tap on a pen that is already on opens its style (Ballpoint, Fountain, Calligraphy, Pencil, Brush) and its width (0.5 to 24 pt). The highlighter's second tap sets its width. These choices are remembered. Older `ink` strokes and Sign's pens draw as before. JVM test: `MarkupPenTest` (each style writes, and a saved stroke inks the same pixels as the written one). Not yet seen on a phone, and the writing delay has not been measured. The brush's oval tip lies the way the pen leans (#893), read from Markup's own pen-down (`MarkupPen.downLean`, #975): the viewer's `StylusLog` is not fed in `ScanActivity`, so before this the tip took the viewer's last stroke's lean. Test `aBrushTipLiesTheWayMarkupsOwnPenLeans`; not tried with an S Pen.

## Markup colours and the eyedropper (#857)

Markup offered black and blue pens and a yellow highlighter only. Each pen and the highlighter now keep their own colour, saved in the `scan_markup` preferences and shown as the dot under their icon. Two new toolbar icons work on the tool that is on. The palette icon (its dot is that tool's colour) opens `MarkupColourSheet`: the viewer's 18 named swatches (`CommentPalette`), up to 8 recent colours, and a saturation-brightness square with a hue bar (`HsvPicker`, using the viewer's `hsvToArgb`/`argbToHsv`). The pipette icon, or Pick a color from the page in the sheet, starts the eyedropper. Touch and drag shows a loupe with the colour under the finger, averaged over the earlier scanner's disc (`scanDiscMean`, `scanDropperRadius`, #503), from the page as it will be saved. Lifting takes it. A colour picked for Erase or Erase rectangle switches their fill to Color. Smudge has no colour. JVM test: `MarkupColoursTest`. Not yet seen on a phone.

## Markup's eraser uses the engine's fills (#858)

Whiteout (now named Erase) and Erase rectangle painted one flat colour, white by default, with a hard edge, so grey or yellowed paper showed a patch. New strokes now carry a `fill` (`paper`, `edge` or `colour`) in the page's `ink` JSON. `PageInk.paintOn` sends each run of them to the engine's eraser through `MarkupFill.apply`. That is `scan_markup_draw`, the same Paper around it / Follow the edges / Color fills the earlier scanner used (#495, #503), with their soft edge. Pen, highlighter and smudge strokes are still drawn on a canvas in order between those runs. An Erase rectangle becomes one engine stroke: rows a small brush apart, pulled in by the brush's radius so the rows stay inside the rectangle (`MarkupFill.quadRows`, `rowRadius`; only the corners come out round, by about 0.4 % of the page's longer side). Older strokes without `fill` draw exactly as before. If the engine fails, a run is painted in its flat colour as before. In the Markup screen the preview with the engine's fills is made off the main thread after each eraser stroke, undo and redo (`InkView.rebake`). Until that preview is ready, an eraser stroke shows as a pale wash. Erase settings now picks the fill (the colour swatches show only for Color), and the fill, colour and brush size are remembered (`scan_markup` preferences). JVM test: `MarkupFillTest`. Not yet seen on a phone, and the time a fill takes on a full-size page has not been measured.

## Markup tools as icons (#855)

Markup and Sign listed their tools as words (Pen, Blue, Highlight, Whiteout, Erase rectangle, Erase settings, Smudge, Save signature, Insert saved). They are now 48 dp Lucide icons drawn by `LineIcon` (pen-line, highlighter, eraser, square-dashed, blend, sliders-horizontal, save, signature, path data from `assets/icons`). `PageInk.ToolRow` keeps one tool on: it sits on a round backdrop with its icon in the accent colour; settings and the signature actions only run. The two pens show their ink as a dot under the icon. Every icon names itself for TalkBack and on a long press; Whiteout and Erase rectangle got string resources (they were English-only). The Pen starts on, as before. JVM tests: `MarkupToolRowTest`, `LineIconTest`. Not yet seen on a phone. Follow-ups for Markup: #856 to #864.

## Selecting pages in the grid (#853)

The owner (0.0.52) asked for a long press to start selection, with a slide selecting more pages. In the page grid (Image tab, two or more pages):
- A long press selects that page and starts selection (`DocumentSurface.startDrag`).
- While the finger stays down, every page from that one to the page under the finger is added to what was selected before the slide (`dragTo`). The grid does not scroll by itself during the slide, except within 72 dp of its top or bottom edge (`edgeScroll`).
- After lifting, a tap toggles a page. Deselecting the last page, ✕, or Back ends selection.
- The title row shows the count and Select all / Clear selection. Selected tiles get a teal frame and a ticked circle.
- The bottom bar becomes Share (PDF, images or long image, only those pages, through `PdfOptions.choose(..., only, ...)` and `shareImages(..., only, ...)`), Rotate 90°, Batch Edit and Delete (asks first).
- Batch Edit on a selection starts `BatchEditSession.start(store, doc, only)`. `ScanActivity.draw` then gives the editor just those pages, and Apply to All reaches only them (`Store.edit(..., only)`); one selected page just opens it.
- Selection lives in `ScanActivity.picking`/`picked`, so it survives a redraw. It is not kept across the activity being recreated.

Two more actions were added with #866, at the owner's request. **New scan** (`Store.moveToNew`) moves the selected pages, in order, into a new document that the user names. **Gallery** (`GalleryOutput.save`) saves the selected pages to Pictures/PDF Craft as they look now, whatever the Save to gallery setting is.

Not yet run on a phone.

## Finished pages stay made (#849)

The owner (0.0.52-beta, while an import was still being made) saw every page made again after opening one page and going back, and a finished page made again when opened. In the log, about 14 masters were made, then 12 again for the same page sizes, right after a `pro_scan_options` save. The second pass ran finger removal on every page; the first pass mostly did not. So the pages' options changed, and with them every `ProScanPageCache` key. Apply to All Pages is remembered ticked (#831), and Done or back copied the opened page's look onto every page that differed, even with nothing changed. `EditorSurface.leavePropagates` now copies an unchanged look only when the box was ticked on this visit (`allTickedHere`); a changed look still goes to all pages as before, and Batch Edit is unchanged.

Also:
- A master already on disk is read without the `ProScanPageCache` lock. Masters are moved into place whole, so an existing one is complete. Opening a finished page no longer waits behind the next page's 2 to 4 s build, and the editor skips its quick draft when `ProScanPageCache.ready` holds.
- Grid pictures are kept on disk in `cacheDir/scan-tiles` (`TileCache`, 80 MB cap). The tile token now also carries crop, turns, curve and markup, so an edited page gets a new picture. Coming back to the grid shows finished pages at once and carries on with the rest, with the progress line.
- The memory tile cache is sized from the heap (24 to 64 MB).
- Each tile still being made shows `SpokeSpinner` (#851): the owner's chosen eight-spoke spinner, drawn in code, stepping round once a second, on a small white or (dark mode) dark round backing.

Not yet run on a phone.

## The scanner follows dark mode (#844)

The owner (0.0.51-beta) saw the scanner stay light while the app follows the phone's dark mode. `ScanTheme` reads Preferences ▸ Theme (the `theme` key in the `app` preferences: System, Light or Dark; System follows the phone's night mode). `ScanActivity.onCreate` switches to `PdfCraftScanThemeDark` when dark, so the window and the scanner's AlertDialogs are dark too. The document (grid) screen and the scanner settings take their text, screen, grid and bar colours from `a.theme` instead of fixed white and near-black. Page tiles keep a white background, since they are paper. The editor, crop, markup and camera screens were already dark and are unchanged. Not yet run on a phone.

## Fingers found on photos that were not evened out (#842)

The owner's 0.0.51 photos still showed thumbs on pages 04 and 05 with Remove fingers on, and every page logged `finger_removal found=0`. #833 searched the straightened photo before Pro Scan with `defects::remove_fingers`, whose rules are measured on a page the Auto look has evened out and drawn white (where the earlier scanner searched, `page.rs`). On the photo the paper is a dim grey (about 130), darker on one side, and a thumb near the lens is brighter than it. The thumb's skin then fails the 0.97 luminance ceiling, and the raggedness step reads unlit paper as hand. `defects::remove_fingers_on_photo` now searches a working copy whose light is divided out by a quadratic fit to the paper. The paper is left at grey 150 and skin is allowed up to 1.7 times its luminance. The Auto look is not used here because it clips a bright thumb to white. What is found is filled on the photo. Both the Rust Pro Scan look (`filters`) and `scan_remove_fingers_rgb` (Java `ProPipeline` and `ScanFilters`) use it, and the `ProScanPageCache` version moved to `fingers-even-v15` so old masters are made again.

Checked on:
- the owner's page 04 tile: found and filled;
- page 04 with dim, uneven lighting simulated: the 0.0.51 search found the thumb but filled 0, the new one fills it, and Pro Scan then leaves clean white paper;
- a test photo `a_bright_thumb_on_a_dim_unevenly_lit_photo_is_found_and_filled`: the 0.0.51 search fills 0, the new one fills 1, and a page without a finger stays byte for byte.

On the owner's original photos of pages 04 and 05 (2026-11-27, kept outside the repository, straightened by hand), the 0.0.51 search found each thumb but filled neither; the new one fills both, and Pro Scan then leaves white paper where they were. On the owner's phone (0.0.52-beta, 2026-11-27) the fingers are removed.

## Several imported photos open the page grid (#840)

The owner (0.0.51-beta, 2026-11-27) wants an import of several photos to open the page grid, not the first page's Crop, and to watch each page get its automatic crop and filter one after another before choosing Crop, Filters or Batch Edit. `ScanActivity.importImages` now opens the document when `galleryBatch(capture, pages)` holds (no camera scene and more than one page; PDFs too). It sets `makeAllTiles`, so `DocumentSurface.makeEveryPage` queues every page on `tileWorker` in order, not only the tiles on screen. Each tile shows its quick picture with a small spinner until its page is made, and a "Processing pages n/N" line above the grid counts `tilesMade` and hides when all are done. One photo still opens Crop; camera flows are unchanged. Log: `import_opened_grid` (pages) and `grid_ready` (pages, ms). Not yet run on a phone.

## Measuring a Pro Scan page's time (#828)

The owner's log of 2026-11-27 showed 2 to 3 s per Pro Scan master, but only the network names and the finished master had times. `ProScanPageCache.prepare` now logs `pro_master_stages` for each master: `trim_ms`, `decode_ms`, `look_ms` (finger search and the learned pipeline), `save_ms` (the JPEG master), `total_ms`, `learned`, width and height. `finger_removal` gains `ms`. Nothing is made faster yet. The next phone log decides what to change first: parallel masters, a smaller master for previews, or a faster encoder.

## Document grid shows a first picture at once (#834)

The owner's log of 2026-11-27 showed every grid tile white for about 35 s on a 13-page scan. Each tile waited for `Images.render`, which for Pro Scan builds a full-size master through the learned pipeline, one page after another at 2 to 3 s each on the single worker. `getView` queued more renders on every call, and failures were swallowed. Now `DocumentSurface.showTile` shows a quick picture first: the photo decoded at up to 512 px and straightened by its corners (`Images.draftPreview`, shared with the editor's first picture), made on its own executor (`ScanActivity.drafts`). Full tiles are made on `ScanActivity.tileWorker`, so a long queue of grid pages no longer holds up the editor's previews on `worker`. The made page replaces it when ready. Each token is rendered once (`tilesInFlight`), finished tiles stay in a 24 MB `tiles` cache, and failures are logged as `tile_failed`. Log: `tile_draft` and `tile_made` with ms. The 09:22 masters belong to a new scan of the same photos (new page files), not a cache loss. Still open in #828: making the masters faster. Not yet run on a phone.

## Line icons and Undo/Redo at the top (#829)

The editor, crop and document screens drew their actions as text characters (＋ ◉ ◐ ⌗ T ✐ ✎ ⋮ ← × →), which looked uneven and changed with the font. `LineIcon` draws the same Lucide outlines the rest of the app uses (24-unit grid, 2-unit round stroke, ISC, path data copied from `assets/icons`) and mirrors direction icons in right-to-left layouts. `EditorSurface.action`, `topButton`, the page arrows, the finish button and `DocumentSurface.tool` use it, and any glyph without an icon keeps its old drawing. In Markup and Sign, Undo and Redo are now 48 dp icon buttons in the top bar beside Done, dimmed when there is nothing to undo or redo. JVM test: `LineIconTest`. Not yet seen on a phone.

## Finger removal searches the photo again (#826)

Pro Scan's learned pipeline searched for fingers only after the lighting network had whitened the page, which removes the skin colour the search needs. The portable look and every other filter used `remove_fingers_pro_scan`, a stricter gate that refuses a finger touching a page corner. A finger held at the edge of a page was usually kept. Both paths now fill fingers on the cropped photo before the look, with `defects::remove_fingers`, the rule the earlier Compose scanner used (`page.rs`). `ProPipeline.proScan` cleans the source and then enhances it once, so there is no extra network pass. The Pro Scan page cache key moved to `fingers-source-v14` so older masters are made again. The log records `finger_removal` with `found` and `filled` for each search. Rust test `portable_pro_scan_fills_a_thumb_that_loses_its_colour_after_whitening` now checks the source-first order and that the thumb comes out as bright as the paper. Not yet run on a phone.

## One filter for every page (#825)

In Batch Edit, tapping a filter on Enhance stores it on every page at once (`storeEdit(true, true)`) and says "Filter applied to all N pages". Enhance then has the same ‹ n / N › row and swipe as Crop, so each page can be seen with that filter. Cancel still restores every page through `BatchEditSession`. Outside Batch Edit, Apply to All Pages starts ticked on a document with more than one page and remembers the user's choice (`ScanPreferences.applyFilterToAll`). A quarter turn now reaches the other pages only in Batch Edit, so turning one page while Apply to All is ticked no longer turns them all. Log: `batch_filter_applied` with filter and page count. Not yet run on a phone.

## Batch Edit opens on Crop and moves between pages (#824)

Batch Edit on the document screen now opens Crop on the first page, with "Crop n/N" in the title, a ‹ n / N › row under the page and a horizontal swipe away from the handles. Moving to another page stores the crop on screen at once (`EditorSurface.jumpCrop`). Next opens Enhance with Apply to All Pages ticked, as before. `BatchEditSession` copies every page's recipe when the pass starts and survives a saved-state round trip. Cancel or Back on Crop or Enhance puts every page back. The log records `batch_edit_started`, `batch_edit_done` and `batch_edit_cancelled` with the page count. JVM tests: `BatchEditSessionTest`. Not yet run on a phone.

## Compact page tools in the scanner editor

Enhance and Adjust float three separate translucent buttons at the lower edge of the page preview. Android 12 and later can diffuse the page behind each button in hardware. Markup places the same switches below its drawable area so the entire page accepts ink. Each labeled switch has a touch target at least 48 dp tall, reports its checked state to Android accessibility and shows a short underline when enabled. Flattening and margin fill follow the page. Each look remembers its own finger cleanup setting, initially enabled in Pro Scan. Crop also offers flattening and quarter-turn rotation.

## Shutter preview and scanner page review in 0.0.48-beta.9 (48092)

Single capture holds the last Camera2 preview buffer in its existing TextureView while the still request completes. The display uses the camera preview's original transform. The previous build enlarged a 480-pixel copy of that view. Single and Batch now prepare their transient page card for the actual viewport and crop, with at most 1.6 million output pixels and 4 million decoded source pixels. The crop detector keeps its original input size. The saved JPEG still comes directly from Camera2. The existing capture-card option controls the animation.

After Enhance, Back or the checkmark displays the scanner's page editing tools. The next Back shows the ordered document pages, followed by the native Scanner tab. Open PDF on the document grid explicitly opens the host reader. Capture and editor quality checks include comparing the card with the JPEG on the same photographed page.

## Camera, editor and PDF reader navigation in 0.0.48-beta.7 (48072)

PDF Craft opens a scan in its own PDF reader when the user leaves the editor with Back or the checkmark. In Batch the user can first review the ordered page grid. The scan is written atomically under private app storage. The reader gets its content URI only after the PDF is complete. Back from this reader returns to the scanner once. Closing the scanner returns to PDF Craft. The Scans entry in PDF Craft opens a searchable list of saved scans. Ordinary PDF opens and insertion into an existing PDF keep their own navigation.

An optional crop opened from Enhance returns to Enhance on cancellation. Leaving the editor also invalidates queued filter previews. The Single capture animation reveals the processed card and sends it down through the bottom edge. Batch uses the on-screen thumbnail as its destination. The physical baseline on the S24 Ultra reproduced Enhance, Crop, page editor, document grid and the nested Recents screen on successive Back presses in build 48062.

### Native scanner tab in 0.0.48-beta.8 (48082)

PDF Craft owns the scanner tab and its saved draft list. The previous scanner home and its Home, Files, Tools and Me navigation were removed. The archive reads the existing local database. Each selected draft opens its editable pages with their original ordering and settings. New captures and edits open real documents in the PDF Craft reader. Each exported document has its own backing file so editing an old draft cannot overwrite a reader tab or its annotations. Camera, imports and capture preferences are reachable from the scanner tab.

## Single and Batch document framing (26 November 2026)

The public Camera2 scanner now uses its bundled page model in both the viewfinder and the JPEG crop. Scan testing → **Use the page model for camera framing and cropping** switches both decisions together. Disabling it restores the previous colour-based camera path. Gallery import keeps its own model decision. Manual crops remain authoritative. The viewfinder asks for one model look per available frame, at most every 160 ms with a single request in flight. The JPEG crop can search rotated looks. In both paths a confirmed foreground seam on the colour proposal takes priority over the network. A missing model falls back to the colour proposal. The auto-shutter keeps an independent 550 ms evidence cadence. A briefly retained visual outline cannot trigger it.

An ARM64 Android replay used 100 original evaluation photos and the reference scanner's four corners for each file. Missing preview detections scored zero. Mean polygon IoU rose from 0.678 to 0.780 for independent live frames and 0.723 to 0.817 for shutter crops. On 30 photos with independent annotations, the means rose from 0.677 to 0.962 and 0.669 to 0.947. On two separate aligned-sheet controls, the maximum change was zero: both modes retained the foreground sheet. These numbers measure boundaries, not filters. A subsequent local prototype adds a backlit-surface candidate in Rust. On 12 labeled samples of an S24 screen recording, the recorded overlay had mean IoU 0.452, the candidate preview proposals had 0.467, and its JPEG crop proposals had 0.442. The recording includes a printed division within the page and a bright opening in the background. These replay results do not qualify the portable tracker for release; it still selects internal rules. End-to-end sensor-frame tracking on the S24 remains unverified.

The ScanLab option is serialized as `model_camera_bounds` in settings, the diagnostics options and the kept-scan options. The log includes `camera_outline_window` (30 observations, found, held, and elapsed milliseconds), `still_corner_model` (model proposal present and time), and the selected corners on `camera_capture_preview`.

## Camera preview pixel conversion

The existing Camera2 preview now converts its sensor-oriented NV21 buffer to an RGBA bitmap in the shared Rust engine. The Android caller retains the camera crop, row stride and existing display transform. On an ARM64 emulator the shared converter matched the previous decoder for all 16,777,216 possible 8-bit Y/U/V triples (67,108,864 channel comparisons). The Android bitmap entry also matched on a cropped image with padded planes. Buffer copying across the Android bridge adds overhead. Physical sensor timing, document selection and outline stability require separate camera tests.


## Gallery boundaries and Pro editor trim

The portable gallery looks for the foreground sheet first. For other photos it can use the bundled document-edge network. Camera preview retains its existing path. On 37 held-out gallery photographs the mean intersection-over-union against the reference crop improved from 0.727 to 0.808. On 30 separately labelled SmartDoc photos it rose from 0.674 to 0.947. The original and the portable app still select different corners on some photos.

Ordinary Pro Scan pages now use a full-resolution JPEG master for the editor and neutral export. The Rust file trim projects the ordered paper corners with a white outside colour and retains the reference file path's minimum 3000-pixel long edge and standard quality-95 encoding. The resulting enhanced master is encoded once at quality 70 or 60 according to page area. The portable curved edit and already-composed outputs retain their selected geometry. Scan keeping records crop coordinates, trim and master dimensions, and output quality. On 100 archived pages with reference geometry and source pixels, the Rust trim wrote 99 JPEGs byte for byte. The remaining page had six levels of summed absolute error per RGB channel across 6,672,000 pixels. This measures the trim stage; independently selected corners and learned deformation affect the finished page.

## All nine scanner presets and output encoding

The portable Android editor exposes Original, Lighten, Color Boost, Pro Scan, Remove Shadows, B&W, Eco, Grayscale and Invert. The camera thumbnail, editor and full-resolution export use the filter's stored ID. IDs 5 and 8 now call the Rust adaptive ink and Eco implementations. On five full-size reference crops from three documents, each of Lighten, classic Color Boost, Grayscale, B&W, Remove Shadows and Eco matched all 33,120,000 RGB pixels (Remove Shadows as it was then: PdfCraft's own Remove Shadows has since replaced it, and its white point changed in #1114). Two original runs repeated the same inputs. The Invert channel complement also matched execution of the original ARM64 pixel loop on those crops. A separate ARM64 comparison started from 100 neutral page trims, covering 617,642,568 pixels for each preset. Original, Lighten, classic Color Boost, Grayscale, B&W, Invert and Eco matched the complete RGB buffers on all 100 pages. Eco retains the reference mask calculation at the right edge. The earlier Java comparisons measure agreement with the prior portable implementation.

The public Remove Shadows classifier matched 95 of 100 archived decisions, including 34 of 37 held-out views. The optional local-weight evaluator runs all 35 operations and matched all 100 reference decisions. Original weights are excluded from release artifacts. The original class-4 pointer path returns a negative status and leaves the caller’s full-resolution pixels untouched. Five photographed pages confirmed that behaviour. After correcting this case, the public filter matched the complete RGB buffers on 95 of 100 pages. The five remaining differences were scene selections. Pro Scan uses the independently fitted tone model. Lossless original outputs before the final deformation provide 100 pixel-aligned controls, plus two checks of the Arabic paper. On the 37 held-out views the updated response reduced direct RGB error from 9.255 to 9.108, ink error from 24.491 to 23.067, and ink-edge gradient error from 17.080 to 16.178. Registered final RGB error is 9.03 levels out of 255, and the Arabic text-detail crop has better ink and colour error but increased overall RGB error (3.62 to 4.10). The faster Color Boost path keeps near-white paper and black endpoints when the correction stays close. On 37 held-out full-resolution photos it reduced mean RGB error from 12.360 to 11.419 and dark-ink error from 16.894 to 15.828 versus selecting the classic filter. It improved 25 of those pages. Across all 100 controls no fast output matched the entire reference image.

Public saved JPEGs now use the Rust document quantizer, white run handling, integer transform, coefficient search and page-specific Huffman tables. The standard trim, batch and reduced-size profiles use standard quantizers and Huffman tables. Given the identical post-filter pixels the saved encoder reproduced original editor JPEG bytes for 100 page IDs, including 103 distinct master byte streams. Four additional size/quality controls included odd dimensions. The standard profile matched libjpeg-turbo on 35 synthetic size/quality combinations. The PDF placement and size policy still run in the existing Android exporter.

Curved crop is available in Crop options in the portable editor. It measures text-line bow and applies a guarded correction on request. Both preview and master use the same grid. The photo boundary, paper margins and manual corners are retained. Sparse or flat pages use the planar result. Book splitting, sensor focus and shutter timing have their own controls and evidence.


## Portable scanner in PdfCraft 0.0.48-beta (48012)

Pro Scan now uses a Rust photometric model fitted to rendered image pairs. The runtime uses local paper colour and contrast and eight fitted response surfaces. The 100 public evaluation photographs comprise 56 fitting, seven tuning and 37 held-out views, grouped by physical document. On the held-out views the previous filter and new Rust model scored 14.61 and 9.03 mean absolute RGB error against the reference after local alignment (0–255). Dark ink scored 37.80 and 23.99. One manuscript group had higher ink error with the new filter. These comparisons isolate the filter by starting with the same rectified input. The original uses multiple learned fields and can change geometry before and after enhancement. Its 100 exact outputs from the separate local comparison build are a different experiment.

Color Boost's portable classic path is also Rust. It reproduced 33,120,000 decoded reference pixels across five full-resolution controls for selector 17 and the previous Java output on 37 held-out thumbnails. The fast graph-based selector −11 is a separate path. For automatic geometric correction we replayed UVDoc using the production RTen runtime. For 37 held-out views, average SSIM against the reference prewarp was 0.620 with the existing geometry and 0.559 with a forced UVDoc warp. Guarding by text straightness made little difference to SSIM and raised mean absolute error. Single-page Pro Scan therefore retains its existing crop. Book review offers its independently measured line fit.

The portable foreground-sheet selector runs in Rust on the still and live scanner paths. The Android adapter samples the projective tile. On the two saved Samsung overlap photographs at the gallery's 350-pixel proposal size, overlap with the manually marked upper sheet rose from 0.499 and 0.488 to 0.960 and 0.958. At the 960-pixel viewfinder sample the results were 0.959 and 0.962. At 900 pixels the first reached 0.889. The foreground check left all 300 control proposals or misses unchanged across 100 images at three sizes. These were host replays. The existing **Check overlapping sheets** setting controls this step.

Portable Book review detects an outer rectangle and binding, uses the reviewed leaf corners at export, and checks a fit to text lines before applying a dense warp at full resolution. A missing outer contour needs a strong binding in a landscape frame. The user can move all six handles. **Book gutter**, **Flatten from text lines** and the finger-removal option in ScanLab control portable processing. The scan log and kept Book page record the geometric decision and number of filled fingers. Automatic Book capture compares samples in paper coordinates over the existing ten-observation history. On 100 existing evaluation images forced through Book mode, the new detector proposed a binding on 17. With the editable default included for the others, mean leaf overlap with the reference Book output was 0.476. The set contains single sheets. This measures agreement when Book is forced, rather than accuracy on actual book spreads. Live Book readiness and hand blocking on hardware still need a measurement.

Remove Shadows uses an independently fitted scene decision and a colour-preserving treatment for class 2. It selected the reference class on 27 of 37 held-out views (seven unseen documents), including 15 of 25 class-2 views. Only five reference output rasters were available. Three class-2 controls improved, and two held-out class-3 pages retained their prior output. Other held-out runtime decisions used reference labels reconstructed locally. The two classifiers and filters ship as authored source. Reference weights, device images and their pixel outputs stay outside the repository.


> **History note (2026-12-03, #1024):** from here to the end, this file describes the scanner as it stood in mid-November 2026, including the old Compose scanner that #898 deleted. Its tracking issue #286 was closed on 2026-11-30. The rules (sections 3, 5 and 9) still apply; the issue table, the code walk-through and "What is left" are history. The sections above this note are current.

State of the document scanner on 12 November 2026 (phone runs added 16 November), for whoever continues it. The plan, the
priorities and the rules are in the tracking issue, #286; this file says where the work stands,
what is left, and what was learned on the way. **Keep it current: a pull request that changes
the scanner's state changes this file in the same pull request.**

The owner's goal, in his order: very precise page edges and a flat, correctly proportioned page;
a one-tap filter that makes a photo look like a clean scan; high quality from capture to PDF.
The app is for his own use. He tests on his phone over a long period, with the testing options
and kept scans described below. **The scanner has run on the owner's phone since 13 November
2026** (Samsung SM-S928B, Galaxy S24 Ultra; 0.0.27 and 0.0.28-beta): what those runs showed is
in [section 1a](#1a-what-has-run-on-the-owners-phone). Everything else, and every number not
listed there, was measured on a desktop. A row below that says "not run on a phone" means that
change was made after the build he ran, or his logs have no line for it.

## Integrated camera and editor (24 November 2026)

The primary interaction reference is a commercial scanner app's offline session on the Samsung SM-S928B. Single opens Enhance with the page number, optional Crop, Compare and Retake. Batch keeps the live view after each shutter, offers a counted thumbnail and Modify, then opens a numbered grid on Complete. Retake preserves the page slot and its selected filter. The phone recordings and the user's document images stay local.

The Scan tab groups Single and Batch in a two-segment control above the mode strip. The shutter stays centered in both modes. The filter button can show a live rectified thumbnail and select the default treatment before starting a batch. A capture shows the page with its selected crop and filter, then moves down to the tray. The capture card can be switched off in scanner diagnostics. Its event records the crop, filter, live-preview switch and batch state. The drawable outline follows common camera motion immediately and interpolates corner corrections independently of the saved coordinates.

The S24 comparison of the earlier gallery correction gave a front-sheet intersection over union of 0.955 on the first exported page and 0.868 on the second. On two later S24 images the earlier build selected the backing sheet when the edges aligned. The learned scanner now checks a proposed sheet for a second paper edge, corroborating it with a shadow on the opposite side. It preserves the original tracking window and stores the selected foreground crop in the page recipe. The same source-built NDK library serves still images and the viewfinder. The sheet-check option controls this step.

On an API 35 ARM64 emulator the actual two-page PDF from the S24 images measured 0.953 and 0.969 intersection over union against manually marked foreground sheets. The previous saved phone PDFs measured 0.504 and 0.611 against the same markings. Thin strips of the backing sheet remain at some edges. Single reached Enhance 1/1 with Grayscale selected. Batch updated the counter after each shutter and opened a two-page grid on Complete. The revised viewfinder and shutter animation still await physical acceptance.

New scans open the Camera2 capture and editor activities in the PDF Craft package. Home, Tools, shared images and insert-from-scan use the same workspace. The Scans entry opens its local document library. The camera supports single sheets, batches, cards, text, books, whiteboards, slides and certificates. The editor includes borders, local OCR, filters, adjustments, per-page ink, signatures, gallery output, original page ZIPs and multipage PDF export. Existing Scan drafts still resume in their original editor. Scan testing records the integrated workspace switch as `scan_workspace`.

Rust drives live border retention, the seven-observation search region, the five-frame automatic shutter and the ten-frame book turn decision. Manual document capture also displays the retained corners. Only automatic mode issues a capture from a shutter decision. Android supplies the camera, display coordinates, inference buffers and UI. A desktop differential trace compared 10,560 document observations and 10,560 book observations with the source implementation, including missing pages, jitter, rearming and display sizes in both orientations. Every recorded shutter decision and every retained corner matched. The search region has separate coverage for history, camera turns and a missed detection.

The earlier CameraX candidate ran on the S24 Ultra and reached focused lock on tap. Its frame still moved on overlapping paper. On the SM-S928B, PDF Craft 0.0.48-beta (48012) at 7f9cdc57 reached focused lock, auto-captured without a shutter tap, kept the page slot and Pro Scan selection on Retake, and saved and reopened single and multipage PDFs. Five independent imported photographs retained byte-identical Pro Scan JPEGs in the PDF.

That field run exposed a bad still crop on overlapping paper and an isolated live corner correction. With the existing Scan Lab sheet check on, a still proposal that extends beyond the source and has very unequal opposite edges gets independent model observations in rotated windows. A recovered crop requires four-way corner agreement between the windows. The page recipe retains the recovered decision. If the observations disagree, the scanner keeps the full image and offers Review crop in Enhance and on the batch tile. Confirming or moving the handles clears the prompt. The gallery can resize a JPEG before detection. For a strongly tapered crop near a working-image boundary, it checks the archived upright JPEG as well. Manual crops and existing documents retain their stored coordinates. Diagnostics record `still_border_check`. The same option enables a short display transition when a single live corner changes position. Whole-page motion and shutter input still use the latest observation.

### CameraX drafts and scan testing

The SM-X730 showed a small landscape picture inside a portrait-shaped box. In portrait the outline could extend into the black space outside the image. The scanner now uses the camera preview's sensor-to-view transform for the outline and the same view for focus metering. Display rotation updates preview and analysis even when Android keeps the activity alive. Scan testing can choose a filled viewfinder or a fitted whole frame. Capture diagnostics and kept-page camera metadata record the choice.

The reference camera on SM-S928B opened the processed page directly after a Single capture. Crop and Retake were available from that preview. Batch kept the camera open, showed a count and a Modify thumbnail, and completed into an ordered document. Retaking page three in a three-page batch left three pages. On the tablet's different reference version, Single opened Crop first. PDF Craft follows the observed phone flow with quick camera review enabled. Turning it off in Scan testing restores the existing crop-first Single flow and review bar. Import still opens crop first for a single image. The phone reference recordings are local. No content from the owner's papers belongs here.

## Document presets and import borders (24 November 2026)

The existing scan camera and image picker open the PDF Craft crop editor and Enhance filmstrip. New documents start with Clean scan. Clean scan, Pro Scan and Auto color appear at the start of the Enhance strip, including on narrow screens. A saved page retains its look, strength, brightness, contrast and detail when its session resumes. The selected tile opens adjustments. The ordinary PDF Craft looks and their stored IDs are still supported.

The scanner crate implements the color-and-line border candidate search, polygon inset, four pixel treatments and the adjustment curves. Scan Lab exposes the color-and-line detector, and kept scans record the selected detector and look. Auto uses the bundled document detector and full-size edge refinement for stills. The preview tracks seven observations and uses the camera frame's rotation. The app still owns capture timing, camera controls, navigation and recovery.

The Arabic crop editor anchors its accessibility handles and magnifier in absolute image coordinates. A right-to-left window still uses the physical left edge of the image as its x origin.

At original size, a neutral Pro Scan page keeps its rectified and enhanced JPEG on disk. PDF Craft embeds the selected JPEG stream directly in an A4 PDF, centered at its original aspect ratio. The Best size in the Save sheet and any Best variant prepared in the background reuse the same bytes. This avoids a second JPEG encode when a person saves from the actual screen. Explicit turns, markup and smaller size choices go through the page processor. A PDF containing mixed PDF Craft looks uses the existing document writer. Camera frames, filters and export have distinct checks. Exact JPEG parity for one path does not establish capture latency, book or ID workflows, sharing behavior or parity for every look.

In a nine-image timing run, reopening an existing master took a median of 1 millisecond. Physical shutter, autofocus and capture-to-screen latency remain unmeasured.

Multiple photos enter review in the order supplied by the picker or share intent. Thumbnail decoding and insertion are serialized. Edge searches and rendering can proceed independently after insertion. A 13-photo Android share reproduced the previous ordering fault.

### Reading fine print

The crop editor estimates the shorter dimension of the outlined paper from opposite edges in the EXIF-oriented source image. Below 700 source pixels the optional crop-resolution tip suggests a closer photo or the full-size original. This threshold prompts inspection. Font size, focus and motion also affect readability. Scan Lab persists `crop_resolution_hint`. The crop log and kept-page crop record include `source_short_side_px`.

On 30 public SmartDoc images the bundled detector with refinement and the second look enabled found 30 pages. Median polygon IoU was 0.9766 and mean IoU was 0.9731. On 12 SmartDoc-QA photos from four documents, the host page pipeline at Best quality and a commercial scanner app's ordinary colour PDF exports were compared against the supplied English transcriptions. Tesseract 5.5.1 used the same upright orientation and 2,000-pixel long side. Word edits across 4,908 reference words were 1,031 for Clean scan, 1,076 for the commercial export and 1,192 for the previous private Pro Scan path. Clean scan had 98 edits on the four frontal images compared with 95 for the commercial app, 572 versus 576 with defocus and 361 versus 405 with shadow and motion. Native looks shared their crop. Commercial exports used the original application's crop.

For SmartDoc datasheet001 frame 29, eleven corresponding lines were compared with the digital page after geometric registration. Tesseract single-line OCR made 160 character edits for Auto color, 173 for the old Pro Scan PDF, 174 for the commercial app's colour export and 175 for Clean scan, in 264 letters and digits. Stronger sharpening increased the error. On the separate full-resolution Nexus photograph of the same sheet, Clean scan made one character edit on those lines. The digital master was used only for scoring. These host measurements concern printed Latin text and provide no Arabic handwriting or physical-camera latency result.

Sources include Burie et al., ICDAR 2015, and Nayef et al., CBDAR 2015. [SmartDoc frames and model photographs](https://github.com/jchazalon/smartdoc15-ch1-dataset/releases/tag/v2.0.0) · [SmartDoc-QA dataset](https://sites.google.com/site/smartdocqa/home)

## 1. Where each issue stands

| Issue | What | State | Merged in | What is left |
|---|---|---|---|---|
| #287 | `pdfcraft-scan` crate, one pass from photo to page | Done, closed | #331, #346 | |
| #288 | Measuring: harness, drawn pages, test set | Done in code | #346, #367, #382, #386, #394, #404, #414, #434 | The SmartDoc 2015 script is in (#414) but has never been run on the real dataset; the owner's own test set. On a kept-scans export, `scan-eval` leaves out merged pages, book halves, discarded scans and pages whose corners nobody checked (`"checked": true` in the page file), and counts them in its report (#425, fixed in #434). See [ANDROID_SCAN_MEASURING.md](ANDROID_SCAN_MEASURING.md) |
| #289 | Model files: pinned, loaded, exported, copied again when changed, packs ready, tensor helpers | Done | #360, #365, #370, #403, #410, #415 | Nothing. All three models stay in the app by the owner's choice; `docs/ANDROID_SCAN_MODELS.md` says how to make one a download |
| #290 | Page found by a network | Core done | #360 | Figures on the owner's set; phone time. Known: wrong and accepted on 2 of the 10 reference photos, nothing found on 2 |
| #290 | The second look: the line detector asked too when the network finds nothing, or an unsure page with at most two sides on edges. On the owner's photos (on a computer): on 2026-11-20 the line detector found 2 of the 3 pages the network missed (Detect again); on 2026-11-19's pile it found the top sheet where the network found nothing on one photo and cut across sheets on another, and three of four corners on a third. Nothing changes on the single-page photos | Done in code, not run on a phone | this PR | Native `ScanFindOptions.second_look` (default false) with `second_look_wanted` and `second_look_takes` in the scan crate; testing option `secondLook` (`second_look`, on). Log `second_look`, `network_sides`, `lines_sides` on `photo`. Its time on a phone (the line detector took 287–555 ms in Detect again on 2026-11-20), and how often it takes a wrong page, are for the owner's next scans |
| #782 | The sheet check: the network's four corners must be able to be one rectangular sheet seen by a camera (`aspect::sheet_fit`: the perspective formula's two sides in space, at the likeliest focal length; a slanted page fits, corners from two sheets do not). Over 7 degrees the four are refused, each map's next two surest places tried (`detect::read_sheet`), then the turned looks, then nothing found; the second look's line page is held to the same measure, and so is the live outline. On the owner's pile of 2026-11-19 (12 photos, on a computer, through `find_in` with the app's options): 7 single pages unchanged to the pixel; 3 outlines across sheets (two the network's, one the line detector's, a corner 18 to 34 % of the diagonal off) are now "nothing found"; 2 line-detector pages kept. No photo gained a right page: on these the network does not mark the top sheet's hidden corner at all, so there is nothing better to choose. Drawn gate unchanged (0 of 40 photos differ) | Done in code, not run on a phone | this PR | Native `ScanFindOptions.sheet_check` (default true), `CornerRule`, `scan_detect_frame_by`; testing option `sheetCheck` (`sheet_check`, on). Log `corner_pick`, `shapes_refused`, `skew` on `photo`. The check refuses what cannot be a sheet, not everything that is none: of made-up mixes of two sheets' corners about four in ten were refused, the rest pass for a sheet seen steeply (the owner's three measured 11.5 to 13.9 and were all refused). Simulated honest shots with the detector's corner error: under 1 % refused with a main camera up to 65 degrees of lean, about 2 % with an ultra-wide one, 2 to 4 % at 3× to 5× with large corner error (simulation, not photos). Left: a pile's top sheet is still not found (3 of its corners are, surely: completing the fourth from edges is untried); the 7 degrees rest on one pile; a photo cropped before it is scanned has its centre elsewhere and reads more skewed; a quad with a corner on the border is not judged; no rule for narrow quads was added (no measured error; long receipts pass); the live quad is not reused for the still (item 3 of #782) |
| #291 | Edges refined at full size | Core done | #356, #291 PR | Corners off the photo (up to 15%) checked on drawn pages only; the owner's set; phone time |
| #292 | Crop screen: magnifier, side handles, snap, rotate | Done in code, not run on a phone | #381, #400 | Rotate is on the scan screen (#387, with #339's turns in `ScanSession` 2); the crop screen itself has no Rotate button, so the issue's bottom-row Rotate is not built. All of it on a phone (`docs/ANDROID_SCAN_CROP.md`) |
| #293 | True proportions, paper sizes | Core done | #353 | The focal length from the in-app camera (#294, section 7 there) |
| #294 | In-app camera (CameraX) | Done in code, not run on a phone | #390; #398, #405, #407, #408 and #413 build on it | Everything on the owner's phone (`ANDROID_SCAN_CAMERA.md`); the focal length from the camera's calibration for #293 |
| #295 | Live page outline, hints | Portable Camera2 model tested on an ARM64 image replay. See Single and Batch document framing above. | #398, #405 | Detection rate, lag, flicker, heat and the hint thresholds on the phone; using the live outline when the still's detection fails (section 6 of the issue; `preview_quad` is recorded first so the gain can be judged). See `ANDROID_SCAN_LIVE.md` |
| #295 | Live outline: turned looks. The owner's log of 2026-11-19: the outline was there on 4 of 12 shots, and the still search found five of the pages only at a turn (30°, −30°, 60°, −90°). On 640 px frames made from his 12 photos on the Mac, the look as it is found the page on 3, the turns on 11 | Done in code, not run on a phone | this PR | Native `scan_detect_frame_at` (the frame's look turned by 0, ±30, ±60, ±90; others refused); the app's `ScanLiveLooks` takes the next turn on each frame while nothing is found, keeps the one that found the page and holds it two frames once lost. Testing option `liveTurned` (`live_turned`, on). Log `angle` on `live_frame`, `found_turned` on `live_summary`. Kept page file: the option (in `options`). Not checked: on the phone, how many frames it takes to find a slanted page, and whether auto-capture then fires |
| #296 | Auto-capture, blur check | Done in code except the retake prompt, not run on a phone | #389, #407 | The retake prompt for blurred photos, left out on purpose: `scan_sharpness` does not detect motion blur and its threshold is from drawn pages, so real photos' recorded scores must set it first. Timings, thresholds and the issue's acceptance items on the phone (`docs/ANDROID_SCAN_CAPTURE.md`) |
| #549 | Every page's flattening decision kept. The owner's log of 2026-11-20, 0.0.45-beta (45012): after a new look on all 12 pages of a reopened scan, 8 of them were flattened again (`flatten_reused` false, flattening 0.4–1.0 s each, about 5 s in all) and the other 4, the last previews kept, were not; Share then waited 6.8 s for 10 pages. A decision is a small grid, but only the last four previews' were kept | Done in code, not run on a phone | this PR | Native `ScanPageRequest.flatten_keep_all` (default false): up to 64 decisions kept by photo, corners and flattening choices until the scan ends; a memory trim drops only the previews' pages. Testing option `flattenKeepAll` (`flatten_keep_all`, on). How much Share and Save then wait is for the owner's phone |
| #296 | Auto-capture eased. The owner's log of 2026-11-20, 0.0.45-beta (45012): auto-capture was on for 11 photos and took none; it armed once, for 0.17 s. At the shutter the advice was Hold still 5 times, More light twice, Point twice, Hold flatter and Fit once each. His room's frames that found the page sat at a mean luma of 45–72 (More light under 55), and 14 of those 93 logged frames were under the 0.6 the steady test counts as sure | Done in code, not run on a phone | this PR | Testing option `autoEased` (`auto_eased`, on): sure from 0.5, More light under 40. Log `live_hints` (each advice's time, Ready held back by the phone moving, the steady test's corner moves), to set the move limit (1.2 % of the diagonal) and the gyroscope's 0.08 rad/s, which this log could not judge |
| #297 | Multi-frame merge | Done in code, **off by default** (#426), not run on a phone | #389, #408, #431 | The setting is Off unless the person picks Auto or Always: a merged page enters the scan already cropped by the detector, with its photos deleted, so Crop cannot widen it (reason in `docs/ANDROID_SCAN_MERGE.md`). Left: keep the reference photo as the page and merge when the page is made, then decide the default on the owner's phone; noise, recognition and time per page on the phone. The experimental glare mode is left out |
| #298 | Auto look, part 1 | Core done | #346, #423, #473 | Phone time. The paper White / Keep control is in since #423. A grainy page's paper is drawn white (#473, for #466): measured on dimmed copies of the owner's photos only, no real dim-light photo yet (`ANDROID_SCAN_AUTO_LOOK.md`) |
| #299 | Auto look, part 2 | Done in code, not run on a phone | #373, #391, #421, #435, #437, #451 | Document types and their chip (#391); each kind's own tone, gentle sharpening inside the photo mask, the Flatten/Grayscale suggestion chips and the recognition-error check (#421). The book page's gutter rule is strict and the page measurements are kept with the straightened page (#435, for #427); barcodes, stamps and soft print are no longer taken for photographs (#437). One curved side no longer makes a Book page: it needs the gutter, two opposite curved sides or book mode, and a curved side suggests Flatten whatever the kind (#442, fixed in #451; testing option `strictBook`). All checked on drawn pages only. Left: the default sharpening is 0.13 point worse in character error rate on drawn pages, so whether it stays at 30 is the owner's call; the acceptance items on his photos (reference pairs, per-kind figures, halo crops, the confusion table from his kept scans) |
| #300 | Black and white, 1 bit | Core done | #359 | Speckle on textured grey fills; photographs wider than a quarter of the page are not dithered; 0.85 s for 12 megapixels on a desktop |
| #301 | Filter screen | Done in code, not run on a phone | #376, #380, #416, #423, #432 | Preview speed and sharpness, and save timings, on the phone. The strength slider in Clean scan with document types on was fixed in #432 (#424) |
| #302 | Flatten curved pages | Switch per page; automatic mode (on by default since #466), its quality guard and border trim as testing options | #365, #385, #417, #436 | The guard keeps a flattened page only when at least 8 lines were followed on both pages (#436), or at least 4 when it reads half or less; it measures with the light evened out, and does not give a whole photo to the network (#466). On the owner's ten photos with the app's own corners the automatic mode flattens five pages, four clearly closer to the reference and none clearly worse (`ANDROID_SCAN_FLATTEN.md`). Left: phone timings |
| #303 | Book mode | Parts A and B done in code, not run on a phone | #393, #413, #419 | Phone checks: 10 spreads in both orders; for part B, how many pages the network's guard rejects get flattened from their lines, and the time per page; `even_edges` only if photos show a gutter band (`ANDROID_SCAN_BOOK.md`, `ANDROID_SCAN_FLATTEN_LINES.md`) |
| #304 | "Max quality" (DocRes) | Feasibility in progress | #402, #420, #433 | The phone gate: time the DocRes file on the owner's phone with the testing option from #420 and share the log. That option (`scan_time_model`) reads only files inside the app's own folder, as every other scan call does (#429, fixed in #433). The authors' weights carry no licence, so nothing is bundled (`ANDROID_SCAN_MAX_QUALITY.md`) |
| #305, #306 | Research: moiré; fingers, glare | Detection only, reported in kept scans | #395, #397, #418 | Nothing acts on the reports: no page changes. The finger search was set on the owner's ten reference photos (it finds their three fingers and nothing else; #466) and `fill_fingers` removes them, but the app does not call it yet. Real moiré, glare and stains, and the cost on a 12 MP photo, are not measured (`ANDROID_SCAN_MOIRE.md`, `ANDROID_SCAN_DEFECTS.md`) |
| #307 | ML Kit as a second engine | **Dropped** | | The owner decided on 12 November 2026: nothing from Google in the app or in the scanner's work, so the app keeps no proprietary dependency and stays buildable by F-Droid. Do not add ML Kit or compare against Google's scanner |
| #424 | Strength slider in Clean scan with document types on | Fixed in code, not run on a phone | #432 | The slider's strength now wins over the document type's, the slider starts from the type's, and the sharpening option scales the type's. Testing option `pageStrength` (off is the old rule). How it looks on the owner's photos and phone |
| #444 | A page whose outline was not found was measured for its kind with the table in it | Fixed in code, not run on a phone | #450 | Until it is cropped, such a page is a Document at the look's own strength, and `kind_source` / `document_type_source` say `no_outline`. Testing option `unfoundDocument` (off is the old rule). Not done: the scan screen does not say that the page's edges were not found; a restored session counts a book half of such a photo as measured. Checked with unit tests only, not on the owner's photos or phone |
| #455, #457 | Screens one job each, in the order camera, adjust borders, enhance, document; first the camera: modes (One page, Many pages, Book), an icon top bar, Import / shutter / last page always in place, grid, zoom, permission page | Camera (#457) done in code, not run on a phone; #458, #459, #460 to come, #461 waits on the owner | #469 | Testing option `cameraBar` ("Camera modes, icon bar and zoom"; off is the old bars). Log `camera_mode`, `camera_zoom`, `camera_grid`, and `mode`/`zoom`/`grid` on each `camera` line; the kept page file's `capture` has the same. Until #458 lands, One page closes the camera after one photo and shows today's scan screen; the last page's thumbnail opens that screen too. The Book chip on the scan screen stays until #459 replaces that screen. Not checked: that the outline follows the page while zoomed, the layouts in the seven languages on a real screen, TalkBack |
| #458 | Adjust borders straight after a photo in One page (and after an import of one photo), with Retake, Rotate left/right, Whole photo ⇄ Auto and Next | Done in code, not run on a phone | #478 | Testing option `steps` ("Scan screens in steps"; off is today's single scan screen). Next waits until the outline search has answered, so the search cannot overwrite corners already moved; "No page found" is said on the screen. Back right after the photo asks before dropping it and goes back to the camera. Until #459 lands, Next shows the page on today's scan screen. Not checked: on a phone, TalkBack, dragging corners while the view is turned a quarter |
| #459 | Enhance: the page takes the screen, looks strip under it, sliders sheet, a bar of five icons; "Light text" is now "Black and white" | Done in code, not run on a phone | #482 | Behind `steps`. The name row, the pages strip and Result/Photo are hidden on it; Add page and Rename sit in More until the document screen (#460) takes them; Save PDF stays at the top until then. "Auto color" keeps its name until the owner decides (#459). The Book chip is gone from this screen (Book is the camera's mode, #457). Not checked: on a phone, the swipe against pinch and hold, TalkBack |
| #493 | Enhance: nothing over the page, no question the automatic look already answered, look names whole | Done in code, not run on a phone | #500 | Behind `steps`. "Turned upright", the automatic look's chips, the suggestion and the compare hint are one line between the page and the looks strip (44 dp kept, scrolls sideways); only "Preparing…" and ‹ › stay on the page. Suggestions use one rule on both screens: no Flatten page with `flattenAuto` on, no Grayscale with `autoLook` on, so `suggestion_taken` cannot log flattening while `flatten_auto=true`. A look tile is as wide as its name's longest word. Screenshot `enhance_notes_de/fr_320x640` (worst case). No new option, log field or page-file field. Not checked: on a phone, the 320 dp layout with real previews |
| #460 | Document screen: the pages in a grid (two across on a phone), tap opens Enhance, hold and drag moves a page, hold selects; Rotate and Delete for the selected pages; Add page, Import, Share and Save PDF at the bottom | Done in code, not run on a phone | #484 | Behind `steps`. Camera Done (Many pages, Book), Close with pages, an import of several photos, and Enhance's Done and Back all lead to it; its Back asks before the scan goes (#456). Share makes the same PDF and opens the share sheet without saving to Downloads; the scan stays open. Delete asks first. TalkBack: "Move earlier" / "Move later" on each page. A shared scan is not kept for testing (only saved ones are). Not checked: dragging on a phone, TalkBack, a wide screen |
| #470 | Save to gallery on the document screen: the selected pages (selection bar) or all of them (⋮), each made as in the PDF, into Pictures/PdfCraft through MediaStore | Done in code, not run on a phone | #487 | No permission and no new dependency (MediaStore with `RELATIVE_PATH` and `IS_PENDING`; minimum Android 10). Named "<scan name> - <page>.jpg" (`.png` when the engine makes the page as PNG). A page that fails is named in the message; the others stay saved. The multi-page turn rule (#339) runs only on Save PDF, so a page it would turn is saved to the gallery as shown. `saveToPictures` now hides a picture until it is written and removes a half-written one, which also covers exported page images. Not checked: the gallery album on a phone |
| #462 | Screen pictures of Adjust borders, Enhance and the document screen in `ScanScreenshotsTest` (the real `ScanScreen` on three drawn pages), light and dark, en/ar/fr/de | Done in code (test only) | #488 | No app change. The engine does not run in a JVM test, so "Show pages as they will be saved" is off for these pictures (docs/ANDROID_SCREENSHOTS.md). German Enhance shows look names that wrap or are cut ("Graustufe n", "Automatische Fa...") in the look strip |
| #461 | Recent scans: the last 10 scans saved keep their photos and page settings so they can be opened again on the document screen and saved again (owner chose this on 2026-11-13). Tools ▸ Recent scans; Settings ▸ Scanner has the switch and Delete recent scans | Done in code, not run on a phone | #490 | Testing option `recentScans` (key `recent`, on). Stored in the app's files folder (`scan-recent/<id>/`: `scan.txt` in the ScanSession format, `saved.txt`, the photos), so it is private to the app; the app's backup is off (`allowBackup=false`), so the photos are not copied off the phone by Android's backup. Opening copies the photos, so a scan opened and discarded stays as saved. Saving again writes a new PDF (the earlier PDF is not replaced) and updates the entry. Pages added to an open document are not kept. Log `recent_keep`, `recent_open`, `recent_delete`; page file `from_recent`. Not checked: space and speed with 10 real scans on a phone, and a scan opened after the app was killed (it is then kept as a new entry) |
| #513 | A saved scan edited from its PDF: a tap on a page in the viewer shows it alone with Edit; Edit opens the kept scan on that page in Enhance; "Save to this PDF" replaces the changed pages in the same file | Done in code, not run on a phone | this PR | Testing option `editFromViewer` (key `edit_viewer`, on). Save PDF writes the kept scan's id as the custom document property `PdfCraftScan` (in /Info, and in XMP when the file has it), so the link survives a rename or a move; the kept scan gets `link.txt` (the file's address and page count). Only an id of the store's own form is followed. Done uses `page_replace` for the pages that changed (comments, links and fields on them stay), `page_insert_file` for pages added (at the end) and `page_delete` for pages removed (from the end), then saves into the original; a file that can't be written gets the usual read-only notice with Save a copy. A look-only change keeps comments without asking; new borders, a turn, a retake or a new order on pages with comments ask Keep / Remove. Refused with a message when the kept scan is gone or the PDF's page count differs from the scan's. With the option on, a tap on a scan's PDF no longer toggles the bars (Back or ✕ returns). Log `scan_link`, `viewer_edit_scan`, `viewer_edit_refused`, `scan_replace`, `scan_replace_comments`, `scan_replace_failed`; page file `edited_from_viewer`, `source`. "Edit as scan" (image menu ▸ More, and Edit on a scan whose kept photos are gone or whose pages changed) takes a page that is one image over at least 90 % of it (`image_save`) as the photo of a one-page scan with the whole image as its borders, look Original, the page's /Rotate as its turn (none: the upright check decides), and Done replaces that page; the screen says it starts from the saved image. Log `viewer_edit_scan` with `source=picture`, `viewer_edit_refused` `why=not_a_picture`. Since the new scanner (#890) Edit reopens the draft only while it has as many pages as the PDF (#973): otherwise (pages added or removed in the viewer since the scan was saved) it edits that page's picture instead, so no page that did not come from the scan is replaced or deleted; log `viewer_edit_draft_skipped` `why=pages_differ`, `draft_pages`, `pages`. Not checked: anything on a phone; a PDF opened in place (#467) and saved back by Done; TalkBack |
| #514 | Adjust borders pulls a held corner or side onto the paper's edges while it is dragged: caught from 20 dp, let go past 32 dp, a corner onto the meeting point of its two sides when both were found, a side at the photo's border slides along it, lines turn red with "That shape can't be a page." for a shape that can't be one; a pull snaps on release even after holding still | Done in code, not run on a phone | this PR | Testing option `snapWhileDragging` (key `snap_drag`, on) with testing values `pullCatchDp` (`catch_dp`, 4..96) and `pullReleaseDp` (`release_dp`, 4..160). Native `scan_catch_quad` keeps the photo's pyramid between moves (`scan_decode` once, then `scan_catch`), the latest request wins, `scan_release_catch` frees it when the screen goes. Measured: the Rust test catches a side 40 px off with a 60 px search and not with 15 px, and the second call decodes nothing. Not verified: how the pull feels on a phone, and the time per move on a real photo |
| #773 | Gentle snap on Adjust borders. The owner, 2026-11-20 (0.0.45-beta (45012)): the snap is a bit strong and hard to control. His log: on page 3 of a 10-page check the pull caught a handle 7 times and he pulled it free 3 times, then turned Snap off, and again on pages 6 to 10; handles were caught from up to 19.8 dp. With the pull every lift snapped again, so a handle pulled free jumped back | Done in code, not run on a phone | this PR | Testing option `gentleSnap` (`gentle_snap`, on): catch 12 dp, let go 20 dp (testing values `pull_catch`, `pull_release`; the old keys are not read), and a lift snaps only a handle on an edge. Log `snaps_free`, `gentle_snap`, `catch_dp`, `release_dp` on `crop`. Whether 12 and 20 feel right is for the owner's phone |
| #515 | Borders and looks for several pages in one pass: the document screen's selection gets Borders and Look; Borders opens Adjust borders on the chosen pages one after the other with "Page N of M", Previous/Next (Done on the last) and a sideways swipe on the photo away from the handles, each page keeping what was done to it; Look opens Enhance on the first chosen page and the look picked goes to the chosen pages only; ⋮ Select pages starts with every page ticked; an import of several photos offers "Check the borders of N pages" until used or dismissed; pages with markup are asked about once for the pass (Keep leaves them out) | Done in code, not run on a phone | this PR | Testing option `batchBorders` (key `batch`, on). Log `batch_open` (`what`, `pages`, `from`, `with_markup`), `batch_done` (`what`, `pages`, `shown`, `changed`, `ms`, `per_page_ms`, `how`), `batch_offer_dismissed`; each `crop` line `batch`, `batch_at`, `batch_pages`, `batch_go`; `look_chosen` `batch`. Kept page file: `borders_checked`, `batch`, and `crop.batch_visits`. Counted, not measured: eleven photos are Check, ten swipes or Next, the tick and the drags of one mended page, about fifteen taps. Not verified: the swipe's feel and the pass's speed on a phone |
| #516 | Every tool in reach: Enhance's bar is Borders, Markup, Rotate, Retake, More (Delete is an icon on the page's top bar and still asks first); Markup opens on the tool last used; the document screen's top bar has Select; its ⋮ has Select pages, Rename, Save pages to gallery, Extract text and Print, the last two before Save PDF (Sign, Lock and To Word stay in the viewer, the owner's choice); Home shows the last scans as a row, one tap to the document screen | Done in code, not run on a phone | this PR | Testing option `toolsInReach` (key `reach`, on). Log `tool_open` (`tool`, `from`: `bar`, `top`, `more`, `menu`, `selection`, `adjust`, `home`; `taps` from the document screen; `in_reach`), `extract_text` (`pages`, `available`, `skipped`, `pages_with_text`, `chars`, `ms`; never the words), `print` (`pages`, `bytes`, `ms`). Kept page file: nothing new. Desktop test `ScanReachTest` counts the taps to each tool. Not verified: the #462 pictures at 320 dp in the seven languages |
| #494 | The document screen's grid shows each page as made (cropped, straightened, turned, in its look, fingers removed, flattened), not the photo | Done in code, not run on a phone | #499 | Uses what `backgroundPages` already makes (off: the photo, as before). A tile reads the kept 1280 px result at its size, on screen only, with a 24 MB cache; the photo with the waiting / working mark until it is made; "Preparing pages: n of m" and the queue start on the document screen too. Recent scans show the first page as made (`cover.jpg`) when it was made at Save. Log `doc_shown` (`pages`, `made`, `waiting`). Page file: nothing new. Not checked: on a phone, memory and scrolling with 100 pages |
| #445 | Scan log: crop lines counted pages from 0; a failed model timing gave no reason | Fixed in code | #464 | `crop`, `crop_snap` and `crop_detect` now carry `index` from 1. A failed timing writes `model_timing_failed` with `reason`, `stage`, `ms` and `native_ms` (new native call `scan_time_model_outcome`). Not run on a phone |
| #443 | Auto-detect on the crop screen says nothing when it finds nothing | Fixed in code, not run on a phone | #449 | A line under the photo (read by TalkBack) says when nothing was found; a search that already found nothing on the photo, at import or on the screen, is not made again: the next press tries the line detector, then presses only say the photo was already searched. Testing option `cropDetectNote` (off is the old behaviour). Log: `finder`, `other`, `skipped`, `note` on `crop_detect`; `detects_other`, `detects_skipped` in `crop`. How often the line detector finds what the network missed, on the owner's photos (`ANDROID_SCAN_CROP.md`) |
| #465 | Every page of a scan made in the background | Done in code, not run on a phone | #471 | A queue makes every page as it joins, the page on screen first; the strip shows results with a mark while waiting and "Preparing pages: n of m"; a page opened again shows at once; Apply to all carries the document type and Flatten page; Save keeps each page's shown turn and document type. Testing option `backgroundPages` (off is the old screen). Log `page_ready`, `scan_ready`, `preview_kept`; kept scan `made_before_shown`, `shown_kept`. Left: time and memory with nine 12 MP pages on the phone, and whether two pages at once is worth it; checked with unit tests only (`ANDROID_SCAN_PREVIEW.md`) |
| #456 | Back on the scan screen threw the whole scan away without asking; Delete had no way back | Fixed in code, not run on a phone | this PR | With pages, the back arrow and Android's Back ask "Discard this scan?" ("N pages will be deleted"; Keep scanning is the safe answer, and tapping outside keeps the scan); with none they leave at once. Delete asks "Delete page N?" and the photo is deleted only on Delete (the issue's other choice, Undo, was not taken: asking needs no photo kept on the side). Testing option `askDiscard` (off is the old behaviour), log lines `discard` and `page_delete`, kept-scan field `discard`. Checked with unit tests only (the rule, the option, the log fields and the page file); the dialogs have not been seen on a screen |
| #466 | One automatic look that decides every page with no taps | App part done in code, fingers and the flattening decision **on**, not run on a phone | this PR | Clean scan is first in the strip; Grayscale for a receipt is applied with "Grayscale · Undo" (`autoLook`, on); fingers at the page's edge are removed after Clean scan at strength ≥40 with "Finger removed · Undo", and "A finger hid some print. Retake to get it back." when print was under it (`removeFingers`, on; engine #472); flattening is decided by #302's guarded check with "Flattened · Undo" through `flattenAuto` (on since #475; new preference key `flatten_auto_on`); every page via #465. Log `auto_decisions`, `auto_applied`, `auto_undone`, finger fields on `page` and `preview`; page file `auto_decisions`. **It does not do yet: moiré, glare, stains (only reported, #305, #306), low light (#473), deblurring, learned enhancement (#304).** See `ANDROID_SCAN_AUTOMATIC_LOOK.md` |
| #495 | Markup on a scan page: Erase (paints the paper around what it rubs), Pen, Highlighter, Text; Undo, Redo, Clear markup | Done in code, not run on a phone | #501 | Enhance ▸ More ▸ Markup and Clear markup, behind testing option `markup` (key `markup`, on). Marks are data (`ScanPage.marks`, the session's `marks` line, so Recent scans keep them) drawn by the engine after the look and the finger step (`scan/src/markup.rs`), in the preview, the queue, Save PDF, Share and the gallery; they turn with the page; new borders or a change of flattening ask "Remove this page's markup?" first. In the PDF they are part of the page's picture. Log `markup_open`, `markup_done`, `markup_clear`, `markup_ask`, `markup_kept`, `marks`/`erased_share` on `page` and `preview`; page file `marks` (counts only). The eraser's fill was checked on drawn pages only (within 4 grey levels of the clean tinted paper). Not checked: anything on a phone, the S Pen, real stains and fingers, the time on a 12 MP page. See `ANDROID_SCAN_MARKUP.md` |
| #503 | Markup colours: "More colors" (the viewer's palettes, custom colour, recent colours: one store with the viewer's pen), an eyedropper that reads the made page, and Erase's fills "Paper around it", "Color" and "Follow the edges" | Done in code, not run on a phone | #510 | Testing options `markupColours` (key `markup_colours`, on: the sheet, the eyedropper and the Color fill) and `markupEdge` (key `markup_edge`, on: the edge fill, while it is judged). The eyedropper averages a disc of about a 250th of the page's longer side under a loupe; its colour joins the recent ones. Erase's hint now says what each fill does. New stroke tools `erase_colour` (session letter `c`) and `erase_edge` (`g`); a build from before #503 leaves those strokes out and keeps the others. On a black-and-white page Color is black or paper only. Measured on drawn pages (`tests_markup.rs`): on paper shaded across a band, the edge fill is 5 levels off the clean page at worst, the paper fill 38; on the tinted page, the edge fill is 5 off. The log and page-file fields first listed here (`markup_done`'s colour and fill counts, the page file's `marks` keys `erase_paper`, `erase_colour`, `erase_edge`, `custom_colours`, `eyedropper`) went with the old scanner (#898) and are not written any more (#957). Today the eraser's fills log one `markup_fill` event per painted run (`erase`, `erase_edge`, `erase_colour`, `erase_patch`, `ms`), and the kept page file records no fill counts. Patch-based fill (lines and texture) is #506, row below. Not checked: anything on a phone, the eyedropper and loupe by hand, the edge fill on real photos, its time on a 12 MP page. See `ANDROID_SCAN_MARKUP.md` |
| #520 | Markup's ink: the engine draws the page only for the strokes up to the last paper or edge fill, so pen, highlighter and Color strokes are drawn on the screen (with the engine's own widths) and Undo, Redo and Clear show in the next frame; every sample the pen sends between frames is used; the live stroke grows in one array; a ring shows the eraser's size; "Remove marks" beside Erase takes back the person's own pen, highlighter and Color strokes it rubs over (one Undo step); with the viewer's "Pen only" on, a finger moves the page | Done in code, not run on a phone | this PR | Testing option `markupInk` (key `ink`, on). Log `markup_stroke` (`tool`, `samples`, `ms`, `rate_hz`, `stylus`, `path`, `frames_over_16ms`); `markup_done` gets `ink`, `engine_draws`, `engine_ms_max`, `undo_ms_max`, `marks_removed`, `frames_over_16ms`, `samples`, `ink_strokes`. Kept page file: `marks.marks_removed`. Follow-up PR: the engine makes the page once without strokes and the paper fills are drawn on it alone (native `scan_markup_draw`, a patch sent back, a cancel token, one at a time off the preview thread, the latest winning); the pen takes each historical sample's own pressure and gets the viewer's predicted tail; a slider sets each tool's size (Text keeps three). Log adds `patches`, `patch_ms_max`, `front_strokes`, and `path`/`width` on `markup_stroke`. Rust tests: the patch laid in is the preview made with the marks pixel for pixel (colour, grey, black and white), and the engine's pen is the screen's width within a pixel. Not verified: anything on a phone (latency against the viewer's Draw, a five-second scribble's frame times) Since #128 low-latency ink is removed: Markup draws every stroke in the normal frame, and `front_strokes` and `path` are gone from the log. |
| #528 | A page made ahead of Save is made once and stored at every size (Best quality, Balanced, Small, Smallest), so a size picked on the sheet finds every page ready and Save only writes the PDF; the sheet's estimate is the pages' own sizes added up once every page is stored, else the first page times the pages as before | Done in code, not run on a phone | this PR | Testing option `sizesAhead` ("Pages ready at every size before Save", key `sizes_ahead`, on; needs `fullPagesAhead` and `autoEncode`; off: made ahead at the remembered size only, as #505). Native `scan_process_page_sizes` makes the page once and stores it at each size beside the first (`<name>-<size>.<ext>`). Log: `size_options` gets `reused` (the first page's stored sizes, no making); `size_pick` gets `estimate_whole`; `saved` and `share` get `sizes_ahead`, `pages_made_ahead`, `pages_stored_ahead`, `make_ms`. Kept page file: `stored_from_made`. Not measured: the cache space four sizes take and the time the pass spends on the three extra encodings, on a phone |
| #531 | Markup's Back keeps the marks: the top bar's arrow and Android's Back gesture leave Markup as Done does (the owner's choice); Undo and Clear take marks away | Done in code, not run on a phone | this PR | Testing option: none new (under `markup`). Log: `markup_done` gets `left_by` (`done`, `back`, `gesture`) and `discarded` (marks made in the session and not kept). Kept page file: nothing new. Desktop test `ScanMarkupLeaveTest`. Not verified: on a phone |
| #549 | A page takes 2 s at full size on the owner's phone (1.2 s as a preview): first step, every part of the look's time named in the log, so the rest is chosen by measurement | Part 1 in code, not run on a phone | #551 | Log: `look_kind_ms`, `look_whiteboard_ms`, `look_fingers_ms`, `look_markup_ms`, `look_rest_ms` beside the #446 parts on `page` and `preview`; the parts and the rest add up to `look_ms`. Testing option and kept page file: nothing new in this part (log only). Still to do on #549: keep the preview's flattening decision at full size, skip flattening on flat pages, two pages at once (each with its testing option), then figures from the owner's log |
| #549 | Part 2: the page saved at full size takes its preview's flattening decision (the network's or the text lines' grid, or straightened by its corners) instead of running the network, its check and the lines again | Part 2 in code, not run on a phone | this PR | Testing option "Keep the preview's flattening decision for the saved page" (`flatten_reuse`, on). Log: `flatten_reuse`, `flatten_reused` on `page`, `flatten_reused` on `full_page_ready`. Page file: `result.flatten_reused`. Taken only from a preview still kept for the same photo, corners and flattening settings; the border trim is found again at full size. Still to do: skip flattening on flat pages, two pages at once |
| #549 | Part 3: in the automatic mode a page with four straight sides and lines of text already straight is left straightened by its corners, without the network, its check or the lines | Part 3 in code, not run on a phone | this PR | Testing option "Leave pages that are already flat unflattened" (`skip_flat`, on). Log: `skip_flat`, `flatten_skipped_flat`, `flatten_flat_ms` on `page` and `preview`. Page file: `result.flatten_skipped_flat`. Flat means under half a pixel (the guard's "already straight") on at least the guard's floor of lines. Still to do: two pages at once |
| #549 | Part 4: the background queue makes two pages at once on its own two threads, the page on screen still first | Part 4 in code, not run on a phone | this PR | Testing option "Make two pages at once in the background" (`parallel_pages`, on). Log: `parallel`, `most_at_once` on `scan_ready`. Page file: the option only (in `options`). Memory to watch on the phone: two photos decoded at once. Then: before and after figures from the owner's log |
| #549 | Part 5: Save PDF and Share make the pages not made ahead two at once, each lane taking the next page in the scan's order. From the owner's log of 2026-11-19: 7 of 12 pages were made at Save one after another, 1.8–3.3 s each, 19.9 s in all | Part 5 in code, not run on a phone | this PR | Testing option "Make two pages at once at Save" (`parallel_save`, on; off is one after another). Log: `save_lanes`, `save_most_at_once` on `saved` and `share`. Page file: the option only (in `options`). Save to gallery still makes its pages one at a time. Not measured: the time saved (the engine's straightening and looks already use several threads, so it is less than half), and memory with two full-size pages at once on the phone |
| #504 | Save PDF only writes the file: pages made at full size ahead of Save; text recognition only when asked | Done in code, not run on a phone | #509 | Testing option `fullPagesAhead` ("Make full-size pages before Save", key `full_ahead`, on; off is Save as before). Once a page's preview is ready (`backgroundPages`), and while no preview is being made and the camera is closed, the page is made by the exact native request Save would make and kept in `cache/scan-full` until the scan ends; any change to the page changes the request and it is made again. Save, Share and Save to gallery take those pages and make only the rest ("Finishing page n of m"). Settings ▸ Scanner ▸ "Make the text selectable" (text recognition) is **off** by default; on, Save reads page by page and the dialog's Skip saves without the pages not read yet. Cancel while pages are made says it saves nothing and the scan stays open. Log: `full_page_ready`; `pages_ready`, `wait_ms`, `ocr`, `ocr_ms` on `saved` and `share`. Page file: `made_full_before_save`. Not measured on a phone: cache space, time per page and whether the phone stays cool with the pass running beside previews (`docs/ANDROID_SCAN_SAVE_AHEAD.md`). |
| #505 | File size choices at Save PDF and Share (Best quality, Balanced, Small, Smallest) with this scan's estimated size, remembered; each page stored by what is on it | Done in code, not run on a phone | this PR | Grey for a page with no colour; the resolution it needs within the choice's cap (Balanced 250 dpi, Small 200, Smallest 150; a page with photographs keeps more at Balanced); Huffman tables made for each page (`scan/src/jpeg.rs`); colour at half resolution below Best; 1 bit (Group 4 in the PDF) for text alone at Small and Smallest when smaller. On six pages drawn and photographed in code, Balanced reads as well as before at 2.4–3.8× smaller, and no page is larger than before (`ANDROID_SCAN_SIZE.md`). Testing options `autoEncode` (off is the old encoding) and `size` (one choice for every save); log `encoding`, `px_out`, `dpi_out`, `quality`, `bytes`, `encode_why` on `page`, `size_choice`, `bytes_per_page` on `saved`/`share`; page file `encoding`. Pages made ahead of Save (#504) are made at the remembered size, so a Save at another size makes them again; Save to gallery stays at Best. The sheet is on the document screen only (steps on). Not done: JBIG2 with shared symbols, mixed raster content. Not checked: on a phone (time, the sheet, the estimate), the owner's photos |
| #492 | A finger removal taken back can be done again; the chip always says Undo | Done in code, not run on a phone | #498 | Adjust has a **Remove fingers** switch beside Flatten page where the finger step runs (Clean scan, strength ≥40, `removeFingers` on); it and the chip's Undo are one state, per page (Apply to all does not carry it). The over-print case reads "Finger removed · Undo" with a separate note that does nothing on a tap. A page whose marks change is made again on Enhance (before, only the background queue noticed). Log `auto_redone` (`what=fingers`, `by=switch`) and `by` on `auto_undone`; page file: `undone`, as before. Not checked: on a phone |
| #339 | Pages turned upright | Done in code, not run on a phone | #370, #387 | The chip, Rotate, the multi-page rule and the setting are in. Acceptance on the owner's test set per script, and phone timing; the neighbour rule's 0.95 bar may seldom act with this network's confidences (`ANDROID_SCAN_UPRIGHT.md`) |
| #446 | Clean scan preview: 200 to 400 ms per strength or paper change on the phone | Done in code, not run on a phone | #454 | The light estimate (about 80 % of a change on a desktop) is kept with the straightened preview page, so a change runs the tone curve alone: 175–202 ms down to 20–24 ms per change on a desktop, same bytes (`docs/performance/scan-clean-look-reuse.md`). Testing option `lookReuse` (off is the old way); log `preview_look_light_ms` … `preview_look_tone_ms`, `light_reused`; page file `preview.light_reused`, `preview.look_parts_ms`. Left: the phone's figures in the next log; Black and white (255 ms) is unchanged |
| #617 | Start a scan from photos already taken: Scan from photos (Home's ＋ sheet, Create, the Tools list), pictures shared from another app, launcher shortcuts (New scan, Scan from photos, Open file) | Done in code, not run on a phone | (this PR) | Log `scan_start from=camera\|import\|shared\|shortcut picker=…`, `camera_import … how=`; page file `capture.started`, and `capture.source` is `shared` for a shared picture. A shared file that is not a readable picture is left out and said; none readable keeps nothing. Left: the owner's next log, and whether his launcher shows the shortcuts |
| #716 | Scan from photos stopped opening the picker after the only picked photo was discarded on Adjust borders, until the app restarted | Fixed in code, not run on a phone | (this PR) | Discard of the only imported photo now ends the scan (`screen from=borders to=end`) instead of opening the camera; the camera, picker and shared-pictures requests are each guarded, so a failure is logged (`failed area=scan stage=…`) and the next request still works. Not known: what kept the picker from opening on the owner's tablet; the repro there (Tools ▸ Scan from photos, pick one, Back, Discard, Scan from photos again) is the check |
| #737 | Back on Adjust borders after a photo picked from the gallery said "The photo just taken will be deleted.", as if the gallery photo would go | Fixed in code, not run on a phone | (this PR) | A picked photo (`opened_by=import`) now says it is left out of this scan and stays in the gallery (`scan_borders_discard_body_picked`); a photo just taken keeps the old sentence. Testing option and log: none new; the `crop … discarded=true opened_by=import` line already says which it was |
| #758 | After any capture or import the document screen offers "N pages may have the wrong borders" with Check, for the pages whose page wasn't found or was found under the detector's sure mark (0.7, `SURE` in `detect.rs`) and that nobody has looked at, and Check opens #515's borders pass on those pages only. From the owner's log of 2026-11-19 (Many pages, 12 photos: 2 saved as whole photos and 2 as ID cards without a word) | Done in code, not run on a phone | this PR | Testing option `checkUnsure` (key `check_unsure`, on). Log `unsure_offer` (`pages`, `not_found`, `low_confidence`, `scan_pages`, `sure`), `unsure_offer_dismissed`, and `batch_open from=unsure`. Kept page file: `unsure`. Unit tests only. Not checked: on a phone, and how many pages under 0.7 are really wrong on other scans (on that one scan it would have offered 7 pages, 1 of them right) |
| #783 | The review of pages whose borders need a check, built on #758's offer and #515's borders pass (no second editor). Since the sheet check (#782) a photo of a pile often ends as "nothing found", so this is the route such a page takes. Each page has a review state (`ScanReviewState`: `pending`, `sure`, `unsure`, `not_found`, `failed`, `checked`, `none`, `unknown`) worked out from what the page holds (`scanReviewState`, `ui/scan/ScanReview.kt`). A page that needs a check (`unsure`, `not_found`, `failed`) says "Check borders" on its tile, also after the offer is closed (closing it confirms nothing); the offer comes before the one after an import; Save PDF and Share ask first ("N pages may have the wrong borders": Check, Save anyway, Cancel), once per page, so a whole photo is never stored without a word. Check opens the pass on the first flagged page in the scan's order: the header says "Page 2 of 10", the row under it "1 of 2 to check", and a found but unsure outline says why it is shown. Next, Previous, a swipe and Done confirm the page as it is shown (there is no skip: Back is the way out); Back with corners moved on the page shown asks Keep or Discard, and the pages already left keep theirs; a review opened again visits only the pages still flagged. A draft keeps each page's state (`review` line in `ScanSession`, read by older builds as nothing), so a reopened draft still offers its flagged pages and a confirmed crop stays confirmed; a draft from before it is `unknown`: not offered, not counted as checked. A search that answers after the person set the corners records what it found and leaves them (`scanSearchMovesCorners`, `search_late`). A search that failed outright is flagged as `failed`; #758 took it for a page not searched | Done in code, not run on a phone; Kotlin not compiled here beyond the pure files | this PR | Testing option "Mark pages whose borders need a check, and ask before saving them" (`reviewBorders`, key `review_borders`, on; off is #758 alone). Log `review_open`, `review_page`, `review_done`, `review_save_ask`, `review_save_answer`, `search_late`; `crop` adds `review`, `back_edit`; `batch_done` `how` adds `back_kept`, `back_dropped`. Kept page file: `review`. Counted in the code, not measured: from the document screen one tap (Check) to the first flagged page, one tap per page, and the last Done is back on the document screen. Unit tests (`ScanReviewTest`). Not done: the mark on #786's continuous pages (only the grid's tiles have it), screen pictures for phone and tablet, pages whose search is still running when Save is pressed (not asked about), and the paper rules of #759, which still use #758's rule. Not checked: on a phone, TalkBack's reading of the tile, large text on the pass's row |
| #759 | A scan's pages share one paper size, and a page is matched to ID card only from a sure outline (the owner chose both rules, 2026-11-19). From his scan of that day: one of six photos of the same A4 page came out Letter and one at 1.51, and two parts of a pile of A4 sheets came out as ID cards | Done in code, not run on a phone | this PR | Engine: `aspect::PaperMatch` (a hint within 10 %, `HINT_SNAP`; ID card allowed or not), `PageRequest::paper_hint`/`card_paper`, the same on `ScanPageRequest`, in the preview cache's key, and `ScanPreview::paper`. App: `scanPaperHintFor` takes the paper most of the other sure pages came out at (two at least, more than half), `scanCardPaperFor` uses #758's unsure rule. Testing options `paperShared` (`paper_shared`, on) and `cardSure` (`card_sure`, on). Log `paper_hint`, `card_paper` on `preview` and `page`, `paper_size` on `preview`. Kept page file `paper_hint`, `card_paper`. Measured on drawn pages only (`tests_proportions`, the bridge's test). Not checked: on a phone; the pages made before a scan's paper is known are made again once, in the background |
| #764 | A scan reopened after the app started again (Recent scans, the viewer's Edit, or restored after Android closed the app) was made without the scanner's models: no automatic turn, no flattening network. From the owner's log of 2026-11-19: all 12 pages of a reopened scan came back unturned and the kept page files said the three models were `missing` | Fixed in code, not run on a phone | this PR | `restoreScan` prepares the models before the pages are put in the scan, so the log shows `model_files` and `model_states` before the first `page_ready`. No testing option (a fix, nothing to compare). Not checked: on a phone; the reopened scan's first page now waits for the engine and the model files (a few milliseconds once they are unpacked) |
| #785, #549 | A page not made yet is shown at once in a first picture: straightened by its corners in its look from the photo's quarter-size thumbnail, no decoding, no flattening, classifier, document type or finger search; the page itself is made as before and replaces it. From the owner's log of 2026-11-21: a page 2.4–4.1 s, twelve pages 25 s | Done in code, not run on a phone; Kotlin not compiled here | this PR | Testing option "Show each page at once in a quick version while it is made" (`first_picture`, on). Desktop replay on his 12 photos: 110 ms at the median against 2.9 s for the preview. Saved pages unchanged. Log: `page_first`, `first_ms` on `page_ready` and `scan_ready`. A page the classifier turns shows unturned first. [ANDROID_SCAN_FIRST_PICTURE.md](ANDROID_SCAN_FIRST_PICTURE.md) |
| #785 | Flattening that the check could not keep is not run. From the owner's log of 2026-11-21: the flattening network ran on all 12 pages and its page was thrown away on 7. The check's answer is known from the page straightened by its corners alone when its lines could not be measured, it reads under half a pixel, or fewer than 4 lines were followed (`flatten_guard::foreknown`); then the network, its check and the lines of text are not run, and the text lines' check no longer measures the plain page a second time | Done in code, not run on a phone; Kotlin not compiled here | this PR | Native `ScanPageRequest.flatten_foresee` (default false), `flatten_foreseen` on the page and the preview. Testing option "Skip flattening when the page's own lines show it could not be kept" (`flattenForesee`, key `flatten_foresee`, on). Log `flatten_foresee`, `flatten_foreseen` on `page` and `preview`; page file `result.flatten_foreseen`. Desktop replay of his 12 photos: the network ran on 10 pages instead of 12, thrown away on 5 instead of 7, the lines of text tried on 5 instead of 7, all 12 previews identical pixel for pixel. The other 5 depend on the flattened page's own measure and still cost a run. For such a page the record has no figures for a flattened page, `bend` 0 and no `line_flatten`. Not measured: the time saved on a phone ([ANDROID_SCAN_FLATTEN.md](ANDROID_SCAN_FLATTEN.md)) |
| #785 | The page search after a shot makes its turned looks in the order of how the page lies. From the owner's log of 2026-11-21: `find_ms` 2.4 s at the median, 112 looks of the network for 23 shots, 13 of them all seven. When the unturned look is not sure, the six turned looks (the same six, the same rules) go by how upright each would show the page, taken from the outline the camera showed at the shutter or else from the unturned look's own corners; looks about equally upright keep the old order. A search with no sure look makes all seven as before and has the same answer; one that ends on a sure look ends sooner. The outline is never taken for the page. Refused on evidence: ending the search when a look agrees with the camera's outline (it is the same network's answer, and agrees with its mistakes) | Done in code, not run on a phone; Kotlin not compiled here | this PR | Native `detect_in_order`, `ScanFindOptions.order_looks` (default false), `scan_find_document_near(photo, options, outline)`, `ScanDocument.look_order`. Testing option "Search for a slanted page at its own angle first" (`orderLooks`, key `order_looks`, on). Log `order_looks`, `look_order` on `photo`; page file `finding.look_order`. Drawn: the 40 gate photos 58 looks → 56 (first look's corners) → 54 (outline), the outline the same to the pixel on all 40; ten slanted sheets 31 → 21 → 17, the outline the same on 8, and on 2 the search ended on the other of two sure looks (corners 14 and 16 px apart on 900 px, 0.0 px once put on the edges). Desktop replay of his 12 photos (`scan_find_passes`, the corners he left standing in for the camera's outline): 65 looks → 59 → 57, the page the same to the pixel on all 12; the 7 photos with no sure look stay at seven. **Not measured: any time on a phone**, and how often the camera's outline is there (13 of 23 shots in his log). The larger cost stays: a search with no sure look still makes seven looks (13 of his 23 shots), and one look took from about 110 ms to about 500 ms between searches of the same log, which was not explained here ([ANDROID_SCAN_DETECTOR.md](ANDROID_SCAN_DETECTOR.md), "The order of the turned looks") |
| #785 | The saved PDF checked against the reviewed pages (a test, no app change). Four drawn pages are made as Save makes them after a review (a new order, a page taken again, a quarter turn by hand, grey and black and white, borders pulled in), put in a PDF by the same `doc_create` call, written to a file, opened again in a session of its own and drawn at each stored page's own resolution | Done (test only) | this PR | `src/scan_export_tests.rs`, at Best quality and at Small: the page count and order (each sheet's drawn number read off the PDF's pixels), each page's size in points (its pixels at its resolution within half a point, an uncut A4 sheet A4 either way up, no `/Rotate`), and its pixels against the stored page (0.000 grey levels apart on every page; Small stores 1654 px across where Best stores 2100). A second test moves the last page to the front and finds every page pixel for pixel in its new place. No testing option, log field or page-file field: nothing in the app changed. Not covered: the Kotlin that builds the list of pages (`ScanSaveJobs.kt`: the order of `saved`, a camera file standing in for a page that failed, Share's choice of pages), text recognition, 20 pages, a second renderer (the file is read back by this app's own), and everything on a device |
| #787 | Save keeps the scan until the place its PDF goes to has it. On main the `saved` line was logged, the photos were deleted (Recent scans off, or pages for an open document) and the pages, steps and name were cleared before the PDF was written to Downloads, inserted or put back, so a refused write lost the scan. A finding in the code, not a report from the phone | Fixed in code, not run on a phone; the failures in the tests are injected | this PR | `saveScanNow` (`ui/ScanSaveJobs.kt`) ends with `scanCommitSave` (`ui/scan/ScanSaveCommit.kt`): the destination first, then the `saved` line (with `destination`), Recent scans and the photos, then the screen is cleared. A failure before the pages are there leaves everything and says so (`save_failed`, the reason and "Your pages are still here"); a failure after it is only logged, so the pages are never saved twice. `DocumentFiles.saveToDownloads` now fails when the entry is not published (`publishDownload`: an update of no row was taken as saved). Pages for an open document are inserted and waited for (`AppViewModel.toolNow`), not queued; a document closed meanwhile is said and the next Save makes a PDF of its own. `ScanViewerEditController.putBack` answers `ScanPutBack`; an edit that fails is undone step by step (`edit_undo`) and the scan keeps its target, and if the undo fails the target is dropped so the same edits are never made over half a change. A PDF whose file refuses the write (`not_written`) still ends the scan as before: the pages are in the open PDF, and the viewer offers Save a copy. Not done: a kept scan (`ScanLab`) is written before the destination and has no outcome field; a save that fails after a kept scan was written leaves that kept scan, and saving again writes another. The view model's path has no test on the JVM: `ScanSaveCommitTest` runs the same steps over a temporary folder; on a phone, fill the storage or revoke the file's permission to see it |
| #786 | After Done the scan opens on its pages one under the other, each as wide as the screen (640 dp at most on a tablet) in its own proportions, with "Page n of m" for the page in sight and the next page below. Add page, Import, Edit (the page in sight), Share and Save PDF stay on the bar; Organize pages in the top bar shows the grid of #460 (drag, select, the batch tools), View pages comes back to the same page, and so does Enhance or a borders pass. A page not made as it is now says so above itself (being prepared, waiting, failed with Try again, or the photo as taken) and an unsure page (#758) has its own Check | Done in code, not run on a phone; Kotlin not compiled here | this PR | Testing option "Open a finished scan as continuous pages" (`continuous_pages`, on; off is the grid alone). `ui/scan/ScanContinuous.kt` (the rules and `ScanDocViewState`, kept in `ScanStepsController.docView` because the document screen leaves the composition while a page is open), `ui/scan/ScanContinuousUi.kt`, `ScanDocumentUi.kt`. The page both views come back to is a page key with its place as the fallback: a retake (new key, same place) and a delete (the next page) land there. Readiness is the queue's `readyOf` (the result made from the page as it is now); `failed` in `ScanPageQueue` is now watched and has `failedOf` and `retry`. Memory: a `LazyColumn` composes the pages on screen; each reads its kept 1280 px result at the size drawn through the tile cache of #494 (24 MB, shared with the grid), so nothing is decoded off screen and no page waits for the PDF. Log: `doc_shown` adds `view`, `route`, `anchor`; `doc_view`, `doc_page_ready`, `doc_pages_ready`, `page_retry`. Kept page file: `document_view`. With Edit the bar has four icons and Save PDF, which then takes two of six shares at most and wraps, so each icon keeps 48 dp at 320 dp (`BarWidthsTest`, "scan document bar with Edit"). Measured: nothing on a device; the rules' unit tests (`ScanContinuousTest`) ran here against stand-ins for Compose and JSON, all but the two that need `ScanLab`; screenshots of drawn pages are in `ScanScreenshotsTest` (`document_`, `document_grid_`, `document_made_`) but were not made here. Not checked: on a phone or tablet, either orientation, TalkBack, right to left, large text, scrolling and memory with 20 pages, frame stalls, the times to the first usable view and the first page as made. Known limits: the page is the 1280 px preview, so an upright A4 page (about 905 px wide) across a 1440 px wide screen is drawn at up to about 1.5 times its pixels (not as sharp as the saved page; whether small print reads well there is for the phone to show); the position inside a page is not kept, only the page; pages are moved and chosen in the grid only |
| #780 | The camera's bottom bar in Many pages and Book: Import, Review pages (the last page with the count), the shutter, Undo and Done, each a button in a place of its own, 56 dp or more, the shutter always in the middle. Review pages opens the scan's pages (#786) on the newest page without ending the scan, with one Back to camera button (follow-up; at first it opened the newest page in Enhance, two taps from the camera); Undo takes back the last photo this camera took (both pages of a book photo), down to an empty scan with the camera still open; Done waits for a photo being taken, focusing or still becoming a page, then closes once. A button that cannot act stays in place, fainter and in another shape, and says why when pressed. A line under the viewfinder confirms each photo at once, then counts the pages. A photo arriving after the screen was left is deleted, not added | Done in code, not run on a phone; the Compose code was not compiled here | this PR | Testing option "Review pages, Undo and Done as separate camera buttons" (`camera_buttons`, on; needs `camera_bar`). Off: the one thumbnail that was also Done. Log: `camera_action` (`action`, `result`, `why`, `pages`, `pending`, `removed`), `camera_page` (`wait_ms` from the photo to its page), `camera_page_lost`, `camera_late`. Page file: `options.camera_buttons`. The way back from Review pages is one tap since the follow-up: testing option "Review pages opens the pages, with Back to camera" (`review_return`, on; off is Enhance and More → Add page), log `camera_review_end` (`by`, `ms`, `pages`) and `review=true` on the `screen` line, page file `options.review_return`; pure rules tested on a desktop, the button and Back not compiled here and not run on a phone. Not done here: Import during a scan still leaves the camera for the imported pages; the page count waits for the photo's thumbnail (`ScanPhotoJobs.kt`, left to #781); tablet proportions. [ANDROID_SCAN_CAMERA.md](ANDROID_SCAN_CAMERA.md) has the rules and the taps to try |
| #781 | Capture checks. Read against the owner's log of 2026-11-20 (ten photos in Many pages, none automatic, a capture 1.6 to 2.0 s, the live search at 5.5 frames a second): the page shot was the one in view when the file was written, about 2 s after the shutter, so a page laid down meanwhile was never taken by itself; a photo taken with no outline used an older page's signature and could be taken twice; a failed automatic photo was fired again every second; a hand over the page made it new; a tap on the viewfinder let a photo waiting for its focus go at once; the outline kept with a photo was not the photo's. In the screen: the first automatic photo after another in Many pages would have been written into the first photo's file, and the Auto-capture switch did nothing while the camera was open | Done in code, not run on a phone; the pure code and its tests ran on a desktop, the camera screen was not compiled here | this PR | Testing option "Capture checks" (`capture_guards`, on); the two faults in the screen have none. No limit or timing was changed (a test pins them): the log now says what to change, `camera_auto_phase` (`why`), `camera_auto_rearm` (how far the page drifted while waited for, by the signature in use and by an averaged one that is only measured), `camera_auto_summary`, more of `live_hints` (time between detections, runs, the gyroscope), and on each `camera` line and page file `focus_via`, `focus_wait_ms`, `shot_ms`, `since_shot_ms`, `auto_phase`, `live_wanted`. Still open: every acceptance item of #781 (they need the phone run in [ANDROID_SCAN_AUTO.md](ANDROID_SCAN_AUTO.md), parts A to K), the Retake / Keep prompt, the still resolution and EXIF check, the tablet |
| #784 | Clean scan measured on drawn pages whose marks are known, and tuned only where a measure showed a fault. A finger is filled whole or left (#792). `scan-eval --clean`: seven groups of drawn pages (print, a receipt, pencil, colour, a photograph among print, a hard shadow, low light) with a mask per kind of mark, 34 measures (contrast of print, hairlines, print at the edges, faded print and pencil against the paper beside them; how much of a thin or pale mark can still be seen; stroke weight; colour and hue of pen, highlighter and stamps; a photograph's tones, detail in its dark and light parts, clipping; paper whiteness, tint and specks), a gate in the crate's tests. Print, edges, pale marks and colour showed no fault. One fault found and changed: a photograph among print lost its shadows to black and a tenth of itself to white; it now gets the Photo type's strength inside the photo mask (option "Keep the shadows and highlights of photographs on a page (Clean scan)", on) | Done in code, not run on a phone | #792 and #801 | A phone run: a page of print with a real printed photograph, option on and off (`photo_tone_share` over 0 with it on), with a look at the photograph's blacks and at the paper round it; the same with a thumb on the page (`photo_tone_fingers`); `look_photo_tone_ms` on the phone. Known and not changed: pen and stamp hue moves 5–7° (10° on a receipt); 7–8 % of the paper within 12 px of a photograph is not white. Not measured: real letters (no text recognition here), halos, show-through, glare, coloured paper |
| #824 | Batch Edit opens on Crop with ‹ › and swipe between all pages; each page's crop is stored when you move; Cancel restores every page | Done in code | #830 | A phone check by the owner |
| #825 | One filter tap in Batch Edit applies to every page at once, with ‹ › and swipe on Enhance; Apply to All Pages starts ticked and is remembered | Done in code | #831 | A phone check by the owner |
| #826 | Fingers are filled on the cropped photo before the look with the earlier scanner's rule; Pro Scan no longer searches only the whitened page | Done in code | #833 | A phone check by the owner on pages held by a finger |
| #829 | Lucide line icons replace the text glyphs on the scanner's editor and document screens; Undo/Redo moved to the top bar in Markup and Sign | Done in code | #836 | The owner's look on a phone |
| #834 | Grid tiles show a straightened first picture at once and the made page when ready; one render per tile, failures logged | Done in code | #837 | A phone check by the owner |
| #828 | Each Pro Scan master logs its stage times (`pro_master_stages`: trim, decode, look, save) and finger removal its ms; measurement only, speed fix waits for a phone log | Logging in code | #839 | A phone log from the new beta |
| #840 | Importing several photos opens the page grid, makes every page in order with a spinner per tile and a progress line, then the user picks Crop, Filters or Batch Edit | Done in code | #841 | A phone check by the owner |
| #842 | Fingers searched on an evened-out copy of the photo (paper left grey, skin allowed brighter than paper) and filled on the photo; 0.0.51 found none | Done, checked on the owner's phone (0.0.52, 2026-11-27) | #843 | Nothing |
| #844 | Scanner document screen, settings and dialogs follow Preferences ▸ Theme and the phone's dark mode | Done in code | #845 | The owner's look on a phone in dark mode |
| #849 | Leaving an unchanged page no longer copies its options to all pages; finished masters read without the lock; grid pictures kept on disk | Done in code | this PR | The owner opens a finished page during a batch and goes back |
| #851 | Grid tiles being made show an eight-spoke spinner drawn in code, light and dark | Done in code | #850 | The owner's look on a phone |
| #855 | Markup and Sign tools are Lucide icons with names on long press; the tool that is on is marked | Done in code | #865 | The owner's look on a phone |
| #853 | Long press selects a page, sliding selects a run; share, rotate, Batch Edit or delete the selected pages | Done in code | this PR | The owner's selection on a phone |
| #866 | Selection can also move pages to a new scan and save them to the gallery | Done in code | this PR | The owner's check on a phone |
| #858 | Markup's Erase and Erase rectangle paint with the engine's fills (paper around it, follow the edges, colour) with a soft edge; choice remembered | Done in code | this PR | The owner erases on grey or yellowed paper on a phone |
| #857 | Markup colours per pen and highlighter: swatches, recent colours, a hue and saturation-brightness picker, and an eyedropper with a loupe | Done in code | this PR | The owner picks a colour from a page on a phone |
| #856 | Markup pens and highlighter write with the viewer's pen engine (pressure, smoothing, taper, nib, pencil grain, the Pen lab calibration); style and width per pen | Done in code | this PR | The owner writes with a finger and the S Pen on a phone |
| #859 | Smudge is an engine tool that blurs the page itself under a soft brush, the same on screen and in the saved page | Done in code | this PR | The owner smudges a stain on a phone |
| #861 | Markup text: tap to add, tap to change or delete, drag to move; three sizes, colour from the sheet; undo brings the old box back | Done in code | this PR | The owner adds text on a phone |
| #860 | Markup stamps: the viewer's standard stamps, today's date or your own words, framed, placed by a tap, moved, changed or deleted | Done in code | this PR | The owner stamps a page on a phone |
| #862 | Markup shapes from the viewer's geometry: line, arrows, rectangle, oval and flat shapes, with width and colour | Done in code | this PR | The owner draws an arrow and a box on a phone |
| #863 | Markup pinch-zoom and move with two fingers; with Draw with stylus only, a finger moves the page and the stylus draws | Done in code | this PR | The owner zooms and draws with finger and S Pen on a phone |
| #864 | Markup Remove marks rubs away your own marks of any kind; one Undo puts back what a drag took | Done in code | this PR | The owner rubs out pen lines, a shape, a stamp and a text box on a phone, then undoes it |
| #506 | Markup's Erase gets a fourth fill, Continue lines and patterns: it rebuilds a table's rules, a dotted line or a hatched texture under the brush from patches of the page around it, where the edge fill blends them away | Done in code, not run on a phone | #917 | Testing option `markupPatch` (key `markup_patch`, off by default; on, the fill is offered in Erase settings). Stroke tool `erase_patch` (`MarkupFill.PATCH`, engine `Tool::ErasePatch`, `scan/src/markup/patch.rs`). Log: `markup_fill` with `erase_patch` (strokes drawn with it) and `ms`; the kept page file's `marks` records no fill counts (see #503). Measured on drawn pages (`scan/src/tests_markup_patch.rs`): across a table crossing, a dotted line and a hatched texture the patch fill is under 3 levels off the clean page on average (worst pixel under 30), where the edge fill is over 20 off on the crossing and the hatching and over 5 on the dotted line; on a shaded band it stays within 2 levels of the edge fill (worst pixel under 16); it gives the same bytes twice and stays inside the brush; on a black-and-white page a rule under a white-out blot comes back as ink with fewer than 10 pixels wrong. Its time on a 12 MP page (radius 60 along 1500 px) is printed by the test, bounded only against a runaway. Not checked: anything on a phone, real photos, the time on the owner's phone, how it looks by hand |

"Core done" means the code and its tests are merged and the issue's acceptance items that need
the owner's phone or his test set are open. Each issue has a comment saying the same in detail.

## 1a. What has run on the owner's phone

From the diagnostics logs and screenshots he sent on 13 and 14 November 2026 (0.0.27 and
0.0.28-beta, SM-S928B). The logs and his photos stay out of the repository; the issues quote the
log lines that matter.

| What ran | What the log showed | Issue |
|---|---|---|
| Making pages: previews and full-size pages, Clean scan and the other looks, Flatten | Timings per stage: a Clean scan preview's look 202–394 ms on a page already straightened, a first preview 344–1022 ms, the Flatten network 352–400 ms | #446 (fixed in code by #454) |
| A whole scan from nine imported photos (about 100 KB each) to a saved PDF | A page at full size 2.06 s at the median (2.51 s at most), a preview 1.2 s (59 `page_ready` lines); flattening paid twice | #549 (four parts in code; his next log decides) |
| Crop (Adjust borders) on a page, and the model timing (`scan_time_model`) | `crop` lines numbered pages from 0; a model timing failed with no reason in the log | #445 (fixed in #464) |
| Markup, three times (13 Nov 19:36, 14 Nov 10:00 and 10:01), eyedropper used | All three ended cancelled: Back threw the marks away | #531 (fixed in code) |
| How scans start | Every scan began on the camera's permission page (`camera_open route=ask`), then an import of photos already taken; the in-app camera took no photo | #617 |

Not yet seen in any log of his: the in-app camera taking a photo (#294–#297), book mode (#303),
DocRes timing (#304), and anything merged after 0.0.28-beta. Logs owed: #549 (page speed after
its four parts), #560, #550. Ask for a log before saying a later change works on a phone.

**The 0.0.46-beta baseline (#779).** [ANDROID_SCAN_BASELINE.md](ANDROID_SCAN_BASELINE.md) has the
words (acceptance, readiness, miss, wrong accepted page, the no-manual-corner share and its
denominator), the runs to make on the S24 Ultra and the Tab S11, and the figures so far. From a
phone it has one row: a kept scan of 12 pages re-opened and saved again on 0.0.46-beta (46012) on
21 November 2026, 7 of 12 pages right without a manual corner, with the times of making its
pages again. Its photos were taken, and their pages searched for, by an earlier build on 19
November (12 photos with the in-app camera in Many pages mode, none by auto-capture), so that row
says nothing about 0.0.46's own finder or camera. Every protocol run on either device is pending.

### Blocks already written for the open issues

Before starting an item in the table, look here: part of it may exist.

- **In the crate, tested, and now wired in** ([ANDROID_SCAN_BLOCKS.md](ANDROID_SCAN_BLOCKS.md),
  one row per module with what its tests measured and its known gaps). All eleven blocks from
  #382 are called today:
  - `metrics_geometry`, `metrics_tone`, `metrics_compare`: by `eval.rs`, the `scan-eval` runner
    and the CI gate (#394, #404). Not by the app.
  - `straightness`: by `page.rs` for #302's automatic mode (#385) and by `flatten_lines.rs`
    (#419); also by `eval.rs`.
  - `flatten_guard`: by `page.rs` (`compare_flattened`, #385; `trim_flattened`, #417).
  - `preset` and `photo_mask`: by `page_kind.rs`, the document types (#391). The mask is also
    used inside sharpening, in `enhance::auto_with_photos` (#421).
  - `book`: by `src/scan_book.rs` (`book::split_photo`, #393).
  - `sharpness` and `merge`: by `capture.rs` (#389), called from the in-app camera (#407, #408).
  - `upright_pages`: by `page.rs` (`total_turn`) and `src/scan.rs` (`settle`, `followed`), #387.

  Outside those eleven: the research modules `moire` and `defects` only report in kept scans
  (#418) and change no page; the DocRes groundwork (`enhance/learned.rs`, #402) is called by nothing.
- **Parked, never compiled or reviewed** ([`docs/scan-blocks/`](https://github.com/MohamedRef/pdfcraft-android/tree/5f449d43d700d03ada23ba88d90e46ee26a1a139/docs/scan-blocks)
  at the head of closed PR #383, whose README says what state each file is in): Kotlin drafts for #301,
  #295, #307 and the pure half of #294, a second drawn-photo generator for #288 (superseded by
  `synth.rs` in the crate), and research notes for #304, #305 and #306. Take what is useful from there and
  review it as new code; that PR is not for merging.

These came from one run of separate workers on 12 November that the owner stopped part-way.
Every threshold in them is the issue's starting value or was set on pages drawn in code.

One document per feature says how it works, what was measured and what was not:
`ANDROID_SCAN_AUTO.md`, `_AUTO_LOOK.md`, `_AUTOMATIC_LOOK.md`, `_BLACK_WHITE.md`, `_CAPTURE.md`, `_DETAIL.md`, `_DETECTOR.md`, `_EDGES.md`, `_MARKUP.md`, `_SAVE_AHEAD.md`,
`_CAMERA.md`, `_FLATTEN.md`, `_LIVE.md`, `_MEASURING.md`, `_MERGE.md`, `_MODELS.md`, `_PREVIEW.md` (with #446's kept light estimate), `_PROPORTIONS.md`, `_SIZE.md` (#505's size choices), `_TESTING.md`, `_UPRIGHT.md` (all
`docs/ANDROID_SCAN_…`). Read the one for a feature before changing it.

## 2. How a scan goes through the code today

```
How a scan starts (#617): New scan (the camera), Scan from photos (the picker), pictures shared
to the app, or a launcher shortcut -> AppViewModel.startScan / startScanShared (ui/scan/ScanStart.kt)
ScanCameraRouter: PdfCraft's camera screen (ui/scan, #294) or the phone's camera app
                                                     ->  cacheDir/camera/scan-*.jpg
AppViewModel.onScanPhoto
    prepareOcrModels            copy new or changed models into filesDir/models, set PDFCRAFT_MODELS
    scan_find_document_with     decode, detect (detect.rs), refine edges (refine.rs)
                                detect.rs reads each corner map's surest place and checks the four
                                can be one sheet (aspect.rs sheet_fit, #782); then the second look
ScanScreen / ScanCrop (ui/ToolScreens.kt)   thumbnail with the outline; four corner handles
AppViewModel.saveScan, per page
    ScanSizeSheet (#505)        the size choice; scan_size_options makes page 1 at each choice
    scan_process_page           page.rs: page_base, then page_look, then size::store (#505:
                                grey / resolution / quality / 1 bit by the page, jpeg.rs)
        page_base               decode -> proportions (aspect.rs) -> flatten (flatten.rs) or
                                rectify (warp.rs) -> upright (upright.rs)
        page_look               look.rs: Auto (enhance/: light, grain, sharpen, tone),
                                black and white (enhance/bw.rs), the engine's other looks
    doc_create from the page images, then text recognition, then the PDF is saved
    scanCommitSave (#787)       the destination first (Downloads, the open document, or the PDF
                                the scan was opened from); only then `saved`, Recent scans, the
                                photos and the cleared screen. A refused write keeps the scan
```

- **Native code**: `apps/pdfcraft-android/scan` (crate `pdfcraft-scan`, about 7 900 lines with
  tests) and its UniFFI layer `apps/pdfcraft-android/src/scan.rs`: `scan_set_root`,
  `scan_find_document`, `scan_find_document_with`, `scan_refine_quad`, `scan_process_page`,
  `scan_preview_page`, `scan_release_previews`, `scan_can_flatten`, `scan_sharpness`,
  `scan_merge_frames` (the in-app camera calls the last two, #407 and #408). Kotlin bindings are generated
  at build time; nothing generated is committed.
- **Kotlin**: `ui/AppViewModel.kt` (`onScanPhoto`, `saveScan`, `discardScan`),
  `ui/ToolScreens.kt` (`ScanScreen`, `ScanCrop`, `ScanPage`, `ScanFilter`), `ui/ScanSession.kt`,
  `ui/ScanSave.kt`, `ui/ScanDiagnostics.kt`, and the testing side: `ui/ScanLab.kt`,
  `ui/ScanLabController.kt`, `ui/ScanTestStore.kt`, `ui/home/ScanLabSettings.kt`.
- **Models** (`assets/models/`, pinned by size and SHA-256 in `scan/src/models.rs`, run on
  `rten`; copied out of the APK by `engine/ModelFiles.kt`, listed in Settings → Scanner models): `scan-edges.onnx` 6.7 MB, `scan-flatten.onnx` 15.8 MB, `scan-upright.onnx` 3.4 MB.
  `tools/scan-models/README.md` says where each is from and how it was made, to the byte.
- **After Done** (#786): `ScanDocumentScreen` (`ui/scan/ScanDocumentUi.kt`) shows `scanPages` as
  continuous pages (`ScanContinuousPages`) or as the grid of #460, from the same page queue; which
  view and which page are in `ScanStepsController.docView`, not in the composable.
- **Looks on screen**: the chips are `ScanFilter` (Original, Clean scan = Auto, Auto color,
  Grayscale, Whiteboard, Light text = black and white), one look for the whole scan, plus the
  Flatten page switch. The screen shows the camera's thumbnail, not the result.

## 3. The owner's way of testing, and what must stay true for it

`docs/ANDROID_SCAN_TESTING.md` is the full description. In short, under Settings → About →
Diagnostics, while the log is recorded:

- **A testing option per scanner feature** (`ScanLab`): which detector, edge refinement,
  proportions, paper matching, upright, sharpening, smoothing, one strength for all filters.
- **Keep scans for testing**: each page's camera photo, the corners as he left them, what the
  app found, the look and options in force, and the page the app made. Shared as a zip with the
  diagnostics log in it.
- On a desktop, `cargo run --release -p pdfcraft-scan --example scan_replay -- <folder>` runs
  an unzipped export through the current build.

He asked for this in these words: every feature goes in, each with a debugging option, and logs
that can be pulled out of the app. So **every new scanner feature needs three things**:

1. a testing option that switches it off or puts back what it replaced (a field in `ScanLab`,
   a row in `ScanLabSettings`, strings in all seven languages);
2. what it decided, in the `page` or `photo` line of the diagnostics log (numbers, booleans and
   short lowercase words only: the log never holds a file name or document content) and in
   `docs/ANDROID_DIAGNOSTICS_LOG.md`;
3. the same in a kept scan's page file (`scanTestPageJson`), so `scan_replay` can repeat it.

## 4. What is left, in a workable order

The order in #286 stands. Within it, this is what unblocks the most:

1. **#301, the screen for the preview.** Done in #380: the scan screen shows the preview, with
   Result and Photo to switch. What follows is how it was meant; the rest of #301 is still to do.
   The native call exists (#376,
   `docs/ANDROID_SCAN_PREVIEW.md`). Show its result on the scan screen in place of the
   thumbnail, with a way back to the photo and its outline (he needs to see the detected edges
   too). Build the request with the one function `saveScan` uses, so preview and save cannot
   drift apart. One preview at a time on a dispatcher of its own; latest wins. This makes every
   other option testable at a glance, which is why it comes first. Then the rest of #301.
2. **#292, the crop screen.** His first priority is precise edges, and on the reference photos
   the detector is wrong or finds nothing on four of ten: when it fails, this screen is the
   whole experience. Put it in a file of its own (`ui/scan/`) and leave `ScanPhoto` as
   `ScanScreen` uses it.
3. **#288, the metrics module**, `line_straightness` first, then **#302's automatic mode**.
   The measures and the guard are written (`straightness`, `flatten_guard`, `metrics_*`): what
   is left is the runner, the gate, and making both versions of the page at preview size.
4. **#303** (its block exists, section 1). #299's document types are in (#391:
   `ScanPageRequest.preset`, `page_kind.rs`) and #339's undo and rotate (#387:
   `ScanPageRequest.turns`, added with `upright_pages::total_turn`).
5. **#294 to #297, the camera.** The largest and riskiest part: declaring the CAMERA permission
   changes how the existing path behaves (the manifest's comment explains it), and none of it
   can be tried without a phone. Keep the phone's camera app reachable as a setting, as the
   issue says, so a fault in the new screen cannot leave him unable to scan.
6. #304 to #306. (#307 was dropped: nothing from Google.)

Parallel work is possible where the files do not overlap: #292 (new file), #294 (new files,
manifest, Gradle) and the Rust-only items can each go on their own branch.
What conflicts in practice: `ScanLab.kt` and `ScanLabTest.kt` (every feature adds a field),
`AppViewModel.saveScan`, `ScanScreen`, the seven `strings.xml`, `page.rs` and `src/scan.rs`.
Merge main into a branch before its last push, not after.

## 5. Rules, and why each is there

The list in #286 ("Rules for every scan PR") is the reference. The ones that have mattered:

- **Scan code goes in `apps/pdfcraft-android/scan` and the UniFFI layer, never in `crates/` or
  `vendor/`.** Those are pinned to upstream v0.20.0;
  `python3 scripts/verify_android_engine_source.py` fails the build otherwise.
- **Merge only when every check on the exact head commit is green** (#206), by squash, with the
  title `<title> (#n)`. A pull request is opened for every change; nothing is pushed to main.
- **Say what was measured and what was not**, in the pull request and in the feature's
  document. Twice in this work a first figure turned out wrong on a second look (section 7);
  both were corrected in the open. A number nobody can reproduce is worth less than "not
  measured".
- **The owner's photos never enter the repository**: not the photos, not anything made from
  them (aligned copies, outputs, contact sheets, overlays), not in issues or pull requests
  either. They are other people's documents as well as his. Describe them in words.
- **Nothing is taken from other scanner apps, and their product names stay out of the app's text
  and identifiers.** Its results on his photos are compared as an ordinary user would compare
  them.
- **Every model is a separate pinned file with its notice**: `MODELS` in `models.rs`, an entry
  in `assets/models/ATTRIBUTION.txt` (a test checks both), its licence text beside it, a line on
  the Licences screen (`AppRoot.kt`), and its export in `tools/scan-models/README.md`.
- **Text people read comes from `strings.xml`, in English and Arabic (the only two interface languages).** Three
  JVM tests enforce it: `UiTextTest` (no English in code), `CopyConsistencyTest` (US spelling;
  no "engine", "native", "JSON", "OCR", "picture", "..." in English text),
  `TranslationPlaceholdersTest` (the same `%1$s` in every language).
- **No release unless the owner asks.** `AGENTS.md` has the build-number and release-note rules.

## 6. Building, testing, measuring

- Rust: `cargo test --locked -p pdfcraft-scan -p pdfcraft-android` (about 300 and 90 tests;
  the scan crate's take a little over a minute, most of it the CI gate of #288, which fails a
  change that makes the scanner worse on 40 drawn photos: see `ANDROID_SCAN_MEASURING.md`). `cargo clippy -p pdfcraft-scan --all-targets --no-deps` must add no
  warning; CI runs neither clippy nor rustfmt, so run both. `cargo fmt -p pdfcraft-scan
  -p pdfcraft-android` also reformats files this work does not own (`src/eraser_tests.rs`,
  `pressure_ink_tests.rs`, `progressive_tests.rs`, `tests.rs`, `scan/src/tests.rs`,
  `examples/scan_sharpness.rs`): put those back before committing.
- The scan crate denies clippy's `unwrap_used`, `expect_used`, `panic`, `todo`,
  `unimplemented` and `unreachable`, and `unsafe`; the workspace denies `cognitive_complexity`,
  `too_many_arguments` and `wildcard_imports`. Only a local clippy run shows a breach.
- Kotlin: CI's "Android JVM and UI tests" job is the compiler and the unit tests. The machine
  this was written on had no Android SDK; every Kotlin change here was checked by CI alone.
- CI on every pull request (issue #562), in parallel: "Rust engine tests", "Rust scanner tests"
  (this crate's tests and the scan-eval runner), "Rust native checks", "Android JVM and UI tests",
  the fast "Provenance, release notes and workflow checks", then "Merge gate", plus "Conventional
  title". A pull request that changes only Kotlin/resources skips the Rust jobs; one that changes
  only docs or scripts skips the Rust and Android jobs (`scripts/ci_changed_paths.py`).
- Whether a saved PDF is the reviewed pages (order, size on paper, pixels at the stored size, on drawn
  pages): `cargo test --locked -p pdfcraft-android scan_export` (`src/scan_export_tests.rs`, #785).
- How many looks the page search makes at each photo of a folder, in the fixed order and ordered by how
  the page lies, and whether the page found is the same:
  `cargo run --release -p pdfcraft-scan --example scan_find_passes -- <folder>`
  ([ANDROID_SCAN_DETECTOR.md](ANDROID_SCAN_DETECTOR.md), "The order of the turned looks").
- Where a preview's time goes, and a first picture's, on a folder of kept scans:
  `cargo run --release -p pdfcraft-scan --example scan_first_timing -- <folder> [threads] [out_dir]`
  ([ANDROID_SCAN_FIRST_PICTURE.md](ANDROID_SCAN_FIRST_PICTURE.md)).
- Measuring on drawn photos or a test set: `scan-eval` ([ANDROID_SCAN_MEASURING.md](ANDROID_SCAN_MEASURING.md)).
  It asks the line detector too, as the app does by default (#290), only with `--second-look`;
  the CI gate, `scan_replay` and `scan_reference detect` do not, so their border figures are the
  network's alone ([ANDROID_SCAN_BASELINE.md](ANDROID_SCAN_BASELINE.md), section 7).
- Measuring what Clean scan does to print, pale marks, colour and photographs: `scan-eval --clean 4`
  (the same document, "Clean scan on pages whose marks are known"); its gate is `tests_clean_eval.rs`.
- Figures from kept scans that can be quoted (counts, shares, the spread of every time in the page
  files and the log; no page, no file name): `python3 -I tools/scan-eval/kept_scan_summary.py <folder>`.
- Measuring against a reference scanner: `tools/scan-eval/README.md` (`reference_pairs.py`,
  with `scan_reference look`). Measuring orientation, flattening and detection on the same
  pairs: `scan_reference upright | flatten | detect`.
- Drawn test pages with real print (English, Arabic, a form): `tools/scan-eval/text_pages.py`;
  the three it makes are in `apps/pdfcraft-android/scan/tests/data/`.
- **A changed model is copied again on update** (#289): the build lists each model's size and
  SHA-256 in `models.index`, and `engine/ModelFiles.kt` copies a file whose line differs from the
  one recorded at the last copy. A model can keep its file name when it is replaced.
  `docs/ANDROID_SCAN_MODELS.md` says how, and how to see each model's state.
- The three scan models add 25.9 MB to the APK. #289 sets about 25 MB as the limit before
  models become optional downloads; the flattening model (15.8 MB) is the candidate. The owner
  chose on 12 November 2026 to keep all three bundled for now. The download code is in
  (`engine/ModelDownload.kt`); `docs/ANDROID_SCAN_MODELS.md` says how to make a model a pack.

Flattening, margin fill and rotation belong to the page across all nine looks. Finger cleanup starts enabled for Pro Scan only. Each other look stores its own manual opt-in in the page recipe. Batch Edit copies the shared geometry and the active look’s cleanup choice, preserves the other looks’ choices, and applies a relative rotation only when the user asks for it. Keep-scan diagnostics record the effective filter and choices.

The scanner stores flattening, margin fill and finger removal per page. Enhance exposes all three controls, Crop exposes flattening, and Markup exposes fill and finger removal. Batch Edit applies the selected look to every page and preserves geometry and ink. The nine scanner workspace JVM tests passed for this build.

## 7. Learned the hard way

- **One look at a whole page tells a classifier little.** The orientation network was right on
  32 of 40 pages when shown the page shrunk to its 224 pixels, and on 40 of 40 when shown nine
  tiles at a size where print is legible, voting. The same may hold for any small-input network
  used on a page.
- **Whether four corners are a sheet is a question about perspective, not about rectangles.**
  Side ratios and corner angles in the photo cannot tell a slanted page from corners of two
  sheets (the drawn photos have honest pages with a side 1.5 times its opposite and corners of
  69 to 121 degrees). The angle the sides would make in space can: under 2 degrees for every
  page found right, 11 to 18 for the outlines across a pile (#782). The focal lengths tried
  must reach an ultra-wide camera's: with 0.5 to 2.5 of the longer side an honest 45 degree
  shot at 0.38 measured 7.7 and was refused. And on a pile the detector
  network marks the corners it can see against the table; the top sheet's corner that lies on
  other paper it does not mark in any look, so no choice among its peaks finds that sheet.
- **A network must be shown what it was trained on.** UVDoc given the bounding box of a page
  lying at an angle was 11 % of the diagonal off; given the perspective-straightened page with
  a margin, 1.3–1.5 %.
- **Flattening hurts flat pages** by up to 2 % of the diagonal, and nothing measured so far
  tells a flat page from a bent one (the grid's own bend is 0.34–1.30 % on all ten reference
  photos). Hence a switch, not an automatic mode.
- **Sharpening does not bring a page closer to the reference** at any setting; it makes edges
  crisper than the reference's and costs a little faint ink. Before the tone curve is slightly
  better than after it.
- **A preview made small is not the saved page made small.** At 1280 pixels the looks are 1.4
  to 2.4 grey levels apart, black and white 5.1; at 640, Auto is 4.8 apart.
- **Measures of geometry against the reference are unsteady on bent pages**: the same pipeline
  gave 3.5 % and 1.5 % on one photo in two runs, because the fit depends on which points happen
  to match. Run such a measure twice before quoting it.
- **Two figures were first reported wrong and then corrected**: that flattening improved all
  three bent reference pages (it clearly improves two), and that the whole-page orientation
  look was right on 25 of 40 (32; the first count did not know that two of the reference
  results are themselves sideways). Both came from quoting a number before checking what it was
  measured against.
- **Hugging Face could not be reached** from the build machine. The orientation model is the
  same PaddleClas network taken from the `rapid-orientation` wheel on PyPI; whether it is
  byte-for-byte PaddlePaddle's own export was not checked. DocRes (#304) may meet the same wall.
- **PyTorch did not load** there either. UVDoc's ONNX file is written by hand from the
  checkpoint and checked against a NumPy forward pass (`tools/scan-models/export_uvdoc.py`).
- **`rten` 0.26** ran all three models as exported: depthwise convolutions, hard-swish,
  reflected padding, PReLU, a batch dimension left open, weights stored as 16-bit floats.
- **A screen drawn over another must take every touch** (#782, 21 Nov). The camera screen let a
  touch on its empty parts, and on the shutter while it was grey, through to Enhance underneath,
  where Rotate lies under the shutter: two pages of a kept scan were turned a quarter "by hand"
  that way, and one was saved sideways. It looked like a fault of the proportions or the
  orientation step until the log's `turn action=rotate` lines were found with the camera open.
  Before looking for a wrong decision in the native code, look in the page file for
  `turns.source`: `manual` means a press of Rotate. `ANDROID_SCAN_CAMERA.md` has the account.
- **A finger is more than its skin** (#784, 21 Nov). On two pages of a kept scan the fill left a
  dark streak and the thumb's shadowed flank beside a white patch: only skin-coloured pixels were
  the finger. The region now takes the finger's sides in shadow and the line it casts, and a
  finger that still goes on past it is left alone (`fingers_filled` under `fingers`). Figures in
  `ANDROID_SCAN_DEFECTS.md`. `scan_replay` now runs the finger step when the page file says it
  was on, and prints its counts beside the phone's.
- **A loop started once sees the screen as it was then** (#781, 21 Nov). The camera's advice loop
  (`LaunchedEffect(live)`) kept the shutter's path, and with it the file of the first photo, from
  the moment the camera opened, while Many pages gives every photo a file of its own. Nothing
  showed it because auto-capture, the loop's only way to take a photo, had never fired on the
  owner's phone. Anything a long-lived effect calls or reads that changes while it runs goes
  through `rememberUpdatedState`; and a feature that has never run on a phone has not shown its
  faults by not being seen to fail.
- **A fault found on drawn pages is a fault on drawn pages** (#784, 21 Nov). The measures of
  `scan-eval --clean` said Clean scan flattens a photograph's shadows on a page of print, and
  the change is gated on them. The kept scan at hand could not confirm it: none of its twelve
  pages has a photograph, and what the photo mask did find on two of them was a thumb. That is
  why the photographs' curve runs after the finger step and leaves out what that step filled;
  put before it, the gentler curve changed what the fill saw and left 0.7 % of such a page grey.
  Before believing a figure about photographs, look for `photo_tone_share` over 0 on a page that
  has one. And the strength inside a photograph is the Photo type's, not a searched one: a
  weaker curve scores better still against a drawn photograph, which says only that the drawing
  is its own truth.
- Thresholds that came from ten photos and are waiting for more data: the detector's
  acceptance (0.5), the orientation vote (0.5 of the vote, half of the tiles), the grain floor
  (2 grey levels), the sharpening default (30 of 100).

## 8. What only the owner's photos can settle

The ten reference photos (each with what another scanner made of it) are not in the repository
and cannot be given to anyone else. Every figure "on the ten reference photos" in these
documents was measured on the machine that had them and cannot be repeated without them. For
new data the route is his kept scans (section 3).

Open until he has scanned for a while:

- how often no corner needs moving (#286's gate is 85 %), with which detector (the first count,
  7 of 12 on one re-opened scan, and how it is counted: `ANDROID_SCAN_BASELINE.md`);
- whether the orientation thresholds hold on Arabic, Latin and handwriting separately;
- whether Flatten is worth an automatic mode, and what would trigger it;
- whether sharper than the reference looks better to him, and at which setting;
- how long each stage takes on his phone after #549's changes (the 14 November figures are in
  section 1a; the log records every stage);
- whether smoothing ever runs (none of the ten photos has enough grain) and what it does then;
- whether a printed photograph among print looks right with its own tone curve (#784), and
  whether the hue of a pen or a stamp, which Clean scan moves by 5–10° on drawn pages, is seen.

## 9. Reviewing a scanner pull request

What the reviewer of this work will look for, so it is worth having ready:

- the issue it is part of, and where it departs from the issue's design and why;
- figures with what they were measured on, and a plain list of what was not verified;
- the testing option, the log fields and the kept-scan fields of section 3;
- tests that fail without the change; the JVM text tests of section 5 still pass;
- the feature's document, this file's table, and a comment on the issue, all saying the same;
- nothing from the owner's photos anywhere.
