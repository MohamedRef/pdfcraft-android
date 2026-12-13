//! A coloured document on a larger printed page can be missed because the usual
//! finder deliberately protects inset figures. Allow one extra look on imports.
use crate::{Photo, Quad};

/// Keep printed illustrations and charts in place. White paper filling the
/// border, or a large amount of near-white stock, is common on close-up scans.
fn colour_samples(photo: &Photo) -> Option<(usize, usize, bool)> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let (mut pale, mut ink, mut border, mut white, mut count) = (0, 0, 0, 0, 0);
    let (mut strokes, mut edge) = (0usize, 0usize);
    let rgb = photo.rgb.as_chunks::<3>().0;
    for y in (0..h).step_by(3) {
        for x in (0..w).step_by(3) {
            let [r, g, b] = rgb[y * w + x];
            let colour = r.max(g).max(b) - r.min(g).min(b);
            let light = u16::from(r) + u16::from(g) + u16::from(b);
            if x.min(w - 1 - x) < 6 || y.min(h - 1 - y) < 6 {
                border += 1;
                pale += usize::from(light > 525 && colour < 44);
            }
            // Text behind a card continues toward the frame. Check for
            // frequent transitions in the outer fifth before running a model.
            if x > 0 && y > 0 && (x.min(w - 1 - x) < w / 5 || y.min(h - 1 - y) < h / 5) {
                for ix in [y * w + x - 1, (y - 1) * w + x] {
                    let [r, g, b] = rgb[ix];
                    strokes += usize::from(light.abs_diff(u16::from(r) + u16::from(g) + u16::from(b)) > 45);
                    edge += 1;
                }
            }
            white += usize::from(light > 690 && colour < 44);
            ink += usize::from(colour >= 38);
            count += 1;
        }
    }
    // Require both colour and some neutral surface. A uniform coloured
    // background must not trigger the model just because it is saturated.
    (pale * 4 <= border * 3 && white * 5 <= count && ink > 0 && ink * 20 < count * 19).then_some((ink, count, strokes * 10 >= edge))
}

// A slanted sheet can contain a well-defined table parallel to its edges.
// Compare each corner to its own frame corner. If the two outlines differ
// by more than one side, require evidence of print around the candidate.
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
    if area < 0.60 {
        return None;
    }
    let frame = area >= 0.65 && original.is_none_or(|q| frame_like(q, w, h));
    if !frame && original.is_some_and(|q| !clipped(q, w, h)) {
        return None;
    }
    let (ink, count, dense) = colour_samples(photo)?;
    let ordinary = frame && ink * 100 >= count * 3;
    let check_print = dense && ink * 100 >= count;
    let check_window = frame && area >= 0.90;
    if !check_window && !ordinary && !check_print {
        return None;
    }
    let bg = super::surroundings(photo);
    if check_window
        && !bg.printed
        && !bg.busy_margin
        && let Some(window) = card_window(photo)
    {
        return zoom(photo, views, window);
    }
    let printed = check_print && bg.printed;
    if !ordinary && !printed {
        return None;
    }
    *views += 1;
    let answer = crate::aligner::look(photo)?;
    let q = Quad::new(answer.corners).ok()?;
    let e = super::Evidence::measure(photo, q, answer.peak);
    if ordinary && supported(q, e, area) {
        return Some(q);
    }
    (printed && supported_on_print(photo, q, e)).then_some(q)
}

// At least two corners must have run into the frame. A complete page
// outline should not be replaced by one of the illustrations it encloses.
fn clipped(q: Quad, w: f64, h: f64) -> bool {
    q.0.into_iter().filter(|&[x, y]| x <= 0. || y <= 0. || x >= w || y >= h).count() >= 2
}

// An aligned card has no tilt to distinguish it from an inset figure.
// Require stronger corner and edge scores and visible strokes just outside it.
fn supported_on_print(photo: &Photo, q: Quad, e: super::Evidence) -> bool {
    let ordinary = e.peak >= 0.83 && (0.055..0.34).contains(&e.area) && e.margin >= 0.01 && e.skew < 0.31 && e.mean >= 0.66 && e.least >= 0.50;
    // Print beside the card can weaken its measured contrast. Only reconsider a
    // weaker edge with more confident corners, less skew and print on all sides.
    let clear_corners = e.peak >= 0.90 && (0.055..0.40).contains(&e.area) && e.margin >= 0.01 && e.skew < 0.15 && e.mean >= 0.50 && e.least >= 0.30;
    (ordinary || clear_corners) && print_beyond(photo, q, ordinary, clear_corners)
}

// A document on printed text cuts through the text lines. Illustrations tend
// to have a quiet gutter, even when the rest of the page is densely printed.
fn print_beyond(photo: &Photo, q: Quad, ordinary: bool, clear_corners: bool) -> bool {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let rgb = photo.rgb.as_chunks::<3>().0;
    let mut busy = 0;
    let mut covered = true;
    let (mut strokes, mut possible) = (0_usize, 0_usize);
    for i in 0..4 {
        let [x, y] = q.0[i];
        let [a, b] = q.0[(i + 1) % 4];
        let (dx, dy) = (a - x, b - y);
        let len = dx.hypot(dy).max(1.);
        let (mut hits, mut seen) = (0_usize, 0_usize);
        // Probe 32 normals away from the corners. Leave two pixels for
        // the border itself and look for a stroke with two transitions.
        for j in 0..32 {
            let t = (f64::from(j) + 3.) / 38.;
            let mut previous = None;
            let mut count = 0;
            for step in 3..=12 {
                let distance = f64::from(step) / len;
                let u = (x + t * dx + dy * distance).floor() as i32;
                let v = (y + t * dy - dx * distance).floor() as i32;
                if u < 0 || v < 0 || u as usize >= w || v as usize >= h {
                    break;
                }
                seen += 1;
                let [r, g, b] = rgb[v as usize * w + u as usize];
                let light = u16::from(r) + u16::from(g) + u16::from(b);
                if previous.is_some_and(|p| light.abs_diff(p) > 45) {
                    count += 1;
                }
                previous = Some(light);
            }
            hits += usize::from(count >= 2);
        }
        busy += usize::from(hits >= 10);
        // A full normal contributes ten samples. Near the frame, use only the
        // part inside the photo. Require two strokes and one per eight full
        // normals on every side. A blank gutter still rules out this fallback.
        covered &= hits >= 2 && 80 * hits >= seen;
        strokes += hits;
        possible += seen;
    }
    // Require at least 80 full normals' worth of samples out of 128, with
    // one stroke per three full normals overall. The original path is unchanged.
    (ordinary && busy >= 3) || (clear_corners && covered && strokes * 30 >= possible && possible >= 800)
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

    #[test]
    fn an_interior_page_or_a_single_clipped_corner_is_protected() {
        let mut q = Quad([[4., 2.], [198., 3.], [194., 150.], [9., 152.]]);
        assert!(!clipped(q, 200., 160.));
        q.0[0] = [0., 0.];
        assert!(!clipped(q, 200., 160.));
        q.0[2] = [200., 150.];
        assert!(clipped(q, 200., 160.));
    }

    #[test]
    fn an_aligned_card_needs_print_outside_three_sides_and_four_clear_edges() {
        let mut photo = Photo { width: 200, height: 160, rgb: vec![165; 200 * 160 * 3] };
        let q = Quad([[50., 40.], [150., 40.], [150., 120.], [50., 120.]]);
        let e = super::super::Evidence { area: 0.25, margin: 0.25, peak: 0.91, mean: 0.80, least: 0.65, skew: 0.0 };
        for y in 0..160 {
            for x in 0..200 {
                if (50..150).contains(&x) || !(40..120).contains(&y) {
                    continue;
                }
                let i = (y * 200 + x) * 3;
                photo.rgb[i..i + 3].fill(if x % 4 == 0 { 45 } else { 165 });
            }
        }
        assert!(!supported_on_print(&photo, q, e));
        for y in [30, 34] {
            photo.rgb[(y * 200 + 50) * 3..(y * 200 + 150) * 3].fill(45);
        }
        assert!(supported_on_print(&photo, q, e));
        assert!(!supported_on_print(&photo, q, super::super::Evidence { least: 0.46, ..e }));
        assert!(!supported_on_print(&photo, q, super::super::Evidence { peak: 0.78, ..e }));
        // Leave the print farther away, with an empty gutter near the card.
        photo.rgb[28 * 200 * 3..40 * 200 * 3].fill(165);
        photo.rgb[21 * 200 * 3..23 * 200 * 3].fill(45);
        assert!(!supported_on_print(&photo, q, e));
    }

    #[test]
    fn weak_contrast_needs_confident_corners_and_nearby_print_on_every_side() {
        let mut photo = Photo { width: 200, height: 160, rgb: vec![165; 200 * 160 * 3] };
        let q = Quad([[50., 40.], [150., 40.], [150., 120.], [50., 120.]]);
        let e = super::super::Evidence { area: 0.25, margin: 0.25, peak: 0.93, mean: 0.55, least: 0.42, skew: 0.05 };
        for y in 40..120 {
            for x in [44, 156] {
                let i = (y * 200 + x) * 3;
                photo.rgb[i..i + 3].fill(45);
            }
        }
        let stripe = |photo: &mut Photo, y: usize| photo.rgb[(y * 200 + 50) * 3..(y * 200 + 150) * 3].fill(45);
        stripe(&mut photo, 34);
        assert!(!supported_on_print(&photo, q, e));
        stripe(&mut photo, 126);
        assert!(supported_on_print(&photo, q, e));
        assert!(!supported_on_print(&photo, q, super::super::Evidence { peak: 0.89, ..e }));
        assert!(!supported_on_print(&photo, q, super::super::Evidence { skew: 0.16, ..e }));
        assert!(!supported_on_print(&photo, q, super::super::Evidence { least: 0.29, ..e }));
    }

    #[test]
    fn only_visible_samples_count_near_the_frame() {
        // Each full-length probe reads ten pixels. At x = 8.5 only six
        // fit on the left. Translate the card and all the strokes together.
        let test = |left: usize, left_hits: usize, top_hits: usize| {
            let mut photo = Photo { width: 200, height: 160, rgb: vec![165; 200 * 160 * 3] };
            let x = left as f64 + 0.5;
            let q = Quad([[x, 40.5], [x + 152., 40.5], [x + 152., 116.5], [x, 116.5]]);
            let mut mark = |x: usize, y: usize| {
                let at = (y * 200 + x) * 3;
                photo.rgb[at..at + 3].fill(45);
            };
            // The long sides have a probe every four pixels, the short sides every two.
            for j in 0..12 {
                mark(left + 157, 46 + j * 2);
                mark(left + 140 - j * 4, 121);
            }
            for j in 0..top_hits {
                mark(left + 12 + j * 4, 35);
            }
            for j in 0..left_hits {
                mark(left - 5, 110 - j * 2);
            }
            print_beyond(&photo, q, false, true)
        };
        // 40 strokes suffice for 1,152 visible samples, but not for 1,280.
        assert!(test(8, 4, 12));
        assert!(!test(24, 4, 12));
        // Keep the same total but move two more strokes off the short side.
        assert!(!test(8, 2, 14));
        assert!(test(24, 4, 15));
    }
}
