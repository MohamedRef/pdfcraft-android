//! How an opened 3D model looks (#1164): the view's lighting and render mode, changing them, and
//! the lines, points and boxes the render modes draw.

use super::*;
use crate::MobileSession;
use craft_prc::TriangleMesh;

/// The one-triangle PDF of the #1161 tests with `view` as the annotation's `/3DV`.
fn open(view: &str) -> std::sync::Arc<Model3dView> {
    let s = MobileSession::new();
    let doc = s.open(super::super::tests::pdf("PRC", view), None).unwrap().id;
    s.open_model_3d(doc, 0, 1).unwrap()
}

const VIEW: &str = "/MS /M /C2W [1 0 0 0 1 0 0 0 -1 0 0 5] /CO 5 /P << /Subtype /P /FOV 30 >>";

fn floats(bytes: &[u8]) -> Vec<f32> {
    bytes.chunks_exact(28).flat_map(|c| (0..6).map(move |i| f32::from_le_bytes(c[i * 4..i * 4 + 4].try_into().unwrap()))).collect()
}

#[test]
fn a_model_opens_with_the_artwork_light_and_solid_faces_when_the_view_names_none() {
    let m = open(&format!("/3DV << {VIEW} >>"));
    let look = m.look(100, 100).unwrap();
    assert_eq!((look.lighting.as_str(), look.light_model.as_str(), look.render_mode.as_str()), ("Artwork", "headlight", "Solid"));
    assert_eq!((look.faces.as_str(), look.lines.as_str(), look.points.as_str()), ("shaded", "none", "none"));
    assert_eq!(look.face_opacity, 1.0);
}

#[test]
fn the_view_lighting_scheme_and_render_mode_are_read_and_used() {
    let m = open(&format!(
        "/3DV << {VIEW} /LS << /Type /3DLightingScheme /Subtype /CAD >> /RM << /Type /3DRenderMode /Subtype /TransparentWireframe /AC [/DeviceRGB 1 0 0] /O 0.25 /CV 30 >> >>"
    ));
    let look = m.look(100, 100).unwrap();
    assert_eq!((look.lighting.as_str(), look.light_model.as_str()), ("CAD", "scheme"));
    assert_eq!(look.light_colours.len(), 12, "CAD has four lights");
    assert_eq!(look.render_mode, "TransparentWireframe");
    assert_eq!((look.faces.as_str(), look.lines.as_str()), ("shaded", "edges"));
    assert_eq!(look.face_opacity, 0.25);
    assert_eq!(look.aux_colour, vec![1.0, 0.0, 0.0]);
    assert_eq!(look.crease, 30.0);
}

#[test]
fn scheme_lights_turn_with_the_camera_and_the_camera_light_stays_at_the_eye() {
    // The camera looks along -z from z = 5, up +y: right is +x, forward -z.
    let m = open(&format!("/3DV << {VIEW} /LS << /Subtype /CAD >> >>"));
    let look = m.look(100, 100).unwrap();
    assert_eq!(&look.light_directions[0..3], &[0.0, 0.0, 0.0], "CAD's first light is at the camera");
    // the fourth, (0.04, 0.01, 2) in the camera's frame, points nearly along forward = -z
    let d = &look.light_directions[9..12];
    assert!(d[2] < -0.99 && d[0] > 0.0, "{d:?}");
    // Turn the model: the lights keep their place relative to the camera, not the model.
    m.turn(50.0, 0.0, 100);
    let turned = m.look(100, 100).unwrap();
    assert_ne!(&turned.light_directions[9..12], d);
}

#[test]
fn unknown_names_from_the_file_or_the_person_change_nothing() {
    let m = open(&format!("/3DV << {VIEW} /LS << /Subtype /Disco >> /RM << /Subtype /Cartoon >> >>"));
    let look = m.look(10, 10).unwrap();
    assert_eq!((look.lighting.as_str(), look.render_mode.as_str()), ("Artwork", "Solid"));
    assert!(!m.set_lighting("cad".into()), "names are case-sensitive");
    assert!(!m.set_render_mode("Cartoon".into()));
    assert_eq!(m.lighting_names().len(), 12);
    assert_eq!(m.render_mode_names().len(), 15);
}

#[test]
fn changing_the_look_then_resetting_brings_back_the_files() {
    let m = open(&format!("/3DV << {VIEW} /LS << /Subtype /Night >> >>"));
    assert!(m.set_lighting("None".into()));
    assert!(m.set_render_mode("HiddenWireframe".into()));
    let look = m.look(10, 10).unwrap();
    assert_eq!((look.light_model.as_str(), look.faces.as_str(), look.lines.as_str()), ("unlit", "face", "edges"));
    m.reset_look();
    let look = m.look(10, 10).unwrap();
    assert_eq!((look.lighting.as_str(), look.render_mode.as_str()), ("Night", "Solid"));
}

#[test]
fn every_render_mode_draws_something() {
    let m = open("");
    for name in m.render_mode_names() {
        assert!(m.set_render_mode(name.clone()));
        let l = m.look(10, 10).unwrap();
        assert!(l.faces != "none" || l.lines != "none" || l.points != "none" || l.box_faces, "{name} draws nothing");
    }
}

#[test]
fn the_cpu_frame_follows_the_lighting_scheme() {
    let m = open(&format!("/3DV << {VIEW} >>"));
    let centre = |m: &Model3dView| {
        let img = m.render(40, 40, vec![255, 255, 255, 255]).unwrap();
        let i = (20 * 40 + 20) * 4;
        img.rgba.to_vec()[i..i + 3].to_vec()
    };
    let headlight = centre(&m);
    m.set_lighting("Red".into());
    let red = centre(&m);
    assert_ne!(headlight, red);
    assert!(red[0] > red[1] && red[0] > red[2], "the Red scheme lights the grey surface red: {red:?}");
}

/// A unit square in z = 0 split along its diagonal, with each corner stored twice (as a mesh split
/// for its normals is), and a second square folded up 90° along x = 1.
fn folded() -> Vec<WorldMesh> {
    let mut m = TriangleMesh::default();
    m.positions =
        vec![[0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [1.0, 1.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 0.0], [1.0, 1.0, 0.0], [1.0, 0.0, 1.0], [1.0, 1.0, 1.0]];
    // flat pair: (0 1 2) and (4 5 3) share the diagonal 0-2 through duplicate corners
    // fold: (1 6 7) and (1 7 2) stand on the edge 1-2
    m.triangles = vec![[0, 1, 2], [4, 5, 3], [1, 6, 7], [1, 7, 2]];
    vec![WorldMesh::new(m)]
}

#[test]
fn every_edge_is_drawn_once_and_corners_at_one_place_are_one_corner() {
    // 4 flat + 4 fold edges + the shared fold line 1-2 = 9... counted: square 0-1,1-2,2-3,3-0,0-2;
    // fold 1-6,6-7,7-1,7-2 (1-2 shared): 9 edges
    assert_eq!(edges(&folded().iter().collect::<Vec<_>>(), None).len() / 28, 18);
}

#[test]
fn the_outline_keeps_open_edges_and_folds_but_not_the_flat_diagonal() {
    let out = floats(&edges(&folded().iter().collect::<Vec<_>>(), Some(45.0)));
    let lines: Vec<_> = out.chunks_exact(12).map(|l| ([l[0], l[1], l[2]], [l[6], l[7], l[8]])).collect();
    let has = |a: [f32; 3], b: [f32; 3]| lines.iter().any(|&(p, q)| (p == a && q == b) || (p == b && q == a));
    assert!(!has([0.0, 0.0, 0.0], [1.0, 1.0, 0.0]), "the flat diagonal is no outline");
    assert!(has([1.0, 0.0, 0.0], [1.0, 1.0, 0.0]), "the 90° fold is");
    assert!(has([0.0, 0.0, 0.0], [1.0, 0.0, 0.0]), "an open edge is");
    assert!(!has([1.0, 0.0, 0.0], [1.0, 1.0, 1.0]), "the fold's own flat diagonal is not");
    // with a crease past the fold's 90°, the fold line goes too
    let wide = floats(&edges(&folded().iter().collect::<Vec<_>>(), Some(95.0)));
    assert_eq!(wide.len() / 12, lines.len() - 1);
}

#[test]
fn a_part_box_has_twelve_edges_and_six_sides() {
    assert_eq!(boxes(&folded().iter().collect::<Vec<_>>(), false).len() / 28, 24);
    assert_eq!(boxes(&folded().iter().collect::<Vec<_>>(), true).len() / 28, 36);
    let m = open("");
    assert_eq!(m.lines("box".into()).unwrap().vertex_count, 24);
    assert_eq!(m.lines("nothing".into()).unwrap().vertex_count, 0);
    assert_eq!(m.lines("edges".into()).unwrap().vertex_count, 6, "one triangle, three edges");
    assert_eq!(m.lines("outline".into()).unwrap().vertex_count, 6, "all open");
}
