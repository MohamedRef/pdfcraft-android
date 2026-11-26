use crate::MobileError;
use pdfcraft_engine::scan_image_network::{ImageNetwork, ImageStage};
use std::sync::Arc;

#[derive(uniffi::Object)]
pub struct ScanImageNetwork(ImageNetwork);

#[uniffi::export]
impl ScanImageNetwork {
    #[uniffi::constructor]
    pub fn new(graph: String, onnx: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        let stage = ImageStage::named(&graph).map_err(MobileError::Command)?;
        let network = ImageNetwork::load(stage, onnx).map_err(MobileError::Command)?;
        Ok(Arc::new(Self(network)))
    }

    pub fn infer(&self, input_le: Vec<u8>) -> Result<Vec<u8>, MobileError> {
        if input_le.len() != self.0.stage().input_len() * size_of::<f32>() {
            return Err(MobileError::Command("Unexpected scanner input size".into()));
        }
        let planes: Vec<f32> = input_le.as_chunks::<4>().0.iter().copied().map(f32::from_le_bytes).collect();
        drop(input_le);
        let output = self.0.infer(&planes).map_err(MobileError::Command)?;
        drop(planes);
        Ok(output.into_iter().flat_map(f32::to_le_bytes).collect())
    }
}
