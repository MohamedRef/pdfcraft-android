//! Shared pixel-channel extraction and linear resize for scanner classifier inputs.
use super::border_mask::resize_linear_u8;

/// Read an upright Android RGBA bitmap and return resized planar BGR bytes.
///
/// This matches the scanner runtime's OpenCV `INTER_LINEAR` input path. The caller validates
/// dimensions and the row stride before calling; alpha and row padding do not affect pixels.
pub(crate) fn linear_bgr(rgba: &[u8], (width, height): (usize, usize), stride: usize, (work_width, work_height): (usize, usize)) -> [Vec<u8>; 3] {
    [2, 1, 0].map(|channel| {
        let mut plane = Vec::with_capacity(width * height);
        for row in rgba.chunks_exact(stride) {
            plane.extend(row[channel..width * 4].iter().step_by(4).copied());
        }
        if (width, height) == (work_width, work_height) { plane } else { resize_linear_u8(&plane, (width, height), (work_width, work_height)) }
    })
}

#[cfg(test)]
mod tests {
    use super::linear_bgr;

    #[test]
    fn reads_padded_rgba_rows_as_resized_planar_bgr() {
        let rgba = [10, 20, 30, 1, 40, 50, 60, 2, 250, 250, 250, 250];
        let bgr = linear_bgr(&rgba, (2, 1), 12, (2, 1));
        assert_eq!(bgr, [vec![30, 60], vec![20, 50], vec![10, 40]]);
    }
}
