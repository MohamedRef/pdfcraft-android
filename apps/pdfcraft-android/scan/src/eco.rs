//! Eco document treatment. The green-channel gradient mask separates printed marks from
//! background, while a local illumination estimate sets the output tone of each pixel.

fn gradient(p: &[u8], w: usize, i: usize) -> i32 {
    i32::from(p[i + 1].abs_diff(p[i - 1])) + i32::from(p[i + w].abs_diff(p[i - w]))
}

fn bright_endpoint(data: &[u8], w: usize, h: usize) -> u8 {
    let mut hist = [0usize; 256];
    for row in data.chunks_exact(w).step_by(2) {
        for &v in row.iter().step_by(2) {
            hist[usize::from(v)] += 1;
        }
    }
    let tail = ((w as f64 * h as f64 * 0.41 / 4096.) as usize).max(1);
    let mut n = 0;
    let low = hist
        .iter()
        .position(|count| {
            n += count;
            n > tail
        })
        .unwrap_or(255);
    n = 0;
    for i in (low + 1..256).rev() {
        n += hist[i];
        if n > tail {
            return i as u8;
        }
    }
    255
}

fn neighbour(i: usize, direction: usize, w: usize, len: usize) -> Option<usize> {
    match direction {
        0 => (i % w + 1 < w).then_some(i + 1),
        1 => (i < len - w).then_some(i + w),
        2 => i.checked_sub(1).filter(|_| !i.is_multiple_of(w)),
        _ => i.checked_sub(w),
    }
}

fn first_neighbour(mask: &[u8], start: usize, w: usize, value: u8) -> usize {
    if mask[start + 1] == value {
        start + 1
    } else if mask[start + w] == value {
        start + w
    } else {
        start
    }
}

/// Trace a four-connected edge with a left turn at each new pixel. Ink has label 1,
/// a traced paper boundary 2, and the surrounding large paper regions 254 or 255.
fn trace(mask: &mut [u8], w: usize, start: usize, first: usize, paper: bool, inner: bool, mut spans: Option<&mut [(usize, usize)]>) {
    let mut curr = if inner { first } else { start };
    let mut dir = if inner { 2 } else { 0 };
    let boundary = if paper { 2 } else { 1 };
    for _ in 0..=mask.len().saturating_mul(4) {
        mask[curr] = boundary;
        if let Some(rows) = spans.as_deref_mut() {
            let (x, span) = (curr % w, &mut rows[curr / w]);
            span.0 = span.0.min(x);
            span.1 = span.1.max(x);
        }
        dir = (dir + 3) & 3;
        let mut next = curr;
        for _ in 0..4 {
            if let Some(j) = neighbour(curr, dir, w, mask.len()) {
                let value = mask[j];
                if (paper && (value == 2 || value == 255)) || (!paper && value <= 1) {
                    next = j;
                    break;
                }
                mask[j] = if paper { 1 } else { 254 };
            }
            dir = (dir + 1) & 3;
        }
        if curr == next || (curr == start && next == first && (inner || mask[first] == boundary)) {
            return;
        }
        curr = next;
    }
}

fn mark_islands(mask: &mut [u8], w: usize, h: usize) {
    let mut spans = vec![(w, 0); h];
    for y in 2..h - 2 {
        for x in 2..w - 2 {
            let i = y * w + x;
            if mask[i] == 0 && mask[i - w] >= 254 {
                let first = first_neighbour(mask, i, w, 0);
                trace(mask, w, i, first, false, false, None);
            }
            let start = i + w;
            if mask[i] > 1 || mask[start] != 255 {
                continue;
            }
            let first = first_neighbour(mask, start, w, 255);
            trace(mask, w, start, first, true, false, Some(&mut spans));
            let top = y + 1;
            let mut bottom = top;
            let (mut left, mut right) = spans[top];
            while bottom + 1 < h && spans[bottom + 1].0 < w {
                bottom += 1;
                left = left.min(spans[bottom].0);
                right = right.max(spans[bottom].1);
            }
            let small = bottom - top <= 200 && right - left <= 200;
            if small {
                for (row, &(l, r)) in spans.iter().enumerate().take(bottom + 1).skip(top) {
                    for col in l..=r {
                        let p = row * w + col;
                        if mask[p] == 255 && col > 0 && mask[p - 1] == 2 {
                            mask[p] = 2;
                        }
                        if mask[p] == 2 && col > 0 && row + 1 < h && mask[p + w] == 0 {
                            trace(mask, w, p, p - 1, true, true, None);
                        }
                    }
                }
            }
            for (row, span) in spans.iter_mut().enumerate().take(bottom + 1).skip(top) {
                for col in span.0..=span.1 {
                    let p = row * w + col;
                    if mask[p] == 2 {
                        mask[p] = if small { 3 } else { 254 };
                    }
                }
                *span = (w, 0);
            }
        }
    }
}

fn reflected(i: isize, n: usize) -> usize {
    let period = 2 * (n - 1);
    let k = i.rem_euclid(period as isize) as usize;
    if k < n { k } else { period - k }
}

fn paper_mask(mut green: Vec<u8>, w: usize, h: usize) -> Vec<u8> {
    let mut mask = vec![255; green.len()];
    if w.min(h) < 6 {
        return mask;
    }
    let threshold = ((i32::from(bright_endpoint(&green, w, h)) * 70 - 3500) / 150).clamp(40, 70);
    let mut horizontal = vec![0u8; green.len()];
    // The last three horizontal windows retain the sample at width - 6.
    // The vertical pass below uses ordinary reflection on both ends.
    let xs: Vec<[usize; 5]> = (0..w)
        .map(|x| {
            let mut taps = std::array::from_fn(|k| reflected(x as isize + k as isize - 2, w));
            if x >= w - 3 {
                taps[0] = w - 6;
            }
            taps
        })
        .collect();
    for (src, dst) in green.chunks_exact(w).zip(horizontal.chunks_exact_mut(w)) {
        for (out, taps) in dst.iter_mut().zip(&xs) {
            *out = (taps.iter().map(|&x| u32::from(src[x])).sum::<u32>() / 5) as u8;
        }
    }
    for y in 1..h {
        let ys: [usize; 5] = std::array::from_fn(|k| reflected(y as isize + k as isize - 2, h) * w);
        for x in 0..w {
            green[y * w + x] = (ys.iter().map(|&j| u32::from(horizontal[j + x])).sum::<u32>() / 5) as u8;
        }
    }
    green[..w].fill(0);
    drop(horizontal);
    let mut gradients: [Vec<i32>; 3] = std::array::from_fn(|_| vec![0; w]);
    let mut columns = vec![0; w];
    for (x, sum) in columns.iter_mut().enumerate().take(w - 1).skip(1) {
        gradients[1][x] = gradient(&green, w, w + x);
        gradients[2][x] = gradient(&green, w, 2 * w + x);
        *sum = gradients[1][x] + gradients[2][x];
    }
    for y in 2..h - 2 {
        // Row two is deliberately repeated in the first update.
        let prev = &mut gradients[(y - 2) % 3];
        for x in 2..w - 2 {
            let v = gradient(&green, w, y * w + x);
            columns[x] += v - prev[x];
            prev[x] = v;
        }
        for x in 2..w - 2 {
            mask[y * w + x] = if columns[x - 1] + columns[x] + columns[x + 1] < threshold { 255 } else { 0 };
        }
    }
    mark_islands(&mut mask, w, h);
    mask
}

fn soften(gray: &mut [u8], w: usize, h: usize) {
    let mut tmp = gray.to_vec();
    for y in 0..h {
        for x in 1..w.saturating_sub(1) {
            let i = y * w + x;
            tmp[i] = ((u16::from(gray[i - 1]) + 6 * u16::from(gray[i]) + u16::from(gray[i + 1])) >> 3) as u8;
        }
    }
    for y in 1..h.saturating_sub(1) {
        for x in 0..w {
            let i = y * w + x;
            gray[i] = ((u16::from(tmp[i - w]) + 6 * u16::from(tmp[i]) + u16::from(tmp[i + w])) >> 3) as u8;
        }
    }
}

fn positions(input: usize, output: usize) -> Vec<(usize, u32)> {
    if input == 1 {
        return vec![(0, 0); output];
    }
    let scale = input as f32 / output as f32;
    (0..output)
        .map(|i| {
            let p = (i as f32 + 0.5) * scale - 0.5;
            let whole = p as isize;
            if whole < 0 {
                (0, 0)
            } else if whole as usize >= input - 1 {
                (input - 2, 127)
            } else {
                (whole as usize, (((p - whole as f32) * 255.) as i32 & 255) as u32)
            }
        })
        .collect()
}

fn resize(src: &[u8], w: usize, h: usize, nw: usize, nh: usize, interpolate: bool) -> Vec<u8> {
    let xs = positions(w, nw);
    let mut out = Vec::with_capacity(nw * nh);
    for (y, fy) in positions(h, nh) {
        let top = &src[y * w..][..w];
        let below = &src[(y + 1).min(h - 1) * w..][..w];
        for &(x, fx) in &xs {
            if interpolate {
                let r = (x + 1).min(w - 1);
                let a = u32::from(top[x]) * (256 - fx) + u32::from(top[r]) * fx;
                let b = u32::from(below[x]) * (256 - fx) + u32::from(below[r]) * fx;
                out.push(((a * (256 - fy) + b * fy) >> 16) as u8);
            } else {
                out.push(top[x]);
            }
        }
    }
    out
}

fn gaussian(field: &mut [u8], w: usize, h: usize, radius: isize) {
    let mut weights: Vec<f32> = (-radius..=radius).map(|k| (-(k * k) as f64 / 8.).exp() as f32).collect();
    let sum = weights.iter().sum::<f32>();
    for v in &mut weights {
        *v /= sum;
    }
    // Exclude the leftmost pixel on reflection at the start, include the last at the end.
    let index = |i: isize, n: usize| {
        if i < 0 {
            (-i) as usize
        } else if i < n as isize {
            i as usize
        } else {
            2 * n - 1 - i as usize
        }
    };
    let mut tmp = vec![0; field.len()];
    for (y, row) in tmp.chunks_exact_mut(w).enumerate() {
        for (x, out) in row.iter_mut().enumerate() {
            let mut total = 0.;
            for (j, &weight) in weights.iter().enumerate() {
                total += weight * f32::from(field[y * w + index(x as isize + j as isize - radius, w)]);
            }
            *out = total as u8;
        }
    }
    for (y, row) in field.chunks_exact_mut(w).enumerate() {
        for (x, out) in row.iter_mut().enumerate() {
            let mut total = 0.;
            for (j, &weight) in weights.iter().enumerate() {
                total += weight * f32::from(tmp[index(y as isize + j as isize - radius, h) * w + x]);
            }
            *out = total as u8;
        }
    }
}

pub(super) fn apply(pixels: &[[u8; 3]], w: usize, h: usize) -> Vec<u8> {
    let mut gray =
        pixels.iter().map(|&[r, g, b]| ((4898 * u32::from(b) + 9617 * u32::from(g) + 1867 * u32::from(r)) >> 14) as u8).collect::<Vec<_>>();
    let flat = paper_mask(pixels.iter().map(|p| p[1]).collect(), w, h);
    soften(&mut gray, w, h);
    let (tw, th) = ((w / 3).max(1), (h / 3).max(1));
    let mut third = resize(&gray, w, h, tw, th, false);
    let high = bright_endpoint(&third, tw, th);
    for y in (0..th.saturating_sub(2)).step_by(2) {
        for x in (0..tw.saturating_sub(2)).step_by(2) {
            let i = y * tw + x;
            let peak = third[i].max(third[i + 1]).max(third[i + tw]).max(third[i + tw + 1]);
            for p in [i, i + 1, i + tw, i + tw + 1] {
                third[p] = peak;
            }
        }
    }
    let (sw, sh) = ((w / 6).max(1), (h / 6).max(1));
    let sixth = resize(&third, tw, th, sw, sh, false);
    let mut field = sixth.clone();
    for y in 1..sh.saturating_sub(1) {
        for x in 1..sw.saturating_sub(1) {
            let mut peak = high / 6;
            for row in y - 1..=y + 1 {
                for &v in &sixth[row * sw + x - 1..=row * sw + x + 1] {
                    peak = peak.max(v);
                }
            }
            field[y * sw + x] = peak;
        }
    }
    if w.min(h) > 17 {
        gaussian(&mut field, sw, sh, if w.min(h) < 96 { 1 } else { 3 });
    }
    let hw = w.div_ceil(2);
    let paper = resize(&field, sw, sh, hw, h.div_ceil(2), true);
    let tone: [u8; 256] = std::array::from_fn(|i| match i {
        0..=158 => 0,
        231.. => 255,
        _ => (253. * ((i - 158) as f64 / 72.).powf(0.5555555702727522) + 1.5) as u8,
    });
    let mut out = Vec::with_capacity(pixels.len() * 3);
    for y in 0..h {
        for x in 0..w {
            let i = y * w + x;
            let white = paper[(y / 2) * hw + x / 2];
            let divisor = if white < 8 { 1 } else { u32::from(white) - 6 };
            let v = tone[(243 * u32::from(gray[i]) / divisor).min(255) as usize];
            out.extend([if v > 160 && flat[i] > 10 { 255 } else { v }; 3]);
        }
    }
    out
}
