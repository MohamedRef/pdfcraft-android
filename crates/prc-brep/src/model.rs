//! The exact geometry of a file structure as the reader keeps it: topological contexts, their
//! bodies, and the topology, curves and surfaces the bodies are made of [WD 7.9-7.11].

/// A point or a direction.
pub(crate) type P3 = [f64; 3];

/// An origin and three axes, each scaled as the transformation scales it: the placement of a
/// curve's or a surface's canonical form [WD 7.4.11].
#[derive(Debug, Clone, Copy, PartialEq)]
pub(crate) struct Frame {
    pub(crate) o: P3,
    pub(crate) x: P3,
    pub(crate) y: P3,
    pub(crate) z: P3,
}

impl Frame {
    pub(crate) const IDENTITY: Frame = Frame { o: [0.0; 3], x: [1.0, 0.0, 0.0], y: [0.0, 1.0, 0.0], z: [0.0, 0.0, 1.0] };

    /// `o + p.x X + p.y Y + p.z Z`.
    pub(crate) fn point(&self, p: P3) -> P3 {
        add(self.o, self.dir(p))
    }

    /// `p.x X + p.y Y + p.z Z`.
    pub(crate) fn dir(&self, p: P3) -> P3 {
        [
            self.x[0] * p[0] + self.y[0] * p[1] + self.z[0] * p[2],
            self.x[1] * p[0] + self.y[1] * p[1] + self.z[1] * p[2],
            self.x[2] * p[0] + self.y[2] * p[1] + self.z[2] * p[2],
        ]
    }
}

/// A curve's parameterisation [WD 7.10.3]: the interval of its parameter `t`, and the
/// implicit parameter its canonical form is evaluated at, `a t + b`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(crate) struct Param {
    pub(crate) lo: f64,
    pub(crate) hi: f64,
    pub(crate) a: f64,
    pub(crate) b: f64,
}

impl Param {
    pub(crate) fn implicit(&self, t: f64) -> f64 {
        self.a * t + self.b
    }
}

/// A surface's parameterisation [WD 7.11.3]: its domain, the coefficients of the implicit
/// parameters (`a u + b`, `a v + b`), and whether u and v swap.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(crate) struct UvParam {
    pub(crate) swap: bool,
    /// `[u_min, v_min, u_max, v_max]`.
    pub(crate) domain: [f64; 4],
    pub(crate) ua: f64,
    pub(crate) ub: f64,
    pub(crate) va: f64,
    pub(crate) vb: f64,
}

impl UvParam {
    /// The implicit parameters at the stored `(u, v)`.
    pub(crate) fn implicit(&self, u: f64, v: f64) -> (f64, f64) {
        if self.swap { (self.va * v + self.vb, self.ua * u + self.ub) } else { (self.ua * u + self.ub, self.va * v + self.vb) }
    }
}

/// A B-spline curve or surface's knots and points, homogeneous weights apart.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct NurbsCurve {
    pub(crate) degree: usize,
    pub(crate) knots: Vec<f64>,
    /// Cartesian points (the stored, weighted coordinates divided by their weight).
    pub(crate) points: Vec<P3>,
    /// One per point when rational.
    pub(crate) weights: Option<Vec<f64>>,
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct NurbsSurface {
    pub(crate) du: usize,
    pub(crate) dv: usize,
    pub(crate) ku: Vec<f64>,
    pub(crate) kv: Vec<f64>,
    pub(crate) nu: usize,
    pub(crate) nv: usize,
    /// For each u a run of v: point `(i, j)` is at `i * nv + j`.
    pub(crate) points: Vec<P3>,
    pub(crate) weights: Option<Vec<f64>>,
}

/// A curve [WD 7.10]: 3D, or 2D in a surface's parameter space (z 0).
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Curve {
    Line {
        frame: Frame,
        p: Param,
    },
    /// A circle is an ellipse with both radii equal.
    Ellipse {
        frame: Frame,
        p: Param,
        rx: f64,
        ry: f64,
    },
    Parabola {
        frame: Frame,
        p: Param,
        focal: f64,
    },
    Hyperbola {
        frame: Frame,
        p: Param,
        a: f64,
        b: f64,
    },
    Nurbs(NurbsCurve),
    Polyline {
        frame: Frame,
        p: Param,
        points: Vec<P3>,
    },
    /// Its members, each `true` when it runs with its own direction.
    Composite {
        frame: Frame,
        p: Param,
        parts: Vec<(Option<Curve>, bool)>,
    },
    /// A 2D curve on a surface, placed by `frame`.
    OnSurface {
        frame: Frame,
        p: Param,
        uv: Option<Box<Curve>>,
        surface: Option<Box<Surface>>,
    },
    /// `base` moved `offset` along `normal × tangent`.
    Offset {
        frame: Frame,
        p: Param,
        base: Option<Box<Curve>>,
        normal: P3,
        offset: f64,
    },
    /// The points an intersection or blend boundary curve was found through, ordered by
    /// parameter, when the writer kept them.
    Through {
        frame: Frame,
        points: Vec<(f64, P3)>,
    },
}

/// A surface's kind and data [WD 7.11]; its frame and parameterisation are on [`Surface`].
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum SurfaceKind {
    Plane,
    Cylinder {
        r: f64,
    },
    /// `tan` of the semi-angle.
    Cone {
        r: f64,
        tan: f64,
    },
    Sphere {
        r: f64,
    },
    Torus {
        major: f64,
        minor: f64,
    },
    Nurbs(NurbsSurface),
    /// A rolling-ball blend: a circle about `centre` through `origin` [WD 7.11.6].
    Blend01 {
        centre: Option<Curve>,
        origin: Option<Curve>,
        tangent: Option<Curve>,
    },
    Ruled {
        first: Option<Curve>,
        second: Option<Curve>,
    },
    Extrusion {
        base: Option<Curve>,
        sweep: P3,
    },
    Revolution {
        base: Option<Curve>,
        origin: P3,
        x: P3,
        y: P3,
    },
    Offset {
        base: Option<Box<Surface>>,
        distance: f64,
    },
    Cylindrical {
        base: Option<Box<Surface>>,
    },
    Pipe {
        centre: Option<Curve>,
        origin: Option<Curve>,
        r: f64,
    },
    FromCurves {
        origin: P3,
        first: Option<Curve>,
        second: Option<Curve>,
    },
    Unsupported(u32),
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Surface {
    pub(crate) kind: SurfaceKind,
    pub(crate) frame: Frame,
    pub(crate) uv: UvParam,
}

/// An index into a context's [`Context::topology`].
pub(crate) type TopoId = usize;

/// A topological entity [WD 7.9].
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Topo {
    /// A slot whose entity is still being read.
    Pending,
    Vertex(P3),
    Edge {
        curve: Option<Curve>,
        trim: Option<(f64, f64)>,
        start: Option<TopoId>,
        end: Option<TopoId>,
    },
    /// The edge, the 2D curve on the face's surface, and whether the coedge runs against the
    /// edge (orientation 0).
    CoEdge {
        edge: Option<TopoId>,
        uv: Option<Curve>,
        reversed: bool,
    },
    Loop {
        coedges: Vec<TopoId>,
    },
    Face {
        surface: Option<usize>,
        domain: Option<[f64; 4]>,
        loops: Vec<TopoId>,
    },
    /// Each face with whether it runs with the shell's orientation.
    Shell {
        faces: Vec<(TopoId, bool)>,
    },
    Connex {
        shells: Vec<TopoId>,
    },
}

/// A body of a topological context [WD 7.9.15-7.9.20].
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Body {
    /// A solid or sheet body: its connex entities.
    Brep { connex: Vec<TopoId> },
    /// A compressed solid or sheet body [WD 7.9.20].
    Compressed(Box<crate::compressed::CompressedBody>),
    /// A wire body, or a kind of body this reader does not draw.
    Other(u32),
}

/// A topological context [WD 7.9.2]: bodies sharing a tolerance and a scale, and the entities
/// they are made of.
#[derive(Debug, Clone, PartialEq, Default)]
pub(crate) struct Context {
    pub(crate) tolerance: f64,
    /// What takes the bodies' coordinates to the file's; 1 when none is stored.
    pub(crate) scale: f64,
    pub(crate) bodies: Vec<Body>,
    pub(crate) topology: Vec<Topo>,
    pub(crate) surfaces: Vec<Surface>,
}

pub(crate) fn add(a: P3, b: P3) -> P3 {
    [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
}

pub(crate) fn sub(a: P3, b: P3) -> P3 {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

pub(crate) fn scale(a: P3, s: f64) -> P3 {
    [a[0] * s, a[1] * s, a[2] * s]
}

pub(crate) fn dot(a: P3, b: P3) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

pub(crate) fn cross(a: P3, b: P3) -> P3 {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

pub(crate) fn length(a: P3) -> f64 {
    dot(a, a).sqrt()
}

/// `a` scaled to length 1; `a` itself when it has no length.
pub(crate) fn unit(a: P3) -> P3 {
    let l = length(a);
    if l > 0.0 && l.is_finite() { scale(a, 1.0 / l) } else { a }
}
