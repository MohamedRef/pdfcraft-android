//! Book mode (#303): one photo of an open book becomes two pages. The page outline the app
//! already has (found, or as the person left it) is cut along the book's gutter by
//! `pdfcraft_scan::book`; each half is then an ordinary page for `scan_process_page`.

use pdfcraft_scan::{Photo, book};

use crate::MobileError;

/// Source-normalized outer corners and binding for an Android Book review, on an upright thumbnail.
#[uniffi::export]
pub fn folio_book_leaves_rgb(rgb: Vec<u8>, width: u32, height: u32, look_for_gutter: bool) -> Vec<f32> {
    let Some(found) = book::detect_spread(&Photo { width, height, rgb }, look_for_gutter) else { return Vec::new() };
    [found.spread.left.to_shares(width, height), found.spread.right.to_shares(width, height)].concat()
}

/// A guarded mapping for the editor's Curved crop. Empty coordinates keep the planar crop.
#[derive(uniffi::Record)]
pub struct EditorCurveGrid {
    pub cols: u32,
    pub rows: u32,
    pub xy: Vec<f32>,
    pub reason: String,
}

#[uniffi::export]
pub fn folio_editor_curve_grid(rgb: Vec<u8>, width: u32, height: u32) -> EditorCurveGrid {
    match pdfcraft_scan::page::editor_curve_grid(pdfcraft_scan::Rgb { width, height, data: rgb }) {
        Ok(grid) => EditorCurveGrid { cols: grid.cols as u32, rows: grid.rows as u32, xy: grid.xy, reason: "straightened".into() },
        Err(reason) => EditorCurveGrid { cols: 0, rows: 0, xy: Vec::new(), reason: reason.into() },
    }
}

#[derive(uniffi::Record)]
pub struct BookLeafPixels {
    pub rgb: Vec<u8>,
    pub geometry: String,
    pub fingers_filled: u32,
}

/// Optical correction after the user's chosen leaf has been cropped.
#[uniffi::export]
pub fn folio_book_finish_rgb(rgb: Vec<u8>, width: u32, height: u32, flatten: bool, fingers: bool) -> Result<BookLeafPixels, MobileError> {
    let pixels = u64::from(width) * u64::from(height);
    if pixels == 0 || pixels > pdfcraft_scan::MAX_PHOTO_PIXELS || pixels * 3 != rgb.len() as u64 {
        return Err(MobileError::Command("invalid book leaf size".into()));
    }
    let leaf = pdfcraft_scan::Rgb { width, height, data: rgb };
    let (mut leaf, reason) = if flatten { pdfcraft_scan::page::straighten_leaf_checked(leaf) } else { (leaf, "disabled") };
    let filled = if fingers { pdfcraft_scan::defects::remove_fingers(&mut leaf).filled } else { 0 };
    Ok(BookLeafPixels { rgb: leaf.data, geometry: reason.into(), fingers_filled: filled })
}

