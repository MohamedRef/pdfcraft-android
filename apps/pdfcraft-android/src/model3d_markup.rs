//! Markup (PMI) of 3D models (#1177): the dimensions, notes, tolerance frames and leaders a
//! CAD export stores beside the geometry, read by `craft-prc` and drawn by the app over the
//! model.
//!
//! The markups are kept in world space; each frame they are projected with the viewer's camera
//! into lines, filled triangles and labels in screen pixels, which the app draws on a canvas
//! over the OpenGL picture. Block modes follow what Adobe Acrobat shows: frame-draw blocks are
//! in pixels about the projected origin, face-view text turns to the viewer, fixed-size text
//! keeps its size on the screen. Line stipples fit about 29 repeats of the pattern to each
//! segment, as Acrobat does for Datalogics' `mkpstip` files.

use craft_prc::{MarkupMode, MarkupPlacement, MarkupShape, Matrix, PrcFile, Tessellation};
use pdfcraft_prc_render::{Camera, Projection};

/// Repeats of a stipple's pattern Acrobat fits to each segment, whatever its length.
const STIPPLE_REPEATS: f64 = 29.0;
/// Ceiling on markup points kept for one model, so a hostile file cannot fill memory.
const MAX_MARKUP_POINTS: usize = 1 << 21;
/// Line width in dp when the markup sets none.
const DEFAULT_LINE_DP: f32 = 1.5;

/// One markup as the app lists it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dMarkup {
    /// Its name, or its kind (`Dimension`, `Note`, …) and number when it has none.
    pub name: String,
    pub shown: bool,
}

/// A line of text to draw over the model.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Model3dLabel {
    pub text: String,
    /// Where its baseline starts, pixels from the top-left.
    pub x: f32,
    pub y: f32,
    /// Text height in pixels.
    pub size: f32,
    /// Clockwise turn of the baseline in degrees.
    pub angle: f32,
    /// ARGB.
    pub colour: u32,
}

/// One frame of markup in screen pixels, top-left origin.
#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct Model3dMarkupFrame {
    /// Segments, four numbers each: x0, y0, x1, y1. A dot is a segment of no length.
    pub lines: Vec<f32>,
    /// Per segment, ARGB.
    pub line_colours: Vec<u32>,
    /// Per segment, its width in pixels.
    pub line_widths: Vec<f32>,
    /// Filled triangles, six numbers each: three corners' x and y.
    pub fills: Vec<f32>,
    /// Per triangle, ARGB.
    pub fill_colours: Vec<u32>,
    pub labels: Vec<Model3dLabel>,
}

/// A model's markups and which of them are shown.
#[derive(Debug, Default)]
pub(crate) struct Markups {
    pub(crate) items: Vec<MarkupItem>,
    pub(crate) shown: std::sync::Mutex<Vec<bool>>,
    initial: Vec<bool>,
    /// Markups left out because their drawing does not read.
    pub(crate) skipped: usize,
}

impl Markups {
    pub(crate) fn of(prc: &PrcFile) -> Self {
        let (items, skipped) = markup_items(prc);
        let initial = vec![true; items.len()];
        Markups { shown: std::sync::Mutex::new(initial.clone()), initial, items, skipped }
    }

    fn visibility(&self, view: &pdfcraft_engine::model3d::View3d) -> Vec<bool> {
        if self.items.is_empty() {
            return Vec::new();
        }
        let mut switches = std::collections::HashMap::new();
        for entry in &view.nodes {
            let Some(visible) = entry.visible else { continue };
            let Some(r) = crate::model3d::PrcNodeRef::parse(&entry.name) else { continue };
            if r.kind == 502 {
                switches.insert((r.structure, r.uid), visible);
            }
        }
        self.items.iter().map(|item| switches.get(&item.id).copied().unwrap_or(true)).collect()
    }

    pub(crate) fn set_initial_view(&mut self, view: &pdfcraft_engine::model3d::View3d) {
        self.initial = self.visibility(view);
        self.reset();
    }

    pub(crate) fn reset(&self) {
        self.shown.lock().unwrap_or_else(std::sync::PoisonError::into_inner).clone_from(&self.initial);
    }

    pub(crate) fn show_view(&self, view: &pdfcraft_engine::model3d::View3d) {
        let shown = self.visibility(view);
        *self.shown.lock().unwrap_or_else(std::sync::PoisonError::into_inner) = shown;
    }
}

/// A markup ready to project: its pieces in world space.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct MarkupItem {
    id: (craft_prc::UniqueId, u32),
    pub(crate) name: String,
    /// The parts-list node (a product occurrence) it is drawn under.
    pub(crate) node: usize,
    pub(crate) pieces: Vec<Piece>,
}

/// One drawable piece of a markup, in world space.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Piece {
    pub(crate) shape: Shape,
    pub(crate) colour: [u8; 4],
    /// The file's line width, when it sets one.
    pub(crate) width: Option<f64>,
    /// Dash and gap proportions; empty for solid.
    pub(crate) dashes: Vec<f64>,
    pub(crate) mode: MarkupMode,
    /// The block's origin, world space.
    pub(crate) anchor: [f64; 3],
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Shape {
    /// World points; in a frame-draw block, pixel offsets (x right, y up) from the anchor.
    Line(Vec<[f64; 3]>),
    Fill(Vec<[f64; 3]>),
    Points(Vec<[f64; 3]>),
    Text {
        text: String,
        height: f64,
        /// World point; in a frame-draw block a pixel offset from the anchor.
        at: [f64; 3],
        /// World direction of the baseline (model-mode text only).
        x_axis: [f64; 3],
        scale: f64,
    },
}

/// The markups of `prc` a viewer draws, in world space. A markup whose drawing does not read is
/// left out (`skipped` counts them), so one bad markup does not lose the model.
pub(crate) fn markup_items(prc: &PrcFile) -> (Vec<MarkupItem>, usize) {
    let Ok(placed) = prc.markups() else { return (Vec::new(), 0) };
    let mut decoded: Vec<Option<Vec<Tessellation>>> = vec![None; prc.file_structures.len()];
    let (mut items, mut skipped, mut points) = (Vec::new(), 0usize, 0usize);
    for (n, m) in placed.iter().enumerate() {
        let Some(slot) = decoded.get_mut(m.file_structure) else { continue };
        if slot.is_none() {
            *slot = Some(prc.file_structures.get(m.file_structure).and_then(|fs| fs.tessellations().ok()).unwrap_or_default());
        }
        let tess = slot.as_deref().unwrap_or_default();
        let Some(fs) = prc.file_structures.get(m.file_structure) else { continue };
        match item_of(m, fs.id, tess, n) {
            Some(item) => {
                points = points.saturating_add(item.pieces.iter().map(Piece::points).sum());
                if points > MAX_MARKUP_POINTS {
                    break;
                }
                items.push(item);
            }
            None => skipped += 1,
        }
    }
    (items, skipped)
}

fn item_of(m: &MarkupPlacement, structure: craft_prc::UniqueId, tess: &[Tessellation], n: usize) -> Option<MarkupItem> {
    let own = m.colour.map(rgba).unwrap_or([0, 0, 0, 255]);
    let mut pieces = Vec::new();
    for &t in &m.tessellations {
        let Some(Tessellation::Markup(mk)) = tess.get(t) else { return None };
        if mk.hidden() {
            continue;
        }
        for p in mk.primitives().ok()? {
            let colour = p.colour.and_then(|c| m.colour_at(c)).map(rgba).unwrap_or(own);
            let dashes = p.stipple.and_then(|s| m.dashes(s)).unwrap_or_default();
            let anchor = m.matrix.transform_point(p.anchor);
            let frame = p.mode == MarkupMode::FrameDraw;
            let world =
                |v: &[[f64; 3]]| -> Vec<[f64; 3]> { if frame { v.to_vec() } else { v.iter().map(|q| m.matrix.transform_point(*q)).collect() } };
            let shape = match &p.shape {
                MarkupShape::Line(v) => Shape::Line(world(v)),
                MarkupShape::Fill(v) => Shape::Fill(world(v)),
                MarkupShape::Points(v) => Shape::Points(world(v)),
                MarkupShape::Text { text, height, at, x_axis, scale, .. } => Shape::Text {
                    text: text.clone(),
                    height: *height,
                    at: if frame { *at } else { m.matrix.transform_point(*at) },
                    x_axis: direction(&m.matrix, *x_axis),
                    scale: *scale,
                },
                _ => continue,
            };
            pieces.push(Piece { shape, colour, width: p.line_width, dashes, mode: p.mode, anchor });
        }
    }
    let name = m.name.clone().unwrap_or_else(|| format!("{} {}", kind_name(m.kind), n + 1));
    Some(MarkupItem { id: (structure, m.uid), name, node: m.node, pieces })
}

impl Piece {
    fn points(&self) -> usize {
        match &self.shape {
            Shape::Line(v) | Shape::Fill(v) | Shape::Points(v) => v.len(),
            Shape::Text { .. } => 1,
        }
    }
}

/// The markup type's name [ISO 14739-1, markup types].
fn kind_name(kind: u32) -> &'static str {
    match kind {
        1 => "Text",
        2 => "Dimension",
        3 => "Arrow",
        4 => "Balloon",
        5 => "Circle centre",
        6 => "Coordinate",
        7 => "Datum",
        8 => "Fastener",
        9 => "Tolerance",
        10 => "Locator",
        11 => "Measurement point",
        12 => "Roughness",
        13 => "Welding",
        14 => "Table",
        _ => "Markup",
    }
}

fn rgba(c: craft_prc::Rgba) -> [u8; 4] {
    [c.r, c.g, c.b, c.a].map(|v| (v.clamp(0.0, 1.0) * 255.0).round() as u8)
}

fn argb(c: [u8; 4]) -> u32 {
    u32::from(c[3]) << 24 | u32::from(c[0]) << 16 | u32::from(c[1]) << 8 | u32::from(c[2])
}

/// `v` turned (not moved) by `m`.
fn direction(m: &Matrix, v: [f64; 3]) -> [f64; 3] {
    let o = m.transform_point([0.0; 3]);
    let p = m.transform_point(v);
    [p[0] - o[0], p[1] - o[1], p[2] - o[2]]
}

/// The camera's view of a `width` by `height` picture.
pub(crate) struct Screen {
    eye: [f64; 3],
    right: [f64; 3],
    up: [f64; 3],
    forward: [f64; 3],
    /// Pixels per model unit at distance 1 (perspective), or everywhere (orthographic).
    scale: f64,
    perspective: bool,
    w: f64,
    h: f64,
    near: f64,
}

impl Screen {
    pub(crate) fn new(camera: &Camera, width: u32, height: u32) -> Option<Self> {
        let (w, h) = (f64::from(width.max(1)), f64::from(height.max(1)));
        let forward = unit(sub(camera.target, camera.eye))?;
        let right = unit(cross(forward, camera.up))?;
        let up = cross(right, forward);
        let (scale, perspective) = match camera.projection {
            Projection::Perspective { fov_y } => (h / 2.0 / (fov_y.clamp(0.01, 179.0).to_radians() / 2.0).tan(), true),
            Projection::Orthographic { height } => (h / height.max(1e-12), false),
        };
        let distance = dot(sub(camera.target, camera.eye), forward);
        let near = if perspective { (distance / 10_000.0).max(1e-9) } else { f64::NEG_INFINITY };
        Some(Screen { eye: camera.eye, right, up, forward, scale, perspective, w, h, near })
    }

    /// Camera-space x, y and depth.
    fn view(&self, p: [f64; 3]) -> [f64; 3] {
        let d = sub(p, self.eye);
        [dot(d, self.right), dot(d, self.up), dot(d, self.forward)]
    }

    /// Pixels per model unit at depth `z`.
    fn ppu(&self, z: f64) -> f64 {
        if self.perspective { self.scale / z } else { self.scale }
    }

    /// A camera-space point on the screen, when it is in front of the camera.
    fn pixel(&self, v: [f64; 3]) -> Option<[f64; 2]> {
        if v[2] <= self.near {
            return None;
        }
        let k = self.ppu(v[2]);
        Some([self.w / 2.0 + v[0] * k, self.h / 2.0 - v[1] * k])
    }

    pub(crate) fn project(&self, p: [f64; 3]) -> Option<[f64; 2]> {
        self.pixel(self.view(p))
    }

    /// The segment `a`-`b` on the screen, cut where it passes behind the camera.
    fn segment(&self, a: [f64; 3], b: [f64; 3]) -> Option<([f64; 2], [f64; 2])> {
        let (mut va, mut vb) = (self.view(a), self.view(b));
        if va[2] <= self.near && vb[2] <= self.near {
            return None;
        }
        let cut = |from: [f64; 3], to: [f64; 3]| {
            let t = (self.near * 1.0001 - from[2]) / (to[2] - from[2]);
            [0, 1, 2].map(|i| from[i] + (to[i] - from[i]) * t)
        };
        if va[2] <= self.near {
            va = cut(va, vb);
        } else if vb[2] <= self.near {
            vb = cut(vb, va);
        }
        Some((self.pixel(va)?, self.pixel(vb)?))
    }
}

/// Projects `items` (those `shown` says, or all when it is shorter) into one frame.
pub(crate) fn frame(items: &[MarkupItem], shown: &dyn Fn(usize) -> bool, screen: &Screen, density: f32) -> Model3dMarkupFrame {
    let density = f64::from(if density.is_finite() && density > 0.0 { density } else { 1.0 });
    let mut out = Model3dMarkupFrame::default();
    for (i, item) in items.iter().enumerate() {
        if !shown(i) {
            continue;
        }
        for piece in &item.pieces {
            draw(piece, screen, density, &mut out);
        }
    }
    out
}

fn draw(p: &Piece, s: &Screen, density: f64, out: &mut Model3dMarkupFrame) {
    let colour = argb(p.colour);
    let width = (p.width.unwrap_or(1.0).clamp(0.5, 10.0) * f64::from(DEFAULT_LINE_DP) * density) as f32;
    let frame = p.mode == MarkupMode::FrameDraw;
    // a frame-draw point: a pixel offset (y up) from where the anchor falls
    let origin = if frame { s.project(p.anchor) } else { None };
    if frame && origin.is_none() {
        return;
    }
    let flat = |q: [f64; 3]| origin.map(|o| [o[0] + q[0] * density, o[1] - q[1] * density]);
    let mut line = |a: [f64; 2], b: [f64; 2]| {
        out.lines.extend([a[0], a[1], b[0], b[1]].map(|x| x as f32));
        out.line_colours.push(colour);
        out.line_widths.push(width);
    };
    match &p.shape {
        Shape::Line(v) => {
            for w in v.windows(2) {
                for (a, b) in dashed(w[0], w[1], &p.dashes) {
                    let seg = if frame { flat(a).zip(flat(b)) } else { s.segment(a, b) };
                    if let Some((a, b)) = seg {
                        line(a, b);
                    }
                }
            }
        }
        Shape::Points(v) => {
            for q in v {
                if let Some(a) = if frame { flat(*q) } else { s.project(*q) } {
                    line(a, a);
                }
            }
        }
        Shape::Fill(v) => {
            for t in v.as_chunks::<3>().0 {
                let c: Option<Vec<[f64; 2]>> = t.iter().map(|q| if frame { flat(*q) } else { s.project(*q) }).collect();
                if let Some(c) = c {
                    out.fills.extend(c.iter().flat_map(|q| [q[0] as f32, q[1] as f32]));
                    out.fill_colours.push(colour);
                }
            }
        }
        Shape::Text { text, height, at, x_axis, scale } => {
            if let Some(label) = label(text, *height, *at, *x_axis, *scale, p.mode, s, density, origin) {
                out.labels.push(Model3dLabel { colour, ..label });
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn label(
    text: &str,
    height: f64,
    at: [f64; 3],
    x_axis: [f64; 3],
    scale: f64,
    mode: MarkupMode,
    s: &Screen,
    density: f64,
    origin: Option<[f64; 2]>,
) -> Option<Model3dLabel> {
    let (pos, size, angle) = match mode {
        MarkupMode::FrameDraw => {
            let o = origin?;
            ([o[0] + at[0] * density, o[1] - at[1] * density], height * scale * density, 0.0)
        }
        MarkupMode::FixedSize => (s.project(at)?, height * density, 0.0),
        MarkupMode::FaceView => {
            let v = s.view(at);
            (s.pixel(v)?, height * s.ppu(v[2]), 0.0)
        }
        _ => {
            let v = s.view(at);
            let pos = s.pixel(v)?;
            let size = height * s.ppu(v[2]);
            // the baseline's direction on the screen, kept readable (never upside down)
            let end = s.project([at[0] + x_axis[0], at[1] + x_axis[1], at[2] + x_axis[2]]);
            let mut angle = end.map_or(0.0, |e| (e[1] - pos[1]).atan2(e[0] - pos[0]).to_degrees());
            if angle > 90.0 {
                angle -= 180.0;
            } else if angle < -90.0 {
                angle += 180.0;
            }
            (pos, size, angle)
        }
    };
    let size = if size.is_finite() && size > 0.0 { size } else { 12.0 * density };
    Some(Model3dLabel { text: text.to_owned(), x: pos[0] as f32, y: pos[1] as f32, size: size as f32, angle: angle as f32, colour: 0 })
}

/// The dashes of segment `a`-`b` under `pattern` (dash, gap, dash, … proportions): about
/// [`STIPPLE_REPEATS`] repeats fitted to the segment. The whole segment when solid.
fn dashed(a: [f64; 3], b: [f64; 3], pattern: &[f64]) -> Vec<([f64; 3], [f64; 3])> {
    let total: f64 = pattern.iter().sum();
    if pattern.len() < 2 || !(total.is_finite() && total > 0.0) {
        return vec![(a, b)];
    }
    let at = |t: f64| [0, 1, 2].map(|i| a[i] + (b[i] - a[i]) * t);
    let step = 1.0 / STIPPLE_REPEATS / total;
    let mut out = Vec::with_capacity(STIPPLE_REPEATS as usize * pattern.len().div_ceil(2));
    let mut t = 0.0;
    'repeats: for _ in 0..STIPPLE_REPEATS as usize {
        for (k, len) in pattern.iter().enumerate() {
            let next = (t + len * step).min(1.0);
            if k % 2 == 0 && next > t {
                out.push((at(t), at(next)));
            }
            t = next;
            if t >= 1.0 {
                break 'repeats;
            }
        }
    }
    out
}

fn sub(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

fn dot(a: [f64; 3], b: [f64; 3]) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

fn cross(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

fn unit(v: [f64; 3]) -> Option<[f64; 3]> {
    let l = dot(v, v).sqrt();
    (l.is_finite() && l > 0.0).then(|| v.map(|x| x / l))
}

#[cfg(test)]
#[path = "model3d_markup_tests.rs"]
mod tests;
