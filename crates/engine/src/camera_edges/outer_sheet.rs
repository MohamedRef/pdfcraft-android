//! Find a dim, printed sheet beside a much brighter opening. A ruled line can have strong
//! local contrast, so evaluate the surface on both sides of the four putative edges.
type Point = [f32; 2];
type Quad = [Point; 4];

#[derive(Clone, Copy, Default)]
struct Pixel {
    luma: u8,
    red_green: i16,
    blue_green: i16,
    ink: bool,
}

struct Frame {
    w: usize,
    h: usize,
    pixels: Vec<Pixel>,
}

impl Frame {
    fn at(&self, x: f32, y: f32) -> Pixel {
        let x = (x as usize).min(self.w - 1);
        let y = (y as usize).min(self.h - 1);
        self.pixels[y * self.w + x]
    }
}

/// Identify compact, saturated apertures using the same connectivity criterion as the outer edge search.
pub(super) fn has_bright_opening(gray: &[u8], width: usize, height: usize) -> bool {
    !opening_centers(gray.iter().map(|&v| v > 239).collect(), width, height).is_empty()
}

fn opening_centers(mut lit: Vec<bool>, width: usize, height: usize) -> Vec<Point> {
    let size = lit.len();
    let mut queue = Vec::new();
    let mut openings = Vec::new();
    for seed in 0..size {
        if !lit[seed] {
            continue;
        }
        lit[seed] = false;
        queue.clear();
        queue.push(seed);
        let (mut x0, mut x1, mut y0, mut y1) = (width, 0, height, 0);
        let (mut sx, mut sy) = (0, 0);
        let mut pos = 0;
        while pos < queue.len() {
            let i = queue[pos];
            pos += 1;
            let (x, y) = (i % width, i / width);
            x0 = x0.min(x);
            x1 = x1.max(x);
            y0 = y0.min(y);
            y1 = y1.max(y);
            sx += x;
            sy += y;
            for yy in y.saturating_sub(1)..=(y + 1).min(height - 1) {
                for xx in x.saturating_sub(1)..=(x + 1).min(width - 1) {
                    let n = yy * width + xx;
                    if std::mem::replace(&mut lit[n], false) {
                        queue.push(n);
                    }
                }
            }
        }
        let n = queue.len() as f32;
        let share = n / size as f32;
        let (bw, bh) = ((x1 - x0 + 1) as f32, (y1 - y0 + 1) as f32);
        if (0.023..0.39).contains(&share) && bw >= 0.10 * width as f32 && bh >= 0.10 * height as f32 && n >= 0.56 * bw * bh {
            openings.push([sx as f32 / n, sy as f32 / n]);
        }
    }
    openings
}

fn blur(data: &[f32], w: usize, h: usize, kernel: &[f32]) -> Vec<f32> {
    let mut tmp = vec![0.; w * h];
    let mut out = tmp.clone();
    let r = (kernel.len() / 2) as isize;
    for y in 0..h {
        for x in 0..w {
            tmp[y * w + x] =
                kernel.iter().enumerate().map(|(i, k)| data[y * w + (x as isize + i as isize - r).clamp(0, w as isize - 1) as usize] * k).sum();
        }
    }
    for y in 0..h {
        for x in 0..w {
            out[y * w + x] =
                kernel.iter().enumerate().map(|(i, k)| tmp[(y as isize + i as isize - r).clamp(0, h as isize - 1) as usize * w + x] * k).sum();
        }
    }
    out
}

fn local_contrast(gray: &[f32], w: usize, h: usize) -> Vec<f32> {
    // Contrast-limited local histograms reveal the faint paper outline without letting a
    // clipped window set the scale for the whole photograph.
    let (nx, ny) = (6, 6);
    let (tw, th) = (w.div_ceil(nx), h.div_ceil(ny));
    let mut tables = vec![[0f32; 256]; nx * ny];
    for ty in 0..ny {
        for tx in 0..nx {
            let mut hist = [0usize; 256];
            let mut total = 0;
            for y in ty * th..((ty + 1) * th).min(h) {
                for x in tx * tw..((tx + 1) * tw).min(w) {
                    hist[gray[y * w + x] as usize] += 1;
                    total += 1;
                }
            }
            let limit = ((total as f32 * 2.2 / 256.) as usize).max(1);
            let mut extra = 0;
            for v in &mut hist {
                extra += v.saturating_sub(limit);
                *v = (*v).min(limit);
            }
            let residual = extra % 256;
            let step = 256 / residual.max(1);
            let mut sum = 0;
            for (level, n) in hist.iter().enumerate() {
                sum += n + extra / 256 + usize::from(level % step == 0 && level / step < residual);
                tables[ty * nx + tx][level] = sum as f32 * 255. / total.max(1) as f32;
            }
        }
    }
    let mut out = gray.to_vec();
    for y in 0..h {
        for x in 0..w {
            let gx = (x as f32 / tw as f32 - 0.5).clamp(0., 5.);
            let gy = (y as f32 / th as f32 - 0.5).clamp(0., 5.);
            let (ix, iy) = (gx as usize, gy as usize);
            let (fx, fy) = (gx - ix as f32, gy - iy as f32);
            let l = gray[y * w + x] as usize;
            let at = |row: usize| (1. - fx) * tables[row * nx + ix][l] + fx * tables[row * nx + (ix + 1).min(nx - 1)][l];
            out[y * w + x] = (1. - fy) * at(iy) + fy * at((iy + 1).min(ny - 1));
        }
    }
    out
}

#[derive(Clone, Copy)]
struct Line {
    slope: f32,
    intercept: f32,
    center: Point,
    extent: f32,
}
impl Line {
    fn value(self, x: f32) -> f32 {
        self.slope * x + self.intercept
    }
}

/// Grow connected pixels with a common gradient direction, then fit the straight
/// segments whose length and orthogonal residual support a paper edge.
fn lines(gray: &[f32], w: usize, h: usize) -> [Vec<Line>; 2] {
    let smoothed = blur(gray, w, h, &[0.15, 0.70, 0.15]);
    let mut gradients = vec![[0.; 2]; w * h];
    let mut strength = vec![0.; w * h];
    let mut order = Vec::new();
    for y in 0..h - 1 {
        for x in 0..w - 1 {
            let i = y * w + x;
            let a = smoothed[i + w + 1] - smoothed[i];
            let b = smoothed[i + 1] - smoothed[i + w];
            let (gx, gy) = ((a + b) * 0.5, (a - b) * 0.5);
            let mag = gx.hypot(gy);
            if mag > 4.4 {
                gradients[i] = [gx / mag, gy / mag];
                strength[i] = mag;
                order.push(i);
            }
        }
    }
    order.sort_unstable_by(|&a, &b| strength[b].total_cmp(&strength[a]).then_with(|| a.cmp(&b)));
    let mut taken = vec![false; w * h];
    let mut queue = Vec::new();
    let mut result: [Vec<Line>; 2] = Default::default();
    let short = w.min(h) as f32;
    for seed in order {
        if taken[seed] {
            continue;
        }
        queue.clear();
        queue.push(seed);
        taken[seed] = true;
        let [mut gx, mut gy] = gradients[seed];
        let mut pos = 0;
        while pos < queue.len() {
            let i = queue[pos];
            pos += 1;
            let (x, y) = (i % w, i / w);
            let inv = 1. / gx.hypot(gy).max(0.01);
            let (nx, ny) = (gx * inv, gy * inv);
            for yy in y.saturating_sub(1)..=(y + 1).min(h - 1) {
                for xx in x.saturating_sub(1)..=(x + 1).min(w - 1) {
                    let n = yy * w + xx;
                    let g = gradients[n];
                    if !taken[n] && nx * g[0] + ny * g[1] > 0.924 {
                        taken[n] = true;
                        queue.push(n);
                        gx += g[0];
                        gy += g[1];
                    }
                }
            }
        }
        if queue.len() < 12 {
            continue;
        }
        let mut center = [0., 0.];
        let mut weight = 0.;
        for &i in &queue {
            let v = strength[i];
            weight += v;
            center[0] += (i % w) as f32 * v;
            center[1] += (i / w) as f32 * v;
        }
        center[0] /= weight;
        center[1] /= weight;
        let vertical = usize::from(gx.abs() > gy.abs());
        let a = vertical;
        let b = 1 - a;
        let (mut xx, mut xy, mut yy) = (0., 0., 0.);
        let mut lo = f32::MAX;
        let mut hi = f32::MIN;
        for &i in &queue {
            let point = [(i % w) as f32, (i / w) as f32];
            let dx = point[a] - center[a];
            let dy = point[b] - center[b];
            let v = strength[i];
            xx += dx * dx * v;
            xy += dx * dy * v;
            yy += dy * dy * v;
            lo = lo.min(point[a]);
            hi = hi.max(point[a]);
        }
        let extent = hi - lo;
        if xx < 1. || extent < short * 0.095 {
            continue;
        }
        let slope = xy / xx;
        let thickness = ((yy - slope * xy) / weight).max(0.).sqrt();
        if slope.abs() > 0.68 || thickness > (0.025 * extent).max(1.25) {
            continue;
        }
        center[0] += 0.5;
        center[1] += 0.5;
        result[a].push(Line { slope, intercept: center[b] - slope * center[a], center, extent });
    }
    for (axis, list) in result.iter_mut().enumerate() {
        list.sort_by(|a, b| b.extent.total_cmp(&a.extent));
        let mut keep: Vec<Line> = Vec::new();
        let mid = (if axis == 0 { w } else { h }) as f32 / 2.;
        for &line in list.iter() {
            if keep.iter().all(|x| (x.value(mid) - line.value(mid)).abs() >= 2. || (x.slope - line.slope).abs() >= 0.055) {
                keep.push(line);
            }
            if keep.len() == 24 {
                break;
            }
        }
        *list = keep;
    }
    result
}

fn cross(a: Point, b: Point, c: Point) -> f32 {
    (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
}
fn area(q: &Quad) -> f32 {
    (cross(q[0], q[1], q[2]) + cross(q[0], q[2], q[3])) * 0.5
}
fn contains(q: &Quad, p: Point) -> bool {
    (0..4).all(|i| cross(q[i], q[(i + 1) % 4], p) >= 0.)
}
fn mix(p: Point, q: Point, t: f32) -> Point {
    [p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t]
}
fn intersection(h: Line, v: Line) -> Point {
    let x = (v.slope * h.intercept + v.intercept) / (1. - h.slope * v.slope);
    [x, h.value(x)]
}

#[derive(Clone, Copy)]
struct Candidate {
    score: f32,
    area: f32,
    points: Quad,
}

/// Score quadrilaterals on substrate consistency, printed detail, and contrast across
/// each boundary. This rejects many rectangles made by ink inside the page.
fn evaluate(frame: &Frame, q: Quad, ls: [Line; 4], openings: &[Point]) -> Option<Candidate> {
    let (w, h) = (frame.w as f32, frame.h as f32);
    if q.iter().any(|&[x, y]| x < -w * 0.1 || x > w * 1.1 || y < -h * 0.06 || y > h * 1.06) {
        return None;
    }
    if (0..4).any(|i| cross(q[i], q[(i + 1) % 4], q[(i + 2) % 4]) <= 0.) {
        return None;
    }
    let coverage = area(&q) / (w * h);
    if !(0.09..0.76).contains(&coverage) {
        return None;
    }
    let center = [q.iter().map(|p| p[0]).sum::<f32>() / 4., q.iter().map(|p| p[1]).sum::<f32>() / 4.];
    if !openings.iter().any(|&p| !contains(&q, p) && ((p[0] - center[0]) / w).hypot((p[1] - center[1]) / h) > 0.34) {
        return None;
    }
    let mut lengths = [0.; 4];
    let mut norm = [[0.; 2]; 4];
    for i in 0..4 {
        let a = q[i];
        let b = q[(i + 1) % 4];
        let (dx, dy) = (b[0] - a[0], b[1] - a[1]);
        let length = dx.hypot(dy);
        if length < 0.17 * w.min(h) {
            return None;
        }
        let p = ls[i].center;
        let t = ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / (length * length);
        if !(-0.15..1.15).contains(&t) {
            return None;
        }
        lengths[i] = length;
        norm[i] = [-dy / length, dx / length];
    }
    let shortest = lengths.iter().copied().fold(f32::MAX, f32::min);
    if lengths.iter().any(|&v| v > shortest * 2.7) {
        return None;
    }
    const N: usize = 16 * 17;
    let mut u = [0i16; N];
    let mut v = [0i16; N];
    let mut l = [0u8; N];
    let mut ink = 0;
    for j in 0..17 {
        let t = 0.04 + 0.92 * j as f32 / 16.;
        let a = mix(q[0], q[3], t);
        let b = mix(q[1], q[2], t);
        for i in 0..16 {
            let p = mix(a, b, 0.04 + 0.92 * i as f32 / 15.);
            let px = frame.at(p[0], p[1]);
            let k = j * 16 + i;
            u[k] = px.red_green;
            v[k] = px.blue_green;
            l[k] = px.luma;
            ink += usize::from(px.ink);
        }
    }
    // A corner of a bright window can overlap the proposed sheet even if its
    // centroid is outside. A dim sheet should contain little clipped white.
    if l.iter().filter(|&&level| level > 239).count() * 40 > N {
        return None;
    }
    let ink = ink as f32 / N as f32;
    if !(0.024..0.32).contains(&ink) || *l.select_nth_unstable(N / 2).1 > 165 {
        return None;
    }
    let mut buf = u;
    let mu = *buf.select_nth_unstable(N / 2).1;
    buf = v;
    let mv = *buf.select_nth_unstable(N / 2).1;
    if mu.abs().max(mv.abs()) >= 25 {
        return None;
    }
    let uniform = (0..N).filter(|&i| (u[i] - mu).abs().max((v[i] - mv).abs()) < 9).count() as f32 / N as f32;
    if uniform < 0.63 {
        return None;
    }
    let mut mean_edge = 0.;
    let mut min_edge = 1f32;
    let mut innerfit = 0.;
    let mut separation = 0.;
    for i in 0..4 {
        let mut edge = 0.;
        let mut approx_u = [0i16; 15];
        let mut approx_v = [0i16; 15];
        let [nx, ny] = norm[i];
        for j in 0..15 {
            let p = mix(q[i], q[(i + 1) % 4], 0.07 + 0.86 * j as f32 / 14.);
            let a = frame.at(p[0] + nx * 2.8, p[1] + ny * 2.8);
            let b = frame.at(p[0] - nx * 2.8, p[1] - ny * 2.8);
            let du = (a.red_green - b.red_green).abs().max((a.blue_green - b.blue_green).abs()) as f32;
            edge += (du / 9.).max(f32::from(a.luma.abs_diff(b.luma)) / 28.).min(1.);
            let dist = |p: Pixel| (p.red_green - mu).abs().max((p.blue_green - mv).abs());
            separation += (f32::from(dist(b) - dist(a)) / 12.).clamp(-0.4, 1.);
            approx_u[j] = a.red_green;
            approx_v[j] = a.blue_green;
        }
        let d = (*approx_u.select_nth_unstable(7).1 - mu).abs().max((*approx_v.select_nth_unstable(7).1 - mv).abs());
        innerfit += (1. - f32::from(d) / 25.).clamp(0., 1.);
        edge /= 15.;
        mean_edge += edge;
        min_edge = min_edge.min(edge);
    }
    let score =
        1.3 * coverage + 0.6 * mean_edge / 4. + 0.1 * min_edge + 0.8 * uniform + 0.25 * innerfit / 4. + 0.46 * separation / 60. + 0.75 * ink.min(0.1);
    (score >= 1.95).then_some(Candidate { score, area: coverage, points: q })
}

fn pairs(lines: &[Line], mid: f32, min_distance: f32) -> Vec<(Line, Line)> {
    let mut pairs = Vec::new();
    for &a in lines {
        for &b in lines {
            if b.value(mid) - a.value(mid) > min_distance && (b.slope - a.slope).abs() < 0.45 {
                pairs.push((a, b));
            }
        }
    }
    pairs
}

fn extent(q: &Quad) -> (f32, f32, f32, f32) {
    let mut x0 = f32::MAX;
    let mut y0 = f32::MAX;
    let mut x1 = f32::MIN;
    let mut y1 = f32::MIN;
    for &[x, y] in q {
        x0 = x0.min(x);
        x1 = x1.max(x);
        y0 = y0.min(y);
        y1 = y1.max(y);
    }
    (x0, y0, x1, y1)
}

/// Propose a dim, printed outer sheet beside a bright opening, in clockwise TL, TR, BR, BL
/// order. Coordinates are normalized to the input. Supply packed RGB8 with each dimension
/// between 16 and 224. Returns `None` when the caller should retain its usual detector.
pub fn outer_sheet(rgb: &[u8], width: usize, height: usize) -> Option<[f32; 8]> {
    if !(16..=224).contains(&width) || !(16..=224).contains(&height) || rgb.len() != width * height * 3 {
        return None;
    }
    let mut frame = Frame { w: width, h: height, pixels: Vec::with_capacity(width * height) };
    for p in rgb.as_chunks::<3>().0 {
        let l = ((77 * u32::from(p[0]) + 150 * u32::from(p[1]) + 29 * u32::from(p[2]) + 128) >> 8) as u8;
        frame.pixels.push(Pixel { luma: l, red_green: i16::from(p[0]) - i16::from(p[1]), blue_green: i16::from(p[2]) - i16::from(p[1]), ink: false });
    }
    let openings = opening_centers(frame.pixels.iter().map(|p| p.luma > 239).collect(), width, height);
    if openings.is_empty() {
        return None;
    }
    let gray: Vec<_> = frame.pixels.iter().map(|p| p.luma as f32).collect();
    let blurred = blur(&gray, width, height, &[0.0076, 0.0361, 0.1096, 0.2130, 0.2674, 0.2130, 0.1096, 0.0361, 0.0076]);
    for (p, b) in frame.pixels.iter_mut().zip(blurred) {
        let range = p.red_green.max(p.blue_green).max(0) - p.red_green.min(p.blue_green).min(0);
        p.ink = (26..210).contains(&p.luma) && b - f32::from(p.luma) > 5. && range < 30;
    }
    let [hh, vv] = lines(&local_contrast(&gray, width, height), width, height);
    let sep = 0.23 * width.min(height) as f32;
    let horizontal = pairs(&hh, width as f32 / 2., sep);
    let vertical = pairs(&vv, height as f32 / 2., sep);
    let mut candidates = Vec::new();
    for &(t, b) in &horizontal {
        for &(l, r) in &vertical {
            let q = [intersection(t, l), intersection(t, r), intersection(b, r), intersection(b, l)];
            if let Some(c) = evaluate(&frame, q, [t, r, b, l], &openings) {
                candidates.push(c);
            }
        }
    }
    candidates.sort_by(|a, b| b.score.total_cmp(&a.score));
    let mut best = *candidates.first()?;
    for c in &candidates[1..] {
        if best.score - c.score > 0.07 {
            break;
        }
        if c.area < 1.32 * best.area {
            continue;
        }
        let (left, top, right, bottom) = extent(&best.points);
        // Allow small annotation-level differences at shared edges of nested outlines.
        let center = [(left + right) / 2., (top + bottom) / 2.];
        if best.points.iter().all(|&p| contains(&c.points, mix(p, center, 0.10))) {
            best = *c;
            break;
        }
    }
    Some(std::array::from_fn(|i| (best.points[i / 2][i % 2] / if i % 2 == 0 { width as f32 } else { height as f32 }).clamp(0., 1.)))
}

#[cfg(test)]
mod tests {
    use super::outer_sheet;

    // The printed divider is longer and has a greater brightness step than the top edge.
    // Both sides of the divider belong to the same sheet, including the lower rows of ink.
    fn desk(with_opening: bool, with_ink: bool) -> Vec<u8> {
        let mut rgb = Vec::with_capacity(160 * 220 * 3);
        for y in 0..220 {
            for x in 0..160 {
                let mut color = [70, 80, 99];
                if with_opening && x >= 105 && y < 51 {
                    color = [252, 252, 252];
                }
                if (13..133).contains(&x) && (80..181).contains(&y) {
                    let shade = 96 + (x / 16 + y / 12) as u8;
                    color = [shade, shade + 1, shade + 2];
                    if with_ink && (y == 127 || ((89..174).contains(&y) && y % 8 == 0 && (21..125).contains(&x) && x % 13 < 8)) {
                        color = [45, 44, 44];
                    }
                }
                rgb.extend_from_slice(&color);
            }
        }
        rgb
    }

    #[test]
    fn keeps_printed_sections_on_one_sheet() {
        let q = outer_sheet(&desk(true, true), 160, 220).expect("outer sheet");
        let expected = [13. / 160., 80. / 220., 133. / 160., 80. / 220., 133. / 160., 181. / 220., 13. / 160., 181. / 220.];
        for (actual, wanted) in q.into_iter().zip(expected) {
            assert!((actual - wanted).abs() < 0.035, "got {q:?}");
        }
    }

    #[test]
    fn defers_if_bright_opening_or_print_is_missing() {
        assert_eq!(outer_sheet(&desk(false, true), 160, 220), None);
        assert_eq!(outer_sheet(&desk(true, false), 160, 220), None);
    }

    #[test]
    fn rejects_invalid_input_dimensions_or_length() {
        for (w, h) in [(0, 16), (225, 160), (160, 225), (usize::MAX, usize::MAX), (16, 16)] {
            assert_eq!(outer_sheet(&[], w, h), None);
        }
    }
}
