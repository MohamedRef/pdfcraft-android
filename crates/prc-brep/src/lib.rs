//! Exact geometry (B-rep) of PRC 3D models (ISO 14739-1), cut into triangles.
//!
//! Some PRC files store a part only as exact geometry: its topology (connexes, shells, faces,
//! loops, coedges, edges, vertices) and the curves and surfaces under it (planes, cylinders,
//! cones, spheres, tori, NURBS, blends, extrusions, revolutions...), with no triangles. A viewer
//! then has to cut the faces into triangles itself, as Acrobat does. [`ExactGeometry::read`]
//! reads a file structure's exact-geometry section and [`ExactGeometry::body_mesh`] cuts one of
//! its bodies into a [`TriangleMesh`], one face range per face.
//!
//! A face whose surface is not evaluated here (`Blend02` and `Blend03` blends) or was not read
//! is rebuilt from its edges instead (`boundary`): a Coons patch of a four-sided loop (a
//! fillet), else its loops cut flat.
//!
//! Compressed bodies (`BrepDataCompress`) keep only what the rest cannot be deduced from;
//! their surfaces and sides are rebuilt first ([`compressed_mesh`]).
//!
//! Sources: the field order of prc-rs's format description (MIT,
//! <https://github.com/ralovich/prc-rs>); the numbering of stored entities and the canonical
//! forms of the analytic surfaces as Caly.Rendering.Scene3D (MIT,
//! <https://github.com/CalyPdf/Caly.Rendering.Scene3D>) found them; the Blend01 rule from
//! Datalogics' test files and Acrobat's pictures of them (December 2026). No code is copied
//! there. The compressed-body reader and the rebuilding of compressed faces (`compressed`,
//! `compressed_mesh`) are translations into Rust of Caly.Rendering.Scene3D's (MIT, Copyright
//! (c) 2026 BobLd; its notice is in `LICENSE-Caly.Rendering.Scene3D`).
#![forbid(unsafe_code)]
#![deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)]

mod boundary;
mod compressed;
mod compressed_mesh;
mod geom;
mod mesh;
mod model;
mod read;

use craft_prc::{FileStructure, PrcError, SectionKind};

pub use mesh::BodyMesh;

/// The most triangles all the bodies cut from one file give together.
pub const MAX_BREP_TRIANGLES: usize = 4_000_000;

/// A file structure's exact-geometry section, read.
#[derive(Debug, Clone, Default)]
pub struct ExactGeometry {
    contexts: Vec<model::Context>,
    error: Option<PrcError>,
}

impl ExactGeometry {
    /// Reads `fs`'s exact-geometry section with its schema. Reading stops at the first entity
    /// it cannot read past; what came before is kept and the error is in [`Self::error`].
    ///
    /// # Errors
    /// The structure's schema does not read.
    pub fn read(fs: &FileStructure) -> Result<Self, PrcError> {
        let section = fs.section(SectionKind::Geometry);
        if section.is_empty() {
            return Ok(Self::default());
        }
        let schema = fs.schema()?;
        let (contexts, error) = read::read_geometry(section, &schema);
        Ok(Self { contexts, error })
    }

    /// Why the section was not read to its end, if it was not.
    #[must_use]
    pub fn error(&self) -> Option<&PrcError> {
        self.error.as_ref()
    }

    /// Topological contexts read.
    #[must_use]
    pub fn context_count(&self) -> usize {
        self.contexts.len()
    }

    /// Bodies of context `context` (0-based) read.
    #[must_use]
    pub fn body_count(&self, context: usize) -> usize {
        self.contexts.get(context).map_or(0, |c| c.bodies.len())
    }

    /// Body `body` of context `context`, both as a representation item stores them (counted
    /// from 1, as real files do [Caly: the LandingGear sample]), cut into triangles in the
    /// file's coordinates (the context's scale applied), within `allowance` triangles, which is
    /// lowered by what the body takes. `None` when the context or body was not read or is not a
    /// solid or sheet body.
    #[must_use]
    pub fn body_mesh(&self, context: u32, body: u32, allowance: &mut usize) -> Option<BodyMesh> {
        let ctx = self.contexts.get(context.checked_sub(1)? as usize)?;
        let body = ctx.bodies.get(body.checked_sub(1)? as usize)?;
        match body {
            model::Body::Brep { .. } => Some(mesh::body_mesh(ctx, body, allowance)),
            model::Body::Compressed(b) => Some(compressed_mesh::body_mesh(b, ctx.scale, allowance)),
            model::Body::Other(_) => None,
        }
    }

    /// Every solid or sheet body of every context, as `(context, body)` numbered from 1.
    #[must_use]
    pub fn solid_bodies(&self) -> Vec<(u32, u32)> {
        let mut out = Vec::new();
        for (c, ctx) in self.contexts.iter().enumerate() {
            for (b, body) in ctx.bodies.iter().enumerate() {
                if matches!(body, model::Body::Brep { .. } | model::Body::Compressed(_))
                    && let (Ok(c), Ok(b)) = (u32::try_from(c + 1), u32::try_from(b + 1))
                {
                    out.push((c, b));
                }
            }
        }
        out
    }
}

#[cfg(test)]
mod tests;
