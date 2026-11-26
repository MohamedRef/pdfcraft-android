//! Predict the RGB illumination field used to normalize a photographed document.
use crate::scan_activation::probability;
use rten::{Model, NodeId, Value, ValueView};

#[path = "scan_illumination/strided.rs"]
mod strided;

struct PrefixLayer {
    weights: Vec<f32>,
    bias: Vec<f32>,
}

impl PrefixLayer {
    fn run(&self, input: &[f32], side: usize, channels: usize) -> Result<Vec<f32>, String> {
        let mut output = strided::strided_three_by_three(input, side, side, channels, &self.weights, &self.bias)
            .ok_or("Invalid illumination convolution shape")?;
        for value in &mut output {
            if *value < 0.0 {
                *value *= 0.2;
            }
        }
        Ok(output)
    }
}

const SIDE: usize = 480;
const VALUES: usize = SIDE * SIDE * 3;

pub struct IlluminationNetwork {
    model: Model,
    input: NodeId,
    prefix_end: NodeId,
    prefix: [PrefixLayer; 2],
    first: [NodeId; 4],
    second_inputs: [NodeId; 4],
    second: [NodeId; 5],
    third_inputs: [NodeId; 5],
    third: [NodeId; 2],
    fourth_inputs: [NodeId; 2],
    logits: NodeId,
}

impl IlluminationNetwork {
    pub fn load(onnx: Vec<u8>) -> Result<Self, String> {
        let model = Model::load(onnx).map_err(|err| err.to_string())?;
        let &[input] = model.input_ids() else { return Err("Expected a single illumination input".into()) };
        let node = |name: &str| model.node_id(name).map_err(|err| err.to_string());
        let first = [node("v8")?, node("v153")?, node("v155")?, node("v159")?];
        let second_inputs = [node("v8")?, node("v153")?, node("v155")?, node("v160")?];
        let second = [node("v8")?, node("v162")?, node("v306")?, node("v308")?, node("v312")?];
        let third_inputs = [node("v8")?, node("v162")?, node("v306")?, node("v308")?, node("v313")?];
        let third = [node("v417")?, node("v423")?];
        let fourth_inputs = [node("v417")?, node("v424")?];
        let logits = node("v482")?;
        let head = model.node_id("v483").map_err(|err| err.to_string())?;
        if model.output_ids() != [head] {
            return Err("Unexpected illumination prediction head".into());
        }
        let prefix_end = node("v4")?;
        let weights = [node("v1w")?, node("v1b")?, node("v3w")?, node("v3b")?];
        let [w1, b1, w2, b2] = model.run_n(vec![], weights, None).map_err(|e| e.to_string())?;
        let values = |v: Value, expected: usize| {
            if let Value::FloatTensor(t) = v {
                let data = t.into_data();
                if data.len() == expected {
                    return Ok(data);
                }
            }
            Err(String::from("Unexpected illumination prefix parameters"))
        };
        let prefix = [
            PrefixLayer { weights: values(w1, 8 * 3 * 9)?, bias: values(b1, 8)? },
            PrefixLayer { weights: values(w2, 16 * 8 * 9)?, bias: values(b2, 16)? },
        ];
        Ok(Self { model, input, prefix_end, prefix, first, second_inputs, second, third_inputs, third, fourth_inputs, logits })
    }

    /// Accept normalized planar RGB and return the three 480-square illumination planes.
    pub fn field(&self, rgb: &[f32]) -> Result<Vec<f32>, String> {
        let input = ValueView::from_shape([1, 3, SIDE, SIDE], rgb).map_err(|err| err.to_string())?;
        let first_conv = self.prefix[0].run(rgb, SIDE, 3)?;
        let second_conv = self.prefix[1].run(&first_conv, SIDE / 2, 8)?;
        let prefix = ValueView::from_shape([1, 16, SIDE / 4, SIDE / 4], &second_conv).map_err(|e| e.to_string())?;
        let [v8, v153, v155, v159] =
            self.model.run_n(vec![(self.input, input.into()), (self.prefix_end, prefix.into())], self.first, None).map_err(|err| err.to_string())?;
        let v160 = activate(v159)?;
        let [v8, v162, v306, v308, v312] = self
            .model
            .run_n(
                vec![
                    (self.second_inputs[0], v8.into()),
                    (self.second_inputs[1], v153.into()),
                    (self.second_inputs[2], v155.into()),
                    (self.second_inputs[3], v160.into()),
                ],
                self.second,
                None,
            )
            .map_err(|err| err.to_string())?;
        let v313 = activate(v312)?;
        let [v417, v423] = self
            .model
            .run_n(
                vec![
                    (self.third_inputs[0], v8.into()),
                    (self.third_inputs[1], v162.into()),
                    (self.third_inputs[2], v306.into()),
                    (self.third_inputs[3], v308.into()),
                    (self.third_inputs[4], v313.into()),
                ],
                self.third,
                None,
            )
            .map_err(|err| err.to_string())?;
        let v424 = activate(v423)?;
        let [v482] = self
            .model
            .run_n(vec![(self.fourth_inputs[0], v417.into()), (self.fourth_inputs[1], v424.into())], [self.logits], None)
            .map_err(|err| err.to_string())?;
        let output = activate(v482)?;
        let Value::FloatTensor(tensor) = output else { return Err("Expected an RGB illumination field".into()) };
        let values = tensor.into_data();
        if values.len() != VALUES {
            return Err("Unexpected illumination field size".into());
        }
        Ok(values)
    }
}

fn activate(value: Value) -> Result<Value, String> {
    let Value::FloatTensor(mut tensor) = value else { return Err("Expected a floating-point activation frontier".into()) };
    for value in tensor.iter_mut() {
        *value = probability(*value);
    }
    Ok(Value::FloatTensor(tensor))
}
