//! Folio's independent PageCorners detector, evaluated on a thumbnail of at most 224 pixels per side.
//! Rank proposals from paper-colour components and from pairs of near-parallel Sobel/Hough lines.

use crate::{Photo, Quad};

type Point = [i32; 2];

struct Frame {
    w: usize,
    h: usize,
    luma: Vec<i32>,
    neutral: Vec<i32>,
    colour_distance: Vec<i32>,
    centre: i32,
    chroma: i32,
    rim: i32,
}

fn median(samples: &mut [i32]) -> i32 {
    let middle = samples.len() / 2;
    *samples.select_nth_unstable(middle).1
}

impl Frame {
    fn new(rgb: &[[u8; 3]], w: usize, h: usize) -> Self {
        let mut luma = Vec::with_capacity(rgb.len());
        let mut neutral = Vec::with_capacity(rgb.len());
        let mut deltas = Vec::with_capacity(rgb.len());
        let mut rim = Vec::with_capacity(2 * (w + h));
        for (i, p) in rgb.iter().enumerate() {
            let [r, g, b] = p.map(i32::from);
            let y = (77 * r + 150 * g + 29 * b) >> 8;
            let low = r.min(g).min(b);
            neutral.push((low - (r.max(g).max(b) - low) / 2).max(0));
            luma.push(y);
            deltas.push([r - g, b - g]);
            if i % w == 0 || i % w == w - 1 || i < w || i >= (h - 1) * w {
                rim.push(y);
            }
        }
        let mut ys = Vec::with_capacity(81);
        let mut reds = Vec::with_capacity(81);
        let mut blues = Vec::with_capacity(81);
        for j in -4..=4 {
            for k in -4..=4 {
                let y = h as i32 / 2 + j * h as i32 / 65;
                let x = w as i32 / 2 + k * w as i32 / 65;
                let i = y as usize * w + x as usize;
                ys.push(luma[i]);
                reds.push(deltas[i][0]);
                blues.push(deltas[i][1]);
            }
        }
        let (r, b) = (median(&mut reds), median(&mut blues));
        let colour_distance = deltas.into_iter().map(|[dr, db]| (dr - r).abs().max((db - b).abs())).collect();
        Self { w, h, luma, neutral, colour_distance, centre: median(&mut ys), chroma: r.abs().max(b.abs()), rim: median(&mut rim) }
    }

    fn index(&self, x: i32, y: i32) -> Option<usize> {
        (x >= 0 && y >= 0 && x < self.w as i32 && y < self.h as i32).then(|| y as usize * self.w + x as usize)
    }
}

fn otsu(field: &[i32]) -> i32 {
    let mut hist = [0; 256];
    for &value in field {
        hist[value as usize] += 1;
    }
    let total = field.iter().sum::<i32>();
    let (mut low, mut partial, mut best, mut cut) = (0, 0, -1., 127);
    for (i, &n) in hist[..255].iter().enumerate() {
        low += n;
        partial += n * i as i32;
        let high = field.len() as i32 - low;
        if low == 0 || high == 0 {
            continue;
        }
        let diff = f64::from(partial) / f64::from(low) - f64::from(total - partial) / f64::from(high);
        let score = f64::from(low) * f64::from(high) * diff * diff;
        if score > best {
            best = score;
            cut = i as i32;
        }
    }
    cut
}

fn cross(a: Point, b: Point, c: Point) -> i32 {
    (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
}

fn convex_quad(points: &mut [Point]) -> Option<[Point; 4]> {
    points.sort_unstable();
    let mut hull = Vec::new();
    for &point in points.iter() {
        while hull.len() >= 2 && cross(hull[hull.len() - 2], hull[hull.len() - 1], point) <= 0 {
            hull.pop();
        }
        hull.push(point);
    }
    let split = hull.len();
    for &point in points.iter().rev().skip(1) {
        while hull.len() > split && cross(hull[hull.len() - 2], hull[hull.len() - 1], point) <= 0 {
            hull.pop();
        }
        hull.push(point);
    }
    hull.pop();
    while hull.len() > 4 {
        let n = hull.len();
        let drop = (0..n).min_by_key(|&i| cross(hull[(i + n - 1) % n], hull[i], hull[(i + 1) % n]).abs())?;
        hull.remove(drop);
    }
    hull.try_into().ok()
}

#[derive(Default)]
struct Best {
    score: f64,
    points: Option<[Point; 4]>,
}

fn components(mut mask: Vec<bool>, f: &Frame, best: &mut Best, sense: i32) {
    let mut queue = Vec::new();
    for seed in 0..mask.len() {
        if !mask[seed] {
            continue;
        }
        queue.clear();
        queue.push(seed);
        mask[seed] = false;
        let mut head = 0;
        let total = mask.len();
        while head < queue.len() {
            let i = queue[head];
            head += 1;
            let mut visit = |j| {
                if std::mem::replace(&mut mask[j], false) {
                    queue.push(j);
                }
            };
            if i % f.w > 0 {
                visit(i - 1);
            }
            if i % f.w + 1 < f.w {
                visit(i + 1);
            }
            if i >= f.w {
                visit(i - f.w);
            }
            if i + f.w < total {
                visit(i + f.w);
            }
        }
        if queue.len() < mask.len() / 12 || queue.len() as f64 > mask.len() as f64 * 0.97 {
            continue;
        }
        let mut rows = vec![(f.w, 0); f.h];
        for &i in &queue {
            let x = i % f.w;
            let row = &mut rows[i / f.w];
            row.0 = row.0.min(x);
            row.1 = row.1.max(x);
        }
        let mut points = Vec::new();
        for (y, (left, right)) in rows.into_iter().enumerate() {
            if left <= right {
                points.push([left as i32, y as i32]);
                if right != left {
                    points.push([right as i32, y as i32]);
                }
            }
        }
        if let Some(poly) = convex_quad(&mut points) {
            evaluate(poly, queue.len(), f, best, sense);
        }
    }
}

fn evaluate(mut p: [Point; 4], count: usize, f: &Frame, best: &mut Best, sense: i32) {
    let (w, h) = (f.w as f64, f.h as f64);
    let frame_corners = p.iter().filter(|&&[x, y]| (x <= 1 || x >= f.w as i32 - 2) && (y <= 1 || y >= f.h as i32 - 2)).count();
    if frame_corners >= 3 {
        return;
    }
    let area: f64 = (0..4)
        .map(|i| {
            let [x, y] = p[i];
            let [xx, yy] = p[(i + 1) % 4];
            f64::from(x * yy - xx * y) * 0.5
        })
        .sum();
    let coverage = area / (w * h);
    if !(0.08..=0.97).contains(&coverage) || (count as f64) < area * 0.42 {
        return;
    }
    let mut dirs = [[0.; 2]; 4];
    let mut support = [0.; 4];
    for i in 0..4 {
        let [x, y] = p[i].map(f64::from);
        let [xx, yy] = p[(i + 1) % 4].map(f64::from);
        let len = (xx - x).hypot(yy - y);
        if len < w.min(h) * 0.12 {
            return;
        }
        let (dx, dy) = ((xx - x) / len, (yy - y) / len);
        dirs[i] = [dx, dy];
        let (mut sum, mut measured) = (0., 0);
        for k in 1..18 {
            let (sx, sy) = (x + dx * len * (k as f64 / 18.), y + dy * len * (k as f64 / 18.));
            let (mut inner, mut n) = (0., 0);
            for fraction in [0.011, 0.023, 0.043] {
                let d = (w.min(h) * fraction).max(1.1);
                let sample = |x: f64, y: f64| f.index((x + 0.5).floor() as i32, (y + 0.5).floor() as i32);
                if let (Some(a), Some(b)) = (sample(sx - dy * d, sy + dx * d), sample(sx + dy * d, sy - dx * d)) {
                    let delta = if sense == 0 {
                        f64::from(f.colour_distance[b] - f.colour_distance[a]) / 18.
                    } else {
                        f64::from(sense * (f.neutral[a] - f.neutral[b])) / 38.
                    };
                    inner += delta.clamp(-0.8, 1.);
                    n += 1;
                }
            }
            if n > 0 {
                sum += inner / f64::from(n);
                measured += 1;
            }
        }
        support[i] = if measured >= 5 { sum / f64::from(measured) } else { 0.05 };
    }
    let sum: f64 = support.iter().sum();
    support.sort_by(f64::total_cmp);
    let dot = |i: usize, j: usize| (dirs[i][0] * dirs[j][0] + dirs[i][1] * dirs[j][1]).abs();
    let rect = (0..4).map(|i| 1. - dot(i, (i + 1) % 4)).sum::<f64>() / 4.;
    let parallel = (dot(0, 2) + dot(1, 3)) / 2.;
    let cx = p.iter().map(|v| f64::from(v[0])).sum::<f64>() / (4. * w);
    let cy = p.iter().map(|v| f64::from(v[1])).sum::<f64>() / (4. * h);
    let mut score = 0.38 * sum / 4. + 0.22 * (support[0] + support[1]) / 2. + 0.10 * rect + 0.11 * parallel + 0.21 * coverage.sqrt();
    if sense == 0 && f.chroma > 18 {
        score += 0.24;
    }
    score += 0.21 * (rect - 0.8) + 0.05 * (parallel - 0.9) - 0.12 * (cx - 0.5).hypot(cy - 0.5);
    score -= 0.13 * (0.45 - support[0]).max(0.);
    let mut inside = 0.;
    for u in [0.06, 0.22, 0.5, 0.78, 0.94] {
        for v in [0.06, 0.22, 0.5, 0.78, 0.94] {
            let at = |i: usize| {
                ((1. - v) * ((1. - u) * f64::from(p[0][i]) + u * f64::from(p[1][i]))
                    + v * ((1. - u) * f64::from(p[3][i]) + u * f64::from(p[2][i]))
                    + 0.5)
                    .floor() as usize
            };
            let j = at(1) * f.w + at(0);
            let delta = if sense == 0 { f64::from(f.colour_distance[j] - 14) / 18. } else { f64::from(sense * (f.centre - f.luma[j]) - 30) / 35. };
            inside += delta.clamp(0., 1.);
        }
    }
    score -= 0.36 * inside / 25.;
    if score > best.score && score >= 0.46 {
        let start = (0..4)
            .min_by(|&a, &b| {
                let key = |i: usize| f64::from(p[i][0]) / w + f64::from(p[i][1]) / h;
                key(a).total_cmp(&key(b))
            })
            .unwrap_or(0);
        p.rotate_left(start);
        best.score = score;
        best.points = Some(p);
    }
}

#[derive(Clone, Copy)]
struct Line {
    x: f64,
    y: f64,
    rho: f64,
}
impl Line {
    fn dot(self, b: Self) -> f64 {
        self.x * b.x + self.y * b.y
    }
    fn intersection(self, b: Self) -> [f64; 2] {
        let det = self.x * b.y - self.y * b.x;
        [(self.rho * b.y - b.rho * self.y) / det, (self.x * b.rho - b.x * self.rho) / det]
    }
}

fn line_quads(f: &Frame, best: &mut Best) {
    const BINS: i32 = 90;
    let diag = (f.w as f64).hypot(f.h as f64).ceil() as i32;
    let stride = 2 * diag + 1;
    let mut acc = vec![0i32; (BINS * stride) as usize];
    let angles: Vec<_> = (0..BINS).map(|a| (f64::from(a) * std::f64::consts::PI / f64::from(BINS)).sin_cos()).collect();
    let w = f.w;
    let l = &f.luma;
    let round = |x: f64| (x + 0.5).floor() as i32;
    for y in 2..f.h - 2 {
        for x in 2..w - 2 {
            let i = y * w + x;
            let gx = l[i - w + 1] + 2 * l[i + 1] + l[i + w + 1] - l[i - w - 1] - 2 * l[i - 1] - l[i + w - 1];
            let gy = l[i + w - 1] + 2 * l[i + w] + l[i + w + 1] - l[i - w - 1] - 2 * l[i - w] - l[i - w + 1];
            let mag = gx.abs() + gy.abs();
            if mag < 38 {
                continue;
            }
            let centre = round(f64::from(gy).atan2(f64::from(gx)) * (f64::from(BINS) / std::f64::consts::PI));
            for d in -4..=4 {
                let a = (centre + d).rem_euclid(BINS);
                let (sin, cos) = angles[a as usize];
                let rho = round(x as f64 * cos + y as f64 * sin);
                acc[(a * stride + diag + rho) as usize] += (1 + mag / 48).min(6);
            }
        }
    }
    let mut lines: Vec<Line> = Vec::new();
    for _ in 0..53 {
        // Reverse iteration gives the first bin when multiple votes tie.
        let Some((i, &votes)) = acc.iter().enumerate().rev().max_by_key(|(_, v)| *v) else {
            break;
        };
        if f64::from(votes) < f.w.min(f.h) as f64 * 0.35 {
            break;
        }
        let a = i as i32 / stride;
        let rho = i as i32 % stride - diag;
        let (y, x) = angles[a as usize];
        let line = Line { x, y, rho: f64::from(rho) };
        for da in -2..=2 {
            let b = (a + da).rem_euclid(BINS);
            let r = if (a - b).abs() > BINS / 2 { -rho } else { rho };
            for dr in -3..=3 {
                if (r + dr).abs() <= diag {
                    acc[(b * stride + diag + r + dr) as usize] = 0;
                }
            }
        }
        if !lines.iter().any(|old| {
            let dot = old.dot(line);
            dot.abs() > 0.995 && (old.rho - line.rho * dot.signum()).abs() < 4.
        }) {
            lines.push(line);
        }
    }
    let mut pairs: Vec<(Line, Line)> = Vec::new();
    for (i, &a) in lines.iter().enumerate() {
        for &b in &lines[..i] {
            let dot = a.dot(b);
            if dot.abs() <= 0.89 || (a.rho - b.rho * dot.signum()).abs() <= f.w.min(f.h) as f64 * 0.16 {
                continue;
            }
            for &(c, d) in &pairs {
                if a.dot(c).abs() > 0.5 || b.dot(d).abs() > 0.56 {
                    continue;
                }
                let corners = [a.intersection(c), b.intersection(c), b.intersection(d), a.intersection(d)];
                if !corners
                    .iter()
                    .all(|&[x, y]| x >= -0.025 * f.w as f64 && x <= 1.025 * f.w as f64 && y >= -0.025 * f.h as f64 && y <= 1.025 * f.h as f64)
                {
                    continue;
                }
                let mut poly = corners.map(|[x, y]| [round(x).clamp(0, f.w as i32 - 1), round(y).clamp(0, f.h as i32 - 1)]);
                if cross(poly[0], poly[1], poly[2]) < 0 {
                    poly.reverse();
                }
                evaluate(poly, w * f.h, f, best, 1);
            }
            pairs.push((a, b));
        }
    }
}

pub fn detect_pixels(rgb: &[[u8; 3]], w: usize, h: usize) -> Option<([f32; 8], f32)> {
    if !(12..=224).contains(&w) || !(12..=224).contains(&h) || rgb.len() != w * h {
        return None;
    }
    let f = Frame::new(rgb, w, h);
    let mut best = Best::default();
    for field in [&f.luma, &f.neutral] {
        let cut = otsu(field);
        for off in [-9, 0, 9, 18] {
            components(field.iter().map(|&v| v >= cut + off).collect(), &f, &mut best, 1);
        }
    }
    if f.chroma > 18 {
        for tol in [11, 20] {
            components((0..rgb.len()).map(|i| f.colour_distance[i] < tol && f.luma[i] > f.centre - 50).collect(), &f, &mut best, 0);
        }
    }
    if f.rim > f.centre + 14 {
        let cut = otsu(&f.luma);
        components(f.luma.iter().map(|&v| v <= cut).collect(), &f, &mut best, -1);
    }
    line_quads(&f, &mut best);
    best.points.map(|points| {
        (std::array::from_fn(|i| points[i / 2][i % 2] as f32 / ((if i % 2 == 0 { w } else { h }) - 1) as f32), best.score.min(1.) as f32)
    })
}

pub(crate) fn detect(photo: &Photo) -> Option<(Quad, f32)> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let rgb = photo.rgb.as_chunks::<3>().0;
    if w == 0 || h == 0 || w.checked_mul(h) != Some(rgb.len()) || photo.rgb.len() % 3 != 0 {
        return None;
    }
    let scale = (224. / w.max(h) as f32).min(1.);
    let (sw, sh) = ((w as f32 * scale).round() as usize, (h as f32 * scale).round() as usize);
    if sw < 12 || sh < 12 {
        return None;
    }
    let mut small = Vec::with_capacity(sw * sh);
    // Bitmap.createScaledBitmap(..., true) samples at destination pixel centres.
    for y in 0..sh {
        let sy = ((y as f64 + 0.5) * h as f64 / sh as f64 - 0.5).clamp(0., (h - 1) as f64);
        let iy = sy as usize;
        let fy = sy - iy as f64;
        for x in 0..sw {
            let sx = ((x as f64 + 0.5) * w as f64 / sw as f64 - 0.5).clamp(0., (w - 1) as f64);
            let ix = sx as usize;
            let fx = sx - ix as f64;
            let x1 = (ix + 1).min(w - 1);
            let y1 = (iy + 1).min(h - 1);
            small.push(std::array::from_fn(|c| {
                let row = |yy: usize| (1. - fx) * f64::from(rgb[yy * w + ix][c]) + fx * f64::from(rgb[yy * w + x1][c]);
                ((1. - fy) * row(iy) + fy * row(y1)).round() as u8
            }));
        }
    }
    let (shares, score) = detect_pixels(&small, sw, sh)?;
    Some((Quad::from_shares(&shares, photo.width, photo.height).ok()?, score))
}
