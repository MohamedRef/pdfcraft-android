//! #1165: cross sections of the opening view and the stream's animation style.

use std::sync::Arc;

use super::*;

/// A one-page document whose only annotation is a 3D annotation (object 4) over the 3D stream
/// object 5 with `stream_extra` in its dictionary; the annotation has `/3DV view`.
fn doc(view: &str, stream_extra: &str) -> Document {
    let objs: Vec<String> = vec![
        "<< /Type /Catalog /Pages 2 0 R >>".into(),
        "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 612 792] >>".into(),
        "<< /Type /Page /Parent 2 0 R /Annots [4 0 R] >>".into(),
        format!("<< /Type /Annot /Subtype /3D /Rect [0 0 100 100] /3DD 5 0 R {view} >>"),
        format!("<< /Type /3D /Subtype /PRC {stream_extra} /Length 3 >>\nstream\nPRC\nendstream"),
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
    Document::open(Arc::new(out)).expect("opens")
}

fn near(a: [f64; 3], b: [f64; 3]) -> bool {
    a.iter().zip(b).all(|(x, y)| (x - y).abs() < 1e-9)
}

#[test]
fn a_view_without_sections_cuts_nothing() {
    let d = doc("/3DV << /Type /3DView /XN (Plain) >>", "");
    assert_eq!(model_3d_sections(&d, 0, 0), Ok(Vec::new()));
    let d = doc("", "");
    assert_eq!(model_3d_sections(&d, 0, 0), Ok(Vec::new()));
}

#[test]
fn a_section_with_no_entries_takes_the_defaults() {
    let d = doc("/3DV << /SA [<< /Type /3DCrossSection >>] >>", "");
    let s = model_3d_sections(&d, 0, 0).unwrap();
    assert_eq!(s, vec![Section3d::default()]);
    let (n, off) = s[0].plane();
    assert!(near(n, [1.0, 0.0, 0.0]) && off.abs() < 1e-12, "{n:?} {off}");
}

#[test]
fn the_sections_entries_are_read_and_its_plane_turned() {
    let view = "/3DV << /SA [<< /C [0 0 5] /O [0 null 90] /PO 0.25 /PC [/DeviceRGB 1 0 0] /IV true /IC [/DeviceRGB 0 0 1] >>] >>";
    let d = doc(view, "");
    let s = &model_3d_sections(&d, 0, 0).unwrap()[0];
    assert!(near(s.centre, [0.0, 0.0, 5.0]));
    assert_eq!(s.orientation, [Some(0.0), None, Some(90.0)]);
    assert_eq!(s.plane_opacity, 0.25);
    assert!(near(s.plane_colour, [1.0, 0.0, 0.0]));
    assert!(s.intersection_visible);
    assert!(near(s.intersection_colour, [0.0, 0.0, 1.0]));
    // starts perpendicular to y; 90° about z turns +y to -x
    let (n, off) = s.plane();
    assert!(near(n, [-1.0, 0.0, 0.0]), "{n:?}");
    assert!(off.abs() < 1e-12);
}

#[test]
fn sections_follow_the_default_view_of_the_stream() {
    let d = doc("", "/VA [<< /XN (A) >> << /XN (B) /SA [<< /C [1 2 3] /O [null 0 0] >>] >>] /DV 1");
    let s = model_3d_sections(&d, 0, 0).unwrap();
    assert_eq!(s.len(), 1);
    let (n, off) = s[0].plane();
    assert!(near(n, [1.0, 0.0, 0.0]) && (off - 1.0).abs() < 1e-12);
}

#[test]
fn an_orientation_with_no_null_or_two_is_left_at_the_default() {
    for o in ["[0 0 0]", "[null null 0]", "[0 0]"] {
        let d = doc(&format!("/3DV << /SA [<< /O {o} >>] >>"), "");
        assert_eq!(model_3d_sections(&d, 0, 0).unwrap()[0].orientation, Section3d::default().orientation, "{o}");
    }
}

#[test]
fn the_animation_style_is_read_from_the_stream() {
    let d = doc("", "/AN << /Type /3DAnimationStyle /Subtype /Oscillating /PC -1 /TM 2.5 >>");
    assert_eq!(model_3d_animation(&d, 0, 0), Ok(Some(Animation3d { kind: AnimationKind::Oscillating, play_count: -1, time_multiplier: 2.5 })));
    let d = doc("", "/AN << /Subtype /Linear /TM -3 >>");
    assert_eq!(model_3d_animation(&d, 0, 0), Ok(Some(Animation3d { kind: AnimationKind::Linear, play_count: 0, time_multiplier: 1.0 })));
    let d = doc("", "/AN << >>");
    assert_eq!(model_3d_animation(&d, 0, 0).unwrap().map(|a| a.kind), Some(AnimationKind::None));
    let d = doc("", "");
    assert_eq!(model_3d_animation(&d, 0, 0), Ok(None));
}

#[test]
fn a_missing_annotation_is_an_error() {
    let d = doc("", "");
    assert!(model_3d_sections(&d, 0, 3).is_err());
    assert!(model_3d_animation(&d, 0, 3).is_err());
}
