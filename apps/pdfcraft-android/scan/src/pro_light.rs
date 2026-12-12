//! Light removal before Pro Scan's network: the page's light is evened out (a flat field).
//!
//! The light is estimated on a 512 × 512 copy of the page (the square the network was trained
//! on), from each pixel's brightest channel so that bright colour counts as lit paper. Text is
//! removed by a closing, the result smoothed by a median (keeps the sharp edge of a beam of light)
//! and a small blur. Pictures and dark blocks are not light: they are found (darker than the paper
//! around them, or busy with texture) and filled from the paper around them; for Pro Scan so are
//! printed fills, grey patches enclosed by sharp edges ([`fills`]). Each pixel is then
//! multiplied by `paper level / light`, within 0.6 and 2. In Pro Scan a flash spot, lit brighter
//! than that can bring down, has its glare taken away instead: the glare lies on the ink as on
//! the paper, so each channel's light outside the spot is carried in under it, the difference is
//! subtracted and the rest evened ([`flatten`]).
//!
//! The steps, sizes and border rules are those of the training code (OpenCV's `INTER_AREA`
//! resize, elliptical structuring elements, `medianBlur`, `GaussianBlur` and `blur` with their
//! default borders, NumPy's percentile), so the network sees what it was trained on.

/// The side of the square the light is estimated on.
pub(crate) const WORK: usize = 512;
const CLOSE: usize = 15;
const MEDIAN: usize = 21;
const BLUR: f64 = 2.0;
const FILL_SIGMA: f64 = 24.0;
/// Light below this share of the paper nearby is dark content (a picture, a block), not shadow.
const CONTENT_REL: f32 = 0.45;
/// Local spread of the text-free light above this share of its mean is a picture's texture.
const TEXTURE: f32 = 0.06;
/// Busy areas narrower than this (the edge of a beam of light) still count as light.
const OPEN: usize = 31;
/// A step in the text-free light is sharp where its slope (per pixel) is over this share of the
/// spread of the light within 4 pixels, and that spread is over `FILL_FLOOR` (of 255).
const FILL_SHARP: f32 = 0.25;
const FILL_FLOOR: f32 = 12.0;
/// An enclosed patch is a printed fill when its light is under this share of the light just
/// outside it.
const FILL_REL: f32 = 0.93;
/// Patches smaller than this many pixels (of the 512 × 512 copy) are left to the closing.
const FILL_AREA: usize = 15 * 15;
/// Patches larger than this share of the page are left as they were: nothing inside one says how
/// the light falls across it, and paper far around it is a poor guess (a picture's background
/// covering a third of the page came out darker than the scan).
const FILL_MAX: f64 = 0.03;
const GAIN_MIN: f32 = 0.6;
const GAIN_MAX: f32 = 2.0;
/// A flash spot: where the paper is lit brighter than `1 / GAIN_MIN` of its level, wholly from
/// `1 / FLASH_FULL`. A flash's glare lies on top of the page, on the ink as on the paper, so for
/// Pro Scan it is taken away there rather than scaled: darkened by a gain, the spot stayed brighter
/// than the paper (and the network turned the paper around it into a grey ring) or, darkened all
/// the way, kept the flash's colour and greyed the ink under it.
const FLASH_FULL: f32 = 0.45;
/// The light under a flash spot is carried in from paper lit under `1 / FLASH_HALO` of its level and
/// `FLASH_GROW` pixels clear of brighter paper: the flash's halo around the spot is lit by it too.
const FLASH_HALO: f32 = 0.95;
const FLASH_GROW: usize = 31;
/// The paper level the light is evened to: the median of the paper.
const LEVEL_PCT: f64 = 50.0;

/// One channel of floats, row by row.
#[derive(Clone)]
pub(crate) struct Plane {
    pub w: usize,
    pub h: usize,
    pub v: Vec<f32>,
}

impl Plane {
    fn new(w: usize, h: usize, value: f32) -> Self {
        Self { w, h, v: vec![value; w * h] }
    }

    fn map(&self, f: impl Fn(f32) -> f32) -> Self {
        Self { w: self.w, h: self.h, v: self.v.iter().map(|&x| f(x)).collect() }
    }

    fn zip(&self, other: &Self, f: impl Fn(f32, f32) -> f32) -> Self {
        Self { w: self.w, h: self.h, v: self.v.iter().zip(&other.v).map(|(&a, &b)| f(a, b)).collect() }
    }
}

/// For each destination index along one axis, the source indices it covers and their shares
/// (OpenCV's `INTER_AREA` for a shrink; for an enlargement each destination pixel takes the
/// share of the one or two source pixels under it).
fn area_table(src: usize, dst: usize) -> Vec<Vec<(usize, f64)>> {
    let scale = src as f64 / dst as f64;
    (0..dst)
        .map(|d| {
            let (start, end) = (d as f64 * scale, ((d + 1) as f64 * scale).min(src as f64));
            let mut taps = Vec::new();
            let mut s = start.floor() as usize;
            while (s as f64) < end && s < src {
                let cover = (end.min((s + 1) as f64) - start.max(s as f64)).max(0.0);
                if cover > 1e-12 {
                    taps.push((s, cover / (end - start)));
                }
                s += 1;
            }
            taps
        })
        .collect()
}

/// Interleaved RGB resized by area, rounded to bytes as OpenCV does.
pub(crate) fn area_resize_rgb(src: &[[u8; 3]], sw: usize, sh: usize, dw: usize, dh: usize) -> Vec<[u8; 3]> {
    let (xs, ys) = (area_table(sw, dw), area_table(sh, dh));
    // across first: each source row becomes dw floats per channel
    let mut rows = vec![[0f64; 3]; sh * dw];
    for y in 0..sh {
        let line = &src[y * sw..(y + 1) * sw];
        for (dx, taps) in xs.iter().enumerate() {
            let mut sum = [0f64; 3];
            for &(sx, weight) in taps {
                for (s, &c) in sum.iter_mut().zip(&line[sx]) {
                    *s += weight * f64::from(c);
                }
            }
            rows[y * dw + dx] = sum;
        }
    }
    let mut out = vec![[0u8; 3]; dw * dh];
    for (dy, taps) in ys.iter().enumerate() {
        for dx in 0..dw {
            let mut sum = [0f64; 3];
            for &(sy, weight) in taps {
                for (s, &c) in sum.iter_mut().zip(&rows[sy * dw + dx]) {
                    *s += weight * c;
                }
            }
            out[dy * dw + dx] = sum.map(|v| v.round_ties_even().clamp(0.0, 255.0) as u8);
        }
    }
    out
}

/// Half widths of the rows of OpenCV's elliptical structuring element of size `k` × `k`.
pub(crate) fn ellipse(k: usize) -> Vec<usize> {
    let r = (k / 2) as f64;
    let c = (k / 2) as f64;
    let inv = if r > 0.0 { 1.0 / (r * r) } else { 0.0 };
    (0..k)
        .map(|i| {
            let dy = i as f64 - r;
            (c * ((r * r - dy * dy) * inv).sqrt()).round_ties_even() as usize
        })
        .collect()
}

fn rect(k: usize) -> Vec<usize> {
    vec![k / 2; k]
}

/// Dilation (`max`) or erosion (`min`) by a symmetric element given as half widths per row.
/// Pixels outside the image take no part, as with OpenCV's default border for morphology.
pub(crate) fn morph(p: &Plane, rows: &[usize], dilate: bool) -> Plane {
    let pick = |a: f32, b: f32| if dilate { a.max(b) } else { a.min(b) };
    let (w, h) = (p.w, p.h);
    let r = rows.len() / 2;
    let mut out = Plane::new(w, h, if dilate { f32::NEG_INFINITY } else { f32::INFINITY });
    let widest = rows.iter().copied().max().unwrap_or(0);
    // `reach` holds each row's extreme over [x - d, x + d], grown by one each round
    let mut reach = p.v.clone();
    for d in 0..=widest {
        if d > 0 {
            let prev = reach.clone();
            for y in 0..h {
                let line = &prev[y * w..(y + 1) * w];
                for x in 0..w {
                    reach[y * w + x] = pick(line[x], pick(line[x.saturating_sub(1)], line[(x + 1).min(w - 1)]));
                }
            }
        }
        for (i, _) in rows.iter().enumerate().filter(|&(_, &half)| half == d) {
            let dy = i as isize - r as isize;
            for y in 0..h {
                let sy = y as isize + dy;
                if sy < 0 || sy >= h as isize {
                    continue;
                }
                let (src, dst) = (sy as usize * w, y * w);
                for x in 0..w {
                    out.v[dst + x] = pick(out.v[dst + x], reach[src + x]);
                }
            }
        }
    }
    out
}

fn close(p: &Plane, rows: &[usize]) -> Plane {
    morph(&morph(p, rows, true), rows, false)
}

fn open(p: &Plane, rows: &[usize]) -> Plane {
    morph(&morph(p, rows, false), rows, true)
}

/// Median of the `k` × `k` square around each pixel of a plane of whole numbers 0–255, borders
/// repeated (OpenCV's `medianBlur`).
fn median(p: &Plane, k: usize) -> Plane {
    let (w, h, r) = (p.w, p.h, k / 2);
    let at = |x: isize, y: isize| p.v[y.clamp(0, h as isize - 1) as usize * w + x.clamp(0, w as isize - 1) as usize] as usize;
    let half = (k * k) / 2;
    let mut out = Plane::new(w, h, 0.0);
    for y in 0..h {
        let mut hist = [0usize; 256];
        for dy in -(r as isize)..=r as isize {
            for dx in -(r as isize)..=r as isize {
                hist[at(dx, y as isize + dy)] += 1;
            }
        }
        // the median `m` is followed as the window slides (Huang): `below` counts values under it
        let (mut m, mut below) = (0usize, 0usize);
        for x in 0..w {
            if x > 0 {
                for dy in -(r as isize)..=r as isize {
                    let (gone, come) = (at(x as isize - r as isize - 1, y as isize + dy), at(x as isize + r as isize, y as isize + dy));
                    hist[gone] -= 1;
                    hist[come] += 1;
                    below = below + usize::from(come < m) - usize::from(gone < m);
                }
            }
            while below > half {
                m -= 1;
                below -= hist[m];
            }
            while m < 255 && below + hist[m] <= half {
                below += hist[m];
                m += 1;
            }
            out.v[y * w + x] = m as f32;
        }
    }
    out
}

/// Index `i` reflected into 0..n without repeating the edge pixel (OpenCV's default border).
pub(crate) fn reflect(i: isize, n: usize) -> usize {
    let n = n as isize;
    if n == 1 {
        return 0;
    }
    let mut i = i;
    while i < 0 || i >= n {
        i = if i < 0 { -i } else { 2 * n - 2 - i };
    }
    i as usize
}

/// A separable filter with taps centred on each pixel, borders reflected: across (as down the
/// turned plane), then down. Each output is the sum of its taps in order, from -0.0 (as
/// `Iterator::sum`).
fn separable(p: &Plane, taps: &[f32]) -> Plane {
    down(&turn(&down(&turn(p), taps)), taps)
}

/// The filter down the columns, a row of sums at a time.
fn down(p: &Plane, taps: &[f32]) -> Plane {
    let (w, h, r) = (p.w, p.h, (taps.len() / 2) as isize);
    let mut out = Plane::new(w, h, -0.0);
    for y in 0..h {
        let dst = &mut out.v[y * w..(y + 1) * w];
        for (t, &k) in taps.iter().enumerate() {
            let sy = reflect(y as isize + t as isize - r, h);
            for (o, &v) in dst.iter_mut().zip(&p.v[sy * w..(sy + 1) * w]) {
                *o += k * v;
            }
        }
    }
    out
}

/// The plane with rows and columns swapped.
fn turn(p: &Plane) -> Plane {
    let mut out = Plane::new(p.h, p.w, 0.0);
    for y in 0..p.h {
        for x in 0..p.w {
            out.v[x * p.h + y] = p.v[y * p.w + x];
        }
    }
    out
}

/// OpenCV's `GaussianBlur` of a float image with only `sigma` given: the kernel size is
/// `round(8 σ + 1)`, made odd.
pub(crate) fn gaussian(p: &Plane, sigma: f64) -> Plane {
    let k = ((sigma * 8.0 + 1.0).round_ties_even() as usize) | 1;
    let c = (k / 2) as f64;
    let raw: Vec<f64> = (0..k).map(|i| (-(i as f64 - c).powi(2) / (2.0 * sigma * sigma)).exp()).collect();
    let sum: f64 = raw.iter().sum();
    separable(p, &raw.iter().map(|v| (v / sum) as f32).collect::<Vec<_>>())
}

/// OpenCV's `blur`: the mean of the `k` × `k` square, borders reflected.
fn box_mean(p: &Plane, k: usize) -> Plane {
    separable(p, &vec![1.0 / k as f32; k])
}

/// NumPy's default percentile (linear between the two nearest ranks).
fn percentile(values: &mut [f32], q: f64) -> f64 {
    values.sort_by(f32::total_cmp);
    let pos = q / 100.0 * (values.len() - 1) as f64;
    let (lo, frac) = (pos.floor() as usize, pos - pos.floor());
    let hi = (lo + 1).min(values.len() - 1);
    f64::from(values[lo]) + (f64::from(values[hi]) - f64::from(values[lo])) * frac
}

/// Where the page is lit paper (1) or not (0), and that weight blurred finely and coarsely: the
/// same for every light found over the same paper.
struct Paper {
    weight: Plane,
    fine: Plane,
    coarse: Plane,
}

impl Paper {
    fn new(weight: Plane) -> Self {
        let (fine, coarse) = (gaussian(&weight, BLUR), gaussian(&weight, FILL_SIGMA));
        Self { weight, fine, coarse }
    }
}

/// The blur of `values` counting only where `weight` is, given the blur of the weight itself.
fn weighted_blur(values: &Plane, weight: &Plane, den: &Plane, sigma: f64) -> Plane {
    gaussian(&values.zip(weight, |v, w| v * w), sigma).zip(den, |n, d| n / d.max(1e-4))
}

/// Where the page is not lit paper: darker than the paper near it, or busy with a picture, and
/// with `printed_fills` a printed fill.
fn content(smooth: &Plane, printed_fills: bool) -> Plane {
    content_with(smooth, printed_fills.then(|| fills(smooth)).as_ref())
}

/// [`content`] with the printed fills already found (`None`: no fills kept).
fn content_with(smooth: &Plane, printed_fills: Option<&Plane>) -> Plane {
    let nearby = gaussian(&morph(smooth, &ellipse(61), true), 20.0);
    let dark = smooth.zip(&nearby, |s, n| f32::from(s < CONTENT_REL * n));
    let mean = box_mean(smooth, 9);
    let square = box_mean(&smooth.map(|s| s * s), 9);
    let busy = mean.zip(&square, |m, s| f32::from((s - m * m).max(0.0).sqrt() > TEXTURE * m.max(1.0)));
    // pictures: dense busy networks become solid after a closing; a lone edge of light stays a
    // thin band and opens away
    let busy = open(&close(&busy, &ellipse(15)), &ellipse(OPEN));
    let mut found = dark.zip(&busy, f32::max);
    if let Some(fills) = printed_fills {
        found = found.zip(fills, f32::max);
    }
    morph(&open(&found, &rect(9)), &rect(5), true)
}

/// Printed fills: a grey band or a shaded table column wider than the closing stays in the
/// text-free light as a dim patch, and as light it would be lifted to white. A fill is a patch
/// enclosed all round by sharp steps, darker than the light just outside it, and clear of the
/// page's edge. A shadow's edge is soft and leaves no step, so a shadow joins the rest of the
/// page; a beam of light has sharp edges but runs to the page's edge.
fn fills(smooth: &Plane) -> Plane {
    let (w, h) = (smooth.w, smooth.h);
    let near = ellipse(9);
    let spread = morph(smooth, &near, true).zip(&morph(smooth, &near, false), |a, b| a - b);
    let at = |x: isize, y: isize| smooth.v[reflect(y, h) * w + reflect(x, w)];
    let mut step = Plane::new(w, h, 0.0);
    for y in 0..h as isize {
        for x in 0..w as isize {
            let gx = (at(x + 1, y - 1) + 2.0 * at(x + 1, y) + at(x + 1, y + 1) - at(x - 1, y - 1) - 2.0 * at(x - 1, y) - at(x - 1, y + 1)) / 8.0;
            let gy = (at(x - 1, y + 1) + 2.0 * at(x, y + 1) + at(x + 1, y + 1) - at(x - 1, y - 1) - 2.0 * at(x, y - 1) - at(x + 1, y - 1)) / 8.0;
            let i = y as usize * w + x as usize;
            step.v[i] = f32::from(gx.hypot(gy) > FILL_SHARP * spread.v[i] && spread.v[i] > FILL_FLOOR);
        }
    }
    let step = morph(&step, &rect(3), true);
    let mut out = Plane::new(w, h, 0.0);
    let mut seen: Vec<bool> = step.v.iter().map(|&s| s > 0.0).collect();
    let ring_rows = ellipse(15);
    let reach = ring_rows.len() / 2;
    for start in 0..w * h {
        if seen[start] {
            continue;
        }
        // one patch: the 4-connected pixels without a step
        seen[start] = true;
        let (mut patch, mut todo) = (Vec::new(), vec![start]);
        let (mut x0, mut y0, mut x1, mut y1) = (w, h, 0, 0);
        while let Some(i) = todo.pop() {
            let (x, y) = (i % w, i / w);
            patch.push(i);
            (x0, y0, x1, y1) = (x0.min(x), y0.min(y), x1.max(x), y1.max(y));
            let mut visit = |j: usize| {
                if !seen[j] {
                    seen[j] = true;
                    todo.push(j);
                }
            };
            if x > 0 {
                visit(i - 1);
            }
            if x + 1 < w {
                visit(i + 1);
            }
            if y > 0 {
                visit(i - w);
            }
            if y + 1 < h {
                visit(i + w);
            }
        }
        if patch.len() < FILL_AREA || patch.len() as f64 > FILL_MAX * (w * h) as f64 || x0 == 0 || y0 == 0 || x1 + 1 == w || y1 + 1 == h {
            continue;
        }
        // the light just outside it: within the 15 × 15 ellipse of the patch, not on a step
        let (bx0, by0) = (x0.saturating_sub(reach), y0.saturating_sub(reach));
        let (bx1, by1) = ((x1 + reach).min(w - 1), (y1 + reach).min(h - 1));
        let (bw, bh) = (bx1 - bx0 + 1, by1 - by0 + 1);
        let mut mask = Plane::new(bw, bh, 0.0);
        for &i in &patch {
            mask.v[(i / w - by0) * bw + (i % w - bx0)] = 1.0;
        }
        let grown = morph(&mask, &ring_rows, true);
        let mut outside: Vec<f32> = Vec::new();
        for y in 0..bh {
            for x in 0..bw {
                let (k, i) = (y * bw + x, (y + by0) * w + (x + bx0));
                if grown.v[k] > 0.0 && mask.v[k] == 0.0 && step.v[i] == 0.0 {
                    outside.push(smooth.v[i]);
                }
            }
        }
        if outside.len() < 20 {
            continue;
        }
        let mut inside: Vec<f32> = patch.iter().map(|&i| smooth.v[i]).collect();
        let (inside, outside) = (percentile(&mut inside, 50.0) as f32, percentile(&mut outside, 50.0) as f32);
        if inside < FILL_REL * outside {
            for &i in &patch {
                out.v[i] = 1.0;
            }
        }
    }
    out
}

/// The light on each pixel of the 512 × 512 copy (0–255) and the paper level it is evened to.
/// Printed fills are kept out of the light for Pro Scan only: Color Boost's network turns a kept
/// grey fill darker than the scan.
fn light_field(rgb: &[[u8; 3]], w: usize, h: usize, printed_fills: bool) -> (Plane, f32) {
    let small = area_resize_rgb(rgb, w, h, WORK, WORK);
    let bright = Plane { w: WORK, h: WORK, v: small.iter().map(|p| f32::from(*p.iter().max().unwrap_or(&0))).collect() };
    let smooth = median(&close(&bright, &ellipse(CLOSE)), MEDIAN);
    let paper = Paper::new(content(&smooth, printed_fills).map(|c| 1.0 - c));
    paper_field(&smooth, &paper)
}

/// The light as [`light_field`] finds it (from the brightest channel), and the light of each of
/// the red, green and blue channels found the same way over the same paper: a shadow's or a
/// lamp's colour shows as one channel's light differing from the others'. All on the 512 × 512
/// copy, each with its paper level.
pub(crate) fn light_fields_rgb(rgb: &[[u8; 3]], w: usize, h: usize) -> ((Plane, f32), [(Plane, f32); 3]) {
    let small = area_resize_rgb(rgb, w, h, WORK, WORK);
    let bright = Plane { w: WORK, h: WORK, v: small.iter().map(|p| f32::from(*p.iter().max().unwrap_or(&0))).collect() };
    let smooth = median(&close(&bright, &ellipse(CLOSE)), MEDIAN);
    let paper = Paper::new(content(&smooth, false).map(|c| 1.0 - c));
    let channel = |c: usize| {
        let plane = Plane { w: WORK, h: WORK, v: small.iter().map(|p| f32::from(p[c])).collect() };
        paper_field(&median(&close(&plane, &ellipse(CLOSE)), MEDIAN), &paper)
    };
    (paper_field(&smooth, &paper), [channel(0), channel(1), channel(2)])
}

/// The light from a text-free smoothed plane and the paper weight: a fine blur over the paper,
/// a wide one filling what is not paper, and the paper's level.
fn paper_field(smooth: &Plane, paper_weight: &Paper) -> (Plane, f32) {
    let Paper { weight, fine: fine_den, coarse: coarse_den } = paper_weight;
    let fine = weighted_blur(smooth, weight, fine_den, BLUR);
    let coarse = weighted_blur(smooth, weight, coarse_den, FILL_SIGMA);
    let mut paper: Vec<f32> = smooth.v.iter().zip(&weight.v).filter(|&(_, &w)| w > 0.0).map(|(&s, _)| s).collect();
    let level =
        if paper.len() as f64 > (WORK * WORK) as f64 * 0.05 { percentile(&mut paper, LEVEL_PCT) } else { percentile(&mut smooth.v.clone(), 90.0) }
            as f32;
    let mut field = Plane::new(WORK, WORK, level);
    for i in 0..WORK * WORK {
        let coarse = if coarse_den.v[i] > 0.02 { coarse.v[i] } else { level };
        let alpha = (fine_den.v[i] / 0.5).clamp(0.0, 1.0);
        field.v[i] = alpha * fine.v[i] + (1.0 - alpha) * coarse;
    }
    (field, level)
}

/// The gain for each pixel of the 512 × 512 copy.
fn gain_map(field: &Plane, level: f32) -> Plane {
    field.map(|f| (level / f.max(1.0)).clamp(GAIN_MIN, GAIN_MAX))
}

/// A 512 × 512 plane spread over `w` × `h` pixels (OpenCV's `INTER_LINEAR`).
pub(crate) fn spread(plane: &Plane, w: usize, h: usize, mut each: impl FnMut(usize, f32)) {
    spread_n([plane], w, h, |i, [v]| each(i, v));
}

/// [`spread`] for several planes at once.
fn spread_n<const N: usize>(planes: [&Plane; N], w: usize, h: usize, mut each: impl FnMut(usize, [f32; N])) {
    let (xs, ys) = (linear_table(WORK, w), linear_table(WORK, h));
    for (y, &(sy, fy)) in ys.iter().enumerate() {
        let sy1 = (sy + 1).min(WORK - 1);
        let rows = planes.map(|plane| (&plane.v[sy * WORK..(sy + 1) * WORK], &plane.v[sy1 * WORK..(sy1 + 1) * WORK]));
        for (x, &(sx, fx)) in xs.iter().enumerate() {
            let sx1 = (sx + 1).min(WORK - 1);
            each(
                y * w + x,
                rows.map(|(top, bottom)| {
                    let upper = top[sx] + (top[sx1] - top[sx]) * fx;
                    let lower = bottom[sx] + (bottom[sx1] - bottom[sx]) * fx;
                    upper + (lower - upper) * fy
                }),
            );
        }
    }
}

/// OpenCV's `INTER_LINEAR` positions along one axis: (first source index, share of the next).
pub(crate) fn linear_table(src: usize, dst: usize) -> Vec<(usize, f32)> {
    let scale = src as f64 / dst as f64;
    (0..dst)
        .map(|d| {
            let f = (d as f64 + 0.5) * scale - 0.5;
            let s = f.floor();
            if s < 0.0 {
                (0, 0.0)
            } else if s as usize >= src - 1 {
                (src - 1, 0.0)
            } else {
                (s as usize, (f - s) as f32)
            }
        })
        .collect()
}

/// Scanner testing's switches for Pro Scan's light step (#1112). Both on is the scanner as meant.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct LightOptions {
    /// Printed fills are kept out of the light, as pictures are. Off: lifted with the light, as
    /// before.
    pub printed_fills: bool,
    /// A flash's glare is taken away. Off: the gain alone darkens a flash spot, as before.
    pub flash_glare: bool,
}

impl Default for LightOptions {
    fn default() -> Self {
        Self { printed_fills: true, flash_glare: true }
    }
}

/// What Pro Scan's light step found on a page, for the diagnostics log.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct LightReport {
    /// Share of the page found as printed fills (0 with them switched off).
    pub fills: f32,
    /// Share of the page lit past a flash spot's threshold, whether or not its glare was taken away.
    pub flash: f32,
    /// Whether a flash's glare was taken away.
    pub glare_taken: bool,
}

/// The page with its light evened out, printed fills kept and a flash's glare taken away (Pro
/// Scan's).
pub(crate) fn flatten(rgb: &[[u8; 3]], w: usize, h: usize) -> Vec<[u8; 3]> {
    flatten_with(rgb, w, h, LightOptions::default()).0
}

/// [`flatten`] with Scanner testing's switches, and what it found.
pub(crate) fn flatten_with(rgb: &[[u8; 3]], w: usize, h: usize, options: LightOptions) -> (Vec<[u8; 3]>, LightReport) {
    let small = area_resize_rgb(rgb, w, h, WORK, WORK);
    let bright = Plane { w: WORK, h: WORK, v: small.iter().map(|p| f32::from(*p.iter().max().unwrap_or(&0))).collect() };
    let smooth = median(&close(&bright, &ellipse(CLOSE)), MEDIAN);
    let found = options.printed_fills.then(|| fills(&smooth));
    let mut report = LightReport { fills: found.as_ref().map_or(0.0, share), ..LightReport::default() };
    let paper = Paper::new(content_with(&smooth, found.as_ref()).map(|c| 1.0 - c));
    let (field, level) = paper_field(&smooth, &paper);
    let gain = gain_map(&field, level);
    let hot = field.map(|f| ((GAIN_MIN - level / f.max(1.0)) / (GAIN_MIN - FLASH_FULL)).clamp(0.0, 1.0));
    report.flash = share(&hot.map(|h| f32::from(h > 0.0)));
    if report.flash == 0.0 || !options.flash_glare {
        return (even(rgb, w, h, &gain), report);
    }
    report.glare_taken = true;
    // the light without the glare: each channel's light over the paper outside the spot, carried in
    let halo = morph(&field.map(|f| f32::from(level / f.max(1.0) < FLASH_HALO)), &ellipse(FLASH_GROW), true);
    let outside = Paper::new(paper.weight.zip(&halo, |w, h| if h > 0.0 { 0.0 } else { w }));
    // each channel's gain and the glare it takes away
    let [(g0, t0), (g1, t1), (g2, t2)] = [0, 1, 2].map(|c| {
        let plane = Plane { w: WORK, h: WORK, v: small.iter().map(|p| f32::from(p[c])).collect() };
        let smooth = median(&close(&plane, &ellipse(CLOSE)), MEDIAN);
        let ((own, own_level), (under, _)) = (paper_field(&smooth, &paper), paper_field(&smooth, &outside));
        let (mut each, mut glare) = (Plane::new(WORK, WORK, 0.0), Plane::new(WORK, WORK, 0.0));
        for i in 0..WORK * WORK {
            glare.v[i] = hot.v[i] * (own.v[i] - under.v[i]).max(0.0);
            let clear = (own_level / (own.v[i] - glare.v[i]).max(1.0)).clamp(GAIN_MIN, GAIN_MAX);
            each.v[i] = gain.v[i] + hot.v[i] * (clear - gain.v[i]);
        }
        (each, glare)
    });
    let mut out = vec![[0u8; 3]; w * h];
    spread_n([&g0, &t0, &g1, &t1, &g2, &t2], w, h, |i, v| {
        out[i] = [0, 1, 2].map(|c| ((f32::from(rgb[i][c]) - v[2 * c + 1]) * v[2 * c] + 0.5).clamp(0.0, 255.0) as u8);
    });
    (out, report)
}

/// The mean of a 0–1 plane: the share of it that is set.
fn share(plane: &Plane) -> f32 {
    plane.v.iter().sum::<f32>() / plane.v.len().max(1) as f32
}

/// The page with its light evened out, and for each pixel how far it sits in a flash spot: 0
/// where the light is under `low` × the paper level, 1 from `high` × (between, in proportion).
pub(crate) fn flatten_with_spot(rgb: &[[u8; 3]], w: usize, h: usize, low: f32, high: f32) -> (Vec<[u8; 3]>, Vec<f32>) {
    let (field, level) = light_field(rgb, w, h, false);
    flatten_with_spot_in(rgb, w, h, &field, level, low, high)
}

/// [`flatten_with_spot`] with the light already found ([`light_field`] without printed fills, or
/// the brightness of [`light_fields_rgb`], which is the same).
pub(crate) fn flatten_with_spot_in(rgb: &[[u8; 3]], w: usize, h: usize, field: &Plane, level: f32, low: f32, high: f32) -> (Vec<[u8; 3]>, Vec<f32>) {
    let flat = even(rgb, w, h, &gain_map(field, level));
    let level = level.max(1.0);
    let hot = field.map(|f| ((f / level - low) / (high - low)).clamp(0.0, 1.0));
    let mut spot = vec![0f32; w * h];
    spread(&hot, w, h, |i, v| spot[i] = v);
    (flat, spot)
}

fn even(rgb: &[[u8; 3]], w: usize, h: usize, gain: &Plane) -> Vec<[u8; 3]> {
    let mut out = vec![[0u8; 3]; w * h];
    spread(gain, w, h, |i, g| out[i] = rgb[i].map(|c| (f32::from(c) * g + 0.5).clamp(0.0, 255.0) as u8));
    out
}

#[cfg(test)]
mod tests {
    use super::{LightOptions, Plane, area_resize_rgb, ellipse, flatten, flatten_with, median, morph, percentile, rect};

    #[test]
    fn ellipse_matches_opencv() {
        // cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (15, 15)).sum(1) // 2
        let rows: Vec<usize> = ellipse(15);
        assert_eq!(rows, [0, 4, 5, 6, 6, 7, 7, 7, 7, 7, 6, 6, 5, 4, 0]);
        assert_eq!(ellipse(61)[..6], [0, 8, 11, 13, 15, 17]);
        assert_eq!(ellipse(31)[..6], [0, 5, 7, 9, 10, 11]);
        assert_eq!(rect(9), [4; 9]);
    }

    #[test]
    fn dilation_ignores_the_outside() {
        let mut p = Plane::new(5, 5, 0.0);
        p.v[12] = 9.0;
        let d = morph(&p, &rect(3), true);
        assert_eq!(d.v.iter().filter(|&&v| v == 9.0).count(), 9);
        let e = morph(&Plane::new(4, 4, 3.0), &ellipse(15), false);
        assert!(e.v.iter().all(|&v| v == 3.0));
    }

    #[test]
    fn median_of_a_spike_is_the_background() {
        let mut p = Plane::new(30, 30, 100.0);
        p.v[15 * 30 + 15] = 0.0;
        assert!(median(&p, 21).v.iter().all(|&v| v == 100.0));
    }

    #[test]
    fn percentile_is_numpys() {
        assert!((percentile(&mut [1.0, 2.0, 3.0, 4.0], 50.0) - 2.5).abs() < 1e-9);
        assert!((percentile(&mut [5.0, 1.0, 3.0], 90.0) - 4.6).abs() < 1e-9);
    }

    #[test]
    fn area_resize_averages() {
        let src = vec![[0u8, 100, 200], [100, 100, 100], [0, 100, 200], [100, 100, 100]];
        assert_eq!(area_resize_rgb(&src, 2, 2, 1, 1), vec![[50, 100, 150]]);
    }

    #[test]
    fn evenly_lit_paper_stays_and_a_shadow_lifts() {
        let (w, h) = (600, 800);
        let page: Vec<[u8; 3]> = (0..w * h)
            .map(|i| {
                let x = i % w;
                // the left third in shadow
                if x < w / 3 { [120, 118, 115] } else { [200, 198, 195] }
            })
            .collect();
        let flat = flatten(&page, w, h);
        let lit = flat[400 * w + 500];
        let shaded = flat[400 * w + 50];
        assert!((i32::from(lit[0]) - i32::from(shaded[0])).abs() < 12, "{lit:?} {shaded:?}");
    }

    #[test]
    fn a_printed_grey_band_stays_grey_and_a_soft_shadow_lifts() {
        let (w, h) = (600, 800);
        let page: Vec<[u8; 3]> = (0..w * h)
            .map(|i| {
                let (x, y) = (i % w, i / w);
                // a grey band with sharp edges, inside the paper (as a shaded table column)
                if (380..420).contains(&x) && (250..490).contains(&y) {
                    return [140, 140, 140];
                }
                // a soft shadow fading in over the left half
                let v = if x < 300 { 130.0 + 70.0 * x as f32 / 300.0 } else { 200.0 };
                [v as u8; 3]
            })
            .collect();
        let flat = flatten(&page, w, h);
        let (band, paper, shaded) = (flat[370 * w + 400][0], flat[370 * w + 520][0], flat[370 * w + 60][0]);
        assert!(f32::from(band) < 0.8 * f32::from(paper), "band {band} paper {paper}");
        assert!((i32::from(paper) - i32::from(shaded)).abs() < 15, "paper {paper} shaded {shaded}");
        // the report finds the band; Scanner testing's switch off lifts it with the light, as before
        let (on, found) = flatten_with(&page, w, h, LightOptions::default());
        assert_eq!(on, flat);
        assert!(found.fills > 0.0 && !found.glare_taken, "{found:?}");
        let (off, none) = flatten_with(&page, w, h, LightOptions { printed_fills: false, ..LightOptions::default() });
        assert_eq!(none.fills, 0.0);
        assert!(off[370 * w + 400][0] > band, "switched off, the band {} is lifted past {band}", off[370 * w + 400][0]);
    }

    #[test]
    fn a_flash_spot_goes_back_to_the_paper_with_its_ink() {
        let (w, h) = (600, 800);
        // yellowish paper with lines of print, under a bluish flash's glare that lies on ink and paper alike
        let page: Vec<[u8; 3]> = (0..w * h)
            .map(|i| {
                let (x, y) = (i % w, i / w);
                let r2 = ((x as f32 - 300.0).powi(2) + (y as f32 - 400.0).powi(2)) / (2.0 * 70.0f32.powi(2));
                let glare = 150.0 * (-r2).exp();
                let base = if y % 24 < 3 && (60..540).contains(&x) { [30.0, 28.0, 25.0] } else { [90.0, 82.0, 68.0] };
                [base[0] + 0.85 * glare, base[1] + 0.9 * glare, base[2] + glare].map(|v: f32| v.round().min(255.0) as u8)
            })
            .collect();
        let flat = flatten(&page, w, h);
        let at = |x: usize, y: usize| flat[y * w + x].map(f32::from);
        let luma = |p: [f32; 3]| 0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2];
        // paper and print in the spot's middle and far from it (row 414 is paper, row 409 print)
        let (spot, far) = (at(300, 414), at(560, 414));
        assert!((luma(spot) - luma(far)).abs() < 0.08 * luma(far), "spot {spot:?} far {far:?}");
        assert!(((spot[2] - spot[0]) - (far[2] - far[0])).abs() < 8.0, "spot {spot:?} far {far:?}");
        let (ink, far_ink) = (luma(at(300, 409)), luma(at(100, 409)));
        let contrast = |paper: [f32; 3], ink: f32| (luma(paper) - ink) / luma(paper);
        assert!(contrast(spot, ink) > 0.8 * contrast(far, far_ink), "spot {spot:?} ink {ink} far {far:?} ink {far_ink}");
        // the report finds the spot; Scanner testing's switch off leaves the gain alone, as before
        let (on, found) = flatten_with(&page, w, h, LightOptions::default());
        assert_eq!(on, flat);
        assert!(found.flash > 0.0 && found.glare_taken, "{found:?}");
        let (off, kept) = flatten_with(&page, w, h, LightOptions { flash_glare: false, ..LightOptions::default() });
        assert!(kept.flash == found.flash && !kept.glare_taken, "{kept:?}");
        assert!(luma(off[414 * w + 300].map(f32::from)) > luma(spot) + 10.0, "switched off, the spot stays brighter than the paper");
    }
}
