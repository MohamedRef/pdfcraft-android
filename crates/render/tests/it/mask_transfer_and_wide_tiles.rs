//! Contributor-original synthetic pages (#1329) for two shortcuts of the vendored hayro renderer,
//! each drawn beside a page that means the same and doesn't take the shortcut.
//!
//! Patch 109: a soft mask's transfer function (`/TR`) runs once for each of the 256 values a mask
//! holds, not once a pixel; the pixels are identical. Patch 110: a tiling pattern whose step is far wider than its tile, and
//! of which one tile shows, draws that tile and not the gap after it; an antialiased edge may round one level off.

use std::sync::Arc;

use pdfcraft_render::{PageRenderer, RenderConfig, RenderRequest, RequestKind};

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

/// The first page of the document `objects` make, at `scale`.
fn render(objects: &[String], scale: f32) -> Vec<u8> {
    let mut renderer = PageRenderer::new(Arc::new(pdf(objects)), RenderConfig::default());
    let page = renderer.render(RenderRequest { page: 0, kind: RequestKind::Pixels, tile: None, scale, tag: 0, preview: false });
    assert!(page.error.is_none(), "{:?}", page.error);
    assert!(page.warnings.is_empty(), "{:?}", page.warnings);
    page.rgba.to_vec()
}

fn distinct(rgba: &[u8], channel: usize) -> usize {
    let mut values: Vec<u8> = rgba.as_chunks::<4>().0.iter().map(|px| px[channel]).collect();
    values.sort_unstable();
    values.dedup();
    values.len()
}

/// Red on white through a luminosity mask of a 16 × 16 image with all 256 grays, darkest first or
/// last, whose values go through `transfer` if given.
fn masked(darkest_first: bool, transfer: Option<&str>) -> Vec<u8> {
    let hex: String = (0..=255u8).map(|v| format!("{:02x}", if darkest_first { v } else { 255 - v })).collect();
    let tr = if transfer.is_some() { "/TR 8 0 R" } else { "" };
    render(
        &[
            "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_string(),
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 64 64] /Contents 4 0 R /Resources << /ExtGState << /M 5 0 R >> >> >>".to_string(),
            stream("", "/M gs 1 0 0 rg 0 0 64 64 re f"),
            format!("<< /Type /ExtGState /SMask << /Type /Mask /S /Luminosity /G 6 0 R {tr} >> >>"),
            stream(
                "/Type /XObject /Subtype /Form /BBox [0 0 64 64] /Group << /S /Transparency /CS /DeviceGray >> /Resources << /XObject << /Im 7 0 R >> >>",
                "q 64 0 0 64 0 0 cm /Im Do Q",
            ),
            stream(
                "/Type /XObject /Subtype /Image /Width 16 /Height 16 /ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /ASCIIHexDecode",
                &format!("{hex}>"),
            ),
            stream("/FunctionType 4 /Domain [0 1] /Range [0 1]", transfer.unwrap_or("{ }")),
        ],
        1.0,
    )
}

#[test]
fn a_mask_transfer_function_maps_every_value() {
    let plain = masked(true, None);
    assert!(distinct(&plain, 1) > 200, "the mask shows its shades");
    assert!(masked(true, Some("{ }")) == plain, "a function that changes nothing");
    let turned = masked(true, Some("{ 1 exch sub }"));
    assert!(turned != plain);
    assert!(turned == masked(false, None), "1 - x is the mask of the negative image");
}

/// A shape painted with a coloured tiling pattern: a 40 × 30 tile, `step` apart.
fn tiled(step: u32, scale: f32) -> Vec<u8> {
    render(
        &[
            "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_string(),
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Contents 4 0 R /Resources << /Pattern << /P 5 0 R >> >> >>".to_string(),
            stream("", "/Pattern cs /P scn 5 5 80 70 re f"),
            stream(
                &format!("/Type /Pattern /PatternType 1 /PaintType 1 /TilingType 1 /BBox [0 0 40 30] /XStep {step} /YStep {step} /Matrix [1 0 0 1 20 20] /Resources << >>"),
                "0 0.5 1 rg 0 0 40 30 re f 1 0 0 rg 5 5 m 35 5 l 20 25 l f",
            ),
        ],
        scale,
    )
}

#[test]
fn a_tile_with_a_wide_gap_after_it_draws_as_one_with_a_narrow_gap() {
    for scale in [1.0, 1.5, 2.0] {
        // 90 and 2,876 both show one tile here; only the second makes a cell of over a million
        // pixels, mostly gap.
        let narrow = tiled(90, scale);
        assert!(distinct(&narrow, 0) >= 3, "the page shows its paper and both inks");
        let wide = tiled(2876, scale);
        assert_eq!(narrow.len(), wide.len());
        let furthest = narrow.iter().zip(&wide).map(|(a, b)| a.abs_diff(*b)).max();
        assert!(furthest <= Some(1), "scale {scale}: {furthest:?} levels apart");
    }
}
