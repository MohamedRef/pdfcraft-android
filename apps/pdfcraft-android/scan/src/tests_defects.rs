//! Fingers, glare and stains (#306), on pages drawn here: what is found, what is filled, and
//! that nothing over print is filled.

use crate::defects::{fill_blank, fill_fingers, find, normalise_stains, remove_fingers, remove_fingers_magic_pro};
use crate::warp::Rgb;

const W: u32 = 1200;
const H: u32 = 1600;
const PAPER: [u8; 3] = [245, 243, 238];
const INK: [u8; 3] = [30, 30, 35];

fn sheet(colour: [u8; 3]) -> Rgb {
    Rgb { width: W, height: H, data: colour.iter().copied().cycle().take((W * H * 3) as usize).collect() }
}

fn set(page: &mut Rgb, x: u32, y: u32, c: [u8; 3]) {
    let i = ((y * page.width + x) * 3) as usize;
    page.data[i..i + 3].copy_from_slice(&c);
}

fn get(page: &Rgb, x: u32, y: u32) -> [u8; 3] {
    let i = ((y * page.width + x) * 3) as usize;
    [page.data[i], page.data[i + 1], page.data[i + 2]]
}

/// Lines of "print": bars 10 px high every 30 px, with gaps for words, inside the rectangle.
fn print(page: &mut Rgb, x0: u32, y0: u32, x1: u32, y1: u32) {
    for y in y0..y1 {
        if (y - y0) % 30 >= 10 {
            continue;
        }
        for x in x0..x1 {
            if (x - x0) % 70 < 58 {
                set(page, x, y, INK);
            }
        }
    }
}

/// A page with print in its middle and blank margins.
fn printed() -> Rgb {
    let mut page = sheet(PAPER);
    print(&mut page, 150, 200, 1050, 1100);
    page
}

/// A finger: a rounded bar `width` px wide reaching `length` px into the page from the bottom
/// edge, centred at `cx`, in a skin colour, with a soft shading across it.
fn finger_from_bottom(page: &mut Rgb, cx: u32, width: u32, length: u32) {
    let r = width as f32 / 2.0;
    for y in H - length..H {
        for x in cx - width / 2..cx + width / 2 {
            let dx = x as f32 - cx as f32;
            let tip = (H - length) as f32 + r;
            if (y as f32) < tip && dx.hypot(y as f32 - tip) > r {
                continue;
            }
            let shade = 1.0 - 0.15 * (dx / r).powi(2);
            set(page, x, y, [(212.0 * shade) as u8, (160.0 * shade) as u8, (128.0 * shade) as u8]);
        }
    }
}

fn finger_from_bottom_colour(page: &mut Rgb, cx: u32, width: u32, length: u32, colour: [u8; 3]) {
    let r = width as f32 / 2.0;
    for y in H - length..H {
        for x in cx - width / 2..cx + width / 2 {
            let dx = x as f32 - cx as f32;
            let tip = (H - length) as f32 + r;
            if (y as f32) < tip && dx.hypot(y as f32 - tip) > r { continue; }
            set(page, x, y, colour);
        }
    }
}

/// The same from the left edge, at height `cy`.
fn finger_from_left(page: &mut Rgb, cy: u32, width: u32, length: u32) {
    let r = width as f32 / 2.0;
    for x in 0..length {
        for y in cy - width / 2..cy + width / 2 {
            let dy = y as f32 - cy as f32;
            let tip = length as f32 - r;
            if (x as f32) > tip && dy.hypot(x as f32 - tip) > r {
                continue;
            }
            set(page, x, y, [212, 160, 128]);
        }
    }
}

fn same(a: &Rgb, b: &Rgb) -> bool {
    a.data == b.data
}

/// The issue's first test, part one: a finger on a blank margin is found and filled with paper.
#[test]
fn a_finger_on_blank_margin_is_filled() {
    let mut page = printed();
    finger_from_bottom(&mut page, 300, 110, 260);
    let found = find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1, "{:?}", found.fingers.iter().map(|r| r.area).collect::<Vec<_>>());
    assert!(!found.fingers[0].covers_ink);
    assert_eq!(found.flagged(), 0);
    let mut fixed = page.clone();
    assert_eq!(fill_blank(&mut fixed, &found), 1);
    // where the finger was is paper now, to within the grain
    for (x, y) in [(300, 1590), (300, 1450), (260, 1500), (340, 1500)] {
        let c = get(&fixed, x, y);
        for k in 0..3 {
            assert!(c[k].abs_diff(PAPER[k]) <= 6, "({x}, {y}): {c:?}");
        }
    }
    // and the print is untouched
    for (x, y) in [(150, 200), (500, 1095), (1040, 600)] {
        assert_eq!(get(&fixed, x, y), get(&page, x, y), "({x}, {y})");
    }
}

/// The issue's first test, part two: the same finger over print is flagged and not filled.
#[test]
fn a_finger_over_print_is_flagged_not_filled() {
    let mut page = printed();
    finger_from_left(&mut page, 600, 110, 300);
    let found = find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1);
    assert!(found.fingers[0].covers_ink);
    assert_eq!(found.flagged(), 1);
    let mut fixed = page.clone();
    assert_eq!(fill_blank(&mut fixed, &found), 0);
    assert!(same(&fixed, &page));
}

/// Skin as the Auto look leaves it on the owner's photos: lit, and under a hand's shadow.
const SKIN: [u8; 3] = [226, 150, 118];
const SKIN_IN_SHADOW: [u8; 3] = [120, 62, 48];

/// A fingertip that only just comes over the bottom edge: half an ellipse `width` px wide and
/// `depth` px deep, centred at `cx`, shaded darker towards its sides. `nail` puts a dark red
/// nail in its middle.
fn fingertip(page: &mut Rgb, cx: u32, width: u32, depth: u32, colour: [u8; 3], nail: bool) {
    let (a, b) = (width as f32 / 2.0, depth as f32);
    for y in H - depth..H {
        for x in cx - width / 2..cx + width / 2 {
            let (dx, dy) = ((x as f32 - cx as f32) / a, (H - y) as f32 / b);
            if dx * dx + dy * dy > 1.0 {
                continue;
            }
            let shade = 1.0 - 0.2 * dx * dx;
            let in_nail = nail && dx.abs() < 0.45 && (0.35..0.85).contains(&dy);
            set(page, x, y, if in_nail { [96, 18, 30] } else { colour.map(|c| (f32::from(c) * shade) as u8) });
        }
    }
}

/// The owner's photos (#466): a fingertip 17 % of the short side wide and a quarter of that
/// deep, which the issue's starting rules (elongated, at least 1 % of the page) did not find.
#[test]
fn a_fingertip_that_only_just_comes_over_the_edge_is_found_and_filled() {
    let mut page = printed();
    fingertip(&mut page, 800, 204, 58, SKIN, false);
    let found = find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1, "{:?}", found.fingers.iter().map(|r| r.area).collect::<Vec<_>>());
    assert!((0.003..0.006).contains(&found.fingers[0].area), "{}", found.fingers[0].area);
    assert!(!found.fingers[0].covers_ink);
    let mut fixed = page.clone();
    assert_eq!(fill_blank(&mut fixed, &found), 1);
    for (x, y) in [(800, 1595), (800, 1560), (740, 1590), (860, 1590)] {
        let c = get(&fixed, x, y);
        for k in 0..3 {
            assert!(c[k].abs_diff(PAPER[k]) <= 6, "({x}, {y}): {c:?}");
        }
    }
}

/// A thumb on a small label: a third of the short side wide. One region, nail and all, in
/// shadow as well as lit.
#[test]
fn a_thumb_with_a_nail_is_one_finger_lit_or_in_shadow() {
    for colour in [SKIN, SKIN_IN_SHADOW] {
        let mut page = printed();
        fingertip(&mut page, 500, 390, 220, colour, true);
        let found = find(&page, None).unwrap();
        assert_eq!(found.fingers.len(), 1, "{colour:?}: {:?}", found.fingers.iter().map(|r| r.area).collect::<Vec<_>>());
        // the nail is inside the region: its middle is one of the region's pixels
        let (w, h) = (found.work_width, found.work_height);
        let (nx, ny) = (500 * w / W as usize, (H as usize - 130) * h / H as usize);
        assert!(found.fingers[0].pixels.contains(&(ny * w + nx)), "{colour:?}: the nail is a hole");
        let mut fixed = page.clone();
        assert_eq!(fill_fingers(&mut fixed, &found), 1);
        let c = get(&fixed, 500, H - 130);
        for k in 0..3 {
            assert!(c[k].abs_diff(PAPER[k]) <= 6, "{colour:?}: {c:?}");
        }
    }
}

/// A sliver of a wooden table along an edge, a skin-coloured band across the top and a
/// skin-coloured stamp inside the page are not fingers.
#[test]
fn table_slivers_bands_and_stamps_are_not_fingers() {
    // a strip 14 px thick along 40 % of the right edge
    let mut sliver = printed();
    for y in 500..1140u32 {
        for x in W - 14..W {
            set(&mut sliver, x, y, SKIN);
        }
    }
    // a strip the same length and 40 px thick: wide enough to stay, far too shallow for a finger
    let mut strip = printed();
    for y in 500..900u32 {
        for x in W - 40..W {
            set(&mut strip, x, y, SKIN);
        }
    }
    // a band across the whole top
    let mut band = printed();
    for y in 0..120u32 {
        for x in 0..W {
            set(&mut band, x, y, SKIN);
        }
    }
    // a round stamp in the margin that touches no edge
    let mut stamp = printed();
    for y in 1250..1450u32 {
        for x in 500..700u32 {
            if (x as f32 - 600.0).hypot(y as f32 - 1350.0) < 95.0 {
                set(&mut stamp, x, y, SKIN);
            }
        }
    }
    for (name, page) in [("sliver", sliver), ("strip", strip), ("band", band), ("stamp", stamp)] {
        let found = find(&page, None).unwrap();
        assert!(found.fingers.is_empty(), "{name}: {:?}", found.fingers.iter().map(|r| r.area).collect::<Vec<_>>());
    }
}

/// A finger that print runs up to is flagged; `fill_blank` leaves it, `fill_fingers` puts paper
/// over it and changes nothing else.
#[test]
fn a_finger_over_print_is_filled_only_when_asked() {
    let mut page = printed();
    finger_from_left(&mut page, 600, 110, 300);
    let found = find(&page, None).unwrap();
    assert_eq!((found.fingers.len(), found.fingers_over_print()), (1, 1));
    let mut fixed = page.clone();
    assert_eq!(fill_fingers(&mut fixed, &found), 1);
    let c = get(&fixed, 120, 600);
    for k in 0..3 {
        assert!(c[k].abs_diff(PAPER[k]) <= 6, "{c:?}");
    }
    // print away from the finger is as it was
    for (x, y) in [(700, 600), (500, 300), (1040, 1000)] {
        assert_eq!(get(&fixed, x, y), get(&page, x, y), "({x}, {y})");
    }
}

/// A glare spot: in the page before correction, a clipped core with a halo of light falling off
/// into darker paper. `over_print` puts it on the print.
fn glare_pair(over_print: bool) -> (Rgb, Rgb) {
    let mut after = printed();
    let mut before = sheet([222, 220, 214]);
    print(&mut before, 150, 200, 1050, 1100);
    let (cx, cy) = if over_print { (600.0, 600.0) } else { (600.0, 1350.0) };
    for y in 0..H {
        for x in 0..W {
            let d = (x as f32 - cx).hypot(y as f32 - cy);
            if d > 160.0 {
                continue;
            }
            // clipped inside 60 px, the halo fading to the paper by 120 px
            let lift = if d <= 60.0 { 1.0 } else { (1.0 - (d - 60.0) / 60.0).max(0.0) };
            for (page, base) in [(&mut before, [222f32, 220.0, 214.0]), (&mut after, [245.0, 243.0, 238.0])] {
                let c = get(page, x, y);
                if c == INK && d > 60.0 {
                    continue;
                }
                let v = base.map(|b| (b + (255.0 - b) * lift * 1.2).min(255.0) as u8);
                set(page, x, y, v);
            }
        }
    }
    (after, before)
}

/// The issue's glare test: a spot over blank paper is filled; over print it is flagged.
#[test]
fn glare_on_blank_paper_is_filled_and_over_print_flagged() {
    let (after, before) = glare_pair(false);
    let found = find(&after, Some(&before)).unwrap();
    assert_eq!(found.glare.len(), 1, "{found:?}");
    assert!(!found.glare[0].covers_ink);
    let mut fixed = after.clone();
    assert_eq!(fill_blank(&mut fixed, &found), 1);
    let c = get(&fixed, 600, 1350);
    assert!(c.iter().zip(PAPER).all(|(a, b)| a.abs_diff(b) <= 6), "{c:?}");

    let (after, before) = glare_pair(true);
    let found = find(&after, Some(&before)).unwrap();
    assert_eq!(found.glare.len(), 1);
    assert!(found.glare[0].covers_ink);
    let mut fixed = after.clone();
    assert_eq!(fill_blank(&mut fixed, &found), 0);
    assert!(same(&fixed, &after));
}

/// Plain white paper next to dark print is not glare: there is no halo.
#[test]
fn white_paper_is_not_glare() {
    let mut before = sheet([252, 252, 251]);
    print(&mut before, 150, 200, 1050, 1100);
    let found = find(&printed(), Some(&before)).unwrap();
    assert!(found.glare.is_empty(), "{found:?}");
}

/// The issue's stain test: a semi-transparent brown stain over print. After normalising, the
/// paper inside is within 6 levels of the paper outside, and the print's contrast inside falls by
/// less than 15 %.
#[test]
fn a_stain_over_print_is_divided_out() {
    let mut page = printed();
    let (cx, cy, r) = (600.0f32, 650.0f32, 170.0f32);
    let tint = [0.86f32, 0.76, 0.60];
    for y in 0..H {
        for x in 0..W {
            if (x as f32 - cx).hypot(y as f32 - cy) <= r {
                let c = get(&page, x, y);
                set(&mut page, x, y, [0, 1, 2].map(|k| (f32::from(c[k]) * tint[k]).round() as u8));
            }
        }
    }
    let found = find(&page, None).unwrap();
    assert_eq!(found.stains.len(), 1, "{found:?}");
    assert!(found.fingers.is_empty() && found.glare.is_empty());
    let mut fixed = page.clone();
    assert_eq!(normalise_stains(&mut fixed, &found), 1);
    // paper between lines inside the stain, and outside it
    let (inside_paper, inside_ink) = (get(&fixed, 600, 635), get(&fixed, 600, 620));
    let (outside_paper, outside_ink) = (get(&fixed, 200, 635), get(&fixed, 200, 620));
    for k in 0..3 {
        assert!(inside_paper[k].abs_diff(outside_paper[k]) <= 6, "paper {inside_paper:?} against {outside_paper:?}");
    }
    let contrast = |p: [u8; 3], i: [u8; 3]| (0..3).map(|k| f32::from(p[k]) - f32::from(i[k])).sum::<f32>();
    let (c_in, c_out) = (contrast(inside_paper, inside_ink), contrast(outside_paper, outside_ink));
    assert!(c_in > 0.85 * c_out, "contrast {c_in} inside against {c_out} outside");
}

/// No detector fires on a clean page, on a stamp and a signature, on a photograph, or on
/// coloured paper.
#[test]
fn nothing_is_found_on_ordinary_pages() {
    let mut cases: Vec<(&str, Rgb)> = vec![("clean", printed())];

    let mut stamped = printed();
    // a blue stamp ring 4 px wide, and a signature: a dark wavy line
    for y in 1150..1450u32 {
        for x in 700..1000u32 {
            let d = (x as f32 - 850.0).hypot(y as f32 - 1300.0);
            if (110.0..114.0).contains(&d) || (90.0..92.0).contains(&d) {
                set(&mut stamped, x, y, [70, 90, 190]);
            }
        }
    }
    for x in 200..600u32 {
        let y = 1300.0 + 30.0 * (x as f32 / 25.0).sin();
        for t in 0..3 {
            set(&mut stamped, x, y as u32 + t, [25, 25, 60]);
        }
    }
    cases.push(("stamp and signature", stamped));

    let mut photo = printed();
    let mut seed = 12345u32;
    for y in 1150..1500u32 {
        for x in 300..900u32 {
            seed = seed.wrapping_mul(1_103_515_245).wrapping_add(12345);
            let n = (seed >> 16) as u8;
            let base = [120 + (x / 4 % 60) as u8, 90 + (y / 3 % 80) as u8, 140];
            set(&mut photo, x, y, base.map(|b| b.saturating_add(n / 3).saturating_sub(40)));
        }
    }
    cases.push(("photograph", photo));

    let mut yellow = sheet([250, 238, 180]);
    print(&mut yellow, 150, 200, 1050, 1100);
    cases.push(("coloured paper", yellow));

    for (name, page) in cases {
        let found = find(&page, Some(&page)).unwrap();
        assert!(found.fingers.is_empty() && found.glare.is_empty() && found.stains.is_empty(), "{name}: {found:?}");
    }
}

/// Bad buffers are refused; the same page gives the same answer and pixels every time.
#[test]
fn defects_are_bounded_and_deterministic() {
    let bad = Rgb { width: 10, height: 10, data: vec![0; 5] };
    assert!(find(&bad, None).is_none());
    let mut page = printed();
    finger_from_bottom(&mut page, 300, 110, 260);
    let other = Rgb { width: 20, height: 20, data: vec![0; 1200] };
    assert!(find(&page, Some(&other)).is_none());
    let (a, b) = (find(&page, None).unwrap(), find(&page, None).unwrap());
    assert_eq!(a, b);
    let (mut x, mut y) = (page.clone(), page.clone());
    fill_blank(&mut x, &a);
    fill_blank(&mut y, &b);
    assert!(same(&x, &y));
}

/// The automatic look's finger step (#466): one finger at the edge is found and papered over,
/// and a page with none comes back byte for byte.
#[test]
fn the_automatic_look_removes_a_finger_and_leaves_a_clean_page_alone() {
    let mut page = printed();
    finger_from_bottom(&mut page, 300, 110, 260);
    let report = remove_fingers(&mut page);
    assert_eq!((report.found, report.over_print, report.filled), (1, 0, 1), "{report:?}");
    for k in 0..3 {
        assert!(get(&page, 300, 1500)[k].abs_diff(PAPER[k]) <= 6);
    }
    let clean = printed();
    let mut again = clean.clone();
    let report = remove_fingers(&mut again);
    assert_eq!((report.found, report.filled), (0, 0));
    assert!(same(&clean, &again));
}

/// A dark grey, the colour of a thumb's side in shadow and of a sleeve: not skin, not paper.
const SHADE: [u8; 3] = [72, 68, 66];

/// A thumb from the bottom edge as a hand holding the sheet shows it (the owner's kept scan of
/// 21 November): `width` px of lit skin with a rounded end, a side in shadow `flank` px wide on
/// its right, and the near-black line it casts on the paper along its left.
fn thumb_with_a_shadowed_side(page: &mut Rgb, cx: u32, width: u32, length: u32, flank: u32) {
    let (left, right) = (cx - width / 2 - 6, cx + width / 2 + flank);
    let (mid, r) = ((left + right) as f32 / 2.0, (right - left) as f32 / 2.0);
    let tip = (H - length) as f32 + r;
    for y in H - length..H {
        for x in left..right {
            if (y as f32) < tip && (x as f32 - mid).hypot(y as f32 - tip) > r {
                continue;
            }
            let colour = if x < cx - width / 2 {
                INK
            } else if x >= cx + width / 2 {
                SHADE
            } else {
                [212, 160, 128]
            };
            set(page, x, y, colour);
        }
    }
}

/// A form's frame: two lines 4 px thick across the bottom margin, from side to side.
fn frame(page: &mut Rgb, y: u32) {
    for line in [y, y + 10] {
        for yy in line..line + 4 {
            for x in 100..1100 {
                set(page, x, yy, INK);
            }
        }
    }
}

/// How many pixels of the rectangle are not paper, to within the grain.
fn not_paper(page: &Rgb, x0: u32, y0: u32, x1: u32, y1: u32) -> usize {
    let mut n = 0;
    for y in y0..y1 {
        for x in x0..x1 {
            n += usize::from((0..3).any(|k| get(page, x, y)[k].abs_diff(PAPER[k]) > 8));
        }
    }
    n
}

/// The owner's kept scan of 21 November: a thumb over a form's frame came out as a white patch
/// with a dark streak along one side and the thumb's shadowed side still beside it. The finger
/// is its skin with its side in shadow and the line it casts: all of it becomes paper, and the
/// frame is as it was a little way from the thumb.
#[test]
fn a_thumb_with_a_side_in_shadow_is_filled_whole() {
    let mut page = printed();
    frame(&mut page, H - 200);
    thumb_with_a_shadowed_side(&mut page, 400, 120, 330, 56);
    let before = page.clone();
    let found = find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1, "{:?}", found.fingers.iter().map(|r| r.area).collect::<Vec<_>>());
    assert!(found.fingers[0].covers_ink, "the frame runs up to the thumb");
    assert!(found.fingers[0].fills_clean(), "{}", found.fingers[0].ragged);
    let report = remove_fingers(&mut page);
    assert_eq!((report.found, report.over_print, report.filled), (1, 1, 1), "{report:?}");
    // the thumb's whole extent, skin, shadowed side and cast line, is paper
    let (left, right) = (400 - 60 - 6, 400 + 60 + 56);
    assert!(not_paper(&before, left, H - 330, right, H) >= 40_000, "the drawn thumb is there before");
    assert_eq!(not_paper(&page, left, H - 330, right, H), 0);
    // the frame goes on from 40 px beside the thumb, and the print above is as it was
    for x in [100, left - 40, right + 40, 1099] {
        for y in [H - 200, H - 197, H - 190, H - 187] {
            assert_eq!(get(&page, x, y), INK, "({x}, {y})");
        }
    }
    for (x, y) in [(150, 200), (400, 1095), (1040, 600)] {
        assert_eq!(get(&page, x, y), get(&before, x, y), "({x}, {y})");
    }
}

#[test]
fn magic_pro_fills_a_single_edge_finger_but_leaves_corner_color_patches() {
    let mut thumb = printed();
    finger_from_bottom(&mut thumb, 300, 110, 260);
    let hit = remove_fingers_magic_pro(&mut thumb);
    assert_eq!((hit.found, hit.filled), (1, 1));

    // A candidate that spans the bottom and right edges resembles the crop-retained desk patch
    // seen on folded or corner-cropped pages; Magic Pro leaves it for manual review.
    let mut corner = printed();
    finger_from_bottom(&mut corner, 1110, 180, 260);
    let before = corner.clone();
    let found = find(&corner, None).unwrap();
    assert_eq!(found.fingers.len(), 1);
    assert!(crate::defects::magic_pro_candidates(&corner, &found).is_empty());
    let result = remove_fingers_magic_pro(&mut corner);
    assert_eq!((result.found, result.filled), (1, 0));
    assert!(same(&corner, &before));
}

#[test]
fn magic_pro_leaves_a_yellow_marker_like_edge_patch() {
    let mut page = printed();
    finger_from_bottom_colour(&mut page, 300, 110, 260, [254, 220, 169]);
    let found = find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1);
    assert!(found.fingers[0].fills_clean());
    assert!(crate::defects::magic_pro_candidates(&page, &found).is_empty());
    let before = page.clone();
    assert_eq!(remove_fingers_magic_pro(&mut page).filled, 0);
    assert!(same(&page, &before));
}

#[test]
fn magic_pro_does_not_fill_skin_tint_when_print_remains_visible_inside_mask() {
    let mut page = printed();
    finger_from_bottom(&mut page, 300, 110, 260);
    // A tinted fold/overlap can resemble skin while the underlying lines remain readable.
    print(&mut page, 275, 1370, 325, 1520);
    let before = page.clone();
    let found = find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1, "{:?}", found.fingers.iter().map(|r| (r.area, r.ragged)).collect::<Vec<_>>());
    assert!(crate::defects::magic_pro_candidates(&page, &found).is_empty());
    let report = remove_fingers_magic_pro(&mut page);
    assert_eq!((report.found, report.filled), (1, 0), "{report:?}");
    assert!(same(&page, &before));
}

#[test]
fn magic_pro_leaves_shallow_coloured_borders_on_each_page_edge() {
    use crate::defects::{Defects, Region, magic_pro_candidates};
    let side = 240;
    for rotation in 0..4 {
        let mut page = Rgb { width: side as u32, height: side as u32, data: vec![245; side * side * 3] };
        let mut pixels = Vec::new();
        for x in 38..168 {
            for y in 0..15 {
                // Only a short segment of this long printed band meets the cut edge.
                if y < 3 && !(80..113).contains(&x) { continue; }
                let (px, py) = match rotation {
                    0 => (x, y),
                    1 => (side - 1 - y, x),
                    2 => (side - 1 - x, side - 1 - y),
                    _ => (y, side - 1 - x),
                };
                let i = py * side + px;
                pixels.push(i);
                page.data[i * 3..i * 3 + 3].copy_from_slice(&[215, 168, 142]);
            }
        }
        let region = Region { area: pixels.len() as f32 / (side * side) as f32, pixels, covers_ink: false, ragged: 0.0 };
        let found = Defects { work_width: side, work_height: side, fingers: vec![region], glare: vec![], stains: vec![] };
        assert!(magic_pro_candidates(&page, &found).is_empty(), "rotation {rotation}");
    }
}

/// A finger that goes on into something that is not skin and is too big to be its shadow (a
/// sleeve along the page's edge) is not filled: paper over the finger alone would leave the
/// sleeve cut off beside a white patch. The page comes back as it was, found but not filled.
#[test]
fn a_finger_that_goes_on_into_a_sleeve_is_left_as_it_is() {
    let mut page = printed();
    finger_from_bottom(&mut page, 300, 110, 260);
    for y in H - 220..H {
        for x in 355..1000 {
            set(&mut page, x, y, SHADE);
        }
    }
    let before = page.clone();
    let found = find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1, "{:?}", found.fingers.iter().map(|r| r.area).collect::<Vec<_>>());
    assert!(!found.fingers[0].fills_clean(), "{}", found.fingers[0].ragged);
    let mut blank = page.clone();
    assert_eq!(fill_blank(&mut blank, &found), 0);
    assert!(same(&blank, &before));
    let report = remove_fingers(&mut page);
    assert_eq!((report.found, report.filled), (1, 0), "{report:?}");
    assert!(same(&page, &before));
}
