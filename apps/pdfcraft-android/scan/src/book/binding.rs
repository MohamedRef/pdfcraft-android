//! Keep an automatic Book review line away from print when a clear central
//! binding separates two printed pages. Never create a split or change its outline.
use super::{Gutter, OVERLAP, Spread, detect, split};
use crate::{Luma, Photo, Quad};

/// Returns the review guides and whether the shared line moved away from print.
/// A disabled or inconclusive check leaves the original two outlines intact.
pub fn review_spread(photo: &Photo, look_for_gutter: bool, avoid_print: bool) -> Option<(Spread, bool)> {
    let (found, image) = detect(photo, look_for_gutter)?;
    if avoid_print
        && let Some(plane) = image.as_ref()
        && let Some(pair) = refine(photo, &found.spread, &found.gutter, plane)
    {
        return Some((pair, true));
    }
    Some((found.spread, false))
}

fn refine(photo: &Photo, spread: &Spread, old: &Gutter, plane: &Luma) -> Option<Spread> {
    // Coordinates refer to the left leaf's review line in the rectified spread.
    let centre = 0.5 + OVERLAP;
    let offset = |(u, v): (f64, f64)| ((0.5 * ((u - centre) + (v - centre))).abs(), (u - centre).abs().max((v - centre).abs()));
    let (before, worst) = offset((old.top, old.bottom));
    if !old.found || before < 0.045 || (old.confidence >= 0.95 && before < 0.075) {
        return None;
    }
    let a = spread.left.0;
    let b = spread.right.0;
    let outline = Quad([a[0], b[1], b[2], a[3]]);
    if outline.area() < 0.42 * f64::from(photo.width * photo.height) {
        return None;
    }
    let (top, bottom) = passage(plane, old)?;
    let (after, end) = offset((top, bottom));
    if after > 0.035 || end > 0.06 || before - after < 0.03 || worst - end < 0.025 {
        return None;
    }
    // This is a spacing correction, not a new measured valley.
    let corrected = Gutter { top, bottom, confidence: 0.0, found: false };
    let mut revised = split(&outline, &corrected)?;
    // Reproject only the two inside edges. Keep the original four corner
    // values exactly, even on a perspective view with rounding error.
    revised.left.0[0] = a[0];
    revised.left.0[3] = a[3];
    revised.right.0[1] = b[1];
    revised.right.0[2] = b[2];
    Some(revised)
}

// Prefix sums along a sampled row. Vertical contrast counts letters and line
// endings, while a dark vertical fold alone contributes very little.
// A row has at most 800 * 30 units of contrast, which fits in u16.
struct Profile {
    y: usize,
    weight: Vec<u16>,
    light: Vec<u32>,
}
impl Profile {
    fn make(data: &[u8], w: usize, y: usize) -> Self {
        let mut weight = vec![0; w + 1];
        let mut light = vec![0; w + 1];
        for x in 0..w {
            let i = y * w + x;
            let a = data[i + w].abs_diff(data[i - w]);
            let b = data[i + 2 * w].abs_diff(data[i - 2 * w]);
            weight[x + 1] = weight[x] + u16::from(a.max(b).saturating_sub(8).min(30));
            light[x + 1] = light[x] + u32::from(data[i]);
        }
        Self { y, weight, light }
    }
    fn total(&self, x: usize, r: usize) -> u32 {
        u32::from(self.weight[x + r + 1] - self.weight[x - r])
    }
}
struct Printed {
    core: f64,
    margin: f64,
    busy: u32,
    neighbour: f64,
    light: f64,
}
// Sample the proposed line, its 31-pixel margin and the print on both
// sides. Count busy bands separately so one crossing cannot dominate.
fn inspect(rows: &[Profile], w: usize, h: usize, m: f64, s: f64) -> Printed {
    let (mut core, mut margin, mut bands, mut left, mut right, mut light) = (0u32, 0, 0, 0, 0, 0);
    for lines in rows.chunks_exact(8) {
        let mut level = 0;
        for q in lines {
            let x = (m + (q.y as f64 / h as f64 - 0.5) * s).round_ties_even() as usize;
            let x = x.clamp(150, w - 151);
            level += q.total(x, 4);
            margin += q.total(x, 15);
            left += q.total(x - 86, 60);
            right += q.total(x + 86, 60);
            light += q.light[x + 10] - q.light[x - 9];
        }
        core += level;
        bands += u32::from(level * 1000 > 85 * 8 * 9 * 30);
    }
    let mean = |v: u32, b: u32| f64::from(v) / f64::from(30 * 96 * b);
    Printed {
        core: mean(core, 9),
        margin: mean(margin, 31),
        busy: bands,
        neighbour: mean(left.min(right), 121),
        light: f64::from(light) / (19. * 96.),
    }
}
fn passage(im: &Luma, g: &Gutter) -> Option<(f64, f64)> {
    let (w, h) = (im.width as usize, im.height as usize);
    if w != 800 || h < 360 || h > w || !g.found || im.data.len() != w * h {
        return None;
    }
    let mut rows = Vec::with_capacity(96);
    let wf = w as f64;
    for j in 0..96 {
        let y = ((0.085 + 0.83 * (j as f64 / 95.)) * h as f64).round_ties_even() as usize;
        rows.push(Profile::make(&im.data, w, y));
    }
    // Android uses the inner edge of the left page for both handles.
    let a = g.top - OVERLAP;
    let b = g.bottom - OVERLAP;
    let old = inspect(&rows, w, h, 0.5 * (a + b) * wf, (b - a) * wf);
    if old.core < 0.075 || old.busy < 4 {
        return None;
    }
    let mut best = f64::INFINITY;
    let mut result = None;
    // Compare the best line with the old one only after the full search.
    // A second-best empty line might just be space between columns.
    for tilt in (-80..=80).step_by(4) {
        for mid in (320..=480).step_by(3) {
            let (m, s) = (f64::from(mid), f64::from(tilt));
            let p = inspect(&rows, w, h, m, s);
            if p.neighbour <= 0.05 || p.light <= 90. {
                continue;
            }
            let score = p.core + 0.5 * p.margin + 0.002 * f64::from(p.busy) + 0.38 * (m / wf - 0.5).abs() + 0.18 * (s / wf).abs();
            if score >= best {
                continue;
            }
            best = score;
            let u = (m - 0.5 * s) / wf;
            let v = (m + 0.5 * s) / wf;
            let movement = (a - u).abs().max((b - v).abs());
            let accept = p.core < 0.035
                && p.margin < 0.055
                && p.busy <= 2
                && p.core < old.core * 0.32
                && p.margin < old.margin * 0.55
                && movement > 0.035
                // A wider jump can move the divider right up against a heading
                // when decoration or a photograph obscures the opposite leaf.
                && movement < 0.20;
            result = accept.then_some((u + OVERLAP, v + OVERLAP));
        }
    }
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pages(gap: bool) -> Luma {
        let mut data = vec![244; 800 * 500];
        for y in 0..500 {
            for x in 0usize..800 {
                if y % 13 < 6 && !(gap && x.abs_diff(400) < 26) {
                    data[y * 800 + x] = 55;
                }
            }
        }
        Luma { width: 800, height: 500, data }
    }
    fn check(top: f64, confidence: f32, gap: bool) -> Option<Spread> {
        let quad = Quad([[0., 0.], [599., 0.], [599., 374.], [0., 374.]]);
        let old = Gutter { top, bottom: top, confidence, found: true };
        let spread = split(&quad, &old)?;
        let photo = Photo { width: 600, height: 375, rgb: vec![] };
        let new = refine(&photo, &spread, &old, &pages(gap))?;
        assert_eq!(new.left.0[0], spread.left.0[0]);
        assert_eq!(new.left.0[3], spread.left.0[3]);
        assert_eq!(new.right.0[1..=2], spread.right.0[1..=2]);
        Some(new)
    }

    #[test]
    fn shifts_only_when_both_pages_have_print_and_a_clear_inner_margin() {
        let revised = check(0.39, 0.45, true);
        assert!(revised.is_some_and(|s| s.left.0[1..=2].iter().all(|p| (p[0] - 299.5).abs() < 5.)));
        assert!(check(0.39, 0.45, false).is_none());
        assert!(check(0.54, 0.3, true).is_none());
        assert!(check(0.57, 0.98, true).is_none());
    }

    #[test]
    fn leaves_large_corrections_for_manual_review() {
        assert!(check(0.29, 0.45, true).is_none());
        assert!(check(0.32, 0.45, true).is_some());
    }

    #[test]
    fn one_printed_page_is_insufficient_evidence() {
        let mut plane = pages(true);
        for row in plane.data.chunks_exact_mut(800) {
            row[400..].fill(244);
        }
        let old = Gutter { top: 0.39, bottom: 0.39, confidence: 0.5, found: true };
        assert!(passage(&plane, &old).is_none());
        plane.data.pop();
        assert!(passage(&plane, &old).is_none());
    }
}
