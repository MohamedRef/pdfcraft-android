//! Android adaptation (#1165): the cross sections a 3D annotation's opening view cuts the model
//! with (`/SA`, ISO 32000-2 §13.6.4.5, Table 320) and the animation style of its 3D stream
//! (`/AN`, §13.6.3, Table 313), so a viewer can open the model cut and play it as the file asks.

use super::lookup::{annots, page_ref};
use super::model3d::opening_view;
use super::{AnnotError, Dict, Document, Object};

/// One cutting plane of a view (a 3D cross section dictionary).
#[derive(Debug, Clone, PartialEq)]
pub struct Section3d {
    /// `/C`: a point on the plane, world space. Default the origin.
    pub centre: [f64; 3],
    /// `/O`: the plane's orientation. Exactly one entry is `None`: the plane starts
    /// perpendicular to that axis, cutting away the positive side, and the other two are turns
    /// in degrees about their axes, applied in the array's order. Default `[None, 0, 0]`.
    pub orientation: [Option<f64>; 3],
    /// `/PO`: how opaque the plane is drawn, 0..1. Default 0.5.
    pub plane_opacity: f64,
    /// `/PC`: the plane's colour, RGB 0..1. Default white.
    pub plane_colour: [f64; 3],
    /// `/IV`: whether the line where the plane meets the model is drawn. Default false.
    pub intersection_visible: bool,
    /// `/IC`: that line's colour, RGB 0..1. Default green.
    pub intersection_colour: [f64; 3],
}

impl Default for Section3d {
    fn default() -> Self {
        Section3d {
            centre: [0.0; 3],
            orientation: [None, Some(0.0), Some(0.0)],
            plane_opacity: 0.5,
            plane_colour: [1.0; 3],
            intersection_visible: false,
            intersection_colour: [0.0, 1.0, 0.0],
        }
    }
}

impl Section3d {
    /// The plane as a unit normal `n` and offset `d`: the model is kept where `n·p <= d` and cut
    /// away where `n·p > d`.
    #[must_use]
    pub fn plane(&self) -> ([f64; 3], f64) {
        let axis = self.orientation.iter().position(Option::is_none).unwrap_or(0);
        let mut n = [0.0; 3];
        n[axis] = 1.0;
        for (i, turn) in self.orientation.iter().enumerate() {
            if let Some(deg) = turn {
                n = rotate(n, i, deg.to_radians());
            }
        }
        let len = n.iter().map(|x| x * x).sum::<f64>().sqrt();
        let n = if len.is_finite() && len > 0.0 { n.map(|x| x / len) } else { [1.0, 0.0, 0.0] };
        (n, n.iter().zip(self.centre).map(|(a, b)| a * b).sum())
    }
}

/// `v` turned by `angle` radians about world axis `axis` (0 x, 1 y, 2 z), right-handed.
fn rotate(v: [f64; 3], axis: usize, angle: f64) -> [f64; 3] {
    let (s, c) = angle.sin_cos();
    let [x, y, z] = v;
    match axis {
        0 => [x, y * c - z * s, y * s + z * c],
        1 => [x * c + z * s, y, -x * s + z * c],
        _ => [x * c - y * s, x * s + y * c, z],
    }
}

/// How a model's own animation plays (`/AN /Subtype`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AnimationKind {
    /// Not played.
    None,
    /// Start to end, then again from the start.
    Linear,
    /// Start to end, then back to the start.
    Oscillating,
}

/// A 3D stream's animation style dictionary.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Animation3d {
    pub kind: AnimationKind,
    /// `/PC`: how many times it plays; negative plays for ever. Default 0.
    pub play_count: i64,
    /// `/TM`: how much faster than real time it plays. Default 1.
    pub time_multiplier: f64,
}

/// The cross sections the opening view of the 3D annotation at `/Annots` position `index` on
/// 0-based `page` cuts with; empty when it gives none.
///
/// # Errors
/// As [`super::model_3d_scene`] for a missing or non-3D annotation.
pub fn model_3d_sections(doc: &Document, page: usize, index: usize) -> Result<Vec<Section3d>, AnnotError> {
    let annot = annot_3d(doc, page, index)?;
    let Some(view) = opening_view(doc, &annot).0 else { return Ok(Vec::new()) };
    let Some(list) = view.as_dict().and_then(|v| v.get(b"SA")).map(|a| doc.resolve(a)) else { return Ok(Vec::new()) };
    Ok(list.as_array().map(|a| a.iter().filter_map(|s| section(doc, &doc.resolve(s))).collect()).unwrap_or_default())
}

/// The animation style of the 3D stream of the annotation at `/Annots` position `index` on
/// 0-based `page`, when its stream names one.
///
/// # Errors
/// As [`model_3d_sections`].
pub fn model_3d_animation(doc: &Document, page: usize, index: usize) -> Result<Option<Animation3d>, AnnotError> {
    let annot = annot_3d(doc, page, index)?;
    let Some(stream) = super::model3d::stream_of(doc, &annot) else { return Ok(None) };
    let Object::Stream(s) = stream.as_ref() else { return Ok(None) };
    let Some(an) = s.dict.get(b"AN").map(|a| doc.resolve(a)) else { return Ok(None) };
    let Some(an) = an.as_dict() else { return Ok(None) };
    let kind = match an.name(b"Subtype") {
        Some(b"L") | Some(b"Linear") => AnimationKind::Linear,
        Some(b"O") | Some(b"Oscillating") => AnimationKind::Oscillating,
        _ => AnimationKind::None,
    };
    let play_count = an.get(b"PC").and_then(|p| doc.resolve(p).as_int()).unwrap_or(0);
    let time_multiplier = an.get(b"TM").and_then(|t| doc.resolve(t).as_f64()).filter(|t| t.is_finite() && *t > 0.0).unwrap_or(1.0);
    Ok(Some(Animation3d { kind, play_count, time_multiplier }))
}

fn annot_3d(doc: &Document, page: usize, index: usize) -> Result<Dict, AnnotError> {
    let list = annots(doc, page_ref(doc, page)?);
    let entry = list.get(index).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    let annot = doc.dict(entry).ok_or(AnnotError::NoSuchAnnotation { page, index })?;
    // #1179: rich media 3D models are read the same way
    if !super::model3d::shows_model(doc, &annot) {
        return Err(AnnotError::Invalid(format!("annotation {} on page {} is not a 3D annotation", index.saturating_add(1), page.saturating_add(1))));
    }
    Ok(annot)
}

fn section(doc: &Document, o: &Object) -> Option<Section3d> {
    let d = o.as_dict()?;
    let mut out = Section3d::default();
    let array = |key: &[u8]| d.get(key).map(|a| doc.resolve(a)).and_then(|a| a.as_array().cloned());
    if let Some(c) = array(b"C").map(|a| a.iter().filter_map(|x| doc.resolve(x).as_f64()).filter(|x| x.is_finite()).collect::<Vec<_>>())
        && let Ok(c) = <[f64; 3]>::try_from(c)
    {
        out.centre = c;
    }
    if let Some(o) = array(b"O").filter(|a| a.len() == 3) {
        let turns: Vec<Option<f64>> = o
            .iter()
            .map(|x| {
                let x = doc.resolve(x);
                if matches!(x.as_ref(), Object::Null) { None } else { x.as_f64().filter(|v| v.is_finite()).or(Some(0.0)) }
            })
            .collect();
        if turns.iter().filter(|t| t.is_none()).count() == 1 {
            out.orientation = [turns[0], turns[1], turns[2]];
        }
    }
    if let Some(po) = d.get(b"PO").and_then(|p| doc.resolve(p).as_f64()).filter(|p| p.is_finite()) {
        out.plane_opacity = po.clamp(0.0, 1.0);
    }
    if let Some(pc) = array(b"PC").and_then(|a| rgb(doc, &a)) {
        out.plane_colour = pc;
    }
    if let Some(Object::Bool(iv)) = d.get(b"IV").map(|v| doc.resolve(v)).as_deref() {
        out.intersection_visible = *iv;
    }
    if let Some(ic) = array(b"IC").and_then(|a| rgb(doc, &a)) {
        out.intersection_colour = ic;
    }
    Some(out)
}

/// A colour array `[/DeviceRGB r g b]` (or `[r g b]`), components clamped to 0..1.
fn rgb(doc: &Document, a: &[Object]) -> Option<[f64; 3]> {
    let numbers: Vec<f64> = a.iter().filter_map(|x| doc.resolve(x).as_f64()).filter(|x| x.is_finite()).map(|x| x.clamp(0.0, 1.0)).collect();
    <[f64; 3]>::try_from(numbers).ok()
}

#[cfg(test)]
#[path = "model3d_sections_tests.rs"]
mod tests;
