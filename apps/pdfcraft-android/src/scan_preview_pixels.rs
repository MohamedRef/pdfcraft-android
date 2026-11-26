use pdfcraft_engine::camera_edges::preview_pixels::decode_nv21;

/// Tightly packed sensor NV21 in; native-order RGBA8888 and optional row padding out.
/// Empty means the supplied dimensions/length are invalid or the output is too large.
#[uniffi::export]
pub fn scan_decode_nv21(data: Vec<u8>, width: i32, height: i32, stride: i32) -> Vec<u8> {
    decode_nv21(&data, width as usize, height as usize, stride as usize).unwrap_or_default()
}
