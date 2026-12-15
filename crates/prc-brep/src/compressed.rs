//! Compressed solid bodies (`PRC_TYPE_TOPO_BrepDataCompress`, 156) [WD 7.9.20].
//!
//! A translation into Rust of the compressed body reader of Caly.Rendering.Scene3D
//! (`PrcCompressedBrepReader`, MIT, Copyright (c) 2026 BobLd,
//! <https://github.com/CalyPdf/Caly.Rendering.Scene3D>; the notice is in
//! `LICENSE-Caly.Rendering.Scene3D`), which reads the structures of prc-rs's
//! `prc.json` (MIT) with the corrections of the PDF Association's issues on the draft: the widths
//! and tolerances of compressed points (#706), the circle of an iso NURBS face stored without its
//! type and ends (#582), the ends a Hermite curve always has (#583), the entities that end the
//! loops of an ana face (#696), and the two caches vertices and curves are numbered in (#705,
//! #847). What it reads is kept as plain lists; [`crate::compressed_mesh`] makes faces of them.
//!
//! A vertex or curve is stored by the first face that needs it and named by an index afterwards.
//! The index counts in the cache of the kind of face that stored it: those stored by iso faces
//! from 0, those stored by ana faces from the iso count the body's header gives.

use craft_prc::{BitReader, PrcError};

use crate::model::{NurbsSurface, P3, Surface, add, cross, length, scale};

/// A curve that has no data of its own: an iso face's deduced side, or a natural boundary of
/// an iso NURBS face.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum CurveKind {
    Line,
    Circle,
    Hermite,
    Composite,
    /// A side an iso face deduces (sides 3 and 4), or a line an iso NURBS face deduces.
    Implicit,
    /// A natural boundary of an iso NURBS face.
    IsoBoundary,
}

/// What a circle stores (see [`Curve::data`]).
pub(crate) const PARTICULAR: u8 = 1;
pub(crate) const FULL: u8 = 2;
pub(crate) const OVER_HALF_TURN: u8 = 4;

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Curve {
    pub(crate) kind: CurveKind,
    /// Vertex numbers, or `None` for a curve with no ends of its own.
    pub(crate) start: Option<usize>,
    pub(crate) end: Option<usize>,
    /// A circle: the centre and normal (full), the middle of the arc (particular) or the centre
    /// (general). A Hermite curve: the count of points, the inner points as steps, then a
    /// tangent at each point.
    pub(crate) data: Vec<f64>,
    /// A composite curve's members.
    pub(crate) members: Vec<usize>,
    pub(crate) flags: u8,
}

/// The kinds of compressed faces (their type tokens).
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) enum FaceKind {
    IsoPlane = 2,
    IsoCylinder = 3,
    IsoTorus = 4,
    IsoSphere = 5,
    IsoCone = 6,
    IsoNurbs = 7,
    AnaPlane = 8,
    AnaCylinder = 9,
    AnaTorus = 10,
    AnaSphere = 11,
    AnaCone = 12,
    AnaNurbs = 13,
    AnaGeneric = 14,
}

impl FaceKind {
    fn from_token(v: u8) -> Option<Self> {
        Some(match v {
            2 => Self::IsoPlane,
            3 => Self::IsoCylinder,
            4 => Self::IsoTorus,
            5 => Self::IsoSphere,
            6 => Self::IsoCone,
            7 => Self::IsoNurbs,
            8 => Self::AnaPlane,
            9 => Self::AnaCylinder,
            10 => Self::AnaTorus,
            11 => Self::AnaSphere,
            12 => Self::AnaCone,
            13 => Self::AnaNurbs,
            14 => Self::AnaGeneric,
            _ => return None,
        })
    }

    pub(crate) fn iso(self) -> bool {
        self <= Self::IsoNurbs
    }
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Face {
    pub(crate) kind: FaceKind,
    pub(crate) with_shell: bool,
    /// Each loop's curves.
    pub(crate) loops: Vec<Vec<usize>>,
    /// What the face stores of its surface (see the readers).
    pub(crate) data: Vec<f64>,
    /// An iso face's corner vertices (`None` where not stored).
    pub(crate) vertices: Vec<Option<usize>>,
    /// A NURBS face's surface (into [`CompressedBody::nurbs`]) or a generic face's (into
    /// [`CompressedBody::generic`]).
    pub(crate) surface: Option<usize>,
}

/// A B-spline surface of a compressed face, and whether it closes each way.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Nurbs {
    pub(crate) surface: NurbsSurface,
    pub(crate) closed_u: bool,
    pub(crate) closed_v: bool,
}

/// What a compressed body holds, as lists.
#[derive(Debug, Clone, PartialEq, Default)]
pub(crate) struct CompressedBody {
    pub(crate) tolerance: f64,
    pub(crate) vertices: Vec<P3>,
    pub(crate) curves: Vec<Curve>,
    pub(crate) faces: Vec<Face>,
    pub(crate) nurbs: Vec<Nurbs>,
    pub(crate) generic: Vec<Surface>,
}

/// Most control points a surface may announce.
const MAX_CONTROL_POINTS: u64 = 1 << 26;
/// Deepest nesting of composite curves.
const MAX_DEPTH: usize = 32;

/// A compressed entity type token: a curve (`true`) of type 0-2, 12 or 13, or a face or loop
/// marker (`false`) of type 0-14.
fn entity_type(r: &mut BitReader<'_>) -> Result<(bool, u8), PrcError> {
    if !r.bit()? {
        let face = r.bits(4)?;
        if face > 14 {
            return Err(malformed(format!("compressed face type {face}")));
        }
        return Ok((false, face as u8));
    }
    let curve = r.bits(2)?;
    if curve < 3 {
        return Ok((true, curve as u8));
    }
    match r.bits(2)? {
        0 => Ok((true, 12)),
        1 => Ok((true, 13)),
        rare => Err(malformed(format!("compressed curve type 3/{rare}"))),
    }
}

fn peek_type(r: &BitReader<'_>) -> Result<(bool, u8), PrcError> {
    entity_type(&mut r.clone())
}

fn malformed(what: impl Into<String>) -> PrcError {
    PrcError::Malformed(what.into())
}

fn vbn_point(r: &mut BitReader<'_>, width: u32, tolerance: f64) -> Result<P3, PrcError> {
    Ok([r.double_vbn(tolerance, width)?, r.double_vbn(tolerance, width)?, r.double_vbn(tolerance, width)?])
}

fn vector3(r: &mut BitReader<'_>) -> Result<P3, PrcError> {
    Ok([r.double()?, r.double()?, r.double()?])
}

/// A compressed point: six bits of width; none is the origin; up to 30 three numbers of that
/// width; more three plain doubles (issue #706).
fn compressed_point(r: &mut BitReader<'_>, tolerance: f64) -> Result<P3, PrcError> {
    match r.bits(6)? {
        0 => Ok([0.0; 3]),
        w @ 1..=30 => vbn_point(r, w, tolerance),
        _ => vector3(r),
    }
}

/// Reads one compressed body's lists from its header on; the caller reads the content body
/// before and the faces' `BaseTopology` after.
pub(crate) struct BodyReader<'r, 'a> {
    r: &'r mut BitReader<'a>,
    body: CompressedBody,
    point_tolerance: f64,
    reference_bits: u32,
    iso_vertex_count: u32,
    iso_edge_count: u32,
    iso_vertices: Vec<usize>,
    ana_vertices: Vec<usize>,
    iso_curves: Vec<usize>,
    ana_curves: Vec<usize>,
    iso_face: bool,
    /// Whether curves end at vertices (a face's) or at points (a wire body's).
    trims_face: bool,
    depth: usize,
}

impl<'r, 'a> BodyReader<'r, 'a> {
    pub(crate) fn new(
        r: &'r mut BitReader<'a>,
        tolerance: f64,
        reference_bits: u32,
        iso_vertex_count: u32,
        iso_edge_count: u32,
    ) -> Result<Self, PrcError> {
        if !(tolerance > 0.0 && tolerance.is_finite()) {
            return Err(malformed("compressed body tolerance"));
        }
        if reference_bits > 32 {
            return Err(malformed(format!("{reference_bits}-bit references")));
        }
        Ok(Self {
            r,
            body: CompressedBody { tolerance, ..CompressedBody::default() },
            point_tolerance: tolerance / 100.0,
            reference_bits,
            iso_vertex_count,
            iso_edge_count,
            iso_vertices: Vec::new(),
            ana_vertices: Vec::new(),
            iso_curves: Vec::new(),
            ana_curves: Vec::new(),
            iso_face: false,
            trims_face: true,
            depth: 0,
        })
    }

    /// A reader of a wire body's one curve, whose ends are points.
    pub(crate) fn for_wire(r: &'r mut BitReader<'a>, tolerance: f64) -> Result<Self, PrcError> {
        let mut b = Self::new(r, if tolerance > 0.0 && tolerance.is_finite() { tolerance } else { 1e-6 }, 0, 0, 0)?;
        b.trims_face = false;
        Ok(b)
    }

    pub(crate) fn finish(self) -> CompressedBody {
        self.body
    }

    /// Whether the body is one shell (else connexes follow).
    pub(crate) fn one_shell(&mut self) -> Result<bool, PrcError> {
        self.r.bit()
    }

    pub(crate) fn face_count(&self) -> usize {
        self.body.faces.len()
    }

    fn count(&self, n: u64, min_bits: usize, what: &'static str) -> Result<usize, PrcError> {
        let n = usize::try_from(n).map_err(|_| malformed(what))?;
        if n.saturating_mul(min_bits) > self.r.remaining() {
            return Err(PrcError::Truncated(what));
        }
        Ok(n)
    }

    fn point(&mut self) -> Result<P3, PrcError> {
        compressed_point(self.r, self.point_tolerance)
    }

    // ---- vertices

    /// A vertex: a point stored now (the flag "already stored" is set when it is NOT stored
    /// yet, as prc.json reads it), or the index of one stored before.
    fn vertex(&mut self) -> Result<usize, PrcError> {
        if self.r.bit()? {
            let id = self.body.vertices.len();
            let p = self.point()?;
            self.body.vertices.push(p);
            if self.iso_face {
                self.iso_vertices.push(id)
            } else {
                self.ana_vertices.push(id)
            }
            Ok(id)
        } else {
            let i = self.r.bits(self.reference_bits)?;
            resolve(i, self.iso_vertex_count, &self.iso_vertices, &self.ana_vertices, "vertex")
        }
    }

    fn start_end(&mut self) -> Result<(Option<usize>, Option<usize>), PrcError> {
        if self.trims_face {
            let s = self.vertex()?;
            let e = self.vertex()?;
            Ok((Some(s), Some(e)))
        } else {
            self.point()?;
            self.point()?;
            Ok((None, None))
        }
    }

    // ---- curves

    fn resolve_curve(&self, i: u32) -> Result<usize, PrcError> {
        resolve(i, self.iso_edge_count, &self.iso_curves, &self.ana_curves, "curve")
    }

    fn add_curve(&mut self, c: Curve) -> usize {
        let id = self.body.curves.len();
        self.body.curves.push(c);
        if self.iso_face {
            self.iso_curves.push(id)
        } else {
            self.ana_curves.push(id)
        }
        id
    }

    fn implicit(&mut self, kind: CurveKind, side: usize) -> usize {
        self.add_curve(Curve { kind, start: None, end: None, data: vec![side as f64], members: Vec::new(), flags: 0 })
    }

    fn named_curve(&mut self) -> Result<usize, PrcError> {
        let i = self.r.bits(self.reference_bits)?;
        self.resolve_curve(i)
    }

    fn ref_or_curve(&mut self) -> Result<usize, PrcError> {
        if self.r.bit()? {
            self.curve()
        } else {
            let i = self.r.bits(self.reference_bits)?;
            self.resolve_curve(i)
        }
    }

    /// A curve stored now: its type, then the record of that type.
    pub(crate) fn curve(&mut self) -> Result<usize, PrcError> {
        let (is_curve, t) = peek_type(self.r)?;
        if !is_curve {
            return Err(malformed(format!("compressed face type {t} where a curve is")));
        }
        if self.depth >= MAX_DEPTH {
            return Err(malformed("composite curves nested too deep"));
        }
        self.depth += 1;
        let c = match t {
            0 => self.line(),
            1 => self.circle(false),
            2 => self.hermite(),
            13 => self.composite(),
            _ => Err(PrcError::Unsupported("compressed ellipses (reserved by the format)")),
        };
        self.depth -= 1;
        c
    }

    fn line(&mut self) -> Result<usize, PrcError> {
        entity_type(self.r)?;
        let (start, end) = self.start_end()?;
        Ok(self.add_curve(Curve { kind: CurveKind::Line, start, end, data: Vec::new(), members: Vec::new(), flags: 0 }))
    }

    /// A circle; an iso NURBS face's has neither its type nor its ends (issue #582).
    fn circle(&mut self, iso_spline: bool) -> Result<usize, PrcError> {
        if !iso_spline {
            entity_type(self.r)?;
        }
        let (mut start, mut end) = (None, None);
        let mut data = Vec::new();
        let mut flags = 0;
        if self.r.bit()? {
            flags |= PARTICULAR;
            let full = self.r.bit()?;
            if !iso_spline {
                (start, end) = self.start_end()?;
            }
            if full {
                flags |= FULL;
                data.extend(self.point()?); // centre
                data.extend(self.point()?); // normal
            } else {
                data.extend(self.point()?); // the middle of the arc
            }
        } else {
            if !iso_spline {
                (start, end) = self.start_end()?;
            }
            data.extend(self.point()?); // centre
            if self.r.bit()? {
                flags |= OVER_HALF_TURN;
            }
        }
        Ok(self.add_curve(Curve { kind: CurveKind::Circle, start, end, data, members: Vec::new(), flags }))
    }

    fn hermite(&mut self) -> Result<usize, PrcError> {
        entity_type(self.r)?;
        let (start, end) = self.start_end()?; // always there (issue #583)
        let bits = self.r.bits(4)?;
        let n = self.r.bits(bits)?;
        if n < 2 {
            return Err(malformed(format!("Hermite curve of {n} points")));
        }
        // A point or tangent takes three bits at the least.
        self.count(u64::from(n) * 2 - 2, 3, "Hermite points")?;
        let n = n as usize;
        let mut data = vec![n as f64];
        self.vectors(n - 2, &mut data)?;
        self.vectors(n, &mut data)?;
        Ok(self.add_curve(Curve { kind: CurveKind::Hermite, start, end, data, members: Vec::new(), flags: 0 }))
    }

    /// A six-bit width, then vectors of that many bits at half the body's tolerance (with the
    /// whole one, prc.json's, arcs come out twice as long as their ends are apart), or plain
    /// vectors above 30.
    fn vectors(&mut self, count: usize, out: &mut Vec<f64>) -> Result<(), PrcError> {
        let width = self.r.bits(6)?;
        if width == 0 {
            return Err(malformed("Hermite points of no bits"));
        }
        for _ in 0..count {
            let p = if width > 30 { vector3(self.r)? } else { vbn_point(self.r, width, self.body.tolerance / 2.0)? };
            out.extend(p);
        }
        Ok(())
    }

    fn composite(&mut self) -> Result<usize, PrcError> {
        entity_type(self.r)?;
        let (start, end) = self.start_end()?;
        self.r.unsigned_integer()?; // dimension
        let closed = self.r.bit()?;
        let n = self.r.unsigned_integer()?;
        let n = self.count(u64::from(n), 1, "composite members")?;
        let mut members = Vec::with_capacity(n);
        for _ in 0..n {
            members.push(self.ref_or_curve()?);
        }
        Ok(self.add_curve(Curve { kind: CurveKind::Composite, start, end, data: Vec::new(), members, flags: u8::from(closed) }))
    }

    // ---- shells and connex

    /// A shell: one face, or a count and that many faces, then a flag per face (which kind of
    /// face each place holds, read past). Returns the number of faces.
    pub(crate) fn shell(&mut self, generic: &mut dyn FnMut(&mut BitReader<'a>) -> Result<Surface, PrcError>) -> Result<usize, PrcError> {
        let announced = if self.r.bit()? { 1 } else { self.r.nbits_then_unsigned()? };
        let n = self.count(u64::from(announced), 6, "shell faces")?;
        for _ in 0..n {
            self.face(generic)?;
        }
        for _ in 0..n {
            self.r.bit()?;
        }
        Ok(n)
    }

    pub(crate) fn connexes(&mut self, generic: &mut dyn FnMut(&mut BitReader<'a>) -> Result<Surface, PrcError>) -> Result<usize, PrcError> {
        let mut total = 0;
        let c = self.r.nbits_then_unsigned()?;
        let c = self.count(u64::from(c), 5, "connex")?;
        for _ in 0..c {
            let s = self.r.nbits_then_unsigned()?;
            let s = self.count(u64::from(s), 1, "shells")?;
            for _ in 0..s {
                total += self.shell(generic)?;
            }
        }
        Ok(total)
    }

    // ---- faces

    fn face(&mut self, generic: &mut dyn FnMut(&mut BitReader<'a>) -> Result<Surface, PrcError>) -> Result<usize, PrcError> {
        let (is_curve, t) = peek_type(self.r)?;
        let kind =
            (!is_curve).then(|| FaceKind::from_token(t)).flatten().ok_or_else(|| malformed(format!("compressed entity {t} where a face is")))?;
        self.iso_face = kind.iso();
        entity_type(self.r)?;
        let mut f = Face { kind, with_shell: true, loops: Vec::new(), data: Vec::new(), vertices: Vec::new(), surface: None };
        match kind {
            FaceKind::IsoPlane | FaceKind::AnaPlane => {
                f.data.push(self.r.double()?);
                f.data.push(self.r.double()?);
                f.data.push(f64::from(u8::from(self.r.bit()?)));
                self.content_face(&mut f)?;
            }
            FaceKind::IsoTorus => {
                f.data.push(f64::from(u8::from(self.r.bit()?)));
                self.content_face(&mut f)?;
            }
            FaceKind::IsoCylinder | FaceKind::IsoSphere | FaceKind::IsoCone => self.content_face(&mut f)?,
            FaceKind::AnaCylinder | FaceKind::AnaCone => {
                self.content_face(&mut f)?;
                f.data.extend(self.point()?);
                f.data.extend(self.point()?);
            }
            FaceKind::AnaSphere => {
                self.content_face(&mut f)?;
                f.data.extend(self.point()?);
            }
            FaceKind::AnaTorus => {
                self.content_face(&mut f)?;
                f.data.extend(self.point()?);
                f.data.extend(self.point()?);
                // The second axis is three plain doubles (prc.json; the 2014 text).
                f.data.extend(vector3(self.r)?);
            }
            FaceKind::IsoNurbs => self.iso_nurbs_face(&mut f)?,
            FaceKind::AnaNurbs => {
                self.content_face(&mut f)?;
                f.surface = Some(self.body.nurbs.len());
                let n = self.nurbs()?;
                self.body.nurbs.push(n);
            }
            FaceKind::AnaGeneric => {
                self.content_face(&mut f)?;
                f.surface = Some(self.body.generic.len());
                let s = generic(self.r)?;
                self.body.generic.push(s);
            }
        }
        let id = self.body.faces.len();
        self.body.faces.push(f);
        Ok(id)
    }

    fn content_face(&mut self, f: &mut Face) -> Result<(), PrcError> {
        f.with_shell = self.r.bit()?;
        if f.kind.iso() { self.iso_face_sides(f) } else { self.ana_face_loops(f) }
    }

    /// An iso face's four sides: two stored or named; the third and fourth named, or deduced
    /// from the first two and the vertex they share (each deduced side takes a number too: a
    /// neighbouring face may name it).
    fn iso_face_sides(&mut self, f: &mut Face) -> Result<(), PrcError> {
        self.r.bit()?; // the loop's orientation
        let first = self.ref_or_curve()?;
        let second = self.ref_or_curve()?;
        let third_deduced = self.r.bit()?;
        let mut third = if third_deduced { None } else { Some(self.named_curve()?) };
        let fourth_deduced = self.r.bit()?;
        let mut fourth = if fourth_deduced { None } else { Some(self.named_curve()?) };
        if third_deduced && fourth_deduced {
            let v = self.vertex()?;
            f.vertices.push(Some(v));
        }
        if third.is_none() {
            third = Some(self.implicit(CurveKind::Implicit, 2));
        }
        if fourth.is_none() {
            fourth = Some(self.implicit(CurveKind::Implicit, 3));
        }
        f.loops.push(vec![first, second, third.unwrap_or(first), fourth.unwrap_or(second)]);
        Ok(())
    }

    /// An ana face's loops, each ended by an entity that says whether another follows (issue
    /// #696), and for a torus trimmed by vertex loops alone a point on the face (read past).
    fn ana_face_loops(&mut self, f: &mut Face) -> Result<(), PrcError> {
        let trimmed = self.r.bit()?;
        let mut only_vertex_loops = true;
        if trimmed {
            loop {
                self.r.bit()?; // orientation
                let mut curves = Vec::new();
                let mut vertex_loop = true;
                let another = loop {
                    if !self.r.bit()? {
                        let i = self.r.bits(self.reference_bits)?;
                        curves.push(self.resolve_curve(i)?);
                        vertex_loop = false;
                        continue;
                    }
                    let (is_curve, t) = peek_type(self.r)?;
                    if !is_curve {
                        if t > 1 {
                            return Err(malformed(format!("compressed face type {t} inside a loop")));
                        }
                        entity_type(self.r)?;
                        break t == 0;
                    }
                    let c = self.curve()?;
                    curves.push(c);
                    vertex_loop &= curves.len() == 1 && self.degenerate_line(c);
                };
                only_vertex_loops &= vertex_loop;
                f.loops.push(curves);
                if !another {
                    break;
                }
                if f.loops.len() > self.r.remaining() {
                    return Err(PrcError::Truncated("face loops"));
                }
            }
        }
        if trimmed && f.kind == FaceKind::AnaTorus && only_vertex_loops {
            self.point()?;
        }
        Ok(())
    }

    fn degenerate_line(&self, c: usize) -> bool {
        let Some(c) = self.body.curves.get(c) else { return false };
        if c.kind != CurveKind::Line {
            return false;
        }
        let at = |v: Option<usize>| v.and_then(|v| self.body.vertices.get(v).copied());
        match (at(c.start), at(c.end)) {
            (Some(a), Some(b)) => length(crate::model::sub(b, a)) < self.point_tolerance,
            _ => false,
        }
    }

    // ---- NURBS

    /// An iso NURBS face: its own record. Each side is a curve named, a natural boundary, a
    /// circle, or a line deduced from the vertices (issues #582, #666).
    fn iso_nurbs_face(&mut self, f: &mut Face) -> Result<(), PrcError> {
        f.with_shell = self.r.bit()?;
        self.r.bit()?; // the loop's orientation
        for _ in 0..3 {
            f.data.push(f64::from(u8::from(self.r.bit()?)));
        }
        f.surface = Some(self.body.nurbs.len());
        let n = self.nurbs()?;
        self.body.nurbs.push(n);
        let mut sides = [0usize; 4];
        let mut named = [false; 4];
        for side in 0..4 {
            if self.r.bit()? {
                named[side] = true;
                let i = self.r.bits(self.reference_bits)?;
                sides[side] = self.resolve_curve(i)?;
            } else if self.r.bit()? {
                sides[side] = self.implicit(CurveKind::IsoBoundary, side);
            } else if self.r.bit()? {
                sides[side] = self.circle(true)?;
            } else {
                sides[side] = self.implicit(CurveKind::Implicit, side);
            }
        }
        // The vertex between two neighbouring sides is stored when neither was named: vertex 3
        // between sides 3 and 0, vertex 0 between 0 and 1, and so on.
        for (a, b) in [(3, 0), (0, 1), (1, 2), (2, 3)] {
            let v = if !named[a] && !named[b] { Some(self.vertex()?) } else { None };
            f.vertices.push(v);
        }
        f.loops.push(sides.to_vec());
        Ok(())
    }

    /// A compressed NURBS surface: degrees, knot multiplicities (one that repeats the one
    /// before is not stored), whether it closes, the control points (corner, first row and
    /// column as steps, the rest as corrections to the parallelogram's fourth corner), the knot
    /// vectors and the weights. Control points per direction are the multiplicities' sum less
    /// the degree less one (issue #663).
    fn nurbs(&mut self) -> Result<Nurbs, PrcError> {
        let du = self.r.bits(5)? as usize;
        let dv = self.r.bits(5)? as usize;
        let su = self.r.bits(16)? as usize;
        let mu = self.multiplicities(su, multiplicity_bits(du))?;
        let sv = self.r.bits(16)? as usize;
        let mv = self.multiplicities(sv, multiplicity_bits(dv))?;
        let closed_u = self.r.bit()?;
        let closed_v = self.r.bit()?;
        let bits_iso = self.r.bits(20)?;
        let bits_rest = self.r.bits(20)?;
        let nu = control_count(&mu, du)?;
        let nv = control_count(&mv, dv)?;
        let total = (nu as u64).saturating_mul(nv as u64);
        if total > MAX_CONTROL_POINTS {
            return Err(PrcError::Unsupported("a compressed surface of more than 2^26 control points"));
        }
        let total = self.count(total, 2, "control points")?;
        let points = self.control_points(nu, nv, bits_iso, bits_rest)?;
        let ku = self.knot_vector(&mu)?;
        let kv = self.knot_vector(&mv)?;
        let weights = if self.r.bit()? { Some(self.weights(total)?) } else { None };
        Ok(Nurbs { surface: NurbsSurface { du, dv, ku, kv, nu, nv, points, weights }, closed_u, closed_v })
    }

    fn multiplicities(&mut self, n: usize, bits: u32) -> Result<Vec<u32>, PrcError> {
        if n < 2 {
            return Err(malformed(format!("{n} knots in a direction")));
        }
        let n = self.count(n as u64, 1, "knot multiplicities")?;
        let mut m: Vec<u32> = Vec::with_capacity(n);
        for i in 0..n {
            let v = if self.r.bit()? { if i > 0 { m[i - 1] } else { 1 } } else { self.r.bits(bits)? };
            m.push(v);
        }
        Ok(m)
    }

    fn control_points(&mut self, nu: usize, nv: usize, bits_iso: u32, bits_rest: u32) -> Result<Vec<P3>, PrcError> {
        let tol = self.body.tolerance / 5.0;
        let w_iso = bits_iso.checked_add(1).filter(|w| *w <= 33).ok_or_else(|| malformed("control point width"))?;
        let w_rest = bits_rest.checked_add(1).filter(|w| *w <= 33).ok_or_else(|| malformed("control point width"))?;
        let mut p = vec![[0.0; 3]; nu * nv];
        p[0] = vector3(self.r)?;
        for j in 1..nv {
            p[j] = add(p[j - 1], vbn_point(self.r, w_iso, tol)?);
        }
        for i in 1..nu {
            p[i * nv] = add(p[(i - 1) * nv], vbn_point(self.r, w_iso, tol)?);
        }
        for i in 1..nu {
            for j in 1..nv {
                let t = self.r.bits(2)?;
                let (mut x, mut y, mut z) = (0.0, 0.0, 0.0);
                match t {
                    1 => z = self.r.double_vbn(tol, w_rest)?,
                    2 => {
                        x = self.r.double_vbn(tol, w_rest)?;
                        y = self.r.double_vbn(tol, w_rest)?;
                    }
                    3 => {
                        x = self.r.double_vbn(tol, w_rest)?;
                        y = self.r.double_vbn(tol, w_rest)?;
                        z = self.r.double_vbn(tol, w_rest)?;
                    }
                    _ => {}
                }
                // The fourth corner of the parallelogram of the three points before, plus the
                // correction: plain coordinates for type 3, in the local frame of the two steps
                // (U, N × U, N with N = U × V) for types 1 and 2 [WD 7.9.20.6.3.1].
                let o = p[(i - 1) * nv + j - 1];
                let u = crate::model::sub(p[i * nv + j - 1], o);
                let v = crate::model::sub(p[(i - 1) * nv + j], o);
                let predicted = add(add(o, u), v);
                p[i * nv + j] = match t {
                    0 => predicted,
                    3 => add(predicted, [x, y, z]),
                    _ => add(predicted, local(u, v, x, y, z)),
                };
            }
        }
        Ok(p)
    }

    /// Knots: uniform; or the interior steps; or the first and last intervals of a
    /// pseudo-uniform vector. The first and last distinct knots are 0 and 1.
    fn knot_vector(&mut self, m: &[u32]) -> Result<Vec<f64>, PrcError> {
        let distinct = m.len();
        let values: Vec<f64> = if self.r.bit()? {
            (0..distinct).map(|k| k as f64 / (distinct - 1) as f64).collect()
        } else {
            let interior = self.r.bit()?;
            let pseudo = !interior && self.r.bit()?;
            let bits = self.r.bits(6)?;
            let tol = 1.0 / 2f64.powi(bits as i32 - 1);
            let stored = if pseudo { 2 } else { distinct - 2 };
            let stored = self.count(stored as u64, 1, "knots")?;
            let mut steps = Vec::with_capacity(stored);
            for _ in 0..stored {
                steps.push(if bits > 30 { self.r.double()? } else { self.r.double_vbn(tol, bits + 1)? });
            }
            if pseudo { pseudo_uniform(steps[0], steps[1], distinct) } else { cumulative(&steps, distinct) }
        };
        let total: u64 = m.iter().map(|&x| u64::from(x)).sum();
        let total = self.count(total, 0, "knots")?;
        if total > 1 << 24 {
            return Err(malformed("knot count"));
        }
        let mut knots = Vec::with_capacity(total);
        for (k, &mult) in m.iter().enumerate() {
            for _ in 0..mult {
                knots.push(values[k]);
            }
        }
        Ok(knots)
    }

    fn weights(&mut self, n: usize) -> Result<Vec<f64>, PrcError> {
        let bits = self.r.bits(6)?;
        if bits > 30 {
            (0..n).map(|_| self.r.double()).collect()
        } else {
            let tol = self.r.double()?;
            (0..n).map(|_| self.r.double_vbn(tol, bits + 1)).collect()
        }
    }
}

fn resolve(index: u32, iso_count: u32, iso: &[usize], ana: &[usize], what: &str) -> Result<usize, PrcError> {
    let found = if index < iso_count { iso.get(index as usize) } else { ana.get((index - iso_count) as usize) };
    found.copied().ok_or_else(|| malformed(format!("compressed {what} {index} is not stored")))
}

fn multiplicity_bits(degree: usize) -> u32 {
    if degree == 0 { 2 } else { ((degree + 2) as f64).log2().ceil() as u32 }
}

fn control_count(m: &[u32], degree: usize) -> Result<usize, PrcError> {
    let sum: i64 = m.iter().map(|&x| i64::from(x)).sum();
    let n = sum - degree as i64 - 1;
    if n < 1 || n > i64::from(i32::MAX) {
        return Err(malformed(format!("{n} control points in a direction")));
    }
    Ok(n as usize)
}

fn cumulative(steps: &[f64], distinct: usize) -> Vec<f64> {
    let mut v = vec![0.0; distinct];
    for k in 1..distinct - 1 {
        v[k] = v[k - 1] + steps.get(k - 1).copied().unwrap_or(0.0);
    }
    v[distinct - 1] = 1.0;
    v
}

fn pseudo_uniform(first: f64, last: f64, distinct: usize) -> Vec<f64> {
    let mut v = vec![0.0; distinct];
    v[distinct - 1] = 1.0;
    if distinct >= 3 {
        v[1] = first;
        v[distinct - 2] = 1.0 - last;
    }
    let inner = distinct.saturating_sub(2);
    for (k, x) in v.iter_mut().enumerate().take(inner).skip(2) {
        *x = first + (k - 1) as f64 * (1.0 - last - first) / (distinct - 3) as f64;
    }
    v
}

/// A correction in the local frame of the two steps before a control point (plain coordinates
/// when the frame has no length).
fn local(u: P3, v: P3, x: f64, y: f64, z: f64) -> P3 {
    let n = cross(u, v);
    let (lu, ln) = (length(u), length(n));
    if !(lu > 1e-12 && ln > 1e-12) {
        return [x, y, z];
    }
    let e1 = scale(u, 1.0 / lu);
    let e3 = scale(n, 1.0 / ln);
    let e2 = cross(e3, e1);
    add(add(scale(e1, x), scale(e2, y)), scale(e3, z))
}
