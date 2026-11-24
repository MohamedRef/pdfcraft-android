//! Folio Scan's direct filters (preset IDs 1, 4, 6) and its model-free No Shadow fallback.
//! Input and output are straight RGB, before JPEG encoding and viewer adjustments.

use crate::{Look, Rgb};

#[path = "shadow_scene.rs"]
mod shadow_scene;

fn lighten_table(pixels: &[[u8; 3]], w: usize, h: usize) -> [u8; 256] {
    let mut hist = [0usize; 256];
    for y in (0..h).step_by(2) {
        for x in (0..w).step_by(2) {
            let [r, g, b] = pixels[y * w + x].map(usize::from);
            hist[(r + g + b) / 3] += 1;
        }
    }
    let tail = (((w * h) as f64 * 0.41 / 4096.) as usize).max(1);
    let mut sum = 0;
    let dark = (0..255)
        .find(|&i| {
            sum += hist[i];
            sum > tail
        })
        .unwrap_or(255);
    sum = 0;
    let bright = (dark + 1..256)
        .rev()
        .find(|&i| {
            sum += hist[i];
            sum > tail
        })
        .unwrap_or(255);
    let black = 4 * (bright / 30);
    let white = bright - 4 * (bright / 50);
    std::array::from_fn(|i| {
        if i <= black {
            0
        } else if i > white {
            255
        } else {
            (253. * ((i - black) as f64 / (white - black) as f64).powf(0.8333333002196431) + 1.5) as u8
        }
    })
}

fn luma([r, g, b]: [u8; 3]) -> i32 {
    (77 * i32::from(r) + 150 * i32::from(g) + 29 * i32::from(b) + 128) >> 8
}

struct PaperField {
    size: usize,
    columns: usize,
    rows: usize,
    paper: Vec<i32>,
}

impl PaperField {
    fn new(pixels: &[[u8; 3]], w: usize, h: usize) -> Self {
        let size = 16.max(w.min(h) / 12);
        let (columns, rows) = (w.div_ceil(size), h.div_ceil(size));
        let mut paper = Vec::with_capacity(columns * rows);
        let step = (size / 25).max(1);
        for row in 0..rows {
            let mut hist = vec![[0usize; 32]; columns];
            for y in (row * size..h.min((row + 1) * size)).step_by(step) {
                for x in (0..w).step_by(step) {
                    hist[x / size][luma(pixels[y * w + x]) as usize / 8] += 1;
                }
            }
            for counts in hist {
                let total = counts.iter().sum::<usize>();
                let mut sum = 0;
                let bin = (0..31)
                    .find(|&i| {
                        sum += counts[i];
                        sum * 100 >= total * 85
                    })
                    .unwrap_or(31);
                paper.push((bin as i32 * 8 + 7).max(50));
            }
        }
        Self { size, columns, rows, paper }
    }
    fn axis(&self, i: usize, n: usize) -> (usize, usize, i32) {
        let at = ((i as f64 + 0.5) / self.size as f64 - 0.5).clamp(0., (n - 1) as f64);
        let lo = at as usize;
        (lo, (lo + 1).min(n - 1), ((at - lo as f64) * 256.) as i32)
    }
    fn white(&self, x: (usize, usize, i32), y: (usize, usize, i32)) -> i32 {
        let (a, b, fx) = x;
        let (lo, hi, fy) = y;
        let row = |r: usize| self.paper[r * self.columns + a] * (256 - fx) + self.paper[r * self.columns + b] * fx;
        (row(lo) * (256 - fy) + row(hi) * fy + 32768) >> 16
    }
}

fn remove_shadow(pixels: &[[u8; 3]], w: usize, h: usize) -> Vec<u8> {
    let field = PaperField::new(pixels, w, h);
    let xs: Vec<_> = (0..w).map(|x| field.axis(x, field.columns)).collect();
    let mut result = Vec::with_capacity(w * h * 3);
    for (y, row) in pixels.chunks_exact(w).enumerate() {
        let y_axis = field.axis(y, field.rows);
        for (&pixel, &x_axis) in row.iter().zip(&xs) {
            let l = luma(pixel);
            let white = field.white(x_axis, y_axis).max(45);
            let balanced = ((l * 246 + white / 2) / white).clamp(0, 255);
            let scale = ((balanced * 256 + 4) / l.max(8)).min(672);
            result.extend(pixel.map(|v| (balanced + (((i32::from(v) - l) * scale) >> 8)).clamp(0, 255) as u8));
        }
    }
    result
}

pub fn apply(page: &Rgb, look: Look, strength: u8) -> Option<Vec<u8>> {
    let (w, h) = (page.width as usize, page.height as usize);
    if w == 0 || h == 0 || w.checked_mul(h)?.checked_mul(3)? != page.data.len() {
        return None;
    }
    let pixels = page.data.as_chunks::<3>().0;
    let mut out: Vec<u8> = match look {
        Look::Lighten => {
            let table = lighten_table(pixels, w, h);
            page.data.iter().map(|&v| table[v as usize]).collect()
        }
        Look::NeutralGrey => pixels
            .iter()
            .flat_map(|p| {
                let [r, g, b] = p.map(u32::from);
                [((7472 * r + 38469 * g + 19595 * b) >> 16) as u8; 3]
            })
            .collect(),
        Look::Invert => page.data.iter().map(|v| 255 - v).collect(),
        Look::MagicColor => crate::magic_color::apply(pixels, w, h),
        Look::MagicPro => crate::magic_pro::apply(pixels, w, h),
        Look::ShadowBalance => shadow_scene::render(pixels, w, h),
        _ => return None,
    };
    // The reference preset is full strength. PdfCraft also allows a per-page strength.
    let amount = u32::from(strength.min(100));
    if amount < 100 {
        for (v, &src) in out.iter_mut().zip(&page.data) {
            *v = ((u32::from(*v) * amount + u32::from(src) * (100 - amount) + 50) / 100) as u8;
        }
    }
    Some(out)
}
