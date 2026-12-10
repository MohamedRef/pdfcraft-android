//! The text's lean after flattening ([`crate::level`]) and the grid turned by it.

use crate::flatten::{flat_grid, photo_point, unwarp};
use crate::level::{MIN_DEGREES, MIN_RULES, page_tilt_with, rule_tilt, text_tilt};
use crate::{Luma, Photo, Quad, Rgb};

const W: usize = 600;
const H: usize = 800;

/// Lines of words on a level page: a line every 28 pixels, 9 tall, its words made of strokes two
/// pixels wide, inside a margin.
fn ink(u: f64, v: f64) -> bool {
    if !(60.0..540.0).contains(&u) || !(70.0..730.0).contains(&v) {
        return false;
    }
    let line = ((v - 70.0) / 28.0).floor();
    let in_line = (v - 70.0) - line * 28.0 < 9.0;
    let in_word = ((u + line * 13.0) / 47.0).fract() < 0.78;
    let stroke = (u / 2.0).floor() as i64 % 2 == 0;
    in_line && in_word && stroke
}

/// The page with its lines turned so that a turn of `degrees` anticlockwise lays them level:
/// lines that fall towards the right for more than 0.
fn page(degrees: f64) -> Luma {
    let (s, c) = degrees.to_radians().sin_cos();
    let (cx, cy) = (W as f64 / 2.0, H as f64 / 2.0);
    let data = (0..H)
        .flat_map(|y| (0..W).map(move |x| (x, y)))
        .map(|(x, y)| {
            let (dx, dy) = (x as f64 + 0.5 - cx, y as f64 + 0.5 - cy);
            // where the turn that levels the page takes this pixel
            if ink(c * dx + s * dy + cx, -s * dx + c * dy + cy) { 30 } else { 235 }
        })
        .collect();
    Luma { width: W as u32, height: H as u32, data }
}

fn photo_of(page: &Luma) -> Photo {
    Photo { width: page.width, height: page.height, rgb: page.data.iter().flat_map(|&v| [v, v, v]).collect() }
}

fn grey(page: &Rgb) -> Luma {
    Luma { width: page.width, height: page.height, data: page.data.chunks_exact(3).map(|p| p[0]).collect() }
}

fn whole() -> Quad {
    Quad([[0.0, 0.0], [W as f64, 0.0], [W as f64, H as f64], [0.0, H as f64]])
}

#[test]
fn a_page_turned_by_a_known_angle_gives_it_back_within_a_step() {
    for degrees in [-2.4, -1.0, -0.35, 0.6, 1.25, 2.2] {
        let tilt = text_tilt(&page(degrees)).expect("a page of text is measured");
        assert!((tilt.degrees - degrees).abs() <= 0.051, "{degrees}°: found {:?}", tilt);
        assert!(tilt.sure() && tilt.worth_turning(), "{degrees}°: {:?}", tilt);
    }
}

/// A page whose halves lean opposite ways (the left half's lines rising 2.5°, the right half's
/// falling 2°) has no one lean to take out, so it is not turned.
#[test]
fn a_page_whose_halves_lean_opposite_ways_is_not_turned() {
    let (left, right) = (page(2.5), page(-2.0));
    let data = (0..W * H).map(|i| if i % W < W / 2 { left.data[i] } else { right.data[i] }).collect();
    let tilt = text_tilt(&Luma { width: W as u32, height: H as u32, data }).unwrap();
    assert!((tilt.halves[0] - 2.5).abs() <= 0.051 && (tilt.halves[1] + 2.0).abs() <= 0.051, "{tilt:?}");
    assert!(!tilt.sure() && !tilt.worth_turning(), "{tilt:?}");
}

#[test]
fn a_level_page_is_left_as_it_is() {
    let tilt = text_tilt(&page(0.0)).unwrap();
    assert!(tilt.degrees.abs() < MIN_DEGREES, "{tilt:?}");
    assert!(!tilt.worth_turning());
}

#[test]
fn a_blank_page_is_not_measured_and_noise_is_never_turned() {
    let blank = Luma { width: W as u32, height: H as u32, data: vec![235; W * H] };
    assert_eq!(text_tilt(&blank), None);
    let mut seed = 0x2545_f491_4f6c_dd1du64;
    let noise = (0..W * H)
        .map(|_| {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            (seed % 256) as u8
        })
        .collect();
    let tilt = text_tilt(&Luma { width: W as u32, height: H as u32, data: noise });
    assert!(tilt.is_none_or(|t| !t.worth_turning()), "{tilt:?}");
}

#[test]
fn a_page_too_small_or_not_its_size_is_not_measured() {
    assert_eq!(text_tilt(&Luma { width: 20, height: 400, data: vec![0; 8000] }), None);
    assert_eq!(text_tilt(&Luma { width: 100, height: 100, data: vec![0; 99] }), None);
}

#[test]
fn the_same_page_gives_the_same_lean_twice() {
    let p = page(0.85);
    assert_eq!(text_tilt(&p), text_tilt(&p));
}

#[test]
fn a_grid_turned_by_nothing_is_the_same_grid() {
    let grid = flat_grid(&whole(), 31, 45).unwrap();
    let same = grid.turned(0.0, W as u32, H as u32);
    assert_eq!((same.cols, same.rows), (31, 45));
    let off = grid.xy.iter().zip(&same.xy).map(|(a, b)| (a - b).abs()).fold(0.0f32, f32::max);
    assert!(off < 1e-3, "{off}");
}

#[test]
fn a_turned_grid_turns_the_page_about_its_centre() {
    let grid = flat_grid(&whole(), 31, 45).unwrap();
    let turned = grid.turned(2.0, W as u32, H as u32);
    let (cx, cy) = (W as f64 / 2.0, H as f64 / 2.0);
    let (s, c) = 2.0f64.to_radians().sin_cos();
    for (dx, dy) in [(0.0, 0.0), (120.0, 0.0), (0.0, -150.0), (-90.0, 110.0)] {
        let p = photo_point(&turned, W as u32, H as u32, [cx + dx, cy + dy]);
        let want = [cx + c * dx - s * dy, cy + s * dx + c * dy];
        assert!((p[0] - want[0]).hypot(p[1] - want[1]) < 0.05, "{dx},{dy}: {p:?} not {want:?}");
    }
}

#[test]
fn a_page_drawn_from_its_turned_grid_is_level() {
    for degrees in [-1.6, 0.9] {
        let photo = photo_of(&page(degrees));
        let found = text_tilt(&page(degrees)).unwrap();
        let turned = flat_grid(&whole(), 31, 45).unwrap().turned(found.degrees, W as u32, H as u32);
        let drawn = unwarp(&photo, &turned, W as u32, H as u32, 2).unwrap();
        let after = text_tilt(&grey(&drawn)).unwrap();
        assert!(after.degrees.abs() <= 0.051, "{degrees}°: still {after:?}");
    }
}

#[test]
fn a_grid_is_levelled_from_the_page_it_draws() {
    let photo = photo_of(&page(1.4));
    let grid = flat_grid(&whole(), 31, 45).unwrap();
    let (turned, tilt) = crate::level::leveled_grid(&photo, &grid, (W as u32, H as u32), 2);
    let tilt = tilt.expect("measured");
    assert!((tilt.degrees - 1.4).abs() <= 0.051, "{tilt:?}");
    let drawn = unwarp(&photo, &turned.expect("turned"), W as u32, H as u32, 2).unwrap();
    assert!(text_tilt(&grey(&drawn)).unwrap().degrees.abs() <= 0.051);
    // a level page's grid is left alone
    let (kept, level) = crate::level::leveled_grid(&photo_of(&page(0.0)), &grid, (W as u32, H as u32), 2);
    assert!(kept.is_none() && level.is_some_and(|t| t.degrees.abs() < MIN_DEGREES));
}

/// A ruled notebook page: a thin grey rule every 32 pixels across the whole page, leaning so that
/// a turn of `rules` degrees lays it level, and writing on it ([`ink`]) leaning `writing` degrees.
fn ruled_page(rules: f64, writing: f64) -> Luma {
    ruled_page_with(rules, writing, 1.5)
}

/// [`ruled_page`] with rules `thick` pixels thick.
fn ruled_page_with(rules: f64, writing: f64, thick: f64) -> Luma {
    let (sr, cr) = rules.to_radians().sin_cos();
    let (sw, cw) = writing.to_radians().sin_cos();
    let (cx, cy) = (W as f64 / 2.0, H as f64 / 2.0);
    let data = (0..H)
        .flat_map(|y| (0..W).map(move |x| (x, y)))
        .map(|(x, y)| {
            let (dx, dy) = (x as f64 + 0.5 - cx, y as f64 + 0.5 - cy);
            if ink(cw * dx + sw * dy + cx, -sw * dx + cw * dy + cy) {
                return 30;
            }
            let v = -sr * dx + cr * dy + cy;
            if (v - 20.0).rem_euclid(32.0) < thick { 170 } else { 235 }
        })
        .collect();
    Luma { width: W as u32, height: H as u32, data }
}

#[test]
fn printed_rules_give_the_pages_lean_whatever_the_writing_does() {
    for (rules, writing) in [(1.2, -0.8), (-0.6, 1.5), (0.0, 2.0)] {
        let tilt = rule_tilt(&ruled_page(rules, writing)).expect("the rules are found");
        println!("rules {rules}° writing {writing}°: {tilt:?}");
        assert!((tilt.degrees - rules).abs() <= 0.051, "rules {rules}° writing {writing}°: {tilt:?}");
        assert!(tilt.rules >= MIN_RULES && tilt.sure());
    }
}

/// Rules three pixels thick leaning a little: sheared level or a fifth of a degree off, each row
/// of such a rule still holds a run across most of the page, so the runs alone could not tell
/// those leans apart (on the owner's notebook leaves, rules found level leaned 0.2° to 0.3°).
/// The line through each rule's pixels can.
#[test]
fn thick_rules_leaning_a_little_give_their_lean() {
    for rules in [0.3, -0.2, 0.15, 0.45] {
        let tilt = rule_tilt(&ruled_page_with(rules, 1.0, 3.0)).expect("the rules are found");
        println!("thick rules {rules}°: {tilt:?}");
        assert!((tilt.degrees - rules).abs() <= 0.051, "thick rules {rules}°: {tilt:?}");
    }
}

#[test]
fn a_page_of_text_alone_has_no_rules() {
    assert_eq!(rule_tilt(&page(1.0)), None);
    assert_eq!(rule_tilt(&Luma { width: 20, height: 400, data: vec![0; 8000] }), None);
}

/// Lines of bold print leaning `degrees`: words are dark bands 7 rows high, a few pixels apart.
fn bold_print(degrees: f64) -> Luma {
    let (s, c) = degrees.to_radians().sin_cos();
    let (cx, cy) = (W as f64 / 2.0, H as f64 / 2.0);
    let data = (0..H)
        .flat_map(|y| (0..W).map(move |x| (x, y)))
        .map(|(x, y)| {
            let (dx, dy) = (x as f64 + 0.5 - cx, y as f64 + 0.5 - cy);
            let (u, v) = (c * dx + s * dy + cx, -s * dx + c * dy + cy);
            let in_line = (v - 30.0).rem_euclid(22.0) < 7.0 && v > 20.0 && v < H as f64 - 20.0;
            let word = (u / 9.0).floor() as i64;
            let in_word = u > 30.0 && u < W as f64 - 30.0 && word.rem_euclid(7) != 0;
            if in_line && in_word { 40 } else { 235 }
        })
        .collect();
    Luma { width: W as u32, height: H as u32, data }
}

/// Bold print under the closing is a dark band a line of text high, with words close enough to
/// bridge: without the rules' thinness it read as rules, and a page of print was turned by its
/// own lean (1.75° on one of the owner's pages, whose text was level).
#[test]
fn bold_print_is_not_taken_for_rules() {
    for degrees in [0.0, 1.5] {
        assert_eq!(rule_tilt(&bold_print(degrees)), None, "{degrees}°");
    }
}

/// A printed book's page: lines of text under a header rule and over a footer rule, each three
/// rows thick, the rules leaning `rules` and the text level.
fn header_and_footer(rules: f64) -> Luma {
    let (s, c) = rules.to_radians().sin_cos();
    let (cx, cy) = (W as f64 / 2.0, H as f64 / 2.0);
    let data = (0..H)
        .flat_map(|y| (0..W).map(move |x| (x, y)))
        .map(|(x, y)| {
            let (dx, dy) = (x as f64 + 0.5 - cx, y as f64 + 0.5 - cy);
            if ink(x as f64 + 0.5, y as f64 + 0.5) {
                return 30;
            }
            let v = -s * dx + c * dy + cy;
            let on_rule = ((40.0..43.0).contains(&v) || (760.0..763.0).contains(&v)) && (40.0..560.0).contains(&(x as f64));
            if on_rule { 60 } else { 235 }
        })
        .collect();
    Luma { width: W as u32, height: H as u32, data }
}

/// A book's header and footer rules are two rules, however many rows thick: too few to level the
/// page by. Counted row by row they made six, and a page of level text was turned by its header
/// (2° on one of the owner's pages).
#[test]
fn a_header_and_a_footer_rule_are_too_few_rules() {
    assert_eq!(rule_tilt(&header_and_footer(1.5)), None);
    let page = header_and_footer(1.5);
    let rgb = Rgb { width: page.width, height: page.height, data: page.data.iter().flat_map(|&v| [v, v, v]).collect() };
    let tilt = page_tilt_with(&rgb, true).expect("the text is measured");
    assert!(tilt.rules == 0 && tilt.degrees.abs() <= 0.1, "{tilt:?}");
}

#[test]
fn a_ruled_page_is_levelled_by_its_rules_only_when_asked() {
    let photo = photo_of(&ruled_page(1.4, -1.0));
    let grid = flat_grid(&whole(), 31, 45).unwrap();
    let (turned, tilt) = crate::level::leveled_grid_with(&photo, &grid, (W as u32, H as u32), 2, true);
    let tilt = tilt.expect("measured");
    assert!((tilt.degrees - 1.4).abs() <= 0.051 && tilt.rules >= MIN_RULES, "{tilt:?}");
    let drawn = unwarp(&photo, &turned.expect("turned"), W as u32, H as u32, 2).unwrap();
    let after = rule_tilt(&grey(&drawn)).expect("the rules are still there");
    assert!(after.degrees.abs() <= 0.051, "{after:?}");
    // without rules the text's lean is used, as before
    let (_, text) = crate::level::leveled_grid(&photo, &grid, (W as u32, H as u32), 2);
    assert_eq!(text.map(|t| t.rules), Some(0));
}
