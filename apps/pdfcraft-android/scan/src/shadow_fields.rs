//! Resampling and region supports for the two document-background estimators.
fn axis(src: usize, dst: usize, factor: Option<f64>, vertical: bool) -> Vec<(usize, usize, f32)> {
    let step = factor.map_or(src as f64 / dst as f64, |f| 1.0 / f);
    (0..dst)
        .map(|i| {
            let raw = ((i as f64 + 0.5) * step - 0.5) as f32;
            // The horizontal pass clamps the coordinate. The vertical pass
            // replicates source rows while retaining both rounded weights.
            let x = if vertical { raw } else { raw.clamp(0., (src - 1) as f32) };
            let base = x.floor() as isize;
            let locate = |at: isize| at.clamp(0, (src - 1) as isize) as usize;
            (locate(base), locate(base + 1), x - base as f32)
        })
        .collect()
}

pub(super) fn resize<const N: usize>(src: &[[u8; N]], w: usize, h: usize, dw: usize, dh: usize, factor: Option<f64>) -> Vec<[u8; N]> {
    if (w, h) == (dw, dh) {
        return src.to_vec();
    }
    let coefficients = |src, dst, vertical| {
        axis(src, dst, factor, vertical)
            .into_iter()
            .map(|(l, r, f)| (l, r, ((1.0 - f) * 2048.0).round_ties_even() as u32, (f * 2048.0).round_ties_even() as u32))
            .collect::<Vec<_>>()
    };
    let xs = coefficients(w, dw, false);
    let ys = coefficients(h, dh, true);
    let mut out = Vec::with_capacity(dw * dh);
    for (y0, y1, top, bottom) in ys {
        for &(x0, x1, left, right) in &xs {
            out.push(std::array::from_fn(|c| {
                let row = |y: usize| (u32::from(src[y * w + x0][c]) * left + u32::from(src[y * w + x1][c]) * right) >> 4;
                ((((top * row(y0)) >> 16) + ((bottom * row(y1)) >> 16) + 2) >> 2) as u8
            }));
        }
    }
    out
}

pub(super) fn resize_float(src: &[f32], w: usize, h: usize, dw: usize, dh: usize) -> Vec<u8> {
    let xs = axis(w, dw, None, false);
    let mut out = Vec::with_capacity(dw * dh);
    for (y0, y1, fy) in axis(h, dh, None, true) {
        for &(x0, x1, fx) in &xs {
            let row = |y: usize| src[y * w + x0] * (1.0 - fx) + src[y * w + x1] * fx;
            out.push((row(y0) * (1.0 - fy) + row(y1) * fy).round_ties_even().clamp(0., 255.) as u8);
        }
    }
    out
}

#[derive(Clone, Copy)]
struct Edge {
    a: usize,
    b: usize,
    distance: f32,
}

struct Components {
    parent: Vec<usize>,
    size: Vec<usize>,
    rank: Vec<u8>,
    threshold: Vec<f32>,
}
impl Components {
    fn new(n: usize) -> Self {
        Self { parent: (0..n).collect(), size: vec![1; n], rank: vec![0; n], threshold: vec![200.; n] }
    }
    fn root(&mut self, i: usize) -> usize {
        let mut j = i;
        while self.parent[j] != j {
            j = self.parent[j];
        }
        self.parent[i] = j;
        j
    }
    fn merge(&mut self, mut a: usize, mut b: usize) -> usize {
        if self.rank[a] > self.rank[b] {
            std::mem::swap(&mut a, &mut b);
        }
        self.parent[a] = b;
        self.size[b] += self.size[a];
        if self.rank[a] == self.rank[b] {
            self.rank[b] += 1;
        }
        b
    }
}

fn reflect(i: isize, n: usize) -> usize {
    if n < 2 {
        return 0;
    }
    let period = (2 * n - 2) as isize;
    let r = i.rem_euclid(period);
    r.min(period - r) as usize
}

fn blur(rgb: &[[u8; 3]], w: usize, h: usize) -> Vec<[f32; 3]> {
    let mut kernel: [f64; 9] = std::array::from_fn(|i| (-((i as f64 - 4.).powi(2)) / (2. * 0.9 * 0.9)).exp());
    let sum = kernel.iter().sum::<f64>();
    kernel.iter_mut().for_each(|v| *v /= sum);
    let kernel = kernel.map(|v| v as f32);
    let mut horizontal = vec![[0.; 3]; rgb.len()];
    let mut output = horizontal.clone();
    for y in 0..h {
        for x in 0..w {
            for (k, &weight) in kernel.iter().enumerate() {
                let input = rgb[y * w + reflect(x as isize + k as isize - 4, w)];
                for c in 0..3 {
                    horizontal[y * w + x][c] = weight.mul_add(f32::from(input[c]), horizontal[y * w + x][c]);
                }
            }
        }
    }
    for y in 0..h {
        for x in 0..w {
            for (k, &weight) in kernel.iter().enumerate() {
                let input = horizontal[reflect(y as isize + k as isize - 4, h) * w + x];
                for c in 0..3 {
                    output[y * w + x][c] = weight.mul_add(input[c], output[y * w + x][c]);
                }
            }
        }
    }
    output
}

pub(super) fn regions(pixels: &[[u8; 3]], width: usize, height: usize) -> Vec<[u8; 2]> {
    let quarter = |n: usize| (n as f64 * 0.25).round_ties_even() as usize;
    let (w, h) = (quarter(width).max(1), quarter(height).max(1));
    let factor = (quarter(width) > 0 && quarter(height) > 0).then_some(0.25);
    let small = resize(pixels, width, height, w, h, factor);
    let smooth = blur(&small, w, h);
    let mut edges = Vec::with_capacity(4 * w * h);
    let mut add = |a: usize, b: usize| {
        let dr = smooth[a][0] - smooth[b][0];
        let dg = smooth[a][1] - smooth[b][1];
        let db = smooth[a][2] - smooth[b][2];
        edges.push(Edge { a, b, distance: db.mul_add(db, dr.mul_add(dr, dg * dg)).sqrt() });
    };
    for y in 0..h {
        for x in 0..w {
            let i = y * w + x;
            if x + 1 < w {
                add(i, i + 1);
            }
            if y + 1 < h {
                add(i, i + w);
            }
            if x + 1 < w && y + 1 < h {
                add(i, i + w + 1);
            }
            if x + 1 < w && y > 0 {
                add(i, i - w + 1);
            }
        }
    }
    edges.sort_unstable_by(|a, b| a.distance.total_cmp(&b.distance));
    let mut components = Components::new(w * h);
    for edge in &edges {
        let (a, b) = (components.root(edge.a), components.root(edge.b));
        if a != b && edge.distance <= components.threshold[a].min(components.threshold[b]) {
            let head = components.merge(a, b);
            components.threshold[head] = edge.distance + 200. / components.size[head] as f32;
        }
    }
    for edge in &edges {
        let (a, b) = (components.root(edge.a), components.root(edge.b));
        if a != b && components.size[a].min(components.size[b]) < 500 {
            components.merge(a, b);
        }
    }
    let mut sums = vec![0u32; w * h];
    let mut border = vec![false; w * h];
    let mut total = 0u64;
    for (i, &p) in small.iter().enumerate() {
        let head = components.root(i);
        let v = *p.iter().max().unwrap();
        sums[head] += u32::from(v);
        total += u64::from(v);
        border[head] |= i % w == 0 || i % w == w - 1 || i / w == 0 || i / w == h - 1;
    }
    let threshold = (total / (w * h) as u64).min(64) as u8;
    let mut info = vec![[0u8; 2]; w * h];
    let mut mask = vec![0; w * h];
    for i in 0..w * h {
        let head = components.root(i);
        let avg = (sums[head] as usize / components.size[head]) as u8;
        info[i][0] = avg;
        mask[i] = if !border[head] || avg >= threshold { 255 } else { 0 };
    }
    for y in 0..h {
        for x in 0..w {
            let kept = (y.saturating_sub(2)..=(y + 2).min(h - 1))
                .all(|yy| mask[yy * w + x.saturating_sub(2)..=yy * w + (x + 2).min(w - 1)].iter().all(|&v| v != 0));
            info[y * w + x][1] = if kept { 255 } else { 0 };
        }
    }
    resize(&info, w, h, width, height, None)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn border_rows_keep_both_fixed_point_weights() {
        let input = [[1], [4], [253], [31], [81], [215]];
        let result = resize(&input, 3, 2, 6, 5, None);
        assert_eq!(
            result.as_flattened(),
            [1, 2, 3, 66, 191, 253, 4, 6, 10, 71, 190, 249, 16, 23, 36, 90, 186, 234, 28, 39, 62, 110, 182, 219, 31, 43, 68, 114, 181, 215]
        );
    }
}
