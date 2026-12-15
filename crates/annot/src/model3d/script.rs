//! Android adaptation (#1167): what a 3D stream gives a script that sets up the view: its
//! `/OnInstantiate` JavaScript (ISO 32000-2 §13.6.3, Table 311) and every view of its `/VA`, which
//! the script can show by index or name (`runtime.setView`).

use super::super::lookup::{annots, page_ref};
use super::{AnnotError, Document, Object, PdfString, View3d, read_view, stream_of};

/// Longest `/OnInstantiate` script read, in bytes; the script runner refuses less than this.
pub const MAX_3D_SCRIPT_BYTES: usize = 1 << 20;

/// The 3D stream of the 3D annotation at `/Annots` position `index` on 0-based `page`, when it
/// has one.
fn stream_dict(doc: &Document, page: usize, index: usize) -> Result<Option<std::sync::Arc<Object>>, AnnotError> {
    let list = annots(doc, page_ref(doc, page)?);
    let entry = list.get(index).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    let annot = doc.dict(entry).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    if annot.name(b"Subtype") != Some(b"3D") {
        return Err(AnnotError::Invalid(format!("annotation {} on page {} is not a 3D annotation", index.saturating_add(1), page.saturating_add(1))));
    }
    Ok(stream_of(doc, &annot).filter(|s| matches!(s.as_ref(), Object::Stream(_))))
}

/// The `/OnInstantiate` JavaScript of the 3D annotation at `/Annots` position `index` on 0-based
/// `page`: `None` when its stream has none, or it is empty or can't be decoded within
/// [`MAX_3D_SCRIPT_BYTES`]. A stream or a string is read as a PDF text string would be.
///
/// # Errors
/// [`AnnotError::NoSuchAnnotation`] or [`AnnotError::Invalid`] when there is no 3D annotation there.
pub fn model_3d_script(doc: &Document, page: usize, index: usize) -> Result<Option<String>, AnnotError> {
    let Some(stream) = stream_dict(doc, page, index)? else { return Ok(None) };
    let Object::Stream(s) = stream.as_ref() else { return Ok(None) };
    let Some(script) = s.dict.get(b"OnInstantiate").map(|o| doc.resolve(o)) else { return Ok(None) };
    let bytes = match script.as_ref() {
        Object::Stream(js) => match doc.with_direct_parms(js).decoded_within(MAX_3D_SCRIPT_BYTES) {
            Ok(b) => b,
            Err(_) => return Ok(None),
        },
        Object::String(js) if js.bytes.len() <= MAX_3D_SCRIPT_BYTES => js.bytes.clone(),
        _ => return Ok(None),
    };
    let text = PdfString::literal(bytes).to_text();
    Ok((!text.trim().is_empty()).then_some(text))
}

/// Every view in the 3D stream's `/VA`, in order, for the 3D annotation at `/Annots` position
/// `index` on 0-based `page`; `None` for a view this reader does not understand (a U3D path).
///
/// # Errors
/// As [`model_3d_script`].
pub fn model_3d_views(doc: &Document, page: usize, index: usize) -> Result<Vec<Option<View3d>>, AnnotError> {
    let Some(stream) = stream_dict(doc, page, index)? else { return Ok(Vec::new()) };
    let Object::Stream(s) = stream.as_ref() else { return Ok(Vec::new()) };
    let views = s.dict.get(b"VA").map(|v| doc.resolve(v));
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
