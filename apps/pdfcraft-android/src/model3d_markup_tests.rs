//! Markup (PMI, #1177): projecting markups to the screen, stipples and labels.

use super::*;

/// A camera 10 units up +z looking down at the origin, y up, 90° field of view, on a 200 × 200
/// picture: 1 model unit at z = 0 is 10 pixels, and the origin is the picture's centre.
fn looking_down() -> Screen {
    let camera = Camera { eye: [0.0, 0.0, 10.0], target: [0.0; 3], up: [0.0, 1.0, 0.0], projection: Projection::Perspective { fov_y: 90.0 } };
    Screen::new(&camera, 200, 200).unwrap()
}

fn piece(shape: Shape) -> Piece {
    Piece { shape, colour: [255, 0, 0, 255], width: None, dashes: Vec::new(), mode: MarkupMode::Model, anchor: [0.0; 3] }
}

fn item(pieces: Vec<Piece>) -> MarkupItem {
    MarkupItem { id: Default::default(), name: "m".into(), node: 0, pieces }
}

fn close(a: f32, b: f32) -> bool {
    (a - b).abs() < 1e-3
}

#[test]
fn a_line_in_the_model_is_projected_with_its_colour() {
    let f = frame(&[item(vec![piece(Shape::Line(vec![[0.0, 0.0, 0.0], [1.0, 1.0, 0.0]]))])], &|_| true, &looking_down(), 2.0);
    assert_eq!(f.line_colours, [0xFFFF_0000]);
    let l = &f.lines;
    assert!(close(l[0], 100.0) && close(l[1], 100.0) && close(l[2], 110.0) && close(l[3], 90.0), "{l:?}");
    // the default width is 1.5 dp
    assert!(close(f.line_widths[0], 3.0));
}

#[test]
fn hidden_markups_are_not_drawn() {
    let items = [item(vec![piece(Shape::Line(vec![[0.0; 3], [1.0, 0.0, 0.0]]))])];
    assert!(frame(&items, &|_| false, &looking_down(), 1.0).lines.is_empty());
}

#[test]
fn a_stipple_fits_29_repeats_to_each_segment() {
    // dash 2, gap 1 on a 24-unit and a 6-unit segment: 29 dashes on each, the shorter dashes a
    // quarter as long, and 2 : 1 dash to gap
    let d = dashed([0.0; 3], [24.0, 0.0, 0.0], &[2.0, 1.0]);
    assert_eq!(d.len(), 29);
    let len = d[0].1[0] - d[0].0[0];
    assert!((len - 24.0 / 29.0 * 2.0 / 3.0).abs() < 1e-9);
    assert!((d[1].0[0] - d[0].1[0] - len / 2.0).abs() < 1e-9);
    let short = dashed([0.0; 3], [6.0, 0.0, 0.0], &[2.0, 1.0]);
    assert_eq!(short.len(), 29);
    assert!(((short[0].1[0] - short[0].0[0]) * 4.0 - len).abs() < 1e-9);
    // solid, and patterns that are not patterns
    assert_eq!(dashed([0.0; 3], [1.0, 0.0, 0.0], &[]).len(), 1);
    assert_eq!(dashed([0.0; 3], [1.0, 0.0, 0.0], &[0.0, 0.0]).len(), 1);
}

#[test]
fn frame_draw_lines_are_pixel_offsets_from_the_projected_origin() {
    // origin (1, 0, 0) falls 10 pixels right of the centre; the line goes 5 px right and 5 up
    let mut p = piece(Shape::Line(vec![[0.0; 3], [5.0, 5.0, 0.0]]));
    p.mode = MarkupMode::FrameDraw;
    p.anchor = [1.0, 0.0, 0.0];
    let f = frame(&[item(vec![p])], &|_| true, &looking_down(), 2.0);
    assert_eq!(f.lines, [110.0, 100.0, 120.0, 90.0]);
}

#[test]
fn labels_by_mode() {
    let text = |mode, at: [f64; 3]| {
        let mut p = piece(Shape::Text { text: "Ø12".into(), height: 2.0, at, x_axis: [1.0, 0.0, 0.0], scale: 1.5 });
        p.mode = mode;
        p.anchor = [0.0, 1.0, 0.0];
        let f = frame(&[item(vec![p])], &|_| true, &looking_down(), 2.0);
        f.labels.first().cloned()
    };
    // in the model: 2 units tall at z = 0 is 20 px
    let l = text(MarkupMode::Model, [1.0, 0.0, 0.0]).unwrap();
    assert!(close(l.x, 110.0) && close(l.y, 100.0) && close(l.size, 20.0) && close(l.angle, 0.0), "{l:?}");
    assert_eq!((l.text.as_str(), l.colour), ("Ø12", 0xFFFF_0000));
    // fixed size: 2 px × density
    assert!(close(text(MarkupMode::FixedSize, [0.0; 3]).unwrap().size, 4.0));
    // frame draw: at an offset (pixels, y up) from the projected block origin, scaled
    let l = text(MarkupMode::FrameDraw, [3.0, 4.0, 0.0]).unwrap();
    assert!(close(l.x, 106.0) && close(l.y, 82.0) && close(l.size, 6.0), "{l:?}");
}

#[test]
fn model_text_is_never_drawn_upside_down() {
    let p = piece(Shape::Text { text: "A".into(), height: 1.0, at: [0.0; 3], x_axis: [-1.0, 0.0, 0.0], scale: 1.0 });
    let l = frame(&[item(vec![p])], &|_| true, &looking_down(), 1.0).labels.remove(0);
    assert!(close(l.angle, 0.0), "{l:?}");
}

#[test]
fn what_is_behind_the_camera_is_cut_or_left_out() {
    let s = looking_down();
    // a segment from in front to behind the eye is cut at the near plane, not flipped
    assert!(s.segment([0.0; 3], [0.0, 0.0, 20.0]).is_some());
    assert!(s.segment([0.0, 0.0, 11.0], [1.0, 0.0, 12.0]).is_none());
    let p = piece(Shape::Fill(vec![[0.0, 0.0, 11.0], [1.0, 0.0, 11.0], [0.0, 1.0, 11.0]]));
    assert!(frame(&[item(vec![p])], &|_| true, &s, 1.0).fills.is_empty());
}

#[test]
fn fills_are_projected_triangles() {
    let p = piece(Shape::Fill(vec![[0.0; 3], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]]));
    let f = frame(&[item(vec![p])], &|_| true, &looking_down(), 1.0);
    assert_eq!(f.fills, [100.0, 100.0, 110.0, 100.0, 100.0, 90.0]);
    assert_eq!(f.fill_colours.len(), 1);
}

#[test]
fn visibility_follows_the_saved_markup_reference_and_resets_to_the_initial_view() {
    let mut a = item(Vec::new());
    let mut b = a.clone();
    a.id = (craft_prc::UniqueId([1, 2, 3, 4]), 137);
    b.id = (craft_prc::UniqueId([2, 2, 3, 4]), 137);
    let mut marks = Markups { items: vec![a, b], ..Default::default() };
    let hidden = |name: &str| pdfcraft_engine::model3d::Node3d { name: name.into(), visible: Some(false), opacity: None };
    // Two dimensions share their display name and uid. The last node is geometry.
    let mut view = pdfcraft_engine::model3d::View3d {
        name: None,
        c2w: [0.; 12],
        orbit_distance: None,
        fov: None,
        orthographic: false,
        projection_axis: None,
        ortho_span: None,
        background: None,
        nodes: vec![hidden("m.80a0481a08fb405890")],
        lighting: None,
        render_mode: None,
    };
    marks.set_initial_view(&view);
    assert_eq!(*marks.shown.lock().unwrap(), [false, true]);
    view.nodes = vec![hidden("m.8120481a08fb405890"), hidden("m.80a0481a08f43120")];
    marks.show_view(&view);
    assert_eq!(*marks.shown.lock().unwrap(), [true, false]);
    marks.reset();
    assert_eq!(*marks.shown.lock().unwrap(), [false, true]);
}
