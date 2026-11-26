//! Float-plane enhancement and page displacement fields used by the document scanner.
use rten::{Model, Value, ValueView};
use rten_tensor::Layout;

#[derive(Clone, Copy)]
pub struct ImageStage {
    side: usize,
    output_channels: usize,
}

impl ImageStage {
    pub fn named(name: &str) -> Result<Self, String> {
        let (side, output_channels) = match name {
            "coarse" => (360, 3),
            "fine" | "legacy" => (1024, 3),
            "dewarp" => (360, 2),
            "page-dewarp-false" | "page-dewarp-true" => (240, 2),
            _ => return Err(format!("Unknown scanner image network {name}")),
        };
        Ok(Self { side, output_channels })
    }

    pub fn input_len(self) -> usize {
        3 * self.side * self.side
    }
}

pub struct ImageNetwork {
    model: Model,
    stage: ImageStage,
}

impl ImageNetwork {
    pub fn load(stage: ImageStage, bytes: Vec<u8>) -> Result<Self, String> {
        let model = Model::load(bytes).map_err(|error| error.to_string())?;
        if model.input_ids().len() != 1 || model.output_ids().len() != 1 {
            return Err("Expected a single scanner image network input and output".into());
        }
        Ok(Self { model, stage })
    }

    pub fn stage(&self) -> ImageStage {
        self.stage
    }

    /// Input channel order and scaling follow each original graph's capture path.
    pub fn infer(&self, planes: &[f32]) -> Result<Vec<f32>, String> {
        let side = self.stage.side;
        let input = ValueView::from_shape([1, 3, side, side], planes).map_err(|error| error.to_string())?;
        let output = self.model.run_one(input.into(), None).map_err(|error| error.to_string())?;
        let Value::FloatTensor(tensor) = output else {
            return Err("Expected planar f32 scanner output".into());
        };
        if tensor.shape() != [1, self.stage.output_channels, side, side] {
            return Err(format!("Unexpected scanner output shape {:?}", tensor.shape()));
        }
        let data = tensor.into_data();
        if data.iter().any(|value| !value.is_finite()) {
            return Err("Non-finite scanner output".into());
        }
        Ok(data)
    }
}
