//! The page information line beside printer marks draws an Arabic file name (#1367), before the
//! page and the date, and stays as it was for a name the standard font draws.

use pdfcraft_cos::{Dict, Document, Object};
use pdfcraft_edit::{MarkKind, PrinterMarks, add_printer_marks, remove_marks};

fn letter_pages(count: usize) -> Document {
    let mut doc = Document::new_empty();
    let pages = doc.get(doc.root().unwrap()).as_dict().unwrap().reference(b"Pages").unwrap();
    let mut page = Dict::new();
    page.set(b"Type".to_vec(), Object::name("Page"));
    page.set(b"Parent".to_vec(), Object::Ref(pages));
    page.set(b"MediaBox".to_vec(), Object::Array([0, 0, 612, 792].map(Object::Int).to_vec()));
    let kids: Vec<Object> = (0..count).map(|_| Object::Ref(doc.add(page.clone()))).collect();
    doc.update_dict(pages, |d| {
        d.set(b"Count".to_vec(), Object::Int(kids.len() as i64));
        d.set(b"Kids".to_vec(), Object::Array(kids));
    })
    .unwrap();
    doc
}

fn fonts(doc: &Document, page: usize) -> Dict {
    pdfcraft_edit::page_fonts(doc, &pdfcraft_model::pages(doc)[page])
}

fn shaped(fonts: &Dict) -> Vec<(Vec<u8>, Object)> {
    fonts.iter().filter(|(name, _)| name.starts_with(b"PCTh")).map(|(name, font)| (name.clone(), font.clone())).collect()
}

#[test]
fn an_arabic_name_is_drawn_from_fonts_the_marked_pages_share() {
    if pdfcraft_fonts::document_arabic_font().is_none() {
        return;
    }
    let mut doc = letter_pages(3);
    let marks = PrinterMarks { label: "تقرير 2026.pdf".into(), date: "2026-12-31".into(), ..PrinterMarks::default() };
    add_printer_marks(&mut doc, &[0, 2], &marks, true).unwrap();
    let first = shaped(&fonts(&doc, 0));
    assert_eq!(first.len(), 1, "one font for the name");
    assert!(matches!(first[0].1, Object::Ref(_)), "an object of its own");
    assert_eq!(first, shaped(&fonts(&doc, 2)));
    assert!(shaped(&fonts(&doc, 1)).is_empty(), "the page left alone");
    // Done again, and taken off.
    add_printer_marks(&mut doc, &[0, 2], &marks, true).unwrap();
    assert_eq!(remove_marks(&mut doc, &[0, 1, 2], MarkKind::PrinterMarks).unwrap(), 2);
}

#[test]
fn a_name_the_standard_font_draws_needs_no_other_font() {
    let mut doc = letter_pages(1);
    // What no font here draws is left out, as before.
    let marks = PrinterMarks { label: "Café 数.pdf".into(), ..PrinterMarks::default() };
    add_printer_marks(&mut doc, &[0], &marks, true).unwrap();
    assert!(shaped(&fonts(&doc, 0)).is_empty());
    assert!(marks.content([0.0, 0.0, 612.0, 792.0], [0.0, 0.0, 612.0, 792.0], 1, 1).contains("(Caf\\351 .pdf  1 of 1)"));
}
