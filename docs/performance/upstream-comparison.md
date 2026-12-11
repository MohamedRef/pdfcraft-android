# Large-book speed compared with PdfCraft Android 0.0.7-beta

A same-file comparison of this fork with the last upstream release, PdfCraft Android 0.0.7-beta
(upstream commit `6873a87`, 2026-11-10). Computer numbers, not phone numbers.

## Setup

- Machine: 4-core Linux cloud computer, release builds (`cargo build --release`), Rust 1.99.0.
- File: a drawn book of 869 pages, 331,262,162 bytes, with one photograph and 32 links on each
  page (27,808 links). Made by a script, not a real book.
- Program: [`apps/pdfcraft-android/examples/bench_open_save.rs`](../../apps/pdfcraft-android/examples/bench_open_save.rs),
  copied unchanged into each tree and built against that tree's engine. Each round works on a
  fresh copy of the book (the copy is not timed).
- Each app's own path:
  - Upstream: the app copies a document from another app into `files/Documents` before opening
    it (`DocumentFiles.workingCopy`), so mode `copy` copies the file and syncs it to disk first.
    It adds each pen stroke with its own `comment_add` call.
  - This fork: the file is opened in place (mode `direct`), and a drawing session's strokes are
    added with one `comment_add_steps` call (`BATCH=1`), as `Engine.commentAddSteps` does.
- Measured: open plus the first page drawn at scale 1.7, then 20 ink strokes of 40 points on
  page 1, then `doc_save`.

## Runs (ms)

| Build | Mode | Round | Copy | Open + first page | 20 strokes | Save |
|---|---|--:|--:|--:|--:|--:|
| 0.0.7-beta | copy | 1 | 404 | 2448 | 15120 | 2631 |
| 0.0.7-beta | copy | 2 | 222 | 2195 | 15000 | 2669 |
| 0.0.7-beta | copy | 3 | 224 | 2151 | 14891 | 2433 |
| 0.0.7-beta | direct | 1 | 0 | 1955 | 14689 | 2411 |
| 0.0.7-beta | direct | 2 | 0 | 1831 | 14689 | 2409 |
| 0.0.7-beta | direct | 3 | 0 | 1897 | 14787 | 2416 |
| fork | direct, `BATCH=1` | 1 | 0 | 481 | 479 | 668 |
| fork | direct, `BATCH=1` | 2 | 0 | 468 | 502 | 691 |
| fork | direct, `BATCH=1` | 3 | 0 | 463 | 547 | 641 |
| fork | direct, one call per stroke | 1 | 0 | 489 | 8127 | 617 |
| fork | direct, one call per stroke | 2 | 0 | 444 | 7981 | 646 |
| fork | direct, one call per stroke | 3 | 0 | 490 | 8061 | 705 |

## Summary (medians, each app's own path)

| | 0.0.7-beta | Fork | |
|---|--:|--:|--:|
| Open and show the first page | 2195 | 468 | 4.7× |
| Add 20 pen strokes | 15000 | 502 | 30× |
| Save after drawing | 2631 | 668 | 3.9× |

Without the copy, the upstream engine alone takes 1.90 s to the first page, so most of the open
gain is in the engine, not only in skipping the copy. The copy here is from a fast computer disk
with the file in memory; on a phone the copy path took 1.13 s for a 352 MB file (#211).
