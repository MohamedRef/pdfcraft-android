//! Execute a locally supplied, converted 240-pixel page-border model on the Rust CPU backend.
use super::{
    border_input::{self, BorderInputMode},
    border_mask,
};
use crate::scan_activation::probability as border_probability;
use rten::{Model, NodeId, Value, ValueView};

const SIDE: usize = 240;

pub struct BorderNetwork {
    model: Model,
    input: NodeId,
    logits: NodeId,
}

impl BorderNetwork {
    pub fn load(onnx: Vec<u8>) -> Result<Self, String> {
        let model = Model::load(onnx).map_err(|error| error.to_string())?;
        let &[input] = model.input_ids() else { return Err("expected one page-border input".into()) };
        // In the fixed local conversion, v448 is the bilinear-resized logit tensor and
        // v449 is its sigmoid. Preserve the trained weights and the ONNX file itself.
        let logits = model.node_id("v448").map_err(|error| error.to_string())?;
        let head = model.node_id("v449").map_err(|error| error.to_string())?;
        if model.output_ids() != [head] {
            return Err("unexpected page-border prediction head".into());
        }
        Ok(Self { model, input, logits })
    }

    /// Returns NCHW outside-border and book-gutter probabilities in the original order.
    pub fn forward(&self, input: &[f32]) -> Result<Vec<f32>, String> {
        let input = ValueView::from_shape([1, 3, SIDE, SIDE], input).map_err(|error| error.to_string())?;
        let [output] = self.model.run_n(vec![(self.input, input.into())], [self.logits], None).map_err(|error| error.to_string())?;
        let Value::FloatTensor(tensor) = output else {
            return Err("page-border head must contain float logits".into());
        };
        let mut data = tensor.into_data();
        if data.len() != 2 * SIDE * SIDE {
            return Err("unexpected page-border output size".into());
        }
        for value in &mut data {
            *value = border_probability(*value);
        }
        Ok(data)
    }

    /// Keep the two large float tensors inside the engine; only the final mask crosses the bridge.
    pub fn mask(
        &self,
        rgba: &[u8],
        source: (usize, usize),
        stride: usize,
        work: (usize, usize),
        mode: BorderInputMode,
    ) -> Result<Option<Vec<u8>>, String> {
        self.mask_plane(rgba, source, stride, work, mode, usize::from(matches!(mode, BorderInputMode::Book)))
    }

    /// Book spread detection uses book preprocessing but reads the outside border plane.
    pub fn book_outer_mask(&self, rgba: &[u8], source: (usize, usize), stride: usize, work: (usize, usize)) -> Result<Option<Vec<u8>>, String> {
        self.mask_plane(rgba, source, stride, work, BorderInputMode::Book, 0)
    }

    fn mask_plane(
        &self,
        rgba: &[u8],
        source: (usize, usize),
        stride: usize,
        work: (usize, usize),
        mode: BorderInputMode,
        channel: usize,
    ) -> Result<Option<Vec<u8>>, String> {
        let Some(input) = border_input::prepare(rgba, source, stride, work, mode) else {
            return Ok(None);
        };
        let planes = self.forward(&input)?;
        border_mask::decode_probabilities(planes.into_iter(), SIDE, work.0, work.1, channel)
            .map(Some)
            .ok_or_else(|| "invalid page-border working dimensions".into())
    }
    /// Ordinary modes return four corners in working pixels. Book mode returns its gutter description.
    pub fn geometry(
        &self,
        rgba: &[u8],
        source: (usize, usize),
        stride: usize,
        work: (usize, usize),
        mode: BorderInputMode,
    ) -> Result<Option<Vec<f32>>, String> {
        let Some(mask) = self.mask(rgba, source, stride, work, mode)? else {
            return Ok(None);
        };
        Ok(match mode {
            BorderInputMode::Book => super::border_decode::book_gutter(&mask, work.0, work.1).map(Vec::from),
            BorderInputMode::Preview | BorderInputMode::Import => super::border_decode::corners(&mask, work.0, work.1).map(Vec::from),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::border_probability;

    #[test]
    fn terminal_sigmoid_matches_arm64_reference_at_quantization_boundaries() {
        // For the page-093 logit near ln(4), the original ARM64 head crosses 204/255.
        assert_eq!((border_probability(1.3861146) * 255.0) as u8, 204);
        assert_eq!(border_probability(1.0).to_bits(), 0x3f3b_26ac);
        assert_eq!(border_probability(-1.0).to_bits(), 0x3e89_b2b7);
        assert_eq!(border_probability(0.0), 0.5);
        assert_eq!(border_probability(-0.0), 0.5);
        assert_eq!(border_probability(f32::NEG_INFINITY).to_bits(), 0x00b3_36a2);
        assert_eq!(border_probability(f32::INFINITY), 1.0);
        assert!(border_probability(f32::NAN).is_nan());
    }
}
