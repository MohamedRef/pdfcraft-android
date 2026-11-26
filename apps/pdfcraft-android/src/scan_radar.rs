use crate::MobileError;
use pdfcraft_engine::scan_radar::RadarNetwork;
use std::sync::Arc;

#[derive(uniffi::Object)]
pub struct ScanRadarNetwork(RadarNetwork);

#[uniffi::export]
impl ScanRadarNetwork {
    #[uniffi::constructor]
    pub fn new(onnx: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        RadarNetwork::load(onnx).map(|model| Arc::new(Self(model))).map_err(MobileError::Command)
    }

    pub fn classify(&self, rgba: Vec<u8>, width: u32, height: u32, stride: u32) -> Result<i32, MobileError> {
        self.0.classify(&rgba, width as usize, height as usize, stride as usize).map(|id| id as i32).map_err(MobileError::Command)
    }
}
