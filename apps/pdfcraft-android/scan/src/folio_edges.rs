//! Adapt the shared colour detector to a decoded scan.
use crate::{Photo, Quad};
pub use pdfcraft_engine::camera_edges::colour::{backlit_page, clear_backdrop, detect_pixels};

pub(crate) fn detect(photo: &Photo) -> Option<(Quad, f32)> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let rgb = photo.rgb.as_chunks::<3>().0;
    if w == 0 || h == 0 || w.checked_mul(h) != Some(rgb.len()) || photo.rgb.len() % 3 != 0 {
        return None;
    }
    let scale = (224. / w.max(h) as f32).min(1.);
    let (sw, sh) = ((w as f32 * scale).round() as usize, (h as f32 * scale).round() as usize);
    if sw < 12 || sh < 12 {
        return None;
    }
    let mut small = Vec::with_capacity(sw * sh);
    // Bitmap.createScaledBitmap(..., true) samples at destination pixel centres.
    for y in 0..sh {
        let sy = ((y as f64 + 0.5) * h as f64 / sh as f64 - 0.5).clamp(0., (h - 1) as f64);
        let iy = sy as usize;
        let fy = sy - iy as f64;
        for x in 0..sw {
            let sx = ((x as f64 + 0.5) * w as f64 / sw as f64 - 0.5).clamp(0., (w - 1) as f64);
            let ix = sx as usize;
            let fx = sx - ix as f64;
            let x1 = (ix + 1).min(w - 1);
            let y1 = (iy + 1).min(h - 1);
            small.push(std::array::from_fn(|c| {
                let row = |yy: usize| (1. - fx) * f64::from(rgb[yy * w + ix][c]) + fx * f64::from(rgb[yy * w + x1][c]);
                ((1. - fy) * row(iy) + fy * row(y1)).round() as u8
            }));
        }
    }
    let (shares, score) = detect_pixels(&small, sw, sh)?;
    Some((Quad::from_shares(&shares, photo.width, photo.height).ok()?, score))
}
