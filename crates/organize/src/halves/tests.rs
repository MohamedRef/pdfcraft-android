use std::sync::Arc;

use pdfcraft_cos::{Document, Object, SaveOptions, write_full};

use super::*;
use crate::{pages, set_page_label_ranges};

fn build(bodies: &[&str]) -> Document {
    let mut out = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, b) in bodies.iter().enumerate() {
        offsets.push(out.len());
        out.extend_from_slice(format!("{} 0 obj\n{b}\nendobj\n", i + 1).as_bytes());
    }
    let xref = out.len();
    out.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", bodies.len() + 1).as_bytes());
    for o in offsets {
        out.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
    }
    out.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", bodies.len() + 1).as_bytes());
    Document::open(Arc::new(out)).expect("opens")
}

/// A spread 400 x 300 (its size inherited) and a portrait page; `page` goes in the spread's
/// dictionary, `catalog` in the catalog, and `more` are the objects from 6 on.
fn spread(page: &str, catalog: &str, more: &[&str]) -> Document {
    let catalog = format!("<< /Type /Catalog /Pages 2 0 R {catalog} >>");
    let page = format!("<< /Type /Page /Parent 2 0 R /Contents 5 0 R {page} >>");
    let mut bodies = vec![
        catalog.as_str(),
        "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 /MediaBox [0 0 400 300] >>",
        page.as_str(),
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 300] /Contents 5 0 R >>",
        "<< /Length 3 >>\nstream\nq Q\nendstream",
    ];
    bodies.extend_from_slice(more);
    build(&bodies)
}

/// Saved in full and opened again.
fn reopened(doc: &Document) -> Document {
    Document::open(Arc::new(write_full(doc, &SaveOptions::default()).unwrap())).unwrap()
}

fn crops(doc: &Document) -> Vec<[f64; 4]> {
    page_boxes(doc).unwrap().iter().map(|b| b[1]).collect()
}

fn dict(doc: &Document, r: ObjRef) -> Dict {
    doc.get(r).as_dict().cloned().unwrap()
}

fn annots(doc: &Document, page: usize) -> Vec<Dict> {
    let page = dict(doc, pages(doc).unwrap()[page].obj);
    let Some(list) = page.get(b"Annots") else { return Vec::new() };
    doc.resolve(list).as_array().unwrap().iter().map(|a| doc.resolve(a).as_dict().cloned().unwrap()).collect()
}

fn names(doc: &Document, page: usize) -> Vec<String> {
    annots(doc, page).iter().map(|d| d.get(b"Contents").and_then(Object::as_string).map(|s| s.to_text()).unwrap_or_default()).collect()
}

const LEFT: [f64; 4] = [0.0, 0.0, 200.0, 300.0];
const RIGHT: [f64; 4] = [200.0, 0.0, 400.0, 300.0];
const PORTRAIT: [f64; 4] = [0.0, 0.0, 200.0, 300.0];

#[test]
fn a_landscape_page_becomes_two_and_a_portrait_one_stays() {
    let mut doc = spread("/TrimBox [5 5 395 295] /StructParents 3 /B [9 0 R]", "", &[]);
    assert_eq!(split_pages(&mut doc, &[0, 1, 0], 0.5, false).unwrap(), 1);
    let doc = reopened(&doc);
    assert_eq!(crops(&doc), [LEFT, RIGHT, PORTRAIT]);
    let all = pages(&doc).unwrap();
    let (first, second) = (dict(&doc, all[0].obj), dict(&doc, all[1].obj));
    assert_eq!(first.get(b"Contents"), second.get(b"Contents"), "one copy of the content in the file");
    assert!(!first.contains(b"TrimBox") && !second.contains(b"TrimBox"));
    assert!(first.contains(b"StructParents") && !second.contains(b"StructParents") && !second.contains(b"B"));
}

#[test]
fn the_right_half_can_come_first_and_the_cut_can_move() {
    let mut doc = spread("", "", &[]);
    split_pages(&mut doc, &[0], 0.4, true).unwrap();
    assert_eq!(crops(&doc), [[160.0, 0.0, 400.0, 300.0], [0.0, 0.0, 160.0, 300.0], PORTRAIT]);
}

/// The cut runs from top to bottom of the page as shown, whatever its turn and crop.
#[test]
fn turned_and_cropped_pages_are_cut_as_shown() {
    // The page is 200 wide and 400 tall in the file, shown on its side: 400 x 200. Its left side
    // as shown is its low end when turned clockwise and its high end the other way.
    let (low, high) = ([0.0, 0.0, 200.0, 100.0], [0.0, 100.0, 200.0, 400.0]);
    let (low_wide, high_narrow) = ([0.0, 0.0, 200.0, 300.0], [0.0, 300.0, 200.0, 400.0]);
    for (turn, expected) in [(90, [low, high]), (270, [high_narrow, low_wide])] {
        let mut doc = spread(&format!("/MediaBox [0 0 200 400] /Rotate {turn}"), "", &[]);
        split_pages(&mut doc, &[0], 0.25, false).unwrap();
        assert_eq!(crops(&doc)[..2], expected, "turned {turn}");
        assert_eq!(crate::page_rotations(&doc).unwrap()[..2], [turn, turn]);
    }
    let mut doc = spread("/Rotate 180 /CropBox [100 0 400 200]", "", &[]);
    split_pages(&mut doc, &[0], 0.25, false).unwrap();
    assert_eq!(crops(&doc)[..2], [[325.0, 0.0, 400.0, 200.0], [100.0, 0.0, 325.0, 200.0]]);
}

/// The model's own matrix from the page as shown to its user space agrees on which side is left.
#[test]
fn the_left_half_is_the_left_of_the_page_as_shown() {
    for turn in [0, 90, 180, 270] {
        let media = if turn % 180 == 0 { "[0 0 400 300]" } else { "[0 0 300 400]" };
        let mut doc = spread(&format!("/MediaBox {media} /Rotate {turn}"), "", &[]);
        let m = pdfcraft_model::pages(&doc)[0].view_matrix(&doc);
        // 50 points from the left edge and 150 from the bottom, as shown.
        let point = [m[0] * 50.0 + m[2] * 150.0 + m[4], m[1] * 50.0 + m[3] * 150.0 + m[5]];
        split_pages(&mut doc, &[0], 0.5, false).unwrap();
        let first = crops(&doc)[0];
        assert!(first[0] < point[0] && point[0] < first[2] && first[1] < point[1] && point[1] < first[3], "turned {turn}: {point:?} in {first:?}");
        let shown = pdfcraft_model::pages(&doc)[0].display_size(&doc);
        assert_eq!(shown, (200.0, 300.0), "turned {turn}");
    }
}

#[test]
fn nothing_to_split_and_bad_requests_are_refused() {
    let mut doc = spread("", "", &[]);
    assert!(matches!(split_pages(&mut doc, &[1], 0.5, false), Err(OrganizeError::Invalid(_))), "portrait only");
    assert_eq!(split_pages(&mut doc, &[2], 0.5, false), Err(OrganizeError::NoSuchPage(2)));
    for at in [0.0, 1.0, f64::NAN] {
        assert!(matches!(split_pages(&mut doc, &[0], at, false), Err(OrganizeError::Invalid(_))));
    }
    assert_eq!(pages(&doc).unwrap().len(), 2);
}

#[test]
fn comments_and_fields_go_to_the_half_they_are_on() {
    let more = [
        "<< /Type /Annot /Subtype /Text /Rect [20 20 40 40] /Contents (left note) /P 3 0 R /Popup 10 0 R >>", // 6
        "<< /Type /Annot /Subtype /Line /Rect [250 80 350 80] /Contents (level line) /P 3 0 R >>",           // 7
        "<< /Type /Annot /Subtype /Highlight /Rect [150 50 260 70] /Contents (across) /NM (h1) /P 3 0 R /AP << /N 13 0 R >> >>", // 8
        "<< /Type /Annot /Subtype /Text /Rect [190 20 230 40] /Contents (note on the cut) >>",                // 9
        "<< /Type /Annot /Subtype /Popup /Rect [300 20 390 90] /Parent 6 0 R /Contents (popup) >>",          // 10
        "<< /Type /Annot /Subtype /Text /Rect [10 10 20 20] /IRT 7 0 R /Contents (reply) >>",                // 11
        "<< /FT /Tx /T (f) /Subtype /Widget /Rect [150 200 390 220] /Contents (field) /P 3 0 R >>",          // 12
        "<< /Type /XObject /Subtype /Form /BBox [0 0 1 1] /Length 3 >>\nstream\nq Q\nendstream",             // 13
    ];
    let listed = "/Annots [6 0 R 7 0 R 8 0 R 9 0 R 10 0 R 11 0 R 12 0 R << /Subtype /Link /Rect [300 0 350 9] /Contents (inline) >>]";
    let mut doc = spread(listed, "/AcroForm << /Fields [12 0 R] >>", &more);
    split_pages(&mut doc, &[0], 0.5, false).unwrap();
    let doc = reopened(&doc);
    assert_eq!(names(&doc, 0), ["left note", "across", "popup"], "a pop-up stays with its comment");
    assert_eq!(names(&doc, 1), ["level line", "across", "note on the cut", "reply", "field", "inline"], "a reply goes with its comment");
    let second = pages(&doc).unwrap()[1].obj;
    for a in annots(&doc, 1).iter().filter(|a| a.contains(b"P")) {
        assert_eq!(a.reference(b"P"), Some(second));
    }
    let look = |page: usize| {
        let a = annots(&doc, page)[1].clone();
        (a.contains(b"NM"), a.get(b"AP").and_then(|ap| doc.resolve(ap).as_dict().and_then(|d| d.reference(b"N"))).unwrap())
    };
    let ((first_named, first_look), (second_named, second_look)) = (look(0), look(1));
    assert!(first_named && !second_named, "one annotation keeps the name");
    assert_ne!(first_look, second_look, "each has its own appearance");
    // The field is still the form's, on its new page.
    let form = dict(&doc, doc.root().unwrap()).get(b"AcroForm").and_then(|f| doc.resolve(f).as_dict().cloned()).unwrap();
    let fields = doc.resolve(form.get(b"Fields").unwrap()).as_array().cloned().unwrap();
    assert_eq!(dict(&doc, fields[0].as_ref().unwrap()).reference(b"P"), Some(second));
}

#[test]
fn bookmarks_links_and_names_follow_their_place() {
    let more = [
        "<< /Type /Outlines /First 7 0 R /Last 9 0 R /Count 3 >>",                              // 6
        "<< /Title (Right) /Parent 6 0 R /Next 8 0 R /Dest [3 0 R /XYZ 210 280 0] >>",          // 7
        "<< /Title (Left) /Parent 6 0 R /Next 9 0 R /Prev 7 0 R /Dest [3 0 R /XYZ 10 280 0] >>", // 8
        "<< /Title (Page) /Parent 6 0 R /Prev 8 0 R /A << /S /GoTo /D 11 0 R >> >>",            // 9
        "<< /Subtype /Link /Rect [0 0 9 9] /A << /S /GoTo /D [3 0 R /FitR 220 0 390 90] >> >>", // 10
        "[3 0 R /FitV 300]",                                                                    // 11
        "<< /Names [(a) [3 0 R /XYZ 250 0 0] (b) << /D [3 0 R /Fit] >>] >>",                    // 12
        "<< /old [3 0 R /FitBV 350] /page [4 0 R /XYZ 250 0 0] >>",                             // 13
    ];
    let catalog = "/Outlines 6 0 R /Names << /Dests << /Kids [12 0 R] >> >> /Dests 13 0 R /OpenAction [3 0 R /XYZ 399 0 0]";
    let mut doc = spread("", catalog, &more);
    doc.update_dict(ObjRef::new(4, 0), |d| d.set(b"Annots".to_vec(), Object::Array(vec![Object::Ref(ObjRef::new(10, 0))]))).unwrap();
    split_pages(&mut doc, &[0], 0.5, false).unwrap();
    let all: Vec<ObjRef> = pages(&doc).unwrap().iter().map(|p| p.obj).collect();
    let page_of = |o: &Object| {
        let o = doc.resolve(o);
        let array = o.as_dict().map_or_else(|| o.clone(), |d| doc.resolve(d.get(b"D").unwrap()));
        let target = array.as_array().unwrap()[0].as_ref().unwrap();
        all.iter().position(|p| *p == target).unwrap()
    };
    let at = |n: u32, key: &[u8]| page_of(dict(&doc, ObjRef::new(n, 0)).get(key).unwrap());
    assert_eq!([at(7, b"Dest"), at(8, b"Dest"), at(9, b"A"), at(10, b"A")], [1, 0, 1, 1]);
    assert_eq!([at(1, b"OpenAction"), at(13, b"old"), at(13, b"page")], [1, 1, 2]);
    let named = dict(&doc, ObjRef::new(12, 0)).get(b"Names").and_then(Object::as_array).cloned().unwrap();
    assert_eq!([page_of(&named[1]), page_of(&named[3])], [1, 0]);
}

#[test]
fn page_labels_run_on_through_the_new_pages() {
    let mut doc = spread("", "", &[]);
    let range = |start, prefix: &str| crate::LabelRange { start, style: crate::LabelStyle::Decimal, prefix: prefix.into(), first: 1 };
    set_page_label_ranges(&mut doc, &[range(0, "A-"), range(1, "B-")]).unwrap();
    split_pages(&mut doc, &[0], 0.5, false).unwrap();
    assert_eq!(crate::page_labels(&doc).unwrap(), ["A-1", "A-2", "B-1"]);
}

/// Label styles and starts given by reference (#1292) follow a split page (#1290).
#[test]
fn labels_given_by_reference_follow_a_split_page() {
    let mut doc = spread("", "/PageLabels << /Nums [0 << /S 6 0 R >> 1 << /S 7 0 R /St 8 0 R >>] >>", &["/r", "/D", "5"]);
    split_pages(&mut doc, &[0], 0.5, false).unwrap();
    let labels = crate::page_labels(&doc).unwrap();
    assert_eq!(labels, ["i", "ii", "5"]);
}
