//! Decode a learned two-dimensional border confidence map into four working-image corners.
mod chains;
mod lines;
mod ties;

use super::border_refine::refine_winner;
use lines::{Line, distinct, merge_fragments};
type Quad = [[f32; 2]; 4];

#[derive(Copy, Clone, Default)]
struct Relation {
    angle: f32,
    opposite: bool,
    adjacent: bool,
}
fn relation(a: Line, b: Line, w: usize, h: usize) -> Relation {
    let diff = (a.angle - b.angle).abs();
    let angle = diff.min(((a.angle.max(b.angle) - std::f32::consts::PI) - a.angle.min(b.angle)).abs());
    let adjacent = angle > std::f32::consts::FRAC_PI_4.next_down() && angle < 3. * std::f32::consts::FRAC_PI_4;
    let mut opposite = angle < std::f32::consts::FRAC_PI_4;
    if opposite {
        let same = diff.min(std::f32::consts::PI - diff) < 0.08726646 && (a.rho - b.rho).abs() < 0.1 * w.min(h) as f32;
        let (ax, ay, bx, by) = (a.a as f32, a.b as f32, b.a as f32, b.b as f32);
        let det = ax * by - ay * bx;
        let crosses = det.abs() >= 1e-6
            && (0.0..=w as f32).contains(&((a.rho * by - ay * b.rho) / det))
            && (0.0..=h as f32).contains(&((ax * b.rho - a.rho * bx) / det));
        opposite = !same && !crosses;
    }
    Relation { angle, opposite, adjacent }
}
fn intersection(a: Line, b: Line) -> Option<[f32; 2]> {
    let det = a.a * b.b - b.a * a.b;
    (det != 0.).then(|| [((a.b * b.c - b.b * a.c) / det) as i32 as f32, ((a.c * b.a - b.c * a.a) / det) as i32 as f32])
}
fn clockwise(mut q: Quad) -> [f32; 8] {
    let center: [f32; 2] = std::array::from_fn(|i| {
        0.5 * (q.iter().map(|p| p[i]).fold(f32::INFINITY, f32::min) + q.iter().map(|p| p[i]).fold(f32::NEG_INFINITY, f32::max))
    });
    let angle = |p: [f32; 2]| f64::from(p[1] - center[1]).atan2(f64::from(p[0] - center[0]));
    q.sort_by(|a, b| angle(*a).partial_cmp(&angle(*b)).unwrap_or(std::cmp::Ordering::Equal));
    std::array::from_fn(|i| q[i / 2][i % 2])
}
struct Winner {
    index: usize,
    quad: Quad,
    sides: [Line; 4],
}
struct Selector {
    w: usize,
    h: usize,
    peak: Vec<u8>,
    scores: Vec<f32>,
    best: f32,
    winners: Vec<Winner>,
}
impl Selector {
    fn new(mask: &[u8], w: usize, h: usize) -> Self {
        // Separable seven-pixel maximum gives nearby confidence to a sampled border.
        let mut rows = vec![0; mask.len()];
        for y in 0..h {
            for x in 0..w {
                let pixels = &mask[y * w + x.saturating_sub(3)..=y * w + (x + 3).min(w - 1)];
                rows[y * w + x] = pixels.iter().copied().max().unwrap_or_default();
            }
        }
        let mut peak = vec![0; mask.len()];
        for y in 0..h {
            for x in 0..w {
                peak[y * w + x] = (y.saturating_sub(3)..=(y + 3).min(h - 1)).map(|r| rows[r * w + x]).max().unwrap_or_default();
            }
        }
        Self { w, h, peak, scores: Vec::new(), best: -1., winners: Vec::new() }
    }
    fn side_score(&self, from: [f32; 2], to: [f32; 2]) -> Option<(f32, i32)> {
        let mut a = from.map(|v| v as i32);
        let mut b = to.map(|v| v as i32);
        let axis = usize::from((b[0] - a[0]).abs() < (b[1] - a[1]).abs());
        let cross = 1 - axis;
        if a[axis] > b[axis] {
            std::mem::swap(&mut a, &mut b);
        }
        let major = b[axis] - a[axis];
        if major < 50 {
            return None;
        }
        let delta = b[cross] - a[cross];
        let inc = 5. * f64::from(delta.abs()) / f64::from(major);
        let mut residual = 0.;
        let mut sum = 0f32;
        for _ in (0..=major).step_by(5) {
            if (a[0] as usize) < self.w && (a[1] as usize) < self.h {
                sum += match self.peak[a[1] as usize * self.w + a[0] as usize] {
                    0..=102 => 0.,
                    103..=127 => 0.2,
                    128..=153 => 0.4,
                    154..=204 => 0.8,
                    _ => 1.6,
                };
            }
            residual += inc;
            let shift = [0.5, 1.5, 2.5, 3.5, 4.5].partition_point(|&t| residual >= t) as i32;
            residual -= f64::from(shift);
            a[axis] += 5;
            a[cross] += delta.signum() * shift;
        }
        let support = sum * 5. / major as f32;
        (support >= 0.2).then_some((support, major))
    }
    fn consider(&mut self, mut sides: [Line; 4]) {
        let [t, r, b, l] = sides;
        let mut q = [[0.; 2]; 4];
        for (p, (a, b)) in q.iter_mut().zip([(t, l), (t, r), (b, r), (b, l)]) {
            let Some(coord) = intersection(a, b) else { return };
            *p = coord;
            for (v, n) in coord.into_iter().zip([self.w, self.h]) {
                if f64::from(v) < -0.2 * n as f64 || f64::from(v) > 1.2 * n as f64 {
                    return;
                }
            }
        }
        let tri = |i: usize| (q[2][0] - q[i][0]) * (q[0][1] - q[i][1]) - (q[2][1] - q[i][1]) * (q[0][0] - q[i][0]);
        if f64::from((tri(1).abs() + tri(3).abs()) * 0.5 / (self.w * self.h) as f32) < 0.01 {
            return;
        }
        let mut strong = 0;
        let mut total = 0.;
        for i in 0..4 {
            let Some((support, length)) = self.side_score(q[i], q[(i + 1) % 4]) else {
                return;
            };
            strong += usize::from(support > 0.6);
            total += support * length as f32;
        }
        if strong < 2 {
            return;
        }
        let index = self.scores.len();
        self.scores.push(total);
        if total < self.best {
            return;
        }
        if (q[1][0] - q[0][0]) * (q[2][1] - q[1][1]) - (q[1][1] - q[0][1]) * (q[2][0] - q[1][0]) < 0. {
            q.swap(1, 3);
            sides.swap(0, 3);
            sides.swap(1, 2);
        }
        if total > self.best {
            self.winners.clear();
        }
        self.best = total;
        self.winners.push(Winner { index, quad: q, sides });
    }
    fn choose(&mut self, candidates: &[Line]) {
        let n = candidates.len();
        let mut grid = vec![Relation::default(); n * n];
        for i in 0..n {
            for j in i + 1..n {
                let val = relation(candidates[i], candidates[j], self.w, self.h);
                grid[i * n + j] = val;
                grid[j * n + i] = val;
            }
        }
        let link = |i: usize, j: usize| grid[i * n + j];
        for i in 0..n - 3 {
            for j in i + 1..n - 2 {
                let a = link(i, j);
                if !a.adjacent && !a.opposite {
                    continue;
                }
                for k in j + 1..n - 1 {
                    let b = link(i, k);
                    let c = link(j, k);
                    let ij = a.opposite && b.adjacent && c.adjacent;
                    let ik = b.opposite && a.adjacent && c.adjacent;
                    let jk = c.opposite && a.adjacent && b.adjacent;
                    if !ij && !ik && !jk {
                        continue;
                    }
                    for l in k + 1..n {
                        let il = link(i, l);
                        let jl = link(j, l);
                        let kl = link(k, l);
                        if (ij && kl.opposite && il.adjacent && jl.adjacent)
                            || (ik && jl.opposite && il.adjacent && kl.adjacent)
                            || (jk && il.opposite && jl.adjacent && kl.adjacent)
                        {
                            let (base, mut order) = if jl.angle < b.angle { (j, [k, l, i]) } else { (i, [j, k, l]) };
                            order.sort_by(|&a, &b| link(base, a).angle.total_cmp(&link(base, b).angle));
                            self.consider([candidates[base], candidates[order[1]], candidates[order[0]], candidates[order[2]]]);
                        }
                    }
                }
            }
        }
    }
    fn result(&self, mask: &[u8]) -> Option<[f32; 8]> {
        let mut winner = self.winners.first()?;
        if self.winners.len() > 1
            && let Some(index) = ties::last(&self.scores)
            && let Some(tied) = self.winners.iter().find(|v| v.index == index)
        {
            winner = tied;
        }
        let polar = std::array::from_fn(|i| if i % 2 == 0 { winner.sides[i / 2].rho } else { winner.sides[i / 2].angle });
        let pins = winner.sides.iter().enumerate().fold(0, |v, (i, s)| v | ((s.frame as u8) << i));
        let q = refine_winner(mask, self.w, self.h, polar, pins).map(|q| std::array::from_fn(|i| [q[i * 2], q[i * 2 + 1]])).unwrap_or(winner.quad);
        Some(clockwise(q))
    }
}

// The endpoint map has a two-pixel halo and stores Java-compatible 32-bit offsets.
fn valid_map(mask: &[u8], width: usize, height: usize, min_side: usize) -> bool {
    width >= min_side
        && height >= min_side
        && width.checked_mul(height) == Some(mask.len())
        && width.checked_add(4).zip(height.checked_add(4)).and_then(|(w, h)| w.checked_mul(h)).is_some_and(|area| area <= i32::MAX as usize / 4)
}

/// Trace and rank the dominant document quadrilateral in a learned border confidence map.
/// The analysis grid is supplied in row-major order. Returns native-grid clockwise corners.
pub fn corners(mask: &[u8], width: usize, height: usize) -> Option<[f32; 8]> {
    if !valid_map(mask, width, height, 2) {
        return None;
    }
    let mut segments = chains::lines(mask, width, height, false);
    merge_fragments(&mut segments, width, height);
    let mut candidates: Vec<_> = distinct(segments, 0.05 * width.min(height) as f32).into_iter().map(Line::to_polar).collect();
    candidates.extend([
        Line::polar(-0.0, 0., true),
        Line::polar((width - 1) as f32, 0., true),
        Line::polar(-0.0, std::f32::consts::FRAC_PI_2, true),
        Line::polar((height - 1) as f32, std::f32::consts::FRAC_PI_2, true),
    ]);
    let mut padded = mask.to_vec();
    padded[..width].fill(103);
    padded[(height - 1) * width..].fill(103);
    for row in padded.chunks_exact_mut(width) {
        row[0] = 103;
        row[width - 1] = 103;
    }
    let mut select = Selector::new(&padded, width, height);
    select.choose(&candidates);
    select.result(&padded)
}

/// Locate the gutter of a book spread using the same edge chains and fragment merger.
/// The first three coordinates are normalized horizontal positions at top, middle, bottom.
/// The last value indicates a clockwise quarter turn for a horizontal gutter.
pub fn book_gutter(mask: &[u8], width: usize, height: usize) -> Option<[f32; 4]> {
    if !valid_map(mask, width, height, 5) {
        return None;
    }
    let mut segments = chains::lines(mask, width, height, true);
    merge_fragments(&mut segments, width, height);
    let lines = distinct(segments, 0.25 * width.min(height) as f32);
    let mut iter = lines.into_iter();
    let mut longest = iter.next()?;
    for line in iter {
        if line.length > longest.length {
            longest = line;
        }
    }
    let [mut x0, mut y0] = longest.p;
    let [mut x1, mut y1] = longest.q;
    let horizontal = (y1 - y0).abs() <= (x1 - x0).abs();
    let (mut w, mut h) = (width as f64, height as f64);
    if horizontal {
        (x0, y0) = (h - y0, x0);
        (x1, y1) = (h - y1, x1);
        std::mem::swap(&mut w, &mut h);
    }
    let (mx, my) = (0.5 * (x0 + x1), 0.5 * (y0 + y1));
    if mx < 0.1 * w || mx > 0.9 * w || my < 0.1 * h || my > 0.9 * h || y0 == y1 {
        return None;
    }
    let mut ret = [0.; 4];
    for (i, x) in ret[..3].iter_mut().enumerate() {
        *x = ((x0 + (0.5 * i as f64 * (h - 1.) - y0) * (x1 - x0) / (y1 - y0)) / w).clamp(0.1, 0.9) as f32;
    }
    ret[3] = f32::from(horizontal);
    Some(ret)
}

#[cfg(test)]
mod tests {
    use super::{book_gutter, corners, ties};

    #[test]
    fn preserves_edge_order_and_thresholds_on_a_synthetic_mask() {
        let (w, h) = (216, 203);
        let mut mask = vec![0; w * h];
        for y in 0..h {
            for x in 0..w {
                let vertical = (25..=176).contains(&y) && ((29..=31).contains(&x) || (184..=186).contains(&x));
                let horizontal = (30..=185).contains(&x) && ((24..=26).contains(&y) || (175..=177).contains(&y));
                if vertical || horizontal {
                    mask[y * w + x] = 255;
                }
            }
        }
        let actual = corners(&mask, w, h).expect("rectangle");
        for (v, want) in actual.into_iter().zip([31., 26., 184., 26., 184., 175., 31., 175.]) {
            assert!((v - want).abs() < 0.0001);
        }
    }

    #[test]
    fn returns_three_normalized_positions_for_a_sloping_book_gutter() {
        let (w, h) = (216, 203);
        let mut mask = vec![0; w * h];
        for y in 6..h - 6 {
            for x in y / 8 + 90..=y / 8 + 92 {
                mask[y * w + x] = 255;
            }
        }
        assert_eq!(book_gutter(&mask, w, h), Some([0.40852827, 0.4675926, 0.5266569, 0.]));
        assert_eq!(corners(&mask, w, h), None);
    }

    #[test]
    fn resolves_equal_winners_in_the_reference_score_order() {
        let scores: Vec<_> = (0..31).map(|i| (i % 2) as f32).collect();
        assert_eq!(ties::last(&scores), Some(15));
        assert_eq!(corners(&[], 12, 12), None);
        assert_eq!(book_gutter(&[0; 9], 3, 3), None);
    }
}
