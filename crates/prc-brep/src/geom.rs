//! Points of curves and surfaces at their stored parameters [WD 7.10, 7.11].
//!
//! Each kind is evaluated in its canonical form at its implicit parameters, then placed by its
//! frame. The canonical forms of the analytic surfaces are those Caly.Rendering.Scene3D (MIT)
//! checked on its corpus; the Blend01 rule and its clamping are Adobe Acrobat's, as Datalogics'
//! test files of December 2026 show them (see `blend01`).

use crate::model::{Curve, Frame, NurbsCurve, NurbsSurface, P3, Surface, SurfaceKind, add, cross, length, scale, sub, unit};

impl Curve {
    /// The parameter range the curve is defined on.
    pub(crate) fn range(&self) -> Option<(f64, f64)> {
        let r = match self {
            Curve::Line { p, .. }
            | Curve::Ellipse { p, .. }
            | Curve::Parabola { p, .. }
            | Curve::Hyperbola { p, .. }
            | Curve::Polyline { p, .. }
            | Curve::Composite { p, .. }
            | Curve::OnSurface { p, .. }
            | Curve::Offset { p, .. } => (p.lo, p.hi),
            Curve::Nurbs(n) => n.range()?,
            Curve::Through { points, .. } => (points.first()?.0, points.last()?.0),
        };
        (r.0.is_finite() && r.1.is_finite()).then_some(r)
    }

    /// The point at parameter `t`; `None` where the kind has no point there (or no formula here).
    pub(crate) fn point(&self, t: f64) -> Option<P3> {
        let p = match self {
            Curve::Line { frame, p } => frame.point([p.implicit(t), 0.0, 0.0]),
            Curve::Ellipse { frame, p, rx, ry } => {
                let a = p.implicit(t);
                frame.point([rx * a.cos(), ry * a.sin(), 0.0])
            }
            Curve::Parabola { frame, p, focal } => {
                let s = p.implicit(t);
                if *focal == 0.0 {
                    return None;
                }
                frame.point([s * s / (4.0 * focal), s, 0.0])
            }
            Curve::Hyperbola { frame, p, a, b } => {
                let s = p.implicit(t);
                frame.point([a * s.cosh(), b * s.sinh(), 0.0])
            }
            Curve::Nurbs(n) => n.point(t)?,
            Curve::Polyline { frame, p, points } => frame.point(along(points, (t - p.lo) / (p.hi - p.lo))?),
            Curve::Through { frame, points } => {
                let (lo, hi) = (points.first()?.0, points.last()?.0);
                let pts: Vec<P3> = points.iter().map(|q| q.1).collect();
                frame.point(along(&pts, if hi > lo { (t - lo) / (hi - lo) } else { 0.0 })?)
            }
            Curve::OnSurface { frame, p, uv, surface } => {
                let q = uv.as_ref()?.point(p.implicit(t))?;
                frame.point(surface.as_ref()?.point(q[0], q[1])?)
            }
            Curve::Offset { frame, p, base, normal, offset } => {
                let base = base.as_ref()?;
                let s = p.implicit(t);
                let d = base.derivative(s)?;
                frame.point(add(base.point(s)?, scale(unit(cross(*normal, d)), *offset)))
            }
            Curve::Composite { .. } => return None,
        };
        p.iter().all(|c| c.is_finite()).then_some(p)
    }

    /// The point at `t` held to the curve's range: past an end, the end point.
    pub(crate) fn clamped(&self, t: f64) -> Option<P3> {
        let (lo, hi) = self.range()?;
        self.point(t.clamp(lo.min(hi), lo.max(hi)))
    }

    /// The first derivative at `t`, by central differences inside the range.
    pub(crate) fn derivative(&self, t: f64) -> Option<P3> {
        let (lo, hi) = self.range().unwrap_or((t - 1.0, t + 1.0));
        let (lo, hi) = (lo.min(hi), lo.max(hi));
        let h = ((hi - lo).abs() * 1e-5).max(1e-9);
        let a = (t - h).max(lo);
        let b = (t + h).min(hi);
        if b <= a {
            return None;
        }
        Some(scale(sub(self.point(b)?, self.point(a)?), 1.0 / (b - a)))
    }

    /// Points along the curve from `t0` to `t1` (either way round), close enough that no chord
    /// strays more than `chord` from the curve, at most `max` of them; `None` when the curve
    /// has no points here.
    pub(crate) fn polyline(&self, t0: f64, t1: f64, chord: f64, max: usize) -> Option<Vec<P3>> {
        match self {
            Curve::Composite { frame, parts, .. } => return composite(frame, parts, chord, max),
            Curve::Polyline { frame, p, points } if (t0 - p.lo).abs() + (t1 - p.hi).abs() < 1e-12 * (1.0 + p.hi.abs()) => {
                return Some(points.iter().map(|q| frame.point(*q)).collect());
            }
            _ => {}
        }
        if !(t0.is_finite() && t1.is_finite()) {
            return None;
        }
        let n = self.segments(t0, t1, chord, max);
        (0..=n).map(|i| self.point(t0 + (t1 - t0) * i as f64 / n as f64)).collect()
    }

    /// How many equal steps keep chords from `t0` to `t1` within `chord` of the curve: from the
    /// deviation of a trial sampling's midpoints.
    fn segments(&self, t0: f64, t1: f64, chord: f64, max: usize) -> usize {
        let trial = match self {
            Curve::Line { .. } => return 1,
            Curve::Polyline { points, .. } => return points.len().saturating_sub(1).clamp(1, max),
            Curve::Through { points, .. } => return points.len().saturating_sub(1).clamp(1, max),
            Curve::Nurbs(n) => (n.points.len() * 2).clamp(8, 64),
            _ => 16,
        };
        let mut worst: f64 = 0.0;
        for i in 0..trial {
            let a = t0 + (t1 - t0) * i as f64 / trial as f64;
            let b = t0 + (t1 - t0) * (i + 1) as f64 / trial as f64;
            if let (Some(pa), Some(pb), Some(pm)) = (self.point(a), self.point(b), self.point(0.5 * (a + b))) {
                worst = worst.max(length(sub(pm, scale(add(pa, pb), 0.5))));
            }
        }
        if chord.is_nan() || chord <= 0.0 || worst <= chord {
            return trial.clamp(1, max);
        }
        // A chord's sag falls with the square of the step.
        let n = (trial as f64 * (worst / chord).sqrt()).ceil();
        (n as usize).clamp(trial, max.max(1))
    }
}

/// A composite curve's members end to end, each turned to continue from the one before.
fn composite(frame: &Frame, parts: &[(Option<Curve>, bool)], chord: f64, max: usize) -> Option<Vec<P3>> {
    let mut out: Vec<P3> = Vec::new();
    let each = (max / parts.len().max(1)).max(2);
    for (curve, sense) in parts {
        let curve = curve.as_ref()?;
        let (lo, hi) = curve.range()?;
        let mut pts = curve.polyline(lo, hi, chord, each)?;
        if !sense {
            pts.reverse();
        }
        if let (Some(last), Some(first), Some(end)) = (out.last(), pts.first(), pts.last())
            && length(sub(*end, *last)) < length(sub(*first, *last))
        {
            pts.reverse();
        }
        out.extend(pts);
    }
    Some(out.into_iter().map(|q| frame.point(q)).collect())
}

/// The point a fraction `f` along a run of points (each segment an equal share).
fn along(points: &[P3], f: f64) -> Option<P3> {
    let n = points.len();
    if n == 0 || !f.is_finite() {
        return None;
    }
    if n == 1 {
        return points.first().copied();
    }
    let x = f.clamp(0.0, 1.0) * (n - 1) as f64;
    let i = (x.floor() as usize).min(n - 2);
    let s = x - i as f64;
    let (a, b) = (points.get(i)?, points.get(i + 1)?);
    Some(add(*a, scale(sub(*b, *a), s)))
}

impl NurbsCurve {
    pub(crate) fn range(&self) -> Option<(f64, f64)> {
        let p = self.degree;
        Some((*self.knots.get(p)?, *self.knots.get(self.points.len())?))
    }

    pub(crate) fn point(&self, t: f64) -> Option<P3> {
        let h = de_boor(self.degree, &self.knots, self.points.len(), t, |i| {
            let w = self.weights.as_ref().and_then(|w| w.get(i).copied()).unwrap_or(1.0);
            let p = self.points.get(i).copied().unwrap_or([0.0; 3]);
            [p[0] * w, p[1] * w, p[2] * w, w]
        })?;
        (h[3] != 0.0).then(|| [h[0] / h[3], h[1] / h[3], h[2] / h[3]])
    }
}

impl NurbsSurface {
    pub(crate) fn domain(&self) -> Option<[f64; 4]> {
        Some([*self.ku.get(self.du)?, *self.kv.get(self.dv)?, *self.ku.get(self.nu)?, *self.kv.get(self.nv)?])
    }

    pub(crate) fn point(&self, u: f64, v: f64) -> Option<P3> {
        if self.points.len() != self.nu.checked_mul(self.nv)? {
            return None;
        }
        // Along v for each u row, then along u.
        let mut rows = Vec::with_capacity(self.nu);
        for i in 0..self.nu {
            rows.push(de_boor(self.dv, &self.kv, self.nv, v, |j| self.homogeneous(i * self.nv + j))?);
        }
        let h = de_boor(self.du, &self.ku, self.nu, u, |i| rows.get(i).copied().unwrap_or([0.0; 4]))?;
        (h[3] != 0.0).then(|| [h[0] / h[3], h[1] / h[3], h[2] / h[3]])
    }

    fn homogeneous(&self, k: usize) -> [f64; 4] {
        let w = self.weights.as_ref().and_then(|w| w.get(k).copied()).unwrap_or(1.0);
        let p = self.points.get(k).copied().unwrap_or([0.0; 3]);
        [p[0] * w, p[1] * w, p[2] * w, w]
    }
}

/// De Boor's algorithm on homogeneous points: the B-spline of degree `p` over `knots` with `n`
/// points (`point(i)`) at `t`, held to its range.
fn de_boor(p: usize, knots: &[f64], n: usize, t: f64, point: impl Fn(usize) -> [f64; 4]) -> Option<[f64; 4]> {
    if p == 0 || n <= p || knots.len() != n + p + 1 || p > 32 {
        return degree_zero(p, knots, n, t, &point);
    }
    let (lo, hi) = (*knots.get(p)?, *knots.get(n)?);
    if hi.is_nan() || lo.is_nan() || hi <= lo || !t.is_finite() {
        return None;
    }
    let t = t.clamp(lo, hi);
    // The span k with knots[k] <= t < knots[k + 1], the last one at the top end.
    let mut k = p;
    while k + 1 < n && knots.get(k + 1).is_some_and(|&x| x <= t) {
        k += 1;
    }
    let mut d: Vec<[f64; 4]> = (0..=p).map(|j| point(j + k - p)).collect();
    for r in 1..=p {
        for j in (r..=p).rev() {
            let i = j + k - p;
            let (a0, a1) = (*knots.get(i)?, *knots.get(i + p + 1 - r)?);
            let a = if a1 > a0 { (t - a0) / (a1 - a0) } else { 0.0 };
            let (prev, cur) = (*d.get(j - 1)?, *d.get(j)?);
            if let Some(slot) = d.get_mut(j) {
                *slot = [0, 1, 2, 3].map(|c| (1.0 - a) * prev[c] + a * cur[c]);
            }
        }
    }
    d.get(p).copied()
}

/// A degree-0 spline (a run of constant pieces), or `None` for knots that make no spline.
fn degree_zero(p: usize, knots: &[f64], n: usize, t: f64, point: &impl Fn(usize) -> [f64; 4]) -> Option<[f64; 4]> {
    if p != 0 || knots.len() != n + 1 || n == 0 {
        return None;
    }
    let i = (0..n).rfind(|&i| knots.get(i).is_some_and(|&k| k <= t)).unwrap_or(0);
    Some(point(i))
}

impl Surface {
    /// The surface's own domain `[u0, v0, u1, v1]`, where it is finite.
    pub(crate) fn domain(&self) -> Option<[f64; 4]> {
        let d = match &self.kind {
            SurfaceKind::Nurbs(n) => n.domain()?,
            SurfaceKind::Offset { base: Some(b), .. } if !finite(self.uv.domain) => b.domain()?,
            _ => self.uv.domain,
        };
        finite(d).then_some(d)
    }

    /// Whether u (`0`) or v (`1`) is an angle the surface closes on.
    pub(crate) fn periodic(&self, axis: usize) -> bool {
        let angle_u =
            matches!(self.kind, SurfaceKind::Cylinder { .. } | SurfaceKind::Cone { .. } | SurfaceKind::Sphere { .. } | SurfaceKind::Torus { .. })
                || matches!(self.kind, SurfaceKind::Revolution { .. });
        let angle_v = matches!(self.kind, SurfaceKind::Torus { .. });
        let (iu, iv) = if self.uv.swap { (angle_v, angle_u) } else { (angle_u, angle_v) };
        if axis == 0 { iu } else { iv }
    }

    /// The point at the stored parameters `(u, v)`.
    pub(crate) fn point(&self, u: f64, v: f64) -> Option<P3> {
        if let SurfaceKind::Nurbs(n) = &self.kind {
            return n.point(u, v);
        }
        let (a, b) = self.uv.implicit(u, v);
        let q = match &self.kind {
            SurfaceKind::Plane => self.frame.point([a, b, 0.0]),
            SurfaceKind::Cylinder { r } => self.frame.point([r * a.cos(), r * a.sin(), b]),
            SurfaceKind::Cone { r, tan } => {
                let rho = r + b * tan;
                self.frame.point([rho * a.cos(), rho * a.sin(), b])
            }
            SurfaceKind::Sphere { r } => self.frame.point([r * b.cos() * a.cos(), r * b.cos() * a.sin(), r * b.sin()]),
            SurfaceKind::Torus { major, minor } => {
                let rho = major + minor * b.cos();
                self.frame.point([rho * a.cos(), rho * a.sin(), minor * b.sin()])
            }
            SurfaceKind::Blend01 { centre, origin, tangent } => {
                self.frame.point(blend01(centre.as_ref()?, origin.as_ref()?, tangent.as_ref(), a, b)?)
            }
            SurfaceKind::Ruled { first, second } => {
                let p0 = first.as_ref()?.clamped(a)?;
                let p1 = second.as_ref()?.clamped(a)?;
                self.frame.point(add(p0, scale(sub(p1, p0), b)))
            }
            SurfaceKind::Extrusion { base, sweep } => self.frame.point(add(base.as_ref()?.point(a)?, scale(*sweep, b))),
            SurfaceKind::Revolution { base, origin, x, y } => self.frame.point(revolve(base.as_ref()?.point(b)?, *origin, *x, *y, a)),
            SurfaceKind::Offset { base, distance } => {
                let base = base.as_ref()?;
                self.frame.point(add(base.point(a, b)?, scale(base.normal(a, b)?, *distance)))
            }
            SurfaceKind::Pipe { centre, origin, r } => {
                let c = centre.as_ref()?;
                let t = unit(c.derivative(b)?);
                let rr = unit(sub(origin.as_ref()?.clamped(b)?, c.clamped(b)?));
                let p = add(c.clamped(b)?, add(scale(rr, r * a.cos()), scale(cross(t, rr), r * a.sin())));
                self.frame.point(p)
            }
            SurfaceKind::FromCurves { origin, first, second } => {
                self.frame.point(sub(add(first.as_ref()?.point(a)?, second.as_ref()?.point(b)?), *origin))
            }
            SurfaceKind::Nurbs(_) | SurfaceKind::Cylindrical { .. } | SurfaceKind::Unsupported(_) => return None,
        };
        q.iter().all(|c| c.is_finite()).then_some(q)
    }

    /// The unit normal `∂u × ∂v` at `(u, v)`, by differences (stepping inward at a pole).
    pub(crate) fn normal(&self, u: f64, v: f64) -> Option<P3> {
        let d = self.domain().unwrap_or([u - 1.0, v - 1.0, u + 1.0, v + 1.0]);
        let hu = ((d[2] - d[0]).abs() * 1e-5).max(1e-9);
        let hv = ((d[3] - d[1]).abs() * 1e-5).max(1e-9);
        for k in [1.0, 10.0, 100.0] {
            let pu = sub(self.point(u + hu * k, v)?, self.point(u - hu * k, v)?);
            let pv = sub(self.point(u, v + hv * k)?, self.point(u, v - hv * k)?);
            let n = cross(pu, pv);
            if length(n) > 0.0 {
                return Some(unit(n));
            }
        }
        None
    }
}

fn finite(d: [f64; 4]) -> bool {
    d.iter().all(|x| x.is_finite())
}

/// Blend01 at implicit `(u, v)`: `C(v) + cos u R + sin u (T × R)`, with `R = O(v) - C(v)` and `T`
/// the unit tangent (the tangent curve's point where there is one, else the centre curve's
/// derivative), each curve held at its end point past its range. Acrobat's reading, from
/// Datalogics' blendtan and blenddom files (December 2026): the centre curve's derivative, not
/// rescaled, about the centre curve; the face's domain as stored, each curve clamped.
fn blend01(centre: &Curve, origin: &Curve, tangent: Option<&Curve>, u: f64, v: f64) -> Option<P3> {
    let (lo, hi) = centre.range()?;
    let vc = v.clamp(lo.min(hi), lo.max(hi));
    let c = centre.point(vc)?;
    let r = sub(origin.clamped(v)?, c);
    let t = match tangent {
        Some(t) => unit(t.clamped(v)?),
        None => unit(centre.derivative(vc)?),
    };
    Some(add(c, add(scale(r, u.cos()), scale(cross(t, r), u.sin()))))
}

/// `p` turned by `angle` about the axis through `origin` along `x × y`.
fn revolve(p: P3, origin: P3, x: P3, y: P3, angle: f64) -> P3 {
    let z = unit(cross(x, y));
    let (x, y) = (unit(x), unit(cross(z, x)));
    let d = sub(p, origin);
    let (px, py, pz) = (crate::model::dot(d, x), crate::model::dot(d, y), crate::model::dot(d, z));
    let (c, s) = (angle.cos(), angle.sin());
    add(origin, add(add(scale(x, px * c - py * s), scale(y, px * s + py * c)), scale(z, pz)))
}
