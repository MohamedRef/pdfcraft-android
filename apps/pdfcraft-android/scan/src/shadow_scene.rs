//! Portable No Shadow scene selection. The linear model was fitted to labelled page
//! photographs using only the measurable RGB statistics computed here.
use super::luma;

#[path = "shadow_features.rs"]
mod features;

#[path = "shadow_background.rs"]
mod background;
#[path = "shadow_fields.rs"]
mod fields;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Scene {
    BalancePaper,
    LiftShadows,
    KeepColor,
}

fn classify(pixels: &[[u8; 3]], w: usize, h: usize) -> Scene {
    if w.min(h) < 5 {
        return Scene::KeepColor;
    }
    let sample = fields::resize(pixels, w, h, 224, 224, None);
    if features::balance_paper(&sample) {
        return Scene::BalancePaper;
    }
    let scale = (800. / w.max(h) as f64).min(1.);
    let scene = if scale < 1. {
        let size = |n: usize| ((n as f64 * scale).round_ties_even() as usize).max(1);
        std::borrow::Cow::Owned(fields::resize(pixels, w, h, size(w), size(h), Some(scale)))
    } else {
        std::borrow::Cow::Borrowed(pixels)
    };
    let mut hue_sum = 0u64;
    let mut histogram = [0usize; 256];
    let mut saturated = 0usize;
    let hue_scale: [i32; 256] = std::array::from_fn(|d| if d == 0 { 0 } else { ((180. * 4096.) / (6. * d as f64)).round_ties_even() as i32 });
    let sat_scale: [i32; 256] = std::array::from_fn(|v| if v == 0 { 0 } else { ((255. * 4096.) / v as f64).round_ties_even() as i32 });
    for &[r, g, b] in scene.iter() {
        let (r, g, b) = (i32::from(r), i32::from(g), i32::from(b));
        let hi = r.max(g).max(b);
        let d = hi - r.min(g).min(b);
        let hue = if hi == r {
            g - b
        } else if hi == g {
            2 * d + b - r
        } else {
            4 * d + r - g
        };
        let hue = ((hue * hue_scale[d as usize] + 2048) >> 12).rem_euclid(180);
        hue_sum += hue as u64;
        histogram[hi as usize] += 1;
        saturated += usize::from(((d * sat_scale[hi as usize] + 2048) >> 12) >= 60);
    }
    let count = scene.len();
    let dark_limit = (hue_sum / count as u64).min(64) as usize;
    let fraction = 1. / count as f64;
    let dark = histogram[..dark_limit].iter().sum::<usize>() as f64 * fraction;
    let bright = histogram[80..].iter().sum::<usize>() as f64 * fraction;
    let keep_color = if dark >= 0.10 { bright <= 0.85 || dark >= 0.14 } else { bright < 0.70 || saturated as f64 * fraction > 0.65 };
    if keep_color { Scene::KeepColor } else { Scene::LiftShadows }
}

// Even, edge-replicated box. A single integral plane is reused for all channels.
fn detail(pixels: &mut [[u8; 3]], w: usize, h: usize) {
    let side = if w.min(h) <= 400 { 4 } else { 8 };
    let half = side / 2;
    if h < half {
        return;
    }
    let stride = w + side;
    let mut integral = vec![0u32; stride * (h + side)];
    for c in 0..3 {
        for y in 1..h + side {
            let row = y.saturating_sub(1 + half).min(h - 1) * w;
            let mut sum = 0;
            for x in 1..stride {
                sum += u32::from(pixels[row + x.saturating_sub(1 + half).min(w - 1)][c]);
                integral[y * stride + x] = sum + integral[(y - 1) * stride + x];
            }
        }
        for (y, row) in pixels.chunks_exact_mut(w).enumerate() {
            for (x, p) in row.iter_mut().enumerate() {
                let a = y * stride + x;
                let b = a + side * stride;
                let total = (integral[b + side] - integral[a + side]) - (integral[b] - integral[a]);
                let d = i32::from(p[c]) - (total / (side * side) as u32) as i32;
                let correction = if d < -20 {
                    2 * d
                } else if d <= -10 {
                    d
                } else {
                    d / 2
                };
                p[c] = (i32::from(p[c]) + correction).clamp(0, 255) as u8;
            }
        }
    }
}

pub(super) fn render(pixels: &[[u8; 3]], w: usize, h: usize) -> Vec<u8> {
    let scale = (1600. / w.max(h) as f64).min(1.);
    let size = |n: usize| ((n as f64 * scale).round_ties_even() as usize).max(1);
    let (dw, dh) = (size(w), size(h));
    let mut work = fields::resize(pixels, w, h, dw, dh, Some(scale));
    match classify(&work, dw, dh) {
        Scene::BalancePaper => background::balanced(&mut work, dw, dh),
        Scene::LiftShadows => background::lifted(&mut work, dw, dh),
        // The original detail pass writes scratch and returns −1 in this scene.
        // Its pointer wrapper leaves the full-resolution caller buffer untouched.
        Scene::KeepColor => return pixels.as_flattened().to_vec(),
    }
    detail(&mut work, dw, dh);
    if (dw, dh) != (w, h) {
        work = fields::resize(&work, dw, dh, w, h, None);
    }
    work.into_flattened()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keep_color_returns_the_input_before_resizing_or_sharpening() {
        for (w, h) in [(48, 36), (1641, 37)] {
            let pixels: Vec<_> =
                (0..h).flat_map(|y| (0..w).map(move |x| [(13 * x + 5 * y) as u8, (5 * x + 7 * y) as u8, (17 * x + 3 * y) as u8])).collect();
            assert_eq!(classify(&pixels, w, h), Scene::KeepColor);
            assert_eq!(render(&pixels, w, h), pixels.as_flattened());
        }
    }

    #[test]
    fn portable_selector_routes_plain_paper_and_uneven_gray() {
        let (w, h) = (64, 64);
        let paper = vec![[200; 3]; w * h];
        let uneven: Vec<_> = (0..h).flat_map(|y| (0..w).map(move |x| [((4 * x + 8 * y) % 192 + 32) as u8; 3])).collect();
        assert_eq!(classify(&paper, w, h), Scene::BalancePaper);
        assert_eq!(classify(&uneven, w, h), Scene::LiftShadows);
    }

    #[test]
    fn small_pages_and_dark_uniform_pixels_keep_their_values() {
        for (w, h) in [(2, 2), (4, 25), (22, 1)] {
            let pixels = vec![[17, 33, 51]; w * h];
            assert_eq!(classify(&pixels, w, h), Scene::KeepColor);
            assert_eq!(render(&pixels, w, h), pixels.as_flattened());
        }
        let black = vec![[0; 3]; 64 * 64];
        assert_eq!(render(&black, 64, 64), black.as_flattened());
    }

    #[test]
    fn box_detail_matches_a_direct_replicated_window_on_all_channels() {
        let (w, h) = (11, 9);
        let input: Vec<_> = (0..w * h).map(|i| [(i * 17) as u8, (i * 149) as u8, (i * 23) as u8]).collect();
        let mut actual = input.clone();
        detail(&mut actual, w, h);
        for y in 0..h {
            for x in 0..w {
                for c in 0..3 {
                    let mut sum = 0;
                    for dy in 0..4 {
                        for dx in 0..4 {
                            let sy = (y + dy).saturating_sub(2).min(h - 1);
                            let sx = (x + dx).saturating_sub(2).min(w - 1);
                            sum += i32::from(input[sy * w + sx][c]);
                        }
                    }
                    let src = i32::from(input[y * w + x][c]);
                    let d = src - sum / 16;
                    let d = if d < -20 {
                        2 * d
                    } else if d <= -10 {
                        d
                    } else {
                        d / 2
                    };
                    assert_eq!(actual[y * w + x][c], (src + d).clamp(0, 255) as u8);
                }
            }
        }
    }
}
