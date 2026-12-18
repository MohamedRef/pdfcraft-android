//! #1165: cuts, picking, measuring and the animation clock.

use std::sync::Mutex;

use craft_prc::TriangleMesh;
use pdfcraft_prc_render::nav::{NamedView, Orbit, Upright, reach};
use pdfcraft_prc_render::{Bounds, WorldMesh};

use super::*;
use crate::model3d::Model3dInfo;

/// A view over `meshes`, looking from the front (down -y... as the orbit's front view does).
fn view(meshes: Vec<TriangleMesh>, from: NamedView) -> Model3dView {
    let meshes: Vec<WorldMesh> = meshes.into_iter().map(WorldMesh::new).collect();
    let bounds = Bounds::of(&meshes).unwrap();
    let reach = reach(&meshes, &bounds);
    let start = Orbit::named(from, false, Upright::default());
    let info = Model3dInfo {
        format: "PRC".into(),
        model_bytes: 0,
        meshes: 1,
        triangles: 0,
        geometry_incomplete: false,
        view_name: None,
        file_view: false,
        background: None,
        read_ms: 0,
        assemble_ms: 0,
        script: None,
    };
    let tree = Vec::new();
    let parts = crate::model3d::Parts::new(&tree);
    Model3dView {
        placement_of: (0..meshes.len()).collect(),
        placements: meshes.len(),
        meshes,
        ids: crate::model3d::NodeIds::fit(&tree, &[]),
        parts: Mutex::new(parts.clone()),
        start_parts: parts,
        tree,
        wires: Vec::new(),
        views: Vec::new(),
        bounds,
        reach,
        start,
        orbit: Mutex::new(start),
        info,
        extras: Extras::with_units(None),
        markup: Default::default(),
        u3d: None,
        look: Mutex::new(crate::model3d::look::Look::default()),
        start_look: crate::model3d::look::Look::default(),
        artwork_lights: Vec::new(),
        finishes: crate::model3d::finish::Finishes::none(),
    }
}

/// A box from `lo` to `hi`, one CAD face per side (two triangles each), corners shared.
fn cube(lo: [f64; 3], hi: [f64; 3]) -> TriangleMesh {
    let positions: Vec<[f64; 3]> = (0..8).map(|k| [0, 1, 2].map(|i| if k >> i & 1 == 0 { lo[i] } else { hi[i] })).collect();
    // corner k has x bit 1, y bit 2, z bit 4
    let quads = [[0, 2, 6, 4], [1, 5, 7, 3], [0, 4, 5, 1], [2, 3, 7, 6], [0, 1, 3, 2], [4, 6, 7, 5]];
    let mut triangles = Vec::new();
    let mut faces = Vec::new();
    for q in quads {
        faces.push(triangles.len()..triangles.len() + 2);
        triangles.push([q[0], q[1], q[2]]);
        triangles.push([q[0], q[2], q[3]]);
    }
    let mut mesh = TriangleMesh::default();
    mesh.positions = positions;
    mesh.triangles = triangles;
    mesh.faces = faces;
    mesh
}

/// A closed cylinder about z, radius `r`, from z 0 to `h`, `n` sides: caps and side as three
/// CAD faces.
fn cylinder(r: f64, h: f64, n: u32) -> TriangleMesh {
    let mut positions = Vec::new();
    for z in [0.0, h] {
        for k in 0..n {
            let a = f64::from(k) / f64::from(n) * std::f64::consts::TAU;
            positions.push([r * a.cos(), r * a.sin(), z]);
        }
    }
    positions.push([0.0, 0.0, 0.0]);
    positions.push([0.0, 0.0, h]);
    let (bottom_c, top_c) = (2 * n, 2 * n + 1);
    let mut triangles = Vec::new();
    let mut faces = Vec::new();
    let start = triangles.len();
    for k in 0..n {
        triangles.push([bottom_c, (k + 1) % n, k]);
    }
    faces.push(start..triangles.len());
    let start = triangles.len();
    for k in 0..n {
        triangles.push([top_c, n + k, n + (k + 1) % n]);
    }
    faces.push(start..triangles.len());
    let start = triangles.len();
    for k in 0..n {
        let k1 = (k + 1) % n;
        triangles.push([k, k1, n + k1]);
        triangles.push([k, n + k1, n + k]);
    }
    faces.push(start..triangles.len());
    let mut mesh = TriangleMesh::default();
    mesh.positions = positions;
    mesh.triangles = triangles;
    mesh.faces = faces;
    mesh
}

fn near(a: f64, b: f64, tol: f64) -> bool {
    (a - b).abs() <= tol
}

/// The pixel the model point `p` shows at, for a `w` by `h` picture.
fn pixel_of(v: &Model3dView, p: [f64; 3], w: u32, h: u32) -> (f32, f32) {
    let c = v.camera_of(f64::from(w) / f64::from(h)).unwrap();
    let f = unit(sub(c.target, c.eye)).unwrap();
    let r = unit(cross(f, c.up)).unwrap();
    let u = cross(r, f);
    let d = sub(p, c.eye);
    let (nx, ny) = match c.projection {
        Projection::Perspective { fov_y } => {
            let (t, z) = ((fov_y.to_radians() / 2.0).tan(), dot(d, f));
            (dot(d, r) / z / t, dot(d, u) / z / t)
        }
        Projection::Orthographic { height } => (dot(d, r) / (height / 2.0), dot(d, u) / (height / 2.0)),
    };
    let (wf, hf) = (f64::from(w), f64::from(h));
    (((nx * hf / wf + 1.0) * wf / 2.0) as f32, ((1.0 - ny) * hf / 2.0) as f32)
}

#[test]
fn a_cut_along_an_axis_spans_the_model_and_can_be_flipped() {
    let v = view(vec![cube([0.0; 3], [10.0, 20.0, 30.0])], NamedView::Front);
    let s = v.section_along("z".into(), 0.25, false, 100, 100).unwrap();
    assert_eq!(s.normal, vec![0.0, 0.0, 1.0]);
    assert!(near(f64::from(s.offset), 7.5, 1e-4), "{}", s.offset);
    let f = v.section_along("z".into(), 0.25, true, 100, 100).unwrap();
    assert_eq!(f.normal, vec![0.0, 0.0, -1.0]);
    assert!(near(f64::from(f.offset), -22.5, 1e-4), "{}", f.offset);
    let m = v.move_section(s, 2.0);
    assert_eq!(m.position, 1.0);
    assert!(near(f64::from(m.offset), 30.0, 1e-4));
    assert!(v.section_along("w".into(), 0.5, false, 100, 100).is_none());
}

#[test]
fn a_view_cut_faces_the_camera() {
    let v = view(vec![cube([-1.0; 3], [1.0; 3])], NamedView::Front);
    let s = v.section_along("view".into(), 0.5, false, 100, 100).unwrap();
    let c = v.camera_of(1.0).unwrap();
    let towards_eye = unit(sub(c.eye, c.target)).unwrap();
    let n = v3(&s.normal).unwrap();
    assert!(dot(n, towards_eye) > 0.999, "{n:?} {towards_eye:?}");
}

#[test]
fn the_cut_outline_goes_round_the_model_where_the_plane_meets_it() {
    let v = view(vec![cube([0.0; 3], [10.0; 3])], NamedView::Front);
    let s = v.section_along("z".into(), 0.5, false, 100, 100).unwrap();
    let cut = v.section_cut(s).unwrap();
    let floats: Vec<f32> = cut.lines[..].chunks_exact(4).map(|b| f32::from_le_bytes(b.try_into().unwrap())).collect();
    assert_eq!(floats.len() as u32, cut.line_corners * 3);
    // the four side faces' eight triangles each cross z = 5 once
    assert_eq!(cut.line_corners, 16);
    assert!(floats.chunks_exact(3).all(|p| near(f64::from(p[2]), 5.0, 1e-4)));
    let len: f64 = floats.chunks_exact(6).map(|s| length(sub([s[3], s[4], s[5]].map(f64::from), [s[0], s[1], s[2]].map(f64::from)))).sum();
    assert!(near(len, 40.0, 1e-3), "perimeter {len}");
    assert_eq!(cut.quad.len(), 12);
    assert!(cut.quad.chunks_exact(3).all(|p| near(f64::from(p[2]), 5.0, 1e-4)));
}

#[test]
fn a_tap_picks_the_nearest_surface_and_a_cut_lets_it_through() {
    let v = view(vec![cube([-1.0; 3], [1.0; 3])], NamedView::Front);
    let c = v.camera_of(1.0).unwrap();
    let pick = v.pick(50.0, 50.0, 100, 100, None).unwrap();
    let p = v3(&pick.point).unwrap();
    // the centre of the picture hits the box face nearest the eye
    let to_eye = unit(sub(c.eye, c.target)).unwrap();
    assert!(near(dot(p, to_eye), 1.0, 1e-6), "{p:?}");
    // cut away the half towards the eye: the tap now reaches the far face... through the cut
    let s = v.section_along("view".into(), 0.5, false, 100, 100).unwrap();
    let through = v.pick(50.0, 50.0, 100, 100, Some(s)).unwrap();
    assert!(near(dot(v3(&through.point).unwrap(), to_eye), -1.0, 1e-6), "{:?}", through.point);
    assert!(v.pick(1.0, 1.0, 100, 100, None).is_none(), "a corner of the picture misses the box");
}

#[test]
fn the_distance_between_two_points_is_straight() {
    let v = view(vec![cube([0.0; 3], [1.0; 3])], NamedView::Front);
    let m = v.measure_distance(vec![0.0, 0.0, 0.0], vec![3.0, 4.0, 0.0]).unwrap();
    assert_eq!(m.kind, "distance");
    assert!(near(m.value, 5.0, 1e-9));
    assert_eq!(m.anchor, vec![1.5, 2.0, 0.0]);
    assert!(m.mm_per_unit.is_none() && m.unit_assumed);
    assert!(v.measure_distance(vec![0.0], vec![1.0, 1.0, 1.0]).is_none());
}

#[test]
fn an_edge_is_measured_from_corner_to_corner_where_two_faces_meet() {
    let v = view(vec![cube([0.0; 3], [10.0, 20.0, 30.0])], NamedView::Front);
    // a point on the y = 0 face near its z = 30 edge, which runs along x
    let pick = Model3dPick { point: vec![4.0, 0.0, 29.0], normal: vec![0.0, -1.0, 0.0], mesh: 0, triangle: 4 };
    let m = v.measure_edge(pick).unwrap();
    assert_eq!(m.kind, "edge");
    assert!(near(m.value, 10.0, 1e-9), "{}", m.value);
    assert!(!m.closed);
}

#[test]
fn a_round_edge_gives_its_radius_and_whole_length() {
    let r = 7.0;
    let v = view(vec![cylinder(r, 5.0, 48)], NamedView::Front);
    // a point on the top cap near its rim
    let pick = Model3dPick { point: vec![6.9, 0.05, 5.0], normal: vec![0.0, 0.0, 1.0], mesh: 0, triangle: 48 };
    let m = v.measure_radius(pick.clone()).unwrap();
    assert_eq!(m.kind, "radius");
    assert!(near(m.value, r, 1e-9), "{}", m.value);
    assert!(m.closed);
    let c = v3(&m.centre).unwrap();
    assert!(near(c[0], 0.0, 1e-9) && near(c[1], 0.0, 1e-9) && near(c[2], 5.0, 1e-9), "{c:?}");
    let e = v.measure_edge(pick).unwrap();
    let polygon = 2.0 * 48.0 * r * (std::f64::consts::PI / 48.0).sin();
    assert!(near(e.value, polygon, 1e-9), "{} vs {polygon}", e.value);
    assert!(e.closed);
}

#[test]
fn a_straight_edge_has_no_radius() {
    let v = view(vec![cube([0.0; 3], [10.0; 3])], NamedView::Front);
    let pick = Model3dPick { point: vec![4.0, 0.0, 9.5], normal: vec![0.0, -1.0, 0.0], mesh: 0, triangle: 4 };
    assert!(v.measure_radius(pick).is_none());
}

#[test]
fn without_faces_a_sharp_fold_is_an_edge() {
    let mut mesh = cube([0.0; 3], [10.0; 3]);
    mesh.faces.clear();
    let v = view(vec![mesh], NamedView::Front);
    let pick = Model3dPick { point: vec![4.0, 0.0, 9.5], normal: vec![0.0, -1.0, 0.0], mesh: 0, triangle: 4 };
    let m = v.measure_edge(pick).unwrap();
    assert!(near(m.value, 10.0, 1e-9), "{}", m.value);
}

#[test]
fn a_tap_then_a_measure_works_end_to_end() {
    for perspective in [false, true] {
        let v = view(vec![cube([-1.0; 3], [1.0; 3])], NamedView::Front);
        v.orbit().set_perspective(perspective);
        let c = v.camera_of(1.0).unwrap();
        // aim at a point on the front face close to one of its edges
        let to_eye = unit(sub(c.eye, c.target)).unwrap();
        let p = add(scale(to_eye, 1.0), [0.0, 0.0, 0.0]);
        let (x, y) = pixel_of(&v, p, 400, 400);
        let projected = v.project(f32s([p]), 400, 400).unwrap();
        assert!(near(f64::from(projected[0]), f64::from(x), 1e-2) && near(f64::from(projected[1]), f64::from(y), 1e-2), "{projected:?} {x} {y}");
        let pick = v.pick(x, y, 400, 400, None).unwrap();
        let m = v.measure_edge(pick).unwrap();
        assert!(near(m.value, 2.0, 1e-6), "{}", m.value);
    }
}

fn style(kind: &str, count: i64, tm: f32) -> Model3dAnimationStyle {
    Model3dAnimationStyle { kind: kind.into(), play_count: count, time_multiplier: tm }
}

#[test]
fn a_linear_animation_plays_its_count_then_stops_at_the_end() {
    let s = style("linear", 2, 1.0);
    assert_eq!(model_3d_animation_frame(s.clone(), 4.0, 1.0), Model3dAnimationFrame { progress: 0.25, finished: false });
    assert_eq!(model_3d_animation_frame(s.clone(), 4.0, 5.0), Model3dAnimationFrame { progress: 0.25, finished: false });
    assert_eq!(model_3d_animation_frame(s, 4.0, 8.0), Model3dAnimationFrame { progress: 1.0, finished: true });
}

#[test]
fn an_oscillating_animation_goes_there_and_back_and_plays_for_ever_when_negative() {
    let s = style("oscillating", -1, 2.0);
    // twice as fast: 1 s of a 4 s animation is half way
    assert_eq!(model_3d_animation_frame(s.clone(), 4.0, 1.0).progress, 0.5);
    assert_eq!(model_3d_animation_frame(s.clone(), 4.0, 3.0).progress, 0.5);
    assert!(!model_3d_animation_frame(s, 4.0, 1000.0).finished);
    let once = style("oscillating", 0, 1.0);
    assert_eq!(model_3d_animation_frame(once, 4.0, 8.0), Model3dAnimationFrame { progress: 0.0, finished: true });
}

#[test]
fn no_animation_stays_still() {
    assert!(model_3d_animation_frame(style("none", -1, 1.0), 4.0, 1.0).finished);
    assert!(model_3d_animation_frame(style("linear", -1, 1.0), 0.0, 1.0).finished);
}

#[test]
fn the_file_look_is_read_through_the_session() {
    let s = MobileSession::new();
    let path = std::env::temp_dir().join(format!("pdfcraft-model3d-look-{}.pdf", std::process::id()));
    let objs = [
        "<< /Type /Catalog /Pages 2 0 R >>".to_owned(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 200 200] >>".to_owned(),
        "<< /Type /Page /Parent 2 0 R /Annots [4 0 R] >>".to_owned(),
        "<< /Type /Annot /Subtype /3D /Rect [0 0 100 100] /3DD 5 0 R /3DV << /SA [<< /C [0 0 2] /O [0 0 null] /IV true >>] >> >>".to_owned(),
        "<< /Type /3D /Subtype /PRC /AN << /Subtype /Linear /PC 3 >> /Length 3 >>\nstream\nPRC\nendstream".to_owned(),
    ];
    let mut out = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, o) in objs.iter().enumerate() {
        offsets.push(out.len());
        out.extend_from_slice(format!("{} 0 obj\n{o}\nendobj\n", i + 1).as_bytes());
    }
    let xref = out.len();
    out.extend_from_slice(format!("xref\n0 6\n0000000000 65535 f \n").as_bytes());
    for o in offsets {
        out.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
    }
    out.extend_from_slice(format!("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n").as_bytes());
    std::fs::write(&path, out).unwrap();
    let doc = s.open(path.to_string_lossy().into_owned(), None).unwrap().id;
    let look = s.model_3d_file_look(doc, 0, 0).unwrap();
    assert_eq!(look.sections.len(), 1);
    assert_eq!(look.sections[0].normal, vec![0.0, 0.0, 1.0]);
    assert_eq!(look.sections[0].offset, 2.0);
    assert!(look.sections[0].intersection_visible);
    assert_eq!(look.animation, Some(style("linear", 3, 1.0)));
    let v = view(vec![cube([0.0; 3], [4.0; 3])], NamedView::Front);
    let fitted = v.fit_file_section(look.sections[0].clone()).unwrap();
    assert_eq!(fitted.position, 0.5);
}
