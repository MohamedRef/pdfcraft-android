//! Downsample upright RGB by the area each source pixel occupies in the destination.
//! A preview sample includes fine ink and weak paper edges even between pixel centres.

use super::outer_sheet;

/// Detect a backlit outer page on a bounded viewfinder or still-image sample.
pub fn outer_sheet_from_rgb(rgb: &[u8], width: usize, height: usize) -> Option<[f32; 8]> {
    let side = width.max(height);
    if width.min(height) < 16 || side > 2048 || rgb.len() != width * height * 3 {
        return None;
    }
    if side <= 224 {
        return outer_sheet(rgb, width, height);
    }
    let w = (width * 224 + side / 2) / side;
    let h = (height * 224 + side / 2) / side;
    if w.min(h) < 16 {
        return None;
    }
    let small = area_rgb(rgb, width, height, w, h);
    outer_sheet(&small, w, h)
}

fn area_rgb(rgb: &[u8], width: usize, height: usize, w: usize, h: usize) -> Vec<u8> {
    // All coordinates are integer multiples of 1/w and 1/h source pixels.
    let area = (width * height) as u32;
    let mut out = vec![0; w * h * 3];
    for y in 0..h {
        let top = y * height;
        let bottom = top + height;
        for x in 0..w {
            let left = x * width;
            let right = left + width;
            let mut total = [0u32; 3];
            for sy in top / h..bottom.div_ceil(h) {
                let weight_y = bottom.min((sy + 1) * h) - top.max(sy * h);
                for sx in left / w..right.div_ceil(w) {
                    let weight_x = right.min((sx + 1) * w) - left.max(sx * w);
                    let weight = (weight_x * weight_y) as u32;
                    let idx = (sy * width + sx) * 3;
                    for ch in 0..3 {
                        total[ch] += u32::from(rgb[idx + ch]) * weight;
                    }
                }
            }
            let offset = (y * w + x) * 3;
            for ch in 0..3 {
                out[offset + ch] = ((total[ch] + area / 2) / area) as u8;
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn partial_pixels_contribute_to_both_destination_samples() {
        let rgb = [0, 0, 0, 255, 120, 90, 0, 0, 0];
        assert_eq!(area_rgb(&rgb, 3, 1, 2, 1), [85, 40, 30, 85, 40, 30]);
    }

    #[test]
    fn sampling_checks_dimensions_and_buffer_before_scaling() {
        assert!(outer_sheet_from_rgb(&[0; 12], 224, 224).is_none());
        assert!(outer_sheet_from_rgb(&[], usize::MAX, 16).is_none());
        assert!(outer_sheet_from_rgb(&[], 0, 0).is_none());
    }
}
