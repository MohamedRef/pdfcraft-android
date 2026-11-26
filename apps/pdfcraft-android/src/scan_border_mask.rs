//! Android's packed-float transport for the shared page-border probability decoder.
use crate::MobileError;
use pdfcraft_engine::camera_edges::border_mask::decode_probabilities;

#[uniffi::export]
pub fn folio_border_mask(tensor_le: Vec<u8>, side: i32, width: i32, height: i32, channel: i32) -> Result<Vec<u8>, MobileError> {
    let words = tensor_le.as_chunks::<4>();
    if !words.1.is_empty() || side <= 0 || width <= 0 || height <= 0 || channel < 0 {
        return Err(MobileError::Command("invalid page-border mask or dimensions".into()));
    }
    decode_probabilities(words.0.iter().map(|word| f32::from_le_bytes(*word)), side as usize, width as usize, height as usize, channel as usize)
        .ok_or_else(|| MobileError::Command("expected two square page-border planes and a valid output image".into()))
}
