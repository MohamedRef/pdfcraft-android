use crate::MobileError;
use pdfcraft_engine::camera_edges::{border_input::BorderInputMode, border_network::BorderNetwork};
use std::sync::Arc;

#[derive(uniffi::Object)]
pub struct ScanBorderNetwork(BorderNetwork);

#[uniffi::export]
impl ScanBorderNetwork {
    #[uniffi::constructor]
    pub fn new(onnx: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        BorderNetwork::load(onnx).map(|model| Arc::new(Self(model))).map_err(MobileError::Command)
    }

    pub fn book_outer_mask(
        &self,
        rgba: Vec<u8>,
        width: u32,
        height: u32,
        stride: u32,
        work_width: u32,
        work_height: u32,
    ) -> Result<Vec<u8>, MobileError> {
        self.0
            .book_outer_mask(&rgba, (width as usize, height as usize), stride as usize, (work_width as usize, work_height as usize))
            .map(Option::unwrap_or_default)
            .map_err(MobileError::Command)
    }

    pub fn geometry(
        &self,
        rgba: Vec<u8>,
        width: u32,
        height: u32,
        stride: u32,
        work_width: u32,
        work_height: u32,
        mode: i32,
    ) -> Result<Vec<f32>, MobileError> {
        let mode = match mode {
            0 => BorderInputMode::Import,
            1 => BorderInputMode::Book,
            2 => BorderInputMode::Preview,
            _ => return Err(MobileError::Command("unknown page-border mode".into())),
        };
        self.0
            .geometry(&rgba, (width as usize, height as usize), stride as usize, (work_width as usize, work_height as usize), mode)
            .map(Option::unwrap_or_default)
            .map_err(MobileError::Command)
    }
}
