//! Per-preview sheet texture tracking for partially visible documents.
use pdfcraft_engine::camera_edges::page_appearance::PageAppearance;
use std::sync::{Arc, Mutex, PoisonError};

#[derive(uniffi::Record)]
pub struct ScanPageAppearanceResult {
    pub corners: Vec<f32>,
    pub capture_evidence: bool,
}

#[derive(Default, uniffi::Object)]
pub struct ScanPageAppearance(Mutex<PageAppearance>);

#[uniffi::export]
impl ScanPageAppearance {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn observe(&self, rgb: Vec<u8>, width: i32, height: i32, proposal: Vec<f32>) -> ScanPageAppearanceResult {
        let observation =
            self.0.lock().unwrap_or_else(PoisonError::into_inner).observe(&rgb, width as usize, height as usize, proposal.try_into().ok());
        observation.map_or_else(
            || ScanPageAppearanceResult { corners: Vec::new(), capture_evidence: false },
            |r| ScanPageAppearanceResult { corners: r.corners.to_vec(), capture_evidence: r.capture_evidence },
        )
    }
}
