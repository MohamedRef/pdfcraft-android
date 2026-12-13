//! Book mode (#303): one photo of an open book becomes two pages. The page outline the app
//! already has (found, or as the person left it) is cut along the book's gutter by
//! `pdfcraft_scan::book`; each half is then an ordinary page for `scan_process_page`.

use pdfcraft_scan::{Photo, book};

use crate::MobileError;

/// Source-normalized outer corners and binding for an Android Book review, on an upright thumbnail.
#[uniffi::export]
pub fn scan_book_leaves_rgb(rgb: Vec<u8>, width: u32, height: u32, look_for_gutter: bool) -> Vec<f32> {
    let Some(found) = book::detect_spread(&Photo { width, height, rgb }, look_for_gutter) else { return Vec::new() };
    [found.spread.left.to_shares(width, height), found.spread.right.to_shares(width, height)].concat()
}

/// Initial guides shown for review. An empty pair leaves the centred guides in place.
#[derive(uniffi::Record)]
pub struct BookGuides {
    pub corners: Vec<f32>,
    pub moved_from_print: bool,
}

#[uniffi::export]
pub fn scan_book_guides_rgb(rgb: Vec<u8>, width: u32, height: u32, look_for_gutter: bool, avoid_print: bool) -> BookGuides {
    match book::review_spread(&Photo { width, height, rgb }, look_for_gutter, avoid_print) {
        Some((spread, moved_from_print)) => BookGuides {
            corners: [spread.left.to_shares(width, height), spread.right.to_shares(width, height)].concat(),
            moved_from_print,
        },
        None => BookGuides { corners: Vec::new(), moved_from_print: false },
    }
}

/// A guarded mapping for the editor's Curved crop. Empty coordinates keep the planar crop.
#[derive(uniffi::Record)]
pub struct EditorCurveGrid {
    pub cols: u32,
    pub rows: u32,
    pub xy: Vec<f32>,
    pub reason: String,
}

/// The Curved crop's grid from PdfCraft's page route ([`pdfcraft_scan::page::editor_page_grid`])
/// for a single page or, with `book_leaf`, one leaf of an open book. `rgb` is the photo (a copy
/// 2560 pixels long is enough: the route draws the page at most 2048 long) and `corners` the
/// crop's corners in its pixels in ClassicRectifier's order (top right, top left, bottom left,
/// bottom right: x, y each). The grid
/// is in shares of the planar crop (0, 0 its top left, 1, 1 its bottom right; a little past them
/// where the page reaches beyond its corners). Empty coordinates keep the planar crop, with the
/// reason (`flat`: nothing changed it). Otherwise the reason names the steps taken, joined by `+`:
/// `network` (else `planar`), `again`, `lines`, `rules` or `level` (turned level by printed rules
/// or by the text), `trim`.
#[uniffi::export]
pub fn scan_editor_page_grid(rgb: Vec<u8>, width: u32, height: u32, corners: Vec<f32>, book_leaf: bool) -> EditorCurveGrid {
    let refused = |reason: &str| EditorCurveGrid { cols: 0, rows: 0, xy: Vec::new(), reason: reason.into() };
    let pixels = u64::from(width) * u64::from(height);
    if pixels == 0 || pixels > pdfcraft_scan::MAX_PHOTO_PIXELS || pixels * 3 != rgb.len() as u64 || corners.len() != 8 {
        return refused("unsupported_photo");
    }
    if corners.iter().any(|v| !v.is_finite()) {
        return refused("unsupported_corners");
    }
    let at = |i: usize| [f64::from(corners[2 * i]), f64::from(corners[2 * i + 1])];
    // ClassicRectifier's top left is its second corner, its top right the first
    let quad = pdfcraft_scan::Quad([at(1), at(0), at(3), at(2)]);
    let photo = pdfcraft_scan::Photo { width, height, rgb };
    match pdfcraft_scan::page::editor_page_grid(&photo, &quad, book_leaf) {
        Ok((grid, route)) => EditorCurveGrid { cols: grid.cols as u32, rows: grid.rows as u32, xy: grid.xy, reason: route_name(route) },
        Err(reason) => refused(reason),
    }
}

/// The steps of `route`, as [`scan_editor_page_grid`] reports them.
fn route_name(route: pdfcraft_scan::page::PageRoute) -> String {
    let mut steps = vec![if route.network { "network" } else { "planar" }];
    if route.second_look {
        steps.push("again");
    }
    if route.lines {
        steps.push("lines");
    }
    if route.turned {
        steps.push(if route.rules { "rules" } else { "level" });
    }
    if route.trimmed {
        steps.push("trim");
    }
    steps.join("+")
}

#[derive(uniffi::Record)]
pub struct BookLeafPixels {
    pub rgb: Vec<u8>,
    pub fingers_filled: u32,
    pub protected_regions: u32,
}

/// Fingers holding the book taken out of a leaf already cut and straightened.
#[uniffi::export]
pub fn scan_book_finish_rgb(rgb: Vec<u8>, width: u32, height: u32, protect_print: bool) -> Result<BookLeafPixels, MobileError> {
    let pixels = u64::from(width) * u64::from(height);
    if pixels == 0 || pixels > pdfcraft_scan::MAX_PHOTO_PIXELS || pixels * 3 != rgb.len() as u64 {
        return Err(MobileError::Command("invalid book leaf size".into()));
    }
    let mut leaf = pdfcraft_scan::Rgb { width, height, data: rgb };
    let result = pdfcraft_scan::defects::remove_book_fingers(&mut leaf, protect_print);
    Ok(BookLeafPixels { rgb: leaf.data, fingers_filled: result.filled, protected_regions: result.protected })
}

#[cfg(test)]
mod tests {
    use super::*;
    use pdfcraft_scan::page::PageRoute;

    #[test]
    fn book_guides_require_a_detected_spread_and_keep_the_original_with_the_guard_off() {
        let invalid = scan_book_guides_rgb(Vec::new(), 600, 400, true, true);
        assert!(invalid.corners.is_empty() && !invalid.moved_from_print);
        let mut pixels = vec![222; 480 * 320 * 3];
        for line in pixels.chunks_exact_mut(480 * 3) {
            line[222 * 3..240 * 3].fill(90);
        }
        for search in [true, false] {
            let previous = scan_book_leaves_rgb(pixels.clone(), 480, 320, search);
            if search {
                assert_eq!(previous.len(), 16);
            }
            let original = scan_book_guides_rgb(pixels.clone(), 480, 320, search, false);
            assert_eq!(original.corners, previous);
            assert!(!original.moved_from_print);
            let guarded = scan_book_guides_rgb(pixels.clone(), 480, 320, search, true);
            assert_eq!(guarded.corners, previous);
            assert!(!guarded.moved_from_print);
        }
    }

    #[test]
    fn book_ink_guard_reports_retained_regions_and_rejects_bad_lengths() {
        let mut data = vec![208; 400 * 400 * 3];
        for y in 0..62 {
            for x in (132..136).chain(144..148) {
                let i = (y * 400 + x) * 3;
                data[i..i + 3].copy_from_slice(&[183, 117, 127]);
            }
        }
        let guarded = scan_book_finish_rgb(data.clone(), 400, 400, true).unwrap();
        assert_eq!((guarded.fingers_filled, guarded.protected_regions), (0, 1));
        assert_eq!(guarded.rgb, data);
        let previous = scan_book_finish_rgb(data.clone(), 400, 400, false).unwrap();
        assert_eq!((previous.fingers_filled, previous.protected_regions), (1, 0));
        assert_ne!(previous.rgb, data);
        assert!(scan_book_finish_rgb(data, 400, 401, true).is_err());
    }

    #[test]
    fn the_page_grid_refuses_bad_input_and_names_its_steps() {
        assert_eq!(scan_editor_page_grid(vec![0; 12], 2, 2, vec![0.0; 6], false).reason, "unsupported_photo");
        assert_eq!(scan_editor_page_grid(vec![0; 11], 2, 2, vec![0.0; 8], false).reason, "unsupported_photo");
        let refused = scan_editor_page_grid(vec![0; 12], 2, 2, vec![f32::NAN; 8], true);
        assert_eq!((refused.reason.as_str(), refused.xy.len()), ("unsupported_corners", 0));
        let all = PageRoute { network: true, second_look: true, lines: true, turned: true, rules: true, trimmed: true };
        assert_eq!(route_name(all), "network+again+lines+rules+trim");
        assert_eq!(route_name(PageRoute { lines: true, turned: true, ..PageRoute::default() }), "planar+lines+level");
        // printed rules found but the page not turned: nothing to name
        assert_eq!(route_name(PageRoute { network: true, rules: true, ..PageRoute::default() }), "network");
    }
}
