//! The scanner's Android editor supplies upright opaque pixels and streams its JPEG masters to PDF.
use crate::MobileError;
use pdfcraft_scan::{Look, Rgb};

/// Classify a rectified page's reading orientation. Returns clockwise corrective quarter-turns
/// (0–3) only when the pinned text-orientation model is sure; -1 means unknown/unavailable.
#[uniffi::export]
pub fn scan_upright_turn(rgb: Vec<u8>, width: u32, height: u32) -> i32 {
    let (w, h) = (width as usize, height as usize);
    if w < 16 || h < 16 || w > 4096 || h > 4096 || w.checked_mul(h).and_then(|n| n.checked_mul(3)) != Some(rgb.len()) {
        return -1;
    }
    let Some(found) = pdfcraft_scan::upright(&Rgb { width, height, data: rgb }) else { return -1 };
    if found.sure { i32::from(found.quarter_turns) } else { -1 }
}

#[uniffi::export]
pub fn scan_detect_rgb(rgb: Vec<u8>, width: u32, height: u32) -> Vec<f32> {
    let (pixels, tail) = rgb.as_chunks::<3>();
    if !tail.is_empty() {
        return Vec::new();
    }
    pdfcraft_scan::detect_pixels(pixels, width as usize, height as usize).map_or_else(Vec::new, |(corners, _)| corners.to_vec())
}

/// Detect the printed sheet against a bright opening on an upright camera frame.
#[uniffi::export]
pub fn scan_outer_sheet(rgb: Vec<u8>, width: u32, height: u32) -> Vec<f32> {
    pdfcraft_engine::camera_edges::outer_sheet_from_rgb(&rgb, width as usize, height as usize)
        .map_or_else(Vec::new, |corners| corners.to_vec())
}

/// Reject a bright opening before it can seed the viewfinder's page and shutter trackers.
#[uniffi::export]
pub fn scan_preview_aperture(rgb: Vec<u8>, width: u32, height: u32, quad: Vec<f32>) -> bool {
    <&[f32; 8]>::try_from(quad.as_slice())
        .is_ok_and(|quad| pdfcraft_engine::camera_edges::is_aperture(&rgb, width as usize, height as usize, quad))
}

/// Disambiguate a backlit sheet before asking the page network. In the viewfinder a
/// colour quad with four clear edges on a uniform background is already sufficient.
#[uniffi::export]
pub fn scan_foreground_page(rgb: Vec<u8>, width: u32, height: u32, parent: Vec<f32>, live: bool) -> Vec<f32> {
    let (pixels, tail) = rgb.as_chunks::<3>();
    let (w, h) = (width as usize, height as usize);
    if !tail.is_empty() || !(12..=224).contains(&w) || !(12..=224).contains(&h) || pixels.len() != w*h {
        return Vec::new();
    }
    if let Some(page) = pdfcraft_scan::backlit_page(pixels,w,h) { return page.to_vec(); }
    if live && let Ok(q) = <&[f32;8]>::try_from(parent.as_slice()) && pdfcraft_scan::clear_backdrop(pixels,w,h,q) {
        return parent;
    }
    Vec::new()
}

/// The page corners found in a still photo, and which network found them, for the log.
#[derive(uniffi::Record)]
pub struct GalleryCorners {
    /// Shares of the width and height, top-left first, clockwise; empty when nothing was found.
    pub points: Vec<f32>,
    /// The accepted outline came from the second page finder (#1055).
    pub second: bool,
    /// The four paper edges agreed on a small correction to the network's corners.
    pub fitted: bool,
    /// A new outline replaced an ambiguous or absent proposal.
    pub recovered: bool,
    /// Verification passes in addition to the usual search.
    pub extra_views: u8,
    /// The selected view before the optional four-edge fit.
    pub chosen_view: String,
}

/// Search a gallery thumbnail using the pinned public corner network and its rotated
/// still-image passes, and, when `second_finder` and that is unsure, the second page finder
/// (#1055). With `fit_edges`, check for an interior sheet and verify its edges in the thumbnail.
/// An unavailable model or an inconclusive result has no proposal.
#[uniffi::export]
pub fn scan_gallery_corners(
    rgb: Vec<u8>,
    width: u32,
    height: u32,
    second_finder: bool,
    fit_edges: bool,
    fast: bool,
    small_sheets: bool,
) -> GalleryCorners {
    use pdfcraft_scan::detect::{CornerRule, Finder, LookOrder, QuadSource, detect_full};
    let none = GalleryCorners { points: Vec::new(), second: false, fitted: false, recovered: false, extra_views: 0, chosen_view: "none".into() };
    if width.min(height) < 16 || width.max(height) > 350 || rgb.len() != width as usize * height as usize * 3 {
        return none;
    }
    let photo = pdfcraft_scan::Photo { width, height, rgb };
    let found = detect_full(&photo, Finder::Network, CornerRule::default(), LookOrder::Fixed, second_finder);
    let checked = if fit_edges {
        pdfcraft_scan::still::verify_import(&photo, &found, second_finder, fast, small_sheets)
    } else {
        pdfcraft_scan::still::Proposal::initial(found.quad)
    };
    let Some(quad) = checked.quad else { return GalleryCorners { extra_views: checked.extra_views, ..none } };
    GalleryCorners {
        points: quad.to_shares(width, height).to_vec(),
        second: found.source == QuadSource::Aligner || checked.recovered,
        fitted: checked.fitted,
        recovered: checked.recovered,
        extra_views: checked.extra_views,
        chosen_view: checked.chosen_view.into(),
    }
}

/// A Remove Shadows page and what it did (#1114).
#[derive(uniffi::Record)]
pub struct RemoveShadowsPixels {
    pub rgb: Vec<u8>,
    /// Share of the page lifted twice or more: a deep shadow.
    pub deep: f32,
    /// The paper's share of its level that came out white where the page was lit.
    pub white_lit: f32,
    /// Number of lifted pixels with an isolated tint reduced.
    pub speckles: u32,
}

/// Turning off `soft_white` restores the paper threshold from before #1114.
/// `reduce_speckles` optionally corrects isolated tints after rendering.
#[uniffi::export]
pub fn scan_remove_shadows_rgb(
    rgb: Vec<u8>,
    width: u32,
    height: u32,
    soft_white: bool,
    reduce_speckles: bool,
) -> Result<RemoveShadowsPixels, MobileError> {
    let (w, h) = (width as usize, height as usize);
    let (mut out, done) =
        pdfcraft_scan::remove_shadows::render_with(&rgb, w, h, soft_white).ok_or_else(|| MobileError::Command("invalid scan image size".into()))?;
    let changed = if reduce_speckles { pdfcraft_scan::shadow_speckles::suppress(&rgb, &mut out, w, h) } else { 0 };
    Ok(RemoveShadowsPixels { rgb: out, deep: done.deep, white_lit: done.white_lit, speckles: changed as u32 })
}

#[uniffi::export]
pub fn scan_filter_rgb(rgb: Vec<u8>, width: u32, height: u32, preset: i32) -> Result<Vec<u8>, MobileError> {
    let look = match preset {
        1 => Look::Lighten,
        2 | 17 => Look::ColorBoost,
        -11 => Look::FastColorBoost,
        3 => Look::ProScan,
        4 => Look::NeutralGrey,
        5 => Look::Ink,
        6 => Look::Invert,
        7 => Look::ShadowBalance,
        8 => Look::Eco,
        9 => Look::RemoveWatermark,
        _ => return Err(MobileError::Command("unknown scan filter".into())),
    };
    pdfcraft_scan::apply_filter(&Rgb { width, height, data: rgb }, look, 100).ok_or_else(|| MobileError::Command("invalid scan image size".into()))
}

/// A page with its light watermark taken off (#1043), and what was done, for the diagnostics log.
#[derive(uniffi::Record)]
pub struct RemoveWatermarkPixels {
    pub rgb: Vec<u8>,
    /// Where paper began (luma 0–255).
    pub white: u8,
    /// Whether that level came from a watermark tone the page has (else the fixed level).
    pub tone_found: bool,
    /// Share of the page made paper by this filter, 0–1.
    pub cleared: f32,
    /// Share of the page kept as a photograph, 0–1.
    pub photo: f32,
}

/// Remove Watermark (#1043): Color Boost, then a light watermark taken off (`pdfcraft_scan::remove_watermark`).
#[uniffi::export]
pub fn scan_remove_watermark_rgb(rgb: Vec<u8>, width: u32, height: u32) -> Result<RemoveWatermarkPixels, MobileError> {
    let (w, h) = (width as usize, height as usize);
    if w == 0 || h == 0 || w.checked_mul(h).and_then(|n| n.checked_mul(3)) != Some(rgb.len()) {
        return Err(MobileError::Command("invalid scan image size".into()));
    }
    let (out, done) = pdfcraft_scan::remove_watermark::apply(rgb.as_chunks::<3>().0, w, h);
    Ok(RemoveWatermarkPixels { rgb: out, white: done.white, tone_found: done.tone_found, cleared: done.cleared, photo: done.photo })
}

/// The page's removal switch and the independent scanner testing control.
#[derive(uniffi::Record)]
pub struct PhotoFingerSettings {
    pub remove: bool,
    pub protect_print: bool,
}

/// What the finger pass actually did, including when it left the whole page alone.
#[derive(uniffi::Record, Default)]
pub struct PhotoFingerDecision {
    pub found: u32,
    pub over_print: u32,
    pub filled: u32,
    pub protected_regions: u32,
    pub ms: u32,
}

fn clean_photo(page: &mut Rgb, protect_print: bool) -> Result<PhotoFingerDecision, MobileError> {
    // Tiny previews do not carry enough shape for reliable finger geometry.
    if page.width.min(page.height) < 224 {
        return Ok(PhotoFingerDecision::default());
    }
    let pixels = u64::from(page.width) * u64::from(page.height);
    if pixels > pdfcraft_scan::MAX_PHOTO_PIXELS || pixels * 3 != page.data.len() as u64 {
        return Err(MobileError::Command("invalid finger-removal RGB buffer".into()));
    }
    let report = pdfcraft_scan::defects::remove_fingers_on_photo_with(page, protect_print);
    Ok(PhotoFingerDecision {
        found: report.found,
        over_print: report.over_print,
        filled: report.filled,
        protected_regions: report.protected,
        ms: report.ms,
    })
}

/// A Pro Scan page and what its network route's light step found (#1112).
#[derive(uniffi::Record)]
pub struct ProScanPixels {
    pub fingers: PhotoFingerDecision,
    pub rgb: Vec<u8>,
    /// Whether PdfCraft's own network made the page (false: the fitted tone curves, and the
    /// numbers below are 0).
    pub network: bool,
    /// Share of the page kept as printed fills.
    pub fills: f32,
    /// Share of the page lit past a flash spot's threshold.
    pub flash: f32,
    /// Whether a flash's glare was taken away.
    pub glare_taken: bool,
}

/// Apply Pro Scan with the editor's per-page finger setting and Scanner testing's switches:
/// `shadow_grey`, shadowed paper loses its amplified colour noise on the fitted route (#1054);
/// `printed_fills` and `flash_glare`, the network route's light step keeps printed fills and takes
/// a flash's glare away (#1112).
#[uniffi::export]
pub fn scan_pro_scan_rgb(
    rgb: Vec<u8>,
    width: u32,
    height: u32,
    settings: PhotoFingerSettings,
    shadow_grey: bool,
    printed_fills: bool,
    flash_glare: bool,
) -> Result<ProScanPixels, MobileError> {
    let light = pdfcraft_scan::ProScanLightOptions { printed_fills, flash_glare };
    // We own this RGB buffer. Clean it once before the look so both routes can report
    // the decision, without cloning a full page or repeating the search inside Pro Scan.
    let mut page = Rgb { width, height, data: rgb };
    let fingers = if settings.remove { clean_photo(&mut page, settings.protect_print)? } else { PhotoFingerDecision::default() };
    let (rgb, report) =
        pdfcraft_scan::filter_pro_scan(&page, false, shadow_grey, light).ok_or_else(|| MobileError::Command("invalid scan image size".into()))?;
    let found = report.unwrap_or_default();
    Ok(ProScanPixels { rgb, fingers, network: report.is_some(), fills: found.fills, flash: found.flash, glare_taken: found.glare_taken })
}

/// Whether Pro Scan runs PdfCraft's own network (its two model files are there and are the
/// pinned ones). The fitted tone curves, used only without them, want the white-paper finish
/// after them; the network does not: its pages already have white paper and dark print, and the
/// finish's curve thickens fine strokes and greys coloured marks.
#[uniffi::export]
pub fn scan_pro_scan_network() -> bool {
    pdfcraft_scan::pro_model::ready()
}

/// Whether Color Boost runs PdfCraft's own network (its model file is there and is the pinned
/// one); without it the fitted looks run, as before.
#[uniffi::export]
pub fn scan_color_boost_network() -> bool {
    pdfcraft_scan::pro_model::color_ready()
}

/// Return no pixel buffer when nothing was filled. The caller keeps its source bitmap
/// and still gets the decision, including a skipped printed patch.
#[derive(uniffi::Record)]
pub struct FingerRemovalPixels {
    pub rgb: Vec<u8>,
    pub fingers: PhotoFingerDecision,
}

/// Apply the same finger rules as Pro Scan before the other looks.
#[uniffi::export]
pub fn scan_remove_fingers_rgb(rgb: Vec<u8>, width: u32, height: u32, protect_print: bool) -> Result<FingerRemovalPixels, MobileError> {
    let mut page = Rgb { width, height, data: rgb };
    let fingers = clean_photo(&mut page, protect_print)?;
    Ok(FingerRemovalPixels { rgb: if fingers.filled == 0 { Vec::new() } else { page.data }, fingers })
}

/// Confirm two end seams and a recessed far side in a rectified foreground-sheet tile.
#[uniffi::export]
pub fn scan_foreground_tile(tile: Vec<u8>) -> Vec<f32> {
    pdfcraft_scan::foreground::select_tile(&tile).map_or_else(Vec::new, |q| q.to_vec())
}

#[uniffi::export]
pub fn scan_offset_border(points: Vec<i32>, distance: f32) -> Result<Vec<i32>, MobileError> {
    let points = points.try_into().map_err(|_| MobileError::Command("expected four page corners".into()))?;
    Ok(pdfcraft_scan::geometry::offset_border(points, distance).to_vec())
}

#[uniffi::export]
pub fn scan_adjust_rgb(
    mut rgb: Vec<u8>,
    brightness: i32,
    contrast: i32,
    detail: i32,
    packed: bool,
    quantize_only: bool,
) -> Result<Vec<u8>, MobileError> {
    let (pixels, tail) = rgb.as_chunks_mut::<3>();
    if !tail.is_empty() {
        return Err(MobileError::Command("invalid scan RGB buffer".into()));
    }
    if quantize_only {
        pdfcraft_scan::adjust::quantize(pixels);
    } else {
        pdfcraft_scan::adjust::apply(pixels, brightness, contrast, detail, packed);
    }
    Ok(rgb)
}

/// Platform codecs and inference, called on the scan worker. A missing model allows the built-in detector to run.
#[derive(Clone, Copy, Debug, uniffi::Record)]
pub struct DocumentAdjustments {
    pub brightness: i32,
    pub contrast: i32,
    pub detail: i32,
}

#[uniffi::export(callback_interface)]
pub trait ScanPixelBackend: Send + Sync {
    fn render(&self, path: String, corners: Vec<f32>, preset: i32, amount: i32, adjustments: Option<DocumentAdjustments>) -> Option<String>;
}
static BACKEND: std::sync::RwLock<Option<std::sync::Arc<dyn ScanPixelBackend>>> = std::sync::RwLock::new(None);
#[uniffi::export]
pub fn scan_set_pixel_backend(backend: Box<dyn ScanPixelBackend>) {
    *BACKEND.write().unwrap_or_else(std::sync::PoisonError::into_inner) = Some(backend.into());
}

/// Saved scanner JPEG profile for the editor, sharing and the PDF image stream.
#[uniffi::export]
pub fn scan_encode_page_jpeg(rgb: Vec<u8>, width: u32, height: u32, quality: u8, saved: bool) -> Result<Vec<u8>, MobileError> {
    let encoder = if saved { pdfcraft_scan::jpeg::encode_saved_page } else { pdfcraft_scan::jpeg::encode_standard_page };
    encoder(&rgb, width, height, quality).map_err(|e| MobileError::Command(e.to_string()))
}

/// Produce the full-size, quality-95 trim consumed by the Pro editor before enhancement. With
/// `sharp` (Scanner testing's "Pages: straighten with sharper sampling"), the trim is sampled
/// bicubic where magnified, as `pdfcraft_scan::warp` does, instead of bilinear.
#[uniffi::export]
pub fn scan_encode_trim_jpeg(rgb: Vec<u8>, width: u32, height: u32, geometry: Vec<i32>, sharp: bool) -> Result<Vec<u8>, MobileError> {
    let q = geometry.try_into().map_err(|_| MobileError::Command("invalid trim coordinates".into()))?;
    let page = if sharp {
        pdfcraft_scan::geometry::file_trim_sharp(rgb, width, height, &q)
    } else {
        let page = pdfcraft_scan::geometry::file_trim(&rgb, width, height, &q);
        drop(rgb);
        page
    }
    .ok_or_else(|| MobileError::Command("invalid trim geometry".into()))?;
    pdfcraft_scan::jpeg::encode_standard_page(&page.data, page.width, page.height, 95).map_err(|e| MobileError::Command(e.to_string()))
}

#[cfg(test)]
mod gallery_tests {
    use super::{scan_gallery_corners, scan_remove_shadows_rgb};

    #[test]
    fn shadow_correction_is_opt_in_and_reports_the_pixel_count() {
        let (w, h) = (160, 120);
        let mut rgb = vec![0; w * h * 3];
        for (i, pixel) in rgb.as_chunks_mut::<3>().0.iter_mut().enumerate() {
            let x = i % w;
            let grey = (40 + x * 200 / w) as u8;
            *pixel = if x < 30 && i % 17 == 0 { [grey, grey - 18, grey - 8] } else { [grey; 3] };
        }
        for soft_white in [true, false] {
            let (expected, report) = pdfcraft_scan::remove_shadows::render_with(&rgb, w, h, soft_white).unwrap();
            let original = scan_remove_shadows_rgb(rgb.clone(), w as u32, h as u32, soft_white, false).unwrap();
            assert_eq!(original.rgb, expected);
            assert_eq!((original.deep, original.white_lit, original.speckles), (report.deep, report.white_lit, 0));
            let corrected = scan_remove_shadows_rgb(rgb.clone(), w as u32, h as u32, soft_white, true).unwrap();
            let before = expected.as_chunks::<3>().0;
            let after = corrected.rgb.as_chunks::<3>().0;
            let changed = before.iter().zip(after).filter(|(a, b)| a != b).count();
            assert!(changed > 0);
            assert_eq!(corrected.speckles as usize, changed);
        }
    }

    #[test]
    fn gallery_corners_use_the_bundled_model_on_a_printed_sheet() {
        let (w, h) = (320, 200);
        let mut rgb = Vec::with_capacity(w * h * 3);
        for y in 0..h {
            for x in 0..w {
                let page = (74..=246).contains(&x) && (18..=185).contains(&y);
                let text = (87..=235).contains(&x) && (39..=162).contains(&y) && (x - 87) % 26 <= 18 && (y - 39) % 12 <= 3;
                rgb.extend(if text { [40, 40, 40] } else if page { [242, 242, 238] } else { [63, 94, 108] });
            }
        }
        let original = scan_gallery_corners(rgb.clone(), w as u32, h as u32, true, false, false, false);
        assert!(!original.fitted && !original.recovered);
        assert_eq!(original.extra_views, 0);
        assert_eq!(original.chosen_view, "initial");
        // Neither optional search may run while either parent switch is off.
        let no_fit = scan_gallery_corners(rgb.clone(), w as u32, h as u32, true, false, true, true);
        assert_eq!(no_fit.points, original.points);
        assert_eq!(no_fit.extra_views, 0);
        let no_second = scan_gallery_corners(rgb.clone(), w as u32, h as u32, false, true, true, true);
        assert_eq!(no_second.extra_views, 0);
        let updated = scan_gallery_corners(rgb.clone(), w as u32, h as u32, true, true, false, false);
        assert!(updated.fitted);
        let q = updated.points;
        assert_eq!(no_second.points, q);
        assert_eq!(scan_gallery_corners(rgb, w as u32, h as u32, false, true, false, false).points, q, "a sure first finder is not asked again");
        let truth = [74. / 320., 18. / 200., 246. / 320., 18. / 200., 246. / 320., 185. / 200., 74. / 320., 185. / 200.];
        assert_eq!(q.len(), 8);
        assert!(q.iter().zip(truth).all(|(actual, expected)| (actual - expected).abs() < 0.025), "{q:?}");
        assert!(scan_gallery_corners(Vec::new(), 320, 200, true, true, false, false).points.is_empty());
    }
}

#[cfg(test)]
mod upright_bridge_tests {
    use super::scan_upright_turn;

    #[test]
    fn upright_bridge_returns_confident_reading_turn_and_safe_unknown() {
        let image = image::load_from_memory(include_bytes!("../scan/tests/data/upright-english.png"))
            .expect("orientation fixture")
            .to_rgb8();
        assert_eq!(scan_upright_turn(image.clone().into_raw(), image.width(), image.height()), 0);
        assert_eq!(scan_upright_turn(vec![0; 3 * 16 * 16], 16, 16), -1);
        assert_eq!(scan_upright_turn(vec![0; 3], 1, 1), -1);
    }
}

#[cfg(test)]
mod finger_bridge_tests {
    use super::scan_remove_fingers_rgb;
    use crate::MobileError;

    const W: u32 = 1200;
    const H: u32 = 1600;
    const PAPER: [u8; 3] = [245, 243, 238];

    fn page(with_finger: bool) -> Vec<u8> {
        let mut rgb = PAPER.repeat((W * H) as usize);
        for y in 200..1100 {
            if (y - 200) % 30 >= 10 { continue; }
            for x in 150..1050 {
                if (x - 150) % 70 < 58 {
                    let i = ((y * W + x) * 3) as usize;
                    rgb[i..i + 3].copy_from_slice(&[30, 30, 35]);
                }
            }
        }
        // A skin-coloured seal in the page margin must not be mistaken for an edge finger.
        for y in 1200..1300 {
            for x in 700..800 {
                if (x as f32 - 750.0).hypot(y as f32 - 1250.0) < 45.0 {
                    let i = ((y * W + x) * 3) as usize;
                    rgb[i..i + 3].copy_from_slice(&[212, 160, 128]);
                }
            }
        }
        if with_finger {
            // A form frame crosses the thumb; pixels away from the finger must survive filling.
            for y in [H - 200, H - 190] {
                for yy in y..y + 4 {
                    for x in 100..1100 {
                        let i = ((yy * W + x) * 3) as usize;
                        rgb[i..i + 3].copy_from_slice(&[30, 30, 35]);
                    }
                }
            }
            let (cx, width, length) = (300u32, 110u32, 260u32);
            let radius = width as f32 / 2.0;
            for y in H - length..H {
                for x in cx - width / 2..cx + width / 2 {
                    let dx = x as f32 - cx as f32;
                    let tip = (H - length) as f32 + radius;
                    if (y as f32) < tip && dx.hypot(y as f32 - tip) > radius { continue; }
                    let shade = 1.0 - 0.15 * (dx / radius).powi(2);
                    let colour = [(212.0 * shade) as u8, (160.0 * shade) as u8, (128.0 * shade) as u8];
                    let i = ((y * W + x) * 3) as usize;
                    rgb[i..i + 3].copy_from_slice(&colour);
                }
            }
        }
        rgb
    }

    fn pixel(rgb: &[u8], x: u32, y: u32) -> [u8; 3] {
        let i = ((y * W + x) * 3) as usize;
        [rgb[i], rgb[i + 1], rgb[i + 2]]
    }

    #[test]
    fn bridge_removes_the_finger_but_keeps_visible_print_and_is_a_noop_on_clean_pages() -> Result<(), MobileError> {
        let result = scan_remove_fingers_rgb(page(true), W, H, true)?;
        let report = result.fingers;
        assert_eq!((report.found, report.over_print, report.filled), (1, 1, 1));
        assert_eq!(pixel(&result.rgb, 300, 1500), PAPER);
        assert_eq!(pixel(&result.rgb, 750, 1250), [212, 160, 128]);
        for x in [100, 149, 451, 1099] {
            for y in [H - 200, H - 197, H - 190, H - 187] {
                assert_eq!(pixel(&result.rgb, x, y), [30, 30, 35], "({x},{y})");
            }
        }

        assert!(scan_remove_fingers_rgb(page(false), W, H, true)?.rgb.is_empty());
        assert!(scan_remove_fingers_rgb(vec![0; 5], W, H, true).is_err());
        Ok(())
    }

    #[test]
    fn print_guard_keeps_a_colored_margin_in_both_paths() -> Result<(), MobileError> {
        use super::{PhotoFingerSettings, scan_pro_scan_rgb};

        let mut banner = page(false);
        for y in H - 90..H {
            for x in 100..400 {
                let i = ((y * W + x) * 3) as usize;
                banner[i..i + 3].copy_from_slice(&[212, 160, 128]);
            }
        }
        let previous = scan_remove_fingers_rgb(banner.clone(), W, H, false)?;
        assert_eq!(previous.fingers.filled, 1);
        let safe = scan_remove_fingers_rgb(banner.clone(), W, H, true)?;
        assert_eq!((safe.fingers.protected_regions, safe.fingers.filled), (1, 0));
        assert!(safe.rgb.is_empty());

        let render = |remove, protect_print| scan_pro_scan_rgb(banner.clone(), W, H, PhotoFingerSettings { remove, protect_print }, true, true, true);
        let guarded = render(true, true)?;
        assert_eq!(guarded.fingers.protected_regions, 1);
        let untouched = render(false, true)?;
        assert_eq!(untouched.fingers.found, 0);
        assert!(guarded.rgb == untouched.rgb);
        assert_eq!(render(true, false)?.fingers.filled, 1);
        Ok(())
    }

    #[test]
    fn protecting_a_printed_panel_still_removes_a_separate_thumb() -> Result<(), MobileError> {
        let mut mixed = page(true);
        for y in H - 90..H {
            for x in 700..1000 {
                let i = ((y * W + x) * 3) as usize;
                mixed[i..i + 3].copy_from_slice(&[212, 160, 128]);
            }
        }
        let safe = scan_remove_fingers_rgb(mixed, W, H, true)?;
        assert_eq!((safe.fingers.found, safe.fingers.protected_regions, safe.fingers.filled), (2, 1, 1));
        assert_eq!(pixel(&safe.rgb, 300, 1500), PAPER);
        assert_eq!(pixel(&safe.rgb, 800, H - 45), [212, 160, 128]);
        Ok(())
    }
}
