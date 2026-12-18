//! Reconstructing the traversal when the compressed mesh needs its normal data.
//! Based on the compressed tessellation notes and decoder in Caly.Rendering.Scene3D
//! (MIT, Copyright (c) 2026 BobLd, revision bc36ce584c08a3e701a77e61032adaa1e673f110).
//! <https://github.com/CalyPdf/Caly.Rendering.Scene3D>. The complete notice is in
//! crates/prc-brep/LICENSE-Caly.Rendering.Scene3D and the Android licence assets.
//!
//! Only tried after the ordinary walk fails. Stored normals are needed here for
//! connectivity. The mesh keeps the usual per-face assembly and shading path.

use super::{Arrays, Rebuilt, V, Walk, add, cross, dot, key, make_ortho_rep_z, scale, sub, unitize};
use std::f64::consts::{FRAC_PI_2, FRAC_PI_4};

pub(in crate::tess) enum Normals {
    Reversed(Vec<bool>),
    Stored { flags: Vec<bool>, angles: Vec<i32>, planar: Vec<bool>, angle_bits: u32 },
}

type Result<T> = std::result::Result<T, &'static str>;

/// Each vertex has either one normal, or an addressable history in insertion order.
enum History {
    Empty,
    One(V, bool),
    Many(Vec<V>),
}

struct Reader<'a> {
    bits: &'a [bool],
    angles: &'a [i32],
    step: f64,
    points: Vec<History>,
    flat: Vec<Option<V>>,
}

impl Reader<'_> {
    fn bit(&mut self) -> Result<bool> {
        let (&v, rest) = self.bits.split_first().ok_or("missing normal bit")?;
        self.bits = rest;
        Ok(v)
    }

    fn normal(&mut self, p: [V; 3]) -> Result<V> {
        let flip = self.bit()?;
        let sx = if self.bit()? { -1.0 } else { 1.0 };
        let sy = if self.bit()? { -1.0 } else { 1.0 };
        let &[a, b, ref rest @ ..] = self.angles else { return Err("missing normal angles") };
        self.angles = rest;
        let (a, b) = (f64::from(a) * self.step, f64::from(b) * self.step);
        if !(0.0..=FRAC_PI_2).contains(&a) || !(0.0..=FRAC_PI_2).contains(&b) {
            return Err("invalid normal angles");
        }
        let (x, mut z) = axes(p);
        z = unitize(z).or_else(|| make_ortho_rep_z(x)).ok_or("no normal frame")?;
        if flip {
            z = scale(z, -1.0);
        }
        let y = unitize(cross(z, x)).ok_or("no normal axis")?;
        let (sa, ca) = sin_cos(a);
        let (sb, cb) = sin_cos(b);
        Ok(add(add(scale(x, sx * ca * cb), scale(y, sy * sa * cb)), scale(z, sb)))
    }

    fn corner(&mut self, point: u32, p: [V; 3]) -> Result<V> {
        let id = point as usize;
        match self.points.get(id).ok_or("unknown normal vertex")? {
            History::Empty => {
                let multi = self.bit()?;
                let n = self.normal(p)?;
                self.points[id] = History::One(n, multi);
                Ok(n)
            }
            History::One(v, false) => Ok(*v),
            history => {
                // An index counts backwards from the last normal for this vertex.
                // The width in PRC 11.1 is 1 + ceil(log2(last)), with 1 bit for zero.
                let last = match history {
                    History::Many(list) => list.len() - 1,
                    _ => 0,
                };
                if self.bit()? {
                    let width = if last < 2 { 1 } else { (last - 1).ilog2() + 2 };
                    let mut back = 0usize;
                    for i in 0..width {
                        back |= usize::from(self.bit()?) << i;
                    }
                    let index = last.checked_sub(back).ok_or("normal reference out of range")?;
                    match &self.points[id] {
                        History::One(n, _) => Ok(*n),
                        History::Many(list) => Ok(list[index]),
                        History::Empty => Err("missing normal history"),
                    }
                } else {
                    let v = self.normal(p)?;
                    match &mut self.points[id] {
                        History::One(first, _) => self.points[id] = History::Many(vec![*first, v]),
                        History::Many(values) => values.push(v),
                        History::Empty => return Err("missing normal history"),
                    }
                    Ok(v)
                }
            }
        }
    }

    // A planar face stores one normal. Otherwise all three corners consume data,
    // even though only the first one determines how the next edges are visited.
    fn side(&mut self, face: usize, planar: &[bool], ids: [u32; 3], p: [V; 3]) -> Result<bool> {
        let n = if *planar.get(face).ok_or("unknown normal face")? {
            match self.flat[face] {
                Some(v) => v,
                None => {
                    let v = self.corner(ids[0], p)?;
                    self.flat[face] = Some(v);
                    v
                }
            }
        } else {
            let v = self.corner(ids[0], p)?;
            self.corner(ids[1], p)?;
            self.corner(ids[2], p)?;
            v
        };
        let [a, b, c] = p;
        Ok(dot(cross(sub(c, scale(add(a, b), 0.5)), sub(b, a)), n) < 0.0)
    }
}

// Choose the local frame at the corner closest to a right angle (PRC 7.8.9.4).
fn axes([a, b, c]: [V; 3]) -> (V, V) {
    let [ab, ac, bc] = [sub(b, a), sub(c, a), sub(c, b)];
    let (Some(u), Some(v), Some(w)) = (unitize(ab), unitize(ac), unitize(bc)) else {
        return (unitize(bc).unwrap_or(bc), cross(unitize(ab).unwrap_or(ab), unitize(ac).unwrap_or(ac)));
    };
    let angle = |p: V, q: V| {
        let d = dot(unitize(p).unwrap_or(p), unitize(q).unwrap_or(q)).clamp(-1.0, 1.0);
        let d = if d > 1.0 - 1e-12 {
            1.0
        } else if d < -1.0 + 1e-12 {
            -1.0
        } else {
            d
        };
        (d.acos() - FRAC_PI_2).abs()
    };
    let (i, j, k) = (angle(u, v), angle(w, scale(u, -1.0)), angle(scale(v, -1.0), scale(w, -1.0)));
    if i < j && i < k {
        (u, cross(u, v))
    } else if j < k {
        (w, cross(u, w))
    } else {
        (scale(v, -1.0), cross(v, w))
    }
}

// The format approximates both functions on the first octant. A different
// approximation can change the sign test at a nearly flat triangle.
fn sin_cos(t: f64) -> (f64, f64) {
    let x = if t > FRAC_PI_4 { FRAC_PI_2 - t } else { t };
    let d = x * x;
    let s = x * (1.0 - d / 6.0 * (1.0 - d / 20.0 * (1.0 - d / 42.0)));
    let c = 1.0 - d / 2.0 * (1.0 - d / 12.0 * (1.0 - d / 30.0));
    if t > FRAC_PI_4 { (c, s) } else { (s, c) }
}

// At a collinear edge the sign of the two made axes is determined with the
// transverse axis itself. A zero dot product retains the constructed frame.
fn point(lo: V, hi: V, w: V, d: V) -> Result<V> {
    let mid = scale(add(lo, hi), 0.5);
    let far = sub(w, mid);
    let x = unitize(sub(lo, hi)).ok_or("undefined apex frame")?;
    let frame = unitize(cross(x, far)).and_then(|z| Some((unitize(cross(z, x))?, z)));
    let Some((y, z)) = frame.or_else(|| {
        let z = make_ortho_rep_z(x)?;
        let y = unitize(cross(z, x))?;
        Some(if dot(far, y) < 0.0 { (scale(y, -1.0), scale(z, -1.0)) } else { (y, z) })
    }) else {
        return Err("undefined apex frame");
    };
    Ok(add(add(add(mid, scale(x, d[0])), scale(y, d[1])), scale(z, d[2])))
}

/// A new point whose two transverse deltas are zero is collinear with its
/// entering edge. Rounding alone can decide the sign there. If that leads
/// to a third use of an edge, try the other side at the last such fork once.
/// Both attempts must consume all input and satisfy every topology check.
pub(in crate::tess) fn recover(a: &Arrays<'_>, faces: &[u32], normals: &Normals) -> Result<Rebuilt> {
    let mut retry = None;
    let result = walk(a, faces, normals, None, &mut retry);
    match (result, retry) {
        (Err(_), Some(i)) => walk(a, faces, normals, Some(i), &mut None),
        (result, _) => result,
    }
}

fn walk(a: &Arrays<'_>, faces: &[u32], normals: &Normals, flip: Option<usize>, retry: &mut Option<usize>) -> Result<Rebuilt> {
    if faces.len() != a.triangles
        || !(a.edge_status.len() == a.triangles || a.edge_status.len() == a.triangles.saturating_mul(3))
        || !a.points.len().is_multiple_of(3)
    {
        return Err("inconsistent triangle arrays");
    }
    if let Normals::Reversed(flags) = normals {
        if flags.len() != a.triangles {
            return Err("invalid side count");
        }
    }
    let mut fork = None;
    let mut stored = match normals {
        Normals::Stored { flags, angles, planar, angle_bits } => {
            if !(1..=16).contains(angle_bits) || !angles.len().is_multiple_of(2) {
                return Err("invalid normal data");
            }
            let points = a.points.len() / 3;
            // 8-byte units. Four each for the history tag with its inline first
            // vector and a planar cache entry, six per normal for growing lists.
            if points > a.is_reference.len() || points > a.triangles.saturating_mul(3) || angles.len() > a.triangles.saturating_mul(6) {
                return Err("excess normal data");
            }
            let used = points.saturating_mul(4).saturating_add(planar.len().saturating_mul(4)).saturating_add(angles.len().saturating_mul(3));
            if used > a.limit {
                return Err("normal budget");
            }
            Some((
                Reader {
                    bits: flags,
                    angles,
                    step: FRAC_PI_2 / f64::from((1u32 << angle_bits) - 1),
                    points: (0..points).map(|_| History::Empty).collect(),
                    flat: vec![None; planar.len()],
                },
                planar,
                used,
            ))
        }
        Normals::Reversed(_) => None,
    };
    let allowance = a.limit - stored.as_ref().map_or(0, |s| s.2);
    if a.triangles > allowance / 2 {
        return Err("walk budget");
    }
    let mut w = Walk::new(a.triangles, allowance);
    for (i, &f) in faces.iter().enumerate() {
        while let Some(edge) = w.stack.pop() {
            if !w.closed(edge) {
                w.next = Some(edge);
                break;
            }
        }
        let status = a.edge_status[i];
        if stored.is_some()
            && w.next.is_some()
            && status & 3 != 0
            && a.is_reference.get(w.slot) == Some(&false)
            && matches!(a.points.get(w.pi..w.pi.saturating_add(3)), Some([_, 0, 0]))
        {
            fork = Some(i);
        }
        let ([x, y, z], _) = w.triangle(a, point)?;

        let (x, y) = key(x, y);
        if x == y || x == z || y == z {
            return Err("repeated vertex");
        }
        for e in [(x, y), key(y, z), key(z, x)] {
            let count = w.edges.entry(e).or_default();
            if *count >= 2 {
                *retry = fork;
                return Err("overused edge");
            }
            *count += 1;
        }
        let reversed = match (normals, &mut stored) {
            (Normals::Reversed(v), _) => *v.get(i).ok_or("missing side")?,
            (_, Some((reader, planar, _))) => reader.side(f as usize, planar, [x, y, z], [w.get(x)?, w.get(y)?, w.get(z)?])?,
            _ => return Err("missing normals"),
        };
        let reversed = reversed != (flip == Some(i));
        let (left, right) = if reversed { (y, x) } else { (x, y) };
        for (flag, base, far) in [(1, right, left), (2, left, right)] {
            let (p, q) = key(base, z);
            if status & flag != 0 && !w.closed((p, q, far)) {
                w.stack.push((p, q, far));
            }
        }
        w.tris.push(if reversed { [x, y, z] } else { [x, z, y] });
        if w.held() > allowance {
            return Err("walk budget");
        }
    }
    if w.stack.iter().any(|&e| !w.closed(e)) || w.slot != a.is_reference.len() || w.ri != a.references.len() || w.pi != a.points.len() {
        return Err("unused arrays");
    }
    if let Some((r, _, _)) = stored {
        if !r.angles.is_empty() || !r.bits.is_empty() {
            return Err("unused normals");
        }
    }
    if !w.pos.iter().flatten().all(|v| v.is_finite()) {
        return Err("nonfinite vertex");
    }
    Ok(Rebuilt { positions: w.pos, triangles: w.tris })
}

#[cfg(test)]
#[allow(clippy::unwrap_used)]
mod tests {
    use super::*;

    fn sample<'a>(status: &'a [i32]) -> Arrays<'a> {
        Arrays {
            tolerance: 1.0,
            origin: [0.0; 3],
            points: &[0, 0, 0, 2, 0, 0, -1, 2, 0, 0, -2, 0],
            edge_status: status,
            triangles: 3,
            is_reference: &[false, false, false, false, true],
            references: &[1],
            limit: 512,
        }
    }
    fn planar() -> Normals {
        Normals::Stored { flags: vec![false, true, false, false], angles: vec![0, 1023], angle_bits: 10, planar: vec![true] }
    }

    #[test]
    fn a_reference_closes_the_surface_only_on_the_normal_selected_side() {
        for status in [&[2, 2, 0][..], &[2, 2, 0, 0, 0, 0, 0, 0, 0]] {
            let a = sample(status);
            assert!(super::super::rebuild(&a).is_err());
            for n in [Normals::Reversed(vec![false, false, true]), planar()] {
                let mesh = recover(&a, &[0, 0, 0], &n).unwrap();
                assert_eq!(mesh.triangles, [[0, 2, 1], [0, 3, 2], [0, 3, 1]]);
                assert_eq!(mesh.positions[3], [-2.0, 1.0, 0.0]);
            }
        }
    }
    #[test]
    fn stored_history_counts_references_back_from_the_last_entry() {
        let mut r = Reader {
            bits: &[true, false, false, false, false, true, false, false, true, true, true, false],
            angles: &[0, 1, 0, 1],
            step: FRAC_PI_2,
            points: vec![History::Empty],
            flat: Vec::new(),
        };
        let p = [[0.0; 3], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]];
        let a = r.corner(0, p).unwrap();
        let b = r.corner(0, p).unwrap();
        assert!(a[2] > 0.99 && b[2] < -0.99);
        assert_eq!(r.corner(0, p).unwrap(), a);
        assert_eq!(r.corner(0, p).unwrap(), b);
        assert!(r.bits.is_empty() && r.angles.is_empty());
        assert!(r.corner(0, p).is_err());
    }
    #[test]
    fn malformed_data_and_exhausted_budgets_do_not_produce_partial_meshes() {
        let a = sample(&[2, 2, 0]);
        assert!(recover(&a, &[0, 0, 1], &planar()).is_err());
        assert!(recover(&a, &[0, 0, 0], &Normals::Reversed(vec![false; 2])).is_err());
        for (flags, angles) in
            [(vec![false; 3], vec![0, 1023]), (vec![false; 4], vec![0, 1024]), (vec![false; 5], vec![0, 1023]), (vec![false; 4], vec![0, 1023, 0, 1])]
        {
            let n = Normals::Stored { flags, angles, angle_bits: 10, planar: vec![true] };
            assert!(recover(&a, &[0; 3], &n).is_err());
        }
        assert!(recover(&Arrays { limit: 4, ..sample(&[2, 2, 0]) }, &[0; 3], &planar()).is_err());
        assert!(recover(&Arrays { references: &[88], ..sample(&[2, 2, 0]) }, &[0; 3], &planar()).is_err());
        assert!(recover(&Arrays { references: &[2], ..sample(&[2, 2, 0]) }, &[0; 3], &planar()).is_err());
        assert!(recover(&sample(&[2, 2, 3]), &[0; 3], &planar()).is_err());
    }
    #[test]
    fn zero_residue_keeps_the_constructed_frame_in_the_normal_walk() {
        let p = point([0.0; 3], [-2.0, 0.0, 0.0], [5.0, 0.0, 0.0], [1.0, 2.0, 3.0]).unwrap();
        assert_eq!(p, [0.0, 2.0, 3.0]);
        assert!(point([0.0; 3], [0.0; 3], [1.0; 3], [1.0; 3]).is_err());
    }
}
