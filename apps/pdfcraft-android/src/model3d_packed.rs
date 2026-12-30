//! Very large 3D models on phones (#1182). The 28-byte corners of [`super::Model3dMesh`] cost
//! 32 MB of GPU memory for the 413k triangles of a building, and CAD assemblies carry millions.
//! [`Model3dView::packed_mesh`] packs a corner into 16 bytes, keeps at most the triangle budget
//! the app gives from the device's memory (the largest triangles, which carry the shape), and
//! orders the opaque triangles largest first so the app can draw any first part of them as a
//! coarser model while turning when full frames are slow.

use pdfcraft_prc_render::WorldMesh;

use super::{Model3dView, cross, default_colour, faded, sub, unit};
use crate::{MobileError, catch_panic};

/// Bytes per corner in [`Model3dPackedMesh`].
pub(super) const PACKED_STRIDE: usize = 16;

/// The model's triangles for the GPU, packed: per corner 16 bytes, the position as three
/// little-endian `u16` (0..65535 across `origin` .. `origin + size`, so position =
/// `origin + q / 65535 × size`) and two bytes of padding, the normal as three `i8` (÷127) and
/// one of padding, then the colour as four bytes (straight RGBA).
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dPackedMesh {
    pub vertices: pdfcraft_android_ffi_bytes::Bytes,
    pub vertex_count: u32,
    /// The first `opaque_vertex_count` corners are opaque triangles, largest first, so any
    /// first part of them (a multiple of 3) is a coarser model; the rest are see-through.
    pub opaque_vertex_count: u32,
    pub origin: Vec<f32>,
    pub size: Vec<f32>,
    /// Triangles drawn now but left out because the model is over the budget.
    pub dropped_triangles: u64,
}

/// One drawable triangle, found in a first pass: which mesh and triangle, its area and
/// whether it is opaque.
#[derive(Clone, Copy)]
struct Pick {
    area: f32,
    mesh: u32,
    tri: u32,
    opaque: bool,
}

fn colour_of(m: &WorldMesh, t: usize, alpha: f64) -> [u8; 4] {
    let mut c = m.triangle_colours.as_ref().and_then(|c| c.get(t).copied().flatten()).or(m.colour).unwrap_or_else(default_colour);
    c[3] = faded(c[3], alpha);
    c
}

fn corners(m: &WorldMesh, t: usize) -> Option<[[f64; 3]; 3]> {
    let tri = m.mesh.triangles.get(t)?;
    let p = |k: usize| m.mesh.positions.get(tri[k] as usize).copied().filter(|p| p.iter().all(|c| c.is_finite()));
    Some([p(0)?, p(1)?, p(2)?])
}

/// The grid packed positions sit on: 65,536 steps a side over the box of what is drawn. Layers
/// drawn over the same triangles use the same grid, or their depth would differ from the
/// triangles' by up to half a step and patches of them would be hidden (#1330).
#[derive(Clone, Copy)]
pub(super) struct Grid {
    min: [f64; 3],
    size: [f64; 3],
}

impl Grid {
    pub(super) fn new(min: [f64; 3], max: [f64; 3]) -> Grid {
        let size = [0, 1, 2].map(|k| {
            let s = max[k] - min[k];
            if s.is_finite() && s > 0.0 { s } else { 1.0 }
        });
        Grid { min, size }
    }

    /// The first 12 bytes of a corner: `p` as three `u16` and two bytes of padding, then the
    /// normal as three `i8` and one of padding.
    pub(super) fn corner(&self, out: &mut Vec<u8>, p: [f64; 3], n: [f64; 3]) {
        for k in 0..3 {
            let q = (((p[k] - self.min[k]) / self.size[k]).clamp(0.0, 1.0) * 65535.0).round() as u16;
            out.extend_from_slice(&q.to_le_bytes());
        }
        out.extend_from_slice(&[0, 0]);
        out.extend(n.map(|c| (c.clamp(-1.0, 1.0) * 127.0).round() as i8 as u8));
        out.push(0);
    }

    pub(super) fn origin(&self) -> Vec<f32> {
        self.min.iter().map(|x| *x as f32).collect()
    }

    pub(super) fn extent(&self) -> Vec<f32> {
        self.size.iter().map(|x| *x as f32).collect()
    }
}

/// Pack `meshes` within `max_triangles` (0: no limit) on `grid`.
pub(super) fn pack(meshes: &[(&WorldMesh, f64)], max_triangles: u64, grid: Grid) -> Model3dPackedMesh {
    let mut picks = Vec::new();
    for (i, &(m, alpha)) in meshes.iter().enumerate() {
        for t in 0..m.mesh.triangles.len() {
            let c = colour_of(m, t, alpha);
            if c[3] == 0 {
                continue;
            }
            let Some(at) = corners(m, t) else { continue };
            let n = cross(sub(at[1], at[0]), sub(at[2], at[0]));
            let area = (n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).sqrt();
            if !(area.is_finite() && area > 0.0) {
                continue;
            }
            picks.push(Pick { area: area as f32, mesh: i as u32, tri: t as u32, opaque: c[3] == 255 });
        }
    }
    let largest_first = |a: &Pick, b: &Pick| b.area.total_cmp(&a.area);
    let mut dropped = 0u64;
    let budget = usize::try_from(max_triangles).unwrap_or(usize::MAX);
    if budget > 0 && picks.len() > budget {
        picks.select_nth_unstable_by(budget - 1, largest_first);
        dropped = (picks.len() - budget) as u64;
        picks.truncate(budget);
    }
    // opaque ones first, largest first; see-through ones keep their order
    let (mut opaque, mut clear): (Vec<Pick>, Vec<Pick>) = picks.into_iter().partition(|p| p.opaque);
    opaque.sort_by(largest_first);
    clear.sort_by_key(|p| (p.mesh, p.tri));
    let mut out = Vec::with_capacity((opaque.len() + clear.len()) * 3 * PACKED_STRIDE);
    for p in opaque.iter().chain(&clear) {
        let (m, alpha) = meshes[p.mesh as usize];
        let t = p.tri as usize;
        let Some(at) = corners(m, t) else { continue };
        let face = unit(cross(sub(at[1], at[0]), sub(at[2], at[0]))).unwrap_or([0.0, 0.0, 1.0]);
        let colour = colour_of(m, t, alpha);
        let stored = m.mesh.triangle_normals.get(t);
        for (k, point) in at.iter().enumerate() {
            let n = stored.and_then(|s| m.mesh.normals.get(s[k] as usize).copied()).and_then(unit).unwrap_or(face);
            grid.corner(&mut out, *point, n);
            out.extend_from_slice(&colour);
        }
    }
    Model3dPackedMesh {
        vertex_count: u32::try_from(out.len() / PACKED_STRIDE).unwrap_or(u32::MAX),
        opaque_vertex_count: u32::try_from(opaque.len() * 3).unwrap_or(u32::MAX),
        vertices: out.into(),
        origin: grid.origin(),
        size: grid.extent(),
        dropped_triangles: dropped,
    }
}

impl Model3dView {
    /// The grid over the box of what is drawn now (`drawn`): a U3D motion can move parts past the
    /// opening box.
    pub(super) fn grid<'a>(&self, drawn: impl Iterator<Item = &'a WorldMesh>) -> Grid {
        let (mut min, mut max) = (self.bounds.min, self.bounds.max);
        if self.u3d.is_some() {
            for p in drawn.flat_map(|m| &m.mesh.positions).filter(|p| p.iter().all(|c| c.is_finite())) {
                for k in 0..3 {
                    min[k] = min[k].min(p[k]);
                    max[k] = max[k].max(p[k]);
                }
            }
        }
        Grid::new(min, max)
    }
}

#[uniffi::export]
impl Model3dView {
    /// The drawn triangles packed for the GPU (see [`Model3dPackedMesh`]), at most
    /// `max_triangles` of them (0: all); the app gives a budget from the device's memory.
    pub fn packed_mesh(&self, max_triangles: u64) -> Result<Model3dPackedMesh, MobileError> {
        catch_panic("model_3d_packed_mesh", || {
            let drawn = self.drawn();
            let refs: Vec<(&WorldMesh, f64)> = drawn.iter().map(|(m, a)| (&**m, *a)).collect();
            let mesh = pack(&refs, max_triangles, self.grid(refs.iter().map(|(m, _)| *m)));
            if mesh.dropped_triangles > 0 {
                log::info!("model_3d_over_budget budget={max_triangles} dropped={}", mesh.dropped_triangles);
            }
            Ok(mesh)
        })
    }
}
