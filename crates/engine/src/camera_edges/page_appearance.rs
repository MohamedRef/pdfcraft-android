//! Track page texture through partial occlusion in a learned camera preview.
//! Feature correspondences must support a fresh transform in the current image.
//! The predicted extent of a partly visible page is display-only.
use super::outer_sheet::{has_bright_opening, outer_sheet};
#[path = "perimeter.rs"]
mod perimeter;
type Point = [f32; 2];
type Quad = [Point; 4];

#[derive(Clone)]
struct Feature {
    p: Point,
    patch: [i8; 49],
}
#[derive(Clone, Copy)]
struct Match {
    a: Point,
    b: Point,
}
#[derive(Clone, Copy)]
struct Similarity {
    a: f32,
    b: f32,
    x: f32,
    y: f32,
}
impl Similarity {
    fn apply(self, [x, y]: Point) -> Point {
        [self.a * x - self.b * y + self.x, self.b * x + self.a * y + self.y]
    }
    fn from_pair(u: Match, v: Match) -> Option<Self> {
        let (dx, dy) = (u.a[0] - v.a[0], u.a[1] - v.a[1]);
        let (ex, ey) = (u.b[0] - v.b[0], u.b[1] - v.b[1]);
        let n = dx * dx + dy * dy;
        if n < 100. {
            return None;
        }
        let a = (dx * ex + dy * ey) / n;
        let b = (dx * ey - dy * ex) / n;
        if !(0.40..2.6).contains(&(a * a + b * b)) || a < 0.5 {
            return None;
        }
        Some(Self { a, b, x: u.b[0] - a * u.a[0] + b * u.a[1], y: u.b[1] - b * u.a[0] - a * u.a[1] })
    }
}
fn dist(a: Point, b: Point) -> f32 {
    (a[0] - b[0]).powi(2) + (a[1] - b[1]).powi(2)
}
fn inside(q: &Quad, p: Point) -> bool {
    (0..4).all(|i| {
        let a = q[i];
        let b = q[(i + 1) % 4];
        (b[0] - a[0]) * (p[1] - a[1]) - (b[1] - a[1]) * (p[0] - a[0]) >= 0.
    })
}
fn area(q: &Quad) -> f32 {
    (0..4)
        .map(|i| {
            let p = q[i];
            let r = q[(i + 1) % 4];
            p[0] * r[1] - p[1] * r[0]
        })
        .sum::<f32>()
        * 0.5
}

fn features(gray: &[u8], w: usize, h: usize) -> Vec<Feature> {
    let mut moments = vec![[0i32; 3]; gray.len()];
    for y in 1..h - 1 {
        for x in 1..w - 1 {
            let i = y * w + x;
            let gx = i32::from(gray[i + 1]) - i32::from(gray[i - 1]);
            let gy = i32::from(gray[i + w]) - i32::from(gray[i - w]);
            moments[i] = [gx * gx, gx * gy, gy * gy];
        }
    }
    let mut candidates = Vec::new();
    for y in 7..h - 7 {
        for x in 7..w - 7 {
            let (mut xx, mut xy, mut yy) = (0i32, 0i32, 0i32);
            for row in y - 1..=y + 1 {
                for q in &moments[row * w + x - 1..=row * w + x + 1] {
                    xx += q[0];
                    xy += q[1];
                    yy += q[2];
                }
            }
            // det / trace grows only if there is texture along both axes.
            let score = (i64::from(xx) * i64::from(yy) - i64::from(xy).pow(2)) / i64::from((xx + yy).max(1));
            if score >= 50 {
                candidates.push((score, y * w + x));
            }
        }
    }
    candidates.sort_unstable_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)));
    let mut blocked = vec![false; gray.len()];
    let cols = w.div_ceil(20);
    let mut counts = vec![0u8; cols * h.div_ceil(20)];
    let mut keys = Vec::new();
    for (_, i) in candidates {
        let (x, y) = (i % w, i / w);
        let cell = y / 20 * cols + x / 20;
        if blocked[i] || counts[cell] >= 7 {
            continue;
        }
        let samples: [f32; 49] = std::array::from_fn(|k| f32::from(gray[(y - 6 + 2 * (k / 7)) * w + x - 6 + 2 * (k % 7)]));
        let mean = samples.iter().sum::<f32>() / 49.;
        let dev = (samples.iter().map(|v| (v - mean).powi(2)).sum::<f32>() / 49.).sqrt();
        if dev < 3.5 {
            continue;
        }
        let patch = samples.map(|v| ((v - mean) * 28. / dev).clamp(-100., 100.) as i8);
        for row in y - 3..=y + 3 {
            blocked[row * w + x - 3..=row * w + x + 3].fill(true);
        }
        counts[cell] += 1;
        keys.push(Feature { p: [x as f32, y as f32], patch });
    }
    keys
}
fn patch_distance(a: &Feature, b: &Feature) -> u32 {
    a.patch
        .iter()
        .zip(&b.patch)
        .map(|(&x, &y)| {
            let d = i32::from(x) - i32::from(y);
            (d * d) as u32
        })
        .sum()
}
fn correspond(prev: &[Feature], now: &[Feature]) -> Vec<Match> {
    let mut forwards = Vec::new();
    let mut backwards = vec![(u32::MAX, usize::MAX); now.len()];
    for (i, a) in prev.iter().enumerate() {
        let mut best = (u32::MAX, usize::MAX);
        let mut second = u32::MAX;
        for (j, b) in now.iter().enumerate() {
            let d = patch_distance(a, b);
            if d < backwards[j].0 {
                backwards[j] = (d, i);
            }
            if d < best.0 {
                second = best.0;
                best = (d, j);
            } else if d < second {
                second = d;
            }
        }
        if best.0 < 31_000 && (best.0 as f32) < 0.78 * second as f32 {
            forwards.push((i, best.1));
        }
    }
    forwards.into_iter().filter(|&(i, j)| backwards[j].1 == i).map(|(i, j)| Match { a: prev[i].p, b: now[j].p }).collect()
}
fn transform(matches: &[Match], short: f32) -> Option<Similarity> {
    if matches.len() < 5 {
        return None;
    }
    let max_error = (short * 0.025).max(2.3).powi(2);
    let (mut best, mut score, mut residual) = (None, 0, f32::MAX);
    // Bound hypotheses on stationary, text-heavy pages. Score and refit each hypothesis
    // against every correspondence. Even sampling includes weaker, spatially distinct features.
    let n = matches.len().min(32);
    let seeds: Vec<_> = (0..n).map(|i| matches[i * matches.len() / n]).collect();
    for (i, &u) in seeds.iter().enumerate() {
        for &v in &seeds[i + 1..] {
            let Some(t) = Similarity::from_pair(u, v) else { continue };
            let mut inliers = 0;
            let mut error = 0.;
            for m in matches {
                let d = dist(t.apply(m.a), m.b);
                if d <= max_error {
                    inliers += 1;
                    error += d;
                }
            }
            if inliers > score || (inliers == score && error < residual) {
                best = Some(t);
                score = inliers;
                residual = error;
            }
        }
    }
    if score < 5 || score * 4 < matches.len() {
        return None;
    }
    let best = best?;
    let support: Vec<_> = matches.iter().filter(|m| dist(best.apply(m.a), m.b) <= max_error).collect();
    let n = support.len() as f32;
    let center = |dest: bool| -> Point { std::array::from_fn(|i| support.iter().map(|m| if dest { m.b[i] } else { m.a[i] }).sum::<f32>() / n) };
    let a = center(false);
    let b = center(true);
    let (mut den, mut dot, mut cross) = (0., 0., 0.);
    let mut spread = [0f32; 2];
    for m in &support {
        let (x, y) = (m.a[0] - a[0], m.a[1] - a[1]);
        let (u, v) = (m.b[0] - b[0], m.b[1] - b[1]);
        den += x * x + y * y;
        dot += x * u + y * v;
        cross += x * v - y * u;
        spread[0] = spread[0].max(x.abs());
        spread[1] = spread[1].max(y.abs());
    }
    if spread[0].min(spread[1]) < short * 0.06 || den / n < (short * 0.07).powi(2) {
        return None;
    }
    let s = dot / den;
    let r = cross / den;
    let fitted = Similarity { a: s, b: r, x: b[0] - s * a[0] + r * a[1], y: b[1] - r * a[0] - s * a[1] };
    // A partially visible sheet can leave only a narrow strip of texture. Accept that
    // strip when the residuals support extrapolation across the image (linearized
    // similarity-fit prediction error), not solely because several points matched.
    let variance = support.iter().map(|m| dist(fitted.apply(m.a), m.b)).sum::<f32>() / (2. * n - 4.);
    let projected_error = variance * (1. / n + short * short / den);
    (projected_error < (short * 0.022).powi(2)).then_some(fitted)
}
#[derive(Default)]
pub struct PageAppearance {
    previous: Option<(Quad, Vec<Feature>, f32)>,
    dims: [usize; 2],
}
#[derive(Clone, Copy, Debug)]
pub struct Reading {
    pub corners: [f32; 8],
    pub capture_evidence: bool,
}
fn sample(q: &Quad, gray: &[u8], w: usize, h: usize) -> (f32, f32) {
    let (mut high, mut sum, mut n) = (0, 0u32, 0);
    for y in (1..h).step_by(3) {
        for x in (1..w).step_by(3) {
            if inside(q, [x as f32, y as f32]) {
                let v = gray[y * w + x];
                high += usize::from(v >= 240);
                sum += u32::from(v);
                n += 1;
            }
        }
    }
    (high as f32 / n.max(1) as f32, sum as f32 / n.max(1) as f32)
}
fn clipped(q: &Quad, w: f32, h: f32) -> bool {
    q.iter().any(|p| p[0] < 1.5 || p[1] < 1.5 || p[0] > w - 2. || p[1] > h - 2.)
}
fn extension_has_print(outer: &Quad, base: &Quad, g: &[u8], w: usize, h: usize) -> bool {
    let mut ink = [0usize; 2];
    let mut count = [0usize; 2];
    for y in (2..h - 2).step_by(2) {
        for x in (2..w - 2).step_by(2) {
            let p = [x as f32, y as f32];
            if !inside(outer, p) {
                continue;
            }
            let sector = usize::from(!inside(base, p));
            let i = y * w + x;
            let avg = (u32::from(g[i - 2]) + u32::from(g[i + 2]) + u32::from(g[i - 2 * w]) + u32::from(g[i + 2 * w])) / 4;
            count[sector] += 1;
            ink[sector] += usize::from(avg > u32::from(g[i]) + 5);
        }
    }
    count[1] < 12 || ink[1] as f32 / count[1] as f32 >= 0.66 * ink[0] as f32 / count[0].max(1) as f32
}
fn near(a: &Quad, b: &Quad, short: f32) -> bool {
    (0..4).all(|i| dist(a[i], b[i]) < (short * 0.12).powi(2))
}
// A genuine extension of one cropped side retains the other end of the sheet.
fn shares_side(a: &Quad, b: &Quad, short: f32) -> bool {
    let close: [bool; 4] = std::array::from_fn(|i| dist(a[i], b[i]) < (short * 0.12).powi(2));
    (0..4).any(|i| close[i] && close[(i + 1) % 4])
}
impl PageAppearance {
    /// Packed RGB on an upright thumbnail no larger than 224 px. The optional model proposal
    /// is in normalized clockwise order. Every projected corner is fitted from this frame.
    pub fn observe(&mut self, rgb: &[u8], w: usize, h: usize, proposed: Option<[f32; 8]>) -> Option<Reading> {
        if w.min(h) < 32 || w.max(h) > 224 || rgb.len() != 3 * w * h {
            self.previous = None;
            return None;
        }
        if self.dims != [w, h] {
            self.previous = None;
            self.dims = [w, h];
        }
        let gray: Vec<u8> =
            rgb.as_chunks::<3>().0.iter().map(|p| ((77 * u32::from(p[0]) + 150 * u32::from(p[1]) + 29 * u32::from(p[2]) + 128) >> 8) as u8).collect();
        let (lo, hi) = gray.iter().fold((255u8, 0u8), |(lo, hi), &v| (lo.min(v), hi.max(v)));
        if hi - lo < 10 {
            self.previous = None;
            return None;
        }
        // Leave ordinary learned outlines intact outside a backlit scene. The tracker can
        // continue into a frame where the opening disappears if the page texture still matches.
        let dim_count = gray.iter().filter(|&&v| v < 155).count();
        let backlit = dim_count > gray.len() / 2 && has_bright_opening(&gray, w, h);
        let default_reading = || proposed.filter(|q| q.iter().all(|x| x.is_finite())).map(|corners| Reading { corners, capture_evidence: true });
        if !backlit && self.previous.is_none() {
            return default_reading();
        }
        // A half-center, four-neighbor low-pass filter suppresses resampling noise without
        // washing out the print that identifies and follows the page.
        let mut lowpass = gray.clone();
        for y in 1..h - 1 {
            for x in 1..w - 1 {
                let i = y * w + x;
                let neighbors = u16::from(gray[i - 1]) + u16::from(gray[i + 1]) + u16::from(gray[i - w]) + u16::from(gray[i + w]);
                lowpass[i] = ((4 * u16::from(gray[i]) + neighbors + 4) / 8) as u8;
            }
        }
        let feats = features(&lowpass, w, h);
        let dims = [w as f32, h as f32];
        let short = w.min(h) as f32;
        let pixels = |q: [f32; 8]| -> Quad { std::array::from_fn(|i| [q[2 * i] * dims[0], q[2 * i + 1] * dims[1]]) };
        let tracked =
            self.previous.as_ref().and_then(|(quad, prev, _)| transform(&correspond(prev, &feats), short).map(|t| quad.map(|p| t.apply(p))));
        if !backlit && tracked.is_none() {
            // After losing a previously identified sheet, a model fallback that simply
            // outlines the sensor supplies no new physical edges. Keep only the previous
            // descriptors for possible reidentification; never display or arm from them.
            if proposed.map(pixels).is_some_and(|q| area(&q) > 0.93 * (w * h) as f32) {
                return None;
            }
            self.previous = None;
            return default_reading();
        }
        let previous_light = self.previous.as_ref().map(|(_, _, tone)| *tone);
        let reasonable = |q: &Quad| {
            if !q.iter().flatten().all(|v| v.is_finite()) {
                return false;
            }
            let size = area(q) / (w * h) as f32;
            if !(0.025..0.93).contains(&size) {
                return false;
            }
            let (white, light) = sample(q, &gray, w, h);
            // A switch from a dim page to a blown-out rectangle is a distractor if the
            // camera still sees the old printed surface. A bright new page can reacquire.
            let flooded = white > 0.55 && previous_light.is_some_and(|old| light > old + 55.);
            !flooded && feats.iter().filter(|f| inside(q, f.p)).take(3).count() >= 3
        };
        let base = proposed.map(pixels).filter(reasonable);
        let supported_model = base.filter(|q| !clipped(q, dims[0], dims[1]) && perimeter::supported(&gray, w, h, q));
        let outer = outer_sheet(rgb, w, h).map(pixels).filter(reasonable).filter(|q| {
            let Some(main) = base else { return true };
            if near(q, &main, short) {
                return true;
            }
            let ratio = area(q) / area(&main);
            ratio > 1.20 && ratio < 3.0 && extension_has_print(q, &main, &gray, w, h)
        });
        // A larger rectangle may continue a sheet's edges onto the wall or fabric.
        // Preserve a supported model if the alternative replaces the whole perimeter.
        // For a single-edge extension, the tracked paper must also support the model.
        let candidate = match (supported_model, outer) {
            (Some(model), Some(check))
                if !near(&model, &check, short) && (!shares_side(&model, &check, short) || tracked.is_some_and(|t| near(&t, &model, short))) =>
            {
                Some(model)
            }
            (_, other) => other.or(base),
        };
        let (q, verified) = match (tracked, candidate) {
            (Some(t), Some(c)) if supported_model == Some(c) && !clipped(&t, dims[0], dims[1]) => (c, true),
            (Some(t), Some(c)) if !near(&t, &c, short) && clipped(&c, dims[0], dims[1]) => (t, false),
            (Some(t), Some(c))
                if !near(&t, &c, short)
                    && outer.is_none()
                    && area(&c) < 0.75 * area(&t)
                    && inside(&t, [c.iter().map(|v| v[0]).sum::<f32>() / 4., c.iter().map(|v| v[1]).sum::<f32>() / 4.]) =>
            {
                (t, false)
            }
            (_, Some(c)) => (c, !clipped(&c, dims[0], dims[1])),
            (Some(t), None) => (t, false),
            (None, None) => {
                self.previous = None;
                return None;
            }
        };
        let keys: Vec<_> = feats.into_iter().filter(|f| inside(&q, f.p)).collect();
        self.previous = Some((q, keys, sample(&q, &gray, w, h).1));
        Some(Reading { corners: std::array::from_fn(|i| q[i / 2][i % 2] / dims[i % 2]), capture_evidence: verified })
    }
}

#[cfg(test)]
mod tests {
    use super::PageAppearance;
    const W: usize = 168;
    const H: usize = 172;
    fn rect(x: i32, y: i32, w: i32, h: i32) -> [f32; 8] {
        let pts = [[x, y], [x + w, y], [x + w, y + h], [x, y + h]];
        std::array::from_fn(|i| pts[i / 2][i % 2] as f32 / if i % 2 == 0 { W as f32 } else { H as f32 })
    }
    // Regenerate distinctive page printing in page coordinates so a moving page transports
    // its texture independently of the lamp and the fixed desktop.
    fn scene(x0: i32, y0: i32, seed: u32) -> Vec<u8> {
        let mut out = Vec::new();
        for y in 0..H as i32 {
            for x in 0..W as i32 {
                let mut c = if x > 132 && y < 53 { [255, 255, 255] } else { [52, 64, 73] };
                let u = x - x0;
                let v = y - y0;
                if (0..112).contains(&u) && (0..91).contains(&v) {
                    let hash = ((u / 4) as u32).wrapping_mul(212921).rotate_left(seed % 17) ^ ((v / 7) as u32).wrapping_mul(74661).wrapping_add(seed);
                    let shade = if v % 7 < 2 && (u as u32 + hash) % 11 < 7 && u > 3 && u < 108 && v > 3 && v < 87 { 47 } else { 132 };
                    c = [shade, shade, shade];
                }
                out.extend_from_slice(&c);
            }
        }
        out
    }
    #[test]
    fn requires_fresh_texture_for_an_offscreen_page_and_refuses_shutter() {
        let mut tracker = PageAppearance::default();
        let q = rect(24, 59, 112, 91);
        let first = tracker.observe(&scene(24, 59, 7), W, H, Some(q)).expect("page");
        assert!(first.capture_evidence);
        let pane = rect(132, 1, 35, 51);
        let shifted = tracker.observe(&scene(-24, 64, 7), W, H, Some(pane)).expect("visible printed region");
        assert!(!shifted.capture_evidence);
        let want = rect(-24, 64, 112, 91);
        for (actual, expected) in shifted.corners.into_iter().zip(want) {
            assert!((actual - expected).abs() < 0.035, "{shifted:?}");
        }
        let none = tracker.observe(&vec![35; W * H * 3], W, H, Some(q));
        assert!(none.is_none());
    }
    #[test]
    fn reacquires_different_page_and_does_not_reuse_old_geometry_on_blank() {
        let mut tracker = PageAppearance::default();
        let a = rect(10, 60, 112, 91);
        let b = rect(46, 12, 112, 91);
        assert!(tracker.observe(&scene(10, 60, 3), W, H, Some(a)).is_some());
        assert!(tracker.observe(&vec![120; W * H * 3], W, H, Some(b)).is_none());
        let found = tracker.observe(&scene(46, 12, 13), W, H, Some(b)).expect("new sheet");
        assert!(found.capture_evidence);
        for (x, y) in found.corners.into_iter().zip(b) {
            assert!((x - y).abs() < 0.04);
        }
        assert!(tracker.observe(&[], W, H, Some(b)).is_none());
    }
    #[test]
    fn clears_after_page_leaves_a_lit_scene_even_if_the_model_selects_the_lamp() {
        let mut tracker = PageAppearance::default();
        let page = rect(24, 59, 112, 91);
        assert!(tracker.observe(&scene(24, 59, 7), W, H, Some(page)).is_some());
        let only_lamp = scene(-300, 200, 7);
        let pane = rect(132, 1, 35, 51);
        for _ in 0..5 {
            assert!(tracker.observe(&only_lamp, W, H, Some(pane)).is_none());
        }
    }

    #[test]
    fn accepts_a_real_printed_sheet_that_fills_an_ordinary_bright_view() {
        let mut tracker = PageAppearance::default();
        let mut sheet = vec![248; W * H * 3];
        for y in (7..H - 7).step_by(8) {
            for x in 9..W - 9 {
                if x % 19 < 13 {
                    sheet[(y * W + x) * 3..(y * W + x) * 3 + 3].fill(38);
                }
            }
        }
        let whole = rect(0, 0, W as i32, H as i32);
        let r = tracker.observe(&sheet, W, H, Some(whole)).expect("full sheet");
        assert_eq!(r.corners, whole);
        assert!(r.capture_evidence);
    }
    #[test]
    fn an_unrelated_textured_scene_after_loss_cannot_arm_from_all_four_sensor_edges() {
        let mut tracker = PageAppearance::default();
        let page = rect(24, 59, 112, 91);
        assert!(tracker.observe(&scene(24, 59, 7), W, H, Some(page)).is_some());
        let mut other = vec![60u8; W * H * 3];
        for y in 0..H {
            for x in 0..W {
                let i = 3 * (y * W + x);
                let v = if (x / 13 + y / 17) % 2 == 0 { 120 } else { 180 };
                other[i..i + 3].fill(v);
            }
        }
        let viewport = rect(0, 0, W as i32, H as i32);
        for _ in 0..3 {
            assert!(tracker.observe(&other, W, H, Some(viewport)).is_none());
        }
        assert!(tracker.observe(&scene(24, 59, 7), W, H, Some(page)).is_some());
    }
}
