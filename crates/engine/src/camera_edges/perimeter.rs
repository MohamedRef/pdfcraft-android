//! Physical edge support for a fresh model proposal on the preview thumbnail.

use super::{Point, Quad};

const SAMPLES_PER_EDGE: usize = 17;

fn edge_supported(gray: &[u8], width: usize, height: usize, a: Point, b: Point) -> bool {
    let (dx, dy) = (b[0] - a[0], b[1] - a[1]);
    let length = dx.hypot(dy).max(1.);
    let (nx, ny) = (-dy / length, dx / length);
    let mut votes = 0;
    for i in 0..SAMPLES_PER_EDGE {
        let t = 0.12 + 0.76 * i as f32 / (SAMPLES_PER_EDGE - 1) as f32;
        let (x, y) = (a[0] + dx * t, a[1] + dy * t);
        let sample = |offset| {
            let (px, py): (f32, f32) = (x + nx * offset, y + ny * offset);
            (px >= 0. && py >= 0. && px < width as f32 && py < height as f32).then(|| i16::from(gray[py as usize * width + px as usize]))
        };
        if let (Some(inside), Some(outside), Some(deep), Some(far)) = (sample(2.), sample(-2.), sample(5.), sample(-5.)) {
            // Text or a thin ruled border can give a contrast step at two pixels that
            // disappears or reverses at five. A physical edge should persist across both bands.
            let (near, farther) = (inside - outside, deep - far);
            if (near >= 11 && farther >= 11) || (near <= -11 && farther <= -11) {
                votes += 1;
                if votes == 7 {
                    return true;
                }
            }
        }
    }
    false
}

pub(super) fn supported(gray: &[u8], width: usize, height: usize, quad: &Quad) -> bool {
    (0..4).filter(|&side| edge_supported(gray, width, height, quad[side], quad[(side + 1) % 4])).count() >= 3
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn physical_edges_survive_one_occluded_side_and_either_contrast_polarity() {
        const SIZE: usize = 80;
        let quad = [[18., 16.], [62., 16.], [62., 63.], [18., 63.]];
        for (paper, surround) in [(204, 54), (70, 201)] {
            let mut image = vec![surround; SIZE * SIZE];
            for y in 16..63 {
                image[y * SIZE + 18..y * SIZE + 62].fill(paper);
            }
            // Cover the middle of the left edge, including the two sample bands.
            for y in 20..59 {
                image[y * SIZE + 8..y * SIZE + 30].fill(94);
            }
            assert!(supported(&image, SIZE, SIZE, &quad));
        }
    }

    #[test]
    fn a_thin_printed_box_on_the_same_sheet_has_no_persistent_perimeter_step() {
        const SIZE: usize = 80;
        let quad = [[18., 16.], [62., 16.], [62., 63.], [18., 63.]];
        let mut image = vec![196; SIZE * SIZE];
        for y in 16..63 {
            for x in 18..62 {
                if !(22..58).contains(&x) || !(20..59).contains(&y) {
                    image[y * SIZE + x] = 40;
                }
            }
        }
        assert!(!supported(&image, SIZE, SIZE, &quad));
    }
}
