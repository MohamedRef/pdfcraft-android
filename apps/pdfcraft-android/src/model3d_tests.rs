//! 3D models (#1161): listing a page's models, opening one, the GPU mesh, the camera and its moves.

use super::*;

/// One triangle at z = 0 facing +z, corners (-1,-1), (1,-1) and (0,1): the PRC file upstream's
/// `model_render` tests use (crates/automation/tests/it/model_render.rs), in hexadecimal.
const TRIANGLE_PRC_HEX: &str = "505243c91f0000c91f00000100000002000000030000000400000000000000000000000000000000000000010000000500000006000000070000000800000000000000060000006b0000009a000000a3000000ab000000cd000000d5000000dd000000e500000000000000505243c91f0000c91f0000050000000600000007000000080000000000000000000000000000000000000000000000789c63000000010001789c030000000001789c9b71c087758da2422b43084fe3140e038713464cd759381a162800006ed70828789c030000000001789c030000000001789c030000000001";

/// A one-page PDF (200 × 200 pt) with a square comment first and then a 3D annotation in
/// `[20 20 180 180]` over a `/Subtype /{subtype}` stream; `view` is the annotation's `/3DV`.
pub(super) fn pdf(subtype: &str, view: &str) -> String {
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
fn the_saved_projection_uses_its_bound_side_after_resizing() {
    let open = |projection: &str| {
        let view = format!("/3DV << /Type /3DView /MS /M /C2W [1 0 0 0 1 0 0 0 -1 0 0 5] /CO 5 /P << {projection} >> >>");
        let s = MobileSession::new();
        let doc = s.open(pdf("PRC", &view), None).unwrap().id;
        s.open_model_3d(doc, 0, 1).unwrap()
    };
    let model = open("/Subtype /P /FOV 48 /PS /Min");
    let wide = model.camera(600, 300).unwrap();
    let tall = model.camera(300, 600).unwrap();
    assert!((wide.fov_y - 48.0).abs() < 0.001);
    assert!(((tall.fov_y.to_radians() / 2.0).tan() - 2.0 * (wide.fov_y.to_radians() / 2.0).tan()).abs() < 0.001);
    assert!(close(&wide.eye, &tall.eye));
    let ortho = open("/Subtype /O /OS 0.25 /OB /Max");
    assert!((ortho.camera(600, 300).unwrap().ortho_height - 2.0).abs() < 0.001);
    assert!((ortho.camera(300, 600).unwrap().ortho_height - 4.0).abs() < 0.001);
    let invalid = open("/Subtype /O /OS 0 /OB /Min");
    let span = invalid.camera(300, 600).unwrap().ortho_height;
    assert!(span.is_finite() && span > 0.0);
}

#[test]
fn a_view_named_from_the_streams_list_is_found() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", "/3DV /F"), None).unwrap().id;
    // no /VA list: the model still opens, framed by the orbit
    assert!(!s.open_model_3d(doc, 0, 1).unwrap().info().file_view);
}

#[test]
fn a_u3d_stream_that_is_not_u3d_is_refused_with_a_message() {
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
/// The parts list a building gives: one occurrence holding a group per name, each with its
/// instances (placements 0..4: two oaks, a wall, a third oak).
pub(super) fn building() -> Vec<PartNode> {
    let node = |name: &str, uid, parent, depth, placements: &[usize]| PartNode {
        name: Some(name.into()),
        uid,
        structure: None,
        occurrence_uid: None,
        parent,
        depth,
        placements: placements.to_vec(),
    };
    vec![
        node("Site", None, None, 0, &[0, 1, 2, 3]),
        node("Oak", None, Some(0), 1, &[0, 1, 3]),
        node("Oak", Some(0x89), Some(1), 2, &[0]),
        node("Oak", Some(0x8a), Some(1), 2, &[1]),
        node("Wall", None, Some(0), 1, &[2]),
        node("Wall", Some(0x90), Some(4), 2, &[2]),
        node("Oak", Some(0x94), Some(1), 2, &[3]),
    ]
}

fn view_hiding(names: &[&str]) -> View3d {
    View3d {
        name: None,
        c2w: [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 10.0],
        orbit_distance: None,
        fov: None,
        orthographic: false,
        projection_axis: None,
        ortho_span: None,
        background: None,
        nodes: names.iter().map(|n| pdfcraft_engine::model3d::Node3d { name: (*n).into(), visible: Some(false), opacity: None }).collect(),
        lighting: None,
        render_mode: None,
    }
}

#[test]
fn hiding_a_group_hides_its_instances_and_nothing_else() {
    let tree = building();
    let mut parts = Parts::new(&tree);
    parts.shown[1] = false;
    let (on, alpha) = parts.per_placement(&tree, 4);
    assert_eq!(on, [false, false, true, false]);
    assert_eq!(alpha, [1.0; 4]);
    parts.shown[1] = true;
    parts.shown[3] = false;
    assert_eq!(parts.per_placement(&tree, 4).0, [true, false, true, true]);
}

#[test]
fn a_views_names_find_the_one_instance_they_name() {
    // Tetra4D's form: id × 16 + c, then the file's id, which every name shares
    let tree = building();
    let file = "f9fef4b355decfa7ba202d1de3bb4e4da02fec74";
    let view = view_hiding(&[&format!("Oak.e3bb4e7b5890{file}"), &format!("Oak.e3bb4e7b5940{file}"), &format!("Default.e3bb4e7d602ff474{file}")]);
    let ids = NodeIds::fit(&tree, &[&view]);
    assert_eq!(ids.uid_of(&format!("Oak.e3bb4e7b58a0{file}")), Some(0x8a));
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &ids, &view);
    assert_eq!(parts.per_placement(&tree, 4).0, [false, true, true, false], "the oaks named, not the one between");
}

#[test]
fn names_that_fit_no_ids_hide_the_whole_group() {
    let tree = building();
    let view = view_hiding(&["Oak.1234", "Oak.ffff"]);
    let ids = NodeIds::fit(&tree, &[&view]);
    assert_eq!(ids.uid_of("Oak.1234"), None);
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &ids, &view);
    assert_eq!(parts.per_placement(&tree, 4).0, [false, false, true, false]);
}

#[test]
fn a_views_opacity_fades_its_parts() {
    let tree = building();
    let mut view = view_hiding(&["Wall"]);
    view.nodes[0].visible = None;
    view.nodes[0].opacity = Some(0.5);
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &NodeIds::default(), &view);
    assert_eq!(parts.per_placement(&tree, 4).1, [1.0, 1.0, 0.5, 1.0]);
    assert_eq!(faded(200, 0.5), 100);
}

#[test]
fn an_id_after_the_name_is_not_part_of_it() {
    assert!(same_part("Walls / Generic - 200mm", "Walls / Generic - 200mm.f9fef4b355de"));
    assert!(same_part("Door.v2", "Door.v2"));
    assert!(!same_part("Door", "Door.v2"));
}

#[test]
fn a_model_without_a_tree_has_no_parts_and_still_draws() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", ""), None).unwrap().id;
    let view = s.open_model_3d(doc, 0, 1).unwrap();
    assert!(view.nodes().is_empty());
    assert!(view.saved_views().is_empty());
    assert!(!view.show_all_nodes());
    assert!(!view.set_node_shown(0, false));
    assert_eq!(view.mesh().unwrap().vertex_count, 3);
}

#[test]
fn wires_become_line_segments_of_the_shown_parts() {
    let wire = |placement, points: &[[f64; 3]], colours: &[[u8; 4]]| PlacedWire { placement, points: points.to_vec(), colours: colours.to_vec() };
    let wires = [
        wire(0, &[[0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [1.0, 2.0, 0.0]], &[[255, 0, 0, 255]; 3]),
        wire(1, &[[5.0, 5.0, 5.0], [6.0, 5.0, 5.0]], &[]),
    ];
    let corners = wire_corners(&wires, &[true, true], &[1.0, 0.5]);
    // two segments of the red line and one of the second, two corners each
    assert_eq!(corners.len(), 6 * 28);
    let f = |at: usize| f32::from_le_bytes(corners[at..at + 4].try_into().unwrap());
    assert_eq!([f(28), f(32), f(36)], [1.0, 0.0, 0.0]);
    assert_eq!([f(40), f(44), f(48)], [0.0; 3], "lines carry no normal");
    assert_eq!(&corners[24..28], &[255, 0, 0, 255]);
    // a wire without colours is near black, faded by its part's opacity
    assert_eq!(&corners[4 * 28 + 24..4 * 28 + 28], &[32, 33, 36, 128]);
    // a hidden part's wire is left out
    assert_eq!(wire_corners(&wires, &[true, false], &[1.0, 1.0]).len(), 4 * 28);
    let b = with_wires(None, &wires).unwrap();
    assert_eq!((b.min, b.max), ([0.0, 0.0, 0.0], [6.0, 5.0, 5.0]));
}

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
    let nodes = view.nodes();
    let hidden = nodes.iter().filter(|n| !n.shown).count();
    println!("{} parts ({hidden} hidden by the file view), saved views {:?}", nodes.len(), view.saved_views());
    println!("{} groups", nodes.iter().filter(|n| !n.instance).count());
    for n in nodes.iter().filter(|n| !n.shown) {
        println!("  hidden: {}", n.name);
    }
    println!("left view changes parts: {}", view.show_saved_view(2));
    println!("hidden in Left: {}", view.nodes().iter().filter(|n| !n.shown).count());
    view.show_view("home".into());
    if let Ok(out) = std::env::var("PDFCRAFT_3D_OUT") {
        let mut ppm = format!("P6 {} {} 255\n", image.width, image.height).into_bytes();
        for p in image.rgba.chunks(4) {
            ppm.extend_from_slice(&p[..3]);
        }
        std::fs::write(out, ppm).unwrap();
    }
}

/// #1177: a model with no markup lists none and gives an empty frame; the markup projection
/// puts a point where `project` (#1165) does, so markup sits on the model.
#[test]
fn markup_frames_follow_the_viewer_camera() {
    let s = MobileSession::new();
    let doc = s.open(pdf("PRC", ""), None).unwrap().id;
    let view = s.open_model_3d(doc, 0, 1).unwrap();
    assert!(view.markups().is_empty());
    assert_eq!(view.markup_frame(300, 200, 2.0), crate::model3d_markup::Model3dMarkupFrame::default());
    assert!(!view.set_markup_shown(None, false));
    view.turn(40.0, 25.0, 200);
    let camera = view.camera_of(1.5).unwrap();
    let screen = crate::model3d_markup::Screen::new(&camera, 300, 200).unwrap();
    for p in [[0.0, 0.0, 0.0], [1.0, -1.0, 0.0], [0.0, 1.0, 0.0]] {
        let ours = screen.project(p).unwrap();
        let theirs = view.project(p.iter().map(|x| *x as f32).collect(), 300, 200).unwrap();
        assert!(close(&[ours[0] as f32, ours[1] as f32], &theirs), "{ours:?} {theirs:?}");
    }
}

#[test]
fn a_binary_view_reference_selects_the_item_in_its_own_file_structure() {
    let mut tree = building();
    tree[2].structure = Some(craft_prc::UniqueId([1, 2, 3, 4]));
    tree[3].structure = Some(craft_prc::UniqueId([2, 2, 3, 4]));
    tree[3].uid = tree[2].uid;
    // PRC integers [1, 2, 3, 4], 232 (B-rep), 137. A third file structure is absent.
    let view = view_hiding(&["Oak.80a0481a08f43120", "Oak.81A0481A08F43120"]);
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &NodeIds::fit(&tree, &[&view]), &view);
    assert_eq!(parts.per_placement(&tree, 4).0, [false, true, true, true]);
}

#[test]
fn markup_ids_do_not_switch_parts_and_invalid_suffixes_are_not_references() {
    let tree = building();
    let view = view_hiding(&["Oak.80a0481a08fb405890"]);
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &NodeIds::fit(&tree, &[&view]), &view);
    assert_eq!(parts, Parts::new(&tree));
    for bad in ["Oak.80a0481a08f4", "Oak.8", "Oak.0あ0", "Oak.ffzz", "Oak.00000000"] {
        assert_eq!(PrcNodeRef::parse(bad), None);
    }
    let ids = NodeIds { tail: 0, step: 1, offset: 0 };
    assert_eq!(ids.uid_of(&format!("Oak.日{}", "1".repeat(29))), None);
}

#[test]
fn isolating_an_occurrence_opens_only_its_path_through_hidden_parents() {
    let mut tree = building();
    for (node, id) in tree.iter_mut().zip([1, 2, 3, 4, 5, 6, 7]) {
        node.structure = Some(craft_prc::UniqueId([1, 2, 3, 4]));
        node.occurrence_uid = Some(id);
        node.uid = None;
    }
    let mut view = view_hiding(&["Site.80a0481a089b405010", "Oak.80a0481a089b405030"]);
    view.nodes[1].visible = Some(true);
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &NodeIds::default(), &view);
    assert_eq!(parts.per_placement(&tree, 4).0, [true, false, false, false]);
    parts.shown[1] = false;
    assert_eq!(parts.per_placement(&tree, 4).0, [false; 4]);
}

#[test]
fn a_repeated_items_path_selects_its_immediate_occurrence() {
    let mut tree = building();
    for i in [1, 2, 3, 4] {
        tree[i].structure = Some(craft_prc::UniqueId([1, 2, 3, 4]));
    }
    tree[1].occurrence_uid = Some(1);
    tree[4].occurrence_uid = Some(2);
    tree[3].parent = Some(4);
    tree[4].placements = vec![1, 2];
    tree[1].placements = vec![0, 3];
    tree[3].uid = tree[2].uid;
    let view = view_hiding(&["Oak.80a0481a08f4312080a0481a089b405020"]);
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &NodeIds::default(), &view);
    assert_eq!(parts.per_placement(&tree, 4).0, [true, false, true, true]);
}

#[test]
fn hiding_a_virtual_folder_leaves_its_namesake_assembly_visible() {
    let mut tree = building();
    tree[0].structure = Some(craft_prc::UniqueId([1, 2, 3, 4]));
    tree[0].occurrence_uid = Some(1);
    let view = view_hiding(&["Site.PRODUCT VIEWS.80a0481a089b405010", "Site.3D PMI.80a0481a089b405010"]);
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &NodeIds::default(), &view);
    assert_eq!(parts, Parts::new(&tree));
}
