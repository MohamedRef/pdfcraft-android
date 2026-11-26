//! Decode a learned border confidence map for Android in a single native call.
use pdfcraft_engine::camera_edges::border_decode;

#[uniffi::export]
pub fn folio_decode_border(mask: Vec<u8>, width: i32, height: i32, book: bool) -> Vec<f32> {
    let (Ok(w), Ok(h)) = (usize::try_from(width), usize::try_from(height)) else { return Vec::new() };
    if book {
        border_decode::book_gutter(&mask, w, h).map_or_else(Vec::new, |p| p.to_vec())
    } else {
        border_decode::corners(&mask, w, h).map_or_else(Vec::new, |p| p.to_vec())
    }
}
