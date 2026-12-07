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

/// No Shadow for the scan-pack route: the caller's learned classifier scores pick paper balancing
/// (#872).
pub fn no_shadow_learned(page: &Rgb, class_two: bool) -> Vec<u8> {
    let (w, h) = (page.width as usize, page.height as usize);
    shadow_scene::render_learned(page.data.as_chunks::<3>().0, w, h, class_two)
}

/// The learned shadow classifier's input for this page: 224 × 224 packed planar B,G,R.
pub fn no_shadow_classifier_sample(page: &Rgb) -> Vec<u8> {
    let (w, h) = (page.width as usize, page.height as usize);
    shadow_scene::classifier_sample(page.data.as_chunks::<3>().0, w, h)
}

/// Magic Pro at full strength; `shadow_grey` false keeps the colour noise of shadowed paper as
/// before #1054 (Scanner testing).
pub fn magic_pro(page: &Rgb, remove_fingers: bool, shadow_grey: bool) -> Option<Vec<u8>> {
    let (w, h) = (page.width as usize, page.height as usize);
    if w == 0 || h == 0 || w.checked_mul(h)?.checked_mul(3)? != page.data.len() {
        return None;
    }
    Some(magic_pro_tone(page, remove_fingers, shadow_grey))
}

fn magic_pro_tone(page: &Rgb, remove_fingers: bool, shadow_grey: bool) -> Vec<u8> {
    let (w, h) = (page.width as usize, page.height as usize);
    // Fill fingers on the photo before the look (#826): whitening removes the skin colour the
    // search needs. The search itself runs on an evened-out copy, as the earlier scanner's did
    // (#842); on the photo as it is, nothing was found.
    let mut cleaned = None;
    if remove_fingers && w.min(h) >= 224 {
        let mut copy = page.clone();
        if crate::defects::remove_fingers_on_photo(&mut copy).filled > 0 {
            cleaned = Some(copy);
        }
    }
    let source = cleaned.as_ref().map_or(&page.data, |c| &c.data);
    crate::magic_pro::apply_with(source.as_chunks::<3>().0, w, h, shadow_grey)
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
        Look::MagicPro => magic_pro_tone(page, remove_fingers, true),
        Look::ShadowBalance => shadow_scene::render(pixels, w, h),
        Look::NoWatermark => crate::no_watermark::apply(pixels, w, h).0,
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
