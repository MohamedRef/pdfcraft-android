//! Scan (#287): one photo → one straightened, cleaned page image, through `pdfcraft-scan`.
//!
//! The functions only read and write inside the directory given to [`scan_set_root`] (the app's
//! cache directory): both paths are resolved (links followed) and checked against it.

use std::path::{Path, PathBuf};
use std::sync::RwLock;

use pdfcraft_scan::{
    CornerRule, PageBase,
};

use crate::MobileError;

/// A page's look.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanLook {
    Original,
    Colour,
    Greyscale,
    BlackWhite,
    /// Like a flatbed scan in one step (#298).
    Auto,
    /// Auto's light steps with an S-curve and stronger colour, for boards (#301).
    Whiteboard,
    Lighten,
    NeutralGrey,
    Invert,
    ShadowBalance,
    ProScan,
    ColorBoost,
    Eco,
    Ink,
    RemoveShadows,
}

/// The format a page image was written in.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanFormat {
    Jpeg,
    Png,
}

/// How long one stage of a page took.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ScanTiming {
    pub stage: String,
    pub ms: u32,
}

/// One photo to turn into a page.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScanPageRequest {
    /// The camera file.
    pub photo_path: String,
    /// 8 shares (0–1) of the upright photo: x1, y1 … x4, y4 (top-left, top-right,
    /// bottom-right, bottom-left).
    pub corners: Vec<f32>,
    pub look: ScanLook,
    /// 0–100.
    pub strength: u8,
    /// Where the page image is written; `.jpg` or `.png` is added.
    pub output_path: String,
    /// The camera's focal length as a 35 mm equivalent, in millimetres, when the caller knows it
    /// (the in-app camera will). `None`: the photo's own EXIF block is used, else the corners.
    #[uniffi(default = None)]
    pub focal_35mm: Option<f32>,
    /// Match the page to standard paper sizes (A4, Letter, …) when its shape is within 3 %.
    #[uniffi(default = true)]
    pub snap_paper: bool,
    /// With `snap_paper`: the paper most of the scan's other pages were matched to (#759). A page
    /// within 10 % of its shape takes it. `None` for none.
    #[uniffi(default = None)]
    pub paper_hint: Option<ScanPaper>,
    /// With `snap_paper`: whether the page may be matched to ID card (#759). Off for an outline
    /// the detector was not sure of, which so easily has a card's shape.
    #[uniffi(default = true)]
    pub card_paper: bool,
    /// Flatten a curled, sagging or folded page with the flattening network (#302) instead of
    /// the perspective warp. Off unless asked for; see [`scan_can_flatten`].
    #[uniffi(default = false)]
    pub flatten: bool,
    /// With `flatten`: make the page straightened by its corners as well, and keep the flattened
    /// page only when its lines of text are at least 10 % straighter (#302's automatic mode).
    #[uniffi(default = false)]
    pub flatten_check: bool,
    /// When a flattened page is kept: trim a thin strip of background left along its edges (2 %
    /// of a side at most) and draw the page again without it, at the same size (#302).
    #[uniffi(default = false)]
    pub flatten_trim: bool,
    /// The flattening guard keeps a flattened page only when at least this many lines of text
    /// were followed on both pages (#302); 0 for no floor.
    #[uniffi(default = 8)]
    pub flatten_min_lines: u8,
    /// With `flatten`: when the network is not installed or its page was not kept, fit a
    /// curled-page model to the page's lines of text and keep that page when it is at least 10 %
    /// straighter (#303, part B).
    #[uniffi(default = false)]
    pub line_flatten: bool,
    /// Take the page's proportions from the lengths of its sides alone, as before #293. A testing
    /// choice (#288).
    #[uniffi(default = false)]
    pub side_proportions: bool,
    /// Turn the page the right way up when the orientation classifier is sure which way that is
    /// (#339). A whole photo in the Original look is never turned.
    #[uniffi(default = true)]
    pub upright: bool,
    /// The person's own quarter turns clockwise (the Rotate button, #339), added to the
    /// classifier's turn. A press of Rotate switches `upright` off for that page and puts its
    /// whole turn here.
    #[uniffi(default = 0)]
    pub turns: u8,
    /// How much the Auto look sharpens print, 0–100; 0 for none (#299).
    #[uniffi(default = 30)]
    pub sharpen: u8,
    /// Whether the Auto look smooths the grain of a page that has a lot of it (#299).
    #[uniffi(default = true)]
    pub denoise: bool,
    /// Whether the Auto look draws a grainy page's paper white from a lower level (a photo taken
    /// in dim light, #466); false is the curve as it was (a testing choice).
    #[uniffi(default = true)]
    pub grain_white: bool,
    /// How the Auto look picks its settings by the kind of document (#299): "off" (the look's own
    /// strength and `sharpen`, as before), "auto" (worked out from the page), or the word of the
    /// kind the person chose ("receipt", "id_card", …). Anything else is "off".
    #[uniffi(default = "off")]
    pub preset: String,
    /// How many sides of the page its edge detection found curved (0–4), a book page's sign (#299).
    #[uniffi(default = 0)]
    pub curved_sides: u8,
    /// Two opposite sides of the page were found curved (#442).
    #[uniffi(default = false)]
    pub curved_opposite: bool,
    /// The page is one half of a spread cut in book mode (#303, #442).
    #[uniffi(default = false)]
    pub book_mode: bool,
    /// A book page needs more than one curved side: the gutter, two opposite curved sides, or a
    /// curved side in book mode; one curved side only suggests flattening (#442). False is the
    /// first rule (#299, any curved side), a testing choice.
    #[uniffi(default = true)]
    pub strict_book: bool,
    /// A dark band down one long side counts as a book's gutter only when it runs the whole
    /// length, stays narrow and fades inward (#427); false is the first rule (#299, a testing choice).
    #[uniffi(default = true)]
    pub strict_gutter: bool,
    /// A block of the page counts as a photograph only where little paper shows, so barcodes,
    /// stamps and soft print are not photographs (#427); false is the first rule (#299, a testing choice).
    #[uniffi(default = true)]
    pub strict_photo: bool,
    /// The strength was set by hand (a testing option): a document type does not change it.
    #[uniffi(default = false)]
    pub fixed_strength: bool,
    /// A document type also changes Clean scan's tone curve: a receipt's extra gamma, a
    /// whiteboard's S-curve and colour (#299).
    #[uniffi(default = false)]
    pub kind_tone: bool,
    /// Sharpen the photographs found on the page as gently as the look's own objects (#299).
    #[uniffi(default = false)]
    pub photo_sharpen: bool,
    /// The paper's colour in Auto and Whiteboard, as the person chose it (#301): "white", "keep"
    /// (the paper's own colour), or "auto" (the document type decides; white unless it keeps it).
    /// Anything else is "auto".
    #[uniffi(default = "auto")]
    pub paper: String,
    /// Clean scan and Whiteboard keep the page's light estimate, grain and sharpened page with the
    /// straightened preview page, so the next strength or paper choice costs the tone curve alone
    /// (#446). The pixels are the same either way; false measures them again for every look, as
    /// before (a testing choice).
    #[uniffi(default = true)]
    pub reuse_look: bool,
    /// The automatic look removes fingers at the page's edge (#466): after Clean scan at strength
    /// 40 or more, fingers found on the look's own output are papered over. False leaves the page
    /// as the look made it (a testing choice).
    #[uniffi(default = false)]
    pub remove_fingers: bool,
    /// Marks made by hand on the page (#495): eraser, pen and highlighter strokes and text boxes,
    /// drawn after the look and the finger step. `None` for none.
    #[uniffi(default = None)]
    pub markup: Option<ScanMarkup>,
    /// The size choice at Save (#505): "best", "balanced", "small" or "smallest"; anything else is
    /// "best". Read only with `auto_encode`.
    #[uniffi(default = "best")]
    pub size: String,
    /// Store the page as its content asks at that size (#505); false stores every page as before
    /// (JPEG quality 92 at full size, 1 bit for Black and white), whatever `size` says.
    #[uniffi(default = false)]
    pub auto_encode: bool,
    /// With `flatten`: the page saved at full size takes its preview's flattening decision (the
    /// grid it was flattened by, or straightened by its corners) instead of running the network,
    /// its check and the text lines again (#549). False decides afresh, as before.
    #[uniffi(default = false)]
    pub flatten_reuse: bool,
    /// With `flatten_reuse`: the flattening decision of every page made in this scan is kept, not
    /// only those of the last four previews, and a memory trim does not drop them, so a page made
    /// again after its look changed is not flattened again (#549). False: the previews' only, as before.
    #[uniffi(default = false)]
    pub flatten_keep_all: bool,
    /// With `flatten_check` (the automatic mode): a page whose four sides were found straight
    /// (`curved_sides` 0) and whose lines of text are already straight is left straightened by its
    /// corners without the network, its check or the text lines (#549). False flattens it as before.
    #[uniffi(default = false)]
    pub skip_flat: bool,
    /// Clean scan gives the photographs found on a page of print the Photo document type's
    /// strength inside them, so their shadows and highlights are kept while the print around them
    /// is cleaned as before (#784). Needs a document type (`preset` not "off"). False: one curve
    /// for the whole page, as before.
    #[uniffi(default = false)]
    pub photo_tone: bool,
    /// With `flatten_check` (the automatic mode): the page straightened by its corners is measured
    /// before the flattening network runs, and when that measure alone says the check could keep
    /// no flattened page (not measured, already straight, or too few lines of text), the network,
    /// its check and the text lines are not run (#785). The page is the same either way. False
    /// runs them and throws their page away, as before.
    #[uniffi(default = false)]
    pub flatten_foresee: bool,
    #[uniffi(default = None)]
    pub document_adjustments: Option<crate::scan_editor::DocumentAdjustments>,
}

/// How a page was stored (#505). Short words and numbers only: it goes into the log as it is.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanEncoding {
    /// "best", "balanced", "small" or "smallest".
    pub size_choice: String,
    /// The automatic encoding was on; false: stored as before #505.
    pub auto: bool,
    /// "jpeg_rgb", "jpeg_grey" or "bilevel_g4".
    pub encoding: String,
    /// The stored page's pixels and resolution.
    pub width: u32,
    pub height: u32,
    pub dpi: u32,
    /// JPEG quality; 0 for a 1-bit page.
    pub quality: u8,
    pub half_chroma: bool,
    /// The bytes the page takes in the PDF.
    pub bytes: u64,
    /// Why, as short words joined by "+".
    pub why: String,
}

impl From<&pdfcraft_scan::size::Encoded> for ScanEncoding {
    fn from(e: &pdfcraft_scan::size::Encoded) -> Self {
        ScanEncoding {
            size_choice: e.choice.id().into(),
            auto: e.auto,
            encoding: e.encoding.id().into(),
            width: e.width,
            height: e.height,
            dpi: u32::from(e.dpi),
            quality: e.quality,
            half_chroma: e.half_chroma,
            bytes: e.bytes,
            why: e.why.clone(),
        }
    }
}

/// Marks made by hand on a page (#495), in the page's own terms: points as shares of the page as
/// it was shown when they were made, widths and text sizes as shares of its longer side.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanMarkup {
    /// The page's quarter turns clockwise in all (the preview's `turns`) when the marks were made:
    /// they turn with the page from there.
    pub turns: u8,
    /// In the order they were drawn.
    pub strokes: Vec<ScanStroke>,
    /// Drawn over the strokes.
    pub texts: Vec<ScanTextMark>,
}

/// One stroke (#495).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanStroke {
    /// "erase", "erase_colour", "erase_edge", "erase_patch" (#506), "pen", "highlighter" or "smudge" (#859); anything else is left out.
    pub tool: String,
    /// 0xRRGGBB (not used by the eraser's paper and edge fills).
    pub colour: u32,
    /// The full width, as a share of the page's longer side.
    pub width: f32,
    /// x, y, pressure, x, y, pressure …: shares of the page's width and height, pressure 0–1.
    pub points: Vec<f32>,
}

/// A text box (#495): the app draws the text into `mask`, one byte of coverage per pixel.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanTextMark {
    /// The box's centre, as shares of the page's width and height.
    pub x: f32,
    pub y: f32,
    /// The box's size, as shares of the page's longer side.
    pub width: f32,
    pub height: f32,
    /// 0xRRGGBB.
    pub colour: u32,
    pub mask_width: u32,
    pub mask_height: u32,
    pub mask: Vec<u8>,
}

/// What drawing a page's marks did (#495).
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct ScanMarkupApplied {
    pub pen: u32,
    pub highlighter: u32,
    /// Eraser strokes, whatever their fill.
    pub erase: u32,
    /// Of those, the ones that painted a picked colour (#503).
    pub erase_colour: u32,
    /// Of those, the ones that carried the colours at their edge inward (#503).
    pub erase_edge: u32,
    /// Of those, the ones that continued lines and texture patch by patch (#506).
    pub erase_patch: u32,
    pub text: u32,
    /// Marks left out: a highlighter on a black-and-white page, or a broken text mask.
    pub skipped: u32,
    /// The share of the page the eraser painted, 0–1.
    pub erased_share: f32,
    pub ms: u32,
}

impl From<pdfcraft_scan::markup::Applied> for ScanMarkupApplied {
    fn from(a: pdfcraft_scan::markup::Applied) -> Self {
        ScanMarkupApplied {
            pen: a.pen,
            highlighter: a.highlighter,
            erase: a.erase,
            erase_colour: a.erase_colour,
            erase_edge: a.erase_edge,
            erase_patch: a.erase_patch,
            text: a.text,
            skipped: a.skipped,
            erased_share: a.erased_share,
            ms: a.ms,
        }
    }
}

fn rgb_of(colour: u32) -> [u8; 3] {
    [(colour >> 16) as u8, (colour >> 8) as u8, colour as u8]
}

/// The scan crate's marks for `markup`: strokes of an unknown tool are left out.
pub(crate) fn markup_of(markup: &ScanMarkup) -> pdfcraft_scan::markup::Markup {
    use pdfcraft_scan::markup::{Markup, Stroke, Text, Tool};
    Markup {
        turns: markup.turns % 4,
        strokes: markup
            .strokes
            .iter()
            .filter_map(|s| {
                let tool = match s.tool.as_str() {
                    "erase" => Tool::Erase,
                    "erase_colour" => Tool::EraseColour,
                    "erase_edge" => Tool::EraseEdge,
                    "erase_patch" => Tool::ErasePatch,
                    "pen" => Tool::Pen,
                    "highlighter" => Tool::Highlighter,
                    "smudge" => Tool::Smudge,
                    _ => return None,
                };
                let points = s.points.chunks_exact(3).map(|p| [p[0], p[1], p[2]]).collect();
                Some(Stroke { tool, colour: rgb_of(s.colour), width: s.width, points })
            })
            .collect(),
        texts: markup
            .texts
            .iter()
            .map(|t| Text {
                centre: [t.x, t.y],
                size: [t.width, t.height],
                colour: rgb_of(t.colour),
                mask_width: t.mask_width,
                mask_height: t.mask_height,
                mask: t.mask.clone(),
            })
            .collect(),
    }
}

/// What the automatic look's finger step did to a page (#466).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct ScanFingers {
    /// Fingers found at the page's edge.
    pub found: u32,
    /// Of those, the ones that hid print: only a new photo brings that print back.
    pub over_print: u32,
    /// Fingers papered over.
    pub filled: u32,
    pub ms: u32,
}

/// What giving a page's photographs their own tone curve did (#784).
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct ScanPhotoTone {
    /// The share of the page that took any of the gentler curve, 0–1 (0: the page has no
    /// photograph, or its own strength is no stronger than a photograph's).
    pub share: f32,
    /// Groups of blocks read as photographs and left out because the finger step had filled them.
    pub fingers_left_out: u32,
    pub ms: u32,
}

impl From<pdfcraft_scan::look::PhotoTone> for ScanPhotoTone {
    fn from(t: pdfcraft_scan::look::PhotoTone) -> Self {
        ScanPhotoTone { share: t.share, fingers_left_out: t.fingers_left_out, ms: t.ms }
    }
}

impl From<pdfcraft_scan::defects::FingerFill> for ScanFingers {
    fn from(f: pdfcraft_scan::defects::FingerFill) -> Self {
        ScanFingers { found: f.found, over_print: f.over_print, filled: f.filled, ms: f.ms }
    }
}

/// The kind of document the Auto look took a page for, its settings, and what the page measured
/// as (#299). Numbers and short words only: it goes into the diagnostics log as it is.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanPageKind {
    /// "photo", "id_card", "receipt", "whiteboard", "book_page", "coloured_form", "photo_rich" or "document".
    pub preset: String,
    /// The person chose it; false when it was worked out from the page.
    pub chosen: bool,
    pub strength: u8,
    pub sharpen: u8,
    pub keep_paper: bool,
    pub suggest_flatten: bool,
    pub suggest_greyscale: bool,
    /// Longer side over shorter.
    pub ratio: f32,
    pub ink_share: f32,
    pub colour_ink_share: f32,
    /// Share of the page the photo rule in force takes for photographs.
    pub photo_share: f32,
    /// What the first photo rule (#299) says, whichever rule is in force (#427): it also counts
    /// barcodes, stamps and soft print.
    pub photo_loose: f32,
    /// Median stroke width in millimetres; -1 when there is no ink.
    pub stroke_mm: f32,
    /// Share of near-white pixels before the light is evened (not glare: white paper reaches it, #427).
    pub bright_share: f32,
    /// The gutter rule in force said this page has a gutter's dark band.
    pub gutter_band: bool,
    /// What the first gutter rule (#299) says, whichever rule is in force (#427).
    pub gutter_loose: bool,
    /// Share of the darker long side's length along which its strip is dark (0–1, #427).
    pub gutter_cover: f32,
    /// How many sides the edge detection found curved, and whether two of them are opposite (#442).
    pub curved_sides: u8,
    pub curved_opposite: bool,
    /// The page came from book mode (#442).
    pub book_mode: bool,
    /// What the first book page rule (#299: any curved side, or the gutter in force) says,
    /// whichever rule is in force (#442).
    pub book_loose: bool,
    pub whole_photo: bool,
    /// The kind's change to the tone curve (#299): added gamma, the S-curve, the colour factor.
    /// Used only when the request's `kind_tone` asked for it.
    pub extra_gamma: f32,
    pub s_curve: bool,
    pub colour_factor: f32,
}

/// The standard paper a page was matched to.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanPaper {
    A4,
    A5,
    Letter,
    Legal,
    IdCard,
    Square,
    /// No standard size.
    Custom,
}

/// How a page's proportions were worked out (#293).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanAspectSource {
    /// From the corners and the camera's focal length.
    KnownFocal,
    /// From the corners alone.
    EstimatedFocal,
    /// From the corners and a typical phone camera's focal length (the corners say little about
    /// it: the page is tilted one way only, or hardly at all).
    TypicalFocal,
    /// From the lengths of the sides (corners no rectangle gives).
    SideLengths,
}

/// The page written.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScanPageResult {
    pub path: String,
    pub width: u32,
    pub height: u32,
    pub format: ScanFormat,
    /// The resolution written into the file: the paper's real size for a standard paper, else
    /// the long side taken as 297 mm.
    pub dpi: f32,
    pub paper: ScanPaper,
    pub aspect_source: ScanAspectSource,
    /// The camera's focal length and the one the corners imply disagree.
    pub focal_mismatch: bool,
    /// The page was flattened by the network.
    pub flattened: bool,
    /// How far from flat the network found the page, as a share of its diagonal (0 when it was
    /// not asked).
    pub bend: f32,
    /// How the flattened and the straightened page compared, when that was asked (#302).
    pub flatten_check: Option<ScanFlattenCheck>,
    /// The strips of background trimmed from a flattened page's edges (#302); `None` when no trim
    /// was looked for.
    pub trim: Option<ScanTrim>,
    /// What the text-line fallback did, when it ran (#303, part B).
    pub line_flatten: Option<ScanLineFlatten>,
    /// The flattening was the preview's decision, taken over instead of made again (#549).
    pub flatten_reused: bool,
    /// The page was found flat already and not flattened (#549).
    pub flatten_skipped_flat: bool,
    /// No flattened page could have been kept, known before the network ran, so it did not (#785).
    pub flatten_foreseen: bool,
    /// The quarter turns clockwise the page was given to stand upright (#339): 0 when it was not
    /// asked, already upright, or the classifier was not sure.
    pub quarter_turns: u8,
    /// What the orientation classifier made of the page; `None` when it was not asked or its
    /// model file is not installed.
    pub orientation: Option<ScanOrientation>,
    /// The quarter turns clockwise the page was given in all: the classifier's and the person's
    /// together, 0–3 (#339).
    pub turns: u8,
    /// The page's grain as the Auto look measured it (#299): the standard deviation of its noise
    /// on blank paper, in grey levels of 255. `None` for the other looks.
    pub noise: Option<f32>,
    /// How much the page's paper varies after its light is divided out, as a share of the
    /// paper's own brightness (#466): about 0.005 to 0.02 on a clean page, several times that on
    /// a photo taken in dim light. `None` for the other looks.
    pub paper_spread: Option<f32>,
    /// The level, 0–1 of the page over its paper, from which paper was drawn white (#466): the
    /// strength's own white point, or lower on a grainy page. `None` for the other looks.
    pub white_point: Option<f32>,
    /// The kind of document the Auto look took the page for (#299); `None` for the other looks or
    /// with document types off.
    pub kind: Option<ScanPageKind>,
    /// What the finger step did (#466); `None` when it did not run.
    pub fingers: Option<ScanFingers>,
    /// What drawing the page's hand-made marks did (#495); `None` when it had none.
    pub markup: Option<ScanMarkupApplied>,
    /// How the page was stored (#505); `None` for a camera file kept as it was.
    #[uniffi(default = None)]
    pub encoding: Option<ScanEncoding>,
    pub timings: Vec<ScanTiming>,
    /// What giving the page's photographs their own tone curve did (#784); `None` when it was not
    /// asked for or the look is not Clean scan.
    #[uniffi(default = None)]
    pub photo_tone: Option<ScanPhotoTone>,
}

/// What the orientation classifier made of a page (#339).
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct ScanOrientation {
    /// The quarter turns clockwise that would put the page upright (0–3), acted on or not.
    pub quarter_turns: u8,
    /// The share of the vote that answer got (0–1; clean print gives about 0.85).
    pub confidence: f32,
    /// The share of the tiles looked at that gave that answer themselves.
    pub agreement: f32,
    /// How many tiles of the page were looked at (0 for an empty page).
    pub tiles: u8,
    /// Sure enough to act on.
    pub sure: bool,
}

/// What found a page in a photo (#290).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanQuadSource {
    /// The detector network.
    Model,
    /// The line detector (the network's model file is not installed).
    Lines,
    /// Nothing convincing was found.
    None,
    /// Model-free still-image colour and line detector.
    ColourLines,
    /// The optional still-image page-border model.
    PageBorder,
}

/// What the order of the network's turned looks went by (#785).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanLooksBy {
    /// The fixed order: not asked otherwise, no turned look was needed, or nothing said how the page lies.
    Fixed,
    /// The outline given with the photo: the one the camera showed when it was taken.
    Outline,
    /// The unturned look's own corners.
    FirstLook,
}

/// Which places of the network's corner maps a page is made of (the sheet check).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanCornerPick {
    /// No page from the network: nothing found, or the line detector's page.
    None,
    /// Each corner's surest place, as the network was always read.
    First,
    /// A less sure place for at least one corner: the surest four were corners of different sheets.
    Other,
}

/// What the second look did (#290).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanSecondLook {
    /// Not asked: the option off, another detector named, the closer look off, or the network sure
    /// enough or with three or more sides on edges.
    NotAsked,
    /// The line detector was asked, and the network's answer kept.
    Kept,
    /// The line detector's page was taken.
    Taken,
    /// The line detector's page had enough sides on edges, but its shape is no one sheet of paper's
    /// (the sheet check): the network's answer was kept.
    Refused,
}

/// The one directory scan functions read from and write to.
pub(crate) static SCAN_ROOT: RwLock<Option<PathBuf>> = RwLock::new(None);

/// Set the directory scan functions may use (the app's cache directory). Ignored unless it is an
/// existing absolute directory.
#[uniffi::export]
pub fn scan_set_root(root: String) {
    let path = Path::new(&root);
    if !path.is_absolute() {
        return;
    }
    if let Ok(canonical) = path.canonicalize()
        && canonical.is_dir()
    {
        *SCAN_ROOT.write().unwrap_or_else(std::sync::PoisonError::into_inner) = Some(canonical);
    }
}

/// One size choice for a page, as the Save sheet shows it (#505).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanSizeOption {
    /// "best", "balanced", "small" or "smallest".
    pub size: String,
    pub encoding: ScanEncoding,
    /// The page as it would be stored, to be shown as it will be saved.
    pub path: String,
}

/// The page in one camera analysis frame (#295).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanLiveQuad {
    /// x1, y1 … x4, y4 as shares (0–1) of the upright frame: top-left, top-right, bottom-right,
    /// bottom-left. The whole frame when nothing was found.
    pub points: Vec<f32>,
    /// 0–1, how sure the detector was.
    pub confidence: f32,
    /// The frame's mean brightness (BT.601 luma), 0–255.
    pub mean_luma: f32,
    pub found: bool,
    /// A corner lies within 1.5 % of the frame's edge (only when something was found).
    pub cut_off: bool,
    /// How long the call took, in milliseconds.
    pub ms: u32,
    /// The sheet check refused the network's four surest corners in this frame: no one sheet of
    /// paper has that shape.
    pub shape_refused: bool,
}

/// Find the page in one camera analysis frame, for the outline in the viewfinder (#295).
/// `rgba` holds `width × height` RGBA pixels, rows packed (`width × 4` bytes each);
/// `rotation_degrees` is the clockwise turn that makes the frame upright (CameraX's
/// `imageInfo.rotationDegrees`: 0, 90, 180 or 270), and the corners come back in shares of the
/// upright frame. The detector network looks once and the sides are refined lightly on the frame
/// itself; when the network finds nothing, `found` is false (the line detector is asked only when
/// the model file is not installed). A frame of no pixels, over 2 MP, with too few bytes or
/// another turn is refused.
#[uniffi::export]
pub fn scan_detect_frame(rgba: Vec<u8>, width: u32, height: u32, rotation_degrees: u32) -> Result<ScanLiveQuad, MobileError> {
    scan_detect_frame_at(rgba, width, height, rotation_degrees, 0)
}

/// [`scan_detect_frame`] with the upright frame shown to the network turned by `look_degrees`
/// (#295): 0, or one of the still search's turns (±30, ±60, ±90), so the app can try another turn
/// on each frame while nothing is found and a page lying at a slant still gets an outline. Any
/// other turn is refused.
fn scan_detect_frame_at(rgba: Vec<u8>, width: u32, height: u32, rotation_degrees: u32, look_degrees: i16) -> Result<ScanLiveQuad, MobileError> {
    scan_detect_frame_by(rgba, width, height, rotation_degrees, look_degrees, true)
}

/// [`scan_detect_frame_at`] with the sheet check on or off (see [`ScanFindOptions::sheet_check`]):
/// on, four corners that cannot be one sheet of paper give no outline for this frame; off, each
/// corner's surest place is drawn whatever shape the four make, as before.
fn scan_detect_frame_by(
    rgba: Vec<u8>,
    width: u32,
    height: u32,
    rotation_degrees: u32,
    look_degrees: i16,
    sheet_check: bool,
) -> Result<ScanLiveQuad, MobileError> {
    let clock = std::time::Instant::now();
    let rule = if sheet_check { CornerRule::Sheet } else { CornerRule::Surest };
    let found = pdfcraft_scan::detect_frame_by(&rgba, width, height, rotation_degrees, look_degrees, rule)
        .map_err(|e| MobileError::Command(e.to_string()))?;
    Ok(ScanLiveQuad {
        points: found.points.to_vec(),
        confidence: found.confidence,
        mean_luma: found.mean_luma,
        found: found.found,
        cut_off: found.cut_off,
        ms: u32::try_from(clock.elapsed().as_millis()).unwrap_or(u32::MAX),
        shape_refused: found.shape_refused,
    })
}

/// Which detector finds the page (#288). The scanner's own choice is `Auto`; the others are for
/// testing, so a page found badly can be pinned on the detector that found it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ScanFinder {
    /// The network when its model file is there, else the line detector.
    Auto,
    /// The network alone (#290).
    Network,
    /// The line detector alone, as before the network.
    Lines,
    /// Nothing is looked for: the page is the whole photo.
    Off,
    /// Model-free still-image colour and line detector.
    ColourLines,
    /// The optional page-border model, with the bundled automatic detector as fallback.
    PageBorder,
}

/// How a photo is searched for its page (#288). `ScanFindOptions::default()` is what
/// [`scan_find_document`] does.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct ScanFindOptions {
    pub finder: ScanFinder,
    /// Move the corners found onto the paper's edges at full size (#291).
    pub refine: bool,
    /// The second look (#290): with `Auto` and the closer look on, the line detector is asked too
    /// when the network found nothing, or an unsure page with at most two sides on edges of the
    /// photo, and its page is taken when enough of its sides lie on edges.
    #[uniffi(default = false)]
    pub second_look: bool,
    /// The sheet check: four corners of the network that cannot be one sheet of paper (corners of
    /// different sheets of a pile) are refused, each corner's next surest places are tried, then
    /// the turned looks, and then nothing is found. Off: each corner's surest place whatever shape
    /// the four make, as before.
    #[uniffi(default = true)]
    pub sheet_check: bool,
    /// When the unturned look is not sure, the network's turned looks are made in the order of
    /// how upright each would show the page, going by the outline given with the photo
    /// ([`scan_find_document_near`]) or else by the unturned look's own corners (#785). The same
    /// looks and the same rules: a search with no sure look has the same answer, and one that ends
    /// on a sure look ends on the first sure look of this order. Off: always the same order, as
    /// before.
    #[uniffi(default = false)]
    pub order_looks: bool,
}

impl Default for ScanFindOptions {
    fn default() -> Self {
        ScanFindOptions { finder: ScanFinder::Auto, refine: true, second_look: false, sheet_check: true, order_looks: false }
    }
}

/// The strips of background trimmed from a flattened page's four edges (#302), each as a share of
/// the page's size across that side (0–0.02), before any turn upright.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct ScanTrim {
    pub left: f32,
    pub top: f32,
    pub right: f32,
    pub bottom: f32,
}

impl ScanTrim {

    /// Whether anything was trimmed.
    pub fn any(&self) -> bool {
        self.left > 0.0 || self.top > 0.0 || self.right > 0.0 || self.bottom > 0.0
    }
}

/// How the flattened page and the page straightened by its corners compared (#302).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanFlattenCheck {
    /// The flattened page was kept.
    pub kept: bool,
    /// Why, as a short word: `straighter`, `notbetter`, `unmeasured`, `straight`, `fewlines` or `muchbetter` (#302).
    pub why: String,
    /// How far the lines of text are from straight and level, in pixels of the page, on each;
    /// `None` when too few lines could be followed.
    pub straightened_px: Option<f32>,
    pub flattened_px: Option<f32>,
    /// The lines of text followed on each.
    pub straightened_lines: u32,
    pub flattened_lines: u32,
}

impl From<pdfcraft_scan::page::FlattenCheck> for ScanFlattenCheck {
    fn from(c: pdfcraft_scan::page::FlattenCheck) -> Self {
        ScanFlattenCheck {
            kept: c.kept,
            why: c.why.into(),
            straightened_px: c.straightened.map(|m| m.px as f32),
            flattened_px: c.flattened.map(|m| m.px as f32),
            straightened_lines: c.straightened.map_or(0, |m| m.lines),
            flattened_lines: c.flattened.map_or(0, |m| m.lines),
        }
    }
}

/// What the text-line fallback did with a page (#303, part B).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanLineFlatten {
    /// Why no surface was fitted (`few_lines`, `no_fit`, `folds`); `None` when one was.
    pub gave_up: Option<String>,
    /// Lines of text and points on them that the fit used (0 when it gave up before fitting).
    pub lines: u32,
    pub points: u32,
    /// The fitted surface's slopes at the page's left and right ends.
    pub alpha: f32,
    pub beta: f32,
    /// Root mean square distance of the points from the model before and after the fit, in
    /// pixels of the page.
    pub rms_before: f32,
    pub rms_after: f32,
    /// Fitting steps taken.
    pub steps: u32,
    /// The guard's comparison with the page straightened by its corners; `kept` says which one
    /// the page is.
    pub check: Option<ScanFlattenCheck>,
}

impl From<&pdfcraft_scan::page::LineFlatten> for ScanLineFlatten {
    fn from(l: &pdfcraft_scan::page::LineFlatten) -> Self {
        let fit = l.fit.as_ref();
        ScanLineFlatten {
            gave_up: l.gave_up.map(Into::into),
            lines: fit.map_or(0, |f| f.lines),
            points: fit.map_or(0, |f| f.points),
            alpha: fit.map_or(0.0, |f| f.alpha as f32),
            beta: fit.map_or(0.0, |f| f.beta as f32),
            rms_before: fit.map_or(0.0, |f| f.rms_before as f32),
            rms_after: fit.map_or(0.0, |f| f.rms_after as f32),
            steps: fit.map_or(0, |f| f.steps),
            check: l.check.map(Into::into),
        }
    }
}

/// A page as it will be saved, small enough to show (#301).
#[derive(Debug, Clone, uniffi::Record)]
pub struct ScanPreview {
    pub width: u32,
    pub height: u32,
    /// `width` × `height` pixels, four bytes each: red, green, blue and 255.
    pub rgba: Vec<u8>,
    /// The quarter turns clockwise the page was given to stand upright (#339).
    pub quarter_turns: u8,
    /// What the orientation classifier made of the page (#339); `None` when it was not asked or
    /// its model file is not installed.
    pub orientation: Option<ScanOrientation>,
    /// The classifier's turn and the person's together, 0–3 (#339).
    pub turns: u8,
    /// The page was flattened by the network (#302).
    pub flattened: bool,
    /// The paper the page was matched to (#759): the app works out a scan's own paper from these.
    pub paper: ScanPaper,
    /// The kind of document the Auto look took the page for (#299).
    pub kind: Option<ScanPageKind>,
    /// What the finger step did (#466); `None` when it did not run.
    pub fingers: Option<ScanFingers>,
    /// What drawing the page's hand-made marks did (#495); `None` when it had none.
    pub markup: Option<ScanMarkupApplied>,
    /// How the flattened and the straightened page compared, when that was asked (#302).
    pub flatten_check: Option<ScanFlattenCheck>,
    /// The border trimmed from a flattened page (#302), when one was looked for.
    pub trim: Option<ScanTrim>,
    /// What the text-line fallback did, when it ran (#303, part B).
    pub line_flatten: Option<ScanLineFlatten>,
    /// The page was found flat already and not flattened (#549).
    pub flatten_skipped_flat: bool,
    /// No flattened page could have been kept, known before the network ran, so it did not (#785).
    pub flatten_foreseen: bool,
    /// The straightened page was still at hand from an earlier preview: only its look was made.
    pub reused: bool,
    /// Clean scan or Whiteboard found the page's light estimate kept from an earlier look of the
    /// same straightened page (#446): only the tone curve (and the sharpening, if that changed)
    /// was made. False for the other looks.
    pub light_reused: bool,
    /// `scan_preview_base` and its parts when the page was straightened, then
    /// `scan_preview_look` and, for Clean scan and Whiteboard, the parts of the look that ran
    /// (#446): `scan_preview_look_light`, `_noise`, `_denoise`, `_sharpen`, `_tone`.
    pub timings: Vec<ScanTiming>,
    /// What giving the page's photographs their own tone curve did (#784); `None` when it was not
    /// asked for or the look is not Clean scan.
    #[uniffi(default = None)]
    pub photo_tone: Option<ScanPhotoTone>,
}

/// What a straightened preview page depends on: the photo as it is on disk, the corners, and
/// everything that changes the page before its look. The look and its strength are not part of it.
#[derive(Clone, Debug, PartialEq)]
struct PreviewKey {
    photo: PathBuf,
    bytes: u64,
    modified: Option<std::time::SystemTime>,
    corners: [u32; 8],
    focal: Option<u32>,
    snap_paper: bool,
    /// The scan's own paper and the card rule (#759) change the page's shape.
    paper_hint: Option<ScanPaper>,
    card_paper: bool,
    side_proportions: bool,
    flatten: bool,
    flatten_check: bool,
    flatten_trim: bool,
    flatten_min_lines: u8,
    line_flatten: bool,
    /// A flat page left unflattened (#549) depends on its sides found straight.
    skip_flat: bool,
    /// Flattening that could not be kept is not run (#785): the decision's record differs.
    flatten_foresee: bool,
    curved_sides: u8,
    upright: bool,
    turns: u8,
    max_side: u32,
}

impl PreviewKey {
}

/// The straightened pages of the last few previews, newest last. A page 1280 pixels long is
/// under 5 MB, so four of them are under 20 MB.
static PREVIEWS: std::sync::Mutex<Vec<(PreviewKey, std::sync::Arc<PageBase>)>> = std::sync::Mutex::new(Vec::new());
/// Tests that empty the preview store (directly or through `release_memory`) hold this, so the
/// test that counts what the store keeps never sees it emptied by another test running beside it.
#[cfg(test)]
pub(crate) static PREVIEWS_TEST_LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());

/// Forget the straightened preview pages only (memory is short): the flattening decisions are
/// small and stay for the rest of the scan (#549).
pub(crate) fn release_preview_pages() {
    PREVIEWS.lock().unwrap_or_else(std::sync::PoisonError::into_inner).clear();
}

/// A preview the caller no longer wants (#301): set once, and the preview it was given to stops
/// at the next stage instead of finishing. Checked before decoding, after the straightened page
/// is made (which is still kept for the next preview) and before and after the look; a stage
/// already running finishes first.
#[derive(Debug, Default, uniffi::Object)]
pub struct ScanCancel {
    cancelled: std::sync::atomic::AtomicBool,
}

#[uniffi::export]
impl ScanCancel {
    #[uniffi::constructor]
    pub fn new() -> std::sync::Arc<Self> {
        std::sync::Arc::new(ScanCancel::default())
    }

    /// Stop the preview at its next stage.
    pub fn cancel(&self) {
        self.cancelled.store(true, std::sync::atomic::Ordering::SeqCst);
    }

    pub fn is_cancelled(&self) -> bool {
        self.cancelled.load(std::sync::atomic::Ordering::SeqCst)
    }
}

/// The error a stopped preview returns; the caller drops it.
pub const PREVIEW_CANCELLED: &str = "cancelled";

/// The part of a preview page that its marks changed (#520): `width` × `height` RGBA pixels at
/// (`x`, `y`) of the page, and what drawing the marks did.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ScanMarkupPatch {
    pub x: u32,
    pub y: u32,
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
    pub applied: ScanMarkupApplied,
}

/// `markup` drawn on a preview page already made without marks (#520): its `rgba` pixels,
/// `width` × `height`, whose quarter turns in all are `page_turns`. Only the marks are drawn, the
/// way the page will be saved, with no photo read and no look made again, so Markup's paper fills
/// show in a few milliseconds. A page whose pixels are all grey is drawn as grey, and one whose
/// pixels are all black or white as black and white, as its look made it. Returns the smallest
/// rectangle the marks changed, `None` when they changed nothing; "cancelled" when `cancel` was
/// set before or after drawing.
#[uniffi::export]
pub fn scan_markup_draw(rgba: Vec<u8>, width: u32, height: u32, page_turns: u8, markup: ScanMarkup, cancel: std::sync::Arc<ScanCancel>) -> Result<Option<ScanMarkupPatch>, MobileError> {
    markup_draw(&rgba, width, height, page_turns, &markup, Some(&cancel))
}

pub(crate) fn markup_draw(rgba: &[u8], width: u32, height: u32, page_turns: u8, markup: &ScanMarkup, cancel: Option<&ScanCancel>) -> Result<Option<ScanMarkupPatch>, MobileError> {
    use pdfcraft_scan::look::Pixels;
    let stopped = || cancel.is_some_and(ScanCancel::is_cancelled);
    if stopped() {
        return Err(MobileError::Command(PREVIEW_CANCELLED.into()));
    }
    let (w, h) = (width as usize, height as usize);
    if w == 0 || h == 0 || rgba.len() != w * h * 4 {
        return Err(MobileError::Command("the page's pixels do not match its size".into()));
    }
    let grey = rgba.chunks_exact(4).all(|p| p[0] == p[1] && p[1] == p[2]);
    let bilevel = grey && rgba.chunks_exact(4).all(|p| p[0] == 0 || p[0] == 255);
    let mut pixels = if bilevel {
        let stride = w.div_ceil(8);
        let mut bits = vec![0u8; stride * h];
        for (i, p) in rgba.chunks_exact(4).enumerate() {
            if p[0] >= 128 {
                bits[(i / w) * stride + (i % w) / 8] |= 0x80 >> ((i % w) % 8);
            }
        }
        Pixels::Bilevel(pdfcraft_scan::enhance::Bitmap1 { width, height, data: bits })
    } else if grey {
        Pixels::Grey(rgba.chunks_exact(4).map(|p| p[0]).collect())
    } else {
        Pixels::Rgb(rgba.chunks_exact(4).flat_map(|p| [p[0], p[1], p[2]]).collect())
    };
    let applied = pdfcraft_scan::markup::apply(&mut pixels, width, height, page_turns, &markup_of(markup));
    if stopped() {
        return Err(MobileError::Command(PREVIEW_CANCELLED.into()));
    }
    let grey_now;
    let (data, channels): (&[u8], usize) = match &pixels {
        Pixels::Rgb(d) => (d, 3),
        Pixels::Grey(d) => (d, 1),
        Pixels::Bilevel(b) => {
            grey_now = b.to_grey();
            (&grey_now, 1)
        }
    };
    let at = |x: usize, y: usize| -> [u8; 3] {
        let i = (y * w + x) * channels;
        if channels == 3 { [data[i], data[i + 1], data[i + 2]] } else { [data[i]; 3] }
    };
    // the rectangle of pixels the marks changed
    let (mut x0, mut y0, mut x1, mut y1) = (w, h, 0, 0);
    for y in 0..h {
        for x in 0..w {
            let o = &rgba[(y * w + x) * 4..(y * w + x) * 4 + 3];
            if at(x, y) != [o[0], o[1], o[2]] {
                x0 = x0.min(x);
                y0 = y0.min(y);
                x1 = x1.max(x + 1);
                y1 = y1.max(y + 1);
            }
        }
    }
    if x0 >= x1 || y0 >= y1 {
        return Ok(None);
    }
    let mut out = Vec::with_capacity((x1 - x0) * (y1 - y0) * 4);
    for y in y0..y1 {
        for x in x0..x1 {
            let [r, g, b] = at(x, y);
            out.extend([r, g, b, 255]);
        }
    }
    let n = |v: usize| u32::try_from(v).unwrap_or(u32::MAX);
    Ok(Some(ScanMarkupPatch { x: n(x0), y: n(y0), width: n(x1 - x0), height: n(y1 - y0), rgba: out, applied: applied.into() }))
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// A camera frame held sideways (#295): the sheet comes back in shares of the upright frame,
    /// and a frame that cannot be looked at is refused.
    #[test]
    fn a_sheet_is_found_in_a_sideways_camera_frame() {
        // upright the frame is 480 x 640 with a light sheet of print in it, a little turned; the
        // sensor holds it a quarter turn counter-clockwise, so sensor pixel (x, y) shows upright
        // pixel (479 - y, x)
        let (sin, cos) = 3f64.to_radians().sin_cos();
        let mut rgba = Vec::with_capacity(640 * 480 * 4);
        for y in 0..480u32 {
            for x in 0..640u32 {
                let (ux, uy) = (f64::from(479 - y) + 0.5, f64::from(x) + 0.5);
                let (dx, dy) = (ux - 240.0, uy - 330.0);
                let (u, v) = (dx * cos + dy * sin, -dx * sin + dy * cos);
                let sheet = u.abs() < 150.0 && v.abs() < 210.0;
                let print = sheet && u.abs() < 125.0 && v.abs() < 185.0 && (v as i64).rem_euclid(12) < 4;
                let [r, g, b] = if print {
                    [45, 45, 50]
                } else if sheet {
                    [236, 234, 228]
                } else {
                    [62 + (x % 7) as u8, 50 + (y % 5) as u8, 44]
                };
                rgba.extend_from_slice(&[r, g, b, 255]);
            }
        }
        let found = scan_detect_frame(rgba.clone(), 640, 480, 90).unwrap();
        assert!(found.found && found.confidence >= 0.45 && !found.cut_off && found.points.len() == 8, "{found:?}");
        let truth = [(-150.0, -210.0), (150.0, -210.0), (150.0, 210.0), (-150.0, 210.0)]
            .map(|(u, v): (f64, f64)| [240.0 + u * cos - v * sin, 330.0 + u * sin + v * cos]);
        for (i, corner) in truth.iter().enumerate() {
            let (x, y) = (f64::from(found.points[2 * i]) * 480.0, f64::from(found.points[2 * i + 1]) * 640.0);
            assert!((x - corner[0]).hypot(y - corner[1]) < 6.0, "corner {i}: ({x:.1}, {y:.1}) against {corner:?}");
        }
        assert!(found.mean_luma > 60.0 && found.mean_luma < 200.0, "{found:?}");
        // refused, never a panic
        assert!(scan_detect_frame(rgba.clone(), 640, 480, 45).is_err());
        // a turned look (#295): one of the still search's turns, nothing else
        for look in [0i16, 30, -30, 60, -60, 90, -90] {
            assert!(scan_detect_frame_at(rgba.clone(), 640, 480, 90, look).is_ok(), "{look}");
        }
        assert!(scan_detect_frame_at(rgba.clone(), 640, 480, 90, 45).is_err());
        // the sheet check on or off (#782): the same outline for a single sheet, nothing refused
        let on = scan_detect_frame_by(rgba.clone(), 640, 480, 90, 0, true).unwrap();
        let off = scan_detect_frame_by(rgba.clone(), 640, 480, 90, 0, false).unwrap();
        assert_eq!((on.points, on.found, on.shape_refused), (off.points, off.found, false));
        assert!(scan_detect_frame(rgba[..100].to_vec(), 640, 480, 0).is_err());
        assert!(scan_detect_frame(Vec::new(), 0, 0, 0).is_err());
        // a grey frame: nothing, and its brightness
        let grey = scan_detect_frame([120u8, 130, 140, 255].repeat(640 * 480), 640, 480, 270).unwrap();
        assert!(!grey.found && grey.mean_luma == 128.0 && grey.points == [0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0], "{grey:?}");
    }

    /// The pen's width on the page (#520): what the screen draws, `width` × the longer side ×
    /// (PEN_MIN_WIDTH + (1 − PEN_MIN_WIDTH) × pressure), is the engine's within one pixel.
    #[test]
    fn the_pens_width_on_the_page_is_the_screens_within_a_pixel() {
        let (w, h) = (300u32, 400u32);
        // a colour page (a pure white one would be taken for black and white)
        let white: Vec<u8> = (0..w * h).flat_map(|_| [250u8, 248, 244, 255]).collect();
        for (width, pressure) in [(0.0025f32, 1.0f32), (0.009, 1.0), (0.009, 0.0), (0.02, 0.5), (0.03, 1.0)] {
            // a level line across the middle
            let pen = ScanStroke { tool: "pen".into(), colour: 0, width, points: vec![0.2, 0.5, pressure, 0.8, 0.5, pressure] };
            let marks = ScanMarkup { turns: 0, strokes: vec![pen], texts: Vec::new() };
            let patch = markup_draw(&white, w, h, 0, &marks, None).unwrap().unwrap();
            // the ink across one column in the line's middle, its soft edge counted by weight
            let col = (w / 2 - patch.x) as usize;
            let ink: f32 = (0..patch.height as usize).map(|row| (250 - patch.rgba[(row * patch.width as usize + col) * 4]) as f32 / 250.0).sum();
            let screen = width * h as f32 * (pdfcraft_scan::markup::PEN_MIN_WIDTH + (1.0 - pdfcraft_scan::markup::PEN_MIN_WIDTH) * pressure);
            assert!((ink - screen).abs() < 1.0, "width {width} pressure {pressure}: the engine drew {ink:.2} px, the screen {screen:.2} px");
        }
    }

}
