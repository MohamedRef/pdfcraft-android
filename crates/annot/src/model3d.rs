//! Reading the model a 3D annotation shows (ISO 32000-2 §13.6.3 and §13.6.4): its `/3DD` is a
//! 3D stream, or a 3D reference dictionary naming the stream another annotation shares.

use super::lookup::{annots, page_ref};
use super::threed::MAX_MODEL_BYTES;
use super::{AnnotError, Dict, Document, Object, PdfString};

/// The format of a 3D stream, from its `/Subtype`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Model3dKind {
    /// Product Representation Compact (ISO 14739-1).
    Prc,
    /// Universal 3D (ECMA-363).
    U3d,
}

/// A 3D annotation's model: its format and the decoded stream.
#[derive(Debug, Clone, PartialEq)]
pub struct Model3d {
    pub kind: Model3dKind,
    pub data: Vec<u8>,
}

/// The `/Annots` positions of the 3D annotations on 0-based `page`, in order.
///
/// # Errors
/// [`AnnotError::NoPageTree`] or [`AnnotError::NoSuchPage`].
pub fn model_3d_annotations(doc: &Document, page: usize) -> Result<Vec<usize>, AnnotError> {
    let list = annots(doc, page_ref(doc, page)?);
    Ok(list.iter().enumerate().filter(|(_, a)| doc.dict(a).is_some_and(|d| richmedia::shows_model(doc, &d))).map(|(i, _)| i).collect())
}

/// The model of the 3D annotation at `/Annots` position `index` on 0-based `page`, decoded.
///
/// # Errors
/// [`AnnotError::NoSuchAnnotation`] when there is no annotation there; [`AnnotError::Invalid`]
/// when it is not a 3D annotation, has no readable 3D stream, names a format other than PRC or
/// U3D, or decodes past [`MAX_MODEL_BYTES`].
pub fn model_3d(doc: &Document, page: usize, index: usize) -> Result<Model3d, AnnotError> {
    let list = annots(doc, page_ref(doc, page)?);
    let entry = list.get(index).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    let annot = doc.dict(entry).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    let at = || format!("annotation {} on page {}", index.saturating_add(1), page.saturating_add(1));
    if !richmedia::shows_model(doc, &annot) {
        return Err(AnnotError::Invalid(format!("{} is not a 3D annotation", at())));
    }
    let stream = stream_of(doc, &annot).ok_or_else(|| AnnotError::Invalid(format!("{} has no 3D stream", at())))?;
    let Object::Stream(s) = stream.as_ref() else {
        return Err(AnnotError::Invalid(format!("{} has no 3D stream", at())));
    };
    if richmedia::is_rich_media_3d(doc, &annot) {
        // an embedded file: its `/Subtype` is a media type, so the bytes say what it is
        let data = doc
            .with_direct_parms(s)
            .decoded_within(MAX_MODEL_BYTES)
            .map_err(|e| AnnotError::Invalid(format!("{}'s 3D file could not be decoded: {e}", at())))?;
        let kind = richmedia::kind_of(&data, richmedia::asset_name(doc, &annot).as_deref())
            .ok_or_else(|| AnnotError::Invalid(format!("{}'s 3D file is of an unknown format", at())))?;
        return Ok(Model3d { kind, data });
    }
    let kind = match s.dict.name(b"Subtype") {
        Some(b"PRC") => Model3dKind::Prc,
        Some(b"U3D") => Model3dKind::U3d,
        other => {
            let name = other.map_or_else(|| "none".to_owned(), |n| String::from_utf8_lossy(n).into_owned());
            return Err(AnnotError::Invalid(format!("{}'s 3D stream is of an unknown format ({name})", at())));
        }
    };
    let data = doc
        .with_direct_parms(s)
        .decoded_within(MAX_MODEL_BYTES)
        .map_err(|e| AnnotError::Invalid(format!("{}'s 3D stream could not be decoded: {e}", at())))?;
    Ok(Model3d { kind, data })
}

/// Android adaptation (#1161): where a 3D annotation sits and the view it opens on, so a viewer
/// can draw the model over its box from the angle the file's author chose.
#[derive(Debug, Clone, PartialEq)]
pub struct Model3dScene {
    /// The annotation's `/Rect`, in the page's user space, normalised (`x0 < x1`, `y0 < y1`).
    pub rect: [f64; 4],
    /// The view it opens on, when the file names one this reader understands.
    pub view: Option<View3d>,
    /// The views the 3D stream lists (`/VA`) that this reader understands, in order: a viewer's
    /// list of saved views.
    pub views: Vec<View3d>,
}

/// One entry of a view's node list (`/NA`, ISO 32000-2 Table 320): how that view shows the
/// model part named `/N`.
#[derive(Debug, Clone, PartialEq)]
pub struct Node3d {
    /// `/N`, the part's name as the 3D data names it.
    pub name: String,
    /// `/V`: whether it is shown; `None` when the view doesn't say.
    pub visible: Option<bool>,
    /// `/O`: its opacity, 0..1; `None` when the view doesn't say.
    pub opacity: Option<f64>,
}

/// A 3D view dictionary (ISO 32000-2 §13.6.4, Table 315) whose camera is given as a matrix
/// (`/MS /M`). Views positioned by a U3D path (`/MS /U3D`) are not read.
#[derive(Debug, Clone, PartialEq)]
pub struct View3d {
    /// `/XN`, the view's name, when it has one.
    pub name: Option<String>,
    /// `/C2W`: the camera's axes x, y, z and position in world space, twelve numbers, column by
    /// column. The camera looks along its z axis.
    pub c2w: [f64; 12],
    /// `/CO`: how far along its z axis the camera's centre of orbit lies.
    pub orbit_distance: Option<f64>,
    /// The projection (`/P`): `Some(fov)` in degrees for perspective, `None` for orthographic or
    /// when the view gives none.
    pub fov: Option<f64>,
    /// `/P /O`: an orthographic projection.
    pub orthographic: bool,
    /// Named projection binding from /PS or /OB (width, height, smaller or larger side).
    pub projection_axis: Option<&'static str>,
    /// Model units across the bound side of an orthographic view.
    pub ortho_span: Option<f64>,
    /// `/BG /C`: the background colour, RGB 0..1.
    pub background: Option<[f64; 3]>,
    /// `/NA`: how the view shows each part it names.
    pub nodes: Vec<Node3d>,
    /// `/LS /Subtype`: the lighting scheme's name (ISO 32000-2 Table 320), as written.
    pub lighting: Option<String>,
    /// `/RM`: how the model is drawn (ISO 32000-2 §13.6.4.4).
    pub render_mode: Option<RenderMode3d>,
}

/// Android adaptation (#1164): a 3D render mode dictionary (ISO 32000-2 Table 318).
#[derive(Debug, Clone, PartialEq)]
pub struct RenderMode3d {
    /// `/Subtype`, as written: `Solid`, `Wireframe`, `Illustration` and the rest of Table 319.
    pub subtype: String,
    /// `/AC`: the auxiliary colour (lines, points), DeviceRGB 0..1.
    pub aux_colour: Option<[f64; 3]>,
    /// `/FC`: the face colour, DeviceRGB 0..1; `None` also for `/BG` (the background colour).
    pub face_colour: Option<[f64; 3]>,
    /// `/O`: the opacity of see-through faces, 0..1.
    pub opacity: Option<f64>,
    /// `/CV`: the crease angle in degrees past which an edge is drawn as an outline.
    pub crease: Option<f64>,
}

/// Where the 3D annotation at `/Annots` position `index` on 0-based `page` sits, and the view it
/// opens on: the annotation's `/3DV` (a view, an index or name in the stream's `/VA`, or `/F`,
/// `/L`, `/D`), else the stream's `/DV`, else the first of `/VA`.
///
/// # Errors
/// As [`model_3d`] for a missing or non-3D annotation.
pub fn model_3d_scene(doc: &Document, page: usize, index: usize) -> Result<Model3dScene, AnnotError> {
    let list = annots(doc, page_ref(doc, page)?);
    let entry = list.get(index).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    let annot = doc.dict(entry).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    if !richmedia::shows_model(doc, &annot) {
        return Err(AnnotError::Invalid(format!("annotation {} on page {} is not a 3D annotation", index.saturating_add(1), page.saturating_add(1))));
    }
    let numbers = |o: Option<&Object>| -> Vec<f64> {
        o.map(|o| doc.resolve(o))
            .and_then(|a| a.as_array().map(|a| a.iter().filter_map(|x| doc.resolve(x).as_f64()).filter(|x| x.is_finite()).collect()))
            .unwrap_or_default()
    };
    let r = numbers(annot.get(b"Rect"));
    let rect = match r.as_slice() {
        [a, b, c, d] => [a.min(*c), b.min(*d), a.max(*c), b.max(*d)],
        _ => [0.0; 4],
    };
    let (chosen, views) = opening_view(doc, &annot);
    let view = chosen.as_ref().and_then(|v| read_view(doc, v));
    let views = views.iter().filter_map(|v| read_view(doc, v)).collect();
    Ok(Model3dScene { rect, view, views })
}

/// A 3D view dictionary read as a [`View3d`], when its camera is given as a matrix.
fn read_view(doc: &Document, v: &Object) -> Option<View3d> {
    let numbers = |o: Option<&Object>| -> Vec<f64> {
        o.map(|o| doc.resolve(o))
            .and_then(|a| a.as_array().map(|a| a.iter().filter_map(|x| doc.resolve(x).as_f64()).filter(|x| x.is_finite()).collect()))
            .unwrap_or_default()
    };
    let d = v.as_dict()?;
    if d.name(b"MS").is_some_and(|ms| ms != b"M") {
        return None;
    }
    let c2w: [f64; 12] = numbers(d.get(b"C2W")).try_into().ok()?;
    let projection = d.get(b"P").map(|p| doc.resolve(p));
    let projection = projection.as_ref().and_then(|p| p.as_dict());
    let orthographic = projection.is_some_and(|p| p.name(b"Subtype") == Some(b"O"));
    // ISO 32000-1, Table 305. Numeric /PS and /Absolute use page units, not a
    // side of the viewport. Leave those on the reader's default scale.
    let projection_axis = projection.and_then(|p| {
        let binding = p.get(if orthographic { b"OB" } else { b"PS" }).map(|v| doc.resolve(v));
        match binding.as_ref().and_then(|v| v.as_name()) {
            Some(b"Min") => Some("Min"),
            Some(b"Max") => Some("Max"),
            Some(b"H") => Some("H"),
            Some(b"W") => Some("W"),
            None if binding.is_none() && !orthographic => Some("W"),
            _ => None,
        }
    });
    let ortho_span = projection
        .filter(|_| orthographic && projection_axis.is_some())
        .and_then(|p| p.get(b"OS"))
        .and_then(|v| doc.resolve(v).as_f64())
        .map(f64::recip)
        .filter(|s| s.is_finite() && *s > 0.0);
    let fov = projection
        .filter(|_| !orthographic)
        .and_then(|p| p.get(b"FOV"))
        .and_then(|f| doc.resolve(f).as_f64())
        .filter(|f| f.is_finite() && *f > 0.0 && *f < 180.0);
    let background =
        d.get(b"BG").map(|b| doc.resolve(b)).and_then(|b| b.as_dict().map(|b| numbers(b.get(b"C")))).and_then(|c| <[f64; 3]>::try_from(c).ok());
    let name = d.get(b"XN").map(|x| doc.resolve(x)).and_then(|x| x.as_string().map(PdfString::to_text));
    let orbit_distance = d.get(b"CO").and_then(|c| doc.resolve(c).as_f64()).filter(|c| c.is_finite() && *c > 0.0);
    let sub_dict = |key: &[u8]| d.get(key).map(|o| doc.resolve(o)).filter(|o| o.as_dict().is_some());
    let lighting = sub_dict(b"LS").and_then(|ls| ls.as_dict().and_then(|ls| ls.name(b"Subtype")).map(|n| String::from_utf8_lossy(n).into_owned()));
    let render_mode = sub_dict(b"RM").and_then(|rm| {
        let rm = rm.as_dict()?;
        let subtype = String::from_utf8_lossy(rm.name(b"Subtype")?).into_owned();
        let rgb = |key: &[u8]| <[f64; 3]>::try_from(numbers(rm.get(key))).ok().map(|c| c.map(|x| x.clamp(0.0, 1.0)));
        let number = |key: &[u8]| rm.get(key).and_then(|o| doc.resolve(o).as_f64()).filter(|x| x.is_finite());
        Some(RenderMode3d {
            subtype,
            aux_colour: rgb(b"AC"),
            face_colour: rgb(b"FC"),
            opacity: number(b"O").map(|o| o.clamp(0.0, 1.0)),
            crease: number(b"CV").filter(|c| *c >= 0.0 && *c <= 360.0),
        })
    });
    let nodes = d
        .get(b"NA")
        .map(|a| doc.resolve(a))
        .and_then(|a| {
            a.as_array().map(|list| {
                list.iter()
                    .filter_map(|n| {
                        let n = doc.resolve(n);
                        let n = n.as_dict()?;
                        let name = n.get(b"N").map(|x| doc.resolve(x)).and_then(|x| x.as_string().map(PdfString::to_text))?;
                        let visible = n.get(b"V").and_then(|v| match doc.resolve(v).as_ref() {
                            Object::Bool(b) => Some(*b),
                            _ => None,
                        });
                        let opacity = n.get(b"O").and_then(|o| doc.resolve(o).as_f64()).filter(|o| o.is_finite()).map(|o| o.clamp(0.0, 1.0));
                        Some(Node3d { name, visible, opacity })
                    })
                    .collect::<Vec<_>>()
            })
        })
        .unwrap_or_default();
    Some(View3d { name, c2w, orbit_distance, fov, orthographic, projection_axis, ortho_span, background, nodes, lighting, render_mode })
}

/// The view dictionary a 3D annotation opens on (its `/3DV`: a view, an index or name in the
/// stream's `/VA`, or `/F`, `/L`, `/D`; else the stream's `/DV`, else the first of `/VA`), and the
/// stream's `/VA` list. Shared by [`model_3d_scene`] and the cross sections reader (#1165).
pub(crate) fn opening_view(doc: &Document, annot: &Dict) -> (Option<std::sync::Arc<Object>>, Vec<std::sync::Arc<Object>>) {
    // #1179: a rich media model's views are its content's `/Views`, opened on `/Activation /View`
    if richmedia::is_rich_media_3d(doc, annot) {
        let (views, chosen) = richmedia::views(doc, annot);
        return (chosen, views);
    }
    let stream = stream_of(doc, annot);
    let stream_dict = stream.as_ref().and_then(|s| match s.as_ref() {
        Object::Stream(s) => Some(s.dict.clone()),
        _ => None,
    });
    let views: Vec<std::sync::Arc<Object>> = stream_dict
        .as_ref()
        .and_then(|d| d.get(b"VA"))
        .map(|v| doc.resolve(v))
        .and_then(|a| a.as_array().map(|a| a.iter().map(|x| doc.resolve(x)).collect()))
        .unwrap_or_default();
    let pick = |o: &Object| -> Option<std::sync::Arc<Object>> {
        let o = doc.resolve(o);
        match o.as_ref() {
            Object::Dict(_) => Some(o.clone()),
            Object::Int(i) => usize::try_from(*i).ok().and_then(|i| views.get(i).cloned()),
            Object::Name(n) => match n.as_slice() {
                b"F" => views.first().cloned(),
                b"L" => views.last().cloned(),
                _ => None,
            },
            Object::String(name) => views
                .iter()
                .find(|v| {
                    v.as_dict().and_then(|d| d.get(b"XN")).map(|x| doc.resolve(x)).and_then(|x| x.as_string().map(|s| s.bytes.clone())).as_deref()
                        == Some(name.bytes.as_slice())
                })
                .cloned(),
            _ => None,
        }
    };
    let default_view = || stream_dict.as_ref().and_then(|d| d.get(b"DV")).and_then(&pick).or_else(|| views.first().cloned());
    let chosen = match annot.get(b"3DV") {
        Some(o) if matches!(doc.resolve(o).as_ref(), Object::Name(n) if n.as_slice() == b"D") => default_view(),
        Some(o) => pick(o).or_else(default_view),
        None => default_view(),
    };
    (chosen, views)
}

/// What an annotation's `/3DD` names: the 3D stream itself, or the `/3D` entry of a 3D reference
/// dictionary. A reference is followed once; the caller refuses anything that is not a stream.
pub(crate) fn stream_of(doc: &Document, annot: &Dict) -> Option<std::sync::Arc<Object>> {
    if annot.name(b"Subtype") == Some(b"RichMedia") {
        return richmedia::asset_stream(doc, annot);
    }
    let obj = doc.resolve(annot.get(b"3DD")?);
    match obj.as_ref() {
        Object::Dict(d) if d.name(b"Type") == Some(b"3DRef") => Some(doc.resolve(d.get(b"3D")?)),
        _ => Some(obj),
    }
}

mod activation;
mod richmedia;
pub(crate) use richmedia::shows_model;
pub use activation::{Activate3d, Deactivate3d, Model3dActivation, model_3d_activation};
mod script;
pub use script::{MAX_3D_SCRIPT_BYTES, model_3d_script, model_3d_views};

#[cfg(test)]
mod tests;
