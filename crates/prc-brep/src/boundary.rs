//! Faces whose surface cannot be evaluated, cut from their edges alone.
//!
//! Some surfaces are stored in forms not evaluated here (`Blend02` rolling-ball blends,
//! `Blend03`), and some faces name a surface that was not read. Their edges still carry 3D
//! curves (or end vertices), so the face is rebuilt from its boundary, as a face filling the
//! gap between its neighbours:
//!
//! - one loop of four coedges (a fillet strip, the usual blend face): a bilinearly blended
//!   Coons patch of the four sides, which keeps a constant-radius fillet's round section;
//! - any other loops: a constrained Delaunay triangulation of the loops projected onto the
//!   plane of the first (outer) loop, inside by the even-odd rule, with no inner points.
//!
//! Triangles turn counter-clockwise about the outer loop's own normal (Newell's), which is the
//! side a loop runs counter-clockwise about: the surface's normal side, as for evaluated faces.
//! The points carry no normals; the caller works them out from the triangles.

use std::collections::HashMap;

use spade::{ConstrainedDelaunayTriangulation, Point2, Triangulation};

use crate::model::{Context, P3, Topo, TopoId, add, cross, length, scale, sub, unit};

/// The most points one side of a Coons patch is cut into.
const MAX_SIDE_STEPS: usize = 64;
/// The most points one edge is followed by.
const MAX_EDGE_POINTS: usize = 1024;

/// Points and counter-clockwise triangles.
pub(crate) type Patch = (Vec<P3>, Vec<[u32; 3]>);

/// Face `f` cut from its edges, within `allowance` triangles; `None` when an edge has neither a
/// curve nor both vertices, or the loops bound no area.
pub(crate) fn face_from_edges(ctx: &Context, f: TopoId, chord: f64, allowance: usize) -> Option<Patch> {
    let Some(Topo::Face { loops, .. }) = ctx.topology.get(f) else { return None };
    let mut rings = Vec::with_capacity(loops.len());
    for &l in loops {
        let sides = loop_sides(ctx, l, chord)?;
        if !sides.is_empty() {
            rings.push(sides);
        }
    }
    let outer = rings.first()?;
    let n = newell(&outer.concat());
    if !(length(n) > 0.0 && length(n).is_finite()) {
        return None;
    }
    let normal = unit(n);
    // Loops whose sides do not meet (edges stored out of order, trims that miss) are left out
    // rather than drawn as spikes.
    if !rings.iter().all(|r| closes(r)) {
        return None;
    }
    let (points, mut tris) = match rings.as_slice() {
        [sides] if sides.len() == 4 => coons(sides, allowance)?,
        _ => flat(&rings, normal, allowance)?,
    };
    tris.retain(|&t| has_area(&points, t));
    if tris.is_empty() {
        return None;
    }
    // Keep the outer loop's turn, whichever way the patch's own parameters ran.
    let facing = tris.iter().fold([0.0; 3], |acc, &t| add(acc, triangle_normal(&points, t)));
    if crate::model::dot(facing, normal) < 0.0 {
        for t in &mut tris {
            t.swap(1, 2);
        }
    }
    Some((points, tris))
}

/// A loop's coedges as 3D polylines in the loop's direction, each starting where the one before
/// ended.
fn loop_sides(ctx: &Context, l: TopoId, chord: f64) -> Option<Vec<Vec<P3>>> {
    let Some(Topo::Loop { coedges }) = ctx.topology.get(l) else { return None };
    let mut sides: Vec<Vec<P3>> = Vec::with_capacity(coedges.len());
    for &c in coedges {
        let Some(Topo::CoEdge { edge, reversed, .. }) = ctx.topology.get(c) else { return None };
        let mut side = edge_points(ctx, (*edge)?, chord)?;
        if *reversed {
            side.reverse();
        }
        sides.push(side);
    }
    // Writers do not always store the coedges' sense to match their edges: each side is turned
    // to start where the one before ends (the first to end where the second starts).
    let near = |a: P3, b: P3| length(sub(a, b));
    if let [first, second, ..] = sides.as_mut_slice()
        && let (Some(&fs), Some(&fe), Some(&ss), Some(&se)) = (first.first(), first.last(), second.first(), second.last())
        && near(fs, ss).min(near(fs, se)) < near(fe, ss).min(near(fe, se))
    {
        first.reverse();
    }
    for k in 1..sides.len() {
        let end = sides[k - 1].last().copied();
        if let (Some(end), Some(&s0), Some(&s1)) = (end, sides[k].first(), sides[k].last())
            && near(end, s1) < near(end, s0)
        {
            sides[k].reverse();
        }
    }
    sides.retain(|s| s.len() >= 2);
    Some(sides)
}

/// Share of a loop's size its sides may miss each other by.
const GAP_SHARE: f64 = 0.02;

/// Whether each side of a loop starts where the one before ends, within [`GAP_SHARE`] of the
/// loop's size.
fn closes(sides: &[Vec<P3>]) -> bool {
    let all: Vec<P3> = sides.concat();
    let Some(&first) = all.first() else { return false };
    let size = all.iter().map(|p| length(sub(*p, first))).fold(0.0, f64::max);
    if !(size > 0.0 && size.is_finite()) {
        return false;
    }
    (0..sides.len()).all(|k| match (sides[k].last(), sides[(k + 1) % sides.len()].first()) {
        (Some(&a), Some(&b)) => length(sub(a, b)) <= size * GAP_SHARE,
        _ => false,
    })
}

/// An edge's 3D curve within its trim, else the straight line between its vertices.
fn edge_points(ctx: &Context, e: TopoId, chord: f64) -> Option<Vec<P3>> {
    let Some(Topo::Edge { curve, trim, start, end }) = ctx.topology.get(e) else { return None };
    let vertex = |v: &Option<TopoId>| match v.and_then(|v| ctx.topology.get(v)) {
        Some(Topo::Vertex(p)) => Some(*p),
        _ => None,
    };
    let from_curve = curve.as_ref().and_then(|c| {
        let (t0, t1) = trim.or_else(|| c.range())?;
        c.polyline(t0, t1, chord, MAX_EDGE_POINTS)
    });
    match from_curve {
        Some(p) if p.len() >= 2 && p.iter().flatten().all(|x| x.is_finite()) => Some(p),
        _ => Some(vec![vertex(start)?, vertex(end)?]),
    }
}

/// The normal of a closed polygon by Newell's method, as long as twice its area.
fn newell(ring: &[P3]) -> P3 {
    let mut n = [0.0; 3];
    for (k, a) in ring.iter().enumerate() {
        let b = ring[(k + 1) % ring.len()];
        n[0] += (a[1] - b[1]) * (a[2] + b[2]);
        n[1] += (a[2] - b[2]) * (a[0] + b[0]);
        n[2] += (a[0] - b[0]) * (a[1] + b[1]);
    }
    n
}

fn triangle_normal(points: &[P3], t: [u32; 3]) -> P3 {
    let p = t.map(|k| points.get(k as usize).copied().unwrap_or([0.0; 3]));
    cross(sub(p[1], p[0]), sub(p[2], p[0]))
}

fn has_area(points: &[P3], t: [u32; 3]) -> bool {
    let p = t.map(|k| points.get(k as usize).copied().unwrap_or([0.0; 3]));
    let size = length(sub(p[1], p[0])).max(length(sub(p[2], p[0])));
    length(triangle_normal(points, t)) > size * size * 1e-12
}

/// `side` resampled to `n` points evenly by length.
fn resample(side: &[P3], n: usize) -> Vec<P3> {
    let mut at = Vec::with_capacity(side.len());
    let mut total = 0.0;
    at.push(0.0);
    for w in side.windows(2) {
        total += length(sub(w[1], w[0]));
        at.push(total);
    }
    let (Some(&first), Some(&last)) = (side.first(), side.last()) else { return Vec::new() };
    if total <= 0.0 {
        return vec![first; n];
    }
    let mut out = Vec::with_capacity(n);
    let mut k = 0;
    for i in 0..n {
        let s = total * i as f64 / (n - 1) as f64;
        while k + 2 < at.len() && at[k + 1] < s {
            k += 1;
        }
        let (a, b) = (side[k], side.get(k + 1).copied().unwrap_or(last));
        let span = at.get(k + 1).copied().unwrap_or(total) - at[k];
        let t = if span > 0.0 { ((s - at[k]) / span).clamp(0.0, 1.0) } else { 0.0 };
        out.push(add(a, scale(sub(b, a), t)));
    }
    out
}

/// Points to cut a side into: as many as it was followed by, at least two.
fn side_steps(a: &[P3], b: &[P3]) -> usize {
    a.len().max(b.len()).clamp(2, MAX_SIDE_STEPS)
}

/// The Coons patch of four sides running round a loop: `s` along the first side, `t` along the
/// fourth run backwards.
fn coons(sides: &[Vec<P3>], allowance: usize) -> Option<Patch> {
    let [s0, s1, s2, s3] = sides else { return None };
    let (mut n, mut m) = (side_steps(s0, s2), side_steps(s1, s3));
    while 2 * (n - 1) * (m - 1) > allowance.max(2) && (n > 2 || m > 2) {
        if n >= m { n = (n / 2).max(2) } else { m = (m / 2).max(2) }
    }
    let bottom = resample(s0, n);
    let right = resample(s1, m);
    let mut top = resample(s2, n);
    top.reverse();
    let mut left = resample(s3, m);
    left.reverse();
    let (p00, p10, p11, p01) = (bottom[0], bottom[n - 1], top[n - 1], top[0]);
    let mut points = Vec::with_capacity(n * m);
    for j in 0..m {
        let t = j as f64 / (m - 1) as f64;
        for i in 0..n {
            let s = i as f64 / (n - 1) as f64;
            let ruled_s = add(scale(bottom[i], 1.0 - t), scale(top[i], t));
            let ruled_t = add(scale(left[j], 1.0 - s), scale(right[j], s));
            let corners = add(
                add(scale(p00, (1.0 - s) * (1.0 - t)), scale(p10, s * (1.0 - t))),
                add(scale(p01, (1.0 - s) * t), scale(p11, s * t)),
            );
            points.push(sub(add(ruled_s, ruled_t), corners));
        }
    }
    let at = |i: usize, j: usize| (j * n + i) as u32;
    let mut tris = Vec::with_capacity(2 * (n - 1) * (m - 1));
    for j in 0..m - 1 {
        for i in 0..n - 1 {
            tris.push([at(i, j), at(i + 1, j), at(i + 1, j + 1)]);
            tris.push([at(i, j), at(i + 1, j + 1), at(i, j + 1)]);
        }
    }
    Some((points, tris))
}

/// The loops projected onto the plane through the outer loop square to `normal`, cut by a
/// constrained Delaunay triangulation of their points alone.
fn flat(rings: &[Vec<Vec<P3>>], normal: P3, allowance: usize) -> Option<Patch> {
    // Two directions in the plane, (x, y, normal) right-handed.
    let helper = if normal[0].abs() < 0.9 { [1.0, 0.0, 0.0] } else { [0.0, 1.0, 0.0] };
    let x = unit(cross(helper, normal));
    let y = cross(normal, x);
    let to = |p: P3| [crate::model::dot(p, x), crate::model::dot(p, y)];
    let mut cdt: ConstrainedDelaunayTriangulation<Point2<f64>> = ConstrainedDelaunayTriangulation::new();
    let mut handles: HashMap<(u64, u64), spade::handles::FixedVertexHandle> = HashMap::new();
    let mut points: Vec<P3> = Vec::new();
    let mut segments: Vec<[[f64; 2]; 2]> = Vec::new();
    let mut insert = |cdt: &mut ConstrainedDelaunayTriangulation<Point2<f64>>, p: P3| {
        let q = to(p);
        let flush = |v: f64| if v.abs() < spade::MIN_ALLOWED_VALUE * 1e3 { 0.0 } else { v };
        let q = [flush(q[0]), flush(q[1])];
        let key = (q[0].to_bits(), q[1].to_bits());
        if let Some(h) = handles.get(&key) {
            return Some((*h, q));
        }
        let h = cdt.insert(Point2::new(q[0], q[1])).ok()?;
        if h.index() >= points.len() {
            points.resize(h.index() + 1, p);
        }
        points[h.index()] = p;
        handles.insert(key, h);
        Some((h, q))
    };
    for ring in rings {
        let ring: Vec<P3> = ring.concat();
        for k in 0..ring.len() {
            let (ha, qa) = insert(&mut cdt, ring[k])?;
            let (hb, qb) = insert(&mut cdt, ring[(k + 1) % ring.len()])?;
            if ha != hb {
                cdt.try_add_constraint(ha, hb);
                segments.push([qa, qb]);
            }
        }
    }
    let inside = |q: [f64; 2]| {
        let mut n = 0usize;
        for [a, b] in &segments {
            if (a[0] > q[0]) != (b[0] > q[0]) {
                let t = (q[0] - a[0]) / (b[0] - a[0]);
                if a[1] + (b[1] - a[1]) * t < q[1] {
                    n += 1;
                }
            }
        }
        n % 2 == 1
    };
    let mut tris = Vec::new();
    for f in cdt.inner_faces() {
        let vs = f.vertices();
        let c = vs.iter().fold([0.0, 0.0], |acc, v| [acc[0] + v.position().x / 3.0, acc[1] + v.position().y / 3.0]);
        if inside(c) {
            tris.push(vs.map(|v| v.fix().index() as u32));
        }
        if tris.len() >= allowance.max(1) {
            break;
        }
    }
    Some((points, tris))
}
