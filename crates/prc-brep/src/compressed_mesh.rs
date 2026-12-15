//! Compressed bodies made into faces the cutter of [`crate::mesh`] takes.
//!
//! A compressed body keeps little of its geometry: a plane face its normal, a cylinder face
//! its axis, an iso face (a patch of a surface bounded by four lines of its parameters) only
//! its first two sides; the rest follows from the loops. This rebuilds each face's surface and
//! loops in space the way Caly.Rendering.Scene3D does (`PrcSurfaces`, `PrcBrepCurves`,
//! `PrcEdgeSampler` and the side and loop rules of `PrcBrepTessellator`; MIT, Copyright (c)
//! 2026 BobLd, <https://github.com/CalyPdf/Caly.Rendering.Scene3D>; the notice is in
//! `LICENSE-Caly.Rendering.Scene3D`), then hands them on as an
//! ordinary body: each loop one edge of its points, each face its surface.

use std::collections::HashMap;
use std::f64::consts::{PI, TAU};

use crate::compressed::{CompressedBody, Curve as CCurve, CurveKind, FULL, Face as CFace, FaceKind, OVER_HALF_TURN, PARTICULAR};
use crate::mesh::{self, BodyMesh, CHORD_SHARE};
use crate::model::{Body, Context, Curve, Frame, NurbsSurface, P3, Param, Surface, SurfaceKind, Topo, UvParam, add, cross, dot, length, scale, sub};

/// The most points one curve or deduced side is sampled at.
const MAX_SAMPLES: usize = 4096;
/// The largest turn between two samples of a curve.
const MAX_TURN: f64 = PI / 12.0;
/// Most passes over the faces: a face whose surface needs a side another face deduces waits
/// for the next.
const MAX_PASSES: usize = 8;

/// A circle's arc: `centre + r (u cos φ + v sin φ)`, φ from 0 to `sweep`, the radius going from
/// `r0` to `r1` (the ends of a general arc may be at slightly different distances).
#[derive(Debug, Clone, Copy)]
struct Arc {
    centre: P3,
    u: P3,
    v: P3,
    r0: f64,
    r1: f64,
    sweep: f64,
}

impl Arc {
    fn normal(&self) -> P3 {
        unit(cross(self.u, self.v))
    }

    fn radius(&self) -> f64 {
        0.5 * (self.r0 + self.r1)
    }
}

/// `x > y`, false for a NaN: what is not above a bound is refused, NaN included.
fn above(x: f64, y: f64) -> bool {
    x > y
}

fn unit(a: P3) -> P3 {
    let l = length(a);
    if l > 0.0 { scale(a, 1.0 / l) } else { a }
}

fn dist(a: P3, b: P3) -> f64 {
    length(sub(a, b))
}

/// The circle through three points, from the first round to the third.
fn fit_arc(a: P3, b: P3, c: P3) -> Option<Arc> {
    let (ab, ac) = (sub(b, a), sub(c, a));
    let n = cross(ab, ac);
    let n2 = dot(n, n);
    if !above(n2, 1e-300) {
        return None;
    }
    let centre = add(a, scale(add(scale(cross(n, ab), dot(ac, ac)), scale(cross(ac, n), dot(ab, ab))), 1.0 / (2.0 * n2)));
    let r = dist(a, centre);
    if !above(r, 0.0) {
        return None;
    }
    let u = scale(sub(a, centre), 1.0 / r);
    let v = cross(scale(n, 1.0 / n2.sqrt()), u);
    let to_c = sub(c, centre);
    let mut sweep = dot(to_c, v).atan2(dot(to_c, u));
    if sweep < 0.0 {
        sweep += TAU;
    }
    Some(Arc { centre, u, v, r0: r, r1: r, sweep })
}

/// A compressed circle's arc between its ends.
fn circle_arc(c: &CCurve, start: P3, end: P3, tolerance: f64) -> Option<Arc> {
    let d = &c.data;
    let at = |k: usize| -> Option<P3> { Some([*d.get(k)?, *d.get(k + 1)?, *d.get(k + 2)?]) };
    if c.flags & PARTICULAR != 0 && c.flags & FULL != 0 {
        // A whole circle: its centre and normal; it starts and ends at the vertex.
        let centre = at(0)?;
        let n = at(3)?;
        if !above(length(n), 1e-12) {
            return None;
        }
        let n = unit(n);
        let mut radial = sub(start, centre);
        radial = sub(radial, scale(n, dot(radial, n)));
        let r = length(radial);
        if !above(r, 0.0) {
            return None;
        }
        let u = scale(radial, 1.0 / r);
        return Some(Arc { centre, u, v: cross(n, u), r0: r, r1: r, sweep: TAU });
    }
    if c.flags & PARTICULAR != 0 {
        // Half a circle: its middle is stored, the centre halfway between the ends; the few
        // whose middle is off the half circle are the circle through the three points.
        let middle = at(0)?;
        let centre = scale(add(start, end), 0.5);
        let r = 0.5 * dist(end, start);
        if !above(r, 0.0) {
            return None;
        }
        if (dist(middle, centre) - r).abs() > (1e-3 * r).max(10.0 * tolerance) {
            return fit_arc(start, middle, end);
        }
        let u = scale(sub(start, centre), 1.0 / r);
        let mut to_middle = sub(middle, centre);
        to_middle = sub(to_middle, scale(u, dot(to_middle, u)));
        let m = length(to_middle);
        if !above(m, 0.0) {
            return None;
        }
        return Some(Arc { centre, u, v: scale(to_middle, 1.0 / m), r0: r, r1: r, sweep: PI });
    }
    // Any other arc: its centre; the short way round unless it passes a half turn.
    let centre = at(0)?;
    let (a, b) = (sub(start, centre), sub(end, centre));
    let (ra, rb) = (length(a), length(b));
    if !(ra > 0.0 && rb > 0.0) {
        return None;
    }
    let (u, e) = (scale(a, 1.0 / ra), scale(b, 1.0 / rb));
    let n = cross(u, e);
    let sin = length(n);
    if sin < 1e-12 {
        return None;
    }
    let theta = sin.atan2(dot(u, e));
    let v = cross(scale(n, 1.0 / sin), u);
    let sweep = if c.flags & OVER_HALF_TURN != 0 { -(TAU - theta) } else { theta };
    Some(Arc { centre, u, v, r0: ra, r1: rb, sweep })
}

/// The turn between samples that keeps a circle of `radius` within `chord`.
fn angular_step(chord: f64, radius: f64) -> f64 {
    if !above(radius, 0.0) || chord >= radius {
        return MAX_TURN;
    }
    (2.0 * (1.0 - chord / radius).clamp(-1.0, 1.0).acos()).min(MAX_TURN)
}

fn sample_arc(arc: &Arc, start: P3, end: P3, chord: f64) -> Vec<P3> {
    let step = angular_step(chord, arc.r0.max(arc.r1));
    let n = ((arc.sweep.abs() / step.max(1e-12)).ceil() as usize).clamp(1, MAX_SAMPLES);
    let mut out: Vec<P3> = (0..=n)
        .map(|i| {
            let f = i as f64 / n as f64;
            let phi = arc.sweep * f;
            let r = arc.r0 + (arc.r1 - arc.r0) * f;
            add(arc.centre, scale(add(scale(arc.u, phi.cos()), scale(arc.v, phi.sin())), r))
        })
        .collect();
    // Exactly the vertices: the faces either side have them too.
    out[0] = start;
    out[n] = end;
    out
}

/// Distance of `p` from the line through `a` and `b`.
fn deviation(a: P3, b: P3, p: P3) -> f64 {
    let ab = sub(b, a);
    let l2 = dot(ab, ab);
    if !above(l2, 0.0) {
        return dist(p, a);
    }
    (dot(cross(ab, sub(p, a)), cross(ab, sub(p, a))) / l2).sqrt()
}

fn straight(p0: P3, p1: P3, p2: P3, p3: P3) -> bool {
    let (d0, d1) = (sub(p1, p0), sub(p3, p2));
    let (l0, l1) = (length(d0), length(d1));
    if !(l0 > 1e-300 && l1 > 1e-300) {
        return true;
    }
    dot(d0, d1) / (l0 * l1) >= MAX_TURN.cos()
}

/// A Bézier piece cut in halves until flat to `chord` and turning little, its end points added.
fn subdivide(p: [P3; 4], depth: usize, chord: f64, out: &mut Vec<P3>) {
    let [p0, p1, p2, p3] = p;
    let flat = deviation(p0, p3, p1) <= chord && deviation(p0, p3, p2) <= chord;
    if depth >= 12 || out.len() >= MAX_SAMPLES || (flat && straight(p0, p1, p2, p3)) {
        out.push(p3);
        return;
    }
    let mid = |a: P3, b: P3| scale(add(a, b), 0.5);
    let (p01, p12, p23) = (mid(p0, p1), mid(p1, p2), mid(p2, p3));
    let (p012, p123) = (mid(p01, p12), mid(p12, p23));
    let m = mid(p012, p123);
    subdivide([p0, p01, p012, m], depth + 1, chord, out);
    subdivide([m, p123, p23, p3], depth + 1, chord, out);
}

/// A Hermite curve: the start, the stored points as steps from the one before, the end, and a
/// tangent at each; between two points a Bézier piece whose control points lie a third of the
/// chord along the tangents' directions.
fn sample_hermite(c: &CCurve, start: P3, end: P3, chord: f64) -> Vec<P3> {
    let d = &c.data;
    let n = d.first().copied().unwrap_or(0.0) as usize;
    if n < 2 || d.len() < 1 + 3 * ((n - 2) + n) {
        return vec![start, end];
    }
    let at = |k: usize| [d[k], d[k + 1], d[k + 2]];
    let mut q = vec![start; n];
    q[n - 1] = end;
    for i in 1..n - 1 {
        q[i] = add(q[i - 1], at(1 + 3 * (i - 1)));
    }
    let tangents_at = 1 + 3 * (n - 2);
    let t: Vec<P3> = (0..n).map(|i| at(tangents_at + 3 * i)).collect();
    let direction = |t: P3, chord: P3| if length(t) > 1e-300 { unit(t) } else { unit(chord) };
    let mut out = vec![q[0]];
    for i in 1..n {
        let span = sub(q[i], q[i - 1]);
        let l = length(span);
        if !above(l, 0.0) {
            continue;
        }
        let b1 = add(q[i - 1], scale(direction(t[i - 1], span), l / 3.0));
        let b2 = sub(q[i], scale(direction(t[i], span), l / 3.0));
        subdivide([q[i - 1], b1, b2, q[i]], 0, chord, &mut out);
        if let Some(last) = out.last_mut() {
            *last = q[i];
        }
    }
    out[0] = start;
    if out.len() == 1 {
        out.push(end);
    }
    if let Some(last) = out.last_mut() {
        *last = end;
    }
    out
}

/// The points of the body's curves, sampled once; sides that no curve stores are added by the
/// faces that deduce them.
struct Sampler<'b> {
    body: &'b CompressedBody,
    chord: f64,
    samples: Vec<Option<Vec<P3>>>,
    /// Deduced sides that are arcs of their face's surface.
    arcs: HashMap<usize, Arc>,
    busy: Vec<bool>,
}

impl<'b> Sampler<'b> {
    fn new(body: &'b CompressedBody, chord: f64) -> Self {
        let n = body.curves.len();
        Self { body, chord, samples: vec![None; n], arcs: HashMap::new(), busy: vec![false; n] }
    }

    fn vertex(&self, v: Option<usize>) -> Option<P3> {
        self.body.vertices.get(v?).copied()
    }

    fn without_ends(c: &CCurve) -> bool {
        matches!(c.kind, CurveKind::Implicit | CurveKind::IsoBoundary) || c.start.is_none() || c.end.is_none()
    }

    fn resolved(&self, id: usize) -> bool {
        self.samples.get(id).is_some_and(Option::is_some)
            || self.body.curves.get(id).is_some_and(|c| !Self::without_ends(c) && c.kind != CurveKind::Composite)
    }

    fn register(&mut self, id: usize, points: Vec<P3>) {
        if let Some(s) = self.samples.get_mut(id) {
            *s = Some(points);
        }
    }

    /// The curve's points, or `None` while it is a side no face has deduced yet.
    fn points(&mut self, id: usize) -> Option<Vec<P3>> {
        if let Some(Some(s)) = self.samples.get(id) {
            return Some(s.clone());
        }
        let c = self.body.curves.get(id)?;
        if Self::without_ends(c) || *self.busy.get(id)? {
            return None;
        }
        let (start, end) = (self.vertex(c.start)?, self.vertex(c.end)?);
        self.busy[id] = true;
        let pts = match c.kind {
            CurveKind::Line => Some(vec![start, end]),
            CurveKind::Circle => {
                Some(circle_arc(c, start, end, self.body.tolerance).map_or_else(|| vec![start, end], |a| sample_arc(&a, start, end, self.chord)))
            }
            CurveKind::Hermite => Some(sample_hermite(c, start, end, self.chord)),
            CurveKind::Composite => self.composite(c, start, end),
            CurveKind::Implicit | CurveKind::IsoBoundary => None,
        };
        self.busy[id] = false;
        if let Some(p) = &pts {
            self.samples[id] = Some(p.clone());
        }
        pts
    }

    /// A composite's members end to end, each turned to go on from where the one before
    /// stopped.
    fn composite(&mut self, c: &CCurve, start: P3, end: P3) -> Option<Vec<P3>> {
        let mut out = vec![start];
        let mut current = start;
        for &m in &c.members {
            let part = self.points(m)?;
            let (Some(&first), Some(&last)) = (part.first(), part.last()) else { continue };
            let forward = dist(first, current) <= dist(last, current);
            if out.len() + part.len() > 4 * MAX_SAMPLES {
                return None;
            }
            if forward {
                out.extend(part.iter().skip(1));
            } else {
                out.extend(part.iter().rev().skip(1));
            }
            current = *out.last()?;
        }
        if out.len() == 1 {
            out.push(end);
        }
        let n = out.len();
        out[n - 1] = end;
        Some(out)
    }

    /// Whether the curve is straight, its ends, and its arc when it is one.
    fn describe(&mut self, id: usize) -> Option<Facts> {
        let c = self.body.curves.get(id)?;
        if c.kind == CurveKind::Line
            && let (Some(s), Some(e)) = (self.vertex(c.start), self.vertex(c.end))
        {
            return Some((true, s, e, None));
        }
        if c.kind == CurveKind::Circle
            && let (Some(s), Some(e)) = (self.vertex(c.start), self.vertex(c.end))
        {
            return Some((false, s, e, Some(circle_arc(c, s, e, self.body.tolerance)?)));
        }
        let pts = self.points(id)?;
        let (start, end) = (*pts.first()?, *pts.last()?);
        if let Some(a) = self.arcs.get(&id) {
            return Some((false, start, end, Some(*a)));
        }
        if pts.len() < 2 {
            return None;
        }
        if pts.len() == 2 {
            return Some((true, start, end, None));
        }
        let ch = sub(end, start);
        let l = length(ch);
        let worst = pts.iter().map(|&p| if l > 0.0 { length(cross(ch, sub(p, start))) / l } else { dist(p, start) }).fold(0.0, f64::max);
        if worst <= 1e-9 * l.max(1e-12) {
            return Some((true, start, end, None));
        }
        Some((false, start, end, Some(fit_arc(start, pts[pts.len() / 2], end)?)))
    }
}

/// Whether a curve is straight, its ends, and its arc when it is one.
type Facts = (bool, P3, P3, Option<Arc>);

/// The surfaces a compressed face can have, with an orthonormal frame (a cylinder's axis may
/// lean: the circle swept along a slanted line).
#[derive(Debug, Clone)]
enum Shape {
    Plane,
    Cylinder(f64),
    /// The apex at the origin; the radius `v tan` at height `v`.
    Cone(f64),
    Sphere(f64),
    Torus(f64, f64),
}

#[derive(Debug, Clone)]
struct Analytic {
    shape: Shape,
    f: Frame,
}

fn frame_at(origin: P3, z: P3, x_hint: P3) -> Frame {
    let zu = unit(z);
    let mut x = sub(x_hint, scale(zu, dot(x_hint, zu)));
    if !above(length(x), 1e-12) {
        let other = if zu[0].abs() < 0.6 { [1.0, 0.0, 0.0] } else { [0.0, 1.0, 0.0] };
        x = sub(other, scale(zu, dot(other, zu)));
    }
    let x = unit(x);
    Frame { o: origin, x, y: cross(zu, x), z: zu }
}

/// `hint + (angle - hint)` wrapped to the nearest turn.
fn near(angle: f64, hint: f64, x: f64, y: f64) -> f64 {
    if x == 0.0 && y == 0.0 {
        return hint;
    }
    hint + wrap(angle - hint)
}

fn wrap(a: f64) -> f64 {
    let a = a % TAU;
    if a > PI {
        a - TAU
    } else if a < -PI {
        a + TAU
    } else {
        a
    }
}

impl Analytic {
    fn point(&self, u: f64, v: f64) -> P3 {
        let (c, s) = (u.cos(), u.sin());
        let f = &self.f;
        let local = match self.shape {
            Shape::Plane => [u, v, 0.0],
            Shape::Cylinder(r) => [r * c, r * s, v],
            Shape::Cone(t) => [v * t * c, v * t * s, v],
            Shape::Sphere(r) => [r * v.cos() * c, r * v.cos() * s, r * v.sin()],
            Shape::Torus(big, small) => {
                let rho = big + small * v.cos();
                [rho * c, rho * s, small * v.sin()]
            }
        };
        f.point(local)
    }

    /// The parameters of `p`, angles taken nearest the hint.
    fn invert(&self, p: P3, hint: [f64; 2]) -> Option<[f64; 2]> {
        let f = &self.f;
        let d = sub(p, f.o);
        let (qx, qy, qz) = (dot(d, f.x), dot(d, f.y), dot(d, f.z));
        let uv = match self.shape {
            Shape::Plane => [qx, qy],
            Shape::Cylinder(_) => {
                // The axis may lean over the plane of x and y: the part along it taken out first.
                let plane = cross(f.x, f.y);
                let lean = dot(f.z, plane);
                if !above(lean.abs(), 1e-12) {
                    return None;
                }
                let v = dot(d, plane) / lean;
                let across = sub(d, scale(f.z, v));
                let (x, y) = (dot(across, f.x), dot(across, f.y));
                [near(y.atan2(x), hint[0], x, y), v]
            }
            Shape::Cone(t) => {
                let v = qz;
                let u = if v * t < 0.0 { near((-qy).atan2(-qx), hint[0], qx, qy) } else { near(qy.atan2(qx), hint[0], qx, qy) };
                [u, v]
            }
            Shape::Sphere(_) => {
                let rho = qx.hypot(qy);
                [near(qy.atan2(qx), hint[0], qx, qy), qz.atan2(rho)]
            }
            Shape::Torus(big, small) => {
                // On a spindle torus (tube wider than the ring) a point near the axis may be on
                // the inner sheet, reached from the far side: the radius taken negative.
                let rho = qx.hypot(qy);
                let off = |rho: f64| (qz.hypot(rho - big) - small).abs();
                let (rho, angle) = if off(-rho) < off(rho) { (-rho, (-qy).atan2(-qx)) } else { (rho, qy.atan2(qx)) };
                let v = qz.atan2(rho - big);
                [near(angle, hint[0], qx, qy), hint[1] + wrap(v - hint[1])]
            }
        };
        uv.iter().all(|x| x.is_finite()).then_some(uv)
    }

    /// The largest steps in u and v that keep chords within `chord` (infinite where straight).
    fn steps(&self, chord: f64, v0: f64, v1: f64) -> (f64, f64) {
        match self.shape {
            Shape::Plane => (f64::INFINITY, f64::INFINITY),
            Shape::Cylinder(r) => (angular_step(chord, r), f64::INFINITY),
            Shape::Cone(t) => (angular_step(chord, v0.abs().max(v1.abs()) * t), f64::INFINITY),
            Shape::Sphere(r) => (angular_step(chord, r), angular_step(chord, r)),
            Shape::Torus(big, small) => (angular_step(chord, big + small), angular_step(chord, small)),
        }
    }

    /// The model's surface, its domain wide enough round the face at `reach` from the origin.
    fn surface(&self, reach: f64, trimmed: bool) -> Surface {
        let (kind, domain) = match self.shape {
            Shape::Plane => (SurfaceKind::Plane, [-reach, -reach, reach, reach]),
            Shape::Cylinder(r) => (SurfaceKind::Cylinder { r }, [0.0, -reach, TAU, reach]),
            Shape::Cone(tan) => (SurfaceKind::Cone { r: 0.0, tan }, [0.0, -reach, TAU, reach]),
            Shape::Sphere(r) => (SurfaceKind::Sphere { r }, [0.0, -0.5 * PI, TAU, 0.5 * PI]),
            // The tube's angle is not wrapped by the cutter: a trimmed face's loops are followed
            // over two turns of it.
            Shape::Torus(major, minor) => (SurfaceKind::Torus { major, minor }, if trimmed { [0.0, -TAU, TAU, TAU] } else { [0.0, 0.0, TAU, TAU] }),
        };
        Surface { kind, frame: self.f, uv: UvParam { swap: false, domain, ua: 1.0, ub: 0.0, va: 1.0, vb: 0.0 } }
    }
}

/// What a face became: its surface (`None`: cannot be drawn), its loops in space, and the
/// domain to cut when it has no loops.
struct Built {
    surface: Option<Surface>,
    /// The analytic surface the loops are taken onto in closed form.
    analytic: Option<Analytic>,
    loops: Vec<Vec<P3>>,
    domain: Option<[f64; 4]>,
}

// One at a time, built and moved once: not worth a box.
#[allow(clippy::large_enum_variant)]
enum Outcome {
    Done(Built),
    /// Needs a side another face deduces.
    Wait,
}

struct Builder<'b> {
    body: &'b CompressedBody,
    s: Sampler<'b>,
    chord: f64,
    centre: P3,
    size: f64,
}

impl Builder<'_> {
    fn reach(&self, origin: P3) -> f64 {
        2.0 * self.size + dist(origin, self.centre)
    }

    fn data(f: &CFace, k: usize) -> Option<P3> {
        Some([*f.data.get(k)?, *f.data.get(k + 1)?, *f.data.get(k + 2)?])
    }

    /// The ends of every side the face has points for.
    fn loop_points(&mut self, f: &CFace) -> Vec<P3> {
        let mut out = Vec::new();
        for l in &f.loops {
            for &c in l {
                let Some(curve) = self.body.curves.get(c) else { continue };
                if let (Some(a), Some(b)) = (self.s.vertex(curve.start), self.s.vertex(curve.end)) {
                    out.extend([a, b]);
                } else if self.s.resolved(c)
                    && let Some(p) = self.s.points(c)
                    && let (Some(&a), Some(&b)) = (p.first(), p.last())
                {
                    out.extend([a, b]);
                }
            }
        }
        out
    }

    fn sides(&mut self, f: &CFace) -> Option<(Facts, Facts)> {
        let l = f.loops.first()?;
        if l.len() < 2 {
            return None;
        }
        Some((self.s.describe(l[0])?, self.s.describe(l[1])?))
    }

    fn line_and_arc(a: Facts, b: Facts) -> Option<((P3, P3), Arc)> {
        match (a.0, b.0) {
            (true, false) => Some(((a.1, a.2), b.3?)),
            (false, true) => Some(((b.1, b.2), a.3?)),
            _ => None,
        }
    }

    /// The surface of a face whose kind stores an analytic one.
    fn analytic(&mut self, f: &CFace) -> Option<Analytic> {
        match f.kind {
            FaceKind::IsoPlane | FaceKind::AnaPlane => self.plane(f),
            FaceKind::IsoCylinder => self.iso_cylinder(f),
            FaceKind::IsoCone => self.iso_cone(f),
            FaceKind::IsoSphere => self.iso_sphere(f),
            FaceKind::IsoTorus => self.iso_torus(f),
            FaceKind::AnaCylinder => self.ana_cylinder_face(f),
            FaceKind::AnaSphere => self.ana_sphere(f),
            FaceKind::AnaTorus => self.ana_torus(f),
            FaceKind::AnaCone => self.ana_cone(f),
            FaceKind::IsoNurbs | FaceKind::AnaNurbs | FaceKind::AnaGeneric => None,
        }
    }

    fn plane(&mut self, f: &CFace) -> Option<Analytic> {
        let (dx, dy) = (*f.data.first()?, *f.data.get(1)?);
        let mut nz = (1.0 - dx * dx - dy * dy).max(0.0).sqrt();
        if *f.data.get(2)? == 0.0 {
            nz = -nz;
        }
        // Through the first vertex of the loop.
        let o = *self.loop_points(f).first()?;
        Some(Analytic { shape: Shape::Plane, f: frame_at(o, [dx, dy, nz], [1.0, 0.0, 0.0]) })
    }

    fn iso_cylinder(&mut self, f: &CFace) -> Option<Analytic> {
        let (a, b) = self.sides(f)?;
        let ((s, e), arc) = Self::line_and_arc(a, b)?;
        let dir = unit(sub(e, s));
        let n = arc.normal();
        if !(length(sub(e, s)) > 0.0 && dot(dir, n).abs() > 1e-6) {
            return None;
        }
        let z = if dot(dir, n) > 0.0 { dir } else { scale(dir, -1.0) };
        Some(Analytic { shape: Shape::Cylinder(arc.radius()), f: Frame { o: arc.centre, x: arc.u, y: arc.v, z } })
    }

    fn iso_cone(&mut self, f: &CFace) -> Option<Analytic> {
        let (a, b) = self.sides(f)?;
        let ((s, e), arc) = Self::line_and_arc(a, b)?;
        // The apex: where the generator meets the axis.
        let n = arc.normal();
        let (d, w) = (sub(e, s), sub(s, arc.centre));
        let (dd, dn, ddw, nw) = (dot(d, d), dot(d, n), dot(d, w), dot(n, w));
        let den = dd - dn * dn;
        if !above(den.abs(), 1e-12 * dd) {
            return None;
        }
        let sp = (dn * nw - ddw) / den;
        let t = (dd * nw - dn * ddw) / den;
        let (on_line, on_axis) = (add(s, scale(d, sp)), add(arc.centre, scale(n, t)));
        let apex = scale(add(on_line, on_axis), 0.5);
        let reach = dd.sqrt() + arc.r0;
        if dist(on_line, on_axis) > 1e-3 * reach {
            return None;
        }
        let height = dot(sub(arc.centre, apex), n);
        if !above(height.abs(), 1e-12 * reach) {
            return None;
        }
        let z = if height > 0.0 { n } else { scale(n, -1.0) };
        Some(Analytic { shape: Shape::Cone(arc.radius() / height.abs()), f: frame_at(apex, z, arc.u) })
    }

    fn iso_sphere(&mut self, f: &CFace) -> Option<Analytic> {
        let (a, b) = self.sides(f)?;
        let (aa, ba) = (a.3?, b.3?);
        if a.0 || b.0 {
            return None;
        }
        // The lines through each circle's centre square to its plane meet at the centre.
        let (n1, n2) = (aa.normal(), ba.normal());
        let w = sub(aa.centre, ba.centre);
        let (b12, d1, d2) = (dot(n1, n2), dot(n1, w), dot(n2, w));
        let den = 1.0 - b12 * b12;
        let centre = if den.abs() > 1e-9 {
            let s = (b12 * d2 - d1) / den;
            let t = (d2 - b12 * d1) / den;
            scale(add(add(aa.centre, scale(n1, s)), add(ba.centre, scale(n2, t))), 0.5)
        } else if length(w) < 1e-9 * aa.r0.max(1e-12) {
            aa.centre
        } else {
            return None;
        };
        let r = dist(a.1, centre);
        if !above(r, 0.0) {
            return None;
        }
        // The pole is the normal of the smaller circle (the parallel).
        let (axis, x) = if aa.r0 <= ba.r0 { (n1, aa.u) } else { (n2, ba.u) };
        Some(Analytic { shape: Shape::Sphere(r), f: frame_at(centre, axis, x) })
    }

    fn iso_torus(&mut self, f: &CFace) -> Option<Analytic> {
        let (a, b) = self.sides(f)?;
        if a.0 || b.0 {
            return None;
        }
        let (pa, ma) = if *f.data.first()? != 0.0 { (a.3?, b.3?) } else { (b.3?, a.3?) };
        let axis = pa.normal();
        let to_core = sub(ma.centre, pa.centre);
        let along = dot(to_core, axis);
        let radial = sub(to_core, scale(axis, along));
        let (big, small) = (length(radial), ma.radius());
        let x = if big > 1e-12 { scale(radial, 1.0 / big) } else { pa.u };
        Some(Analytic { shape: Shape::Torus(big, small), f: frame_at(add(pa.centre, scale(axis, along)), axis, x) })
    }

    fn ana_cylinder_face(&mut self, f: &CFace) -> Option<Analytic> {
        let (o, dir) = (Self::data(f, 0)?, Self::data(f, 3)?);
        let pts = self.loop_points(f);
        self.ana_cylinder(o, dir, &pts)
    }

    fn ana_sphere(&mut self, f: &CFace) -> Option<Analytic> {
        let c = Self::data(f, 0)?;
        let p = *self.loop_points(f).first()?;
        let r = dist(p, c);
        (r > 0.0).then(|| Analytic { shape: Shape::Sphere(r), f: frame_at(c, [0.0, 0.0, 1.0], [1.0, 0.0, 0.0]) })
    }

    fn ana_torus(&mut self, f: &CFace) -> Option<Analytic> {
        let (c, x, y) = (Self::data(f, 0)?, Self::data(f, 3)?, Self::data(f, 6)?);
        let (big, small) = (length(x), length(y));
        let z = cross(x, y);
        (big > 0.0 && small > 0.0 && dot(z, z) > 1e-24).then(|| Analytic { shape: Shape::Torus(big, small), f: frame_at(c, z, x) })
    }

    fn ana_cone(&mut self, f: &CFace) -> Option<Analytic> {
        let (axis_point, apex) = (Self::data(f, 0)?, Self::data(f, 3)?);
        let dir = sub(axis_point, apex);
        let pts = self.loop_points(f);
        if !above(length(dir), 0.0) || pts.is_empty() {
            return None;
        }
        if length(dir) > 1e4 * self.size {
            // An apex out of all reach (a cone of no angle, its apex a million metres
            // off): the cylinder it is.
            return self.ana_cylinder(axis_point, dir, &pts);
        }
        // The half angle of the loop vertex furthest from the axis.
        let mut axis = unit(dir);
        let (mut best, mut height, mut furthest) = (-1.0, 0.0, apex);
        for &p in &pts {
            let d = sub(p, apex);
            let along = dot(d, axis);
            let away = (dot(d, d) - along * along).max(0.0).sqrt();
            if away > best {
                (best, height, furthest) = (away, along, p);
            }
        }
        if !(best > 0.0 && height.abs() > 1e-12 * best.max(1e-12)) {
            return None;
        }
        if height < 0.0 {
            axis = scale(axis, -1.0);
        }
        Some(Analytic { shape: Shape::Cone(best / height.abs()), f: frame_at(apex, axis, sub(furthest, apex)) })
    }

    /// A cylinder about the line through `o` along `dir`, of the loop points' mean distance.
    fn ana_cylinder(&self, o: P3, dir: P3, pts: &[P3]) -> Option<Analytic> {
        if !above(length(dir), 0.0) || pts.is_empty() {
            return None;
        }
        let axis = unit(dir);
        let r = pts
            .iter()
            .map(|&p| {
                let d = sub(p, o);
                length(sub(d, scale(axis, dot(d, axis))))
            })
            .sum::<f64>()
            / pts.len() as f64;
        (r > 0.0).then(|| Analytic { shape: Shape::Cylinder(r), f: frame_at(o, axis, sub(pts[0], o)) })
    }

    /// Whether a side of the face is one no face has deduced yet.
    fn waits(&self, f: &CFace) -> bool {
        f.loops
            .iter()
            .flatten()
            .any(|&c| self.body.curves.get(c).is_some_and(|k| matches!(k.kind, CurveKind::Implicit | CurveKind::IsoBoundary)) && !self.s.resolved(c))
    }

    fn face(&mut self, f: &CFace) -> Outcome {
        match f.kind {
            FaceKind::IsoNurbs => return Outcome::Done(self.iso_nurbs(f)),
            FaceKind::AnaNurbs | FaceKind::AnaGeneric => {
                let surface = match f.kind {
                    FaceKind::AnaNurbs => f.surface.and_then(|i| self.body.nurbs.get(i)).map(|n| nurbs_surface(n.surface.clone())),
                    _ => f.surface.and_then(|i| self.body.generic.get(i)).filter(|s| !matches!(s.kind, SurfaceKind::Unsupported(_))).cloned(),
                };
                return self.trimmed(f, surface);
            }
            _ => {}
        }
        let Some(a) = self.analytic(f) else {
            return if self.waits(f) {
                Outcome::Wait
            } else {
                Outcome::Done(Built { surface: None, analytic: None, loops: Vec::new(), domain: None })
            };
        };
        if f.kind.iso() && !self.iso_sides(f, &a) {
            return if self.waits(f) {
                Outcome::Wait
            } else {
                Outcome::Done(Built { surface: None, analytic: None, loops: Vec::new(), domain: None })
            };
        }
        let trimmed = !f.loops.is_empty();
        let surface = a.surface(self.reach(a.f.o), trimmed);
        if !trimmed {
            // A whole sphere or torus (anything else unbounded is not drawn).
            let whole = matches!(a.shape, Shape::Sphere(_) | Shape::Torus(..));
            return Outcome::Done(Built {
                domain: whole.then_some(surface.uv.domain),
                surface: whole.then_some(surface),
                analytic: None,
                loops: Vec::new(),
            });
        }
        match self.trimmed(f, Some(surface)) {
            Outcome::Done(mut x) => {
                let a = match turned_sphere(&a, &x.loops) {
                    Some(t) => {
                        x.surface = x.surface.is_some().then(|| t.surface(self.reach(t.f.o), true));
                        t
                    }
                    None => a,
                };
                x.analytic = Some(a);
                Outcome::Done(x)
            }
            w => w,
        }
    }

    fn trimmed(&mut self, f: &CFace, surface: Option<Surface>) -> Outcome {
        if f.loops.is_empty() {
            let domain = surface.as_ref().and_then(Surface::domain);
            return Outcome::Done(Built { surface: domain.and(surface), analytic: None, loops: Vec::new(), domain });
        }
        let mut loops = Vec::with_capacity(f.loops.len());
        for l in &f.loops {
            match self.chain(l) {
                Some(p) => loops.push(p),
                None if self.waits(f) => return Outcome::Wait,
                None => return Outcome::Done(Built { surface: None, analytic: None, loops: Vec::new(), domain: None }),
            }
        }
        let surface = match surface {
            Some(Surface { kind: SurfaceKind::Nurbs(n), .. }) => Some(nurbs_surface(swept(n, &loops, self.chord))),
            s => s,
        };
        Outcome::Done(Built { surface, analytic: None, loops, domain: None })
    }

    /// An iso NURBS face is its whole patch; the sides it does not store are its natural
    /// boundaries, cut from the patch for the faces that name them.
    fn iso_nurbs(&mut self, f: &CFace) -> Built {
        let Some(n) = f.surface.and_then(|i| self.body.nurbs.get(i)) else {
            return Built { surface: None, analytic: None, loops: Vec::new(), domain: None };
        };
        let s = nurbs_surface(n.surface.clone());
        let Some(d) = s.domain() else { return Built { surface: None, analytic: None, loops: Vec::new(), domain: None } };
        // Boundaries 0 = u min, 1 = v min, 2 = u max, 3 = v max: the first side on the one the
        // first two flags name, the others following in the order the third gives.
        let flag = |k: usize| f.data.get(k).is_some_and(|x| *x != 0.0);
        let first = usize::from(flag(0)) + 2 * usize::from(flag(1));
        let cycle: [usize; 4] = if flag(2) { [0, 1, 2, 3] } else { [0, 3, 2, 1] };
        let at = cycle.iter().position(|&c| c == first).unwrap_or(0);
        if let Some(l) = f.loops.first() {
            for (k, &c) in l.iter().enumerate().take(4) {
                let own = self.body.curves.get(c).is_some_and(|c| c.start.is_some() && c.end.is_some());
                if own || self.s.resolved(c) {
                    continue;
                }
                // The rule above, unless the side's two corner vertices are stored: then the
                // boundary that passes nearest them, from one to the other (a face may be a
                // part of its patch).
                let corners = [k, (k + 1) % 4].map(|j| f.vertices.get(j).copied().flatten().and_then(|v| self.body.vertices.get(v).copied()));
                let pts = match corners {
                    [Some(a), Some(b)] => (0..4)
                        .map(|loc| boundary(&s, d, loc, self.chord))
                        .filter_map(|pts| {
                            let (ia, da) = nearest(&pts, a)?;
                            let (ib, db) = nearest(&pts, b)?;
                            Some((da.max(db), ia, ib, pts))
                        })
                        .min_by(|x, y| x.0.total_cmp(&y.0))
                        .map(|(_, ia, ib, pts)| {
                            let mut piece: Vec<P3> = if ia <= ib { pts[ia..=ib].to_vec() } else { pts[ib..=ia].iter().rev().copied().collect() };
                            if piece.len() < 2 {
                                piece = vec![a, b];
                            }
                            let n = piece.len();
                            piece[0] = a;
                            piece[n - 1] = b;
                            piece
                        }),
                    _ => None,
                };
                let pts = pts.unwrap_or_else(|| boundary(&s, d, cycle[(at + k) % 4], self.chord));
                self.s.register(c, pts);
            }
        }
        // A face whose corners are not its patch's is cut out of it by its sides.
        let patch: Vec<P3> = (0..4).flat_map(|l| boundary_ends(&s, d, l)).flatten().collect();
        let inside = f.vertices.iter().flatten().filter_map(|&v| self.body.vertices.get(v)).any(|&v| patch.iter().all(|&c| dist(c, v) > self.chord));
        if inside {
            return match self.trimmed(f, Some(s)) {
                Outcome::Done(x) => x,
                Outcome::Wait => Built { surface: None, analytic: None, loops: Vec::new(), domain: None },
            };
        }
        Built { surface: Some(s), analytic: None, loops: Vec::new(), domain: Some(d) }
    }

    /// Sides 3 and 4 of an iso face that the file leaves to be deduced: the lines of constant
    /// parameter that close the rectangle the first two begin, through the vertex they share.
    fn iso_sides(&mut self, f: &CFace, a: &Analytic) -> bool {
        let Some(l) = f.loops.first() else { return false };
        if l.len() != 4 {
            return false;
        }
        let open = |s: &Self, c: usize| s.body.curves.get(c).is_some_and(|k| k.kind == CurveKind::Implicit) && !s.s.resolved(c);
        let (third_open, fourth_open) = (open(self, l[2]), open(self, l[3]));
        if !third_open && !fourth_open {
            return true;
        }
        let (Some(s1), Some(s2)) = (self.s.points(l[0]), self.s.points(l[1])) else { return false };
        let (Some(&s1a), Some(&s1b), Some(&s2a), Some(&s2b)) = (s1.first(), s1.last(), s2.first(), s2.last()) else { return false };
        // A, B, C: the first side from A to B, the second from B to C.
        let first_forward = dist(s1b, s2a).min(dist(s1b, s2b)) <= dist(s1a, s2a).min(dist(s1a, s2b));
        let (pa, pb) = if first_forward { (s1a, s1b) } else { (s1b, s1a) };
        let second_forward = dist(s2a, pb) <= dist(s2b, pb);
        let pc = if second_forward { s2b } else { s2a };
        let pd = if let Some(v) = f.vertices.first().copied().flatten().and_then(|v| self.body.vertices.get(v).copied()) {
            v
        } else if !fourth_open {
            let Some(s4) = self.s.points(l[3]) else { return false };
            let (Some(&x), Some(&y)) = (s4.first(), s4.last()) else { return false };
            if dist(x, pa) <= dist(y, pa) { y } else { x }
        } else if !third_open {
            let Some(s3) = self.s.points(l[2]) else { return false };
            let (Some(&x), Some(&y)) = (s3.first(), s3.last()) else { return false };
            if dist(x, pc) <= dist(y, pc) { y } else { x }
        } else {
            return false;
        };
        // A rectangle in the parameters: the first side by (du1, dv1) from A to B, the second by
        // (du2, dv2) from B to C, the third back by the first, the fourth back by the second.
        let Some(uva) = a.invert(pa, [0.0, 0.0]) else { return false };
        let uvb = walk(a, &s1, first_forward, uva);
        let uvc = walk(a, &s2, second_forward, uvb);
        let (du1, dv1, du2, dv2) = (uvb[0] - uva[0], uvb[1] - uva[1], uvc[0] - uvb[0], uvc[1] - uvb[1]);
        let uvd = [uvc[0] - du1, uvc[1] - dv1];
        if third_open {
            let pts = self.parameter_line(a, pc, pd, uvc, uvd);
            self.s.register(l[2], pts);
            self.describe_arc(l[2], a, pc, pd, uvc, uvd);
        }
        if fourth_open {
            let end = [uvd[0] - du2, uvd[1] - dv2];
            let pts = self.parameter_line(a, pd, pa, uvd, end);
            self.s.register(l[3], pts);
            self.describe_arc(l[3], a, pd, pa, uvd, end);
        }
        true
    }

    fn parameter_line(&self, a: &Analytic, from: P3, to: P3, p0: [f64; 2], p1: [f64; 2]) -> Vec<P3> {
        let (su, sv) = a.steps(self.chord, p0[1].min(p1[1]), p0[1].max(p1[1]));
        let by = |d: f64, s: f64| if s.is_infinite() { 1.0 } else { (d.abs() / s).ceil() };
        let wanted = by(p1[0] - p0[0], su).max(by(p1[1] - p0[1], sv));
        let n = if wanted > 1.0 { (wanted as usize).min(MAX_SAMPLES) } else { 1 };
        let mut out: Vec<P3> = (0..=n)
            .map(|i| {
                let t = i as f64 / n as f64;
                a.point(p0[0] + (p1[0] - p0[0]) * t, p0[1] + (p1[1] - p0[1]) * t)
            })
            .collect();
        out[0] = from;
        out[n] = to;
        out
    }

    /// A deduced side that turns round an axis is an arc: kept, since a face built from it (a
    /// torus from its meridian) needs the circle however few points it has.
    fn describe_arc(&mut self, c: usize, a: &Analytic, from: P3, to: P3, p0: [f64; 2], p1: [f64; 2]) {
        if matches!(a.shape, Shape::Plane) {
            return;
        }
        let h = 1e-6;
        let q = a.point(p0[0], p0[1]);
        let du = length(sub(a.point(p0[0] + h, p0[1]), q)) / h;
        let dv = length(sub(a.point(p0[0], p0[1] + h), q)) / h;
        let (along_u, along_v) = ((p1[0] - p0[0]).abs() * du, (p1[1] - p0[1]).abs() * dv);
        let turns_u = along_v <= 1e-3 * along_u;
        let turns_v = along_u <= 1e-3 * along_v && matches!(a.shape, Shape::Sphere(_) | Shape::Torus(..));
        if !turns_u && !turns_v {
            return;
        }
        let middle = if turns_u { a.point(0.5 * (p0[0] + p1[0]), p0[1]) } else { a.point(p0[0], 0.5 * (p0[1] + p1[1])) };
        if let Some(arc) = fit_arc(from, middle, to) {
            self.s.arcs.insert(c, arc);
        }
    }

    /// A loop's sides end to end. The sides are in no set order: from the first, each time the
    /// unused side with an end nearest where the loop has got to. A whole circle's points say
    /// nothing of which way round it runs: in a loop of two or more, they run opposite ways (the
    /// wall of a cylinder: round the bottom, up, back round the top, down).
    fn chain(&mut self, curves: &[usize]) -> Option<Vec<P3>> {
        if curves.is_empty() || curves.len() > 20_000 {
            return None;
        }
        let sides: Vec<Vec<P3>> = curves.iter().map(|&c| self.s.points(c)).collect::<Option<_>>()?;
        if sides.iter().any(Vec::is_empty) {
            return None;
        }
        let closed = |s: &[P3]| s.len() > 2 && s.first().zip(s.last()).is_some_and(|(a, b)| dist(*a, *b) <= 1e-9 * self.chord.max(1.0));
        let seam = sides.iter().filter(|s| closed(s)).count() >= 2;
        let close = 10.0 * self.chord;
        let mut used = vec![false; sides.len()];
        used[0] = true;
        let nearest = |used: &[bool], from: P3| -> (f64, usize, bool) {
            let mut best = (f64::MAX, usize::MAX, true);
            for (k, s) in sides.iter().enumerate() {
                if used[k] {
                    continue;
                }
                let (ds, de) = (dist(s[0], from), dist(s[s.len() - 1], from));
                if ds < best.0 {
                    best = (ds, k, true);
                }
                if de < best.0 {
                    best = (de, k, false);
                }
            }
            best
        };
        let first = &sides[0];
        let mut forward = sides.len() == 1 || nearest(&used, first[first.len() - 1]).0 <= nearest(&used, first[0]).0;
        let mut turn = true;
        if seam && closed(first) {
            forward = true;
            turn = false;
        }
        let mut out: Vec<P3> = if forward { first.clone() } else { first.iter().rev().copied().collect() };
        for _ in 1..sides.len() {
            let (gap, next, mut along) = nearest(&used, *out.last()?);
            if gap > close || next == usize::MAX {
                return None;
            }
            used[next] = true;
            let side = &sides[next];
            if seam && closed(side) {
                along = turn;
                turn = !turn;
            }
            if along {
                out.extend(side.iter().skip(1));
            } else {
                out.extend(side.iter().rev().skip(1));
            }
        }
        (dist(*out.last()?, out[0]) <= close).then_some(out)
    }
}

/// Follows a side from its first point (or last) in the parameters, a point at a time.
fn walk(a: &Analytic, side: &[P3], forward: bool, mut uv: [f64; 2]) -> [f64; 2] {
    let n = side.len();
    for i in 1..n {
        let p = if forward { side[i] } else { side[n - 1 - i] };
        if let Some(q) = a.invert(p, uv) {
            uv = q;
        }
    }
    uv
}

/// A sphere turned so that its pole is on the far side from the face's loops: a face near a
/// pole is a tangle in the parameters (every direction is one there). `None` when the loops
/// spread round the sphere or it is not one.
fn turned_sphere(a: &Analytic, loops: &[Vec<P3>]) -> Option<Analytic> {
    let Shape::Sphere(r) = a.shape else { return None };
    let (mut sum, mut count) = ([0.0; 3], 0usize);
    for &p in loops.iter().flatten() {
        let d = sub(p, a.f.o);
        if length(d) > 0.0 {
            sum = add(sum, unit(d));
            count += 1;
        }
    }
    let mean = length(sum);
    if count == 0 || mean < 0.2 * count as f64 {
        return None;
    }
    let to_face = scale(sum, 1.0 / mean);
    let other = if to_face[0].abs() < 0.6 { [1.0, 0.0, 0.0] } else { [0.0, 1.0, 0.0] };
    Some(Analytic { shape: Shape::Sphere(r), f: frame_at(a.f.o, cross(to_face, other), to_face) })
}

/// A sheet of degree 1 with two rows in v that are one: swept from a profile whose sweep was
/// lost (stored at its far end). The face's points lie off the profile along one direction:
/// the sheet is the profile swept along it over the stretch they cover. Else the surface as it is.
fn swept(n: NurbsSurface, loops: &[Vec<P3>], chord: f64) -> NurbsSurface {
    if n.dv != 1 || n.nv != 2 || n.points.len() != 2 * n.nu {
        return n;
    }
    if (0..n.nu).any(|i| dist(n.points[2 * i], n.points[2 * i + 1]) > chord) {
        return n;
    }
    // The profile as a fine polyline, each point's offset from its nearest point on it.
    let Some([u0, v0, u1, _]) = n.domain() else { return n };
    let steps = 64 * n.nu.max(2);
    let profile: Vec<P3> = (0..=steps).filter_map(|i| n.point(u0 + (u1 - u0) * i as f64 / steps as f64, v0)).collect();
    if profile.len() < 2 {
        return n;
    }
    let offset = |p: P3| -> P3 {
        let mut best = (f64::MAX, [0.0; 3]);
        for w in profile.windows(2) {
            let (a, b) = (w[0], w[1]);
            let ab = sub(b, a);
            let l2 = dot(ab, ab);
            let t = if l2 > 0.0 { (dot(sub(p, a), ab) / l2).clamp(0.0, 1.0) } else { 0.0 };
            let o = sub(p, add(a, scale(ab, t)));
            let d = length(o);
            if d < best.0 {
                best = (d, o);
            }
        }
        best.1
    };
    let offsets: Vec<P3> = loops.iter().flatten().map(|&p| offset(p)).collect();
    let longest = offsets.iter().copied().fold([0.0; 3], |a, o| if length(o) > length(a) { o } else { a });
    let reach = length(longest);
    if !above(reach, chord) {
        return n;
    }
    let way = scale(longest, 1.0 / reach);
    let (mut near, mut far) = (f64::MAX, f64::MIN);
    for &o in &offsets {
        let along = dot(o, way);
        if dist(o, scale(way, along)) > 5.0 * chord {
            return n;
        }
        near = near.min(along);
        far = far.max(along);
    }
    let (near, far) = (near - chord, far + chord);
    let mut m = n;
    for i in 0..m.nu {
        let p = m.points[2 * i];
        m.points[2 * i] = add(p, scale(way, near));
        m.points[2 * i + 1] = add(p, scale(way, far));
    }
    if let Some(w) = m.weights.as_mut() {
        for i in 0..m.nu {
            w[2 * i + 1] = w[2 * i];
        }
    }
    m.kv = vec![0.0, 0.0, 1.0, 1.0];
    m
}

fn nurbs_surface(n: NurbsSurface) -> Surface {
    let uv = UvParam { swap: false, domain: [f64::NAN; 4], ua: 1.0, ub: 0.0, va: 1.0, vb: 0.0 };
    Surface { kind: SurfaceKind::Nurbs(n), frame: Frame::IDENTITY, uv }
}

/// The index of the point of `pts` nearest `p`, and how far it is.
fn nearest(pts: &[P3], p: P3) -> Option<(usize, f64)> {
    pts.iter().map(|&q| dist(q, p)).enumerate().min_by(|a, b| a.1.total_cmp(&b.1))
}

/// The ends of a natural boundary of a patch.
fn boundary_ends(s: &Surface, d: [f64; 4], location: usize) -> [Option<P3>; 2] {
    match location {
        0 => [s.point(d[0], d[1]), s.point(d[0], d[3])],
        1 => [s.point(d[0], d[1]), s.point(d[2], d[1])],
        2 => [s.point(d[2], d[1]), s.point(d[2], d[3])],
        _ => [s.point(d[0], d[3]), s.point(d[2], d[3])],
    }
}

/// A natural boundary of a patch (0 = u min, 1 = v min, 2 = u max, 3 = v max), sampled finely
/// enough for `chord`.
fn boundary(s: &Surface, d: [f64; 4], location: usize, chord: f64) -> Vec<P3> {
    let along_v = location == 0 || location == 2;
    let fixed = [d[0], d[1], d[2], d[3]][location];
    let (lo, hi) = if along_v { (d[1], d[3]) } else { (d[0], d[2]) };
    let at = |t: f64| if along_v { s.point(fixed, t) } else { s.point(t, fixed) };
    // Steps from the sag of a trial sampling, as the cutter takes them.
    const TRIAL: usize = 32;
    let mut worst: f64 = 0.0;
    for i in 0..TRIAL {
        let (a, b) = (lo + (hi - lo) * i as f64 / TRIAL as f64, lo + (hi - lo) * (i + 1) as f64 / TRIAL as f64);
        if let (Some(pa), Some(pb), Some(pm)) = (at(a), at(b), at(0.5 * (a + b))) {
            worst = worst.max(dist(pm, scale(add(pa, pb), 0.5)));
        }
    }
    let n = if worst <= chord { TRIAL } else { ((TRIAL as f64 * (worst / chord).sqrt()).ceil() as usize).clamp(TRIAL, MAX_SAMPLES) };
    (0..=n).filter_map(|i| at(lo + (hi - lo) * i as f64 / n as f64)).collect()
}

/// Cuts a compressed body into triangles (the context's `scale` applied), as
/// [`crate::mesh::body_mesh`] does an ordinary one.
pub(crate) fn body_mesh(body: &CompressedBody, scale_by: f64, allowance: &mut usize) -> BodyMesh {
    let repaired = in_body_units(body, scale_by);
    let body = repaired.as_ref().unwrap_or(body);
    let (mut lo, mut hi) = ([f64::INFINITY; 3], [f64::NEG_INFINITY; 3]);
    for p in &body.vertices {
        for k in 0..3 {
            lo[k] = lo[k].min(p[k]);
            hi[k] = hi[k].max(p[k]);
        }
    }
    let size = if lo[0] <= hi[0] { length(sub(hi, lo)) } else { 0.0 };
    let size = if size.is_finite() && size > 0.0 { size } else { 1.0 };
    let centre = if lo[0] <= hi[0] { scale(add(lo, hi), 0.5) } else { [0.0; 3] };
    let chord = (size * CHORD_SHARE).max(body.tolerance.abs() * 10.0).max(f64::MIN_POSITIVE);
    let mut b = Builder { body, s: Sampler::new(body, chord), chord, centre, size };

    let mut built: Vec<Option<Built>> = (0..body.faces.len()).map(|_| None).collect();
    for pass in 0..MAX_PASSES {
        let mut waiting = false;
        let mut progress = false;
        for (i, f) in body.faces.iter().enumerate() {
            if built[i].is_some() {
                continue;
            }
            match b.face(f) {
                Outcome::Done(x) => {
                    built[i] = Some(x);
                    progress = true;
                }
                Outcome::Wait if pass + 1 < MAX_PASSES => waiting = true,
                Outcome::Wait => built[i] = Some(Built { surface: None, analytic: None, loops: Vec::new(), domain: None }),
            }
        }
        if !waiting || !progress {
            break;
        }
    }

    // As an ordinary body: one shell of the faces, each loop one edge of its points.
    let mut ctx = Context { tolerance: body.tolerance, scale: scale_by, ..Context::default() };
    let mut faces = Vec::with_capacity(body.faces.len());
    for (f, x) in body.faces.iter().zip(built) {
        let x = x.unwrap_or(Built { surface: None, analytic: None, loops: Vec::new(), domain: None });
        // The hint goes on from loop to loop: an angle of the next loop is taken in the same
        // turn (two rings round a torus's tube either side of its seam).
        let mut hint = [0.0, 0.0];
        let surface = x.surface.map(|s| {
            ctx.surfaces.push(s);
            ctx.surfaces.len() - 1
        });
        let mut loops = Vec::with_capacity(x.loops.len());
        for points in x.loops {
            let n = points.len();
            let curve = Curve::Polyline { frame: Frame::IDENTITY, p: Param { lo: 0.0, hi: 1.0, a: 1.0, b: 0.0 }, points };
            let edge = push(&mut ctx, Topo::Edge { curve: (n >= 2).then_some(curve), trim: None, start: None, end: None });
            // On an analytic surface the loop's parameters are found in closed form, each angle
            // the turn nearest the point before.
            let uv = x.analytic.as_ref().and_then(|a| {
                let mut out = Vec::with_capacity(n);
                let mut h = hint;
                for &p in loop_points(&ctx, edge)? {
                    h = a.invert(p, h)?;
                    out.push([h[0], h[1], 0.0]);
                }
                hint = h;
                Some(Curve::Polyline { frame: Frame::IDENTITY, p: Param { lo: 0.0, hi: 1.0, a: 1.0, b: 0.0 }, points: out })
            });
            let coedge = push(&mut ctx, Topo::CoEdge { edge: Some(edge), uv, reversed: false });
            loops.push(push(&mut ctx, Topo::Loop { coedges: vec![coedge] }));
        }
        // A face with loops but none drawn is left without a surface: it is missing.
        let surface = if loops.is_empty() && x.domain.is_none() { None } else { surface };
        let face = push(&mut ctx, Topo::Face { surface, domain: x.domain, loops });
        faces.push((face, f.with_shell));
    }
    let shell = push(&mut ctx, Topo::Shell { faces });
    let connex = push(&mut ctx, Topo::Connex { shells: vec![shell] });
    let brep = Body::Brep { connex: vec![connex] };
    mesh::body_mesh_with_chord(&ctx, &brep, chord, allowance)
}

fn loop_points(ctx: &Context, edge: usize) -> Option<&[P3]> {
    match ctx.topology.get(edge) {
        Some(Topo::Edge { curve: Some(Curve::Polyline { points, .. }), .. }) => Some(points),
        _ => None,
    }
}

/// Some writers store a few points of a body (the vertex of a whole circle and the circle with
/// it) in the file's units instead of the body's, so `scale` times too far out: a part of
/// 6 mm with one face 2.5 m across. A vertex far out of the box most of the body's vertices are
/// in, which taken back by `scale` is inside it, is taken back, with the curves that end at it.
fn in_body_units(body: &CompressedBody, factor: f64) -> Option<CompressedBody> {
    if !(factor.is_finite() && factor > 10.0) || body.vertices.len() < 8 {
        return None;
    }
    // The box of the vertices on each axis, the outer tenth at either end left out.
    let mut lo = [0.0; 3];
    let mut hi = [0.0; 3];
    for k in 0..3 {
        let mut c: Vec<f64> = body.vertices.iter().map(|p| p[k]).collect();
        c.sort_by(f64::total_cmp);
        let cut = c.len().div_ceil(10);
        lo[k] = c[cut];
        hi[k] = c[c.len() - 1 - cut];
    }
    let size = length(sub(hi, lo)).max(body.tolerance * 100.0);
    let within = |p: P3, by: f64| (0..3).all(|k| p[k] >= lo[k] - by && p[k] <= hi[k] + by);
    let out: Vec<bool> = body.vertices.iter().map(|&p| !within(p, 100.0 * size) && within(scale(p, 1.0 / factor), 10.0 * size)).collect();
    if !out.iter().any(|&o| o) {
        return None;
    }
    let mut b = body.clone();
    for (p, &o) in b.vertices.iter_mut().zip(&out) {
        if o {
            *p = scale(*p, 1.0 / factor);
        }
    }
    let moved = |v: Option<usize>| v.is_some_and(|v| out.get(v).copied().unwrap_or(false));
    for c in &mut b.curves {
        if !(moved(c.start) || moved(c.end)) {
            continue;
        }
        // Every number the curve stores is a position or a step, but a whole circle's normal.
        let keep = if c.kind == CurveKind::Circle && c.flags & FULL != 0 { 3..6 } else { 0..0 };
        let skip_count = usize::from(c.kind == CurveKind::Hermite);
        for (i, x) in c.data.iter_mut().enumerate() {
            if !keep.contains(&i) && i >= skip_count {
                *x /= factor;
            }
        }
    }
    Some(b)
}

fn push(ctx: &mut Context, t: Topo) -> usize {
    ctx.topology.push(t);
    ctx.topology.len() - 1
}
