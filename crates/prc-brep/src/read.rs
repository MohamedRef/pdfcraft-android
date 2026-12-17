//! The exact-geometry section (`FileStructureGeometry`, 306) read into [`Context`]s
//! [WD 7.9-7.11].
//!
//! Field orders follow prc-rs's description of the format (`src/prc.json`, MIT,
//! <https://github.com/ralovich/prc-rs>), which follows the 2014 standard with its errata.
//! Numbering of stored entities (what an `is_already_stored` pointer names) follows what
//! Caly.Rendering.Scene3D (MIT, <https://github.com/CalyPdf/Caly.Rendering.Scene3D>) found on its
//! corpus: topology from 1, in file order with an entity before what it holds, counted across the
//! solid bodies of a context, null pointers not counted; face surfaces (and an edge's intersection
//! curve's two surfaces) likewise on a count of their own. Some writers include nested surfaces
//! in this count. See [`SurfaceNumbers`].

use craft_prc::{BitReader, PrcError, Schema};

use crate::compressed::BodyReader;
use crate::model::{Body, Context, Curve, Frame, NurbsCurve, NurbsSurface, P3, Param, Surface, SurfaceKind, Topo, TopoId, UvParam, cross};

const ROOT: u32 = 0;
const ATTRIBUTE: u32 = 201;
const FILE_STRUCTURE_GEOMETRY: u32 = 306;

const CRV_BLEND02_BOUNDARY: u32 = 12;
const CRV_NURBS: u32 = 13;
const CRV_CIRCLE: u32 = 14;
const CRV_COMPOSITE: u32 = 15;
const CRV_ON_SURF: u32 = 16;
const CRV_ELLIPSE: u32 = 17;
const CRV_HYPERBOLA: u32 = 20;
const CRV_INTERSECTION: u32 = 21;
const CRV_LINE: u32 = 22;
const CRV_OFFSET: u32 = 23;
const CRV_PARABOLA: u32 = 24;
const CRV_POLYLINE: u32 = 25;

const SURF_BLEND01: u32 = 77;
const SURF_BLEND02: u32 = 78;
const SURF_BLEND03: u32 = 79;
const SURF_NURBS: u32 = 80;
const SURF_CONE: u32 = 81;
const SURF_CYLINDER: u32 = 82;
const SURF_CYLINDRICAL: u32 = 83;
const SURF_OFFSET: u32 = 84;
const SURF_PIPE: u32 = 85;
const SURF_PLANE: u32 = 86;
const SURF_RULED: u32 = 87;
const SURF_SPHERE: u32 = 88;
const SURF_REVOLUTION: u32 = 89;
const SURF_EXTRUSION: u32 = 90;
const SURF_FROM_CURVES: u32 = 91;
const SURF_TORUS: u32 = 92;

const TOPO_CONTEXT: u32 = 141;
const TOPO_MULTIPLE_VERTEX: u32 = 143;
const TOPO_UNIQUE_VERTEX: u32 = 144;
const TOPO_WIRE_EDGE: u32 = 145;
const TOPO_EDGE: u32 = 146;
const TOPO_COEDGE: u32 = 147;
const TOPO_LOOP: u32 = 148;
const TOPO_FACE: u32 = 149;
const TOPO_SHELL: u32 = 150;
const TOPO_CONNEX: u32 = 151;
const TOPO_SINGLE_WIRE_BODY: u32 = 153;
const TOPO_BREP_DATA: u32 = 154;
const TOPO_SINGLE_WIRE_BODY_COMPRESS: u32 = 155;
const TOPO_BREP_DATA_COMPRESS: u32 = 156;

/// Deepest nesting of curves in curves, surfaces in surfaces and topology in topology.
const MAX_DEPTH: usize = 48;

/// The section's topological contexts, and the error that stopped the reading if one did:
/// the contexts before it (and the bodies read of the one it stopped in) are kept.
pub(crate) fn read_geometry(section: &[u8], schema: &Schema) -> (Vec<Context>, Option<PrcError>) {
    let mut g =
        Reader { r: BitReader::new(section), schema, depth: 0, numbered: Vec::new(), numbering: false, surface_numbers: SurfaceNumbers::default() };
    let mut out = Vec::new();
    let err = g.file_structure_geometry(&mut out).err();
    (out, err)
}

fn malformed(what: impl Into<String>) -> PrcError {
    PrcError::Malformed(what.into())
}

struct Reader<'a, 's> {
    r: BitReader<'a>,
    schema: &'s Schema,
    depth: usize,
    /// Topology numbers: number `n` is `numbered[n - 1]`.
    numbered: Vec<TopoId>,
    /// Inside a solid body, where inline topology is numbered.
    numbering: bool,
    surface_numbers: SurfaceNumbers,
}

/// Resolve one-based references within a single topological context. A face
/// immediately reusing the last stored surface can refer beyond the primary
/// table only if the writer counts nested surfaces too. Use that numbering
/// for later references in this context, including the ambiguous small ones.
#[derive(Default)]
struct SurfaceNumbers {
    primary: Vec<usize>,
    includes_nested: bool,
}

impl SurfaceNumbers {
    fn resolve(&mut self, number: u32, count: usize, numbered: bool) -> Option<usize> {
        let index = number.checked_sub(1)? as usize;
        if index >= count {
            return None;
        }
        if numbered && index + 1 == count && index >= self.primary.len() {
            self.includes_nested = true;
        }
        if self.includes_nested { Some(index) } else { self.primary.get(index).copied() }
    }
}

/// A wire edge's curve and its trim interval.
type WireEdge = (Option<Curve>, Option<(f64, f64)>);

impl Reader<'_, '_> {
    fn file_structure_geometry(&mut self, out: &mut Vec<Context>) -> Result<(), PrcError> {
        self.expect(FILE_STRUCTURE_GEOMETRY)?;
        self.content_prc_base()?;
        let n = self.count(8, "topological contexts")?;
        for _ in 0..n {
            out.push(Context::default());
            let at = out.len() - 1;
            if let Some(ctx) = out.get_mut(at) {
                self.context(ctx)?;
            }
        }
        self.schema.skip_added_fields(FILE_STRUCTURE_GEOMETRY, &mut self.r)?;
        Ok(())
    }

    fn context(&mut self, ctx: &mut Context) -> Result<(), PrcError> {
        self.numbered.clear();
        self.surface_numbers = SurfaceNumbers::default();
        self.expect(TOPO_CONTEXT)?;
        self.content_prc_base()?;
        self.r.character()?; // behaviour
        self.r.double()?; // granularity
        ctx.tolerance = self.r.double()?;
        if self.r.bit()? {
            self.r.double()?; // face thickness
        }
        ctx.scale = 1.0;
        if self.r.bit()? {
            let s = self.r.double()?;
            if s.is_finite() && s > 0.0 {
                ctx.scale = s;
            }
        }
        let n = self.count(4, "bodies")?;
        for _ in 0..n {
            let body = self.body(ctx)?;
            ctx.bodies.push(body);
        }
        self.schema.skip_added_fields(TOPO_CONTEXT, &mut self.r)?;
        Ok(())
    }

    fn body(&mut self, ctx: &mut Context) -> Result<Body, PrcError> {
        let t = self.r.unsigned_integer()?;
        let body = match t {
            TOPO_BREP_DATA => {
                let behaviour = self.content_body()?;
                let n = self.count(1, "connex")?;
                let mut connex = Vec::with_capacity(n);
                self.numbering = true;
                for _ in 0..n {
                    if let Some(c) = self.topo(ctx)? {
                        connex.push(c);
                    }
                }
                self.numbering = false;
                if behaviour & 0x03 != 0 {
                    self.vector3()?;
                    self.vector3()?;
                }
                Body::Brep { connex }
            }
            TOPO_SINGLE_WIRE_BODY => {
                self.content_body()?;
                self.topo(ctx)?;
                Body::Other(t)
            }
            TOPO_BREP_DATA_COMPRESS => self.compressed_body(ctx)?,
            TOPO_SINGLE_WIRE_BODY_COMPRESS => {
                // A wire is not drawn: read past its one curve.
                self.content_body()?;
                let tolerance = self.r.double()?;
                self.r.bit()?;
                BodyReader::for_wire(&mut self.r, tolerance)?.curve()?;
                Body::Other(t)
            }
            t => return Err(PrcError::Unsupported(unsupported_body(t))),
        };
        self.schema.skip_added_fields(t, &mut self.r)?;
        Ok(body)
    }

    /// A compressed solid body [WD 7.9.20]: the tolerance, the width of a reference and the
    /// numbers of vertices and curves the iso faces store, then one shell or the connexes with
    /// their faces, and a `BaseTopology` per face.
    fn compressed_body(&mut self, ctx: &mut Context) -> Result<Body, PrcError> {
        self.content_body()?;
        let tolerance = self.r.double()?;
        let reference_bits = self.r.nbits_then_unsigned()?;
        if reference_bits > 32 {
            return Err(malformed(format!("{reference_bits}-bit references")));
        }
        let iso_vertices = self.r.bits(reference_bits)?;
        let iso_edges = self.r.bits(reference_bits)?;
        // A generic face stores its surface uncompressed: read it with a reader of this kind,
        // which borrows the bits for the time.
        let schema = self.schema;
        let mut generic = |r: &mut BitReader<'_>| -> Result<Surface, PrcError> {
            let mut sub =
                Reader { r: r.clone(), schema, depth: 0, numbered: Vec::new(), numbering: false, surface_numbers: SurfaceNumbers::default() };
            let s = sub.typed_surface(ctx);
            *r = sub.r;
            s
        };
        let mut body = BodyReader::new(&mut self.r, tolerance, reference_bits, iso_vertices, iso_edges)?;
        let faces = if body.one_shell()? { body.shell(&mut generic)? } else { body.connexes(&mut generic)? };
        if faces != body.face_count() {
            return Err(malformed("a compressed body counts its faces two ways"));
        }
        let body = body.finish();
        self.fits(faces, 1, "compressed faces")?;
        for _ in 0..faces {
            self.base_topology()?;
        }
        Ok(Body::Compressed(Box::new(body)))
    }

    /// A surface with its type, as a generic compressed face stores it (`Unsupported` for none).
    fn typed_surface(&mut self, ctx: &mut Context) -> Result<Surface, PrcError> {
        let t = self.r.unsigned_integer()?;
        if t == ROOT {
            self.schema.skip_added_fields(ROOT, &mut self.r)?;
            return Ok(Surface {
                kind: SurfaceKind::Unsupported(t),
                frame: Frame::IDENTITY,
                uv: UvParam { swap: false, domain: [f64::NAN; 4], ua: 1.0, ub: 0.0, va: 1.0, vb: 0.0 },
            });
        }
        self.enter()?;
        let s = self.surface(t, ctx)?;
        self.schema.skip_added_fields(t, &mut self.r)?;
        self.depth -= 1;
        Ok(s)
    }

    /// `ContentBody`: the base, then the bounding-box behaviour.
    fn content_body(&mut self) -> Result<u8, PrcError> {
        self.base_topology()?;
        self.r.character()
    }

    // ---- topology

    /// A `PtrTopology`: an entity stored here (its slot), one stored before (by number), or
    /// none.
    fn topo(&mut self, ctx: &mut Context) -> Result<Option<TopoId>, PrcError> {
        if self.r.bit()? {
            let n = self.r.unsigned_integer()?;
            return match n.checked_sub(1) {
                None => Ok(None),
                Some(i) => self.numbered.get(i as usize).copied().map(Some).ok_or_else(|| malformed(format!("topology number {n} names nothing"))),
            };
        }
        let t = self.r.unsigned_integer()?;
        if t == ROOT {
            self.schema.skip_added_fields(ROOT, &mut self.r)?;
            return Ok(None);
        }
        self.enter()?;
        let id = ctx.topology.len();
        ctx.topology.push(Topo::Pending);
        if self.numbering {
            self.numbered.push(id);
        }
        let entity = self.topo_body(t, ctx)?;
        self.schema.skip_added_fields(t, &mut self.r)?;
        if let Some(slot) = ctx.topology.get_mut(id) {
            *slot = entity;
        }
        self.depth -= 1;
        Ok(Some(id))
    }

    fn topo_body(&mut self, t: u32, ctx: &mut Context) -> Result<Topo, PrcError> {
        Ok(match t {
            TOPO_UNIQUE_VERTEX => {
                self.base_topology()?;
                let p = self.vector3()?;
                if self.r.bit()? {
                    self.r.double()?;
                }
                Topo::Vertex(p)
            }
            TOPO_MULTIPLE_VERTEX => {
                self.base_topology()?;
                let n = self.count(6, "vertex points")?;
                let mut first = None;
                for _ in 0..n {
                    let p = self.vector3()?;
                    first.get_or_insert(p);
                }
                Topo::Vertex(first.unwrap_or([0.0; 3]))
            }
            TOPO_WIRE_EDGE => {
                let (curve, trim) = self.content_wire_edge(ctx)?;
                Topo::Edge { curve, trim, start: None, end: None }
            }
            TOPO_EDGE => {
                let (curve, trim) = self.content_wire_edge(ctx)?;
                let start = self.topo(ctx)?;
                let end = self.topo(ctx)?;
                if self.r.bit()? {
                    self.r.double()?;
                }
                Topo::Edge { curve, trim, start, end }
            }
            TOPO_COEDGE => {
                self.base_topology()?;
                let edge = self.topo(ctx)?;
                let uv = self.curve_ptr(ctx)?;
                let orientation = self.r.character()?;
                self.r.character()?; // uv orientation
                Topo::CoEdge { edge, uv, reversed: orientation == 0 }
            }
            TOPO_LOOP => {
                self.base_topology()?;
                self.r.character()?; // orientation
                let n = self.count(2, "coedges")?;
                let mut coedges = Vec::with_capacity(n);
                for _ in 0..n {
                    if let Some(c) = self.topo(ctx)? {
                        coedges.push(c);
                    }
                    self.r.unsigned_integer()?; // neighbour
                }
                Topo::Loop { coedges }
            }
            TOPO_FACE => self.face(ctx)?,
            TOPO_SHELL => {
                self.base_topology()?;
                self.r.bit()?; // closed
                let n = self.count(2, "faces")?;
                let mut faces = Vec::with_capacity(n);
                for _ in 0..n {
                    let f = self.topo(ctx)?;
                    let o = self.r.character()?;
                    if let Some(f) = f {
                        faces.push((f, o != 0));
                    }
                }
                Topo::Shell { faces }
            }
            TOPO_CONNEX => {
                self.base_topology()?;
                let n = self.count(1, "shells")?;
                let mut shells = Vec::with_capacity(n);
                for _ in 0..n {
                    if let Some(s) = self.topo(ctx)? {
                        shells.push(s);
                    }
                }
                Topo::Connex { shells }
            }
            t => return Err(malformed(format!("entity type {t} as topology"))),
        })
    }

    fn face(&mut self, ctx: &mut Context) -> Result<Topo, PrcError> {
        self.base_topology()?;
        let surface = self.surface_ptr(ctx, true)?;
        let domain = if self.r.bit()? { Some(self.domain()?) } else { None };
        if self.r.bit()? {
            self.r.double()?; // tolerance
        }
        let n = self.count(1, "loops")?;
        self.r.integer()?; // outer loop
        let mut loops = Vec::with_capacity(n);
        for _ in 0..n {
            if let Some(l) = self.topo(ctx)? {
                loops.push(l);
            }
        }
        Ok(Topo::Face { surface, domain, loops })
    }

    /// `ContentWireEdge`: the base, the curve, and its trim interval if it has one.
    fn content_wire_edge(&mut self, ctx: &mut Context) -> Result<WireEdge, PrcError> {
        self.base_topology()?;
        // An edge's own intersection curve numbers its surfaces.
        let curve = self.curve_ptr_numbered(ctx, true)?;
        let trim = if self.r.bit()? { Some((self.r.double()?, self.r.double()?)) } else { None };
        Ok((curve, trim))
    }

    // ---- curves

    fn curve_ptr(&mut self, ctx: &mut Context) -> Result<Option<Curve>, PrcError> {
        self.curve_ptr_numbered(ctx, false)
    }

    /// A `PtrCurve`. A curve stored before is named by a number this reader does not keep:
    /// it reads as none (number 0 is none in every reader).
    fn curve_ptr_numbered(&mut self, ctx: &mut Context, number_surfaces: bool) -> Result<Option<Curve>, PrcError> {
        if self.r.bit()? {
            self.r.unsigned_integer()?;
            return Ok(None);
        }
        let t = self.r.unsigned_integer()?;
        if t == ROOT {
            self.schema.skip_added_fields(ROOT, &mut self.r)?;
            return Ok(None);
        }
        self.enter()?;
        let c = self.curve(t, ctx, number_surfaces)?;
        self.schema.skip_added_fields(t, &mut self.r)?;
        self.depth -= 1;
        Ok(Some(c))
    }

    /// `ContentCurve`: the base geometry, the extension type, then whether the curve is 3D.
    fn content_curve(&mut self) -> Result<bool, PrcError> {
        if self.r.bit()? {
            self.attributes()?;
            self.name()?;
            self.r.unsigned_integer()?;
        }
        self.r.unsigned_integer()?; // extend type
        self.r.bit()
    }

    /// The transformation of a curve: 3D or 2D, each behind a bit.
    fn curve_frame(&mut self, is_3d: bool) -> Result<Frame, PrcError> {
        if !self.r.bit()? {
            return Ok(Frame::IDENTITY);
        }
        if is_3d { self.transformation_3d() } else { self.transformation_2d() }
    }

    fn param(&mut self) -> Result<Param, PrcError> {
        Ok(Param { lo: self.r.double()?, hi: self.r.double()?, a: self.r.double()?, b: self.r.double()? })
    }

    fn curve(&mut self, t: u32, ctx: &mut Context, number_surfaces: bool) -> Result<Curve, PrcError> {
        let is_3d = self.content_curve()?;
        if t == CRV_NURBS {
            return self.nurbs_curve(is_3d);
        }
        let frame = self.curve_frame(is_3d)?;
        let p = self.param()?;
        Ok(match t {
            CRV_LINE => Curve::Line { frame, p },
            CRV_CIRCLE => {
                let r = self.r.double()?;
                Curve::Ellipse { frame, p, rx: r, ry: r }
            }
            CRV_ELLIPSE => Curve::Ellipse { frame, p, rx: self.r.double()?, ry: self.r.double()? },
            CRV_PARABOLA => {
                let focal = self.r.double()?;
                self.r.character()?;
                Curve::Parabola { frame, p, focal }
            }
            CRV_HYPERBOLA => {
                let (a, b) = (self.r.double()?, self.r.double()?);
                self.r.character()?;
                Curve::Hyperbola { frame, p, a, b }
            }
            CRV_POLYLINE => {
                let n = self.count(if is_3d { 6 } else { 4 }, "polyline points")?;
                let mut points = Vec::with_capacity(n);
                for _ in 0..n {
                    points.push(if is_3d { self.vector3()? } else { [self.r.double()?, self.r.double()?, 0.0] });
                }
                Curve::Polyline { frame, p, points }
            }
            CRV_COMPOSITE => {
                let n = self.count(2, "composite members")?;
                let mut parts = Vec::with_capacity(n);
                for _ in 0..n {
                    let c = self.curve_ptr(ctx)?;
                    let sense = self.r.bit()?;
                    parts.push((c, sense));
                }
                self.r.bit()?; // closed
                Curve::Composite { frame, p, parts }
            }
            CRV_ON_SURF => {
                self.r.double()?; // tolerance
                let uv = self.curve_ptr(ctx)?.map(Box::new);
                let surface = self.surface_ptr(ctx, false)?.and_then(|i| ctx.surfaces.get(i).cloned()).map(Box::new);
                self.domain()?;
                Curve::OnSurface { frame, p, uv, surface }
            }
            CRV_OFFSET => {
                let base = self.curve_ptr(ctx)?.map(Box::new);
                let normal = self.vector3()?;
                let offset = self.r.double()?;
                Curve::Offset { frame, p, base, normal, offset }
            }
            CRV_INTERSECTION => self.intersection(frame, ctx, number_surfaces)?,
            CRV_BLEND02_BOUNDARY => self.blend02_boundary(frame, ctx)?,
            t => return Err(PrcError::Unsupported(unsupported_curve(t))),
        })
    }

    fn nurbs_curve(&mut self, is_3d: bool) -> Result<Curve, PrcError> {
        let rational = self.r.bit()?;
        let degree = self.r.unsigned_integer()? as usize;
        let points_hi = self.r.unsigned_integer()? as usize;
        let knots_hi = self.r.unsigned_integer()? as usize;
        let per = if is_3d { 3 } else { 2 } + usize::from(rational);
        let np = points_hi.checked_add(1).ok_or_else(|| malformed("NURBS point count"))?;
        let nk = knots_hi.checked_add(1).ok_or_else(|| malformed("NURBS knot count"))?;
        self.fits(np.saturating_mul(per).saturating_add(nk), 2, "NURBS curve")?;
        let mut points = Vec::with_capacity(np);
        let mut weights = rational.then(|| Vec::with_capacity(np));
        for _ in 0..np {
            let x = self.r.double()?;
            let y = self.r.double()?;
            let z = if is_3d { self.r.double()? } else { 0.0 };
            let w = if rational { self.r.double()? } else { 1.0 };
            // Coordinates of a rational curve are stored multiplied by their weight [WD 7.10.5].
            let s = if rational && w != 0.0 { 1.0 / w } else { 1.0 };
            points.push([x * s, y * s, z * s]);
            if let Some(ws) = weights.as_mut() {
                ws.push(w);
            }
        }
        let knots = (0..nk).map(|_| self.r.double()).collect::<Result<Vec<_>, _>>()?;
        self.r.unsigned_integer()?; // knot type
        self.r.unsigned_integer()?; // form
        Ok(Curve::Nurbs(NurbsCurve { degree, knots, points, weights }))
    }

    fn intersection(&mut self, frame: Frame, ctx: &mut Context, number_surfaces: bool) -> Result<Curve, PrcError> {
        self.surface_ptr(ctx, number_surfaces)?;
        self.surface_ptr(ctx, number_surfaces)?;
        self.r.bit()?;
        self.r.bit()?;
        self.r.bit()?;
        let n = self.count(20, "crossing points")?;
        let mut points = Vec::with_capacity(n);
        for _ in 0..n {
            let pos = self.vector3()?;
            for _ in 0..4 {
                self.r.double()?; // uv on each surface
            }
            self.vector3()?; // tangent
            let t = self.r.double()?;
            self.r.double()?; // scale
            self.r.character()?; // flags
            points.push((t, pos));
        }
        self.vector3()?;
        self.r.unsigned_integer()?;
        self.vector3()?;
        self.r.unsigned_integer()?;
        self.r.double()?;
        self.r.double()?;
        self.r.bit()?;
        Ok(Curve::Through { frame, points })
    }

    fn blend02_boundary(&mut self, frame: Frame, ctx: &mut Context) -> Result<Curve, PrcError> {
        self.surface_ptr(ctx, false)?;
        self.r.integer()?; // bound
        let n = self.count(6, "crossing points")?;
        let mut points = Vec::with_capacity(n);
        for i in 0..n {
            points.push((i as f64, self.vector3()?));
        }
        self.r.double()?;
        self.r.double()?;
        self.surface_ptr(ctx, false)?;
        self.r.bit()?;
        self.r.bit()?;
        self.r.bit()?;
        self.r.double()?;
        self.r.double()?;
        self.vector3()?;
        self.r.unsigned_integer()?;
        self.vector3()?;
        self.r.unsigned_integer()?;
        Ok(Curve::Through { frame, points })
    }

    // ---- surfaces

    /// A `PtrSurface`, the surface kept in the context's list; `numbered` gives an inline one a
    /// number.
    fn surface_ptr(&mut self, ctx: &mut Context, numbered: bool) -> Result<Option<usize>, PrcError> {
        if self.r.bit()? {
            let n = self.r.unsigned_integer()?;
            return Ok(self.surface_numbers.resolve(n, ctx.surfaces.len(), numbered));
        }
        let t = self.r.unsigned_integer()?;
        if t == ROOT {
            self.schema.skip_added_fields(ROOT, &mut self.r)?;
            return Ok(None);
        }
        self.enter()?;
        let s = self.surface(t, ctx)?;
        self.schema.skip_added_fields(t, &mut self.r)?;
        self.depth -= 1;
        ctx.surfaces.push(s);
        let at = ctx.surfaces.len() - 1;
        if numbered {
            self.surface_numbers.primary.push(at);
        }
        Ok(Some(at))
    }

    fn surface(&mut self, t: u32, ctx: &mut Context) -> Result<Surface, PrcError> {
        // ContentSurface.
        if self.r.bit()? {
            self.attributes()?;
            self.name()?;
            self.r.unsigned_integer()?;
        }
        self.r.unsigned_integer()?; // extend type
        if t == SURF_NURBS {
            return self.nurbs_surface();
        }
        if t == SURF_PLANE {
            let frame = self.transformation_3d()?;
            let d = self.domain()?;
            let (ua, va, ub, vb) = (self.r.double()?, self.r.double()?, self.r.double()?, self.r.double()?);
            let uv = UvParam { swap: false, domain: d, ua, ub, va, vb };
            return Ok(Surface { kind: SurfaceKind::Plane, frame, uv });
        }
        let frame = if self.r.bit()? { self.transformation_3d()? } else { Frame::IDENTITY };
        let uv = self.uv_param()?;
        let kind = match t {
            SURF_CYLINDER => SurfaceKind::Cylinder { r: self.r.double()? },
            SURF_CONE => {
                let r = self.r.double()?;
                SurfaceKind::Cone { r, tan: self.r.double()?.tan() }
            }
            SURF_SPHERE => SurfaceKind::Sphere { r: self.r.double()? },
            SURF_TORUS => SurfaceKind::Torus { major: self.r.double()?, minor: self.r.double()? },
            SURF_BLEND01 => {
                let centre = self.curve_ptr(ctx)?;
                let origin = self.curve_ptr(ctx)?;
                let tangent = self.curve_ptr(ctx)?;
                SurfaceKind::Blend01 { centre, origin, tangent }
            }
            SURF_RULED => SurfaceKind::Ruled { first: self.curve_ptr(ctx)?, second: self.curve_ptr(ctx)? },
            SURF_EXTRUSION => {
                let sweep = self.vector3()?;
                SurfaceKind::Extrusion { sweep, base: self.curve_ptr(ctx)? }
            }
            SURF_REVOLUTION => {
                self.r.double()?; // tolerance
                let (origin, x, y) = (self.vector3()?, self.vector3()?, self.vector3()?);
                SurfaceKind::Revolution { origin, x, y, base: self.curve_ptr(ctx)? }
            }
            SURF_OFFSET => {
                let base = self.surface_ptr(ctx, false)?.and_then(|i| ctx.surfaces.get(i).cloned()).map(Box::new);
                SurfaceKind::Offset { base, distance: self.r.double()? }
            }
            SURF_CYLINDRICAL => {
                let base = self.surface_ptr(ctx, false)?.and_then(|i| ctx.surfaces.get(i).cloned()).map(Box::new);
                self.r.double()?;
                SurfaceKind::Cylindrical { base }
            }
            SURF_PIPE => {
                let centre = self.curve_ptr(ctx)?;
                let origin = self.curve_ptr(ctx)?;
                SurfaceKind::Pipe { centre, origin, r: self.r.double()? }
            }
            SURF_FROM_CURVES => {
                let origin = self.vector3()?;
                SurfaceKind::FromCurves { origin, first: self.curve_ptr(ctx)?, second: self.curve_ptr(ctx)? }
            }
            SURF_BLEND02 => {
                self.blend02(ctx)?;
                SurfaceKind::Unsupported(t)
            }
            SURF_BLEND03 => {
                self.blend03()?;
                SurfaceKind::Unsupported(t)
            }
            t => return Err(PrcError::Unsupported(unsupported_surface(t))),
        };
        Ok(Surface { kind, frame, uv })
    }

    fn nurbs_surface(&mut self) -> Result<Surface, PrcError> {
        let rational = self.r.bit()?;
        let du = self.r.unsigned_integer()? as usize;
        let dv = self.r.unsigned_integer()? as usize;
        let nu = (self.r.unsigned_integer()? as usize).saturating_add(1);
        let nv = (self.r.unsigned_integer()? as usize).saturating_add(1);
        let nku = (self.r.unsigned_integer()? as usize).saturating_add(1);
        let nkv = (self.r.unsigned_integer()? as usize).saturating_add(1);
        let n = nu.checked_mul(nv).ok_or_else(|| malformed("NURBS surface size"))?;
        let per = 3 + usize::from(rational);
        self.fits(n.saturating_mul(per).saturating_add(nku).saturating_add(nkv), 2, "NURBS surface")?;
        let mut points = Vec::with_capacity(n);
        let mut weights = rational.then(|| Vec::with_capacity(n));
        for _ in 0..n {
            let p = self.vector3()?;
            let w = if rational { self.r.double()? } else { 1.0 };
            let s = if rational && w != 0.0 { 1.0 / w } else { 1.0 };
            points.push([p[0] * s, p[1] * s, p[2] * s]);
            if let Some(ws) = weights.as_mut() {
                ws.push(w);
            }
        }
        let ku = (0..nku).map(|_| self.r.double()).collect::<Result<Vec<_>, _>>()?;
        let kv = (0..nkv).map(|_| self.r.double()).collect::<Result<Vec<_>, _>>()?;
        self.r.unsigned_integer()?;
        self.r.unsigned_integer()?;
        let kind = SurfaceKind::Nurbs(NurbsSurface { du, dv, ku, kv, nu, nv, points, weights });
        let uv = UvParam { swap: false, domain: [f64::NAN; 4], ua: 1.0, ub: 0.0, va: 1.0, vb: 0.0 };
        Ok(Surface { kind, frame: Frame::IDENTITY, uv })
    }

    fn blend02(&mut self, ctx: &mut Context) -> Result<(), PrcError> {
        self.surface_ptr(ctx, false)?;
        self.curve_ptr(ctx)?;
        self.surface_ptr(ctx, false)?;
        self.curve_ptr(ctx)?;
        self.curve_ptr(ctx)?;
        self.r.bit()?;
        self.r.bit()?;
        self.r.bit()?;
        self.r.double()?;
        self.r.double()?;
        self.surface_ptr(ctx, false)?;
        self.surface_ptr(ctx, false)?;
        self.r.character()?;
        Ok(())
    }

    /// `Blend03` [pdf-issues #651, #715]: arrays of `3 n` vectors, read past.
    fn blend03(&mut self) -> Result<(), PrcError> {
        let n = self.count(24, "blend elements")?;
        for _ in 0..n {
            self.r.double()?;
        }
        for _ in 0..n {
            self.r.integer()?;
        }
        for _ in 0..3 * n {
            self.vector3()?;
        }
        for _ in 0..n {
            self.r.double()?;
        }
        for _ in 0..3 * n {
            self.vector3()?;
        }
        for _ in 0..n {
            self.r.double()?;
        }
        for _ in 0..3 * n {
            self.vector3()?;
        }
        for _ in 0..n {
            self.r.double()?;
        }
        self.r.double()?;
        self.r.double()?;
        self.r.double()?;
        self.r.integer()?;
        self.r.character()?;
        let m = self.count(2, "blend doubles")?;
        for _ in 0..m {
            self.r.double()?;
        }
        Ok(())
    }

    fn uv_param(&mut self) -> Result<UvParam, PrcError> {
        let swap = self.r.bit()?;
        let domain = self.domain()?;
        let (ua, va, ub, vb) = (self.r.double()?, self.r.double()?, self.r.double()?, self.r.double()?);
        Ok(UvParam { swap, domain, ua, ub, va, vb })
    }

    fn domain(&mut self) -> Result<[f64; 4], PrcError> {
        Ok([self.r.double()?, self.r.double()?, self.r.double()?, self.r.double()?])
    }

    // ---- transformations

    /// `Transformation3D` [WD 7.4.11.1] as a frame: the behaviour byte, then each field it
    /// names.
    fn transformation_3d(&mut self) -> Result<Frame, PrcError> {
        let b = self.r.character()?;
        let mut f = Frame::IDENTITY;
        if b & 0x01 != 0 {
            f.o = self.vector3()?;
        }
        if b & 0x20 != 0 {
            f.x = self.vector3()?;
            f.y = self.vector3()?;
            f.z = self.vector3()?;
        } else if b & 0x02 != 0 {
            f.x = self.vector3()?;
            f.y = self.vector3()?;
            f.z = if b & 0x04 != 0 { cross(f.y, f.x) } else { cross(f.x, f.y) };
        } else if b & 0x04 != 0 {
            f.z = [0.0, 0.0, -1.0];
        }
        if b & 0x10 != 0 {
            let s = self.vector3()?;
            f.x = f.x.map(|c| c * s[0]);
            f.y = f.y.map(|c| c * s[1]);
            f.z = f.z.map(|c| c * s[2]);
        }
        if b & 0x08 != 0 {
            let s = self.r.double()?;
            f.x = f.x.map(|c| c * s);
            f.y = f.y.map(|c| c * s);
            f.z = f.z.map(|c| c * s);
        }
        if b & 0x40 != 0 {
            for _ in 0..4 {
                self.r.double()?;
            }
        }
        Ok(f)
    }

    /// `Transformation2D`: as the 3D one in the plane z = 0.
    fn transformation_2d(&mut self) -> Result<Frame, PrcError> {
        let b = self.r.character()?;
        let mut f = Frame::IDENTITY;
        let v2 = |s: &mut Self| -> Result<P3, PrcError> { Ok([s.r.double()?, s.r.double()?, 0.0]) };
        if b & 0x01 != 0 {
            f.o = v2(self)?;
        }
        if b & 0x20 != 0 {
            f.x = v2(self)?;
            f.y = v2(self)?;
        } else if b & 0x02 != 0 {
            f.x = v2(self)?;
            f.y = if b & 0x04 != 0 { [f.x[1], -f.x[0], 0.0] } else { [-f.x[1], f.x[0], 0.0] };
        } else if b & 0x04 != 0 {
            f.y = [0.0, -1.0, 0.0];
        }
        if b & 0x10 != 0 {
            let s = v2(self)?;
            f.x = f.x.map(|c| c * s[0]);
            f.y = f.y.map(|c| c * s[1]);
        }
        if b & 0x08 != 0 {
            let s = self.r.double()?;
            f.x = f.x.map(|c| c * s);
            f.y = f.y.map(|c| c * s);
        }
        if b & 0x40 != 0 {
            for _ in 0..3 {
                self.r.double()?;
            }
        }
        Ok(f)
    }

    // ---- shared base fields

    fn expect(&mut self, want: u32) -> Result<(), PrcError> {
        let t = self.r.unsigned_integer()?;
        if t != want {
            return Err(malformed(format!("entity type {t} where {want} belongs")));
        }
        Ok(())
    }

    fn enter(&mut self) -> Result<(), PrcError> {
        self.depth += 1;
        if self.depth > MAX_DEPTH {
            return Err(malformed("exact geometry nested too deep"));
        }
        Ok(())
    }

    /// A count of items taking at least `min_bits` each, bounded by the data left.
    fn count(&mut self, min_bits: usize, what: &'static str) -> Result<usize, PrcError> {
        let n = self.r.unsigned_integer()? as usize;
        self.fits(n, min_bits, what)?;
        Ok(n)
    }

    fn fits(&self, n: usize, min_bits: usize, what: &'static str) -> Result<(), PrcError> {
        if n.saturating_mul(min_bits) > self.r.remaining() {
            return Err(PrcError::Truncated(what));
        }
        Ok(())
    }

    fn vector3(&mut self) -> Result<P3, PrcError> {
        Ok([self.r.double()?, self.r.double()?, self.r.double()?])
    }

    /// `BaseTopology`: attributes, name and CAD id behind a bit.
    fn base_topology(&mut self) -> Result<(), PrcError> {
        if self.r.bit()? {
            self.attributes()?;
            self.name()?;
            self.r.unsigned_integer()?;
        }
        Ok(())
    }

    fn content_prc_base(&mut self) -> Result<(), PrcError> {
        self.attributes()?;
        self.name()
    }

    fn name(&mut self) -> Result<(), PrcError> {
        if !self.r.bit()? {
            self.r.string()?;
        }
        Ok(())
    }

    /// `AttributeData` [WD 7.4.3], read past.
    fn attributes(&mut self) -> Result<(), PrcError> {
        let n = self.count(2, "attributes")?;
        for _ in 0..n {
            self.expect(ATTRIBUTE)?;
            self.attribute_entry()?;
            let pairs = self.count(2, "attribute pairs")?;
            for _ in 0..pairs {
                self.attribute_entry()?;
                match self.r.unsigned_integer()? {
                    0 => {}
                    1 | 3 => {
                        self.r.integer()?;
                    }
                    2 => {
                        self.r.double()?;
                    }
                    4 => {
                        self.r.string()?;
                    }
                    5 => {
                        self.r.integer()?;
                        self.r.unsigned_integer()?;
                    }
                    k => return Err(malformed(format!("attribute value kind {k}"))),
                }
            }
            self.schema.skip_added_fields(ATTRIBUTE, &mut self.r)?;
        }
        Ok(())
    }

    fn attribute_entry(&mut self) -> Result<(), PrcError> {
        if self.r.bit()? {
            self.r.unsigned_integer()?;
        } else {
            self.r.string()?;
        }
        Ok(())
    }
}

fn unsupported_body(t: u32) -> &'static str {
    match t {
        155 => "compressed wire bodies (PRC_TYPE_TOPO_SingleWireBodyCompress)",
        156 => "compressed solid bodies (PRC_TYPE_TOPO_BrepDataCompress)",
        _ => "a kind of body this reader does not know",
    }
}

fn unsupported_curve(t: u32) -> &'static str {
    match t {
        18 => "equation curves",
        19 => "helix curves",
        26 => "transformed curves",
        _ => "a kind of curve this reader does not know",
    }
}

fn unsupported_surface(t: u32) -> &'static str {
    match t {
        93 => "transformed surfaces",
        94 => "Blend04 surfaces",
        _ => "a kind of surface this reader does not know",
    }
}

#[cfg(test)]
mod surface_tests {
    use super::SurfaceNumbers;

    #[test]
    fn only_an_unambiguous_reuse_changes_the_surface_table() {
        let mut table = SurfaceNumbers { primary: vec![0, 3, 4], ..SurfaceNumbers::default() };
        assert_eq!(table.resolve(0, 5, true), None);
        assert_eq!(table.resolve(6, 5, true), None);
        assert_eq!(table.resolve(5, 5, false), None);
        assert_eq!(table.resolve(4, 5, true), None);
        assert_eq!(table.resolve(2, 5, true), Some(3));
        assert_eq!(table.resolve(5, 5, true), Some(4));
        assert_eq!(table.resolve(2, 5, true), Some(1));
        assert_eq!(table.resolve(6, 5, true), None);
    }
}
