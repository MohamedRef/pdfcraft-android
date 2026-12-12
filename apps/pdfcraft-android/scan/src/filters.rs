//! Portable RGB implementations of the document editor's preset treatments.
//! Input and output are straight RGB, before JPEG encoding and viewer adjustments.

use crate::{Look, Rgb};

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

/// Pro Scan at full strength; `shadow_grey` false keeps the colour noise of shadowed paper as
/// before #1054, and `light` holds the network route's light-step switches (#1112), all from
/// Scanner testing. Also what the network route's light step found (`None` on the fitted route).
pub fn pro_scan(page: &Rgb, remove_fingers: bool, shadow_grey: bool, light: crate::pro_light::LightOptions) -> Option<(Vec<u8>, Option<crate::pro_light::LightReport>)> {
    let (w, h) = (page.width as usize, page.height as usize);
    if w == 0 || h == 0 || w.checked_mul(h)?.checked_mul(3)? != page.data.len() {
        return None;
    }
    Some(pro_scan_tone(page, remove_fingers, shadow_grey, light))
}

fn pro_scan_tone(page: &Rgb, remove_fingers: bool, shadow_grey: bool, light: crate::pro_light::LightOptions) -> (Vec<u8>, Option<crate::pro_light::LightReport>) {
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
    // the network trained on photo and scan pairs; the fitted tone curves only when its files
    // are not there
    match crate::pro_model::apply_with(source.as_chunks::<3>().0, w, h, light) {
        Some((out, report)) => (out, Some(report)),
        None => (crate::pro_scan::apply_with(source.as_chunks::<3>().0, w, h, shadow_grey), None),
    }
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
        Look::Ink => crate::color_boost::ink(pixels, w, h),
        Look::Eco => crate::eco::apply(pixels, w, h),
        // the network trained on photo and colour-scan pairs; the fitted looks only when its file
        // is not there
        Look::FastColorBoost => crate::pro_model::color(pixels, w, h).unwrap_or_else(|| crate::pro_scan::fast_color::apply(pixels, w, h)),
        Look::ColorBoost => crate::pro_model::color(pixels, w, h).unwrap_or_else(|| crate::color_boost::apply(pixels, w, h)),
        Look::ProScan => pro_scan_tone(page, remove_fingers, true, crate::pro_light::LightOptions::default()).0,
        // PdfCraft's own: the page's light divided out, the print darkened like a scan's
        Look::ShadowBalance => crate::remove_shadows::render(&page.data, w, h)?,
        Look::RemoveWatermark => crate::remove_watermark::apply(pixels, w, h).0,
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
