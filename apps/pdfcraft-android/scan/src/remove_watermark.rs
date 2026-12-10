//! Remove Watermark (#1043): the Color Boost page with a light watermark taken off it.
//!
//! A watermark ("COPY", "CONFIDENTIAL", a faint logo across the page) is printed light, in grey or
//! a pale colour, under or over darker print. After Color Boost makes the paper white, what is
//! between print and paper in tone is mostly that watermark, plus the soft edge of letters. So:
//!
//! - the page's light-mark tone is read from its histogram: the most common tone between print and
//!   paper, when there is enough of it to be a watermark rather than letter edges, sets where
//!   the paper begins (`white`); a page without one uses a fixed level;
//! - every pixel lighter than `white` becomes paper, every pixel darker than `white − RAMP` stays
//!   as Color Boost made it, and between the two it is lifted towards paper smoothly, so letters
//!   keep a soft edge and print the watermark crosses stays dark;
//! - a pale colour counts lighter than its grey value ([`TINT`], only when its darkest channel is
//!   at least 16, whole from 48: [`PALE`]), so a light red or blue watermark goes while saturated
//!   ink (a red pen, a stamp, a coloured heading, a blue signature) stays;
//! - photographs on the page are found with [`crate::photo_mask`] and kept as Color Boost made them,
//!   so their light tones are not bleached.
//!
//! Known limits: a watermark as dark as the print (or darker) stays; light print (a pale form's
//! labels, pencil) goes with the watermark; a watermark crossing a photograph stays on it.

use crate::Rgb;

/// Paper begins here (luma) when the page shows no watermark tone of its own.
const WHITE: i32 = 212;
/// The lightest and darkest a watermark-tone `white` may be set.
const WHITE_RANGE: (i32, i32) = (196, 238);
/// From `white − RAMP` to `white` a pixel is lifted towards paper.
const RAMP: i32 = 62;
/// Tones between print and paper looked at for a watermark (luma).
const MID: (usize, usize) = (120, 236);
/// A tone holding this share of the page's pixels (summed over a window of 9 levels) is a
/// watermark's, not letter edges'.
const PEAK_SHARE: f64 = 0.012;
/// How much a pixel's chroma (max − min channel) adds to its lightness for the rule above.
const TINT: f32 = 0.55;
/// The chroma bonus starts when a pixel's darkest channel reaches the first value and is whole from
/// the second: only pale colours get it.
const PALE: (f32, f32) = (16.0, 48.0);
/// The photo mask is made on a copy no longer than this (it is tuned for pages of about 1000 px).
const MASK_SIDE: usize = 1000;

/// What the filter did, for the diagnostics log.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Cleared {
    /// Where paper began (luma): the watermark tone found, or the fixed level.
    pub white: u8,
    /// Whether `white` came from a watermark tone the page has.
    pub tone_found: bool,
    /// Share of the page's pixels made paper by this filter (not by Color Boost).
    pub cleared: f32,
    /// Share of the page kept as a photograph.
    pub photo: f32,
}

/// The page with its watermark taken off (RGB8, the same size), and what was done.
pub fn apply(pixels: &[[u8; 3]], w: usize, h: usize) -> (Vec<u8>, Cleared) {
    let mut out = crate::color_boost::apply(pixels, w, h);
    let cleared = clear(&mut out, w, h);
    (out, cleared)
}

fn luma([r, g, b]: [u8; 3]) -> i32 {
    (77 * i32::from(r) + 150 * i32::from(g) + 29 * i32::from(b) + 128) >> 8
}

fn lightness(p: [u8; 3]) -> f32 {
    let low = p.iter().min().copied().unwrap_or(0);
    let chroma = p.iter().max().copied().unwrap_or(0) - low;
    // only a pale colour counts lighter: saturated ink (a red pen, a stamp, a coloured heading) has
    // a channel near zero after Color Boost and keeps its grey value as its lightness
    let pale = ((f32::from(low) - PALE.0) / (PALE.1 - PALE.0)).clamp(0.0, 1.0);
    luma(p) as f32 + TINT * f32::from(chroma) * pale
}

/// The watermark tone of a whitened page, if it has one: the centre of the fullest 9-level window
/// between print and paper.
fn watermark_tone(data: &[u8]) -> Option<i32> {
    let mut hist = [0u64; 256];
    for p in data.as_chunks::<3>().0 {
        hist[lightness(*p).clamp(0.0, 255.0) as usize] += 1;
    }
    let total = (data.len() / 3).max(1) as f64;
    let (mut best, mut at) = (0u64, 0usize);
    for c in MID.0 + 4..MID.1 - 4 {
        let sum: u64 = hist[c - 4..=c + 4].iter().sum();
        if sum > best {
            (best, at) = (sum, c);
        }
    }
    (best as f64 / total >= PEAK_SHARE).then_some(at as i32)
}

/// Takes a light watermark off a whitened page in place.
pub fn clear(data: &mut [u8], w: usize, h: usize) -> Cleared {
    let mut done = Cleared::default();
    if w == 0 || h == 0 || data.len() != w * h * 3 {
        return done;
    }
    let tone = watermark_tone(data);
    let white = tone.map_or(WHITE, |t| (t + 14).clamp(WHITE_RANGE.0, WHITE_RANGE.1));
    done.white = white as u8;
    done.tone_found = tone.is_some();
    let photo = photo_weights(data, w, h);
    let low = (white - RAMP) as f32;
    let mut cleared = 0usize;
    let mut photo_px = 0usize;
    for (i, p) in data.as_chunks_mut::<3>().0.iter_mut().enumerate() {
        let keep = photo.as_ref().map_or(0.0, |m| m.at(i % w, i / w));
        if keep > 0.5 {
            photo_px += 1;
        }
        if keep >= 1.0 {
            continue;
        }
        let l = lightness(*p);
        if l <= low {
            continue;
        }
        let t = ((l - low) / RAMP as f32).min(1.0);
        // smoothstep: letters' soft edges stay soft
        let lift = t * t * (3.0 - 2.0 * t) * (1.0 - keep);
        if lift >= 1.0 && p.iter().any(|&v| v < 255) {
            cleared += 1;
        }
        for v in p.iter_mut() {
            *v = (f32::from(*v) + (255.0 - f32::from(*v)) * lift).round().min(255.0) as u8;
        }
    }
    let n = (w * h) as f32;
    done.cleared = cleared as f32 / n;
    done.photo = photo_px as f32 / n;
    done
}

/// The photo mask, read at full-size pixel positions.
struct PhotoWeights {
    mask: crate::photo_mask::PhotoMask,
    scale: f32,
}

impl PhotoWeights {
    fn at(&self, x: usize, y: usize) -> f32 {
        self.mask.at((x as f32 * self.scale) as u32, (y as f32 * self.scale) as u32).clamp(0.0, 1.0)
    }
}

fn photo_weights(data: &[u8], w: usize, h: usize) -> Option<PhotoWeights> {
    let long = w.max(h);
    let step = long.div_ceil(MASK_SIDE).max(1);
    let (sw, sh) = (w / step, h / step);
    if sw == 0 || sh == 0 {
        return None;
    }
    // a box-averaged copy at working size
    let mut small = vec![0u8; sw * sh * 3];
    for y in 0..sh {
        for x in 0..sw {
            let mut sum = [0u32; 3];
            for dy in 0..step {
                for dx in 0..step {
                    let i = 3 * ((y * step + dy) * w + x * step + dx);
                    for c in 0..3 {
                        sum[c] += u32::from(data[i + c]);
                    }
                }
            }
            let n = (step * step) as u32;
            for c in 0..3 {
                small[3 * (y * sw + x) + c] = (sum[c] / n) as u8;
            }
        }
    }
    let mask = crate::photo_mask::photo_mask(&Rgb { width: sw as u32, height: sh as u32, data: small })?;
    Some(PhotoWeights { mask, scale: 1.0 / step as f32 })
}
