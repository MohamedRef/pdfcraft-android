//! Rich media 3D models (#1179) and how 3D models come alive on the page (#1180).

use std::sync::Arc;

use super::super::{
    Activate3d, Deactivate3d, Model3d, Model3dKind, model_3d, model_3d_activation, model_3d_annotations, model_3d_scene, model_3d_script,
    model_3d_views,
};
use super::kind_of;
use crate::{AnnotError, Document};

/// A one-page document whose page has `annots` as its `/Annots`, plus `extra` objects from 4 on.
fn doc(annots: &str, extra: &[Vec<u8>]) -> Document {
    let mut objs: Vec<Vec<u8>> = vec![
        b"<< /Type /Catalog /Pages 2 0 R >>".to_vec(),
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 612 792] >>".to_vec(),
        format!("<< /Type /Page /Parent 2 0 R /Annots {annots} >>").into_bytes(),
    ];
    objs.extend(extra.iter().cloned());
    let mut out = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, o) in objs.iter().enumerate() {
        offsets.push(out.len());
        out.extend_from_slice(format!("{} 0 obj\n", i + 1).as_bytes());
        out.extend_from_slice(o);
        out.extend_from_slice(b"\nendobj\n");
    }
    let xref = out.len();
    out.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objs.len() + 1).as_bytes());
    for o in offsets {
        out.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
    }
    out.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objs.len() + 1).as_bytes());
    Document::open(Arc::new(out)).expect("opens")
}

fn stream(dict: &str, body: &[u8]) -> Vec<u8> {
    let mut s = format!("<< {dict} /Length {} >>\nstream\n", body.len()).into_bytes();
    s.extend_from_slice(body);
    s.extend_from_slice(b"\nendstream");
    s
}

fn view(name: &str, z: f64) -> String {
    format!("<< /Type /3DView /XN ({name}) /MS /M /C2W [1 0 0 0 1 0 0 0 1 0 0 {z}] /CO {z} >>")
}

/// A rich media annotation the way media9 writes one: object 4, its asset file specification
/// `(model.prc)` at 5 with the embedded file at 6, the configuration at 7 and two views at 8, 9.
/// `settings` goes inside `/RichMediaSettings`.
fn media9(body: &[u8], settings: &str) -> Document {
    media9_with(body, settings, &[])
}

/// [`media9`] with `extra` objects from 10 on.
fn media9_with(body: &[u8], settings: &str, extra: &[Vec<u8>]) -> Document {
    let annot = format!(
        "<< /Type /Annot /Subtype /RichMedia /Rect [100 200 300 400] \
         /RichMediaContent << /Assets << /Names [(model.prc) 5 0 R] >> /Configurations [7 0 R] /Views [8 0 R 9 0 R] >> \
         /RichMediaSettings << {settings} >> >>"
    );
    doc(
        "[<< /Type /Annot /Subtype /Square /Rect [0 0 1 1] >> 4 0 R]",
        &[
            annot.into_bytes(),
            b"<< /Type /Filespec /F (model.prc) /UF (model.prc) /EF << /F 6 0 R >> >>".to_vec(),
            stream("/Type /EmbeddedFile /Subtype /application#2Foctet-stream", body),
            b"<< /Type /RichMediaConfiguration /Subtype /3D /Instances [<< /Type /RichMediaInstance /Subtype /3D /Asset 5 0 R >>] >>".to_vec(),
            view("Front", 10.0).into_bytes(),
            view("Back", -10.0).into_bytes(),
        ]
        .into_iter()
        .chain(extra.iter().cloned())
        .collect::<Vec<_>>(),
    )
}

#[test]
fn a_rich_media_3d_model_is_listed_and_read_from_its_asset() {
    let d = media9(b"PRC model", "");
    assert_eq!(model_3d_annotations(&d, 0), Ok(vec![1]));
    assert_eq!(model_3d(&d, 0, 1), Ok(Model3d { kind: Model3dKind::Prc, data: b"PRC model".to_vec() }));
    let d = media9(b"U3D\0\x01", "");
    assert_eq!(model_3d(&d, 0, 1).map(|m| m.kind), Ok(Model3dKind::U3d));
}

#[test]
fn a_rich_media_model_opens_on_its_activation_view_and_lists_its_views() {
    let d = media9(b"PRC", "");
    let scene = model_3d_scene(&d, 0, 1).unwrap();
    assert_eq!(scene.rect, [100.0, 200.0, 300.0, 400.0]);
    assert_eq!(scene.views.iter().map(|v| v.name.clone().unwrap()).collect::<Vec<_>>(), ["Front", "Back"]);
    assert_eq!(scene.view.unwrap().name.as_deref(), Some("Front"), "no /View: the first");
    let d = media9(b"PRC", "/Activation << /View 9 0 R >>");
    assert_eq!(model_3d_scene(&d, 0, 1).unwrap().view.unwrap().name.as_deref(), Some("Back"));
    let d = media9(b"PRC", "/Activation << /View 1 >>");
    assert_eq!(model_3d_scene(&d, 0, 1).unwrap().view.unwrap().name.as_deref(), Some("Back"));
}

#[test]
fn rich_media_that_is_not_3d_is_not_a_model() {
    // a video configuration: listed by nobody, refused by the reader
    let annot = "<< /Type /Annot /Subtype /RichMedia /Rect [0 0 1 1] /RichMediaContent << /Configurations [<< /Subtype /Video \
                 /Instances [<< /Subtype /Video /Asset << /EF << /F 5 0 R >> >> >>] >>] >> >>";
    let d = doc("[4 0 R]", &[annot.as_bytes().to_vec(), stream("/Type /EmbeddedFile", b"PRC")]);
    assert_eq!(model_3d_annotations(&d, 0), Ok(vec![]));
    assert!(matches!(model_3d(&d, 0, 0), Err(AnnotError::Invalid(m)) if m.contains("not a 3D annotation")));
    assert!(model_3d_activation(&d, 0, 0).is_err());
}

#[test]
fn the_activation_configuration_is_the_one_shown() {
    // two 3D configurations; the activation names the second
    let annot = "<< /Type /Annot /Subtype /RichMedia /Rect [0 0 1 1] \
                 /RichMediaContent << /Configurations [5 0 R 6 0 R] >> /RichMediaSettings << /Activation << /Configuration 6 0 R >> >> >>";
    let config =
        |file: u32| format!("<< /Subtype /3D /Instances [<< /Subtype /3D /Asset << /F (m.prc) /EF << /F {file} 0 R >> >> >>] >>").into_bytes();
    let d = doc("[4 0 R]", &[annot.as_bytes().to_vec(), config(7), config(8), stream("", b"PRC first"), stream("", b"PRC second")]);
    assert_eq!(model_3d(&d, 0, 0).map(|m| m.data), Ok(b"PRC second".to_vec()));
}

#[test]
fn a_model_file_says_its_format_by_its_bytes_then_its_name() {
    assert_eq!(kind_of(b"PRC...", None), Some(Model3dKind::Prc));
    assert_eq!(kind_of(b"U3D\0..", Some("a.prc")), Some(Model3dKind::U3d));
    assert_eq!(kind_of(b"\x78\x9c", Some("Model.PRC")), Some(Model3dKind::Prc));
    assert_eq!(kind_of(b"\x78\x9c", Some("a.u3d")), Some(Model3dKind::U3d));
    assert_eq!(kind_of(b"xyz", Some("a.stl")), None);
    assert_eq!(kind_of(b"xyz", None), None);
}

#[test]
fn rich_media_activation_follows_its_settings() {
    let a = model_3d_activation(&media9(b"PRC", ""), 0, 1).unwrap();
    assert_eq!((a.activate, a.deactivate), (Activate3d::Explicit, Deactivate3d::Explicit));
    assert!(a.interactive && a.toolbar && !a.parts_pane && !a.transparent && !a.windowed);
    assert_eq!(a.view_box, [100.0, 200.0, 300.0, 400.0]);
    let a = model_3d_activation(
        &media9(
            b"PRC",
            "/Activation << /Condition /PV /Presentation << /Toolbar false /NavigationPane true /Transparent true /Style /Windowed >> >> \
             /Deactivation << /Condition /PI >>",
        ),
        0,
        1,
    )
    .unwrap();
    assert_eq!((a.activate, a.deactivate), (Activate3d::PageVisible, Deactivate3d::PageInvisible));
    assert!(!a.toolbar && a.parts_pane && a.transparent && a.windowed);
}

fn three_d(rest: &str) -> Document {
    let annot = format!("<< /Type /Annot /Subtype /3D /Rect [300 400 100 200] /3DD 5 0 R {rest} >>");
    doc("[4 0 R]", &[annot.into_bytes(), stream("/Type /3D /Subtype /PRC", b"PRC")])
}

#[test]
fn a_3d_annotation_without_settings_waits_to_be_asked() {
    let a = model_3d_activation(&three_d(""), 0, 0).unwrap();
    assert_eq!((a.activate, a.deactivate), (Activate3d::Explicit, Deactivate3d::PageInvisible));
    assert!(a.interactive && a.toolbar && !a.parts_pane && !a.transparent && !a.windowed);
    assert_eq!(a.view_box, [100.0, 200.0, 300.0, 400.0]);
}

#[test]
fn a_3d_annotation_reads_3da_3di_and_its_view_box() {
    let a =
        model_3d_activation(&three_d("/3DA << /A /PO /D /XD /TB false /NP true /Transparent true >> /3DI false /3DB [-50 -25 50 25]"), 0, 0).unwrap();
    assert_eq!((a.activate, a.deactivate), (Activate3d::PageOpen, Deactivate3d::Explicit));
    assert!(!a.interactive && !a.toolbar && a.parts_pane && a.transparent);
    // centred on the middle of /Rect (200, 300)
    assert_eq!(a.view_box, [150.0, 275.0, 250.0, 325.0]);
    // a box reaching past /Rect is cut to it
    let a = model_3d_activation(&three_d("/3DB [-500 -10 0 10]"), 0, 0).unwrap();
    assert_eq!(a.view_box, [100.0, 290.0, 200.0, 310.0]);
    // a box wholly outside is not used
    let a = model_3d_activation(&three_d("/3DB [500 500 600 600]"), 0, 0).unwrap();
    assert_eq!(a.view_box, [100.0, 200.0, 300.0, 400.0]);
}

/// A rich media model's activation scripts are its 3D script (#1179): each file named by
/// `/Activation /Scripts`, in order, through its filters; a file that can't be read is left out.
#[test]
fn a_rich_media_model_runs_its_activation_scripts_in_order() {
    let spec = |n: u32, name: &str| format!("<< /Type /Filespec /F ({name}) /EF << /F {n} 0 R >> >>").into_bytes();
    let d = media9_with(
        b"PRC",
        "/Activation << /Scripts [10 0 R 11 0 R 12 0 R] >>",
        &[
            spec(13, "a.js"),
            spec(14, "b.js"),
            b"<< /Type /Filespec /F (missing.js) >>".to_vec(),
            stream("/Type /EmbeddedFile", b"runtime.setView(1);"),
            stream("/Type /EmbeddedFile /Filter /ASCIIHexDecode", b"7363656e652e757064617465282029>"),
        ],
    );
    assert_eq!(model_3d_script(&d, 0, 1), Ok(Some("runtime.setView(1);\nscene.update( )".into())));
    // Without scripts, none; the views are the content's.
    let d = media9(b"PRC", "");
    assert_eq!(model_3d_script(&d, 0, 1), Ok(None));
    let views = model_3d_views(&d, 0, 1).unwrap();
    let names: Vec<_> = views.iter().map(|v| v.as_ref().and_then(|v| v.name.clone())).collect();
    assert_eq!(names, [Some("Front".into()), Some("Back".into())]);
}

#[test]
fn rich_media_script_limit_includes_separators_and_decoded_text() {
    let spec = |i| format!("<< /Type /Filespec /F (script.js) /EF << /F {i} 0 R >> >>").into_bytes();
    // After the separator there are two bytes left. Neither three ASCII bytes nor
    // the UTF-8 spelling of two PDFDocEncoding characters fits. The last file does.
    let first = vec![b'a'; crate::MAX_3D_SCRIPT_BYTES - 3];
    let d = media9_with(
        b"PRC",
        "/Activation << /Scripts [10 0 R 11 0 R 12 0 R 13 0 R 14 0 R] >>",
        &[
            spec(15),
            spec(16),
            spec(17),
            spec(18),
            spec(19),
            stream("/Type /EmbeddedFile", &first),
            stream("/Type /EmbeddedFile", b"abc"),
            stream("/Type /EmbeddedFile", &[0xe9, 0xe9]),
            stream("/Type /EmbeddedFile", b"ok"),
            stream("/Type /EmbeddedFile", b""),
        ],
    );
    let script = model_3d_script(&d, 0, 1).unwrap().unwrap();
    assert_eq!(script.len(), crate::MAX_3D_SCRIPT_BYTES);
    assert!(script.ends_with("\nok"));
}
