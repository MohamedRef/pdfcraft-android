//! Document classification for the learned colour filters.
use crate::camera_edges::border_input::linear_bgr;
use rten::{Model, Value, ValueView};

const SIDE: usize = 448;
const PLANE: usize = SIDE * SIDE;

/// Centre a bilinearly resized BGR image on the neutral grey input canvas.
/// Casting each scaled side to an integer deliberately truncates before centring.
pub fn prepare(rgba: &[u8], width: usize, height: usize, stride: usize) -> Option<Vec<f32>> {
    if width == 0 || height == 0 || stride < width.checked_mul(4)? || rgba.len() != height.checked_mul(stride)? {
        return None;
    }
    let factor = (SIDE as f32 / width as f32).min(SIDE as f32 / height as f32);
    let w = (factor * width as f32) as usize;
    let h = (factor * height as f32) as usize;
    if !(1..=SIDE).contains(&w) || !(1..=SIDE).contains(&h) {
        return None;
    }
    let left = (SIDE - w) / 2;
    let top = (SIDE - h) / 2;
    let mut tensor = vec![0.0; 3 * PLANE];
    let planes = linear_bgr(rgba, (width, height), stride, (w, h));
    for (channel, plane) in planes.iter().enumerate() {
        for (y, row) in plane.chunks_exact(w).enumerate() {
            let start = channel * PLANE + (top + y) * SIDE + left;
            for (out, &byte) in tensor[start..start + w].iter_mut().zip(row) {
                *out = (f32::from(byte) - 128.0) / 128.0;
            }
        }
    }
    Some(tensor)
}

/// Keep the first index on ties, as in the scanner's routing decision.
pub fn document_class(scores: &[f32; 9]) -> usize {
    let mut best = 0;
    for i in 1..scores.len() {
        if scores[i] > scores[best] {
            best = i;
        }
    }
    best
}

pub struct RadarNetwork(Model);

impl RadarNetwork {
    pub fn load(onnx: Vec<u8>) -> Result<Self, String> {
        let model = Model::load(onnx).map_err(|e| e.to_string())?;
        if model.input_ids().len() != 1 || model.output_ids().len() != 1 {
            return Err("Expected one classifier input and one score output".into());
        }
        Ok(Self(model))
    }

    pub fn scores(&self, input: &[f32]) -> Result<[f32; 9], String> {
        let input = ValueView::from_shape([1, 3, SIDE, SIDE], input).map_err(|e| e.to_string())?;
        let output = self.0.run_one(input.into(), None).map_err(|e| e.to_string())?;
        let Value::FloatTensor(scores) = output else { return Err("Expected floating-point classifier scores".into()) };
        scores.into_data().try_into().map_err(|_| "Expected nine document scores".into())
    }

    pub fn classify(&self, rgba: &[u8], width: usize, height: usize, stride: usize) -> Result<usize, String> {
        let input = prepare(rgba, width, height, stride).ok_or("Invalid classifier bitmap dimensions")?;
        self.scores(&input).map(|scores| document_class(&scores))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn padded_rows_and_neutral_letterbox() {
        let data = [16, 64, 224, 17, 16, 64, 224, 0, 99, 99, 99, 99];
        let tensor = prepare(&data, 2, 1, 12).unwrap();
        for (c, value) in [0.75, -0.5, -0.875].into_iter().enumerate() {
            let plane = &tensor[c * PLANE..][..PLANE];
            assert_eq!(plane[112 * SIDE - 1], 0.);
            assert_eq!(plane[112 * SIDE], value);
            assert_eq!(plane[336 * SIDE - 1], value);
            assert_eq!(plane[336 * SIDE], 0.);
        }
        assert!(prepare(&data, 3, 2, 12).is_none());
        assert!(prepare(&data, usize::MAX, 1, 12).is_none());
    }

    #[test]
    fn chooses_first_equal_class_score() {
        assert_eq!(document_class(&[0., 0.25, 0.25, 0., 0., 0., 0., 0., 0.]), 1);
    }
}
