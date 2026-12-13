//! Fingers at the page's edge, glare spots and stains (#306, research): find each, and fix it
//! only where that cannot change what the page says.
//!
//! The issue's principle holds throughout: **text is never made up.** A glare spot is filled
//! with paper only when the ring around it is blank paper; over print it is left and flagged
//! (`covers_ink`), so the app can say "retake". A finger is flagged when print runs up to it
//! (it hides part of that print): [`fill_blank`] leaves such a finger, [`fill_fingers`] puts
//! paper over every finger and leaves saying so to the caller. Either fills a finger whole (its
//! skin, its sides in shadow, the dark line beside it) or, when it cannot be found whole, not at
//! all. A stain is not filled at all: its
//! colour and darkness are divided out like a coloured shadow, so print under it keeps its
//! contrast.
//!
//! [`find`] reads the straightened page with its lighting evened out (the Auto look's output,
//! where paper is near white) and, for glare, the straightened page before that correction:
//! glare is clipped light, which the correction would hide. It works on a copy at most
//! [`WORK_SIDE`] pixels long; the masks it returns are at that size, and [`fill_blank`] and
//! [`normalise_stains`] scale them up.
//!
//! The automatic look fills fingers with this (#466, [`remove_fingers`]); glare and stains are
//! only reported (the testing option of #306).
//! The glare and stain thresholds are the issue's starting values except those marked as added
//! here. The finger rules were set again on real photos (#466): with the issue's starting values
//! none of the three fingers on the owner's reference photos was found. `docs/
//! ANDROID_SCAN_DEFECTS.md` lists every threshold and where it comes from.

use crate::warp::Rgb;

/// The longer side of the working copy.
pub const WORK_SIDE: usize = 800;
/// A finger is 0.15 to 15 % of the page's area: from a fingertip at the edge of a sheet to a
/// thumb on a small label (set on the owner's photos, where the two measured 0.4 % and 2.4 %)...
pub const FINGER_AREA: (f32, f32) = (0.0015, 0.15);
/// ...where it meets the border, 2.5 to 40 % of the page's short side wide (measured: 17 %, 30 %
/// and 33 %; a strip of table along a whole side is wider)...
pub const FINGER_WIDTH: (f32, f32) = (0.025, 0.40);
/// ...reaches into the page at least this share of that width (measured: 0.27, 0.39 and 0.56 for
/// fingertips that only just come over the edge; the strips of table measured 0.02 to 0.18)...
pub const FINGER_DEPTH: f32 = 0.25;
/// ...fills at least this share of the box around it (measured: 0.44 to 0.63; a thin outline or
/// a scatter of specks does not)...
pub const FINGER_SOLID: f32 = 0.40;
/// ...and is skin for at least this share: the rest is a nail, a ring or the shadow under the
/// finger, shut in by the skin.
pub const FINGER_SKIN: f32 = 0.5;
/// Gaps in the skin this wide are closed before regions are told apart, as a share of the page's
/// short side.
pub const FINGER_CLOSE: f32 = 0.012;
/// Parts of a skin region thinner than twice this share of the page's short side are dropped
/// before it is measured.
pub const FINGER_SLIVER: f32 = 0.008;
/// A pocket the skin shuts in (a nail) joins the finger when it is under this share of the page.
pub const FINGER_POCKET: f32 = 0.01;
/// Around a finger's skin, what is darker than this share of the paper is not paper...
pub const FINGER_PAPER: f32 = 0.93;
/// ...and belongs to the finger when it is wider than twice this share of the page's short side
/// (print is thinner) and within [`FINGER_SHADOW`] of the finger's width from its skin...
pub const FINGER_SOLID_PRINT: f32 = 0.008;
/// See [`FINGER_SOLID_PRINT`].
pub const FINGER_SHADOW: f32 = 0.6;
/// ...or, however thin, within this share of the page's short side of that: the dark line a
/// finger casts along its edge.
pub const FINGER_RIM: f32 = 0.008;
/// The band around a finger looked at for what a fill would leave, as a share of the page's
/// short side...
pub const RAGGED_BAND: f32 = 0.012;
/// ...and the most of it that may be neither paper nor print for the finger to be filled (the
/// owner's two thumbs over a form's frame: 0.00 with the whole thumb found; 0.16 and 0.68 with
/// its skin alone, which left a dark streak beside one patch and a dark flank beside the other).
pub const FINGER_RAGGED: f32 = 0.10;
/// On a photo, the band along the page's own edges that the raggedness test leaves out, as a
/// share of the short side (#1081): the strip of background a crop can take in past the sheet.
pub const EDGE_STRIP: f32 = 0.02;
/// On a photo, the paper a pixel is measured against is the brightest within this share of the
/// short side (#1081): wider than a finger's dark rim, narrower than the shade a hand casts.
pub const LOCAL_PAPER: f32 = 0.03;
/// Print touches a finger when more than [`TOUCH_INK`] of the band this wide around it, as a
/// share of the page's width, is ink.
pub const TOUCH_BAND: f32 = 0.008;
/// See [`TOUCH_BAND`].
pub const TOUCH_INK: f32 = 0.01;
/// The ring looked at around a region, as shares of the page's width.
pub const RING: (f32, f32) = (0.02, 0.06);
/// The ring holds print when more than this share of it is ink.
pub const RING_INK: f32 = 0.02;
/// Glare: at least two channels this bright in the uncorrected page...
pub const GLARE_LEVEL: u8 = 250;
/// ...over at least this share of the page...
pub const GLARE_AREA: f32 = 0.002;
/// ...with paper around it at least this much darker than its core (a halo, not white paper).
pub const GLARE_HALO: f32 = 0.10;
/// Stain: chroma off the paper's by more than this (of 255)...
pub const STAIN_CHROMA: f32 = 0.05;
/// ...or a luminance drop of more than this share...
pub const STAIN_DROP: f32 = 0.08;
/// ...over 0.5 to 25 % of the page.
pub const STAIN_AREA: (f32, f32) = (0.005, 0.25);
/// A stain is smooth: the paper in a block of it varies by less than this (grey levels; added
/// here so a photograph or a coloured drawing is not taken for one).
pub const STAIN_TEXTURE: f32 = 8.0;
/// Darker than this share of the paper is ink (added here; a plain share, since the page given
/// is evenly lit).
pub const INK_SHARE: f32 = 0.6;
/// Blocks, in working pixels, that stains are looked for in.
const STAIN_BLOCK: usize = 8;
/// Feather of a fill's edge, in pixels of the full page.
const FEATHER: f32 = 6.0;

/// One region found.
#[derive(Clone, Debug, PartialEq)]
pub struct Region {
    /// Working-copy pixels inside the region, as indices into the working copy.
    pub pixels: Vec<usize>,
    /// Share of the page.
    pub area: f32,
    /// The ring around it holds print: a fill would hide or invent text, so none is made.
    pub covers_ink: bool,
    /// A finger only (0 for glare and stains): the share of the band just around it that is
    /// neither paper nor print. Over [`FINGER_RAGGED`] the finger goes on past what was found (a sleeve, the rest
    /// of the hand, a shadow), and paper over the found part would leave a dark piece cut off
    /// beside a white patch, so no fill is made.
    pub ragged: f32,
}

impl Region {
    /// A fill of this finger leaves clean paper: little but paper lies just around it.
    pub fn fills_clean(&self) -> bool {
        self.ragged <= FINGER_RAGGED
    }
}

/// Everything [`find`] saw.
#[derive(Clone, Debug, PartialEq)]
pub struct Defects {
    /// The working copy's size.
    pub work_width: usize,
    pub work_height: usize,
    pub fingers: Vec<Region>,
    pub glare: Vec<Region>,
    pub stains: Vec<Region>,
}

impl Defects {
    /// Regions over print, which are left as they are (the page should be taken again).
    pub fn flagged(&self) -> usize {
        self.fingers.iter().chain(&self.glare).filter(|r| r.covers_ink).count()
    }

    /// Fingers that print runs up to: they hide part of it, and filling them does not bring it
    /// back.
    pub fn fingers_over_print(&self) -> usize {
        self.fingers.iter().filter(|r| r.covers_ink).count()
    }
}

/// A working copy: three planes of floats, box-averaged down.
struct Work {
    w: usize,
    h: usize,
    rgb: Vec<[f32; 3]>,
}

impl Work {
    fn new(page: &Rgb) -> Option<Work> {
        let (pw, ph) = (page.width as usize, page.height as usize);
        if pw == 0 || ph == 0 || page.data.len() != pw * ph * 3 {
            return None;
        }
        let step = pw.max(ph).div_ceil(WORK_SIDE).max(1);
        let (w, h) = (pw.div_ceil(step), ph.div_ceil(step));
        let mut rgb = vec![[0f32; 3]; w * h];
        for (y, row) in rgb.chunks_mut(w).enumerate() {
            for (x, out) in row.iter_mut().enumerate() {
                let (mut sum, mut n) = ([0f32; 3], 0f32);
                for sy in y * step..((y + 1) * step).min(ph) {
                    for sx in x * step..((x + 1) * step).min(pw) {
                        let i = (sy * pw + sx) * 3;
                        for (c, s) in sum.iter_mut().enumerate() {
                            *s += f32::from(page.data[i + c]);
                        }
                        n += 1.0;
                    }
                }
                *out = sum.map(|s| s / n);
            }
        }
        Some(Work { w, h, rgb })
    }
}

fn luma(c: [f32; 3]) -> f32 {
    0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]
}

/// (Cb, Cr) offsets from grey, BT.601.
fn chroma(c: [f32; 3]) -> (f32, f32) {
    let y = luma(c);
    (0.564 * (c[2] - y), 0.713 * (c[0] - y))
}

/// The paper's colour: the median of the brighter half of the page, per channel.
fn paper(work: &Work) -> [f32; 3] {
    let mut lumas: Vec<f32> = work.rgb.iter().map(|&c| luma(c)).collect();
    let mid = lumas.len() / 2;
    lumas.select_nth_unstable_by(mid, f32::total_cmp);
    let cut = lumas[mid];
    let mut out = [0f32; 3];
    for (ch, o) in out.iter_mut().enumerate() {
        let mut values: Vec<f32> = work.rgb.iter().filter(|&&c| luma(c) >= cut).map(|c| c[ch]).collect();
        if values.is_empty() {
            continue;
        }
        let m = values.len() / 2;
        values.select_nth_unstable_by(m, f32::total_cmp);
        *o = values[m];
    }
    out
}

/// Find fingers, glare and stains. `page` is the straightened page with its lighting evened out;
/// `before` the same page before that (for glare), or `None` to skip glare. `None` when a buffer
/// does not match its size or the two differ in size.
pub fn find(page: &Rgb, before: Option<&Rgb>) -> Option<Defects> {
    find_with(page, before, SKIN_CEILING)
}

/// The brightest skin, as a share of the paper's luminance, on a page whose paper was drawn white.
const SKIN_CEILING: f32 = 0.97;
/// The brightest skin on a photo whose light was evened out without whitening its paper
/// ([`remove_fingers_on_photo`]): a thumb near the lens is brighter than the dim paper behind it
/// (the owner's 0.0.51 photos), and nothing there was clipped to white.
const PHOTO_SKIN_CEILING: f32 = 1.7;

fn find_with(page: &Rgb, before: Option<&Rgb>, ceiling: f32) -> Option<Defects> {
    let work = Work::new(page)?;
    let raw = match before {
        Some(b) if (b.width, b.height) != (page.width, page.height) => return None,
        Some(b) => Some(Work::new(b)?),
        None => None,
    };
    let paper = paper(&work);
    let paper_luma = luma(paper).max(1.0);
    let ink: Vec<bool> = work.rgb.iter().map(|&c| luma(c) < INK_SHARE * paper_luma).collect();
    let fingers = fingers(&work, paper, &ink, ceiling);
    let mut taken = vec![false; work.w * work.h];
    for r in &fingers {
        for &i in &r.pixels {
            taken[i] = true;
        }
    }
    let glare = raw.as_ref().map(|raw| glare(raw, &ink, &taken, work.w)).unwrap_or_default();
    for r in &glare {
        for &i in &r.pixels {
            taken[i] = true;
        }
    }
    let stains = stains(&work, paper, &ink, &taken);
    Some(Defects { work_width: work.w, work_height: work.h, fingers, glare, stains })
}

/// Skin relative to the paper's white point: warmer (Cr up, Cb down), redder than it is yellow,
/// neither ink-dark nor paper-bright. The ranges take in skin in shadow and the stronger colours
/// the Auto look gives it (the owner's photos: Cr 17 to 49 and Cb −46 to −6 over the middle half
/// of three fingers, luminance down to 0.16 of the paper's under a hand's shadow).
fn skin(c: [f32; 3], paper: [f32; 3], paper_luma: f32, ceiling: f32) -> bool {
    let (cb, cr) = chroma(c);
    let (pb, pr) = chroma(paper);
    let l = luma(c) / paper_luma;
    let (db, dr) = (cb - pb, cr - pr);
    (6.0..=75.0).contains(&dr) && (-62.0..=-2.0).contains(&db) && dr >= 0.45 * db.abs() && (0.12..=ceiling).contains(&l)
}

/// The skin mask with its gaps closed and the pockets it shuts in filled: a nail, a ring or the
/// line of shadow between two fingers is part of the finger, not a hole in it.
fn closed_skin(skin: &[bool], w: usize, h: usize) -> Vec<bool> {
    let r = ((FINGER_CLOSE * w.min(h) as f32).round() as usize).max(1);
    let set: Vec<usize> = (0..skin.len()).filter(|&i| skin[i]).collect();
    if set.is_empty() {
        return skin.to_vec();
    }
    // closing: grown by r, then shrunk by r (the border does not shrink a region that lies on it)
    let grown = dilate(&set, w, h, r);
    let outside: Vec<usize> = (0..grown.len()).filter(|&i| !grown[i]).collect();
    let shrunk = dilate(&outside, w, h, r);
    let mut closed: Vec<bool> = shrunk.iter().zip(skin).map(|(&gone, &was)| !gone || was).collect();
    let open: Vec<bool> = closed.iter().map(|&c| !c).collect();
    let limit = FINGER_POCKET * (w * h) as f32;
    for pocket in components(&open, w, h) {
        if (pocket.len() as f32) < limit {
            for i in pocket {
                closed[i] = true;
            }
        }
    }
    // opening: what is thinner than a finger goes (the line of shadow a hand leaves along the
    // edge beside the finger would otherwise count as the finger's width)
    let thin = ((FINGER_SLIVER * w.min(h) as f32).round() as usize).max(1);
    let outside: Vec<usize> = (0..closed.len()).filter(|&i| !closed[i]).collect();
    let worn = dilate(&outside, w, h, thin);
    let core: Vec<usize> = (0..closed.len()).filter(|&i| !worn[i]).collect();
    let back = dilate(&core, w, h, thin);
    closed.iter().zip(&back).map(|(&c, &b)| c && b).collect()
}

fn fingers(work: &Work, paper: [f32; 3], ink: &[bool], ceiling: f32) -> Vec<Region> {
    let (w, h) = (work.w, work.h);
    let paper_luma = luma(paper).max(1.0);
    let skin: Vec<bool> = work.rgb.iter().map(|&c| skin(c, paper, paper_luma, ceiling)).collect();
    let mask = closed_skin(&skin, w, h);
    let short = w.min(h) as f32;
    let total = (w * h) as f32;
    // what is not paper, and the part of that too wide to be print: worked out for the first
    // finger found, since most pages have none
    let mut around: Option<(Vec<bool>, Vec<bool>)> = None;
    let rim = ((FINGER_RIM * short).round() as usize).max(1);
    let mut out = Vec::new();
    for pixels in components(&mask, w, h) {
        let area = pixels.len() as f32 / total;
        if area < FINGER_AREA.0 || area > FINGER_AREA.1 {
            continue;
        }
        let Some((width, depth)) = border_contact(&pixels, w, h) else { continue };
        let width_share = width as f32 / short;
        if width_share < FINGER_WIDTH.0 || width_share > FINGER_WIDTH.1 || (depth as f32) < FINGER_DEPTH * width as f32 {
            continue;
        }
        let (mut x0, mut y0, mut x1, mut y1) = (w, h, 0, 0);
        for &i in &pixels {
            let (x, y) = (i % w, i / w);
            (x0, y0, x1, y1) = (x0.min(x), y0.min(y), x1.max(x), y1.max(y));
        }
        let boxed = ((x1 - x0 + 1) * (y1 - y0 + 1)) as f32;
        let skinned = pixels.iter().filter(|&&i| skin[i]).count() as f32;
        if (pixels.len() as f32) < FINGER_SOLID * boxed || skinned < FINGER_SKIN * pixels.len() as f32 {
            continue;
        }
        let covers_ink = touches_ink(&pixels, w, h, ink, &mask);
        // the skin is the finger's lit part: its sides in shadow and the dark line it casts on the
        // paper are the finger too, and a fill that leaves them leaves a smear
        let reach = (FINGER_SHADOW * width as f32).round() as usize;
        let (dull, solid) = around.get_or_insert_with(|| {
            let dull: Vec<bool> = if ceiling > SKIN_CEILING {
                // on a photo the hand shades the paper around the finger, broadly: against the
                // whole page's paper that shade was part of the finger, and the fill ran on
                // through it over print the finger never covered (#1081); against the brightest
                // paper near it, shade is paper and only the finger and its own dark rim are not
                let lumas: Vec<f32> = work.rgb.iter().map(|&c| luma(c)).collect();
                let near = lightest(&lumas, w, h, ((LOCAL_PAPER * short).round() as usize).max(1));
                lumas.iter().zip(&near).map(|(&l, &n)| l < FINGER_PAPER * n.min(paper_luma)).collect()
            } else {
                work.rgb.iter().map(|&c| luma(c) < FINGER_PAPER * paper_luma).collect()
            };
            let solid = opened(&dull, w, h, ((FINGER_SOLID_PRINT * short).round() as usize).max(1));
            (dull, solid)
        });
        let pixels = whole_finger(&pixels, dull, solid, w, h, reach, rim);
        let area = pixels.len() as f32 / total;
        let mut own = mask.clone();
        for &i in &pixels {
            own[i] = true;
        }
        let covers_ink = covers_ink || touches_ink(&pixels, w, h, ink, &own);
        // on a photo the crop can take in a thin strip of what lies past the sheet's edge (the
        // table, a lap): beside a finger that reaches the edge it read as the rest of the hand
        // and the finger was left (#1081); a sleeve or hand is wider than that strip
        let edge = if ceiling > SKIN_CEILING { ((EDGE_STRIP * short).round() as usize).max(1) } else { 0 };
        let ragged = ragged(&pixels, solid, w, h, edge);
        out.push(Region { pixels, area, covers_ink, ragged });
    }
    out
}

/// The whole finger around its skin `core`: what is not paper and too wide to be print (`solid`)
/// within `reach` steps of the skin, then whatever is not paper (`dull`) within `rim` steps of
/// that. Steps go from a pixel to its four neighbours and never cross paper, so print that does
/// not touch the finger is not reached, and print that does loses `rim` pixels at most.
fn whole_finger(core: &[usize], dull: &[bool], solid: &[bool], w: usize, h: usize, reach: usize, rim: usize) -> Vec<usize> {
    let mut inside = vec![false; w * h];
    for &i in core {
        inside[i] = true;
    }
    spread(&mut inside, core.to_vec(), solid, w, h, reach);
    let body: Vec<usize> = (0..inside.len()).filter(|&i| inside[i]).collect();
    spread(&mut inside, body, dull, w, h, rim);
    (0..inside.len()).filter(|&i| inside[i]).collect()
}

/// Grow `inside` from `front` through `allowed`, `steps` four-neighbour steps at most.
fn spread(inside: &mut [bool], mut front: Vec<usize>, allowed: &[bool], w: usize, h: usize, steps: usize) {
    for _ in 0..steps {
        let mut next = Vec::new();
        for &i in &front {
            let (x, y) = (i % w, i / w);
            let mut visit = |j: usize| {
                if allowed[j] && !inside[j] {
                    inside[j] = true;
                    next.push(j);
                }
            };
            if x > 0 {
                visit(i - 1);
            }
            if x + 1 < w {
                visit(i + 1);
            }
            if y > 0 {
                visit(i - w);
            }
            if y + 1 < h {
                visit(i + w);
            }
        }
        if next.is_empty() {
            return;
        }
        front = next;
    }
}

/// How much of the band just outside a finger is `solid`, something that is neither paper nor
/// print: the share of [`RAGGED_BAND`] around it, past the pixel a fill grows by and its feather.
/// A finger found whole has paper and print there; one whose sleeve, hand or shadow goes on past
/// what was found has the rest of it.
fn ragged(pixels: &[usize], solid: &[bool], w: usize, h: usize, edge: usize) -> f32 {
    let near = dilate(pixels, w, h, 2);
    let far = dilate(pixels, w, h, 2 + ((RAGGED_BAND * w.min(h) as f32).round() as usize).max(2));
    let (mut count, mut dark) = (0usize, 0usize);
    for i in 0..w * h {
        let (x, y) = (i % w, i / w);
        if x < edge || y < edge || x + edge >= w || y + edge >= h {
            continue;
        }
        if far[i] && !near[i] {
            count += 1;
            dark += usize::from(solid[i]);
        }
    }
    if count == 0 { 0.0 } else { dark as f32 / count as f32 }
}

/// What is thinner than twice `r` goes from a mask (an opening with a square).
fn opened(mask: &[bool], w: usize, h: usize, r: usize) -> Vec<bool> {
    let outside: Vec<usize> = (0..mask.len()).filter(|&i| !mask[i]).collect();
    let worn = dilate(&outside, w, h, r);
    let core: Vec<usize> = (0..mask.len()).filter(|&i| !worn[i]).collect();
    let back = dilate(&core, w, h, r);
    mask.iter().zip(&back).map(|(&m, &b)| m && b).collect()
}

/// Print runs up to a region: the thin band [`TOUCH_BAND`] around it holds ink. A finger hides
/// what is under it either way; this says whether what it hides was print.
fn touches_ink(pixels: &[usize], w: usize, h: usize, ink: &[bool], exclude: &[bool]) -> bool {
    let band = dilate(pixels, w, h, ((TOUCH_BAND * w as f32).round() as usize).max(2));
    let (mut count, mut inked) = (0usize, 0usize);
    for i in 0..w * h {
        if band[i] && !exclude[i] {
            count += 1;
            inked += usize::from(ink[i]);
        }
    }
    count > 0 && inked as f32 > TOUCH_INK * count as f32
}

/// Where a component touches the border most: how wide the contact is, and how far the
/// component reaches from that border. `None` when it touches no border.
fn border_contact(pixels: &[usize], w: usize, h: usize) -> Option<(usize, usize)> {
    // left, right, top, bottom: (pixels on that border, deepest reach from it)
    let mut sides = [(0usize, 0usize); 4];
    for &i in pixels {
        let (x, y) = (i % w, i / w);
        sides[0].1 = sides[0].1.max(x);
        sides[1].1 = sides[1].1.max(w - 1 - x);
        sides[2].1 = sides[2].1.max(y);
        sides[3].1 = sides[3].1.max(h - 1 - y);
        if x == 0 {
            sides[0].0 += 1;
        }
        if x == w - 1 {
            sides[1].0 += 1;
        }
        if y == 0 {
            sides[2].0 += 1;
        }
        if y == h - 1 {
            sides[3].0 += 1;
        }
    }
    sides.iter().copied().filter(|&(n, _)| n > 0).max_by_key(|&(n, _)| n).map(|(n, reach)| (n, reach + 1))
}

/// The ring [`RING`] around a region holds print. Pixels of `exclude` (the region's own kind)
/// are not counted.
fn ring_has_ink(pixels: &[usize], w: usize, h: usize, ink: &[bool], exclude: &[bool]) -> bool {
    let near = dilate(pixels, w, h, (RING.0 * w as f32).round() as usize);
    let far = dilate(pixels, w, h, (RING.1 * w as f32).round().max(1.0) as usize);
    let (mut count, mut inked) = (0usize, 0usize);
    for i in 0..w * h {
        if far[i] && !near[i] && !exclude[i] {
            count += 1;
            inked += usize::from(ink[i]);
        }
    }
    count > 0 && inked as f32 > RING_INK * count as f32
}

fn glare(raw: &Work, ink: &[bool], taken: &[bool], w: usize) -> Vec<Region> {
    let h = raw.h;
    let level = f32::from(GLARE_LEVEL);
    let mask: Vec<bool> = raw.rgb.iter().zip(taken).map(|(c, &t)| !t && c.iter().filter(|&&v| v >= level).count() >= 2).collect();
    let total = (w * h) as f32;
    let mut out = Vec::new();
    for pixels in components(&mask, w, h) {
        let area = pixels.len() as f32 / total;
        if area < GLARE_AREA {
            continue;
        }
        // the halo: paper just around the core is clearly darker than the core
        let core = pixels.iter().map(|&i| luma(raw.rgb[i])).sum::<f32>() / pixels.len() as f32;
        // paper beyond the spot's own soft edge: 3 to 8 % of the page's width away
        let near = dilate(&pixels, w, h, (0.03 * w as f32).round().max(1.0) as usize);
        let ring = dilate(&pixels, w, h, (0.08 * w as f32).round().max(2.0) as usize);
        let around: Vec<f32> = (0..w * h).filter(|&i| ring[i] && !near[i] && !ink[i]).map(|i| luma(raw.rgb[i])).collect();
        if around.is_empty() {
            continue;
        }
        let around_mean = around.iter().sum::<f32>() / around.len() as f32;
        if around_mean > (1.0 - GLARE_HALO) * core {
            continue;
        }
        let covers_ink = ring_has_ink(&pixels, w, h, ink, &mask);
        out.push(Region { pixels, area, covers_ink, ragged: 0.0 });
    }
    out
}

fn stains(work: &Work, paper: [f32; 3], ink: &[bool], taken: &[bool]) -> Vec<Region> {
    let (w, h) = (work.w, work.h);
    let (bw, bh) = (w.div_ceil(STAIN_BLOCK), h.div_ceil(STAIN_BLOCK));
    let paper_luma = luma(paper).max(1.0);
    let (pb, pr) = chroma(paper);
    let mut stained = vec![false; bw * bh];
    for by in 0..bh {
        for bx in 0..bw {
            let mut cells: Vec<[f32; 3]> = Vec::new();
            for y in by * STAIN_BLOCK..((by + 1) * STAIN_BLOCK).min(h) {
                for x in bx * STAIN_BLOCK..((bx + 1) * STAIN_BLOCK).min(w) {
                    let i = y * w + x;
                    if !ink[i] && !taken[i] {
                        cells.push(work.rgb[i]);
                    }
                }
            }
            // a block that is mostly print or another region's says nothing about the paper
            if cells.len() * 2 < STAIN_BLOCK * STAIN_BLOCK {
                continue;
            }
            let mut ls: Vec<f32> = cells.iter().map(|&c| luma(c)).collect();
            let m = ls.len() / 2;
            ls.select_nth_unstable_by(m, f32::total_cmp);
            let median_luma = ls[m];
            let mean = cells.iter().fold([0f32; 3], |a, c| [a[0] + c[0], a[1] + c[1], a[2] + c[2]]).map(|s| s / cells.len() as f32);
            // the median absolute deviation, scaled to a standard deviation: the soft edges of
            // print in the working copy are a few cells and must not count as texture
            let mut dev: Vec<f32> = ls.iter().map(|l| (l - median_luma).abs()).collect();
            dev.select_nth_unstable_by(m, f32::total_cmp);
            let spread = 1.4826 * dev[m];
            let (cb, cr) = chroma(mean);
            let off_colour = (cb - pb).hypot(cr - pr) / 255.0 > STAIN_CHROMA;
            let darker = median_luma < (1.0 - STAIN_DROP) * paper_luma;
            stained[by * bw + bx] = (off_colour || darker) && spread < STAIN_TEXTURE;
        }
    }
    let total = (bw * bh) as f32;
    let mut out = Vec::new();
    for blocks in components(&stained, bw, bh) {
        let area = blocks.len() as f32 / total;
        if area < STAIN_AREA.0 || area > STAIN_AREA.1 {
            continue;
        }
        let mut pixels = Vec::new();
        for b in blocks {
            let (bx, by) = (b % bw, b / bw);
            for y in by * STAIN_BLOCK..((by + 1) * STAIN_BLOCK).min(h) {
                for x in bx * STAIN_BLOCK..((bx + 1) * STAIN_BLOCK).min(w) {
                    pixels.push(y * w + x);
                }
            }
        }
        pixels.sort_unstable();
        out.push(Region { pixels, area, covers_ink: false, ragged: 0.0 });
    }
    out
}

/// Fill the fingers and glare spots that lie on blank paper with the paper's colour, its edge
/// feathered and the paper's own grain added back so the patch does not look flat. Regions over
/// print are left alone. Returns how many regions were filled.
pub fn fill_blank(page: &mut Rgb, found: &Defects) -> usize {
    let regions: Vec<&Region> = found.fingers.iter().chain(&found.glare).filter(|r| !r.covers_ink && r.fills_clean()).collect();
    fill(page, found, &regions)
}

/// Fill every finger with the paper's colour, also one that print runs up to (`covers_ink`). No
/// print is made up: what the finger hid stays hidden, and the page shows paper where the finger
/// was. The caller says so to the person when [`Defects::fingers_over_print`] is not zero, since
/// only a new photo brings that print back. A finger whose fill would not be clean
/// ([`Region::fills_clean`]) is left as it is: a whole finger reads better than half of one.
/// Glare is not touched. Returns how many were filled.
pub fn fill_fingers(page: &mut Rgb, found: &Defects) -> usize {
    let regions: Vec<&Region> = found.fingers.iter().filter(|r| r.fills_clean()).collect();
    fill(page, found, &regions)
}

/// Paper over `regions`, feathered, with the paper's grain.
fn fill(page: &mut Rgb, found: &Defects, regions: &[&Region]) -> usize {
    let Some(work) = Work::new(page) else { return 0 };
    if (work.w, work.h) != (found.work_width, found.work_height) {
        return 0;
    }
    let paper = paper(&work);
    let grain = paper_grain(page, paper);
    if regions.is_empty() {
        return 0;
    }
    let mut mask = vec![false; work.w * work.h];
    for r in regions {
        for &i in &r.pixels {
            mask[i] = true;
        }
    }
    // grown by a working pixel so the region's soft edge (a finger's shadow line) goes too
    let grown = dilate(&(0..mask.len()).filter(|&i| mask[i]).collect::<Vec<_>>(), work.w, work.h, 1);
    let weight = full_weight(&grown, work.w, work.h, page.width as usize, page.height as usize, FEATHER);
    let mut seed = 0x9E37_79B9_7F4A_7C15u64;
    for (i, &k) in weight.iter().enumerate() {
        if k <= 0.0 {
            continue;
        }
        seed = seed.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1_442_695_040_888_963_407);
        // a triangular grain of the paper's spread, the same for the three channels
        let noise = (((seed >> 40) & 0xFFFF) as f32 / 65_535.0 + ((seed >> 20) & 0xFFFF) as f32 / 65_535.0 - 1.0) * grain * 1.22;
        for (out, white) in page.data[i * 3..i * 3 + 3].iter_mut().zip(paper) {
            let v = f32::from(*out);
            let target = white + noise;
            *out = (v + k * (target - v)).round().clamp(0.0, 255.0) as u8;
        }
    }
    regions.len()
}

/// Divide each stain's colour and darkness out: inside the stain (grown a little), every channel
/// is scaled by the paper's value over the local paper's (the lightest value nearby, smoothed),
/// so print keeps its contrast and the paper comes back to the page's paper. Returns how many
/// stains were treated.
pub fn normalise_stains(page: &mut Rgb, found: &Defects) -> usize {
    let Some(work) = Work::new(page) else { return 0 };
    if (work.w, work.h) != (found.work_width, found.work_height) || found.stains.is_empty() {
        return 0;
    }
    let (w, h) = (work.w, work.h);
    let (pw, ph) = (page.width as usize, page.height as usize);
    let paper = paper(&work);
    // the local paper at working size: lightest within a radius of 1.5 % of the page, then a box
    // blur of the same size (a smaller closing than the page-wide light, as the issue asks)
    let radius = ((0.015 * w.max(h) as f32).round() as usize).max(2);
    let mut local = [vec![0f32; w * h], vec![0f32; w * h], vec![0f32; w * h]];
    for (c, plane) in local.iter_mut().enumerate() {
        let channel: Vec<f32> = work.rgb.iter().map(|v| v[c]).collect();
        *plane = box_blur(&lightest(&channel, w, h, radius), w, h, radius);
    }
    let mut mask = Vec::new();
    for r in &found.stains {
        mask.extend_from_slice(&r.pixels);
    }
    let grown = dilate(&mask, w, h, STAIN_BLOCK / 2);
    let weight = full_weight(&grown, w, h, pw, ph, FEATHER * 2.0);
    let (sx, sy) = (w as f32 / pw as f32, h as f32 / ph as f32);
    for (i, &k) in weight.iter().enumerate() {
        if k <= 0.0 {
            continue;
        }
        let (x, y) = (i % pw, i / pw);
        let (wx, wy) = (((x as f32 + 0.5) * sx - 0.5).max(0.0), ((y as f32 + 0.5) * sy - 0.5).max(0.0));
        for c in 0..3 {
            let b = bilinear(&local[c], w, h, wx, wy).max(1.0);
            let gain = (paper[c] / b).clamp(0.5, 3.0);
            let v = f32::from(page.data[i * 3 + c]);
            page.data[i * 3 + c] = (v * (1.0 + k * (gain - 1.0))).round().clamp(0.0, 255.0) as u8;
        }
    }
    found.stains.len()
}

/// The spread of the paper's grey levels in the full page (pixels near the paper's colour).
fn paper_grain(page: &Rgb, paper: [f32; 3]) -> f32 {
    let pl = luma(paper);
    let (mut sum, mut sq, mut n) = (0f64, 0f64, 0f64);
    for px in page.data.as_chunks::<3>().0.iter().step_by(7) {
        let l = luma([f32::from(px[0]), f32::from(px[1]), f32::from(px[2])]);
        if (l - pl).abs() < 12.0 {
            sum += f64::from(l);
            sq += f64::from(l) * f64::from(l);
            n += 1.0;
        }
    }
    if n < 2.0 {
        return 0.0;
    }
    let mean = sum / n;
    ((sq / n - mean * mean).max(0.0).sqrt()) as f32
}

/// A working-size mask as a weight per full-size pixel: 1 inside, falling to 0 over `feather`
/// full-size pixels outside it.
fn full_weight(mask: &[bool], w: usize, h: usize, pw: usize, ph: usize, feather: f32) -> Vec<f32> {
    let soft: Vec<f32> = mask.iter().map(|&m| if m { 1.0 } else { 0.0 }).collect();
    let scale = pw as f32 / w as f32;
    let reach = ((feather / scale).ceil() as usize).max(1);
    let soft = box_blur(&box_blur(&soft, w, h, reach), w, h, reach.div_ceil(2));
    let (sx, sy) = (w as f32 / pw as f32, h as f32 / ph as f32);
    let mut out = vec![0f32; pw * ph];
    for y in 0..ph {
        let wy = ((y as f32 + 0.5) * sy - 0.5).max(0.0);
        for x in 0..pw {
            let wx = ((x as f32 + 0.5) * sx - 0.5).max(0.0);
            let inside = mask[(wy.round() as usize).min(h - 1) * w + (wx.round() as usize).min(w - 1)];
            let k = bilinear(&soft, w, h, wx, wy);
            out[y * pw + x] = if inside { 1.0 } else { (k * 2.0).min(1.0) };
        }
    }
    out
}

fn bilinear(plane: &[f32], w: usize, h: usize, x: f32, y: f32) -> f32 {
    let (x0, y0) = ((x as usize).min(w - 1), (y as usize).min(h - 1));
    let (x1, y1) = ((x0 + 1).min(w - 1), (y0 + 1).min(h - 1));
    let (fx, fy) = (x - x0 as f32, y - y0 as f32);
    let top = plane[y0 * w + x0] * (1.0 - fx) + plane[y0 * w + x1] * fx;
    let bottom = plane[y1 * w + x0] * (1.0 - fx) + plane[y1 * w + x1] * fx;
    top * (1.0 - fy) + bottom * fy
}

/// The lightest value within `r` pixels (a square), rows then columns.
fn lightest(src: &[f32], w: usize, h: usize, r: usize) -> Vec<f32> {
    let mut rows = vec![0f32; w * h];
    for y in 0..h {
        for x in 0..w {
            let (a, b) = (x.saturating_sub(r), (x + r).min(w - 1));
            rows[y * w + x] = src[y * w + a..=y * w + b].iter().copied().fold(f32::MIN, f32::max);
        }
    }
    let mut out = vec![0f32; w * h];
    for y in 0..h {
        let (a, b) = (y.saturating_sub(r), (y + r).min(h - 1));
        for x in 0..w {
            out[y * w + x] = (a..=b).map(|yy| rows[yy * w + x]).fold(f32::MIN, f32::max);
        }
    }
    out
}

/// A box blur of radius `r`, rows then columns, the box cut off at the borders.
fn box_blur(src: &[f32], w: usize, h: usize, r: usize) -> Vec<f32> {
    let pass = |src: &[f32], len: usize, count: usize, at: &dyn Fn(usize, usize) -> usize| -> Vec<f32> {
        let mut out = vec![0f32; src.len()];
        for line in 0..count {
            let mut prefix = vec![0f32; len + 1];
            for i in 0..len {
                prefix[i + 1] = prefix[i] + src[at(line, i)];
            }
            for i in 0..len {
                let (a, b) = (i.saturating_sub(r), (i + r).min(len - 1));
                out[at(line, i)] = (prefix[b + 1] - prefix[a]) / (b + 1 - a) as f32;
            }
        }
        out
    };
    let rows = pass(src, w, h, &|line, i| line * w + i);
    pass(&rows, h, w, &|line, i| i * w + line)
}

/// The pixels within `r` (a square) of any of `pixels`.
fn dilate(pixels: &[usize], w: usize, h: usize, r: usize) -> Vec<bool> {
    let mut seed = vec![0f32; w * h];
    for &i in pixels {
        seed[i] = 1.0;
    }
    if r == 0 {
        return seed.iter().map(|&v| v > 0.0).collect();
    }
    lightest(&seed, w, h, r).iter().map(|&v| v > 0.0).collect()
}

/// Connected regions of a mask (4-neighbours), each as sorted indices, in order of their first
/// pixel.
fn components(mask: &[bool], w: usize, h: usize) -> Vec<Vec<usize>> {
    let mut seen = vec![false; mask.len()];
    let mut out = Vec::new();
    let mut stack = Vec::new();
    for start in 0..mask.len() {
        if !mask[start] || seen[start] {
            continue;
        }
        seen[start] = true;
        stack.push(start);
        let mut region = Vec::new();
        while let Some(i) = stack.pop() {
            region.push(i);
            let (x, y) = (i % w, i / w);
            let mut visit = |j: usize| {
                if mask[j] && !seen[j] {
                    seen[j] = true;
                    stack.push(j);
                }
            };
            if x > 0 {
                visit(i - 1);
            }
            if x + 1 < w {
                visit(i + 1);
            }
            if y > 0 {
                visit(i - w);
            }
            if y + 1 < h {
                visit(i + w);
            }
        }
        region.sort_unstable();
        out.push(region);
    }
    out
}

/// What removing fingers did to one page (#466): fingers found, how many of them hid print, how
/// many were filled, and the milliseconds it took. Fewer filled than found: the rest would not
/// have left clean paper ([`Region::fills_clean`]) and are still on the page.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct FingerFill {
    pub found: u32,
    pub over_print: u32,
    pub filled: u32,
    /// Otherwise fillable regions left alone because they resemble printed content or page margins.
    pub protected: u32,
    pub ms: u32,
}

/// The automatic look's finger step (#466): [`find`] on the page as the look left it (no glare,
/// so no `before`; no second look), then [`fill_fingers`] when any were found. A finger that hid
/// print is filled too, and counted in `over_print`, so the caller can say that only a new photo
/// brings that print back. A finger is its skin with its sides in shadow and the dark line beside
/// it ([`whole_finger`]); one that goes on past what was found is not filled.
pub fn remove_fingers(page: &mut Rgb) -> FingerFill {
    remove_fingers_where(page, false, |_, _, _, _| true)
}

/// Book leaves are filled before the photo looks. The closing step that joins
/// a fingertip to its nail can also join neighbouring red letters. Check the
/// original colours in this region before filling it. Keep other fingers eligible.
pub fn remove_book_fingers(page: &mut Rgb, protect_print: bool) -> FingerFill {
    if !protect_print {
        return remove_fingers(page);
    }
    let mut protected = 0;
    let mut result = remove_fingers_where(page, true, |region, _, work, paper_luma| {
        let keep = region.fills_clean() && work.is_some_and(|w| red_strokes(w, region, paper_luma));
        protected += u32::from(keep);
        !keep
    });
    result.protected = protected;
    result
}

/// Look for two separated warm strokes crossing each of several scan lines.
/// Their flanks must look like similar, lighter paper. A single warm band, or
/// a dark letter beside a finger, is not enough. Ink need not touch black text.
fn red_strokes(work: &Work, region: &Region, paper_luma: f32) -> bool {
    let (w, h) = (work.w, work.h);
    let radius = (w.min(h) / 90).clamp(3, 8);
    for (horizontal, step, bound, lines) in [(true, 1, w, h), (false, w, h, w)] {
        // Only the first and last mark per line matter. At most WORK_SIDE pairs.
        let mut span = vec![(usize::MAX, 0usize); lines];
        let mut marks = 0;
        for &i in &region.pixels {
            let (pos, line) = if horizontal { (i % w, i / w) } else { (i / w, i % w) };
            if pos < radius || pos + radius >= bound {
                continue;
            }
            let red = chroma(work.rgb[i]).1;
            if red < 7.0 {
                continue;
            }
            let (a, b) = (work.rgb[i - radius * step], work.rgb[i + radius * step]);
            let (left, right) = (luma(a), luma(b));
            let flank_red = chroma(a).1.max(chroma(b).1);
            if left.min(right) >= 0.65 * paper_luma
                && (left - right).abs() <= 32.0
                && luma(work.rgb[i]) + 20.0 <= left.min(right)
                && flank_red <= 6.0
                && red >= flank_red + 7.0
            {
                marks += 1;
                let (first, last) = &mut span[line];
                *first = (*first).min(pos);
                *last = (*last).max(pos);
            }
        }
        if marks >= 12 && span.iter().filter(|&&(a, b)| b.saturating_sub(a) >= 2 * radius).count() >= 3 {
            return true;
        }
    }
    false
}

/// Fingers on a straightened photo whose light has not been evened out yet (#842): the Pro Scan
/// master and the new scanner's other looks fill fingers before their look. [`find`]'s rules are
/// measured on a page whose light the Auto look evened out and whose paper it drew white, where
/// the earlier scanner searched (`page.rs`, #466). On the photo itself the paper is a dim grey
/// that is darker on one side, so the whole-finger and raggedness steps saw unlit paper as part
/// of the hand, and a thumb near the lens is brighter than that paper, so its skin failed the
/// luminance rule: 0.0.51 found no finger on any page. The Auto look cannot be borrowed either,
/// since it clips such a thumb to white. So the search runs on a working-size copy whose light is
/// evened out by a smooth fit to the paper, with the paper left at [`EVEN_PAPER`] grey so a
/// brighter thumb keeps its colour, and with skin allowed above the paper's luminance. What is
/// found is filled on the photo itself, with the photo's own paper.
pub fn remove_fingers_on_photo(page: &mut Rgb) -> FingerFill {
    remove_fingers_on_photo_with(page, true)
}

/// Scanner testing can turn just the printed-content check off. All the usual clean-fill
/// and print-restoration rules apply in both modes.
pub fn remove_fingers_on_photo_with(page: &mut Rgb, protect_print: bool) -> FingerFill {
    let clock = std::time::Instant::now();
    let ms = |clock: std::time::Instant| u32::try_from(clock.elapsed().as_millis()).unwrap_or(u32::MAX);
    let Some(work) = Work::new(page) else { return FingerFill { ms: ms(clock), ..FingerFill::default() } };
    let original_paper = paper(&work);
    let even = even_lit(&work, original_paper);
    let Some(mut found) = find_with(&even, None, PHOTO_SKIN_CEILING) else { return FingerFill { ms: ms(clock), ..FingerFill::default() } };
    let detected = found.fingers.len();
    if protect_print {
        // Red lettering near a photo edge can merge into a skin-coloured patch
        // when the lighting is evened out. Check the original colours, as for books.
        let paper_luma = luma(original_paper).max(1.0);
        found.fingers.retain(|r| {
            !r.fills_clean() || !(looks_printed(&work, r) || red_strokes(&work, r, paper_luma))
        });
    }
    let can_fill = found.fingers.iter().any(Region::fills_clean);
    let before = can_fill.then(|| page.data.clone());
    let filled = if can_fill { fill_fingers(page, &found) } else { 0 };
    if let (Some(before), true) = (before, filled > 0) {
        keep_print(page, &before, &work);
    }
    FingerFill {
        found: u32::try_from(detected).unwrap_or(u32::MAX),
        protected: u32::try_from(detected - found.fingers.len()).unwrap_or(u32::MAX),
        over_print: u32::try_from(found.fingers_over_print()).unwrap_or(u32::MAX),
        filled: u32::try_from(filled).unwrap_or(u32::MAX),
        ms: ms(clock),
    }
}

/// The lighting correction can turn a margin, a printed panel or even a cool photograph
/// into a skin candidate. Check the original working pixels before committing to the fill.
fn looks_printed(work: &Work, region: &Region) -> bool {
    let (w, h) = (work.w, work.h);
    let (mut left, mut top, mut right, mut bottom) = (w, h, 0, 0);
    let (mut warm, mut blue, mut detail, mut crimson, mut skin_tone) = (0, 0, 0, 0, 0);
    for &i in &region.pixels {
        let (x, y) = (i % w, i / w);
        left = left.min(x);
        top = top.min(y);
        right = right.max(x);
        bottom = bottom.max(y);
        let [r, g, b] = work.rgb[i];
        warm += usize::from(r > g + 8.0 && r > b + 10.0);
        blue += usize::from(b > r + 6.0);
        // A solid crimson graphic can touch the edge without isolated strokes.
        // A painted nail can also be red. Count the warmer skin around it.
        crimson += usize::from(r > g + 70.0 && g < 0.55 * r && b > g + 10.0);
        skin_tone += usize::from(r > g + 10.0 && g > b + 5.0);
        if x > 0 && y > 0 {
            let here = luma(work.rgb[i]);
            let change = (here - luma(work.rgb[i - 1])).abs() + (here - luma(work.rgb[i - w])).abs();
            detail += usize::from(change > 30.0);
        }
    }
    let n = region.pixels.len();
    if n == 0 {
        return true;
    }
    let (width, height) = (right + 1 - left, bottom + 1 - top);
    // A long strip, a band across at least half an edge in the outer quarter, or a
    // near-solid rectangle. Compare edge spans in page coordinates on narrow receipts.
    let band = (width * 2 >= w && (bottom < h / 4 || top * 4 >= 3 * h)) || (height * 2 >= h && (right < w / 4 || left * 4 >= 3 * w));
    let strip = width.max(height) > 5 * width.min(height);
    let rectangle = n * 100 >= 98 * width * height;
    // Strong local changes throughout the patch suggest printed detail, not a smooth
    // fingertip. A blue-dominated patch can be warm relative to a bluer background.
    let red_graphic = crimson * 2 >= n && skin_tone * 5 <= n;
    band || strip || rectangle || red_graphic || detail * 5 >= n || (warm * 10 < n && blue * 2 > n)
        || printed_strokes(work, region, width, height)
}

/// Sparse lettering can survive the texture check above. Look for strokes in either
/// polarity with similar flanks on opposite sides, all three samples inside this fill.
/// A crease or a few letters beside a fingertip should not veto the whole region.
fn printed_strokes(work: &Work, region: &Region, width: usize, height: usize) -> bool {
    const MIN_MARKS: usize = 12;
    let (w, h) = (work.w, work.h);
    let radius = (w.min(h) / 100).clamp(2, 7);
    let n = region.pixels.len();
    if n < MIN_MARKS || width.max(height) <= 3 * radius {
        return false;
    }

    // One bit per working pixel (at most 80,000 bytes at WORK_SIDE = 800).
    let mut mask = vec![0_u64; work.rgb.len().div_ceil(64)];
    for &i in &region.pixels {
        mask[i / 64] |= 1_u64 << (i % 64);
    }
    let inside = |i: usize| mask[i / 64] & (1_u64 << (i % 64)) != 0;
    let offsets = [radius, w * radius, (w - 1) * radius, (w + 1) * radius];
    let (mut left, mut top, mut right, mut bottom) = (w, h, 0, 0);
    let mut marks = 0;
    for &i in &region.pixels {
        let (x, y) = (i % w, i / w);
        if x < radius || y < radius || x + radius >= w || y + radius >= h {
            continue;
        }
        let mid = luma(work.rgb[i]);
        if offsets.iter().any(|&d| {
            if !inside(i - d) || !inside(i + d) {
                return false;
            }
            let (a, b) = (luma(work.rgb[i - d]), luma(work.rgb[i + d]));
            (a - b).abs() <= 38.0 && ((mid < 115.0 && mid + 42.0 < a.min(b)) || (mid > 155.0 && mid > a.max(b) + 42.0))
        }) {
            marks += 1;
            left = left.min(x);
            top = top.min(y);
            right = right.max(x);
            bottom = bottom.max(y);
        }
    }

    // Require 2.5% coverage and strokes spread over at least half of each axis.
    if marks < MIN_MARKS || marks * 40 < n {
        return false;
    }
    let (dx, dy) = (right - left, bottom - top);
    dx.max(dy) >= 3 * radius && 2 * dx >= width - 1 && 2 * dy >= height - 1
}

/// Print the fill covered but the finger did not (#1081): the region a finger is filled over
/// takes in the shade its hand casts, and a line of print in that shade went with it. Each pixel
/// the fill changed that was dark, neutral print on the photo (under [`INK_SHARE`] of the
/// brightest paper near it, Cb and Cr within [`PRINT_NEUTRAL`] of grey) is put back, unless its
/// dark run lies along the skin for [`SHADOW_ALONG`] of its length: that is the line the finger
/// casts.
/// Skin is never neutral, so the finger itself stays filled.
fn keep_print(page: &mut Rgb, before: &[u8], work: &Work) {
    let (pw, ph) = (page.width as usize, page.height as usize);
    if before.len() != page.data.len() || pw == 0 || ph == 0 {
        return;
    }
    let step = pw.max(ph).div_ceil(WORK_SIDE).max(1);
    let lumas: Vec<f32> = work.rgb.iter().map(|&c| luma(c)).collect();
    let near = lightest(&lumas, work.w, work.h, ((LOCAL_PAPER * work.w.min(work.h) as f32).round() as usize).max(1));
    // print the fill took: dark and grey on the original, and changed by the fill
    let mut print = vec![false; pw * ph];
    let mut skin = vec![false; pw * ph];
    for y in 0..ph {
        for x in 0..pw {
            let i = (y * pw + x) * 3;
            if page.data[i..i + 3] == before[i..i + 3] {
                continue;
            }
            let c = [f32::from(before[i]), f32::from(before[i + 1]), f32::from(before[i + 2])];
            let paper_here = near[(y / step).min(work.h - 1) * work.w + (x / step).min(work.w - 1)];
            let (cb, cr) = chroma(c);
            if cb.abs() < PRINT_NEUTRAL && cr.abs() < PRINT_NEUTRAL {
                print[y * pw + x] = luma(c) < INK_SHARE * paper_here;
            } else {
                skin[y * pw + x] = cr >= PRINT_NEUTRAL;
            }
        }
    }
    // the dark line a finger casts runs along its skin; print meets the skin at a few points at
    // most: drop every dark run that touches the skin along much of its length
    let mut seen = vec![false; pw * ph];
    for start in 0..pw * ph {
        if !print[start] || seen[start] {
            continue;
        }
        seen[start] = true;
        let mut run = vec![start];
        let mut k = 0;
        let (mut x0, mut x1, mut y0, mut y1) = (pw, 0, ph, 0);
        let mut along = 0usize;
        while k < run.len() {
            let p = run[k];
            k += 1;
            let (x, y) = (p % pw, p / pw);
            (x0, x1, y0, y1) = (x0.min(x), x1.max(x), y0.min(y), y1.max(y));
            along += usize::from(touches(&skin, p, pw, ph));
            for (dx, dy) in [(-1i64, 0i64), (1, 0), (0, -1), (0, 1)] {
                let (nx, ny) = (x as i64 + dx, y as i64 + dy);
                if nx < 0 || ny < 0 || nx >= pw as i64 || ny >= ph as i64 {
                    continue;
                }
                let q = ny as usize * pw + nx as usize;
                if print[q] && !seen[q] {
                    seen[q] = true;
                    run.push(q);
                }
            }
        }
        if along as f32 >= SHADOW_ALONG * (x1 - x0 + 1).max(y1 - y0 + 1) as f32 {
            for p in run {
                print[p] = false;
            }
        }
    }
    for p in (0..pw * ph).filter(|&p| print[p]) {
        page.data[p * 3..p * 3 + 3].copy_from_slice(&before[p * 3..p * 3 + 3]);
    }
}

/// Whether any of the eight pixels around `p` is set in `mask`.
fn touches(mask: &[bool], p: usize, w: usize, h: usize) -> bool {
    let (x, y) = (p % w, p / w);
    (y.saturating_sub(1)..(y + 2).min(h)).any(|ny| (x.saturating_sub(1)..(x + 2).min(w)).any(|nx| mask[ny * w + nx]))
}

/// Share of its length a dark run must lie along the skin to be taken for the finger's own
/// shadow by [`keep_print`] rather than print.
const SHADOW_ALONG: f32 = 0.6;

/// How far from grey print may be in Cb and Cr and still be put back by [`keep_print`].
const PRINT_NEUTRAL: f32 = 10.0;

/// The paper's grey on the evened-out copy: low enough that a thumb half again as bright as the
/// paper keeps its colour below 255.
const EVEN_PAPER: f32 = 150.0;

/// The working copy with its light divided out: a quadratic surface fitted to the paper's
/// luminance (pixels near the paper's colour and not much darker than the surface, so print,
/// shadow and skin do not pull it), each pixel scaled so the paper comes out at [`EVEN_PAPER`].
/// One scale per pixel for all three channels, so colours keep their hue.
fn even_lit(work: &Work, paper: [f32; 3]) -> Rgb {
    let (w, h) = (work.w, work.h);
    let (pb, pr) = chroma(paper);
    let neutral: Vec<bool> = work.rgb.iter().map(|&c| {
        let (cb, cr) = chroma(c);
        (cr - pr).abs() < 8.0 && (cb - pb).abs() < 10.0
    }).collect();
    let terms = |x: usize, y: usize| {
        let (u, v) = (x as f64 / w.max(2) as f64 - 0.5, y as f64 / h.max(2) as f64 - 0.5);
        [1.0, u, v, u * u, u * v, v * v]
    };
    let step = (w.max(h) / 200).max(1);
    let mut coef: Option<[f64; 6]> = None;
    for _ in 0..4 {
        let mut ata = [[0f64; 6]; 6];
        let mut atb = [0f64; 6];
        let mut n = 0usize;
        for y in (0..h).step_by(step) {
            for x in (0..w).step_by(step) {
                let i = y * w + x;
                if !neutral[i] {
                    continue;
                }
                let l = f64::from(luma(work.rgb[i]));
                let t = terms(x, y);
                if let Some(c) = coef {
                    let fit: f64 = c.iter().zip(&t).map(|(a, b)| a * b).sum();
                    if l < 0.85 * fit {
                        continue;
                    }
                }
                for r in 0..6 {
                    atb[r] += t[r] * l;
                    for k in 0..6 {
                        ata[r][k] += t[r] * t[k];
                    }
                }
                n += 1;
            }
        }
        if n < 50 {
            break;
        }
        match solve6(ata, atb) {
            Some(c) => coef = Some(c),
            None => break,
        }
    }
    let flat = f64::from(luma(paper).max(1.0));
    let lit = |x: usize, y: usize| coef.map_or(flat, |c| c.iter().zip(&terms(x, y)).map(|(a, b)| a * b).sum::<f64>()).max(8.0);
    let tint = paper_tint(work, paper, &lit, &terms);
    let mut data = Vec::with_capacity(w * h * 3);
    for y in 0..h {
        for x in 0..w {
            let k = f64::from(EVEN_PAPER) / lit(x, y);
            let [r, g, b] = work.rgb[y * w + x];
            // the paper's own tint here taken off, so the skin test reads every part of the page
            // against the paper beside it (luminance unchanged)
            let (db, dr) = tint.map_or((0.0, 0.0), |(cb, cr)| {
                let t = terms(x, y);
                let at = |c: &[f64; 6]| c.iter().zip(&t).map(|(a, b)| a * b).sum::<f64>();
                (at(&cb) - f64::from(chroma(paper).0), at(&cr) - f64::from(chroma(paper).1))
            });
            let (r, b) = (f64::from(r) - dr / 0.713, f64::from(b) - db / 0.564);
            let g = f64::from(g) + (0.299 * dr / 0.713 + 0.114 * db / 0.564) / 0.587;
            for v in [r, g, b] {
                data.push((v * k).round().clamp(0.0, 255.0) as u8);
            }
        }
    }
    Rgb { width: w as u32, height: h as u32, data }
}

/// How far a part of the paper's colour may lean from the page's paper and still be fitted as
/// paper: sunlight off sand or a warm lamp on one side gives it about 11 (#1066), a thumb 28.
const TINT_REACH: f32 = 18.0;
/// After the first fit, a pixel this far from it is something on the paper, not the paper.
const TINT_KEEP: f64 = 6.0;

/// The paper's tint across the page (#1066): quadratic surfaces of Cb and Cr fitted to the pixels
/// as bright as the paper there (`lit`) and within [`TINT_REACH`] of the page's paper colour,
/// refitted twice without what lies more than [`TINT_KEEP`] off. A sheet lit by sun bounced off
/// sand is warm along one edge; against the whole page's paper that warm paper passed for skin and
/// joined a thumb into one region too wide to be a finger, so the thumb stayed.
fn paper_tint(
    work: &Work,
    paper: [f32; 3],
    lit: &dyn Fn(usize, usize) -> f64,
    terms: &dyn Fn(usize, usize) -> [f64; 6],
) -> Option<([f64; 6], [f64; 6])> {
    let (w, h) = (work.w, work.h);
    let (pb, pr) = chroma(paper);
    let step = (w.max(h) / 200).max(1);
    let mut fit: Option<([f64; 6], [f64; 6])> = None;
    for _ in 0..3 {
        let mut ata = [[0f64; 6]; 6];
        let (mut atb, mut atr) = ([0f64; 6], [0f64; 6]);
        let mut n = 0usize;
        for y in (0..h).step_by(step) {
            for x in (0..w).step_by(step) {
                let c = work.rgb[y * w + x];
                if f64::from(luma(c)) < 0.85 * lit(x, y) {
                    continue;
                }
                let (cb, cr) = chroma(c);
                if (cb - pb).abs() > TINT_REACH || (cr - pr).abs() > TINT_REACH {
                    continue;
                }
                let t = terms(x, y);
                if let Some((fb, fr)) = fit {
                    let at = |f: &[f64; 6]| f.iter().zip(&t).map(|(a, b)| a * b).sum::<f64>();
                    if (f64::from(cb) - at(&fb)).abs() > TINT_KEEP || (f64::from(cr) - at(&fr)).abs() > TINT_KEEP {
                        continue;
                    }
                }
                for r in 0..6 {
                    atb[r] += t[r] * f64::from(cb);
                    atr[r] += t[r] * f64::from(cr);
                    for k in 0..6 {
                        ata[r][k] += t[r] * t[k];
                    }
                }
                n += 1;
            }
        }
        if n < 50 {
            break;
        }
        fit = Some((solve6(ata, atb)?, solve6(ata, atr)?));
    }
    fit
}

/// Gaussian elimination with partial pivoting for the 6×6 normal equations of [`even_lit`].
fn solve6(mut a: [[f64; 6]; 6], mut b: [f64; 6]) -> Option<[f64; 6]> {
    for col in 0..6 {
        let pivot = (col..6).max_by(|&i, &j| a[i][col].abs().total_cmp(&a[j][col].abs()))?;
        if a[pivot][col].abs() < 1e-9 {
            return None;
        }
        a.swap(col, pivot);
        b.swap(col, pivot);
        for row in col + 1..6 {
            let f = a[row][col] / a[col][col];
            for k in col..6 {
                a[row][k] -= f * a[col][k];
            }
            b[row] -= f * b[col];
        }
    }
    let mut x = [0f64; 6];
    for row in (0..6).rev() {
        let s: f64 = (row + 1..6).map(|k| a[row][k] * x[k]).sum();
        x[row] = (b[row] - s) / a[row][row];
    }
    Some(x)
}

/// The Pro Scan optional cleanup is more conservative at page corners: candidates must enter
/// through exactly one page edge. A connected color patch at a corner can be a folded sheet or
/// colored desk accidentally retained by crop; leaving it is safer than erasing page content.
pub fn remove_fingers_pro_scan(page: &mut Rgb) -> FingerFill {
    remove_fingers_where(page, true, |region, found, work, paper_luma| {
        work.is_some_and(|w| pro_scan_candidate_work(region, found, w, paper_luma))
    })
}

/// Candidate regions that pass Pro Scan's optional-correction safety gate.
pub fn pro_scan_candidates(page: &Rgb, found: &Defects) -> Vec<Region> {
    let Some(work) = Work::new(page) else { return Vec::new() };
    let paper_luma = luma(paper(&work)).max(1.0);
    found.fingers.iter().filter(|r| pro_scan_candidate_work(r, found, &work, paper_luma)).cloned().collect()
}

/// Require a single edge attachment and a warm color less yellow than the measured highlighter
/// false positive (mean G−B 51); the target finger proxy measured 30 and the field finger 8.
/// This narrows optional cleanup to likely skin while leaving corner color patches and markers.
fn pro_scan_candidate_work(region: &Region, found: &Defects, work: &Work, paper_luma: f32) -> bool {
    let (w, h) = (found.work_width, found.work_height);
    if w == 0 || h == 0 || region.pixels.is_empty() || (work.w, work.h) != (w, h) { return false; }
    let (mut left, mut top, mut right, mut bottom) = (w, h, 0, 0);
    for &i in &region.pixels {
        let (x, y) = (i % w, i / w);
        left = left.min(x);
        right = right.max(x);
        top = top.min(y);
        bottom = bottom.max(y);
    }
    let (across, down) = (right - left + 1, bottom - top + 1);
    // Use the size of the entire erase mask. A coloured page border can have
    // a short contact at the crop edge and spread sideways across printed matter.
    let (along_edge, into_page) = match (left == 0, right + 1 == w, top == 0, bottom + 1 == h) {
        (true, false, false, false) | (false, true, false, false) => (down, across),
        (false, false, true, false) | (false, false, false, true) => (across, down),
        _ => return false,
    };
    if (into_page as f32) < FINGER_DEPTH * along_edge as f32 { return false; }
    let green_blue: f32 = region.pixels.iter().map(|&i| work.rgb[i][1] - work.rgb[i][2]).sum::<f32>() / region.pixels.len().max(1) as f32;
    if green_blue > 45.0 || visible_print_in_mask(region, work, paper_luma) { return false; }
    true
}

/// Do not erase legible print that remains visible within a candidate. A translucent fold or
/// tinted overlap can look like skin while text is still readable underneath; that is content,
/// not a removable finger. The threshold is measured on the same even-lit working copy as `find`.
fn visible_print_in_mask(region: &Region, work: &Work, paper_luma: f32) -> bool {
    if region.pixels.is_empty() { return false; }
    let threshold = INK_SHARE * paper_luma;
    let mut ink_pixels = 0usize;
    let mut rows = vec![(0usize, work.w, 0usize); work.h];
    for &i in &region.pixels {
        if luma(work.rgb[i]) < threshold {
            ink_pixels += 1;
            let x = i % work.w;
            let row = &mut rows[i / work.w];
            row.0 += 1;
            row.1 = row.1.min(x);
            row.2 = row.2.max(x);
        }
    }
    let ink_share = ink_pixels as f32 / region.pixels.len() as f32;
    let text_span = ((work.w.min(work.h) as f32 * 0.025).ceil() as usize).max(8);
    let printed_rows = rows.iter().filter(|&&(count, left, right)| count >= 2 && right.saturating_sub(left) >= text_span).count();
    ink_share >= 0.08 || printed_rows >= 5
}

fn remove_fingers_where(
    page: &mut Rgb,
    needs_work: bool,
    mut allowed: impl FnMut(&Region, &Defects, Option<&Work>, f32) -> bool,
) -> FingerFill {
    let clock = std::time::Instant::now();
    let ms = |clock: std::time::Instant| u32::try_from(clock.elapsed().as_millis()).unwrap_or(u32::MAX);
    let Some(found) = find(page, None) else { return FingerFill { ms: ms(clock), ..FingerFill::default() } };
    let work = (needs_work && !found.fingers.is_empty()).then(|| Work::new(page)).flatten();
    let paper_luma = work.as_ref().filter(|_| !found.fingers.is_empty()).map(|w| luma(paper(w)).max(1.0)).unwrap_or(1.0);
    let eligible: Vec<Region> = found.fingers.iter().filter(|r| allowed(r, &found, work.as_ref(), paper_luma)).cloned().collect();
    let filtered = Defects { work_width: found.work_width, work_height: found.work_height, fingers: eligible, glare: Vec::new(), stains: Vec::new() };
    let filled = if filtered.fingers.is_empty() { 0 } else { fill_fingers(page, &filtered) };
    FingerFill {
        found: u32::try_from(found.fingers.len()).unwrap_or(u32::MAX),
        protected: 0,
        over_print: u32::try_from(found.fingers_over_print()).unwrap_or(u32::MAX),
        filled: u32::try_from(filled).unwrap_or(u32::MAX),
        ms: ms(clock),
    }
}

#[cfg(test)]
mod print_guard_tests {
    use super::{Region, Work, looks_printed};

    fn patch(width: usize, height: usize) -> Region {
        // Taper the right end so the bounding rectangle alone does not decide these cases.
        let pixels = (0..height).flat_map(|y| (0..width - y / 3).map(move |x| y * 100 + x)).collect();
        Region { pixels, area: 0.0, covers_ink: false, ragged: 0.0 }
    }

    #[test]
    fn sparse_light_and_dark_strokes_must_span_both_axes() {
        let tip = patch(25, 20);
        let wide = [3, 7, 11, 15];
        let narrow = [4, 7, 10, 13];
        for ink in [60.0, 224.0] {
            // All grids have 16 isolated marks with both flanks inside the region.
            // A span of 12 pixels covers half of either axis. A span of 9 falls short.
            for (xs, ys, expected) in [(wide, wide, true), (wide, narrow, false), (narrow, wide, false), (narrow, narrow, false)] {
                let mut work = Work { w: 100, h: 100, rgb: vec![[192.0, 144.0, 110.0]; 10_000] };
                for y in ys {
                    for x in xs {
                        work.rgb[y * 100 + x] = [ink; 3];
                    }
                }
                assert_eq!(looks_printed(&work, &tip), expected, "ink={ink}, xs={xs:?}, ys={ys:?}");
            }
        }
    }

    #[test]
    fn strokes_must_have_both_flanks_in_the_fill() {
        let mut work = Work { w: 100, h: 100, rgb: vec![[192.0, 144.0, 110.0]; 10_000] };
        let mut tip = patch(25, 20);
        for p in &mut tip.pixels {
            *p += 1010;
        }
        // The two edges contrast with the page, but neither is an interior stroke.
        for y in 10..30 {
            work.rgb[y * 100 + 10] = [60.0; 3];
            work.rgb[y * 100 + 34 - (y - 10) / 3] = [60.0; 3];
        }
        assert!(!super::printed_strokes(&work, &tip, 25, 20));
    }

    #[test]
    fn bands_along_either_edge_and_printed_texture_are_left_alone() {
        let mut work = Work { w: 100, h: 100, rgb: vec![[192.0, 144.0, 110.0]; 10_000] };
        let mut band = patch(60, 20);
        assert!(looks_printed(&work, &band));
        for p in &mut band.pixels {
            *p = (*p % 100) * 100 + *p / 100;
        }
        assert!(looks_printed(&work, &band));
        let tip = patch(25, 20);
        assert!(!looks_printed(&work, &tip));
        work.rgb.fill([88.0, 103.0, 141.0]);
        assert!(looks_printed(&work, &tip));
        for pair in work.rgb.chunks_exact_mut(2) {
            pair[0] = [192.0, 144.0, 110.0];
            pair[1] = [100.0, 75.0, 60.0];
        }
        assert!(looks_printed(&work, &tip));
    }
}

#[cfg(test)]
mod red_ink_tests {
    use super::*;

    fn page(across: bool, solid: bool, second: bool) -> Rgb {
        let mut data = vec![208; 400 * 400 * 3];
        for y in 0..62 {
            for x in 0..400 {
                let ink = (132..136).contains(&x) || (144..148).contains(&x);
                let finger = (solid && (132..148).contains(&x)) || (second && (255..289).contains(&x));
                let i = if across { x * 400 + y } else { y * 400 + x };
                if finger || ink {
                    data[i * 3..i * 3 + 3].copy_from_slice(if finger { &[190, 135, 113] } else { &[183, 117, 127] });
                }
            }
        }
        Rgb { width: 400, height: 400, data }
    }

    #[test]
    fn paired_red_marks_survive_at_either_edge_only_with_protection() {
        for across in [false, true] {
            let original = page(across, false, false);
            let mut before = original.clone();
            let mut off = original.clone();
            let mut on = original.clone();
            assert_eq!(remove_fingers(&mut before).filled, 1);
            assert_ne!(before.data, original.data);
            assert_eq!(remove_book_fingers(&mut off, false).filled, 1);
            assert_eq!(off.data, before.data);
            let result = remove_book_fingers(&mut on, true);
            assert_eq!((result.found, result.filled, result.protected), (1, 0, 1));
            assert_eq!(on.data, original.data);
        }
    }

    #[test]
    fn solid_finger_is_still_filled_and_separate_print_can_survive() {
        let mut solid = page(false, true, false);
        let mut before = solid.clone();
        assert_eq!(remove_fingers(&mut before).filled, 1);
        let result = remove_book_fingers(&mut solid, true);
        assert_eq!((result.filled, result.protected), (1, 0));
        assert_eq!(solid.data, before.data);
        let mut mixed = page(false, false, true);
        let result = remove_book_fingers(&mut mixed, true);
        assert_eq!((result.found, result.filled, result.protected), (2, 1, 1));
        assert_eq!(&mixed.data[132 * 3..133 * 3], &[183, 117, 127]);
        assert_ne!(&mixed.data[270 * 3..271 * 3], &[190, 135, 113]);
    }

    #[test]
    fn photo_keeps_two_red_strokes_but_fills_a_separate_finger() {
        for across in [false, true] {
            let mut page = Rgb { width: 400, height: 400, data: vec![208; 400 * 400 * 3] };
            let offset = |x: usize, y: usize| if across { (x * 400 + y) * 3 } else { (y * 400 + x) * 3 };
            for y in 0..62 {
                for x in 0..400 {
                    let i = offset(x, y);
                    if (132..136).contains(&x) || (y < 45 && (144..148).contains(&x)) {
                        page.data[i..i + 3].copy_from_slice(&[183, 117, 127]);
                    } else if (255..292 - y / 4).contains(&x) {
                        page.data[i..i + 3].copy_from_slice(&[190, 135, 113]);
                    }
                }
            }
            let mut off = page.clone();
            let before = remove_fingers_on_photo_with(&mut off, false);
            assert_eq!((before.found, before.filled, before.protected), (2, 2, 0));
            let mut on = page.clone();
            let result = remove_fingers_on_photo(&mut on);
            assert_eq!((result.found, result.filled, result.protected), (2, 1, 1));
            for (x, y) in [(133, 20), (145, 20)] {
                let i = offset(x, y);
                assert_ne!(&off.data[i..i + 3], &page.data[i..i + 3]);
                assert_eq!(&on.data[i..i + 3], &page.data[i..i + 3]);
            }
            let i = offset(270, 20);
            assert_ne!(&on.data[i..i + 3], &page.data[i..i + 3]);
            assert_eq!(&on.data[i..i + 3], &off.data[i..i + 3]);
        }
    }

    #[test]
    fn solid_crimson_graphic_survives_without_protecting_a_separate_finger() {
        let mut page = Rgb { width: 400, height: 400, data: vec![208; 400 * 400 * 3] };
        // Neither tapered region has the paired marks of lettering.
        for y in 0..62 {
            for x in 0..37 - y / 4 {
                let i = (y * 400 + x + 80) * 3;
                page.data[i..i + 3].copy_from_slice(&[150, 40, 55]);
                let j = (y * 400 + x + 255) * 3;
                page.data[j..j + 3].copy_from_slice(&[190, 135, 113]);
            }
        }
        let mut off = page.clone();
        let unguarded = remove_fingers_on_photo_with(&mut off, false);
        assert_eq!((unguarded.found, unguarded.filled, unguarded.protected), (2, 2, 0));
        let mut on = page.clone();
        let result = remove_fingers_on_photo_with(&mut on, true);
        assert_eq!((result.found, result.filled, result.protected), (2, 1, 1));
        let ink = (20 * 400 + 95) * 3;
        let thumb = (20 * 400 + 270) * 3;
        assert_ne!(&off.data[ink..ink + 3], &page.data[ink..ink + 3]);
        assert_eq!(&on.data[ink..ink + 3], &page.data[ink..ink + 3]);
        assert_ne!(&on.data[thumb..thumb + 3], &page.data[thumb..thumb + 3]);
        assert_eq!(&on.data[thumb..thumb + 3], &off.data[thumb..thumb + 3]);
    }

    #[test]
    fn a_crimson_nail_surrounded_by_skin_is_still_removed() {
        let mut page = Rgb { width: 400, height: 400, data: vec![208; 400 * 400 * 3] };
        for y in 0..120 {
            for x in 0..74 - y / 5 {
                let nail = (10..110).contains(&y) && (10..50).contains(&x);
                let i = (y * 400 + x + 80) * 3;
                page.data[i..i + 3].copy_from_slice(if nail { &[150, 40, 55] } else { &[190, 135, 113] });
            }
        }
        let mut off = page.clone();
        assert_eq!(remove_fingers_on_photo_with(&mut off, false).filled, 1);
        let result = remove_fingers_on_photo(&mut page);
        assert_eq!((result.found, result.filled, result.protected), (1, 1, 0));
        assert!(page.data == off.data);
        let i = (40 * 400 + 106) * 3;
        assert_ne!(&page.data[i..i + 3], &[150, 40, 55]);
    }
}
