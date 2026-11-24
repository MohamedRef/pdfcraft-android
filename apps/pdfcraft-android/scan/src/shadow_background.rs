//! Background estimation for balanced white paper and for colored pages in uneven light.
use super::fields;

pub(super) fn balance(pixels: &mut [[u8; 3]]) {
    let mut sums = [0u64; 3];
    for p in pixels.iter() {
        for c in 0..3 {
            sums[c] += u64::from(p[c]);
        }
    }
    let total = sums.iter().sum::<u64>() as f64;
    let gains = sums.map(|sum| if sum == 0 { 0. } else { (total / (3. * sum as f64)) as f32 });
    for p in pixels {
        for c in 0..3 {
            p[c] = (f32::from(p[c]) * gains[c]).round_ties_even().min(255.) as u8;
        }
    }
}

fn value(pixel: &[u8; 3]) -> u8 {
    pixel[0].max(pixel[1]).max(pixel[2])
}

fn rolling_background(pixels: &[[u8; 3]], w: usize, h: usize, regions: &[[u8; 2]]) -> Vec<[u8; 1]> {
    let mut horiz = vec![0.; pixels.len()];
    let mut input = horiz.clone();
    for y in 0..h {
        for x in 0..w {
            let inv = |xx: usize| f32::from(255 - value(&pixels[y * w + xx]));
            horiz[y * w + x] = (inv(x) + inv(x.saturating_sub(1)) + inv((x + 1).min(w - 1))) * (1. / 3.);
        }
    }
    for y in 0..h {
        for x in 0..w {
            input[y * w + x] = (horiz[y * w + x] + horiz[y.saturating_sub(1) * w + x] + horiz[(y + 1).min(h - 1) * w + x]) * (1. / 3.);
        }
    }
    let radius = (w.max(h) as f64 / 120.).max(1.);
    let half = (radius - ((radius * 24.) as i32 / 100) as f64) as i32;
    let side = half * 2 + 1;
    let mut ball = Vec::with_capacity((side * side) as usize);
    for dy in -half..=half {
        for dx in -half..=half {
            ball.push(((radius * radius - f64::from(dx * dx + dy * dy)).max(0.) as f32).sqrt());
        }
    }
    let mut rolled = vec![f32::MIN; w * h];
    // A one-column strip cannot be sampled in pairs. Use its own smoothed field.
    if w == 1 {
        rolled.copy_from_slice(&input);
    } else {
        for cy in -half..(h as i32 + half) {
            for cx in -half..(w as i32 + half) {
                let (x0, x1) = ((cx - half).max(0), (cx + half).min(w as i32 - 2));
                let (y0, y1) = ((cy - half).max(0), (cy + half).min(h as i32 - 1));
                let mut offset = f32::MAX;
                for y in y0..=y1 {
                    for x in (x0..=x1).step_by(2) {
                        let at = y as usize * w + x as usize;
                        let k = ((y - cy + half) * side + x - cx + half) as usize;
                        offset = offset.min(input[at] - ball[k]);
                    }
                }
                for y in y0..=y1 {
                    for x in (x0..=x1).step_by(2) {
                        let at = y as usize * w + x as usize;
                        let k = ((y - cy + half) * side + x - cx + half) as usize;
                        let surface = offset + ball[k];
                        rolled[at] = rolled[at].max(surface);
                        rolled[at + 1] = rolled[at + 1].max(surface);
                    }
                }
            }
        }
    }
    let lut: [u8; 256] = std::array::from_fn(|i| (((i as f64 / 255.).powf(f64::from(1.1f32)) * 255.) as f32) as u8);
    let mut background: Vec<_> = rolled.into_iter().map(|v| [lut[(255. - v).round().clamp(0., 255.) as usize]]).collect();
    let mean = (background.iter().map(|v| u64::from(v[0])).sum::<u64>() / background.len() as u64) as u8;
    for (v, reg) in background.iter_mut().zip(regions) {
        if reg[0] <= 15 {
            v[0] = mean;
        }
    }
    background
}

pub(super) fn balanced(pixels: &mut [[u8; 3]], w: usize, h: usize) {
    balance(pixels);
    let long = w.max(h);
    let (sx, sy) = if long <= 600 { (w, h) } else { ((w * 600 / long).max(1), (h * 600 / long).max(1)) };
    let small = fields::resize(pixels, w, h, sx, sy, None);
    let regions = fields::regions(&small, sx, sy);
    let background = rolling_background(&small, sx, sy, &regions);
    let full = fields::resize(&background, sx, sy, w, h, None);
    recover(pixels, full.as_flattened());
}

pub(super) fn lifted(pixels: &mut [[u8; 3]], w: usize, h: usize) {
    let regions = fields::regions(pixels, w, h);
    let tenth = |n: usize| ((n as f64 * 0.1).round_ties_even() as usize).max(1);
    let (dw, dh) = (tenth(w), tenth(h));
    let mut base = Vec::with_capacity(dw * dh);
    let v = |x: usize, y: usize| f32::from(value(&pixels[y.min(h - 1) * w + x.min(w - 1)]));
    for y in 0..dh {
        for x in 0..dw {
            let (sx, sy) = (10 * x + 4, 10 * y + 4);
            base.push(0.25 * (v(sx, sy) + v(sx + 1, sy) + v(sx, sy + 1) + v(sx + 1, sy + 1)));
        }
    }
    let mut state = vec![0f32; base.len()];
    let mut offset = state.clone();
    for step in 0..2 * dw.max(dh) {
        let mut high = 0f32;
        for i in 0..base.len() {
            state[i] = base[i] + offset[i];
            high = high.max(state[i]);
        }
        let decay = (-(step as f64)).exp();
        for y in 1..dh.saturating_sub(2) {
            for x in 1..dw.saturating_sub(2) {
                let i = y * dw + x;
                let centre = state[i];
                let negative = (state[i - dw] - centre).min(0.)
                    + (state[i + dw] - centre).min(0.)
                    + (state[i + 1] - centre).min(0.)
                    + (state[i - 1] - centre).min(0.);
                offset[i] = (f64::from(offset[i]) + decay * (f64::from(high) - f64::from(centre)) + 0.2 * f64::from(negative)).max(0.) as f32;
            }
        }
    }
    let mut back = fields::resize_float(&state, dw, dh, w, h);
    let mut n = 0u64;
    let mut total = 0u64;
    for (&v, r) in back.iter().zip(&regions) {
        if r[1] != 0 {
            n += 1;
            total += u64::from(v);
        }
    }
    let avg = (total / n.max(1)) as u16;
    for (v, r) in back.iter_mut().zip(regions) {
        if r[1] == 0 {
            *v = ((u16::from(*v) + avg) / 2) as u8;
        }
    }
    recover(pixels, &back);
}

fn recover(pixels: &mut [[u8; 3]], back: &[u8]) {
    let mean = back.iter().map(|&v| u64::from(v)).sum::<u64>() as f64 / back.len() as f64;
    let lut: [f32; 256] = std::array::from_fn(|i| (1. / ((-(i as f64)).mul_add(10. / 255., 4.).exp() + 1.)) as f32);
    for (p, &b) in pixels.iter_mut().zip(back) {
        let high = value(p);
        let low = p[0].min(p[1]).min(p[2]);
        let delta = high - low;
        let base = if b == 0 { if high == 0 { 0 } else { i32::MAX } } else { i32::from(high) * 255 / i32::from(b) };
        if delta == 0 {
            *p = [base.min(255) as u8; 3];
            continue;
        }
        let light = if mean > 0. { ((2. / mean) * f64::from(high)).min(1.) } else { 1. };
        let saturation = (light * f64::from((f64::from(delta) / f64::from(high)) as f32)) as f32;
        let influence = lut[(255. * f64::from(saturation)).round() as usize];
        let level = base as f32;
        for c in p {
            let v = if *c == low {
                (-influence).mul_add(level, level)
            } else if *c != high {
                let ratio = ((1. / f64::from(delta)) * f64::from(*c - low)) as f32;
                ratio.mul_add(level, -level).mul_add(influence, level)
            } else {
                level
            };
            *c = v.clamp(0., 255.) as u8;
        }
    }
}
