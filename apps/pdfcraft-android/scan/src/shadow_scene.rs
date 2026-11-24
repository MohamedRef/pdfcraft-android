//! Portable No Shadow scene selection. The linear model was fitted to labelled page
//! photographs using only the measurable RGB statistics computed here.
use super::{PaperField, luma};
use image::{ImageBuffer, Rgb, imageops};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Scene {
    BalancePaper,
    LiftShadows,
    KeepColor,
}

const GRID: usize = 64;

fn hue_and_saturation([r, g, b]: [u8; 3]) -> (u8, u8, u8) {
    let (r, g, b) = (i32::from(r), i32::from(g), i32::from(b));
    let hi = r.max(g).max(b);
    let delta = hi - r.min(g).min(b);
    if delta == 0 {
        return (0, 0, hi as u8);
    }
    let hue = if hi == r {
        g - b
    } else if hi == g {
        2 * delta + b - r
    } else {
        4 * delta + r - g
    };
    let h = (30. * f64::from(hue) / f64::from(delta)).round() as i32;
    (h.rem_euclid(180) as u8, ((255 * delta + hi / 2) / hi) as u8, hi as u8)
}

fn classify(pixels: &[[u8; 3]], w: usize, h: usize) -> Scene {
    if w.min(h) < 5 {
        return Scene::KeepColor;
    }
    let mut luma_values = [0; GRID * GRID];
    let mut value_hist = [0u32; 256];
    let mut level_sums = [0.; 64];
    let mut channel_sums = [0.; 3];
    let mut samples = [[0u8; 3]; GRID * GRID];
    let mut hue_sum = 0u32;
    let mut sat_sum = 0u32;
    let mut sat_count = 0;
    let mut luma_sq = 0.;
    let mut red_blue = 0.;
    let mut green_cast = 0.;
    let mut differences = 0;
    for y in 0..GRID {
        let sy = ((2 * y + 1) as u64 * h as u64 / (2 * GRID) as u64) as usize;
        for x in 0..GRID {
            let i = y * GRID + x;
            let sx = ((2 * x + 1) as u64 * w as u64 / (2 * GRID) as u64) as usize;
            let pixel = pixels[sy * w + sx];
            samples[i] = pixel;
            let [r, g, b] = pixel.map(f64::from);
            let level = luma(pixel);
            luma_values[i] = level;
            luma_sq += f64::from(level * level);
            level_sums[(y / 8) * 8 + x / 8] += f64::from(level);
            let (hue, sat, value) = hue_and_saturation(pixel);
            hue_sum += u32::from(hue);
            sat_sum += u32::from(sat);
            sat_count += u32::from(sat >= 60);
            value_hist[value as usize] += 1;
            for c in 0..3 {
                channel_sums[c] += f64::from(pixel[c]);
            }
            red_blue += (r - b).abs();
            green_cast += g - (r + b) / 2.;
            if y > 0 {
                differences += (level - luma_values[i - GRID]).abs();
            }
            if x > 0 {
                differences += (level - luma_values[i - 1]).abs();
            }
        }
    }
    let n = samples.len() as f64;
    let mean = level_sums.iter().sum::<f64>() / n;
    let channel_mean = channel_sums.map(|v| v / n);
    let mean_abs = samples.iter().map(|p| (0..3).map(|c| (f64::from(p[c]) - channel_mean[c]).abs()).sum::<f64>()).sum::<f64>() / (n * 3.);
    let fraction = |range: std::ops::Range<usize>| f64::from(value_hist[range].iter().sum::<u32>()) / n;
    luma_values.sort_unstable();
    level_sums.sort_unstable_by(f64::total_cmp);
    let percentile = |pct: usize| luma_values[(samples.len() - 1) * pct / 100];
    let features = [
        mean / 255.,
        (luma_sq / n - mean * mean).max(0.).sqrt() / 128.,
        f64::from(sat_sum) / (n * 255.),
        f64::from(sat_count) / n,
        fraction(0..64),
        fraction(180..256),
        fraction(230..256),
        red_blue / (n * 255.),
        green_cast / (n * 255.),
        (level_sums[56] - level_sums[6]) / (64. * 255.),
        f64::from(differences) / ((GRID * (GRID - 1)) as f64 * 510.),
        f64::from(percentile(90) - percentile(10)) / 255.,
        f64::from(percentile(50) - percentile(10)) / 255.,
        mean_abs / 128.,
    ];
    let beta = [
        0.5861164, -0.9497150, -1.3753636, -0.4795166, -2.7412065, -0.1760420, -0.1149656, -2.5553385, -0.1541450, -0.5459548, -2.3366898,
        -0.6771242, -0.5713870, -1.5614651,
    ];
    if 1.9249957 + features.iter().zip(beta).map(|(x, c)| x * c).sum::<f64>() > 0. {
        return Scene::BalancePaper;
    }
    let dark = fraction(0..(hue_sum as usize / samples.len()).min(64));
    let bright = fraction(80..256);
    let keep_color = if dark >= 0.10 { bright <= 0.85 || dark >= 0.14 } else { bright < 0.70 || f64::from(sat_count) / n > 0.65 };
    if keep_color { Scene::KeepColor } else { Scene::LiftShadows }
}

fn balance_channels(pixels: &mut [[u8; 3]]) {
    let mut sums = [0u64; 3];
    for &p in pixels.iter() {
        for c in 0..3 {
            sums[c] += u64::from(p[c]);
        }
    }
    let target = sums.iter().sum::<u64>() as f64 / 3.;
    let gains = sums.map(|s| target / s.max(1) as f64);
    for p in pixels {
        for c in 0..3 {
            p[c] = (f64::from(p[c]) * gains[c]).round().min(255.) as u8;
        }
    }
}

fn normalize_paper(pixels: &mut [[u8; 3]], w: usize, h: usize) {
    let field = PaperField::new(pixels, w, h);
    let mean_white = field.paper.iter().map(|&v| f64::from(v)).sum::<f64>() / field.paper.len() as f64;
    let xs: Vec<_> = (0..w).map(|x| field.axis(x, field.columns)).collect();
    let saturation_gain: [f32; 256] = std::array::from_fn(|i| (1. / (1. + (4. - 10. * i as f64 / 255.).exp())) as f32);
    for (y, row) in pixels.chunks_exact_mut(w).enumerate() {
        let y_axis = field.axis(y, field.rows);
        for (pixel, &x_axis) in row.iter_mut().zip(&xs) {
            let [r, g, b] = pixel.map(i32::from);
            let (high, low) = (r.max(g).max(b), r.min(g).min(b));
            let white = field.white(x_axis, y_axis).max(1);
            let base = high * 255 / white;
            let delta = high - low;
            if delta == 0 {
                *pixel = [base.min(255) as u8; 3];
                continue;
            }
            let sat = f64::from(delta) / f64::from(high) * (2. * f64::from(high) / mean_white).min(1.);
            let influence = saturation_gain[(255. * sat).round() as usize];
            for channel in pixel {
                let relative = f32::from(*channel) - high as f32;
                *channel = ((base as f32) * (1. + influence * relative / delta as f32)).clamp(0., 255.) as u8;
            }
        }
    }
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
    let scene = classify(pixels, w, h);
    if scene == Scene::LiftShadows {
        return super::remove_shadow(pixels, w, h);
    }
    let resize = |data: &[u8], from: (usize, usize), to: (usize, usize)| {
        let src = ImageBuffer::<Rgb<u8>, _>::from_raw(from.0 as u32, from.1 as u32, data)?;
        Some(imageops::resize(&src, to.0 as u32, to.1 as u32, imageops::FilterType::Triangle).into_raw())
    };
    let scale = (1600. / w.max(h) as f64).min(1.);
    let shape = ((w as f64 * scale).round().max(1.) as usize, (h as f64 * scale).round().max(1.) as usize);
    let mut work = if shape == (w, h) {
        pixels.as_flattened().to_vec()
    } else if let Some(work) = resize(pixels.as_flattened(), (w, h), shape) {
        work
    } else {
        return pixels.as_flattened().to_vec();
    };
    let rows = work.as_chunks_mut::<3>().0;
    if scene == Scene::BalancePaper {
        balance_channels(rows);
        normalize_paper(rows, shape.0, shape.1);
    }
    detail(rows, shape.0, shape.1);
    if shape == (w, h) { work } else { resize(&work, shape, (w, h)).unwrap_or_else(|| pixels.as_flattened().to_vec()) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn color_ramp_keeps_the_class_three_renderer_and_class_four_dispatch_distinct() {
        use sha2::{Digest, Sha256};

        let (w, h) = (48, 36);
        let pixels: Vec<_> =
            (0..h).flat_map(|y| (0..w).map(move |x| [(13 * x + 5 * y) as u8, (5 * x + 7 * y) as u8, (17 * x + 3 * y) as u8])).collect();
        assert_eq!(classify(&pixels, w, h), Scene::KeepColor);
        // The legacy preset always ran this local paper renderer. It remains the
        // active renderer for LiftShadows, so its previous RGB golden still applies.
        let fallback = super::super::remove_shadow(&pixels, w, h);
        let digest: String = Sha256::digest(fallback).iter().map(|b| format!("{b:02x}")).collect();
        assert_eq!(digest, "b03dead27d79f8098cbe1054b6162a47fc64d6d92b74c213df12464ccd110b2f");
    }

    #[test]
    fn portable_selector_routes_plain_paper_uneven_and_color_scenes() {
        let n = GRID * GRID;
        let paper = vec![[200; 3]; n];
        let color = vec![[200, 50, 40]; n];
        let uneven: Vec<_> = (0..n).map(|i| if (i / GRID + i % GRID).is_multiple_of(2) { [0, 20, 90] } else { [130; 3] }).collect();
        assert_eq!(classify(&paper, GRID, GRID), Scene::BalancePaper);
        assert_eq!(classify(&uneven, GRID, GRID), Scene::LiftShadows);
        assert_eq!(classify(&color, GRID, GRID), Scene::KeepColor);
        assert_eq!(render(&uneven, GRID, GRID), super::super::remove_shadow(&uneven, GRID, GRID));
        assert_eq!(render(&color, GRID, GRID), color.as_flattened());
    }

    #[test]
    fn small_pages_and_dark_uniform_pixels_keep_their_values() {
        for (w, h) in [(2, 2), (4, 25), (22, 1)] {
            let pixels = vec![[17, 33, 51]; w * h];
            assert_eq!(classify(&pixels, w, h), Scene::KeepColor);
            assert_eq!(render(&pixels, w, h), pixels.as_flattened());
        }
        let black = vec![[0; 3]; GRID * GRID];
        assert_eq!(render(&black, GRID, GRID), black.as_flattened());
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
