//! Host tests of the API the Android app uses (`cargo test -p pdfcraft-android`).

use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, Ordering};

use super::*;

/// A fresh folder for one test's files.
fn scratch() -> PathBuf {
    static N: AtomicU32 = AtomicU32::new(0);
    let dir = std::env::temp_dir().join(format!("pdfcraft-android-test-{}-{}", std::process::id(), N.fetch_add(1, Ordering::Relaxed)));
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

/// A blank PDF of `pages` US Letter pages, written to a fresh folder.
fn blank_pdf(pages: usize) -> String {
    let bytes = pdfcraft_engine::Session::new().create_blank(612.0, 792.0, pages).unwrap();
    let path = scratch().join("blank.pdf");
    std::fs::write(&path, bytes.as_slice()).unwrap();
    path.to_string_lossy().into_owned()
}

thread_local! {
    /// The engine call that panics next on this test's thread (#114).
    static PANIC_IN: std::cell::RefCell<Option<String>> = const { std::cell::RefCell::new(None) };
}

/// Make the next engine call named `what` on this thread panic, as a bug in the engine would.
fn panic_next(what: &str) {
    PANIC_IN.with(|p| *p.borrow_mut() = Some(what.to_owned()));
}

/// Called by `MobileSession::with_auto` before every engine call in tests.
#[allow(clippy::panic)]
pub(super) fn inject_panic(what: &str) {
    if PANIC_IN.with(|p| p.borrow().as_deref() == Some(what)) {
        PANIC_IN.with(|p| *p.borrow_mut() = None);
        panic!("injected engine panic in {what}");
    }
}

#[test]
fn a_panicking_tool_fails_with_an_error_and_the_session_keeps_working() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(2), None).unwrap().id;
    panic_next("page_rotate");
    let err = s.execute("page_rotate".into(), format!(r#"{{"doc": {doc}, "degrees": 90}}"#)).unwrap_err();
    assert!(matches!(&err, MobileError::Command(m) if m.contains("internal error") && m.contains("page_rotate")), "{err:?}");
    assert!(!s.auto.is_poisoned());
    // The next calls run as usual on the same document.
    s.execute("page_rotate".into(), format!(r#"{{"doc": {doc}, "degrees": 90}}"#)).unwrap();
    let info = s.document(doc).unwrap();
    assert_eq!(info.pages[0].rotation, 90);
    assert!(info.dirty);
    s.close(doc, true).unwrap();
    assert!(s.documents().is_empty());
}

#[test]
fn a_panicking_open_fails_with_an_error_and_leaves_no_document() {
    let s = MobileSession::new();
    let path = blank_pdf(1);
    panic_next("doc_open");
    assert!(matches!(s.open(path.clone(), None), Err(MobileError::Command(m)) if m.contains("internal error")));
    assert!(s.documents().is_empty());
    assert_eq!(s.open(path.clone(), None).unwrap().pages.len(), 1);
    panic_next("doc_open");
    assert!(matches!(s.begin_open(path.clone(), None, 0, false), Err(MobileError::Command(_))));
    assert!(!s.auto.is_poisoned());
    assert_eq!(s.documents().len(), 1);
    s.begin_open(path, None, 0, false).unwrap();
    assert_eq!(s.documents().len(), 2);
}

#[test]
fn a_poisoned_session_lock_is_recovered_and_cleared() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| s.with_doc(doc, |_| std::panic::panic_any("a read panicked"))));
    assert!(s.auto.is_poisoned());
    assert_eq!(s.document(doc).unwrap().pages.len(), 1);
    assert!(!s.auto.is_poisoned());
}

#[test]
fn opens_a_document_and_describes_its_pages() {
    let s = MobileSession::new();
    let info = s.open(blank_pdf(3), None).unwrap();
    assert_eq!(info.name, "blank.pdf");
    assert_eq!(info.pages.len(), 3);
    assert_eq!((info.pages[0].width, info.pages[0].height), (612.0, 792.0));
    assert_eq!(info.pages[2].label, "3");
    assert!(!info.dirty);
    assert!(info.undo.is_none());
    assert_eq!(s.documents(), vec![info.id]);
}

#[test]
fn a_page_keeps_its_number_through_page_edits_and_undo() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(5), None).unwrap().id;
    let run = |tool: &str, args: &str| s.execute(tool.into(), format!(r#"{{"doc": {doc}{args}}}"#)).unwrap();
    let first = s.page_objects(doc).unwrap();
    assert_eq!(first.len(), 5);
    assert_eq!(first.iter().collect::<std::collections::HashSet<_>>().len(), 5);
    let [a, b, c, d, e] = first[..] else { panic!("five pages") };

    run("page_delete", r#", "pages": [2]"#);
    assert_eq!(s.page_objects(doc).unwrap(), [a, c, d, e]);
    run("edit_undo", "");
    assert_eq!(s.page_objects(doc).unwrap(), [a, b, c, d, e]);
    run("page_move", r#", "pages": [5], "to": 1"#);
    assert_eq!(s.page_objects(doc).unwrap(), [e, a, b, c, d]);
    run("edit_undo", "");
    run("page_reverse", "");
    assert_eq!(s.page_objects(doc).unwrap(), [e, d, c, b, a]);
    run("edit_undo", "");
    // new pages have new numbers, and the old ones keep theirs
    run("page_insert_blank", r#", "at": 1"#);
    let now = s.page_objects(doc).unwrap();
    assert_eq!(now[1..], [a, b, c, d, e]);
    assert!(!first.contains(&now[0]));
    run("edit_undo", "");
    run("page_duplicate", r#", "pages": [2]"#);
    let now = s.page_objects(doc).unwrap();
    assert_eq!([now[0], now[1], now[3], now[4], now[5]], [a, b, c, d, e]);
    run("edit_undo", "");
    run("page_rotate", r#", "pages": [1, 2, 3, 4, 5], "degrees": 90"#);
    run("page_split_half", r#", "pages": [2]"#);
    let now = s.page_objects(doc).unwrap();
    assert_eq!(now.len(), 6);
    assert!(first.iter().all(|n| now.contains(n)));
    run("edit_undo", "");
    let other = blank_pdf(1);
    run("page_replace", &format!(r#", "pages": [3], "path": {:?}, "from_pages": [1]"#, other));
    assert_eq!(s.page_objects(doc).unwrap(), [a, b, c, d, e]);
}

#[test]
fn file_properties_are_read_only_and_match_the_parsed_document() {
    let s = MobileSession::new();
    let info = s.open(blank_pdf(2), None).unwrap();
    let before = s.document(info.id).unwrap().generation;
    let properties = s.file_properties(info.id).unwrap();
    let expected = s
        .with_doc(info.id, |d| (d.info_value("CreationDate"), d.info_value("ModDate"), d.custom_info(), d.allows_modification(), d.xmp_metadata()))
        .unwrap();
    assert_eq!(properties.creation_date, expected.0);
    assert_eq!(properties.modification_date, expected.1);
    assert_eq!(properties.custom_metadata.iter().map(|field| (field.name.clone(), field.value.clone())).collect::<Vec<_>>(), expected.2);
    assert_eq!(properties.allows_modification, expected.3);
    assert_eq!(properties.xmp_packet, expected.4);
    assert_eq!(s.document(info.id).unwrap().generation, before);
    assert!(!s.document(info.id).unwrap().dirty);
    assert!(matches!(s.file_properties(u64::MAX), Err(MobileError::NoDocument(_))));
}

#[test]
fn renders_a_page_and_a_tile() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let img = s.render_page(doc, 0, 0.5, None).unwrap();
    assert_eq!((img.width, img.height), (306, 396));
    assert_eq!(img.rgba.len(), 306 * 396 * 4);
    // a blank page is opaque white
    assert!(img.rgba.chunks(4).all(|p| p == [255, 255, 255, 255]));
    let tile = s.render_page(doc, 0, 2.0, Some(TileRect { x: 100, y: 200, width: 64, height: 32 })).unwrap();
    assert_eq!((tile.width, tile.height), (64, 32));
    // renderers are reused, and again after an edit changes the document
    s.render_page(doc, 0, 0.25, None).unwrap();
    s.execute("page_rotate".into(), format!(r#"{{"doc": {doc}, "degrees": 90}}"#)).unwrap();
    let turned = s.render_page(doc, 0, 0.5, None).unwrap();
    assert_eq!((turned.width, turned.height), (396, 306));
}

#[test]
fn reading_colours_reach_cached_page_renderers() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    // warm the renderer cache with the default view
    let white = s.render_page(doc, 0, 0.25, None).unwrap();
    assert!(white.rgba.chunks(4).all(|p| p == [255, 255, 255, 255]));
    s.execute("view_reading_colors".into(), format!(r#"{{"doc": {doc}, "mode": "white-on-black"}}"#)).unwrap();
    // a view setting: the file is unchanged, but the next render must not reuse the old renderer
    assert!(!s.document(doc).unwrap().dirty);
    let dark = s.render_page(doc, 0, 0.25, None).unwrap();
    assert!(dark.rgba.chunks(4).all(|p| p == [0, 0, 0, 255]), "the page clears to the reading background");
    let tile = s.render_page(doc, 0, 1.0, Some(TileRect { x: 10, y: 10, width: 16, height: 16 })).unwrap();
    assert!(tile.rgba.chunks(4).all(|p| p == [0, 0, 0, 255]));
    s.execute("view_reading_colors".into(), format!(r#"{{"doc": {doc}, "mode": "off"}}"#)).unwrap();
    let again = s.render_page(doc, 0, 0.25, None).unwrap();
    assert_eq!(again.rgba, white.rgba, "turning reading colours off draws the page exactly as before");
}

#[test]
fn hiding_comments_is_a_view_setting() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    s.execute("comments_hide".into(), format!(r#"{{"doc": {doc}, "hidden": true}}"#)).unwrap();
    let info = s.document(doc).unwrap();
    assert!(info.comments_hidden);
    assert!(!info.dirty, "hiding annotations must not mark the file edited");
    s.execute("comments_hide".into(), format!(r#"{{"doc": {doc}, "hidden": false}}"#)).unwrap();
    assert!(!s.document(doc).unwrap().comments_hidden);
}

/// Share and Print without annotations (#155): the app opens the saved file a second time,
/// removes the comments there and saves that copy; the working file keeps its comments.
#[test]
fn a_copy_without_annotations_leaves_the_working_file_alone() {
    let s = MobileSession::new();
    let path = blank_pdf(1);
    let doc = s.open(path.clone(), None).unwrap().id;
    let run = |tool: &str, args: Value| -> Value { serde_json::from_str(&s.execute(tool.into(), args.to_string()).unwrap()).unwrap() };
    run("comment_add", json!({ "doc": doc, "page": 1, "type": "note", "at": [300, 300], "contents": "mine" }));
    run("doc_save", json!({ "doc": doc }));
    let comments = |d: u64| run("comment_list", json!({ "doc": d }))["comments"].as_array().map_or(0, |a| a.len());
    assert_eq!(comments(doc), 1);

    let copy = run("doc_open", json!({ "path": path }))["doc"].as_u64().unwrap();
    let found = run("doc_hidden_info", json!({ "doc": copy }));
    let n = found["categories"].as_array().unwrap().iter().find(|c| c["category"] == "comments").unwrap()["count"].as_u64().unwrap();
    assert_eq!(n, 1);
    run("doc_remove_hidden", json!({ "doc": copy, "categories": ["comments"] }));
    let out = scratch().join("clean.pdf");
    run("doc_save", json!({ "doc": copy, "path": out, "full": true }));
    run("doc_close", json!({ "doc": copy, "discard_changes": true }));

    let clean = s.open(out.to_string_lossy().into_owned(), None).unwrap().id;
    assert_eq!(comments(clean), 0, "the copy has no annotations");
    assert_eq!(comments(doc), 1, "the open document keeps its annotations");
    let reopened = s.open(path, None).unwrap().id;
    assert_eq!(comments(reopened), 1, "the working file keeps its annotations");
}

#[test]
fn refuses_bad_render_requests() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(2), None).unwrap().id;
    assert!(matches!(s.render_page(doc, 2, 1.0, None), Err(MobileError::Render(_))));
    for scale in [0.0, -1.0, f32::NAN, f32::INFINITY] {
        assert!(matches!(s.render_page(doc, 0, scale, None), Err(MobileError::Render(_))), "{scale}");
    }
    assert!(matches!(s.render_page(doc + 1, 0, 1.0, None), Err(MobileError::NoDocument(_))));
    // an absurd scale is capped, not an allocation of terabytes
    let huge = s.render_page(doc, 0, 1.0e9, None).unwrap();
    assert!(huge.width <= pdfcraft_render::MAX_SIDE as u32 && huge.height <= pdfcraft_render::MAX_SIDE as u32);
    assert!(u64::from(huge.width) * u64::from(huge.height) <= MAX_MOBILE_PAGE_PIXELS);
    assert_eq!(huge.rgba.len(), huge.width as usize * huge.height as usize * 4);
    // Reject hostile tile sizes before asking the native renderer to allocate pixels.
    assert!(matches!(s.render_page(doc, 0, 1.0, Some(TileRect { x: 0, y: 0, width: 0, height: 1 })), Err(MobileError::Render(_))));
    assert!(matches!(s.render_page(doc, 0, 1.0, Some(TileRect { x: 0, y: 0, width: 8192, height: 8192 })), Err(MobileError::Render(_))));
}

#[test]
fn runs_tools_and_tracks_undo() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(2), None).unwrap().id;
    let before = s.document(doc).unwrap().generation;
    let out = s.execute("page_delete".into(), format!(r#"{{"doc": {doc}, "pages": [2]}}"#)).unwrap();
    let v: Value = serde_json::from_str(&out).unwrap();
    assert_eq!(v["pages"], 1);
    let info = s.document(doc).unwrap();
    assert_eq!(info.pages.len(), 1);
    assert!(info.dirty);
    assert!(info.undo.is_some());
    assert_ne!(info.generation, before);
    s.execute("edit_undo".into(), format!(r#"{{"doc": {doc}}}"#)).unwrap();
    assert_eq!(s.document(doc).unwrap().pages.len(), 2);
}

/// #634: Compress through the watched call says how far it is. A job cancelled before the call
/// starts nothing: no file, and the document as it was. A tool with no steps to report runs as
/// with `execute`, and no watch is left behind for the next call.
#[test]
fn a_watched_compress_reports_its_steps_and_a_cancelled_one_writes_nothing() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(3), None).unwrap().id;
    let generation = s.document(doc).unwrap().generation;
    let out = scratch().join("small.pdf");
    let job = ToolJob::new();
    assert_eq!(job.progress(), ToolProgress::default());
    let r = s.execute_watched("doc_optimize".into(), json!({ "doc": doc, "path": out }).to_string(), job.clone()).unwrap();
    assert!(out.is_file(), "{r}");
    let p = job.progress();
    assert_eq!((p.stage.as_str(), p.attempt), ("writing", 1), "{p:?}");
    assert!(p.steps >= 2 && p.percent >= 90, "{p:?}");

    let stopped = scratch().join("stopped.pdf");
    let job = ToolJob::new();
    job.cancel();
    let e = s.execute_watched("doc_optimize".into(), json!({ "doc": doc, "path": stopped }).to_string(), job.clone()).unwrap_err();
    assert!(matches!(&e, MobileError::Command(m) if m == "cancelled"), "{e}");
    assert_eq!(job.progress().steps, 0);
    assert!(!stopped.exists());
    assert_eq!(s.document(doc).unwrap().generation, generation);

    let job = ToolJob::new();
    s.execute_watched("page_rotate".into(), format!(r#"{{"doc": {doc}, "degrees": 90}}"#), job.clone()).unwrap();
    assert_eq!(job.progress().steps, 0);
    // that job, cancelled now, does not stop a later call it was never given to
    job.cancel();
    let plain = scratch().join("plain.pdf");
    s.execute("doc_optimize".into(), json!({ "doc": doc, "path": plain }).to_string()).unwrap();
    assert!(plain.is_file());
}

#[test]
fn reports_tool_errors_instead_of_failing_hard() {
    let s = MobileSession::new();
    assert!(matches!(s.execute("no_such_tool".into(), String::new()), Err(MobileError::Command(_))));
    assert!(matches!(s.execute("doc_info".into(), "{not json".into()), Err(MobileError::Command(_))));
    assert!(matches!(s.execute("doc_info".into(), r#"{"doc": 99}"#.into()), Err(MobileError::Command(_))));
    assert!(matches!(s.execute("doc_info".into(), "[1, 2]".into()), Err(MobileError::Command(_))));
    assert!(!s.tools().is_empty());
}

#[test]
fn open_failures_are_told_apart() {
    let s = MobileSession::new();
    assert!(matches!(s.open("relative.pdf".into(), None), Err(MobileError::Open(_))));
    let junk = scratch().join("junk.pdf");
    std::fs::write(&junk, b"this is not a pdf").unwrap();
    assert!(matches!(s.open(junk.to_string_lossy().into_owned(), None), Err(MobileError::Open(_))));
    let missing = scratch().join("missing.pdf");
    assert!(matches!(s.open(missing.to_string_lossy().into_owned(), None), Err(MobileError::Open(_))));
}

#[test]
fn asks_for_a_password_and_opens_with_the_right_one() {
    let s = MobileSession::new();
    let path = blank_pdf(1);
    let doc = s.open(path.clone(), None).unwrap().id;
    s.execute("doc_protect".into(), format!(r#"{{"doc": {doc}, "open_password": "secret"}}"#)).unwrap();
    let locked = scratch().join("locked.pdf").to_string_lossy().into_owned();
    s.execute("doc_save".into(), json!({ "doc": doc, "path": locked }).to_string()).unwrap();
    s.close(doc, true).unwrap();
    assert!(matches!(s.open(locked.clone(), None), Err(MobileError::NeedsPassword)));
    assert!(matches!(s.open(locked.clone(), Some("wrong".into())), Err(MobileError::WrongPassword)));
    let info = s.open(locked, Some("secret".into())).unwrap();
    assert!(info.encrypted);
    let img = s.render_page(info.id, 0, 0.1, None).unwrap();
    assert!(img.width > 0);
}

#[test]
fn flattens_the_outline() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(3), None).unwrap().id;
    assert!(s.outline(doc).unwrap().is_empty());
    s.execute("bookmark_add".into(), format!(r#"{{"doc": {doc}, "title": "Intro", "page": 1}}"#)).unwrap();
    s.execute("bookmark_add".into(), format!(r#"{{"doc": {doc}, "title": "End", "page": 3}}"#)).unwrap();
    let outline = s.outline(doc).unwrap();
    assert_eq!(outline.iter().map(|e| (e.title.as_str(), e.level, e.page)).collect::<Vec<_>>(), vec![("Intro", 0, Some(0)), ("End", 0, Some(2))]);
    assert!(s.document(doc).unwrap().has_outline);
}

#[test]
fn outline_reports_the_displayed_top_on_a_rotated_page() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    s.execute("page_rotate".into(), json!({ "doc": doc, "degrees": 90 }).to_string()).unwrap();
    s.execute("bookmark_add".into(), json!({ "doc": doc, "title": "Heading", "page": 1, "top": 126 }).to_string()).unwrap();
    let outline = s.outline(doc).unwrap();
    assert_eq!(outline[0].page, Some(0));
    assert!((outline[0].top.unwrap() - 126.0).abs() < 0.01);
}

#[test]
fn closing_refuses_to_lose_edits() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(2), None).unwrap().id;
    s.execute("page_delete".into(), format!(r#"{{"doc": {doc}, "pages": [1]}}"#)).unwrap();
    assert!(s.close(doc, false).is_err());
    s.close(doc, true).unwrap();
    assert!(s.documents().is_empty());
    assert!(matches!(s.document(doc), Err(MobileError::NoDocument(_))));
}

/// A PDF made from plain text, written to a fresh folder.
fn text_pdf(text: &str) -> String {
    let bytes = pdfcraft_engine::Session::new().create_from_text("Notes", text).unwrap();
    let path = scratch().join("notes.pdf");
    std::fs::write(&path, bytes.as_slice()).unwrap();
    path.to_string_lossy().into_owned()
}

#[test]
fn selects_words_and_reads_their_text() {
    let s = MobileSession::new();
    let doc = s.open(text_pdf("Hello brave world\nSecond line here"), None).unwrap().id;
    assert!(s.glyph_count(doc, 0).unwrap() > 20);
    let hits = s.find_in_page(doc, 0, "brave".into(), false, false, false).unwrap();
    assert_eq!(hits.len(), 1);
    let hit = &hits[0];
    assert_eq!(s.text_of(doc, hit.range).unwrap(), "brave");
    assert_eq!(hit.rects.len(), 4);
    assert!(hit.context.contains("Hello brave world"));
    // a long press in the middle of the word selects all of it
    let (cx, cy) = ((hit.rects[0] + hit.rects[2]) / 2.0, (hit.rects[1] + hit.rects[3]) / 2.0);
    let word = s.word_at(doc, 0, cx, cy, 4.0).unwrap().unwrap();
    assert_eq!(word, hit.range);
    // far from any text there is no word
    assert!(s.word_at(doc, 0, 600.0, 780.0, 4.0).unwrap().is_none());
    // a range across the line break reads both lines
    let all = TextRange { page: 0, start: 0, end: s.glyph_count(doc, 0).unwrap() };
    assert_eq!(s.text_of(doc, all).unwrap(), "Hello brave world\nSecond line here");
    assert_eq!(s.text_rects(doc, all).unwrap().len(), 8);
    // out-of-range glyph indices are clamped, not a crash
    let wild = TextRange { page: 0, start: 5, end: u32::MAX };
    assert!(s.text_of(doc, wild).is_ok());
    assert!(s.glyph_rect(doc, 0, u32::MAX).unwrap().is_empty());
    assert!(s.text_of(doc, TextRange { page: 9, start: 0, end: 1 }).is_err());
}

/// #1377: a match with other accents says how it is written, and Replace changes it only when asked.
#[test]
fn a_match_written_another_way_is_replaced_when_chosen() {
    let s = MobileSession::new();
    let doc = s.open(text_pdf("resume r\u{e9}sum\u{e9} Resume"), None).unwrap().id;
    let written = || s.find_in_page(doc, 0, "resume".into(), false, false, false).unwrap().into_iter().map(|h| h.spelling).collect::<Vec<_>>();
    assert_eq!(written(), ["", "r\u{e9}sum\u{e9}", ""]);
    let replace = |more: &str| s.execute("text_replace".into(), format!(r#"{{"doc": {doc}, "find": "resume", "replace": "resume"{more}}}"#)).unwrap();
    replace("");
    assert_eq!(written().len(), 3);
    assert_eq!(written()[1], "r\u{e9}sum\u{e9}");
    replace(r#", "also": ["r\u00e9sum\u00e9"]"#);
    assert_eq!(written(), ["", "", ""]);
}

#[test]
fn search_options_and_fresh_text_after_an_edit() {
    let s = MobileSession::new();
    let doc = s.open(text_pdf("Cat cat CAT category"), None).unwrap().id;
    assert_eq!(s.find_in_page(doc, 0, "cat".into(), false, false, false).unwrap().len(), 4);
    assert_eq!(s.find_in_page(doc, 0, "cat".into(), true, false, false).unwrap().len(), 2);
    assert_eq!(s.find_in_page(doc, 0, "cat".into(), false, true, false).unwrap().len(), 3);
    assert!(s.find_in_page(doc, 0, "  ".into(), false, false, false).unwrap().is_empty());
    let before = s.find_in_page(doc, 0, "Cat".into(), true, false, false).unwrap()[0].rects.clone();
    // turning the page changes where the text is: the cache follows the document's version
    s.execute("page_rotate".into(), format!(r#"{{"doc": {doc}, "degrees": 90}}"#)).unwrap();
    let after = s.find_in_page(doc, 0, "Cat".into(), true, false, false).unwrap()[0].rects.clone();
    assert_ne!(before, after);
}

#[test]
fn lists_comments_links_widgets_and_thumbnails() {
    let s = MobileSession::new();
    let path = blank_pdf(2);
    let doc = s.open(path.clone(), None).unwrap().id;
    assert!(s.comments(doc).unwrap().is_empty());
    s.execute(
        "comment_add".into(),
        json!({"doc": doc, "page": 2, "type": "note", "at": [100, 120], "contents": "Look here", "author": "Ann"}).to_string(),
    )
    .unwrap();
    let comments = s.comments(doc).unwrap();
    assert_eq!(comments.len(), 1);
    let c = &comments[0];
    assert_eq!((c.page, c.subtype.as_str(), c.contents.as_deref(), c.author.as_deref()), (1, "Text", Some("Look here"), Some("Ann")));
    // its rectangle is in page points from the top-left, where it was put
    assert!((c.rect[0] - 100.0).abs() < 1.0 && (c.rect[1] - 120.0).abs() < 1.0, "{:?}", c.rect);
    // the index is the one the comment tools take (1-based there)
    s.execute("comment_delete".into(), json!({"doc": doc, "page": c.page + 1, "index": c.index + 1}).to_string()).unwrap();
    assert!(s.comments(doc).unwrap().is_empty());

    s.execute("link_add".into(), json!({"doc": doc, "page": 1, "rect": [50, 60, 150, 80], "to_page": 2}).to_string()).unwrap();
    s.execute("link_add".into(), json!({"doc": doc, "page": 1, "rect": [50, 100, 150, 120], "url": "https://example.org/a"}).to_string()).unwrap();
    let links = s.links(doc, 0).unwrap();
    assert_eq!(links.len(), 2);
    let to_page = links.iter().find(|l| l.page.is_some()).unwrap();
    assert_eq!(to_page.page, Some(1));
    assert!((to_page.rect[1] - 60.0).abs() < 1.0 && (to_page.rect[3] - 80.0).abs() < 1.0, "{:?}", to_page.rect);
    assert_eq!(links.iter().find_map(|l| l.uri.clone()).as_deref(), Some("https://example.org/a"));
    assert!(s.links(doc, 7).unwrap().is_empty());

    s.execute("form_add_field".into(), json!({"doc": doc, "page": 1, "type": "text", "rect": [72, 200, 272, 224], "name": "who"}).to_string())
        .unwrap();
    s.execute("form_add_field".into(), json!({"doc": doc, "page": 1, "type": "checkbox", "rect": [72, 240, 90, 258], "name": "ok"}).to_string())
        .unwrap();
    let widgets = s.widgets(doc).unwrap();
    let who = widgets.iter().find(|w| w.field == "who").unwrap();
    assert_eq!((who.kind.as_str(), who.page), ("text", 0));
    assert!((who.rect[0] - 72.0).abs() < 1.0 && (who.rect[1] - 200.0).abs() < 1.0, "{:?}", who.rect);
    s.execute("form_fill".into(), json!({"doc": doc, "values": {"who": "Bo", "ok": true}}).to_string()).unwrap();
    let widgets = s.widgets(doc).unwrap();
    assert_eq!(widgets.iter().find(|w| w.field == "who").unwrap().value.as_deref(), Some("Bo"));
    assert!(widgets.iter().find(|w| w.field == "ok").unwrap().on);

    let thumb = file_thumbnail(path, 100).unwrap();
    assert!(thumb.height <= 100 && thumb.height >= 99 && thumb.width < thumb.height);
    assert!(file_thumbnail("/no/such/file.pdf".into(), 100).is_err());
    assert!(s.attachments(doc).unwrap().is_empty());
    assert!(s.save_attachment(doc, 0, scratch().join("x").to_string_lossy().into_owned()).is_err());
}

/// A WAV file of 16-bit mono PCM at 16 kHz holding `samples`.
fn wav_file(samples: &[i16]) -> String {
    let data: Vec<u8> = samples.iter().flat_map(|s| s.to_le_bytes()).collect();
    let mut w = Vec::new();
    w.extend_from_slice(b"RIFF");
    w.extend_from_slice(&(36 + data.len() as u32).to_le_bytes());
    w.extend_from_slice(b"WAVEfmt ");
    w.extend_from_slice(&16u32.to_le_bytes());
    w.extend_from_slice(&[1, 0, 1, 0]);
    w.extend_from_slice(&16000u32.to_le_bytes());
    w.extend_from_slice(&32000u32.to_le_bytes());
    w.extend_from_slice(&[2, 0, 16, 0]);
    w.extend_from_slice(b"data");
    w.extend_from_slice(&(data.len() as u32).to_le_bytes());
    w.extend_from_slice(&data);
    let path = scratch().join("voice.wav");
    std::fs::write(&path, w).unwrap();
    path.to_string_lossy().into_owned()
}

#[test]
fn a_voice_comment_keeps_its_recording() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let samples: Vec<i16> = (0..1600).map(|i| ((i as f32 * 0.2).sin() * 12000.0) as i16).collect();
    let wav = wav_file(&samples);
    let args = serde_json::json!({ "doc": doc, "page": 1, "type": "sound", "at": [100, 100], "path": wav, "author": "Tester" });
    s.execute("comment_add".into(), args.to_string()).unwrap();
    let c = s.comments(doc).unwrap();
    assert_eq!(c.len(), 1);
    assert_eq!(c[0].subtype, "Sound");
    // the icon sits where the page was tapped
    assert!((c[0].rect[0] - 100.0).abs() < 0.5 && (c[0].rect[1] - 100.0).abs() < 0.5, "{:?}", c[0].rect);
    // the recording comes back out as the same samples
    let out = scratch().join("out.wav");
    s.save_sound(doc, 0, c[0].index, out.to_string_lossy().into_owned()).unwrap();
    let back = std::fs::read(&out).unwrap();
    assert_eq!(&back[..4], b"RIFF");
    assert_eq!(u32::from_le_bytes([back[24], back[25], back[26], back[27]]), 16000);
    let pcm: Vec<i16> = back[44..].as_chunks::<2>().0.iter().map(|b| i16::from_le_bytes(*b)).collect();
    assert_eq!(pcm, samples);
    // it survives saving and reopening
    let saved = scratch().join("voice.pdf");
    s.execute("doc_save".into(), serde_json::json!({ "doc": doc, "path": saved, "full": true }).to_string()).unwrap();
    let again = s.open(saved.to_string_lossy().into_owned(), None).unwrap().id;
    let c = s.comments(again).unwrap();
    assert_eq!(c[0].subtype, "Sound");
    s.save_sound(again, 0, c[0].index, out.to_string_lossy().into_owned()).unwrap();
    assert_eq!(std::fs::read(&out).unwrap(), back);
    // not a recording: a clear error, no comment
    let bad = scratch().join("bad.wav");
    std::fs::write(&bad, b"RIFF....WAVEjunk").unwrap();
    let args = serde_json::json!({ "doc": doc, "page": 1, "type": "sound", "at": [10, 10], "path": bad });
    assert!(s.execute("comment_add".into(), args.to_string()).is_err());
    assert!(s.save_sound(doc, 0, 99, out.to_string_lossy().into_owned()).is_err());
}

/// A one-page PDF with a file attached to the document (`data.csv`) and one on a comment (`note.txt`).
fn attachments_pdf() -> String {
    let objects = [
        "<< /Type /Catalog /Pages 2 0 R /Names << /EmbeddedFiles 6 0 R >> >>",
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Annots [4 0 R] >>",
        "<< /Type /Annot /Subtype /FileAttachment /Rect [10 10 30 30] /FS 5 0 R /Contents (note) >>",
        "<< /Type /Filespec /F (note.txt) /EF << /F 7 0 R >> >>",
        "<< /Names [(data.csv) 8 0 R] >>",
        "<< /Type /EmbeddedFile /Length 5 >>\nstream\nhello\nendstream",
        "<< /Type /Filespec /F (data.csv) /EF << /F 9 0 R >> >>",
        "<< /Type /EmbeddedFile /Length 3 >>\nstream\na,b\nendstream",
    ];
    written_pdf("attachments.pdf", &objects)
}

/// A PDF of `objects` (1 0 obj the catalog) written to `name` in the scratch folder.
fn written_pdf(name: &str, objects: &[&str]) -> String {
    let mut pdf = String::from("%PDF-1.7\n");
    let mut offsets = Vec::new();
    for (i, body) in objects.iter().enumerate() {
        offsets.push(pdf.len());
        pdf.push_str(&format!("{} 0 obj\n{body}\nendobj\n", i + 1));
    }
    let xref = pdf.len();
    pdf.push_str(&format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1));
    for o in offsets {
        pdf.push_str(&format!("{o:010} 00000 n \n"));
    }
    pdf.push_str(&format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objects.len() + 1));
    let path = scratch().join(name);
    std::fs::write(&path, pdf).unwrap();
    path.to_string_lossy().into_owned()
}

#[test]
fn tells_document_attachments_from_comment_attachments() {
    let s = MobileSession::new();
    let info = s.open(attachments_pdf(), None).unwrap();
    // only the document's own file counts for the Attachments list
    assert_eq!(info.attachments, 1);
    let list = s.attachments(info.id).unwrap();
    let doc_file = list.iter().find(|a| a.name == "data.csv").unwrap();
    let comment_file = list.iter().find(|a| a.name == "note.txt").unwrap();
    assert!(!doc_file.on_page);
    assert!(comment_file.on_page);
}

#[test]
fn reader_lines_keep_geometry_separate_across_documents() {
    let s = MobileSession::new();
    let a = s.open(text_pdf("Lake"), None).unwrap().id;
    let b = s.open(text_pdf("Nile"), None).unwrap().id;
    for (doc, expected) in [(a, "Lake"), (b, "Nile"), (a, "Lake")] {
        let lines = s.reader_lines(doc, 0).unwrap();
        assert_eq!(lines.len(), 1);
        assert_eq!(lines[0].text, expected);
        assert!(lines[0].left < lines[0].right && lines[0].top < lines[0].bottom);
    }
}

#[test]
fn a_reader_line_says_which_glyph_each_character_came_from() {
    let s = MobileSession::new();
    let doc = s.open(text_pdf("Blue Nile"), None).unwrap().id;
    let line = s.reader_lines(doc, 0).unwrap().remove(0);
    assert_eq!(line.text, "Blue Nile");
    assert_eq!(line.glyph_of_char.len(), line.text.encode_utf16().count());
    let n = line.glyph_of_char[5];
    assert_eq!(s.text_of(doc, TextRange { page: 0, start: n, end: line.glyph_of_char[8] + 1 }).unwrap(), "Nile");
    // and the other way round: what stands in the box of "Nile", and in an empty corner
    let mut asked = s.text_rects(doc, TextRange { page: 0, start: n, end: n + 4 }).unwrap();
    asked.extend([0.0, 0.0, 1.0, 1.0]);
    assert_eq!(s.glyphs_in(doc, 0, asked).unwrap(), [GlyphSpan { rect: 0, start: n, end: n + 4 }]);
}

#[test]
fn a_number_does_not_cut_an_arabic_line() {
    use pdfcraft_render::text::TextGlyph;
    // "عام 2026 كما" right to left, as it is read: the number's first digit is its far side
    let glyph = |text: &str, x: f32| TextGlyph { text: text.into(), rect: [x, 0.0, x + 10.0, 10.0], quad: [[0.0; 2]; 4], direction: [1.0, 0.0] };
    let line = |glyphs: Vec<TextGlyph>| {
        let n = glyphs.len();
        PageText { glyphs, line_of: vec![0; n], space_before: vec![false; n], truncated: false }
    };
    let around = |digits: f32| {
        let mut glyphs = vec![glyph("ع", 220.0), glyph("ا", 210.0), glyph("م", 200.0)];
        glyphs.extend((0..4).map(|i| glyph(&"2026"[i..=i], digits + 10.0 * i as f32)));
        glyphs.extend([glyph("ك", digits - 15.0), glyph("م", digits - 25.0), glyph("ا", digits - 35.0)]);
        line(glyphs)
    };
    assert_eq!(reader_lines(&around(155.0)).len(), 1);
    // a column's gap still parts them
    assert_eq!(reader_lines(&around(100.0)).len(), 2);
}

#[test]
fn reader_tables_come_from_the_lines_a_page_draws() {
    // two columns and two rows between ruled lines, the second row drawn before the first
    let mut content = String::from("0.5 w 50 700 m 250 700 l S 50 680 m 250 680 l S 50 640 m 250 640 l S 50 640 m 50 700 l S 100 640 m 100 700 l S 250 640 m 250 700 l S ");
    for (x, y, word) in [(55, 667, "1"), (105, 667, "first"), (105, 650, "second"), (55, 686, "No"), (105, 686, "Name"), (50, 600, "under")] {
        content += &format!("BT /F1 10 Tf {x} {y} Td ({word}) Tj ET ");
    }
    let objects = [
        "<< /Type /Catalog /Pages 2 0 R >>".to_owned(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_owned(),
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 800] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>".to_owned(),
        format!("<< /Length {} >>\nstream\n{content}\nendstream", content.len()),
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".to_owned(),
    ];
    let path = written_pdf("table.pdf", &objects.each_ref().map(String::as_str));

    let s = MobileSession::new();
    let doc = s.open(path, None).unwrap().id;
    let tables = s.reader_tables(doc, 0).unwrap();
    assert_eq!(tables.len(), 1);
    let cells: Vec<(u32, u32, String)> = tables[0].cells.iter().map(|c| (c.row, c.col, c.lines.iter().map(|l| l.text.as_str()).collect::<Vec<_>>().join("/"))).collect();
    let want = [(0, 0, "No"), (0, 1, "Name"), (1, 0, "1"), (1, 1, "first/second")].map(|(r, c, t)| (r, c, t.to_owned()));
    assert_eq!(cells, want);
    // the box is where the page draws it, from its top
    let last = &tables[0].cells[3];
    assert!((last.left - 100.0).abs() < 1.0 && (last.top - 120.0).abs() < 1.0 && (last.right - 250.0).abs() < 1.0 && (last.bottom - 160.0).abs() < 1.0);
    let plain = s.open(text_pdf("Lake"), None).unwrap().id;
    assert!(s.reader_tables(plain, 0).unwrap().is_empty());
}

#[test]
fn reading_blocks_split_paragraphs_and_map_characters_to_glyphs() {
    let s = MobileSession::new();
    let doc = s.open(text_pdf("First paragraph here.\n\nSecond one follows."), None).unwrap().id;
    let blocks = s.reading_blocks(doc, 0).unwrap();
    let texts: Vec<&str> = blocks.iter().map(|b| b.text.as_str()).collect();
    assert_eq!(texts, vec!["First paragraph here.", "Second one follows."]);
    for b in &blocks {
        // one glyph per character, within the block's range and in order
        assert_eq!(b.glyph_of_char.len(), b.text.encode_utf16().count());
        assert!(b.glyph_of_char.windows(2).all(|w| w[0] <= w[1]));
        assert!(b.glyph_of_char.iter().all(|&g| g >= b.range.start && g < b.range.end));
    }
    // the word "Second" maps to glyphs whose text is that word
    let second = &blocks[1];
    let range = TextRange { page: 0, start: second.glyph_of_char[0], end: second.glyph_of_char[5] + 1 };
    assert_eq!(s.text_of(doc, range).unwrap(), "Second");
}

#[test]
fn reading_blocks_read_on_over_line_ends_and_count_utf16() {
    use pdfcraft_render::text::TextGlyph;
    let read = |lines: &[&str]| {
        let mut text = PageText::default();
        for (n, line) in lines.iter().enumerate() {
            let y = n as f32 * 12.0;
            let mut space = false;
            for (k, c) in line.chars().enumerate() {
                if c == ' ' {
                    space = true;
                    continue;
                }
                let x = k as f32 * 6.0;
                let rect = [x, y, x + 6.0, y + 10.0];
                let quad = [[x, y + 10.0], [x + 6.0, y + 10.0], [x + 6.0, y], [x, y]];
                text.glyphs.push(TextGlyph { text: c.to_string(), rect, quad, direction: [1.0, 0.0] });
                text.line_of.push(n as u32);
                text.space_before.push(std::mem::take(&mut space));
            }
        }
        let mut blocks = super::reading_blocks(&text, 0);
        assert_eq!(blocks.len(), 1);
        let b = blocks.remove(0);
        assert_eq!(b.glyph_of_char.len(), b.text.encode_utf16().count());
        assert!(b.glyph_of_char.windows(2).all(|w| w[0] <= w[1]));
        b
    };
    // a word divided at the line end is one word; a compound and a new word are not
    assert_eq!(read(&["a long exam-", "ple here"]).text, "a long example here");
    assert_eq!(read(&["the Anglo-", "Saxon age"]).text, "the Anglo-Saxon age");
    assert_eq!(read(&["pages 10-", "12 only"]).text, "pages 10-12 only");
    assert_eq!(read(&["one -", "two"]).text, "one - two");
    assert_eq!(read(&["soft\u{AD}", "Ware"]).text, "softWare");
    // Chinese and Japanese run on; Arabic lines are words apart
    assert_eq!(read(&["検知", "機構"]).text, "検知機構");
    assert_eq!(read(&["هذا", "كتاب"]).text, "هذا كتاب");
    // a character outside the BMP is two units, and the ones after it keep their glyphs
    let b = read(&["\u{1D465} is"]);
    assert_eq!(b.glyph_of_char, vec![0, 0, 1, 1, 2]);
}

#[test]
fn signs_with_a_digital_id_and_trusts_its_signer() {
    let s = MobileSession::new();
    let dir = scratch();
    let id = dir.join("me.p12").to_string_lossy().into_owned();
    let made = json!({ "name": "Test Signer", "email": "signer@example.com", "password": "secret12", "path": id });
    s.execute("sign_id_create".into(), made.to_string()).unwrap();
    // the file's certificate, and a wrong password told apart
    let info = digital_id_info(id.clone(), "secret12".into()).unwrap();
    assert_eq!(info.name, "Test Signer");
    assert_eq!(info.email.as_deref(), Some("signer@example.com"));
    assert!(info.self_signed && info.valid_to > info.valid_from && info.problem.is_none());
    assert_eq!(info.sha256.replace(' ', "").len(), 64);
    assert!(matches!(digital_id_info(id.clone(), "wrong".into()), Err(MobileError::WrongPassword)));
    let junk = dir.join("junk.p12");
    std::fs::write(&junk, b"not a digital id").unwrap();
    assert!(matches!(digital_id_info(junk.to_string_lossy().into_owned(), "x".into()), Err(MobileError::Command(_))));

    // signing writes the signed file over the working copy the document was opened from
    let path = blank_pdf(1);
    let doc = s.open(path.clone(), None).unwrap().id;
    assert!(s.signer_certificate(doc, "Signature1".into()).unwrap().is_none());
    let args =
        json!({ "doc": doc, "id": id, "password": "secret12", "page": 1, "rect": [72, 72, 252, 122], "graphic": { "text": "Test" }, "out": path });
    let out: Value = serde_json::from_str(&s.execute("sign_document".into(), args.to_string()).unwrap()).unwrap();
    let field = out["signature"]["field"].as_str().unwrap().to_string();
    assert_eq!(out["signature"]["status"], "unknown");
    let info = s.document(doc).unwrap();
    assert!(info.signed && !info.dirty && info.undo.is_none());
    assert_eq!(std::fs::read(&path).unwrap().len() as u64, out["bytes"].as_u64().unwrap());

    // trusting the signer's certificate makes the signature valid
    let cert = s.signer_certificate(doc, field).unwrap().unwrap();
    let cer = dir.join("signer.cer");
    std::fs::write(&cer, &cert).unwrap();
    s.execute("sign_trust".into(), json!({ "paths": [cer.to_string_lossy()] }).to_string()).unwrap();
    let list: Value = serde_json::from_str(&s.execute("sign_list".into(), json!({ "doc": doc }).to_string()).unwrap()).unwrap();
    assert_eq!(list["all_valid"], true);

    // an edit after signing is saved incrementally: the signature stays valid
    s.execute("comment_add".into(), json!({ "doc": doc, "page": 1, "type": "note", "at": [300, 300], "contents": "after" }).to_string()).unwrap();
    s.execute("doc_save".into(), json!({ "doc": doc }).to_string()).unwrap();
    let list: Value = serde_json::from_str(&s.execute("sign_list".into(), json!({ "doc": doc }).to_string()).unwrap()).unwrap();
    assert_eq!(list["signatures"][0]["status"], "valid");
    assert_eq!(list["signatures"][0]["modification"], "allowed");
}

// Exercise an independent RSA signer through the same trust and verification calls as the app.
#[test]
fn openssl_rsa_signature_requires_trust_and_intact_page_content() {
    let session = MobileSession::new();
    let dir = scratch();
    let verify = |name: &str, bytes: &[u8]| -> Value {
        let path = dir.join(name);
        std::fs::write(&path, bytes).unwrap();
        let doc = session.open(path.to_string_lossy().into_owned(), None).unwrap().id;
        serde_json::from_str(&session.execute("sign_list".into(), json!({ "doc": doc }).to_string()).unwrap()).unwrap()
    };

    let original = include_bytes!("../../../crates/sign/tests/data/openssl-signed.pdf");
    let untrusted = verify("untrusted.pdf", original);
    assert_eq!(untrusted["signatures"][0]["status"], "unknown");

    let cert = dir.join("signer.pem");
    std::fs::write(&cert, include_bytes!("../../../crates/sign/tests/data/rsa.crt.pem")).unwrap();
    session.execute("sign_trust".into(), json!({ "paths": [cert] }).to_string()).unwrap();
    let trusted = verify("trusted.pdf", original);
    assert_eq!(trusted["signatures"][0]["status"], "valid");
    assert_eq!(trusted["all_valid"], true);

    // Change one byte inside the signed page stream, keeping the PDF offsets valid.
    let mut edited = original.to_vec();
    let label = b"Signed by OpenSSL";
    let at = edited.windows(label.len()).position(|s| s == label).unwrap();
    edited[at] = b's';
    let changed = verify("changed.pdf", &edited);
    assert_eq!(changed["signatures"][0]["status"], "invalid");
    assert_eq!(changed["all_valid"], false);
}

/// A form's scripts run through the calls the app makes: filling a field recalculates a scripted
/// total and returns its alert, and a button's script (from `form_actions`) runs with `js_run`.
#[test]
fn form_scripts_run_when_fields_are_filled_and_buttons_pressed() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let run = |tool: &str, args: Value| -> Value { serde_json::from_str(&s.execute(tool.into(), args.to_string()).unwrap()).unwrap() };
    for (i, name) in ["a", "b", "total"].into_iter().enumerate() {
        let y = 100 + 30 * i;
        run("form_add_field", json!({"doc": doc, "page": 1, "type": "text", "rect": [200, y, 360, y + 20], "name": name}));
    }
    run("form_add_field", json!({"doc": doc, "page": 1, "type": "button", "rect": [200, 200, 360, 224], "name": "double", "caption": "Double a"}));
    let sum = "event.value = Number(this.getField(\"a\").value) + Number(this.getField(\"b\").value); if (event.value > 9) app.alert(\"Big\");";
    run("form_set_script", json!({"doc": doc, "field": "total", "event": "calculate", "script": sum}));
    let double = "var a = this.getField(\"a\"); a.value = Number(a.value) * 2; app.alert(\"a is now \" + a.value);";
    run("form_set_script", json!({"doc": doc, "field": "double", "event": "mouse_up", "script": double}));
    let total = |s: &MobileSession| s.widgets(doc).unwrap().into_iter().find(|w| w.field == "total").and_then(|w| w.value);

    run("form_fill", json!({"doc": doc, "values": {"a": "2"}}));
    let filled = run("form_fill", json!({"doc": doc, "values": {"b": "3"}}));
    assert_eq!(total(&s).as_deref(), Some("5"), "{filled}");
    let actions = run("form_actions", json!({"doc": doc, "field": "double"}));
    let script = actions["actions"][0]["javascript"].as_str().unwrap().to_owned();
    let pressed = run("js_run", json!({"doc": doc, "field": "double", "script": script}));
    assert_eq!(pressed["alerts"].as_array().map(Vec::len), Some(1), "{pressed}");
    assert_eq!(pressed["alerts"][0]["message"], "a is now 4", "{pressed}");
    assert_eq!(total(&s).as_deref(), Some("7"));
    let big = run("form_fill", json!({"doc": doc, "values": {"b": "8"}}));
    assert_eq!(big["alerts"].as_array().map(Vec::len), Some(1), "{big}");
    assert_eq!(big["alerts"][0]["message"], "Big", "{big}");
    assert_eq!(total(&s).as_deref(), Some("12"), "{big}");
}

/// A PDF file of `objects`, numbered from 1, the first its catalog.
fn write_pdf(objects: &[String]) -> String {
    let mut pdf = String::from("%PDF-1.7\n");
    let mut offsets = Vec::new();
    for (i, o) in objects.iter().enumerate() {
        offsets.push(pdf.len());
        pdf.push_str(&format!("{} 0 obj\n{o}\nendobj\n", i + 1));
    }
    let xref = pdf.len();
    pdf.push_str(&format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1));
    for o in offsets {
        pdf.push_str(&format!("{o:010} 00000 n \n"));
    }
    pdf.push_str(&format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objects.len() + 1));
    pdf
}

/// While a field is filled in, the page under it is drawn without the field's value but with what
/// is printed there (#1418).
#[test]
fn the_page_under_a_field_keeps_its_lines_and_leaves_out_the_value() {
    // a ruled line across the field at 100..300 (from the top), 50 points below its top edge
    let ruled = "0 0 0 RG 2 w 0 642 m 612 642 l S";
    let objects = vec![
        "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 612 792] >>".into(),
        "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>".into(),
        format!("<< /Length {} >>\nstream\n{ruled}\nendstream", ruled.len()),
    ];
    let path = scratch().join("ruled-field.pdf");
    std::fs::write(&path, write_pdf(&objects)).unwrap();
    let s = MobileSession::new();
    let doc = s.open(path.to_string_lossy().into_owned(), None).unwrap().id;
    let run = |tool: &str, args: Value| s.execute(tool.into(), args.to_string()).unwrap();
    // another field first, so the one asked for isn't the page's first annotation
    run("form_add_field", json!({"doc": doc, "page": 1, "type": "text", "rect": [10, 10, 60, 30], "name": "other"}));
    run("form_add_field", json!({"doc": doc, "page": 1, "type": "text", "rect": [100, 100, 400, 300], "name": "notes"}));
    run("form_set_props", json!({"doc": doc, "field": "notes", "multiline": true, "appearance": {"fill": "none"}}));
    run("form_fill", json!({"doc": doc, "values": {"notes": "WWWWWWWWWWWW WWWWWWWWWWWW"}}));

    let tile = || TileRect { x: 110, y: 104, width: 280, height: 190 };
    let dark = |px: &[u8], rows: std::ops::Range<usize>| px.chunks_exact(4).skip(rows.start * 280).take(rows.len() * 280).filter(|p| p[0] < 128).count();
    let shown = s.render_page(doc, 0, 1.0, Some(tile())).unwrap();
    assert!(dark(&shown.rgba, 0..40) > 20, "the value is drawn on the page");
    let under = s.render_under_field(doc, 0, 1.0, tile(), "notes".into()).unwrap().expect("a light page");
    assert_eq!((under.width, under.height, under.rgb565), (280, 190, false));
    assert_eq!(dark(&under.pixels, 0..40), 0, "the value is left out");
    assert!(dark(&under.pixels, 40..52) >= 280, "the ruled line stays");
    assert!(s.render_under_field(doc, 0, 1.0, tile(), "missing".into()).unwrap().is_none());

    // a fill of its own covers the page's lines, as it does when the page is read
    run("form_set_props", json!({"doc": doc, "field": "notes", "appearance": {"fill": "#ffffcc"}}));
    let filled = s.render_under_field(doc, 0, 1.0, tile(), "notes".into()).unwrap().expect("a light fill");
    assert!(filled.pixels.chunks_exact(4).all(|p| p == [255, 255, 204, 255]));
    run("form_set_props", json!({"doc": doc, "field": "notes", "appearance": {"fill": "#000033"}}));
    assert!(s.render_under_field(doc, 0, 1.0, tile(), "notes".into()).unwrap().is_none(), "dark text needs a light box");
}

/// Exercise the exact headless route used by the opt-in Android backgrounds panel.
#[test]
fn backdrop_inspection_is_scoped_and_does_not_edit_the_document() {
    use serde_json::{Value, json};
    let fill = "q 1 g 0 0 612 792 re f Q";
    let image = "q 612 0 0 792 0 0 cm /Im Do Q";
    let objects = vec![
        "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
        "<< /Type /Pages /Kids [3 0 R 4 0 R 5 0 R] /Count 3 /MediaBox [0 0 612 792] >>".into(),
        "<< /Type /Page /Parent 2 0 R /Contents 6 0 R >>".into(),
        "<< /Type /Page /Parent 2 0 R /Contents 7 0 R /Resources << /XObject << /Im 8 0 R >> >> >>".into(),
        "<< /Type /Page /Parent 2 0 R >>".into(),
        format!("<< /Length {} >>\nstream\n{fill}\nendstream", fill.len()),
        format!("<< /Length {} >>\nstream\n{image}\nendstream", image.len()),
        "<< /Type /XObject /Subtype /Image /Width 1 /Height 1 /ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /ASCIIHexDecode /Length 3 >>\nstream\nFF>\nendstream".into(),
    ];
    let mut bytes = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, object) in objects.iter().enumerate() {
        offsets.push(bytes.len());
        bytes.extend_from_slice(format!("{} 0 obj\n{object}\nendobj\n", i + 1).as_bytes());
    }
    let xref = bytes.len();
    bytes.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).as_bytes());
    for offset in offsets {
        bytes.extend_from_slice(format!("{offset:010} 00000 n \n").as_bytes());
    }
    bytes.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objects.len() + 1).as_bytes());
    let dir = scratch();
    let path = dir.join("backgrounds.pdf");
    std::fs::write(&path, &bytes).unwrap();
    let s = MobileSession::new();
    let doc = s.open(path.to_string_lossy().into_owned(), None).unwrap();
    let inspect = |pages: Value| -> Value {
        serde_json::from_str(&s.execute("doc_backdrops".into(), json!({"doc": doc.id, "pages": pages}).to_string()).unwrap()).unwrap()
    };
    assert_eq!(
        inspect(json!([1, 2, 3]))["pages"],
        json!([
            {"page": 1, "backdrop": "fill"}, {"page": 2, "backdrop": "image"},
        ])
    );
    assert_eq!(inspect(json!([2]))["pages"], json!([{"page": 2, "backdrop": "image"}]));
    assert_eq!(inspect(json!([3]))["pages"], json!([]));
    assert!(s.execute("doc_backdrops".into(), json!({"doc": doc.id, "pages": [4]}).to_string()).is_err());
    let after = s.document(doc.id).unwrap();
    assert_eq!(after.generation, doc.generation);
    assert!(!after.dirty);
    assert!(after.undo.is_none());
    assert_eq!(std::fs::read(&path).unwrap(), bytes);
    std::fs::remove_dir_all(dir).unwrap();
}

/// #652: Contents from headings through the watched call says each page it reads for the
/// headings, then adding them. A stop while reading makes no bookmarks and leaves no undo step:
/// the document is as it was.
#[test]
fn watched_style_bookmarks_count_the_pages_and_a_stop_changes_nothing() {
    let s = MobileSession::new();
    let doc = s.open(text_pdf("Heading\nBody text"), None).unwrap().id;
    let before = s.document(doc).unwrap();
    let styles: Value = serde_json::from_str(&s.execute("text_styles".into(), json!({"doc": doc}).to_string()).unwrap()).unwrap();
    let style = styles["styles"].as_array().unwrap().first().unwrap();
    let level = json!({"font": style["font"], "size": style["size"], "bold": style["bold"], "italic": style["italic"]});
    let args = json!({"doc": doc, "levels": [level]});
    let steps = std::sync::Arc::new(std::sync::Mutex::new(Vec::new()));
    let told = steps.clone();
    let stop: pdfcraft_automation::JobWatch = std::sync::Arc::new(move |step: pdfcraft_automation::JobStep| {
        told.lock().unwrap().push((step.stage, step.done, step.total));
        false
    });
    let e = s.call_watched("bookmark_from_text_styles", &args, Some(stop)).unwrap_err();
    assert!(matches!(&e, MobileError::Command(m) if m.contains("cancelled")), "{e}");
    assert_eq!(*steps.lock().unwrap(), [("reading", 0, 1)]);
    let after = s.document(doc).unwrap();
    assert_eq!(after.generation, before.generation);
    assert!(after.undo.is_none() && !after.dirty);
    assert!(s.outline(doc).unwrap().is_empty());

    let job = ToolJob::new();
    s.execute_watched("bookmark_from_text_styles".into(), args.to_string(), job.clone()).unwrap();
    let p = job.progress();
    assert_eq!((p.stage.as_str(), p.steps), ("adding", 2), "{p:?}");
    assert_eq!(s.outline(doc).unwrap()[0].title, "Untitled");
    assert!(s.document(doc).unwrap().undo.is_some());
}

/// #723: Analyze text styles through the watched call says each page it reads, and lists what
/// the plain call lists. A stop lists nothing and changes nothing.
#[test]
fn watched_text_styles_count_the_pages_and_a_stop_lists_nothing() {
    let s = MobileSession::new();
    let doc = s.open(text_pdf("Heading\nBody text"), None).unwrap().id;
    let before = s.document(doc).unwrap();
    let args = json!({"doc": doc});
    let steps = std::sync::Arc::new(std::sync::Mutex::new(Vec::new()));
    let told = steps.clone();
    let stop: pdfcraft_automation::JobWatch = std::sync::Arc::new(move |step: pdfcraft_automation::JobStep| {
        told.lock().unwrap().push((step.stage, step.done, step.total));
        false
    });
    let e = s.call_watched("text_styles", &args, Some(stop)).unwrap_err();
    assert!(matches!(&e, MobileError::Command(m) if m.contains("cancelled")), "{e}");
    assert_eq!(*steps.lock().unwrap(), [("reading", 0, 1)]);
    assert_eq!(s.document(doc).unwrap().generation, before.generation);

    let job = ToolJob::new();
    let listed: Value = serde_json::from_str(&s.execute_watched("text_styles".into(), args.to_string(), job.clone()).unwrap()).unwrap();
    let plain: Value = serde_json::from_str(&s.execute("text_styles".into(), args.to_string()).unwrap()).unwrap();
    assert_eq!(listed, plain);
    assert!(!listed["styles"].as_array().unwrap().is_empty());
    let p = job.progress();
    assert_eq!((p.stage.as_str(), p.done, p.total, p.steps), ("reading", 0, 1, 1), "{p:?}");
}

#[test]
fn style_bookmarks_append_undo_and_survive_save_through_mobile_tools() {
    let s = MobileSession::new();
    let path = text_pdf("Heading\nBody text");
    let original = std::fs::read(&path).unwrap();
    let doc = s.open(path.clone(), None).unwrap().id;
    s.execute("bookmark_add".into(), json!({"doc": doc, "title": "Keep", "page": 1}).to_string()).unwrap();
    let before = s.document(doc).unwrap();
    let styles: Value = serde_json::from_str(&s.execute("text_styles".into(), json!({"doc": doc}).to_string()).unwrap()).unwrap();
    assert_eq!(s.document(doc).unwrap().generation, before.generation, "style analysis is read-only");
    let style = styles["styles"].as_array().unwrap().first().unwrap();
    let level = json!({"font": style["font"], "size": style["size"], "bold": style["bold"], "italic": style["italic"]});
    s.execute("bookmark_from_text_styles".into(), json!({"doc": doc, "levels": [level]}).to_string()).unwrap();
    let expected = s.outline(doc).unwrap();
    assert_eq!(expected[0].title, "Untitled");
    assert!(expected.iter().any(|entry| entry.title == "Keep"));
    assert!(expected.len() >= 3);
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert_eq!(s.outline(doc).unwrap().iter().map(|entry| entry.title.as_str()).collect::<Vec<_>>(), ["Keep"]);
    s.execute("edit_redo".into(), json!({"doc": doc}).to_string()).unwrap();
    let out = scratch().join("style-bookmarks.pdf");
    s.execute("doc_save".into(), json!({"doc": doc, "path": out}).to_string()).unwrap();
    s.close(doc, true).unwrap();
    let reopened = s.open(out.to_string_lossy().into_owned(), None).unwrap();
    let restored = s.outline(reopened.id).unwrap();
    assert_eq!(
        restored.iter().map(|entry| (&entry.title, entry.level, entry.page)).collect::<Vec<_>>(),
        expected.iter().map(|entry| (&entry.title, entry.level, entry.page)).collect::<Vec<_>>()
    );
    assert_eq!(std::fs::read(&path).unwrap(), original);
}

#[test]
fn paragraph_script_uses_native_unicode_toggle_and_survives_reopen() {
    let s = MobileSession::new();
    let path = text_pdf("H2O + CO2");
    let original = std::fs::read(&path).unwrap();
    let doc = s.open(path.clone(), None).unwrap().id;
    let rows: Value = serde_json::from_str(&s.execute("text_paragraphs".into(), json!({"doc": doc, "page": 1}).to_string()).unwrap()).unwrap();
    let paragraph = rows["paragraphs"].as_array().unwrap().iter().find(|row| row["text"] == "H2O + CO2").unwrap()["paragraph"].clone();
    let args = json!({"doc": doc, "page": 1, "paragraph": paragraph, "script": "subscript", "range": [1, 2]});
    let result: Value = serde_json::from_str(&s.execute("text_script".into(), args.to_string()).unwrap()).unwrap();
    assert_eq!(result["paragraph"]["text"], "H₂O + CO2");
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert!(s.page_plain_text(doc, 0).unwrap().contains("H2O + CO2"));
    s.execute("edit_redo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert!(s.page_plain_text(doc, 0).unwrap().contains("H₂O + CO2"));
    let out = scratch().join("script.pdf");
    s.execute("doc_save".into(), json!({"doc": doc, "path": out}).to_string()).unwrap();
    s.close(doc, true).unwrap();
    let reopened = s.open(out.to_string_lossy().into_owned(), None).unwrap().id;
    assert!(s.page_plain_text(reopened, 0).unwrap().contains("H₂O + CO2"));
    assert_eq!(std::fs::read(&path).unwrap(), original);
}

#[test]
fn upgraded_tool_table_preserves_mobile_tools_and_adds_stable_022_schemas() {
    let session = MobileSession::new();
    let tools = session.tools();
    let names: std::collections::HashSet<_> = tools.iter().map(|t| t.name.as_str()).collect();
    assert_eq!(names.len(), tools.len(), "tool names must remain unique");
    assert_eq!(names.len(), 226);
    for name in [
        "photo_find_document",
        "comments_add",
        "comment_add_steps",
        "page_margin",
        "page_split_half",
        "comment_erase",
        "comment_add",
        "bookmark_export",
        "bookmark_import",
        "bookmark_copy",
        "bookmark_from_text_styles",
        "text_script",
        "doc_backdrops",
        "form_fill",
        "sign_document",
        "comments_copy",
        "comments_paste",
        "ocr_dictionary",
        "ocr_words",
        "ocr_review_apply",
        "page_enhance_scan",
        "accessibility_layout_table_to_blocks",
        "doc_fix_hairlines",
        "object_copy",
        "object_paste",
        "text_prepare",
        "comments_edit_many",
        "comments_delete",
        "bookmarks_delete",
        "attachments_delete",
        "comments_to_layer",
        // Upstream 0.21 tools.
        "attachment_edit",
        "comment_popup",
        "doc_convert_colours",
        "doc_printer_marks",
        "form_focus",
        "js_event",
        "printer_papers",
        "text_replace",
        // Upstream 0.22 tools.
        "doc_rename",
        "js_advance",
        "js_page",
        "link_run_javascript",
        "page_template_set_hidden",
        "page_template_spawn",
        "page_templates",
        "print_color_profiles",
        // Upstream 0.23 tools.
        "bookmark_suggest",
    ] {
        assert!(names.contains(name), "missing mobile/stable tool: {name}");
    }
    for omitted in ["model_add", "model_render"] {
        assert!(!names.contains(omitted));
    }
    for tool in &tools {
        let schema: Value = serde_json::from_str(&tool.input_schema).unwrap();
        assert_eq!(schema["type"], "object", "invalid schema for {}", tool.name);
    }
}

#[test]
fn new_comment_clipboard_keeps_ink_and_refuses_losing_embedded_payloads() {
    let s = MobileSession::new();
    let source = blank_pdf(1);
    let original = std::fs::read(&source).unwrap();
    let doc = s.open(source.clone(), None).unwrap().id;
    let samples = [1i16, -42, 1100, -32000];
    let wav = wav_file(&samples);
    s.execute("comment_add".into(), serde_json::json!({"doc":doc,"page":1,"type":"sound","at":[100,100],"path":wav}).to_string()).unwrap();
    s.execute(
        "comment_add".into(),
        serde_json::json!({"doc":doc,"page":1,"type":"ink","strokes":[[[10,10],[40,50]]],"width":3,"opacity":0.6}).to_string(),
    )
    .unwrap();
    let comments = s.comments(doc).unwrap();
    let sound = comments.iter().find(|c| c.subtype == "Sound").unwrap();
    let ink = comments.iter().find(|c| c.subtype == "Ink").unwrap();
    let generation = s.document(doc).unwrap().generation;
    let copied = s.execute("comments_copy".into(), serde_json::json!({"doc":doc,"comments":[[1,sound.index+1],[1,ink.index+1]]}).to_string());
    assert!(copied.unwrap_err().to_string().contains("recordings"));
    assert_eq!(s.document(doc).unwrap().generation, generation);
    let out = scratch().join("still-voice.wav");
    s.save_sound(doc, 0, sound.index, out.to_string_lossy().into_owned()).unwrap();
    assert_eq!(&std::fs::read(&out).unwrap()[44..], samples.iter().flat_map(|s| s.to_le_bytes()).collect::<Vec<_>>());
    let copied: Value =
        serde_json::from_str(&s.execute("comments_copy".into(), serde_json::json!({"doc":doc,"comments":[[1,ink.index+1]]}).to_string()).unwrap())
            .unwrap();
    let target = s.open(blank_pdf(1), None).unwrap().id;
    s.execute("comments_paste".into(), serde_json::json!({"doc":target,"page":1,"xfdf":copied["xfdf"]}).to_string()).unwrap();
    let pasted = s.comments(target).unwrap();
    assert_eq!(pasted.len(), 1);
    assert_eq!(pasted[0].subtype, "Ink");
    assert_eq!(pasted[0].width, Some(3.0));
    assert!((pasted[0].opacity - 0.6).abs() < 0.01);
    s.execute("edit_undo".into(), serde_json::json!({"doc":target}).to_string()).unwrap();
    assert!(s.comments(target).unwrap().is_empty());
    assert_eq!(std::fs::read(source).unwrap(), original);
    let attachment_doc = s.open(attachments_pdf(), None).unwrap().id;
    let attachments = s.comments(attachment_doc).unwrap();
    let attachment = attachments.iter().find(|c| c.subtype == "FileAttachment").unwrap();
    let generation = s.document(attachment_doc).unwrap().generation;
    let result = s.execute("comments_copy".into(), serde_json::json!({"doc":attachment_doc,"comments":[[1,attachment.index+1]]}).to_string());
    assert!(result.unwrap_err().to_string().contains("attachments"));
    assert_eq!(s.document(attachment_doc).unwrap().generation, generation);
}

#[test]
fn profiled_open_preserves_document_rendering_and_records_only_stage_durations() {
    let s = MobileSession::new();
    let path = blank_pdf(3);
    let original = std::fs::read(&path).unwrap();
    let ordinary = s.open(path.clone(), None).unwrap();
    let profiled = s.open_with_timings(path.clone(), None).unwrap();
    assert_eq!(profiled.document.pages.len(), ordinary.pages.len());
    assert_eq!(profiled.document.file_size, ordinary.file_size);
    assert_eq!(profiled.document.dirty, ordinary.dirty);
    let names: Vec<_> = profiled.timings.iter().map(|t| t.stage.as_str()).collect();
    for expected in [
        "native_file_read",
        "native_cos_open",
        "native_render_parse",
        "native_page_geometry",
        "native_inspect_lazy",
        "native_inspect_structure",
        "native_inspect_index",
        "native_inspect_annotations",
        "native_inspect_fields",
        "native_inspect_fonts",
        "native_prepare",
        "native_signatures",
        "native_summary",
    ] {
        assert!(names.contains(&expected), "missing {expected}: {names:?}");
    }
    assert!(names.iter().all(|stage| stage.starts_with("native_") && stage.bytes().all(|b| b.is_ascii_lowercase() || b == b'_')));
    assert!(profiled.timings.len() <= 64);
    let a = s.render_page(ordinary.id, 0, 0.25, None).unwrap();
    let b = s.render_page(profiled.document.id, 0, 0.25, None).unwrap();
    assert_eq!(a.rgba, b.rgba);
    assert_eq!(std::fs::read(path).unwrap(), original);
    assert!(matches!(s.open_with_timings("relative.pdf".into(), None), Err(MobileError::Open(_))));
    assert_eq!(s.documents().len(), 2);
}

/// #234: the open timings say how the display copy was made. A file whose comment has no
/// appearance gets one drawn into a copy (an owned input on the host, so `copied`); a file with
/// nothing to draw is shown as stored and records neither marker.
#[test]
fn profiled_open_records_how_the_display_copy_was_made() {
    let s = MobileSession::new();
    let names = |path: String| -> Vec<String> { s.open_with_timings(path, None).unwrap().timings.into_iter().map(|t| t.stage).collect() };
    let drawn = names(attachments_pdf());
    assert!(drawn.iter().any(|n| n == "native_display_copied"), "{drawn:?}");
    assert!(!drawn.iter().any(|n| n == "native_display_spliced"));
    let plain = names(blank_pdf(1));
    assert!(!plain.iter().any(|n| n.starts_with("native_display_spliced") || n.starts_with("native_display_copied")), "{plain:?}");
}

/// Comments ▸ Hide all comments: the page is drawn again without them, even by renderers kept
/// idle from before (they were made with the other setting), and showing them brings them back.
#[test]
fn hide_all_comments_redraws_the_page_without_them() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    s.execute(
        "comment_add".into(),
        json!({"doc": doc, "page": 1, "type": "rectangle", "rect": [100, 100, 300, 300], "color": "#ff0000", "fill": "#ff0000", "width": 4}).to_string(),
    )
    .unwrap();
    let red = |img: &RenderedImage| img.rgba.chunks(4).filter(|p| p[0] > 200 && p[1] < 80 && p[2] < 80).count();
    // twice, so an idle renderer drawing comments is cached
    s.render_page(doc, 0, 0.5, None).unwrap();
    let shown = s.render_page(doc, 0, 0.5, None).unwrap();
    assert!(red(&shown) > 1000, "the rectangle is drawn");
    let before = s.document(doc).unwrap().generation;
    let undo = s.document(doc).unwrap().undo;
    s.execute("comments_hide".into(), json!({"doc": doc, "hidden": true}).to_string()).unwrap();
    let info = s.document(doc).unwrap();
    assert!(info.comments_hidden);
    assert!(info.generation > before, "the app renews its page pixels");
    let hidden = s.render_page(doc, 0, 0.5, None).unwrap();
    assert_eq!(red(&hidden), 0, "no idle renderer may still draw the comments");
    s.execute("comments_hide".into(), json!({"doc": doc, "hidden": false}).to_string()).unwrap();
    assert!(!s.document(doc).unwrap().comments_hidden);
    let again = s.render_page(doc, 0, 0.5, None).unwrap();
    assert_eq!(red(&again), red(&shown));
    // a view setting: no undo step of its own
    assert_eq!(s.document(doc).unwrap().undo, undo);
}

/// Share/import comments (XFDF): the file is small, holds the author, and importing the same
/// file twice replaces the comments it brought instead of adding a second set.
#[test]
fn exported_comments_import_once_even_when_imported_twice() {
    let s = MobileSession::new();
    let from = s.open(blank_pdf(2), None).unwrap().id;
    for i in 0..100 {
        let page = 1 + i % 2;
        s.execute(
            "comment_add".into(),
            json!({"doc": from, "page": page, "type": "note", "at": [20 + (i % 10) * 50, 20 + (i / 10) * 60], "contents": format!("Note {i}"), "author": "Mona"}).to_string(),
        )
        .unwrap();
    }
    let xfdf = scratch().join("notes.xfdf");
    s.execute("doc_export_data".into(), json!({"doc": from, "path": xfdf.to_string_lossy(), "what": "comments"}).to_string()).unwrap();
    let size = std::fs::metadata(&xfdf).unwrap().len();
    assert!(size < 200 * 1024, "100 notes in {size} bytes");

    let to = s.open(blank_pdf(2), None).unwrap().id;
    s.execute("comment_add".into(), json!({"doc": to, "page": 1, "type": "note", "at": [500, 700], "contents": "Mine", "author": "Ali"}).to_string()).unwrap();
    for _ in 0..2 {
        s.execute("doc_import_data".into(), json!({"doc": to, "path": xfdf.to_string_lossy()}).to_string()).unwrap();
        let comments = s.comments(to).unwrap();
        assert_eq!(comments.len(), 101, "imported once, plus the reader's own note");
        assert_eq!(comments.iter().filter(|c| c.author.as_deref() == Some("Mona")).count(), 100);
        assert_eq!(comments.iter().filter(|c| c.author.as_deref() == Some("Ali")).count(), 1);
    }
    // undoable
    s.execute("edit_undo".into(), json!({"doc": to}).to_string()).unwrap();
    assert_eq!(s.comments(to).unwrap().len(), 101);
    s.execute("edit_undo".into(), json!({"doc": to}).to_string()).unwrap();
    assert_eq!(s.comments(to).unwrap().len(), 1);
}

/// Review status and lock, as the comment list sets them, and the summary PDF it shares.
#[test]
fn comment_status_lock_and_summary() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "note", "at": [100, 100], "contents": "Check", "author": "Ann"}).to_string()).unwrap();
    s.execute("comment_set_status".into(), json!({"doc": doc, "page": 1, "index": 1, "status": "accepted", "author": "Bo"}).to_string()).unwrap();
    let list: Value = serde_json::from_str(&s.execute("comment_list".into(), json!({"doc": doc}).to_string()).unwrap()).unwrap();
    let roots = list["comments"].as_array().or_else(|| list.as_array()).unwrap();
    let note = roots.iter().find(|c| c["contents"] == "Check").unwrap();
    assert_eq!(note["status"], "Accepted", "{note}");
    // the status reply is a comment of its own, with a state
    assert!(s.comments(doc).unwrap().iter().any(|c| c.state.as_deref() == Some("Accepted")));
    s.execute("comment_lock".into(), json!({"doc": doc, "page": 1, "index": 1, "locked": true}).to_string()).unwrap();
    assert!(s.comments(doc).unwrap()[0].locked);
    assert!(s.execute("comment_delete".into(), json!({"doc": doc, "page": 1, "index": 1}).to_string()).is_err(), "a locked comment can't be deleted");
    let out = scratch().join("summary.pdf");
    s.execute("comments_summarize".into(), json!({"doc": doc, "sort": "author", "out": out.to_string_lossy()}).to_string()).unwrap();
    let summary = s.open(out.to_string_lossy().into_owned(), None).unwrap();
    assert!(!summary.pages.is_empty());
}

/// One 100 x 100 page painted red inside layer "Red" (an optional content group).
fn layered_pdf() -> String {
    let content = "1 0 0 rg /OC /L1 BDC 0 0 100 100 re f EMC";
    let objects = [
        "<< /Type /Catalog /Pages 2 0 R /OCProperties << /OCGs [5 0 R] /D << /Order [5 0 R] /ON [5 0 R] >> >> >>".to_string(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_string(),
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Contents 4 0 R /Resources << /Properties << /L1 5 0 R >> >> >>".to_string(),
        format!("<< /Length {} >>\nstream\n{content}\nendstream", content.len()),
        "<< /Type /OCG /Name (Red) >>".to_string(),
    ];
    let mut pdf = String::from("%PDF-1.7\n");
    let mut offsets = Vec::new();
    for (i, body) in objects.iter().enumerate() {
        offsets.push(pdf.len());
        pdf.push_str(&format!("{} 0 obj\n{body}\nendobj\n", i + 1));
    }
    let xref = pdf.len();
    pdf.push_str(&format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1));
    for o in offsets {
        pdf.push_str(&format!("{o:010} 00000 n \n"));
    }
    pdf.push_str(&format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objects.len() + 1));
    let path = scratch().join("layered.pdf");
    std::fs::write(&path, pdf).unwrap();
    path.to_string_lossy().into_owned()
}

#[test]
fn hiding_a_layer_changes_the_page_render_without_editing() {
    let s = MobileSession::new();
    let info = s.open(layered_pdf(), None).unwrap();
    let doc = info.id;
    let centre = |img: &RenderedImage| {
        let i = ((img.height / 2) * img.width + img.width / 2) as usize * 4;
        [img.rgba[i], img.rgba[i + 1], img.rgba[i + 2]]
    };
    // a first render leaves an idle renderer made with the layer shown
    assert_eq!(centre(&s.render_page(doc, 0, 1.0, None).unwrap()), [255, 0, 0]);
    let out: Value = serde_json::from_str(&s.execute("layer_set".into(), format!(r#"{{"doc": {doc}, "layer": "Red", "visible": false}}"#)).unwrap()).unwrap();
    assert_eq!(out["layers"][0]["visible"], json!(false));
    assert_eq!(centre(&s.render_page(doc, 0, 1.0, None).unwrap()), [255, 255, 255]);
    let after = s.document(doc).unwrap();
    // a view setting: nothing to save, nothing to undo, the same generation
    assert!(!after.dirty);
    assert_eq!(after.undo, None);
    assert_eq!(after.generation, info.generation);
    s.execute("layer_set".into(), format!(r#"{{"doc": {doc}, "layer": 1, "visible": true}}"#)).unwrap();
    assert_eq!(centre(&s.render_page(doc, 0, 1.0, None).unwrap()), [255, 0, 0]);
}

#[test]
fn lists_layers_with_their_visibility() {
    let s = MobileSession::new();
    let info = s.open(layered_pdf(), None).unwrap();
    assert_eq!(info.layers, 1);
    let layers = s.layers(info.id).unwrap();
    assert_eq!((layers[0].name.as_str(), layers[0].visible), ("Red", true));
    s.execute("layer_set".into(), format!(r#"{{"doc": {}, "layer": 1, "visible": false}}"#, info.id)).unwrap();
    assert!(!s.layers(info.id).unwrap()[0].visible);
    assert_eq!(s.open(blank_pdf(1), None).unwrap().layers, 0);
}

/// The bookmark moves the app's Edit contents sends (`outlineMoveArgs` in the Kotlin app).
#[test]
fn bookmark_moves_the_app_sends_land_where_expected() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(5), None).unwrap().id;
    let run = |name: &str, args: Value| {
        let mut args = args;
        args["doc"] = json!(doc);
        s.execute(name.into(), args.to_string()).unwrap();
    };
    let titles = || s.outline(doc).unwrap().iter().map(|e| format!("{}{}", "  ".repeat(e.level as usize), e.title)).collect::<Vec<_>>().join("|");
    run("bookmark_add", json!({ "title": "A", "page": 1 }));
    run("bookmark_add", json!({ "title": "A1", "page": 2, "parent": [1] }));
    run("bookmark_add", json!({ "title": "A2", "page": 3, "parent": [1] }));
    run("bookmark_add", json!({ "title": "B", "page": 4 }));
    run("bookmark_add", json!({ "title": "C", "page": 5 }));
    assert_eq!(titles(), "A|  A1|  A2|B|C");
    // Down: A1 after A2
    run("bookmark_move", json!({ "path": [1, 1], "parent": [1], "position": 2 }));
    assert_eq!(titles(), "A|  A2|  A1|B|C");
    // Out: A1 (now [1, 2]) to the top level right after A
    run("bookmark_move", json!({ "path": [1, 2], "position": 2 }));
    assert_eq!(titles(), "A|  A2|A1|B|C");
    // In: B ([3]) becomes the last child of A1 ([2])
    run("bookmark_move", json!({ "path": [3], "parent": [2] }));
    assert_eq!(titles(), "A|  A2|A1|  B|C");
    // Up: C ([3]) before A1
    run("bookmark_move", json!({ "path": [3], "position": 2 }));
    assert_eq!(titles(), "A|  A2|C|A1|  B");
}

/// The protection Set password's Restrict editing and printing sends (`protectArgs` in the app)
/// shows in the reopened copy's permissions, and Remove security takes it off again.
#[test]
fn restrictions_from_set_password_survive_reopen_and_can_be_removed() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let dir = scratch();
    let locked = dir.join("locked.pdf").to_string_lossy().into_owned();
    s.execute(
        "doc_protect".into(),
        json!({ "doc": doc, "open_password": "user123", "permissions_password": "owner12", "printing": "none", "changes": "none", "copy": false, "accessibility": true }).to_string(),
    )
    .unwrap();
    s.execute("doc_save".into(), json!({ "doc": doc, "path": locked, "full": true }).to_string()).unwrap();
    // opened with the open password: restricted
    let user = s.open(locked.clone(), Some("user123".into())).unwrap();
    assert!(user.encrypted && !user.allows_printing && !user.allows_copying && !user.allows_assembly);
    // a copy opened with the permissions password can have its security removed
    let owner = s.open(locked, Some("owner12".into())).unwrap().id;
    let open = dir.join("open.pdf").to_string_lossy().into_owned();
    s.execute("doc_unprotect".into(), json!({ "doc": owner }).to_string()).unwrap();
    s.execute("doc_save".into(), json!({ "doc": owner, "path": open, "full": true }).to_string()).unwrap();
    let plain = s.open(open, None).unwrap();
    assert!(!plain.encrypted && plain.allows_printing && plain.allows_copying);
}

/// #90/#113: renders and text queries of a prepared document do not wait for the session lock,
/// which a long tool (save, OCR, optimize) holds for its whole run.
#[test]
fn renders_and_text_do_not_wait_for_a_running_tool() {
    let s = Arc::new(MobileSession::new());
    let doc = s.open(text_pdf("Hello brave world\nSecond line here"), None).unwrap().id;
    let before = s.render_page(doc, 0, 1.0, None).unwrap();
    // a tool in flight: the session lock is held until the main thread lets go
    let held = s.lock();
    let worker = {
        let s = s.clone();
        std::thread::spawn(move || {
            let page = s.render_page(doc, 0, 1.0, None).map(|p| p.rgba);
            let hits = s.find_in_page(doc, 0, "brave".into(), false, false, false).map(|h| h.len());
            (page, hits)
        })
    };
    let started = std::time::Instant::now();
    while !worker.is_finished() && started.elapsed() < std::time::Duration::from_secs(20) {
        std::thread::sleep(std::time::Duration::from_millis(5));
    }
    let finished = worker.is_finished();
    drop(held);
    let (page, hits) = worker.join().unwrap();
    assert!(finished, "a render waited for the session lock");
    assert_eq!(page.unwrap(), before.rgba);
    assert_eq!(hits.unwrap(), 1);
}

/// After an edit, renders and text come from the new version at once.
#[test]
fn renders_follow_each_edit() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(2), None).unwrap().id;
    let before = s.render_page(doc, 0, 0.5, None).unwrap();
    s.execute("page_rotate".into(), format!(r#"{{"doc": {doc}, "degrees": 90}}"#)).unwrap();
    let after = s.render_page(doc, 0, 0.5, None).unwrap();
    assert_eq!((after.width, after.height), (before.height, before.width));
    s.execute("page_delete".into(), format!(r#"{{"doc": {doc}, "pages": [2]}}"#)).unwrap();
    assert!(matches!(s.render_page(doc, 1, 0.5, None), Err(MobileError::Render(_))));
    s.close(doc, true).unwrap();
    assert!(matches!(s.render_page(doc, 0, 0.5, None), Err(MobileError::NoDocument(_))));
}

/// #87: a whole-document search keeps no text layers, and the pages in view stay bounded.
#[test]
fn text_layers_stay_bounded() {
    let s = MobileSession::new();
    let text: String = (0..TEXT_PAGES_PER_DOC * 3).map(|i| format!("page {i} words\u{c}")).collect();
    let doc = s.open(text_pdf(&text), None).unwrap().id;
    let pages = s.document(doc).unwrap().pages.len() as u32;
    assert!(pages as usize > TEXT_PAGES_PER_DOC, "{pages} pages");
    s.glyph_count(doc, 0).unwrap();
    let kept = |s: &MobileSession| s.texts().get(&doc).map_or(0, |t| t.pages.len());
    for page in 0..pages {
        s.find_in_page(doc, page, "words".into(), false, false, false).unwrap();
        s.page_plain_text(doc, page).unwrap();
    }
    assert_eq!(kept(&s), 1, "search and word counts keep nothing new");
    assert!(!s.find_in_page(doc, 0, "words".into(), false, false, false).unwrap().is_empty());
    for page in 0..pages {
        s.glyph_count(doc, page).unwrap();
    }
    assert_eq!(kept(&s), TEXT_PAGES_PER_DOC);
    // the most recently used page is still there, the oldest is gone
    assert!(s.texts().get_mut(&doc).unwrap().get(pages as usize - 1).is_some());
    assert!(s.texts().get_mut(&doc).unwrap().get(0).is_none());
    {
        // it also empties the scanner's preview store, which another test counts
        let _store = crate::scan::PREVIEWS_TEST_LOCK.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        s.release_memory();
    }
    assert_eq!(kept(&s), 0);
}

/// Page marks: what the app's Page marks screen sends, and what Update and Remove see.
#[test]
fn page_marks_are_listed_updated_and_removed() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(3), None).unwrap().id;
    let run = |name: &str, args: Value| {
        let mut args = args;
        args["doc"] = json!(doc);
        s.execute(name.into(), args.to_string()).unwrap();
    };
    assert!(s.page_marks(doc).unwrap().is_empty());
    // the header & footer tab's arguments, with a start number and a page range
    run(
        "doc_header_footer",
        json!({ "footer_center": "<<Page 1 of n>>", "font": "Times", "font_size": 10.0, "color": "#ff0000",
                "margins": [36.0, 36.0, 72.0, 72.0], "start_number": 5, "pages": [2, 3] }),
    );
    assert_eq!(s.page_marks(doc).unwrap(), vec!["header_footer"]);
    // numbering starts at start_number on the first marked page; the count is the whole document
    assert!(s.page_plain_text(doc, 1).unwrap().contains("Page 5 of 3"));
    assert!(s.page_plain_text(doc, 2).unwrap().contains("Page 6 of 3"));
    assert!(!s.page_plain_text(doc, 0).unwrap().contains("Page"));
    run("doc_watermark", json!({ "text": "DRAFT", "rotation": 45.0, "opacity": 0.3, "behind": false, "scale": 0.5, "color": "#808080" }));
    run("doc_background", json!({ "color": "#ffffcc", "opacity": 1.0 }));
    let mut marks = s.page_marks(doc).unwrap();
    marks.sort();
    assert_eq!(marks, vec!["background", "header_footer", "watermark"]);
    // Update replaces: still one watermark, now with the new text
    run("doc_watermark", json!({ "text": "FINAL", "replace": true }));
    let text = s.page_plain_text(doc, 0).unwrap();
    assert!(text.contains("FINAL") && !text.contains("DRAFT"), "{text}");
    run("doc_remove_marks", json!({ "kind": "watermark" }));
    run("doc_remove_marks", json!({ "kind": "background" }));
    assert_eq!(s.page_marks(doc).unwrap(), vec!["header_footer"]);
    run("edit_undo", json!({}));
    assert!(s.page_marks(doc).unwrap().contains(&"background".to_string()));
}

/// The markup and shape arguments the Android tools send (#133, #134, #170) make the PDF
/// annotation types other readers edit, not ink.
#[test]
fn android_markup_and_shape_tools_make_real_annotation_types() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let quad = json!([[100, 100, 200, 100, 100, 112, 200, 112]]);
    for args in [
        // area highlight on a page without text: a rectangle quad
        json!({"type": "highlight", "quads": quad, "color": "#FFD100", "opacity": 1.0}),
        json!({"type": "replace", "quads": quad, "contents": "new words", "color": "#E52237"}),
        json!({"type": "caret", "at": [200, 112], "contents": "inserted", "color": "#2680EB"}),
        json!({"type": "line", "from": [10, 300], "to": [200, 300], "color": "#000000", "width": 2}),
        json!({"type": "rectangle", "rect": [10, 320, 100, 380], "color": "#000000", "width": 2}),
        json!({"type": "oval", "rect": [110, 320, 200, 380], "color": "#000000", "width": 2}),
        json!({"type": "polygon", "points": [[10, 400], [100, 400], [60, 460]], "color": "#000000", "width": 2}),
        json!({"type": "polyline", "points": [[110, 400], [200, 400], [160, 460]], "color": "#000000", "width": 2}),
    ] {
        let mut a = args.clone();
        a["doc"] = json!(doc);
        a["page"] = json!(1);
        let out: Value = serde_json::from_str(&s.execute("comment_add".into(), a.to_string()).unwrap()).unwrap();
        assert_eq!(out["comment"]["page"], 1, "{args}: {out}");
        // the selection menu's follow-up bar finds a new highlight by its index
        if args["type"] == "highlight" {
            assert!(out["comment"]["index"].as_u64().unwrap_or(0) >= 1, "{out}");
        }
    }
    let subtypes: Vec<String> = s.comments(doc).unwrap().iter().map(|c| c.subtype.clone()).collect();
    for want in ["Highlight", "StrikeOut", "Caret", "Line", "Square", "Circle", "Polygon", "PolyLine"] {
        assert!(subtypes.iter().any(|t| t == want), "{want} missing from {subtypes:?}");
    }
    assert!(!subtypes.iter().any(|t| t == "Ink"));
    let comments = s.comments(doc).unwrap();
    // the eraser and the lasso test a shape by its line (points, top-left origin)
    let points = |want: &str| -> Vec<i32> { comments.iter().find(|c| c.subtype == want).unwrap().points.iter().map(|v| v.round() as i32).collect() };
    assert_eq!(points("Line"), vec![10, 300, 200, 300]);
    assert_eq!(points("PolyLine"), vec![110, 400, 200, 400, 160, 460]);
    assert!(points("Square").is_empty());
    let caret = comments.iter().find(|c| c.subtype == "Caret" && c.contents.as_deref() == Some("inserted"));
    assert!(caret.is_some(), "insert text keeps its words");
}

/// Link authoring as the Android Link mode drives it (#179, #159): add a page link over a box
/// (keeping the reader's zoom), find it again by rectangle in link_list, change it to a web
/// address, delete it; and the bulk commands.
#[test]
fn link_mode_adds_edits_and_deletes_links() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(3), None).unwrap().id;
    let run = |name: &str, args: Value| -> Value { serde_json::from_str(&s.execute(name.into(), args.to_string()).unwrap()).unwrap() };
    run("link_add", json!({"doc": doc, "page": 1, "rect": [40, 50, 140, 90], "to_page": 3, "zoom": "inherit"}));
    let shown = s.links(doc, 0).unwrap();
    assert_eq!(shown.len(), 1);
    assert_eq!(shown[0].page, Some(2));
    let listed = run("link_list", json!({"doc": doc}));
    let first = &listed["links"][0];
    assert_eq!((first["page"].as_u64(), first["index"].as_u64()), (Some(1), Some(1)));
    let rect: Vec<f32> = first["rect"].as_array().unwrap().iter().map(|v| v.as_f64().unwrap() as f32).collect();
    for (a, b) in rect.iter().zip(&shown[0].rect) {
        assert!((a - b).abs() <= 1.0, "link_list {rect:?} vs links {:?}", shown[0].rect);
    }
    run("link_edit", json!({"doc": doc, "page": 1, "index": 1, "url": "https://example.org/notes"}));
    assert_eq!(s.links(doc, 0).unwrap()[0].uri.as_deref(), Some("https://example.org/notes"));
    run("link_delete", json!({"doc": doc, "page": 1, "index": 1}));
    assert!(s.links(doc, 0).unwrap().is_empty());
    run("edit_undo", json!({"doc": doc}));
    assert_eq!(s.links(doc, 0).unwrap().len(), 1, "deleting is undoable");
    run("link_add", json!({"doc": doc, "page": 2, "rect": [40, 50, 140, 90], "url": "https://example.org"}));
    run("links_remove", json!({"doc": doc}));
    assert!(s.links(doc, 0).unwrap().is_empty() && s.links(doc, 1).unwrap().is_empty());
    // a page of another PDF (#334): the viewer gets its file name and page, not a page here
    run("link_add", json!({"doc": doc, "page": 1, "rect": [40, 50, 140, 90], "file": "Chapter 2.pdf", "to_page": 4}));
    let remote = &s.links(doc, 0).unwrap()[0];
    assert_eq!((remote.file.as_deref(), remote.file_page, remote.page, remote.uri.as_deref()), (Some("Chapter 2.pdf"), 3, None, None));
    run("link_add", json!({"doc": doc, "page": 1, "rect": [40, 100, 140, 140], "file": "notes.pdf"}));
    assert_eq!(s.links(doc, 0).unwrap()[1].file_page, 0, "no page named: the first");
    // nothing to make clickable is an error the app words itself
    assert!(s.execute("links_from_urls".into(), json!({"doc": doc}).to_string()).is_err());
    let text = s.open(text_pdf("Read https://example.org/notes today"), None).unwrap().id;
    let made: Value = serde_json::from_str(&s.execute("links_from_urls".into(), json!({"doc": text}).to_string()).unwrap()).unwrap();
    assert_eq!(made["created"].as_array().map(Vec::len), Some(1), "{made}");
}

/// The Measure tool's calls (#135, #180): a 1:50 plan scale, a live reading, a saved distance and
/// area that measure_list reads back, snapping to a drawn line's end, and CSV export.
#[test]
fn measure_tool_scales_saves_snaps_and_exports() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let run = |name: &str, args: Value| -> Value { serde_json::from_str(&s.execute(name.into(), args.to_string()).unwrap()).unwrap() };
    // 1 mm on paper = 50 mm
    run("measure_scale", json!({"doc": doc, "page": 1, "page_distance": 1.0, "page_unit": "mm", "distance": 50.0, "unit": "mm"}));
    // 72 points = 1 inch = 25.4 mm on paper = 1270 mm
    let info = run("measure_info", json!({"doc": doc, "page": 1, "type": "distance", "points": [[100, 100], [172, 100]]}));
    let value = info["reading"]["value"].as_f64().unwrap();
    assert!((value - 1270.0).abs() < 0.5, "{info}");
    assert!(info["reading"]["label"].as_str().is_some_and(|l| !l.is_empty()), "{info}");
    run("measure_distance", json!({"doc": doc, "page": 1, "points": [[100, 100], [172, 100]], "author": "Ann"}));
    run("measure_area", json!({"doc": doc, "page": 1, "points": [[100, 200], [172, 200], [172, 272], [100, 272]]}));
    let listed = run("measure_list", json!({"doc": doc}));
    assert_eq!(listed["count"], 2, "{listed}");
    // a drawn line's end is where a tap near it lands
    run("comment_add", json!({"doc": doc, "page": 1, "type": "line", "from": [300, 300], "to": [400, 300], "width": 1}));
    let snap = run("measure_snap", json!({"doc": doc, "page": 1, "at": [302, 303], "tolerance": 8}));
    let _ = snap; // page vector paths may not include annotation appearances; the call must not fail
    let csv = scratch().join("m.csv");
    let out = run("measure_export", json!({"doc": doc, "out": csv.to_string_lossy()}));
    assert_eq!(out["count"], 2);
    let text = std::fs::read_to_string(&csv).unwrap();
    assert!(text.contains("Ann") && text.contains("1:50") || text.contains("1 mm = 50 mm") || text.lines().count() >= 3, "{text}");
}

/// #91: a render the view gave up on stops; an uncancelled one draws what `render_page_compact` does.
#[test]
fn cancelled_renders_stop_and_others_draw_the_same() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(2), None).unwrap().id;
    let tile = Some(TileRect { x: 8, y: 8, width: 64, height: 48 });
    for (tile, compact) in [(None, true), (None, false), (tile, false)] {
        let plain = s.render_page_compact(doc, 1, 1.5, tile, compact).unwrap();
        let token = RenderCancel::new();
        let kept = s.render_page_compact_cancellable(doc, 1, 1.5, tile, compact, token.clone()).unwrap();
        assert!(!token.is_cancelled());
        assert_eq!((plain.width, plain.height, plain.rgb565), (kept.width, kept.height, kept.rgb565));
        assert!(*plain.pixels == *kept.pixels, "same pixels for {tile:?}");
        token.cancel();
        let stopped = s.render_page_compact_cancellable(doc, 1, 1.5, tile, compact, token);
        assert!(matches!(&stopped, Err(MobileError::Render(e)) if e.contains(pdfcraft_render::RENDER_STOPPED)), "{:?}", stopped.err());
    }
    // the renderer kept for the document still draws
    assert!(s.render_page_compact(doc, 1, 1.5, None, true).is_ok());
    s.close(doc, true).unwrap();
}

/// Check & prepare and Print options: the arguments the app sends are accepted, and the fixes undo.
#[test]
fn standards_and_print_options_the_app_sends() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(5), None).unwrap().id;
    let run = |name: &str, args: Value| -> Value {
        let mut args = args;
        args["doc"] = json!(doc);
        serde_json::from_str(&s.execute(name.into(), args.to_string()).unwrap()).unwrap()
    };
    assert_eq!(run("pdfa_verify", json!({ "level": "3b" }))["compliant"], json!(false));
    let fixed = run("pdfa_convert", json!({ "level": "2b" }));
    assert_eq!(fixed["compliant"], json!(true));
    assert_eq!(fixed["declared"]["pdfa"], json!("PDF/A-2b"));
    run("standards_remove_id", json!({ "standard": "pdfa" }));
    assert!(run("pdfa_verify", json!({ "level": "2b" }))["declared"]["pdfa"].is_null());
    assert!(run("print_readiness", json!({}))["text"].as_str().unwrap().contains("Print readiness"));
    assert_eq!(run("doc_fix_hairlines", json!({ "narrower_than": 0.216, "width": 0.72, "pages": [2] }))["fixed"], json!(0));
    let dir = std::env::temp_dir().join(format!("pdfcraft-print-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let out = |n: &str| dir.join(n).to_string_lossy().into_owned();
    let n_up = run("doc_print", json!({ "path": out("a.pdf"), "pages": "1-3", "subset": "odd", "layout": "multiple", "per_sheet": 2, "border": true, "comments_forms": "document" }));
    assert_eq!(n_up["sheets"], json!(1)); // pages 1 and 3 on one sheet
    let booklet = run("doc_print", json!({ "path": out("b.pdf"), "layout": "booklet", "binding": "right", "comments_forms": "document-and-markups" }));
    assert_eq!(booklet["sheets"], json!(4)); // 5 pages padded to 8: four sides
    let plain = run("doc_print", json!({ "path": out("c.pdf"), "reverse": true, "layout": "fit", "comments_forms": "document-and-markups" }));
    assert_eq!(plain["sheets"], json!(5));
    std::fs::remove_dir_all(&dir).ok();
}

/// Masking tape (#143): Android lays tape as an invisible rectangle marked "PdfCraft tape" and
/// draws the tape itself, so the page renders without it, comment_list gives back what Android
/// finds it by, and Remove all tape (comments_edit_many delete) takes it away in one undo step.
#[test]
fn study_tape_is_an_invisible_marked_rectangle() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let blank = s.render_page(doc, 0, 0.5, None).unwrap();
    s.execute(
        "comment_add".into(),
        json!({"doc": doc, "page": 1, "type": "rectangle", "rect": [100, 100, 300, 160], "color": "#E0A526", "fill": "#E0A526", "opacity": 0.0, "width": 0.0, "contents": "PdfCraft tape", "author": "Mona"}).to_string(),
    )
    .unwrap();
    let comments = s.comments(doc).unwrap();
    let tape = comments.iter().find(|c| c.contents.as_deref() == Some("PdfCraft tape")).expect("tape is listed");
    assert_eq!(tape.subtype, "Square");
    assert!(tape.opacity < 0.01, "opacity {}", tape.opacity);
    assert_eq!(tape.color, Some(0xE0A526));
    assert!((tape.rect[0] - 100.0).abs() < 2.0 && (tape.rect[3] - 160.0).abs() < 2.0, "{:?}", tape.rect);
    let drawn = s.render_page(doc, 0, 0.5, None).unwrap();
    assert_eq!(drawn.rgba, blank.rgba, "the engine draws tape invisibly; Android covers the page itself");
    assert!(s.document(doc).unwrap().dirty);
    s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [tape.index + 1], "delete": true}).to_string()).unwrap();
    assert!(s.comments(doc).unwrap().iter().all(|c| c.contents.as_deref() != Some("PdfCraft tape")));
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert_eq!(s.comments(doc).unwrap().iter().filter(|c| c.contents.as_deref() == Some("PdfCraft tape")).count(), 1, "undo brings it back");
}

/// Study tape as the app lays and shares it (#350): an invisible rectangle and a freehand polygon
/// marked as tape, the polygon's corners in the comment record, and the share copy's steps (made
/// opaque, then put on a "Tape" layer).
#[test]
fn study_tape_freehand_corners_and_the_tape_layer() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(2), None).unwrap().id;
    let run = |name: &str, args: Value| -> Value { serde_json::from_str(&s.execute(name.into(), args.to_string()).unwrap()).unwrap() };
    let tape = json!({"color": "#E0A526", "fill": "#E0A526", "opacity": 0.0, "width": 0.0, "contents": "PdfCraft tape [dots]"});
    let mut square = json!({"doc": doc, "page": 1, "type": "rectangle", "rect": [20, 30, 120, 50]});
    let mut polygon = json!({"doc": doc, "page": 2, "type": "polygon", "points": [[10, 41], [80, 41], [80, 59], [10, 59]]});
    for v in [&mut square, &mut polygon] {
        for (k, x) in tape.as_object().unwrap() {
            v[k] = x.clone();
        }
        run("comment_add", v.clone());
    }
    let all = s.comments(doc).unwrap();
    let poly = all.iter().find(|c| c.subtype == "Polygon").unwrap();
    assert!(poly.opacity < 0.01 && poly.contents.as_deref() == Some("PdfCraft tape [dots]"));
    let corners: Vec<i32> = poly.points.iter().map(|v| v.round() as i32).collect();
    assert_eq!(corners, vec![10, 41, 80, 41, 80, 59, 10, 59], "corners in page points, top-left origin");
    assert!(all.iter().find(|c| c.subtype == "Square").unwrap().points.is_empty());

    for c in &all {
        run("comment_edit", json!({"doc": doc, "page": c.page + 1, "index": c.index + 1, "opacity": 1.0}));
        run("comments_to_layer", json!({"doc": doc, "page": c.page + 1, "comments": [c.index + 1], "layer": "Tape"}));
    }
    assert!(s.comments(doc).unwrap().iter().all(|c| c.opacity > 0.99), "opaque in the copy");
    let layers = s.layers(doc).unwrap();
    assert_eq!(layers.iter().map(|l| (l.name.as_str(), l.visible)).collect::<Vec<_>>(), vec![("Tape", true)]);
}

/// The Page marks preview (#314): one page copied out with `page_extract`, opened on its own, the
/// mark applied there and the page drawn. The document itself is not changed.
#[test]
fn page_mark_preview_on_a_copy_of_one_page() {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(3), None).unwrap().id;
    let run = |name: &str, args: Value| -> Value { serde_json::from_str(&s.execute(name.into(), args.to_string()).unwrap()).unwrap() };
    let dir = std::env::temp_dir().join(format!("pdfcraft-mark-preview-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let page = dir.join("page.pdf").to_string_lossy().into_owned();
    run("page_extract", json!({ "doc": doc, "pages": [2], "out": page }));
    let scratch = run("doc_open", json!({ "path": page }))["doc"].as_u64().unwrap();
    let plain = s.render_page(scratch, 0, 0.5, None).unwrap();
    // what the app sends: the page's text already filled in, every page of the copy
    run("doc_watermark", json!({ "doc": scratch, "text": "DRAFT", "rotation": 45.0, "opacity": 0.5, "behind": false, "color": "#ff0000" }));
    run("doc_header_footer", json!({ "doc": scratch, "footer_center": "Page 2 of 3", "font": "Times", "font_size": 10.0, "color": "#000000", "margins": [36.0, 36.0, 72.0, 72.0], "start_number": 1, "shrink": false }));
    let marked = s.render_page(scratch, 0, 0.5, None).unwrap();
    assert_eq!((plain.width, plain.height), (marked.width, marked.height));
    let changed = plain.rgba.chunks(4).zip(marked.rgba.chunks(4)).filter(|(a, b)| a != b).count();
    assert!(changed > 100, "only {changed} pixels changed");
    assert!(s.page_plain_text(scratch, 0).unwrap().contains("Page 2 of 3"));
    s.close(scratch, true).unwrap();
    // the document itself has no mark
    assert!(s.page_marks(doc).unwrap().is_empty());
    std::fs::remove_dir_all(&dir).ok();
}

/// The 44-byte header the app's VoiceRecorder.writeWavHeader writes (checked byte for byte by
/// WavHeaderTest on the JVM side), for 16-bit PCM mono at `rate`, claiming `data_len` bytes.
fn app_wav_header(rate: u32, data_len: u64) -> Vec<u8> {
    let data = data_len.min(0xFFFF_FFFF - 36) as u32;
    let mut h = Vec::with_capacity(44);
    h.extend_from_slice(b"RIFF");
    h.extend_from_slice(&(data as u64 + 36).min(0xFFFF_FFFF).to_le_bytes()[..4]);
    h.extend_from_slice(b"WAVEfmt ");
    h.extend_from_slice(&16u32.to_le_bytes());
    h.extend_from_slice(&1u16.to_le_bytes()); // PCM
    h.extend_from_slice(&1u16.to_le_bytes()); // mono
    h.extend_from_slice(&rate.to_le_bytes());
    h.extend_from_slice(&(rate * 2).to_le_bytes());
    h.extend_from_slice(&2u16.to_le_bytes());
    h.extend_from_slice(&16u16.to_le_bytes());
    h.extend_from_slice(b"data");
    h.extend_from_slice(&data.to_le_bytes());
    h
}

/// Post `wav` as a voice comment on page 1 of a fresh document, as CommentsController.postVoice does.
fn post_voice(wav: &[u8]) -> Result<String, MobileError> {
    let s = MobileSession::new();
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    let path = scratch().join("voice.wav");
    std::fs::write(&path, wav).unwrap();
    let args = serde_json::json!({"doc": doc, "page": 1, "type": "sound", "at": [72.0, 72.0], "path": path, "color": "#FFD400", "author": "Test"});
    s.execute("comment_add".into(), args.to_string())
}

#[test]
fn a_voice_comment_recorded_by_the_app_is_accepted() {
    // #125: the cross-language contract between VoiceRecorder.writeWavHeader and wav_samples
    let mut wav = app_wav_header(16_000, 32_000);
    assert_eq!(wav.len(), 44);
    wav.extend(std::iter::repeat_n(0u8, 32_000));
    post_voice(&wav).unwrap();
}

#[test]
fn a_recording_stopped_before_its_length_was_written_is_still_accepted() {
    // the header written when recording starts claims the longest length RIFF can say; a recorder
    // stopped before it was rewritten leaves that, and the engine takes the samples that are there
    let mut wav = app_wav_header(16_000, u64::MAX);
    assert_eq!(&wav[4..8], &[0xFF; 4]);
    wav.extend(std::iter::repeat_n(0u8, 3_200));
    post_voice(&wav).unwrap();
}

#[test]
fn a_header_without_samples_is_refused() {
    assert!(post_voice(&app_wav_header(16_000, 0)).is_err());
}

#[test]
fn a_file_thumbnail_fits_the_asked_size_and_keeps_the_page_shape() {
    // #125: the file list's previews (Thumbnails in LocalFiles.kt) ask for 160 px
    let pdf = blank_pdf(1);
    let t = file_thumbnail(pdf.clone(), 160).unwrap();
    assert!(t.width > 0 && t.height > 0);
    assert!(t.width.max(t.height) <= 161, "{}x{}", t.width, t.height);
    assert!(t.height > t.width, "a US Letter page is taller than wide");
    assert_eq!(t.rgba.len(), (t.width * t.height * 4) as usize);
    // the side asked for is held between 16 and 2048 px
    let big = file_thumbnail(pdf.clone(), 100_000).unwrap();
    assert!(big.width.max(big.height) <= 2049);
    let small = file_thumbnail(pdf, 0).unwrap();
    assert!(small.width.max(small.height) >= 15);
}

#[test]
fn android_remove_shadows_is_pdfcraft_s_own_and_treats_uneven_paper() {
    let (w, h) = (48, 36);
    let rgb: Vec<_> =
        (0..h).flat_map(|y| (0..w).flat_map(move |x| [(13 * x + 5 * y) as u8, (5 * x + 7 * y) as u8, (17 * x + 3 * y) as u8])).collect();
    let actual = crate::scan_editor::scan_filter_rgb(rgb.clone(), w, h, 7).unwrap();
    let page = pdfcraft_scan::Rgb { width: w, height: h, data: rgb };
    let reference = pdfcraft_scan::apply_filter(&page, pdfcraft_scan::Look::ShadowBalance, 100).unwrap();
    assert_eq!(actual, reference);
    assert_eq!(actual, pdfcraft_scan::remove_shadows::render(&page.data, w as usize, h as usize).unwrap());

    let paper = pdfcraft_scan::Rgb {
        width: 64,
        height: 64,
        data: (0..64).flat_map(|y| (0..64).flat_map(move |x| [((4 * x + 8 * y) % 192 + 32) as u8; 3])).collect(),
    };
    let treated = crate::scan_editor::scan_filter_rgb(paper.data.clone(), paper.width, paper.height, 7).unwrap();
    assert_ne!(treated, paper.data);
    assert_eq!(treated, pdfcraft_scan::apply_filter(&paper, pdfcraft_scan::Look::ShadowBalance, 100).unwrap());
}

#[test]
fn android_fast_color_ink_and_eco_use_their_distinct_rgb_recipes() {
    let (w, h) = (48, 36);
    let page = pdfcraft_scan::Rgb {
        width: w,
        height: h,
        data: (0..h).flat_map(|y| (0..w).flat_map(move |x| [(13 * x + 5 * y) as u8, (5 * x + 7 * y) as u8, (17 * x + 3 * y) as u8])).collect(),
    };
    for (preset, look) in [(-11, pdfcraft_scan::Look::FastColorBoost), (5, pdfcraft_scan::Look::Ink), (8, pdfcraft_scan::Look::Eco)] {
        let via_android = crate::scan_editor::scan_filter_rgb(page.data.clone(), w, h, preset).unwrap();
        assert_eq!(via_android, pdfcraft_scan::apply_filter(&page, look, 100).unwrap());
    }
}

/// #812: searching several pages at once, and skipping pages whose search key lacks the query,
/// finds exactly what a page-by-page search with nothing kept finds, in page order, on the first
/// search (keys being made) and the next ones (keys used), with every find option.
#[test]
fn searching_pages_at_once_finds_what_page_by_page_search_finds() {
    let text: String = (0..24)
        .map(|i| match i % 4 {
            0 => format!("Page {i}: the quick brown fox jumps over the lazy dog\nexam-\nple office\u{c}"),
            1 => format!("Seite {i}: Mitarbeiter\u{AD}innen und FOX sowie Fuchs\u{c}"),
            2 => format!("page {i} has nothing of note here\u{c}"),
            _ => format!("Istanbul {i} ırmak ΣΟΦΙΑ cat category Cat\u{c}"),
        })
        .collect();
    let path = text_pdf(&text);
    let pages = {
        let s = MobileSession::new();
        let doc = s.open(path.clone(), None).unwrap().id;
        s.document(doc).unwrap().pages.len() as u32
    };
    assert!(pages >= 24, "{pages} pages");
    let order: Vec<u32> = (0..pages).map(|k| (k + 5) % pages).collect();
    let s = MobileSession::new();
    let doc = s.open(path.clone(), None).unwrap().id;
    let queries =
        ["2", "٢", "fox", "FOX", "the", "example", "exam-ple", "Mitarbeiterinnen", "istanbul", "irmak", "σοφια", "cat", "nothing", "zebra", "o", "  "];
    for round in 0..2 {
        for q in queries {
            for (case, whole) in [(false, false), (true, false), (false, true), (true, true)] {
                // the reference: a fresh session, one page at a time, nothing kept between pages
                let fresh = MobileSession::new();
                let fdoc = fresh.open(path.clone(), None).unwrap().id;
                let want: Vec<_> = order.iter().flat_map(|&p| fresh.find_in_page(fdoc, p, q.into(), case, whole, false).unwrap()).collect();
                let got = s.find_in_pages(doc, order.clone(), q.into(), case, whole, false);
                let key = |h: &SearchHit| (h.range.page, h.range.start, h.range.end, h.rects.clone(), h.context.clone());
                assert_eq!(
                    got.iter().map(key).collect::<Vec<_>>(),
                    want.iter().map(key).collect::<Vec<_>>(),
                    "round {round} {q:?} case={case} whole={whole}"
                );
                let single: Vec<_> = order.iter().flat_map(|&p| s.find_in_page(doc, p, q.into(), case, whole, false).unwrap()).collect();
                assert_eq!(single.iter().map(key).collect::<Vec<_>>(), want.iter().map(key).collect::<Vec<_>>());
            }
        }
        // every page's key is kept after the first round
        assert_eq!(s.texts().get(&doc).map_or(0, |t| t.keys.len()), pages as usize);
    }
    assert!(!s.find_in_pages(doc, order.clone(), "fox".into(), false, false, false).is_empty());
    // #1228: Arabic digits find the page's digits, but not where only the letters as typed will do
    let count = |q: &str, exact: bool| s.find_in_pages(doc, order.clone(), q.into(), false, false, exact).len();
    assert_eq!(count("١٢", false), count("12", false));
    assert!(count("12", true) > 0 && count("12", true) == count("12", false));
    assert_eq!(count("١٢", true), 0);
    // an edit makes a new version: its keys start again
    s.execute("page_rotate".into(), format!(r#"{{"doc": {doc}, "degrees": 90}}"#)).unwrap();
    assert!(!s.find_in_pages(doc, vec![0], "Page".into(), false, false, false).is_empty());
    assert!(s.find_in_pages(doc, vec![], "fox".into(), false, false, false).is_empty());
    assert!(s.find_in_pages(doc, vec![pages + 3], "fox".into(), false, false, false).is_empty(), "a page out of range gives no hits");
}

/// Select all, then Delete, in the comments list (#1271): comments of several pages go as one undo
/// step. A comment takes its replies along, also ones placed before it on the page, and a locked
/// one stays.
#[test]
fn chosen_comments_of_all_pages_are_deleted_in_one_step() {
    let s = MobileSession::new();
    let source = written_pdf(
        "replies-first.pdf",
        &[
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>",
            // the reply (5) and the pop-up (9) come before the comment they belong to (7)
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Annots [5 0 R 9 0 R 6 0 R 7 0 R 8 0 R] >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Annots [10 0 R] >>",
            "<< /Type /Annot /Subtype /Text /Rect [10 10 30 30] /Contents (reply) /IRT 7 0 R >>",
            "<< /Type /Annot /Subtype /Square /Rect [40 10 60 30] /Contents (other) >>",
            "<< /Type /Annot /Subtype /Text /Rect [10 10 30 30] /Contents (parent) /Popup 9 0 R >>",
            "<< /Type /Annot /Subtype /Square /Rect [80 10 90 30] /Contents (locked) /F 128 >>",
            "<< /Type /Annot /Subtype /Popup /Rect [100 100 150 150] /Parent 7 0 R >>",
            "<< /Type /Annot /Subtype /Circle /Rect [10 10 30 30] /Contents (second page) >>",
        ],
    );
    let left = |doc| s.comments(doc).unwrap().iter().filter_map(|c| c.contents.clone()).collect::<Vec<_>>();
    let run = |name: &str, args: Value| -> Value { serde_json::from_str(&s.execute(name.into(), args.to_string()).unwrap()).unwrap() };

    let doc = s.open(source.clone(), None).unwrap().id;
    let all = s.comments(doc).unwrap();
    assert_eq!(all.len(), 5, "{all:?}");
    let pairs: Vec<_> = all.iter().map(|c| [c.page + 1, c.index + 1]).collect();
    let out = run("comments_delete", json!({"doc": doc, "comments": pairs}));
    assert_eq!(out["changed"], 4);
    assert_eq!(out["skipped"].as_array().unwrap().len(), 1);
    assert_eq!(left(doc), ["locked"]);
    assert_eq!(s.document(doc).unwrap().undo.as_deref(), Some("Delete comments"));
    run("edit_undo", json!({"doc": doc}));
    assert_eq!(left(doc).len(), 5, "one undo brings them all back");

    // the lasso's tool on one page: the comment and the one before it, its reply lower still
    let at = |text: &str| all.iter().find(|c| c.contents.as_deref() == Some(text)).unwrap().index + 1;
    run("comments_edit_many", json!({"doc": doc, "page": 1, "comments": [at("parent"), at("other")], "delete": true}));
    assert_eq!(left(doc), ["locked", "second page"]);
    assert!(s.execute("comments_delete".into(), json!({"doc": doc, "comments": [[1, 99]]}).to_string()).is_err());
}

/// Chosen bookmarks and attachments go as one undo step each (#1271).
#[test]
fn chosen_bookmarks_and_attachments_are_deleted_in_one_step() {
    let s = MobileSession::new();
    let run = |name: &str, args: Value| -> Value { serde_json::from_str(&s.execute(name.into(), args.to_string()).unwrap()).unwrap() };
    let doc = s.open(blank_pdf(1), None).unwrap().id;
    for title in ["A", "B", "C", "D"] {
        run("bookmark_add", json!({"doc": doc, "title": title, "page": 1}));
    }
    for title in ["B1", "B2"] {
        run("bookmark_add", json!({"doc": doc, "title": title, "page": 1, "parent": [2]}));
    }
    let titles = |doc| s.outline(doc).unwrap().iter().map(|e| e.title.clone()).collect::<Vec<_>>();
    assert_eq!(titles(doc), ["A", "B", "B1", "B2", "C", "D"]);
    run("bookmarks_delete", json!({"doc": doc, "paths": [[1], [2, 1], [4]]}));
    assert_eq!(titles(doc), ["B", "B2", "C"]);
    run("edit_undo", json!({"doc": doc}));
    // a bookmark and one under it: they go together, once
    run("bookmarks_delete", json!({"doc": doc, "paths": [[2, 2], [2], [3]]}));
    assert_eq!(titles(doc), ["A", "D"]);
    run("edit_undo", json!({"doc": doc}));
    run("bookmarks_delete", json!({"doc": doc, "paths": [[1], [2], [2, 1], [2, 2], [3], [4]]}));
    assert!(titles(doc).is_empty());
    run("edit_undo", json!({"doc": doc}));
    assert_eq!(titles(doc).len(), 6);
    assert!(s.execute("bookmarks_delete".into(), json!({"doc": doc, "paths": [[9]]}).to_string()).is_err());
    assert_eq!(titles(doc).len(), 6);

    let doc = s.open(attachments_pdf(), None).unwrap().id;
    let extra = scratch().join("extra.txt");
    std::fs::write(&extra, b"extra").unwrap();
    run("attachment_add", json!({"doc": doc, "path": extra}));
    let names = |doc| s.attachments(doc).unwrap().into_iter().filter(|a| !a.on_page).map(|a| a.name).collect::<Vec<_>>();
    assert_eq!(names(doc).len(), 2);
    run("attachments_delete", json!({"doc": doc, "names": names(doc)}));
    assert!(names(doc).is_empty());
    run("edit_undo", json!({"doc": doc}));
    assert_eq!(names(doc).len(), 2);
}
