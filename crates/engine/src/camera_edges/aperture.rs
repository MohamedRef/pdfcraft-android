//! Identify a blown-out opening in a primarily dim viewfinder, preserving printed sheets.

type Quad = [f32; 8];
const GRID: usize = 16;
const INK_GRID: usize = 80;

struct Frame<'a> {
    rgb: &'a [u8],
    w: usize,
    h: usize,
}

impl Frame<'_> {
    fn luma(&self, x: f32, y: f32) -> u32 {
        let x = (x * self.w as f32) as usize;
        let y = (y * self.h as f32) as usize;
        if x >= self.w || y >= self.h {
            return 0;
        }
        let i = 3 * (y * self.w + x);
        let [r, g, b] = [self.rgb[i], self.rgb[i + 1], self.rgb[i + 2]].map(u32::from);
        (77 * r + 150 * g + 29 * b + 128) >> 8
    }

    fn on_quad(&self, q: &Quad, u: f32, v: f32) -> u32 {
        let interp = |i| {
            let a = mix(q[i], q[i + 2], u);
            let b = mix(q[i + 6], q[i + 4], u);
            mix(a, b, v)
        };
        let (x, y) = (interp(0), interp(1));
        if x < 0. || y < 0. { 0 } else { self.luma(x, y) }
    }
}

fn mix(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}

fn center(index: usize, side: usize) -> f32 {
    (index as f32 + 0.5) / side as f32
}

fn printed_marks(frame: &Frame<'_>, quad: &Quad) -> bool {
    // A pane's shutter or frame tends to make continuous bars. Text has repeated
    // dark strokes separated by bright gaps across two distinct bands.
    let mut dark = [[false; INK_GRID]; INK_GRID];
    for (y, row) in dark.iter_mut().enumerate() {
        for (x, sample) in row.iter_mut().enumerate() {
            let u = mix(0.1, 0.9, center(x, INK_GRID));
            let v = mix(0.1, 0.9, center(y, INK_GRID));
            *sample = frame.on_quad(quad, u, v) < 210;
        }
    }
    two_ink_bands((0..INK_GRID).map(|i| has_short_strokes(dark[i].iter().copied())))
        || two_ink_bands((0..INK_GRID).map(|i| has_short_strokes((0..INK_GRID).map(|j| dark[j][i]))))
}

fn two_ink_bands(lines: impl Iterator<Item = bool>) -> bool {
    let mut first_band_end = None;
    let mut length = 0;
    for (i, line) in lines.enumerate() {
        if line {
            length += 1;
            if length == 2 && first_band_end.is_some_and(|end| i >= end + 5) {
                return true;
            }
        } else {
            if length >= 2 && first_band_end.is_none() {
                first_band_end = Some(i);
            }
            length = 0;
        }
    }
    false
}

fn has_short_strokes(samples: impl Iterator<Item = bool>) -> bool {
    let (mut length, mut strokes) = (0, 0);
    for (index, dark) in samples.enumerate() {
        if dark {
            length += 1;
        } else {
            if (1..=7).contains(&length) && length < index {
                strokes += 1;
            }
            length = 0;
        }
    }
    strokes >= 5
}

/// A nearly saturated interior surrounded by a dim scene looks like a light opening.
/// Apply this veto only where the viewfinder needs a shutter candidate.
pub fn is_aperture(rgb: &[u8], width: usize, height: usize, quad: &Quad) -> bool {
    if width == 0 || height == 0 || width.checked_mul(height).and_then(|n| n.checked_mul(3)) != Some(rgb.len()) || quad.iter().any(|v| !v.is_finite())
    {
        return false;
    }
    let frame = Frame { rgb, w: width, h: height };
    let (mut bright, mut clipped, mut dim) = (0, 0, 0);
    for y in 0..GRID {
        for x in 0..GRID {
            let (u, v) = (center(x, GRID), center(y, GRID));
            let interior = frame.on_quad(quad, mix(0.1, 0.9, u), mix(0.1, 0.9, v));
            bright += usize::from(interior >= 240);
            clipped += usize::from(interior >= 250);
            dim += usize::from(frame.luma(u, v) < 155);
        }
    }
    bright * 100 >= GRID * GRID * 85 && clipped >= GRID * GRID / 2 && dim * 100 >= GRID * GRID * 70 && !printed_marks(&frame, quad)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn two_lines_of_print_preserve_a_small_white_sheet_against_a_dark_scene() {
        let (w, h) = (240, 320);
        let corners = [0.25, 0.35, 0.75, 0.35, 0.75, 0.65, 0.25, 0.65];
        let mut rgb = vec![38; w * h * 3];
        for y in 112..208 {
            for x in 60..180 {
                rgb[3 * (y * w + x)..][..3].fill(253);
            }
        }
        assert!(is_aperture(&rgb, w, h, &corners));
        for y in (139..144).chain(167..172) {
            for x in 76..158 {
                if x % 7 < 3 {
                    rgb[3 * (y * w + x)..][..3].fill(64);
                }
            }
        }
        assert!(!is_aperture(&rgb, w, h, &corners));
    }

    #[test]
    fn invalid_frame_or_corners_do_not_veto_a_proposal() {
        assert!(!is_aperture(&[], usize::MAX, 2, &[0.; 8]));
        assert!(!is_aperture(&[255; 12], 2, 2, &[f32::NAN; 8]));
    }
}
