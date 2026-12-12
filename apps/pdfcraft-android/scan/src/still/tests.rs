use super::*;

fn supported(photo: &Photo, q: Quad, peak: f32) -> bool {
    let first = Evidence::measure(photo, Quad([[0., 0.], [128., 0.], [128., 96.], [0., 96.]]), 0.7);
    Evidence::measure(photo, q, peak).acceptable(&first, false, false)
}

fn scene() -> (Photo, Quad) {
    let mut rgb = vec![45; 128 * 96 * 3];
    for y in 20..76 {
        for x in 32..96 {
            let at = (y * 128 + x) * 3;
            rgb[at..at + 3].fill(219);
        }
    }
    let q = Quad::new([[32., 20.], [96., 20.], [96., 76.], [32., 76.]]).unwrap();
    (Photo { width: 128, height: 96, rgb }, q)
}

#[test]
fn inner_sheet_needs_four_clear_sides_away_from_the_frame() {
    let (mut photo, q) = scene();
    assert!(supported(&photo, q, 0.8));
    let mut wrong = q;
    wrong.0[0][0] = 1.;
    assert!(!supported(&photo, wrong, 0.99));
    // Keep three high-contrast edges but slide the bottom side into the paper.
    wrong = q;
    wrong.0[2][1] -= 12.;
    wrong.0[3][1] -= 12.;
    assert!(!supported(&photo, wrong, 0.99));
    photo.rgb.fill(124);
    assert!(!supported(&photo, q, 0.99));
}

#[test]
fn a_bright_close_up_with_print_stays_a_full_page() {
    let (mut photo, _) = scene();
    assert!(!surroundings(&photo).printed);
    photo.rgb.fill(250);
    assert!(surroundings(&photo).printed);
    for y in (0..96).step_by(6) {
        for x in (0..128).step_by(9) {
            let i = (128 * y + x) * 3;
            photo.rgb[i..i + 3].fill(0);
        }
    }
    assert!(surroundings(&photo).printed);
}

#[test]
fn extension_repeats_the_nearest_pixel_on_each_side() {
    let photo = Photo { width: 2, height: 2, rgb: (1..=12).collect() };
    let view = Window { view: View::Extended, border: 1, w: 4, h: 4 }.image(&photo);
    assert_eq!((view.width, view.height), (4, 4));
    let row = |y: usize| &view.rgb[y * 12..y * 12 + 12];
    assert_eq!(row(0), &[1, 2, 3, 1, 2, 3, 4, 5, 6, 4, 5, 6]);
    assert_eq!(row(0), row(1));
    assert_eq!(row(3), &[7, 8, 9, 7, 8, 9, 10, 11, 12, 10, 11, 12]);
    assert_eq!(row(3), row(2));
}

#[test]
fn no_second_finder_leaves_an_absent_or_clipped_proposal_alone() {
    let (photo, _) = scene();
    let mut found = crate::detect::detect_with(&photo, crate::detect::Finder::Off);
    assert!(verify(&photo, &found, false).quad.is_none());
    found.quad = Some(Quad([[0., 0.], [128., 0.], [128., 96.], [0., 96.]]));
    found.source = QuadSource::Model;
    found.confidence = 0.99;
    let kept = verify(&photo, &found, false);
    assert!(!kept.fitted && !kept.recovered);
    assert_eq!((kept.extra_views, kept.chosen_view), (0, "initial"));
    assert_eq!(kept.quad, found.quad);
}

#[test]
fn a_large_coloured_panel_inside_pale_margins_is_not_a_card() {
    let (mut photo, _) = scene();
    photo.rgb.fill(210);
    for y in 9..87 {
        for x in 11..117 {
            let i = (128 * y + x) * 3;
            photo.rgb[i..i + 3].copy_from_slice(&[110, 150, 190]);
        }
    }
    assert!(surroundings(&photo).printed);
}

#[test]
fn every_transformed_pixel_maps_back_to_the_original_away_from_padding() {
    let (mut photo, _) = scene();
    for (i, px) in photo.rgb.as_chunks_mut::<3>().0.iter_mut().enumerate() {
        px.copy_from_slice(&[(i % 128) as u8, (i / 128) as u8, 95]);
    }
    for view in [View::Extended, View::Half, View::Left, View::Right, View::Centre] {
        let window = Window::new(&photo, view).unwrap();
        let transformed = window.image(&photo);
        let rotated = matches!(view, View::Left | View::Right);
        assert_eq!(transformed.width, if rotated { window.h } else { window.w });
        // Independently map three original pixels into each view and check channel order.
        let d = window.border;
        for [x, y] in [[33_i32, 29], [70, 62], [80, 51]] {
            let (u, v) = (x + d, y + d);
            let (w, h) = (window.w as i32, window.h as i32);
            let (a, b) = match view {
                View::Left => (v, w - 1 - u),
                View::Right => (h - 1 - v, u),
                View::Half => (w - 1 - u, h - 1 - v),
                _ => (u, v),
            };
            let off = 3 * (b as usize * transformed.width as usize + a as usize);
            assert_eq!(&transformed.rgb[off..off + 3], &[x as u8, y as u8, 95]);
            let point = window.back([f64::from(a) + 0.5, f64::from(b) + 0.5]);
            assert_eq!(point, [f64::from(x) + 0.5, f64::from(y) + 0.5]);
        }
    }
}

#[test]
fn narrow_images_skip_the_centre_crop_and_bad_buffers_skip_all_views() {
    let mut photo = Photo { width: 350, height: 42, rgb: vec![210; 350 * 42 * 3] };
    assert!(Window::new(&photo, View::Centre).is_none());
    let found = crate::detect::detect_with(&photo, crate::detect::Finder::Off);
    photo.rgb.pop();
    let checked = verify(&photo, &found, true);
    assert_eq!(checked.extra_views, 0);
    assert_eq!(checked.chosen_view, "none");
}

#[test]
fn centre_view_cannot_turn_a_large_panel_into_a_small_receipt() {
    let (photo, panel) = scene();
    let evidence = Evidence::measure(&photo, panel, 0.95);
    assert!(!evidence.acceptable(&evidence, false, true));
    let receipt = Evidence { area: 0.045, margin: 0.3, peak: 0.91, mean: 0.51, least: 0.4, skew: 0.08 };
    assert!(receipt.acceptable(&evidence, false, true));
    let noise = Evidence { least: 0.02, ..receipt };
    assert!(!noise.acceptable(&evidence, false, true));
}

#[test]
fn agreement_is_relative_to_sheet_area_and_checks_every_corner() {
    let (_, q) = scene();
    let mut near = q;
    near.0[3][0] += 2.;
    let area = q.area() / (128. * 96.);
    assert!(agrees(q, near, 128., 96., area));
    assert!(!agrees(q, near, 128., 96., 0.005));
    near.0[3][0] += 12.;
    assert!(!agrees(q, near, 128., 96., area));
}

#[test]
fn repeat_support_requires_four_edges_and_limits_outside_corners() {
    let (photo, q) = scene();
    let evidence = Evidence::measure(&photo, q, 0.7);
    assert!(evidence.repeatable());
    assert!(!Evidence { least: 0.1, ..evidence }.repeatable());
    assert!(!Evidence { margin: -0.08, ..evidence }.repeatable());
    assert!(!Evidence { peak: 0.22, ..evidence }.repeatable());
}

fn pile() -> (Photo, Quad) {
    // The rear page occupies the right side of the photo. Its left edge
    // passes behind the front page. Leave a 3 px shadow on the right.
    let mut rgb = vec![51; 200 * 160 * 3];
    for y in 0..160 {
        for x in 0..200 {
            let c = if (52..133).contains(&x) && (40..120).contains(&y) {
                239
            } else if (49..136).contains(&x) && (37..123).contains(&y) {
                99
            } else if (91..186).contains(&x) && (13..146).contains(&y) {
                203
            } else {
                51
            };
            let at = (y * 200 + x) * 3;
            rgb[at..at + 3].fill(c);
        }
    }
    (Photo { width: 200, height: 160, rgb }, Quad([[91., 13.], [186., 13.], [186., 146.], [91., 146.]]))
}

#[test]
fn a_crossing_front_sheet_must_have_its_own_perimeter() {
    let (mut photo, rear) = pile();
    let mut checked = Proposal::initial(Some(rear));
    check_sheets(&photo, &mut checked);
    let q = checked.quad.unwrap();
    assert_eq!((checked.chosen_view, checked.extra_views), ("front", 0));
    assert!(checked.recovered);
    for ([x, y], [a, b]) in q.0.into_iter().zip([[52., 40.], [133., 40.], [133., 120.], [52., 120.]]) {
        assert!((x - a).abs() < 3. && (y - b).abs() < 3.);
    }
    // Remove the bottom boundary. Do not guess how far that leaf extends.
    for y in 120..160 {
        for x in 52..133 {
            let at = (y * 200 + x) * 3;
            photo.rgb[at..at + 3].fill(239);
        }
    }
    assert_eq!(sheets::front(&photo, rear), None);
}

#[test]
fn inset_print_and_an_unrelated_side_sheet_do_not_replace_a_page() {
    let (photo, _) = pile();
    let surrounding = Quad([[18., 10.], [182., 10.], [182., 150.], [18., 150.]]);
    assert_eq!(sheets::front(&photo, surrounding), None);
    let separate = Quad([[139., 10.], [189., 10.], [189., 150.], [139., 150.]]);
    assert_eq!(sheets::front(&photo, separate), None);
}

#[test]
fn extra_sheet_checks_are_disabled_without_the_second_finder_or_valid_pixels() {
    let (mut photo, rear) = pile();
    let mut found = crate::detect::detect_with(&photo, crate::detect::Finder::Off);
    found.quad = Some(rear);
    let normal = verify_with(&photo, &found, false, false);
    let no_finder = verify_import(&photo, &found, false, false, true);
    assert_eq!(no_finder.quad, normal.quad);
    assert_eq!(no_finder.extra_views, 0);
    photo.rgb.pop();
    assert_eq!(verify_import(&photo, &found, true, false, true).quad, Some(rear));
}

#[test]
fn blank_pages_skip_the_extra_network_pass() {
    for color in [[235, 235, 235], [238, 220, 196], [90, 140, 210]] {
        let photo = Photo { width: 200, height: 160, rgb: color.repeat(200 * 160) };
        let mut result = Proposal::initial(None);
        check_sheets(&photo, &mut result);
        assert_eq!((result.quad, result.extra_views, result.chosen_view), (None, 0, "none"));
    }
}

#[test]
fn monochrome_sheets_skip_the_extra_network_pass() {
    let (photo, _) = pile();
    let mut result = Proposal::initial(None);
    check_sheets(&photo, &mut result);
    assert_eq!((result.quad, result.extra_views), (None, 0));
}
