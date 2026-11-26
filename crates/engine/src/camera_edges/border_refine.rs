//! Smooth a learned border mask and refine the four winning polar lines against that mask.
//! The caller owns candidate selection and the final clockwise ordering.

fn valid_shape(mask: &[u8], width: usize, height: usize) -> bool {
    width > 0 && height > 0 && width.checked_mul(height) == Some(mask.len()) && mask.len() <= i32::MAX as usize / 4
}

fn reflected(index: isize, size: usize) -> usize {
    let size = size as isize;
    if index < 0 {
        (-index) as usize
    } else if index >= size {
        (2 * size - 2 - index) as usize
    } else {
        index as usize
    }
}

fn kernel(samples: [u32; 5]) -> u32 {
    14 * (samples[0] + samples[4]) + 63 * (samples[1] + samples[3]) + 103 * samples[2]
}

/// Five-tap, sigma-one separable Gaussian over a reflect-101 border. The integer coefficients
/// sum to 257 per axis; rounding once after both passes preserves the original 8-bit response.
pub fn blur_for_edges(mask: &[u8], width: usize, height: usize) -> Option<Vec<u8>> {
    if width < 3 || height < 3 || !valid_shape(mask, width, height) {
        return None;
    }
    let taps = |i: usize, n: usize| std::array::from_fn::<_, 5, _>(|j| reflected((i + j) as isize - 2, n));
    let columns: Vec<_> = (0..width).map(|x| taps(x, width)).collect();
    let mut horizontal = Vec::with_capacity(mask.len());
    for row in mask.chunks_exact(width) {
        for &indices in &columns {
            horizontal.push(kernel(indices.map(|x| u32::from(row[x]))) as u16);
        }
    }
    let mut result = Vec::with_capacity(mask.len());
    for y in 0..height {
        let rows = taps(y, height).map(|row| row * width);
        for x in 0..width {
            let sum = kernel(rows.map(|row| u32::from(horizontal[row + x])));
            result.push(((sum + 32768) >> 16).min(255) as u8);
        }
    }
    Some(result)
}

type Point = [f32; 2];
type Sample = [i32; 2];

#[derive(Clone, Copy)]
struct Polar {
    radius: f32,
    theta: f32,
}
#[derive(Clone, Copy, Default)]
struct Line {
    a: f32,
    b: f32,
    c: f32,
}

impl Polar {
    fn initial_corner(self, other: Self) -> Option<Point> {
        // The first intersection uses double precision; refined line intersections use float.
        let (su, cu) = f64::from(self.theta).sin_cos();
        let (sv, cv) = f64::from(other.theta).sin_cos();
        let d = cu * sv - su * cv;
        if d == 0. {
            return None;
        }
        let (u, v) = (f64::from(self.radius), f64::from(other.radius));
        Some([((sv * u - su * v) / d) as f32, ((cu * v - cv * u) / d) as f32])
    }
    fn normal(self) -> Line {
        Line { a: self.theta.cos(), b: self.theta.sin(), c: -self.radius }
    }
}

impl Line {
    fn intersection(self, other: Self) -> Option<Point> {
        let d = self.a * other.b - self.b * other.a;
        (d != 0.).then(|| [(self.b * other.c - self.c * other.b) / d, (self.c * other.a - self.a * other.c) / d])
    }
}

struct Mask<'a> {
    pixels: &'a [u8],
    dims: [i32; 2],
}

impl Mask<'_> {
    fn side_samples(&self, mut a: Sample, mut b: Sample, axis: usize) -> Vec<Sample> {
        if a[axis] > b[axis] {
            std::mem::swap(&mut a, &mut b);
        }
        let cross = 1 - axis;
        let length = b[axis] - a[axis];
        let delta = b[cross] - a[cross];
        let increment = 5. * f64::from(delta.abs()) / f64::from(length.max(1));
        let mut remainder = 0.;
        let mut samples = Vec::new();
        for _ in (0..=length).step_by(5) {
            if (0..self.dims[0]).contains(&a[0]) && (0..self.dims[1]).contains(&a[1]) {
                samples.push(a);
            }
            remainder += increment;
            let step = [0.5, 1.5, 2.5, 3.5, 4.5].partition_point(|threshold| remainder >= *threshold) as i32;
            remainder -= f64::from(step);
            a[axis] += 5;
            a[cross] += delta.signum() * step;
        }
        samples
    }

    fn support(&self, p: Sample, axis: usize, center: i32, step: i32) -> Option<Sample> {
        let cross = 1 - axis;
        let (lo, hi) = ((p[cross] - 10).max(0), (p[cross] + 10).min(self.dims[cross]));
        let (mut at, end) = if step > 0 { (lo, hi) } else { (hi, lo) };
        let (mut strongest, mut chosen) = (-1, at);
        while at != end {
            let mut q = p;
            q[cross] = at;
            // A reverse scan includes the upper endpoint when it equals the dimension.
            // Keep the original flat-array test, including the next row's first byte.
            let pos = q[1] as usize * self.dims[0] as usize + q[0] as usize;
            if let Some(&value) = self.pixels.get(pos) {
                let value = i32::from(value);
                if value > strongest {
                    strongest = value;
                    chosen = at;
                }
                if f64::from(value) > 0.7 * f64::from(strongest) && (at - center).abs() < (chosen - center).abs() {
                    chosen = at;
                }
            }
            at += step;
        }
        let threshold = if axis == 0 { 104 } else { 103 };
        (strongest >= threshold).then(|| {
            let mut q = p;
            q[cross] = chosen;
            q
        })
    }

    fn fit_side(&self, start: Point, end: Point, center: Sample) -> Option<Line> {
        let a = start.map(|v| v as i32);
        let b = end.map(|v| v as i32);
        let axis = usize::from((b[0] - a[0]).abs() < (b[1] - a[1]).abs());
        let cross = 1 - axis;
        let samples = self.side_samples(a, b, axis);
        if samples.len() <= 20 {
            return None;
        }
        let step = if center[cross] as f32 <= 0.5 * (a[cross] + b[cross]) as f32 { 1 } else { -1 };
        least_squares(samples[10..samples.len() - 10].iter().filter_map(|&p| self.support(p, axis, center[cross], step)))
    }
}

/// Principal direction of integer support points, corresponding to an unweighted L2 fit.
fn least_squares(points: impl Iterator<Item = Sample>) -> Option<Line> {
    let (mut x, mut y, mut xx, mut yy, mut xy, mut count) = (0., 0., 0., 0., 0., 0usize);
    for p in points {
        let [px, py] = p.map(|v| v as f32);
        x += f64::from(px);
        y += f64::from(py);
        xx += f64::from(px * px);
        yy += f64::from(py * py);
        xy += f64::from(px * py);
        count += 1;
    }
    if count < 6 {
        return None;
    }
    let n = count as f64;
    x /= n;
    y /= n;
    let theta = ((2. * (xy / n - x * y)).atan2((xx / n - x * x) - (yy / n - y * y)) as f32) * 0.5;
    let vx = theta.cos();
    let vy = theta.sin();
    Some(Line { a: vy, b: -vx, c: vx * y as f32 - x as f32 * vy })
}

/// Given cyclic pairs of radius and normal angle, return four refined intersections in the
/// original working-image coordinates. A set bit in `frame_mask` pins that side to its line.
pub fn refine_winner(mask: &[u8], width: usize, height: usize, polar: [f32; 8], frame_mask: u8) -> Option<[f32; 8]> {
    if !valid_shape(mask, width, height) || !polar.iter().all(|v| v.is_finite()) {
        return None;
    }
    let lines: [Polar; 4] = std::array::from_fn(|i| Polar { radius: polar[2 * i], theta: polar[2 * i + 1] });
    let mut corners = [[0.; 2]; 4];
    let dims = [width as i32, height as i32];
    for (i, p) in corners.iter_mut().enumerate() {
        *p = lines[i].initial_corner(lines[(i + 1) % 4])?;
        // The winner selector accepts a 20% frame margin. Discard impossible intersections
        // before integer conversion and stepping, including near-parallel untrusted inputs.
        if (0..2).any(|k| !p[k].is_finite() || p[k].abs() > 2. * dims[k] as f32 + 4.) {
            return None;
        }
    }
    let center: [i32; 2] = std::array::from_fn(|axis| ((corners[0][axis] + corners[1][axis] + corners[2][axis] + corners[3][axis]) * 0.25) as i32);
    let grid = Mask { pixels: mask, dims };
    let normals: [Line; 4] = std::array::from_fn(|i| {
        let side = (i + 1) % 4;
        if frame_mask & (1 << side) == 0
            && let Some(fitted) = grid.fit_side(corners[i], corners[side], center)
        {
            return fitted;
        }
        lines[side].normal()
    });
    for i in 0..4 {
        if let Some(p) = normals[i].intersection(normals[(i + 1) % 4]) {
            corners[i] = p;
        }
    }
    Some(std::array::from_fn(|i| corners[i / 2][i % 2]))
}

#[cfg(test)]
mod tests {
    use super::{blur_for_edges, refine_winner};

    #[test]
    fn uses_fixed_point_response_and_reflects_the_smallest_valid_mask() {
        assert_eq!(blur_for_edges(&[111; 9], 3, 3), Some(vec![112; 9]));
        let mut impulse = [0u8; 9];
        impulse[4] = 255;
        assert_eq!(blur_for_edges(&impulse, 3, 3), Some(vec![62, 64, 62, 64, 67, 64, 62, 64, 62]));
        assert_eq!(blur_for_edges(&[0; 8], 3, 3), None);
        assert_eq!(blur_for_edges(&[0; 4], 2, 2), None);
    }

    #[test]
    fn follows_printed_mask_edges_while_leaving_a_frame_side_pinned() {
        let (w, h) = (251, 231);
        let mut mask = vec![0; w * h];
        for y in 0..h {
            for x in 0..w {
                if x == 23 || x == 223 || y == 30 || y == 200 {
                    mask[y * w + x] = 255;
                }
            }
        }
        let right_angle = std::f32::consts::FRAC_PI_2;
        let polar = [20., 0., 25., right_angle, 226., 0., 204., right_angle];
        let q = refine_winner(&mask, w, h, polar, 1).unwrap();
        let expected = [223., 30., 223., 200., 20., 200., 20., 30.];
        for (got, wanted) in q.into_iter().zip(expected) {
            assert!((got - wanted).abs() < 0.001, "{q:?}");
        }
    }

    #[test]
    fn declines_parallel_or_nonfinite_winning_lines() {
        assert_eq!(refine_winner(&[0; 64], 8, 8, [2.; 8], 0), None);
        assert_eq!(refine_winner(&[0; 64], 8, 8, [f32::NAN; 8], 0), None);
    }
}
