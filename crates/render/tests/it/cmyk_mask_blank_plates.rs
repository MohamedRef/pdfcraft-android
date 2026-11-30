//! Contributor-original synthetic pages (#236): a luminosity soft mask whose group is
//! `/DeviceCMYK` is drawn one process plate at a time (vendored hayro patch "CMYK masks"). A
//! plate the group puts no ink on, over a white backdrop film, stays white, so the renderer
//! skips it (vendored hayro-interpret patch 107). These are differential tests: each mask is
//! drawn once as is, where blank plates are skipped, and once with an invisible Type 3 glyph
//! added to the group, which the check can't see through, so all four plates are drawn as
//! before. The pixels must be identical.

use std::sync::Arc;

use pdfcraft_render::{PageRenderer, RenderConfig, RenderRequest, RequestKind};

/// Text in a Type 3 font whose only glyph paints nothing.
const EMPTY_GLYPH: &str = "BT /T3 12 Tf 10 10 Td (A) Tj ET";

fn pdf(objects: &[String]) -> Vec<u8> {
    let mut out = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, body) in objects.iter().enumerate() {
        offsets.push(out.len());
        out.extend_from_slice(format!("{} 0 obj\n{body}\nendobj\n", i + 1).as_bytes());
    }
    let xref = out.len();
    out.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).as_bytes());
    for offset in offsets {
        out.extend_from_slice(format!("{offset:010} 00000 n \n").as_bytes());
    }
    out.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objects.len() + 1).as_bytes());
    out
}

fn stream(dict: &str, content: &str) -> String {
    format!("<< {dict} /Length {} >>\nstream\n{content}\nendstream", content.len())
}

/// A 16 × 16 image in `space` with `components` samples per pixel, as hex: a diagonal ramp, so
/// the mask has every shade from black to white.
fn ramp(space: &str, components: usize, sample: impl Fn(u8) -> Vec<u8>) -> String {
    let mut hex = String::new();
    for y in 0..16u8 {
        for x in 0..16u8 {
            let value = (u16::from(x) + u16::from(y)) * 255 / 30;
            for byte in sample(u8::try_from(value).unwrap()) {
                hex.push_str(&format!("{byte:02x}"));
            }
        }
    }
    assert_eq!(hex.len(), 16 * 16 * components * 2);
    hex.push('>');
    stream(&format!("/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace {space} /BitsPerComponent 8 /Filter /ASCIIHexDecode"), &hex)
}

/// Red over a grey backdrop under a luminosity mask whose `/DeviceCMYK` group draws `group`
/// (which may show the image `/Im` and use the font `/T3`), with the mask's `/BC` if given.
fn render(group: &str, image: &str, bc: Option<&str>) -> Vec<u8> {
    let bc = bc.map(|bc| format!("/BC {bc}")).unwrap_or_default();
    let objects = [
        "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_string(),
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Contents 4 0 R /Resources << /ExtGState << /M 5 0 R >> >> >>".to_string(),
        stream("", "0.5 g 0 0 100 100 re f /M gs 1 0 0 rg 0 0 100 100 re f"),
        format!("<< /Type /ExtGState /SMask << /Type /Mask /S /Luminosity /G 6 0 R {bc} >> >>"),
        stream(
            "/Type /XObject /Subtype /Form /BBox [0 0 100 100] /Group << /S /Transparency /CS /DeviceCMYK >> \
             /Resources << /XObject << /Im 7 0 R >> /Font << /T3 8 0 R >> >>",
            group,
        ),
        image.to_string(),
        "<< /Type /Font /Subtype /Type3 /FontBBox [0 0 1000 1000] /FontMatrix [0.001 0 0 0.001 0 0] \
         /CharProcs << /A 9 0 R >> /Encoding << /Type /Encoding /Differences [65 /A] >> \
         /FirstChar 65 /LastChar 65 /Widths [1000] >>"
            .to_string(),
        stream("", "1000 0 0 0 1000 1000 d1"),
    ];
    let mut renderer = PageRenderer::new(Arc::new(pdf(&objects)), RenderConfig::default());
    let page = renderer.render(RenderRequest { page: 0, kind: RequestKind::Pixels, tile: None, scale: 1.0, tag: 0, preview: false });
    assert!(page.error.is_none(), "{group}: {:?}", page.error);
    assert!(page.warnings.is_empty(), "{group}: {:?}", page.warnings);
    page.rgba.to_vec()
}

/// The mask drawn with blank plates skipped equals the mask drawn with all four plates.
fn assert_same_as_every_plate(group: &str, image: &str, bc: Option<&str>) -> Vec<u8> {
    let skipping = render(group, image, bc);
    let every_plate = render(&format!("{group} {EMPTY_GLYPH}"), image, bc);
    assert!(skipping == every_plate, "`{group}` /BC {bc:?}: pixels differ when blank plates are skipped");
    skipping
}

fn distinct_reds(rgba: &[u8]) -> usize {
    let mut reds: Vec<u8> = rgba.chunks_exact(4).map(|px| px[0]).collect();
    reds.sort_unstable();
    reds.dedup();
    reds.len()
}

fn gray_ramp() -> String {
    ramp("/DeviceGray", 1, |v| vec![v])
}

#[test]
fn a_gray_image_mask_matches_drawing_every_plate() {
    let rgba = assert_same_as_every_plate("q 100 0 0 100 0 0 cm /Im Do Q", &gray_ramp(), None);
    assert!(distinct_reds(&rgba) > 20, "the ramp shows as many shades of the mask");
    // A white backdrop leaves the cyan, magenta and yellow films white too.
    assert_same_as_every_plate("q 80 0 0 80 10 10 cm /Im Do Q", &gray_ramp(), Some("[0 0 0 0]"));
}

#[test]
fn an_indexed_gray_image_mask_matches_drawing_every_plate() {
    let palette = "<".to_string() + &(0..=255u8).rev().map(|v| format!("{v:02x}")).collect::<String>() + ">";
    let image = ramp(&format!("[/Indexed /DeviceGray 255 {palette}]"), 1, |v| vec![v]);
    let rgba = assert_same_as_every_plate("q 100 0 0 100 0 0 cm /Im Do Q", &image, None);
    assert!(distinct_reds(&rgba) > 20);
}

#[test]
fn gray_and_black_ink_fills_match_drawing_every_plate() {
    for group in ["0.3 g 0 0 50 100 re f", "0 0 0 0.6 k 20 20 60 60 re f", "0 0 0 1 K 8 w 10 10 m 90 90 l S", "0.5 g 10 10 80 80 re f 0.2 g 30 30 40 40 re f"] {
        assert_same_as_every_plate(group, &gray_ramp(), None);
    }
}

#[test]
fn masks_that_ink_other_plates_match_drawing_every_plate() {
    // The plates these ink are drawn either way; the result must not change.
    for (group, bc) in [
        ("1 0 0 0 k 0 0 50 100 re f", None),
        ("0 0 0 1 k 0 0 50 100 re f", Some("[1 0 0 0]")),
        ("q 100 0 0 100 0 0 cm /Im Do Q", None),
    ] {
        let image = ramp("/DeviceRGB", 3, |v| vec![v, 255 - v, v / 2]);
        assert_same_as_every_plate(group, &image, bc);
    }
}
