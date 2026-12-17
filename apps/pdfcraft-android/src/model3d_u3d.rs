//! U3D models (#1166, #1183): `pdfcraft-u3d` reads the scene, and its placed meshes become the
//! same [`WorldMesh`]es a PRC model assembles to, so the viewer draws and turns both alike.
//!
//! What only U3D carries rides along in [`U3dExtras`]: the line sets and point sets, drawn as
//! GL lines and points ([`Model3dView::wires`]), and the key-frame motions that move nodes,
//! played by [`Model3dView::set_animation_time`].

use std::borrow::Cow;
use std::sync::{Mutex, PoisonError};

use craft_prc::TriangleMesh;
use pdfcraft_prc_render::{Bounds, WorldMesh};
use pdfcraft_u3d::{Animation, ImageFormat, Scene, SceneMesh, SceneWire, Texture, channels};

use super::finish::Finishes;
use super::{Assembled, Model3dView, PartNode, default_colour};
use crate::{MobileError, catch_panic};

/// What a U3D scene adds to its triangles.
pub(super) struct U3dExtras {
    /// Per mesh of the view (same order), how it moves; `None` for still ones.
    animations: Vec<Option<Animation>>,
    wires: Vec<SceneWire>,
    /// Seconds into the animation shown now.
    seconds: Mutex<f64>,
    /// Seconds until every motion has played once; 0 when nothing moves.
    duration: f64,
}

/// The meshes of a U3D file in world coordinates, each with the node it places, the pictures
/// over them, and what the scene adds to them.
pub(super) fn read(data: &[u8]) -> Result<(Vec<(String, WorldMesh)>, Finishes, U3dExtras), pdfcraft_u3d::U3dError> {
    let mut scene: Scene = pdfcraft_u3d::read(data)?;
    let meshes = std::mem::take(&mut scene.meshes);
    let textured = meshes
        .iter()
        .map(|m| {
            let t = m.texture.as_ref().filter(|_| !m.triangle_tex.is_empty())?;
            Some((scene.textures.iter().position(|x| x.name == t.name)?, [t.repeat_u, t.repeat_v]))
        })
        .collect();
    let finishes = Finishes::of_pictures(textured, scene.textures.iter().map(picture).collect());
    let animations: Vec<Option<Animation>> = meshes.iter().map(|m| m.animation.clone()).collect();
    let named = meshes.into_iter().map(|m| (m.node.clone(), world_mesh(m))).collect();
    let duration =
        animations.iter().flatten().chain(scene.wires.iter().filter_map(|w| w.animation.as_ref())).map(Animation::duration).fold(0.0, f64::max);
    Ok((named, finishes, U3dExtras { animations, wires: scene.wires, seconds: Mutex::new(0.0), duration }))
}

/// The parts list of a U3D model: one part per node, holding each placement of it.
pub(super) fn parts(named: Vec<(String, WorldMesh)>) -> Assembled {
    let mut tree: Vec<PartNode> = Vec::new();
    let mut meshes = Vec::with_capacity(named.len());
    for (i, (node, mesh)) in named.into_iter().enumerate() {
        match tree.iter_mut().find(|p| p.name.as_deref() == Some(node.as_str())) {
            Some(part) => part.placements.push(i),
            None => tree.push(PartNode { name: Some(node), uid: None, structure: None, occurrence_uid: None, parent: None, depth: 0, placements: vec![i] }),
        }
        meshes.push(mesh);
    }
    Assembled { geometry_incomplete: false, placement_of: (0..meshes.len()).collect(), placements: meshes.len(), finishes: Vec::new(), meshes, tree, wires: Vec::new() }
}

fn world_mesh(m: SceneMesh) -> WorldMesh {
    let mut mesh = TriangleMesh::default();
    mesh.faces = vec![0..m.triangles.len()];
    mesh.positions = m.positions;
    mesh.triangles = m.triangles;
    mesh.normals = m.normals;
    mesh.triangle_normals = m.triangle_normals;
    if let Some(t) = m.texture.as_ref().filter(|_| m.triangle_tex.len() == mesh.triangles.len()) {
        // the shader's coordinate transform applies to (u, v, 0, 1)
        let a = &t.transform;
        mesh.uvs = m.tex_coords.iter().map(|&[u, v]| [a[0] * u + a[4] * v + a[12], a[1] * u + a[5] * v + a[13]]).collect();
        mesh.triangle_uvs = vec![m.triangle_tex.into_iter().map(Some).collect()];
    }
    WorldMesh { mesh, colour: m.colour, triangle_colours: m.triangle_colours }
}

/// A texture as one straight RGBA picture, its images' channels laid together; `None` when
/// none of its images can be read (external files, TIFF).
fn picture(t: &Texture) -> Option<image::RgbaImage> {
    let mut out: Option<image::RgbaImage> = None;
    for i in &t.images {
        if i.data.is_empty() || !matches!(i.format, ImageFormat::Jpeg24 | ImageFormat::Png | ImageFormat::Jpeg8) {
            continue;
        }
        let Ok(decoded) = image::load_from_memory(&i.data) else {
            log::warn!("model_3d_u3d_texture_unread name={} bytes={}", t.name, i.data.len());
            continue;
        };
        let has_alpha = decoded.color().has_alpha();
        let mut img = decoded.to_rgba8();
        let base = out.get_or_insert_with(|| image::RgbaImage::from_pixel(img.width(), img.height(), image::Rgba([255; 4])));
        if img.dimensions() != base.dimensions() {
            img = image::imageops::resize(&img, base.width(), base.height(), image::imageops::FilterType::Triangle);
        }
        // no channel flags: the image is the whole picture
        let flags = if i.channels == 0 { channels::RED | channels::GREEN | channels::BLUE | channels::ALPHA } else { i.channels };
        for (to, from) in base.pixels_mut().zip(img.pixels()) {
            let [r, _, _, a] = from.0;
            if flags & channels::LUMINANCE != 0 {
                to.0[..3].copy_from_slice(&[r; 3]);
            }
            for (k, flag) in [channels::RED, channels::GREEN, channels::BLUE].into_iter().enumerate() {
                if flags & flag != 0 {
                    to.0[k] = from.0[k];
                }
            }
            if flags & channels::ALPHA != 0 {
                // a separate alpha image is usually grey
                to.0[3] = if has_alpha {
                    a
                } else if flags == channels::ALPHA {
                    r
                } else {
                    255
                };
            }
        }
    }
    out
}

/// `p` moved by the column-major `m`.
fn moved(m: &[f64; 16], p: [f64; 3]) -> [f64; 3] {
    [0, 1, 2].map(|r| m[r] * p[0] + m[4 + r] * p[1] + m[8 + r] * p[2] + m[12 + r])
}

/// `mesh` where its animation puts it `seconds` in: positions by the motion's transform,
/// normals by its turn (renormalised).
pub(super) fn posed(mesh: &WorldMesh, animation: &Animation, seconds: f64) -> WorldMesh {
    let m = animation.delta_at(seconds);
    let mut out = mesh.clone();
    out.mesh.positions = mesh.mesh.positions.iter().map(|p| moved(&m, *p)).collect();
    out.mesh.normals = mesh
        .mesh
        .normals
        .iter()
        .map(|n| {
            let v = [0, 1, 2].map(|r| m[r] * n[0] + m[4 + r] * n[1] + m[8 + r] * n[2]);
            let len = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt();
            if len > 0.0 { v.map(|c| c / len) } else { *n }
        })
        .collect();
    out
}

/// The box holding both, when either is there.
pub(super) fn union(a: Option<Bounds>, b: Option<Bounds>) -> Option<Bounds> {
    match (a, b) {
        (Some(a), Some(b)) => Some(Bounds { min: [0, 1, 2].map(|i| a.min[i].min(b.min[i])), max: [0, 1, 2].map(|i| a.max[i].max(b.max[i])) }),
        (a, b) => a.or(b),
    }
}

impl U3dExtras {
    /// The lines and points as flat triangles (each end repeated), only to size the view.
    pub(super) fn frame(&self) -> Vec<WorldMesh> {
        self.wires
            .iter()
            .map(|w| {
                let mut mesh = TriangleMesh::default();
                mesh.positions.clone_from(&w.positions);
                mesh.triangles = w.segments.iter().map(|s| [s[0], s[1], s[1]]).collect();
                mesh.faces = vec![0..mesh.triangles.len()];
                WorldMesh { mesh, colour: None, triangle_colours: None }
            })
            .collect()
    }

    fn seconds(&self) -> f64 {
        *self.seconds.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// Mesh `i` as shown now: itself, or moved by its animation.
    pub(super) fn mesh_now<'a>(&self, i: usize, mesh: &'a WorldMesh) -> Cow<'a, WorldMesh> {
        let seconds = self.seconds();
        match self.animations.get(i).and_then(Option::as_ref) {
            Some(a) if seconds != 0.0 => Cow::Owned(posed(mesh, a, seconds)),
            _ => Cow::Borrowed(mesh),
        }
    }

    /// The lines then the points, as GPU corners laid out as [`super::Model3dMesh`] (normal 0).
    fn wire_corners(&self) -> (Vec<u8>, u32, u32) {
        let seconds = self.seconds();
        let mut out = Vec::new();
        let mut counts = [0u32; 2];
        for (pass, points) in [false, true].into_iter().enumerate() {
            for w in self.wires.iter().filter(|w| w.points == points) {
                let delta = w.animation.as_ref().filter(|_| seconds != 0.0).map(|a| a.delta_at(seconds));
                for (s, seg) in w.segments.iter().enumerate() {
                    let colour = w.segment_colours.as_ref().and_then(|c| c.get(s).copied().flatten()).or(w.colour).unwrap_or_else(default_colour);
                    let ends: &[u32] = if points { &seg[..1] } else { &seg[..] };
                    let corners: Option<Vec<[f64; 3]>> = ends.iter().map(|&i| w.positions.get(i as usize).copied()).collect();
                    let Some(corners) = corners else { continue };
                    for p in corners {
                        let p = delta.as_ref().map_or(p, |m| moved(m, p));
                        for c in p.iter().chain([0.0; 3].iter()) {
                            out.extend_from_slice(&(*c as f32).to_le_bytes());
                        }
                        out.extend_from_slice(&colour);
                        counts[pass] = counts[pass].saturating_add(1);
                    }
                }
            }
        }
        (out, counts[0], counts[1])
    }
}

/// A U3D model's line sets and point sets for the GPU: per corner the [`super::Model3dMesh`]
/// layout (position, a zero normal, colour), the `line_vertex_count` corners of the lines (two
/// each) first, then the `point_vertex_count` points. Drawn unlit.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dWires {
    pub vertices: pdfcraft_android_ffi_bytes::Bytes,
    pub line_vertex_count: u32,
    pub point_vertex_count: u32,
}

#[uniffi::export]
impl Model3dView {
    /// The model's lines and points (U3D line and point sets, and PRC wires of the shown parts,
    /// #1176), where they are now. Empty for a model without them.
    pub fn wires(&self) -> Result<Model3dWires, MobileError> {
        catch_panic("model_3d_wires", || {
            let (mut bytes, mut lines, points) = self.u3d.as_ref().map(U3dExtras::wire_corners).unwrap_or_default();
            if !self.wires.is_empty() {
                // PRC wires go with the lines, before the points
                let (on, alpha) = self.parts().per_placement(&self.tree, self.placements);
                let prc = super::wire_corners(&self.wires, &on, &alpha);
                let at = (lines as usize).saturating_mul(28).min(bytes.len());
                lines = lines.saturating_add(u32::try_from(prc.len() / 28).unwrap_or(u32::MAX));
                bytes.splice(at..at, prc);
            }
            Ok(Model3dWires { vertices: bytes.into(), line_vertex_count: lines, point_vertex_count: points })
        })
    }

    /// Seconds one run of the model's animation lasts; 0 when nothing in it moves.
    pub fn animation_seconds(&self) -> f64 {
        self.u3d.as_ref().map_or(0.0, |u| u.duration)
    }

    /// Show the model `seconds` into its animation (looping motions wrap, others hold their
    /// end); [`Model3dView::mesh`], [`Model3dView::wires`] and [`Model3dView::render`] then
    /// draw it there. 0 is where the model opened. False when nothing moves.
    pub fn set_animation_time(&self, seconds: f64) -> bool {
        let Some(u) = self.u3d.as_ref().filter(|u| u.duration > 0.0) else { return false };
        *u.seconds.lock().unwrap_or_else(PoisonError::into_inner) = if seconds.is_finite() { seconds.max(0.0) } else { 0.0 };
        true
    }
}
