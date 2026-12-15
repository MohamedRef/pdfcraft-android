//! U3D models in PDFs (#1166): a page's U3D annotation opens, hands its triangles to the GPU in
//! the box's colour, and draws.

use super::*;

/// box.u3d from the U3D reference sample scenes (Apache 2.0, see crates/u3d/tests/fixtures/NOTICE):
/// a 40-unit box of 12 triangles in one material, placed at (-3.34, -63.0, 0), progressively coded.
const BOX_U3D: &[u8] = include_bytes!("../../../crates/u3d/tests/fixtures/box.u3d");

/// A one-page PDF with a 3D annotation over a `/Subtype /U3D` stream holding `data`.
fn pdf(data: &[u8]) -> String {
    let hex: String = data.iter().map(|b| format!("{b:02x}")).collect();
    let stream = format!("<< /Type /3D /Subtype /U3D /Filter /ASCIIHexDecode /Length {} >>\nstream\n{hex}>\nendstream", hex.len() + 1);
    let objs: Vec<String> = vec![
        "<< /Type /Catalog /Pages 2 0 R >>".into(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 200 200] >>".into(),
        "<< /Type /Page /Parent 2 0 R /Annots [4 0 R] >>".into(),
        "<< /Type /Annot /Subtype /3D /Rect [20 20 180 180] /3DD 5 0 R >>".into(),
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
    let dir = std::env::temp_dir().join(format!("pdfcraft-model3d-u3d-{}-{n}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("model.pdf");
    std::fs::write(&path, out).unwrap();
    path.to_string_lossy().into_owned()
}

#[test]
fn a_u3d_model_opens_and_hands_its_box_to_the_gpu() {
    let s = MobileSession::new();
    let doc = s.open(pdf(BOX_U3D), None).unwrap().id;
    assert_eq!(s.models_3d(doc, 0).unwrap()[0].format, "U3D");
    let view = s.open_model_3d(doc, 0, 0).unwrap();
    let info = view.info();
    assert_eq!((info.format.as_str(), info.meshes, info.triangles), ("U3D", 1, 12));
    let mesh = view.mesh().unwrap();
    assert_eq!((mesh.vertex_count, mesh.opaque_vertex_count), (36, 36));
    let f = |at: usize| f32::from_le_bytes(mesh.vertices[at..at + 4].try_into().unwrap());
    for corner in 0..36 {
        let at = corner * 28;
        let (x, y, z) = (f(at), f(at + 4), f(at + 8));
        // the box spans x -23.3..16.7, y -83.0..-43.0, z 0..40 once placed
        assert!((-23.4..=16.7).contains(&x) && (-83.1..=-42.9).contains(&y) && (-0.1..=40.1).contains(&z), "{x} {y} {z}");
        let n = [f(at + 12), f(at + 16), f(at + 20)];
        assert!(((n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).sqrt() - 1.0).abs() < 1e-3, "{n:?}");
        // box.idtf's material: diffuse 0.878431 0.560784 0.341176
        assert_eq!(&mesh.vertices[at + 24..at + 28], &[224, 143, 87, 255]);
    }
}

#[test]
fn a_u3d_model_draws_on_the_cpu() {
    let s = MobileSession::new();
    let doc = s.open(pdf(BOX_U3D), None).unwrap().id;
    let view = s.open_model_3d(doc, 0, 0).unwrap();
    let image = view.render(64, 48, vec![255, 255, 255, 255]).unwrap();
    let drawn = image.rgba.chunks(4).filter(|p| p[..3] != [255, 255, 255]).count();
    assert!(drawn > 300, "{drawn} pixels drawn");
}

#[test]
fn a_damaged_u3d_model_is_refused_with_a_message() {
    let s = MobileSession::new();
    let doc = s.open(pdf(&BOX_U3D[..200]), None).unwrap().id;
    let Err(MobileError::Command(message)) = s.open_model_3d(doc, 0, 0) else { panic!("a cut U3D model opened") };
    assert!(message.contains("U3D"), "{message}");
}
