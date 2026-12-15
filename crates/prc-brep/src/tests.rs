#![allow(clippy::unwrap_used, clippy::expect_used, clippy::panic)]

use std::f64::consts::{PI, TAU};

use craft_prc::{BitReader, Schema, TriangleMesh};

use crate::mesh::body_mesh;
use crate::model::{Body, Context, Curve, Frame, NurbsCurve, P3, Param, Surface, SurfaceKind, Topo, UvParam, cross, length, sub};

// ---- a bit writer for the few values the tests store

#[derive(Default)]
struct W(Vec<bool>);

impl W {
    fn bits(&mut self, s: &str) -> &mut Self {
        self.0.extend(s.chars().map(|c| c == '1'));
        self
    }
    fn bit(&mut self, b: bool) -> &mut Self {
        self.0.push(b);
        self
    }
    fn uint(&mut self, mut v: u32) -> &mut Self {
        while v != 0 {
            self.bit(true);
            for i in (0..8).rev() {
                self.bit((v >> i) & 1 == 1);
            }
            v >>= 8;
        }
        self.bit(false)
    }
    fn char(&mut self, v: u8) -> &mut Self {
        for i in (0..8).rev() {
            self.bit((v >> i) & 1 == 1);
        }
        self
    }
    /// The PRC `Double` codes of the values used here (found by decoding with craft-prc).
    fn double(&mut self, v: f64) -> &mut Self {
        let code = match v {
            0.0 => "01",
            1.0 => "00000",
            2.0 => "1101100",
            4.0 => "1011100",
            8.0 => "1001000",
            0.5 => "100000",
            10.0 => "100100101001000000000000",
            x if x == TAU => "1010110100",
            _ => panic!("no code for {v}"),
        };
        self.bits(code)
    }
    fn bytes(&self) -> Vec<u8> {
        let mut out = vec![0u8; self.0.len().div_ceil(8) + 8];
        for (i, &b) in self.0.iter().enumerate() {
            if b {
                out[i / 8] |= 0x80 >> (i % 8);
            }
        }
        out
    }
}

fn empty_schema() -> Schema {
    Schema::read(&mut BitReader::new(&[0])).unwrap()
}

/// A geometry section of one context holding one solid body: a connex, a shell and the faces
/// `faces` writes (each a whole `PtrTopology`).
fn section(faces: &[&dyn Fn(&mut W)]) -> Vec<u8> {
    let mut w = W::default();
    w.uint(306).uint(0).bit(true); // FileStructureGeometry: no attributes, same name
    w.uint(1); // one context
    w.uint(141).uint(0).bit(true).char(0).double(0.0).double(0.0).bit(false).bit(false);
    w.uint(1); // one body
    w.uint(154).bit(false).char(0); // BrepData: no base, no box
    w.uint(1).bit(false).uint(151).bit(false).uint(1); // a connex of one shell
    w.bit(false).uint(150).bit(false).bit(false).uint(u32::try_from(faces.len()).unwrap());
    for f in faces {
        f(&mut w);
        w.char(1); // with the shell
    }
    w.bytes()
}

/// A cylinder of radius 2 over u [0, 2π], v [0, 8], with no loops.
fn cylinder_face(w: &mut W) {
    w.bit(false).uint(149).bit(false); // inline face, no base
    w.bit(false).uint(82).bit(false).uint(0); // inline cylinder, no base geometry, extend 0
    w.bit(false); // no transformation
    w.bit(false).double(0.0).double(0.0).double(TAU).double(8.0); // domain
    w.double(1.0).double(1.0).double(0.0).double(0.0); // coefficients
    w.double(2.0); // radius
    w.bit(false).bit(false).uint(0).bit(false); // not trimmed, no tolerance, no loops, outer 0
}

fn bounds(m: &TriangleMesh) -> ([f64; 3], [f64; 3]) {
    let mut lo = [f64::INFINITY; 3];
    let mut hi = [f64::NEG_INFINITY; 3];
    for t in &m.triangles {
        for &k in t {
            let p = m.positions[k as usize];
            for i in 0..3 {
                lo[i] = lo[i].min(p[i]);
                hi[i] = hi[i].max(p[i]);
            }
        }
    }
    (lo, hi)
}

fn area(m: &TriangleMesh) -> f64 {
    m.triangles
        .iter()
        .map(|t| {
            let p = t.map(|k| m.positions[k as usize]);
            0.5 * length(cross(sub(p[1], p[0]), sub(p[2], p[0])))
        })
        .sum()
}

fn near(a: f64, b: f64, tol: f64) -> bool {
    (a - b).abs() <= tol
}

#[test]
fn a_stored_cylinder_face_is_read_and_cut() {
    let data = section(&[&cylinder_face]);
    let (contexts, err) = crate::read::read_geometry(&data, &empty_schema());
    assert!(err.is_none(), "{err:?}");
    let g = crate::ExactGeometry { contexts, error: None };
    assert_eq!(g.solid_bodies(), [(1, 1)]);
    let mut allowance = usize::MAX;
    let m = g.body_mesh(1, 1, &mut allowance).unwrap();
    assert_eq!((m.faces, m.faces_missing), (1, 0));
    let (lo, hi) = bounds(&m.mesh);
    assert!(near(lo[2], 0.0, 1e-9) && near(hi[2], 8.0, 1e-9), "{lo:?} {hi:?}");
    assert!(near(hi[0], 2.0, 1e-6) && near(lo[0], -2.0, 0.05));
    assert!(near(area(&m.mesh), TAU * 2.0 * 8.0, 0.02 * TAU * 16.0));
    assert_eq!(m.mesh.normals.len(), m.mesh.positions.len());
    // Bodies are numbered from 1; the others do not exist.
    assert!(g.body_mesh(0, 1, &mut allowance).is_none());
    assert!(g.body_mesh(1, 2, &mut allowance).is_none());
}

#[test]
fn a_face_stored_twice_is_drawn_once() {
    // The second entry names the face by its number: connex 1, shell 2, face 3.
    let again = |w: &mut W| {
        w.bit(true).uint(3);
    };
    let data = section(&[&cylinder_face, &again]);
    let (contexts, err) = crate::read::read_geometry(&data, &empty_schema());
    assert!(err.is_none(), "{err:?}");
    let m = crate::ExactGeometry { contexts, error: None }.body_mesh(1, 1, &mut usize::MAX.clone()).unwrap();
    assert_eq!(m.faces, 1);
}

impl W {
    /// `bits` bits of `v`, most significant first.
    fn n(&mut self, v: u32, bits: u32) -> &mut Self {
        for i in (0..bits).rev() {
            self.bit((v >> i) & 1 == 1);
        }
        self
    }
    /// A compressed point of eight-bit numbers (magnitude in seven), in hundredths.
    fn point(&mut self, p: [i32; 3]) -> &mut Self {
        self.n(8, 6);
        for x in p {
            self.bit(x < 0).n(x.unsigned_abs(), 7);
        }
        self
    }
}

#[test]
fn a_compressed_body_is_read_and_its_plane_face_cut() {
    let mut w = W::default();
    w.uint(306).uint(0).bit(true).uint(1);
    w.uint(141).uint(0).bit(true).char(0).double(0.0).double(0.0).bit(false).bit(false);
    w.uint(1).uint(156).bit(false).char(0); // BrepDataCompress: no base, no box
    // Tolerance 1 (points in hundredths), references of 4 bits, no iso vertices or curves.
    w.double(1.0).n(3, 5).n(4, 3).n(0, 4).n(0, 4);
    // One shell of one face: an ana plane facing +z, one loop of three lines.
    w.bit(true).bit(true);
    w.bit(false).n(8, 4).double(0.0).double(0.0).bit(true);
    w.bit(true).bit(true).bit(false); // with the shell; trimmed; the loop's orientation
    let line = |w: &mut W| {
        w.bit(true).bit(true).n(0, 2);
    };
    line(&mut w);
    w.bit(true).n(0, 6).bit(true).point([100, 0, 0]); // vertices 0 (the origin) and 1
    line(&mut w);
    w.bit(false).n(1, 4).bit(true).point([0, 100, 0]); // vertex 1, new vertex 2
    line(&mut w);
    w.bit(false).n(2, 4).bit(false).n(0, 4);
    w.bit(true).bit(false).n(1, 4); // the loop ends, none follows
    w.bit(false); // the face's place in the shell
    w.bit(false); // its BaseTopology
    let (contexts, err) = crate::read::read_geometry(&w.bytes(), &empty_schema());
    assert!(err.is_none(), "{err:?}");
    let g = crate::ExactGeometry { contexts, error: None };
    assert_eq!(g.solid_bodies(), vec![(1, 1)]);
    let m = g.body_mesh(1, 1, &mut usize::MAX.clone()).unwrap();
    assert_eq!((m.faces, m.faces_missing), (1, 0));
    assert!((area(&m.mesh) - 0.5).abs() < 1e-9, "{}", area(&m.mesh));
    assert!(m.mesh.normals.iter().all(|n| (n[2] - 1.0).abs() < 1e-9));
}

// ---- compressed bodies built in their model directly

mod compressed {
    use std::f64::consts::TAU;

    use super::area;
    use crate::compressed::{CompressedBody, Curve, CurveKind, FULL, Face, FaceKind, PARTICULAR};
    use crate::compressed_mesh::body_mesh;
    use crate::model::{P3, length, sub};

    fn line(start: usize, end: usize) -> Curve {
        Curve { kind: CurveKind::Line, start: Some(start), end: Some(end), data: Vec::new(), members: Vec::new(), flags: 0 }
    }

    fn whole_circle(at: usize, centre: P3, normal: P3) -> Curve {
        let data = [centre, normal].concat();
        Curve { kind: CurveKind::Circle, start: Some(at), end: Some(at), data, members: Vec::new(), flags: PARTICULAR | FULL }
    }

    fn implicit(side: usize) -> Curve {
        Curve { kind: CurveKind::Implicit, start: None, end: None, data: vec![side as f64], members: Vec::new(), flags: 0 }
    }

    fn face(kind: FaceKind, loops: Vec<Vec<usize>>, data: Vec<f64>) -> Face {
        Face { kind, with_shell: true, loops, data, vertices: Vec::new(), surface: None }
    }

    fn body(vertices: Vec<P3>, curves: Vec<Curve>, faces: Vec<Face>) -> CompressedBody {
        CompressedBody { tolerance: 1e-6, vertices, curves, faces, nurbs: Vec::new(), generic: Vec::new() }
    }

    fn points(m: &craft_prc::TriangleMesh) -> Vec<P3> {
        m.triangles.iter().flatten().map(|&k| m.positions[k as usize]).collect()
    }

    /// The wall of a cylinder of radius 2 from z 0 to 3: an ana cylinder between two whole circles.
    #[test]
    fn a_cylinder_wall_between_two_circles_is_drawn_round() {
        let b = body(
            vec![[2.0, 0.0, 0.0], [2.0, 0.0, 3.0]],
            vec![whole_circle(0, [0.0; 3], [0.0, 0.0, 1.0]), whole_circle(1, [0.0, 0.0, 3.0], [0.0, 0.0, 1.0])],
            vec![face(FaceKind::AnaCylinder, vec![vec![0], vec![1]], vec![0.0, 0.0, 0.0, 0.0, 0.0, 1.0])],
        );
        let m = body_mesh(&b, 1.0, &mut usize::MAX.clone());
        assert_eq!(m.faces_missing, 0);
        for p in points(&m.mesh) {
            assert!((p[0].hypot(p[1]) - 2.0).abs() < 1e-9 && (-1e-9..=3.0 + 1e-9).contains(&p[2]), "{p:?}");
        }
        assert!((area(&m.mesh) - TAU * 2.0 * 3.0).abs() < 0.05 * TAU * 6.0, "{}", area(&m.mesh));
    }

    /// A cone from its apex up to a circle of radius 1 at height 1: the apex is a loop of one
    /// point. Its triangles stay between the two.
    #[test]
    fn a_cone_to_its_apex_stays_between_apex_and_circle() {
        let b = body(
            vec![[1.0, 0.0, 1.0], [0.0, 0.0, 0.0]],
            vec![whole_circle(0, [0.0, 0.0, 1.0], [0.0, 0.0, 1.0]), line(1, 1)],
            vec![face(FaceKind::AnaCone, vec![vec![0], vec![1]], vec![0.0, 0.0, 1.0, 0.0, 0.0, 0.0])],
        );
        let m = body_mesh(&b, 1.0, &mut usize::MAX.clone());
        assert_eq!(m.faces_missing, 0);
        assert!(!m.mesh.triangles.is_empty());
        for p in points(&m.mesh) {
            assert!((-1e-9..=1.0 + 1e-9).contains(&p[2]) && (p[0].hypot(p[1]) - p[2]).abs() < 1e-6, "{p:?}");
        }
    }

    /// An iso plane stores two sides of its rectangle and the far corner; the other two are
    /// deduced, and a neighbour that names one of them gets its points.
    #[test]
    fn an_iso_plane_deduces_its_third_and_fourth_sides() {
        let mut f = face(FaceKind::IsoPlane, vec![vec![0, 1, 2, 3]], vec![0.0, 0.0, 1.0]);
        f.vertices = vec![Some(3)];
        let b = body(vec![[0.0; 3], [2.0, 0.0, 0.0], [2.0, 1.0, 0.0], [0.0, 1.0, 0.0]], vec![line(0, 1), line(1, 2), implicit(2), implicit(3)], vec![f]);
        let m = body_mesh(&b, 1.0, &mut usize::MAX.clone());
        assert_eq!(m.faces_missing, 0);
        assert!((area(&m.mesh) - 2.0).abs() < 1e-9, "{}", area(&m.mesh));
    }

    /// A whole circle stored in the file's units (a thousand times out, scale 1000) is taken
    /// back into the body's: the part stays its size.
    #[test]
    fn points_stored_in_the_files_units_are_taken_back() {
        let mut vertices: Vec<P3> = (0..8).map(|i| [f64::from(i % 2) * 0.01, f64::from(i / 2 % 2) * 0.01, f64::from(i / 4) * 0.01]).collect();
        vertices.push([2.5, 0.0, 0.0]);
        let b = body(vertices, vec![whole_circle(8, [0.0; 3], [0.0, 0.0, 1.0])], vec![face(FaceKind::AnaPlane, vec![vec![0]], vec![0.0, 0.0, 1.0])]);
        let m = body_mesh(&b, 1000.0, &mut usize::MAX.clone());
        assert_eq!(m.faces_missing, 0);
        for p in points(&m.mesh) {
            assert!(length(sub(p, [0.0; 3])) <= 2.5 + 1e-6, "{p:?}");
        }
    }
}

// ---- shapes built in the model directly

fn line_z(lo: f64, hi: f64, x: f64) -> Curve {
    Curve::Line { frame: Frame { o: [x, 0.0, 0.0], x: [0.0, 0.0, 1.0], y: [1.0, 0.0, 0.0], z: [0.0, 1.0, 0.0] }, p: Param { lo, hi, a: 1.0, b: 0.0 } }
}

/// A degree-1 NURBS from (x, 0, 0) to (x, 0, l), parameter = z.
fn nurbs_z(l: f64, x: f64) -> Curve {
    Curve::Nurbs(NurbsCurve { degree: 1, knots: vec![0.0, 0.0, l, l], points: vec![[x, 0.0, 0.0], [x, 0.0, l]], weights: None })
}

fn uv(d: [f64; 4]) -> UvParam {
    UvParam { swap: false, domain: d, ua: 1.0, ub: 0.0, va: 1.0, vb: 0.0 }
}

/// A face of a test body: its surface's index, its domain, its loops as edge curves.
type FaceSpec = (usize, Option<[f64; 4]>, Vec<Vec<Curve>>);

/// A context of one body of the given faces (surface, domain, loops of coedges on edges).
fn body(surfaces: Vec<Surface>, faces: Vec<FaceSpec>) -> (Context, Body) {
    let mut ctx = Context { tolerance: 0.0, scale: 1.0, surfaces, ..Context::default() };
    let mut face_ids = Vec::new();
    for (s, domain, loops) in faces {
        let mut loop_ids = Vec::new();
        for l in loops {
            let mut coedges = Vec::new();
            for c in l {
                ctx.topology.push(Topo::Edge { curve: Some(c), trim: None, start: None, end: None });
                let e = ctx.topology.len() - 1;
                ctx.topology.push(Topo::CoEdge { edge: Some(e), uv: None, reversed: false });
                coedges.push(ctx.topology.len() - 1);
            }
            ctx.topology.push(Topo::Loop { coedges });
            loop_ids.push(ctx.topology.len() - 1);
        }
        ctx.topology.push(Topo::Face { surface: Some(s), domain, loops: loop_ids });
        face_ids.push((ctx.topology.len() - 1, true));
    }
    ctx.topology.push(Topo::Shell { faces: face_ids });
    let shell = ctx.topology.len() - 1;
    ctx.topology.push(Topo::Connex { shells: vec![shell] });
    let connex = ctx.topology.len() - 1;
    (ctx, Body::Brep { connex: vec![connex] })
}

fn blend(centre: Curve, origin: Curve, d: [f64; 4]) -> TriangleMesh {
    let s = Surface { kind: SurfaceKind::Blend01 { centre: Some(centre), origin: Some(origin), tangent: None }, frame: Frame::IDENTITY, uv: uv(d) };
    let (ctx, b) = body(vec![s], vec![(0, Some(d), vec![])]);
    body_mesh(&ctx, &b, &mut usize::MAX.clone()).mesh
}

#[test]
fn a_blend01_face_follows_acrobat() {
    // Datalogics' blenddom files: the face's domain as stored, each curve held at its end.
    let control = blend(line_z(0.0, 10.0, 0.0), nurbs_z(10.0, 2.0), [0.0, 0.0, TAU, 10.0]);
    let (lo, hi) = bounds(&control);
    assert!(near(lo[2], 0.0, 1e-9) && near(hi[2], 10.0, 1e-9) && near(hi[0], 2.0, 1e-6), "{lo:?} {hi:?}");
    let narrow = blend(line_z(0.0, 10.0, 0.0), nurbs_z(10.0, 2.0), [0.0, 2.0, TAU, 8.0]);
    let (lo, hi) = bounds(&narrow);
    assert!(near(lo[2], 2.0, 1e-9) && near(hi[2], 8.0, 1e-9));
    let wide = blend(line_z(0.0, 10.0, 0.0), nurbs_z(10.0, 2.0), [0.0, 0.0, TAU, 20.0]);
    assert!(near(bounds(&wide).1[2], 10.0, 1e-9), "nothing above the curves");
    let half = blend(line_z(0.0, 10.0, 0.0), nurbs_z(10.0, 2.0), [0.0, 0.0, PI, 10.0]);
    assert!(bounds(&half).0[1] > -1e-9, "only y >= 0");
    // The origin curve ends at z 5, the line runs on: sections lean up to z 15.
    let oshort = blend(line_z(0.0, 10.0, 0.0), nurbs_z(5.0, 2.0), [0.0, 0.0, TAU, 10.0]);
    assert!(near(bounds(&oshort).1[2], 15.0, 0.05), "{:?}", bounds(&oshort));
}

#[test]
fn a_disc_is_a_plane_cut_by_its_circle() {
    let plane = Surface { kind: SurfaceKind::Plane, frame: Frame::IDENTITY, uv: uv([-1e9, -1e9, 1e9, 1e9].map(|x: f64| x * 10.0)) };
    let circle = Curve::Ellipse { frame: Frame::IDENTITY, p: Param { lo: 0.0, hi: TAU, a: 1.0, b: 0.0 }, rx: 7.0, ry: 7.0 };
    let (ctx, b) = body(vec![plane], vec![(0, None, vec![vec![circle]])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    assert_eq!(m.faces_missing, 0);
    assert!(near(area(&m.mesh), PI * 49.0, PI * 49.0 * 0.01), "{}", area(&m.mesh));
}

#[test]
fn a_plane_with_a_hole_leaves_the_hole_out() {
    let plane = Surface { kind: SurfaceKind::Plane, frame: Frame::IDENTITY, uv: uv([-10.0, -10.0, 10.0, 10.0]) };
    let square = vec![
        seg([-4.0, -4.0, 0.0], [4.0, -4.0, 0.0]),
        seg([4.0, -4.0, 0.0], [4.0, 4.0, 0.0]),
        seg([4.0, 4.0, 0.0], [-4.0, 4.0, 0.0]),
        seg([-4.0, 4.0, 0.0], [-4.0, -4.0, 0.0]),
    ];
    let hole = Curve::Ellipse { frame: Frame::IDENTITY, p: Param { lo: 0.0, hi: TAU, a: 1.0, b: 0.0 }, rx: 2.0, ry: 2.0 };
    let (ctx, b) = body(vec![plane], vec![(0, Some([-10.0, -10.0, 10.0, 10.0]), vec![square, vec![hole]])]);
    let a = area(&body_mesh(&ctx, &b, &mut usize::MAX.clone()).mesh);
    assert!(near(a, 64.0 - PI * 4.0, 0.5), "{a}");
}

fn circle_at(z: f64, r: f64) -> Curve {
    Curve::Ellipse { frame: Frame { o: [0.0, 0.0, z], ..Frame::IDENTITY }, p: Param { lo: 0.0, hi: TAU, a: 1.0, b: 0.0 }, rx: r, ry: r }
}

#[test]
fn a_cylinder_between_two_rims_is_the_band_between_them() {
    let cyl = Surface { kind: SurfaceKind::Cylinder { r: 2.0 }, frame: Frame::IDENTITY, uv: uv([0.0, -20.0, TAU, 20.0]) };
    let (ctx, b) = body(vec![cyl], vec![(0, None, vec![vec![circle_at(2.0, 2.0)], vec![circle_at(6.0, 2.0)]])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    let (lo, hi) = bounds(&m.mesh);
    assert!(near(lo[2], 2.0, 1e-3) && near(hi[2], 6.0, 1e-3), "{lo:?} {hi:?}");
    assert!(near(area(&m.mesh), TAU * 2.0 * 4.0, TAU * 8.0 * 0.02), "{}", area(&m.mesh));
}

#[test]
fn a_spherical_cap_is_on_the_side_of_its_domain() {
    // A sphere of radius 2 cut by the circle at z 1: the cap above, its domain v from 30° up.
    let sphere = Surface { kind: SurfaceKind::Sphere { r: 2.0 }, frame: Frame::IDENTITY, uv: uv([0.0, -PI / 2.0, TAU, PI / 2.0]) };
    let rim = circle_at(1.0, 3f64.sqrt());
    let (ctx, b) = body(vec![sphere], vec![(0, Some([0.0, PI / 6.0, TAU, PI / 2.0]), vec![vec![rim]])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    let (lo, hi) = bounds(&m.mesh);
    assert!(near(lo[2], 1.0, 1e-3) && near(hi[2], 2.0, 0.01), "{lo:?} {hi:?}");
    // Cap area 2π r h = 2π · 2 · 1.
    assert!(near(area(&m.mesh), TAU * 2.0, TAU * 2.0 * 0.03), "{}", area(&m.mesh));
}

fn seg(a: [f64; 3], b: [f64; 3]) -> Curve {
    Curve::Polyline { frame: Frame::IDENTITY, p: Param { lo: 0.0, hi: 1.0, a: 1.0, b: 0.0 }, points: vec![a, b] }
}

fn arc_at(z: f64, r: f64, lo: f64, hi: f64) -> Curve {
    Curve::Ellipse { frame: Frame { o: [0.0, 0.0, z], ..Frame::IDENTITY }, p: Param { lo, hi, a: 1.0, b: 0.0 }, rx: r, ry: r }
}

#[test]
fn a_reversed_edge_is_followed_from_its_end() {
    // Half a cylinder (x <= 0) of radius 2 between z 0 and 3; its bottom arc is stored from
    // the end the loop reaches it at, so it is walked backwards (a NIST test part's slots).
    let cyl = Surface { kind: SurfaceKind::Cylinder { r: 2.0 }, frame: Frame::IDENTITY, uv: uv([0.0, -10000.0, TAU, 10000.0]) };
    let edges = vec![
        arc_at(3.0, 2.0, PI / 2.0, 3.0 * PI / 2.0),
        seg([0.0, -2.0, 3.0], [0.0, -2.0, 0.0]),
        arc_at(0.0, 2.0, PI / 2.0, 3.0 * PI / 2.0),
        seg([0.0, 2.0, 0.0], [0.0, 2.0, 3.0]),
    ];
    let (mut ctx, b) = body(vec![cyl], vec![(0, None, vec![edges])]);
    // Edge then coedge for each curve: the third coedge is at 5.
    if let Some(Topo::CoEdge { reversed, .. }) = ctx.topology.get_mut(5) {
        *reversed = true;
    }
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    let (lo, hi) = bounds(&m.mesh);
    assert!(hi[0] < 1e-6 && near(lo[2], 0.0, 1e-6) && near(hi[2], 3.0, 1e-6), "{lo:?} {hi:?}");
    assert!(near(area(&m.mesh), 6.0 * PI, 6.0 * PI * 0.02), "{}", area(&m.mesh));
}

#[test]
fn a_cone_closed_at_its_apex_is_drawn_up_to_it() {
    // Radius 2 at z 0 narrowing to the apex at z 2; the apex is a loop of one point.
    let cone = Surface { kind: SurfaceKind::Cone { r: 2.0, tan: -1.0 }, frame: Frame::IDENTITY, uv: uv([0.0, -10000.0, TAU, 10000.0]) };
    let apex = seg([0.0, 0.0, 2.0], [0.0, 0.0, 2.0]);
    let (ctx, b) = body(vec![cone], vec![(0, None, vec![vec![circle_at(0.0, 2.0)], vec![apex]])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    let (lo, hi) = bounds(&m.mesh);
    assert!(near(lo[2], 0.0, 1e-6) && near(hi[2], 2.0, 1e-3), "{lo:?} {hi:?}");
    // Lateral area π r s, s the slant 2√2.
    let want = PI * 2.0 * 2.0 * 2f64.sqrt();
    assert!(near(area(&m.mesh), want, want * 0.02), "{}", area(&m.mesh));
}

#[test]
fn a_plane_face_far_from_its_origin_and_noise_near_zero_are_cut() {
    // The plane's origin is far outside its own "unbounded" domain from the face (a part in
    // the prc-db corpus), and a corner sits at 1e-50, below what the triangulation accepts.
    let plane = Surface {
        kind: SurfaceKind::Plane,
        frame: Frame { o: [500_000.0, 0.0, 0.0], ..Frame::IDENTITY },
        uv: uv([-12345.0, -12345.0, 12345.0, 12345.0]),
    };
    let square = vec![
        seg([0.0, 1e-50, 0.0], [4.0, 0.0, 0.0]),
        seg([4.0, 0.0, 0.0], [4.0, 4.0, 0.0]),
        seg([4.0, 4.0, 0.0], [0.0, 4.0, 0.0]),
        seg([0.0, 4.0, 0.0], [0.0, 1e-50, 0.0]),
    ];
    let (ctx, b) = body(vec![plane], vec![(0, None, vec![square])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    assert_eq!(m.faces_missing, 0);
    let (lo, hi) = bounds(&m.mesh);
    assert!(lo.iter().chain(&hi).all(|x| x.abs() <= 4.0 + 1e-6), "{lo:?} {hi:?}");
    assert!(near(area(&m.mesh), 16.0, 1e-6), "{}", area(&m.mesh));
}

#[test]
fn a_nurbs_curve_evaluates_on_its_points() {
    let quarter = NurbsCurve {
        degree: 2,
        knots: vec![0.0, 0.0, 0.0, 1.0, 1.0, 1.0],
        points: vec![[1.0, 0.0, 0.0], [1.0, 1.0, 0.0], [0.0, 1.0, 0.0]],
        weights: Some(vec![1.0, std::f64::consts::FRAC_1_SQRT_2, 1.0]),
    };
    for i in 0..=10 {
        let p = quarter.point(f64::from(i) / 10.0).unwrap();
        assert!(near(length(p), 1.0, 1e-12), "a rational quarter circle stays on the circle: {p:?}");
    }
}


// ---- faces whose surface is not evaluated, cut from their edges

/// A degree-1 NURBS through `points`.
fn poly(points: &[P3]) -> Curve {
    let n = points.len();
    let mut knots = vec![0.0];
    knots.extend((0..n).map(|k| k as f64));
    knots.push((n - 1) as f64);
    Curve::Nurbs(NurbsCurve { degree: 1, knots, points: points.to_vec(), weights: None })
}

/// A quarter of the unit circle about z at height `z`, from +x to +y (or back).
fn quarter(z: f64, back: bool) -> Curve {
    let mut p: Vec<P3> = (0..=64).map(|k| {
        let a = PI / 2.0 * f64::from(k) / 64.0;
        [a.cos(), a.sin(), z]
    }).collect();
    if back {
        p.reverse();
    }
    poly(&p)
}

fn unevaluated() -> Surface {
    Surface { kind: SurfaceKind::Unsupported(78), frame: Frame::IDENTITY, uv: uv([0.0, 0.0, 1.0, 1.0]) }
}

/// A fillet strip on a blend surface (not evaluated here) is rebuilt from its four sides: a
/// quarter cylinder of radius 1, 4 long, its round section kept.
#[test]
fn a_blend_fillet_is_rebuilt_from_its_four_sides() {
    let sides = vec![poly(&[[1.0, 0.0, 0.0], [1.0, 0.0, 4.0]]), quarter(4.0, false), poly(&[[0.0, 1.0, 4.0], [0.0, 1.0, 0.0]]), quarter(0.0, true)];
    let (ctx, b) = body(vec![unevaluated()], vec![(0, None, vec![sides])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    assert_eq!(m.faces_missing, 0);
    for &p in &m.mesh.positions {
        assert!((p[0].hypot(p[1]) - 1.0).abs() < 1e-3, "{p:?}");
    }
    assert!((area(&m.mesh) - PI / 2.0 * 4.0).abs() < 0.01 * 2.0 * PI, "{}", area(&m.mesh));
    // The loop runs counter-clockwise seen from the axis, so the triangles face it.
    for t in &m.mesh.triangles {
        let p = t.map(|k| m.mesh.positions[k as usize]);
        let n = cross(sub(p[1], p[0]), sub(p[2], p[0]));
        let c = [(p[0][0] + p[1][0] + p[2][0]) / 3.0, (p[0][1] + p[1][1] + p[2][1]) / 3.0];
        assert!(n[0] * c[0] + n[1] * c[1] < 0.0 || length(n) < 1e-12, "{p:?}");
    }
}

/// Any other loop is cut flat across, inside by the even-odd rule: an L of area 3.
#[test]
fn an_unevaluated_face_of_other_loops_is_cut_flat() {
    let l = [[0.0, 0.0, 0.0], [2.0, 0.0, 0.0], [2.0, 1.0, 0.0], [1.0, 1.0, 0.0], [1.0, 2.0, 0.0], [0.0, 2.0, 0.0]];
    let sides = (0..l.len()).map(|k| poly(&[l[k], l[(k + 1) % l.len()]])).collect();
    let (ctx, b) = body(vec![unevaluated()], vec![(0, None, vec![sides])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    assert_eq!(m.faces_missing, 0);
    assert!((area(&m.mesh) - 3.0).abs() < 1e-9, "{}", area(&m.mesh));
    // Counter-clockwise about +z, as the loop runs.
    for t in &m.mesh.triangles {
        let p = t.map(|k| m.mesh.positions[k as usize]);
        assert!(cross(sub(p[1], p[0]), sub(p[2], p[0]))[2] > 0.0);
    }
}

/// Sides that do not meet are left out rather than drawn as spikes.
#[test]
fn an_unevaluated_face_whose_sides_do_not_meet_stays_missing() {
    let sides = vec![poly(&[[0.0, 0.0, 0.0], [1.0, 0.0, 0.0]]), poly(&[[5.0, 5.0, 0.0], [6.0, 5.0, 0.0]]), poly(&[[1.0, 1.0, 0.0], [0.0, 1.0, 0.0]])];
    let (ctx, b) = body(vec![unevaluated()], vec![(0, None, vec![sides])]);
    let m = body_mesh(&ctx, &b, &mut usize::MAX.clone());
    assert_eq!(m.faces_missing, 1);
    assert!(m.mesh.triangles.is_empty());
}
