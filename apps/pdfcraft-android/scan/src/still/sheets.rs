//! A coloured document on a larger printed page can be missed because the usual
//! finder deliberately protects inset figures. Allow one extra look on imports.
use crate::{Photo, Quad};

/// Keep printed illustrations and charts in place. White paper filling the
/// border, or a large amount of near-white stock, is common on close-up scans.
fn colour_samples(photo: &Photo) -> Option<(usize, usize)> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let (mut pale, mut ink, mut border, mut white, mut count) = (0, 0, 0, 0, 0);
    for y in (0..h).step_by(3) {
        for x in (0..w).step_by(3) {
            let [r, g, b] = photo.rgb.as_chunks::<3>().0[y * w + x];
            let colour = r.max(g).max(b) - r.min(g).min(b);
            let light = u16::from(r) + u16::from(g) + u16::from(b);
            if x.min(w - 1 - x) < 6 || y.min(h - 1 - y) < 6 {
                border += 1;
                pale += usize::from(light > 525 && colour < 44);
            }
            white += usize::from(light > 690 && colour < 44);
            ink += usize::from(colour >= 38);
            count += 1;
        }
    }
    // Require both colour and some neutral surface. A uniform coloured
    // background must not trigger the model just because it is saturated.
    (pale * 4 <= border * 3 && white * 5 <= count && ink > 0 && ink * 20 < count * 19).then_some((ink, count))
}

// A slanted sheet can contain a well-defined table parallel to its edges.
// Keep it whenever more than one side's worth of coordinates distinguish
// the current outline from the frame. Compare each corner with its own
// frame corner so an edge on the opposite side cannot count twice.
fn frame_like(q: Quad, w: f64, h: f64) -> bool {
    let frame = [[0., 0.], [w, 0.], [w, h], [0., h]];
    q.0.into_iter().flatten().zip(frame.into_iter().flatten()).filter(|(a, b)| (a - b).abs() < 0.001).count() >= 6
}

pub(super) fn find(photo: &Photo, original: Option<Quad>, views: &mut u8) -> Option<Quad> {
    let (w, h) = (f64::from(photo.width), f64::from(photo.height));
    if photo.width.min(photo.height) < 100 {
        return None;
    }
    let area = original.map_or(1., |q| q.area() / (w * h));
    if area < 0.65 || original.is_some_and(|q| !frame_like(q, w, h)) {
        return None;
    }
    let (ink, count) = colour_samples(photo)?;
    if area >= 0.90 {
        let bg = super::surroundings(photo);
        if !bg.printed
            && !bg.busy_margin
            && let Some(window) = card_window(photo)
        {
            return zoom(photo, views, window);
        }
    }
    // A second sheet behind the card may carry print. Only reconsider a large
    // clipped guess when there is colour and a well-supported, tilted outline.
    if 100 * ink < 3 * count {
        return None;
    }
    *views += 1;
    let answer = crate::aligner::look(photo)?;
    let q = Quad::new(answer.corners).ok()?;
    let e = super::Evidence::measure(photo, q, answer.peak);
    supported(q, e, area).then_some(q)
}

fn supported(q: Quad, e: super::Evidence, area: f64) -> bool {
    // A picture inside a page often follows the axes of the scan. Require
    // at least two sides to deviate by more than about 1.4 degrees.
    let tilted = (0..4)
        .filter(|&i| {
            let [x, y] = q.0[i];
            let [u, v] = q.0[(i + 1) % 4];
            (x - u).abs().min((y - v).abs()) > 0.025 * (x - u).hypot(y - v)
        })
        .count();
    tilted >= 2
        && (0.045..0.36).contains(&e.area)
        && e.area < area * 0.66
        && e.peak >= 0.77
        && e.margin >= 0.02
        && e.skew < 0.38
        && e.mean >= 0.60
        && e.least >= 0.35
}

// A small coloured card may fall outside the standard centre crop. Locate one
// isolated patch of ink beside light paper, then require a network confirmation.
fn card_window(photo: &Photo) -> Option<(usize, usize, usize)> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    if w.min(h) < 100 {
        return None;
    }
    let cell = w.min(h) / 18;
    let (cols, rows) = (w / cell, h / cell);
    // A compact grid bounds scratch space. Each tile counts bright neutral
    // pixels and saturated ink, then we pool one tile in every direction.
    let mut cells = vec![(0_usize, 0_usize); cols * rows];
    for y in 0..rows * cell {
        for x in 0..cols * cell {
            let [r, g, b] = photo.rgb.as_chunks::<3>().0[y * w + x];
            let max = r.max(g).max(b);
            let min = r.min(g).min(b);
            let tile = &mut cells[(y / cell) * cols + x / cell];
            tile.0 += usize::from(min >= 185 && max - min <= 52);
            tile.1 += usize::from(max >= 155 && max - min >= 64);
        }
    }
    let mut hot = Vec::new();
    for y in 2..rows - 2 {
        for x in 2..cols - 2 {
            let mut paper = 0;
            let mut ink = 0;
            for row in y - 1..=y + 1 {
                for &(a, b) in &cells[row * cols + x - 1..=row * cols + x + 1] {
                    paper += a;
                    ink += b;
                }
            }
            let score = paper.min(ink * 2);
            if score >= cell * cell / 2 {
                hot.push((score, x, y));
            }
        }
    }
    let &(score, cx, cy) = hot.iter().max()?;
    if hot.iter().any(|&(s, x, y)| s * 2 >= score && (cx.abs_diff(x) > 3 || cy.abs_diff(y) > 3)) {
        return None;
    }
    let size = cell * 5;
    let left = (cx * cell).saturating_sub(2 * cell).min(w - size);
    let top = (cy * cell).saturating_sub(2 * cell).min(h - size);
    Some((left, top, size))
}

fn zoom(photo: &Photo, views: &mut u8, (left, top, size): (usize, usize, usize)) -> Option<Quad> {
    let mut rgb = Vec::with_capacity(size * size * 3);
    for row in top..top + size {
        let start = (row * photo.width as usize + left) * 3;
        rgb.extend_from_slice(&photo.rgb[start..start + size * 3]);
    }
    *views += 1;
    let answer = crate::aligner::look(&Photo { width: size as u32, height: size as u32, rgb })?;
    let q = Quad::new(answer.corners.map(|[x, y]| [x + left as f64, y + top as f64])).ok()?;
    let e = super::Evidence::measure(photo, q, answer.peak);
    let inside = answer.corners.iter().flatten().all(|&v| v >= 2. && v <= size as f64 - 2.);
    // Match the minimum signed turn required by the Android crop editor.
    let turn = |i: usize| {
        let [x, y] = q.0[i];
        let [u, v] = q.0[(i + 1) % 4];
        let [a, b] = q.0[(i + 2) % 4];
        (u - x) * (b - v) - (v - y) * (a - u)
    };
    let valid = (0..4).all(|i| turn(i) >= 0.005 * f64::from(photo.width * photo.height));
    if inside && valid && e.area < 0.06 && e.peak >= 0.68 && e.skew < 0.27 && e.least >= 0.42 && e.mean >= 0.60 { Some(q) } else { None }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn one_isolated_colour_patch_gets_one_window_but_two_are_ambiguous() {
        let mut photo = Photo { width: 240, height: 180, rgb: vec![88; 240 * 180 * 3] };
        let paint = |photo: &mut Photo, left: usize| {
            for y in 60..80 {
                for x in left..left + 20 {
                    let at = (y * 240 + x) * 3;
                    let pixel = if y < 70 { [250, 250, 245] } else { [19, 72, 200] };
                    photo.rgb[at..at + 3].copy_from_slice(&pixel);
                }
            }
        };
        paint(&mut photo, 50);
        let (x, y, size) = card_window(&photo).unwrap();
        assert!(x <= 50 && y <= 60 && x + size >= 70 && y + size >= 80);
        paint(&mut photo, 160);
        assert!(card_window(&photo).is_none());
    }

    #[test]
    fn a_colour_picture_on_a_printed_page_never_zooms() {
        for background in [194, 249] {
            let mut photo = Photo { width: 240, height: 180, rgb: vec![background; 240 * 180 * 3] };
            for y in 60..80 {
                for x in 50..70 {
                    let i = (y * 240 + x) * 3;
                    let pixel = if y < 70 { [250, 250, 245] } else { [19, 72, 200] };
                    photo.rgb[i..i + 3].copy_from_slice(&pixel);
                }
            }
            assert!(card_window(&photo).is_some());
            let mut views = 0;
            assert_eq!(find(&photo, None, &mut views), None);
            assert_eq!(views, 0);
        }
    }

    #[test]
    fn sharp_printed_rectangles_and_weak_perimeters_are_not_enough() {
        let aligned = Quad([[30., 30.], [90., 30.], [90., 70.], [30., 70.]]);
        let tilted = Quad([[32., 26.], [92., 32.], [88., 72.], [28., 66.]]);
        let e = super::super::Evidence { area: 0.15, margin: 0.12, peak: 0.91, mean: 0.83, least: 0.67, skew: 0.05 };
        assert!(supported(tilted, e, 0.95));
        assert!(!supported(aligned, e, 0.95));
        assert!(!supported(tilted, super::super::Evidence { least: 0.1, ..e }, 0.95));
        assert!(!supported(tilted, super::super::Evidence { peak: 0.4, ..e }, 0.95));
        assert!(!supported(tilted, super::super::Evidence { margin: 0.001, ..e }, 0.95));
    }

    #[test]
    fn a_slanted_page_stays_whole_even_if_all_corners_touch_the_frame() {
        let q = Quad([[13., 0.], [240., 6.], [227., 180.], [0., 172.]]);
        assert!(!frame_like(q, 240., 180.));
        let almost_full = Quad([[12., 0.], [240., 0.], [226., 180.], [7., 180.]]);
        assert!(!frame_like(almost_full, 240., 180.));
        assert!(frame_like(Quad([[0., 0.], [240., 0.], [240., 165.], [0., 162.]]), 240., 180.));
        let photo = Photo { width: 240, height: 180, rgb: [[45, 100, 180], [193, 193, 193]].concat().repeat(240 * 90) };
        let mut views = 0;
        assert_eq!(find(&photo, Some(q), &mut views), None);
        assert_eq!(views, 0);
    }
}
