use super::{Best, Frame, Point, component_quads, cross};

/// Find a relatively dark sheet against a bright opening. A candidate needs a contiguous
/// paper surface, brighter background on multiple sides and interior ink or background lines
/// that terminate at its edges. A bright rectangle alone supplies none of that evidence.
pub fn backlit_page(rgb: &[[u8; 3]], w: usize, h: usize) -> Option<[f32; 8]> {
    if !(12..=224).contains(&w) || !(12..=224).contains(&h) || rgb.len() != w * h {
        return None;
    }
    let light = |p: &[u8; 3]| (77 * i32::from(p[0]) + 150 * i32::from(p[1]) + 29 * i32::from(p[2])) >> 8;
    let mut histogram = [0usize; 32];
    for p in rgb {
        histogram[light(p) as usize / 8] += 1;
    }
    if histogram[24..].iter().sum::<usize>() < rgb.len() / 9 {
        return None;
    }
    let mut peaks: Vec<_> = (7..27)
        .filter(|&i| {
            histogram[i] >= histogram[i - 1] && histogram[i] > histogram[i + 1] && histogram[i - 1..=i + 1].iter().sum::<usize>() >= rgb.len() / 18
        })
        .collect();
    peaks.sort_unstable_by_key(|&i| std::cmp::Reverse(histogram[i]));
    let frame = Frame::new(rgb, w, h);
    let mut best = Best::default();
    for i in peaks.into_iter().take(4) {
        let tone = (8 * i + 4) as i32;
        let mask: Vec<bool> =
            rgb.iter().zip(&frame.luma).map(|(p, &y)| (y - tone).abs() <= 15 && p[0].max(p[1]).max(p[2]) - p[0].min(p[1]).min(p[2]) <= 46).collect();
        let opened = open_paper_mask(&mask, w, h);
        for surface in [mask, opened] {
            component_quads(surface, &frame, |poly, count| {
                if let Some(score) = backlit_support(&frame, poly, count, tone)
                    && score > best.score
                {
                    best = Best { score, points: Some(poly) };
                }
            });
        }
    }
    let mut p = best.points?;
    let tl = (0..4).min_by(|&a, &b| {
        let position = |i: usize| p[i][0] as f32 / w as f32 + p[i][1] as f32 / h as f32;
        position(a).total_cmp(&position(b))
    })?;
    p.rotate_left(tl);
    Some(std::array::from_fn(|i| p[i / 2][i % 2] as f32 / ((if i % 2 == 0 { w } else { h }) - 1) as f32))
}

// Remove narrow window bars and fingers of connected background before fitting the hull.
fn open_paper_mask(mask: &[bool], w: usize, h: usize) -> Vec<bool> {
    let radius = (w.min(h) / 75).clamp(1, 3);
    let mut cells = mask.to_vec();
    // Closing first bridges ink strokes, so the fitted hull includes the printed margin.
    for (dilate, radius) in [(true, 1), (false, 1), (false, radius), (true, radius)] {
        let mut sums = vec![0u32; (w + 1) * (h + 1)];
        for y in 0..h {
            let mut row = 0;
            for x in 0..w {
                row += u32::from(cells[y * w + x]);
                sums[(y + 1) * (w + 1) + x + 1] = sums[y * (w + 1) + x + 1] + row;
            }
        }
        for y in 0..h {
            for x in 0..w {
                let (x0, y0) = (x.saturating_sub(radius), y.saturating_sub(radius));
                let (x1, y1) = ((x + radius + 1).min(w), (y + radius + 1).min(h));
                let occupied = sums[y1 * (w + 1) + x1] + sums[y0 * (w + 1) + x0] - sums[y0 * (w + 1) + x1] - sums[y1 * (w + 1) + x0];
                cells[y * w + x] = if dilate { occupied > 0 } else { occupied as usize == (x1 - x0) * (y1 - y0) };
            }
        }
    }
    cells
}

fn backlit_support(f: &Frame, p: [Point; 4], count: usize, tone: i32) -> Option<f64> {
    let area = (0..4).map(|i| cross([0, 0], p[i], p[(i + 1) % 4])).sum::<i32>() as f64 / 2.;
    let coverage = area / (f.w * f.h) as f64;
    if !(0.08..0.71).contains(&coverage) || (count as f64) < 0.70 * area {
        return None;
    }
    if p.iter().any(|&[x, y]| x <= 1 || y <= 1 || x >= f.w as i32 - 2 || y >= f.h as i32 - 2) {
        return None;
    }
    let mut strong = 0;
    let mut bright = 0;
    let mut interrupted = 0;
    let step = (f.w.min(f.h) as f64 * 0.032).max(3.);
    for i in 0..4 {
        let [x, y] = p[i].map(f64::from);
        let end = p[(i + 1) % 4];
        let dx = f64::from(end[0]) - x;
        let dy = f64::from(end[1]) - y;
        let len = dx.hypot(dy);
        if len < f.w.min(f.h) as f64 * 0.14 {
            return None;
        }
        let (nx, ny) = (-dy / len, dx / len);
        let mut outside = Vec::with_capacity(21);
        for k in 1..=21 {
            let t = k as f64 / 22.;
            let at = |distance: f64| f.index((x + dx * t + nx * distance).round() as i32, (y + dy * t + ny * distance).round() as i32);
            let (Some(a), Some(b)) = (at(step), at(-step)) else { continue };
            if (f.luma[a] - tone).abs() <= 23 {
                outside.push(f.luma[b]);
            }
        }
        // Creases and dark panels on a page can have a bright neighbour on two sides.
        // A foreground sheet must also separate from its surroundings along the other sides.
        if outside.iter().filter(|&&v| (v - tone).abs() >= 12).count() < 7 {
            return None;
        }
        let lifted = outside.iter().filter(|&&v| v >= 185 && v >= tone + 17).count();
        if lifted >= 10 {
            strong += 1;
        }
        bright += lifted;
        if outside.windows(3).any(|s| s[0] > tone + 17 && s[2] > tone + 17 && s[1] < s[0].min(s[2]) - 28) {
            interrupted += 1;
        }
    }
    if strong < 2 || bright < 37 {
        return None;
    }
    // Separate dark character groups inside the page from full-width window crossbars.
    let mut ink_rows = 0;
    let mut bands = 0u8;
    for j in 0..40 {
        let v = (j as f64 + 1.) / 42.;
        let mut runs = 0;
        let mut prev = false;
        for k in 0..64 {
            let u = (k as f64 + 1.) / 66.;
            let at = |n: usize| {
                (((1. - v) * ((1. - u) * f64::from(p[0][n]) + u * f64::from(p[1][n])) + v * ((1. - u) * f64::from(p[3][n]) + u * f64::from(p[2][n])))
                    .round()) as i32
            };
            let dark = f.luma[f.index(at(0), at(1))?] < tone - 22;
            if dark && !prev {
                runs += 1;
            }
            prev = dark;
        }
        if runs >= 3 {
            ink_rows += 1;
            bands |= 1 << (j / 8);
        }
    }
    if (ink_rows < 3 || bands.count_ones() < 2) && interrupted < 2 {
        return None;
    }
    Some(bright as f64 + f64::from(ink_rows.min(12)) + 8. * coverage)
}

/// Verify a clear colour proposal cheaply so the live guide can follow a moving page
/// without waiting for network inference. All sides must have the same dark exterior.
pub fn clear_backdrop(rgb: &[[u8; 3]], w: usize, h: usize, quad: &[f32; 8]) -> bool {
    if !(12..=224).contains(&w) || !(12..=224).contains(&h) || rgb.len() != w * h || quad.iter().any(|v| !v.is_finite() || !(0.0..=1.0).contains(v)) {
        return false;
    }
    let value = |x: usize, y: usize| {
        let p = rgb[y * w + x];
        ((77 * i32::from(p[0]) + 150 * i32::from(p[1]) + 29 * i32::from(p[2])) >> 8) as i16
    };
    let mut rim = Vec::with_capacity(32);
    for i in 0..8 {
        let x = (2 * i + 1) * w / 16;
        let y = (2 * i + 1) * h / 16;
        rim.extend([value(x, 1), value(x, h - 2), value(1, y), value(w - 2, y)]);
    }
    rim.sort_unstable();
    if rim[28] - rim[3] > 13 {
        return false;
    }
    let backdrop = rim[16];
    let sample = |x: f32, y: f32| {
        let (x, y) = (x.round() as i32, y.round() as i32);
        (x >= 0 && y >= 0 && x < w as i32 && y < h as i32).then(|| value(x as usize, y as usize))
    };
    let point = |i: usize| (quad[2 * i] * (w - 1) as f32, quad[2 * i + 1] * (h - 1) as f32);
    let offset = w.min(h) as f32 * 0.035;
    for side in 0..4 {
        let (x, y) = point(side);
        let (x1, y1) = point((side + 1) % 4);
        let (dx, dy) = (x1 - x, y1 - y);
        let len = dx.hypot(dy);
        if len < offset * 4. {
            return false;
        }
        let (nx, ny) = (-dy * offset / len, dx * offset / len);
        let mut supported = 0;
        for i in 1..=15 {
            let t = i as f32 / 16.;
            let (px, py) = (x + t * dx, y + t * dy);
            if let (Some(a), Some(b)) = (sample(px + nx, py + ny), sample(px - nx, py - ny))
                && a - b >= 36
                && (b - backdrop).abs() <= 14
            {
                supported += 1;
            }
        }
        if supported < 12 {
            return false;
        }
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn window_crossbars_alone_are_not_a_foreground_sheet() {
        let (w, h) = (200, 160);
        let mut pixels = vec![[88; 3]; w * h];
        for y in 10..150 {
            for x in 12..188 {
                pixels[y * w + x] = if (98..103).contains(&x) || (76..80).contains(&y) { [123; 3] } else { [225; 3] };
            }
        }
        assert_eq!(backlit_page(&pixels, w, h), None);
        for y in 40..126 {
            for x in 67..136 {
                let ink = y % 11 <= 1 && x > 70 && x < 125 && x % 6 < 3;
                pixels[y * w + x] = if ink { [47; 3] } else { [164; 3] };
            }
        }
        let actual = backlit_page(&pixels, w, h).expect("sheet in front of the opening");
        let expected = [67, 40, 135, 40, 135, 125, 67, 125];
        for (i, value) in actual.into_iter().enumerate() {
            let edge = if i % 2 == 0 { w - 1 } else { h - 1 };
            assert!((value * edge as f32 - expected[i] as f32).abs() < 4.);
        }
    }

    #[test]
    fn a_plain_dark_backdrop_needs_verified_edges_on_all_four_sides() {
        let (w, h) = (180, 160);
        let mut frame = vec![[65; 3]; w * h];
        for y in 30..131 {
            for x in 42..144 {
                frame[y * w + x] = [226; 3];
            }
        }
        let q = [42. / 179., 30. / 159., 143. / 179., 30. / 159., 143. / 179., 130. / 159., 42. / 179., 130. / 159.];
        assert!(clear_backdrop(&frame, w, h, &q));
        let wrong = [0.3, 0.3, 0.7, 0.3, 0.7, 0.7, 0.3, 0.7];
        assert!(!clear_backdrop(&frame, w, h, &wrong));
        assert!(!clear_backdrop(&[], w, h, &q));
    }
}
