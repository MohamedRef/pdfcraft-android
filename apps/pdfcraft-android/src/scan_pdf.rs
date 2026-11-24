//! PDF 1.4 export for the document presets. Store the selected JPEG streams without recompression.
use crate::{
    MobileError,
    scan::{SCAN_ROOT, read_photo},
    scan_folio::folio_pdf_placement,
};
use std::io::{BufWriter, Seek, Write};
use std::path::Path;

fn write_document(root: &Path, pages: &[String], file: &mut std::fs::File) -> Result<(), MobileError> {
    let error = |e: std::io::Error| MobileError::Command(e.to_string());
    let mut out = BufWriter::new(file);
    let mut offsets = vec![0u64; 3 + 3 * pages.len()];
    out.write_all(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n").map_err(error)?;
    offsets[1] = out.stream_position().map_err(error)?;
    writeln!(out, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj").map_err(error)?;
    offsets[2] = out.stream_position().map_err(error)?;
    write!(out, "2 0 obj\n<< /Type /Pages /Count {} /Kids [ ", pages.len()).map_err(error)?;
    for i in 0..pages.len() {
        write!(out, "{} 0 R ", 3 + 3 * i).map_err(error)?;
    }
    out.write_all(b"] >>\nendobj\n").map_err(error)?;
    for (i, path) in pages.iter().enumerate() {
        let jpg = read_photo(root, path)?;
        let (width, height, jpeg) = pdfcraft_scan::Photo::upright_size(&jpg).map_err(|e| MobileError::Command(e.to_string()))?;
        if !jpeg {
            return Err(MobileError::Command("expected a JPEG scan page".into()));
        }
        let layout = folio_pdf_placement(width, height)?;
        let page = 3 + 3 * i;
        let draw = page + 1;
        let image = page + 2;
        offsets[page] = out.stream_position().map_err(error)?;
        writeln!(out,"{page} 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {} {}] /Resources << /XObject << /PageImage {image} 0 R >> >> /Contents {draw} 0 R >>\nendobj",layout.width,layout.height).map_err(error)?;
        offsets[draw] = out.stream_position().map_err(error)?;
        writeln!(out, "{draw} 0 obj\n<<  /Length {} >>\nstream\n{}\nendstream\nendobj", layout.commands.len(), layout.commands).map_err(error)?;
        offsets[image] = out.stream_position().map_err(error)?;
        writeln!(out,"{image} 0 obj\n<< /Type /XObject /Subtype /Image /Width {width} /Height {height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length {} >>\nstream",jpg.len()).map_err(error)?;
        out.write_all(&jpg).map_err(error)?;
        out.write_all(b"\nendstream\nendobj\n").map_err(error)?;
    }
    let xref = out.stream_position().map_err(error)?;
    if xref > 9_999_999_999 {
        return Err(MobileError::Command("PDF exceeds classic xref limits".into()));
    }
    writeln!(out, "xref\n0 {}\n0000000000 65535 f ", offsets.len()).map_err(error)?;
    for &offset in &offsets[1..] {
        writeln!(out, "{offset:010} 00000 n ").map_err(error)?;
    }
    writeln!(out, "trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF", offsets.len()).map_err(error)?;
    out.flush().map_err(error)
}

/// Write to a new cache file in a scan job's directory. Only this call's partial file is removed on failure.
#[uniffi::export]
pub fn scan_write_a4_pdf(pages: Vec<String>, output_path: String) -> Result<(), MobileError> {
    let root = SCAN_ROOT
        .read()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
        .clone()
        .ok_or_else(|| MobileError::Command("scan engine not ready".into()))?;
    let p = Path::new(&output_path);
    let parent = p.parent().and_then(|d| d.canonicalize().ok()).filter(|d| d.starts_with(&root));
    let (Some(dir), Some(name)) = (parent, p.file_name()) else {
        return Err(MobileError::Command("invalid scan output directory".into()));
    };
    if pages.is_empty() {
        return Err(MobileError::Command("empty scan".into()));
    }
    let path = dir.join(name);
    let mut file = std::fs::File::create_new(&path).map_err(|e| MobileError::Command(e.to_string()))?;
    let result = write_document(&root, &pages, &mut file);
    if result.is_err() {
        drop(file);
        let _ = std::fs::remove_file(path);
    }
    result
}
