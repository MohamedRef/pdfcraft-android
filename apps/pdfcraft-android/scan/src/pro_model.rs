//! Pro Scan's own network: white paper and dark, fine print from a phone photo of a page.
//!
//! It was trained on pairs of phone photos and flat-bed scans of the same pages (the scan is the
//! goal, never another scanner app's output). The page's light is evened out first
//! ([`crate::pro_light`]); then
//!
//! 1. `scan-pro-grid.onnx` looks at a 256 × 256 copy of the page and answers with a bilateral
//!    grid: 16 × 16 places on the page, 8 levels of brightness, and for each a 3 × 4 colour
//!    matrix;
//! 2. every pixel takes the matrix for its place and its brightness (the "guide" below), blended
//!    between the eight nearest cells of the grid, and is multiplied by it;
//! 3. `scan-pro-edge.onnx` adds a residual to the lightness that sharpens stroke edges and keeps
//!    the paper's relief and the camera's grain from turning into dots: three 3 × 3 layers on the
//!    lightness, beside a branch that also looks at a 4 × 4 averaged copy (about 20 pixels
//!    around), which tells the many parallel ridges of raking-lit paper from a stroke of ink.
//!
//! The guide's constants are part of the trained model: they belong to the two files pinned in
//! [`crate::models`].
//!
//! Color Boost's own network ([`color`]) is the same design trained for a colour scan: white
//! paper with the page's colours kept. Its light is evened out the same way, its grid comes from
//! `scan-color-grid.onnx` with its own guide, and it has no edge network.

use std::sync::Arc;

use rten_tensor::NdTensor;
use rten_tensor::prelude::*;

use crate::models::{COLOR_GRID, ModelState, PRO_EDGE, PRO_GRID, load, state};

/// The side of the copy the grid network sees.
const SIDE: usize = 256;
/// The grid's cells across and down, and its brightness levels.
const CELLS: usize = 16;
const BINS: usize = 8;
/// The guide: brightness as a network learned to read it (a weighted sum of the channels and a
/// curve of 16 ramps). Each network has its own.
struct Guide {
    mix: [f32; 3],
    bias: f32,
    slopes: [f32; 16],
}
/// Pro Scan's guide, for `scan-pro-grid.onnx`.
const PRO_GUIDE: Guide = Guide {
    mix: [0.29141849279403687, 0.5632986426353455, 0.0840415358543396],
    bias: -0.004656784702092409,
    slopes: [
        0.9821056723594666,
        -0.02091532200574875,
        -0.023831136524677277,
        -0.027710001915693283,
        -0.03360128775238991,
        -0.03676367923617363,
        -0.023768531158566475,
        -0.012592493556439877,
        0.012220005504786968,
        0.0834796130657196,
        0.08374011516571045,
        0.013301861472427845,
        0.10299162566661835,
        0.07424280792474747,
        0.05104285106062889,
        -0.02060919627547264,
    ],
};
/// Color Boost's guide, for `scan-color-grid.onnx`.
const COLOR_GUIDE: Guide = Guide {
    mix: [0.297_807_13, 0.572_818_64, 0.095_709_64],
    bias: 0.001_965_508,
    slopes: [
        0.992_948_7,
        -0.009_288_255,
        -0.011_105_505,
        -0.013_144_488,
        -0.015_084_435,
        -0.016_156_377,
        -0.012_480_152,
        -0.009_804_566,
        0.007_194_767,
        0.046_490_375,
        0.076_785_37,
        -0.001_387_903_6,
        -0.003_112_729_2,
        0.065_995_77,
        0.035_126_947,
        -0.047_619_91,
    ],
};
/// The lightness the edge network reads.
const LUMA: [f32; 3] = [0.299, 0.587, 0.114];
/// Rows of the page the edge network runs on at a time, and the rows past them it needs: its
/// context branch looks about 20 pixels around (3 × 3 layers on a 4 × 4 averaged copy). Both are
/// multiples of [`EDGE_STEP`], so every band's 4 × 4 cells sit on the same page-wide grid.
const BAND: usize = 256;
const HALO: usize = 24;
/// The edge network averages 4 × 4 cells: it takes heights and widths in multiples of 4, so a
/// band is padded to them (its last row and column repeated) and the padding dropped after.
const EDGE_STEP: usize = 4;
/// Dark strokes whose colour the network dropped get it back: a stroke this dark (lightness 0–1)
/// or darker, whose input colour spread is over `INK_CHROMA` and more than twice the output's.
const INK_DARK: f32 = 0.45;
const INK_CHROMA: f32 = 0.2;
/// Output this light is paper; the input's colour there is the light's tint, not ink.
const PAPER: f32 = 0.9;
/// A flash spot: the light over `SPOT_LOW` × the paper level counts in part, from `SPOT_HIGH` ×
/// fully. Only a strong spot: brightly lit pages, which the network renders well, are left alone.
pub(crate) const SPOT_LOW: f32 = 1.6;
pub(crate) const SPOT_HIGH: f32 = 1.8;
/// Ink inside a flash spot, read from the light-removed photo within this share of the page's
/// long side: each pixel's place between the darkest and lightest near it, `v`, is ink
/// `(v - FLASH_INK_A) / (FLASH_INK_B - FLASH_INK_A)` (0 black, 1 white), wherever the light near
/// it spans over `FLASH_CONTRAST` of the lightest (more fully over the next tenth): a stroke, not
/// bare paper. Chosen on held-out pages the network never trained on (never the test pages): the
/// most ink back on 38 with strong flash spots, less the ink lost on 39 brightly lit ones.
const FLASH_REACH: f32 = 0.004;
const FLASH_INK_A: f32 = 0.1;
const FLASH_INK_B: f32 = 0.7;
const FLASH_CONTRAST: f32 = 0.2;
/// How many times the photo's grain (what a 3 × 3 median takes away, over twice the reach) a
/// pixel must be darker than the paper next to it before it counts as ink (fully from two more):
/// a glittering spot's grain is not print. Chosen the same way, on the same held-out pages.
const FLASH_GUARD: f32 = 2.0;
/// The paper a pixel is measured against is found over this many reaches each way. Chosen on the
/// same held-out pages, and on 40 with shadows: as much ink back as the lightest paper near a pixel
/// gave, without the dark lines it drew along a beam of light's edges.
const FLASH_PAPER: usize = 3;

/// Whether both files are there and are the pinned ones.
pub fn ready() -> bool {
    state(PRO_GRID) == ModelState::Ready && state(PRO_EDGE) == ModelState::Ready
}

/// Pro Scan of an RGB page; `None` when a model file is missing or the page is empty.
pub fn apply(pixels: &[[u8; 3]], w: usize, h: usize) -> Option<Vec<u8>> {
    apply_with(pixels, w, h, crate::pro_light::LightOptions::default()).map(|(out, _)| out)
}

/// [`apply`] with Scanner testing's switches for the light step, and what the light step found.
pub fn apply_with(pixels: &[[u8; 3]], w: usize, h: usize, light: crate::pro_light::LightOptions) -> Option<(Vec<u8>, crate::pro_light::LightReport)> {
    if w == 0 || h == 0 || pixels.len() != w.checked_mul(h)? {
        return None;
    }
    let (grid_model, edge_model) = (load(PRO_GRID)?, load(PRO_EDGE)?);
    let (flat, report) = crate::pro_light::flatten_with(pixels, w, h, light);
    let grid = run_grid(&grid_model, &crate::pro_light::area_resize_rgb(&flat, w, h, SIDE, SIDE))?;
    let threads = std::thread::available_parallelism().map_or(1, usize::from).min(8);
    let mut out = vec![0u8; w * h * 3];
    for top in (0..h).step_by(BAND) {
        let bottom = (top + BAND).min(h);
        let (y0, y1) = (top.saturating_sub(HALO), (bottom + HALO).min(h));
        let corrected = slice_rows(&flat, w, h, y0..y1, &grid, &PRO_GUIDE, threads);
        let lightness: Vec<f32> = corrected.iter().map(|c| c[0] * LUMA[0] + c[1] * LUMA[1] + c[2] * LUMA[2]).collect();
        let residual = run_edge(&edge_model, lightness, y1 - y0, w)?;
        for y in top..bottom {
            let row = (y - y0) * w;
            for x in 0..w {
                let (c, r) = (corrected[row + x], residual[row + x]);
                let px = &mut out[(y * w + x) * 3..(y * w + x) * 3 + 3];
                for (o, v) in px.iter_mut().zip(c) {
                    *o = ((v + r).clamp(0.0, 1.0) * 255.0).round_ties_even() as u8;
                }
            }
        }
    }
    keep_ink_colour(&flat, &mut out);
    Some((out, report))
}

/// Whether Color Boost's file is there and is the pinned one.
pub fn color_ready() -> bool {
    state(COLOR_GRID) == ModelState::Ready
}

/// Color Boost of an RGB page: white paper, the page's colours kept. `None` when the model file
/// is missing or the page is empty. The grid alone: each pixel is its matrix times the pixel.
pub fn color(pixels: &[[u8; 3]], w: usize, h: usize) -> Option<Vec<u8>> {
    if w == 0 || h == 0 || pixels.len() != w.checked_mul(h)? {
        return None;
    }
    let grid_model = load(COLOR_GRID)?;
    let (flat, spot) = crate::pro_light::flatten_with_spot(pixels, w, h, SPOT_LOW, SPOT_HIGH);
    let grid = run_grid(&grid_model, &crate::pro_light::area_resize_rgb(&flat, w, h, SIDE, SIDE))?;
    let threads = std::thread::available_parallelism().map_or(1, usize::from).min(8);
    let mut out = vec![0u8; w * h * 3];
    for top in (0..h).step_by(BAND) {
        let bottom = (top + BAND).min(h);
        let corrected = slice_rows(&flat, w, h, top..bottom, &grid, &COLOR_GUIDE, threads);
        for (o, c) in out[top * w * 3..bottom * w * 3].iter_mut().zip(corrected.iter().flatten()) {
            *o = (c.clamp(0.0, 1.0) * 255.0).round_ties_even() as u8;
        }
    }
    keep_flash_ink(&flat, &spot, w, h, &mut out);
    Some(out)
}

/// A flash spot's light lies over the print and flattens its contrast, and the network, which
/// reads the brightness of the page, makes much of that print paper. Inside the spot each pixel
/// gets at least as dark as the stroke it is part of in the light-removed photo, hue kept.
/// Only where the pixel is darker than the paper next to it by more than the photo's grain
/// (`FLASH_GUARD` × its local spread): a glittering flash spot's grain is not ink.
pub(crate) fn keep_flash_ink(flat: &[[u8; 3]], spot: &[f32], w: usize, h: usize, out: &mut [u8]) {
    use crate::pro_light::{Plane, ellipse, gaussian, morph};
    // only the part of the page around the spot is read
    let (mut x0, mut y0, mut x1, mut y1) = (w, h, 0, 0);
    for (i, _) in spot.iter().enumerate().filter(|&(_, &s)| s > 0.0) {
        let (x, y) = (i % w, i / w);
        (x0, y0, x1, y1) = (x0.min(x), y0.min(y), x1.max(x + 1), y1.max(y + 1));
    }
    if x0 >= x1 {
        return;
    }
    let reach = ((FLASH_REACH * w.max(h) as f32).round() as usize).max(2);
    // the grain is measured over twice the reach, after a blur of 4 pixels each way
    let pad = 3 * reach + 5;
    let (bx0, by0, bx1, by1) = (x0.saturating_sub(pad), y0.saturating_sub(pad), (x1 + pad).min(w), (y1 + pad).min(h));
    let (bw, bh) = (bx1 - bx0, by1 - by0);
    let mut light = Plane { w: bw, h: bh, v: vec![0.0; bw * bh] };
    for y in 0..bh {
        for x in 0..bw {
            light.v[y * bw + x] = luma(flat[(by0 + y) * w + bx0 + x].map(f32::from));
        }
    }
    let element = ellipse(2 * reach + 1);
    let darkest = morph(&light, &element, false);
    let lightest = morph(&light, &element, true);
    let smooth = gaussian(&light, 1.0);
    // the paper under a pixel: the lightest near it, then the darkest near that, over
    // `FLASH_PAPER` reaches (a closing). A stroke, with paper on both sides, is darker than it; the
    // dark side of a light's sharp edge (a beam of sunlight) is not, and is not taken for ink
    let wide = ellipse(2 * FLASH_PAPER * reach + 1);
    let paper = morph(&morph(&smooth, &wide, true), &wide, false);
    // the grain: what a 3 × 3 median takes away (it keeps a stroke's edges, so they are not grain)
    let middle = median3(&light);
    let grain = Plane { w: bw, h: bh, v: light.v.iter().zip(&middle.v).map(|(a, b)| (a - b) * (a - b)).collect() };
    let grain = sliding_mean(&grain, 4 * reach + 1);
    for y in y0..y1 {
        for x in x0..x1 {
            let hot = spot[y * w + x];
            if hot <= 0.0 {
                continue;
            }
            let b = (y - by0) * bw + x - bx0;
            let (low, high) = (darkest.v[b], lightest.v[b].max(1.0));
            let mut gate = (((high - low) / high - FLASH_CONTRAST) / 0.1).clamp(0.0, 1.0);
            if gate <= 0.0 {
                continue;
            }
            let spread = grain.v[b].max(0.0).sqrt() + 1.0;
            gate *= (((paper.v[b] - smooth.v[b]) / spread - FLASH_GUARD) / 2.0).clamp(0.0, 1.0);
            if gate <= 0.0 {
                continue;
            }
            let v = (light.v[b] - low) / (high - low).max(1.0);
            let ink = ((v - FLASH_INK_A) / (FLASH_INK_B - FLASH_INK_A)).clamp(0.0, 1.0) * 255.0;
            let px = &mut out[(y * w + x) * 3..(y * w + x) * 3 + 3];
            let now = luma([px[0], px[1], px[2]].map(f32::from));
            let target = now - hot * gate * (now - ink).max(0.0);
            let scale = target / now.max(1e-3);
            for c in px.iter_mut() {
                *c = (f32::from(*c) * scale + 0.5).clamp(0.0, 255.0) as u8;
            }
        }
    }
}

/// OpenCV's `medianBlur` of a float plane with a 3 × 3 square, borders repeated.
fn median3(p: &crate::pro_light::Plane) -> crate::pro_light::Plane {
    let (w, h) = (p.w, p.h);
    let at = |x: isize, y: isize| p.v[y.clamp(0, h as isize - 1) as usize * w + x.clamp(0, w as isize - 1) as usize];
    let mut v = vec![0.0f32; w * h];
    for y in 0..h as isize {
        for x in 0..w as isize {
            let mut nine = [0.0f32; 9];
            for (i, n) in nine.iter_mut().enumerate() {
                *n = at(x + i as isize % 3 - 1, y + i as isize / 3 - 1);
            }
            v[y as usize * w + x as usize] = *nine.select_nth_unstable_by(4, f32::total_cmp).1;
        }
    }
    crate::pro_light::Plane { w, h, v }
}

/// OpenCV's `blur` (the mean of the `k` × `k` square, borders reflected) with a running sum, so
/// a wide square costs no more than a narrow one.
fn sliding_mean(p: &crate::pro_light::Plane, k: usize) -> crate::pro_light::Plane {
    use crate::pro_light::reflect;
    let (w, h, r) = (p.w, p.h, (k / 2) as isize);
    let line_mean = |get: &dyn Fn(usize) -> f32, n: usize, put: &mut dyn FnMut(usize, f32)| {
        let mut sum: f64 = (-r..=r).map(|i| f64::from(get(reflect(i, n)))).sum();
        for i in 0..n as isize {
            put(i as usize, (sum / k as f64) as f32);
            sum += f64::from(get(reflect(i + r + 1, n))) - f64::from(get(reflect(i - r, n)));
        }
    };
    let mut across = vec![0.0f32; w * h];
    for y in 0..h {
        line_mean(&|x| p.v[y * w + x], w, &mut |x, v| across[y * w + x] = v);
    }
    let mut out = vec![0.0f32; w * h];
    for x in 0..w {
        line_mean(&|y| across[y * w + x], h, &mut |y, v| out[y * w + x] = v);
    }
    crate::pro_light::Plane { w, h, v: out }
}

fn luma(rgb: [f32; 3]) -> f32 {
    rgb[0] * LUMA[0] + rgb[1] * LUMA[1] + rgb[2] * LUMA[2]
}

fn spread(rgb: [f32; 3]) -> f32 {
    rgb[0].max(rgb[1]).max(rgb[2]) - rgb[0].min(rgb[1]).min(rgb[2])
}

/// The network learned that dark print is black, and most dark print it saw was; a blue pen's
/// stroke came out black too. Where a dark stroke's colour was dropped, the input's colour (with
/// the light's tint taken out: the paper's colour is the tint) is put back around the network's
/// lightness.
fn keep_ink_colour(flat: &[[u8; 3]], out: &mut [u8]) {
    let mut hist = [[0u32; 256]; 3];
    let mut paper = 0u32;
    for (p, o) in flat.iter().zip(out.as_chunks::<3>().0) {
        if luma(o.map(|v| f32::from(v) / 255.0)) > PAPER {
            for (h, &v) in hist.iter_mut().zip(p) {
                h[v as usize] += 1;
            }
            paper += 1;
        }
    }
    let tint = if paper > 1000 {
        hist.map(|h| {
            let mut seen = 0;
            h.iter()
                .position(|&n| {
                    seen += n;
                    seen * 2 > paper
                })
                .unwrap_or(255) as f32
                / 255.0
        })
    } else {
        [1.0; 3]
    };
    let mean = (tint[0] + tint[1] + tint[2]) / 3.0;
    let balance = tint.map(|t| mean / t.max(1e-3));
    for (p, o) in flat.iter().zip(out.as_chunks_mut::<3>().0) {
        let now = o.map(|v| f32::from(v) / 255.0);
        let light = luma(now);
        if light >= INK_DARK {
            continue;
        }
        let input: [f32; 3] = std::array::from_fn(|c| (f32::from(p[c]) / 255.0 * balance[c]).clamp(0.0, 1.0));
        let colour = spread(input);
        if colour > INK_CHROMA && spread(now) < 0.5 * colour {
            let base = luma(input);
            for (v, i) in o.iter_mut().zip(input) {
                *v = ((light + i - base).clamp(0.0, 1.0) * 255.0).round_ties_even() as u8;
            }
        }
    }
}

/// The grid network on the 256 × 256 copy: 12 × 8 × 16 × 16 numbers (matrix entry, level, row,
/// column).
fn run_grid(model: &Arc<rten::Model>, thumb: &[[u8; 3]]) -> Option<Vec<f32>> {
    let mut planes = vec![0f32; 3 * SIDE * SIDE];
    for (i, p) in thumb.iter().enumerate() {
        for c in 0..3 {
            planes[c * SIDE * SIDE + i] = f32::from(p[c]) / 255.0;
        }
    }
    let tensor = NdTensor::from_data([1, 3, SIDE, SIDE], planes);
    let [grid] = model.run_n(vec![(*model.input_ids().first()?, tensor.view().into())], [model.node_id("grid").ok()?], None).ok()?;
    let grid: NdTensor<f32, 4> = grid.try_into().ok()?;
    (grid.shape() == [1, 12 * BINS, CELLS, CELLS]).then(|| grid.to_vec())
}

/// The edge network on `rows` × `w` lightness values: the residual to add to each pixel.
fn run_edge(model: &Arc<rten::Model>, lightness: Vec<f32>, rows: usize, w: usize) -> Option<Vec<f32>> {
    let (tall, wide) = (rows.next_multiple_of(EDGE_STEP), w.next_multiple_of(EDGE_STEP));
    let input = if (tall, wide) == (rows, w) { lightness } else { pad(&lightness, rows, w, tall, wide) };
    let tensor = NdTensor::from_data([1, 1, tall, wide], input);
    let [residual] = model.run_n(vec![(*model.input_ids().first()?, tensor.view().into())], [model.node_id("residual").ok()?], None).ok()?;
    let residual: NdTensor<f32, 4> = residual.try_into().ok()?;
    if residual.shape() != [1, 1, tall, wide] {
        return None;
    }
    let residual = residual.to_vec();
    Some(if wide == w { residual[..rows * w].to_vec() } else { residual.chunks(wide).take(rows).flat_map(|line| &line[..w]).copied().collect() })
}

/// `rows` × `w` values grown to `tall` × `wide` by repeating the last row and column.
fn pad(values: &[f32], rows: usize, w: usize, tall: usize, wide: usize) -> Vec<f32> {
    let mut out = Vec::with_capacity(tall * wide);
    for y in 0..tall {
        let line = &values[y.min(rows - 1) * w..][..w];
        out.extend_from_slice(line);
        out.extend(std::iter::repeat_n(line[w - 1], wide - w));
    }
    out
}

/// Each pixel's brightness as the grid reads it, 0–1.
fn guide(g: &Guide, rgb: [f32; 3]) -> f32 {
    let value = rgb[0] * g.mix[0] + rgb[1] * g.mix[1] + rgb[2] * g.mix[2] + g.bias;
    g.slopes.iter().enumerate().map(|(k, s)| s * (value - k as f32 / 16.0).max(0.0)).sum::<f32>().clamp(0.0, 1.0)
}

/// A position along `n` pixels as a place between two of the grid's cells: (first cell, share
/// of the next). The first and last pixels sit on the first and last cells.
fn cell(i: usize, n: usize) -> (usize, f32) {
    let t = if n > 1 { i as f32 / (n - 1) as f32 * (CELLS - 1) as f32 } else { 0.0 };
    let first = (t.floor() as usize).min(CELLS - 2);
    (first, t - first as f32)
}

/// The page's colour-corrected pixels (not yet clamped) for the rows in `rows`.
fn slice_rows(
    flat: &[[u8; 3]],
    w: usize,
    h: usize,
    rows: std::ops::Range<usize>,
    grid: &[f32],
    g: &Guide,
    threads: usize,
) -> Vec<[f32; 3]> {
    let start = rows.start;
    let mut out = vec![[0f32; 3]; rows.len() * w];
    let columns: Vec<(usize, f32)> = (0..w).map(|x| cell(x, w)).collect();
    let per = rows.len().div_ceil(threads.max(1));
    std::thread::scope(|scope| {
        for (part, chunk) in out.chunks_mut(per * w).enumerate() {
            let columns = &columns;
            scope.spawn(move || {
                for (r, line) in chunk.chunks_mut(w).enumerate() {
                    let y = start + part * per + r;
                    slice_row(&flat[y * w..(y + 1) * w], cell(y, h), columns, grid, g, line);
                }
            });
        }
    });
    out
}

/// One row: the grid blended down to this row once, then per pixel across and through the
/// brightness levels.
fn slice_row(pixels: &[[u8; 3]], (gy, fy): (usize, f32), columns: &[(usize, f32)], grid: &[f32], g: &Guide, out: &mut [[f32; 3]]) {
    // here[column][entry][level]
    let mut here = vec![[[0f32; BINS]; 12]; CELLS];
    for (gx, column) in here.iter_mut().enumerate() {
        for (entry, levels) in column.iter_mut().enumerate() {
            for (level, v) in levels.iter_mut().enumerate() {
                let at = |row: usize| grid[((entry * BINS + level) * CELLS + row) * CELLS + gx];
                *v = at(gy) + (at(gy + 1) - at(gy)) * fy;
            }
        }
    }
    for ((px, &(gx, fx)), o) in pixels.iter().zip(columns).zip(out) {
        let rgb = px.map(|c| f32::from(c) / 255.0);
        let z = guide(g, rgb) * (BINS - 1) as f32;
        let level = (z.floor() as usize).min(BINS - 2);
        let fz = z - level as f32;
        let mut m = [0f32; 12];
        for (entry, v) in m.iter_mut().enumerate() {
            let (left, right) = (&here[gx][entry], &here[gx + 1][entry]);
            let low = left[level] + (right[level] - left[level]) * fx;
            let high = left[level + 1] + (right[level + 1] - left[level + 1]) * fx;
            *v = low + (high - low) * fz;
        }
        for (c, v) in o.iter_mut().enumerate() {
            *v = m[c * 4] * rgb[0] + m[c * 4 + 1] * rgb[1] + m[c * 4 + 2] * rgb[2] + m[c * 4 + 3];
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{BAND, BINS, CELLS, COLOR_GUIDE, EDGE_STEP, HALO, PRO_GUIDE, apply, cell, color, color_ready, guide, keep_flash_ink, pad, ready, slice_row};

    #[test]
    fn a_band_is_padded_with_its_last_row_and_column() {
        let values = [1.0, 2.0, 3.0, 4.0, 5.0, 6.0];
        assert_eq!(
            pad(&values, 2, 3, 4, 4),
            [1.0, 2.0, 3.0, 3.0, 4.0, 5.0, 6.0, 6.0, 4.0, 5.0, 6.0, 6.0, 4.0, 5.0, 6.0, 6.0]
        );
        assert_eq!(BAND % EDGE_STEP, 0);
        assert_eq!(HALO % EDGE_STEP, 0);
    }

    #[test]
    fn cells_cover_the_page_end_to_end() {
        assert_eq!(cell(0, 100), (0, 0.0));
        let (first, share) = cell(99, 100);
        assert_eq!(first, CELLS - 2);
        assert!((share - 1.0).abs() < 1e-6);
        assert_eq!(cell(0, 1), (0, 0.0));
    }

    #[test]
    fn guide_runs_dark_to_light() {
        for g in [&PRO_GUIDE, &COLOR_GUIDE] {
            assert!(guide(g, [0.0; 3]) < 0.01);
            // white paper is read from the grid's two lightest levels (the curve is learnt: 0.895
            // for Pro Scan's network, where 0.857 is the start of that pair)
            assert!(guide(g, [1.0; 3]) * (BINS - 1) as f32 >= (BINS - 2) as f32);
            assert!(guide(g, [0.5; 3]) > guide(g, [0.3; 3]));
        }
    }

    #[test]
    fn an_identity_grid_keeps_the_pixels() {
        // a grid whose every cell is the identity matrix
        let mut grid = vec![0f32; 12 * BINS * CELLS * CELLS];
        for entry in [0, 5, 10] {
            for i in 0..BINS * CELLS * CELLS {
                grid[entry * BINS * CELLS * CELLS + i] = 1.0;
            }
        }
        let pixels = [[10u8, 128, 250], [0, 0, 0], [255, 255, 255]];
        let columns: Vec<_> = (0..3).map(|x| cell(x, 3)).collect();
        let mut out = vec![[0f32; 3]; 3];
        slice_row(&pixels, cell(1, 5), &columns, &grid, &PRO_GUIDE, &mut out);
        for (o, p) in out.iter().zip(pixels) {
            for (v, c) in o.iter().zip(p) {
                assert!((v - f32::from(c) / 255.0).abs() < 1e-5);
            }
        }
    }

    #[test]
    fn a_page_comes_out_white_with_dark_print() {
        if !ready() {
            return;
        }
        let (w, h) = (300, 400);
        // grey-lit paper with a dark bar of "print" across it
        let page: Vec<[u8; 3]> =
            (0..w * h).map(|i| if (i / w) % 40 < 4 && (i % w) > 30 && (i % w) < 270 { [70, 66, 60] } else { [196, 190, 178] }).collect();
        let out = apply(&page, w, h).expect("models are ready");
        assert_eq!(out.len(), w * h * 3);
        let paper = &out[(20 * w + 150) * 3..(20 * w + 150) * 3 + 3];
        let print = &out[(1 * w + 150) * 3..(1 * w + 150) * 3 + 3];
        assert!(paper.iter().all(|&v| v > 235), "paper {paper:?}");
        assert!(print.iter().all(|&v| v < 90), "print {print:?}");
        assert_eq!(apply(&page, w, h), Some(out), "the same page gives the same answer");
    }

    #[test]
    fn a_dark_blue_stroke_stays_blue_and_tinted_paper_stays_white() {
        if !ready() {
            return;
        }
        let (w, h) = (300, 400);
        // paper under a cool light, black print and a blue pen's line
        let page: Vec<[u8; 3]> = (0..w * h)
            .map(|i| match ((i / w) % 50, i % w) {
                (0..=3, 30..=270) => [40, 44, 52],
                (20..=22, 30..=270) => [21, 45, 128],
                _ => [170, 196, 205],
            })
            .collect();
        let out = apply(&page, w, h).expect("models are ready");
        let at = |x: usize, y: usize| &out[(y * w + x) * 3..(y * w + x) * 3 + 3];
        let (pen, paper) = (at(150, 21), at(150, 35));
        assert!(i32::from(pen[2]) > i32::from(pen[0]) + 40, "pen {pen:?}");
        assert!(paper.iter().all(|&v| v > 235), "paper {paper:?}");
    }

    #[test]
    fn a_colour_page_keeps_its_colours_and_its_paper_comes_out_white() {
        if !color_ready() {
            return;
        }
        let (w, h) = (300, 400);
        // grey-lit paper, black print and a red band
        let page: Vec<[u8; 3]> = (0..w * h)
            .map(|i| match ((i / w) % 50, i % w) {
                (0..=3, 30..=270) => [40, 40, 44],
                (20..=29, 30..=270) => [190, 40, 40],
                _ => [190, 184, 172],
            })
            .collect();
        let out = color(&page, w, h).expect("the model is ready");
        assert_eq!(out.len(), w * h * 3);
        let at = |x: usize, y: usize| &out[(y * w + x) * 3..(y * w + x) * 3 + 3];
        let (print, red, paper) = (at(150, 1), at(150, 25), at(150, 40));
        assert!(paper.iter().all(|&v| v > 230), "paper {paper:?}");
        assert!(print.iter().all(|&v| v < 100), "print {print:?}");
        assert!(i32::from(red[0]) > i32::from(red[1]) + 60, "red {red:?}");
        assert_eq!(color(&page, w, h), Some(out), "the same page gives the same answer");
    }

    #[test]
    fn faint_print_in_a_flash_spot_comes_back_and_its_paper_stays_white() {
        // a page's width, so the reach and the grain's square are the size they are on a photo
        let (w, h) = (1200, 120);
        // light-removed photo: bright paper, faint strokes (a flash's light over them: 72 % of
        // the paper) every 20 rows; the network made everything paper
        let flat: Vec<[u8; 3]> = (0..w * h).map(|i| if (i / w) % 20 < 3 && (i % w) % 9 < 6 { [180, 180, 184] } else { [250, 250, 250] }).collect();
        let white = vec![255u8; w * h * 3];
        // the spot covers the right half only
        let spot: Vec<f32> = (0..w * h).map(|i| if i % w >= 100 { 1.0 } else { 0.0 }).collect();
        let mut out = white.clone();
        keep_flash_ink(&flat, &spot, w, h, &mut out);
        let at = |x: usize, y: usize| &out[(y * w + x) * 3..(y * w + x) * 3 + 3];
        assert!(at(153, 41).iter().all(|&v| v < 90), "stroke in the spot {:?}", at(153, 41));
        assert!(at(150, 50).iter().all(|&v| v == 255), "paper in the spot {:?}", at(150, 50));
        assert!(at(54, 41).iter().all(|&v| v == 255), "outside the spot {:?}", at(54, 41));
        // no spot, nothing done
        let mut untouched = white.clone();
        keep_flash_ink(&flat, &vec![0.0; w * h], w, h, &mut untouched);
        assert_eq!(untouched, white);
    }

    #[test]
    fn a_glittering_flash_spots_grain_does_not_turn_into_grey_blobs_round_the_print() {
        let (w, h) = (1200, 120);
        // grainy paper (± 20) with strokes 80 darker, every 20 rows, all inside the spot
        let grain = |i: usize| ((i as u64).wrapping_mul(2_654_435_761) >> 7) % 41;
        let flat: Vec<[u8; 3]> = (0..w * h)
            .map(|i| {
                let base = if (i / w) % 20 < 3 && (i % w) % 9 < 6 { 120 } else { 200 };
                [(base + grain(i) as i32 - 20) as u8; 3]
            })
            .collect();
        let mut out = vec![255u8; w * h * 3];
        keep_flash_ink(&flat, &vec![1.0; w * h], w, h, &mut out);
        let at = |x: usize, y: usize| out[(y * w + x) * 3];
        // the print comes back
        let print: Vec<u8> = (100..1100).filter(|x| x % 9 < 6).map(|x| at(x, 41)).collect();
        let dark = print.iter().filter(|&&v| v < 128).count();
        assert!(dark * 10 >= print.len() * 9, "{dark} of {} print pixels came back", print.len());
        // the paper between, even right beside the print, stays white
        let paper: Vec<u8> = (100..1100).flat_map(|x| (44..58).map(move |y| (x, y))).map(|(x, y)| at(x, y)).collect();
        let grey = paper.iter().filter(|&&v| v < 240).count();
        assert!(grey * 100 <= paper.len(), "{grey} of {} paper pixels went grey", paper.len());
    }
}
