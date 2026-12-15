//! Export the shown 3D model (#1181): the triangles the viewer draws now (hidden parts left
//! out, a part's opacity applied), with their colours and part names, as binary glTF (`.glb`),
//! Wavefront OBJ or binary STL, so the model can be opened in Blender, a slicer or any 3D tool.
//!
//! - glTF: one node per drawn mesh, named after its part, under a root that turns the PDF's
//!   z-up model to glTF's y-up and scales the model unit to metres. Each mesh has one
//!   primitive per colour, each colour its own material (see-through ones blend).
//! - OBJ: one object (`o`) per mesh named after its part, the colour on each vertex
//!   (`v x y z r g b`, read by Blender and MeshLab), stored normals as `vn`. Model units.
//! - STL: every triangle with its facet normal, in millimetres when the file gives its unit.

use std::collections::HashMap;
use std::fmt::Write as _;
use std::io::Write as _;

use pdfcraft_prc_render::WorldMesh;
use serde_json::{Value, json};

use super::{Model3dView, cross, default_colour, faded, sub, unit};
use crate::{MobileError, catch_panic};

/// The export formats, as the app names them.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Format {
    Glb,
    Obj,
    Stl,
}

impl Format {
    pub(super) fn parse(name: &str) -> Option<Self> {
        match name.trim().to_ascii_lowercase().as_str() {
            "glb" | "gltf" => Some(Format::Glb),
            "obj" => Some(Format::Obj),
            "stl" => Some(Format::Stl),
            _ => None,
        }
    }
}

/// One drawn mesh with what an export needs: its part name and its opacity.
pub(super) struct Shown<'a> {
    pub mesh: std::borrow::Cow<'a, WorldMesh>,
    pub alpha: f64,
    pub name: String,
}

/// One triangle ready to write: its corners' positions and (stored or face) normals, which
/// corners have a stored normal (their indices into the mesh's normals), and its colour.
struct Tri {
    corners: [u32; 3],
    at: [[f64; 3]; 3],
    stored: Option<[u32; 3]>,
    face: [f64; 3],
    colour: [u8; 4],
}

/// The triangles of `shown` that draw: finite corners, a real face, a colour not fully clear.
fn triangles(shown: &Shown<'_>) -> Vec<Tri> {
    let m: &WorldMesh = &shown.mesh;
    let mesh = &m.mesh;
    let mut out = Vec::with_capacity(mesh.triangles.len());
    for (t, tri) in mesh.triangles.iter().enumerate() {
        let mut colour = m.triangle_colours.as_ref().and_then(|c| c.get(t).copied().flatten()).or(m.colour).unwrap_or_else(default_colour);
        colour[3] = faded(colour[3], shown.alpha);
        if colour[3] == 0 {
            continue;
        }
        let Some(at) = corners(&mesh.positions, tri) else { continue };
        let Some(face) = unit(cross(sub(at[1], at[0]), sub(at[2], at[0]))) else { continue };
        let stored =
            mesh.triangle_normals.get(t).copied().filter(|s| s.iter().all(|&i| mesh.normals.get(i as usize).copied().and_then(unit).is_some()));
        out.push(Tri { corners: *tri, at, stored, face, colour });
    }
    out
}

fn corners(positions: &[[f64; 3]], tri: &[u32; 3]) -> Option<[[f64; 3]; 3]> {
    let p = |k: usize| positions.get(tri[k] as usize).copied().filter(|p| p.iter().all(|c| c.is_finite()));
    Some([p(0)?, p(1)?, p(2)?])
}

/// Write `shown` to `out` as `format`; `mm_per_unit` is the model unit when the file gives
/// one. Returns the triangles written.
pub(super) fn write(format: Format, shown: &[Shown<'_>], mm_per_unit: Option<f64>, out: &mut dyn std::io::Write) -> std::io::Result<u64> {
    match format {
        Format::Glb => glb(shown, mm_per_unit, out),
        Format::Obj => obj(shown, mm_per_unit, out),
        Format::Stl => stl(shown, mm_per_unit, out),
    }
}

fn stl(shown: &[Shown<'_>], mm_per_unit: Option<f64>, out: &mut dyn std::io::Write) -> std::io::Result<u64> {
    let scale = mm_per_unit.unwrap_or(1.0);
    let tris: Vec<Tri> = shown.iter().flat_map(triangles).collect();
    let count = u32::try_from(tris.len()).map_err(|_| std::io::Error::other("too many triangles for STL"))?;
    let mut header = [b' '; 80];
    let text = b"PdfCraft 3D export, millimetres";
    header[..text.len()].copy_from_slice(text);
    out.write_all(&header)?;
    out.write_all(&count.to_le_bytes())?;
    let mut facet = Vec::with_capacity(50);
    for t in &tris {
        facet.clear();
        for c in t.face {
            facet.extend_from_slice(&(c as f32).to_le_bytes());
        }
        for p in t.at {
            for c in p {
                facet.extend_from_slice(&((c * scale) as f32).to_le_bytes());
            }
        }
        facet.extend_from_slice(&0u16.to_le_bytes());
        out.write_all(&facet)?;
    }
    Ok(u64::from(count))
}

/// A part name as one OBJ token: no spaces or control characters.
fn obj_name(name: &str) -> String {
    let n: String = name.chars().map(|c| if c.is_whitespace() || c.is_control() { '_' } else { c }).collect();
    if n.is_empty() { "part".into() } else { n }
}

fn obj(shown: &[Shown<'_>], mm_per_unit: Option<f64>, out: &mut dyn std::io::Write) -> std::io::Result<u64> {
    let mut text = String::new();
    let _ = writeln!(text, "# PdfCraft 3D export");
    match mm_per_unit {
        Some(mm) => {
            let _ = writeln!(text, "# unit: {mm} mm");
        }
        None => {
            let _ = writeln!(text, "# unit: not given by the file");
        }
    }
    out.write_all(text.as_bytes())?;
    // OBJ indices count from 1 across the whole file
    let (mut next_v, mut next_n) = (1usize, 1usize);
    let mut written = 0u64;
    for s in shown {
        let tris = triangles(s);
        if tris.is_empty() {
            continue;
        }
        let mut text = String::new();
        let _ = writeln!(text, "o {}", obj_name(&s.name));
        // a vertex per (position, colour); a normal per stored normal or per face
        let mut vertex: HashMap<(u32, [u8; 3]), usize> = HashMap::new();
        let mut normal: HashMap<u32, usize> = HashMap::new();
        let mut faces = String::new();
        for t in &tris {
            let rgb = [t.colour[0], t.colour[1], t.colour[2]];
            let mut v = [0usize; 3];
            for k in 0..3 {
                v[k] = *vertex.entry((t.corners[k], rgb)).or_insert_with(|| {
                    let p = t.at[k];
                    let [r, g, b] = rgb.map(|c| f64::from(c) / 255.0);
                    let _ = writeln!(text, "v {} {} {} {r:.4} {g:.4} {b:.4}", p[0], p[1], p[2]);
                    let i = next_v;
                    next_v += 1;
                    i
                });
            }
            // stored normals as `vn`; a face without them is left to the reader to shade flat
            match t.stored {
                Some(stored) => {
                    let n = stored.map(|i| {
                        *normal.entry(i).or_insert_with(|| {
                            let n = s.mesh.mesh.normals.get(i as usize).copied().and_then(unit).unwrap_or(t.face);
                            let _ = writeln!(text, "vn {:.6} {:.6} {:.6}", n[0], n[1], n[2]);
                            let j = next_n;
                            next_n += 1;
                            j
                        })
                    });
                    let _ = writeln!(faces, "f {}//{} {}//{} {}//{}", v[0], n[0], v[1], n[1], v[2], n[2]);
                }
                None => {
                    let _ = writeln!(faces, "f {} {} {}", v[0], v[1], v[2]);
                }
            }
            written += 1;
        }
        out.write_all(text.as_bytes())?;
        out.write_all(faces.as_bytes())?;
    }
    Ok(written)
}

/// An sRGB byte as a linear 0..1 value, as glTF colours are.
fn linear(c: u8) -> f64 {
    let c = f64::from(c) / 255.0;
    if c <= 0.04045 { c / 12.92 } else { ((c + 0.055) / 1.055).powf(2.4) }
}

/// The binary chunk being built and the JSON lists that point into it.
#[derive(Default)]
struct Gltf {
    bin: Vec<u8>,
    views: Vec<Value>,
    accessors: Vec<Value>,
}

impl Gltf {
    /// Append `bytes` as a buffer view (`target` 34962 for vertices, 34963 for indices),
    /// 4-byte aligned; returns its index.
    fn view(&mut self, bytes: &[u8], target: u32) -> usize {
        while self.bin.len() % 4 != 0 {
            self.bin.push(0);
        }
        let offset = self.bin.len();
        self.bin.extend_from_slice(bytes);
        self.views.push(json!({"buffer": 0, "byteOffset": offset, "byteLength": bytes.len(), "target": target}));
        self.views.len() - 1
    }

    fn accessor(&mut self, value: Value) -> usize {
        self.accessors.push(value);
        self.accessors.len() - 1
    }

    /// `values` (three floats each) as a VEC3 accessor; with `bounds` it carries min and max
    /// (required for positions).
    fn vec3(&mut self, values: &[[f32; 3]], bounds: bool) -> usize {
        let bytes: Vec<u8> = values.iter().flatten().flat_map(|c| c.to_le_bytes()).collect();
        let view = self.view(&bytes, 34962);
        let mut a = json!({"bufferView": view, "componentType": 5126, "count": values.len(), "type": "VEC3"});
        if bounds {
            let mut lo = [f32::INFINITY; 3];
            let mut hi = [f32::NEG_INFINITY; 3];
            for v in values {
                for k in 0..3 {
                    lo[k] = lo[k].min(v[k]);
                    hi[k] = hi[k].max(v[k]);
                }
            }
            a["min"] = json!(lo);
            a["max"] = json!(hi);
        }
        self.accessor(a)
    }

    fn indices(&mut self, values: &[u32]) -> usize {
        let bytes: Vec<u8> = values.iter().flat_map(|c| c.to_le_bytes()).collect();
        let view = self.view(&bytes, 34963);
        self.accessor(json!({"bufferView": view, "componentType": 5125, "count": values.len(), "type": "SCALAR"}))
    }
}

fn glb(shown: &[Shown<'_>], mm_per_unit: Option<f64>, out: &mut dyn std::io::Write) -> std::io::Result<u64> {
    let mut g = Gltf::default();
    let mut materials: Vec<[u8; 4]> = Vec::new();
    let mut material_of: HashMap<[u8; 4], usize> = HashMap::new();
    let mut meshes = Vec::new();
    let mut nodes = Vec::new();
    let mut written = 0u64;
    for s in shown {
        let tris = triangles(s);
        if tris.is_empty() {
            continue;
        }
        // one primitive per colour, in the order colours first appear
        let mut by_colour: Vec<([u8; 4], Vec<&Tri>)> = Vec::new();
        let mut slot: HashMap<[u8; 4], usize> = HashMap::new();
        for t in &tris {
            let i = *slot.entry(t.colour).or_insert_with(|| {
                by_colour.push((t.colour, Vec::new()));
                by_colour.len() - 1
            });
            by_colour[i].1.push(t);
        }
        let mut primitives = Vec::new();
        for (colour, tris) in by_colour {
            // a vertex per (position, stored normal); a corner without one gets its face's
            // normal and a vertex of its own. With no stored normals at all, the vertices are
            // shared and the normals left out: glTF viewers then shade each face flat.
            let flat = tris.iter().all(|t| t.stored.is_none());
            let mut vertex: HashMap<(u32, u32), u32> = HashMap::new();
            let (mut positions, mut normals, mut indices) = (Vec::new(), Vec::new(), Vec::with_capacity(tris.len() * 3));
            for t in tris {
                for k in 0..3 {
                    let n = t.stored.map(|s| s[k]);
                    let mut add = || {
                        let normal = n.and_then(|i| s.mesh.mesh.normals.get(i as usize).copied()).and_then(unit).unwrap_or(t.face);
                        positions.push(t.at[k].map(|c| c as f32));
                        normals.push(normal.map(|c| c as f32));
                        u32::try_from(positions.len() - 1).unwrap_or(u32::MAX)
                    };
                    let i = match n {
                        Some(n) => *vertex.entry((t.corners[k], n)).or_insert_with(add),
                        None if flat => *vertex.entry((t.corners[k], u32::MAX)).or_insert_with(add),
                        None => add(),
                    };
                    indices.push(i);
                }
                written += 1;
            }
            let pos = g.vec3(&positions, true);
            let mut attributes = json!({"POSITION": pos});
            if !flat {
                attributes["NORMAL"] = json!(g.vec3(&normals, false));
            }
            let idx = g.indices(&indices);
            let material = *material_of.entry(colour).or_insert_with(|| {
                materials.push(colour);
                materials.len() - 1
            });
            primitives.push(json!({"attributes": attributes, "indices": idx, "material": material}));
        }
        meshes.push(json!({"name": s.name, "primitives": primitives}));
        nodes.push(json!({"name": s.name, "mesh": meshes.len() - 1}));
    }
    let materials: Vec<Value> = materials
        .iter()
        .map(|c| {
            let [r, g, b] = [c[0], c[1], c[2]].map(linear);
            let mut m = json!({
                "name": format!("#{:02x}{:02x}{:02x}{:02x}", c[0], c[1], c[2], c[3]),
                "pbrMetallicRoughness": {"baseColorFactor": [r, g, b, f64::from(c[3]) / 255.0], "metallicFactor": 0.0, "roughnessFactor": 0.7},
                "doubleSided": true,
            });
            if c[3] < 255 {
                m["alphaMode"] = json!("BLEND");
            }
            m
        })
        .collect();
    // the root: model units to metres, z up turned to y up (-90° about x)
    let scale = mm_per_unit.unwrap_or(1.0) / 1000.0;
    let h = std::f64::consts::FRAC_1_SQRT_2;
    let mut root = json!({"name": "PdfCraft 3D model", "rotation": [-h, 0.0, 0.0, h], "scale": [scale, scale, scale]});
    if !nodes.is_empty() {
        root["children"] = json!((0..nodes.len()).collect::<Vec<_>>());
    }
    let root_index = nodes.len();
    nodes.push(root);
    while g.bin.len() % 4 != 0 {
        g.bin.push(0);
    }
    let mut doc = json!({
        "asset": {"version": "2.0", "generator": "PdfCraft"},
        "scene": 0,
        "scenes": [{"nodes": [root_index]}],
        "nodes": nodes,
    });
    // the schema allows no empty lists
    for (key, list) in [("meshes", meshes), ("materials", materials), ("accessors", g.accessors), ("bufferViews", g.views)] {
        if !list.is_empty() {
            doc[key] = Value::Array(list);
        }
    }
    if !g.bin.is_empty() {
        doc["buffers"] = json!([{"byteLength": g.bin.len()}]);
    }
    let mut json = serde_json::to_vec(&doc).map_err(std::io::Error::other)?;
    while json.len() % 4 != 0 {
        json.push(b' ');
    }
    let bin_chunk = if g.bin.is_empty() { 0 } else { 8 + g.bin.len() };
    let too_large = || std::io::Error::other("the model is too large for one glTF file");
    let total = u32::try_from(12 + 8 + json.len() + bin_chunk).map_err(|_| too_large())?;
    out.write_all(b"glTF")?;
    out.write_all(&2u32.to_le_bytes())?;
    out.write_all(&total.to_le_bytes())?;
    out.write_all(&u32::try_from(json.len()).map_err(|_| too_large())?.to_le_bytes())?;
    out.write_all(b"JSON")?;
    out.write_all(&json)?;
    if !g.bin.is_empty() {
        out.write_all(&u32::try_from(g.bin.len()).map_err(|_| too_large())?.to_le_bytes())?;
        out.write_all(b"BIN\0")?;
        out.write_all(&g.bin)?;
    }
    Ok(written)
}

impl Model3dView {
    /// The drawn meshes with their part names: the deepest named part that holds each one's
    /// placement, else `part N` (N its placement, from 1).
    pub(super) fn shown_for_export(&self) -> Vec<Shown<'_>> {
        let mut name_of: Vec<Option<&str>> = vec![None; self.placements];
        // parents come before children, so the last name set is the deepest
        for node in &self.tree {
            if let Some(name) = node.name.as_deref().filter(|n| !n.trim().is_empty()) {
                for &p in &node.placements {
                    if let Some(x) = name_of.get_mut(p) {
                        *x = Some(name);
                    }
                }
            }
        }
        let (on, alpha) = self.parts().per_placement(&self.tree, self.placements);
        // as `drawn`: the shown parts, moved where a U3D animation has them now
        self.meshes
            .iter()
            .enumerate()
            .zip(&self.placement_of)
            .filter(|(_, p)| on.get(**p).copied().unwrap_or(true))
            .map(|((i, m), &p)| Shown {
                mesh: self.u3d.as_ref().map_or(std::borrow::Cow::Borrowed(m), |u| u.mesh_now(i, m)),
                alpha: alpha.get(p).copied().unwrap_or(1.0),
                name: name_of.get(p).copied().flatten().map_or_else(|| format!("part {}", p + 1), str::to_owned),
            })
            .collect()
    }
}

#[uniffi::export]
impl Model3dView {
    /// Write the parts shown now to the file at `path` as `glb`, `obj` or `stl` (#1181), and
    /// return how many triangles it holds. The app then copies the file where the person chose.
    pub fn export_to(&self, format: String, path: String) -> Result<u64, MobileError> {
        catch_panic("model_3d_export", || {
            let f = Format::parse(&format).ok_or_else(|| MobileError::Command(format!("Unknown 3D export format: {format}")))?;
            let shown = self.shown_for_export();
            let file = std::fs::File::create(&path).map_err(|e| MobileError::Command(format!("The 3D model could not be written: {e}")))?;
            let mut out = std::io::BufWriter::new(file);
            let n = write(f, &shown, self.extras.mm_per_unit(), &mut out)
                .and_then(|n| out.flush().map(|()| n))
                .map_err(|e| MobileError::Command(format!("The 3D model could not be written: {e}")))?;
            log::info!("model_3d_exported format={format} triangles={n}");
            Ok(n)
        })
    }
}
