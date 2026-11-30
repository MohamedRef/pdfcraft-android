# Saving a large book after a few edits

Issue: #595.

## What the phone showed

The owner's 0.0.61-beta (61012) log, Galaxy S24 Ultra, 349 MB, 869-page book with about 28,000 links, opened in place. He drew 7 strokes and tapped Save:

```
[save] doc_save ms=2694
[save] doc_save_stages build_ms=191 check_open_ms=21 check_pages_ms=77 write_ms=604 reopen_ms=18 refresh_ms=843
[save] write_back ms=136 bytes=137309 mode=append
[save] save trigger=save_now outcome=saved ms=3156
```

The stages add up to 1,754 ms, so about 940 ms of `doc_save` was in no stage.

## Where the time went

The fixture is `save_stages_on_a_linked_book` in `apps/pdfcraft-android/src/in_place_edit_tests.rs`: 869 pages, 32 links a page, and a 340 MB image, opened in place, with 7 ink strokes before each save. It reproduces the phone's shape:

- **`refresh_ms` (0.27 s on the host, 0.84 s on the phone).** After an incremental save, `refresh_saved` rebuilt the display copy. Finding the comments that have no appearance reads every annotation of every page. The document was just reopened on the saved bytes, so its object cache was empty and all 28,000 links were parsed again.
- **The password check, twice (0.14–0.19 s each on the host).** `has_password_flag` reads every widget on every page, because a widget can be a field that `/Fields` leaves out. On a book with this many links, that means reading every annotation. `save_bytes` asks once (in `writable`) and `mark_saved` asks again for the same document state.
- **Two whole-book compares (0.05 s and 0.03 s on the host).** `doc_save` and `mark_saved` each checked `bytes.starts_with(saved)` over 350 MB. Both sides map the same file, so this only read the book twice through the page tables.
- **`write_ms`.** The whole working file is rewritten. That cost is unchanged here (see below).

## Change

- `refresh_saved` keeps the display copy and its renderer when no signature is shown and the reopened graph is the saved file. The copy was drawn for the same objects. With no copy, the display becomes the saved bytes.
- `Editor::password_free` remembers the document state (`ReadState`) last found to hold no typed password, so `mark_saved` doesn't repeat the check `save_bytes` just made. Any edit or save changes the state, so a stale answer never matches.
- `pdfcraft_bytes::starts_with` skips the span two sources map from the same file. That file is never written below what is mapped of it.

## Measurement

Host, release, 4-core cloud machine, the fixture above. These are host numbers, not phone results. The time outside the write is shown on its own, because the cloud disk's write speed varied by ±40% between runs.

| Save | Before: total, of which not the write | After: total, of which not the write |
| --- | ---: | ---: |
| 1 | 935 ms, 538 ms | 832 ms, 111 ms |
| 2 | 1,154 ms, 590 ms | 996 ms, 111 ms |
| 3 | 1,105 ms, 575 ms | 983 ms, 139 ms |

`save_refresh` went from 262–274 ms to 0 ms.

## Not done

- The working file is still rewritten whole on every save: `write_ms` was 604 ms on the phone. Appending only the new revision touches the recovery path (#103, #453) and the rule that a mapped private file is never written in place, so it is a separate change.
- Every edit still runs the refresh passes over all annotations (#131). For Draw's strokes, this is now paid once per commit, not once per stroke (see below).

# Committing Draw's strokes on a large book

## What the phone showed

The owner's 2026.11.32 (2026110322) log is from the same book. Leaving Draw committed 20 strokes:

```
[ink] drafts_saved strokes=20 points=1975 comments=20 applied_groups=20 ms=14086
```

That is about 0.7 s a stroke.

## Where the time went

Callgrind ran over six ink `comment_add` calls on the linked fixture (869 pages, 32 links a page):

- **45%: the view refresh after each comment** (`refresh_scoped`). Form discovery, the comment list and the display copy each read every annotation of the book.
- **30%: `edit_notices` → `undrawn_notices`.** It looks for text the edit drew with `?`. To find what the edit changed, it read every annotation in both the state before the edit and the state after it.
- The edit itself was a few percent.

The app committed the strokes one `comment_add` at a time (`runToolBatch`), so it paid both costs once per stroke.

## Change

- `Document::objects_changed_from` (craft-pdf) names the objects whose slots differ between two states of one opening. `undrawn_notices` now reads only those annotations. Any other annotation reads the same object in both states, so the check already passed over it.
- `Session::add_annotation_steps` and the `comment_add_steps` tool add each comment as its own undo step, exactly as `comment_add` adds it, but rebuild the view only once, after the last one. A group (the pieces of a dashed line) is added whole or not at all, as `runToolBatch` did.
- The app's `runToolBatch` sends `comment_add` batches as one `comment_add_steps` call (`Engine.commentAddSteps`).

## Measurement

Host, release, the linked fixture with a 50 MB image, opened in place. These are host numbers, not phone results.

| | Before | After |
| --- | ---: | ---: |
| One ink `comment_add` | 213–247 ms | about 172 ms |
| 20 strokes committed | about 4.4 s (20 calls) | 235–264 ms (`comment_add_steps`) |
