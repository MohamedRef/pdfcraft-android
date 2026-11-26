//! Stride-two, zero-padded 3x3 convolution on planar floats for scanner illumination.
pub fn strided_three_by_three(input: &[f32], width: usize, height: usize, channels: usize, weights: &[f32], biases: &[f32]) -> Option<Vec<f32>> {
    let plane = width.checked_mul(height)?;
    if width == 0
        || height == 0
        || channels == 0
        || biases.is_empty()
        || input.len() != plane.checked_mul(channels)?
        || weights.len() != biases.len().checked_mul(channels)?.checked_mul(9)?
    {
        return None;
    }
    let (out_width, out_height) = (width.div_ceil(2), height.div_ceil(2));
    let out_plane = out_width.checked_mul(out_height)?;
    let mut output = vec![0.; out_plane.checked_mul(biases.len())?];
    // The packed ARM64 kernel reduces kernel row, column, then channel using fused
    // multiply-add. Bias is added only after the entire reduction.
    for (out_ch, dst) in output.chunks_exact_mut(out_plane).enumerate() {
        for (oy, row) in dst.chunks_exact_mut(out_width).enumerate() {
            for ky in 0..3 {
                let sy = (oy * 2 + ky).wrapping_sub(1);
                if sy >= height {
                    continue;
                }
                for kx in 0..3 {
                    let start = usize::from(kx == 0);
                    let end = ((width + 1).saturating_sub(kx)).div_ceil(2).min(out_width);
                    if start >= end {
                        continue;
                    }
                    let sx = start * 2 + kx - 1;
                    for c in 0..channels {
                        let w = weights[((out_ch * channels + c) * 3 + ky) * 3 + kx];
                        let source = &input[c * plane + sy * width + sx..];
                        for (value, sample) in row[start..end].iter_mut().zip(source.iter().step_by(2)) {
                            *value = sample.mul_add(w, *value);
                        }
                    }
                }
            }
            for value in row {
                *value += biases[out_ch];
            }
        }
    }
    Some(output)
}
