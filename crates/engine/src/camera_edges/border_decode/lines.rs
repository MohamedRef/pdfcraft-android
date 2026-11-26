#[derive(Clone, Copy, Default)]
pub(super) struct Line {
    pub a: f64,
    pub b: f64,
    pub c: f64,
    pub length: f64,
    pub p: [f64; 2],
    pub q: [f64; 2],
    pub frame: bool,
    pub angle: f32,
    pub rho: f32,
}
impl Line {
    pub fn endpoints(p: [f64; 2], q: [f64; 2]) -> Self {
        let dx = q[0] - p[0];
        let dy = q[1] - p[1];
        let length = dx.hypot(dy);
        let mut line = Self { p, q, length, ..Self::default() };
        if length != 0. {
            line.a = -dy / length;
            line.b = dx / length;
            line.c = -line.a * p[0] - line.b * p[1];
        }
        line
    }

    pub fn polar(rho: f32, angle: f32, frame: bool) -> Self {
        Self { a: f64::from(angle).cos(), b: f64::from(angle).sin(), c: -f64::from(rho), rho, angle, frame, ..Self::default() }
    }
    pub fn to_polar(self) -> Self {
        let [x, y] = self.p.map(|v| v as i32);
        let [u, v] = self.q.map(|v| v as i32);
        let (nx, ny, c) = (y - v, u - x, v * x - u * y);
        let sign = if c < 0 { 1. } else { -1. };
        let angle = (sign * f64::from(ny)).atan2(sign * f64::from(nx)) as f32;
        let rho = (f64::from(c.abs()) / (f64::from(nx).powi(2) + f64::from(ny).powi(2)).sqrt()) as f32;
        let p = Self::polar(rho, angle, false);
        Self { p: self.p, q: self.q, length: self.length, ..p }
    }
    fn projected_range(self, point: [f64; 2]) -> f64 {
        let [x, y] = point;
        let dx = x - self.p[0];
        let dy = y - self.p[1];
        let ex = x - self.q[0];
        let ey = y - self.q[1];
        if dx * ex + dy * ey >= 0. {
            if ex.abs() + ey.abs() <= dx.abs() + dy.abs() { self.length } else { 0. }
        } else {
            (dx * (self.q[0] - self.p[0]) / self.length + dy * (self.q[1] - self.p[1]) / self.length).abs()
        }
    }
    fn join(self, b: Self) -> Option<Self> {
        let pa = [self.p, self.q];
        let pb = [b.p, b.q];
        let mut near = f64::MAX;
        let mut far = -1.;
        let mut pair = (0, 0);
        for (i, &[x, y]) in pa.iter().enumerate() {
            for (j, &[xx, yy]) in pb.iter().enumerate() {
                let dx = x - xx;
                let dy = y - yy;
                near = near.min(dx.hypot(dy));
                let apart = dx.abs() + dy.abs();
                if apart > far {
                    far = apart;
                    pair = (i, j);
                }
            }
        }
        let (long, short) = if self.length > b.length { (self, b) } else { (b, self) };
        let alignment = (self.a * b.a + self.b * b.b).abs();
        if near > 20.
            || alignment
                < if short.length < 5. {
                    0.707
                } else if short.length < 10. {
                    0.94
                } else {
                    0.984
                }
        {
            return None;
        }
        let dist = |[x, y]: [f64; 2]| long.a * x + long.b * y + long.c;
        let d0 = dist(short.p);
        let d1 = dist(short.q);
        if (d0.abs() + d1.abs() + ((d0 + d1) / 2.).abs()) / 3. > 10.
            || (long.projected_range(short.p) - long.projected_range(short.q)).abs() / short.length > 0.7
        {
            return None;
        }
        let p = pa[pair.0];
        let q = pb[pair.1];
        Some(if pair.0 == 0 { Self::endpoints(p, q) } else { Self::endpoints(q, p) })
    }
}

#[derive(Default)]
struct Fit {
    n: f64,
    x: f64,
    y: f64,
    xx: f64,
    xy: f64,
    yy: f64,
}
impl Fit {
    fn add(&mut self, p: usize, w: usize) {
        let x = (p % w) as f64;
        let y = (p / w) as f64;
        self.n += 1.;
        self.x += x;
        self.y += y;
        self.xx += x * x;
        self.xy += x * y;
        self.yy += y * y;
    }
    fn regress(&self, exchange: bool) -> Line {
        let (x, y, xx) = if exchange { (self.y, self.x, self.yy) } else { (self.x, self.y, self.xx) };
        let var = self.n * xx - x * x;
        if var == 0. {
            let angle =
                0.5 * (2. * (self.xy - self.x * self.y / self.n)).atan2(self.xx - self.x * self.x / self.n - self.yy + self.y * self.y / self.n);
            let a = -angle.sin();
            let b = angle.cos();
            return Line { a, b, c: -(a * self.x + b * self.y) / self.n, ..Line::default() };
        }
        let slope = (self.n * self.xy - self.x * self.y) / var;
        let intercept = (y - slope * x) / self.n;
        let scale = 1. / 1f64.hypot(slope);
        let (a, b) = if exchange { (scale, -slope * scale) } else { (-slope * scale, scale) };
        Line { a, b, c: -intercept * scale, ..Line::default() }
    }
}
pub(super) fn split_lines(chain: &[usize], w: usize, lines: &mut Vec<Line>) {
    let dist = |line: Line, p: usize| line.a * (p % w) as f64 + line.b * (p / w) as f64 + line.c;
    let mut begin = 0;
    while begin + 10 < chain.len() {
        let mut fit = Fit::default();
        for &p in &chain[begin..begin + 10] {
            fit.add(p, w);
        }
        let inverse = fit.n * fit.xx - fit.x * fit.x < fit.n * fit.yy - fit.y * fit.y;
        let mut seed = fit.regress(inverse);
        let flat = seed.a == 0. || seed.b == 0.;
        let sum: f64 = chain[begin..begin + 10]
            .iter()
            .map(|&p| {
                let d = dist(seed, p);
                if flat { d.abs() } else { d * d }
            })
            .sum();
        if (if flat { sum / 10. } else { (sum / 10.).sqrt() }) > 0.5 {
            begin += 1;
            continue;
        }
        let mut end = begin + 10;
        let mut accepted = end;
        while end < chain.len() {
            let before = accepted;
            let (mut misses, mut added) = (0, 0);
            while end < chain.len() {
                if dist(seed, chain[end]).abs() <= 2. {
                    misses = 0;
                    added += 1;
                    accepted = end + 1;
                } else {
                    misses += 1;
                    if misses >= 5 {
                        break;
                    }
                }
                end += 1;
            }
            if added < 2 {
                break;
            }
            for &p in &chain[before..accepted] {
                fit.add(p, w);
            }
            seed = fit.regress(inverse);
            end = accepted;
        }
        let mut first = begin;
        let mut last = accepted - 1;
        while first < last && dist(seed, chain[first]).abs() > 2. {
            first += 1;
        }
        while last > first && dist(seed, chain[last]).abs() > 2. {
            last -= 1;
        }
        let projected = |p: usize| {
            let e = dist(seed, p);
            [(p % w) as f64 - e * seed.a, (p / w) as f64 - e * seed.b]
        };
        let line = Line::endpoints(projected(chain[first]), projected(chain[last]));
        if line.length > 0. {
            lines.push(line);
        }
        begin = last + 1;
    }
}

struct Nearby {
    w: i32,
    h: i32,
    endpoints: Vec<usize>,
}
impl Nearby {
    fn joined(&self, lines: &[Line], used: &[bool], owner: usize, point: [f64; 2]) -> Option<(usize, Line)> {
        let [cx, cy] = point.map(|v| (v + 0.5) as i32);
        for radius in 1i32..=20 {
            for dx in -radius..=radius {
                let x = cx + dx;
                if !(0..self.w).contains(&x) {
                    continue;
                }
                let increment = if dx.abs() == radius { 1 } else { 2 * radius };
                let mut dy = -radius;
                while dy <= radius {
                    let y = cy + dy;
                    dy += increment;
                    if !(0..self.h).contains(&y) {
                        continue;
                    }
                    let other = self.endpoints[((y + 2) * (self.w + 4) + x + 2) as usize];
                    if other != usize::MAX
                        && other > owner
                        && !used[other]
                        && let Some(line) = lines[owner].join(lines[other])
                    {
                        return Some((other, line));
                    }
                }
            }
        }
        None
    }
}
pub(super) fn merge_fragments(lines: &mut Vec<Line>, w: usize, h: usize) {
    if lines.len() < 2 {
        return;
    }
    let stride = (w + 4) as i32;
    let mut map = Nearby { w: w as i32, h: h as i32, endpoints: vec![usize::MAX; (w + 4) * (h + 4)] };
    let offsets = [0, -stride, 1, stride, -1, 1 - stride, stride + 1, stride - 1, -stride - 1, -2 * stride, 2, 2 * stride, -2];
    for (i, line) in lines.iter().enumerate() {
        for point in [line.p, line.q] {
            let [x, y] = point.map(|v| (v + 2.5) as i32);
            let base = x + y * stride;
            for off in offsets {
                if let Some(slot) = map.endpoints.get_mut((base + off) as usize)
                    && *slot == usize::MAX
                {
                    *slot = i;
                    break;
                }
            }
        }
    }
    let mut used = vec![false; lines.len()];
    for i in 0..lines.len() {
        if !used[i] {
            for endpoint in 0..2 {
                loop {
                    let p = if endpoint == 0 { lines[i].p } else { lines[i].q };
                    let Some((other, line)) = map.joined(lines, &used, i, p) else { break };
                    lines[i] = line;
                    used[other] = true;
                }
            }
        }
    }
    let mut i = 0;
    lines.retain(|_| {
        i += 1;
        !used[i - 1]
    });
}
pub(super) fn distinct(lines: Vec<Line>, threshold: f32) -> Vec<Line> {
    let mut family: Vec<Line> = Vec::new();
    'append: for source in lines {
        let line = Line::endpoints(source.p.map(|v| f64::from(v as i32)), source.q.map(|v| f64::from(v as i32)));
        if line.length as f32 <= threshold {
            continue;
        }
        let dx = (line.q[0] - line.p[0]) as i32;
        let dy = (line.q[1] - line.p[1]) as i32;
        let mut i = 0;
        while i < family.len() {
            let old = family[i];
            let ax = (old.q[0] - old.p[0]) as i32;
            let ay = (old.q[1] - old.p[1]) as i32;
            let dot = (ax * dx + ay * dy) as f32 / (old.length as f32 * line.length as f32);
            let c = (line.p[1] * line.q[0] - line.p[0] * line.q[1]) as f32;
            let d = (-f64::from(dx) * old.p[1] + f64::from(dy) * old.p[0] + f64::from(c)).abs() as f32 / line.length as f32;
            if dot.abs() <= 0.996 || d >= 20. {
                i += 1;
                continue;
            }
            if dx * dx + dy * dy <= ax * ax + ay * ay {
                continue 'append;
            }
            family.remove(i);
        }
        family.push(line);
    }
    family
}
