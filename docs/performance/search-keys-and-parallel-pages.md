# Find in document: search keys and pages read in parallel

Issue: #812.

## What changed

- The text extractor already read every page's text for each search and threw it away (#87 keeps no whole-document layers). Each page now also leaves a search key: its text case-folded as `find` folds it, without spaces, visible hyphens or invisible characters (`PageText::search_key`). A later search skips a page whose key lacks the query's key (`search_query_key`) instead of reading the page again. Every reading `find` searches (divided words, run-on Chinese and Japanese lines, soft hyphens) is the folded glyph texts less some of those characters plus spaces, so a page with a hit always has the query's key: the results are the same, with either find option. Keys belong to one version of the document and go with it, like the text layers, and `release_memory` drops them.
- `MobileSession::find_in_pages` searches a list of pages on up to four threads (one core fewer than the device has) and returns the hits in the order of the list. A document keeps up to four idle text extractors (was two) so the threads do not parse the file again.
- The app searches 16 pages a call, from the page in view round to the one before it, and still shows hits as each call returns and stops between calls.

## Proof that results are unchanged

- `crates/render`: `a_page_with_a_hit_has_the_querys_search_key` builds 400 pages from divided words, hyphens, soft hyphens, zero width characters, ligatures, the folded i and sigma, Chinese and Japanese characters and variation selectors, and checks 48,000 searches with every option: each page with a hit has the query's key. Dropping hyphens from the key's skipped characters makes it fail.
- `apps/pdfcraft-android`: `searching_pages_at_once_finds_what_page_by_page_search_finds` compares `find_in_pages` and `find_in_page` (keys in use) against page-by-page `find_in_page` in a fresh session, for 14 queries with every option, on the first search and the next, and after an edit.

## Measurement

`apps/pdfcraft-android/examples/session_contention_timings.rs search`, release profile, on a 4-core cloud host (so three search threads). Fixture: a synthetic 1,000-page A4 book made locally, 48 lines a page, DejaVu Serif and Sans TrueType fonts embedded as subsets, "quick brown fox" on about one line in fifty (2.7 MB). Searches in the order below, from page 1, 16 pages a call. Before = `find_in_page` page by page as the app called it at 570c5a1. Two runs each. These are host numbers, not phone results.

| Search | Before | After |
| --- | ---: | ---: |
| "fox" (first search, 628 hits) | 2,225–2,463 ms | 932–950 ms |
| "the" (29,247 hits) | 2,335 ms | 926–928 ms |
| "zebra" (not in the book) | as the first search: every page read again | 7 ms |
| "fox" again | as the first search | 443–504 ms |
| Resident memory after the searches | 33 MiB | 49–50 MiB |

The first search is about 2.4 times faster on three threads. A later search reads only the pages that can match: a word that is not in the book takes milliseconds, a word on about half the pages half the time. The extra memory is two more idle extractors and the keys (about a byte per character of text).

Where the time goes (callgrind, 60-page copy, before): 87% text extraction (content interpretation 45%, layout 32%, TrueType font parsing 17%, done again on every page), 9% the match itself.

The app's diagnostics log has one `search` line per search (Text area: `pages`, `searched`, `hits`, `ms`, `first_hit_ms`, `finished`), so a phone's before and after can be compared from Settings > About > Diagnostics.

## Not changed, for follow-up

- Fonts are parsed again on each page the extractor reads. A font cache across pages inside the extractor (vendor `hayro-interpret`) could cut the first search further.
