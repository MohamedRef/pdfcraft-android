# Document tabs and split view (#138, #139)

## What the reader sees

- **Tabs.** Opening a document while another is open keeps the first one open in a tab instead of
  closing it. With two or more documents open, a tab strip shows under the top bar: tap a tab to
  bring its document to the front, × to close it, + to open another document from Home. The More
  menu (⋮) also has **Open another document**, so the first second tab can be opened from a
  single document.
- **Reopen (#1421).** Closing a tab (× on the strip or a card, Ctrl+W) says which document was closed,
  with **Reopen** for the time the message shows: the tab returns to the place it had. The document
  that was in front opens again on its page; one from behind comes back without leaving what is
  being read, and opens when chosen. Back with a single document, and Close all or Close others
  (which ask first), show no such message. Undo steps of the closed document don't come back.
- A tab comes back with its page, zoom, Reading Mode and the tool it was left in.
- **Back** with other tabs open goes to Home and keeps every tab. Home then shows "N open
  documents" with **Back to documents** and **Close all**. With a single document, or a document
  another app opened, Back closes it as before.
- **Keyboard (DeX, tablets with a keyboard):** Ctrl+Tab and Ctrl+Shift+Tab switch tabs, Ctrl+W
  closes the tab in front. They follow the Keyboard shortcuts setting.
- **Split view.** The split button at the end of the tab strip shows another open document beside
  the one in front (side by side on a wide window, one above the other on a tall one). Each pane
  scrolls and zooms on its own. Editing follows the pane you use: tap the other pane (or **Edit
  here**) and it gets the full editing viewer while the panes keep their places. The divider drags
  (25% to 75%). The pane closes with ×, or the split button again.
  The document in front can also be beside itself, at another page and for reading only (#1420); how
  that is built is in `ANDROID_HANDOVER.md`.
- **Copy across with a back-link.** In the other pane, tap ✂ (Copy an area) and drag over the area
  to copy, then drag the "Drag onto the other document" chip onto a page of the document being
  edited. Drawings in the area (ink, lines, shapes) go across as drawings that stay editable
  (`comments_copy` / `comments_paste`); otherwise text in the area becomes a text box, and an area
  with neither becomes an image. Each gets a link back to the exact area it came from, saved as a
  standard PDF GoToR link with a `/FitR` destination (file name, page, area), so it also works in
  other readers when both files are in the same folder. In PdfCraft, tapping the link scrolls the
  other pane (or the source's tab, or the source once opened) to that area, which flashes.

## How it works

- `AppViewModel.document` stays the document in front, so every tool still acts on it. The other
  open documents live in `TabsController` (`ui/TabsController.kt`) with their own `OpenDocument`
  (viewer state, controller, search, ink drafts).
- A document only goes behind another after its tool's ink is added and it is saved exactly as on
  leaving the app (`save(trigger = "tab_switch")`), so a background tab has no unsaved edits. A
  document whose changes could not reach its original stays open in its tab; closing it later
  shows the usual Save a copy / Discard prompt (it comes to the front first).
- At most four documents stay open in the engine (`TabPolicy.MAX_HOT`). Older tabs are saved and
  closed ("parked", shown in italics) and open again from their file when chosen. The document in
  front, the split pane's, documents with unsaved or not-written-back changes and documents without
  a reopenable source are never parked. Their page images are trimmed to what is in view when
  they go behind.
- Working copies and access grants of every tab are kept by the clean-up on Home
  (`DocumentFiles.pruneCopies(..., tabs)`, `releaseUnusedAccess`).
- The tab list (sources and titles, no contents) is saved in the app's preferences, so after
  Android closes the app the tabs come back parked.
- The viewer is keyed on the document, so a tab never inherits another document's remembered
  composition state.
- Diagnostics: `tab_*` and `split_*` lines in the `viewer` area (see `ANDROID_DIAGNOSTICS_LOG.md`).

## Not verified on a device

- Switch time and memory with 4 to 8 tabs, Ctrl+Tab on DeX, and dragging across panes on the
  owner's phone: not measured. The `tab_switch ms`, `split_drop ms` and `memory` lines in the
  diagnostics log will answer it.
