//! Android pressure ink: one Ink annotation per drawing with a width per point (`/PCWidths`).

use super::MobileSession;
use serde_json::{Value, json};
use std::sync::atomic::{AtomicU32, Ordering};

/// A blank US Letter page in a file of its own.
fn blank_letter() -> String {
    static N: AtomicU32 = AtomicU32::new(0);
    let bytes = pdfcraft_engine::Session::new().create_blank(612.0, 792.0, 1).unwrap();
    let path = std::env::temp_dir().join(format!("pdfcraft-pressure-ink-{}-{}.pdf", std::process::id(), N.fetch_add(1, Ordering::Relaxed)));
    std::fs::write(&path, bytes.as_slice()).unwrap();
    path.to_string_lossy().into_owned()
}

const Y: usize = 100;

/// A horizontal stroke from x=100 to x=300 whose width grows from 2 to 14 points.
fn pressure_stroke(s: &MobileSession, doc: u64, opacity: f64) -> Result<String, super::MobileError> {
    let points: Vec<Value> = (0..=20).map(|i| json!([100.0 + i as f64 * 10.0, Y as f64])).collect();
    let widths: Vec<f64> = (0..=20).map(|i| 2.0 + i as f64 * 0.6).collect();
    s.execute(
        "comment_add".into(),
        json!({"doc": doc, "page": 1, "type": "ink", "strokes": [points], "widths": [widths], "color": "#0000FF", "opacity": opacity, "width": 4}).to_string(),
    )
}

fn pixel(img: &super::RenderedImage, x: usize, y: usize) -> [u8; 4] {
    let i = (y * img.width as usize + x) * 4;
    img.rgba[i..i + 4].try_into().unwrap()
}

/// Rows painted (not white) in column `x` of a page rendered at scale 1.
fn thickness(img: &super::RenderedImage, x: usize) -> usize {
    (0..img.height as usize).filter(|&y| pixel(img, x, y) != [255, 255, 255, 255]).count()
}

#[test]
fn a_pressure_stroke_is_one_drawing_with_a_growing_width() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    pressure_stroke(&s, doc, 1.0).unwrap();
    let comments = s.comments(doc).unwrap();
    assert_eq!(comments.len(), 1, "one annotation for the whole stroke");
    assert_eq!(comments[0].subtype, "Ink");
    let img = s.render_page(doc, 0, 1.0, None).unwrap();
    let (thin, thick) = (thickness(&img, 110), thickness(&img, 290));
    assert!(thin >= 2 && thin <= 5, "thin end {thin}");
    assert!(thick >= 12 && thick <= 16, "thick end {thick}");
}

#[test]
fn translucent_pressure_ink_has_no_darker_joints() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    pressure_stroke(&s, doc, 0.5).unwrap();
    let img = s.render_page(doc, 0, 1.0, None).unwrap();
    // Along the centre line (points every 10 pt, samples between them), one uniform tint.
    let along: Vec<[u8; 4]> = (105..=295).map(|x| pixel(&img, x, Y)).collect();
    let first = along[0];
    assert!(first != [255, 255, 255, 255]);
    for (i, p) in along.iter().enumerate() {
        for c in 0..3 {
            assert!((p[c] as i32 - first[c] as i32).abs() <= 2, "x={} {:?} vs {:?}", 105 + i, p, first);
        }
    }
}

#[test]
fn erasing_and_saving_keep_the_widths() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    pressure_stroke(&s, doc, 1.0).unwrap();
    s.execute("comment_erase".into(), json!({"doc": doc, "page": 1, "path": [[200.0, Y as f64]], "radius": 6.0}).to_string()).unwrap();
    let comments = s.comments(doc).unwrap();
    assert_eq!(comments.len(), 1, "the cut drawing stays one annotation");
    let img = s.render_page(doc, 0, 1.0, None).unwrap();
    assert_eq!(thickness(&img, 200), 0, "erased in the middle");
    assert!(thickness(&img, 290) >= 12, "the thick end keeps its width");
    assert!(thickness(&img, 110) <= 5, "the thin end keeps its width");
    let out = std::env::temp_dir().join(format!("pdfcraft-pressure-saved-{}.pdf", std::process::id()));
    s.execute("doc_save".into(), json!({"doc": doc, "path": out}).to_string()).unwrap();
    s.close(doc, true).unwrap();
    let again = s.open(out.to_string_lossy().into_owned(), None).unwrap().id;
    let reopened = s.render_page(again, 0, 1.0, None).unwrap();
    assert_eq!((thickness(&reopened, 110), thickness(&reopened, 290)), (thickness(&img, 110), thickness(&img, 290)));
    let _ = std::fs::remove_file(out);
}

#[test]
fn changing_the_line_width_scales_every_point() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    pressure_stroke(&s, doc, 1.0).unwrap();
    let before = s.render_page(doc, 0, 1.0, None).unwrap();
    // The stored width is the mean (8 points); doubling it doubles each point's width.
    s.execute("comment_edit".into(), json!({"doc": doc, "page": 1, "index": 1, "width": 16}).to_string()).unwrap();
    let after = s.render_page(doc, 0, 1.0, None).unwrap();
    let ratio = thickness(&after, 290) as f64 / thickness(&before, 290) as f64;
    assert!((1.7..=2.3).contains(&ratio), "{ratio}");
    assert!(thickness(&after, 110) < thickness(&after, 290));
}

#[test]
fn widths_that_do_not_match_the_points_are_refused_without_an_edit() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    let generation = s.document(doc).unwrap().generation;
    for widths in [json!([[1.0, 2.0]]), json!([[1.0, 2.0, 0.0]]), json!([[1.0, 2.0, 3.0], [1.0]]), json!("wide")] {
        let r = s.execute(
            "comment_add".into(),
            json!({"doc": doc, "page": 1, "type": "ink", "strokes": [[[10, 10], [20, 20], [30, 10]]], "widths": widths}).to_string(),
        );
        assert!(r.is_err(), "{widths}");
    }
    assert!(s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "freehand_highlight", "strokes": [[[10, 10], [20, 20]]], "widths": [[1, 2]]}).to_string()).is_err());
    assert_eq!(s.document(doc).unwrap().generation, generation);
    assert!(s.comments(doc).unwrap().is_empty());
    // Plain ink without widths is unchanged.
    s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "ink", "strokes": [[[10, 10], [20, 20]]]}).to_string()).unwrap();
    assert_eq!(s.comments(doc).unwrap().len(), 1);
}

/// The Android lasso edits several saved comments as one undo step.
#[test]
fn lasso_edits_many_comments_as_one_undo_step() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    for x in [100.0, 200.0, 300.0] {
        s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "ink", "strokes": [[[x, 100.0], [x + 20.0, 120.0]]]}).to_string()).unwrap();
    }
    let rects = |s: &MobileSession| s.comments(doc).unwrap().iter().map(|c| c.rect[0]).collect::<Vec<_>>();
    let before = rects(&s);
    let r: Value = serde_json::from_str(&s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [1, 3], "move": [10, 0]}).to_string()).unwrap()).unwrap();
    assert_eq!(r["changed"], 2);
    let moved = rects(&s);
    assert!((moved[0] - before[0] - 10.0).abs() < 0.01 && (moved[1] - before[1]).abs() < 0.01 && (moved[2] - before[2] - 10.0).abs() < 0.01, "{before:?} {moved:?}");
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert_eq!(rects(&s), before, "one undo restores every moved comment");
    s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [3, 1], "delete": true}).to_string()).unwrap();
    let left = s.comments(doc).unwrap();
    assert_eq!(left.len(), 1);
    assert!((left[0].rect[0] - before[1]).abs() < 0.01, "the middle stroke stays");
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert_eq!(s.comments(doc).unwrap().len(), 3);
    let generation = s.document(doc).unwrap().generation;
    for bad in [json!({"comments": [1], "move": [1, 1], "delete": true}), json!({"comments": [9], "delete": true}), json!({"comments": [], "delete": true}), json!({"comments": [1]})] {
        let mut args = bad.as_object().unwrap().clone();
        args.insert("doc".into(), json!(doc));
        args.insert("page".into(), json!(1));
        assert!(s.execute("comments_edit_many".into(), Value::Object(args).to_string()).is_err(), "{bad}");
    }
    assert_eq!(s.document(doc).unwrap().generation, generation);
}

/// #693: a solid's visible edges and its dashed hidden edges are added as one undo step, all or
/// none, and a dash is refused where it means nothing.
#[test]
fn a_shape_in_parts_is_added_as_one_undo_step() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    let visible = json!({"page": 1, "type": "ink", "strokes": [[[100, 100], [200, 100], [200, 200], [100, 200], [100, 100]]], "width": 1.5});
    let hidden = json!({"page": 1, "type": "ink", "strokes": [[[130, 70], [130, 170], [230, 170]]], "width": 1.5, "dash": [4.5, 4.5]});
    let r: Value = serde_json::from_str(&s.execute("comments_add".into(), json!({"doc": doc, "comments": [visible, hidden]}).to_string()).unwrap()).unwrap();
    assert_eq!(r["added"], 2);
    assert_eq!(s.comments(doc).unwrap().len(), 2);
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert!(s.comments(doc).unwrap().is_empty(), "one undo takes the whole shape back");
    // one bad part: nothing is added
    let generation = s.document(doc).unwrap().generation;
    let bad = json!({"page": 1, "type": "ink", "strokes": [[[1, 1], [2, 2]]], "dash": [0, 0]});
    assert!(s.execute("comments_add".into(), json!({"doc": doc, "comments": [visible, bad]}).to_string()).is_err());
    assert!(s.execute("comments_add".into(), json!({"doc": doc, "comments": [{"page": 1, "type": "note", "rect": [1, 1, 20, 20]}]}).to_string()).is_err());
    assert!(s.execute("comments_add".into(), json!({"doc": doc, "comments": []}).to_string()).is_err());
    assert_eq!(s.document(doc).unwrap().generation, generation);
    assert!(s.comments(doc).unwrap().is_empty());
    // a single dashed line on its own, and a dash where it means nothing refused
    s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "line", "from": [10, 10], "to": [100, 10], "dash": [3]}).to_string()).unwrap();
    assert!(s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "highlight", "rect": [10, 10, 50, 20], "dash": [3]}).to_string()).is_err());
}

/// #689: the lasso's handles turn and scale saved comments about an anchor, in the view's
/// coordinates (y down: a positive angle turns clockwise as seen), as one undo step.
#[test]
fn lasso_turns_and_resizes_many_comments_as_one_undo_step() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "ink", "strokes": [[[100.0, 100.0], [200.0, 100.0]]]}).to_string()).unwrap();
    s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "ink", "strokes": [[[100.0, 150.0], [200.0, 150.0]]]}).to_string()).unwrap();
    let rects = |s: &MobileSession| s.comments(doc).unwrap().iter().map(|c| c.rect.clone()).collect::<Vec<_>>();
    let before = rects(&s);
    // a quarter turn clockwise about the first line's start, twice as big: it now runs down from there
    let r: Value = serde_json::from_str(&s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [1, 2], "transform": [100.0, 100.0, 2.0, 90.0]}).to_string()).unwrap()).unwrap();
    assert_eq!(r["changed"], 2);
    let turned = rects(&s);
    let first = &turned[0];
    let (x0, y0, x1, y1) = (first[0].min(first[2]), first[1].min(first[3]), first[0].max(first[2]), first[1].max(first[3]));
    assert!(x1 - x0 < 12.0 && (y1 - y0) > 195.0 && y0 > 90.0 && y0 < 101.0 && y1 > 299.0, "{first:?}");
    // the second line, 50 pt below, turns to run down from (0, 100) to (0, 300)
    let second = &turned[1];
    let mid = (second[0] + second[2]) / 2.0;
    assert!(mid.abs() < 1.0 && second[1].min(second[3]) < 101.0 && second[1].max(second[3]) > 299.0, "{second:?}");
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert_eq!(rects(&s), before, "one undo puts both back");
    // a rectangle is scaled but not turned: the whole edit is refused and nothing changes
    s.execute("comment_add".into(), json!({"doc": doc, "page": 1, "type": "rectangle", "rect": [300.0, 300.0, 400.0, 350.0]}).to_string()).unwrap();
    let generation = s.document(doc).unwrap().generation;
    assert!(s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [1, 3], "transform": [300.0, 300.0, 1.0, 30.0]}).to_string()).is_err());
    assert_eq!(s.document(doc).unwrap().generation, generation);
    s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [3], "transform": [300.0, 300.0, 0.5, 0.0]}).to_string()).unwrap();
    let rect = s.comments(doc).unwrap()[2].rect.clone();
    assert!(((rect[2] - rect[0]).abs() - 50.0).abs() < 0.5, "{rect:?}");
    for bad in [json!([1, 2, 0.0, 0]), json!([1, 2, 1.0, 1.0e9]), json!([1, 2, 1.0])] {
        assert!(s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [1], "transform": bad}).to_string()).is_err(), "{bad}");
    }
}

/// A pencil stroke (#569) along y = [`Y`] from x=100 to x=300, 10 pt wide, at one ink `density`.
fn pencil_stroke(s: &MobileSession, doc: u64, density: f64) -> Result<String, super::MobileError> {
    let points: Vec<Value> = (0..=20).map(|i| json!([100.0 + i as f64 * 10.0, Y as f64])).collect();
    s.execute(
        "comment_add".into(),
        json!({"doc": doc, "page": 1, "type": "ink", "strokes": [points], "widths": [vec![10.0; 21]], "densities": [vec![density; 21]], "color": "#000000", "width": 10}).to_string(),
    )
}

/// The share of the pixels in the stroke's middle (x 150…250, 3 pt either side of the line) that
/// are inked, rendered at `scale`.
fn inked_share(img: &super::RenderedImage, scale: f64) -> f64 {
    let (x0, x1) = ((150.0 * scale) as usize, (250.0 * scale) as usize);
    let (y0, y1) = (((Y as f64 - 3.0) * scale) as usize, ((Y as f64 + 3.0) * scale) as usize);
    let mut inked = 0usize;
    let mut all = 0usize;
    for y in y0..y1 {
        for x in x0..x1 {
            all += 1;
            if pixel(img, x, y)[0] < 128 {
                inked += 1;
            }
        }
    }
    inked as f64 / all as f64
}

#[test]
fn a_pencil_shows_the_paper_through_its_grain() {
    let s = MobileSession::new();
    for (density, lo, hi) in [(0.5, 0.35, 0.65), (0.25, 0.12, 0.4), (1.0, 0.98, 1.0)] {
        let doc = s.open(blank_letter(), None).unwrap().id;
        pencil_stroke(&s, doc, density).unwrap();
        // a large render is drawn at a lower scale (the engine's pixel limit): measure at the real one
        let img = s.render_page(doc, 0, 6.0, None).unwrap();
        let share = inked_share(&img, img.width as f64 / 612.0);
        assert!(share >= lo && share <= hi, "density {density}: {share:.2} of the stroke inked");
    }
}

#[test]
fn a_pencils_densities_survive_the_eraser_and_a_bad_list_is_refused() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    pencil_stroke(&s, doc, 0.5).unwrap();
    s.execute("comment_erase".into(), json!({"doc": doc, "page": 1, "path": [[200.0, Y as f64]], "radius": 6.0}).to_string()).unwrap();
    let img = s.render_page(doc, 0, 6.0, None).unwrap();
    let k = img.width as f64 / 612.0;
    // still grainy either side of the cut
    let (x0, x1) = ((120.0 * k) as usize, (180.0 * k) as usize);
    let row = (Y as f64 * k) as usize;
    let inked = (x0..x1).filter(|&x| pixel(&img, x, row)[0] < 128).count() as f64 / (x1 - x0) as f64;
    assert!(inked > 0.25 && inked < 0.75, "{inked:.2}");
    // one density per point, from 0 to 1
    for bad in [json!([[0.5, 0.5]]), json!([[0.5, 0.5, 1.5]]), json!([[0.5, -0.1, 0.5]])] {
        let r = s.execute(
            "comment_add".into(),
            json!({"doc": doc, "page": 1, "type": "ink", "strokes": [[[10, 10], [20, 20], [30, 10]]], "widths": [[1, 2, 3]], "densities": bad}).to_string(),
        );
        assert!(r.is_err(), "{bad} was accepted");
    }
}


/// Columns painted (not white) in row `y` of a page rendered at scale 1.
fn breadth(img: &super::RenderedImage, y: usize) -> usize {
    (0..img.width as usize).filter(|&x| pixel(img, x, y) != [255, 255, 255, 255]).count()
}

/// #896: a horizontal and a vertical line, 10 pt wide, drawn with `nib` (or a round one).
fn nib_strokes(s: &MobileSession, doc: u64, nib: Value) -> Result<String, super::MobileError> {
    let flat: Vec<Value> = (0..=20).map(|i| json!([100.0 + i as f64 * 10.0, Y as f64])).collect();
    let down: Vec<Value> = (0..=20).map(|i| json!([450.0, 300.0 + i as f64 * 10.0])).collect();
    let widths = vec![10.0; 21];
    s.execute(
        "comment_add".into(),
        json!({"doc": doc, "page": 1, "type": "ink", "strokes": [flat, down], "widths": [widths, widths], "color": "#000000", "width": 10, "nib": nib}).to_string(),
    )
}

#[test]
fn an_oval_nib_draws_thin_along_its_long_axis_and_turns_with_the_drawing() {
    let s = MobileSession::new();
    // round: both lines 10 pt wide
    let doc = s.open(blank_letter(), None).unwrap().id;
    nib_strokes(&s, doc, Value::Null).unwrap();
    let img = s.render_page(doc, 0, 1.0, None).unwrap();
    let (flat, down) = (thickness(&img, 200), breadth(&img, 400));
    assert!((9..=12).contains(&flat) && (9..=12).contains(&down), "round {flat} {down}");
    // a nib lying flat, a third as thick across: the line along it is thin, the one across it full
    let doc = s.open(blank_letter(), None).unwrap().id;
    nib_strokes(&s, doc, json!([0.0, 0.3])).unwrap();
    let img = s.render_page(doc, 0, 1.0, None).unwrap();
    let (flat, down) = (thickness(&img, 200), breadth(&img, 400));
    assert!((2..=5).contains(&flat), "along the nib {flat}");
    assert!((9..=12).contains(&down), "across the nib {down}");
    // a quarter turn of the drawing turns the nib with it: now the first line runs down and is thin across
    s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": [1], "transform": [100.0, 100.0, 1.0, 90.0]}).to_string()).unwrap();
    let img = s.render_page(doc, 0, 1.0, None).unwrap();
    assert!((2..=5).contains(&breadth(&img, 200)), "the turned line along the nib {}", breadth(&img, 200));
    // the eraser cuts it and the nib stays
    s.execute("comment_erase".into(), json!({"doc": doc, "page": 1, "path": [[100.0, 200.0]], "radius": 4.0}).to_string()).unwrap();
    let img = s.render_page(doc, 0, 1.0, None).unwrap();
    assert!((2..=5).contains(&breadth(&img, 250)), "after the eraser {}", breadth(&img, 250));
    // a round nib (1) is no nib at all, and a bad one is refused
    let doc = s.open(blank_letter(), None).unwrap().id;
    nib_strokes(&s, doc, json!([30.0, 1.0])).unwrap();
    assert!((9..=12).contains(&thickness(&s.render_page(doc, 0, 1.0, None).unwrap(), 200)));
    for bad in [json!([0.0, 0.05]), json!([0.0]), json!("flat"), json!([0.0, 1.5])] {
        assert!(nib_strokes(&s, doc, bad.clone()).is_err(), "{bad}");
    }
}

#[test]
fn short_pressure_ink_keeps_its_render_after_reopen() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    s.execute("comment_add".into(), json!({"doc":doc,"page":1,"type":"ink",
        "strokes":[[[100.0,100.0],[100.2,100.0],[100.4,100.0],[100.6,100.0],[100.8,100.0]]],
        "widths":[[2.0,1.95,1.9,1.85,1.8]],"nib":[-30.0,0.45],"color":"#000000","opacity":1.0,"width":4.0}).to_string()).unwrap();
    let before = s.render_page(doc, 0, 3.0, None).unwrap();
    let out = std::env::temp_dir().join(format!("pdfcraft-short-ink-{}.pdf", std::process::id()));
    s.execute("doc_save".into(), json!({"doc":doc,"path":out}).to_string()).unwrap();
    s.close(doc, true).unwrap();
    let reopened = s.open(out.to_string_lossy().into_owned(), None).unwrap().id;
    assert_eq!(s.comments(reopened).unwrap().len(), 1);
    let after = s.render_page(reopened, 0, 3.0, None).unwrap();
    assert_eq!(before.rgba, after.rgba, "saved and reopened ink must render identically");
    let _ = std::fs::remove_file(out);
}

#[test]
#[ignore = "requires the Kotlin InkLiftMaskTest fixture and PDFCRAFT_INK_FIXTURE"]
fn kotlin_fixture_keeps_its_render_after_reopen() {
    let path = std::env::var("PDFCRAFT_INK_FIXTURE").expect("set PDFCRAFT_INK_FIXTURE to the Kotlin test output");
    let mut command: Value = serde_json::from_slice(&std::fs::read(path).unwrap()).unwrap();
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    command["doc"] = json!(doc);
    s.execute("comment_add".into(), command.to_string()).unwrap();
    let before = s.render_page(doc, 0, 3.0, None).unwrap();
    let out = std::env::temp_dir().join(format!("pdfcraft-kotlin-ink-{}.pdf", std::process::id()));
    s.execute("doc_save".into(), json!({"doc":doc,"path":out}).to_string()).unwrap();
    s.close(doc, true).unwrap();
    let again = s.open(out.to_string_lossy().into_owned(), None).unwrap().id;
    assert_eq!(s.comments(again).unwrap().len(), 1);
    assert_eq!(before.rgba, s.render_page(again, 0, 3.0, None).unwrap().rgba);
    let _ = std::fs::remove_file(out);
}

/// The lasso's Paste (#1218): handwriting pasted on a page keeps the widths it was written with.
#[test]
fn pasted_pressure_ink_keeps_its_widths() {
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    pressure_stroke(&s, doc, 1.0).unwrap();
    let copied: Value = serde_json::from_str(&s.execute("comments_copy".into(), json!({"doc": doc, "comments": [[1, 1]]}).to_string()).unwrap()).unwrap();
    let before = s.render_page(doc, 0, 1.0, None).unwrap();
    let rect = s.comments(doc).unwrap()[0].rect.clone();
    let middle = [f64::from(rect[0] + rect[2]) / 2.0, f64::from(rect[1] + rect[3]) / 2.0];
    let at = [middle[0], middle[1] + 200.0];
    s.execute("comments_paste".into(), json!({"doc": doc, "page": 1, "xfdf": copied["xfdf"], "at": at}).to_string()).unwrap();
    let after = s.render_page(doc, 0, 1.0, None).unwrap();
    let rows = |img: &super::RenderedImage, x: usize| (Y + 150..Y + 250).filter(|&y| pixel(img, x, y) != [255, 255, 255, 255]).count();
    for x in [110, 200, 290] {
        assert!(rows(&after, x).abs_diff(thickness(&before, x)) <= 1, "at {x}: {} against {}", rows(&after, x), thickness(&before, x));
    }
}

/// A drawing saved for reuse (#1424) is put together on a blank page of its own and turned there, so
/// one taken from a page shown turned is upright on every other page, and on a turned one again.
#[test]
fn a_drawing_saved_from_a_turned_page_is_placed_upright() {
    let s = MobileSession::new();
    let run = |tool: &str, args: Value| -> Value { serde_json::from_str(&s.execute(tool.into(), args.to_string()).unwrap()).unwrap() };
    // where an L's corner of the picture is: a long way down, then a short way right, as it is seen
    let assert_upright = |doc: u64, middle: [usize; 2], what: &str| {
        let img = s.render_page(doc, 0, 1.0, None).unwrap();
        let inked = |x: usize, y: usize| pixel(&img, x, y) != [255, 255, 255, 255];
        let [x, y] = middle;
        assert!(inked(x - 20, y - 40) && inked(x - 20, y + 40) && inked(x + 10, y + 50), "{what}: the L's two legs");
        assert!(!inked(x + 15, y - 40) && !inked(x + 15, y), "{what}: nothing inside the L");
    };
    let blank = || run("doc_create", json!({"from": "blank", "width": 400, "height": 400}))["doc"].as_u64().unwrap();
    for rotation in [0, 90, 180, 270] {
        let source = s.open(blank_letter(), None).unwrap().id;
        if rotation != 0 {
            run("page_rotate", json!({"doc": source, "pages": [1], "degrees": rotation}));
        }
        run("comment_add", json!({"doc": source, "page": 1, "type": "ink", "strokes": [[[180, 150], [180, 250]], [[180, 250], [220, 250]]], "width": 3, "color": "#FF0000"}));
        assert_upright(source, [200, 200], &format!("drawn at {rotation}"));
        let copied = run("comments_copy", json!({"doc": source, "comments": [[1, 1]]}));

        let own = blank();
        run("comments_paste", json!({"doc": own, "page": 1, "xfdf": copied["xfdf"], "at": [200, 200]}));
        if rotation != 0 {
            run("comments_edit_many", json!({"doc": own, "page": 1, "comments": [1], "transform": [200, 200, 1.0, rotation]}));
        }
        assert_upright(own, [200, 200], &format!("kept from {rotation}"));
        let kept = run("comments_copy", json!({"doc": own, "comments": [[1, 1]]}));

        let again = blank();
        run("comments_paste", json!({"doc": again, "page": 1, "xfdf": kept["xfdf"], "at": [200, 200]}));
        if rotation != 0 {
            run("comments_edit_many", json!({"doc": again, "page": 1, "comments": [1], "transform": [200, 200, 1.0, -rotation]}));
        }
        let turned = run("comments_copy", json!({"doc": again, "comments": [[1, 1]]}));
        run("comments_paste", json!({"doc": source, "page": 1, "xfdf": turned["xfdf"], "at": [400, 400]}));
        assert_upright(source, [400, 400], &format!("placed at {rotation}"));
    }
}

/// #1422: opening a space on a page full of handwriting moves more than 1000 strokes, each a
/// comment of its own, as one undo step.
#[test]
fn a_page_full_of_handwriting_moves_as_one_undo_step() {
    const STROKES: usize = 1200;
    let s = MobileSession::new();
    let doc = s.open(blank_letter(), None).unwrap().id;
    let groups: Vec<Value> = (0..STROKES)
        .map(|i| {
            let (x, y) = (20.0 + (i % 40) as f64 * 14.0, 20.0 + (i / 40) as f64 * 20.0);
            json!([{"page": 1, "type": "ink", "strokes": [[[x, y], [x + 8.0, y + 10.0]]]}])
        })
        .collect();
    for part in groups.chunks(600) {
        s.execute("comment_add_steps".into(), json!({"doc": doc, "groups": part}).to_string()).unwrap();
    }
    let tops = || s.comments(doc).unwrap().iter().map(|c| c.rect[1]).collect::<Vec<_>>();
    let before = tops();
    let all: Vec<usize> = (1..=STROKES).collect();
    let started = std::time::Instant::now();
    let r: Value = serde_json::from_str(&s.execute("comments_edit_many".into(), json!({"doc": doc, "page": 1, "comments": all, "move": [0, 30]}).to_string()).unwrap()).unwrap();
    eprintln!("moved {STROKES} strokes in {} ms", started.elapsed().as_millis());
    assert_eq!(r["changed"], STROKES);
    assert!(tops().iter().zip(&before).all(|(now, was)| (now - was - 30.0).abs() < 0.01));
    s.execute("edit_undo".into(), json!({"doc": doc}).to_string()).unwrap();
    assert_eq!(tops(), before);
}
