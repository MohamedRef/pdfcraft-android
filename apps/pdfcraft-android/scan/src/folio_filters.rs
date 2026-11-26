//! Portable RGB implementations of the document editor's preset treatments.
//! Input and output are straight RGB, before JPEG encoding and viewer adjustments.

use crate::{Look, Rgb};

#[path = "shadow_scene.rs"]
mod shadow_scene;

fn lighten_table(pixels: &[[u8; 3]], w: usize, h: usize) -> [u8; 256] {
    let mut hist = [0usize; 256];
    for y in (0..h).step_by(2) {
        for x in (0..w).step_by(2) {
            let [r, g, b] = pixels[y * w + x].map(usize::from);
            hist[(r + g + b) / 3] += 1;
        }
    }
    let tail = (((w * h) as f64 * 0.41 / 4096.) as usize).max(1);
    let mut sum = 0;
    let dark = (0..255)
        .find(|&i| {
            sum += hist[i];
            sum > tail
        })
        .unwrap_or(255);
    sum = 0;
    let bright = (dark + 1..256)
        .rev()
        .find(|&i| {
            sum += hist[i];
            sum > tail
        })
        .unwrap_or(255);
    let black = 4 * (bright / 30);
    let white = bright - 4 * (bright / 50);
    std::array::from_fn(|i| {
        if i <= black {
            0
        } else if i > white {
            255
        } else {
            (253. * ((i - black) as f64 / (white - black) as f64).powf(0.8333333002196431) + 1.5) as u8
        }
    })
}

fn luma([r, g, b]: [u8; 3]) -> i32 {
    (77 * i32::from(r) + 150 * i32::from(g) + 29 * i32::from(b) + 128) >> 8
}

pub fn apply(page: &Rgb, look: Look, strength: u8) -> Option<Vec<u8>> {
    apply_with_finger_removal(page, look, strength, true)
}

pub fn apply_with_finger_removal(page: &Rgb, look: Look, strength: u8, remove_fingers: bool) -> Option<Vec<u8>> {
    let (w, h) = (page.width as usize, page.height as usize);
    if w == 0 || h == 0 || w.checked_mul(h)?.checked_mul(3)? != page.data.len() {
        return None;
    }
    let pixels = page.data.as_chunks::<3>().0;
    let mut out: Vec<u8> = match look {
        Look::Lighten => {
            let table = lighten_table(pixels, w, h);
            page.data.iter().map(|&v| table[v as usize]).collect()
        }
        Look::NeutralGrey => pixels
            .iter()
            .flat_map(|p| {
                let [r, g, b] = p.map(u32::from);
                [((7472 * r + 38469 * g + 19595 * b) >> 16) as u8; 3]
            })
            .collect(),
        Look::Invert => page.data.iter().map(|v| 255 - v).collect(),
        Look::Ink => crate::magic_color::ink(pixels, w, h),
        Look::Eco => crate::eco::apply(pixels, w, h),
        Look::FastMagicColor => crate::magic_pro::fast_color::apply(pixels, w, h),
        Look::MagicColor => crate::magic_color::apply(pixels, w, h),
        Look::MagicPro => {
            let data = crate::magic_pro::apply(pixels, w, h);
            let mut enhanced = Rgb { width: page.width, height: page.height, data };
            if remove_fingers && w.min(h) >= 224 && crate::defects::remove_fingers_magic_pro(&mut enhanced).filled == 0 {
                // Whitening can remove the skin colour used for detection. The portable look
                // preserves page coordinates, so a source mask can be filled on the toned page.
                if let Some(mut found) = crate::defects::find(page, None) {
                    if !found.fingers.is_empty() {
                        found.fingers = crate::defects::magic_pro_candidates(page, &found);
                        if !found.fingers.is_empty() {
                            crate::defects::fill_fingers(&mut enhanced, &found);
                        }
                    }
                }
            }
            enhanced.data
        }
        Look::ShadowBalance => shadow_scene::render(pixels, w, h),
        _ => return None,
    };
    // The reference preset is full strength. PdfCraft also allows a per-page strength.
    let amount = u32::from(strength.min(100));
    if amount < 100 {
        for (v, &src) in out.iter_mut().zip(&page.data) {
            *v = ((u32::from(*v) * amount + u32::from(src) * (100 - amount) + 50) / 100) as u8;
        }
    }
    Some(out)
}
