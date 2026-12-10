//! Flatten a curved or creased page (#302).
//!
//! A flat page seen at an angle is undone by a perspective warp. A page that curls, sags between
//! two hands or has been folded is not flat, and no perspective warp makes its lines straight.
//! UVDoc (Verhoeven, Magne and Sorkine-Hornung, 2023; MIT) is a small network that looks at the
//! page in 488 × 712 pixels and answers with a 31 × 45 grid: for each point of the flat page,
//! where it is in the photo. The page is then drawn by sampling the photo along that grid,
//! interpolated smoothly between its points.
//!
//! The network runs when the page's shape has to be decided; the sampling runs once, at full
//! size, in place of the perspective warp.

use std::sync::{Mutex, PoisonError};

use pdfcraft_geom::perspective::{Homography, Point};
use rten_tensor::NdTensor;
use rten_tensor::prelude::*;

use crate::flatten_guard::Trim;
use crate::models::{FLATTEN, load};
use crate::warp::{MAX_OUTPUT_PIXELS, MAX_THREADS, Rgb, ToPhoto, resample};
use crate::{Photo, Quad, ScanError};

/// The network's input, and the grid it answers with.
const INPUT: (usize, usize) = (488, 712);
const COLS: usize = 31;
const ROWS: usize = 45;
/// How much of the photo around the page the network is shown, as a share of the page's size on
/// each side: it was trained on pages with some background around them.
const MARGIN: f64 = 0.08;
/// A grid further than this from any perspective view of a flat page (95th percentile over its
/// points, as a share of the page's diagonal) is a page that is not flat. On the owner's ten
/// reference pairs a reference scanner's results were 0.10 % and 0.25 % from a perspective crop
/// for the two truly flat pages and 0.54 % or more for the others (#302).
pub const BENT: f64 = 0.003;

/// Where each point of a regular grid on the flat page is in the photo.
#[derive(Clone, Debug, PartialEq)]
pub struct FlattenGrid {
    pub cols: usize,
    pub rows: usize,
    /// Photo pixels (pixel edges at integers), row by row from the page's top left: x then y.
    pub xy: Vec<f32>,
}

impl FlattenGrid {
    fn at(&self, col: usize, row: usize) -> Point {
        let i = (row * self.cols + col) * 2;
        [f64::from(self.xy[i]), f64::from(self.xy[i + 1])]
    }

    /// How many of the grid's cells are turned over: a page that is mapped onto the photo without
    /// folding over itself has none. Counted, with the points that are not numbers, as folds.
    pub fn folds(&self) -> usize {
        if self.cols < 2 || self.rows < 2 || self.xy.len() != self.cols * self.rows * 2 {
            return usize::MAX;
        }
        // which way round the whole page lies decides which way round a cell must lie
        let side = |a: Point, b: Point, c: Point| (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
        let whole = side(self.at(0, 0), self.at(self.cols - 1, 0), self.at(0, self.rows - 1));
        (0..self.rows - 1)
            .flat_map(|r| (0..self.cols - 1).map(move |c| (c, r)))
            .filter(|&(c, r)| {
                // both halves of the cell: the corner here and the one across from it
                let here = side(self.at(c, r), self.at(c + 1, r), self.at(c, r + 1));
                let across = side(self.at(c + 1, r + 1), self.at(c, r + 1), self.at(c + 1, r));
                !(here * whole > 0.0 && across * whole > 0.0)
            })
            .count()
    }

    /// How far the grid is from the best perspective view of a flat page: the 95th percentile of
    /// its points' distances from where that view puts them, as a share of the page's diagonal in
    /// the photo. Near 0 for a flat page, whatever the angle it was photographed from.
    pub fn bend(&self) -> f64 {
        let flat = |c: usize, r: usize| [c as f64 / (self.cols - 1).max(1) as f64, r as f64 / (self.rows - 1).max(1) as f64];
        let points: Vec<(Point, Point)> =
            (0..self.rows).flat_map(|r| (0..self.cols).map(move |c| (c, r))).map(|(c, r)| (flat(c, r), self.at(c, r))).collect();
        let Some(view) = fit_perspective(&points) else { return 0.0 };
        let mut off: Vec<f64> = points.iter().map(|&(from, to)| view.apply(from).map_or(f64::MAX, |p| (p[0] - to[0]).hypot(p[1] - to[1]))).collect();
        off.sort_by(f64::total_cmp);
        let (a, b, c, d) = (self.at(0, 0), self.at(self.cols - 1, self.rows - 1), self.at(self.cols - 1, 0), self.at(0, self.rows - 1));
        let diagonal = ((a[0] - b[0]).hypot(a[1] - b[1]) + (c[0] - d[0]).hypot(c[1] - d[1])) / 2.0;
        off[off.len() * 95 / 100] / diagonal.max(1.0)
    }

    /// The grid of the same page turned `degrees` anticlockwise (as seen) about its centre, for
    /// a page drawn at `out_w` × `out_h`: [`unwarp`] draws from it the page this grid draws,
    /// turned, in one resampling (the text levelled after flattening, [`crate::level`]). The turn
    /// is in the page's own pixels, so its corners stay square. A point turned past the page's
    /// edge stays on that edge: the page fills the output and no background comes in at its
    /// corners. A grid that is not one is given back as it is.
    pub fn turned(&self, degrees: f64, out_w: u32, out_h: u32) -> FlattenGrid {
        if self.cols < 2 || self.rows < 2 || self.xy.len() != self.cols * self.rows * 2 || out_w == 0 || out_h == 0 || !degrees.is_finite() {
            return self.clone();
        }
        let (w, h) = (f64::from(out_w), f64::from(out_h));
        let map = GridMap { grid: self, step: [(self.cols - 1) as f64 / w, (self.rows - 1) as f64 / h], origin: [0.0, 0.0], reach: 0.0 };
        let (s, c) = degrees.to_radians().sin_cos();
        let mut xy = Vec::with_capacity(self.xy.len());
        for row in 0..self.rows {
            for col in 0..self.cols {
                let (dx, dy) = (col as f64 * w / (self.cols - 1) as f64 - w / 2.0, row as f64 * h / (self.rows - 1) as f64 - h / 2.0);
                // where this point of the turned page was before the turn
                let before = [w / 2.0 + c * dx - s * dy, h / 2.0 + s * dx + c * dy];
                let [x, y] = map.apply(before).unwrap_or_else(|| self.at(col, row));
                xy.extend([x as f32, y as f32]);
            }
        }
        FlattenGrid { cols: self.cols, rows: self.rows, xy }
    }
}

/// The perspective map that takes the first point of each pair nearest to the second (least
/// squares on the eight coefficients). The first points must lie in the unit square or near it.
fn fit_perspective(pairs: &[(Point, Point)]) -> Option<Homography> {
    // u·(g·X + h·Y + 1) = a·X + b·Y + c, and the same for v: two rows per pair, eight unknowns
    let mut ata = [[0.0f64; 8]; 8];
    let mut atb = [0.0f64; 8];
    for &([x, y], [u, v]) in pairs {
        for (row, target) in [([x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y], u), ([0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y], v)] {
            for i in 0..8 {
                atb[i] += row[i] * target;
                for j in 0..8 {
                    ata[i][j] += row[i] * row[j];
                }
            }
        }
    }
    // Gaussian elimination with partial pivoting
    for col in 0..8 {
        let pivot = (col..8).max_by(|&a, &b| ata[a][col].abs().total_cmp(&ata[b][col].abs()))?;
        if ata[pivot][col].abs() < 1e-12 {
            return None;
        }
        ata.swap(col, pivot);
        atb.swap(col, pivot);
        for row in col + 1..8 {
            let k = ata[row][col] / ata[col][col];
            let above = ata[col];
            for (cell, above) in ata[row].iter_mut().zip(above).skip(col) {
                *cell -= k * above;
            }
            atb[row] -= k * atb[col];
        }
    }
    let mut h = [0.0f64; 9];
    for i in (0..8).rev() {
        h[i] = (atb[i] - (i + 1..8).map(|j| ata[i][j] * h[j]).sum::<f64>()) / ata[i][i];
    }
    h[8] = 1.0;
    h.iter().all(|v| v.is_finite()).then_some(Homography(h))
}

/// What the network is shown: the page as the perspective warp would straighten it, with a
/// margin of the photo around it, upright. Shown like this, a page lying at any angle or seen
/// from any side looks the same to the network, and what is left for it to find is only what a
/// perspective warp cannot undo.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct View {
    /// From the flat page (shares 0–1 of its width and height) to the photo.
    pub plane: Homography,
    /// The page is wider than high: the network sees it turned a quarter clockwise.
    pub turned: bool,
}

impl View {
    pub(crate) fn of(quad: &Quad) -> Option<View> {
        let plane = Homography::from_points([[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]], quad.0)?;
        let [t, r, b, l] = quad.side_lengths();
        Some(View { plane, turned: t + b > l + r })
    }

    /// The point of the flat page (shares of its width and height; outside 0–1 in the margin)
    /// shown at a point of the network's input (shares 0–1 of its width and height).
    pub(crate) fn to_page(self, [s, t]: Point) -> Point {
        let spread = |v: f64| -MARGIN + v * (1.0 + 2.0 * MARGIN);
        // turned a quarter clockwise, the network's top edge is the page's left edge read upwards
        if self.turned { [spread(t), spread(1.0 - s)] } else { [spread(s), spread(t)] }
    }

    /// The photo point shown at a point of the network's input.
    pub(crate) fn to_photo(self, p: Point) -> Point {
        let page = self.to_page(p);
        self.plane.apply(page).unwrap_or(page)
    }
}

/// The network's input: the view at its size (each pixel the average of a grid of samples of the
/// photo, the photo's border repeated past its edge), three planes of 0–1.
fn input(photo: &Photo, view: &View) -> Vec<f32> {
    let (w, h) = INPUT;
    let (pw, ph) = (photo.width as usize, photo.height as usize);
    // enough samples per input pixel to see every photo pixel it covers along each side
    let (a, b) = (view.to_photo([0.5, 0.0]), view.to_photo([0.5, 1.0]));
    let long = (a[0] - b[0]).hypot(a[1] - b[1]);
    let n = ((long / h as f64).ceil() as usize).clamp(1, 6);
    let mut planes = vec![0f32; 3 * w * h];
    for y in 0..h {
        for x in 0..w {
            let mut sum = [0f32; 3];
            for j in 0..n {
                for i in 0..n {
                    let [px, py] =
                        view.to_photo([(x as f64 + (i as f64 + 0.5) / n as f64) / w as f64, (y as f64 + (j as f64 + 0.5) / n as f64) / h as f64]);
                    let at = ((py.max(0.0) as usize).min(ph - 1) * pw + (px.max(0.0) as usize).min(pw - 1)) * 3;
                    for (total, &v) in sum.iter_mut().zip(&photo.rgb[at..at + 3]) {
                        *total += f32::from(v);
                    }
                }
            }
            for c in 0..3 {
                planes[c * w * h + y * w + x] = sum[c] / (255.0 * (n * n) as f32);
            }
        }
    }
    planes
}

/// Ask the network where the flat page's points are in the photo. `None` when its model file is
/// not installed or cannot be run.
pub fn predict_grid(photo: &Photo, quad: &Quad) -> Option<FlattenGrid> {
    if photo.width < 16 || photo.height < 16 || photo.rgb.len() != photo.width as usize * photo.height as usize * 3 {
        return None;
    }
    let model = load(FLATTEN)?;
    let view = View::of(quad)?;
    let planes = input(photo, &view);
    // one at a time: the runtime uses every core for a single run already
    static RUNNING: Mutex<()> = Mutex::new(());
    let answer = {
        let _one = RUNNING.lock().unwrap_or_else(PoisonError::into_inner);
        let tensor = NdTensor::from_data([1, 3, INPUT.1, INPUT.0], planes);
        let [grid] = model.run_n(vec![(*model.input_ids().first()?, tensor.view().into())], [model.node_id("grid").ok()?], None).ok()?;
        let grid: NdTensor<f32, 4> = grid.try_into().ok()?;
        (grid.shape() == [1, 2, ROWS, COLS]).then(|| grid.to_vec())?
    };
    // an answer that folds the page over itself is no answer
    Some(grid_in_photo(&answer, &view)).filter(|grid| grid.folds() == 0)
}

/// How long the page is drawn for the network's second look: a few samples of it for each pixel
/// the network sees, as from a photo of a page.
const SECOND_LOOK_SIDE: u32 = 2048;
/// How many grid cells past its page's edges a grid is taken on, the grid going on as it was
/// going: enough for the margin the network is shown ([`MARGIN`] of 44 cells is 3.5).
const REACH: f64 = 4.0;

/// The network's second look at a page: the page drawn flat by `grid` (in the proportions of
/// `size`, at most [`SECOND_LOOK_SIDE`] long) with the photo around it as the first look saw it
/// ([`MARGIN`] on each side, the grid going on past the page's edges), shown to the network as
/// a photo of that page, and what it still finds bent there taken out of `grid`. Shown the page
/// alone, edge to edge, the network cannot see where the page ends and bends its edges. The answer is
/// a grid on the photo, so the page is still drawn from the photo once. A page the network curls
/// back only part of the way the first time comes out straighter: on the owner's 61 single pages
/// the network flattened, the bow of their lines went from 3.21 to 2.47 pixels (38 straighter, 15
/// more bent). `None` when the network gives no answer or the answer folds the page.
pub fn predict_grid_again(photo: &Photo, grid: &FlattenGrid, (w, h): (u32, u32), threads: usize) -> Option<FlattenGrid> {
    if w < 2 || h < 2 {
        return None;
    }
    let scale = (f64::from(SECOND_LOOK_SIDE) / f64::from(w.max(h))).min(1.0);
    let (dw, dh) = (((f64::from(w) * scale).round() as u32).max(16), ((f64::from(h) * scale).round() as u32).max(16));
    if grid.cols < 2 || grid.rows < 2 || grid.xy.len() != grid.cols * grid.rows * 2 || grid.xy.iter().any(|v| !v.is_finite()) {
        return None;
    }
    let (mx, my) = ((MARGIN * f64::from(dw)).round() as u32, (MARGIN * f64::from(dh)).round() as u32);
    let step = [(grid.cols - 1) as f64 / f64::from(dw), (grid.rows - 1) as f64 / f64::from(dh)];
    let around = GridMap { grid, step, origin: [-f64::from(mx) * step[0], -f64::from(my) * step[1]], reach: REACH };
    let drawn = resample(photo, &around, dw + 2 * mx, dh + 2 * my, threads.clamp(1, MAX_THREADS));
    let view = Photo { width: drawn.width, height: drawn.height, rgb: drawn.data };
    let (x0, y0, x1, y1) = (f64::from(mx), f64::from(my), f64::from(mx + dw), f64::from(my + dh));
    let mut again = predict_grid(&view, &Quad([[x0, y0], [x1, y0], [x1, y1], [x0, y1]]))?;
    // from the drawing with the photo around it to the page's own drawing
    for p in again.xy.chunks_exact_mut(2) {
        p[0] -= mx as f32;
        p[1] -= my as f32;
    }
    through(grid, &again, (dw, dh)).filter(|g| g.folds() == 0)
}

/// Side, in pixels, the page is drawn at to find its lines for [`straighten_text`].
const LINES_SIDE: u32 = 1400;
/// [`straighten_text`] keeps a field that takes out at least this share of the lines' bend.
const LINES_GAIN: f64 = 0.2;
/// Lines bent less than this, in pixels at [`LINES_SIDE`], are left as they are.
const LINES_FLOOR: f64 = 0.6;
/// Largest shift [`straighten_text`] makes, as a share of the page's height.
const LINES_MOST: f64 = 0.04;

/// What [`straighten_text`] does with the lean all the lines share.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Lean {
    /// Left as it is, for [`crate::level`] to turn.
    Keep,
    /// Taken out with the rest, by shifting the page up and down (its sides keep their lean).
    Shear,
    /// Taken out by turning the whole page level about its centre ([`FlattenGrid::turned`]).
    Turn,
}

/// A page's grid after [`straighten_text`], with what its lines showed.
#[derive(Clone, Debug)]
pub struct Straightened {
    pub grid: FlattenGrid,
    /// The turn the lines' shared lean called for, in degrees ([`crate::flatten_lines::LineField::lean_degrees`]).
    pub lean: f64,
    pub lines: usize,
    /// Root mean square distance of the lines' points from their mean heights, in pixels of the
    /// page drawn at [`LINES_SIDE`], before and after (as fitted).
    pub before: f64,
    pub after: f64,
}

/// The page `grid` draws at `w` × `h`, with what is left bent in its lines of text taken out: the
/// page is drawn once at [`LINES_SIDE`], its lines are found ([`crate::straightness::text_lines`])
/// and a smooth up-and-down shift is fitted to them ([`crate::flatten_lines::fit_line_field`]),
/// then taken through `grid` so that the page is still drawn from the photo once. `lean` says
/// what becomes of the lean all lines share ([`Lean`]). `None` when there are too few lines, they
/// are straight already, the shift does not straighten them by a fifth, would move the page by
/// more than [`LINES_MOST`] of its height, or would fold it.
pub fn straighten_text(photo: &Photo, grid: &FlattenGrid, (w, h): (u32, u32), threads: usize, lean: Lean) -> Option<Straightened> {
    if w < 2 || h < 2 || grid.cols < 2 || grid.rows < 2 || grid.xy.len() != grid.cols * grid.rows * 2 || grid.xy.iter().any(|v| !v.is_finite()) {
        return None;
    }
    let scale = (f64::from(LINES_SIDE) / f64::from(w.max(h))).min(1.0);
    let (dw, dh) = (((f64::from(w) * scale).round() as u32).max(16), ((f64::from(h) * scale).round() as u32).max(16));
    let map = GridMap { grid, step: [(grid.cols - 1) as f64 / f64::from(dw), (grid.rows - 1) as f64 / f64::from(dh)], origin: [0.0, 0.0], reach: 0.0 };
    let drawn = resample(photo, &map, dw, dh, threads.clamp(1, MAX_THREADS));
    let grey = crate::page::evened_grey(&drawn);
    let mut lines = crate::straightness::text_lines(&grey, crate::flatten_lines::LINE_STRIPS, 0.5)?;
    for line in &mut lines {
        // a mark near the end strips can be joined to a line: drop a jump at either end
        let jump = |a: Point, b: Point| (a[1] - b[1]).abs() > 0.5 * (a[0] - b[0]).abs();
        while line.len() > 2 && jump(line[0], line[1]) {
            line.remove(0);
        }
        while line.len() > 2 && jump(line[line.len() - 2], line[line.len() - 1]) {
            line.pop();
        }
    }
    let field = crate::flatten_lines::fit_line_field(&lines, f64::from(dw), f64::from(dh), lean != Lean::Keep)?;
    if field.before < LINES_FLOOR || field.after > (1.0 - LINES_GAIN) * field.before {
        return None;
    }
    let (cols, rows) = (grid.cols, grid.rows);
    let mut xy = Vec::with_capacity(cols * rows * 2);
    let mut most = 0.0f64;
    for row in 0..rows {
        let y = row as f64 * f64::from(dh) / (rows - 1) as f64;
        for col in 0..cols {
            let x = col as f64 * f64::from(dw) / (cols - 1) as f64;
            let d = if lean == Lean::Turn { field.shift_without_lean(x, y) } else { field.shift(x, y) };
            most = most.max(d.abs());
            xy.extend([x as f32, (y + d) as f32]);
        }
    }
    if most > LINES_MOST * f64::from(dh) {
        return None;
    }
    let inner = FlattenGrid { cols, rows, xy };
    let mut grid = through(grid, &inner, (dw, dh)).filter(|g| g.folds() == 0)?;
    let degrees = field.lean_degrees();
    if lean == Lean::Turn && degrees.abs() >= crate::level::MIN_DEGREES {
        grid = grid.turned(degrees, w, h);
    }
    Some(Straightened { grid, lean: degrees, lines: field.lines, before: field.before, after: field.after })
}

/// Longest side a page is drawn at to look for a strip of background along its edges.
const TRIM_SIDE: u32 = 1000;

/// Grey levels under the page's own that a pixel of the table or bed around it is at least.
const DARK_BELOW: i32 = 70;
/// Share of a line along a side that must be that dark for the line to be trimmed.
const DARK_SHARE: f64 = 0.2;
/// Most trimmed from a side, as a share of the page across it.
const DARK_MOST: f64 = 0.02;
/// Most trimmed from a side where the page runs past the photo's edge, as a share of the page
/// across it: the network's grid can reach past a page cut by the photo's edge, and the page is
/// drawn white there, in a wave.
const PAST_MOST: f64 = 0.05;

/// The dark strip of table or bed along each side of `page`: from each side, the lines on which
/// at least [`DARK_SHARE`] of the pixels are [`DARK_BELOW`] under the page's grey (the median of
/// its central half), up to [`DARK_MOST`] of the page. Paper is never that much darker than
/// itself; a light table is left (the general trim, [`crate::flatten_guard::border_trim`], took
/// shaded margins and coloured slides for it and cut into the page). A pixel drawn from past the
/// photo's edge (`past`, one per pixel) counts as dark, and lines on which [`DARK_SHARE`] of the
/// pixels are past the photo are trimmed up to [`PAST_MOST`]. Without `dark` only those are.
fn dark_trim(page: &Rgb, past: &[bool], dark: bool) -> Trim {
    let (w, h) = (page.width as usize, page.height as usize);
    if w < 16 || h < 16 || page.data.len() != w * h * 3 {
        return Trim::default();
    }
    let grey: Vec<i32> = page.data.chunks_exact(3).map(|p| i32::from(crate::photo::luma([p[0], p[1], p[2]]))).collect();
    let mut centre: Vec<i32> = (h / 4..h - h / 4).flat_map(|y| grey[y * w + w / 4..y * w + w - w / 4].to_vec()).collect();
    let mid = centre.len() / 2;
    let level = *centre.select_nth_unstable(mid).1;
    let off_photo = |i: usize| past.get(i).copied().unwrap_or(false);
    let off = |i: usize| off_photo(i) || grey[i] < level - DARK_BELOW;
    // a line is trimmed when enough of it is off the page, near the edge, or past the photo
    let line = |n: usize, at: &dyn Fn(usize) -> usize, near: bool| {
        let need = DARK_SHARE * n as f64;
        (dark && near && (0..n).filter(|&k| off(at(k))).count() as f64 >= need) || (0..n).filter(|&k| off_photo(at(k))).count() as f64 >= need
    };
    let row = |y: usize, near: bool| line(w, &|x| y * w + x, near);
    let col = |x: usize, near: bool| line(h, &|y| y * w + x, near);
    let count = |n: usize, is: &dyn Fn(usize, bool) -> bool| {
        let (near, most) = ((DARK_MOST * n as f64) as usize, (PAST_MOST * n as f64) as usize);
        (0..most).take_while(|&i| is(i, i < near)).count() as u32
    };
    Trim {
        left: count(w, &|i, near| col(i, near)),
        top: count(h, &|i, near| row(i, near)),
        right: count(w, &|i, near| col(w - 1 - i, near)),
        bottom: count(h, &|i, near| row(h - 1 - i, near)),
    }
}

/// `grid` without the dark strip of table or bed along the page's edges, or the white wave where
/// it runs past the photo, when it has one: the page drawn at most [`TRIM_SIDE`] long, its strips
/// found ([`dark_trim`]), and the grid narrowed
/// to what is left, so that the page is still drawn from the photo once. `None` when there is no
/// strip.
pub fn trimmed_grid(photo: &Photo, grid: &FlattenGrid, size: (u32, u32), threads: usize) -> Option<FlattenGrid> {
    trimmed_grid_with(photo, grid, size, threads, true)
}

/// [`trimmed_grid`], the dark strip trimmed only when `dark` (the white past the photo always).
pub fn trimmed_grid_with(photo: &Photo, grid: &FlattenGrid, (w, h): (u32, u32), threads: usize, dark: bool) -> Option<FlattenGrid> {
    let k = (f64::from(TRIM_SIDE) / f64::from(w.max(h).max(1))).min(1.0);
    let (dw, dh) = (((f64::from(w) * k).round() as u32).max(16), ((f64::from(h) * k).round() as u32).max(16));
    let page = unwarp(photo, grid, dw, dh, threads).ok()?;
    // which pixels are drawn from past the photo's edge
    let map = GridMap { grid, step: [(grid.cols - 1) as f64 / f64::from(dw), (grid.rows - 1) as f64 / f64::from(dh)], origin: [0.0, 0.0], reach: 0.0 };
    let (pw, ph) = (f64::from(photo.width), f64::from(photo.height));
    let past: Vec<bool> = (0..dh)
        .flat_map(|y| (0..dw).map(move |x| [f64::from(x) + 0.5, f64::from(y) + 0.5]))
        .map(|p| map.apply(p).is_none_or(|[sx, sy]| sx < 0.0 || sy < 0.0 || sx >= pw || sy >= ph))
        .collect();
    let trim = dark_trim(&page, &past, dark);
    if trim == Trim::default() {
        return None;
    }
    let (left, right) = (f64::from(trim.left), f64::from(dw) - f64::from(trim.right));
    let (top, bottom) = (f64::from(trim.top), f64::from(dh) - f64::from(trim.bottom));
    let (cols, rows) = (grid.cols, grid.rows);
    let mut xy = Vec::with_capacity(cols * rows * 2);
    for row in 0..rows {
        let y = top + row as f64 / (rows - 1) as f64 * (bottom - top);
        for col in 0..cols {
            xy.extend([(left + col as f64 / (cols - 1) as f64 * (right - left)) as f32, y as f32]);
        }
    }
    through(grid, &FlattenGrid { cols, rows, xy }, (dw, dh))
}

/// `inner`, a grid on the page `grid` draws at `dw` × `dh` (in its pixels), as a grid on the photo:
/// each of its points taken to where `grid` draws that pixel from. A point past the drawing's edge
/// (the network finds the page there) goes as far past the page's edge in the photo, up to
/// [`REACH`] cells: kept on the edge, the points there would fall on each other and fold the page.
pub(crate) fn through(grid: &FlattenGrid, inner: &FlattenGrid, (dw, dh): (u32, u32)) -> Option<FlattenGrid> {
    if grid.cols < 2 || grid.rows < 2 || grid.xy.len() != grid.cols * grid.rows * 2 || dw == 0 || dh == 0 {
        return None;
    }
    let first =
        GridMap { grid, step: [(grid.cols - 1) as f64 / f64::from(dw), (grid.rows - 1) as f64 / f64::from(dh)], origin: [0.0, 0.0], reach: REACH };
    let mut xy = Vec::with_capacity(inner.xy.len());
    for p in inner.xy.chunks_exact(2) {
        let [x, y] = first.apply([f64::from(p[0]), f64::from(p[1])])?;
        xy.extend([x as f32, y as f32]);
    }
    Some(FlattenGrid { cols: inner.cols, rows: inner.rows, xy })
}

/// The network's answer (x plane then y plane, each −1…1 over its input, corners aligned with
/// the centres of the border pixels) as a grid on the page as it lies in the photo.
pub(crate) fn grid_in_photo(answer: &[f32], view: &View) -> FlattenGrid {
    // −1 and 1 are the centres of the first and last input pixel
    let share = |v: f32, n: usize| (f64::from(v + 1.0) / 2.0 * (n - 1) as f64 + 0.5) / n as f64;
    let point =
        |col: usize, row: usize| view.to_photo([share(answer[row * COLS + col], INPUT.0), share(answer[ROWS * COLS + row * COLS + col], INPUT.1)]);
    let (cols, rows) = if view.turned { (ROWS, COLS) } else { (COLS, ROWS) };
    let mut xy = Vec::with_capacity(cols * rows * 2);
    for row in 0..rows {
        for col in 0..cols {
            // The network saw the page turned a quarter clockwise: the page's own top left is the
            // network's top right, and going right along the page is going down in its grid.
            let [x, y] = if view.turned { point(COLS - 1 - row, col) } else { point(col, row) };
            xy.extend([x as f32, y as f32]);
        }
    }
    FlattenGrid { cols, rows, xy }
}

/// The weights of the four grid points around a position `t` (0–1) past the second, for a curve
/// through the points with no kinks (Catmull-Rom).
fn smooth(t: f64) -> [f64; 4] {
    let (t2, t3) = (t * t, t * t * t);
    [-0.5 * t3 + t2 - 0.5 * t, 1.5 * t3 - 2.5 * t2 + 1.0, -1.5 * t3 + 2.0 * t2 + 0.5 * t, 0.5 * t3 - 0.5 * t2]
}

/// The grid as a map from the output page to the photo.
struct GridMap<'a> {
    grid: &'a FlattenGrid,
    /// Grid cells per output pixel.
    step: Point,
    /// The grid position of the output's top-left corner: 0, 0 for the whole page, more when the
    /// output is a part of it (a trimmed border, #302), less when it shows the photo around it.
    origin: Point,
    /// How many grid cells past the page's edges the output may go, the grid going on there as it
    /// was going: 0 keeps every point on the page, a point past its edge on the edge.
    reach: f64,
}

impl GridMap<'_> {
    /// A grid point, continued in a straight line past the border so the curve keeps its
    /// direction there.
    fn point(&self, col: i64, row: i64) -> Point {
        let (cols, rows) = (self.grid.cols as i64, self.grid.rows as i64);
        let inside = self.grid.at(col.clamp(0, cols - 1) as usize, row.clamp(0, rows - 1) as usize);
        if (0..cols).contains(&col) && (0..rows).contains(&row) {
            return inside;
        }
        // mirror through the border point: p(−1) = 2·p(0) − p(1)
        let (mc, mr) = (
            if col < 0 {
                -col
            } else if col >= cols {
                2 * (cols - 1) - col
            } else {
                col
            },
            if row < 0 {
                -row
            } else if row >= rows {
                2 * (rows - 1) - row
            } else {
                row
            },
        );
        let mirror = self.grid.at(mc.clamp(0, cols - 1) as usize, mr.clamp(0, rows - 1) as usize);
        [2.0 * inside[0] - mirror[0], 2.0 * inside[1] - mirror[1]]
    }

    /// The curve through the four by four grid points from (`c0` − 1, `r0` − 1), at `tx`, `ty`
    /// past (`c0`, `r0`).
    fn blend(&self, c0: f64, r0: f64, tx: f64, ty: f64) -> Point {
        let (wx, wy) = (smooth(tx), smooth(ty));
        let mut p = [0.0; 2];
        for (j, wy) in wy.iter().enumerate() {
            for (i, wx) in wx.iter().enumerate() {
                let q = self.point(c0 as i64 - 1 + i as i64, r0 as i64 - 1 + j as i64);
                p[0] += wx * wy * q[0];
                p[1] += wx * wy * q[1];
            }
        }
        p
    }
}

impl ToPhoto for GridMap<'_> {
    fn apply(&self, [x, y]: Point) -> Option<Point> {
        if self.reach > 0.0 {
            // past the page's edges, as far as the reach
            let (last_c, last_r) = ((self.grid.cols - 1) as f64, (self.grid.rows - 1) as f64);
            let (gx, gy) = (
                (self.origin[0] + x * self.step[0]).clamp(-self.reach, last_c + self.reach),
                (self.origin[1] + y * self.step[1]).clamp(-self.reach, last_r + self.reach),
            );
            let (c0, r0) = (gx.floor(), gy.floor());
            return Some(self.blend(c0, r0, gx - c0, gy - r0));
        }
        // the output's edges are the page's edges, the grid's first and last points
        let (gx, gy) = (
            (self.origin[0] + x * self.step[0]).clamp(0.0, (self.grid.cols - 1) as f64),
            (self.origin[1] + y * self.step[1]).clamp(0.0, (self.grid.rows - 1) as f64),
        );
        let (c0, r0) = (gx.floor().min((self.grid.cols - 2) as f64), gy.floor().min((self.grid.rows - 2) as f64));
        Some(self.blend(c0, r0, gx - c0, gy - r0))
    }

    fn shrink(&self, [x, y]: Point) -> f64 {
        // how far the photo point moves for one output pixel to the right, and one down
        let (Some(a), Some(b), Some(c), Some(d)) =
            (self.apply([x - 0.5, y]), self.apply([x + 0.5, y]), self.apply([x, y - 0.5]), self.apply([x, y + 0.5]))
        else {
            return 1.0;
        };
        let (dux, dvx, duy, dvy) = (b[0] - a[0], b[1] - a[1], d[0] - c[0], d[1] - c[1]);
        let s = (dux * dvy - duy * dvx).abs().sqrt();
        if s.is_finite() && s > 0.0 { s } else { 1.0 }
    }
}

/// The page drawn flat at `out_w` × `out_h` by sampling the photo along `grid`, on up to
/// `threads` threads (the same pixels for any number). Outside the photo is white.
pub fn unwarp(photo: &Photo, grid: &FlattenGrid, out_w: u32, out_h: u32, threads: usize) -> Result<Rgb, ScanError> {
    unwarp_part(photo, grid, (out_w, out_h), Trim::default(), threads)
}

/// The page drawn flat at `out_w` × `out_h` like [`unwarp`], without the strips `trim` names: the
/// trim is in pixels of the page [`unwarp`] makes at this same size, and what is left of it is
/// drawn at the full `out_w` × `out_h` straight from the photo (one resampling, not a crop and a
/// second one). The proportions stay the page's: the strips were background, not page (#302).
/// A trim that would leave less than half of either side is refused.
pub fn unwarp_trimmed(photo: &Photo, grid: &FlattenGrid, out_w: u32, out_h: u32, trim: Trim, threads: usize) -> Result<Rgb, ScanError> {
    unwarp_part(photo, grid, (out_w, out_h), trim, threads)
}

fn unwarp_part(photo: &Photo, grid: &FlattenGrid, (out_w, out_h): (u32, u32), trim: Trim, threads: usize) -> Result<Rgb, ScanError> {
    let (pw, ph) = (photo.width as usize, photo.height as usize);
    if pw == 0 || ph == 0 || pw.checked_mul(ph).and_then(|n| n.checked_mul(3)) != Some(photo.rgb.len()) {
        return Err(ScanError::Unreadable);
    }
    if out_w < 2
        || out_h < 2
        || f64::from(out_w) * f64::from(out_h) > MAX_OUTPUT_PIXELS
        || grid.cols < 2
        || grid.rows < 2
        || grid.xy.len() != grid.cols * grid.rows * 2
        || grid.xy.iter().any(|v| !v.is_finite())
    {
        return Err(ScanError::BadCorners);
    }
    let (kept_w, kept_h) =
        (f64::from(out_w) - f64::from(trim.left) - f64::from(trim.right), f64::from(out_h) - f64::from(trim.top) - f64::from(trim.bottom));
    if kept_w < f64::from(out_w) / 2.0 || kept_h < f64::from(out_h) / 2.0 {
        return Err(ScanError::BadCorners);
    }
    // grid cells per pixel of the untrimmed page, and the part of it kept stretched over the output
    let cell = [(grid.cols - 1) as f64 / f64::from(out_w), (grid.rows - 1) as f64 / f64::from(out_h)];
    let step = [cell[0] * kept_w / f64::from(out_w), cell[1] * kept_h / f64::from(out_h)];
    let origin = [cell[0] * f64::from(trim.left), cell[1] * f64::from(trim.top)];
    Ok(resample(photo, &GridMap { grid, step, origin, reach: 0.0 }, out_w, out_h, threads.clamp(1, MAX_THREADS)))
}

/// Where [`unwarp`] takes a point of an `out_w` × `out_h` page from (for tests of the map
/// itself).
#[cfg(test)]
pub(crate) fn photo_point(grid: &FlattenGrid, out_w: u32, out_h: u32, p: Point) -> Point {
    let step = [(grid.cols - 1) as f64 / f64::from(out_w), (grid.rows - 1) as f64 / f64::from(out_h)];
    GridMap { grid, step, origin: [0.0, 0.0], reach: 0.0 }.apply(p).unwrap_or(p)
}

/// The grid a flat page at `quad` has: what [`unwarp`] turns into the plain perspective warp.
pub fn flat_grid(quad: &Quad, cols: usize, rows: usize) -> Option<FlattenGrid> {
    let view = Homography::from_points([[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]], quad.0)?;
    let mut xy = Vec::with_capacity(cols * rows * 2);
    for row in 0..rows {
        for col in 0..cols {
            let [x, y] = view.apply([col as f64 / (cols - 1).max(1) as f64, row as f64 / (rows - 1).max(1) as f64])?;
            xy.extend([x as f32, y as f32]);
        }
    }
    Some(FlattenGrid { cols, rows, xy })
}
