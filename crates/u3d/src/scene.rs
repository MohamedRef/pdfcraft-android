//! The file's blocks [ECMA-363 9]: header, modifier chains, nodes, shading, shaders, materials and
//! CLOD meshes, gathered into placed, coloured triangle meshes.

use std::collections::HashMap;

use crate::bits::BitReader;
use crate::clod::ClodMesh;
use crate::{MAX_TRIANGLES, U3dError};

const FILE_HEADER: u32 = 0x0044_3355;
const MODIFIER_CHAIN: u32 = 0xFFFF_FF14;
const GROUP_NODE: u32 = 0xFFFF_FF21;
const MODEL_NODE: u32 = 0xFFFF_FF22;
const LIGHT_NODE: u32 = 0xFFFF_FF23;
const VIEW_NODE: u32 = 0xFFFF_FF24;
const CLOD_DECLARATION: u32 = 0xFFFF_FF31;
const POINT_SET: u32 = 0xFFFF_FF36;
const LINE_SET: u32 = 0xFFFF_FF37;
const CLOD_BASE: u32 = 0xFFFF_FF3B;
const CLOD_PROGRESSIVE: u32 = 0xFFFF_FF3C;
const SHADING_MODIFIER: u32 = 0xFFFF_FF45;
const LIT_TEXTURE_SHADER: u32 = 0xFFFF_FF53;
const MATERIAL: u32 = 0xFFFF_FF54;

const PROFILE_NO_COMPRESSION: u32 = 4;
const PROFILE_UNITS: u32 = 8;
/// Modifier chains nest no deeper than this.
const MAX_DEPTH: u32 = 8;
/// Nodes stack no deeper than this, and one node is placed at most this many times.
const MAX_PARENT_DEPTH: usize = 64;
const MAX_INSTANCES: usize = 4096;

/// What a U3D file draws.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Scene {
    /// One mesh per placement of a model node, in world coordinates.
    pub meshes: Vec<SceneMesh>,
    /// The file's units scaling factor (metres per unit), when it gives one.
    pub units: Option<f64>,
    /// Line and point sets, which are not drawn.
    pub skipped_lines: u32,
    pub skipped_points: u32,
    /// Meshes that could not be rebuilt, by name, with the reason; the rest are still drawn.
    pub failed: Vec<(String, U3dError)>,
}

/// One model node's mesh placed in the world.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct SceneMesh {
    /// The model node and the mesh resource it shows.
    pub node: String,
    pub resource: String,
    pub positions: Vec<[f64; 3]>,
    /// Unit normals, empty when the mesh has none.
    pub normals: Vec<[f64; 3]>,
    /// Triangles as indices into `positions`, counter-clockwise from the front.
    pub triangles: Vec<[u32; 3]>,
    /// Per triangle, its corners' indices into `normals`; empty when `normals` is.
    pub triangle_normals: Vec<[u32; 3]>,
    /// Straight RGBA for the whole mesh, when every triangle shares it.
    pub colour: Option<[u8; 4]>,
    /// Per triangle colours, when they differ.
    pub triangle_colours: Option<Vec<Option<[u8; 4]>>>,
}

/// A column-major 4×4 matrix, as U3D stores transforms.
type Mat = [f64; 16];
const IDENTITY: Mat = [1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0];

#[derive(Debug, Clone, Default)]
struct Node {
    parents: Vec<(String, Mat)>,
}

#[derive(Debug, Clone)]
struct Model {
    name: String,
    resource: String,
    visible: bool,
}

#[derive(Debug, Clone, Copy, Default)]
struct Shader {
    vertex_colours: bool,
}

#[derive(Debug, Clone, Copy)]
struct Material {
    diffuse: [f32; 3],
    emissive: [f32; 3],
    opacity: f32,
}

#[derive(Default)]
struct Reader {
    no_compression: bool,
    units: Option<f64>,
    nodes: HashMap<String, Node>,
    models: Vec<Model>,
    meshes: HashMap<String, Result<ClodMesh, U3dError>>,
    /// Shader names per shading list, by the modifier chain (node or resource) they modify.
    shading: HashMap<String, Vec<String>>,
    shaders: HashMap<String, (Shader, String)>,
    materials: HashMap<String, Material>,
    skipped_lines: u32,
    skipped_points: u32,
}

/// Reads a U3D file.
///
/// # Errors
/// [`U3dError::NotU3d`] when it does not start with a U3D file header; [`U3dError::NothingToDraw`]
/// when no model node shows a mesh that could be rebuilt (the first mesh's own error when one
/// failed); [`U3dError::TooLarge`] past [`MAX_TRIANGLES`].
pub fn read(data: &[u8]) -> Result<Scene, U3dError> {
    if data.len() < 12 || u32::from_le_bytes([data[0], data[1], data[2], data[3]]) != FILE_HEADER {
        return Err(U3dError::NotU3d);
    }
    let mut reader = Reader::default();
    reader.blocks(data, None, 0)?;
    reader.scene()
}

/// Each visible model's mesh before placement, for tests.
#[cfg(test)]
pub(crate) fn local_meshes(data: &[u8]) -> Result<Vec<SceneMesh>, U3dError> {
    let mut reader = Reader::default();
    reader.blocks(data, None, 0)?;
    let mut out = Vec::new();
    for model in reader.models.iter().filter(|m| m.visible) {
        match reader.meshes.get(&model.resource) {
            Some(Ok(mesh)) => out.push(reader.local_mesh(model, mesh)),
            Some(Err(e)) => return Err(e.clone()),
            None => {}
        }
    }
    Ok(out)
}

/// One block's type and data.
fn next_block(data: &[u8], at: usize) -> Option<(u32, &[u8], usize)> {
    let word = |i: usize| data.get(i..i + 4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]));
    let kind = word(at)?;
    let size = word(at + 4)? as usize;
    let meta = word(at + 8)? as usize;
    let start = at + 12;
    let end = start.checked_add(size)?;
    let body = data.get(start..end)?;
    let next = end.checked_add((4 - size % 4) % 4)?.checked_add(meta)?.checked_add((4 - meta % 4) % 4)?;
    Some((kind, body, next))
}

impl Reader {
    fn blocks(&mut self, data: &[u8], chain: Option<&str>, depth: u32) -> Result<(), U3dError> {
        let mut at = 0;
        while at < data.len() {
            let Some((kind, body, next)) = next_block(data, at) else {
                // A cut-off last block: keep what came before it.
                break;
            };
            self.block(kind, body, chain, depth)?;
            at = next;
        }
        Ok(())
    }

    fn block(&mut self, kind: u32, body: &[u8], chain: Option<&str>, depth: u32) -> Result<(), U3dError> {
        let mut r = BitReader::new(body, self.no_compression);
        match kind {
            FILE_HEADER => self.header(&mut r)?,
            MODIFIER_CHAIN if depth < MAX_DEPTH => self.chain(body, depth)?,
            GROUP_NODE | LIGHT_NODE | VIEW_NODE => {
                self.node(&mut r)?;
            }
            MODEL_NODE => {
                let name = self.node(&mut r)?;
                let resource = r.string()?;
                let visible = r.u32()? & 3 != 0;
                self.models.push(Model { name, resource, visible });
            }
            CLOD_DECLARATION => {
                let name = r.string()?;
                r.u32()?; // chain index
                let mesh = ClodMesh::declare(&mut r).and_then(|m| if r.overrun() { Err(U3dError::Truncated) } else { Ok(m) });
                self.meshes.insert(name, mesh);
            }
            CLOD_BASE | CLOD_PROGRESSIVE => self.continuation(kind, &mut r)?,
            LINE_SET => self.skipped_lines += 1,
            POINT_SET => self.skipped_points += 1,
            SHADING_MODIFIER => self.shading_modifier(&mut r, chain)?,
            LIT_TEXTURE_SHADER => self.shader(&mut r)?,
            MATERIAL => self.material(&mut r)?,
            _ => {}
        }
        Ok(())
    }

    fn header(&mut self, r: &mut BitReader) -> Result<(), U3dError> {
        r.u32()?; // version
        let profile = r.u32()?;
        r.u32()?; // declaration size
        r.u64()?; // file size
        r.u32()?; // character encoding
        if profile & PROFILE_UNITS != 0 {
            self.units = Some(r.f64()?).filter(|u| u.is_finite() && *u > 0.0);
        }
        self.no_compression = profile & PROFILE_NO_COMPRESSION != 0;
        Ok(())
    }

    /// A modifier chain [9.5]: its header, then its blocks.
    fn chain(&mut self, body: &[u8], depth: u32) -> Result<(), U3dError> {
        let mut r = BitReader::new(body, self.no_compression);
        let name = r.string()?;
        r.u32()?; // chain type
        let attributes = r.u32()?;
        let bound_words = if attributes & 1 != 0 { 4 } else { 0 } + if attributes & 2 != 0 { 6 } else { 0 };
        for _ in 0..bound_words {
            r.f32()?;
        }
        let padding = (4 - r.byte_pos() % 4) % 4;
        for _ in 0..padding {
            r.u8()?;
        }
        r.u32()?; // modifier count
        if r.overrun() {
            return Err(U3dError::Truncated);
        }
        self.blocks(body.get(r.byte_pos()..).unwrap_or_default(), Some(&name), depth + 1)
    }

    /// A node's name and parents [9.5.1], returning the name.
    fn node(&mut self, r: &mut BitReader) -> Result<String, U3dError> {
        let name = r.string()?;
        let count = r.u32()?;
        let mut parents = Vec::new();
        for _ in 0..count {
            let parent = r.string()?;
            let mut m = [0f64; 16];
            for v in &mut m {
                *v = f64::from(r.f32()?);
            }
            if r.overrun() {
                return Err(U3dError::Truncated);
            }
            parents.push((parent, m));
        }
        self.nodes.insert(name.clone(), Node { parents });
        Ok(name)
    }

    fn continuation(&mut self, kind: u32, r: &mut BitReader) -> Result<(), U3dError> {
        let name = r.string()?;
        r.u32()?; // chain index
        let Some(Ok(mesh)) = self.meshes.get_mut(&name) else { return Ok(()) };
        let result = if kind == CLOD_BASE { mesh.base(r) } else { mesh.progressive(r) };
        if let Err(e) = result {
            self.meshes.insert(name, Err(e));
        }
        Ok(())
    }

    fn shading_modifier(&mut self, r: &mut BitReader, chain: Option<&str>) -> Result<(), U3dError> {
        let name = r.string()?;
        r.u32()?; // chain index
        r.u32()?; // shading attributes
        let lists = r.u32()?;
        let mut first = Vec::new();
        for _ in 0..lists.min(0xFFFF) {
            let shaders = r.u32()?;
            let mut names = Vec::new();
            for _ in 0..shaders.min(0xFFFF) {
                names.push(r.string()?);
                if r.overrun() {
                    return Err(U3dError::Truncated);
                }
            }
            first.push(names.into_iter().next().unwrap_or_default());
        }
        self.shading.insert(chain.map_or(name, str::to_owned), first);
        Ok(())
    }

    fn shader(&mut self, r: &mut BitReader) -> Result<(), U3dError> {
        let name = r.string()?;
        let attributes = r.u32()?;
        r.f32()?; // alpha test reference
        for _ in 0..5 {
            r.u32()?; // test and blend functions, render passes, texture and alpha channels
        }
        let material = r.string()?;
        self.shaders.insert(name, (Shader { vertex_colours: attributes & 4 != 0 }, material));
        Ok(())
    }

    fn material(&mut self, r: &mut BitReader) -> Result<(), U3dError> {
        let name = r.string()?;
        r.u32()?; // attributes
        let mut colours = [[0f32; 3]; 4];
        for c in &mut colours {
            *c = [r.f32()?, r.f32()?, r.f32()?];
        }
        r.f32()?; // reflectivity
        let opacity = r.f32()?;
        let [_ambient, diffuse, _specular, emissive] = colours;
        self.materials.insert(name, Material { diffuse, emissive, opacity });
        Ok(())
    }

    /// Every placement of `node` in the world, at most [`MAX_INSTANCES`].
    fn placements(&self, node: &str, depth: usize) -> Vec<Mat> {
        if depth > MAX_PARENT_DEPTH {
            return Vec::new();
        }
        let Some(n) = self.nodes.get(node) else { return vec![IDENTITY] };
        let mut out = Vec::new();
        for (parent, local) in &n.parents {
            if parent.is_empty() || !self.nodes.contains_key(parent) {
                out.push(*local);
            } else {
                for world in self.placements(parent, depth + 1) {
                    out.push(mul(&world, local));
                    if out.len() >= MAX_INSTANCES {
                        return out;
                    }
                }
            }
        }
        out
    }

    /// The colour the shading list `id` of a model draws in, and whether its shader takes
    /// vertex colours.
    fn shading_colour(&self, model: &Model, id: u32) -> (Option<[u8; 4]>, bool) {
        let list = self.shading.get(&model.name).or_else(|| self.shading.get(&model.resource));
        let Some(shader_name) = list.and_then(|l| l.get(id as usize)) else { return (None, false) };
        let Some((shader, material)) = self.shaders.get(shader_name) else { return (None, false) };
        let colour = self.materials.get(material).map(|m| {
            let lit = if m.diffuse.iter().all(|&c| c <= 0.0) { m.emissive } else { m.diffuse };
            let [r, g, b] = lit.map(channel);
            [r, g, b, channel(m.opacity)]
        });
        (colour, shader.vertex_colours)
    }

    fn scene(self) -> Result<Scene, U3dError> {
        let mut scene = Scene { units: self.units, skipped_lines: self.skipped_lines, skipped_points: self.skipped_points, ..Scene::default() };
        let mut triangles = 0usize;
        for model in self.models.iter().filter(|m| m.visible) {
            let mesh = match self.meshes.get(&model.resource) {
                Some(Ok(mesh)) => mesh,
                Some(Err(e)) => {
                    if !scene.failed.iter().any(|(n, _)| *n == model.resource) {
                        scene.failed.push((model.resource.clone(), e.clone()));
                    }
                    continue;
                }
                None => continue,
            };
            let local = self.local_mesh(model, mesh);
            if local.triangles.is_empty() {
                continue;
            }
            for world in self.placements(&model.name, 0) {
                triangles += local.triangles.len();
                if triangles > MAX_TRIANGLES {
                    return Err(U3dError::TooLarge);
                }
                scene.meshes.push(place(&local, &world));
            }
        }
        if scene.meshes.is_empty() {
            return Err(scene.failed.into_iter().next().map_or(U3dError::NothingToDraw, |(_, e)| e));
        }
        Ok(scene)
    }

    /// `mesh` as `model` draws it, before placement.
    fn local_mesh(&self, model: &Model, mesh: &ClodMesh) -> SceneMesh {
        let (positions, normals, diffuse) = mesh.counts();
        let pos: Vec<[f64; 3]> = mesh.positions.iter().take(positions as usize).map(|p| p.map(f64::from)).collect();
        let nor: Vec<[f64; 3]> = mesh.normals.iter().take(normals as usize).map(|n| n.map(f64::from)).collect();
        let mut out = SceneMesh { node: model.name.clone(), resource: model.resource.clone(), positions: pos, ..SceneMesh::default() };
        let mut colours = Vec::new();
        let mut shadings: HashMap<u32, (Option<[u8; 4]>, bool)> = HashMap::new();
        let faces = mesh.faces();
        let with_normals = !nor.is_empty() && faces.iter().all(|f| f.normal.is_some_and(|n| n.iter().all(|&i| i < normals)));
        for f in faces {
            if f.position.iter().any(|&i| i >= positions) {
                continue;
            }
            let (colour, vertex_colours) = *shadings.entry(f.shading).or_insert_with(|| self.shading_colour(model, f.shading));
            let colour = match f.diffuse {
                Some(c) if vertex_colours && c.iter().all(|&i| i < diffuse) => Some(average(c.map(|i| mesh.diffuse[i as usize]))),
                _ => colour,
            };
            out.triangles.push(f.position);
            if with_normals {
                out.triangle_normals.push(f.normal.unwrap_or_default());
            }
            colours.push(colour);
        }
        if with_normals {
            out.normals = nor;
        }
        match colours.first() {
            Some(first) if colours.iter().all(|c| c == first) => out.colour = *first,
            Some(_) => out.triangle_colours = Some(colours),
            None => {}
        }
        out
    }
}

fn channel(v: f32) -> u8 {
    (v.clamp(0.0, 1.0) * 255.0).round() as u8
}

/// The mean of three BGRA colours, as straight RGBA.
fn average(c: [[f32; 4]; 3]) -> [u8; 4] {
    [2, 1, 0, 3].map(|k| channel((c[0][k] + c[1][k] + c[2][k]) / 3.0))
}

/// `a * b`, both column-major.
fn mul(a: &Mat, b: &Mat) -> Mat {
    let mut out = [0.0; 16];
    for col in 0..4 {
        for row in 0..4 {
            out[col * 4 + row] = (0..4).map(|k| a[k * 4 + row] * b[col * 4 + k]).sum();
        }
    }
    out
}

/// `mesh` moved by `m`: positions by the whole matrix, normals by its cofactor matrix (the
/// inverse transpose up to scale), renormalised.
fn place(mesh: &SceneMesh, m: &Mat) -> SceneMesh {
    let point = |p: &[f64; 3]| [0, 1, 2].map(|r| m[r] * p[0] + m[4 + r] * p[1] + m[8 + r] * p[2] + m[12 + r]);
    let col = |c: usize| [m[c * 4], m[c * 4 + 1], m[c * 4 + 2]];
    let (x, y, z) = (col(0), col(1), col(2));
    let cof = [cross(y, z), cross(z, x), cross(x, y)];
    let det = x[0] * cof[0][0] + x[1] * cof[0][1] + x[2] * cof[0][2];
    let sign = if det < 0.0 { -1.0 } else { 1.0 };
    let normal = |n: &[f64; 3]| {
        let v = [0, 1, 2].map(|r| sign * (cof[0][r] * n[0] + cof[1][r] * n[1] + cof[2][r] * n[2]));
        let len = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt();
        if len > 0.0 { v.map(|c| c / len) } else { v }
    };
    // A mirroring placement turns the triangles' winding over; swap two corners to keep it.
    let flip = |t: &[u32; 3]| if det < 0.0 { [t[0], t[2], t[1]] } else { *t };
    SceneMesh {
        node: mesh.node.clone(),
        resource: mesh.resource.clone(),
        positions: mesh.positions.iter().map(point).collect(),
        normals: mesh.normals.iter().map(normal).collect(),
        triangles: mesh.triangles.iter().map(flip).collect(),
        triangle_normals: mesh.triangle_normals.iter().map(flip).collect(),
        colour: mesh.colour,
        triangle_colours: mesh.triangle_colours.clone(),
    }
}

fn cross(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}
