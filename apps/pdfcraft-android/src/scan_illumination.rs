use crate::MobileError;
use pdfcraft_engine::scan_illumination::IlluminationNetwork;
use std::sync::Arc;

#[derive(uniffi::Object)]
pub struct ScanIlluminationNetwork(IlluminationNetwork);

#[uniffi::export]
impl ScanIlluminationNetwork {
    #[uniffi::constructor]
    pub fn new(onnx: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        IlluminationNetwork::load(onnx).map(|network| Arc::new(Self(network))).map_err(MobileError::Command)
    }

    /// Flat little-endian RGB f32 planes keep the Android transfer contiguous.
    pub fn field(&self, input_le: Vec<u8>) -> Result<Vec<u8>, MobileError> {
        if input_le.len() != 3 * 480 * 480 * 4 {
            return Err(MobileError::Command("Expected three 480-square float planes".into()));
        }
        let values: Vec<f32> = input_le.as_chunks::<4>().0.iter().copied().map(f32::from_le_bytes).collect();
        self.0.field(&values).map(|rgb| rgb.into_iter().flat_map(f32::to_le_bytes).collect()).map_err(MobileError::Command)
    }
}
