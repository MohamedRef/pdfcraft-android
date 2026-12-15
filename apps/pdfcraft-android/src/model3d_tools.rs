//! 3D tools (#1165): cross sections, measuring and the model's animation clock, over an opened
//! [`Model3dView`].
//!
//! A cut keeps the model where `n·p <= d` and drops the rest; the GPU drops those fragments and
//! draws the outline [`Model3dView::section_cut`] gives. Measuring picks the model under a finger
//! ([`Model3dView::pick`]) and follows the mesh's CAD faces (`TriangleMesh::faces`): an edge is
//! where two faces meet, and a round edge gives its radius.

use std::collections::HashMap;
use std::sync::{Mutex, PoisonError};

use pdfcraft_engine::model3d::{AnimationKind, Section3d};
use pdfcraft_prc_render::Projection;

use super::{Model3dView, cross, sub, unit};
use crate::{MobileError, MobileSession, catch_panic};

/// A cutting plane: the model is kept where `normal·p <= offset`.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Model3dSection {
    /// Unit normal, world space, pointing at the part cut away.
    pub normal: Vec<f32>,
    pub offset: f32,
    /// Where the plane sits between the model's two ends along `normal`, 0..1.
    pub position: f32,
    /// The plane's colour, RGB 0..1, and how opaque it is drawn.
    pub plane_colour: Vec<f32>,
    pub plane_opacity: f32,
    /// Whether the line where the plane meets the model is drawn, and its colour, RGB 0..1.
    pub intersection_visible: bool,
    pub intersection_colour: Vec<f32>,
}

/// What a cut draws besides the model: the outline where the plane meets it and the plane itself.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dCut {
    /// Line segments, two corners each, three little-endian `f32` per corner.
    pub lines: pdfcraft_android_ffi_bytes::Bytes,
    pub line_corners: u32,
    /// The plane as a quad over the model, four corners of three numbers, in fan order.
    pub quad: Vec<f32>,
}

/// The 3D look the file asks for: its opening view's cuts and the stream's animation style.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dFileLook {
    pub sections: Vec<Model3dFileSection>,
    pub animation: Option<Model3dAnimationStyle>,
}

/// A cut the file's view makes, before it is fitted to the model.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dFileSection {
    pub normal: Vec<f32>,
    pub offset: f32,
    pub plane_colour: Vec<f32>,
    pub plane_opacity: f32,
    pub intersection_visible: bool,
    pub intersection_colour: Vec<f32>,
}

/// How the model's own animation plays (`/AN`).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Model3dAnimationStyle {
    /// `none`, `linear` or `oscillating`.
    pub kind: String,
    /// How many times it plays; negative plays for ever.
    pub play_count: i64,
    pub time_multiplier: f32,
}

/// Where an animation is after some time.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Model3dAnimationFrame {
    /// 0 at the animation's start, 1 at its end.
    pub progress: f32,
    pub finished: bool,
}

/// The model under a point of the picture.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Model3dPick {
    pub point: Vec<f32>,
    pub normal: Vec<f32>,
    pub mesh: u32,
    pub triangle: u32,
}

/// A measurement, in model units, with what to draw for it.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Model3dMeasure {
    /// `distance`, `edge` or `radius`.
    pub kind: String,
    /// Model units.
    pub value: f64,
    /// Millimetres per model unit, when the file gives its unit.
    pub mm_per_unit: Option<f64>,
    /// The unit is the exporter's default, not the CAD system's: say it is assumed.
    pub unit_assumed: bool,
    /// What it measured, as a line through these corners (three numbers each).
    pub points: Vec<f32>,
    /// Where the label goes.
    pub anchor: Vec<f32>,
    /// A radius's centre; empty otherwise.
    pub centre: Vec<f32>,
    /// A closed round edge: the whole circle was found, so the diameter is twice `value`.
    pub closed: bool,
}

/// What [`Model3dView`] keeps for its tools.
pub(super) struct Extras {
    units: Option<craft_prc::ModelUnits>,
    edges: Mutex<HashMap<usize, std::sync::Arc<EdgeIndex>>>,
}

impl Extras {
    pub(super) fn new(prc: &craft_prc::PrcFile) -> Self {
        Extras { units: prc.units().ok().flatten(), edges: Mutex::new(HashMap::new()) }
    }

    /// Millimetres per model unit, when the file gives its unit (exports, #1181).
    pub(super) fn mm_per_unit(&self) -> Option<f64> {
        self.units.map(|u| u.mm_per_unit)
    }

    /// For a model that gives no units (a U3D one).
    pub(super) fn without_units() -> Self {
        Extras { units: None, edges: Mutex::new(HashMap::new()) }
    }

    #[cfg(test)]
    fn with_units(units: Option<craft_prc::ModelUnits>) -> Self {
        Extras { units, edges: Mutex::new(HashMap::new()) }
    }
}

/// A turn sharper than this ends an edge.
const CORNER_DEGREES: f64 = 60.0;
/// Without CAD faces, a fold sharper than this between two triangles is an edge.
const CREASE_DEGREES: f64 = 30.0;

/// One mesh's triangle edges, by welded corner, and which of them are CAD edges.
struct EdgeIndex {
    /// Welded corner of every vertex position.
    weld: Vec<u32>,
    /// A position per welded corner.
    points: Vec<[f64; 3]>,
    /// CAD face of every triangle; `None` when the mesh has no faces.
    face: Option<Vec<u32>>,
    /// Every edge (welded corners, smaller first) with the triangles on it.
    edges: HashMap<(u32, u32), Vec<u32>>,
    /// The edges at each welded corner that are CAD edges.
    at: HashMap<u32, Vec<(u32, u32)>>,
}

impl EdgeIndex {
    fn new(mesh: &craft_prc::TriangleMesh, scale: f64) -> Self {
        let q = if scale.is_finite() && scale > 0.0 { scale * 1e-7 } else { 1e-9 };
        let mut by_key: HashMap<[i64; 3], u32> = HashMap::new();
        let mut points = Vec::new();
        let weld: Vec<u32> = mesh
            .positions
            .iter()
            .map(|p| {
                let key = p.map(|c| (c / q).round() as i64);
                *by_key.entry(key).or_insert_with(|| {
                    points.push(*p);
                    u32::try_from(points.len() - 1).unwrap_or(u32::MAX)
                })
            })
            .collect();
        let face = (mesh.faces.len() > 1).then(|| {
            let mut f = vec![u32::MAX; mesh.triangles.len()];
            for (i, r) in mesh.faces.iter().enumerate() {
                for t in r.clone() {
                    if let Some(slot) = f.get_mut(t) {
                        *slot = u32::try_from(i).unwrap_or(u32::MAX);
                    }
                }
            }
            f
        });
        let mut edges: HashMap<(u32, u32), Vec<u32>> = HashMap::new();
        for (t, tri) in mesh.triangles.iter().enumerate() {
            let Some(c) = tri.iter().map(|&i| weld.get(i as usize).copied()).collect::<Option<Vec<_>>>() else { continue };
            for k in 0..3 {
                let (a, b) = (c[k], c[(k + 1) % 3]);
                if a != b {
                    edges.entry((a.min(b), a.max(b))).or_default().push(u32::try_from(t).unwrap_or(u32::MAX));
                }
            }
        }
        let mut index = EdgeIndex { weld, points, face, edges, at: HashMap::new() };
        let cad: Vec<(u32, u32)> = index.edges.iter().filter(|(_, ts)| index.is_cad_edge(mesh, ts)).map(|(e, _)| *e).collect();
        for e in cad {
            index.at.entry(e.0).or_default().push(e);
            index.at.entry(e.1).or_default().push(e);
        }
        index
    }

    fn is_cad_edge(&self, mesh: &craft_prc::TriangleMesh, triangles: &[u32]) -> bool {
        if triangles.len() != 2 {
            return true;
        }
        match &self.face {
            Some(f) => f.get(triangles[0] as usize) != f.get(triangles[1] as usize),
            None => {
                let n = |t: u32| triangle_normal(mesh, t as usize);
                match (n(triangles[0]), n(triangles[1])) {
                    (Some(a), Some(b)) => dot(a, b).abs() < CREASE_DEGREES.to_radians().cos(),
                    _ => false,
                }
            }
        }
    }

    /// The faces on each side of an edge, as a sorted pair, to keep a walk on one CAD edge.
    fn sides(&self, e: (u32, u32)) -> Option<(u32, u32)> {
        let f = self.face.as_ref()?;
        let ts = self.edges.get(&e)?;
        let a = ts.first().and_then(|t| f.get(*t as usize)).copied().unwrap_or(u32::MAX);
        let b = ts.get(1).and_then(|t| f.get(*t as usize)).copied().unwrap_or(u32::MAX);
        Some((a.min(b), a.max(b)))
    }

    /// The CAD edge through `start`, as a line of corners, and whether it closes on itself.
    fn chain(&self, start: (u32, u32)) -> (Vec<u32>, bool) {
        let sides = self.sides(start);
        let mut used = std::collections::HashSet::from([start]);
        let mut line = std::collections::VecDeque::from([start.0, start.1]);
        let mut closed = false;
        for forward in [true, false] {
            loop {
                let (prev, end) = if forward { (line[line.len() - 2], line[line.len() - 1]) } else { (line[1], line[0]) };
                let came = sub(self.points[end as usize], self.points[prev as usize]);
                let next = self.at.get(&end).into_iter().flatten().filter(|e| !used.contains(*e) && self.sides(**e) == sides).filter_map(|e| {
                    let other = if e.0 == end { e.1 } else { e.0 };
                    let turn = angle(came, sub(self.points[other as usize], self.points[end as usize]))?;
                    (turn <= CORNER_DEGREES.to_radians()).then_some((turn, *e, other))
                });
                let Some((_, e, other)) = next.min_by(|a, b| a.0.total_cmp(&b.0)) else { break };
                used.insert(e);
                if other == if forward { line[0] } else { line[line.len() - 1] } {
                    closed = true;
                    if forward {
                        line.push_back(other)
                    } else {
                        line.push_front(other)
                    }
                    break;
                }
                if forward {
                    line.push_back(other)
                } else {
                    line.push_front(other)
                }
                if line.len() > 1_000_000 {
                    break;
                }
            }
            if closed {
                break;
            }
        }
        (line.into(), closed)
    }
}

fn dot(a: [f64; 3], b: [f64; 3]) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

fn length(v: [f64; 3]) -> f64 {
    dot(v, v).sqrt()
}

fn add(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
}

fn scale(a: [f64; 3], s: f64) -> [f64; 3] {
    [a[0] * s, a[1] * s, a[2] * s]
}

/// The angle between two directions, radians.
fn angle(a: [f64; 3], b: [f64; 3]) -> Option<f64> {
    let (a, b) = (unit(a)?, unit(b)?);
    Some(dot(a, b).clamp(-1.0, 1.0).acos())
}

fn triangle_normal(mesh: &craft_prc::TriangleMesh, t: usize) -> Option<[f64; 3]> {
    let c = corners(mesh, t)?;
    unit(cross(sub(c[1], c[0]), sub(c[2], c[0])))
}

fn corners(mesh: &craft_prc::TriangleMesh, t: usize) -> Option<[[f64; 3]; 3]> {
    let tri = mesh.triangles.get(t)?;
    let p = |k: usize| mesh.positions.get(tri[k] as usize).copied().filter(|p| p.iter().all(|c| c.is_finite()));
    Some([p(0)?, p(1)?, p(2)?])
}

fn v3(v: &[f32]) -> Option<[f64; 3]> {
    match v {
        [x, y, z] if v.iter().all(|c| c.is_finite()) => Some([f64::from(*x), f64::from(*y), f64::from(*z)]),
        _ => None,
    }
}

fn f32s(points: impl IntoIterator<Item = [f64; 3]>) -> Vec<f32> {
    points.into_iter().flat_map(|p| p.map(|c| c as f32)).collect()
}

/// A plane from the app: unit normal and offset, or `None` for no cut.
fn plane_of(section: Option<&Model3dSection>) -> Option<([f64; 3], f64)> {
    let s = section?;
    Some((unit(v3(&s.normal)?)?, f64::from(s.offset))).filter(|(_, d)| d.is_finite())
}

/// The circle through `a`, `b`, `c`: centre and radius.
fn circle(a: [f64; 3], b: [f64; 3], c: [f64; 3]) -> Option<([f64; 3], f64)> {
    let (ab, ac) = (sub(b, a), sub(c, a));
    let n = cross(ab, ac);
    let nn = dot(n, n);
    if !(nn.is_finite() && nn > 0.0) {
        return None;
    }
    let to_centre = scale(add(scale(cross(n, ab), dot(ac, ac)), scale(cross(ac, n), dot(ab, ab))), 0.5 / nn);
    let r = length(to_centre);
    r.is_finite().then(|| (add(a, to_centre), r))
}

impl Model3dView {
    /// Per mesh, whether its part is shown now (#1163): hidden parts are neither cut nor picked.
    fn shown_meshes(&self) -> Vec<bool> {
        let (on, _) = self.parts().per_placement(&self.tree, self.placements);
        self.placement_of.iter().map(|p| on.get(*p).copied().unwrap_or(true)).collect()
    }

    fn edge_index(&self, m: usize) -> Option<std::sync::Arc<EdgeIndex>> {
        let mesh = &self.meshes.get(m)?.mesh;
        let mut cache = self.extras.edges.lock().unwrap_or_else(PoisonError::into_inner);
        Some(cache.entry(m).or_insert_with(|| std::sync::Arc::new(EdgeIndex::new(mesh, self.bounds.radius()))).clone())
    }

    /// The ray through pixel (`x`, `y`) of a `width` by `height` picture: origin and direction.
    fn ray(&self, x: f32, y: f32, width: u32, height: u32) -> Option<([f64; 3], [f64; 3])> {
        let (w, h) = (f64::from(width.max(1)), f64::from(height.max(1)));
        let camera = self.camera_of(w / h).ok()?;
        let forward = unit(sub(camera.target, camera.eye))?;
        let right = unit(cross(forward, camera.up))?;
        let up = cross(right, forward);
        let (nx, ny) = ((2.0 * f64::from(x) / w - 1.0) * w / h, 1.0 - 2.0 * f64::from(y) / h);
        match camera.projection {
            Projection::Perspective { fov_y } => {
                let t = (fov_y.clamp(1e-3, 179.0).to_radians() / 2.0).tan();
                Some((camera.eye, unit(add(forward, add(scale(right, nx * t), scale(up, ny * t))))?))
            }
            Projection::Orthographic { height } => {
                let half = height / 2.0;
                // start well behind the model so nothing in front of the eye is missed
                let back = scale(forward, -4.0 * self.bounds.radius().max(1e-9));
                Some((add(add(camera.eye, back), add(scale(right, nx * half), scale(up, ny * half))), forward))
            }
        }
    }

    fn pick_with(&self, origin: [f64; 3], dir: [f64; 3], plane: Option<([f64; 3], f64)>) -> Option<(f64, usize, usize, [f64; 3])> {
        let mut best: Option<(f64, usize, usize, [f64; 3])> = None;
        let shown = self.shown_meshes();
        for (m, wm) in self.meshes.iter().enumerate().filter(|(m, _)| shown.get(*m).copied().unwrap_or(true)) {
            for t in 0..wm.mesh.triangles.len() {
                if wm.colour_of_alpha(t) == 0 {
                    continue;
                }
                let Some(c) = corners(&wm.mesh, t) else { continue };
                let Some(d) = hit(origin, dir, c) else { continue };
                if best.is_some_and(|b| b.0 <= d) {
                    continue;
                }
                let p = add(origin, scale(dir, d));
                if plane.is_some_and(|(n, off)| dot(n, p) > off) {
                    continue;
                }
                best = Some((d, m, t, p));
            }
        }
        best
    }

    /// The nearest CAD edge of the picked triangle's face to `point`.
    fn nearest_edge(&self, idx: &EdgeIndex, mesh: &craft_prc::TriangleMesh, t: usize, point: [f64; 3]) -> Option<(u32, u32)> {
        let triangles: Vec<usize> = match &idx.face {
            Some(f) => {
                let face = *f.get(t)?;
                mesh.faces.get(face as usize).map(|r| r.clone().collect()).unwrap_or_else(|| vec![t])
            }
            None => vec![t],
        };
        let mut best: Option<(f64, (u32, u32))> = None;
        let consider = |e: (u32, u32), best: &mut Option<(f64, (u32, u32))>| {
            if !idx.at.get(&e.0).is_some_and(|l| l.contains(&e)) {
                return;
            }
            let d = segment_distance(point, idx.points[e.0 as usize], idx.points[e.1 as usize]);
            if best.is_none_or(|b| d < b.0) {
                *best = Some((d, e));
            }
        };
        for t in triangles {
            let Some(tri) = mesh.triangles.get(t) else { continue };
            let Some(c) = tri.iter().map(|&i| idx.weld.get(i as usize).copied()).collect::<Option<Vec<_>>>() else { continue };
            for k in 0..3 {
                let (a, b) = (c[k], c[(k + 1) % 3]);
                consider((a.min(b), a.max(b)), &mut best);
            }
        }
        if best.is_none() {
            // a face with no edge of its own (a mesh without faces, far from any crease):
            // the nearest crease anywhere on the mesh
            for e in idx.at.values().flatten() {
                consider(*e, &mut best);
            }
        }
        best.map(|b| b.1)
    }

    fn measure(&self, kind: &str, value: f64, points: Vec<[f64; 3]>, anchor: [f64; 3], centre: Option<[f64; 3]>, closed: bool) -> Model3dMeasure {
        Model3dMeasure {
            kind: kind.to_owned(),
            value,
            mm_per_unit: self.extras.units.map(|u| u.mm_per_unit),
            unit_assumed: self.extras.units.is_none_or(|u| !u.from_cad_file),
            points: f32s(points),
            anchor: f32s([anchor]),
            centre: centre.map(|c| f32s([c])).unwrap_or_default(),
            closed,
        }
    }
}

/// Distance along the ray to triangle `c` (Möller–Trumbore), either side facing.
fn hit(origin: [f64; 3], dir: [f64; 3], c: [[f64; 3]; 3]) -> Option<f64> {
    let (e1, e2) = (sub(c[1], c[0]), sub(c[2], c[0]));
    let p = cross(dir, e2);
    let det = dot(e1, p);
    if det.abs() < 1e-300 || !det.is_finite() {
        return None;
    }
    let inv = 1.0 / det;
    let s = sub(origin, c[0]);
    let u = dot(s, p) * inv;
    if !(0.0..=1.0).contains(&u) {
        return None;
    }
    let q = cross(s, e1);
    let v = dot(dir, q) * inv;
    if v < 0.0 || u + v > 1.0 {
        return None;
    }
    let t = dot(e2, q) * inv;
    (t.is_finite() && t > 0.0).then_some(t)
}

fn segment_distance(p: [f64; 3], a: [f64; 3], b: [f64; 3]) -> f64 {
    let ab = sub(b, a);
    let l = dot(ab, ab);
    let t = if l > 0.0 { (dot(sub(p, a), ab) / l).clamp(0.0, 1.0) } else { 0.0 };
    length(sub(p, add(a, scale(ab, t))))
}

trait Alpha {
    fn colour_of_alpha(&self, t: usize) -> u8;
}

impl Alpha for pdfcraft_prc_render::WorldMesh {
    /// Triangle `t`'s opacity as the GPU mesh draws it (255 when uncoloured).
    fn colour_of_alpha(&self, t: usize) -> u8 {
        self.triangle_colours.as_ref().and_then(|c| c.get(t).copied().flatten()).or(self.colour).map_or(255, |c| c[3])
    }
}

/// The section a file's cut asks for, fitted to `bounds`.
fn file_section(s: &Section3d) -> Model3dFileSection {
    let (n, d) = s.plane();
    Model3dFileSection {
        normal: f32s([n]),
        offset: d as f32,
        plane_colour: f32s([s.plane_colour]),
        plane_opacity: s.plane_opacity as f32,
        intersection_visible: s.intersection_visible,
        intersection_colour: f32s([s.intersection_colour]),
    }
}

/// Where an animation of `duration` seconds is after `seconds`, played as `style` says.
#[uniffi::export]
pub fn model_3d_animation_frame(style: Model3dAnimationStyle, duration: f32, seconds: f32) -> Model3dAnimationFrame {
    let still = Model3dAnimationFrame { progress: 0.0, finished: true };
    if style.kind == "none" || !(duration.is_finite() && duration > 0.0) || !seconds.is_finite() {
        return still;
    }
    let tm = if style.time_multiplier.is_finite() && style.time_multiplier > 0.0 { style.time_multiplier } else { 1.0 };
    let t = (seconds.max(0.0) * tm / duration) as f64;
    let oscillating = style.kind == "oscillating";
    // one play is start to end, or for an oscillating style start to end and back
    let play = if oscillating { 2.0 } else { 1.0 };
    let plays = t / play;
    let count = style.play_count;
    // a count of 0 still shows the animation once
    if count >= 0 && plays >= count.max(1) as f64 {
        return Model3dAnimationFrame { progress: if oscillating { 0.0 } else { 1.0 }, finished: true };
    }
    let within = t % play;
    let progress = if oscillating && within > 1.0 { 2.0 - within } else { within.min(1.0) };
    Model3dAnimationFrame { progress: progress as f32, finished: false }
}

#[uniffi::export]
impl Model3dView {
    /// A cut across the model: `axis` is `x`, `y`, `z` or `view` (facing the camera of a
    /// `width` by `height` picture, cutting the near part away); `position` 0..1 moves it from
    /// the model's one end to the other; `flip` keeps the other side.
    pub fn section_along(&self, axis: String, position: f32, flip: bool, width: u32, height: u32) -> Option<Model3dSection> {
        let mut n = match axis.as_str() {
            "x" => [1.0, 0.0, 0.0],
            "y" => [0.0, 1.0, 0.0],
            "z" => [0.0, 0.0, 1.0],
            "view" => {
                let c = self.camera_of(f64::from(width.max(1)) / f64::from(height.max(1))).ok()?;
                unit(sub(c.eye, c.target))?
            }
            _ => return None,
        };
        if flip {
            n = scale(n, -1.0);
        }
        Some(self.section_at(n, position, [1.0; 3], 0.25, true, [0.0, 0.6, 0.2]))
    }

    /// The file's own cut, fitted so its position can be slid like [`Self::section_along`].
    pub fn fit_file_section(&self, s: Model3dFileSection) -> Option<Model3dSection> {
        let n = unit(v3(&s.normal)?)?;
        let (lo, hi) = self.extent(n);
        let position = if hi > lo { ((f64::from(s.offset) - lo) / (hi - lo)).clamp(0.0, 1.0) } else { 0.5 };
        Some(Model3dSection {
            normal: f32s([n]),
            offset: s.offset,
            position: position as f32,
            plane_colour: s.plane_colour,
            plane_opacity: s.plane_opacity,
            intersection_visible: s.intersection_visible,
            intersection_colour: s.intersection_colour,
        })
    }

    /// `section` moved to `position` (0..1) between the model's ends along its normal.
    pub fn move_section(&self, section: Model3dSection, position: f32) -> Model3dSection {
        let Some(n) = v3(&section.normal).and_then(unit) else { return section };
        let (lo, hi) = self.extent(n);
        let p = if position.is_finite() { position.clamp(0.0, 1.0) } else { 0.5 };
        Model3dSection { offset: (lo + (hi - lo) * f64::from(p)) as f32, position: p, ..section }
    }

    /// The outline where `section` meets the model, and the plane as a quad over it.
    pub fn section_cut(&self, section: Model3dSection) -> Result<Model3dCut, MobileError> {
        catch_panic("model_3d_section_cut", || {
            let Some((n, d)) = plane_of(Some(&section)) else { return Err(MobileError::Command("The cut has no plane.".into())) };
            let mut lines = Vec::new();
            let shown = self.shown_meshes();
            for (_, wm) in self.meshes.iter().enumerate().filter(|(m, _)| shown.get(*m).copied().unwrap_or(true)) {
                for t in 0..wm.mesh.triangles.len() {
                    if wm.colour_of_alpha(t) == 0 {
                        continue;
                    }
                    let Some(c) = corners(&wm.mesh, t) else { continue };
                    let s = c.map(|p| dot(n, p) - d);
                    let mut ends = Vec::with_capacity(2);
                    for k in 0..3 {
                        let (a, b) = (s[k], s[(k + 1) % 3]);
                        if (a < 0.0) != (b < 0.0) {
                            let f = a / (a - b);
                            ends.push(add(c[k], scale(sub(c[(k + 1) % 3], c[k]), f)));
                        }
                    }
                    if let [a, b] = ends[..] {
                        for p in [a, b] {
                            for x in p {
                                lines.extend_from_slice(&(x as f32).to_le_bytes());
                            }
                        }
                    }
                }
            }
            let line_corners = u32::try_from(lines.len() / 12).unwrap_or(u32::MAX);
            Ok(Model3dCut { lines: lines.into(), line_corners, quad: self.plane_quad(n, d) })
        })
    }

    /// The model under pixel (`x`, `y`) of a `width` by `height` picture, beside a cut.
    pub fn pick(&self, x: f32, y: f32, width: u32, height: u32, section: Option<Model3dSection>) -> Option<Model3dPick> {
        let (origin, dir) = self.ray(x, y, width, height)?;
        let (_, m, t, p) = self.pick_with(origin, dir, plane_of(section.as_ref()))?;
        let normal = triangle_normal(&self.meshes[m].mesh, t).unwrap_or([0.0, 0.0, 1.0]);
        Some(Model3dPick { point: f32s([p]), normal: f32s([normal]), mesh: u32::try_from(m).ok()?, triangle: u32::try_from(t).ok()? })
    }

    /// Where model point `point` shows on a `width` by `height` picture, pixels from its
    /// top-left; `None` behind the camera.
    pub fn project(&self, point: Vec<f32>, width: u32, height: u32) -> Option<Vec<f32>> {
        let p = v3(&point)?;
        let (w, h) = (f64::from(width.max(1)), f64::from(height.max(1)));
        let c = self.camera_of(w / h).ok()?;
        let f = unit(sub(c.target, c.eye))?;
        let r = unit(cross(f, c.up))?;
        let u = cross(r, f);
        let d = sub(p, c.eye);
        let (nx, ny) = match c.projection {
            Projection::Perspective { fov_y } => {
                let z = dot(d, f);
                if !(z > 0.0) {
                    return None;
                }
                let t = (fov_y.clamp(1e-3, 179.0).to_radians() / 2.0).tan();
                (dot(d, r) / z / t, dot(d, u) / z / t)
            }
            Projection::Orthographic { height } => (dot(d, r) / (height / 2.0), dot(d, u) / (height / 2.0)),
        };
        let out = [((nx * h / w + 1.0) * w / 2.0) as f32, ((1.0 - ny) * h / 2.0) as f32];
        out.iter().all(|x| x.is_finite()).then(|| out.to_vec())
    }

    /// The straight distance between two picked points.
    pub fn measure_distance(&self, a: Vec<f32>, b: Vec<f32>) -> Option<Model3dMeasure> {
        let (a, b) = (v3(&a)?, v3(&b)?);
        Some(self.measure("distance", length(sub(b, a)), vec![a, b], scale(add(a, b), 0.5), None, false))
    }

    /// The length of the CAD edge nearest the picked point.
    pub fn measure_edge(&self, pick: Model3dPick) -> Option<Model3dMeasure> {
        let (line, closed) = self.edge_at(&pick)?;
        let len: f64 = line.windows(2).map(|w| length(sub(w[1], w[0]))).sum();
        let anchor = line[line.len() / 2];
        Some(self.measure("edge", len, line, anchor, None, closed))
    }

    /// The radius of the round CAD edge nearest the picked point; `None` when it is not round.
    pub fn measure_radius(&self, pick: Model3dPick) -> Option<Model3dMeasure> {
        let (line, closed) = self.edge_at(&pick)?;
        let n = line.len() - usize::from(closed);
        if n < 3 {
            return None;
        }
        let (centre, r) = circle(line[0], line[n / 3], line[2 * n / 3])?;
        let normal = unit(cross(sub(line[n / 3], line[0]), sub(line[2 * n / 3], line[0])))?;
        // every corner on that circle, within 2% of the radius, and in its plane
        let round = line.iter().all(|p| (length(sub(*p, centre)) - r).abs() <= 0.02 * r && dot(sub(*p, centre), normal).abs() <= 0.02 * r);
        if !round || !(r > 0.0) {
            return None;
        }
        Some(self.measure("radius", r, line, centre, Some(centre), closed))
    }
}

impl Model3dView {
    /// The model's smallest and largest `n·p`, over its box's corners.
    fn extent(&self, n: [f64; 3]) -> (f64, f64) {
        let b = &self.bounds;
        (0..8)
            .map(|k| dot(n, [0, 1, 2].map(|i| if k >> i & 1 == 0 { b.min[i] } else { b.max[i] })))
            .fold((f64::INFINITY, f64::NEG_INFINITY), |(lo, hi), x| (lo.min(x), hi.max(x)))
    }

    fn section_at(&self, n: [f64; 3], position: f32, plane_colour: [f64; 3], opacity: f32, line: bool, line_colour: [f64; 3]) -> Model3dSection {
        let s = Model3dSection {
            normal: f32s([n]),
            offset: 0.0,
            position: 0.5,
            plane_colour: f32s([plane_colour]),
            plane_opacity: opacity,
            intersection_visible: line,
            intersection_colour: f32s([line_colour]),
        };
        self.move_section(s, position)
    }

    /// A square on the plane centred on the model's centre, a little wider than the model.
    fn plane_quad(&self, n: [f64; 3], d: f64) -> Vec<f32> {
        let c = self.bounds.centre();
        let on = sub(c, scale(n, dot(n, c) - d));
        let helper = if n[0].abs() < 0.9 { [1.0, 0.0, 0.0] } else { [0.0, 1.0, 0.0] };
        let (Some(u), r) = (unit(cross(n, helper)), self.bounds.radius().max(1e-9) * 1.1) else { return Vec::new() };
        let v = cross(n, u);
        f32s([(-1.0, -1.0), (1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)].map(|(a, b)| add(on, add(scale(u, a * r), scale(v, b * r)))))
    }

    fn edge_at(&self, pick: &Model3dPick) -> Option<(Vec<[f64; 3]>, bool)> {
        let (m, t) = (pick.mesh as usize, pick.triangle as usize);
        let point = v3(&pick.point)?;
        let idx = self.edge_index(m)?;
        let mesh = &self.meshes.get(m)?.mesh;
        let start = self.nearest_edge(&idx, mesh, t, point)?;
        let (line, closed) = idx.chain(start);
        Some((line.iter().map(|&k| idx.points[k as usize]).collect(), closed))
    }
}

#[uniffi::export]
impl MobileSession {
    /// The cuts and animation style the file asks for on the 3D annotation at `/Annots` position
    /// `index` of `page`.
    pub fn model_3d_file_look(&self, doc: u64, page: u32, index: u32) -> Result<Model3dFileLook, MobileError> {
        self.with_doc(doc, |d| {
            let (page, index) = (page as usize, index as usize);
            let sections = d.model_3d_sections(page, index).unwrap_or_default().iter().map(file_section).collect();
            let animation = d.model_3d_animation(page, index).ok().flatten().map(|a| Model3dAnimationStyle {
                kind: match a.kind {
                    AnimationKind::None => "none",
                    AnimationKind::Linear => "linear",
                    AnimationKind::Oscillating => "oscillating",
                }
                .to_owned(),
                play_count: a.play_count,
                time_multiplier: a.time_multiplier as f32,
            });
            Model3dFileLook { sections, animation }
        })
    }
}

#[cfg(test)]
#[path = "model3d_tools_tests.rs"]
mod tests;
