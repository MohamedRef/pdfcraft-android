//! Suppress isolated colour speckles where Remove Shadows lifted a dark pixel.
//! Use the original RGB to distinguish a lifted shadow from a naturally light area.
//! Limit changes to chroma. Both the scanner's luma and the nearest grey stay fixed.

use crate::luma;

/// Return the number of changed pixels. Delay writes by two rows to make every
/// decision from an unmodified 5 × 5 neighbourhood, without a second full image.
pub fn suppress(input: &[u8], output: &mut [u8], w: usize, h: usize) -> usize {
    if w < 5 || h < 5 || w.checked_mul(h).and_then(|n| n.checked_mul(3)) != Some(input.len()) || input.len() != output.len() {
        return 0;
    }
    let src = input.as_chunks::<3>().0;
    let dst = output.as_chunks_mut::<3>().0;
    let mut pending = vec![[0; 3]; 3 * w];
    let mut count = 0;
    for y in 2..h - 2 {
        let slot = y % 3 * w;
        pending[slot..slot + w].copy_from_slice(&dst[y * w..y * w + w]);
        for x in 2..w - 2 {
            let i = y * w + x;
            let [r, g, b] = src[i];
            let dark = r.max(g).max(b);
            let [r, g, b] = dst[i];
            if dark >= 90 || r.max(g).max(b) - r.min(g).min(b) < 8 {
                continue;
            }
            let grey = luma(dst[i]);
            if grey <= dark + 36 {
                continue;
            }
            let mut sum = [0u16; 3];
            for row in y - 2..=y + 2 {
                for &[r, g, b] in &dst[row * w + x - 2..=row * w + x + 2] {
                    sum[0] += u16::from(r);
                    sum[1] += u16::from(g);
                    sum[2] += u16::from(b);
                }
            }
            let mean = sum.map(|s| ((s + 12) / 25) as u8);
            let next = reduce(dst[i], grey, mean, dark);
            if next != dst[i] {
                pending[slot + x] = next;
                count += 1;
            }
        }
        if y >= 4 {
            write_row(dst, &pending, y - 2, w);
        }
    }
    for y in (h - 4).max(2)..h - 2 {
        write_row(dst, &pending, y, w);
    }
    count
}
fn write_row(dst: &mut [[u8; 3]], pending: &[[u8; 3]], y: usize, w: usize) {
    let start = (y % 3) * w;
    dst[y * w..(y + 1) * w].copy_from_slice(&pending[start..start + w]);
}
fn reduce(old: [u8; 3], grey: u8, mean: [u8; 3], dark: u8) -> [u8; 3] {
    let [r, g, b] = mean;
    let tint = r.max(g).max(b) - r.min(g).min(b);
    if tint >= 52 {
        return old;
    }
    let neutral = luma(mean);
    let shift = |i: usize| (i16::from(old[i]) - i16::from(grey) - i16::from(mean[i]) + i16::from(neutral)).unsigned_abs();
    let noise = shift(0).max(shift(1)).max(shift(2));
    if noise <= 7 {
        return old;
    }
    let weight = (f32::from(90 - dark) / 38.).min(1.)
        * (f32::from(grey - dark - 36) / 62.).min(1.)
        * (f32::from(noise - 7) / 21.).min(1.)
        * (f32::from(52 - tint) / 36.).min(1.);
    let next = old.map(|v| (f32::from(v) * (1. - weight) + f32::from(grey) * weight + 0.5) as u8);
    let rounded = |[r, g, b]: [u8; 3]| (9798 * u32::from(r) + 19235 * u32::from(g) + 3735 * u32::from(b) + 16384) >> 15;
    if luma(next) == grey && rounded(next) == rounded(old) { next } else { old }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn changed_pixel() -> [u8; 3] {
        [224, 148, 91]
    }

    #[test]
    fn isolated_tints_in_dark_input_are_reduced_without_changing_luma() {
        let (w, h) = (13, 13);
        let mut image = vec![181; w * h * 3];
        for y in [2, 6, 10] {
            image.as_chunks_mut::<3>().0[y * w + 6] = changed_pixel();
        }
        let before = image.clone();
        let count = suppress(&vec![27; w * h * 3], &mut image, w, h);
        assert_eq!(count, 3);
        for (a, b) in before.as_chunks::<3>().0.iter().zip(image.as_chunks::<3>().0) {
            assert_eq!(luma(*a), luma(*b));
        }
        let [r, g, b] = image.as_chunks::<3>().0[6 * w + 6];
        assert_eq!((r, g), (g, b));
    }

    #[test]
    fn saturated_patches_bright_input_and_short_buffers_are_unchanged() {
        let mut colour = changed_pixel().repeat(100);
        let pristine = colour.clone();
        assert_eq!(suppress(&[18; 300], &mut colour, 10, 10), 0);
        assert_eq!(colour, pristine);
        colour[160] = 100;
        assert_eq!(suppress(&[205; 300], &mut colour, 10, 10), 0);
        assert_eq!(suppress(&[17; 300], &mut colour, usize::MAX, 8), 0);
        assert_eq!(suppress(&[17; 299], &mut colour, 10, 10), 0);
        assert_eq!(suppress(&[17; 300], &mut colour[..299], 10, 10), 0);
        assert_eq!(suppress(&[17; 60], &mut colour[..60], 4, 5), 0);
    }

    #[test]
    fn rotating_the_page_does_not_change_neighbourhoods_at_row_boundaries() {
        for h in 5..15 {
            let mut a: Vec<u8> = (0..9 * h * 3).map(|v| ((v * 137 + 13) % 256) as u8).collect();
            let mut b = a.clone();
            b.as_chunks_mut::<3>().0.reverse();
            let dark = vec![25; a.len()];
            let n = suppress(&dark, &mut a, 9, h);
            assert_eq!(suppress(&dark, &mut b, 9, h), n);
            b.as_chunks_mut::<3>().0.reverse();
            assert_eq!(a, b);
        }
    }
}

#[cfg(test)]
#[test]
fn a_tint_is_left_alone_when_rounded_grey_would_change() {
    let mut grid = vec![181; 9 * 9 * 3];
    grid.as_chunks_mut::<3>().0[4 * 9 + 4] = [226, 148, 91];
    let original = grid.clone();
    assert_eq!(suppress(&[25; 9 * 9 * 3], &mut grid, 9, 9), 0);
    assert_eq!(original, grid);
}
