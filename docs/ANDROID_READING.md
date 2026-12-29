# Reading on Android

Use the open book in the viewer to start **Continuous reading**. When the toolbar needs
its Undo button, both reading choices remain available in View settings. The book takes
you back to the PDF. Reading changes only the display.

- **Reading mode** keeps a separate section for each page, including its running headers
  and footers. Files saved with the old reading preference reopen in this mode.
- **Continuous reading** joins wrapped text, checks adjacent pages for repeating margins
  and connects likely continuations across a page turn. A full-width figure separates
  groups of columns. Arabic paragraphs keep their own direction in either interface.
- Tap the type icon to change text size, line spacing or Latin letter spacing. Reset
  restores the defaults. Pinch and double-tap also resize the text.
- The index lists the PDF outline when there is one and pages otherwise. Find shows
  the match on the original PDF. Close Find to resume reading on that page.
- A scan without a text layer shows the page itself. Tap the note below it to use the
  normal zoom controls. Reading does not perform OCR.

## Implementation and limits

The Android adapter uses the same Unicode order as selection. It sends the text and
bounding box of each line run in one call per page. The editor supplies the font of
each line, which decides bold and italic, but its text is never used for reading. A
line is a heading when it is clearly taller than the size most of the page's
characters are set in. The viewer loads pages near the viewport, retaining at most
eight pages of line geometry for one document revision. Figures are rendered from
bounded regions and released with their page. Reading and editing have independent
state for each open document.

Page geometry is a heuristic. Check the original for complex tables, overlays, text
rotated inside a page, mixed writing directions across columns, or unusual page
breaks. A PDF with an incorrect Unicode map can give incorrect text. A scan with an
OCR layer uses that layer. The reader cannot correct OCR mistakes.

## Regression checks

1. Open two PDFs with different text on page one. Read each in the same session.
   Switch back and forth, then edit or undo and check that only its own text appears.
2. Read a two-column page with a full-width illustration between two bands of text.
   Confirm that the columns finish before the picture and restart below it.
3. Check a page ending in the middle of an Arabic sentence. Verify joined text, Arabic
   digits, Latin abbreviations and punctuation in both English and Arabic interfaces.
4. Check an image-only page, an outline jump to a short final chapter, a document
   without bookmarks, Find and return, and the saved mode after reopening.
5. For the device list, check picked folders and the optional Android all-files setting
   independently. Revoke access and return. Check two different providers with PDFs
   of the same name and size.
