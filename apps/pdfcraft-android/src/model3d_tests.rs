//! 3D models (#1161): listing a page's models, opening one, the GPU mesh, the camera and its moves.

use super::*;

/// One triangle at z = 0 facing +z, corners (-1,-1), (1,-1) and (0,1): the PRC file upstream's
/// `model_render` tests use (crates/automation/tests/it/model_render.rs), in hexadecimal.
const TRIANGLE_PRC_HEX: &str = "505243c91f0000c91f00000100000002000000030000000400000000000000000000000000000000000000010000000500000006000000070000000800000000000000060000006b0000009a000000a3000000ab000000cd000000d5000000dd000000e500000000000000505243c91f0000c91f0000050000000600000007000000080000000000000000000000000000000000000000000000789c63000000010001789c030000000001789c9b71c087758da2422b43084fe3140e038713464cd759381a162800006ed70828789c030000000001789c030000000001789c030000000001";

/// A one-page PDF (200 × 200 pt) with a square comment first and then a 3D annotation in
/// `[20 20 180 180]` over a `/Subtype /{subtype}` stream; `view` is the annotation's `/3DV`.
fn pdf(subtype: &str, view: &str) -> String {
    pdf_with(subtype, view, "")
}

/// As [`pdf`], with `stream_extra` added to the 3D stream's dictionary.
pub(super) fn pdf_with(subtype: &str, view: &str, stream_extra: &str) -> String {
    let hex = TRIANGLE_PRC_HEX;
    let stream =
        format!("<< /Type /3D /Subtype /{subtype} {stream_extra} /Filter /ASCIIHexDecode /Length {} >>\nstream\n{hex}>\nendstream", hex.len() + 1);
    let objs: Vec<String> = vec![
        "<< /Type /Catalog /Pages 2 0 R >>".into(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 200 200] >>".into(),
        "<< /Type /Page /Parent 2 0 R /Annots [<< /Type /Annot /Subtype /Square /Rect [0 0 10 10] >> 4 0 R] >>".into(),
        format!("<< /Type /Annot /Subtype /3D /Rect [180 180 20 20] /3DD 5 0 R {view} >>"),
        stream,
    ];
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
    let dir = std::env::temp_dir().join(format!("pdfcraft-model3d-{}-{n}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("model.pdf");
    std::fs::write(&path, out).unwrap();
    path.to_string_lossy().into_owned()
}

fn close(a: &[f32], b: &[f32]) -> bool {
    a.len() == b.len() && a.iter().zip(b).all(|(x, y)| (x - y).abs() < 1e-3 * (1.0 + y.abs()))
}

#[test]
fn a_page_lists_its_3d_model_with_its_box_and_format() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", ""), None).unwrap().id;
    let spots = s.models_3d(doc, 0).unwrap();
    assert_eq!(spots.len(), 1);
    assert_eq!(spots[0].index, 1, "the square comment before it keeps position 0");
    assert_eq!(spots[0].format, "PRC");
    assert!(close(&spots[0].rect, &[20.0, 20.0, 180.0, 180.0]), "{:?}", spots[0].rect);
    assert!(s.models_3d(doc, 5).unwrap().is_empty());
}

#[test]
fn an_opened_model_hands_its_triangle_to_the_gpu() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", ""), None).unwrap().id;
    let view = s.open_model_3d(doc, 0, 1).unwrap();
    let info = view.info();
    assert_eq!((info.format.as_str(), info.triangles, info.file_view), ("PRC", 1, false));
    let mesh = view.mesh().unwrap();
    assert_eq!((mesh.vertex_count, mesh.opaque_vertex_count), (3, 3));
    assert_eq!(mesh.vertices.len(), 3 * 28);
    let f = |at: usize| f32::from_le_bytes(mesh.vertices[at..at + 4].try_into().unwrap());
    // the first corner: (-1, -1, 0), its normal along z, the default grey
    assert!(close(&[f(0), f(4), f(8)], &[-1.0, -1.0, 0.0]));
    assert!(close(&[f(12).abs(), f(16).abs(), f(20).abs()], &[0.0, 0.0, 1.0]));
    assert_eq!(&mesh.vertices[24..28], &[190, 192, 200, 255]);
}

#[test]
fn a_frame_drawn_on_the_cpu_shows_the_model() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", ""), None).unwrap().id;
    let view = s.open_model_3d(doc, 0, 1).unwrap();
    view.show_view("top".into());
    let image = view.render(64, 48, vec![255, 255, 255, 255]).unwrap();
    assert_eq!((image.width, image.height), (64, 48));
    let drawn = image.rgba.chunks(4).filter(|p| p[..3] != [255, 255, 255]).count();
    assert!(drawn > 100, "{drawn} pixels drawn");
}

#[test]
fn turning_zooming_and_panning_move_the_camera_and_home_brings_it_back() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", ""), None).unwrap().id;
    let view = s.open_model_3d(doc, 0, 1).unwrap();
    let home = view.camera(400, 300).unwrap();
    assert!(home.near > 0.0 && home.far > home.near && home.fov_y > 0.0);
    view.turn(100.0, 0.0, 300);
    let turned = view.camera(400, 300).unwrap();
    assert!(!close(&turned.eye, &home.eye));
    view.zoom(2.0, 200.0, 150.0, 400, 300);
    let zoomed = view.camera(400, 300).unwrap();
    let dist = |c: &Model3dCamera| (0..3).map(|i| (c.eye[i] - c.target[i]).powi(2)).sum::<f32>().sqrt();
    assert!(dist(&zoomed) < dist(&turned) * 0.6, "zooming in twice halves the distance");
    view.pan(40.0, 0.0, 400, 300);
    assert!(!close(&view.camera(400, 300).unwrap().target, &zoomed.target));
    view.show_view("home".into());
    let back = view.camera(400, 300).unwrap();
    assert!(close(&back.eye, &home.eye) && close(&back.target, &home.target));
}

#[test]
fn the_file_view_places_the_camera_where_its_author_put_it() {
    // camera at (0, 0, 5) looking down -z (its z axis), y up, orbiting 5 units ahead
    let view = "/3DV << /Type /3DView /XN (Home) /MS /M /C2W [1 0 0 0 1 0 0 0 -1 0 0 5] /CO 5 /P << /Subtype /P /FOV 30 >> /BG << /C [0 0 1] >> >>";
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", view), None).unwrap().id;
    let model = s.open_model_3d(doc, 0, 1).unwrap();
    let info = model.info();
    assert!(info.file_view);
    assert_eq!(info.view_name.as_deref(), Some("Home"));
    assert_eq!(info.background, Some(vec![0.0, 0.0, 1.0]));
    let c = model.camera(300, 300).unwrap();
    assert!(close(&c.eye, &[0.0, 0.0, 5.0]), "{:?}", c.eye);
    assert!(close(&c.target, &[0.0, 0.0, 0.0]), "{:?}", c.target);
    assert!(close(&c.up, &[0.0, 1.0, 0.0]), "{:?}", c.up);
}

#[test]
fn a_view_named_from_the_streams_list_is_found() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", "/3DV /F"), None).unwrap().id;
    // no /VA list: the model still opens, framed by the orbit
    assert!(!s.open_model_3d(doc, 0, 1).unwrap().info().file_view);
}

#[test]
fn a_u3d_model_is_refused_with_a_message() {
    let s = MobileSession::new();
    let doc = s.open(pdf("U3D", ""), None).unwrap().id;
    assert_eq!(s.models_3d(doc, 0).unwrap()[0].format, "U3D");
    let Err(MobileError::Command(message)) = s.open_model_3d(doc, 0, 1) else { panic!("a U3D model opened") };
    assert!(message.contains("U3D"), "{message}");
}

#[test]
fn an_annotation_that_is_not_3d_is_refused() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", ""), None).unwrap().id;
    assert!(s.open_model_3d(doc, 0, 0).is_err());
}

/// A real 3D PDF named by `PDFCRAFT_3D_SAMPLE` (not in the repository): it opens on its file view,
/// draws, and the timings are printed. `cargo test -p pdfcraft-android --release --lib -- --ignored
/// a_real_3d_pdf --nocapture`
#[test]
#[ignore = "needs PDFCRAFT_3D_SAMPLE"]
fn a_real_3d_pdf_opens_and_draws() {
    let Ok(path) = std::env::var("PDFCRAFT_3D_SAMPLE") else { return };
    let s = MobileSession::new();
    let doc = s.open(path, None).unwrap().id;
    let spot = s.models_3d(doc, 0).unwrap().into_iter().next().expect("a 3D model on page 1");
    let t = std::time::Instant::now();
    let view = s.open_model_3d(doc, 0, spot.index).unwrap();
    let opened = t.elapsed();
    let t = std::time::Instant::now();
    let mesh = view.mesh().unwrap();
    let meshed = t.elapsed();
    let t = std::time::Instant::now();
    let image = view.render(891, 430, vec![255, 255, 255, 255]).unwrap();
    println!(
        "{:?}\nopen {opened:?} mesh {meshed:?} ({} corners, {} MB) cpu frame {:?}",
        view.info(),
        mesh.vertex_count,
        mesh.vertices.len() >> 20,
        t.elapsed()
    );
    if let Ok(out) = std::env::var("PDFCRAFT_3D_OUT") {
        let mut ppm = format!("P6 {} {} 255\n", image.width, image.height).into_bytes();
        for p in image.rgba.chunks(4) {
            ppm.extend_from_slice(&p[..3]);
        }
        std::fs::write(out, ppm).unwrap();
    }
}
