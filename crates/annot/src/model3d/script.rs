//! Android adaptation (#1167): what a 3D stream gives a script that sets up the view: its
//! `/OnInstantiate` JavaScript (ISO 32000-2 §13.6.3, Table 311) and every view of its `/VA`, which
//! the script can show by index or name (`runtime.setView`).
//!
//! A rich media annotation's 3D model (#1179) is set up by the JavaScript files its
//! `/RichMediaSettings /Activation /Scripts` names (PDF 1.7 extension level 3, Adobe's
//! supplement, RichMediaActivation: file specifications of the content's assets, run in order
//! when the content is activated; media9's `3Djscript`), and its views are the content's
//! `/Views`.

use super::super::lookup::{annots, page_ref};
use super::{AnnotError, Dict, Document, Object, PdfString, View3d, read_view, richmedia, stream_of};

/// Longest `/OnInstantiate` script read, in bytes; the script runner refuses less than this.
pub const MAX_3D_SCRIPT_BYTES: usize = 1 << 20;

/// Where a model's script and views come from.
enum Source {
    /// A 3D annotation's 3D stream, when it has one.
    Stream(Option<std::sync::Arc<Object>>),
    /// A rich media annotation holding a 3D model.
    RichMedia(Dict),
}

/// The annotation at `/Annots` position `index` on 0-based `page`, as a 3D model's source.
fn source(doc: &Document, page: usize, index: usize) -> Result<Source, AnnotError> {
    let list = annots(doc, page_ref(doc, page)?);
    let entry = list.get(index).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    let annot = doc.dict(entry).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    if richmedia::is_rich_media_3d(doc, &annot) {
        return Ok(Source::RichMedia(annot));
    }
    if annot.name(b"Subtype") != Some(b"3D") {
        return Err(AnnotError::Invalid(format!("annotation {} on page {} is not a 3D annotation", index.saturating_add(1), page.saturating_add(1))));
    }
    Ok(Source::Stream(stream_of(doc, &annot).filter(|s| matches!(s.as_ref(), Object::Stream(_)))))
}

/// A script stream or string as text, `None` when it can't be decoded within `limit` bytes.
fn script_text(doc: &Document, script: &Object, limit: usize) -> Option<String> {
    let bytes = match script {
        Object::Stream(js) => doc.with_direct_parms(js).decoded_within(limit).ok()?,
        Object::String(js) if js.bytes.len() <= limit => js.bytes.clone(),
        _ => return None,
    };
    // PDFDocEncoding and UTF-16 can expand when the runner receives UTF-8.
    let text = PdfString::literal(bytes).to_text();
    (text.len() <= limit).then_some(text)
}

/// The rich media annotation's activation scripts, in order, joined by line breaks: each a file
/// specification's embedded file (`/EF /UF`, else `/EF /F`). Files that can't be read are left
/// out; the whole stays within [`MAX_3D_SCRIPT_BYTES`].
fn activation_scripts(doc: &Document, annot: &Dict) -> Option<String> {
    let activation = richmedia::activation(doc, annot)?;
    let list = doc.resolve(activation.get(b"Scripts")?);
    let mut out = String::new();
    for spec in list.as_array()?.iter().filter_map(|s| doc.dict(s)) {
        let Some(files) = spec.get(b"EF").and_then(|f| doc.dict(f)) else { continue };
        let Some(file) = files.get(b"UF").or_else(|| files.get(b"F")).map(|f| doc.resolve(f)) else { continue };
        // Reserve a line break between files. Never split a script to make it fit.
        let left = MAX_3D_SCRIPT_BYTES.saturating_sub(out.len() + usize::from(!out.is_empty()));
        if left == 0 {
            break;
        }
        let Some(text) = script_text(doc, &file, left) else { continue };
        if text.is_empty() {
            continue;
        }
        if !out.is_empty() {
            out.push('\n');
        }
        out.push_str(&text);
    }
    Some(out)
}

/// The `/OnInstantiate` JavaScript of the 3D annotation at `/Annots` position `index` on 0-based
/// `page`: `None` when its stream has none, or it is empty or can't be decoded within
/// [`MAX_3D_SCRIPT_BYTES`]. A stream or a string is read as a PDF text string would be.
///
/// # Errors
/// [`AnnotError::NoSuchAnnotation`] or [`AnnotError::Invalid`] when there is no 3D annotation there.
pub fn model_3d_script(doc: &Document, page: usize, index: usize) -> Result<Option<String>, AnnotError> {
    let text = match source(doc, page, index)? {
        Source::RichMedia(annot) => activation_scripts(doc, &annot),
        Source::Stream(Some(stream)) => match stream.as_ref() {
            Object::Stream(s) => s.dict.get(b"OnInstantiate").and_then(|o| script_text(doc, &doc.resolve(o), MAX_3D_SCRIPT_BYTES)),
            _ => None,
        },
        Source::Stream(None) => None,
    };
    Ok(text.filter(|t| !t.trim().is_empty()))
}

/// Every view in the 3D stream's `/VA`, in order, for the 3D annotation at `/Annots` position
/// `index` on 0-based `page`; `None` for a view this reader does not understand (a U3D path).
///
/// # Errors
/// As [`model_3d_script`].
pub fn model_3d_views(doc: &Document, page: usize, index: usize) -> Result<Vec<Option<View3d>>, AnnotError> {
    let views = match source(doc, page, index)? {
        Source::RichMedia(annot) => return Ok(richmedia::views(doc, &annot).0.iter().map(|v| read_view(doc, v)).collect()),
        Source::Stream(Some(stream)) => match stream.as_ref() {
            Object::Stream(s) => s.dict.get(b"VA").map(|v| doc.resolve(v)),
            _ => None,
        },
        Source::Stream(None) => None,
    };
    Ok(views.as_ref().and_then(|a| a.as_array()).map(|a| a.iter().map(|v| read_view(doc, &doc.resolve(v))).collect()).unwrap_or_default())
}

#[cfg(test)]
mod tests {
    use super::super::tests::{annot, doc, stream};
    use super::*;

    #[test]
    fn the_script_is_read_from_a_stream_through_its_filters() {
        let d = doc(
            "[4 0 R]",
            &[
                annot("5 0 R"),
                stream("/Type /3D /Subtype /PRC /OnInstantiate 6 0 R", b"PRC"),
                stream("/Filter /ASCIIHexDecode", b"7363656e652e757064617465282029>"),
            ],
        );
        assert_eq!(model_3d_script(&d, 0, 0), Ok(Some("scene.update( )".into())));
    }

    #[test]
    fn a_string_script_is_read_and_an_empty_or_missing_one_is_none() {
        let d = doc("[4 0 R]", &[annot("5 0 R"), stream("/Type /3D /Subtype /PRC /OnInstantiate (runtime.setView\\(0\\);)", b"PRC")]);
        assert_eq!(model_3d_script(&d, 0, 0), Ok(Some("runtime.setView(0);".into())));
        let d = doc("[4 0 R]", &[annot("5 0 R"), stream("/Type /3D /Subtype /PRC /OnInstantiate (  )", b"PRC")]);
        assert_eq!(model_3d_script(&d, 0, 0), Ok(None));
        let d = doc("[4 0 R]", &[annot("5 0 R"), stream("/Type /3D /Subtype /PRC", b"PRC")]);
        assert_eq!(model_3d_script(&d, 0, 0), Ok(None));
    }

    #[test]
    fn every_view_is_listed_in_order_with_none_for_a_u3d_path() {
        let va = "/VA [<< /XN (A) /MS /M /C2W [1 0 0 0 1 0 0 0 1 0 0 0] >> << /XN (B) /MS /U3D /U3DPath (x) >> 6 0 R]";
        let d = doc(
            "[4 0 R]",
            &[
                annot("5 0 R"),
                stream(&format!("/Type /3D /Subtype /PRC {va}"), b"PRC"),
                b"<< /XN (C) /MS /M /C2W [1 0 0 0 1 0 0 0 1 0 0 9] >>".to_vec(),
            ],
        );
        let views = model_3d_views(&d, 0, 0).expect("views");
        let names: Vec<_> = views.iter().map(|v| v.as_ref().and_then(|v| v.name.clone())).collect();
        assert_eq!(names, vec![Some("A".into()), None, Some("C".into())]);
        assert_eq!(views[2].as_ref().map(|v| v.c2w[11]), Some(9.0));
    }

    #[test]
    fn a_non_3d_annotation_is_refused() {
        let d = doc("[<< /Subtype /Square /Rect [0 0 1 1] >>]", &[]);
        assert!(model_3d_script(&d, 0, 0).is_err());
        assert!(model_3d_views(&d, 0, 0).is_err());
    }
}
