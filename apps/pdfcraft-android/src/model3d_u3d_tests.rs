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

fn open(data: &[u8]) -> Arc<Model3dView> {
    let s = MobileSession::new();
    let doc = s.open(pdf(data), None).unwrap().id;
    s.open_model_3d(doc, 0, 0).unwrap()
}

fn corners(bytes: &[u8]) -> Vec<[f32; 3]> {
    bytes.chunks_exact(28).map(|c| [0, 4, 8].map(|k| f32::from_le_bytes(c[k..k + 4].try_into().unwrap()))).collect()
}

/// lineset.u3d, pointset_anim.u3d and box_ga.u3d from the same reference samples (#1183).
const LINESET_U3D: &[u8] = include_bytes!("../../../crates/u3d/tests/fixtures/lineset.u3d");
const POINTSET_ANIM_U3D: &[u8] = include_bytes!("../../../crates/u3d/tests/fixtures/pointset_anim.u3d");
const BOX_GA_U3D: &[u8] = include_bytes!("../../../crates/u3d/tests/fixtures/box_ga.u3d");

#[test]
fn a_u3d_line_set_opens_and_hands_its_lines_to_the_gpu() {
    // A model of lines only still opens: the lines size the view.
    let view = open(LINESET_U3D);
    assert_eq!(view.mesh().unwrap().vertex_count, 0);
    let wires = view.wires().unwrap();
    assert_eq!((wires.line_vertex_count, wires.point_vertex_count), (66, 0));
    assert_eq!(wires.vertices.len(), 66 * 28);
    assert!(corners(&wires.vertices).iter().all(|p| p.iter().all(|c| c.is_finite())));
    assert!(view.camera(100, 100).is_ok());
    assert_eq!(view.animation_seconds(), 0.0);
    assert!(!view.set_animation_time(1.0));
}

#[test]
fn a_u3d_animation_moves_points_and_meshes() {
    let view = open(POINTSET_ANIM_U3D);
    let wires = view.wires().unwrap();
    assert_eq!((wires.line_vertex_count, wires.point_vertex_count), (0, 18));
    assert!((view.animation_seconds() - 3.6).abs() < 0.01, "{}", view.animation_seconds());
    let start = corners(&wires.vertices);
    assert!(view.set_animation_time(0.9));
    let moved = corners(&view.wires().unwrap().vertices);
    assert!(start.iter().zip(&moved).any(|(a, b)| (a[0] - b[0]).abs() > 1.0), "the points did not move");

    // box_ga moves the group above its box: the box's triangles go with it, and back.
    let view = open(BOX_GA_U3D);
    let rest = corners(&view.mesh().unwrap().vertices);
    assert!(view.set_animation_time(0.9));
    let at = corners(&view.mesh().unwrap().vertices);
    let shift = at.iter().zip(&rest).map(|(a, b)| a[0] - b[0]).sum::<f32>() / rest.len() as f32;
    assert!(shift > 10.0, "mean x shift {shift}");
    // So do the lines and part boxes of the wireframe and box modes (#1330).
    for bytes in [view.lines("edges".into()).unwrap().vertices, view.lines("box".into()).unwrap().vertices, view.box_faces().unwrap().vertices] {
        let drawn = corners(&bytes);
        assert!(!drawn.is_empty() && drawn.iter().all(|c| at.iter().any(|p| (p[0] - c[0]).abs() < 1e-3)), "lines left behind");
    }
    assert!(view.set_animation_time(0.0));
    assert_eq!(corners(&view.mesh().unwrap().vertices), rest);
    // The still box from box.u3d does not move.
    assert!(!open(BOX_U3D).set_animation_time(1.0));
}

/// ColorChannels.u3d from the reference sample scenes: a box under one 256 × 256 JPEG.
const COLOR_CHANNELS: &[u8] = include_bytes!("../../../crates/u3d/tests/fixtures/ColorChannels.u3d");

#[test]
fn a_u3d_texture_reaches_the_gpu_with_its_triangles() {
    let view = open(COLOR_CHANNELS);
    let textures = view.textures().unwrap();
    assert_eq!(textures.len(), 1);
    let t = &textures[0];
    assert_eq!((t.width, t.height), (256, 256));
    assert_eq!(t.rgba.len(), 256 * 256 * 4);
    assert_eq!(t.vertex_count as u64, view.info().triangles * 3);
    // the picture isn't blank: its colours vary
    let first = &t.rgba[..4];
    assert!(t.rgba.chunks_exact(4).any(|p| p != first));
    // every corner's coordinates lie on the picture (the sample doesn't repeat it)
    let f = |at: usize| f32::from_le_bytes(t.vertices[at..at + 4].try_into().unwrap());
    for corner in 0..t.vertex_count as usize {
        let (u, v) = (f(corner * 24 + 16), f(corner * 24 + 20));
        assert!((-0.01..=1.01).contains(&u) && (-0.01..=1.01).contains(&v), "{u} {v}");
    }
}
