//! 3D models in rich media annotations (#1179) and how a model comes alive on its page (#1180).

use super::*;

/// The one-triangle PRC file of `model3d_tests.rs` (upstream's `model_render` test model).
const TRIANGLE_PRC_HEX: &str = "505243c91f0000c91f00000100000002000000030000000400000000000000000000000000000000000000010000000500000006000000070000000800000000000000060000006b0000009a000000a3000000ab000000cd000000d5000000dd000000e500000000000000505243c91f0000c91f0000050000000600000007000000080000000000000000000000000000000000000000000000789c63000000010001789c030000000001789c9b71c087758da2422b43084fe3140e038713464cd759381a162800006ed70828789c030000000001789c030000000001789c030000000001";

/// `objs` as a PDF file in a fresh temporary folder; returns its path.
fn write_pdf(objs: &[String]) -> String {
    let mut out = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, o) in objs.iter().enumerate() {
        offsets.push(out.len());
        out.extend_from_slice(format!("{} 0 obj\n{o}\nendobj\n", i + 1).as_bytes());
    }
    let xref = out.len();
    out.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objs.len() + 1).as_bytes());
    for o in offsets {
        out.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
    }
    out.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objs.len() + 1).as_bytes());
    static N: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);
    let n = N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let dir = std::env::temp_dir().join(format!("pdfcraft-model3d-activation-{}-{n}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("model.pdf");
    std::fs::write(&path, out).unwrap();
    path.to_string_lossy().into_owned()
}

/// A 200 × 200 pt page whose only annotation (object 4) is `annot`, with the triangle model as
/// object 5: a 3D stream when `stream_dict` names one, else an embedded file.
fn pdf(annot: &str, stream_dict: &str) -> String {
    let hex = TRIANGLE_PRC_HEX;
    write_pdf(&[
        "<< /Type /Catalog /Pages 2 0 R >>".into(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 200 200] >>".into(),
        "<< /Type /Page /Parent 2 0 R /Annots [4 0 R] >>".into(),
        annot.into(),
        format!("<< {stream_dict} /Filter /ASCIIHexDecode /Length {} >>\nstream\n{hex}>\nendstream", hex.len() + 1),
    ])
}

fn media9(settings: &str) -> String {
    pdf(
        &format!(
            "<< /Type /Annot /Subtype /RichMedia /Rect [20 20 180 180] /RichMediaContent << /Configurations [<< /Subtype /3D /Instances \
             [<< /Subtype /3D /Asset << /Type /Filespec /F (model.prc) /EF << /F 5 0 R >> >> >>] >>] \
             /Views [<< /XN (Side) /MS /M /C2W [0 0 1 1 0 0 0 1 0 5 0 0] /CO 5 >>] >> /RichMediaSettings << {settings} >> >>"
        ),
        "/Type /EmbeddedFile",
    )
}

#[test]
fn a_rich_media_model_is_listed_opened_and_drawn() {
    let s = MobileSession::new();
    let doc = s.open(media9(""), None).unwrap().id;
    let spots = s.models_3d(doc, 0).unwrap();
    assert_eq!(spots.len(), 1);
    assert_eq!((spots[0].index, spots[0].format.as_str()), (0, "PRC"));
    assert_eq!(spots[0].view_box, spots[0].rect);
    assert_eq!((spots[0].activate.as_str(), spots[0].deactivate.as_str()), ("click", "click"));
    let view = s.open_model_3d(doc, 0, 0).unwrap();
    assert_eq!(view.mesh().unwrap().vertex_count, 3);
    let info = view.info();
    assert_eq!(info.view_name.as_deref(), Some("Side"));
    assert!(info.file_view);
    assert_eq!(view.saved_views(), ["Side"]);
}

#[test]
fn a_spot_carries_the_files_activation_settings() {
    let s = MobileSession::new();
    let doc = s
        .open(media9("/Activation << /Condition /PO /Presentation << /Toolbar false /NavigationPane true /Transparent true >> >>"), None)
        .unwrap()
        .id;
    let spot = &s.models_3d(doc, 0).unwrap()[0];
    assert_eq!((spot.activate.as_str(), spot.deactivate.as_str()), ("page_open", "click"));
    assert!(spot.interactive && !spot.toolbar && spot.parts_pane && spot.transparent && !spot.windowed);
}

#[test]
fn a_3d_annotations_view_box_is_where_the_live_model_goes() {
    let s = MobileSession::new();
    let annot = "<< /Type /Annot /Subtype /3D /Rect [20 20 180 180] /3DD 5 0 R /3DA << /A /PV /D /PC /Style /Windowed >> /3DI false \
                 /3DB [-40 -20 40 20] >>";
    let doc = s.open(pdf(annot, "/Type /3D /Subtype /PRC"), None).unwrap().id;
    let spot = &s.models_3d(doc, 0).unwrap()[0];
    assert_eq!((spot.activate.as_str(), spot.deactivate.as_str()), ("page_visible", "page_close"));
    assert!(!spot.interactive && spot.toolbar && !spot.parts_pane && !spot.transparent && spot.windowed);
    // the page is 200 pt high: user y 80..120 is view y 80..120, x 60..140
    assert_eq!(spot.view_box, [60.0, 80.0, 140.0, 120.0]);
    assert_eq!(spot.rect, [20.0, 20.0, 180.0, 180.0]);
}
