# Scanned pages, zooming and scrolling (#1265)

The owner's last diagnostics log (2026.12.10 (2026120102), S24 Ultra) has a median whole-page
render of 80 ms and a 90th percentile of 173 ms, and tiles at a median of 5 ms. What was left to
improve is pages made of large images, what shows while zooming, and the order pages render in.

## Engine
- **Shrinking large images in bands** (vendored hayro patch 108). A page image larger than the
  screen is averaged down to size on every render. On page 1 of the owner's book that was 39% of
  the render. An image of at least 1 Mi pixels is now shrunk in up to four bands of target rows on
  scoped threads, as patch 104 does for colour conversion. Each target row depends only on the
  source rows it covers, so the bytes are the same. It falls back to one run if a thread can't
  start.
- **Gray images on an ink plate** (vendored hayro-interpret patch 108). Page 1's soft masks convert
  gray images sample by sample to the black plate's film. A one-component sample has 256 values, so
  each value's film is now worked out once per image.

4-core x86, release build without LTO, scale 2.27 unless noted (the phone's), later renders of an
open document. The scan is a synthetic A4 page at 300 dpi (2480 × 3508).

| Page | Before | After |
| --- | --- | --- |
| Gray scan | 138–166 ms (one of 265) | 82–87 ms |
| Colour scan | 199–239 ms | 82–127 ms |
| The owner's book, page 1 | 868–1137 ms | 648–718 ms |
| The owner's book, page 1, scale 1 | 359–626 ms | 168–188 ms |

The pixels of every page above hashed the same before and after.

## Viewer
- **Zooming keeps the page sharp.** Crossing into another zoom level used to drop the sharp tiles
  at once and show the enlarged whole-page image until the new tiles came. The cached tiles of the
  other levels, of the same edit generation, now stand in under the missing ones.
- **Pages ahead first.** The pages around the view rendered in page order, so scrolling down
  rendered the pages just left before the next ones. They now render in the direction of the last
  scroll, nearest first, then the ones behind. The set of pages is the same.

## Checked and left alone
Keeping parsed fonts from one render to the next (the desktop render pool does) gave nothing on a
40-page text file with seven embedded fonts: a median of 28–37 ms per page without it and 40 ms
with it.

Host measurements only. No phone speed-up is claimed until a log from a build with these changes
shows it.
