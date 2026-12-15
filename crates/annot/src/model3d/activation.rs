//! Android adaptation (#1180): when and how a 3D model comes alive on the page. A 3D
//! annotation says so in `/3DA` (ISO 32000-2 Table 310), `/3DI` and `/3DB` (Table 309); a rich
//! media one in `/RichMediaSettings` (§13.7.2, `/Activation`, `/Deactivation` and the activation's
//! `/Presentation`).

use super::richmedia;
use super::{AnnotError, Dict, Document, Object, annots, page_ref};

/// When the model comes alive.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Activate3d {
    /// When the reader asks (`/XA`, the default).
    Explicit,
    /// When the page opens (`/PO`).
    PageOpen,
    /// When the page becomes visible (`/PV`).
    PageVisible,
}

/// When it goes back to its picture.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Deactivate3d {
    /// When the reader asks (`/XD`).
    Explicit,
    /// When the page closes (`/PC`).
    PageClose,
    /// When the page stops being visible (`/PI`).
    PageInvisible,
}

/// How the file asks a 3D model to be shown on its page.
#[derive(Debug, Clone, PartialEq)]
pub struct Model3dActivation {
    pub activate: Activate3d,
    pub deactivate: Deactivate3d,
    /// `/3DI`: whether the reader may turn the model; a non-interactive model is moved only by
    /// views and scripts. Rich media models are always interactive.
    pub interactive: bool,
    /// `/TB` or `/Toolbar`: show the model's toolbar when it is alive.
    pub toolbar: bool,
    /// `/NP` or `/NavigationPane`: show the parts list (model tree) when it is alive.
    pub parts_pane: bool,
    /// `/Transparent`: the page shows through the model's background.
    pub transparent: bool,
    /// `/Style /Windowed`: the model is shown in its own window rather than in the page.
    pub windowed: bool,
    /// The box the live model is drawn in, in the page's user space (`x0 < x1`, `y0 < y1`): the
    /// `/3DB` view box placed in the annotation's `/Rect`, else the whole `/Rect`.
    pub view_box: [f64; 4],
}

/// How the model of the annotation at `/Annots` position `index` on 0-based `page` comes alive.
///
/// # Errors
/// [`AnnotError::NoSuchAnnotation`] when there is no annotation there; [`AnnotError::Invalid`]
/// when it shows no 3D model.
pub fn model_3d_activation(doc: &Document, page: usize, index: usize) -> Result<Model3dActivation, AnnotError> {
    let list = annots(doc, page_ref(doc, page)?);
    let entry = list.get(index).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    let annot = doc.dict(entry).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    if !richmedia::shows_model(doc, &annot) {
        return Err(AnnotError::Invalid(format!("annotation {} on page {} is not a 3D annotation", index.saturating_add(1), page.saturating_add(1))));
    }
    let rect = numbers(doc, annot.get(b"Rect"));
    let rect = match rect.as_slice() {
        [a, b, c, d] => [a.min(*c), b.min(*d), a.max(*c), b.max(*d)],
        _ => [0.0; 4],
    };
    let flag = |d: Option<&Dict>, key: &[u8], default: bool| match d.and_then(|d| d.get(key)).map(|v| doc.resolve(v)).as_deref() {
        Some(Object::Bool(b)) => *b,
        _ => default,
    };
    if annot.name(b"Subtype") == Some(b"RichMedia") {
        let on = richmedia::activation(doc, &annot);
        let off = richmedia::deactivation(doc, &annot);
        let presentation = on.as_ref().and_then(|a| a.get(b"Presentation")).and_then(|p| doc.dict(p));
        let p = presentation.as_ref();
        return Ok(Model3dActivation {
            activate: activate(on.as_ref().and_then(|a| a.name(b"Condition"))),
            deactivate: deactivate(off.as_ref().and_then(|d| d.name(b"Condition")), Deactivate3d::Explicit),
            interactive: true,
            toolbar: flag(p, b"Toolbar", true),
            parts_pane: flag(p, b"NavigationPane", false),
            transparent: flag(p, b"Transparent", false),
            windowed: p.and_then(|p| p.name(b"Style")) == Some(b"Windowed"),
            view_box: rect,
        });
    }
    let a = annot.get(b"3DA").and_then(|a| doc.dict(a));
    let a = a.as_ref();
    // `/3DB` is in the target space, whose origin is the middle of `/Rect`; the box drawn in
    // is kept inside `/Rect`
    let (cx, cy) = ((rect[0] + rect[2]) / 2.0, (rect[1] + rect[3]) / 2.0);
    let view_box = match numbers(doc, annot.get(b"3DB")).as_slice() {
        [a, b, c, d] => {
            let b = [cx + a.min(*c), cy + b.min(*d), cx + a.max(*c), cy + b.max(*d)];
            let b = [b[0].max(rect[0]), b[1].max(rect[1]), b[2].min(rect[2]), b[3].min(rect[3])];
            if b[0] < b[2] && b[1] < b[3] { b } else { rect }
        }
        _ => rect,
    };
    Ok(Model3dActivation {
        activate: activate(a.and_then(|a| a.name(b"A"))),
        deactivate: deactivate(a.and_then(|a| a.name(b"D")), Deactivate3d::PageInvisible),
        interactive: flag(Some(&annot), b"3DI", true),
        toolbar: flag(a, b"TB", true),
        parts_pane: flag(a, b"NP", false),
        transparent: flag(a, b"Transparent", false),
        windowed: a.and_then(|a| a.name(b"Style")) == Some(b"Windowed"),
        view_box,
    })
}

fn activate(name: Option<&[u8]>) -> Activate3d {
    match name {
        Some(b"PO") => Activate3d::PageOpen,
        Some(b"PV") => Activate3d::PageVisible,
        _ => Activate3d::Explicit,
    }
}

fn deactivate(name: Option<&[u8]>, default: Deactivate3d) -> Deactivate3d {
    match name {
        Some(b"XD") => Deactivate3d::Explicit,
        Some(b"PC") => Deactivate3d::PageClose,
        Some(b"PI") => Deactivate3d::PageInvisible,
        _ => default,
    }
}

fn numbers(doc: &Document, o: Option<&Object>) -> Vec<f64> {
    o.map(|o| doc.resolve(o))
        .and_then(|a| a.as_array().map(|a| a.iter().filter_map(|x| doc.resolve(x).as_f64()).filter(|x| x.is_finite()).collect()))
        .unwrap_or_default()
}
