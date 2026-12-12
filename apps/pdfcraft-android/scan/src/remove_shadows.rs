//! Remove Shadows: PdfCraft's own. The page's light, found the way Pro Scan's light removal finds it
//! (`pro_light`), is divided out, so a shadow is lifted and the paper is one white; the print
//! keeps the darkness and colour it has in the photo. No network, no learned file.
//!
//! The light's brightness is followed closely (a shadow's edge is sharp). Its colour (a blue
//! shadow, a yellow lamp) is read from how each of red, green and blue differs from the
//! brightest channel, but only at a coarse scale: a coloured box on the page is not a coloured
//! light, and keeps its colour. Paper at `WHITE` of its level or above comes out white.
//!
//! A photo's print is greyer than a scan's (the lens's blur and stray light), unevenly over the
//! page. So last, in each square of the page, the darkest print (by its brightness, the mean of
//! red, green and blue) is taken towards `INK_TARGET` by scaling every pixel's distance from
//! white (by at most `INK_KMAX`): white stays white and grey print reads like a scan's. That
//! distance is the brightest channel's, so a strong colour (a red bar, dark by its mean) is not
//! taken for print and keeps its colour; each pixel keeps the ratios of its red, green and blue.
//!
//! Where a flash lit the page (its light over `SPOT_LOW` × the paper's), dividing the light out
//! fades the print inside the spot; there the print is kept as Color Boost keeps it
//! (`pro_model::keep_flash_ink`).
//!
//! Chosen on 40 held-out Real5 photos with shadows and 38 with a flash spot (one page per
//! document, none that any of our models trained on, none of the test pages), against flat-bed
//! scans of the same pages.

use crate::pro_light::{Plane, WORK, flatten_with_spot_in, gaussian, light_fields_rgb, linear_table, morph, reflect, spread};
use crate::pro_model::{SPOT_HIGH, SPOT_LOW, keep_flash_ink};

/// A shadow may be lifted up to this many times its light (and a bright spot taken down to 0.6).
const LIFT_MAX: f32 = 10.0;
const LIFT_MIN: f32 = 0.6;
/// Paper this share of its level or lighter comes out white where a shadow was lifted `LIFT_DEEP`
/// times or more (the lift raises the paper's grain with it), and `WHITE_LIT` where the page was
/// lit (a firm white there eats the edges of thin print); in proportion between.
const WHITE: f32 = 0.75;
const WHITE_LIT: f32 = 0.9;
const LIFT_DEEP: f32 = 2.0;
/// How far one channel's lift may differ from the brightness's: where one channel is near black
/// (a dark edge beyond the page) its noise is not lifted into colour.
const TINT: f32 = 0.3;
/// The light's colour is read on a `CAST_SIDE` square copy blurred by `CAST_SIGMA` pixels there
/// (a quarter of the page's width on each side).
const CAST_SIDE: usize = 128;
const CAST_SIGMA: f64 = 10.0;
/// The print is measured in squares of 1/`INK_BLOCKS` of the page's longer side (8 pixels at
/// least), on the brightness (the mean of red, green and blue) blurred by one pixel.
const INK_BLOCKS: usize = 16;
/// A square's darkest print goes to this share of white...
const INK_TARGET: f32 = 0.15;
/// ...by scaling distances from white by at most this much.
const INK_KMAX: f32 = 3.0;
/// A square whose darkest pixel is lighter than this has no print and takes its neighbours'.
const INK_BLANK: f32 = 0.92;

/// What Remove Shadows did on a page, for the diagnostics log.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct ShadowReport {
    /// Share of the page lifted `LIFT_DEEP` times or more: a deep shadow.
    pub deep: f32,
    /// The paper's share of its level that comes out white where the page was lit.
    pub white_lit: f32,
}

/// The page without its shadows, RGB rows; `None` for an empty or mis-sized page.
pub fn render(pixels: &[u8], w: usize, h: usize) -> Option<Vec<u8>> {
    render_with(pixels, w, h, true).map(|(out, _)| out)
}

/// [`render`] with Scanner testing's switch (#1114): `soft_white` off makes paper white from
/// `WHITE` of its level all over the page, as before; and what it did.
pub fn render_with(pixels: &[u8], w: usize, h: usize, soft_white: bool) -> Option<(Vec<u8>, ShadowReport)> {
    if w == 0 || h == 0 || w.checked_mul(h)?.checked_mul(3)? != pixels.len() {
        return None;
    }
    let rgb = pixels.as_chunks::<3>().0;
    let ((bright, level), channels) = light_fields_rgb(rgb, w, h);
    let (field_level, level) = (level, level.max(1.0));
    let lift = Plane { w: WORK, h: WORK, v: bright.v.iter().map(|f| (level / f.max(1.0)).clamp(LIFT_MIN, LIFT_MAX)).collect() };
    let mut gains = Vec::with_capacity(3);
    let mut whites = [0f32; 3];
    for (c, (field, channel_level)) in channels.iter().enumerate() {
        let channel_level = channel_level.max(1.0);
        // each channel's light as a share of the brightest channel's, at a coarse scale
        let share = coarse(&Plane { w: WORK, h: WORK, v: field.v.iter().zip(&bright.v).map(|(f, b)| f / b.max(1.0)).collect() });
        let paper_share = channel_level / level;
        let gain: Vec<f32> =
            lift.v.iter().zip(&share.v).map(|(&g, &s)| (g * paper_share / s.max(1e-3)).clamp(g * (1.0 - TINT), g * (1.0 + TINT))).collect();
        gains.push(Plane { w: WORK, h: WORK, v: gain });
        whites[c] = channel_level;
    }
    let white_lit = if soft_white { WHITE_LIT } else { WHITE };
    for gain in gains.iter_mut() {
        for (g, l) in gain.v.iter_mut().zip(&lift.v) {
            *g /= white_lit + (WHITE - white_lit) * ((l - 1.0) / (LIFT_DEEP - 1.0)).clamp(0.0, 1.0);
        }
    }
    let deep = lift.v.iter().filter(|&&l| l >= LIFT_DEEP).count() as f32 / lift.v.len() as f32;
    let mut out = vec![0u8; w * h * 3];
    for (c, gain) in gains.iter().enumerate() {
        let white = whites[c];
        spread(gain, w, h, |i, g| {
            let x = (f32::from(rgb[i][c]) * g / white).clamp(0.0, 1.0);
            out[i * 3 + c] = (x * 255.0 + 0.5) as u8;
        });
    }
    darken_print(&mut out, w, h);
    // a flash spot's print, faded by the division, is kept (only on a page that has one)
    if bright.v.iter().any(|f| f / level > SPOT_LOW) {
        let (flat, spot) = flatten_with_spot_in(rgb, w, h, &bright, field_level, SPOT_LOW, SPOT_HIGH);
        keep_flash_ink(&flat, &spot, w, h, &mut out);
    }
    Some((out, ShadowReport { deep, white_lit }))
}

/// Each square's darkest print towards `INK_TARGET`: every pixel's distance from white (its
/// brightest channel's) scaled by `(1 - INK_TARGET) / (1 - darkest)`, 1 to `INK_KMAX`, that scale
/// smoothed across squares.
fn darken_print(out: &mut [u8], w: usize, h: usize) {
    let block = (w.max(h) / INK_BLOCKS).max(8);
    let (gw, gh) = (w.div_ceil(block), h.div_ceil(block));
    let luma = |px: &[u8]| (f32::from(px[0]) / 255.0 + f32::from(px[1]) / 255.0 + f32::from(px[2]) / 255.0) / 3.0;
    // the darkest of the brightness blurred by one pixel (OpenCV's `GaussianBlur`, σ 1), row by
    // row: the rows a blurred row needs are kept, blurred across, in a ring
    let taps = gaussian_taps(1.0);
    let (n, r) = (taps.len(), (taps.len() / 2) as isize);
    let mut ring = vec![vec![0f32; w]; n];
    let mut held = vec![usize::MAX; n];
    let mut plain = vec![0f32; w];
    let mut darkest = vec![f32::INFINITY; gw * gh];
    for y in 0..h {
        for t in 0..n {
            let sy = reflect(y as isize + t as isize - r, h);
            if held[sy % n] != sy {
                for (x, v) in plain.iter_mut().enumerate() {
                    *v = luma(&out[(sy * w + x) * 3..(sy * w + x) * 3 + 3]);
                }
                for (x, v) in ring[sy % n].iter_mut().enumerate() {
                    *v = taps.iter().enumerate().map(|(k, &tap)| tap * plain[reflect(x as isize + k as isize - r, w)]).sum();
                }
                held[sy % n] = sy;
            }
        }
        let row = (y / block) * gw;
        for x in 0..w {
            let v: f32 = taps.iter().enumerate().map(|(t, &tap)| tap * ring[reflect(y as isize + t as isize - r, h) % n][x]).sum();
            let b = row + x / block;
            darkest[b] = darkest[b].min(v);
        }
    }
    // a square with no print takes its nearest print's (no grey step at a square's edge)
    let mut darkest = Plane { w: gw, h: gh, v: darkest };
    for _ in 0..3 {
        let near = morph(&darkest, &[1, 1, 1], false);
        for (v, n) in darkest.v.iter_mut().zip(&near.v) {
            if *v > INK_BLANK {
                *v = *n;
            }
        }
    }
    let scale = Plane { w: gw, h: gh, v: darkest.v.iter().map(|d| ((1.0 - INK_TARGET) / (1.0 - d).max(1e-3)).clamp(1.0, INK_KMAX)).collect() };
    let scale = gaussian(&scale, 1.0);
    let (xs, ys) = (linear_table(gw, w), linear_table(gh, h));
    for (y, &(sy, fy)) in ys.iter().enumerate() {
        let sy1 = (sy + 1).min(gh - 1);
        for (x, &(sx, fx)) in xs.iter().enumerate() {
            let sx1 = (sx + 1).min(gw - 1);
            let at = |yy: usize, xx: usize| scale.v[yy * gw + xx];
            let upper = at(sy, sx) + (at(sy, sx1) - at(sy, sx)) * fx;
            let k = upper + (at(sy1, sx) + (at(sy1, sx1) - at(sy1, sx)) * fx - upper) * fy;
            let px = &mut out[(y * w + x) * 3..(y * w + x) * 3 + 3];
            let bright = f32::from(px[0].max(px[1]).max(px[2])) / 255.0;
            let ratio = (1.0 - (1.0 - bright) * k).clamp(0.0, 1.0) / bright.max(1e-3);
            for v in px.iter_mut() {
                *v = ((f32::from(*v) / 255.0 * ratio).clamp(0.0, 1.0) * 255.0 + 0.5) as u8;
            }
        }
    }
}

/// OpenCV's Gaussian taps for `sigma` (as [`gaussian`] makes them).
fn gaussian_taps(sigma: f64) -> Vec<f32> {
    let k = ((sigma * 8.0 + 1.0).round_ties_even() as usize) | 1;
    let c = (k / 2) as f64;
    let raw: Vec<f64> = (0..k).map(|i| (-(i as f64 - c).powi(2) / (2.0 * sigma * sigma)).exp()).collect();
    let sum: f64 = raw.iter().sum();
    raw.iter().map(|v| (v / sum) as f32).collect()
}

/// A 512 × 512 plane's coarse version: the mean of each 4 × 4 square, blurred, and spread back
/// (OpenCV's `INTER_AREA` down, `GaussianBlur`, `INTER_LINEAR` up).
fn coarse(p: &Plane) -> Plane {
    let k = WORK / CAST_SIDE;
    let mut small = Plane { w: CAST_SIDE, h: CAST_SIDE, v: vec![0.0; CAST_SIDE * CAST_SIDE] };
    for y in 0..CAST_SIDE {
        for x in 0..CAST_SIDE {
            let mut sum = 0.0f64;
            for dy in 0..k {
                for dx in 0..k {
                    sum += f64::from(p.v[(y * k + dy) * WORK + x * k + dx]);
                }
            }
            small.v[y * CAST_SIDE + x] = (sum / (k * k) as f64) as f32;
        }
    }
    let small = gaussian(&small, CAST_SIGMA);
    let table = linear_table(CAST_SIDE, WORK);
    let mut out = Plane { w: WORK, h: WORK, v: vec![0.0; WORK * WORK] };
    for (y, &(sy, fy)) in table.iter().enumerate() {
        let sy1 = (sy + 1).min(CAST_SIDE - 1);
        for (x, &(sx, fx)) in table.iter().enumerate() {
            let sx1 = (sx + 1).min(CAST_SIDE - 1);
            let at = |yy: usize, xx: usize| small.v[yy * CAST_SIDE + xx];
            let upper = at(sy, sx) + (at(sy, sx1) - at(sy, sx)) * fx;
            let lower = at(sy1, sx) + (at(sy1, sx1) - at(sy1, sx)) * fx;
            out.v[y * WORK + x] = upper + (lower - upper) * fy;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::{WHITE, WHITE_LIT, render, render_with};

    /// A page lit from the left, its right half in a bluish shadow, with dark print and a
    /// small blue box (a mid blue: one paler than `WHITE` of the paper comes out white).
    fn page(w: usize, h: usize) -> Vec<u8> {
        let mut out = Vec::with_capacity(w * h * 3);
        for y in 0..h {
            for x in 0..w {
                let print = y % 40 < 4 && x % 13 < 8;
                let boxed = (100..160).contains(&x) && (300..360).contains(&y);
                let mut c: [f32; 3] = if print {
                    [40.0, 40.0, 45.0]
                } else if boxed {
                    [110.0, 150.0, 230.0]
                } else {
                    [235.0, 230.0, 220.0]
                };
                if x >= w / 2 {
                    // the shadow: a third of the light, bluer
                    c = [c[0] * 0.30, c[1] * 0.33, c[2] * 0.40];
                }
                out.extend(c.map(|v| v.round() as u8));
            }
        }
        out
    }

    #[test]
    fn a_shadow_is_lifted_to_white_paper_and_the_print_stays_dark() {
        let (w, h) = (480, 640);
        let out = render(&page(w, h), w, h).unwrap();
        let at = |x: usize, y: usize| [out[(y * w + x) * 3], out[(y * w + x) * 3 + 1], out[(y * w + x) * 3 + 2]];
        for (x, y) in [(60, 20), (400, 20)] {
            let p = at(x, y);
            assert!(p.iter().all(|&v| v >= 245), "paper at ({x}, {y}) {p:?}");
            assert!(p.iter().max().unwrap() - p.iter().min().unwrap() <= 6, "paper at ({x}, {y}) is tinted {p:?}");
        }
        for (x, y) in [(66, 41), (404, 41)] {
            let p = at(x, y);
            assert!(p.iter().all(|&v| v < 90), "print at ({x}, {y}) {p:?}");
        }
    }

    #[test]
    fn a_coloured_box_keeps_its_colour() {
        let (w, h) = (480, 640);
        let out = render(&page(w, h), w, h).unwrap();
        let p = [out[(330 * w + 130) * 3], out[(330 * w + 130) * 3 + 1], out[(330 * w + 130) * 3 + 2]];
        assert!(i32::from(p[2]) - i32::from(p[0]) >= 25, "the box went grey {p:?}");
    }

    /// Grey print (a soft photo) on even grey paper comes out darker: at 150 on paper at 230 it
    /// would be 222 with the paper taken to white, and the print's scale (at most 3) takes it to
    /// about 156.
    #[test]
    fn grey_print_comes_out_dark_and_the_paper_white() {
        let (w, h) = (480, 640);
        let mut page = Vec::with_capacity(w * h * 3);
        for y in 0..h {
            for x in 0..w {
                let print = y % 40 < 8 && x % 13 < 8;
                page.extend(if print { [150u8, 150, 150] } else { [230, 230, 230] });
            }
        }
        let out = render(&page, w, h).unwrap();
        let at = |x: usize, y: usize| [out[(y * w + x) * 3], out[(y * w + x) * 3 + 1], out[(y * w + x) * 3 + 2]];
        let print = at(66, 44);
        assert!(print.iter().all(|&v| v < 170), "print {print:?}");
        let paper = at(60, 25);
        assert!(paper.iter().all(|&v| v >= 245), "paper {paper:?}");
    }

    /// A strong red bar beside grey print (where the print's scale is at its most) stays red: it
    /// is not darkened as print would be.
    #[test]
    fn a_red_bar_beside_grey_print_stays_red() {
        let (w, h) = (480, 640);
        let mut page = Vec::with_capacity(w * h * 3);
        for y in 0..h {
            for x in 0..w {
                let print = y % 40 < 8 && x % 13 < 8 && y < 300;
                let bar = (320..340).contains(&y);
                page.extend(if bar {
                    [200u8, 30, 30]
                } else if print {
                    [150, 150, 150]
                } else {
                    [235, 230, 220]
                });
            }
        }
        let out = render(&page, w, h).unwrap();
        let i = (330 * w + 240) * 3;
        let red = [out[i], out[i + 1], out[i + 2]];
        assert!(red[0] >= 200 && red[1] < 90 && red[2] < 90, "the bar {red:?}");
    }

    #[test]
    fn thin_print_keeps_its_edges_where_lit_and_grain_goes_white_in_a_deep_shadow() {
        // lit paper on the left, a third of the light on the right; print with a one-pixel edge
        // at 0.8 of the paper under it, and specks of grain at 0.8 of the paper
        let (w, h) = (480, 640);
        let paper = [230.0f32, 228.0, 222.0];
        let mut page = Vec::with_capacity(w * h * 3);
        for y in 0..h {
            for x in 0..w {
                let share = if y % 40 < 4 && x % 13 < 8 {
                    0.18
                } else if (y % 40 == 4 && x % 13 < 8) || (y % 40 == 20 && x % 17 == 0) {
                    0.8
                } else {
                    1.0
                };
                let light = if x >= w / 2 { 0.3 } else { 1.0 };
                page.extend(paper.map(|v| (v * share * light).round() as u8));
            }
        }
        let out = render(&page, w, h).unwrap();
        let mean = |x: usize, y: usize| out[(y * w + x) * 3..(y * w + x) * 3 + 3].iter().map(|&v| f32::from(v)).sum::<f32>() / 3.0;
        // the edge of print where the page was lit stays grey...
        assert!(mean(67, 204) < 245.0, "lit edge {}", mean(67, 204));
        // ...and grain where a deep shadow was lifted goes white
        assert!(mean(306, 220) > 250.0, "shadow grain {}", mean(306, 220));
        // the report: half the page was in a deep shadow
        let (same, report) = render_with(&page, w, h, true).unwrap();
        assert_eq!(same, out);
        assert!((report.deep - 0.5).abs() < 0.05 && report.white_lit == WHITE_LIT, "{report:?}");
        // Scanner testing's switch off: one firm white over the whole page, as before, and the lit
        // edge goes lighter
        let (firm, report) = render_with(&page, w, h, false).unwrap();
        let firm_mean = |x: usize, y: usize| firm[(y * w + x) * 3..(y * w + x) * 3 + 3].iter().map(|&v| f32::from(v)).sum::<f32>() / 3.0;
        assert_eq!(report.white_lit, WHITE);
        assert!(firm_mean(67, 204) > mean(67, 204), "firm {} soft {}", firm_mean(67, 204), mean(67, 204));
    }

    #[test]
    fn empty_or_mis_sized_pages_are_refused() {
        assert!(render(&[], 0, 0).is_none());
        assert!(render(&[1, 2, 3], 2, 2).is_none());
    }
}
