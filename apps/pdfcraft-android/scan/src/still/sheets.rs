//! Extra verification for an ambiguous still. The small page must have its own
//! continuous rim. A bright region inside the proposed page may just be a table.
use super::obliqueness;
use crate::{Photo, Quad};

fn distance(quad: Quad, [x, y]: [f64; 2]) -> f64 {
    (0..4)
        .map(|i| {
            let [a, b] = quad.0[i];
            let [c, d] = quad.0[(i + 1) % 4];
            ((c - a) * (y - b) - (d - b) * (x - a)) / (c - a).hypot(d - b).max(1.)
        })
        .fold(f64::INFINITY, f64::min)
}

// The longest diagonal separates the other two corners. Restore the two pixels
// lost to antialiasing and to the local contrast check at the component border.
fn outline(pixels: &[usize], w: usize) -> Option<Quad> {
    let point = |i: usize| [(i % w) as f64 + 0.5, (i / w) as f64 + 0.5];
    let far = |[x, y]: [f64; 2]| {
        pixels
            .iter()
            .copied()
            .max_by_key(|&i| {
                let [u, v] = point(i);
                ((x - u).powi(2) + (y - v).powi(2)) as usize
            })
            .map(point)
    };
    let a = far(far(point(*pixels.first()?))?)?;
    let c = far(a)?;
    let side = |&i: &usize| {
        let [u, v] = point(i);
        ((u - a[0]) * (c[1] - a[1]) - (v - a[1]) * (c[0] - a[0])) as i32
    };
    let b = point(pixels.iter().copied().max_by_key(side)?);
    let d = point(pixels.iter().copied().min_by_key(side)?);
    let corners = Quad::new([a, b, c, d]).ok()?.0;
    let mut expanded = corners;
    for (i, &[x, y]) in corners.iter().enumerate() {
        for j in [(i + 1) % 4, (i + 3) % 4] {
            let [u, v] = corners[j];
            let len = (x - u).hypot(y - v).max(1.);
            expanded[i][0] += 2. * (x - u) / len;
            expanded[i][1] += 2. * (y - v) / len;
        }
    }
    Quad::new(expanded).ok()
}

// Check polarity around the entire rim: the bright face should be above
// background or cast a thin shadow on the other sheet on each side.
fn rim(light: &[u8], w: usize, h: usize, q: Quad) -> bool {
    let mut score = 0;
    for side in 0..4 {
        let [x, y] = q.0[side];
        let [a, b] = q.0[(side + 1) % 4];
        let (dx, dy) = (a - x, b - y);
        let len = dx.hypot(dy).max(1.);
        let mut hits = 0;
        for sample in 0..32 {
            let t = (f64::from(sample) + 2.) / 36.;
            let at = |s: f64| {
                let u = ((x + t * dx - dy * s / len) as usize).min(w - 1);
                let v = ((y + t * dy + dx * s / len) as usize).min(h - 1);
                light[v * w + u]
            };
            let inside = at(1.).max(at(2.));
            let outside = at(-1.).min(at(-2.)).min(at(-3.)).min(at(-4.));
            hits += usize::from(inside > 135 && inside > outside.saturating_add(12));
        }
        if hits < 8 {
            return false;
        }
        score += hits;
    }
    score >= 76
}

// All neighbours of a marked pixel exist. Never mark the outer two rows
// or columns, so the flood fill needs no padding or unchecked indexing.
pub(super) fn front(photo: &Photo, original: Quad) -> Option<Quad> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let n = w * h;
    if !(0.12..0.86).contains(&(original.area() / n as f64)) {
        return None;
    }
    let centre = [w as f64 / 2., h as f64 / 2.];
    // A visible section of the rear page can also form a plausible rectangle.
    // Do not move the selection farther from the centre of the photograph.
    let offset = |q: Quad| {
        let [x, y] = q.0.iter().fold([0., 0.], |[x, y], [u, v]| [x + u / 4., y + v / 4.]);
        ((x - centre[0]) / w as f64).hypot((y - centre[1]) / h as f64)
    };
    let light = photo.luma().data;
    let mut flat = vec![false; n];
    for y in 2..h - 2 {
        for x in 2..w - 2 {
            let i = y * w + x;
            let [r, g, b] = photo.rgb.as_chunks::<3>().0[i];
            if light[i] < 135 || r.max(g).max(b) - r.min(g).min(b) > 42 {
                continue;
            }
            let (mut high, mut low) = (0, 255);
            for k in [i - w, i, i + w] {
                high = high.max(light[k - 1]).max(light[k]).max(light[k + 1]);
                low = low.min(light[k - 1]).min(light[k]).min(light[k + 1]);
            }
            flat[i] = high - low <= 8;
        }
    }
    let mut pixels = Vec::new();
    let mut chosen = None;
    for i in 0..n {
        if !flat[i] {
            continue;
        }
        pixels.clear();
        pixels.push(i);
        flat[i] = false;
        let mut j = 0;
        let mut frame = false;
        while j < pixels.len() {
            let p = pixels[j];
            j += 1;
            if (p % w).min(w - 1 - p % w).min(p / w).min(h - 1 - p / w) < 6 {
                frame = true;
            }
            for k in [p - w, p - 1, p + 1, p + w] {
                if flat[k] {
                    flat[k] = false;
                    pixels.push(k);
                }
            }
        }
        if frame || pixels.len() * 90 < n {
            continue;
        }
        let Some(q) = outline(&pixels, w) else { continue };
        let area = q.area();
        if !(0.14..0.90).contains(&(area / original.area()))
            || area < n as f64 * 0.035
            || obliqueness(q) > 0.27
            || (pixels.len() as f64) < area * 0.14
        {
            continue;
        }
        if offset(q) >= offset(original) || distance(q, centre) < 0.07 * area.sqrt() {
            continue;
        }
        let offsets = q.0.map(|p| distance(original, p) / area.sqrt());
        if !offsets.iter().any(|d| *d < -0.065) || !offsets.iter().any(|d| *d > 0.0) {
            continue;
        }
        if !rim(&light, w, h, q) {
            continue;
        }
        if chosen.is_some() {
            return None;
        }
        chosen = Some(q);
    }
    chosen
}

// A small coloured card may fall outside the standard centre crop. Locate one
// isolated patch of ink beside light paper, then require a network confirmation.
fn card_window(photo: &Photo) -> Option<(usize, usize, usize)> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    if w.min(h) < 100 {
        return None;
    }
    let cell = w.min(h) / 18;
    let (cols, rows) = (w / cell, h / cell);
    // A compact grid bounds scratch space. Each tile counts bright neutral
    // pixels and saturated ink, then we pool one tile in every direction.
    let mut cells = vec![(0_usize, 0_usize); cols * rows];
    for y in 0..rows * cell {
        for x in 0..cols * cell {
            let [r, g, b] = photo.rgb.as_chunks::<3>().0[y * w + x];
            let max = r.max(g).max(b);
            let min = r.min(g).min(b);
            let tile = &mut cells[(y / cell) * cols + x / cell];
            tile.0 += usize::from(min >= 185 && max - min <= 52);
            tile.1 += usize::from(max >= 155 && max - min >= 64);
        }
    }
    let mut hot = Vec::new();
    for y in 2..rows - 2 {
        for x in 2..cols - 2 {
            let mut paper = 0;
            let mut ink = 0;
            for row in y - 1..=y + 1 {
                for &(a, b) in &cells[row * cols + x - 1..=row * cols + x + 1] {
                    paper += a;
                    ink += b;
                }
            }
            let score = paper.min(ink * 2);
            if score >= cell * cell / 2 {
                hot.push((score, x, y));
            }
        }
    }
    let &(score, cx, cy) = hot.iter().max()?;
    if hot.iter().any(|&(s, x, y)| s * 2 >= score && (cx.abs_diff(x) > 3 || cy.abs_diff(y) > 3)) {
        return None;
    }
    let size = cell * 5;
    let left = (cx * cell).saturating_sub(2 * cell).min(w - size);
    let top = (cy * cell).saturating_sub(2 * cell).min(h - size);
    Some((left, top, size))
}

pub(super) fn card(photo: &Photo, views: &mut u8) -> Option<Quad> {
    let (left, top, size) = card_window(photo)?;
    let mut rgb = Vec::with_capacity(size * size * 3);
    for row in top..top + size {
        let start = (row * photo.width as usize + left) * 3;
        rgb.extend_from_slice(&photo.rgb[start..start + size * 3]);
    }
    *views += 1;
    let answer = crate::aligner::look(&Photo { width: size as u32, height: size as u32, rgb })?;
    let q = Quad::new(answer.corners.map(|[x, y]| [x + left as f64, y + top as f64])).ok()?;
    let e = super::Evidence::measure(photo, q, answer.peak);
    let inside = answer.corners.iter().flatten().all(|&v| v >= 2. && v <= size as f64 - 2.);
    // Match the minimum signed turn required by the Android crop editor.
    let turn = |i: usize| {
        let [x, y] = q.0[i];
        let [u, v] = q.0[(i + 1) % 4];
        let [a, b] = q.0[(i + 2) % 4];
        (u - x) * (b - v) - (v - y) * (a - u)
    };
    let valid = (0..4).all(|i| turn(i) >= 0.005 * f64::from(photo.width * photo.height));
    if inside && valid && e.area < 0.06 && e.peak >= 0.68 && e.skew < 0.27 && e.least >= 0.42 && e.mean >= 0.60 { Some(q) } else { None }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn one_isolated_colour_patch_gets_one_window_but_two_are_ambiguous() {
        let mut photo = Photo { width: 240, height: 180, rgb: vec![88; 240 * 180 * 3] };
        let paint = |photo: &mut Photo, left: usize| {
            for y in 60..80 {
                for x in left..left + 20 {
                    let at = (y * 240 + x) * 3;
                    let pixel = if y < 70 { [250, 250, 245] } else { [19, 72, 200] };
                    photo.rgb[at..at + 3].copy_from_slice(&pixel);
                }
            }
        };
        paint(&mut photo, 50);
        let (x, y, size) = card_window(&photo).unwrap();
        assert!(x <= 50 && y <= 60 && x + size >= 70 && y + size >= 80);
        paint(&mut photo, 160);
        assert!(card_window(&photo).is_none());
    }
}
