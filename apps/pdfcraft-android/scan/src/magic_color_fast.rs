//! Fast-device Magic Color learns a correction to classic Magic Color from same-input,
//! original selector −11 observations. Tables and tone blending are specific to this treatment.
use super::{Grid, Pixel, Surface, interpolate};
use std::sync::OnceLock;

#[path = "magic_color_fast_tone.rs"]
mod tone;

fn response() -> &'static [Surface; 5] {
    static RESPONSE: OnceLock<[Surface; 5]> = OnceLock::new();
    RESPONSE.get_or_init(|| {
        [
            Surface::new(&tone::NORMALIZED, 32, 32, 0, 256),
            Surface::new(&tone::DENSITY, 32, 32, 0, 160),
            Surface::new(&tone::COLOUR, 64, 32, -96, 96),
            Surface::new(&tone::STROKE, 64, 32, -96, 96),
            Surface::new(&tone::SHADOW, 64, 32, -64, 96),
        ]
    })
}

pub(crate) fn apply(pixels: &[Pixel], w: usize, h: usize) -> Vec<u8> {
    let response = response();
    let fine = Grid::estimate(pixels, w, h, 40);
    let coarse = Grid::estimate(pixels, w, h, 8);
    let radius = (w.min(h) / 650).max(1);
    let mut out = crate::magic_color::apply(pixels, w, h);
    for (y, (row, (&fy, &cy))) in pixels.chunks_exact(w).zip(fine.ys.iter().zip(&coarse.ys)).enumerate() {
        let above = y.saturating_sub(radius) * w;
        let below = (y + radius).min(h - 1) * w;
        for (x, &p) in row.iter().enumerate() {
            let fx = fine.xs[x];
            let cx = coarse.xs[x];
            let f = fine.surrounding(fx, fy);
            let c = coarse.surrounding(cx, cy);
            let neighbours = [row[x.saturating_sub(radius)], row[(x + radius).min(w - 1)], pixels[above + x], pixels[below + x]];
            let luma = (i32::from(p[0]) * 299 + i32::from(p[1]) * 587 + i32::from(p[2]) * 114 + 500) / 1000;
            let offset = (y * w + x) * 3;
            let classic = [out[offset], out[offset + 1], out[offset + 2]];
            let pixel = &mut out[offset..offset + 3];
            for (ch, output) in pixel.iter_mut().enumerate() {
                let value = i32::from(p[ch]);
                let near = interpolate(f.map(|cell| cell.white[ch]), fx.weight, fy.weight);
                let mean = interpolate(f.map(|cell| cell.mean[ch]), fx.weight, fy.weight);
                let far = interpolate(c.map(|cell| cell.white[ch]), cx.weight, cy.weight);
                let global = i32::from(coarse.global[ch]);
                let paper = (5 * near + 2 * far + global + 4) / 8;
                let normalized = ((value * 255 + paper / 2) / paper.max(40)).min(255);
                let neighbourhood = (neighbours.iter().map(|v| i32::from(v[ch])).sum::<i32>() + 2) / 4;
                let signal = usize::from(*output);
                let correction = response[0].at(signal, normalized)
                    + response[1].at(signal, near - mean)
                    + response[2].at(signal, value - luma)
                    + response[3].at(signal, value - neighbourhood)
                    + response[4].at(signal, global - near);
                let corrected = (signal as i32 + ((correction + 32) >> 6)).clamp(0, 255);
                // Keep fine detail from classic Magic Color in the calibrated fast-device treatment.
                *output = ((5 * signal as i32 + 3 * corrected + 4) / 8) as u8;
            }
            // Keep saturated paper and ink when both treatments agree on the endpoint.
            let paper = classic.iter().all(|&v| v >= 252) && pixel.iter().all(|&v| v >= 248);
            let ink = classic == [0; 3] && pixel.iter().all(|&v| v <= 7);
            if paper || ink {
                pixel.copy_from_slice(&classic);
            }
        }
    }
    out
}
