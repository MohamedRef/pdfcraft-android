//! Prepare upright RGBA pixels for the two-plane page-border model.
use super::border_mask::resize_linear_u8;

const MODEL_SIDE: usize = 240;

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum BorderInputMode {
    Import,
    Book,
    Preview,
}

/// Each destination bin covers this set of source samples. The native area sampler drops
/// overlaps smaller than 1/1000 pixel and stores its coefficients in single precision.
fn area_taps(source: usize, dest: usize) -> Vec<Vec<(usize, f32)>> {
    let scale = 1.0 / (dest as f64 / source as f64);
    (0..dest)
        .map(|i| {
            let left = i as f64 * scale;
            let right = left + scale;
            let width = scale.min(source as f64 - left);
            let end = (right.floor() as usize).min(source - 1);
            let start = (left.ceil() as usize).min(end);
            let mut taps = Vec::with_capacity(end - start + 2);
            if start as f64 - left > 0.001 {
                taps.push((start - 1, ((start as f64 - left) / width) as f32));
            }
            for j in start..end {
                taps.push((j, (1.0 / width) as f32));
            }
            if right - end as f64 > 0.001 {
                taps.push((end, ((right - end as f64).min(1.0).min(width) / width) as f32));
            }
            taps
        })
        .collect()
}

/// Accumulate all three color channels in one pass over the strided bitmap. In particular,
/// large gallery images do not need a full-size temporary plane per color before reduction.
fn area_bgr(rgba: &[u8], (sw, sh): (usize, usize), stride: usize, (dw, dh): (usize, usize)) -> [Vec<u8>; 3] {
    let mut planes = std::array::from_fn(|_| Vec::with_capacity(dw * dh));
    let row = |y: usize| rgba[y * stride..][..sw * 4].as_chunks::<4>().0;
    if sw.is_multiple_of(dw) && sh.is_multiple_of(dh) {
        let (sx, sy) = (sw / dw, sh / dh);
        let scale = 1.0 / (sx * sy) as f32;
        for y in 0..dh {
            for x in 0..dw {
                let mut sums = [0u64; 3];
                for dy in 0..sy {
                    for pix in &row(y * sy + dy)[x * sx..][..sx] {
                        for c in 0..3 {
                            sums[c] += u64::from(pix[c]);
                        }
                    }
                }
                for (plane, sum) in planes.iter_mut().zip(sums.into_iter().rev()) {
                    plane.push(if sx == 2 && sy == 2 { ((sum + 2) / 4) as u8 } else { (sum as f32 * scale).round_ties_even() as u8 });
                }
            }
        }
        return planes;
    }

    let (cols, rows) = (area_taps(sw, dw), area_taps(sh, dh));
    let mut totals = vec![[0.0_f32; 3]; dw];
    for taps in rows {
        totals.fill([0.0; 3]);
        for (y, beta) in taps {
            let pixels = row(y);
            for (total, col) in totals.iter_mut().zip(&cols) {
                let mut value = [0.0_f32; 3];
                for &(sx, alpha) in col {
                    let pixel = pixels[sx];
                    for c in 0..3 {
                        value[c] += f32::from(pixel[c]) * alpha;
                    }
                }
                for c in 0..3 {
                    total[c] += beta * value[c];
                }
            }
        }
        for (channel, plane) in (0..3).rev().zip(&mut planes) {
            plane.extend(totals.iter().map(|v| v[channel].round_ties_even() as u8));
        }
    }
    planes
}

fn linear(src: Vec<u8>, from: (usize, usize), to: (usize, usize)) -> Vec<u8> {
    if from == to { src } else { resize_linear_u8(&src, from, to) }
}

pub(crate) fn linear_bgr(rgba: &[u8], source: (usize, usize), stride: usize, work: (usize, usize)) -> [Vec<u8>; 3] {
    let (w, h) = source;
    [2, 1, 0].map(|channel| {
        let mut plane = Vec::with_capacity(w * h);
        for row in rgba.chunks_exact(stride) {
            plane.extend(row[channel..w * 4].iter().step_by(4).copied());
        }
        linear(plane, source, work)
    })
}

/// Return B, G, R in contiguous 240×240 planes, normalized by 255. Bitmap rows may
/// contain padding; alpha has no role. The caller supplies the working dimensions used
/// by the subsequent mask decoder. An underexposed preview has no tensor.
pub fn prepare(rgba: &[u8], source: (usize, usize), stride: usize, work: (usize, usize), mode: BorderInputMode) -> Option<Vec<f32>> {
    let (w, h) = source;
    let (mw, mh) = work;
    if w == 0 || h == 0 || mw == 0 || mh == 0 || mw > w || mh > h || stride < w.checked_mul(4)? || rgba.len() != stride.checked_mul(h)? {
        return None;
    }
    let analysis = if mode != BorderInputMode::Book && source != work {
        area_bgr(rgba, source, stride, work)
    } else {
        linear_bgr(rgba, source, stride, work)
    };

    if mode == BorderInputMode::Preview {
        let sum: u64 = (0..mw * mh).map(|i| u64::from(analysis[0][i].max(analysis[1][i]).max(analysis[2][i]))).sum();
        if sum < 30 * (mw * mh) as u64 {
            return None;
        }
    }
    let intermediate = if mode == BorderInputMode::Book && mw.max(mh) > 400 {
        let factor = (400.0 / mw.max(mh) as f64) as f32;
        (((mw as f32 * factor).round() as usize).max(1), ((mh as f32 * factor).round() as usize).max(1))
    } else {
        work
    };
    let mut tensor = Vec::with_capacity(3 * MODEL_SIDE * MODEL_SIDE);
    for plane in analysis {
        let reduced = linear(plane, work, intermediate);
        let square = linear(reduced, intermediate, (MODEL_SIDE, MODEL_SIDE));
        tensor.extend(square.into_iter().map(|v| f32::from(v) / 255.0));
    }
    Some(tensor)
}

#[cfg(test)]
mod tests {
    use super::{BorderInputMode, prepare};

    #[test]
    fn reads_strided_rgba_as_normalized_planar_bgr_and_ignores_alpha_and_padding() {
        let rgba = [51, 102, 153, 4, 0xff, 0xff, 0xff, 0xff];
        let tensor = prepare(&rgba, (1, 1), 8, (1, 1), BorderInputMode::Import).unwrap_or_default();
        assert_eq!(tensor.len(), 3 * 240 * 240);
        for (plane, expected) in tensor.chunks_exact(240 * 240).zip([0.6, 0.4, 0.2]) {
            assert!(plane.iter().all(|&x| x == expected));
        }
    }

    #[test]
    fn preview_gate_uses_peak_color_and_accepts_equality() {
        assert!(prepare(&[29, 1, 18, 255], (1, 1), 4, (1, 1), BorderInputMode::Preview).is_none());
        assert!(prepare(&[0, 30, 0, 255], (1, 1), 4, (1, 1), BorderInputMode::Preview).is_some());
        assert!(prepare(&[0, 0, 0, 255], (1, 1), 4, (1, 1), BorderInputMode::Import).is_some());
        assert!(prepare(&[0; 4], (10, 2), 40, (1, 1), BorderInputMode::Book).is_none());
    }
}
