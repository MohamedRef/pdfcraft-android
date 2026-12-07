//! PDF Craft's portable document colour model. Rectification supplies the input coordinate
//! system. This stage keeps it intact. Two local white estimates cancel mixed illumination
//! and the fitted response surfaces restore the tone of paper, coloured marks and fine strokes.
use std::sync::OnceLock;

#[path = "magic_pro_tone.rs"]
mod tone;

type Pixel = [u8; 3];

#[derive(Clone, Copy, Default)]
struct Paper {
    white: Pixel,
    mean: Pixel,
}

struct Grid {
    columns: usize,
    cells: Vec<Paper>,
    xs: Vec<Axis>,
    ys: Vec<Axis>,
    global: Pixel,
}

#[derive(Clone, Copy)]
struct Axis {
    first: usize,
    second: usize,
    weight: u32,
}

fn axes(length: usize, size: usize, cells: usize) -> Vec<Axis> {
    (0..length)
        .map(|i| {
            let size = size as u64;
            let position = ((2 * i as u64 + 1).saturating_sub(size) * 128 + size / 2) / size;
            let first = ((position >> 8) as usize).min(cells - 1);
            Axis { first, second: (first + 1).min(cells - 1), weight: (position & 255) as u32 }
        })
        .collect()
}

fn white(histogram: &[u64; 32], count: u64) -> u8 {
    let target = (count * 9).div_ceil(10);
    let mut sum = 0;
    for (index, &frequency) in histogram.iter().enumerate() {
        sum += frequency;
        if sum >= target {
            return (8 * index + 4) as u8;
        }
    }
    252
}

impl Grid {
    fn estimate(pixels: &[Pixel], w: usize, h: usize, divisions: usize) -> Self {
        let size = 5.max(w.min(h) / divisions);
        let columns = w.div_ceil(size);
        let rows = h.div_ceil(size);
        let step = (size / 13).max(1);
        let mut cells = Vec::with_capacity(rows * columns);
        let mut global_hist = [[0u64; 32]; 3];
        let mut total = 0;
        for row in 0..rows {
            for col in 0..columns {
                let mut hist = [[0u64; 32]; 3];
                let mut sums = [0u64; 3];
                let mut count = 0;
                for y in (row * size..h.min((row + 1) * size)).step_by(step) {
                    for x in (col * size..w.min((col + 1) * size)).step_by(step) {
                        for (c, v) in pixels[y * w + x].into_iter().enumerate() {
                            hist[c][usize::from(v / 8)] += 1;
                            sums[c] += u64::from(v);
                        }
                        count += 1;
                    }
                }
                for (global, local) in global_hist.iter_mut().zip(&hist) {
                    for (g, n) in global.iter_mut().zip(local) {
                        *g += n;
                    }
                }
                total += count;
                cells.push(Paper { white: hist.map(|v| white(&v, count)), mean: sums.map(|s| ((s + count / 2) / count) as u8) });
            }
        }
        Self { columns, cells, xs: axes(w, size, columns), ys: axes(h, size, rows), global: global_hist.map(|hist| white(&hist, total)) }
    }

    #[inline]
    fn surrounding(&self, x: Axis, y: Axis) -> [Paper; 4] {
        let upper = y.first * self.columns;
        let lower = y.second * self.columns;
        [self.cells[upper + x.first], self.cells[upper + x.second], self.cells[lower + x.first], self.cells[lower + x.second]]
    }
}

#[inline]
fn interpolate(values: [u8; 4], wx: u32, wy: u32) -> i32 {
    let [a, b, c, d] = values.map(u32::from);
    let top = a * (256 - wx) + b * wx;
    let bottom = c * (256 - wx) + d * wx;
    ((top * (256 - wy) + bottom * wy + 32768) >> 16) as i32
}

/// Expand the small fitted grids once. Each entry is a signed channel correction in 1/64 levels.
struct Surface {
    low: i32,
    high: i32,
    stride: usize,
    values: Vec<i16>,
}

impl Surface {
    fn new(knots: &[i16], signal_step: usize, context_step: usize, low: i32, high: i32) -> Self {
        let stride = (high - low + 1) as usize;
        let columns = (stride - 1) / context_step + 1;
        let mut values = Vec::with_capacity(256 * stride);
        for signal in 0..256 {
            for context in 0..stride {
                let iy = signal / signal_step;
                let ix = (context / context_step).min(columns - 2);
                let fy = (signal - iy * signal_step) as i32;
                let fx = (context - ix * context_step) as i32;
                let offset = iy * columns + ix;
                let corner = |i: usize| i32::from(knots[i]);
                let sx = context_step as i32;
                let sy = signal_step as i32;
                let a = corner(offset) * (sx - fx) + corner(offset + 1) * fx;
                let b = corner(offset + columns) * (sx - fx) + corner(offset + columns + 1) * fx;
                values.push(((8 * (a * (sy - fy) + b * fy) + sx * sy / 2).div_euclid(sx * sy)) as i16);
            }
        }
        Self { low, high, stride, values }
    }

    #[inline]
    fn at(&self, signal: usize, context: i32) -> i32 {
        i32::from(self.values[signal * self.stride + (context.clamp(self.low, self.high) - self.low) as usize])
    }
}

fn response() -> &'static [Surface; 5] {
    static RESPONSE: OnceLock<[Surface; 5]> = OnceLock::new();
    RESPONSE.get_or_init(|| {
        [
            Surface::new(&tone::WHITE, 32, 32, 0, 256),
            Surface::new(&tone::DENSITY, 32, 32, 0, 160),
            Surface::new(&tone::COLOUR, 64, 32, -96, 96),
            Surface::new(&tone::STROKE, 64, 32, -96, 96),
            Surface::new(&tone::SHADOW, 64, 32, -64, 96),
        ]
    })
}

/// Compute one correction per signal level. The three extra context values are constant
/// across a page, so the per-channel pixel loop needs only one extra table lookup.
fn page_tone(pixels: &[Pixel], w: usize, h: usize) -> [i32; 256] {
    let mut previous = [0i32; 48];
    let (mut chroma, mut dark, mut edges) = (0, 0, 0);
    for y in 0..48 {
        let sy = ((2 * y + 1) * h) / 96;
        let mut left = 0;
        for (x, above) in previous.iter_mut().enumerate() {
            let [r, g, b] = pixels[sy * w + ((2 * x + 1) * w) / 96].map(i32::from);
            let level = (299 * r + 587 * g + 114 * b + 500) / 1000;
            chroma += r.max(g).max(b) - r.min(g).min(b);
            dark += i32::from(level < 110);
            if y > 0 {
                edges += (level - *above).abs();
            }
            if x > 0 {
                edges += (level - left).abs();
            }
            *above = level;
            left = level;
        }
    }
    let chroma = (chroma + 1152) / 2304;
    let dark = (255 * dark + 1152) / 2304;
    let edges = (edges + 2256) / 4512;
    static CONTEXT: OnceLock<[Surface; 3]> = OnceLock::new();
    let models = CONTEXT.get_or_init(|| {
        [
            Surface::new(&tone::PAGE_CHROMA, 64, 16, 0, 96),
            Surface::new(&tone::PAGE_INK, 64, 32, 0, 160),
            Surface::new(&tone::PAGE_EDGES, 64, 32, 0, 160),
        ]
    });
    std::array::from_fn(|i| models[0].at(i, chroma) + models[1].at(i, dark) + models[2].at(i, edges))
}

pub(super) fn apply(pixels: &[Pixel], w: usize, h: usize) -> Vec<u8> {
    apply_with(pixels, w, h, true)
}

/// As [`apply`]; `shadow_grey` false leaves the colour of shadowed paper as it comes out of the
/// division (before #1054).
pub(super) fn apply_with(pixels: &[Pixel], w: usize, h: usize, shadow_grey: bool) -> Vec<u8> {
    let page = page_tone(pixels, w, h);
    let fine = Grid::estimate(pixels, w, h, 40);
    let coarse = Grid::estimate(pixels, w, h, 8);
    let response = response();
    let radius = (w.min(h) / 650).max(1);
    let mut out = Vec::with_capacity(pixels.len() * 3);
    for (y, (row, (&fy, &cy))) in pixels.chunks_exact(w).zip(fine.ys.iter().zip(&coarse.ys)).enumerate() {
        let above = y.saturating_sub(radius) * w;
        let below = (y + radius).min(h - 1) * w;
        for (x, &p) in row.iter().enumerate() {
            let fx = fine.xs[x];
            let cx = coarse.xs[x];
            let f = fine.surrounding(fx, fy);
            let c = coarse.surrounding(cx, cy);
            let neighbours = [row[x.saturating_sub(radius)], row[(x + radius).min(w - 1)], pixels[above + x], pixels[below + x]];
            let global = coarse.global.map(i32::from);
            let near: [i32; 3] = std::array::from_fn(|ch| interpolate(f.map(|cell| cell.white[ch]), fx.weight, fy.weight));
            let far: [i32; 3] = std::array::from_fn(|ch| interpolate(c.map(|cell| cell.white[ch]), cx.weight, cy.weight));
            let paper: [i32; 3] = std::array::from_fn(|ch| (5 * near[ch] + 2 * far[ch] + global[ch] + 4) / 8);
            // How dark the paper is here, 0 (lit) to 256 (deep shadow). Where it is dark, dividing
            // by the paper multiplies each channel's sensor noise several times over, separately,
            // so grey noise turns into colour speckles (#1054).
            let paper_luma = (paper[0] * 299 + paper[1] * 587 + paper[2] * 114 + 500) / 1000;
            let shade = ((DARK_FROM - paper_luma) * 256 / (DARK_FROM - DARK_FULL)).clamp(0, 256);
            // Only paper loses its colour: a pixel already near its paper's lightness. Print and
            // a dark photograph's tones keep theirs.
            let luma = (i32::from(p[0]) * 299 + i32::from(p[1]) * 587 + i32::from(p[2]) * 114 + 500) / 1000;
            let grey = if shadow_grey && shade > 0 {
                let lightness = luma * 255 / paper_luma.max(40);
                shade * ((lightness - PAPER_FROM) * 256 / (PAPER_FULL - PAPER_FROM)).clamp(0, 256) / 256
            } else {
                0
            };
            let mut px = [0i32; 3];
            for ch in 0..3 {
                let value = i32::from(p[ch]);
                let near = near[ch];
                let mean = interpolate(f.map(|cell| cell.mean[ch]), fx.weight, fy.weight);
                let normalized = ((value * 255 + paper[ch] / 2) / paper[ch].max(40)).min(255) as usize;
                let neighbourhood = (neighbours.iter().map(|v| i32::from(v[ch])).sum::<i32>() + 2) / 4;
                let correction = response[0].at(normalized, near)
                    + response[1].at(normalized, near - mean)
                    + response[2].at(normalized, value - luma)
                    + response[3].at(normalized, value - neighbourhood)
                    + response[4].at(normalized, global[ch] - near)
                    + page[normalized];
                px[ch] = (normalized as i32 + ((correction + 32) >> 6)).clamp(0, 255);
            }
            if grey > 0 {
                let keep = 256 - grey;
                let l = (px[0] * 299 + px[1] * 587 + px[2] * 114 + 500) / 1000;
                px = px.map(|v| (l + ((v - l) * keep + 128).div_euclid(256)).clamp(0, 255));
            }
            out.extend(px.map(|v| v as u8));
        }
    }
    out
}

/// Paper luma (0–255) below which paper counts as shadowed, and at which fully: there the
/// division by the paper multiplies noise by more than 1.4 and 3.2 times.
const DARK_FROM: i32 = 180;
const DARK_FULL: i32 = 80;
/// Lightness after the paper division (0–255) from which a shadowed pixel starts to count as
/// paper, and at which it is paper outright.
const PAPER_FROM: i32 = 150;
const PAPER_FULL: i32 = 210;

// The fast-device treatment reuses only the paper-grid and interpolation primitives.
#[path = "magic_color_fast.rs"]
pub(super) mod fast_color;
