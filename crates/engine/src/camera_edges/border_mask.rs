//! Convert the two-plane page-border prediction to its 8-bit working-size confidence map.

/// Select one NCHW plane, multiply in single precision and truncate to an unsigned byte
/// before interpolation. The first plane contains border confidence and the second contains
/// the book gutter. A non-finite probability follows Rust's saturating float-to-byte cast
/// (NaN and negative infinity yield zero, positive infinity yields 255).
pub fn decode_probabilities(
    probabilities: impl ExactSizeIterator<Item = f32>,
    side: usize,
    width: usize,
    height: usize,
    channel: usize,
) -> Option<Vec<u8>> {
    let plane = side.checked_mul(side)?;
    let output = width.checked_mul(height)?;
    let max_pixels = i32::MAX as usize / 4;
    if plane == 0 || plane > max_pixels || output == 0 || output > max_pixels || channel > 1 || probabilities.len() != plane.checked_mul(2)? {
        return None;
    }
    let bytes: Vec<_> = probabilities.skip(channel * plane).take(plane).map(|value| (value * 255.0) as u8).collect();
    if width == side && height == side {
        return Some(bytes);
    }
    Some(resize_linear_u8(&bytes, (side, side), (width, height)))
}

/// Resize a packed grayscale plane using the scanner's 8-bit OpenCV INTER_LINEAR kernel.
/// Pixel-centre positions use single precision, samples outside the image repeat the edge,
/// and each interpolation coefficient is independently rounded to units of 1/2048. Preserve
/// the intermediate shifts because a full-precision interpolation may round to another byte.
///
/// The caller supplies positive input and output dimensions, with at least sw × sh input bytes.
pub fn resize_linear_u8(src: &[u8], (sw, sh): (usize, usize), (dw, dh): (usize, usize)) -> Vec<u8> {
    if (sw, sh) == (dw, dh) {
        return src[..sw * sh].to_vec();
    }
    let taps = |s: usize, d: usize| -> Vec<(usize, usize, u32, u32)> {
        let scale = 1.0 / (d as f64 / s as f64);
        (0..d)
            .map(|i| {
                // Clamp indices but retain their original fractional weights at the borders.
                let f = ((i as f64 + 0.5) * scale - 0.5) as f32;
                let floor = f.floor();
                let t = f - floor;
                let x = floor as i64;
                let last = s as i64 - 1;
                (
                    x.clamp(0, last) as usize,
                    (x + 1).clamp(0, last) as usize,
                    ((1.0 - t) * 2048.0).round_ties_even() as u32,
                    (t * 2048.0).round_ties_even() as u32,
                )
            })
            .collect()
    };
    let xs = taps(sw, dw);
    let horizontal = |y: usize, row: &mut [u32]| {
        let pixels = &src[y * sw..(y + 1) * sw];
        for (v, &(x0, x1, c0, c1)) in row.iter_mut().zip(&xs) {
            *v = (u32::from(pixels[x0]) * c0 + u32::from(pixels[x1]) * c1) >> 4;
        }
    };
    // Adjacent output rows usually share one or both source rows. Keep the partial
    // sums in place, including their truncation before the vertical multiplication.
    let mut top = (usize::MAX, vec![0; dw]);
    let mut bottom = (usize::MAX, vec![0; dw]);
    let mut out = vec![0; dw * dh];
    for (row, (y0, y1, b0, b1)) in out.chunks_exact_mut(dw).zip(taps(sh, dh)) {
        if top.0 != y0 {
            if bottom.0 == y0 {
                std::mem::swap(&mut top, &mut bottom);
            } else {
                horizontal(y0, &mut top.1);
                top.0 = y0;
            }
        }
        if bottom.0 != y1 {
            horizontal(y1, &mut bottom.1);
            bottom.0 = y1;
        }
        for ((pixel, &a), &b) in row.iter_mut().zip(&top.1).zip(&bottom.1) {
            *pixel = ((((b0 * a) >> 16) + ((b1 * b) >> 16) + 2) >> 2) as u8;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::decode_probabilities;

    #[test]
    fn original_arm64_mask_for_both_planes_of_a_ramp() {
        // Captured from the linked ARM64 cvResize on the same two planar heads.
        let data = (0..98).map(|value| value as f32 / 97.0);
        assert_eq!(decode_probabilities(data.clone(), 7, 3, 3, 0).unwrap(), [14, 20, 26, 56, 63, 69, 99, 105, 112]);
        assert_eq!(decode_probabilities(data, 7, 3, 3, 1).unwrap(), [142, 149, 154, 185, 191, 198, 228, 234, 240]);
    }

    #[test]
    fn truncation_and_saturation_precede_interpolation() {
        let values = [0.5, f32::INFINITY, f32::NAN, -0.1, 1.0, 0.25, 0.75, f32::NEG_INFINITY];
        assert_eq!(decode_probabilities(values.into_iter(), 2, 2, 2, 0).unwrap(), [127, 255, 0, 0]);
        assert_eq!(decode_probabilities(values.into_iter(), 2, 2, 2, 1).unwrap(), [255, 63, 191, 0]);
        assert_eq!(decode_probabilities(values.into_iter(), 2, 1, 1, 0).unwrap(), [96]);
    }

    #[test]
    fn rejects_invalid_tensor_or_dimensions_before_allocating() {
        let p = [0.1, 0.9];
        assert!(decode_probabilities(p.into_iter(), 0, 2, 2, 1).is_none());
        assert!(decode_probabilities(p.into_iter(), 2, 2, 2, 1).is_none());
        assert!(decode_probabilities(p.into_iter(), 1, 0, 2, 1).is_none());
        assert!(decode_probabilities(p.into_iter(), 1, 2, 2, 2).is_none());
        assert!(decode_probabilities(p.into_iter(), 1, usize::MAX, usize::MAX, 0).is_none());
    }
}
