//! Arabic in the form's own text (#1367): its side, its order, its wrapping, and the fonts that
//! draw it. Each test passes without looking when the build has no Arabic face.

use std::sync::Arc;

use pdfcraft_cos::{Dict, Document, Object};
use pdfcraft_fonts::shaped_text::starts_at_right;

use crate::fixtures::shell;
use crate::layout::Item;
use crate::text::Span;
use crate::{layout_xml, render_into};

/// The left edge of the draws, and how wide they are.
const LEFT: f64 = 36.0;
const WIDE: f64 = 200.0;

fn no_face() -> bool {
    pdfcraft_fonts::document_arabic_font().is_none()
}

/// A form with one draw of `value`, with `para` attributes, in Arial 10 pt.
fn draw(value: &str, para: &str) -> String {
    format!(
        r##"<xdp:xdp xmlns:xdp="http://ns.adobe.com/xdp/"><template xmlns="http://www.xfa.org/schema/xfa-template/3.3/">
<subform name="form" layout="tb">
 <pageSet><pageArea name="front"><contentArea x="0.5in" y="0.5in" w="7.5in" h="10in"/><medium short="8.5in" long="11in"/></pageArea></pageSet>
 <draw name="label" w="{WIDE}pt" h="2in"><value>{value}</value><font typeface="Arial" size="10pt"/><para {para}/></draw>
</subform>
</template></xdp:xdp>"##
    )
}

fn plain(text: &str) -> String {
    format!("<text>{text}</text>")
}

fn rich(body: &str) -> String {
    format!(r#"<exData contentType="text/html"><body xmlns="http://www.w3.org/1999/xhtml">{body}</body></exData>"#)
}

/// The text spans of the first page, by line from the top and then from the left.
fn lines(xdp: &str) -> Vec<Vec<Span>> {
    let mut out: Vec<Vec<Span>> = Vec::new();
    for item in &layout_xml(xdp).unwrap().pages[0].items {
        let Item::Text(s) = item else { continue };
        match out.iter_mut().find(|l| (l[0].baseline - s.baseline).abs() < 0.01) {
            Some(l) => l.push(s.clone()),
            None => out.push(vec![s.clone()]),
        }
    }
    out.sort_by(|a, b| a[0].baseline.total_cmp(&b[0].baseline));
    out.iter_mut().for_each(|l| l.sort_by(|a, b| a.x.total_cmp(&b.x)));
    out
}

fn right_end(line: &[Span]) -> f64 {
    line.last().map(|s| s.x + s.face.width(&s.text)).unwrap()
}

/// `xdp` written into a document: its first page's content and fonts, and the warnings.
fn written(xdp: &str) -> (Document, String, Dict, Vec<String>) {
    let mut doc = Document::open(Arc::new(shell(xdp))).unwrap();
    let warnings = render_into(&mut doc).unwrap().warnings;
    let page = pages(&doc).swap_remove(0);
    let contents = doc.get(page.reference(b"Contents").unwrap());
    let Object::Stream(s) = &*contents else { panic!("not a stream") };
    let content = String::from_utf8_lossy(&s.decoded().unwrap()).into_owned();
    let fonts = page.get(b"Resources").and_then(|r| doc.resolve(r).as_dict()?.get(b"Font").cloned()).unwrap();
    let fonts = doc.resolve(&fonts).as_dict().unwrap().clone();
    (doc, content, fonts, warnings)
}

fn pages(doc: &Document) -> Vec<Dict> {
    let root = doc.get(doc.root().unwrap());
    let tree = doc.get(root.as_dict().unwrap().reference(b"Pages").unwrap());
    let kids = tree.as_dict().unwrap().get(b"Kids").map(|k| doc.resolve(k)).unwrap();
    kids.as_array().unwrap().iter().map(|k| doc.resolve(k).as_dict().unwrap().clone()).collect()
}

/// Arabic that nobody aligned, or that is aligned left (the same thing in most templates), starts
/// at the right edge, as in a form field; centred text is centred and Latin stays at the left.
#[test]
fn arabic_starts_at_the_right_and_latin_at_the_left() {
    if no_face() {
        return;
    }
    let right = LEFT + WIDE;
    for para in ["", r#"hAlign="left""#, r#"hAlign="justify""#, r#"hAlign="right""#] {
        let l = lines(&draw(&plain("اسم مقدم الطلب"), para));
        assert_eq!(l.len(), 1, "{para}: {l:?}");
        assert!((right_end(&l[0]) - right).abs() < 0.01, "{para}: ends at {}", right_end(&l[0]));
        // The spaces after it hang at its left end and don't move it.
        let spaced = lines(&draw(&plain("اسم مقدم الطلب   "), para));
        assert!((right_end(&spaced[0]) - right).abs() < 0.01 && spaced[0][0].x < l[0][0].x - 1.0, "{para}: {spaced:?}");
    }
    let l = lines(&draw(&plain("اسم مقدم الطلب"), r#"hAlign="center""#));
    assert!((l[0][0].x - LEFT - (right - right_end(&l[0]))).abs() < 0.01, "{l:?}");
    let l = lines(&draw(&plain("Applicant (اسم)"), ""));
    assert!((l[0][0].x - LEFT).abs() < 0.01, "a line that starts in Latin is a Latin line: {l:?}");
}

/// A long Arabic paragraph wraps by the width its letters have joined, each line from the right,
/// also one that starts in Latin; its indent and its hang are at the right, inside the box.
#[test]
fn arabic_wraps_by_its_shaped_width_and_indents_from_the_right() {
    if no_face() {
        return;
    }
    let text = "يرجى قراءة التعليمات بعناية قبل ملء هذا النموذج ثم إرسال النسخة الموقعة إلى Human Resources Department في موعد أقصاه 30 مايو";
    let ends = |para: &str| -> Vec<f64> {
        let l = lines(&draw(&plain(text), para));
        assert!(l.len() >= 3, "{l:?}");
        for line in &l {
            assert!(line.iter().all(|s| starts_at_right(&s.text)), "{line:?}");
            let blank: f64 = line[0].text.len() as f64 - line[0].text.trim_end().len() as f64;
            assert!(line[0].x >= LEFT - blank * 3.0 - 0.01 && right_end(line) <= LEFT + WIDE + 0.01, "{para}: {line:?}");
        }
        l.iter().map(|l| LEFT + WIDE - right_end(l)).collect()
    };
    let close = |found: Vec<f64>, first: f64, rest: f64| {
        assert!((found[0] - first).abs() < 0.01 && found[1..].iter().all(|x| (x - rest).abs() < 0.01), "{found:?}, not {first} then {rest}");
    };
    close(ends(""), 0.0, 0.0);
    close(ends(r#"textIndent="10pt""#), 10.0, 0.0);
    close(ends(r#"textIndent="-18pt""#), 0.0, 18.0);
    close(ends(r#"marginRight="20pt""#), 20.0, 20.0);
}

/// A line in several faces is drawn run by run from the left: the bold name, first in typing
/// order, is at the right end, and the Latin inside the sentence reads left to right.
#[test]
fn a_line_in_two_faces_is_put_in_drawing_order() {
    if no_face() {
        return;
    }
    let l = lines(&draw(&rich("<p><b>الاسم:</b> كما في Passport رقم 12</p>"), ""));
    assert_eq!(l.len(), 1, "{l:?}");
    let shown: Vec<(&str, bool)> = l[0].iter().map(|s| (s.text.trim_matches(|c| c == ' ' || c == '\u{200F}'), s.face.bold)).collect();
    assert_eq!(shown, [("12", false), ("رقم", false), ("Passport", false), ("كما في", false), ("الاسم:", true)]);
    for pair in l[0].windows(2) {
        assert!((pair[0].x + pair[0].face.width(&pair[0].text) - pair[1].x).abs() < 0.01, "no gap and no overlap: {:?}", l[0]);
    }
    assert!((right_end(&l[0]) - LEFT - WIDE).abs() < 0.01);
}

/// The Arabic is drawn from Type 3 fonts, one set for every page, as objects of their own, and
/// nothing is reported; a character no face has still is.
#[test]
fn arabic_is_drawn_from_fonts_the_pages_share() {
    if no_face() {
        return;
    }
    let (doc, content, fonts, warnings) = written(&draw(&plain("اسم مقدم الطلب"), ""));
    let made: Vec<&Object> = fonts.iter().filter(|(k, _)| k.starts_with(b"PCXf")).map(|(_, f)| f).collect();
    assert_eq!(made.len(), 1, "{fonts:?}");
    let Object::Ref(r) = made[0] else { panic!("written in place: {made:?}") };
    assert_eq!(doc.get(*r).as_dict().unwrap().name(b"Subtype"), Some(&b"Type3"[..]));
    assert!(content.contains("/PCXf") && !content.contains('?'), "{content}");
    assert!(!warnings.iter().any(|w| w.contains("can't draw")), "{warnings:?}");
    let (_, content, _, warnings) = written(&draw(&plain("اسم 申"), ""));
    assert!(content.contains("/PCXf") && warnings.iter().any(|w| w.contains("U+7533")), "{warnings:?}: {content}");
    // A form without Arabic gets none.
    let (_, content, fonts, _) = written(&draw(&plain("Name"), ""));
    assert!(!fonts.iter().any(|(k, _)| k.starts_with(b"PCXf")) && content.contains("(Name) Tj"), "{content}");

    let label = r#"<draw w="3in" h="0.3in"><value><text>البند</text></value><font typeface="Arial" size="10pt"/></draw>"#;
    let two = draw(&plain("البند"), "")
        .replace("</subform>", &format!(r#"<subform layout="tb"><breakBefore targetType="pageArea" startNew="1"/>{label}</subform></subform>"#));
    let mut doc = Document::open(Arc::new(shell(&two))).unwrap();
    render_into(&mut doc).unwrap();
    let names: Vec<Dict> = pages(&doc)
        .iter()
        .map(|p| {
            let fonts = p.get(b"Resources").and_then(|r| doc.resolve(r).as_dict()?.get(b"Font").cloned()).unwrap();
            doc.resolve(&fonts).as_dict().unwrap().iter().filter(|(k, _)| k.starts_with(b"PCXf")).map(|(k, v)| (k.clone(), v.clone())).collect()
        })
        .collect();
    assert_eq!(names.len(), 2, "two pages");
    assert!(!names[0].is_empty() && names[0] == names[1], "{names:?}");
}

/// Text condensed by `fontHorizontalScale` is scaled as a whole: each shaped letter has a place of
/// its own, which `Tz` wouldn't move.
#[test]
fn condensed_arabic_is_scaled_with_its_places() {
    if no_face() {
        return;
    }
    let xdp = draw(&plain("اسم مقدم الطلب"), "").replace(r#"size="10pt""#, r#"size="10pt" fontHorizontalScale="80%""#);
    let l = lines(&xdp);
    assert!((l[0][0].face.h_scale - 0.8).abs() < 1e-9 && (right_end(&l[0]) - LEFT - WIDE).abs() < 0.01, "{l:?}");
    let (_, content, ..) = written(&xdp);
    assert!(content.contains("q 0.8 0 0 1 ") && !content.contains(" Tz"), "{content}");
}

/// The page count, put in when the pages are counted, keeps an Arabic line at the right edge when
/// it has more digits than the room left for it.
#[test]
fn a_page_count_keeps_an_arabic_line_at_the_right() {
    if no_face() {
        return;
    }
    let count = r##"<field name="count" id="count" presence="hidden" w="1in" h="0.2in"><ui><textEdit/></ui><event activity="ready" ref="$layout"><script contentType="application/x-javascript">this.rawValue = xfa.layout.pageCount();</script></event></field>"##;
    let footer = rich(
        r##"<p>عدد الصفحات <span xfa:embed="#count" xfa:embedType="uri" xfa:embedMode="raw" xmlns:xfa="http://www.xfa.org/schema/xfa-data/1.0/"/></p>"##,
    );
    let more = r#"<subform layout="tb"><breakBefore targetType="pageArea" startNew="1"/><draw w="1in" h="0.3in"><value><text>x</text></value></draw></subform>"#;
    for extra in [0, 11] {
        let xdp = draw(&footer, "")
            .replace("<draw name", &format!("{count}<draw name"))
            .replace("</subform>\n</template>", &format!("{}</subform></template>", more.repeat(extra)));
        let l = lines(&xdp);
        let digits = (extra + 1).to_string();
        let line = l.iter().find(|l| l.iter().any(|s| s.text.contains("عدد"))).unwrap();
        assert!(line.iter().any(|s| s.text.contains(&digits)), "{line:?}");
        assert!((right_end(line) - LEFT - WIDE).abs() < 0.01, "{extra}: ends at {}: {line:?}", right_end(line));
    }
}

/// A link over Arabic covers the words, not the space after them, which is at their left.
#[test]
fn a_link_in_arabic_covers_its_words() {
    if no_face() {
        return;
    }
    let xdp = draw(&rich(r#"<p>راجع <a href="https://example.com/">دليل الاستخدام </a>قبل البدء</p>"#), "");
    let line = lines(&xdp).swap_remove(0);
    let link = line.iter().find(|s| s.link.is_some()).unwrap();
    let words = link.face.width("دليل الاستخدام");
    let doc = written(&xdp).0;
    let annots = pages(&doc)[0].get(b"Annots").map(|a| doc.resolve(a)).unwrap();
    let annot = doc.resolve(&annots.as_array().unwrap()[0]);
    let r: Vec<f64> = doc.resolve(annot.as_dict().unwrap().get(b"Rect").unwrap()).as_array().unwrap().iter().filter_map(Object::as_f64).collect();
    let right = link.x + link.face.width(&link.text);
    assert!((r[2] - right).abs() < 0.05 && (r[2] - r[0] - words).abs() < 0.05, "{r:?}, not {words} wide up to {right}");
}

/// Arabic to the right of a check box stays beside the box, however much room the field has; to
/// its left, it ends at the box.
#[test]
fn an_arabic_caption_stays_beside_its_check_box() {
    if no_face() {
        return;
    }
    let laid_out = |placement: &str| {
        let xdp = format!(
            r#"<xdp:xdp xmlns:xdp="http://ns.adobe.com/xdp/"><template xmlns="http://www.xfa.org/schema/xfa-template/3.3/"><subform name="form" layout="tb">
<field name="ok" w="7in" h="0.3in"><ui><checkButton size="10pt"/></ui><caption placement="{placement}"><value><text>أوافق على الشروط</text></value><font typeface="Arial" size="10pt"/></caption></field>
</subform></template></xdp:xdp>"#
        );
        let items = layout_xml(&xdp).unwrap().pages.swap_remove(0).items;
        let text = items.iter().find_map(|i| if let Item::Text(s) = i { Some((s.x, s.x + s.face.width(&s.text))) } else { None }).unwrap();
        let check = items.iter().find_map(|i| if let Item::Widget(w) = i { Some((w.rect.x, w.rect.right())) } else { None }).unwrap();
        (text, check)
    };
    let (text, check) = laid_out("right");
    assert!((-0.01..12.0).contains(&(text.0 - check.1)), "right of the box: {text:?}, box {check:?}");
    let (text, check) = laid_out("left");
    assert!((-0.01..12.0).contains(&(check.0 - text.1)), "left of the box: {text:?}, box {check:?}");
}
