//! Folio's Android editor supplies upright opaque pixels and streams its JPEG masters to PDF.
use crate::MobileError;
use pdfcraft_scan::{Look, Rgb};

#[uniffi::export]
pub fn folio_detect_rgb(rgb: Vec<u8>, width: u32, height: u32) -> Vec<f32> {
    let (pixels, tail) = rgb.as_chunks::<3>();
    if !tail.is_empty() {
        return Vec::new();
    }
    pdfcraft_scan::folio_detect_pixels(pixels, width as usize, height as usize).map_or_else(Vec::new, |(corners, _)| corners.to_vec())
}

/// Search a gallery thumbnail using the pinned public corner network and its rotated
/// still-image passes. An unavailable model or an inconclusive result has no proposal.
#[uniffi::export]
pub fn folio_gallery_corners(rgb: Vec<u8>, width: u32, height: u32) -> Vec<f32> {
    use pdfcraft_scan::detect::{Finder, detect_with};
    if width.min(height) < 16 || width.max(height) > 350 || rgb.len() != width as usize * height as usize * 3 {
        return Vec::new();
    }
    let photo = pdfcraft_scan::Photo { width, height, rgb };
    detect_with(&photo, Finder::Network).quad.map_or_else(Vec::new, |q| q.to_shares(width, height).to_vec())
}

#[uniffi::export]
pub fn folio_filter_rgb(rgb: Vec<u8>, width: u32, height: u32, preset: i32) -> Result<Vec<u8>, MobileError> {
    let look = match preset {
        1 => Look::Lighten,
        2 | 17 => Look::MagicColor,
        -11 => Look::FastMagicColor,
        3 => Look::MagicPro,
        4 => Look::NeutralGrey,
        5 => Look::Ink,
        6 => Look::Invert,
        7 => Look::ShadowBalance,
        8 => Look::Eco,
        _ => return Err(MobileError::Command("unknown scan filter".into())),
    };
    pdfcraft_scan::folio_apply(&Rgb { width, height, data: rgb }, look, 100).ok_or_else(|| MobileError::Command("invalid scan image size".into()))
}

/// Evaluate the optional shadow classifier with graph parameters from the supplied asset pack.
#[uniffi::export]
pub fn folio_shadow_scores(graph: Vec<u8>, weights: Vec<u8>, planar_bgr: Vec<u8>) -> Result<Vec<f32>, MobileError> {
    pdfcraft_scan::shadow_network::scores(&graph, &weights, &planar_bgr)
        .map(|scores| scores.to_vec())
        .ok_or_else(|| MobileError::Command("unsupported shadow classifier data or input shape".into()))
}

/// The exact A4 image placement stream in Folio's PDF 1.4 writer. The caller writes the JPEG
/// stream untouched, so a saved Magic Pro master does not go through another encoder.
#[derive(uniffi::Record)]
pub struct FolioPlacement {
    pub width: u32,
    pub height: u32,
    pub commands: String,
}

#[uniffi::export]
pub fn folio_pdf_placement(width: u32, height: u32) -> Result<FolioPlacement, MobileError> {
    if width == 0 || height == 0 {
        return Err(MobileError::Command("empty PDF page image".into()));
    }
    let (w, h) = if width > height { (842, 595) } else { (595, 842) };
    let (wf, hf) = (w as f32, h as f32);
    let (iw, ih) = (width as f32, height as f32);
    let (bw, bh) = if wf / iw < hf / ih { (wf, wf * ih / iw) } else { (hf * iw / ih, hf) };
    // java.util.Formatter rounds a positive tie up at five decimals.
    fn five(v: f32) -> String {
        let n = (f64::from(v) * 100_000.).round() as i64;
        format!("{}.{:05}", n / 100_000, n % 100_000)
    }
    let commands =
        format!("q\n1 0 0 1 {} {} cm\n{} 0 0 {} 0 0 cm\n/PageImage Do\nQ\n", five((wf - bw) * 0.5), five((hf - bh) * 0.5), five(bw), five(bh));
    Ok(FolioPlacement { width: w, height: h, commands })
}

/// Confirm two end seams and a recessed far side in a rectified foreground-sheet tile.
#[uniffi::export]
pub fn folio_foreground_tile(tile: Vec<u8>) -> Vec<f32> {
    pdfcraft_scan::foreground::select_tile(&tile).map_or_else(Vec::new, |q| q.to_vec())
}

#[uniffi::export]
pub fn folio_offset_border(points: Vec<i32>, distance: f32) -> Result<Vec<i32>, MobileError> {
    let points = points.try_into().map_err(|_| MobileError::Command("expected four page corners".into()))?;
    Ok(pdfcraft_scan::folio_geometry::offset_border(points, distance).to_vec())
}

#[uniffi::export]
pub fn folio_adjust_rgb(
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
        pdfcraft_scan::folio_adjust::quantize(pixels);
    } else {
        pdfcraft_scan::folio_adjust::apply(pixels, brightness, contrast, detail, packed);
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
    fn borders(&self, path: String) -> Option<Vec<f32>>;
}
static BACKEND: std::sync::RwLock<Option<std::sync::Arc<dyn ScanPixelBackend>>> = std::sync::RwLock::new(None);
#[uniffi::export]
pub fn scan_set_pixel_backend(backend: Box<dyn ScanPixelBackend>) {
    *BACKEND.write().unwrap_or_else(std::sync::PoisonError::into_inner) = Some(backend.into());
}
fn backend() -> Option<std::sync::Arc<dyn ScanPixelBackend>> {
    BACKEND.read().unwrap_or_else(std::sync::PoisonError::into_inner).clone()
}
fn input(root: &std::path::Path, path: &str) -> Result<String, MobileError> {
    let f = std::path::Path::new(path).canonicalize().map_err(|_| MobileError::Command("missing scan input".into()))?;
    if !f.starts_with(root) || !f.is_file() {
        return Err(MobileError::Command("invalid scan input".into()));
    }
    Ok(f.to_string_lossy().into_owned())
}
pub(crate) fn borders(root: &std::path::Path, path: &str) -> Option<Vec<f32>> {
    backend()?.borders(input(root, path).ok()?)
}
pub(crate) fn master(root: &std::path::Path, mut request: crate::scan::ScanPageRequest) -> Result<(crate::scan::ScanPageRequest, bool), MobileError> {
    use crate::scan::ScanLook;
    let preset = match request.look {
        ScanLook::Lighten | ScanLook::NeutralGrey | ScanLook::Invert if backend().is_none() => return Ok((request, false)),
        ScanLook::Ink | ScanLook::Eco | ScanLook::MagicColor | ScanLook::MagicPro
            if backend().is_none() && request.document_adjustments.is_none() =>
        {
            return Ok((request, false));
        }
        ScanLook::Lighten => 1,
        ScanLook::NeutralGrey => 4,
        ScanLook::Invert => 6,
        ScanLook::MagicPro => 3,
        ScanLook::MagicColor => 2,
        ScanLook::Eco => 8,
        ScanLook::Ink => 5,
        ScanLook::NoShadow => 7,
        _ => return Ok((request, false)),
    };
    let source = input(root, &request.photo_path)?;
    if request.corners.len() != 8 || request.corners.iter().any(|v| !v.is_finite() || !(-0.16..=1.16).contains(v)) {
        return Err(MobileError::Command("invalid scan corners".into()));
    }
    let path = backend()
        .and_then(|b| b.render(source, request.corners.clone(), preset, i32::from(request.strength.min(100)), request.document_adjustments))
        .ok_or_else(|| MobileError::Command("cannot prepare scanned page".into()))?;
    request.photo_path = input(root, &path)?;
    request.corners = vec![0., 0., 1., 0., 1., 1., 0., 1.];
    request.look = ScanLook::Original;
    request.flatten = false;
    request.line_flatten = false;
    // The adjusted master is already square to its page. PDF Craft still applies explicit turns and markup.
    request.upright = false;
    request.snap_paper = false;
    Ok((request, true))
}

/// Saved scanner JPEG profile for the editor, sharing and the PDF image stream.
#[uniffi::export]
pub fn folio_encode_page_jpeg(rgb: Vec<u8>, width: u32, height: u32, quality: u8, saved: bool) -> Result<Vec<u8>, MobileError> {
    let encoder = if saved { pdfcraft_scan::jpeg::encode_saved_page } else { pdfcraft_scan::jpeg::encode_standard_page };
    encoder(&rgb, width, height, quality).map_err(|e| MobileError::Command(e.to_string()))
}

/// Produce the full-size, quality-95 trim consumed by the Pro editor before enhancement.
#[uniffi::export]
pub fn folio_encode_trim_jpeg(rgb: Vec<u8>, width: u32, height: u32, geometry: Vec<i32>) -> Result<Vec<u8>, MobileError> {
    let q = geometry.try_into().map_err(|_| MobileError::Command("invalid trim coordinates".into()))?;
    let page =
        pdfcraft_scan::folio_geometry::file_trim(&rgb, width, height, &q).ok_or_else(|| MobileError::Command("invalid trim geometry".into()))?;
    drop(rgb);
    pdfcraft_scan::jpeg::encode_standard_page(&page.data, page.width, page.height, 95).map_err(|e| MobileError::Command(e.to_string()))
}

#[cfg(test)]
mod gallery_tests {
    use super::folio_gallery_corners;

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
        let q = folio_gallery_corners(rgb, w as u32, h as u32);
        let truth = [74. / 320., 18. / 200., 246. / 320., 18. / 200., 246. / 320., 185. / 200., 74. / 320., 185. / 200.];
        assert_eq!(q.len(), 8);
        assert!(q.iter().zip(truth).all(|(actual, expected)| (actual - expected).abs() < 0.025), "{q:?}");
        assert!(folio_gallery_corners(Vec::new(), 320, 200).is_empty());
    }
}
