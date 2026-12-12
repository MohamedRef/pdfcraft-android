# Scan: testing on a real phone (#288)

The scanner has been built and measured on a desktop, on drawn pages and ten reference photos.
What it does with a real camera in real light is found out on a phone. This page says how to
collect that evidence and what comes back.

Everything here is under **Settings → Diagnostics → Scanner testing** (Diagnostics is also in
Settings → About), and can be opened once **Record diagnostics log** is on.

## For the person testing

1. Turn on **Record diagnostics log**, then **Keep scans for testing**.
2. Scan as usual, for as long as you like. Move a corner where the app got it wrong; that is the
   most useful thing you can do, because the corners you leave are what the app is judged
   against. A scan you give up on is kept too.
3. **Share kept scans** makes one zip and opens the share sheet. The zip contains the photos of
   the documents you scanned, so the app asks first.
4. **Delete kept scans** when they have been sent. At most 600 MB is kept; older scans make room
   for newer ones.

Nothing is sent anywhere by the app. Kept scans are in the app's private storage and leave it
only through the share sheet.

## The testing options

One per scanner feature. The defaults are the scanner as it is meant to be used; the others
switch a feature off or put back what it replaced, so a page that comes out wrong can be pinned
on one part. While any is changed, the scan screen says so.

On the page they are grouped in the order a scan goes through (#463): Kept scans, Finding the
page, Borders, Flattening, Looks, Camera, Reports. The table below lists them by feature.

| Option | Default | The other choices |
|---|---|---|
| Shared and picked photos: show import progress and open one page in Enhance | On | Off restores the initial import dialog and Crop for a single photo. With it on, share an image to Scan to PDF or choose Scan from photos. Check that a clear sheet opens Enhance, a frame-like outline asks for review, and several pictures open the grid in order. Cancel before saving to discard the import. Scroll, edit a later page and return to the same row. |
| Find the page with | Automatic: the network (#290), or the line detector when its model is missing | Neural network only · Lines only (the detector before #290) · Nothing (the whole photo) |
| Refine edges on the full photo (#291) | On | Off: the corners are the detector's own, from its small copy of the photo |
| Ask the line detector too when the network is unsure (#290) | On | Off: the network alone, as before. On: when the network finds nothing, or an unsure page (under 0.7) with at most two sides on edges of the photo, the line detector is asked too; its page is taken with three sides on edges over nothing, all four over an unsure page. Only with the detector on Auto and Refine edges on. Log: `second_look`, `network_sides`, `lines_sides` on `photo`; the page file's `finding` has the same three |
| Refuse corners that cannot be one sheet of paper (#782) | On | Off: each corner is the surest place of its map whatever shape the four make, as before. On: the network's four corners are measured against a rectangular sheet seen by a camera (how far from a right angle its corners would be in space, in degrees: about 1 for a real page however slanted the view, 11 and more for corners taken from different sheets of a pile). Over 7 degrees they are refused; each corner's next two surest places are tried, then the turned looks, then nothing is found (and the line detector asked, as above; its page is refused by the same measure). A quad with a corner on the photo's border is not judged. The camera's live outline does the same. Log: `corner_pick`, `shapes_refused`, `skew` on `photo`, `second_look=refused`; `shape_refused` on `live_frame`, `shapes_refused` on `live_summary`; the page file's `finding` has `corner_pick`, `shapes_refused`, `skew`. Option field `sheet_check` |
| Proportions from perspective (#293) | On | Off: from the lengths of the page's sides, as before |
| Match standard paper sizes (#293) | On | Off: the page keeps the shape worked out for it |
| Show pages as they will be saved (#301) | On | Off: the scan screen shows the camera's photo with its outline, as before; nothing is previewed |
| A look for each page (#301) | On | Off: choosing a look or a strength changes every page, as before |
| Show the looks as small previews of the page (#301) | On | Off: the looks are words, as before, and no small previews are made |
| Whiteboard: brighter board and stronger marker colors (#301) | On | Off: Whiteboard is Auto color at 85, as before |
| Stop previews that are no longer needed (#301) | On | Off: an old preview runs to the end and is dropped, as before |
| Zoom the page preview (#301) | On | Off: the preview can't be zoomed and no sharper page is made |
| Keep the page's light estimate between Clean scan changes (#446) | On | Off: Clean scan and Whiteboard measure the page's light, grain and sharpening again for every strength or paper change, as before. The page looks the same either way |
| Crop with magnifier and snapping to edges (#292) | On | Off: the crop screen before #292, four corner handles on the thumbnail |
| Crop: say when Auto-detect finds nothing, and try the line detector next (#443) | On | Off: every Auto-detect press makes the same search again and nothing is said when it finds nothing, as before #443 |
| Flatten pages automatically when it makes their lines straighter (#302) | Off | On: every page is flattened by the network and kept only when its lines of text come out at least 10 % straighter (the Flatten switch still flattens without the check) |
| Trim the background left along a flattened page's edges (#302) | On | Off: a flattened page is kept as the network's grid gives it, with any strip of table along its edges |
| Book mode: cut at the gutter found in the photo (#303) | On | Off: in book mode every spread is cut at its centre line, whatever the photo shows |
| Flatten from the lines of text when the network gives nothing better (#303) | On | Off: a flattened page whose network result was missing or not kept stays straightened by its corners, as before |
| Keep the preview's flattening decision for the saved page (#549) | On | Off: the page saved at full size runs the flattening network, its check and the lines of text again, as before. On: when its preview (same photo, corners and flattening settings) is still kept, the saved page is drawn from the preview's grid, or straightened by its corners when the preview was, without running them again. The page log's `flatten_reused` and the page file's `result.flatten_reused` say whether it was |
| Keep every page's flattening decision for the scan (#549) | On | Off: only the last four previews' decisions are kept, and a memory trim drops them, as before. On: the decision of every page made in the scan (preview or full size, up to 64) is kept until the scan ends, so a page made again after its look changed, or after the app was in the background, is not flattened again; a preview takes it too. On the owner's phone on 2026-11-20 a new look on 12 pages flattened 8 of them again, 0.4–1 s each. Log: `flatten_keep_all` on `page`, with `flatten_reused` |
| Leave pages that are already flat unflattened (#549) | On | Off: in the automatic mode every page goes through the flattening network, its check and the lines of text, as before. On: a page whose four sides were found straight and whose lines of text are already straight (under half a pixel, on at least the guard's floor of lines) on the page straightened by its corners is left so, without the network. The log's `flatten_skipped_flat` and `flatten_flat_ms` and the page file's `result.flatten_skipped_flat` say when |
| Skip flattening when the page's own lines show it could not be kept (#785) | On | Off: in the automatic mode the flattening network, its check and the lines of text run on every page that is not found flat, and their page is thrown away when the check refuses it, as before. On: the page straightened by its corners is measured first, and when that measure alone settles the check (its lines could not be followed, it reads under half a pixel, or fewer than 4 lines were followed) none of the three runs. The page is the same pixel for pixel either way; only `flatten_check` loses the flattened page's figures, `bend_pct` is 0 and `line_flatten` is null for such a page. The log's `flatten_foreseen` and the page file's `result.flatten_foreseen` say when |
| Search for a slanted page at its own angle first (#785) | On | Off: when the search's first look at a photo is not sure, its six turned looks are made in the same order every time (90°, −90°, −30°, 30°, −60°, 60°), as before. On: the same six looks, the ones that would show the page most nearly upright first, going by the outline the camera showed at the shutter or else by the first look's own corners. The rules that take a look and end the search are the same: a search that finds no sure look still makes all seven and has the same answer; one that ends on a sure look ends sooner, and on another sure look of the same page than before when two turned looks are sure (on drawn sheets 2 of 10 slanted ones, the corners the same once put on the edges). The log's `look_order` and the page file's `finding.look_order` say what the order went by (`fixed`, `outline`, `first_look`); `passes` counts the looks |
| Turn pages upright (#339) | On | Off: a page stays as its corners gave it (Rotate still works) |
| Unsure pages follow their neighbors (#339) | On | Off: in a scan of several pages each page is turned by its own answer only |
| Sharpen text, in Clean scan (#299) | 30 | Off, 60 or 100. With document types on, the type's own sharpening is scaled by this level over 30 (#424): 60 is twice the type's, 100 three and a third times it, at most 100 |
| Smooth grain in dim photos, in Clean scan (#299) | On | Off |
| Draw the paper of a grainy photo white, in Clean scan (#466) | On | Off: the tone curve as it was, so a grainy page's paper shows grey specks |
| Document types in Clean scan (#299) | On | Off: the filter's own strength and the sharpening above, as before |
| Document types shape Clean scan's tone (#299) | On | Off: a type sets only strength, sharpening and paper color (no receipt gamma, no whiteboard S-curve) |
| Sharpen photos on the page gently (#299) | On | Off: only the objects the look finds itself are sharpened gently, as before |
| Keep the shadows and highlights of photographs on a page, in Clean scan (#784) | On | Off: one tone curve for the whole page, as before, so a photograph among print comes out with black shadows and white highlights |
| Suggest Flatten page or Grayscale for a document type (#299) | On | Off: no suggestion chips |
| Barcodes, stamps and soft print are not photographs (#427) | On | Off: the first photograph rule, which also reads those as photographs, so a label with a large barcode becomes a document with photographs |
| A page whose edges were not found is a Document until it is cropped (#444) | On | Off: the kind of such a page is worked out from the whole photo, table and surroundings included, as before #444 |
| Ask before Back discards a scan or Delete removes a page (#456) | On | Off: the scan screen's back arrow and Android's Back throw the whole scan away at once, and Delete removes the page at once, as before #456 |
| Page strength wins over the document type (#424) | On | Off: the document type's strength replaces the slider's, and every sharpening level but Off gives the type's own, as before #424 |
| Filter strength | Each filter's own | 20, 40, 60, 80 or 100 for every filter |
| Make every page in the background (#465) | On | Off: only the page on screen is made, the strip shows the photos, Apply to all copies only the look, and Save works each page's turn and document type out again at full size, as before #465 |
| Make two pages at once in the background (#549) | On | Off: the background queue makes one page at a time on the screen's preview thread, as before. On: it makes two at once on its own two threads; the page on screen still goes first (both are stopped for it). The `scan_ready` line's `parallel` and `most_at_once` say how the batch was made |
| Show each page at once in a quick version while it is made (#785) | On | Off: a page shows its photo until it is made, and the camera's pages button shows the photo as taken, as before. On: a page not made yet is shown in a first picture (straightened by its corners in its look, from the photo's thumbnail; no flattening, automatic turn, document type or finger removal), which the page replaces when it is made. Saved pages are the same either way. `page_first` lines, and `first_ms` on `page_ready` and `scan_ready` |
| Open a finished scan as continuous pages (#786) | On | Off: the document screen is the grid alone, as before, with no Organize pages / View pages button and no Edit on the bar. On: it opens on the pages one under the other with "Page n of m"; Organize pages shows the grid and View pages comes back to the same page. Saved pages are the same either way. `doc_shown` says `view`, `route` and `anchor`; `doc_view`, `doc_page_ready` and `doc_pages_ready` are logged |
| Review pages, Undo and Done as separate camera buttons (#780) | On | Off: the camera's bottom bar as before, one thumbnail with the count that is also Done. On: Import, Review pages, the shutter, Undo and Done each in a place of its own; a line under the viewfinder confirms each photo and counts the pages; a button that cannot act says why. Needs "Camera modes, icon bar and zoom" on. Log: `camera_action`, `camera_page` |
| Review pages opens the pages, with Back to camera (#780) | On | Off: Review pages shows the newest page in Enhance, and the camera comes back with More, then Add page. On: it shows the scan's pages one under the other on the newest page, with one Back to camera button above the bar (Android's Back does the same); the camera comes back with its count and Undo as they were. Needs "Scan screens in steps" and "Open a finished scan as continuous pages" |
| Make two pages at once at Save (#549) | On | Off: Save PDF and Share make the pages not ready yet one after another, as before. On: two at once, each taking the next page in the scan's order (the `saved` and `share` lines say `save_lanes` and `save_most_at_once`) |
| Make full-size pages before Save (#504) | On | Off: Save PDF, Share and Save to gallery make every page at full size when pressed ("Cleaning up page n of m"), as before #504. On: each page is made at full size in the background once its preview is ready (not while the camera is open or a preview is being made) and Save takes it, finishing only the pages not ready ("Finishing page n of m"). Needs "Make every page in the background" |
| Pages ready at every size before Save (#528) | On | Off: a page made ahead is stored at the remembered size only, and picking another size on the sheet makes every page again, as with #505. On: each page made ahead is stored at all four sizes from one making, so any size is ready; the sheet's estimate adds the pages' own sizes. Needs "Make full-size pages before Save" and the automatic encoding |
| Clean scan applies its suggestions by itself, with Undo (#466) | On | Off: a receipt's Grayscale is a chip to tap, and the looks strip starts with Original, as before #466 |
| Flatten pages automatically when it makes their lines straighter (#302, #466) | On | Off: a page is flattened only when its Flatten page switch is on, as before #466. On, a page with no Flatten page choice is flattened through #302's guarded check, kept only when straighter, with "Flattened · Undo"; Undo sets that page's Flatten page off |
| Remove fingers at the page's edge (#466) | On | Off: fingers holding the page stay on it, as before #466. On, they are found on Clean scan's output at strength 40 or more and papered over, with "Finger removed · Undo" |
| Flatten page (#302) | Off | On, with the switch on the scan screen itself |
| Report moiré, fingers, glare and stains in kept scans (#305, #306) | Off | On: each kept page is also run through the two research detectors, and what they see goes to the log (`inspect`) and the page file (`inspect`). No page changes |
| Scan with (#294) | PdfCraft camera | Phone's camera app (also in Settings → Scan; the same setting) |
| Page outline in the camera (#295) | On | Off: no frames are analysed, the camera is as in #294 |
| Auto-capture (#296) | On | Off: only the shutter takes photos. Needs the page outline; also switched in the camera's top bar |
| Low-light merge (#297) | Auto | Always: a burst of 4 merged in any light. Off: one photo, as in #296. Also in Settings ▸ Scan |
| Camera modes (One page, Many pages, Book), icon bar and zoom (#457) | On | Off: the camera's bars before #457: words in the top bar, no modes (every photo is added until Done), Import only before the first page, no grid and no zoom, and the permission page's four text buttons |
| Live outline tries turned looks (#295) | On | Off: every frame is looked at as it is, as before. On: while nothing is found, each frame's one look takes the next of the still search's turns (90, −90, −30, 30, −60, 60); the turn that finds the page is kept, and held two frames once the page is lost. Each frame still costs one look. Log: `angle` on `live_frame`, `found_turned` on `live_summary` |
| Auto-capture eased (#296) | On | Off: as before: the steady test counts a confidence of 0.6 as sure, and More light starts under a mean luma of 55. On: 0.5 and 40. On the owner's phone on 2026-11-20 auto-capture took none of 11 photos; at the shutter the advice was Hold still 5 times and More light twice, never Ready. Log: `live_hints` when the camera closes |
| Capture checks (#781) | On | Off: as before. On: the page a photo is of is the one in view when it was asked for, not when its file is written (so a page laid down during the capture is still taken by itself, and the outline kept with the photo is the photo's); a page not known at the shutter is learned from the first one seen after; an automatic photo that failed, or of a page a hand passed over, is not taken again by itself; a tap on the viewfinder no longer lets a photo that waits for its focus go early. No limit or timing differs. Log: `camera_auto_phase` with `why`, `camera_auto_rearm`, `camera_auto_summary` |
| Scan screens in steps (#455, #458) | On | Off: today's single scan screen. On: in One page mode, and after importing one photo, Adjust borders opens straight after the photo (Retake, Rotate left, Rotate right, Whole photo ⇄ Auto, Next); Crop on the scan screen opens the same screen with Done. Next goes to Enhance (#459): the page fills the screen above a strip of looks (56×72 tiles) and a bar of Retake, Borders, Rotate, Delete and More; ‹ › and a sideways swipe go between pages; the sliders button opens Strength, Paper color, Document type and Flatten page in a sheet; what was turned or done automatically (each with Undo), a document type's suggestion (one chip that can be dismissed; none for what the automatic look decides) and the compare hint sit in one line between the page and the looks, which scrolls sideways; nothing stays over the page (#493). Done on Enhance (and Back) goes to the document screen (#460): the pages in a grid, a tap opens one in Enhance, holding one and dragging moves it, holding without moving selects it (Rotate and Delete then work on the selected pages, Delete asks first); the name at the top renames the scan; Add page, Import, Share (the PDF to Android's share sheet, nothing saved) and Save PDF. Save to gallery (#470) is in ⋮ for every page and in the selection's bar for the selected ones: the pages as in the PDF go into Pictures/PdfCraft. Camera Done in Many pages or Book, and importing several photos, go straight to it |
| Recent scans to edit again (#461) | On | Off: the photos are deleted once the PDF is written, as before. On (with Settings ▸ Scanner ▸ "Keep recent scans to edit again" also on): a scan saved as a new PDF keeps its photos and each page's corners, look, strength, turn and flattening in the app's own storage, for the last 10 scans. Tools ▸ Recent scans lists them; a tap copies the photos back and opens the document screen, and Save PDF writes a new PDF and replaces that entry. Pages going into an open document are not kept. Settings ▸ Scanner ▸ Delete recent scans removes them all. |
| Edit a saved scan from its PDF (#513) | On | Off: the viewer offers nothing for a scan's PDF, as before. On: Save PDF writes the kept scan's id into the PDF (custom document property `PdfCraftScan`). In the viewer, a tap on a page of such a PDF with no tool out shows the page alone with **Edit**; Edit opens the kept scan on that page in Enhance, with every screen a new scan has; the document screen's main button reads "Save to this PDF", and it replaces only the pages that changed in the same file and saves it. Pages added go at the end, pages deleted go from the end; when borders, turn or the order changed on pages that carry comments, the app asks whether to keep them. When the kept scan is gone or pages were added or removed in the PDF since, Edit falls back to "Edit as scan". "Edit as scan" (a selected image ▸ More, in Edit PDF) works on any page that is one image covering it: the image becomes the photo of a one-page scan, and Done replaces that page. |
| Pull borders onto the page's edges while dragging (#514) | On | Off: a held corner or side follows the finger and the snap happens only when it is let go, as before. On: while a corner or side is held, an edge of the paper within the catch distance (`pull_catch`, 12 dp since #773, 20 with the gentle snap off) pulls it on with a tick; it lets go once the finger is past the release distance (`pull_release`, 20 dp since #773, 32 with it off). A corner whose two sides were both found goes to their meeting point. A side whose corner reaches the photo's border slides along it. A shape that can't be a page turns the lines red and says so. A pull also snaps on release after holding still |
| Gentle snap on Adjust borders (#773) | On | Off: as before #773: the pull catches from 20 dp and lets go at 32 dp, and every lift snaps the held sides. On: it catches from `pull_catch` (12 dp) and lets go at `pull_release` (20 dp), and a lift snaps only a handle the pull had on an edge; one pulled free, or never caught, stays where the finger put it. The testing values saved before #773 under `catch_dp` and `release_dp` (the old defaults) are not read. The owner found the snap too strong on 2026-11-20 and turned Snap off on 6 of 10 pages. Log: `snaps_free`, `gentle_snap`, `catch_dp` and `release_dp` on `crop` |
| Borders and looks for several pages at once (#515) | On | Off: the document screen's selection has Rotate, Save to gallery and Delete, ⋮ Select pages starts with nothing ticked, and nothing is offered after an import, as before. On: the selection also has Borders and Look. Borders goes through the chosen pages on Adjust borders with Page N of M, Previous and Next (Done on the last page) and a sideways swipe on the photo that does not start on a handle; Back ends the pass, keeping the pages already left. Look opens Enhance on the first chosen page with a line saying how many pages the look goes to; the look picked goes to those pages only. An import of two or more photos shows "Check the borders of N pages" on the document screen. Pages with markup are asked about once (Keep leaves them out of the pass) |
| Offer to check pages the app is unsure of (#758) | On | Off: only an import of several photos offers a check, as before. On: the document screen says "N pages may have the wrong borders" with Check, for the pages whose page wasn't found or was found under the detector's sure mark (0.7) and whose borders nobody has looked at (moved a corner, or left Adjust borders with Done). Check opens the borders pass (#515) on those pages only; the close hides the line until another page is unsure. Needs "Borders and looks for several pages at once" and the screens in steps. Kept page file: `unsure` |
| Mark pages whose borders need a check, and ask before saving them (#783) | On | Off: the offer of #758 alone, as before: nothing on the page's tile, Save PDF and Share store a whole photo without a word, a reopened draft forgets which pages were unsure, a search that answers late replaces corners already set, and Back in a borders pass drops the corners moved on the page shown. On: such a page says "Check borders" on its tile (also after the offer is closed), the offer comes before the one after an import, Save PDF and Share ask first (Check, Save anyway, Cancel), the draft keeps each page's state, the pass says "n of m to check" and why the page is shown, and Back asks Keep or Discard for moved corners. Needs "Offer to check pages the app is unsure of", "Borders and looks for several pages at once" and the screens in steps. Page file: `review` (`pending`, `sure`, `unsure`, `not_found`, `failed`, `checked`, `none`, `unknown`) and `options.review_borders` |
| A scan's pages share one paper size (#759) | On | Off: each page is matched to a paper on its own, within 3 %, as before. On: a page with an outline of its own takes the paper most of the scan's other sure pages came out at (two at least, and more than half) when its shape is within 10 % of it. The whole photo of a page not found keeps its own shape. Kept page file: `paper_hint` |
| ID card only for a sure outline (#759) | On | Off: any card-shaped page is an ID card, as before. On: a page whose outline is unsure (#758: not found, or found under the detector's sure mark and not looked at) is never matched to ID card; it keeps its measured shape. A reopened scan keeps no search, so its pages count as sure. Kept page file: `card_paper` |
| Every scanner tool in reach (#516) | On | Off: Enhance's bar is Retake, Borders, Rotate, Delete, More with Markup in More; Markup opens on the pen; the document screen has no Select in its top bar and its ⋮ has Select pages, Rename and Save pages to gallery; Home has no row of scans, as before. On: Enhance's bar is Borders, Markup, Rotate, Retake, More and Delete is on the top bar; Markup opens on the tool last used; Select is beside ⋮; ⋮ also has Extract text and Print, which make the scan as Save would without saving it; Home shows the last scans (with Recent scans kept) |
| Markup on scan pages (#495) | On | Off: Enhance's More has no Markup or Clear markup, and no page is drawn with its marks, as before. On: Markup opens the page with Erase, Pen, Highlighter and Text; the marks are drawn after the look on the preview, the saved page, Share and the gallery (`docs/ANDROID_SCAN_MARKUP.md`). |
| Markup ink drawn on the screen, Undo at once, Remove marks (#520) | On | Off: the engine draws the page again after every stroke, Undo shows when it is drawn, one sample a frame, no ring, no Remove marks, a finger always draws, as in #495 and #503. On: pen, highlighter and Color strokes are drawn on the screen and the engine only draws for the paper and edge fills; every pen sample is used; a ring shows the eraser's size; Remove marks takes back one's own strokes; with the viewer's Pen only on, a finger moves the page. Since the follow-up: the engine makes the page once without strokes and draws the paper fills on it alone, a patch at a time, the latest winning; a pen takes each sample's own pressure and gets the predicted tail; a slider sets each tool's size (Text keeps its three sizes) |

Settings → **Scanner models** (#289) lists each model with its state; while the log is
recorded it also has **Copy the models again**, which copies every model out of the app anew
(see `docs/ANDROID_SCAN_MODELS.md`).

**Time a document model from a file (testing only)** (#304) times a model file picked on the phone
and writes the times to the log; it changes no page and keeps no file (see
`docs/ANDROID_SCAN_MAX_QUALITY.md`).

**Reset scanner testing options** puts them back. Keeping scans and the detectors' report are
not among them: they change no page.

## What a kept scan is

One folder per scan, named for when it was saved or discarded (`20261112-081500`). Per page:

- `page-01.jpg`: the camera's file, byte for byte.
- `page-01.json`: the page's facts (below).
- `page-01.out.jpg` or `.png`: the page as the app made it. Saved scans only.

The zip also holds `diagnostics.txt`, the diagnostics log as **Share diagnostics log** writes it.

```json
{
 "corners": [0.11, 0.08, 0.93, 0.10, 0.95, 0.91, 0.07, 0.89],
 "kind": "other", "paper": "unknown", "curved": false, "notes": "", "checked": false,
 "app": "0.0.26-beta (26001)",
 "outcome": "saved",
 "found": [0.11, 0.08, 0.93, 0.10, 0.95, 0.90, 0.07, 0.89],
 "finding": {"source": "model", "confidence": 0.835, "angle": 0, "passes": 1, "refined_sides": 4, "curved_sides": 0, "curved_opposite": false},
 "look": "auto", "strength": 60, "flatten": false, "flatten_chosen": null,
 "options": {"finder": "auto", "refine": true, "side_proportions": false, "snap_paper": true, "strength_override": null, "upright": true,
             "sharpen": 30, "denoise": true, "grain_white": true, "preview": true, "crop_tools": true, "flatten_auto": true, "flatten_trim": true, "flatten_line_floor": true, "settle_turns": true, "presets": true, "strict_gutter": true, "strict_photo": true, "strict_book": true, "book_gutter": true, "line_flatten": true, "flatten_reuse": true, "skip_flat": true, "parallel_pages": true,
             "look_per_page": true, "look_strip": true, "whiteboard_look": true, "preview_stop": true,
             "preview_zoom": true, "look_reuse": true, "first_picture": true, "continuous_pages": true,
             "camera_buttons": true, "review_return": true, "capture_guards": true,
             "photo_tone": true, "flatten_foresee": true, "order_looks": true},
 "document_type": {"preset": "receipt", "chosen": false, "strength": 80, "sharpen": 35, "keep_paper": false, "suggest_flatten": false,
                   "suggest_greyscale": true, "ratio": 3.0, "ink_share": 0.043, "colour_ink_share": 0.0, "photo_share": 0.0,
                   "stroke_mm": 0.339, "bright_share": 0.0, "gutter_band": false, "gutter_loose": false, "gutter_cover": 0.0,
                   "photo_loose": 0.0, "whole_photo": false, "book_loose": false, "curved_opposite": false, "book_mode": false},
 "turns": {"manual": null, "auto": true, "total": 3, "followed": false, "source": "classifier"},
 "capture": {"source": "in_app", "mp10": 499, "width": 8160, "height": 6120, "exposure_index": -1, "exposure_step_milli": 333,
             "torch": false, "focused": true, "rotation": 0, "capture_ms": 640, "live": true, "live_found": true,
             "live_stable": true, "live_hint": "ready", "preview_quad": [0.11, 0.08, 0.93, 0.10, 0.95, 0.90, 0.07, 0.89],
             "auto_on": true, "auto_shot": true, "sharpness": 1.235, "sharpness_blurred_unverified": false, "sharpness_ms": 85,
             "merge": null, "mode": "batch", "zoom": 1.0, "grid": false,
             "live_wanted": "ready", "focus_via": "focused", "focus_wait_ms": 310, "shot_ms": 330, "since_shot_ms": 5200,
             "auto_phase": "arming", "signature_known": true, "capture_guards": true},
 "preview": {"shown": true, "reused": true, "ms": 31, "width": 905, "height": 1280, "look": "auto",
             "light_reused": true, "look_parts_ms": {"look_tone": 21}},
 "models": {"edges": "ready", "flatten": "ready", "upright": "ready"},
 "crop": {"visits": 1, "corner_drags": 2, "side_drags": 1, "snaps_asked": 3, "snaps_taken": 2, "snaps_held": 0, "snaps_failed": 0,
          "snap_ms_max": 85, "nudges": 0, "detects": 0, "detects_found": 0, "detects_other": 0,
          "detects_skipped": 0, "whole_photo": 0, "resets": 0,
          "loupe_decodes": 6, "snap": true, "ms": 9100, "moved_pct": 1.235,
          "corners_off": 0},
 "page_look": {"id": "clean", "strength": null, "level": 60, "per_page": true, "paper": "auto"},
 "strength_applied": {"strength": 80, "source": "kind", "fixed": false},
 "book": {"half": "right", "gutter_found": true, "gutter_top": 0.4712, "gutter_bottom": 0.4790, "confidence": 0.62, "order": "rtl"},
 "result": {"file": "page-01.out.jpg", "width": 1654, "height": 2339, "format": "jpeg", "dpi": 200.0,
            "paper": "a4", "aspect": "known_focal", "focal_mismatch": false, "flattened": false, "bend_pct": 0.0,
            "quarter_turns": 3,
            "orientation": {"quarter_turns": 3, "confidence": 0.81, "agreement": 1.0, "tiles": 4, "sure": true},
            "noise": 0.33, "flatten_check": null, "flatten_trim": null, "line_flatten": null, "flatten_reused": false, "flatten_skipped_flat": false,
            "photo_tone_share": 0.0, "photo_tone_fingers": 0, "flatten_foreseen": false}
}
```

The first five keys are the scan test set's format (#288, section 1), so a kept scan is a test
set entry as it stands. `corners` are where the person left the corners: 8 shares of the upright
photo, top-left, top-right, bottom-right, bottom-left. `checked` is always written `false`: the
corners become ground truth only once someone has looked at them on the photo and set it to `true`
(#425), and `scan-eval` leaves the page out of its measures until then. `found` is what the app found by itself,
or `null`. `outcome` is `saved` or `discarded`; a discarded page has no `look`, `strength` or
`result`. `preview` is the last preview the scan screen made of the page before it was saved
(#301): `shown` is false when none was (the option off, or Save tapped before it was ready),
`reused` whether its straightened page was kept from an earlier preview, `ms` the time from the
request to the result, `light_reused` whether Clean scan or Whiteboard found the page's light
estimate kept from an earlier look (#446) and `look_parts_ms` the parts of that look that ran
(`look_light`, `look_noise`, `look_denoise`, `look_sharpen`, `look_tone`, and `look_photo_tone`
when photographs got their own curve, #784; only the tone when the estimate was kept), and `look` the filter it showed, which can differ from the one saved when
the filter was changed and saved before the new preview came. `page_look` is the page's own look
as the scan screen left it (#301): `id` (`original`, `clean`, `colour`, `greyscale`, `whiteboard`
or `bw`; Auto color and Whiteboard share the native `colour` look, so `look` alone can't tell
them apart), `strength` set with the slider (`null` for the look's own), the `level` it was made
at before any testing option, whether each page had its own (`per_page`), and the `paper`
chosen for Clean scan and Whiteboard (`auto`, `white` or `keep`). `strength_applied` is the
strength the saved page was really made at (#424): `source` is `lab` (the testing option),
`page` (the slider), `kind` (the document type's, while the slider was not moved) or `look`;
`fixed` says the document type did not replace it; `null` when no page was made. `crop` is what happened on the crop
screen (#292), added up over every time the page was cropped with Done, or `null` when it never
was: drags of corners and of sides, snaps asked for, taken, skipped by holding still and failed,
the longest snap, keyboard and TalkBack moves, Auto-detect (and from #443 `detects_other`, the
presses that tried the line detector after an empty search, and `detects_skipped`, those that did
not search because every search had found nothing), No crop and Reset, magnifier regions
decoded, whether Snap was on, the time spent, and `moved_pct`, the largest corner move from where
the screen opened in % of the photo's diagonal, and `corners_off`, how many corners were left off
the photo the last time (#291). `models` says which models the engine accepted when the page
was kept (#289): `ready`, `missing` or `corrupt` for each, or `null` when that could not be read. It is not kept if the app is closed by Android
before the scan is saved.
`capture` says how the photo was taken (#294, `docs/ANDROID_SCAN_CAMERA.md`): `source` is
`in_app`, `phone_app` or `import`; the still's size and exposure are known for `in_app` only. It is
`null` when the capture is not known, as for a scan Android restored after closing the app.
From #295 it also holds the live outline at the shutter (`ANDROID_SCAN_LIVE.md`): whether it was
on (`live`), showed a page, was steady, the advice shown (`live_hint`) and the outline itself
(`preview_quad`, 8 shares of the upright frame, or `null`).
From #296 (`ANDROID_SCAN_AUTO.md`): whether auto-capture was on (`auto_on`) and took this photo
(`auto_shot`), and the photo's `sharpness` score inside the outline (`null` until measured or when
it failed), `sharpness_blurred_unverified` and `sharpness_ms`. The blur flag is recorded only: it
does not detect motion blur and its threshold comes from drawn pages, so nothing acts on it.
From #297 (`ANDROID_SCAN_MERGE.md`): `merge` is `null` for one photo, or the low-light burst's
facts: `why`, `frames`, `found`, `merged`, `used`, `rejected_blur`, `rejected_align`,
`psnr_gain_tenths_db`, `burst_ms`, `find_ms`, `merge_ms` and `fallback`. A merged page's
`preview_quad` is `null`: the page is already straightened.
From #457: the camera's `mode` (`single`, `batch` or `book`; `null` for the phone's camera app
and imports, and `batch` or `book` with the testing option "Camera modes" off), the `zoom` the
photo was taken at (1.0 for none) and whether the `grid` was showing.

`inspect` is what the research detectors saw on the page when their report is on (#305, #306):
`moire` (`kind`, `period`, `tiles`, `busy_tiles`, `periodic_tiles`), `fingers`, `glare` and
`stains` (`count`, `over_print`, `area`; `null` when the search could not run), `flagged` and
`timings_ms`; `null` when the report is off. Every `inspect` line in the log has the same, flat.

`turns` says which way up the page was saved (#339): `manual` is the
person's own turn from Rotate or Undo (0–3 clockwise, `null` when they gave none), `auto` the
ordinary setting "Turn pages upright automatically", `total` the turn the page was saved with,
`followed` whether it took its neighbours' turn, and `source` one of `manual`, `neighbours`,
`classifier` or `off`. `result.quarter_turns` and `result.orientation` stay the classifier's own
answer, also for a page that then followed its neighbours. `document_type` is the kind Clean scan
took the page for (#299), whether the person chose it, the kind's settings and what the page
measured as (`stroke_mm` -1 when there is no ink); `null` for the other filters or with the option
off. `scan_replay` keeps a chosen kind and works an automatic one out again. `gallery_saved` (#470) is true when the page was saved to the gallery's PdfCraft album before the scan ended. `made_full_before_save` (#504) is true when the page's full-size result was already made when Save was pressed, false when Save made it, and null with `fullPagesAhead` off. `stored_from_made` (#528) is true when the page was stored at the size picked from the page made ahead, without making it again. `from_recent` (#461) is true when the scan was opened again from Recent scans. `edited_from_viewer` (#513) is true when the scan was opened from its PDF in the viewer, and `source` says from what (`kept`: the kept scan; `picture`: the page's own image through Edit as scan; `null` otherwise). `marks` (#495) counts the marks made by hand on the page (`pen`, `highlighter`, `erase`, `text`, `total`) with `erased_share`, the share of the saved page the eraser painted; `null` for a page without marks. The strokes and the words are never written. `position` (#460) is the page's place in the scan's order when it was saved or discarded, counted from 1: pages can be moved on the document screen, so the order is written down rather than taken from the file names. `discard` (#456) is set on a page of a discarded scan: whether the person was `asked` before it went (false with the testing option off) and how many `pages` the scan had; `null` on a saved page. `options.ask_discard` is the testing option. `document_type_source` (#444) says where the kind came from: `chosen`, `measured`, `off`, or `no_outline` for a page whose outline was not found and which was not cropped; such a page is made a Document (its `document_type.chosen` is true, since the app chose it) while `document_type`'s measurements still say what the whole photo read as. `made_before_shown` (#465) is true when the page was made in the background before it was first opened (or saved without being opened), false when it was opened first, and `null` with that testing option off; `shown_kept` is what Save kept from the page as shown: `turns` (the classifier's turn, `null` when the person turned the page) and `preset` (the document type Clean scan measured, `null` when chosen), or `null` when nothing was kept. A page whose `shown_kept.preset` is set has `document_type.chosen` true, since it was asked as that type. `book` is set on a page that is half of a photographed book spread (#303): which `half`, whether a dark gutter was found (`gutter_found`; false means the cut is the centre line), where the cut crosses the straightened spread's top and bottom edges as shares of its width, the gutter's `confidence`, and the page `order` in force (`ltr` or `rtl`). It is `null` for a page of its own. The two halves of a spread are kept as two pages, each with its own copy of the one photo, and their `corners` and `found` are the half's own outline. `auto_decisions` (#466) is what the automatic look decided for the page: `kind`, `turned`, `flattened`, `flatten_why`, `suggestion_applied`, `undone`, and the finger step's `fingers`, `fingers_over_print`, `fingers_filled` and `fingers_ms` (-1 when it did not run). `first_picture` (#785) is the first picture the page was shown in while it was made (`made`, `ms`, `from_copy`, `width`, `height`, `turn_known`), `null` when none was asked; it is never the page that was saved. `document_view` (#786) is the document screen when the page was kept: `view` (`pages` or `grid`), `route` (what opened the screen last), `toggles` (how often the view was switched in this scan), `shown` (the continuous view drew this page), `shown_as` (what the page was when it was first drawn: `ready`, `working`, `waiting`, `failed`, `photo`; `null` when not drawn) and `ready_ms` (from first drawn to made; 0 when it already was, -1 when it was not made while in sight); `null` with the testing option off.

## On the desktop

Unzip outside the repository (the folders hold someone's documents) and run

```sh
cargo run --release -p pdfcraft-scan --example scan_replay -- <folder> [out_dir]
```

For every page it prints how far the corners the phone found were from where they were left, and
how far this build's detector is, as the largest corner distance in % of the photo's diagonal.
0.5 % or less counts as "no corner needed moving". With `out_dir` each page is made again from
the photo with the corners, look and options its file records, and the size is compared with
what the phone made. This is how a change to the detector or a filter is checked against every
photo collected so far.

`scan_replay` prints a line per page. For figures that can be quoted (counts, shares and the
spread of every time in the page files and the log, and nothing of a page) run
`python3 -I tools/scan-eval/kept_scan_summary.py <folder>`; the runs it is meant for are in
[ANDROID_SCAN_BASELINE.md](ANDROID_SCAN_BASELINE.md). `scan_replay` does not make the second look
(#290), so its "this build" column is the network's answer alone.

`scan_first_timing -- <folder> [threads] [out_dir]` (#785) makes each page as the scan screen's
preview and as its first picture, and prints every stage's time on the desktop.

## In the diagnostics log

Besides what `docs/ANDROID_DIAGNOSTICS_LOG.md` lists for `scan`: every `photo` line carries the
`finder` and `refine` in force and what book mode did (#303: `book`, and when it is on
`book_order`, `book_gutter_search`, `book_split`, `gutter_found`, `gutter_top`, `gutter_bottom`,
`gutter_confidence`, `book_ms`), every `page` line which `book_half` it is (`left`, `right` or
`none`), every `page` line the `strength` used, `side_proportions`,
`snap_paper`, `upright`, `sharpen` and `denoise`, `photo_tone` with what it did (#784:
`photo_tone_share`, the share of the photo mask's blocks given the photographs' own curve, and
`photo_tone_fingers`, how many groups of them were left out because the finger step filled
something there; -1 for the other filters; the page file's `result` has the same two, null when
it did not run), `grain_white` with what Clean scan measured for
it (#466: `paper_spread`, how much the paper varies after its light is divided out, and
`white_point`, the level from which paper was drawn white; -1 for the other filters; the page
file's `result` has the same two, null for the other filters), and how its turn was decided (#339:
`auto_upright`, `turns_manual` (-1 for none), `turns`, `turn_source`, `settle_turns`, `followed`);
every press of Rotate or of Undo on the "Turned upright" chip is a `turn` line (`index`, `action`
`rotate` or `undo`, `auto_turns`, `turns`); every `preview` line (#301) says which page and
filter, whether the preview was `made`, whether the straightened page was `reused`, the total `ms`
and the native stages (`preview_base_ms`, `decode_ms`, `rectify_ms`, `preview_look_ms`, and the others
the page needed; for Clean scan and Whiteboard also the look's parts that ran, #446:
`preview_look_light_ms` (the light estimate), `preview_look_noise_ms`, `preview_look_denoise_ms`,
`preview_look_sharpen_ms` and `preview_look_tone_ms`, with `look_reuse` (the testing option) and
`light_reused` (the estimate was kept from an earlier look of the page)), its `width` and `height`, `quarter_turns` and `flattened`, and the page's own
`look`, the `strength` it was made at, where that came from (`strength_source`: `look`, `page` or
`lab`) and whether it waited for the slider to settle (`settled`); every `page` line its `look`,
`look_per_page`, `strength_source` and whether its look differs from the first page's
(`look_differs`); a `looks_strip` line for each run of the looks strip (`asked`, `made`,
`reused`, `ms`, `slowest_ms`), a `look_chosen` line when a look, a strength (once the slider is let
go) or Reset look is chosen, `look_applied_all` for Apply to all, and `save_cancelled` when Save is
stopped (`pages`, `made`, `ms`); `paper` and `whiteboard_look` on every `page` and `preview`
line, `preview_stopped` (`index`, `ms`) when an old preview was stopped for a newer one, and
`preview_detail` (`index`, `made`, `reused`, `ms`, `width`, `height`) for the sharper page made
when zoomed in; the `saved` line `looks_mixed` and `unenhanced`; every `crop` line
(#292) the page's `index`, whether it was left with Done, and the counts of its `crop` object;
every `crop_snap` line whether a `corner` or `side` was let go, how many `sides` were asked for and
how many were `refined` or `curved`, whether the snap was `taken`, `stale` (another drag had
started) or `failed`, and its `ms`, and from #514 `when` (`release`, or `drag` for a pull while dragging with its `target` (`edge` or `corner`), `distance_dp`, `held_ms` and `let_go` (`none` when caught, `pulled` or `lifted`)); the `crop` object's `catches`, `pulled_free`, `bad_shapes` and `sides_on_edge` (each side, top, right, bottom, left, in the page file; a count in the log); every `crop_detect` line whether Auto-detect `found` a page,
its `source` and `ms`, and from #443 the `finder` used (`none` when the press did not search),
`other`, `skipped`, the line shown as `note` (`none`, `none_other`, `already`, `found_other`,
`failed`, or `none_shown` when no line was shown) and the testing option `detect_note`; every `page` and `preview` line `flatten_auto` and, from
#302's check, `flatten_checked`, `flatten_kept`, `flatten_why`, `straight_px`, `straight_flat_px`
(tenths of a pixel, -1 when not measured), `straight_lines` and `straight_flat_lines`, the
person's own Flatten page choice `flatten_page` (`on`, `off`, `none`) and the border trim
(`flatten_trim`, `trim_looked`, `trimmed`, `trim_left_pct`, `trim_top_pct`, `trim_right_pct`,
`trim_bottom_pct`), and from #303's text-line fallback `line_flatten`, `line_ran`, `line_gave_up`,
`line_kept`, `line_why`, `line_lines`, `line_points`, `line_steps`, `line_alpha`, `line_beta`,
`line_rms_before`, `line_rms_after`, `line_px` and `line_flat_px` (see
`docs/ANDROID_SCAN_FLATTEN_LINES.md`); a `flatten_page` line for each tap of the Flatten page switch; every `model_files` line (#289) what the models check copied and why
(`copied`, `kept`, `failed`, `new`, `changed`, `size`, `unrecorded`, `forced`, `ms`), and while
the log is recorded a `model_states` line with each model's state; a `model_download` or
`model_removed` line for an optional model (none yet); a `model_timing` line (#304) when a picked model file is timed (fields in
`docs/ANDROID_SCAN_MAX_QUALITY.md`); `test_options` is written when an option is changed, `tests_shared` (pages, bytes)
when the zip is handed out, a `discard` line (#456) when the scan is thrown away or the person
answers Keep scanning (`pages`, `asked`, `confirmed`) and a `page_delete` line when a page is
deleted or the person cancels its question (`index` from 1, `pages` before the delete, `asked`,
`confirmed`), and `tests_cleared` when the kept scans are deleted. The log itself
still holds no file name, path or document content.

## Not verified

The sheet check (#782) was measured on a desktop on one pile of the owner's (12 photos of
2026-11-19) and on the drawn photos; it has not run on a phone. Its limit of 7 degrees rests on
those photos alone.

None of this has run on a phone: the Kotlin is checked by CI's build and unit tests, the Rust
options and the replay tool by tests and by hand on a desktop.

## Check for smaller sheets and adjust corners in still photos

In Scanner testing, turn **Check for smaller sheets and adjust corners in still photos** off,
import a file, turn it on and import the same file again. Compare the initial proposals before
moving a handle. Check a small card on a large desk, a complete sheet with all four sides visible,
a page that runs out of the frame and a close-up with a printed box. The box should stay inside
the page. A detected inner outline should have four supported sides.

Switch off the second finder. The label should change to **Adjust corners in still photos**
without changing the switch value. There is no search for a smaller sheet in this mode.
Small adjustments to clear paper edges remain available. Turning this option off restores the
previous network proposal. The camera preview, manual handles and existing crops are unchanged.

Try a nearly frame-filling page with a printed box, a small central card, and a page at each
quarter turn. Check `extra_views`, `chosen_view`, `inner_sheet` and `edges_fitted` in the
`still_corner_model` event. With the second finder off there must be zero extra views.
The first proposal may still win after several unsuccessful checks. When keeping test scans
the page file also records the proposal before trim. Disable keeping for normal use.

## Fewer still-photo passes and colour speckles

Under Scanner testing, leave both experiments off to reproduce the existing settings.

1. Enable the second finder and still-photo adjustment. Turn on **Use fewer passes for difficult still photos (experimental)** and import the same oblique, clipped and distant pages. Compare `extra_views`, `chosen_view` and all four corners before moving handles. Fewer passes can change which sheet wins. Switching either prerequisite off hides the switch and disables the extra search.
2. Turn on **Remove Shadows: reduce color speckles in dark areas (experimental)**. Compare the same dark page with the switch off and on, keeping the softer white switch fixed. Check isolated coloured dots, marks in pencil, stamps and photographs. Check that a fresh render uses the new setting. Review `speckles_reduced` on a full page. A count of zero is valid.
3. With test storage explicitly enabled, inspect the options in the saved corner record. A qualifying Remove Shadows render also writes a small decision record without another photo. Disable keeping and both experiments after the test.

## Overlapping sheets and distant cards in imported photos

1. Leave both the second page finder and still-photo edge adjustment on. The new option
   appears below them and defaults to off. The two earlier experimental options can stay off.
2. Import a photo with two visible sheets, a small colored card and a single page with an
   inset printed panel. Import each again with **Look for overlapping sheets and small
   colored cards in imported photos** on. Compare the original corners before manually editing.
3. Check whether the central sheet on top is selected, the whole card remains visible and the
   inset panel is left alone. Try an off-centre sheet and a dark desk as well. When the new
   proposal is wrong, return to Crop, adjust the corners and switch the experiment off before
   importing more pages. Toggling it never edits saved pages.
4. With diagnostics enabled, look at `chosen_view` and `extra_views` for `still_corner_model`.
   See ANDROID_DIAGNOSTICS_LOG.md for the two new values. Scan keeping is optional.
