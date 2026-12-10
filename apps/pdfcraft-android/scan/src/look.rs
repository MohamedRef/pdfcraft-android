//! How a straightened page looks. **Auto** (#298) and **black and white** (#300) are this crate's
//! own ([`crate::enhance`]). The other looks are still the engine's camera clean-up
//! (`pdfcraft_engine::camera_clean`), so they look exactly as they did before this crate; #299
//! and #301 replace them on purpose.

use pdfcraft_engine::camera_clean;

use crate::Rgb;
use crate::enhance::{
    AutoParams, Bitmap1, BwParams, DEFAULT_SHARPEN, PaperMode, Prepared, Shape, WHITEBOARD_COLOUR_FACTOR, auto_prepared, black_white, whiteboard_tone,
};
use crate::photo_mask::PhotoMask;

/// The look's part that gives a whiteboard its stronger colour (#549).
pub const STAGE_WHITEBOARD: &str = "look_whiteboard";
/// The look's part that finds the document type: the page measured and its kind chosen (#549).
pub const STAGE_KIND: &str = "look_kind";
/// The look's part that finds fingers at the page's edge and papers them over (#549).
pub const STAGE_FINGERS: &str = "look_fingers";
/// The look's part that draws the marks made by hand (#549).
pub const STAGE_MARKUP: &str = "look_markup";
/// What the look's time holds besides its named parts: copying and converting its pixels (#549).
pub const STAGE_REST: &str = "look_rest";

/// A page's look.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub enum Look {
    /// The straightened photo as taken.
    Original,
    /// Cleaned up, colour ink kept.
    #[default]
    Colour,
    /// Cleaned up, in shades of grey.
    Greyscale,
    /// Black ink on white paper only.
    BlackWhite,
    /// Like a flatbed scan in one step: no shadows, white paper, dark ink, real colours (#298).
    Auto,
    /// Auto's light steps, then an S-curve on brightness and stronger colour, for boards (#301).
    Whiteboard,
    Lighten,
    NeutralGrey,
    Invert,
    ShadowBalance,
    /// Multiscale paper illumination and locally conditioned colour and stroke response.
    ProScan,
    /// Classic local-paper colour response with fine-stroke sharpening.
    ColorBoost,
    /// Portable fast-device Color Boost response, fitted to its separate native route.
    FastColorBoost,
    /// Local paper and green-channel ink response from the document editor.
    Ink,
    /// Monochrome printing with a gradient mask and illumination correction.
    Eco,
    /// Color Boost with a light watermark taken off the page (#1043).
    RemoveWatermark,
}

impl Look {
    /// The engine look behind this one; `None` for the looks this crate makes itself.
    fn engine(self) -> Option<camera_clean::Look> {
        match self {
            Look::Original => Some(camera_clean::Look::Original),
            Look::Colour => Some(camera_clean::Look::Colour),
            Look::Greyscale => Some(camera_clean::Look::Greyscale),
            Look::BlackWhite
            | Look::Auto
            | Look::Whiteboard
            | Look::Lighten
            | Look::NeutralGrey
            | Look::Invert
            | Look::ShadowBalance
            | Look::ProScan
            | Look::FastColorBoost
            | Look::ColorBoost
            | Look::Ink
            | Look::Eco
            | Look::RemoveWatermark => None,
        }
    }
}

/// A page's pixels with its look: RGB8, one grey byte per pixel, or one bit per pixel.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Pixels {
    Rgb(Vec<u8>),
    Grey(Vec<u8>),
    Bilevel(Bitmap1),
}

/// What a look needs to know besides the pixels.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct LookParams {
    /// 0–100.
    pub strength: u8,
    /// Threads (only the looks of this crate use more than one; the bytes are the same for any
    /// number).
    pub threads: usize,
    /// The page's resolution, for the looks that measure in millimetres.
    pub dpi: f32,
    /// How much Auto sharpens print, 0–100 (#299); 0 for none.
    pub sharpen: u8,
    /// Whether Auto smooths the grain of a page that has a lot of it (#299).
    pub denoise: bool,
    /// Auto keeps the paper's own colour instead of whitening it (a document type's setting, #299).
    pub keep_paper: bool,
    /// A document type's change to Auto's tone curve: extra gamma, S-curve, colour factor (#299).
    pub shape: Shape,
    /// Auto draws a grainy page's paper white from a lower level (#466); false is the curve as
    /// it was (a testing choice).
    pub grain_white: bool,
    /// Auto sharpens the photographs it is given gently (#299); false sharpens them like print.
    pub photo_gentle: bool,
}

/// A page with its look, and what the look found out about the page on the way.
#[derive(Clone, Debug, PartialEq)]
pub struct Applied {
    pub pixels: Pixels,
    /// The page's grain in grey levels (Auto measures it, #299); `None` for the other looks.
    pub noise: Option<f32>,
    /// How much the page's paper varies after its light is divided out, and the level from which
    /// paper was drawn white (#466, `AutoOutput::paper_spread` and `white_point`); `None` for
    /// the other looks.
    pub paper_spread: Option<f32>,
    pub white_point: Option<f32>,
    /// (stage, milliseconds) of the look's parts (#446); only Clean scan and Whiteboard list any.
    pub stages: Vec<(&'static str, u32)>,
    /// Clean scan or Whiteboard took the page's light estimate from an earlier look (#446).
    pub light_reused: bool,
    /// ...and the page smoothed and sharpened before the curve as well.
    pub detail_reused: bool,
    /// What the automatic look's finger step did (#466); `None` when it did not run.
    pub fingers: Option<crate::defects::FingerFill>,
    /// What drawing the page's hand-made marks did (#495); `None` when it had none.
    pub markup: Option<crate::markup::Applied>,
    /// What giving the page's photographs their own tone curve did (#784); `None` when it was not
    /// asked for or the look is not Clean scan.
    pub photo_tone: Option<PhotoTone>,
}

/// What giving a page's photographs their own tone curve did (#784).
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct PhotoTone {
    /// The share of the page (of the photo mask's blocks) that took any of the gentler curve.
    pub share: f32,
    /// Groups of blocks the mask took for photographs that were left out because the finger step
    /// had filled them: a finger, not a photograph.
    pub fingers_left_out: u32,
    pub ms: u32,
}

/// Give `page` the `look` at `strength` (0–100), taking it to be at 300 dpi. `None` when the
/// page's buffer doesn't match its size.
pub fn apply(page: &Rgb, look: Look, strength: u8) -> Option<Pixels> {
    apply_with(
        page,
        look,
        &LookParams {
            strength,
            threads: 1,
            dpi: 300.0,
            sharpen: DEFAULT_SHARPEN,
            denoise: true,
            keep_paper: false,
            shape: Shape::default(),
            grain_white: true,
            photo_gentle: true,
        },
    )
}

/// Give `page` the `look`.
pub fn apply_with(page: &Rgb, look: Look, params: &LookParams) -> Option<Pixels> {
    apply_full(page, look, params).map(|applied| applied.pixels)
}

/// The Auto look's settings for `params`.
fn auto_params(params: &LookParams) -> AutoParams {
    let LookParams { strength, threads, dpi, sharpen, denoise, keep_paper, shape, grain_white, photo_gentle } = *params;
    let dpi = if dpi.is_finite() { dpi.clamp(1.0, 2400.0) as u16 } else { 300 };
    let paper = if keep_paper { PaperMode::Keep } else { PaperMode::White };
    AutoParams { strength, paper, threads, sharpen, denoise, dpi, shape, grain_white, photo_gentle }
}

/// Clean scan's own tone curve for the photographs on `page` (#784, [`crate::enhance::photo_tone`]):
/// `rgb` is the page in the Auto look made with `params`, `photos` and `prepared`; where
/// `weights` (one per block of `photos`) is over 0 it is mixed with the page at `strength`.
/// False, with `rgb` untouched, when there was nothing to do.
pub fn photo_tone(page: &Rgb, params: &LookParams, photos: &PhotoMask, weights: &[f32], strength: u8, prepared: &Prepared, rgb: &mut [u8]) -> bool {
    crate::enhance::photo_tone(page, &auto_params(params), photos, weights, strength, prepared, rgb)
}

/// Give `page` the `look`, and say what the look measured.
pub fn apply_full(page: &Rgb, look: Look, params: &LookParams) -> Option<Applied> {
    apply_with_photos(page, look, params, None)
}

/// [`apply_full`], with the photographs found on the page (#299): Auto sharpens them gently.
pub fn apply_with_photos(page: &Rgb, look: Look, params: &LookParams, photos: Option<&PhotoMask>) -> Option<Applied> {
    apply_prepared(page, look, params, photos, &Prepared::new())
}

/// [`apply_with_photos`], with what Clean scan and Whiteboard measure of `page` independently of
/// the strength and the paper kept in `prepared` for the next look of the same page (#446). The
/// pixels are the same as without it. `prepared` must only ever be used with this `page`.
pub fn apply_prepared(page: &Rgb, look: Look, params: &LookParams, photos: Option<&PhotoMask>, prepared: &Prepared) -> Option<Applied> {
    let LookParams { strength, threads, .. } = *params;
    let plain = |pixels| Applied {
        pixels,
        noise: None,
        paper_spread: None,
        white_point: None,
        stages: Vec::new(),
        light_reused: false,
        detail_reused: false,
        fingers: None,
        markup: None,
        photo_tone: None,
    };
    let Some(engine) = look.engine() else {
        return Some(match look {
            Look::Lighten
            | Look::NeutralGrey
            | Look::Invert
            | Look::ShadowBalance
            | Look::ProScan
            | Look::FastColorBoost
            | Look::ColorBoost
            | Look::Ink
            | Look::Eco
            | Look::RemoveWatermark => plain(Pixels::Rgb(crate::filters::apply(page, look, strength)?)),
            Look::BlackWhite => plain(Pixels::Bilevel(black_white(page, &BwParams { strength, dither_photos: true, dpi: params.dpi, threads })?)),
            _ => {
                let made = auto_prepared(page, &auto_params(params), photos, prepared)?;
                let mut rgb = made.rgb.data;
                let mut stages = made.stages;
                if look == Look::Whiteboard {
                    let clock = std::time::Instant::now();
                    whiteboard_tone(&mut rgb, WHITEBOARD_COLOUR_FACTOR);
                    stages.push((STAGE_WHITEBOARD, u32::try_from(clock.elapsed().as_millis()).unwrap_or(u32::MAX)));
                }
                Applied {
                    pixels: Pixels::Rgb(rgb),
                    noise: Some(made.noise),
                    paper_spread: Some(made.paper_spread),
                    white_point: Some(made.white_point),
                    stages,
                    light_reused: made.light_reused,
                    detail_reused: made.detail_reused,
                    fingers: None,
                    markup: None,
                    photo_tone: None,
                }
            }
        });
    };
    let pixels = match camera_clean::apply(&page.data, page.width, page.height, engine, strength.min(camera_clean::MAX_LEVEL))? {
        camera_clean::Pixels::Rgb(v) => Pixels::Rgb(v),
        camera_clean::Pixels::Grey(v) => Pixels::Grey(v),
    };
    Some(plain(pixels))
}
