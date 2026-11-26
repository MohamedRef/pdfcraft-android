//! Bitmap bytes and tensor bytes cross UniFFI in bulk. MNN consumes the resulting
//! 240×240 BGR float planes in the Android comparison build.
use pdfcraft_engine::camera_edges::border_input::{BorderInputMode, prepare};

#[uniffi::export]
pub fn scan_border_input(rgba: Vec<u8>, width: i32, height: i32, stride: i32, work_width: i32, work_height: i32, mode: i32) -> Vec<u8> {
    let mode = match mode {
        0 => BorderInputMode::Import,
        1 => BorderInputMode::Book,
        2 => BorderInputMode::Preview,
        _ => return Vec::new(),
    };
    let Some(tensor) = prepare(&rgba, (width as usize, height as usize), stride as usize, (work_width as usize, work_height as usize), mode) else {
        return Vec::new();
    };
    tensor.into_iter().flat_map(f32::to_le_bytes).collect()
}
