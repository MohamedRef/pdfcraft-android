//! Coefficient selection for saved scanner pages. Work one component row at a time.
use super::ZIGZAG;

pub(super) type Block = [i16; 64];
pub(super) type Costs = [u8; 256];

fn protect_white(s: &mut Block, dc_quant: i32) {
    let whites = s.iter().filter(|&&v| v == 127).count() as i32;
    if whites == 0 || whites == 64 {
        return;
    }
    let sum: i32 = s.iter().map(|&v| i32::from(v)).sum();
    let cap = 127 + 31.min(2 * dc_quant).min((127 * 64 - sum) / whites);
    let mut first = 0usize;
    while first < 64 {
        if s[ZIGZAG[first]] < 127 {
            first += 1;
            continue;
        }
        let mut last = first;
        while last < 63 && s[ZIGZAG[last + 1]] >= 127 {
            last += 1;
        }
        let v = |k: usize| i32::from(s[ZIGZAG[k]]);
        let before = v(first.saturating_sub(1));
        let after = v((last + 1).min(63));
        let mut left = (127 - before).max(before - v(first.saturating_sub(2)));
        let mut right = (127 - after).max(after - v((last + 2).min(63)));
        if first == 0 {
            left = right;
        }
        if last == 63 {
            right = left;
        }
        let n = (last - first + 1) as i32;
        let step = 1.0 / (n + 1) as f32;
        let mut t = step;
        for &index in &ZIGZAG[first..=last] {
            let sq = t * t;
            let cube = t * sq;
            let twice = cube + cube;
            let triple = 3.0 * sq;
            let left_term = (t + (cube - (sq + sq))) * (n * left) as f32;
            let base_left = ((twice - triple) + 1.0) * 127.0;
            let base_right = (triple - twice) * 127.0;
            let value = (cube - sq) * (-n * right) as f32 + (base_right + (left_term + base_left));
            s[index] = cap.min(value.ceil() as i32) as i16;
            t += step;
        }
        first = last + 2;
    }
}

fn dct_line(block: &mut Block, base: usize, stride: usize) {
    let p = |i: usize| block[base + i * stride];
    let a = p(0).wrapping_add(p(7));
    let b = p(1).wrapping_add(p(6));
    let c = p(2).wrapping_add(p(5));
    let d = p(3).wrapping_add(p(4));
    let e = p(3).wrapping_sub(p(4));
    let f = p(2).wrapping_sub(p(5));
    let g = p(1).wrapping_sub(p(6));
    let h = p(0).wrapping_sub(p(7));
    let outer = a.wrapping_add(d);
    let inner = b.wrapping_add(c);
    let u = a.wrapping_sub(d);
    let v = b.wrapping_sub(c);
    let dc = i32::from(outer.wrapping_add(inner));
    let fourth = i32::from(outer.wrapping_sub(inner));
    let even = i32::from(u.wrapping_add(v)) * 4433;
    let eg = i32::from(e.wrapping_add(g));
    let fh = i32::from(f.wrapping_add(h));
    let cross = (eg + fh) * 9633;
    let y = cross - eg * 16069;
    let z = cross - fh * 3196;
    let t = -i32::from(e.wrapping_add(h)) * 7373;
    let w = -i32::from(f.wrapping_add(g)) * 20995;
    let row = stride == 1;
    let shift = if row { 11 } else { 15 };
    let fixed = |x: i32| ((x + (1 << (shift - 1))) >> shift) as i16;
    block[base] = if row { dc * 4 } else { (dc + 2) >> 2 } as i16;
    block[base + 4 * stride] = if row { fourth * 4 } else { (fourth + 2) >> 2 } as i16;
    for (i, x) in [
        (2, even + i32::from(u) * 6270),
        (6, even - i32::from(v) * 15137),
        (7, t + i32::from(e) * 2446 + y),
        (5, w + i32::from(f) * 16819 + z),
        (3, w + i32::from(g) * 25172 + y),
        (1, t + i32::from(h) * 12299 + z),
    ] {
        block[base + i * stride] = fixed(x);
    }
}

pub(super) fn transform(s: &mut Block, dc_quant: Option<i32>) {
    if let Some(q) = dc_quant {
        protect_white(s, q);
    }
    for y in 0..8 {
        dct_line(s, 8 * y, 1);
    }
    for x in 0..8 {
        dct_line(s, x, 8);
    }
}

pub(super) struct Quant {
    table: [i32; 64],
    inverse: [f32; 64],
}
impl Quant {
    pub(super) fn new(table: [u16; 64]) -> Self {
        Self { table: table.map(i32::from), inverse: table.map(|q| (1.0 / f64::from(q).powi(2)) as f32) }
    }
    pub(super) fn dc(&self) -> i32 {
        self.table[0]
    }
    pub(super) fn rounded(&self, raw: &Block) -> [i32; 64] {
        std::array::from_fn(|i| {
            let v = i32::from(raw[i]);
            v.signum() * ((v.abs() + 4 * self.table[i]) / (8 * self.table[i]))
        })
    }
}

fn category(v: i32) -> usize {
    (32 - v.unsigned_abs().leading_zeros()) as usize
}

fn select_ac(raw: &Block, q: &Quant, ac: &Costs, weight: f32, out: &mut Block) {
    let mut prefix = [0.0; 64];
    let mut cost = [0.0; 64];
    let mut parent = [0usize; 64];
    let mut chosen = [0i16; 64];
    let mut reached = [0usize; 64];
    let mut count = 1;
    for k in 1..64 {
        let index = ZIGZAG[k];
        let value = i32::from(raw[index]);
        let magnitude = value.abs();
        let div = q.table[index] * 8;
        let inv = q.inverse[index];
        prefix[k] = weight * (magnitude * magnitude) as f32 * inv + prefix[k - 1];
        cost[k] = 1e38;
        let rounded = ((magnitude + div / 2) / div).min(1023);
        let bits = category(rounded);
        if bits == 0 {
            continue;
        }
        let mut penalties = [0.0; 11];
        let mut values = [0; 11];
        for n in 1..=bits {
            values[n] = if n == bits { rounded } else { (1 << n) - 1 };
            let error = values[n] * div - magnitude;
            penalties[n] = weight * (error * error) as f32 * inv;
        }
        for &previous in &reached[..count] {
            let run = k - 1 - previous;
            let zrl = run / 16;
            if zrl != 0 && ac[240] == 0 {
                continue;
            }
            let path = (prefix[k - 1] - prefix[previous]) + cost[previous];
            for n in 1..=bits {
                let size = usize::from(ac[(run % 16) * 16 + n]);
                if size == 0 {
                    continue;
                }
                let candidate = (penalties[n] + (n + zrl * usize::from(ac[240]) + size) as f32) + path;
                if candidate < cost[k] {
                    cost[k] = candidate;
                    parent[k] = previous;
                    chosen[k] = (value.signum() * values[n]) as i16;
                }
            }
        }
        if chosen[k] != 0 {
            reached[count] = k;
            count += 1;
        }
    }
    let mut ending = 0;
    let mut best = prefix[63] + f32::from(ac[0]);
    for &k in &reached[1..count] {
        let mut candidate = (cost[k] + prefix[63]) - prefix[k];
        if k < 63 {
            candidate += f32::from(ac[0]);
        }
        if candidate < best {
            ending = k;
            best = candidate;
        }
    }
    while ending != 0 {
        out[ZIGZAG[ending]] = chosen[ending];
        ending = parent[ending];
    }
}

#[derive(Default)]
struct DcTrace {
    value: [i16; 9],
    parent: [u8; 9],
}

pub(super) fn select_row(raw: &[Block], q: &Quant, dc: &Costs, ac: &Costs, predictor: &mut i32) -> Vec<Block> {
    let div = 8 * q.dc();
    let count = 9.min((60 / q.dc() + 2) | 1) as usize;
    let mut previous = [0.0; 9];
    let mut trace: Vec<DcTrace> = (0..raw.len()).map(|_| DcTrace::default()).collect();
    let mut out = vec![[0; 64]; raw.len()];
    for (x, block) in raw.iter().enumerate() {
        let energy: f32 = block[1..].iter().map(|&v| (i32::from(v) * i32::from(v)) as f32).sum();
        let weight = (14.75f64.exp2() / (16.5f64.exp2() + f64::from(energy / 63.0))) as f32;
        let magnitude = i32::from(block[0]).abs();
        let center = (magnitude + div / 2) / div;
        let mut next = [0.0; 9];
        for (i, cost) in next.iter_mut().enumerate().take(count) {
            let mut value = (center - (count / 2) as i32 + i as i32).clamp(-1023, 1023);
            let residual = value * div - magnitude;
            let distance = (q.inverse[0] * weight) * (residual * residual) as f32;
            if block[0] < 0 {
                value = -value;
            }
            trace[x].value[i] = value as i16;
            for (k, &prior) in previous[..if x == 0 { 1 } else { count }].iter().enumerate() {
                let before = if x == 0 { *predictor } else { i32::from(trace[x - 1].value[k]) };
                let len = category(value - before);
                let mut candidate = distance + (len + usize::from(dc[len])) as f32;
                if x != 0 {
                    candidate += prior;
                }
                if k == 0 || candidate < *cost {
                    *cost = candidate;
                    trace[x].parent[i] = k as u8;
                }
            }
        }
        previous = next;
        select_ac(block, q, ac, weight, &mut out[x]);
    }
    let mut best = 0;
    for i in 1..count {
        if previous[i] < previous[best] {
            best = i;
        }
    }
    for (block, node) in out.iter_mut().zip(trace).rev() {
        block[0] = node.value[best];
        best = usize::from(node.parent[best]);
    }
    *predictor = i32::from(out.last().unwrap()[0]);
    out
}
