//! Portable Color Boost. Estimate paper from the bright shoulder of each tile's channel
//! distribution, extend neighbouring paper through missing cells and sharpen the mapped colour.
type Pixel = [u8; 3];
type Channels = [Vec<i32>; 3];

fn clamp(i: isize, len: usize) -> usize {
    i.clamp(0, len as isize - 1) as usize
}

fn histogram(src: &[Pixel], stride: usize, w: usize, h: usize, channel: usize, horizontal: &mut [u16]) -> [i32; 256] {
    let mut hist = [0; 256];
    if h < 16 {
        for y in 0..h {
            for p in &src[y * stride..y * stride + w] {
                hist[usize::from(p[channel])] += 1;
            }
        }
        return hist;
    }
    // Even 32x32 replicated box, anchored 16 samples left and up.
    for y in 0..h {
        let row = &src[y * stride..y * stride + w];
        let mut sum: i32 = (-16..16).map(|i| i32::from(row[clamp(i, w)][channel])).sum();
        for x in 0..w {
            horizontal[y * w + x] = sum as u16;
            sum += i32::from(row[(x + 16).min(w - 1)][channel]) - i32::from(row[x.saturating_sub(16)][channel]);
        }
    }
    for x in 0..w {
        let mut sum: i32 = (-16..16).map(|i| i32::from(horizontal[clamp(i, h) * w + x])).sum();
        for y in 0..h {
            hist[(sum >> 10) as usize] += 1;
            sum += i32::from(horizontal[(y + 16).min(h - 1) * w + x]) - i32::from(horizontal[y.saturating_sub(16) * w + x]);
        }
    }
    hist
}

fn proposals(raw: &[i32; 256]) -> (i32, i32) {
    let freq: [i32; 256] = std::array::from_fn(|i| {
        let n = raw[i];
        if (1..255).contains(&i) && n > 0 && raw[i - 1] > 0 && raw[i + 1] > 0 { (raw[i - 1] + 2 * n + raw[i + 1]) / 4 } else { n }
    });
    let Some(first) = freq.iter().position(|&v| v > 0) else { return (0, 0) };
    let last = freq.iter().rposition(|&v| v > 0).unwrap_or(first);
    if first == last {
        return (first as i32, first as i32);
    }
    let mut peak_bin = first;
    for i in first + 1..=last {
        if freq[i] > freq[peak_bin] {
            peak_bin = i;
        }
    }
    let peak = freq[peak_bin];
    let occupied = freq.iter().filter(|&&v| v > 0).count();
    let dense = freq.iter().filter(|&&v| v > 3 * peak_bin as i32 / 4).count();
    let high = last - (last - first) / 5;
    let mut p = 255;
    let mut tail = freq[p];
    while p > 0 && freq[p] < peak / 4 {
        p -= 1;
        tail += freq[p];
    }
    if dense > occupied / 2 || 2 * (p as i32 - first as i32) < last as i32 - p as i32 {
        let white = freq.iter().rposition(|&v| v >= peak / 20).unwrap_or(0).max(high) as i32;
        return (white, white);
    }
    let mass: i32 = freq.iter().sum();
    for i in (6..=p).rev() {
        let n = freq[i];
        tail += n;
        let shoulder = n - peak / 10 - 1;
        if n > 0 && tail > mass / 10 && (n < peak / 5 || (freq[i - 1] < shoulder && freq[i - 2] < shoulder)) {
            return if i > 9 { (((i + 2) & 255) as i32, high.max(i) as i32) } else { (0, 0) };
        }
    }
    (0, 0)
}

fn bright_decile(values: impl Iterator<Item = i32>, threshold: usize) -> i32 {
    let mut hist = [0usize; 256];
    for v in values {
        hist[v as usize] += 1;
    }
    let mut total = 0;
    for i in (0..256).rev() {
        total += hist[i];
        if total > threshold {
            return i as i32;
        }
    }
    -1
}
fn luma(grid: &Channels, i: usize) -> i32 {
    (307 * grid[0][i] + 604 * grid[1][i] + 113 * grid[2][i]) >> 10
}

fn mask(grid: &mut Channels, cols: usize) {
    let n = grid[0].len();
    let floor = bright_decile((0..n).map(|i| luma(grid, i)), n / 10 + 1) - 25;
    let mut queue: Vec<usize> = (0..n).filter(|&i| luma(grid, i) >= floor).collect();
    let mut seen = vec![false; n];
    let mut valid = vec![false; n];
    for &i in &queue {
        seen[i] = true;
    }
    let mut head = 0;
    while head < queue.len() {
        let i = queue[head];
        head += 1;
        if grid.iter().any(|c| c[i] < 60) {
            continue;
        }
        valid[i] = true;
        let x = i % cols;
        let neighbours = [i.checked_sub(cols), (x + 1 < cols).then(|| i + 1), (i < n - cols).then(|| i + cols), (x > 0).then(|| i - 1)];
        for j in neighbours.into_iter().flatten() {
            if !seen[j] && grid.iter().all(|c| c[i] - c[j] < 18) {
                seen[j] = true;
                queue.push(j);
            }
        }
    }
    for c in grid {
        for (v, &keep) in c.iter_mut().zip(&valid) {
            if !keep {
                *v = 0;
            }
        }
    }
}

fn fill_lines(values: &mut [i32], cols: usize, across: bool) {
    let rows = values.len() / cols;
    let (lines, len, step) = if across { (rows, cols, 1) } else { (cols, rows, cols) };
    for line in 0..lines {
        let start = if across { line * cols } else { line };
        let mut prior = None;
        for i in 0..len {
            let value = values[start + i * step];
            if value == 0 {
                continue;
            }
            if let Some(p) = prior {
                let left = values[start + p * step];
                for j in p + 1..i {
                    values[start + j * step] = (left * (i - j) as i32 + value * (j - p) as i32) / (i - p) as i32;
                }
            } else {
                for j in 0..i {
                    values[start + j * step] = value;
                }
            }
            prior = Some(i);
        }
        if let Some(p) = prior {
            let last = values[start + p * step];
            for j in p + 1..len {
                values[start + j * step] = last;
            }
        }
    }
}

fn jumps(v: &[i32], cols: usize) -> usize {
    (0..v.len()).map(|i| usize::from(i % cols > 0 && (v[i] - v[i - 1]).abs() > 20) + usize::from(i >= cols && (v[i] - v[i - cols]).abs() > 20)).sum()
}

fn regularize(values: &mut Vec<i32>, cols: usize, rows: usize) {
    for _ in 0..3 {
        for y in 1..rows.saturating_sub(1) {
            for x in 1..cols.saturating_sub(1) {
                let limit = values[y * cols + x] - 18;
                for ky in y - 1..=y + 1 {
                    for v in &mut values[ky * cols + x - 1..=ky * cols + x + 1] {
                        if *v < limit {
                            *v = 0;
                        }
                    }
                }
            }
        }
        let mut vertical = values.clone();
        fill_lines(values, cols, true);
        fill_lines(values, cols, false);
        fill_lines(&mut vertical, cols, false);
        fill_lines(&mut vertical, cols, true);
        if jumps(&vertical, cols) < jumps(values, cols) {
            *values = vertical;
        }
    }
    let src = values.clone();
    for (i, v) in values.iter_mut().enumerate() {
        let (x, y) = (i % cols, i / cols);
        *v = (2 * src[i]
            + src[y * cols + x.saturating_sub(1)]
            + src[y * cols + (x + 1).min(cols - 1)]
            + src[y.saturating_sub(1) * cols + x]
            + src[(y + 1).min(rows - 1) * cols + x])
            / 6;
    }
}

fn normalize(channel: &mut [i32], reference: &[i32]) {
    let average =
        channel.iter().zip(reference).filter(|&(v, r)| *v != 0 && *r != 0).map(|(&v, &r)| (v << 10) / r).sum::<i32>() / channel.len() as i32;
    for (v, &r) in channel.iter_mut().zip(reference) {
        if *v != 0 && r != 0 && (((*v << 10) / r) - average).abs() > 200 {
            *v = (average * r / 1024).min(255);
        }
    }
}

fn paper(pixels: &[Pixel], w: usize, h: usize, side: usize, ink: bool) -> Channels {
    let (cols, rows) = (w.div_ceil(side), h.div_ceil(side));
    let mut primary: Channels = std::array::from_fn(|_| Vec::with_capacity(cols * rows));
    let mut alternative: Channels = std::array::from_fn(|_| Vec::with_capacity(cols * rows));
    let mut horizontal = vec![0; w.min(side) * h.min(side)];
    for y in (0..h).step_by(side) {
        for x in (0..w).step_by(side) {
            let src = &pixels[y * w + x..];
            let (tw, th) = ((w - x).min(side), (h - y).min(side));
            let green = ink.then(|| proposals(&histogram(src, w, tw, th, 1, &mut horizontal)));
            for c in 0..3 {
                let (a, b) = green.unwrap_or_else(|| proposals(&histogram(src, w, tw, th, c, &mut horizontal)));
                primary[c].push((a - if c == 0 { 12 } else { 6 }).max(0));
                alternative[c].push(b);
            }
        }
    }
    for channel in primary.iter_mut().chain(&mut alternative) {
        let threshold = (bright_decile(channel.iter().copied(), channel.len() / 10) + 30).max(200);
        for v in channel {
            if *v > threshold {
                *v = 0;
            }
        }
    }
    // Stable first maximum. Tied luminances can have different channel values.
    let best = (0..rows * cols).filter(|&i| primary.iter().all(|c| c[i] > 0)).min_by_key(|&i| -luma(&primary, i));
    if let Some(i) = best {
        for channel in &mut primary {
            let cap = channel[i];
            for v in channel {
                *v = (*v).min(cap);
            }
        }
    }
    mask(&mut primary, cols);
    let empty = (0..rows * cols).filter(|&i| primary.iter().all(|c| c[i] == 0)).count();
    let mut grid = if empty > rows * cols / 2 { alternative } else { primary };
    mask(&mut grid, cols);
    for channel in &mut grid {
        regularize(channel, cols, rows);
    }
    let green = grid[1].clone();
    normalize(&mut grid[0], &green);
    normalize(&mut grid[2], &green);
    let red = grid[0].clone();
    normalize(&mut grid[0], &red);
    grid
}

fn horizontal_sums(row: &[Pixel], half: usize, sums: &mut [[i32; 3]]) {
    let w = row.len();
    let mut total = [0; 3];
    for x in -(half as isize)..half as isize {
        for (c, t) in total.iter_mut().enumerate() {
            *t += i32::from(row[clamp(x, w)][c]);
        }
    }
    for (x, p) in sums.iter_mut().enumerate() {
        *p = total;
        for (c, t) in total.iter_mut().enumerate() {
            *t += i32::from(row[(x + half).min(w - 1)][c]) - i32::from(row[x.saturating_sub(half)][c]);
        }
    }
}

fn detail(data: &mut [Pixel], w: usize, h: usize) {
    let size = match w.min(h) {
        0..=400 => 4,
        401..=1600 => 8,
        _ => 16,
    };
    let half = size / 2;
    if h < half {
        return;
    }
    let mut ring = vec![vec![[0; 3]; w]; size];
    let mut sums = vec![[0; 3]; w];
    for (j, line) in ring.iter_mut().enumerate() {
        let i = j.saturating_sub(half).min(h - 1) * w;
        horizontal_sums(&data[i..i + w], half, line);
        for (sum, part) in sums.iter_mut().zip(line) {
            for c in 0..3 {
                sum[c] += part[c];
            }
        }
    }
    for y in 0..h {
        for (pixel, sum) in data[y * w..(y + 1) * w].iter_mut().zip(&sums) {
            for c in 0..3 {
                let v = i32::from(pixel[c]);
                let delta = v - sum[c] / (size * size) as i32;
                let extra = if delta < -20 {
                    2 * delta
                } else if delta < -9 {
                    delta
                } else {
                    delta / 2
                };
                pixel[c] = (v + extra).clamp(0, 255) as u8;
            }
        }
        if y + 1 == h {
            break;
        }
        let line = &mut ring[y % size];
        for (sum, part) in sums.iter_mut().zip(&*line) {
            for c in 0..3 {
                sum[c] -= part[c];
            }
        }
        let i = (y + half).min(h - 1) * w;
        horizontal_sums(&data[i..i + w], half, line);
        for (sum, part) in sums.iter_mut().zip(line) {
            for c in 0..3 {
                sum[c] += part[c];
            }
        }
    }
}

pub(super) fn apply(pixels: &[Pixel], w: usize, h: usize) -> Vec<u8> {
    render(pixels, w, h, false)
}

pub(super) fn ink(pixels: &[Pixel], w: usize, h: usize) -> Vec<u8> {
    render(pixels, w, h, true)
}

fn render(pixels: &[Pixel], w: usize, h: usize, ink: bool) -> Vec<u8> {
    let side = 10.max(w.max(h) / 40);
    let grid = paper(pixels, w, h, side, ink);
    let ink_tone = ink.then(|| {
        std::array::from_fn::<_, 256, _>(|i| match i {
            0..=150 => 0,
            151..=240 => (255.0 * ((i - 150) as f64 / 90.0).powf(0.8333333002196431) + 0.5) as u8,
            _ => 255,
        })
    });
    let (cols, rows) = (w.div_ceil(side), h.div_ceil(side));
    let mut data = vec![0; pixels.len() * 3];
    let out = data.as_chunks_mut::<3>().0;
    for y in 0..h {
        let (gy, dy) = (y / side, y % side);
        let th = side.min(h - gy * side) as i32;
        for gx in 0..cols {
            let i = gy * cols + gx;
            let x0 = gx * side;
            let tw = side.min(w - x0) as i32;
            for (c, channel) in grid.iter().enumerate().skip(if ink { 2 } else { 0 }) {
                let center = channel[i];
                let left = channel[gy * cols + gx.saturating_sub(1)] - center;
                let right = channel[gy * cols + (gx + 1).min(cols - 1)] - center;
                let above = channel[gy.saturating_sub(1) * cols + gx] - center;
                let below = channel[(gy + 1).min(rows - 1) * cols + gx] - center;
                let vertical = (above * (th - dy as i32) + below * dy as i32) / th;
                for dx in 0..tw {
                    let white = center + (vertical + (left * (tw - dx) + right * dx) / tw) / 2;
                    let pos = y * w + x0 + dx as usize;
                    let v = i32::from(pixels[pos][if ink { 1 } else { c }]);
                    let v = if white <= 30 || v <= 30 { 0 } else { ((v - 30) * 255 / (white - 30)).min(255) as u8 };
                    if let Some(tone) = &ink_tone {
                        out[pos] = [tone[usize::from(v)]; 3];
                    } else {
                        out[pos][c] = v;
                    }
                }
            }
        }
    }
    if !ink {
        detail(out, w, h);
    }
    data
}
