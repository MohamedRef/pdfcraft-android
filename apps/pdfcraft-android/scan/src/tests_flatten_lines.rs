//! Flattening a curled page from its lines of text (#303, part B): the fit on exact points, and
//! the whole path on drawn photos of pages curled as a cylinder.

use pdfcraft_geom::perspective::{Homography, Point};

use crate::flatten::unwarp;
use crate::flatten_lines::{GaveUp, MIN_LINES, fit_lines, fit_page};
use crate::page::compare_flattened;
use crate::straightness::{line_straightness, text_lines};
use crate::warp::{Rgb, rectify_with_threads};
use crate::{Luma, Photo, Quad};

/// A camera in photo pixels and a page curled across its width, in the page's own units.
struct Scene {
    /// Photo size and focal length, pixels.
    photo: (u32, u32),
    focal: f64,
    /// Page width and height.
    page: (f64, f64),
    /// End slopes of the curl (the model's alpha and beta).
    alpha: f64,
    beta: f64,
    /// Rotation vector and translation of the page before the camera.
    turn: [f64; 3],
    shift: [f64; 3],
}

fn rotate(r: [f64; 3], v: [f64; 3]) -> [f64; 3] {
    let angle = (r[0] * r[0] + r[1] * r[1] + r[2] * r[2]).sqrt();
    if angle < 1e-12 {
        return v;
    }
    let k = [r[0] / angle, r[1] / angle, r[2] / angle];
    let (s, c) = angle.sin_cos();
    let cross = [k[1] * v[2] - k[2] * v[1], k[2] * v[0] - k[0] * v[2], k[0] * v[1] - k[1] * v[0]];
    let dot = k[0] * v[0] + k[1] * v[1] + k[2] * v[2];
    [0, 1, 2].map(|i| v[i] * c + cross[i] * s + k[i] * dot * (1.0 - c))
}

impl Scene {
    fn height(&self, x: f64) -> f64 {
        let u = x / self.page.0;
        let (a, b, c) = (self.alpha + self.beta, -2.0 * self.alpha - self.beta, self.alpha);
        self.page.0 * ((a * u + b) * u + c) * u
    }

    fn camera(&self, [x, y]: Point) -> [f64; 3] {
        let p = rotate(self.turn, [x, y, self.height(x)]);
        [p[0] + self.shift[0], p[1] + self.shift[1], p[2] + self.shift[2]]
    }

    fn to_photo(&self, q: Point) -> Point {
        let c = self.camera(q);
        let (w, h) = (f64::from(self.photo.0), f64::from(self.photo.1));
        [self.focal * c[0] / c[2] + w / 2.0, self.focal * c[1] / c[2] + h / 2.0]
    }

    /// The page point seen through photo pixel (`px`, `py`): the ray meets the curled surface.
    fn to_page(&self, px: f64, py: f64) -> Point {
        let (w, h) = (f64::from(self.photo.0), f64::from(self.photo.1));
        let d = [(px - w / 2.0) / self.focal, (py - h / 2.0) / self.focal, 1.0];
        let back = [-self.turn[0], -self.turn[1], -self.turn[2]];
        let dir = rotate(back, d);
        let origin = rotate(back, [-self.shift[0], -self.shift[1], -self.shift[2]]);
        let at = |l: f64| [origin[0] + l * dir[0], origin[1] + l * dir[1], origin[2] + l * dir[2]];
        let gap = |l: f64| {
            let q = at(l);
            q[2] - self.height(q[0])
        };
        let mut l = -origin[2] / dir[2];
        for _ in 0..12 {
            let g = gap(l);
            let slope = (gap(l + 1e-6) - g) / 1e-6;
            if slope.abs() < 1e-12 {
                break;
            }
            l -= g / slope;
        }
        let q = at(l);
        [q[0], q[1]]
    }

    fn corners(&self) -> Quad {
        let (pw, ph) = self.page;
        Quad::new([[0.0, 0.0], [pw, 0.0], [pw, ph], [0.0, ph]].map(|p| self.to_photo(p))).unwrap()
    }

    /// The photo: `ink(u, v)` on the page (shares of its width and height), a dark table around
    /// it, each pixel 2 × 2 samples.
    fn photograph(&self, ink: &dyn Fn(f64, f64) -> bool) -> Photo {
        let (w, h) = self.photo;
        let mut rgb = Vec::with_capacity((w * h * 3) as usize);
        for y in 0..h {
            for x in 0..w {
                let mut sum = 0.0f64;
                for k in 0..4 {
                    let [qx, qy] = self.to_page(f64::from(x) + 0.25 + 0.5 * f64::from(k % 2), f64::from(y) + 0.25 + 0.5 * f64::from(k / 2));
                    let (u, v) = (qx / self.page.0, qy / self.page.1);
                    sum += if !(0.0..1.0).contains(&u) || !(0.0..1.0).contains(&v) {
                        60.0
                    } else if ink(u, v) {
                        35.0
                    } else {
                        236.0
                    };
                }
                let g = (sum / 4.0).round() as u8;
                rgb.extend([g, g, g]);
            }
        }
        Photo { width: w, height: h, rgb }
    }
}

/// Lines of words: `lines` rows between 8 % and 92 % of the height, words between 8 % and 92 %
/// of the width.
fn text(lines: usize) -> impl Fn(f64, f64) -> bool {
    move |u: f64, v: f64| {
        if !(0.08..0.92).contains(&u) || !(0.08..0.92).contains(&v) {
            return false;
        }
        let row = (v - 0.08) / 0.84 * lines as f64;
        let line = row.floor();
        let in_bar = row - line < 0.32;
        let word = (u * 11.0 + line * 0.37).fract() < 0.8;
        in_bar && word
    }
}

fn grey(page: &Rgb) -> Luma {
    let data = page.data.chunks_exact(3).map(|p| crate::luma([p[0], p[1], p[2]])).collect();
    Luma { width: page.width, height: page.height, data }
}

/// A book page curled into the gutter on its left, seen from above and a little to the side.
fn curled(alpha: f64, beta: f64, turn: [f64; 3]) -> Scene {
    Scene { photo: (900, 1100), focal: 1300.0, page: (1.0, 1.4), alpha, beta, turn, shift: [-0.5, -0.7, 2.2] }
}

/// The page out of the photo straightened by its corners, and the same page flattened from its
/// lines of text, with the fit.
fn both(scene: &Scene, lines: usize) -> (Rgb, Result<(Rgb, crate::flatten_lines::LineFit), GaveUp>) {
    let photo = scene.photograph(&text(lines));
    let quad = scene.corners();
    let (w, h) = (700, 980);
    let plain = rectify_with_threads(&photo, &quad, w, h, 1).unwrap();
    let flat = fit_page(&grey(&plain)).and_then(|fit| {
        let grid = fit.grid(&quad)?;
        Ok((unwarp(&photo, &grid, w, h, 1).unwrap(), fit))
    });
    (plain, flat)
}

/// Points along `lines` lines of a page curled like `scene`, seen in a 1000 × 1400 straightened
/// page: the scene's photo pixels stand in for the straightened page's.
fn exact_points(scene: &Scene, lines: usize) -> Vec<Vec<Point>> {
    (0..lines)
        .map(|i| {
            let y = scene.page.1 * (0.1 + 0.8 * i as f64 / (lines - 1) as f64);
            (0..24).map(|k| scene.to_photo([scene.page.0 * (0.05 + 0.9 * f64::from(k) / 23.0), y])).collect()
        })
        .collect()
}

/// The model's own camera on a 1000 × 1400 page: focal 1.2 × 1400 pixels, page units of 1/1400.
fn model_scene(alpha: f64, beta: f64, turn: [f64; 3]) -> Scene {
    let (pw, ph) = (1000.0 / 1400.0, 1.0);
    Scene { photo: (1000, 1400), focal: 1.2 * 1400.0, page: (pw, ph), alpha, beta, turn, shift: [-pw / 2.0, -ph / 2.0, 1.2] }
}

#[test]
fn the_fit_finds_the_curl_of_exact_points_within_15_percent() {
    for (alpha, beta) in [(0.35, -0.15), (-0.25, 0.3), (0.5, 0.1)] {
        let scene = model_scene(alpha, beta, [0.0, 0.0, 0.0]);
        let fit = fit_lines(&exact_points(&scene, 12), 1000.0, 1400.0).unwrap();
        assert!((fit.alpha - alpha).abs() <= 0.15 * alpha.abs(), "alpha {} for {alpha}", fit.alpha);
        assert!((fit.beta - beta).abs() <= 0.15 * beta.abs(), "beta {} for {beta}", fit.beta);
        assert!(fit.rms_after < 0.05, "rms after {}", fit.rms_after);
    }
}

/// `lines` straightened as the app does before fitting: the page's four corners in the photo
/// taken to the corners of a 1000 × 1400 page.
fn straightened(scene: &Scene, lines: Vec<Vec<Point>>) -> Vec<Vec<Point>> {
    let (pw, ph) = scene.page;
    let corners = [[0.0, 0.0], [pw, 0.0], [pw, ph], [0.0, ph]].map(|p| scene.to_photo(p));
    let to_page = Homography::from_points(corners, [[0.0, 0.0], [1000.0, 0.0], [1000.0, 1400.0], [0.0, 1400.0]]).unwrap();
    lines.into_iter().map(|l| l.into_iter().map(|p| to_page.apply(p).unwrap()).collect()).collect()
}

#[test]
fn a_page_tilted_25_degrees_is_fitted_with_its_bends_the_right_way() {
    // Once a tilted page is straightened by its corners, the camera's distance from it in the
    // straightened view is unknown, and the size of the curl trades against it: the fit finds
    // slopes from 0.6 to 2 times the truth here. What is fixed is which way each end bends and
    // how the two ends compare, and that the model then lies on the points.
    let tilt = 25f64.to_radians();
    for turn in [[tilt, 0.0, 0.0], [-tilt, 0.0, 0.0], [0.0, tilt, 0.0], [0.0, -tilt, 0.0], [tilt * 0.7, tilt * 0.7, 0.05]] {
        let scene = model_scene(0.4, -0.2, turn);
        let fit = fit_lines(&straightened(&scene, exact_points(&scene, 12)), 1000.0, 1400.0).unwrap();
        let ratio = fit.beta / fit.alpha;
        assert!(fit.alpha > 0.1 && (ratio + 0.5).abs() <= 0.125, "alpha {} beta {} for turn {turn:?}", fit.alpha, fit.beta);
        assert!(fit.rms_after < 0.1 * fit.rms_before, "rms {} -> {}", fit.rms_before, fit.rms_after);
    }
}

#[test]
fn the_fit_never_ends_worse_than_it_starts() {
    // a strong curl from the flat start, and points with a little noise
    let scene = model_scene(0.9, -0.6, [0.2, -0.3, 0.1]);
    let mut lines = exact_points(&scene, 8);
    let mut seed = 7u64;
    for p in lines.iter_mut().flatten() {
        seed ^= seed << 13;
        seed ^= seed >> 7;
        seed ^= seed << 17;
        p[1] += (seed % 1000) as f64 / 1000.0 - 0.5;
    }
    match fit_lines(&lines, 1000.0, 1400.0) {
        Ok(fit) => assert!(fit.rms_after <= fit.rms_before && fit.rms_after < 1.0, "{} -> {}", fit.rms_before, fit.rms_after),
        Err(why) => assert_eq!(why, GaveUp::NoFit),
    }
}

#[test]
fn a_flat_page_fits_with_near_zero_slopes() {
    let scene = model_scene(0.0, 0.0, [0.0, 0.0, 0.0]);
    let fit = fit_lines(&exact_points(&scene, 10), 1000.0, 1400.0).unwrap();
    assert!(fit.alpha.abs() < 0.01 && fit.beta.abs() < 0.01, "alpha {} beta {}", fit.alpha, fit.beta);
}

#[test]
fn fewer_than_six_lines_give_up() {
    let scene = model_scene(0.3, -0.2, [0.0, 0.0, 0.0]);
    assert_eq!(fit_lines(&exact_points(&scene, MIN_LINES - 1), 1000.0, 1400.0), Err(GaveUp::FewLines));
    assert_eq!(fit_lines(&[], 1000.0, 1400.0), Err(GaveUp::FewLines));
}

#[test]
fn a_page_with_three_lines_of_text_gives_up_cleanly() {
    let (_, flat) = both(&curled(0.4, -0.1, [0.15, 0.0, 0.0]), 3);
    assert_eq!(flat.err(), Some(GaveUp::FewLines));
}

#[test]
fn a_curled_page_comes_out_with_lines_at_least_70_percent_straighter() {
    for (alpha, beta, turn) in [(0.45, -0.1, [0.25, 0.0, 0.0]), (0.3, -0.3, [0.35, 0.2, 0.0]), (-0.1, 0.45, [0.3, -0.25, 0.03])] {
        let (plain, flat) = both(&curled(alpha, beta, turn), 18);
        let (flat, fit) = flat.unwrap();
        let before = line_straightness(&grey(&plain)).unwrap().px;
        let after = line_straightness(&grey(&flat)).unwrap().px;
        println!("alpha {alpha} beta {beta} turn {turn:?}: fit alpha {:.3} beta {:.3}, {before:.2} px -> {after:.2} px", fit.alpha, fit.beta);
        assert!(after <= 0.3 * before, "{before:.2} px -> {after:.2} px (alpha {:.3}, beta {:.3})", fit.alpha, fit.beta);
        assert!(compare_flattened(&plain, &flat, crate::flatten_guard::MIN_LINES).kept);
    }
}

#[test]
fn a_flat_page_is_left_to_the_perspective_warp_by_the_guard() {
    let (plain, flat) = both(&curled(0.0, 0.0, [0.3, 0.15, 0.0]), 18);
    let (flat, fit) = flat.unwrap();
    let check = compare_flattened(&plain, &flat, crate::flatten_guard::MIN_LINES);
    println!("flat page: alpha {:.3} beta {:.3}, {:?} -> {:?}", fit.alpha, fit.beta, check.straightened.map(|m| m.px), check.flattened.map(|m| m.px));
    assert!(fit.alpha.abs() < 0.05 && fit.beta.abs() < 0.05, "alpha {} beta {}", fit.alpha, fit.beta);
    assert!(!check.kept);
}

#[test]
fn the_same_page_gives_the_same_grid_twice() {
    let scene = curled(0.4, -0.2, [0.25, 0.1, 0.0]);
    let photo = scene.photograph(&text(16));
    let quad = scene.corners();
    let page = grey(&rectify_with_threads(&photo, &quad, 500, 700, 1).unwrap());
    let a = fit_page(&page).unwrap();
    let b = fit_page(&page).unwrap();
    assert_eq!(a, b);
    assert_eq!(a.grid(&quad).unwrap(), b.grid(&quad).unwrap());
}

#[test]
fn text_lines_follow_a_curled_line_across_the_page() {
    let scene = curled(0.45, -0.1, [0.25, 0.0, 0.0]);
    let photo = scene.photograph(&text(18));
    let page = grey(&rectify_with_threads(&photo, &scene.corners(), 700, 980, 1).unwrap());
    let lines = text_lines(&page, 32, 0.3).unwrap();
    assert!(lines.len() >= 15, "{} lines", lines.len());
    assert!(lines.iter().all(|l| l.len() >= 5));
}

fn png_of(photo: &Photo) -> Vec<u8> {
    let img = image::RgbImage::from_raw(photo.width, photo.height, photo.rgb.clone()).unwrap();
    let mut out = std::io::Cursor::new(Vec::new());
    img.write_to(&mut out, image::ImageFormat::Png).unwrap();
    out.into_inner()
}

#[test]
fn the_fallback_keeps_a_curled_page_flattened_from_its_lines() {
    let scene = curled(0.3, -0.3, [0.35, 0.2, 0.0]);
    let photo = scene.photograph(&text(18));
    let quad = scene.corners();
    let plain = rectify_with_threads(&photo, &quad, 700, 980, 1).unwrap();
    let (kept, outcome) = crate::page::flatten_by_lines(&photo, &quad, &plain, 1, crate::flatten_guard::MIN_LINES);
    assert!(kept.is_some() && outcome.gave_up.is_none());
    assert!(outcome.check.is_some_and(|c| c.kept && c.why == "straighter"), "{outcome:?}");
    assert!(outcome.fit.is_some_and(|f| f.lines >= 15 && f.rms_after < f.rms_before));
}

#[test]
fn the_page_pipeline_runs_the_fallback_only_when_asked_and_logs_why_it_gave_up() {
    let scene = curled(0.4, -0.1, [0.15, 0.0, 0.0]);
    let bytes = png_of(&scene.photograph(&text(2)));
    let corners = scene.corners().to_shares(scene.photo.0, scene.photo.1);
    let ask = |line_flatten| crate::PageRequest { flatten: true, flatten_check: true, line_flatten, ..crate::PageRequest::new(&bytes, corners) };
    let with = crate::page_base(&ask(true)).unwrap();
    // two lines: nothing to measure, so the network's page is not kept and the fallback runs
    assert!(!with.flattened);
    let lines = with.line_flatten.expect("the fallback ran");
    assert_eq!(lines.gave_up, Some("few_lines"));
    assert!(with.timings.iter().any(|&(stage, _)| stage == crate::page::STAGE_FLATTEN_LINES));
    let without = crate::page_base(&ask(false)).unwrap();
    assert_eq!(without.line_flatten, None);
    assert!(without.timings.iter().all(|&(stage, _)| stage != crate::page::STAGE_FLATTEN_LINES));
}

/// In the automatic mode (the check asked for) a page that is the whole photo is not given to
/// the network (#466); the lines of text may still flatten it, and Flatten page by hand still
/// asks the network.
#[test]
fn a_whole_photo_is_not_given_to_the_network_in_the_automatic_mode() {
    let scene = curled(0.3, -0.3, [0.35, 0.2, 0.0]);
    let bytes = png_of(&scene.photograph(&text(18)));
    let whole = crate::page::WHOLE_PHOTO;
    let automatic =
        crate::page_base(&crate::PageRequest { flatten: true, flatten_check: true, line_flatten: true, ..crate::PageRequest::new(&bytes, whole) })
            .unwrap();
    assert_eq!(automatic.flatten_check, None, "the network was asked about a whole photo");
    assert_eq!(automatic.bend, 0.0);
    assert!(automatic.line_flatten.is_some(), "the lines of text were not tried");
    // the page's own corners: the network is asked and its page is checked
    let corners = scene.corners().to_shares(scene.photo.0, scene.photo.1);
    let found =
        crate::page_base(&crate::PageRequest { flatten: true, flatten_check: true, line_flatten: true, ..crate::PageRequest::new(&bytes, corners) })
            .unwrap();
    assert!(found.flatten_check.is_some());
    // by hand, without the check: the network is asked even for the whole photo
    let by_hand = crate::page_base(&crate::PageRequest { flatten: true, ..crate::PageRequest::new(&bytes, whole) }).unwrap();
    assert!(by_hand.flattened && by_hand.bend > 0.0);
}

/// A preview's flattening decision holds at full size (#549): the page made from it is flattened
/// by the same grid without the network or the lines again, and a page the preview left straightened is
/// the page straightened by its corners, pixel for pixel.
#[test]
fn a_previews_flattening_decision_is_taken_over_at_full_size() {
    let scene = curled(0.4, -0.1, [0.15, 0.0, 0.0]);
    let bytes = png_of(&scene.photograph(&text(18)));
    let corners = scene.corners().to_shares(scene.photo.0, scene.photo.1);
    let ask = || crate::PageRequest { flatten: true, flatten_check: true, line_flatten: true, ..crate::PageRequest::new(&bytes, corners) };
    let preview = crate::page_base(&crate::PageRequest { max_side: Some(480), ..ask() }).unwrap();
    assert!(preview.flattened && !preview.flatten_reused);
    let known = preview.flatten_decision.clone().expect("a decision when flattening is asked");
    assert!(known.grid.is_some());
    let fresh = crate::page_base(&ask()).unwrap();
    let reused = crate::page_base(&crate::PageRequest { flatten_known: Some(&known), ..ask() }).unwrap();
    assert!(reused.flattened && reused.flatten_reused);
    assert_eq!(reused.line_flatten, preview.line_flatten);
    assert_eq!((reused.page.width, reused.page.height), (fresh.page.width, fresh.page.height));
    assert!(reused.timings.iter().all(|&(stage, _)| stage != crate::page::STAGE_FLATTEN_LINES && stage != crate::page::STAGE_FLATTEN));
    assert!(fresh.timings.iter().any(|&(stage, _)| stage == crate::page::STAGE_FLATTEN));
    assert_eq!(fresh.flattened, reused.flattened);

    let straight =
        crate::page::FlattenDecision { grid: None, network: false, bend: 0.0, check: None, line_flatten: None, skipped_flat: false, foreseen: false };
    let kept_straight = crate::page_base(&crate::PageRequest { flatten_known: Some(&straight), ..ask() }).unwrap();
    let plain = crate::page_base(&crate::PageRequest::new(&bytes, corners)).unwrap();
    assert!(!kept_straight.flattened && kept_straight.flatten_reused);
    assert_eq!(kept_straight.page, plain.page);
    // without flattening asked, a decision is not used
    let off = crate::page_base(&crate::PageRequest { flatten_known: Some(&known), ..crate::PageRequest::new(&bytes, corners) }).unwrap();
    assert!(!off.flattened && !off.flatten_reused && off.flatten_decision.is_none());
}

/// In the automatic mode a page with four straight sides and straight lines of text is left
/// straightened by its corners without the network, its check or the lines (#549); a curled page,
/// a page with a curved side, and the option off all go through flattening as before.
#[test]
fn a_flat_page_skips_flattening_when_asked() {
    let flat_scene = curled(0.0, 0.0, [0.3, 0.15, 0.0]);
    let bytes = png_of(&flat_scene.photograph(&text(18)));
    let corners = flat_scene.corners().to_shares(flat_scene.photo.0, flat_scene.photo.1);
    let ask = |skip_flat, curved_sides| crate::PageRequest {
        flatten: true,
        flatten_check: true,
        line_flatten: true,
        skip_flat,
        curved_sides,
        ..crate::PageRequest::new(&bytes, corners)
    };
    let skipped = crate::page_base(&ask(true, 0)).unwrap();
    let measured: Vec<_> = skipped.timings.iter().map(|&(stage, _)| stage).collect();
    println!("flat page: {measured:?}");
    assert!(skipped.flatten_skipped_flat && !skipped.flattened, "{measured:?}");
    assert!(measured.contains(&crate::page::STAGE_FLATTEN_FLAT));
    assert!(!measured.iter().any(|s| [crate::page::STAGE_FLATTEN, crate::page::STAGE_FLATTEN_CHECK, crate::page::STAGE_FLATTEN_LINES].contains(s)));
    assert!(skipped.flatten_decision.as_ref().is_some_and(|d| d.skipped_flat && d.grid.is_none()));
    let plain = crate::page_base(&crate::PageRequest::new(&bytes, corners)).unwrap();
    assert_eq!(skipped.page, plain.page);
    // a curved side, or the option off: flattened as before
    assert!(!crate::page_base(&ask(true, 1)).unwrap().flatten_skipped_flat);
    let off = crate::page_base(&ask(false, 0)).unwrap();
    assert!(!off.flatten_skipped_flat && off.timings.iter().all(|&(stage, _)| stage != crate::page::STAGE_FLATTEN_FLAT));

    // a curled page is measured, found not flat, and flattened with the same result as without
    let scene = curled(0.4, -0.1, [0.15, 0.0, 0.0]);
    let curled_bytes = png_of(&scene.photograph(&text(18)));
    let corners = scene.corners().to_shares(scene.photo.0, scene.photo.1);
    let ask = |skip_flat| crate::PageRequest { flatten: true, flatten_check: true, line_flatten: true, skip_flat, ..crate::PageRequest::new(&curled_bytes, corners) };
    let measured = crate::page_base(&ask(true)).unwrap();
    let before = crate::page_base(&ask(false)).unwrap();
    assert!(!measured.flatten_skipped_flat && measured.flattened);
    assert_eq!(measured.page, before.page);
    assert_eq!(measured.flatten_check, before.flatten_check);
}

/// Flattening that the check could not keep is not run (#785): a sheet with no print, one with
/// two lines, and a flat page with a side found curved are the same page pixel for pixel with
/// and without the network and the text lines, and a curled page of print goes through both as
/// before.
#[test]
fn flattening_that_could_not_be_kept_is_not_run_and_the_page_is_the_same() {
    use crate::page::{STAGE_FLATTEN, STAGE_FLATTEN_CHECK, STAGE_FLATTEN_FLAT, STAGE_FLATTEN_LINES};
    let ran = |base: &crate::page::PageBase, stage: &str| base.timings.iter().filter(|&&(s, _)| s == stage).count();
    let mut network_runs = (0, 0);
    // (the scene, its lines of print, sides found curved, the reason known beforehand)
    let cases = [
        (curled(0.3, -0.2, [0.3, 0.1, 0.0]), 0, 0, Some("unmeasured")),
        (curled(0.3, -0.2, [0.3, 0.1, 0.0]), 2, 0, Some("fewlines")),
        (curled(0.0, 0.0, [0.3, 0.15, 0.0]), 18, 1, Some("straight")),
        (curled(0.4, -0.1, [0.15, 0.0, 0.0]), 18, 0, None),
    ];
    for (scene, lines, curved_sides, why) in cases {
        let bytes = png_of(&scene.photograph(&text(lines)));
        let corners = scene.corners().to_shares(scene.photo.0, scene.photo.1);
        let ask = |flatten_foresee| crate::PageRequest {
            flatten: true,
            flatten_check: true,
            flatten_trim: true,
            line_flatten: true,
            skip_flat: true,
            flatten_foresee,
            curved_sides,
            ..crate::PageRequest::new(&bytes, corners)
        };
        let (before, after) = (crate::page_base(&ask(false)).unwrap(), crate::page_base(&ask(true)).unwrap());
        network_runs = (network_runs.0 + ran(&before, STAGE_FLATTEN), network_runs.1 + ran(&after, STAGE_FLATTEN));
        assert_eq!(before.page, after.page, "{lines} lines, {curved_sides} curved: the page changed");
        assert_eq!((before.flattened, before.trim, before.turns), (after.flattened, after.trim, after.turns));
        assert_eq!(after.flatten_foreseen, why.is_some(), "{lines} lines: {:?}", after.flatten_check);
        assert!(!before.flatten_foreseen);
        // the plain page is measured once, before anything else is made
        assert_eq!(ran(&after, STAGE_FLATTEN_FLAT), 1);
        match why {
            Some(why) => {
                // before: the network ran, its page was checked and thrown away for this very reason
                assert_eq!((ran(&before, STAGE_FLATTEN), ran(&before, STAGE_FLATTEN_CHECK)), (1, 1));
                assert!(before.flatten_check.is_some_and(|c| !c.kept), "{:?}", before.flatten_check);
                assert!(before.line_flatten.as_ref().is_none_or(|l| !l.check.is_some_and(|c| c.kept)));
                // after: neither ran, and the check says why with the plain page's own measure
                assert_eq!((ran(&after, STAGE_FLATTEN), ran(&after, STAGE_FLATTEN_CHECK), ran(&after, STAGE_FLATTEN_LINES)), (0, 0, 0));
                let check = after.flatten_check.expect("the reason is recorded");
                assert_eq!((check.kept, check.why, check.flattened), (false, why, None));
                assert_eq!(check.straightened, before.flatten_check.and_then(|c| c.straightened));
                assert!(after.flatten_decision.as_ref().is_some_and(|d| d.foreseen && d.grid.is_none()));
                // and the decision holds for the page made again from it
                let known = after.flatten_decision.clone().unwrap();
                let again = crate::page_base(&crate::PageRequest { flatten_known: Some(&known), ..ask(true) }).unwrap();
                assert!(again.flatten_foreseen && again.flatten_reused && again.page == after.page);
            }
            None => {
                assert_eq!(ran(&after, STAGE_FLATTEN), 1);
                assert_eq!(before.flatten_check, after.flatten_check);
                assert_eq!(before.line_flatten, after.line_flatten);
                assert_eq!(before.bend, after.bend);
            }
        }
    }
    println!("flattening network runs on the four drawn pages: {} before, {} after", network_runs.0, network_runs.1);
    assert_eq!(network_runs, (4, 1));
}

/// The text lines' check takes the plain page's measure already made instead of measuring it
/// again (#785): the same decision and the same figures.
#[test]
fn the_text_lines_check_reuses_the_plain_pages_measure() {
    // the network is not asked about a whole photo, so the text lines decide alone
    let scene = curled(0.3, -0.3, [0.35, 0.2, 0.0]);
    let bytes = png_of(&scene.photograph(&text(18)));
    let ask = |flatten_foresee| crate::PageRequest {
        flatten: true,
        flatten_check: true,
        line_flatten: true,
        flatten_foresee,
        ..crate::PageRequest::new(&bytes, crate::page::WHOLE_PHOTO)
    };
    let (before, after) = (crate::page_base(&ask(false)).unwrap(), crate::page_base(&ask(true)).unwrap());
    assert!(before.line_flatten.is_some());
    assert_eq!(before.line_flatten, after.line_flatten);
    assert_eq!(before.page, after.page);
    assert_eq!(before.flattened, after.flattened);
}

/// The regular-page editor checks a fixed-size probe, then reuses those shares at the target
/// size. The colored registration marks are outside the printed body, close to each corner.
#[test]
fn editor_curved_crop_protects_flat_sparse_and_sideways_pages() {
    fn sample(lines: usize, curl: f64) -> Rgb {
        let mut scene = curled(curl, -curl * 0.3, [0.25, 0.0, 0.0]);
        scene.photo = (550, 675);
        scene.focal = 795.0;
        let shot = scene.photograph(&text(lines));
        let mut page = rectify_with_threads(&shot, &scene.corners(), 500, 700, 1).unwrap();
        for (i, pixel) in page.data.chunks_exact_mut(3).enumerate() {
            let (x, y) = (i % 500, i / 500);
            if !(32..468).contains(&x) || !(36..664).contains(&y) {
                pixel.fill(255);
                if ((17..27).contains(&x) || (473..483).contains(&x)) && ((19..29).contains(&y) || (671..681).contains(&y)) {
                    pixel.copy_from_slice(&[12, 27, 213]);
                }
            }
        }
        page
    }
    fn text_body_deviation(image: &Rgb) -> f64 {
        let mut body = Vec::new();
        for y in 44..656 {
            let i = 3 * (y * 500 + 34);
            body.extend_from_slice(&image.data[i..i + 432 * 3]);
        }
        line_straightness(&grey(&Rgb { width: 432, height: 612, data: body })).unwrap().px
    }
    let curled = sample(18, 0.45);
    let before = text_body_deviation(&curled);
    for sideways in [false, true] {
        let probe = if sideways { crate::upright::turned(&curled, 3) } else { curled.clone() };
        let mut grid = crate::page::editor_curve_grid(probe.clone()).expect("curved typed page must pass the quality guard");
        assert_eq!(grid.folds(), 0);
        for p in grid.xy.chunks_exact_mut(2) {
            p[0] *= (probe.width - 1) as f32;
            p[1] *= (probe.height - 1) as f32;
        }
        let (w, h) = (probe.width, probe.height);
        let flat = unwarp(&Photo { width: w, height: h, rgb: probe.data }, &grid, w, h, 1).unwrap();
        let flat = if sideways { crate::upright::turned(&flat, 1) } else { flat };
        let after = text_body_deviation(&flat);
        assert!(after < before * 0.5, "misoriented grid: {before} -> {after}");
        let marks = |page: &Rgb| {
            let mut ink = 0usize;
            let mut blue = [0usize; 4];
            for (i, p) in page.data.chunks_exact(3).enumerate() {
                let (x, y) = (i % 500, i / 500);
                if p[0] < 110 && p[1] < 110 && p[2] < 110 {
                    ink += 1;
                }
                if p[2] > 140 && p[0] < 100 {
                    blue[usize::from(x > 250) + 2 * usize::from(y > 350)] += 1;
                }
            }
            (ink, blue)
        };
        let (old_ink, _) = marks(&curled);
        let (ink, blue) = marks(&flat);
        let fraction = ink as f64 / old_ink as f64;
        println!("editor curve sideways={sideways}: deviation {before:.3} -> {after:.3} px; ink ratio {fraction:.4}, four blue marks {blue:?}");
        assert!((0.90..1.10).contains(&fraction));
        assert!(blue.iter().all(|n| (65..=135).contains(n)));
        assert!((0..500).all(|x| flat.data[x * 3] > 230 && flat.data[(699 * 500 + x) * 3] > 230));
    }
    let flat = sample(18, 0.0);
    let mut tilted = flat.clone();
    for (i, pixel) in tilted.data.chunks_exact_mut(3).enumerate() {
        let (x, y) = (i % 500, i / 500);
        let from_y = y as i32 - (x as i32 - 250) / 17;
        if (0..700).contains(&from_y) {
            let j = 3 * (from_y as usize * 500 + x);
            pixel.copy_from_slice(&flat.data[j..j + 3]);
        } else {
            pixel.fill(255);
        }
    }
    for (label, control) in [("flat", flat), ("tilted_flat", tilted), ("sparse", sample(2, 0.45))] {
        let why = crate::page::editor_curve_grid(control).expect_err("controls must retain unchanged planar pixels");
        println!("editor curve {label}: {why}");
    }
}

/// The network's grid reaches the app as shares of the planar crop: a grid drawn through the quad's
/// own perspective comes back as the even grid it was made from, the page's top left at 0, 0.
#[test]
fn network_grid_in_crop_shares() {
    use pdfcraft_geom::perspective::Homography;
    let quad = crate::Quad([[212.0, 95.0], [1630.0, 160.0], [1710.0, 2260.0], [150.0, 2190.0]]);
    let to_photo = Homography::from_points([[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]], quad.0).unwrap();
    let (cols, rows) = (31usize, 45usize);
    let mut xy = Vec::new();
    for r in 0..rows {
        for c in 0..cols {
            let [x, y] = to_photo.apply([c as f64 / 30.0, r as f64 / 44.0]).unwrap();
            xy.extend([x as f32, y as f32]);
        }
    }
    let shares = crate::page::grid_in_shares(&crate::flatten::FlattenGrid { cols, rows, xy }, &quad).unwrap();
    assert_eq!((shares.cols, shares.rows), (cols, rows));
    for r in 0..rows {
        for c in 0..cols {
            let i = (r * cols + c) * 2;
            assert!((shares.xy[i] - c as f32 / 30.0).abs() < 1e-4 && (shares.xy[i + 1] - r as f32 / 44.0).abs() < 1e-4, "{c},{r}");
        }
    }
}

/// `text(lines)` printed turned on the sheet, so that a turn of `degrees` anticlockwise lays its
/// lines level (they fall towards the right for more than 0). The page is 1 wide and 1.4 tall: it
/// is turned in its own units, about its centre.
fn text_turned(lines: usize, degrees: f64) -> impl Fn(f64, f64) -> bool {
    let level = text(lines);
    let (s, c) = degrees.to_radians().sin_cos();
    move |u: f64, v: f64| {
        let (dx, dy) = (u - 0.5, (v - 0.5) * 1.4);
        level(c * dx + s * dy + 0.5, (-s * dx + c * dy) / 1.4 + 0.5)
    }
}

/// The network's page levelled (book mode, [`crate::level`]): text printed turned on a curled
/// page comes out level only when asked, and the decision's grid draws the same levelled page
/// again without the network.
#[test]
fn the_networks_page_is_levelled_only_when_asked() {
    let scene = curled(0.4, -0.1, [0.15, 0.0, 0.0]);
    let bytes = png_of(&scene.photograph(&text_turned(18, 1.5)));
    let corners = scene.corners().to_shares(scene.photo.0, scene.photo.1);
    let ask = |level_text| crate::PageRequest { flatten: true, level_text, ..crate::PageRequest::new(&bytes, corners) };
    let before = crate::page_base(&ask(false)).unwrap();
    let after = crate::page_base(&ask(true)).unwrap();
    assert!(before.flattened && after.flattened);
    let lean = |page: &Rgb| crate::level::page_tilt(page).expect("a page of text is measured").degrees;
    println!("levelled network page: {:.2}° -> {:.2}°", lean(&before.page), lean(&after.page));
    assert!(lean(&before.page).abs() > 1.0, "{}", lean(&before.page));
    assert!(lean(&after.page).abs() <= 0.25, "{}", lean(&after.page));
    let level_stage = |page: &crate::PageBase| page.timings.iter().any(|&(stage, _)| stage == crate::page::STAGE_FLATTEN_LEVEL);
    assert!(level_stage(&after) && !level_stage(&before));
    let known = after.flatten_decision.clone().expect("a decision when flattening is asked");
    let again = crate::page_base(&crate::PageRequest { flatten_known: Some(&known), ..ask(true) }).unwrap();
    assert!(again.flatten_reused && again.page == after.page);
}

/// Points along `lines` lines across a 1000 × 1400 page, each bowed by `bow` pixels in its middle
/// and leaning by `lean` pixels from its left end to its right, a point every 1/32 of the width.
fn bent_lines(lines: usize, bow: f64, lean: f64) -> Vec<Vec<Point>> {
    (0..lines)
        .map(|i| {
            let y = 100.0 + 1200.0 * i as f64 / (lines - 1) as f64;
            (0..32)
                .map(|k| {
                    let x = 1000.0 * (f64::from(k) + 0.5) / 32.0;
                    let t = x / 1000.0;
                    [x, y + bow * (1.0 - (2.0 * t - 1.0).powi(2)) + lean * t]
                })
                .collect()
        })
        .collect()
}

#[test]
fn the_line_field_takes_out_a_bow_and_a_lean() {
    let lines = bent_lines(20, 12.0, 8.0);
    let field = crate::flatten_lines::fit_line_field(&lines, 1000.0, 1400.0, true).unwrap();
    println!("bow and lean: {:.3} px -> {:.3} px over {} lines", field.before, field.after, field.lines);
    assert!(field.before > 3.0 && field.after < 0.05 * field.before, "{field:?}");
    // the page drawn at (x, y) is taken from (x, y + shift): a line's middle comes from 16 px lower
    // than its left end (its bow, 12, and half its lean, 4)
    let (left, middle) = (field.shift(0.0, 700.0), field.shift(500.0, 700.0));
    assert!((middle - left - 16.0).abs() < 1.0, "left {left:.2} middle {middle:.2}");
}

#[test]
fn the_line_field_leaves_the_lean_to_levelling_when_asked() {
    let lines = bent_lines(20, 0.0, 10.0);
    let field = crate::flatten_lines::fit_line_field(&lines, 1000.0, 1400.0, false).unwrap();
    println!("lean only, lean kept: {:.3} px -> {:.3} px", field.before, field.after);
    assert!(field.after > 0.95 * field.before, "{field:?}");
    let bowed = crate::flatten_lines::fit_line_field(&bent_lines(20, 10.0, 10.0), 1000.0, 1400.0, false).unwrap();
    // the bow goes, the lean stays: what is left is the lean alone (10 px across: about 2.9 px)
    assert!((bowed.after - field.before).abs() < 0.2, "{bowed:?} against {field:?}");
}

#[test]
fn fewer_than_six_lines_give_no_line_field() {
    assert!(crate::flatten_lines::fit_line_field(&bent_lines(5, 10.0, 0.0), 1000.0, 1400.0, true).is_none());
}

#[test]
fn straightening_the_text_takes_most_of_the_curl_out_of_a_plain_crop() {
    for (alpha, beta, turn) in [(0.45, -0.1, [0.25, 0.0, 0.0]), (0.3, -0.3, [0.35, 0.2, 0.0])] {
        let scene = curled(alpha, beta, turn);
        let photo = scene.photograph(&text(18));
        let quad = scene.corners();
        let (w, h) = (700, 980);
        let plain = rectify_with_threads(&photo, &quad, w, h, 1).unwrap();
        let grid = crate::flatten::flat_grid(&quad, 31, 45).unwrap();
        let done = crate::flatten::straighten_text(&photo, &grid, (w, h), 1, crate::flatten::Lean::Shear).expect("a curled page is straightened");
        let drawn = unwarp(&photo, &done.grid, w, h, 1).unwrap();
        let before = line_straightness(&grey(&plain)).unwrap().px;
        let after = line_straightness(&grey(&drawn)).unwrap().px;
        println!("alpha {alpha} beta {beta}: {before:.2} px -> {after:.2} px ({} lines, fitted {:.2} -> {:.2})", done.lines, done.before, done.after);
        assert!(after <= 0.5 * before, "{before:.2} px -> {after:.2} px");
        assert_eq!(done.grid.folds(), 0);
    }
}

#[test]
fn straightening_leaves_a_flat_page_alone() {
    let scene = curled(0.0, 0.0, [0.3, 0.15, 0.0]);
    let photo = scene.photograph(&text(18));
    let grid = crate::flatten::flat_grid(&scene.corners(), 31, 45).unwrap();
    assert!(crate::flatten::straighten_text(&photo, &grid, (700, 980), 1, crate::flatten::Lean::Shear).is_none());
}

#[test]
fn straightening_turns_a_page_whose_lines_all_lean() {
    let scene = curled(0.0, 0.0, [0.15, 0.0, 0.0]);
    let photo = scene.photograph(&text_turned(18, 1.5));
    let grid = crate::flatten::flat_grid(&scene.corners(), 31, 45).unwrap();
    let done = crate::flatten::straighten_text(&photo, &grid, (700, 980), 1, crate::flatten::Lean::Turn).expect("leaning lines are straightened");
    println!("lines leaning 1.5°: found {:.2}°", done.lean);
    assert!((done.lean - 1.5).abs() < 0.2, "{done:?}");
    let drawn = unwarp(&photo, &done.grid, 700, 980, 1).unwrap();
    let after = crate::level::page_tilt(&drawn).expect("a page of text is measured").degrees;
    assert!(after.abs() <= 0.15, "{after}°");
}

/// A grid in shares of the planar crop of `quad` ([`crate::page::grid_in_shares`]) back in the
/// photo's pixels.
fn in_photo(grid: &crate::flatten::FlattenGrid, quad: &Quad) -> crate::flatten::FlattenGrid {
    let to_photo = Homography::from_points([[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]], quad.0).unwrap();
    let xy = grid
        .xy
        .chunks_exact(2)
        .flat_map(|p| {
            let [x, y] = to_photo.apply([f64::from(p[0]), f64::from(p[1])]).unwrap();
            [x as f32, y as f32]
        })
        .collect();
    crate::flatten::FlattenGrid { cols: grid.cols, rows: grid.rows, xy }
}

#[test]
fn the_curved_crop_flattens_a_curled_page_and_leaves_a_flat_one() {
    let (w, h) = (700, 980);
    let scene = curled(0.45, -0.1, [0.25, 0.0, 0.0]);
    let photo = scene.photograph(&text(18));
    let quad = scene.corners();
    let (grid, route) = crate::page::editor_page_grid(&photo, &quad, false).expect("a curled page is flattened");
    println!("curled single page: {route:?}");
    // the network or the lines' own field, whichever the page needs: never a second look for it
    assert!((route.network || route.lines) && !route.second_look, "{route:?}");
    assert_eq!(grid.folds(), 0);
    let drawn = unwarp(&photo, &in_photo(&grid, &quad), w, h, 1).unwrap();
    let plain = rectify_with_threads(&photo, &quad, w, h, 1).unwrap();
    let (before, after) = (line_straightness(&grey(&plain)).unwrap().px, line_straightness(&grey(&drawn)).unwrap().px);
    println!("curled single page: {before:.2} px -> {after:.2} px");
    assert!(after <= 0.5 * before, "{before:.2} px -> {after:.2} px");
    let flat = curled(0.0, 0.0, [0.15, 0.0, 0.0]);
    assert_eq!(crate::page::editor_page_grid(&flat.photograph(&text_turned(18, 0.0)), &flat.corners(), false).err(), Some("flat"));
}

#[test]
fn the_curved_crop_levels_a_flat_page_printed_turned_and_looks_twice_at_a_leaf() {
    let (w, h) = (700, 980);
    let scene = curled(0.0, 0.0, [0.15, 0.0, 0.0]);
    let quad = scene.corners();
    let photo = scene.photograph(&text_turned(18, 1.5));
    let (grid, route) = crate::page::editor_page_grid(&photo, &quad, false).expect("text printed turned is levelled");
    let drawn = unwarp(&photo, &in_photo(&grid, &quad), w, h, 1).unwrap();
    let lean = crate::level::page_tilt(&drawn).expect("a page of text is measured").degrees;
    println!("flat page printed 1.5° turned: {route:?}, {lean:.2}° after");
    assert!(lean.abs() <= 0.15, "{lean}°");
    let (_, leaf) = crate::page::editor_page_grid(&photo, &quad, true).expect("a book's leaf takes the network's grid");
    assert!(leaf.network && leaf.second_look, "{leaf:?}");
}

/// Printed rules leaning `degrees` across the page: one every 24th of its height, a 16th of that
/// thick.
fn rules_turned(degrees: f64) -> impl Fn(f64, f64) -> bool {
    let (s, c) = degrees.to_radians().sin_cos();
    move |u: f64, v: f64| {
        let (dx, dy) = (u - 0.5, (v - 0.5) * 1.4);
        let across = (-s * dx + c * dy) / 1.4 + 0.5;
        (0.02..0.98).contains(&u) && (0.04..0.96).contains(&across) && (across * 24.0).fract() < 1.0 / 16.0
    }
}

#[test]
fn the_curved_crop_levels_a_ruled_page_by_its_rules_not_its_writing() {
    let (w, h) = (700, 980);
    let scene = curled(0.0, 0.0, [0.15, 0.0, 0.0]);
    let quad = scene.corners();
    let (rules, writing) = (rules_turned(1.2), text_turned(18, -1.0));
    let photo = scene.photograph(&|u, v| rules(u, v) || writing(u, v));
    let (grid, route) = crate::page::editor_page_grid(&photo, &quad, false).expect("a leaning ruled page is levelled");
    println!("ruled page, rules 1.2°, writing -1.0°: {route:?}");
    assert!(route.rules && route.turned, "{route:?}");
    let drawn = unwarp(&photo, &in_photo(&grid, &quad), w, h, 1).unwrap();
    let after = crate::level::page_tilt_with(&drawn, true).expect("the rules are still there");
    println!("rules after: {after:?}");
    assert!(after.rules > 0 && after.degrees.abs() <= 0.1, "{after:?}");
    // a ruled leaf of a book: the second look is kept only while the rules keep their length (on
    // the owner's ruled leaves the rules leaned 0.22° with it, 0.24° without), and the rules come
    // out within twice the least turn of level (measured at 768 long, turned, drawn at 980)
    let (grid, leaf) = crate::page::editor_page_grid(&photo, &quad, true).expect("a ruled leaf is levelled");
    assert!(leaf.rules && leaf.network && leaf.turned, "{leaf:?}");
    let drawn = unwarp(&photo, &in_photo(&grid, &quad), w, h, 1).unwrap();
    let after = crate::level::page_tilt_with(&drawn, true).expect("the rules are still there");
    println!("ruled leaf: {leaf:?}, rules after {after:?}");
    assert!(after.rules > 0 && after.degrees.abs() <= 2.0 * crate::level::MIN_DEGREES, "{leaf:?} {after:?}");
}

/// The mean grey of rows `rows` of `page`.
fn rows_grey(page: &Rgb, rows: std::ops::Range<u32>) -> f64 {
    let w = page.width as usize * 3;
    let n = rows.len() as f64 * w as f64;
    rows.map(|y| page.data[y as usize * w..(y as usize + 1) * w].iter().map(|&v| f64::from(v)).sum::<f64>()).sum::<f64>() / n
}

#[test]
fn a_strip_of_table_along_the_pages_top_is_trimmed_off() {
    let (w, h) = (700, 980);
    let scene = curled(0.0, 0.0, [0.15, 0.0, 0.0]);
    let (pw, ph) = scene.page;
    let photo = scene.photograph(&text(18));
    // corners a little above the page's top: a strip of table along the top of the page drawn
    let quad = Quad::new([[0.0, -0.015 * ph], [pw, -0.015 * ph], [pw, ph], [0.0, ph]].map(|p| scene.to_photo(p))).unwrap();
    let grid = crate::flatten::flat_grid(&quad, 31, 45).unwrap();
    let before = unwarp(&photo, &grid, w, h, 1).unwrap();
    let trimmed = crate::flatten::trimmed_grid(&photo, &grid, (w, h), 1).expect("the strip is found");
    let after = unwarp(&photo, &trimmed, w, h, 1).unwrap();
    let (a, b) = (rows_grey(&before, 0..6), rows_grey(&after, 0..6));
    println!("top rows grey {a:.0} -> {b:.0}");
    assert!(a < 100.0 && b > 220.0, "{a} -> {b}");
    assert_eq!(trimmed.folds(), 0);
    // a page drawn without background keeps its grid
    let clean = crate::flatten::flat_grid(&scene.corners(), 31, 45).unwrap();
    assert!(crate::flatten::trimmed_grid(&photo, &clean, (w, h), 1).is_none());
}

/// A page cut by the photo's top edge, its corners set above the photo: the page is drawn white
/// where it runs past the photo (on one of the owner's booklet pages, in a wave the line measure
/// took for a line bent 25 px). The trimmed grid stays on the photo.
#[test]
fn the_white_past_the_photos_edge_is_trimmed_off() {
    let (w, h) = (700, 980);
    let scene = curled(0.0, 0.0, [0.0, 0.0, 0.0]);
    let photo = scene.photograph(&text(18));
    let mut corners = scene.corners().0;
    let over = 0.03 * (corners[3][1] - corners[0][1]);
    corners[0][1] = -over;
    corners[1][1] = -over;
    let quad = Quad::new(corners).unwrap();
    let grid = crate::flatten::flat_grid(&quad, 31, 45).unwrap();
    let top = |g: &crate::flatten::FlattenGrid| g.xy[..g.cols * 2].iter().skip(1).step_by(2).map(|&y| f64::from(y)).fold(f64::INFINITY, f64::min);
    let trimmed = crate::flatten::trimmed_grid(&photo, &grid, (w, h), 1).expect("the white is found");
    println!("top of the grid {:.1} -> {:.1} px (photo from 0)", top(&grid), top(&trimmed));
    assert!(top(&grid) < -10.0 && top(&trimmed) > -2.0, "{} -> {}", top(&grid), top(&trimmed));
    assert_eq!(trimmed.folds(), 0);
}
