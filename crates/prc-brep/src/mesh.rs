//! Faces cut into triangles in their surface's parameter space.
//!
//! A face without loops covers its domain: a grid over it. A face with loops is the part of
//! its domain the loops bound: the loops are followed in (u, v) (a coedge's own 2D curve where
//! it has one, else its edge's 3D curve taken onto the surface point by point), a constrained
//! Delaunay triangulation (`spade`) of the loops and an inner grid is made, and each triangle
//! is kept when its centre is inside by the even-odd rule. On a surface that closes on itself
//! in u (cylinder, cone, sphere, torus, revolution), a loop can run once round instead of
//! closing in the plane (a ring: the rim of a tube, the edge of a spherical cap): the plane is
//! then cut along u into one turn, every segment wrapped into it, and inside is counted along
//! v, where each ring crosses once; with an odd number of rings, the side the face's domain
//! lies on decides.

use std::collections::HashMap;

use craft_prc::TriangleMesh;
use spade::{ConstrainedDelaunayTriangulation, Point2, Triangulation};

use crate::model::{Body, Context, Curve, P3, Surface, Topo, TopoId, add, length, scale, sub};

/// The most triangles one face is cut into.
pub(crate) const MAX_FACE_TRIANGLES: usize = 200_000;
/// The most grid steps along one side of a face.
const MAX_STEPS: usize = 256;
/// The most points one loop segment (a coedge) is followed by.
const MAX_EDGE_POINTS: usize = 1024;
/// The chord allowance, as a share of the body's size, when the context's tolerance is finer.
pub(crate) const CHORD_SHARE: f64 = 0.0015;

/// What cutting a body gave.
#[derive(Debug, Clone, Default)]
pub struct BodyMesh {
    /// One face range per face that was drawn, in the order the body lists its faces.
    pub mesh: TriangleMesh,
    /// Faces the body has.
    pub faces: usize,
    /// Faces that could not be drawn: a kind of surface or curve not evaluated here, loops
    /// that do not close, or the triangle allowance spent.
    pub faces_missing: usize,
}

/// The faces of `body`, each once, in the order its connexes and shells list them, with
/// whether each runs with its shell.
fn faces_of(ctx: &Context, body: &Body) -> Vec<(TopoId, bool)> {
    let Body::Brep { connex } = body else { return Vec::new() };
    let mut seen = std::collections::HashSet::new();
    let mut out = Vec::new();
    for &c in connex {
        let Some(Topo::Connex { shells }) = ctx.topology.get(c) else { continue };
        for &s in shells {
            let Some(Topo::Shell { faces }) = ctx.topology.get(s) else { continue };
            for &(f, with) in faces {
                if matches!(ctx.topology.get(f), Some(Topo::Face { .. })) && seen.insert(f) {
                    out.push((f, with));
                }
            }
        }
    }
    out
}

/// Cuts `body` of `ctx` into triangles, at most `allowance` of them (what is left is returned
/// in it). Coordinates are the file's: the context's scale applied.
pub(crate) fn body_mesh(ctx: &Context, body: &Body, allowance: &mut usize) -> BodyMesh {
    let faces = faces_of(ctx, body);
    let size = body_size(ctx, &faces);
    let chord = (size * CHORD_SHARE).max(ctx.tolerance.abs() * 10.0).max(f64::MIN_POSITIVE);
    body_mesh_with_chord(ctx, body, chord, allowance)
}

/// As [`body_mesh`], with the chord allowance given.
pub(crate) fn body_mesh_with_chord(ctx: &Context, body: &Body, chord: f64, allowance: &mut usize) -> BodyMesh {
    let faces = faces_of(ctx, body);
    let mut out = BodyMesh { faces: faces.len(), ..BodyMesh::default() };
    for (f, with) in faces {
        let start = out.mesh.triangles.len();
        let ok = face_mesh(ctx, f, chord, (*allowance).min(MAX_FACE_TRIANGLES)).is_some_and(|(s, points, uvs, tris)| {
            if tris.is_empty() {
                return false;
            }
            let base = out.mesh.positions.len() as u32;
            out.mesh.positions.extend(points.into_iter().map(|p| scale(p, ctx.scale)));
            // The surface's own normal at each point, so curved faces shade smoothly; turned
            // with the face. Where it has none (a pole), the triangle's own is used.
            let sign = if with { 1.0 } else { -1.0 };
            out.mesh.normals.extend(uvs.iter().map(|uv| s.normal(uv[0], uv[1]).map_or([f64::NAN; 3], |n| scale(n, sign))));
            for [a, b, c] in tris {
                let t = if with { [a + base, b + base, c + base] } else { [a + base, c + base, b + base] };
                out.mesh.triangles.push(t);
                out.mesh.triangle_normals.push(t);
            }
            true
        });
        // A face whose surface is not evaluated here (or was not read) is rebuilt from its edges.
        let ok = ok
            || (!evaluable(ctx, f)
                && crate::boundary::face_from_edges(ctx, f, chord, (*allowance).min(MAX_FACE_TRIANGLES)).is_some_and(|(points, tris)| {
                    let base = out.mesh.positions.len() as u32;
                    out.mesh.positions.extend(points.into_iter().map(|p| scale(p, ctx.scale)));
                    out.mesh.normals.extend(std::iter::repeat_n([f64::NAN; 3], out.mesh.positions.len() - base as usize));
                    for [a, b, c] in tris {
                        let t = if with { [a + base, b + base, c + base] } else { [a + base, c + base, b + base] };
                        out.mesh.triangles.push(t);
                        out.mesh.triangle_normals.push(t);
                    }
                    true
                }));
        let added = out.mesh.triangles.len() - start;
        *allowance = allowance.saturating_sub(added);
        if !ok {
            out.faces_missing += 1;
        }
        out.mesh.faces.push(start..out.mesh.triangles.len());
    }
    fill_missing_normals(&mut out.mesh);
    out
}

/// Whether face `f` has a surface that is read and evaluated here.
fn evaluable(ctx: &Context, f: TopoId) -> bool {
    let Some(Topo::Face { surface, .. }) = ctx.topology.get(f) else { return false };
    surface.and_then(|s| ctx.surfaces.get(s)).is_some_and(|s| !matches!(s.kind, crate::model::SurfaceKind::Unsupported(_)))
}

/// Where the surface has no normal (a pole, a degenerate edge), the mean of the normals of the
/// triangles round the point.
fn fill_missing_normals(mesh: &mut craft_prc::TriangleMesh) {
    if mesh.normals.iter().all(|n| n.iter().all(|c| c.is_finite())) {
        return;
    }
    let mut sum = vec![[0.0; 3]; mesh.normals.len()];
    for t in &mesh.triangles {
        let p = t.map(|k| mesh.positions.get(k as usize).copied().unwrap_or([0.0; 3]));
        let n = crate::model::cross(sub(p[1], p[0]), sub(p[2], p[0]));
        for &k in t {
            if let Some(acc) = sum.get_mut(k as usize) {
                *acc = add(*acc, n);
            }
        }
    }
    for (n, acc) in mesh.normals.iter_mut().zip(sum) {
        if !n.iter().all(|c| c.is_finite()) {
            *n = crate::model::unit(acc);
        }
    }
}

/// The diagonal of the box of a few points of every face's surface over its domain.
fn body_size(ctx: &Context, faces: &[(TopoId, bool)]) -> f64 {
    let (mut lo, mut hi) = ([f64::INFINITY; 3], [f64::NEG_INFINITY; 3]);
    for &(f, _) in faces {
        let Some((s, d)) = face_surface(ctx, f) else { continue };
        for i in 0..=4 {
            for j in 0..=4 {
                let u = d[0] + (d[2] - d[0]) * f64::from(i) / 4.0;
                let v = d[1] + (d[3] - d[1]) * f64::from(j) / 4.0;
                if let Some(p) = s.point(u, v) {
                    for k in 0..3 {
                        lo[k] = lo[k].min(p[k]);
                        hi[k] = hi[k].max(p[k]);
                    }
                }
            }
        }
    }
    let d = length(sub(hi, lo));
    if d.is_finite() && d > 0.0 { d } else { 1.0 }
}

/// A face's surface and the domain to cut: the face's own, else the surface's, else the box of
/// its loops in (u, v).
fn face_surface(ctx: &Context, f: TopoId) -> Option<(&Surface, [f64; 4])> {
    let Some(Topo::Face { surface, domain, .. }) = ctx.topology.get(f) else { return None };
    let s = ctx.surfaces.get((*surface)?)?;
    let d = domain.filter(|d| usable(*d)).or_else(|| s.domain().filter(|d| usable(*d)))?;
    Some((s, d))
}

fn usable(d: [f64; 4]) -> bool {
    d.iter().all(|x| x.is_finite() && x.abs() < 1e9) && d[2] > d[0] && d[3] > d[1]
}

/// Points, their (u, v), and triangles.
type Cut = (Vec<P3>, Vec<[f64; 2]>, Vec<[u32; 3]>);

/// A face cut: its surface, its points with their (u, v), and its triangles.
type FaceCut<'c> = (&'c Surface, Vec<P3>, Vec<[f64; 2]>, Vec<[u32; 3]>);

/// One face as points and triangles (counter-clockwise about `∂u × ∂v`).
fn face_mesh(ctx: &Context, f: TopoId, chord: f64, allowance: usize) -> Option<FaceCut<'_>> {
    let Some(Topo::Face { surface, domain, loops }) = ctx.topology.get(f) else { return None };
    let s = ctx.surfaces.get((*surface)?)?;
    let own = domain.filter(|d| usable(*d)).or_else(|| s.domain().filter(|d| usable(*d)));
    if loops.is_empty() {
        let d = own?;
        let (nu, nv) = steps(s, d, chord, allowance);
        let (p, uv, t) = grid(s, d, nu, nv);
        return Some((s, p, uv, t));
    }
    let mut uv_loops = Vec::new();
    let mut hint = own.map(|d| [0.5 * (d[0] + d[2]), 0.5 * (d[1] + d[3])]);
    for &l in loops {
        let lp = loop_uv(ctx, s, l, chord, own, &mut hint)?;
        if lp.len() >= 2 {
            uv_loops.push(lp);
        }
    }
    if uv_loops.is_empty() {
        return None;
    }
    let d = own.or_else(|| bounds(&uv_loops))?;
    let (p, uv, t) = Trim::new(s, d, uv_loops).mesh(s, chord, allowance)?;
    Some((s, p, uv, t))
}

/// The steps along u and v that keep chords within `chord` and the triangle count within
/// `allowance`.
fn steps(s: &Surface, d: [f64; 4], chord: f64, allowance: usize) -> (usize, usize) {
    let along = |axis: usize| -> usize {
        let mut worst: usize = 1;
        for k in 0..=4 {
            let fixed = f64::from(k) / 4.0;
            let iso = |t: f64| -> Option<P3> {
                if axis == 0 {
                    s.point(d[0] + (d[2] - d[0]) * t, d[1] + (d[3] - d[1]) * fixed)
                } else {
                    s.point(d[0] + (d[2] - d[0]) * fixed, d[1] + (d[3] - d[1]) * t)
                }
            };
            worst = worst.max(iso_steps(&iso, chord));
        }
        worst
    };
    let (mut nu, mut nv) = (along(0), along(1));
    let limit = (allowance / 2).max(2);
    while nu * nv > limit && (nu > 1 || nv > 1) {
        if nu >= nv { nu = nu.div_ceil(2).max(1) } else { nv = nv.div_ceil(2).max(1) }
    }
    (nu.max(1), nv.max(1))
}

/// Steps along an iso-line `t ∈ [0, 1]` for chords within `chord`.
fn iso_steps(iso: &impl Fn(f64) -> Option<P3>, chord: f64) -> usize {
    const TRIAL: usize = 16;
    let mut worst: f64 = 0.0;
    for i in 0..TRIAL {
        let (a, b) = (i as f64 / TRIAL as f64, (i + 1) as f64 / TRIAL as f64);
        if let (Some(pa), Some(pb), Some(pm)) = (iso(a), iso(b), iso(0.5 * (a + b))) {
            worst = worst.max(length(sub(pm, scale(add(pa, pb), 0.5))));
        }
    }
    if worst <= chord * 0.25 {
        // Straight along this line (a plane, a cylinder's length): one step does, but keep a few
        // so shading has points to vary over.
        return if worst <= chord * 1e-3 { 1 } else { TRIAL / 4 };
    }
    ((TRIAL as f64 * (worst / chord).sqrt()).ceil() as usize).clamp(TRIAL / 4, MAX_STEPS)
}

/// The whole domain as a grid of `nu × nv` cells, two triangles each; triangles of no area
/// (at a pole, or where a clamped blend has none) left out.
fn grid(s: &Surface, d: [f64; 4], nu: usize, nv: usize) -> (Vec<P3>, Vec<[f64; 2]>, Vec<[u32; 3]>) {
    let mut points = Vec::with_capacity((nu + 1) * (nv + 1));
    let mut uvs = Vec::with_capacity((nu + 1) * (nv + 1));
    let mut ok = Vec::with_capacity((nu + 1) * (nv + 1));
    for j in 0..=nv {
        for i in 0..=nu {
            let u = d[0] + (d[2] - d[0]) * i as f64 / nu as f64;
            let v = d[1] + (d[3] - d[1]) * j as f64 / nv as f64;
            let p = s.point(u, v);
            uvs.push([u, v]);
            ok.push(p.is_some());
            points.push(p.unwrap_or([0.0; 3]));
        }
    }
    let at = |i: usize, j: usize| (j * (nu + 1) + i) as u32;
    let mut tris = Vec::with_capacity(nu * nv * 2);
    for j in 0..nv {
        for i in 0..nu {
            for t in [[at(i, j), at(i + 1, j), at(i + 1, j + 1)], [at(i, j), at(i + 1, j + 1), at(i, j + 1)]] {
                if t.iter().all(|&k| ok.get(k as usize).copied().unwrap_or(false)) && has_area(&points, t) {
                    tris.push(t);
                }
            }
        }
    }
    (points, uvs, tris)
}

fn has_area(points: &[P3], t: [u32; 3]) -> bool {
    let p = t.map(|k| points.get(k as usize).copied().unwrap_or([0.0; 3]));
    let n = crate::model::cross(sub(p[1], p[0]), sub(p[2], p[0]));
    let scale = length(sub(p[1], p[0])).max(length(sub(p[2], p[0])));
    length(n) > scale * scale * 1e-12
}

fn bounds(loops: &[Vec<[f64; 2]>]) -> Option<[f64; 4]> {
    let mut d = [f64::INFINITY, f64::INFINITY, f64::NEG_INFINITY, f64::NEG_INFINITY];
    for p in loops.iter().flatten() {
        d = [d[0].min(p[0]), d[1].min(p[1]), d[2].max(p[0]), d[3].max(p[1])];
    }
    usable(d).then_some(d)
}

// ---- loops in (u, v)

/// A loop's coedges end to end in (u, v), each turned to continue from the one before.
fn loop_uv(ctx: &Context, s: &Surface, l: TopoId, chord: f64, domain: Option<[f64; 4]>, hint: &mut Option<[f64; 2]>) -> Option<Vec<[f64; 2]>> {
    let Some(Topo::Loop { coedges }) = ctx.topology.get(l) else { return None };
    let mut pieces: Vec<Vec<[f64; 2]>> = Vec::with_capacity(coedges.len());
    for &c in coedges {
        let Some(Topo::CoEdge { edge, uv, reversed }) = ctx.topology.get(c) else { return None };
        // An edge taken onto the surface is walked in the coedge's own direction, so that each
        // point is found next to the one before it.
        let piece = match uv.as_ref().and_then(|uv| curve_uv(uv, chord, domain)) {
            Some(mut p) => {
                if *reversed {
                    p.reverse();
                }
                p
            }
            None => edge_uv(ctx, s, (*edge)?, *reversed, chord, domain, hint)?,
        };
        if let Some(last) = piece.last() {
            *hint = Some(*last);
        }
        pieces.push(piece);
    }
    let period = if matches!(s.kind, crate::model::SurfaceKind::Cone { .. }) && s.periodic(0) {
        periodic_u(s).filter(|p| p.is_finite() && *p > 0.0)
    } else {
        None
    };
    Some(chain(pieces, period))
}

/// A 2D curve on the surface, sampled finely enough in (u, v).
fn curve_uv(c: &Curve, chord: f64, domain: Option<[f64; 4]>) -> Option<Vec<[f64; 2]>> {
    let (lo, hi) = c.range()?;
    // Chords in (u, v) are measured against the domain's size: a fine share of it.
    let uv_chord = domain.map_or(chord, |d| ((d[2] - d[0]).abs().max((d[3] - d[1]).abs())) * 2e-4);
    let pts = c.polyline(lo, hi, uv_chord, MAX_EDGE_POINTS)?;
    Some(pts.into_iter().map(|p| [p[0], p[1]]).collect())
}

/// An edge's 3D curve (or the straight line between its vertices) taken onto the surface, from
/// its end when `reversed`.
fn edge_uv(
    ctx: &Context,
    s: &Surface,
    e: TopoId,
    reversed: bool,
    chord: f64,
    domain: Option<[f64; 4]>,
    hint: &mut Option<[f64; 2]>,
) -> Option<Vec<[f64; 2]>> {
    let Some(Topo::Edge { curve, trim, start, end }) = ctx.topology.get(e) else { return None };
    let vertex = |v: &Option<TopoId>| match v.and_then(|v| ctx.topology.get(v)) {
        Some(Topo::Vertex(p)) => Some(*p),
        _ => None,
    };
    let points = match curve {
        Some(c) => {
            let (t0, t1) = trim.or_else(|| c.range())?;
            c.polyline(t0, t1, chord, MAX_EDGE_POINTS)?
        }
        None => vec![vertex(start)?, vertex(end)?],
    };
    let mut points = points;
    if reversed {
        points.reverse();
    }
    let mut out = Vec::with_capacity(points.len());
    let mut at = match (*hint, domain) {
        (Some(h), _) => h,
        (None, Some(d)) => seed(s, *points.first()?, d)?,
        // No domain to search (an unbounded plane): straight from the origin of the parameters.
        (None, None) => [0.0, 0.0],
    };
    // The first point is found from a coarse search when the hint is far from it.
    if let Some(first) = points.first()
        && s.point(at[0], at[1]).is_none_or(|q| length(sub(q, *first)) > chord * 10.0)
        && let Some(d) = domain
    {
        at = seed(s, *first, d).unwrap_or(at);
    }
    for p in points {
        at = invert(s, p, at);
        out.push(at);
    }
    Some(out)
}

/// The (u, v) of the grid point of `d` nearest `p`, the search narrowed round the best point a
/// few times in each open direction (a surface's domain is often huge, "unbounded"), then refined.
fn seed(s: &Surface, p: P3, d: [f64; 4]) -> Option<[f64; 2]> {
    const N: usize = 24;
    let mut best = (f64::INFINITY, [0.5 * (d[0] + d[2]), 0.5 * (d[1] + d[3])]);
    let mut b = d;
    for _ in 0..8 {
        let (cu, cv) = ((b[2] - b[0]) / N as f64, (b[3] - b[1]) / N as f64);
        for i in 0..=N {
            for j in 0..=N {
                let uv = [b[0] + cu * i as f64, b[1] + cv * j as f64];
                if let Some(q) = s.point(uv[0], uv[1]) {
                    let e = length(sub(q, p));
                    if e < best.0 {
                        best = (e, uv);
                    }
                }
            }
        }
        let c = best.1;
        // A closed direction stays whole: near a pole every angle is as near as any other, and
        // narrowing round one would keep the wrong one.
        let (u0, u1) = if s.periodic(0) { (d[0], d[2]) } else { ((c[0] - cu).max(d[0]), (c[0] + cu).min(d[2])) };
        let (v0, v1) = if s.periodic(1) { (d[1], d[3]) } else { ((c[1] - cv).max(d[1]), (c[1] + cv).min(d[3])) };
        b = [u0, v0, u1, v1];
    }
    best.0.is_finite().then(|| invert(s, p, best.1))
}

/// The (u, v) near `start` whose point is nearest `p`: Gauss-Newton on `|S(u, v) - p|`, with
/// differences for the derivatives. It moves continuously from `start`, so an angle is not
/// turned back by a whole turn.
fn invert(s: &Surface, p: P3, start: [f64; 2]) -> [f64; 2] {
    let mut uv = start;
    let d = s.domain().unwrap_or([start[0] - 1.0, start[1] - 1.0, start[0] + 1.0, start[1] + 1.0]);
    let (hu, hv) = (((d[2] - d[0]).abs() * 1e-6).max(1e-9), ((d[3] - d[1]).abs() * 1e-6).max(1e-9));
    // A NURBS surface has no points past its knots: the search stays on it, and differences
    // at its far edges are taken backwards.
    let bounded = matches!(s.kind, crate::model::SurfaceKind::Nurbs(_)).then_some(d);
    let straight = {
        use crate::model::SurfaceKind::{Cone, Cylinder, Plane};
        let line = matches!(s.kind, Plane | Cylinder { .. } | Cone { .. });
        [line && !s.periodic(0), line && !s.periodic(1)]
    };
    for _ in 0..30 {
        let hu = if bounded.is_some_and(|d| uv[0] + hu > d[2]) { -hu } else { hu };
        let hv = if bounded.is_some_and(|d| uv[1] + hv > d[3]) { -hv } else { hv };
        let (Some(q), Some(qu), Some(qv)) = (s.point(uv[0], uv[1]), s.point(uv[0] + hu, uv[1]), s.point(uv[0], uv[1] + hv)) else { break };
        let su = scale(sub(qu, q), 1.0 / hu);
        let sv = scale(sub(qv, q), 1.0 / hv);
        let r = sub(p, q);
        let (a, b, c) = (crate::model::dot(su, su), crate::model::dot(su, sv), crate::model::dot(sv, sv));
        let (bu, bv) = (crate::model::dot(su, r), crate::model::dot(sv, r));
        let det = a * c - b * b;
        let (du, dv) = if det.abs() > 1e-300 {
            ((c * bu - b * bv) / det, (a * bv - b * bu) / det)
        } else if a > 0.0 {
            (bu / a, 0.0)
        } else if c > 0.0 {
            (0.0, bv / c)
        } else {
            break;
        };
        if !(du.is_finite() && dv.is_finite()) {
            break;
        }
        // Damped: at most a quarter of the domain per step, so an angle is not turned by a whole
        // turn; but not along a straight direction, which may need to go well past a domain that
        // is only a guess (faces lie outside their planes' "unbounded" domains).
        let lim_u = if straight[0] { f64::INFINITY } else { (d[2] - d[0]).abs() * 0.25 + hu.abs() };
        let lim_v = if straight[1] { f64::INFINITY } else { (d[3] - d[1]).abs() * 0.25 + hv.abs() };
        uv = [uv[0] + du.clamp(-lim_u, lim_u), uv[1] + dv.clamp(-lim_v, lim_v)];
        if let Some(d) = bounded {
            uv = [uv[0].clamp(d[0], d[2]), uv[1].clamp(d[1], d[3])];
        }
        if du.abs() < hu.abs() * 1e-3 && dv.abs() < hv.abs() * 1e-3 {
            break;
        }
    }
    uv
}

/// Pieces joined end to end: each turned so that its start is the nearer end to where the
/// last one stopped; the first turned to suit the second.
fn chain(mut pieces: Vec<Vec<[f64; 2]>>, period: Option<f64>) -> Vec<[f64; 2]> {
    let dist = |a: [f64; 2], b: [f64; 2]| (a[0] - b[0]).hypot(a[1] - b[1]);
    if pieces.len() >= 2
        && let (Some(first), Some(second)) = (pieces.first(), pieces.get(1))
        && let (Some(&fs), Some(&fe), Some(&ss), Some(&se)) = (first.first(), first.last(), second.first(), second.last())
        && dist(fs, ss).min(dist(fs, se)) < dist(fe, ss).min(dist(fe, se))
        && let Some(first) = pieces.first_mut()
    {
        first.reverse();
    }
    let mut last = None;
    for p in &mut pieces {
        if let (Some(prev), Some(&ps), Some(&pe)) = (last, p.first(), p.last())
            && dist(pe, prev) < dist(ps, prev)
        {
            p.reverse();
        }
        last = p.last().copied().or(last);
    }
    // A patch can appear to run around the entire cone when two coedges
    // meet on different turns. Bridge only coincident endpoints, preserving
    // winding inside each edge (a circle can itself be a two-point edge).
    if let Some(period) = period
        && let Some(&first) = pieces.iter().find_map(|p| p.first())
        && let Some(end) = last
        && is_ring(&[first, end], period)
    {
        let mut prev = first;
        for p in &mut pieces {
            let Some(&start) = p.first() else { continue };
            let du = prev[0] - start[0];
            let shift = (du / period).round() * period;
            if shift != 0.0 && (du - shift).abs() <= 1e-9 * period && (prev[1] - start[1]).abs() <= 1e-9 * (1.0 + prev[1].abs()) {
                for point in &mut *p {
                    point[0] += shift;
                }
            }
            if let Some(&end) = p.last() {
                prev = end;
            }
        }
    }
    pieces.into_iter().flatten().collect()
}

// ---- trimmed faces

/// A face's loops in (u, v), wrapped into one turn where the surface closes in u.
struct Trim {
    /// The domain cut: `[u0, v0, u1, v1]`.
    d: [f64; 4],
    /// The period in u when the face wraps round, else `None`.
    period: Option<f64>,
    /// Segments of every loop, wrapped into `[u0, u0 + period]` when there is a period.
    segments: Vec<[[f64; 2]; 2]>,
    /// Inside is the even-odd count, flipped.
    flip: bool,
}

impl Trim {
    fn new(s: &Surface, d: [f64; 4], loops: Vec<Vec<[f64; 2]>>) -> Self {
        let tau = std::f64::consts::TAU;
        let period = s.periodic(0).then(|| periodic_u(s)).flatten().unwrap_or(tau);
        let mut loops = loops;
        if s.periodic(0) {
            // A loop at a pole (a cone's apex) is one point in space: it is the ring round it.
            let size = loops.iter().flatten().filter_map(|p| s.point(p[0], p[1])).fold(None, |b: Option<(P3, f64)>, q| match b {
                None => Some((q, 0.0)),
                Some((o, r)) => Some((o, r.max(length(sub(q, o))))),
            });
            let size = size.map_or(0.0, |(_, r)| r);
            for l in &mut loops {
                close_cone_sector(s, l, period);
                if let Some(&[u, v]) = l.first()
                    && l.iter().all(|p| (p[0] - u).abs() < 1e-9 * period && (p[1] - v).abs() <= 1e-9 * (1.0 + v.abs()))
                    && let (Some(a), Some(b)) = (s.point(u, v), s.point(u + 0.5 * period, v))
                    && length(sub(a, b)) <= 1e-6 * size
                {
                    *l = vec![[u, v], [u + period, v]];
                }
            }
        }
        let rings: Vec<bool> = loops.iter().map(|l| is_ring(l, period)).collect();
        let wraps = s.periodic(0) && (rings.iter().any(|&r| r) || (d[2] - d[0]) >= period * 0.999);
        if s.periodic(0) && !wraps {
            // Each loop moved by whole turns to lie over the domain.
            for l in &mut loops {
                let mid = l.iter().map(|p| p[0]).sum::<f64>() / l.len().max(1) as f64;
                let k = ((0.5 * (d[0] + d[2]) - mid) / period).round();
                for p in l.iter_mut() {
                    p[0] += k * period;
                }
            }
        }
        let ring_count = if wraps { rings.iter().filter(|&&r| r).count() } else { 0 };
        let flip = ring_count % 2 == 1 && {
            // The region is on the side of the ring its domain lies on.
            let ring_v: Vec<f64> = loops.iter().zip(&rings).filter(|(_, r)| **r).flat_map(|(l, _)| l.iter().map(|p| p[1])).collect();
            let mean = ring_v.iter().sum::<f64>() / ring_v.len().max(1) as f64;
            mean > 0.5 * (d[1] + d[3])
        };
        // What is cut: the loops' box within the domain (a surface's own domain is often huge,
        // "unbounded"); a turn in u when the face wraps; the domain's v beyond an odd ring.
        let lb = bounds(&loops).unwrap_or(d);
        let clip = |lo: f64, hi: f64, a: f64, b: f64| if a.max(lo) < b.min(hi) { (a.max(lo), b.min(hi)) } else { (a, b) };
        let (u0, u1) = if wraps { (d[0], d[0] + period) } else { clip(d[0], d[2], lb[0], lb[2]) };
        let (v0, v1) = if ring_count % 2 == 1 { (d[1], d[3]) } else { clip(d[1], d[3], lb[1], lb[3]) };
        let d = [u0, v0, u1, v1];
        let mut segments = Vec::new();
        for (l, &ring) in loops.iter().zip(&rings) {
            for w in l.windows(2) {
                if let [a, b] = w {
                    segments.push([*a, *b]);
                }
            }
            if !ring && let (Some(&a), Some(&b)) = (l.last(), l.first()) {
                segments.push([a, b]);
            }
        }
        let mut t = Trim { d, period: wraps.then_some(period), segments: Vec::new(), flip };
        for [a, b] in segments {
            t.wrap_segment(a, b);
        }
        t
    }

    /// `a`–`b` cut at every multiple of the period from the domain's start, each piece moved
    /// into the turn.
    fn wrap_segment(&mut self, a: [f64; 2], b: [f64; 2]) {
        let Some(p) = self.period else {
            self.segments.push([a, b]);
            return;
        };
        let u0 = self.d[0];
        let k = |u: f64| ((u - u0) / p).floor();
        let (ka, kb) = (k(a[0]), k(b[0]));
        let mut cuts = vec![0.0];
        let (lo, hi) = (ka.min(kb), ka.max(kb));
        let mut m = lo + 1.0;
        while m <= hi && cuts.len() < 64 {
            let u = u0 + m * p;
            let t = (u - a[0]) / (b[0] - a[0]);
            if t.is_finite() && t > 0.0 && t < 1.0 {
                cuts.push(t);
            }
            m += 1.0;
        }
        cuts.push(1.0);
        cuts.sort_by(f64::total_cmp);
        for w in cuts.windows(2) {
            let [t0, t1] = [w[0], w[1]];
            let at = |t: f64| [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
            let (pa, pb) = (at(t0), at(t1));
            let shift = k(0.5 * (pa[0] + pb[0])) * p;
            self.segments.push([[pa[0] - shift, pa[1]], [pb[0] - shift, pb[1]]]);
        }
    }

    /// Whether `q` is inside: the segments crossed going from it towards decreasing v, even or
    /// odd, flipped for an odd count of rings.
    fn inside(&self, q: [f64; 2]) -> bool {
        let mut n = 0usize;
        for [a, b] in &self.segments {
            if (a[0] > q[0]) != (b[0] > q[0]) {
                let t = (q[0] - a[0]) / (b[0] - a[0]);
                let v = a[1] + (b[1] - a[1]) * t;
                if v < q[1] {
                    n += 1;
                }
            }
        }
        (n % 2 == 1) != self.flip
    }

    fn mesh(&self, s: &Surface, chord: f64, allowance: usize) -> Option<Cut> {
        let d = self.d;
        let (nu, nv) = steps(s, d, chord, allowance);
        // Parameters scaled to lengths on the surface, so the triangulation's angles are the
        // surface's.
        let (su, sv) = metric(s, d);
        let mut cdt: ConstrainedDelaunayTriangulation<Point2<f64>> = ConstrainedDelaunayTriangulation::new();
        let to = |p: [f64; 2]| Point2::new(p[0] * su, p[1] * sv);
        let mut handles = HashMap::new();
        for [a, b] in &self.segments {
            let ha = insert(&mut cdt, to(*a), &mut handles)?;
            let hb = insert(&mut cdt, to(*b), &mut handles)?;
            // A segment crossing one already in (loops that touch, or sampling noise) is left
            // out: inside is decided by the loops themselves, so the cut is only less exact there.
            // (Splitting it instead can trip spade's own assertion on near-collinear input.)
            if ha != hb {
                cdt.try_add_constraint(ha, hb);
            }
        }
        if self.period.is_some() {
            for c in [[d[0], d[1]], [d[2], d[1]], [d[2], d[3]], [d[0], d[3]]] {
                insert(&mut cdt, to(c), &mut handles)?;
            }
        }
        // Inner grid points, kept off the loops by a third of a cell.
        let (cu, cv) = ((d[2] - d[0]) / nu as f64, (d[3] - d[1]) / nv as f64);
        for j in 0..=nv {
            for i in 0..=nu {
                let q = [d[0] + cu * i as f64, d[1] + cv * j as f64];
                if self.inside(q) && self.clear(q, cu / 3.0, cv / 3.0) {
                    insert(&mut cdt, to(q), &mut handles)?;
                }
            }
        }
        let mut points = Vec::with_capacity(cdt.num_vertices());
        let mut uvs = Vec::with_capacity(cdt.num_vertices());
        for v in cdt.vertices() {
            let p = v.position();
            uvs.push([p.x / su, p.y / sv]);
            points.push(s.point(p.x / su, p.y / sv));
        }
        let mut tris = Vec::new();
        for f in cdt.inner_faces() {
            let vs = f.vertices();
            let c = vs.iter().fold([0.0, 0.0], |acc, v| [acc[0] + v.position().x / 3.0, acc[1] + v.position().y / 3.0]);
            if !self.inside([c[0] / su, c[1] / sv]) {
                continue;
            }
            let t = vs.map(|v| v.fix().index() as u32);
            if t.iter().all(|&k| points.get(k as usize).is_some_and(Option::is_some)) {
                tris.push(t);
            }
            if tris.len() >= allowance.max(1) {
                break;
            }
        }
        let points: Vec<P3> = points.into_iter().map(|p| p.unwrap_or([0.0; 3])).collect();
        tris.retain(|&t| has_area(&points, t));
        Some((points, uvs, tris))
    }

    /// Whether `q` is further than the box `(du, dv)` from every segment.
    fn clear(&self, q: [f64; 2], du: f64, dv: f64) -> bool {
        self.segments.iter().all(|[a, b]| {
            // Distance in the scaled box metric.
            let (ax, ay, bx, by) = ((a[0] - q[0]) / du, (a[1] - q[1]) / dv, (b[0] - q[0]) / du, (b[1] - q[1]) / dv);
            let (ex, ey) = (bx - ax, by - ay);
            let l = ex * ex + ey * ey;
            let t = if l > 0.0 { (-(ax * ex + ay * ey) / l).clamp(0.0, 1.0) } else { 0.0 };
            let (x, y) = (ax + ex * t, ay + ey * t);
            x * x + y * y > 1.0
        })
    }
}

fn insert(
    cdt: &mut ConstrainedDelaunayTriangulation<Point2<f64>>,
    p: Point2<f64>,
    handles: &mut HashMap<(u64, u64), spade::handles::FixedVertexHandle>,
) -> Option<spade::handles::FixedVertexHandle> {
    // spade refuses coordinates nearer zero than its smallest allowed value (about 1.8e-43);
    // sampling noise such as 1e-50 is zero.
    let flush = |x: f64| if x.abs() < spade::MIN_ALLOWED_VALUE * 1e3 { 0.0 } else { x };
    let p = Point2::new(flush(p.x), flush(p.y));
    let key = (p.x.to_bits(), p.y.to_bits());
    if let Some(h) = handles.get(&key) {
        return Some(*h);
    }
    let h = cdt.insert(p).ok()?;
    handles.insert(key, h);
    Some(h)
}

/// The mean lengths on the surface of a unit step of u and of v over `d`.
fn metric(s: &Surface, d: [f64; 4]) -> (f64, f64) {
    let (mut lu, mut lv, mut n) = (0.0, 0.0, 0.0);
    for i in 0..=4 {
        for j in 0..=4 {
            let u = d[0] + (d[2] - d[0]) * f64::from(i) / 4.0;
            let v = d[1] + (d[3] - d[1]) * f64::from(j) / 4.0;
            let (hu, hv) = ((d[2] - d[0]) * 1e-3, (d[3] - d[1]) * 1e-3);
            if let (Some(p), Some(pu), Some(pv)) = (s.point(u, v), s.point(u + hu, v), s.point(u, v + hv)) {
                lu += length(sub(pu, p)) / hu;
                lv += length(sub(pv, p)) / hv;
                n += 1.0;
            }
        }
    }
    let fix = |x: f64| if x.is_finite() && x > 0.0 { x } else { 1.0 };
    if n > 0.0 { (fix(lu / n), fix(lv / n)) } else { (1.0, 1.0) }
}

/// The period of u of a surface that closes on itself in u: a whole turn in its implicit
/// parameter, so `2π / |a|`.
fn periodic_u(s: &Surface) -> Option<f64> {
    let a = if s.uv.swap { s.uv.va } else { s.uv.ua };
    (a.is_finite() && a != 0.0).then(|| std::f64::consts::TAU / a.abs())
}

/// At a cone tip every angle names the same point. A sector that crosses
/// the seam can look like a complete ring if the tip was stored at a single
/// angle. Keep the two incident edges on their own meridians, joining them
/// at the tip in space. Leave separate rim and pole loops alone.
fn close_cone_sector(s: &Surface, path: &mut Vec<[f64; 2]>, period: f64) {
    let crate::model::SurfaceKind::Cone { r, tan } = s.kind else { return };
    if !is_ring(path, period) || path.len() < 4 || s.uv.swap || tan == 0.0 || s.uv.va == 0.0 {
        return;
    }
    let tip = (-r / tan - s.uv.vb) / s.uv.va;
    let at_tip = |v: f64| (v - tip).abs() <= 1e-10 * (1.0 + tip.abs());
    let Some(i) = path.iter().position(|p| at_tip(p[1])) else { return };
    if i == 0 || i + 1 >= path.len() || path[i + 1..].iter().any(|p| at_tip(p[1])) {
        return;
    }
    let du = path[path.len() - 1][0] - path[0][0];
    let shift = period.copysign(du);
    if (du - shift).abs() > 1e-8 * period {
        return;
    }
    for p in &mut path[..i] {
        p[0] += shift;
    }
    path[i] = [path[i - 1][0], tip];
    path.insert(i + 1, [path[i + 1][0], tip]);
}

/// Whether a loop runs once round in u instead of closing in the plane.
fn is_ring(l: &[[f64; 2]], period: f64) -> bool {
    let (Some(a), Some(b)) = (l.first(), l.last()) else { return false };
    let du = (b[0] - a[0]).abs();
    (du - period).abs() < period * 0.05
}

#[cfg(test)]
mod seam_tests {
    use super::{Trim, chain, is_ring};
    use crate::model::{Frame, Surface, SurfaceKind, UvParam};
    use std::f64::consts::TAU;

    #[test]
    fn a_patch_crossing_a_cone_seam_is_not_a_ring_to_the_domain_edge() {
        // The shared vertex at u=0 is stored on two different turns. A
        // spurious ring would extend the cone to the unbounded end of v.
        let path =
            chain(vec![vec![[TAU - 0.5, 0.0], [TAU - 0.5, 2.0], [TAU, 2.0]], vec![[TAU, 2.0], [TAU, 0.0]], vec![[0.0, 0.0], [-0.5, 0.0]]], Some(TAU));
        assert_eq!(path.first(), path.last());
        assert!(!is_ring(&path, TAU));
        let circle = chain(vec![vec![[0.0, 0.0], [TAU, 0.0]]], Some(TAU));
        assert!(is_ring(&circle, TAU));
    }

    #[test]
    fn a_cone_sector_through_the_tip_does_not_extend_to_the_surface_limits() {
        let uv = UvParam { swap: false, domain: [0.0, -2500.0, TAU, 2500.0], ua: 1.0, ub: 0.0, va: 2.0, vb: -1.0 };
        let cone = Surface { kind: SurfaceKind::Cone { r: 1.0, tan: 1.0 }, frame: Frame::IDENTITY, uv };
        for direction in [-1.0, 1.0] {
            let mut path = vec![[0.0, 1.0], [0.0, 0.0]];
            for i in 0..=16 {
                path.push([direction * TAU * (0.5 + f64::from(i) / 32.0), 1.0]);
            }
            let trim = Trim::new(&cone, uv.domain, vec![path]);
            assert_eq!(trim.d[1], 0.0);
            assert_eq!(trim.d[3], 1.0);
            assert!(trim.inside([TAU * (0.5 + direction * 0.25), 0.5]));
            assert!(!trim.inside([TAU * (0.5 - direction * 0.25), 0.5]));
        }
    }
}
