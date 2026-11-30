use pdfcraft_automation::{Automation, Content};
use serde_json::{Value, json};

fn open(a: &mut Automation, args: Value) -> Value {
    match a.call("doc_open", &args).unwrap().remove(0) {
        Content::Json(value) => value,
        other => panic!("expected JSON, got {other:?}"),
    }
}

#[test]
fn open_timings_are_opt_in_and_keep_the_same_document_summary() {
    let dir = tempfile::tempdir().unwrap();
    let bytes = pdfcraft_engine::Session::new().create_blank(200.0, 300.0, 3).unwrap();
    std::fs::write(dir.path().join("a.pdf"), bytes.as_slice()).unwrap();
    let mut a = Automation::new().with_root(dir.path()).unwrap().with_clock(|| 1_700_000_000);
    let plain = open(&mut a, json!({"path": "a.pdf"}));
    assert!(plain.get("open_timings").is_none());
    let traced = open(&mut a, json!({"path": "a.pdf", "open_timings": true}));
    let stages = traced["open_timings"].as_array().unwrap();
    assert!(stages.iter().any(|s| s["stage"] == "native_file_read"));
    assert!(stages.iter().any(|s| s["stage"] == "native_prepare"));
    for s in stages {
        assert_eq!(s.as_object().unwrap().len(), 2);
        assert!(s["duration_ms"].is_u64());
        assert!(s["stage"].as_str().unwrap().starts_with("native_"));
    }
    let mut traced_summary = traced;
    traced_summary.as_object_mut().unwrap().remove("open_timings");
    traced_summary["doc"] = plain["doc"].clone();
    assert_eq!(traced_summary, plain);
    assert!(a.call("doc_open", &json!({"path": "../outside.pdf", "open_timings": true})).is_err());
    assert_eq!(a.session().docs().len(), 2);
    assert_eq!(std::fs::read(dir.path().join("a.pdf")).unwrap().as_slice(), bytes.as_slice());
}

fn call(a: &mut Automation, tool: &str, args: Value) -> Value {
    match a.call(tool, &args).unwrap().remove(0) {
        Content::Json(value) => value,
        other => panic!("expected JSON, got {other:?}"),
    }
}

/// #595: `doc_save` says how long each stage of a save took only when asked, names each stage
/// once and in order, and saves the same way either way.
#[test]
fn save_timings_are_opt_in_and_name_each_stage_of_the_save_once() {
    let dir = tempfile::tempdir().unwrap();
    let bytes = pdfcraft_engine::Session::new().create_blank(200.0, 300.0, 3).unwrap();
    std::fs::write(dir.path().join("a.pdf"), bytes.as_slice()).unwrap();
    let mut a = Automation::new().with_root(dir.path()).unwrap().with_clock(|| 1_700_000_000);
    let doc = open(&mut a, json!({"path": "a.pdf"}))["doc"].clone();
    call(&mut a, "doc_set_info", json!({"doc": doc, "key": "Title", "value": "Plain"}));
    let plain = call(&mut a, "doc_save", json!({"doc": doc}));
    assert!(plain.get("save_timings").is_none());
    call(&mut a, "doc_set_info", json!({"doc": doc, "key": "Title", "value": "Timed"}));
    let traced = call(&mut a, "doc_save", json!({"doc": doc, "save_timings": true}));
    let stages = traced["save_timings"].as_array().unwrap();
    let names: Vec<&str> = stages.iter().map(|s| s["stage"].as_str().unwrap()).collect();
    assert_eq!(names, ["save_build", "save_check_open", "save_check_pages", "save_write", "save_reopen", "save_refresh"]);
    for s in stages {
        assert_eq!(s.as_object().unwrap().len(), 2);
        assert!(s["duration_ms"].is_u64());
    }
    assert_eq!(traced["incremental"], true);
    assert_eq!(plain["incremental"], true);
    let mut keys: Vec<&String> = traced.as_object().unwrap().keys().filter(|k| *k != "save_timings").collect();
    keys.sort();
    let mut plain_keys: Vec<&String> = plain.as_object().unwrap().keys().collect();
    plain_keys.sort();
    assert_eq!(keys, plain_keys);
    assert_eq!(traced["document"]["dirty"], false);
    // both saves are in the file: the timed one appended its revision to the plain one's
    let saved = std::fs::read(dir.path().join("a.pdf")).unwrap();
    assert_eq!(traced["bytes"].as_u64().unwrap() as usize, saved.len());
    assert!(saved.len() > plain["bytes"].as_u64().unwrap() as usize);
    let reopened = open(&mut a, json!({"path": "a.pdf"}))["doc"].clone();
    let info = call(&mut a, "doc_info", json!({"doc": reopened}));
    assert_eq!(info["title"], "Timed");
}

/// What `doc_info` shows of a document, without what belongs to this visit (its number, name,
/// path, undo and redo).
fn shown(mut info: Value) -> Value {
    info.as_object_mut().unwrap().remove("document");
    info
}

/// #595: after an incremental save the document is not inspected again, so it must show exactly
/// what opening the saved file shows: pages, comments, metadata, fonts and the file's size, also
/// after a second save on top of the first and after a page turned since.
#[test]
fn a_document_after_an_incremental_save_shows_what_the_saved_file_opened_anew_shows() {
    let dir = tempfile::tempdir().unwrap();
    let bytes = pdfcraft_engine::Session::new().create_blank(200.0, 300.0, 3).unwrap();
    std::fs::write(dir.path().join("a.pdf"), bytes.as_slice()).unwrap();
    let mut a = Automation::new().with_root(dir.path()).unwrap().with_clock(|| 1_700_000_000);
    let doc = open(&mut a, json!({"path": "a.pdf"}))["doc"].clone();
    call(&mut a, "doc_set_info", json!({"doc": doc, "key": "Title", "value": "Saved"}));
    call(&mut a, "comment_add", json!({"doc": doc, "page": 1, "type": "ink", "strokes": [[[10, 280], [50, 260], [90, 285]]]}));
    call(&mut a, "comment_add", json!({"doc": doc, "page": 2, "type": "note", "at": [150, 20], "contents": "Sticky"}));
    for round in 0..2 {
        if round == 1 {
            call(&mut a, "comment_add", json!({"doc": doc, "page": 3, "type": "ink", "strokes": [[[20, 20], [60, 80]]]}));
            call(&mut a, "page_rotate", json!({"doc": doc, "pages": [2], "degrees": 90}));
        }
        let saved = call(&mut a, "doc_save", json!({"doc": doc, "save_timings": true}));
        assert_eq!(saved["incremental"], true, "round {round}");
        let file = std::fs::read(dir.path().join("a.pdf")).unwrap();
        assert_eq!(saved["bytes"].as_u64().unwrap() as usize, file.len());
        let after_save = shown(call(&mut a, "doc_info", json!({"doc": doc})));
        assert_eq!(after_save["file_size"].as_u64().unwrap() as usize, file.len(), "round {round}");
        let fresh = open(&mut a, json!({"path": "a.pdf"}))["doc"].clone();
        let opened = shown(call(&mut a, "doc_info", json!({"doc": fresh})));
        assert_eq!(after_save, opened, "round {round}: the saved document reads as the saved file");
        call(&mut a, "doc_close", json!({"doc": fresh}));
    }
    // and it goes on drawing and saving from there
    let page = a.call("page_render", &json!({"doc": doc, "page": 1, "dpi": 36})).unwrap();
    assert!(!page.is_empty());
}

/// #738: Export a copy writes the document as it is now, edits included, and leaves it unsaved at
/// its own path; the file it was opened from is not touched.
#[test]
fn a_copy_has_the_edits_and_the_document_stays_unsaved_at_its_own_path() {
    let dir = tempfile::tempdir().unwrap();
    let bytes = pdfcraft_engine::Session::new().create_blank(200.0, 300.0, 2).unwrap();
    std::fs::write(dir.path().join("a.pdf"), bytes.as_slice()).unwrap();
    let mut a = Automation::new().with_root(dir.path()).unwrap().with_clock(|| 1_700_000_000);
    let doc = open(&mut a, json!({"path": "a.pdf"}))["doc"].clone();
    call(&mut a, "doc_set_info", json!({"doc": doc, "key": "Title", "value": "Exported"}));
    let out = call(&mut a, "doc_save", json!({"doc": doc, "path": "b.pdf", "copy": true}));
    assert_eq!(out["copy"], true);
    assert_eq!(out["document"]["dirty"], true, "still unsaved");
    assert!(out["document"]["path"].as_str().unwrap().ends_with("a.pdf"), "still at its own path");
    assert_eq!(std::fs::read(dir.path().join("a.pdf")).unwrap().as_slice(), bytes.as_slice(), "the original is untouched");
    let copy = open(&mut a, json!({"path": "b.pdf"}))["doc"].clone();
    assert_eq!(call(&mut a, "doc_info", json!({"doc": copy}))["title"], "Exported");
    // a copy needs a place, and doesn't change the document by flattening it
    assert!(a.call("doc_save", &json!({"doc": doc, "copy": true})).is_err());
    assert!(a.call("doc_save", &json!({"doc": doc, "path": "c.pdf", "copy": true, "flatten_fill_sign": true})).is_err());
    // the document can still be saved as usual afterwards
    let saved = call(&mut a, "doc_save", json!({"doc": doc}));
    assert_eq!(saved["document"]["dirty"], false);
}

/// A two-page PDF whose first page has a square comment without an appearance (the viewer draws
/// one into a display copy) and a link.
fn pdf_with_a_comment_to_draw() -> Vec<u8> {
    let objs = [
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 /MediaBox [0 0 200 300] >>",
        "<< /Type /Page /Parent 2 0 R /Annots [5 0 R 6 0 R] >>",
        "<< /Type /Page /Parent 2 0 R >>",
        "<< /Type /Annot /Subtype /Square /Rect [20 20 120 120] /C [1 0 0] /IC [0 0 1] /Border [0 0 4] >>",
        "<< /Type /Annot /Subtype /Link /Rect [20 200 120 220] /Dest [4 0 R /Fit] >>",
    ];
    let mut data = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, o) in objs.iter().enumerate() {
        offsets.push(data.len());
        data.extend_from_slice(format!("{} 0 obj\n{o}\nendobj\n", i + 1).as_bytes());
    }
    let xref = data.len();
    data.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objs.len() + 1).as_bytes());
    for o in offsets {
        data.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
    }
    data.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objs.len() + 1).as_bytes());
    data
}

/// #595: an incremental save keeps the display copy (and its renderer) instead of finding the
/// comments without an appearance again. Old vs new: after each save, every page draws exactly as
/// the saved file opened anew draws it, with a display copy (a comment to draw) and without one.
#[test]
fn after_an_incremental_save_the_pages_draw_as_the_saved_file_opened_anew_draws_them() {
    for (name, bytes) in
        [("drawn.pdf", pdf_with_a_comment_to_draw()), ("plain.pdf", pdfcraft_engine::Session::new().create_blank(200.0, 300.0, 2).unwrap().to_vec())]
    {
        let dir = tempfile::tempdir().unwrap();
        std::fs::write(dir.path().join(name), &bytes).unwrap();
        let mut a = Automation::new().with_root(dir.path()).unwrap().with_clock(|| 1_700_000_000);
        let doc = open(&mut a, json!({"path": name}))["doc"].clone();
        let id = pdfcraft_engine::DocId(doc.as_u64().unwrap());
        let copied = |a: &Automation| {
            let d = a.session().get(id).unwrap();
            !pdfcraft_cos::same_storage(&d.display, &d.bytes)
        };
        assert_eq!(copied(&a), name == "drawn.pdf", "{name}: a comment without an appearance is drawn into a copy");
        for round in 0..3 {
            call(
                &mut a,
                "comment_add",
                json!({"doc": doc, "page": 1 + round % 2, "type": "ink", "strokes": [[[10 + round * 20, 280], [50, 260], [90, 285]]]}),
            );
            if round == 2 {
                call(&mut a, "comment_add", json!({"doc": doc, "page": 2, "type": "note", "at": [150, 20], "contents": "Sticky"}));
            }
            let saved = call(&mut a, "doc_save", json!({"doc": doc}));
            assert_eq!(saved["incremental"], true, "{name} round {round}");
            assert_eq!(copied(&a), name == "drawn.pdf", "{name} round {round}: the display copy stays a copy, or the file itself");
            let fresh = open(&mut a, json!({"path": name}))["doc"].clone();
            for page in 1..=2 {
                let mine = a.call("page_render", &json!({"doc": doc, "page": page, "dpi": 72})).unwrap();
                let theirs = a.call("page_render", &json!({"doc": fresh, "page": page, "dpi": 72})).unwrap();
                assert_eq!(format!("{mine:?}"), format!("{theirs:?}"), "{name} round {round} page {page}");
            }
            let mine = shown(call(&mut a, "doc_info", json!({"doc": doc})));
            let theirs = shown(call(&mut a, "doc_info", json!({"doc": fresh})));
            assert_eq!(mine, theirs, "{name} round {round}: the saved document reads as the saved file");
            call(&mut a, "doc_close", json!({"doc": fresh}));
        }
    }
}

fn ink_args(page: u64, k: u64) -> Value {
    json!({"page": page, "type": "ink", "strokes": [[[10 + k * 7, 280], [50, 260 - k], [90, 285]]], "color": "#161616", "width": 2.0})
}

/// The document's state as a reader sees it: what doc_info says, every page's comments, and the
/// bytes a save writes.
/// A comment's `/NM` is a random UUID, so it is blanked (in the JSON and in the bytes alike).
fn state_of(a: &mut Automation, doc: &Value, dir: &std::path::Path, out: &str) -> (Value, Vec<Value>, Vec<u8>) {
    fn blank_names(v: &mut Value) {
        match v {
            Value::Object(o) => o.iter_mut().for_each(|(k, v)| if k == "name" || k == "id" { *v = Value::Null } else { blank_names(v) }),
            Value::Array(a) => a.iter_mut().for_each(blank_names),
            _ => {}
        }
    }
    let mut info = shown(call(a, "doc_info", json!({"doc": doc})));
    blank_names(&mut info);
    let comments = (1..=3)
        .map(|p| {
            let mut c = call(a, "comment_list", json!({"doc": doc, "page": p}));
            blank_names(&mut c);
            c
        })
        .collect();
    call(a, "doc_save", json!({"doc": doc, "path": out, "copy": true}));
    let mut bytes = std::fs::read(dir.join(out)).unwrap();
    // `/NM (xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx)`
    let mut i = 0;
    while let Some(at) = bytes[i..].windows(5).position(|w| w == b"/NM (").map(|p| p + i + 5) {
        let end = (at + 36).min(bytes.len());
        bytes[at..end].fill(b'0');
        i = end;
    }
    (info, comments, bytes)
}

/// #595: `comment_add_steps` leaves the document exactly as the same `comment_add` calls one by
/// one leave it (old vs new): what it shows, its comments, the bytes it saves, and an undo step
/// for each comment, undone one at a time. A refused group keeps the groups before it and none
/// of its own comments.
#[test]
fn comment_add_steps_end_as_the_same_comment_adds_one_by_one() {
    let dir = tempfile::tempdir().unwrap();
    let bytes = pdfcraft_engine::Session::new().create_blank(200.0, 300.0, 3).unwrap();
    std::fs::write(dir.path().join("a.pdf"), bytes.as_slice()).unwrap();
    let groups: Vec<Vec<Value>> = vec![
        vec![ink_args(1, 0)],
        vec![ink_args(2, 1), ink_args(2, 2), ink_args(2, 3)],
        vec![ink_args(1, 4)],
        vec![ink_args(3, 5), ink_args(3, 6)],
    ];
    let session = || Automation::new().with_root(dir.path()).unwrap().with_clock(|| 1_700_000_000);
    let (mut one, mut steps) = (session(), session());
    let d1 = open(&mut one, json!({"path": "a.pdf"}))["doc"].clone();
    let d2 = open(&mut steps, json!({"path": "a.pdf"}))["doc"].clone();
    for item in groups.iter().flatten() {
        let mut args = item.clone();
        args["doc"] = d1.clone();
        call(&mut one, "comment_add", args);
    }
    let out = call(&mut steps, "comment_add_steps", json!({"doc": d2, "groups": groups}));
    assert_eq!(out["added"], 4);
    assert!(out.get("error").is_none());
    let total = groups.iter().flatten().count();
    for undone in 0..=total {
        let a = state_of(&mut one, &d1, dir.path(), &format!("one{undone}.pdf"));
        let b = state_of(&mut steps, &d2, dir.path(), &format!("steps{undone}.pdf"));
        assert_eq!(a.0, b.0, "after {undone} undos: doc_info");
        assert_eq!(a.1, b.1, "after {undone} undos: comments");
        assert!(a.2 == b.2, "after {undone} undos: saved bytes");
        if undone < total {
            call(&mut one, "edit_undo", json!({"doc": d1}));
            call(&mut steps, "edit_undo", json!({"doc": d2}));
        }
    }
    assert!(one.call("edit_undo", &json!({"doc": d1})).is_err() && steps.call("edit_undo", &json!({"doc": d2})).is_err(), "one step per comment");

    // A group that can't be added (its second comment names no page): the groups before it stay,
    // its first comment is taken back, and the groups after it are not tried.
    let refused = vec![vec![ink_args(1, 7)], vec![ink_args(2, 8), ink_args(9, 9)], vec![ink_args(3, 10)]];
    let out = call(&mut steps, "comment_add_steps", json!({"doc": d2, "groups": refused}));
    assert_eq!(out["added"], 1);
    assert!(out["error"].is_string());
    let mut args = ink_args(1, 7);
    args["doc"] = d1.clone();
    call(&mut one, "comment_add", args);
    let a = state_of(&mut one, &d1, dir.path(), "one_refused.pdf");
    let b = state_of(&mut steps, &d2, dir.path(), "steps_refused.pdf");
    assert_eq!((a.0, a.1), (b.0, b.1));
    assert!(a.2 == b.2, "saved bytes after a refused group");
}
