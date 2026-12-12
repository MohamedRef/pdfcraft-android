//! Verify a proposed outline on the same small RGB image that the still-photo bridge uses.
//! A large sheet can be cut off by the frame, or a distant card can be missed entirely.
//! Keep a clear first proposal cheap. Compare ambiguous ones at different orientations.

use crate::detect::{Detection, QuadSource, SURE};
use crate::{Photo, Quad, aligner, refine::still_edges};

/// Diagnostics for one still-photo proposal. Counts exclude the normal detection passes.
pub struct Proposal {
    pub quad: Option<Quad>,
    pub recovered: bool,
    pub fitted: bool,
    pub extra_views: u8,
    pub chosen_view: &'static str,
}

impl Proposal {
    /// As returned by the ordinary detector with all still-photo checks off.
    pub fn initial(quad: Option<Quad>) -> Self {
        Self { quad, recovered: false, fitted: false, extra_views: 0, chosen_view: if quad.is_some() { "initial" } else { "none" } }
    }
}

/// The second finder is optional. With it disabled only the small four-edge correction runs.
pub fn verify(photo: &Photo, found: &Detection, second_finder: bool) -> Proposal {
    verify_with(photo, found, second_finder, false)
}

/// A testing option for fewer network calls. The standard path retains its original
/// view order and acceptance rules. Neither path changes the initial page finder.
pub fn verify_with(photo: &Photo, found: &Detection, second_finder: bool, fast: bool) -> Proposal {
    verify_import(photo, found, second_finder, fast, false)
}

/// Imported stills can opt in to a foreground check after the usual edge fitting.
/// Live detection and ordinary camera stills keep the existing path.
pub fn verify_import(photo: &Photo, found: &Detection, second_finder: bool, fast: bool, small_sheets: bool) -> Proposal {
    let mut result = Proposal::initial(found.quad);
    let (w, h) = (photo.width, photo.height);
    if w.min(h) < 32 || w.max(h) > 350 || photo.rgb.len() != (w * h * 3) as usize {
        return result;
    }
    if second_finder {
        compare(photo, found, &mut result, fast);
    }
    if let Some(q) = result.quad {
        let fit = still_edges(photo, q);
        result.fitted = fit != q;
        result.quad = Some(fit);
    }
    if second_finder && small_sheets {
        check_sheets(photo, &mut result);
    }
    result
}

mod sheets;

fn check_sheets(photo: &Photo, result: &mut Proposal) {
    let full = 0.90 * f64::from(photo.width * photo.height);
    let (candidate, view) = match result.quad {
        Some(q) if q.area() < full => (sheets::front(photo, q), "front"),
        _ => (sheets::card(photo, &mut result.extra_views), "card"),
    };
    if let Some(q) = candidate {
        let fitted = still_edges(photo, q);
        result.fitted = fitted != q;
        result.quad = Some(fitted);
        result.recovered = true;
        result.chosen_view = view;
    }
}

fn compare(photo: &Photo, found: &Detection, result: &mut Proposal, fast: bool) {
    let (w, h) = (f64::from(photo.width), f64::from(photo.height));
    let q = found.quad.unwrap_or(Quad([[0., 0.], [w, 0.], [w, h], [0., h]]));
    let clipped = q.0.iter().any(|&[x, y]| x <= 0. || y <= 0. || x >= w || y >= h);
    // Keep ordinary interior proposals. Only reconsider one with very oblique corners.
    if !clipped && (obliqueness(q) < 0.35 || !(0.09..=0.76).contains(&(q.area() / (w * h)))) {
        return;
    }
    // Use the acceptance threshold as a fixed prior. Scores from different networks
    // are not calibrated against each other.
    let first = Evidence::measure(photo, q, SURE);
    let whole = first.area > 0.9;
    let background = surroundings(photo);
    // A clear edge on all sides is stronger evidence than a smaller rectangle
    // printed on the page. A single corner touching the frame is harmless here.
    if background.printed || (whole && background.busy_margin) || (fast && !whole && first.mean > 0.82 && first.least > 0.60 && first.skew < 0.22) {
        return;
    }
    let mut score = if whole {
        0.45
    } else if !clipped {
        first.score() + 0.08
    } else if first.mean < 0.7 {
        first.score() - 0.10
    } else {
        first.score()
    };
    // A small or weak first answer can justify a final look at the centre.
    let mut small = false;
    // The normal second-finder fallback already saw the unmodified image on unsure proposals.
    let mut seen = Vec::<(Quad, Evidence, View)>::new();
    let untried = (!fast || whole) && found.quad.is_some() && found.confidence >= SURE && found.source != QuadSource::Aligner;
    for view in [View::Original, View::Extended, View::Half, View::Left, View::Right, View::Centre] {
        if view == View::Original && !untried {
            continue;
        }
        let distant = whole || (first.area > 0.8 && first.mean < 0.30 && !background.pale);
        if view == View::Centre && (!distant || (result.recovered && !small && score >= 0.68)) {
            continue;
        }
        let Some(window) = Window::new(photo, view) else { continue };
        result.extra_views += 1;
        let Some((proposal, peak)) = window.find(photo) else { continue };
        let evidence = Evidence::measure(photo, proposal, peak);
        let Ok(bounded) = Quad::new(proposal.0.map(|[x, y]| [x.clamp(0., w), y.clamp(0., h)])) else { continue };
        // Only relax the inset and clipping checks if two views independently
        // place all four corners together on a stronger perimeter.
        let eligible = fast && !background.pale && (whole || (clipped && first.mean < 0.55)) && view != View::Centre;
        if eligible && evidence.repeatable() {
            if evidence.area < 0.82
                && (whole || (evidence.margin > 0.04 && evidence.area > 0.18))
                && evidence.mean > first.mean + 0.10
                && let Some(&(other, previous, orientation)) =
                    seen.iter().find(|(other, prev, _)| agrees(*other, bounded, w, h, prev.area.min(evidence.area)))
            {
                let (chosen, quality, label) =
                    if previous.score() > evidence.score() { (other, previous, orientation) } else { (bounded, evidence, view) };
                if (whole && !result.recovered) || quality.score() > score {
                    result.quad = Some(chosen);
                    result.recovered = true;
                    result.chosen_view = label.label();
                    break;
                }
            }
            seen.push((bounded, evidence, view));
        }
        let confirmed = fast
            && view != View::Centre
            && result.recovered
            && evidence.peak > 0.50
            && evidence.least > 0.20
            && evidence.mean > 0.50
            && result.quad.is_some_and(|other| agrees(other, bounded, w, h, (other.area() / (w * h)).min(evidence.area)));
        let value = evidence.score() + if view == View::Original { 0.05 } else { 0. };
        if !evidence.acceptable(&first, background.pale, view == View::Centre)
            || (fast && !whole && evidence.peak < 0.50 && evidence.least < 0.20)
            || value <= score.max(0.43)
        {
            if confirmed {
                break;
            }
            continue;
        }
        let clear = evidence.area >= 0.18
            && evidence.skew < 0.21
            && peak >= 0.60
            && evidence.mean > 0.65
            && evidence.least > 0.40
            && evidence.margin >= 0.025
            && value > score + 0.05;
        result.quad = Some(bounded);
        result.recovered = true;
        result.chosen_view = view.label();
        if clear || confirmed {
            break;
        }
        small = evidence.area < 0.11;
        score = value;
    }
}

// Compare displacements as a fraction of the sheet rather than the whole frame.
// Quad::new has already normalised corner order after rotation.
fn agrees(a: Quad, b: Quad, w: f64, h: f64, area: f64) -> bool {
    a.0.iter().zip(b.0).all(|([x, y], [u, v])| ((x - u) / w).powi(2) + ((y - v) / h).powi(2) < 0.13 * 0.13 * area)
}

/// The cosine magnitude is zero for a right angle. Check the worst of the four corners.
fn obliqueness(q: Quad) -> f64 {
    let mut worst = 0.0_f64;
    for i in 0..4 {
        let [x, y] = q.0[i];
        let [a, b] = q.0[(i + 1) % 4];
        let [c, d] = q.0[(i + 3) % 4];
        let dot = (a - x) * (c - x) + (b - y) * (d - y);
        worst = worst.max(dot.abs() / ((a - x).hypot(b - y) * (c - x).hypot(d - y)).max(1.));
    }
    worst
}

#[derive(Clone, Copy)]
struct Evidence {
    area: f64,
    margin: f64,
    peak: f64,
    mean: f64,
    least: f64,
    skew: f64,
}
impl Evidence {
    fn measure(photo: &Photo, q: Quad, peak: f32) -> Self {
        let (w, h) = (f64::from(photo.width), f64::from(photo.height));
        let margin = q.0.iter().map(|&[x, y]| (x / w).min(y / h).min(1. - x / w).min(1. - y / h)).fold(1., f64::min);
        let edges: [f64; 4] = std::array::from_fn(|i| support(photo, q.0[i], q.0[(i + 1) % 4]));
        Self {
            area: q.area() / (w * h),
            margin,
            peak: f64::from(peak),
            mean: edges.iter().sum::<f64>() / 4.,
            least: edges.into_iter().fold(1., f64::min),
            skew: obliqueness(q),
        }
    }

    // Compare in original thumbnail pixels. Prefer a clear perimeter to a single sharp line.
    fn score(&self) -> f64 {
        0.42 * self.peak + 0.43 * self.mean + 0.23 * self.least - 0.40 * self.skew + 0.14 * self.area.min(0.6)
    }

    fn repeatable(&self) -> bool {
        self.area >= 0.10 && self.margin >= -0.065 && self.skew <= 0.62 && self.peak >= 0.42 && self.mean >= 0.48 && self.least >= 0.22
    }

    fn acceptable(&self, first: &Self, pale: bool, centre: bool) -> bool {
        if centre {
            return (0.006..0.12).contains(&self.area)
                && self.margin > 0.11
                && self.peak > 0.62
                && self.skew < 0.32
                && self.least > 0.18
                && self.mean > 0.27;
        }
        if self.area < 0.007 || self.margin < -0.01 || self.skew > 0.54 {
            return false;
        }
        // A near-frame proposal can be an inset rule on a close-up. Require a distinct
        // outline on all sides and reject a panel inside an already well-supported sheet.
        if self.margin < 0.025 && (pale || self.area > 0.72 || self.least < 0.20 || self.peak < 0.46 || (first.mean > 0.6 && first.skew < 0.2)) {
            return false;
        }
        if first.area <= 0.90 && self.area < first.area * 0.38 && self.peak < 0.78 && (self.skew > 0.12 || first.mean > 0.60) && self.least < 0.65 {
            return false;
        }
        if self.area < 0.15 {
            self.margin >= 0.05 && self.peak >= 0.52 && self.least >= 0.18 && self.mean >= 0.25
        } else {
            self.least >= 0.12 && self.mean >= 0.37
        }
    }
}

// Measure the colour step across a side relative to texture immediately beside it.
// Cap each of 32 samples so one letter cannot explain an entire missing side.
fn support(photo: &Photo, a: [f64; 2], b: [f64; 2]) -> f64 {
    let (dx, dy) = (b[0] - a[0], b[1] - a[1]);
    let length = dx.hypot(dy).max(1.);
    let mut total = 0.;
    for j in 0..32 {
        let t = (f64::from(j) + 2.5) / 36.;
        let at = |s: i32| {
            let scale = f64::from(s) / length;
            let x = ((a[0] + t * dx - dy * scale) as u32).min(photo.width - 1);
            let y = ((a[1] + t * dy + dx * scale) as u32).min(photo.height - 1);
            let i = ((y * photo.width + x) * 3) as usize;
            &photo.rgb[i..i + 3]
        };
        let step = |s| at(s - 1).iter().zip(at(s + 1)).map(|(&p, &q)| f64::from(p.abs_diff(q))).sum::<f64>();
        let strongest = (-2..=2).map(step).fold(0., f64::max);
        let adjacent = (-6..=-4).map(step).sum::<f64>().max((4..=6).map(step).sum::<f64>()) / 3.;
        total += (strongest / (60. + adjacent)).min(1.);
    }
    total / 32.
}

struct Background {
    printed: bool,
    busy_margin: bool,
    pale: bool,
}
// A table or advert on a close-up can have four strong edges of its own. Protect photos
// dominated by light neutral paper, including sheets with a coloured panel in the middle.
fn surroundings(photo: &Photo) -> Background {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let (mut light, mut total, mut border_light, mut border) = (0, 0, 0, 0);
    let mut busy = 0;
    for y in (0..h).step_by(3) {
        let mut previous: Option<(u16, bool)> = None;
        for x in (0..w).step_by(3) {
            let i = 3 * (y * w + x);
            let (r, g, b) = (photo.rgb[i], photo.rgb[i + 1], photo.rgb[i + 2]);
            let intensity = u16::from(r) + u16::from(g) + u16::from(b);
            let paper = r.max(g).max(b) - r.min(g).min(b) < 44 && intensity > 450;
            if let Some((last, white)) = previous {
                busy += i32::from((white || paper) && intensity.abs_diff(last) > 120);
            }
            previous = Some((intensity, paper));
            total += 1;
            light += i32::from(paper);
            if x.min(w - 1 - x) * 12 < w || y.min(h - 1 - y) * 12 < h {
                border += 1;
                border_light += i32::from(paper);
            }
        }
    }
    // A pale desk can fill the frame too. Look for the frequent dark strokes of print.
    let margin = 10 * border_light > 7 * border;
    let pale = 100 * light > 58 * total || margin;
    // A dark panel occupying most of a page with pale margins can look like a card.
    let printed = 100 * light > 96 * total || (100 * light > 58 * total && 100 * busy > 3 * total) || (margin && 100 * light < 40 * total);
    Background { printed, pale, busy_margin: margin && 100 * busy > 3 * total }
}

#[derive(Clone, Copy, PartialEq)]
enum View {
    Original,
    Extended,
    Half,
    Left,
    Right,
    Centre,
}
impl View {
    fn label(self) -> &'static str {
        match self {
            Self::Original => "original",
            Self::Extended => "extended",
            Self::Half => "half",
            Self::Left => "left",
            Self::Right => "right",
            Self::Centre => "centre",
        }
    }
}

/// A signed border in original pixels. A positive border repeats the outermost pixels,
/// so there is no artificial frame. A negative one gives a tiny central card a closer look.
struct Window {
    view: View,
    border: i32,
    w: u32,
    h: u32,
}
impl Window {
    fn new(photo: &Photo, view: View) -> Option<Self> {
        let long = photo.width.max(photo.height);
        let border = match view {
            View::Original => 0,
            View::Extended | View::Half => long.div_ceil(8) as i32,
            View::Left | View::Right => long.div_ceil(12) as i32,
            View::Centre => -((long / 5) as i32),
        };
        let w = photo.width.checked_add_signed(2 * border)?;
        let h = photo.height.checked_add_signed(2 * border)?;
        (w.min(h) >= 32).then_some(Self { view, border, w, h })
    }

    // Points are continuous pixel-edge coordinates. Pixel centres sit at n + 0.5.
    fn back(&self, [x, y]: [f64; 2]) -> [f64; 2] {
        let (w, h) = (f64::from(self.w), f64::from(self.h));
        let (x, y) = match self.view {
            View::Half => (w - x, h - y),
            View::Left => (w - y, x),
            View::Right => (y, h - x),
            _ => (x, y),
        };
        [x - f64::from(self.border), y - f64::from(self.border)]
    }

    fn image(&self, photo: &Photo) -> Photo {
        let (width, height) = if matches!(self.view, View::Left | View::Right) { (self.h, self.w) } else { (self.w, self.h) };
        let mut rgb = Vec::with_capacity((width * height * 3) as usize);
        for y in 0..height {
            for x in 0..width {
                let [sx, sy] = self.back([f64::from(x) + 0.5, f64::from(y) + 0.5]);
                let i = (((sy as u32).min(photo.height - 1) * photo.width + (sx as u32).min(photo.width - 1)) * 3) as usize;
                rgb.extend_from_slice(&photo.rgb[i..i + 3]);
            }
        }
        Photo { width, height, rgb }
    }

    fn find(&self, photo: &Photo) -> Option<(Quad, f32)> {
        let answer = if self.view == View::Original { aligner::look(photo) } else { aligner::look(&self.image(photo)) }?;
        let q = Quad::new(answer.corners.map(|p| self.back(p))).ok()?;
        Some((q, answer.peak))
    }
}

#[cfg(test)]
mod tests;
