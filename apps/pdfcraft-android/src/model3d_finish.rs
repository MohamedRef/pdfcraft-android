//! What a 3D model's PRC materials add to their colours (#1164): the light a surface gives off
//! (emissive), its highlights (specular, shininess) and the pictures over it (textures).
//!
//! Each placed mesh's material is its placement's [`Finish`] (craft-prc); this module keeps the
//! pictures the textured ones need and builds, for the GPU, a glow-and-shine layer and one
//! textured layer per picture, each drawn over the model's own triangles at the same depth.

use std::collections::HashMap;

use craft_prc::{Finish, PrcFile, Texture};
use pdfcraft_prc_render::WorldMesh;

use super::{Model3dView, cross, default_colour, faded, sub, unit};
use crate::{MobileError, catch_panic};

/// The largest side a picture is uploaded at; bigger ones are scaled down.
const MAX_TEXTURE_SIDE: u32 = 2048;

/// Bytes per corner in [`Model3dFinishMesh`] and [`Model3dTexture`].
const FINISH_STRIDE: usize = 20;
const TEXTURED_STRIDE: usize = 24;

/// Each mesh's finish, and the stored data of every picture they name.
pub(super) struct Finishes {
    per_mesh: Vec<Finish>,
    /// Per mesh, the picture over it, when textured.
    textured: Vec<Option<Picture>>,
    pictures: HashMap<(usize, usize), Vec<u8>>,
}

/// Where a mesh's picture is kept and how to read it: a PRC [`Texture`]'s fields, or a U3D
/// texture already decoded to straight RGBA.
#[derive(Debug, Clone, Copy)]
struct Picture {
    /// The key into [`Finishes::pictures`].
    key: (usize, usize),
    /// As [`Texture::format`].
    format: u32,
    width: u32,
    height: u32,
    /// As [`Texture::wrap`].
    wrap: [i32; 2],
}

/// U3D pictures are keyed under this "file structure" (PRC ones count from 0).
const U3D_PICTURES: usize = usize::MAX;
/// [`Texture::format`] of straight RGBA bytes.
const RGBA_BYTES: u32 = 3;
/// [`Texture::wrap`] codes.
const WRAP_REPEAT: i32 = 1;
const WRAP_CLAMP: i32 = 4;

impl Finishes {
    pub(super) fn new(prc: &PrcFile, per_mesh: Vec<Finish>) -> Finishes {
        let mut pictures = HashMap::new();
        for t in per_mesh.iter().filter_map(|f| f.texture) {
            if let Some(data) = prc.file_structures.get(t.file_structure).and_then(|fs| fs.pictures.get(t.file)) {
                pictures.entry((t.file_structure, t.file)).or_insert_with(|| data.clone());
            }
        }
        let textured = per_mesh
            .iter()
            .map(|f| {
                f.texture.map(|t: Texture| Picture {
                    key: (t.file_structure, t.file),
                    format: t.format,
                    width: t.width,
                    height: t.height,
                    wrap: t.wrap,
                })
            })
            .collect();
        Finishes { per_mesh, textured, pictures }
    }

    /// U3D textures (#1183): per mesh, the index into `images` of its picture and whether it
    /// repeats along u and v. U3D materials add no glow or shine here.
    pub(super) fn of_pictures(per_mesh: Vec<Option<(usize, [bool; 2])>>, images: Vec<Option<image::RgbaImage>>) -> Finishes {
        let sizes: Vec<Option<(u32, u32)>> = images.iter().map(|i| i.as_ref().map(image::RgbaImage::dimensions)).collect();
        let pictures = images.into_iter().enumerate().filter_map(|(k, i)| Some(((U3D_PICTURES, k), i?.into_raw()))).collect();
        let textured = per_mesh
            .into_iter()
            .map(|t| {
                let (k, repeat) = t?;
                let (width, height) = sizes.get(k).copied().flatten()?;
                let wrap = repeat.map(|r| if r { WRAP_REPEAT } else { WRAP_CLAMP });
                Some(Picture { key: (U3D_PICTURES, k), format: RGBA_BYTES, width, height, wrap })
            })
            .collect();
        Finishes { per_mesh: Vec::new(), textured, pictures }
    }

    /// No material adds anything (models assembled without a tree, tests).
    #[cfg_attr(not(test), expect(dead_code, reason = "test models"))]
    pub(super) fn none() -> Finishes {
        Finishes { per_mesh: Vec::new(), textured: Vec::new(), pictures: HashMap::new() }
    }

    fn of(&self, mesh: usize) -> Finish {
        self.per_mesh.get(mesh).copied().unwrap_or_default()
    }

    fn picture(&self, mesh: usize) -> Option<Picture> {
        self.textured.get(mesh).copied().flatten()
    }
}

/// The glow-and-shine layer: per corner, the position and normal packed as in
/// [`super::Model3dPackedMesh`] (12 bytes), the specular colour as RGB bytes with
/// the shininess exponent ÷ 128 as the fourth byte, then the emissive colour as RGB bytes and
/// 255: 20 bytes. Only meshes whose material glows or shines; a faded part's colours are dimmed
/// as much, since the layer is added to what is drawn.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dFinishMesh {
    pub vertices: pdfcraft_android_ffi_bytes::Bytes,
    pub vertex_count: u32,
    /// The packed positions' box, as the packed mesh's.
    pub origin: Vec<f32>,
    pub size: Vec<f32>,
}

/// One picture and the triangles it covers: per corner, the 16 bytes of
/// [`super::Model3dPackedMesh`] (position, normal and colour), then `f32` texture
/// coordinates (2), `t` from the picture's top: 24 bytes.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dTexture {
    pub width: u32,
    pub height: u32,
    /// Straight RGBA rows from the top, `width × height × 4` bytes.
    pub rgba: pdfcraft_android_ffi_bytes::Bytes,
    /// Along u, then v: `repeat`, `clamp` or `mirror`.
    pub wrap_u: String,
    pub wrap_v: String,
    pub vertices: pdfcraft_android_ffi_bytes::Bytes,
    pub vertex_count: u32,
    /// The packed positions' box, as the packed mesh's.
    pub origin: Vec<f32>,
    pub size: Vec<f32>,
}

/// What a PRC shininess means as a Phong exponent: producers write 0-1 (scaled to 0-128, as
/// OpenGL's material shininess) or the exponent itself; at least 1.
fn exponent(shininess: f64) -> f64 {
    let e = if shininess <= 1.0 { shininess * 128.0 } else { shininess };
    if e.is_finite() { e.clamp(1.0, 128.0) } else { 1.0 }
}

fn rgb(c: Option<craft_prc::Rgba>) -> [u8; 3] {
    c.map_or([0; 3], |c| [c.r, c.g, c.b].map(|v| (v.clamp(0.0, 1.0) * 255.0).round() as u8))
}

fn wrap(code: i32) -> String {
    match code {
        4 | 2 => "clamp",
        5 => "mirror",
        _ => "repeat",
    }
    .into()
}

/// Each drawable triangle of `m`: its index, colour, corners and their normals.
fn triangles(m: &WorldMesh) -> impl Iterator<Item = (usize, [u8; 4], [[f64; 3]; 3], [[f64; 3]; 3])> + '_ {
    let mesh = &m.mesh;
    mesh.triangles.iter().enumerate().filter_map(move |(t, tri)| {
        let colour = m.triangle_colours.as_ref().and_then(|c| c.get(t).copied().flatten()).or(m.colour).unwrap_or_else(default_colour);
        if colour[3] == 0 {
            return None;
        }
        let p = [0, 1, 2].map(|k| mesh.positions.get(tri[k] as usize).copied().filter(|p| p.iter().all(|c| c.is_finite())));
        let [Some(a), Some(b), Some(c)] = p else { return None };
        let face = unit(cross(sub(b, a), sub(c, a)))?;
        let stored = mesh.triangle_normals.get(t);
        let n = [0, 1, 2].map(|k| stored.and_then(|s| mesh.normals.get(s[k] as usize).copied()).and_then(unit).unwrap_or(face));
        Some((t, colour, [a, b, c], n))
    })
}

fn floats(out: &mut Vec<u8>, v: &[f64]) {
    for c in v {
        out.extend_from_slice(&(*c as f32).to_le_bytes());
    }
}

/// A picture as straight RGBA rows from the top, scaled to powers of two no larger than
/// [`MAX_TEXTURE_SIDE`] (OpenGL ES 2 repeats only those); `None` when it can't be read.
fn decode(format: u32, (w, h): (u32, u32), data: &[u8]) -> Option<image::RgbaImage> {
    let raw = |channels: usize| -> Option<Vec<u8>> {
        let need = (w as usize).checked_mul(h as usize)?.checked_mul(channels)?;
        data.get(..need).map(|d| {
            d.chunks_exact(channels)
                .flat_map(|px| match channels {
                    3 => [px[0], px[1], px[2], 255],
                    4 => [px[0], px[1], px[2], px[3]],
                    1 => [px[0], px[0], px[0], 255],
                    _ => [px[0], px[0], px[0], px[1]],
                })
                .collect()
        })
    };
    let image = match format {
        0 | 1 => image::load_from_memory(data).ok()?.to_rgba8(),
        2..=5 => image::RgbaImage::from_raw(w, h, raw([3, 4, 1, 2][(format - 2) as usize])?)?,
        _ => return None,
    };
    let side = |v: u32| v.max(1).next_power_of_two().min(MAX_TEXTURE_SIDE);
    let (tw, th) = (side(image.width()), side(image.height()));
    Some(if (tw, th) == image.dimensions() { image } else { image::imageops::resize(&image, tw, th, image::imageops::FilterType::Triangle) })
}

#[uniffi::export]
impl Model3dView {
    /// The glow-and-shine layer (see [`Model3dFinishMesh`]); no corners when no material
    /// glows or shines.
    pub fn finish_mesh(&self) -> Result<Model3dFinishMesh, MobileError> {
        catch_panic("model_3d_finish_mesh", || {
            let mut out = Vec::new();
            let drawn = self.drawn_at();
            let grid = self.grid(drawn.iter().map(|(_, m, _)| &**m));
            for (i, m, alpha) in &drawn {
                let f = self.finishes.of(*i);
                if f.emissive.is_none() && f.specular.is_none() {
                    continue;
                }
                let dimmed = |c: [u8; 3]| c.map(|v| faded(v, *alpha));
                let spec = dimmed(rgb(f.specular));
                let shine = (exponent(f.shininess) / 128.0 * 255.0).round() as u8;
                let glow = dimmed(rgb(f.emissive));
                for (_, _, p, n) in triangles(m) {
                    for k in 0..3 {
                        grid.corner(&mut out, p[k], n[k]);
                        out.extend_from_slice(&[spec[0], spec[1], spec[2], shine, glow[0], glow[1], glow[2], 255]);
                    }
                }
            }
            let vertex_count = u32::try_from(out.len() / FINISH_STRIDE).unwrap_or(u32::MAX);
            Ok(Model3dFinishMesh { vertices: out.into(), vertex_count, origin: grid.origin(), size: grid.extent() })
        })
    }

    /// Each picture the model's materials put on it, with the triangles it covers (those with
    /// texture coordinates). A picture that can't be read is left out: its triangles keep
    /// their colour.
    pub fn textures(&self) -> Result<Vec<Model3dTexture>, MobileError> {
        catch_panic("model_3d_textures", || {
            let mut by_picture: Vec<(Picture, Vec<u8>)> = Vec::new();
            let drawn = self.drawn_at();
            let grid = self.grid(drawn.iter().map(|(_, m, _)| &**m));
            for (i, m, alpha) in &drawn {
                let Some(t) = self.finishes.picture(*i) else { continue };
                let Some(set) = m.mesh.triangle_uvs.first() else { continue };
                let at = match by_picture.iter().position(|(p, _)| p.key == t.key) {
                    Some(at) => at,
                    None => {
                        by_picture.push((t, Vec::new()));
                        by_picture.len() - 1
                    }
                };
                let Some((_, out)) = by_picture.get_mut(at) else { continue };
                for (tri, mut colour, p, n) in triangles(m) {
                    colour[3] = faded(colour[3], *alpha);
                    if colour[3] == 0 {
                        continue;
                    }
                    let Some(Some(uv)) = set.get(tri) else { continue };
                    let Some(uv) = uv.iter().map(|&k| m.mesh.uvs.get(k as usize).copied()).collect::<Option<Vec<_>>>() else { continue };
                    for k in 0..3 {
                        grid.corner(out, p[k], n[k]);
                        out.extend_from_slice(&colour);
                        // PRC's and U3D's (0, 0) is the picture's bottom left; rows are uploaded from the top
                        floats(out, &[uv[k][0], 1.0 - uv[k][1]]);
                    }
                }
            }
            let mut out = Vec::new();
            for (t, vertices) in by_picture {
                if vertices.is_empty() {
                    continue;
                }
                let Some(image) = self.finishes.pictures.get(&t.key).and_then(|data| decode(t.format, (t.width, t.height), data)) else {
                    log::warn!("model_3d_texture_unread format={} width={} height={}", t.format, t.width, t.height);
                    continue;
                };
                let (width, height) = image.dimensions();
                let vertex_count = u32::try_from(vertices.len() / TEXTURED_STRIDE).unwrap_or(u32::MAX);
                out.push(Model3dTexture {
                    width,
                    height,
                    rgba: image.into_raw().into(),
                    wrap_u: wrap(t.wrap[0]),
                    wrap_v: wrap(t.wrap[1]),
                    vertices: vertices.into(),
                    vertex_count,
                    origin: grid.origin(),
                    size: grid.extent(),
                });
            }
            Ok(out)
        })
    }
}

#[cfg(test)]
#[path = "model3d_finish_tests.rs"]
mod tests;
