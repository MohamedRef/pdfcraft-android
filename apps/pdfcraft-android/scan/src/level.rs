//! The page's lines of text levelled after flattening (book mode).
//!
//! The flatten network takes the curl out of a page but can leave the page turned a little as a
//! whole: on the 30 test books of Book100 (54 leaves) our flattened leaves leaned by about half a
//! degree, where a reference scanner's leaned by about a tenth, and that lean alone was most of
//! the gap between the two on the line measure. The lean is measured on the flattened page and
//! the page's grid is turned by it ([`crate::flatten::FlattenGrid::turned`]), so the page is still
//! drawn from the photo in one resampling, and a page made again at another size from the same
//! grid is turned the same way.
//!
//! Method:
//! 1. The page in grey, at most [`MEASURE_SIDE`] pixels long. Ink is where the page's black-hat
//!    (its 9 × 9 closing minus itself) is over 25 grey levels: dark marks thinner than 9 pixels,
//!    the strokes of text, whatever the light around them.
//! 2. An 8 % margin is left out on every side: page edges, the gutter and their shadows.
//! 3. The ink is turned about the centre and counted row by row, for every quarter of a degree
//!    from −3° to 3° and then every twentieth within a quarter of the best; the turn whose row
//!    counts vary most is the one that lays the lines level (each line's ink then falls in the
//!    fewest rows). Each ink pixel is counted at a
//!    fixed spot inside it, so that no turn (not even none) is favoured by where pixel centres
//!    fall.
//! 4. The left and the right half of the page are measured on their own as well. The turn is
//!    used only when it is sure ([`Tilt::sure`]: enough ink, an answer inside the range searched,
//!    row counts clearly sharper than without it, and the halves no more than
//!    [`MAX_HALVES_APART`] apart) and at least [`MIN_DEGREES`]. Halves that lean opposite ways
//!    (one side's lines rising, the other's falling, as where two blocks of writing were written
//!    at different slants) mean the page has no one lean to take out. A closer limit turned
//!    fewer pages but no better ones: on the owner's notebook leaves, the Book100 test leaves and
//!    Real5, 3° was the best or as good as the best, and half a degree undid most of the gain.
//!
//! Pure and deterministic: the same page always gives the same turn.

use crate::flatten::{FlattenGrid, unwarp};
use crate::{Luma, Photo, Rgb};

/// The longest side of the page the lean is measured on, in pixels.
pub const MEASURE_SIDE: u32 = 768;
/// Half the side of the square the page is closed with for its black-hat (9 × 9).
const CLOSE_RADIUS: usize = 4;
/// Grey levels a pixel must be under its closing to count as ink.
const INK_DEPTH: u8 = 25;
/// The share of the page left out on every side.
const MARGIN: f64 = 0.08;
/// The largest turn looked for, either way, in degrees.
pub const MAX_DEGREES: f64 = 3.0;
/// The step between the turns tried near the best, in degrees.
const STEP_DEGREES: f64 = 0.05;
/// The first search tries every this many steps (a quarter of a degree).
const COARSE_STEPS: i32 = 5;
/// The most the two halves of the page may differ in the turn they need for it to be sure.
pub const MAX_HALVES_APART: f64 = 3.0;
/// A smaller turn is not made: it moves the text by under a pixel or two across a page.
pub const MIN_DEGREES: f64 = 0.1;
/// How much more the row counts must vary at the turn found than with none for it to be sure.
pub const MIN_GAIN: f64 = 1.05;
/// The fewest ink pixels (on the page as measured) the lean is taken from.
pub const MIN_INK: u32 = 2000;

/// The lean of a page's lines of text.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Tilt {
    /// The turn that lays the lines level, in degrees anticlockwise as seen: lines that fall
    /// towards the right need a turn of more than 0.
    pub degrees: f64,
    /// How many times more the ink's row counts vary at that turn than with none (1 or more).
    pub gain: f64,
    /// Ink pixels counted.
    pub ink: u32,
    /// The turn the left and the right half of the page need on their own (infinite for a half
    /// with no ink).
    pub halves: [f64; 2],
    /// Printed rules the lean was read from ([`rule_tilt`]); 0 when it was read from the text.
    pub rules: u32,
}

impl Tilt {
    /// Enough ink, an answer inside the range searched, row counts clearly sharper than without
    /// the turn, and both halves of the page needing about the same turn: the page has lines of
    /// text and this is their lean.
    pub fn sure(&self) -> bool {
        if self.rules >= MIN_RULES {
            return self.degrees.abs() < MAX_DEGREES - STEP_DEGREES / 2.0;
        }
        self.ink >= MIN_INK
            && self.gain >= MIN_GAIN
            && self.degrees.abs() < MAX_DEGREES - STEP_DEGREES / 2.0
            && (self.halves[0] - self.halves[1]).abs() <= MAX_HALVES_APART
    }

    /// Sure, and a turn of at least [`MIN_DEGREES`].
    pub fn worth_turning(&self) -> bool {
        self.sure() && self.degrees.abs() >= MIN_DEGREES
    }
}

/// The lean of the lines of text on `page`, measured as it is (see the module's method). `None`
/// for a page under 32 pixels on a side, data that does not match its size, or no ink.
pub fn text_tilt(page: &Luma) -> Option<Tilt> {
    let (w, h) = (page.width as usize, page.height as usize);
    if w < 32 || h < 32 || page.data.len() != w.checked_mul(h)? {
        return None;
    }
    let closed = extreme(&extreme(&page.data, w, h, u8::max), w, h, u8::min);
    let (x0, x1) = ((MARGIN * w as f64) as usize, ((1.0 - MARGIN) * w as f64) as usize);
    let (y0, y1) = ((MARGIN * h as f64) as usize, ((1.0 - MARGIN) * h as f64) as usize);
    let (cw, ch) = (x1 - x0, y1 - y0);
    let (cx, cy) = (cw as f64 / 2.0, ch as f64 / 2.0);
    let mut ink: Vec<[f64; 2]> = Vec::new();
    for y in y0..y1 {
        for x in x0..x1 {
            let i = y * w + x;
            if closed[i].saturating_sub(page.data[i]) > INK_DEPTH {
                let [jx, jy] = spot(x, y);
                ink.push([(x - x0) as f64 + jx - cx, (y - y0) as f64 + jy - cy]);
            }
        }
    }
    let level = row_spread(&ink, 0.0, cw, ch);
    if ink.is_empty() || level <= 0.0 || !level.is_finite() {
        return None;
    }
    let (spread, degrees) = best_turn(&ink, cw, ch);
    let (left, right): (Vec<[f64; 2]>, Vec<[f64; 2]>) = ink.iter().partition(|p| p[0] < 0.0);
    let half = |part: &[[f64; 2]]| if part.is_empty() { f64::INFINITY } else { best_turn(part, cw, ch).1 };
    Some(Tilt { degrees, gain: spread / level, ink: u32::try_from(ink.len()).unwrap_or(u32::MAX), halves: [half(&left), half(&right)], rules: 0 })
}

/// The turn whose row counts vary most (see the module's method), and how much they vary at it:
/// every [`COARSE_STEPS`] steps from −[`MAX_DEGREES`] to [`MAX_DEGREES`], then every step within
/// [`COARSE_STEPS`] − 1 steps of the best. Turns are whole steps, tried in that order; the first
/// of equal ones is kept.
fn best_turn(ink: &[[f64; 2]], cw: usize, ch: usize) -> (f64, f64) {
    let steps = (MAX_DEGREES / STEP_DEGREES).round() as i32;
    let try_turn = |best: Option<(f64, i32)>, k: i32| {
        let spread = row_spread(ink, f64::from(k) * STEP_DEGREES, cw, ch);
        if best.is_none_or(|(b, _)| spread > b) { Some((spread, k)) } else { best }
    };
    let best = (-steps..=steps).step_by(COARSE_STEPS as usize).fold(None, try_turn);
    let coarse = best.map_or(0, |(_, k)| k);
    let best = ((coarse - COARSE_STEPS + 1).max(-steps)..=(coarse + COARSE_STEPS - 1).min(steps)).filter(|&k| k != coarse).fold(best, try_turn);
    best.map_or((0.0, 0.0), |(spread, k)| (spread, f64::from(k) * STEP_DEGREES))
}

/// The lean of the text on `page` (any size), measured on a copy at most [`MEASURE_SIDE`] long.
pub fn page_tilt(page: &Rgb) -> Option<Tilt> {
    page_tilt_with(page, false)
}

/// [`page_tilt`]; with `rules`, the lean of the page's printed rules when it has them
/// ([`rule_tilt`]), and of its text only when it has none.
pub fn page_tilt_with(page: &Rgb, rules: bool) -> Option<Tilt> {
    let (sw, sh) = measure_size(page.width, page.height);
    let small = if (sw, sh) == (page.width, page.height) {
        None
    } else {
        Some(crate::size::resize_area(&page.data, page.width, page.height, 3, sw, sh))
    };
    let data = small.as_deref().unwrap_or(&page.data);
    let grey = Luma { width: sw, height: sh, data: data.chunks_exact(3).map(|p| crate::photo::luma([p[0], p[1], p[2]])).collect() };
    if rules && let Some(t) = rule_tilt(&grey) {
        return Some(t);
    }
    text_tilt(&grey)
}

/// The page `grid` draws at `w` × `h`, levelled: the page drawn at most [`MEASURE_SIDE`] long, the
/// lean of its text measured, and the grid turned by it when that is worth doing
/// ([`Tilt::worth_turning`]). Gives the turned grid (`None`: leave the grid as it is) and the
/// measure (`None`: not measured).
pub fn leveled_grid(photo: &Photo, grid: &FlattenGrid, (w, h): (u32, u32), threads: usize) -> (Option<FlattenGrid>, Option<Tilt>) {
    leveled_grid_with(photo, grid, (w, h), threads, false)
}

/// [`leveled_grid`], levelled by the page's printed rules when it has them and `rules` is set
/// ([`page_tilt_with`]).
pub fn leveled_grid_with(photo: &Photo, grid: &FlattenGrid, (w, h): (u32, u32), threads: usize, rules: bool) -> (Option<FlattenGrid>, Option<Tilt>) {
    let (sw, sh) = measure_size(w, h);
    let Ok(small) = unwarp(photo, grid, sw, sh, threads) else { return (None, None) };
    let tilt = page_tilt_with(&small, rules);
    let turned = tilt.filter(Tilt::worth_turning).map(|t| grid.turned(t.degrees, w, h));
    (turned, tilt)
}

/// How long the printed rules on the page `grid` draws at `w` × `h` are, drawn at most
/// [`MEASURE_SIDE`] long: their length at the lean that lays them level, in widths of the page
/// ([`rule_tilt`]'s `gain`). `None` when it has too few rules. A step that bends rules shortens
/// them: [`crate::page::editor_page_grid`] keeps a step on a ruled page only if they keep most of
/// this.
pub fn rule_length(photo: &Photo, grid: &FlattenGrid, (w, h): (u32, u32), threads: usize) -> Option<f64> {
    let (sw, sh) = measure_size(w, h);
    let small = unwarp(photo, grid, sw, sh, threads).ok()?;
    let grey = Luma { width: sw, height: sh, data: small.data.chunks_exact(3).map(|p| crate::photo::luma([p[0], p[1], p[2]])).collect() };
    rule_tilt(&grey).map(|t| t.gain)
}

/// A fixed spot inside pixel (`x`, `y`), each coordinate in −0.5…0.5 from its centre, from a
/// hash of the pixel's place. Ink counted at pixel centres would all fall on whole rows with no
/// turn and be shared between rows with any other, so the rows would read sharpest with no turn
/// whatever the text's lean; spread over the pixel, every turn shares them alike.
fn spot(x: usize, y: usize) -> [f64; 2] {
    let mut h = (x as u32).wrapping_mul(0x9E37_79B1).wrapping_add((y as u32).wrapping_mul(0x85EB_CA77));
    h ^= h >> 15;
    h = h.wrapping_mul(0x2C1B_3C6D);
    h ^= h >> 12;
    h = h.wrapping_mul(0x297A_2D39);
    h ^= h >> 15;
    [f64::from(h & 0xFFFF) / 65536.0 - 0.5, f64::from(h >> 16) / 65536.0 - 0.5]
}

/// `w` × `h` brought down to at most [`MEASURE_SIDE`] on its longer side (never up).
fn measure_size(w: u32, h: u32) -> (u32, u32) {
    let scale = (f64::from(MEASURE_SIDE) / f64::from(w.max(h).max(1))).min(1.0);
    ((f64::from(w) * scale).round().max(1.0) as u32, (f64::from(h) * scale).round().max(1.0) as u32)
}

/// Each pixel replaced by the `pick` (max or min) of the square of side `2 · CLOSE_RADIUS + 1`
/// around it, the part of the square inside the page: rows first, then columns.
fn extreme(data: &[u8], w: usize, h: usize, pick: fn(u8, u8) -> u8) -> Vec<u8> {
    let mut across = vec![0u8; data.len()];
    for y in 0..h {
        let row = &data[y * w..(y + 1) * w];
        for x in 0..w {
            let (a, b) = (x.saturating_sub(CLOSE_RADIUS), (x + CLOSE_RADIUS + 1).min(w));
            across[y * w + x] = row[a..b].iter().copied().fold(row[x], pick);
        }
    }
    let mut out = vec![0u8; data.len()];
    for y in 0..h {
        let (a, b) = (y.saturating_sub(CLOSE_RADIUS), (y + CLOSE_RADIUS + 1).min(h));
        for x in 0..w {
            out[y * w + x] = (a..b).map(|r| across[r * w + x]).fold(across[y * w + x], pick);
        }
    }
    out
}

/// The variance of the ink's row counts once the ink (points about the centre of a `cw` × `ch`
/// page) is turned `degrees` anticlockwise: a point turned off the page is not counted, and one
/// between two rows is shared between them.
fn row_spread(ink: &[[f64; 2]], degrees: f64, cw: usize, ch: usize) -> f64 {
    let (s, c) = degrees.to_radians().sin_cos();
    let (cx, cy) = (cw as f64 / 2.0, ch as f64 / 2.0);
    let mut rows = vec![0.0f64; ch];
    for &[dx, dy] in ink {
        let x = c * dx + s * dy + cx;
        if !(-0.5..cw as f64 - 0.5).contains(&x) {
            continue;
        }
        let y = -s * dx + c * dy + cy;
        let (r, t) = (y.floor(), y - y.floor());
        if r >= 0.0 && (r as usize) < ch {
            rows[r as usize] += 1.0 - t;
        }
        if r + 1.0 >= 0.0 && ((r + 1.0) as usize) < ch {
            rows[(r + 1.0) as usize] += t;
        }
    }
    let n = ch.max(1) as f64;
    let mean = rows.iter().sum::<f64>() / n;
    rows.iter().map(|v| (v - mean) * (v - mean)).sum::<f64>() / n
}

/// Fewest printed rules a page must show for its lean to be read from them.
pub const MIN_RULES: u32 = 3;
/// Grey levels a pixel must be under its closing down the page (9 rows) to be part of a thin
/// line across it.
const RULE_DEPTH: u8 = 8;
/// Tallest a rule is, in rows of the page at [`MEASURE_SIDE`]: what stays dark down more rows is
/// print or writing (bold print, under the closing, is a dark band a line of text high).
const RULE_THIN: usize = 5;
/// Shortest stretch along a row that is kept as part of a rule: shorter strokes are writing.
const RULE_PIECE: usize = 19;
/// Gaps along a rule bridged when its length is measured (a rule is broken by the writing on it).
const RULE_GAP: usize = 14;
/// A row is a rule when its longest bridged run is at least this share of the page's width.
const RULE_RUN: f64 = 0.35;
/// Rule rows at most this many rows below the last are the same rule (a printed line two or three
/// rows thick), counted once.
const RULE_ROWS: usize = 2;
/// Rows either side of a rule's rows whose points the line through the rule is fitted to.
const RULE_NEAR: f64 = 1.5;
/// Most times the rules' lean is fitted again at the lean last fitted.
const RULE_FITS: usize = 3;
/// The margin left out when rules are looked for: narrower than the text's, a rule runs to the
/// page's edges.
const RULE_MARGIN: f64 = 0.03;

/// The lean of the printed rules on `page` (a ruled notebook's lines, a form's or a table's), when
/// it has at least [`MIN_RULES`] of them. On handwriting the text's lean is not the page's: lines
/// of writing slope and wander, and the rules under them do not. On the owner's notebook leaves
/// (25 with three or more rules found on both), the rules after levelling leaned 0.11° on
/// average where a reference scanner's leaned 0.14°; levelled by their writing, 0.35°.
///
/// Method: a pixel at least [`RULE_DEPTH`] darker than the brightest within 4 rows above and below
/// it lies on a thin line across the page; such pixels in stretches of at most [`RULE_THIN`] down
/// the page and at least [`RULE_PIECE`] along a row are kept (print is taller, strokes of writing
/// are shorter). For every quarter of a degree from −3°
/// to 3°, then every twentieth within a fifth of a degree of the best, the kept pixels are
/// sheared level by that lean and each row's longest run, gaps of up to [`RULE_GAP`] bridged, is
/// taken; a row whose run reaches [`RULE_RUN`] of the width lies on a rule (rows within
/// [`RULE_ROWS`] of each other on the same one). The lean whose rule rows' squared
/// lengths add up to most wins (the middle one, when a few tie). The lean given is then the
/// median of the lines through each rule's pixels ([`fitted_lean`]): a rule a few rows thick
/// holds long runs over a range of leans. `None` for a page under 32 pixels on a side, data that
/// does not match its size, or fewer than [`MIN_RULES`] rules.
pub fn rule_tilt(page: &Luma) -> Option<Tilt> {
    let (w, h) = (page.width as usize, page.height as usize);
    if w < 32 || h < 32 || page.data.len() != w.checked_mul(h)? {
        return None;
    }
    // the brightest within 4 rows, then the darkest of that within 4 rows: a closing down the page
    let down = |data: &[u8], pick: fn(u8, u8) -> u8| {
        let mut out = vec![0u8; data.len()];
        for y in 0..h {
            let (a, b) = (y.saturating_sub(CLOSE_RADIUS), (y + CLOSE_RADIUS + 1).min(h));
            for x in 0..w {
                out[y * w + x] = (a..b).map(|r| data[r * w + x]).fold(data[y * w + x], pick);
            }
        }
        out
    };
    let closed = down(&down(&page.data, u8::max), u8::min);
    let mut line: Vec<bool> = page.data.iter().zip(&closed).map(|(&v, &c)| c.saturating_sub(v) > RULE_DEPTH).collect();
    for x in 0..w {
        let mut y = 0;
        while y < h {
            if !line[y * w + x] {
                y += 1;
                continue;
            }
            let start = y;
            while y < h && line[y * w + x] {
                y += 1;
            }
            if y - start > RULE_THIN {
                (start..y).for_each(|r| line[r * w + x] = false);
            }
        }
    }
    for row in line.chunks_exact_mut(w) {
        let mut x = 0;
        while x < w {
            if !row[x] {
                x += 1;
                continue;
            }
            let start = x;
            while x < w && row[x] {
                x += 1;
            }
            if x - start < RULE_PIECE {
                row[start..x].fill(false);
            }
        }
    }
    let (x0, x1) = ((RULE_MARGIN * w as f64) as usize, ((1.0 - RULE_MARGIN) * w as f64) as usize);
    let (y0, y1) = ((RULE_MARGIN * h as f64) as usize, ((1.0 - RULE_MARGIN) * h as f64) as usize);
    let (cw, ch) = (x1 - x0, y1 - y0);
    let mut points: Vec<(usize, f64)> = Vec::new();
    for y in y0..y1 {
        for x in x0..x1 {
            if line[y * w + x] {
                points.push((x - x0, (y - y0) as f64));
            }
        }
    }
    if points.len() < cw {
        return None;
    }
    let score = |degrees: f64| rule_runs(&points, degrees, cw, ch);
    let mut best: Option<((u64, u64, u32), f64)> = None;
    for k in -12..=12 {
        let d = f64::from(k) * 0.25;
        let s = score(d);
        if best.is_none_or(|(b, _)| s.0 > b.0) {
            best = Some((s, d));
        }
    }
    let ((_, _, rows), coarse) = best?;
    if rows < MIN_RULES {
        return None;
    }
    let fine: Vec<((u64, u64, u32), f64)> = (-4..=4).map(|j| coarse + f64::from(j) * STEP_DEGREES).map(|d| (score(d), d)).collect();
    let top = fine.iter().map(|(s, _)| s.0).max()?;
    // a thin rule lies in the same rows over a few leans: the middle of those that score the most
    let tied: Vec<&((u64, u64, u32), f64)> = fine.iter().filter(|(s, _)| s.0 == top).collect();
    let degrees = tied.iter().map(|(_, d)| d).sum::<f64>() / tied.len() as f64;
    let degrees = (degrees / STEP_DEGREES).round() * STEP_DEGREES;
    let ((_, length, rules), _) = **tied.first()?;
    // fitted again at the lean fitted, until it settles
    let mut degrees = fitted_lean(&points, degrees, cw, ch)?;
    for _ in 0..RULE_FITS {
        let again = fitted_lean(&points, degrees, cw, ch)?;
        let settled = (again - degrees).abs() < 0.005;
        degrees = again;
        if settled {
            break;
        }
    }
    let degrees = (degrees * 100.0).round() / 100.0;
    Some(Tilt { degrees, gain: length as f64 / cw as f64, ink: u32::try_from(points.len()).unwrap_or(u32::MAX), halves: [degrees, degrees], rules })
}

/// The rules' lean from the lines through them: each rule found sheared level by `degrees` (its
/// rows, [`rule_rows`]) gives the points within [`RULE_NEAR`] rows of them, at least
/// [`RULE_RUN`] of the width of them, and the line through those (least squares) its own lean.
/// The page's is the median of those, each weighted by its points. `None` under [`MIN_RULES`]
/// rules. A rule a few rows thick holds long runs over a range of leans; the line through its
/// pixels has one.
fn fitted_lean(points: &[(usize, f64)], degrees: f64, cw: usize, ch: usize) -> Option<f64> {
    let t = degrees.to_radians().tan();
    let half = cw as f64 / 2.0;
    let level = |&(x, y): &(usize, f64)| y - (x as f64 - half) * t;
    let mut leans: Vec<(f64, usize)> = Vec::new();
    for (first, last) in rule_rows(points, degrees, cw, ch) {
        let (top, bottom) = (first as f64 - RULE_NEAR, last as f64 + RULE_NEAR);
        let near: Vec<(f64, f64)> = points.iter().filter(|p| (top..=bottom).contains(&level(p))).map(|&(x, y)| (x as f64, y)).collect();
        if (near.len() as f64) < RULE_RUN * cw as f64 {
            continue;
        }
        let n = near.len() as f64;
        let (mx, my) = (near.iter().map(|p| p.0).sum::<f64>() / n, near.iter().map(|p| p.1).sum::<f64>() / n);
        let (sxy, sxx) = near.iter().fold((0.0, 0.0), |(a, b), &(x, y)| (a + (x - mx) * (y - my), b + (x - mx) * (x - mx)));
        if sxx > 0.0 {
            leans.push(((sxy / sxx).atan().to_degrees(), near.len()));
        }
    }
    if leans.len() < MIN_RULES as usize {
        return None;
    }
    leans.sort_by(|a, b| a.0.total_cmp(&b.0));
    let half_weight = leans.iter().map(|l| l.1).sum::<usize>() as f64 / 2.0;
    let mut acc = 0.0;
    leans.iter().find(|l| {
        acc += l.1 as f64;
        acc >= half_weight
    }).map(|l| l.0)
}

/// The first and last row of each rule `points` hold once sheared level by `degrees`: rows whose
/// longest run, gaps of up to [`RULE_GAP`] bridged, reaches [`RULE_RUN`] of the width, those
/// within [`RULE_ROWS`] of the last on the same rule.
fn rule_rows(points: &[(usize, f64)], degrees: f64, cw: usize, ch: usize) -> Vec<(usize, usize)> {
    let t = degrees.to_radians().tan();
    let half = cw as f64 / 2.0;
    let mut rows: Vec<Vec<usize>> = vec![Vec::new(); ch];
    for &(x, y) in points {
        let r = (y - (x as f64 - half) * t).round();
        if r >= 0.0 && (r as usize) < ch {
            rows[r as usize].push(x);
        }
    }
    let need = RULE_RUN * cw as f64;
    let mut out: Vec<(usize, usize)> = Vec::new();
    for (row, xs) in rows.iter_mut().enumerate() {
        if longest_run(xs) as f64 >= need {
            match out.last_mut() {
                Some(rule) if row <= rule.1 + RULE_ROWS => rule.1 = row,
                _ => out.push((row, row)),
            }
        }
    }
    out
}

/// The longest run in the columns `xs` (sorted here), gaps of up to [`RULE_GAP`] bridged.
fn longest_run(xs: &mut Vec<usize>) -> usize {
    if xs.is_empty() {
        return 0;
    }
    xs.sort_unstable();
    xs.dedup();
    let (mut start, mut last, mut longest) = (xs[0], xs[0], 0usize);
    for &x in xs.iter().skip(1) {
        if x - last > RULE_GAP + 1 {
            longest = longest.max(last + 1 - start);
            start = x;
        }
        last = x;
    }
    longest.max(last + 1 - start)
}

/// How well `points` (column, row in a `cw` × `ch` window) line up in rules once sheared level by
/// `degrees`: each row's longest run, gaps of up to [`RULE_GAP`] bridged, is a rule when it reaches
/// [`RULE_RUN`] of the width. Gives the sum of the rule rows' squared lengths (the score: a rule a
/// little off level spreads over more rows in shorter pieces, and their plain sum can be larger
/// than the level rule's), their length and the number of rules (rows within [`RULE_ROWS`] of each
/// other are one: a book's header and footer rules, three rows thick, are two, not six).
fn rule_runs(points: &[(usize, f64)], degrees: f64, cw: usize, ch: usize) -> (u64, u64, u32) {
    let t = degrees.to_radians().tan();
    let half = cw as f64 / 2.0;
    let mut rows: Vec<Vec<usize>> = vec![Vec::new(); ch];
    for &(x, y) in points {
        let r = (y - (x as f64 - half) * t).round();
        if r >= 0.0 && (r as usize) < ch {
            rows[r as usize].push(x);
        }
    }
    let need = RULE_RUN * cw as f64;
    let (mut score, mut length, mut count, mut last_rule) = (0u64, 0u64, 0u32, None::<usize>);
    for (row, xs) in rows.iter_mut().enumerate() {
        let longest = longest_run(xs);
        if longest as f64 >= need {
            score += (longest * longest) as u64;
            length += longest as u64;
            if last_rule.is_none_or(|l| row > l + RULE_ROWS) {
                count += 1;
            }
            last_rule = Some(row);
        }
    }
    (score, length, count)
}
