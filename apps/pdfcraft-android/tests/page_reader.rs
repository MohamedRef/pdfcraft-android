//! Recognize text with the app's own Tesseract ([`pdfcraft_android::page_reader`]), which a
//! reader with fixed answers stands in for. In its own test program: the reader is process-wide.

use pdfcraft_android::MobileSession;
use pdfcraft_android::page_reader::{PageReader, ReadWord, set_page_reader};
use serde_json::{Value, json};

/// Reads "كتاب Nile جديد" on one line, wherever it is asked to look; "ara" alone fails.
struct Fixed;

impl PageReader for Fixed {
    fn languages(&self) -> Vec<String> {
        vec!["ara+eng".into(), "ara".into()]
    }

    fn read(&self, gray: Vec<u8>, width: u32, height: u32, language: String) -> Option<Vec<ReadWord>> {
        assert_eq!(gray.len(), width as usize * height as usize, "one byte a pixel");
        if language != "ara+eng" {
            return None;
        }
        let (w, h) = (width as f32, height as f32);
        // right to left on the page, in reading order
        let word = |text: &str, left: f32, right: f32| ReadWord {
            text: text.into(),
            left: left * w,
            top: 0.5 * h,
            right: right * w,
            bottom: 0.6 * h,
            confidence: 91.0,
            line: 0,
        };
        Some(vec![word("كتاب", 0.7, 0.9), word("Nile", 0.45, 0.65), word("جديد", 0.2, 0.4)])
    }
}

/// A one-page PDF: "Shown" drawn at the top, and `hidden` as an invisible layer where the reader finds its line.
fn page(hidden: &str) -> Vec<u8> {
    let content = format!("BT /F 12 Tf 20 180 Td (Shown) Tj ET q BT 3 Tr /F 18 Tf 40 82 Td ({hidden}) Tj ET Q 0 0 10 10 re f");
    let objects = [
        "<< /Type /Catalog /Pages 2 0 R >>".to_owned(),
        "<< /Type /Pages /Count 1 /Kids [3 0 R] >>".to_owned(),
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Resources << /Font << /F 5 0 R >> >> /Contents 4 0 R >>".to_owned(),
        format!("<< /Length {} >>\nstream\n{content}\nendstream", content.len()),
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".to_owned(),
    ];
    let mut out = b"%PDF-1.4\n".to_vec();
    let mut at = Vec::new();
    for (i, o) in objects.iter().enumerate() {
        at.push(out.len());
        out.extend(format!("{} 0 obj\n{o}\nendobj\n", i + 1).bytes());
    }
    let xref = out.len();
    out.extend(b"xref\n0 6\n0000000000 65535 f \n");
    for a in at {
        out.extend(format!("{a:010} 00000 n \n").bytes());
    }
    out.extend(format!("trailer << /Size 6 /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n").bytes());
    out
}

fn call(s: &MobileSession, tool: &str, args: Value) -> Value {
    serde_json::from_str(&s.execute(tool.into(), args.to_string()).unwrap_or_else(|e| panic!("{tool}: {e}"))).unwrap()
}

fn text(s: &MobileSession, doc: &Value) -> String {
    call(s, "text_extract", json!({ "doc": doc })).to_string()
}

fn found(s: &MobileSession, doc: &Value, words: &str) -> bool {
    let r = call(s, "text_find", json!({ "doc": doc, "query": words }));
    !r["matches"].as_array().unwrap_or_else(|| panic!("{r}")).is_empty()
}

#[test]
fn arabic_is_read_and_a_wrong_layer_is_replaced() {
    set_page_reader(Box::new(Fixed));
    let dir = std::env::temp_dir().join(format!("page-reader-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("page.pdf");
    std::fs::write(&path, page("JblS wrsng")).unwrap();
    let s = MobileSession::new();
    let doc = call(&s, "doc_open", json!({ "path": path }))["doc"].clone();
    let read = |force: bool, language: &str| json!({ "doc": doc, "engine": "tesseract", "language": language, "force_ocr": force });

    // The page has text (the wrong layer), so it is left alone until asked to be read again.
    let r = call(&s, "ocr_recognize", read(false, "ara+eng"));
    assert!(r["pages"][0]["skipped"].is_string(), "{r}");
    assert!(text(&s, &doc).contains("wrsng"));

    // A reading that fails changes nothing.
    let r = call(&s, "ocr_recognize", read(true, "ara"));
    assert!(r["pages"][0]["skipped"].is_string(), "{r}");
    assert!(text(&s, &doc).contains("wrsng"));

    let r = call(&s, "ocr_recognize", read(true, "ara+eng"));
    assert_eq!(r["words"], 3, "{r}");
    let now = text(&s, &doc);
    assert!(now.contains("كتاب Nile جديد"), "in reading order: {now}");
    assert!(!now.contains("wrsng"), "the old layer is gone: {now}");
    assert!(now.contains("Shown"), "what the page draws stays: {now}");
    assert!(found(&s, &doc, "كتاب") && found(&s, &doc, "Nile") && !found(&s, &doc, "JblS"));

    // Reading it again doesn't pile up layers, and each reading is one undo step.
    call(&s, "ocr_recognize", read(true, "ara+eng"));
    assert_eq!(text(&s, &doc).matches("كتاب").count(), 1);
    call(&s, "edit_undo", json!({ "doc": doc }));
    call(&s, "edit_undo", json!({ "doc": doc }));
    assert!(text(&s, &doc).contains("wrsng"));

    // The review reads the same way and carries the confidence.
    let r = call(&s, "ocr_words", read(true, "ara+eng"));
    assert_eq!(r["pages"][0]["words"][0]["text"], "كتاب", "{r}");
    assert_eq!(r["pages"][0]["words"][0]["confidence"], 91.0, "{r}");

    // Only the app's reader takes its codes; an unknown one is refused by name.
    let refused = s.execute("ocr_words".into(), json!({ "doc": doc, "language": "ara+eng" }).to_string());
    assert!(refused.is_err(), "the built-in reader has no Arabic");
    let refused = s.execute("ocr_words".into(), read(true, "xxx").to_string());
    assert!(refused.is_err());
    std::fs::remove_dir_all(&dir).ok();
}
