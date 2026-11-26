use crate::MobileError;
use pdfcraft_engine::scan_book_network::{BookNetwork, BookStage, decode_turn};
use std::sync::Arc;

#[derive(Clone, Copy, uniffi::Enum)]
pub enum ScanBookStage {
    Turn,
    CurveOutline,
}

impl From<ScanBookStage> for BookStage {
    fn from(stage: ScanBookStage) -> Self {
        match stage {
            ScanBookStage::Turn => Self::Turn,
            ScanBookStage::CurveOutline => Self::CurveOutline,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ScanBookTurnObservation {
    pub bounds: Vec<i32>,
    pub ready: bool,
    pub turning: bool,
}

#[derive(uniffi::Object)]
pub struct ScanBookNetwork {
    kind: ScanBookStage,
    network: BookNetwork,
}

#[uniffi::export]
impl ScanBookNetwork {
    #[uniffi::constructor]
    pub fn new(stage: ScanBookStage, onnx: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        let network = BookNetwork::load(stage.into(), onnx).map_err(MobileError::Command)?;
        Ok(Arc::new(Self { kind: stage, network }))
    }

    /// Planar RGB f32 little-endian. Successful inference may produce no book observation.
    pub fn observe_turn(&self, input_le: Vec<u8>, width: i32, height: i32) -> Result<Option<ScanBookTurnObservation>, MobileError> {
        if !matches!(self.kind, ScanBookStage::Turn) || width <= 0 || height <= 0 {
            return Err(MobileError::Command("Expected a turn model and positive frame dimensions".into()));
        }
        let data = self.infer(input_le)?;
        Ok(decode_turn(&data, width, height).map(|observation| ScanBookTurnObservation {
            bounds: observation.bounds.to_vec(),
            ready: observation.ready,
            turning: observation.turning,
        }))
    }

    /// Planar BGR f32 little-endian in, 240×240 outline probabilities in the same encoding out.
    pub fn curve_outline(&self, input_le: Vec<u8>) -> Result<Vec<u8>, MobileError> {
        if !matches!(self.kind, ScanBookStage::CurveOutline) {
            return Err(MobileError::Command("Expected a curved outline model".into()));
        }
        self.infer(input_le).map(|values| values.into_iter().flat_map(f32::to_le_bytes).collect())
    }
}

impl ScanBookNetwork {
    fn infer(&self, input_le: Vec<u8>) -> Result<Vec<f32>, MobileError> {
        let side = BookStage::from(self.kind).side();
        if input_le.len() != 3 * side * side * size_of::<f32>() {
            return Err(MobileError::Command(format!("Expected three {side}-square float planes")));
        }
        let values: Vec<f32> = input_le.as_chunks::<4>().0.iter().copied().map(f32::from_le_bytes).collect();
        self.network.infer(&values).map_err(MobileError::Command)
    }
}
