//! Android adaptation (#1179): 3D models placed in rich media annotations (ISO 32000-2 §13.7.2,
//! PDF 1.7 extension level 3), as LaTeX's media9 and other tools write them. The model is the
//! embedded file of the chosen configuration's 3D instance, and the views are the content's
//! `/Views`; everything else about the model is read as for a 3D annotation.

use std::sync::Arc;

use super::Model3dKind;
use super::{Dict, Document, Object};

/// Whether `annot` is a rich media annotation whose content is a 3D model.
pub(super) fn is_rich_media_3d(doc: &Document, annot: &Dict) -> bool {
    annot.name(b"Subtype") == Some(b"RichMedia") && instance(doc, annot).is_some()
}

/// Whether `annot` shows a 3D model: a 3D annotation, or a rich media one holding a 3D instance.
pub(crate) fn shows_model(doc: &Document, annot: &Dict) -> bool {
    annot.name(b"Subtype") == Some(b"3D") || is_rich_media_3d(doc, annot)
}

/// The `/RichMediaSettings /Activation` dictionary, when there is one.
pub(super) fn activation(doc: &Document, annot: &Dict) -> Option<Dict> {
    let settings = doc.dict(annot.get(b"RichMediaSettings")?)?;
    doc.dict(settings.get(b"Activation")?)
}

/// The `/RichMediaSettings /Deactivation` dictionary, when there is one.
pub(super) fn deactivation(doc: &Document, annot: &Dict) -> Option<Dict> {
    let settings = doc.dict(annot.get(b"RichMediaSettings")?)?;
    doc.dict(settings.get(b"Deactivation")?)
}

/// The configuration the annotation activates: `/Activation /Configuration` when it names one
/// of `/Configurations` that holds a 3D instance, else the first configuration that does.
fn configuration(doc: &Document, annot: &Dict) -> Option<Dict> {
    let content = doc.dict(annot.get(b"RichMediaContent")?)?;
    let list = doc.resolve(content.get(b"Configurations")?);
    let list = list.as_array()?;
    let chosen = activation(doc, annot).and_then(|a| a.get(b"Configuration").cloned());
    let named = chosen.and_then(|c| match &c {
        // the same object as one of the list, by reference or (for direct dictionaries) by value
        Object::Ref(r) => list.iter().find(|o| o.as_ref() == Some(*r)).and_then(|o| doc.dict(o)),
        other => doc.dict(other),
    });
    named
        .filter(|c| three_d_instance(doc, c).is_some())
        .or_else(|| list.iter().filter_map(|c| doc.dict(c)).find(|c| three_d_instance(doc, c).is_some()))
}

/// The first 3D instance (`/Subtype /3D`) of a configuration whose own `/Subtype`, when given,
/// is `/3D` too.
fn three_d_instance(doc: &Document, config: &Dict) -> Option<Dict> {
    if config.name(b"Subtype").is_some_and(|s| s != b"3D") {
        return None;
    }
    let list = doc.resolve(config.get(b"Instances")?);
    list.as_array()?.iter().filter_map(|i| doc.dict(i)).find(|i| i.name(b"Subtype") == Some(b"3D") && i.get(b"Asset").is_some())
}

/// The 3D instance the annotation shows.
fn instance(doc: &Document, annot: &Dict) -> Option<Dict> {
    three_d_instance(doc, &configuration(doc, annot)?)
}

/// The embedded file stream of the instance's `/Asset` file specification (`/EF /UF`, else
/// `/EF /F`), unresolved past that: the caller refuses anything that is not a stream.
pub(super) fn asset_stream(doc: &Document, annot: &Dict) -> Option<Arc<Object>> {
    let spec = doc.dict(instance(doc, annot)?.get(b"Asset")?)?;
    let files = doc.dict(spec.get(b"EF")?)?;
    let file = files.get(b"UF").or_else(|| files.get(b"F"))?;
    Some(doc.resolve(file))
}

/// The asset's file name (`/UF`, else `/F`), for telling its format when the bytes don't.
pub(super) fn asset_name(doc: &Document, annot: &Dict) -> Option<String> {
    let spec = doc.dict(instance(doc, annot)?.get(b"Asset")?)?;
    let name = spec.get(b"UF").or_else(|| spec.get(b"F")).map(|n| doc.resolve(n))?;
    name.as_string().map(super::PdfString::to_text)
}

/// The format of a model file from its first bytes (PRC files start `PRC`, U3D files with the
/// file header block type `0x00443355`, little-endian), else from its name's extension.
pub(super) fn kind_of(data: &[u8], name: Option<&str>) -> Option<Model3dKind> {
    if data.starts_with(b"PRC") {
        return Some(Model3dKind::Prc);
    }
    if data.starts_with(b"U3D\0") {
        return Some(Model3dKind::U3d);
    }
    let ext = name?.rsplit_once('.')?.1.to_ascii_lowercase();
    match ext.as_str() {
        "prc" => Some(Model3dKind::Prc),
        "u3d" => Some(Model3dKind::U3d),
        _ => None,
    }
}

/// The content's `/Views` and the one activation opens on (`/Activation /View`: a view of the
/// list, or an index into it), else the first.
pub(super) fn views(doc: &Document, annot: &Dict) -> (Vec<Arc<Object>>, Option<Arc<Object>>) {
    let content = annot.get(b"RichMediaContent").and_then(|c| doc.dict(c));
    let views: Vec<Arc<Object>> = content
        .as_ref()
        .and_then(|c| c.get(b"Views"))
        .map(|v| doc.resolve(v))
        .and_then(|a| a.as_array().map(|a| a.iter().map(|x| doc.resolve(x)).collect()))
        .unwrap_or_default();
    let chosen = activation(doc, annot).and_then(|a| a.get(b"View").cloned()).and_then(|v| {
        let v = doc.resolve(&v);
        match v.as_ref() {
            Object::Dict(_) => Some(v.clone()),
            Object::Int(i) => usize::try_from(*i).ok().and_then(|i| views.get(i).cloned()),
            _ => None,
        }
    });
    let chosen = chosen.or_else(|| views.first().cloned());
    (views, chosen)
}

#[cfg(test)]
#[path = "richmedia_tests.rs"]
mod tests;
