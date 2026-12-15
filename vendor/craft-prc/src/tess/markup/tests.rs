//! PdfCraft tests for the #1177 markup decoder: each kind of entity, the block modes and
//! matrices, the two line-stipple forms, and refusals of code lists that do not hold together.

use super::{MarkupMode, MarkupShape, MarkupTessellation};
use crate::PrcError;

const EXTRA: u32 = 0x0400_0000;
const MATRIX: u32 = 0x0800_0000;

fn extra(kind: u32, count: u32) -> u32 {
    EXTRA | kind << 21 | count
}

fn tess(codes: &[u32], coordinates: &[f64], texts: &[&str]) -> MarkupTessellation {
    MarkupTessellation {
        codes: codes.to_vec(),
        coordinates: coordinates.to_vec(),
        texts: texts.iter().map(|t| (*t).to_owned()).collect(),
        ..MarkupTessellation::default()
    }
}

/// The square and diagonal of the Datalogics `mkpstip` files: colour 2 (inner code 6), a
/// stipple of style 2 around the closed square, its end, colour 0, then the diagonal.
#[test]
fn stippled_square_then_solid_diagonal() {
    let square = [-5., -5., 1., 15., -5., 1., 15., 15., 1., -5., 15., 1., -5., -5., 1.];
    let diagonal = [-5., 15., 1., 15., -5., 1.];
    let codes = [extra(11, 1), 0, 6, extra(12, 1), 0, 2, 0, 15, extra(12, 0), 0, extra(11, 1), 0, 0, 0, 6];
    let coords: Vec<f64> = square.iter().chain(&diagonal).copied().collect();
    let p = tess(&codes, &coords, &[]).primitives().unwrap();
    assert_eq!(p.len(), 2);
    assert_eq!((p[0].colour, p[0].stipple, p[0].mode), (Some(2), Some(2), MarkupMode::Model));
    assert!(matches!(&p[0].shape, MarkupShape::Line(v) if v.len() == 5 && v[2] == [15., 15., 1.]));
    assert_eq!((p[1].colour, p[1].stipple), (Some(0), None));
    assert!(matches!(&p[1].shape, MarkupShape::Line(v) if v == &[[-5., 15., 1.], [15., -5., 1.]]));
}

/// The table's form of the stipple (10 doubles, no inner code) is read past and draws solid,
/// and what follows it is read from the right place.
#[test]
fn stipple_in_the_table_form_is_read_past() {
    let mut coords = vec![2.0; 10];
    coords.extend([0., 0., 0., 1., 1., 1.]);
    let p = tess(&[extra(12, 0), 10, 0, 6], &coords, &[]).primitives().unwrap();
    assert_eq!(p.len(), 1);
    assert_eq!(p[0].stipple, None);
    assert!(matches!(&p[0].shape, MarkupShape::Line(v) if v == &[[0., 0., 0.], [1., 1., 1.]]));
}

#[test]
fn a_matrix_moves_what_it_holds_and_ends() {
    // translate by (10, 20, 30), column-major
    let mut m = vec![1., 0., 0., 0., 0., 1., 0., 0., 0., 0., 1., 0., 10., 20., 30., 1.];
    m.extend([0., 0., 0., 1., 0., 0., 0., 0., 0., 1., 0., 0.]);
    let codes = [MATRIX | 1, 16, 0, 6, MATRIX, 0, 0, 6];
    let p = tess(&codes, &m, &[]).primitives().unwrap();
    assert!(matches!(&p[0].shape, MarkupShape::Line(v) if v == &[[10., 20., 30.], [11., 20., 30.]]));
    assert!(matches!(&p[1].shape, MarkupShape::Line(v) if v == &[[0., 0., 0.], [1., 0., 0.]]));
}

#[test]
fn triangles_quads_and_polygons_fill() {
    let tri = [0., 0., 0., 1., 0., 0., 0., 1., 0.];
    let quad = [0., 0., 0., 1., 0., 0., 1., 1., 0., 0., 1., 0.];
    let pentagon = [0., 0., 0., 2., 0., 0., 3., 1., 0., 1., 2., 0., -1., 1., 0.];
    let coords: Vec<f64> = tri.iter().chain(&quad).chain(&pentagon).copied().collect();
    let p = tess(&[extra(2, 0), 9, extra(3, 0), 12, extra(16, 0), 15], &coords, &[]).primitives().unwrap();
    let fills: Vec<usize> = p.iter().map(|x| if let MarkupShape::Fill(v) = &x.shape { v.len() } else { 0 }).collect();
    assert_eq!(fills, [3, 6, 9]);
}

#[test]
fn text_in_a_frame_draw_block_sits_at_the_matrix_offset() {
    // frame draw at (5, 6, 7), then a matrix scaling 2 and moving (-3, -4) pixels, then text
    let mut coords = vec![5., 6., 7.];
    coords.extend([2., 0., 0., 0., 0., 2., 0., 0., 0., 0., 1., 0., -3., -4., 0., 1.]);
    coords.extend([40., 10.]);
    let codes = [extra(7, 3), 3, MATRIX | 1, 16, extra(13, 1), 0, 1, extra(14, 1), 2, 1, MATRIX, 0, extra(7, 0), 0];
    let p = tess(&codes, &coords, &["unused", "Ø12 ±0.1"]).primitives().unwrap();
    assert_eq!(p.len(), 1);
    assert_eq!((p[0].mode, p[0].anchor), (MarkupMode::FrameDraw, [5., 6., 7.]));
    let MarkupShape::Text { text, width, height, at, scale, font, .. } = &p[0].shape else { panic!("{:?}", p[0].shape) };
    assert_eq!((text.as_str(), *width, *height, *at, *scale, *font), ("Ø12 ±0.1", 40., 10., [-3., -4., 0.], 2., 1));
}

#[test]
fn text_in_the_model_takes_the_matrix_place_and_axes() {
    // a matrix turning x onto y, at (1, 2, 3)
    let mut coords = vec![0., 1., 0., 0., -1., 0., 0., 0., 0., 0., 1., 0., 1., 2., 3., 1.];
    coords.extend([4., 1.]);
    let codes = [MATRIX | 1, 16, extra(14, 1), 2, 0, MATRIX, 0];
    let p = tess(&codes, &coords, &["A"]).primitives().unwrap();
    let MarkupShape::Text { at, x_axis, y_axis, .. } = &p[0].shape else { panic!() };
    assert_eq!((*at, *x_axis, *y_axis), ([1., 2., 3.], [0., 1., 0.], [-1., 0., 0.]));
    assert_eq!(p[0].mode, MarkupMode::Model);
}

#[test]
fn face_view_block_keeps_its_origin_for_what_it_holds() {
    let coords = [9., 8., 7., 0., 0., 0., 1., 1., 1., 2., 1.];
    let codes = [extra(6, 2), 3, 0, 6, extra(14, 1), 2, 0, extra(6, 0), 0];
    let p = tess(&codes, &coords, &["note"]).primitives().unwrap();
    assert_eq!(p.len(), 2);
    assert!(p.iter().all(|x| x.mode == MarkupMode::FaceView && x.anchor == [9., 8., 7.]));
    let MarkupShape::Text { at, .. } = &p[1].shape else { panic!() };
    assert_eq!(*at, [9., 8., 7.]);
}

#[test]
fn line_width_is_kept_until_reset() {
    let coords = [0.5, 0., 0., 0., 1., 0., 0., 0., 0., 0., 1., 0., 0.];
    let codes = [extra(17, 0), 1, 0, 6, extra(17, 0), 0, 0, 6];
    let p = tess(&codes, &coords, &[]).primitives().unwrap();
    assert_eq!((p[0].line_width, p[1].line_width), (Some(0.5), None));
}

#[test]
fn broken_code_lists_are_refused() {
    let refused = |codes: &[u32], coords: &[f64], texts: &[&str]| matches!(tess(codes, coords, texts).primitives(), Err(PrcError::Malformed(_)));
    // past the coordinates
    assert!(refused(&[0, 6], &[0.; 3], &[]));
    // an entity cut in half
    assert!(refused(&[0], &[], &[]));
    // a colour's inner code missing
    assert!(refused(&[extra(11, 1), 0], &[], &[]));
    // a matrix ended that never began, and one left open
    assert!(refused(&[MATRIX, 0], &[], &[]));
    assert!(refused(&[MATRIX | 1, 16], &[0.; 16], &[]));
    // a block left open
    assert!(refused(&[extra(6, 1), 3], &[0.; 3], &[]));
    // a string that is not there
    assert!(refused(&[extra(14, 1), 2, 3], &[1., 1.], &["only"]));
    // an unknown kind
    assert!(refused(&[extra(30, 0), 0], &[], &[]));
}

#[test]
fn hidden_behaviour_is_read() {
    let mut m = tess(&[], &[], &[]);
    assert!(!m.hidden());
    m.behaviour = super::MARKUP_IS_HIDDEN;
    assert!(m.hidden());
}
