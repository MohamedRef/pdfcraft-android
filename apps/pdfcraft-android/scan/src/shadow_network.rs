//! FP32 inference for the optional sequential 35-node shadow classifier. The model
//! parameters are supplied by the caller; the built-in No Shadow preset needs none.
use sha2::{Digest, Sha256};

const GRAPH_SHA256: [u8; 32] = [
    0x25, 0xf6, 0x45, 0x12, 0xd5, 0xbd, 0x78, 0x02, 0x9d, 0x84, 0x4b, 0x6a, 0x01, 0x40, 0x2e, 0xa6, 0x6e, 0x77, 0x9c, 0x58, 0xee, 0x67, 0x92, 0xd4,
    0x90, 0x8e, 0x5a, 0x93, 0x93, 0x29, 0x1d, 0xce,
];
const WEIGHT_BYTES: usize = 361_428;
const INPUT_SIDE: usize = 224;

struct Weights<'a>(&'a [u8]);
impl Weights<'_> {
    fn block(&mut self, count: usize, biases: usize) -> Option<(Vec<f32>, Vec<f32>)> {
        // The zero encoding tag identifies unquantized little-endian floats.
        let (tag, rest) = self.0.split_at_checked(4)?;
        if tag != [0; 4] {
            return None;
        }
        let (coeffs, rest) = rest.split_at_checked(4 * (count + biases))?;
        self.0 = rest;
        let mut values: Vec<_> = coeffs.as_chunks::<4>().0.iter().map(|x| f32::from_le_bytes(*x)).collect();
        if !values.iter().all(|f| f.is_finite()) {
            return None;
        }
        let bias = values.split_off(count);
        Some((values, bias))
    }
}

struct Tensor {
    data: Vec<f32>,
    side: usize,
}
impl Tensor {
    fn conv(self, weights: &mut Weights<'_>, outputs: usize, k: usize, stride: usize, depthwise: bool) -> Option<Self> {
        let channels = self.data.len() / (self.side * self.side);
        let n = if depthwise { 1 } else { channels };
        let (kernel, bias) = weights.block(outputs * n * k * k, outputs)?;
        let side = self.side.div_ceil(stride);
        let mut data = Vec::with_capacity(outputs * side * side);
        for (o, &b) in bias.iter().enumerate() {
            let start = data.len();
            data.resize(start + side * side, b);
            let plane = &mut data[start..];
            for i in 0..n {
                let channel = if depthwise { o } else { i };
                let source = &self.data[channel * self.side * self.side..(channel + 1) * self.side * self.side];
                let coefficients = &kernel[(o * n + i) * k * k..];
                if k == 1 {
                    for (dst, &v) in plane.iter_mut().zip(source) {
                        *dst = coefficients[0].mul_add(v, *dst);
                    }
                    continue;
                }
                for ky in 0..k {
                    for kx in 0..k {
                        let weight = coefficients[ky * k + kx];
                        // For a 3x3 kernel with one-pixel zero padding, skip padded
                        // columns and rows before taking contiguous slices of each row.
                        let y0 = usize::from(ky == 0);
                        let x0 = usize::from(kx == 0);
                        let y1 = (self.side + 1 - ky).div_ceil(stride).min(side);
                        let x1 = (self.side + 1 - kx).div_ceil(stride).min(side);
                        for y in y0..y1 {
                            let sy = y * stride + ky - 1;
                            let src_start = sy * self.side + x0 * stride + kx - 1;
                            let src = &source[src_start..(sy + 1) * self.side];
                            for (dst, &v) in plane[y * side + x0..y * side + x1].iter_mut().zip(src.iter().step_by(stride)) {
                                *dst = weight.mul_add(v, *dst);
                            }
                        }
                    }
                }
            }
        }
        Some(Self { data, side })
    }

    fn relu(&mut self) {
        for v in &mut self.data {
            *v = v.max(0.);
        }
    }

    fn pool(self) -> Self {
        let dst = self.side / 2;
        let mut data = Vec::with_capacity(self.data.len() / 4);
        for src in self.data.chunks_exact(self.side * self.side) {
            for y in 0..dst {
                for x in 0..dst {
                    let i = 2 * y * self.side + 2 * x;
                    data.push(src[i].max(src[i + 1]).max(src[i + self.side]).max(src[i + self.side + 1]));
                }
            }
        }
        Self { data, side: dst }
    }

    fn global_average(self) -> Self {
        let area = self.side * self.side;
        let data = self.data.chunks_exact(area).map(|v| v.iter().sum::<f32>() / area as f32).collect();
        Self { data, side: 1 }
    }

    fn dense(self, weights: &mut Weights<'_>, outputs: usize) -> Option<Self> {
        let (kernel, mut data) = weights.block(self.data.len() * outputs, outputs)?;
        for (dst, row) in data.iter_mut().zip(kernel.chunks_exact(self.data.len())) {
            *dst = row.iter().zip(&self.data).fold(*dst, |sum, (&w, &v)| w.mul_add(v, sum));
        }
        Some(Self { data, side: 1 })
    }
}

/// Scores a 224×224 packed planar B,G,R byte input. Only the supported topology
/// can execute; coefficients may be replaced by any finite FP32 set of that shape.
pub fn scores(topology: &[u8], parameters: &[u8], input: &[u8]) -> Option<[f32; 2]> {
    if input.len() != 3 * INPUT_SIDE * INPUT_SIDE
        || parameters.len() != WEIGHT_BYTES
        || topology.len() != 3008
        || Sha256::digest(topology)[..] != GRAPH_SHA256
    {
        return None;
    }
    evaluate(parameters, input)
}

fn evaluate(parameters: &[u8], input: &[u8]) -> Option<[f32; 2]> {
    let mut weights = Weights(parameters);
    let mut x = Tensor { side: INPUT_SIDE, data: input.iter().map(|&v| (f32::from(v) - 128.) / 128.).collect() };
    x = x.conv(&mut weights, 32, 3, 2, false)?;
    // The three downsampling stages follow the pointwise activations in pairs 0, 2, 4.
    for (pair, outputs) in [32, 32, 32, 64, 64, 128, 128, 128].into_iter().enumerate() {
        let channels = x.data.len() / (x.side * x.side);
        x = x.conv(&mut weights, channels, 3, 1, true)?.conv(&mut weights, outputs, 1, 1, false)?;
        x.relu();
        if matches!(pair, 0 | 2 | 4) {
            x = x.pool();
        }
    }
    x = x.global_average().dense(&mut weights, 256)?;
    x.relu();
    x = x.dense(&mut weights, 2)?;
    if !weights.0.is_empty() || !x.data.iter().all(|v| v.is_finite()) {
        return None;
    }
    let peak = x.data[0].max(x.data[1]);
    let (a, b) = ((x.data[0] - peak).exp(), (x.data[1] - peak).exp());
    Some([a / (a + b), b / (a + b)])
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn rejects_an_unknown_graph_and_malformed_coefficients() {
        let input = vec![127; 3 * INPUT_SIDE * INPUT_SIDE];
        let mut weights = vec![0; WEIGHT_BYTES];
        assert_eq!(scores(&[0; 3008], &weights, &input), None);
        weights[4..8].copy_from_slice(&f32::NAN.to_le_bytes());
        assert_eq!(evaluate(&weights, &input), None);
        weights[4..8].fill(0);
        weights[0] = 1;
        assert_eq!(evaluate(&weights, &input), None);
    }

    #[test]
    fn supplied_biases_reach_the_final_softmax_through_all_parameter_blocks() {
        let mut weights = vec![0; WEIGHT_BYTES];
        weights[WEIGHT_BYTES - 8..WEIGHT_BYTES - 4].copy_from_slice(&2f32.ln().to_le_bytes());
        let scores = evaluate(&weights, &vec![128; 3 * INPUT_SIDE * INPUT_SIDE]).unwrap();
        assert!((scores[0] - 2. / 3.).abs() < 1e-6);
        assert!((scores[1] - 1. / 3.).abs() < 1e-6);
    }

    #[test]
    fn projection_and_strided_padding_have_independent_expected_values() {
        let data = vec![1., 2., 3., 4., 5., 6., 7., 8., 9., 10., 11., 12., 13., 14., 15., 16.];
        let bytes = [0f32, 1., 1., 1., 1., 1., 1., 1., 1., 1., 2.].map(f32::to_le_bytes);
        let tensor = Tensor { data, side: 4 };
        let out = tensor.conv(&mut Weights(bytes.as_flattened()), 1, 3, 2, false).unwrap();
        assert_eq!(out.data, [16., 32., 59., 101.]);
    }
}
