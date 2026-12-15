//! CLOD mesh generators [ECMA-363 9.6.1]: the declaration, the base mesh and the progressive
//! resolution updates that split one vertex at a time.
//!
//! The progressive decoder mirrors the reference implementation (`CIFXAuthorCLODDecoder_P`,
//! `CIFXAuthorMesh::SetResolution`, `CIFXSetAdjacencyX`, `CIFXSetX`): which context codes a value
//! depends on the mesh rebuilt so far, so the rebuild must match it step for step, down to the
//! order of its sets (largest member first).

use crate::U3dError;
use crate::bits::{BitReader, static_context};

/// The most faces, positions or other attributes one mesh may declare.
pub(crate) const MAX_ELEMENTS: u32 = 1 << 24;

mod ctx {
    pub const BASE_SHADING_ID: u32 = 1;
    pub const NUM_NEW_FACES: u32 = 1;
    pub const ORIENTATION_TYPE: u32 = 2;
    pub const THIRD_INDEX_TYPE: u32 = 3;
    pub const LOCAL_3RD_POSITION: u32 = 4;
    pub const STAY_MOVE: u32 = 15;
    pub const POSITION_DIFF_SIGNS: u32 = 20;
    pub const POSITION_DIFF_MAG: [u32; 3] = [21, 22, 23];
    pub const TEX_COORD_SPLIT_TYPE: u32 = 29;
    pub const TEX_COORD_DIFF_MAG: [u32; 4] = [33, 34, 35, 36];
    pub const TEX_COORD_DUP_TYPE: u32 = 39;
    pub const NUM_LOCAL_NORMALS: u32 = 40;
    pub const NORMAL_DIFF_SIGNS: u32 = 41;
    pub const NORMAL_DIFF_MAG: [u32; 3] = [42, 43, 44];
    pub const NORMAL_LOCAL_INDEX: u32 = 45;
    pub const VERT_COLOR_SPLIT_TYPE: u32 = 55;
    pub const VERT_COLOR_DUP_TYPE: u32 = 56;
    pub const VERTEX_COLOR_DIFF_MAG: [u32; 4] = [60, 61, 62, 63];
    pub const SHADING_ID: u32 = 65;
    pub const NEW_DIFFUSE_COLORS_COUNT: u32 = 99;
    pub const DIFFUSE_COLOR_SIGN: u32 = 100;
    pub const NEW_SPECULAR_COLORS_COUNT: u32 = 101;
    pub const SPECULAR_COLOR_SIGN: u32 = 102;
    pub const TEX_COORD_SIGN: u32 = 103;
    /// Keep/change, change type, then the new, local and global index contexts, for diffuse
    /// colours, specular colours and texture coordinates.
    pub const DIFFUSE_CHANGE: u32 = 104;
    pub const SPECULAR_CHANGE: u32 = 109;
    pub const TEX_COORD_CHANGE: u32 = 114;
    pub const VERT_COLOR_SPLIT_INDEX_LOCAL: u32 = 119;
    pub const VERT_COLOR_SPLIT_INDEX_GLOBAL: u32 = 120;
    pub const TEX_COORD_SPLIT_INDEX_LOCAL: u32 = 121;
    pub const TEX_COORD_SPLIT_INDEX_GLOBAL: u32 = 122;
    pub const NEW_TEX_COORDS_COUNT: u32 = 123;
}

const ORIENTATION_LEFT: u8 = 1;
const ORIENTATION_RIGHT: u8 = 2;
const THIRD_INDEX_LOCAL: u8 = 1;
const PREDICT_NO_GUESS: u32 = 0;
const PREDICT_MOVE: u32 = 1;
const PREDICT_STAY: u32 = 2;
const PREDICT_MOVE2: u32 = 3;
const PREDICT_STAY2: u32 = 4;
const MOVE: u8 = 1;
const UPDATE_CHANGE: u8 = 1;
const UPDATE_NEW: u8 = 1;
const UPDATE_LOCAL: u8 = 2;
const SPLIT_DUP: u8 = 1;
const UPDATE_DUP: u8 = 2;
const THIRD_DUP: u8 = 4;
/// Texture layers a face can carry.
const MAX_LAYERS: usize = 8;

/// What one shading (a face's "material" in the mesh) carries per corner.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub(crate) struct Shading {
    pub diffuse: bool,
    pub specular: bool,
    pub layers: u32,
}

/// Element counts of a mesh description.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
struct Desc {
    faces: u32,
    positions: u32,
    normals: u32,
    diffuse: u32,
    specular: u32,
    tex_coords: u32,
}

/// The kinds of face corner a resolution update changes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Attr {
    Position,
    Normal,
    Diffuse,
    Specular,
    Tex(usize),
}

#[derive(Debug, Clone, Copy)]
struct FaceUpdate {
    attr: Attr,
    face: u32,
    corner: usize,
    incr: u32,
    decr: u32,
}

/// What raising the resolution past one position adds and changes.
#[derive(Debug, Clone, Default)]
struct VertexUpdate {
    new_faces: u32,
    new_normals: u32,
    new_diffuse: u32,
    new_specular: u32,
    new_tex_coords: u32,
    face_updates: Vec<FaceUpdate>,
}

/// A set kept as the reference keeps it: members sorted, largest first.
#[derive(Debug, Clone, Default)]
struct DescSet(Vec<u32>);

impl DescSet {
    fn find(&self, v: u32) -> Result<usize, usize> {
        self.0.binary_search_by(|m| v.cmp(m))
    }
    fn add(&mut self, v: u32) {
        if let Err(i) = self.find(v) {
            self.0.insert(i, v);
        }
    }
    fn remove(&mut self, v: u32) {
        if let Ok(i) = self.find(v) {
            self.0.remove(i);
        }
    }
    fn contains(&self, v: u32) -> bool {
        self.find(v).is_ok()
    }
    fn get(&self, i: u32) -> Result<u32, U3dError> {
        self.0.get(i as usize).copied().ok_or(U3dError::Malformed("local index past its set"))
    }
    fn len(&self) -> usize {
        self.0.len()
    }
    fn iter(&self) -> impl Iterator<Item = u32> + '_ {
        self.0.iter().copied()
    }
}

/// Face lists grown as they are written, never past the declared face count.
#[derive(Debug, Clone, Default)]
struct Corners(Vec<[u32; 3]>);

impl Corners {
    fn get(&self, face: u32) -> [u32; 3] {
        self.0.get(face as usize).copied().unwrap_or_default()
    }
    fn set(&mut self, face: u32, corners: [u32; 3], max: u32) -> Result<(), U3dError> {
        if face >= max {
            return Err(U3dError::Malformed("face past the declared count"));
        }
        let i = face as usize;
        if i >= self.0.len() {
            self.0.resize(i + 1, [0; 3]);
        }
        self.0[i] = corners;
        Ok(())
    }
    fn set_corner(&mut self, face: u32, corner: usize, value: u32) {
        if let Some(f) = self.0.get_mut(face as usize) {
            f[corner] = value;
        }
    }
}

fn put<T: Copy + Default>(v: &mut Vec<T>, i: u32, value: T, max: u32) -> Result<(), U3dError> {
    if i >= max {
        return Err(U3dError::Malformed("element past the declared count"));
    }
    let i = i as usize;
    if i >= v.len() {
        v.resize(i + 1, T::default());
    }
    v[i] = value;
    Ok(())
}

fn at<T: Copy + Default>(v: &[T], i: u32) -> T {
    v.get(i as usize).copied().unwrap_or_default()
}

/// One CLOD mesh as it is rebuilt.
#[derive(Debug, Clone, Default)]
pub(crate) struct ClodMesh {
    max: Desc,
    cur: Desc,
    pub(crate) exclude_normals: bool,
    pub(crate) shadings: Vec<Shading>,
    pub(crate) positions: Vec<[f32; 3]>,
    pub(crate) normals: Vec<[f32; 3]>,
    /// Diffuse vertex colours, blue first (BGRA).
    pub(crate) diffuse: Vec<[f32; 4]>,
    specular: Vec<[f32; 4]>,
    pub(crate) tex_coords: Vec<[f32; 4]>,
    pos_faces: Corners,
    normal_faces: Corners,
    diffuse_faces: Corners,
    specular_faces: Corners,
    tex_faces: Vec<Corners>,
    face_shading: Vec<u32>,
    updates: Vec<VertexUpdate>,
    min_res: u32,
    max_res: u32,
    /// Per position, the faces that use it.
    adjacency: Vec<DescSet>,
    inv_quant: Quant,
    /// The colour and texture indices the last new face used (repeated by "dup" flags).
    prev: PrevCorners,
}

#[derive(Debug, Clone, Copy, Default)]
struct Quant {
    position: f32,
    normal: f32,
    tex_coord: f32,
    diffuse: f32,
    specular: f32,
}

#[derive(Debug, Clone, Copy, Default)]
struct PrevCorners {
    diffuse: [u32; 3],
    specular: [u32; 3],
    tex: [u32; 3],
}

/// A triangle of the finished mesh: position, normal and diffuse-colour corners and its shading.
#[derive(Debug, Clone, Copy)]
pub(crate) struct Face {
    pub position: [u32; 3],
    pub normal: Option<[u32; 3]>,
    pub diffuse: Option<[u32; 3]>,
    /// Texture coordinates of the first layer.
    pub tex: Option<[u32; 3]>,
    pub shading: u32,
}

impl ClodMesh {
    /// The mesh declaration [9.6.1.1], after its name and chain index.
    pub(crate) fn declare(r: &mut BitReader) -> Result<Self, U3dError> {
        let mut m = ClodMesh { exclude_normals: r.u32()? & 1 != 0, ..ClodMesh::default() };
        m.max = Desc { faces: r.u32()?, positions: r.u32()?, normals: r.u32()?, diffuse: r.u32()?, specular: r.u32()?, tex_coords: r.u32()? };
        let shadings = r.u32()?;
        let d = m.max;
        if [d.faces, d.positions, d.normals, d.diffuse, d.specular, d.tex_coords, shadings].iter().any(|&n| n > MAX_ELEMENTS) {
            return Err(U3dError::TooLarge);
        }
        if shadings == 0 || shadings > 0xFFFF {
            return Err(U3dError::Malformed("mesh shading count"));
        }
        for _ in 0..shadings {
            let attributes = r.u32()?;
            let layers = r.u32()?;
            if layers as usize > MAX_LAYERS {
                return Err(U3dError::Malformed("texture layer count"));
            }
            for _ in 0..layers {
                r.u32()?; // texture coordinate dimension
            }
            r.u32()?; // original shading id
            m.shadings.push(Shading { diffuse: attributes & 1 != 0, specular: attributes & 2 != 0, layers });
        }
        let min_res = r.u32()?;
        let final_max = r.u32()?;
        // The reference keeps at most the declared positions as the final resolution.
        m.max_res = final_max.min(m.max.positions);
        m.min_res = if min_res < 3 { 0 } else { min_res.min(m.max_res) };
        for _ in 0..3 {
            r.u32()?; // position, normal and texture quality factors
        }
        m.inv_quant = Quant { position: r.f32()?, normal: r.f32()?, tex_coord: r.f32()?, diffuse: r.f32()?, specular: r.f32()? };
        for _ in 0..3 {
            r.f32()?; // normal crease, update and tolerance parameters
        }
        skip_skeleton(r)?;
        m.adjacency = vec![DescSet::default(); m.max_res as usize + 1];
        m.tex_faces = vec![Corners::default(); MAX_LAYERS];
        Ok(m)
    }

    fn shading(&self, id: u32) -> Result<Shading, U3dError> {
        self.shadings.get(id as usize).copied().ok_or(U3dError::Malformed("face shading id"))
    }

    fn faces_of(&self, position: u32) -> Result<&DescSet, U3dError> {
        self.adjacency.get(position as usize).ok_or(U3dError::Malformed("position past the resolution"))
    }

    fn adj_add(&mut self, position: u32, face: u32) -> Result<(), U3dError> {
        self.adjacency.get_mut(position as usize).ok_or(U3dError::Malformed("position past the resolution"))?.add(face);
        Ok(())
    }

    fn adj_remove(&mut self, position: u32, face: u32) {
        if let Some(s) = self.adjacency.get_mut(position as usize) {
            s.remove(face);
        }
    }

    /// The base mesh [9.6.1.2], after its name and chain index.
    pub(crate) fn base(&mut self, r: &mut BitReader) -> Result<(), U3dError> {
        let d = Desc { faces: r.u32()?, positions: r.u32()?, normals: r.u32()?, diffuse: r.u32()?, specular: r.u32()?, tex_coords: r.u32()? };
        let m = self.max;
        if d.faces > m.faces
            || d.positions > m.positions
            || d.normals > m.normals
            || d.diffuse > m.diffuse
            || d.specular > m.specular
            || d.tex_coords > m.tex_coords
        {
            return Err(U3dError::Malformed("base mesh larger than declared"));
        }
        self.cur = d;
        for i in 0..d.positions {
            let p = [r.f32()?, r.f32()?, r.f32()?];
            put(&mut self.positions, i, p, m.positions)?;
        }
        for i in 0..d.normals {
            let n = [r.f32()?, r.f32()?, r.f32()?];
            put(&mut self.normals, i, n, m.normals)?;
        }
        // Colours are kept blue first, as the reference keeps them: the base mesh stores them red
        // first, but progressive updates code their differences blue first.
        for i in 0..d.diffuse {
            let [red, g, b, a] = [r.f32()?, r.f32()?, r.f32()?, r.f32()?];
            put(&mut self.diffuse, i, [b, g, red, a], m.diffuse)?;
        }
        for i in 0..d.specular {
            let [red, g, b, a] = [r.f32()?, r.f32()?, r.f32()?, r.f32()?];
            put(&mut self.specular, i, [b, g, red, a], m.specular)?;
        }
        for i in 0..d.tex_coords {
            let t = [r.f32()?, r.f32()?, r.f32()?, r.f32()?];
            put(&mut self.tex_coords, i, t, m.tex_coords)?;
        }
        for face in 0..d.faces {
            self.base_face(r, face, d)?;
            if r.overrun() {
                return Err(U3dError::Truncated);
            }
        }
        for face in 0..d.faces {
            for p in self.pos_faces.get(face) {
                self.adj_add(p, face)?;
            }
        }
        Ok(())
    }

    fn base_face(&mut self, r: &mut BitReader, face: u32, d: Desc) -> Result<(), U3dError> {
        let id = r.cu32(ctx::BASE_SHADING_ID)?;
        let s = self.shading(id)?;
        put(&mut self.face_shading, face, id, self.max.faces)?;
        let layers = s.layers as usize;
        let mut pos = [0; 3];
        let mut nor = [0; 3];
        let mut dif = [0; 3];
        let mut spe = [0; 3];
        let mut tex = [[0; 3]; MAX_LAYERS];
        for c in 0..3 {
            pos[c] = r.cu32(static_context(d.positions))?;
            if !self.exclude_normals {
                nor[c] = r.cu32(static_context(d.normals))?;
            }
            if s.diffuse {
                dif[c] = r.cu32(static_context(d.diffuse))?;
            }
            if s.specular {
                spe[c] = r.cu32(static_context(d.specular))?;
            }
            for t in tex.iter_mut().take(layers) {
                t[c] = r.cu32(static_context(d.tex_coords))?;
            }
        }
        let max = self.max.faces;
        if pos.iter().any(|&p| p >= d.positions) {
            return Err(U3dError::Malformed("base face position index"));
        }
        self.pos_faces.set(face, pos, max)?;
        if !self.exclude_normals {
            self.normal_faces.set(face, nor, max)?;
        }
        if s.diffuse {
            self.diffuse_faces.set(face, dif, max)?;
        }
        if s.specular {
            self.specular_faces.set(face, spe, max)?;
        }
        for (l, t) in tex.iter().enumerate().take(layers) {
            self.tex_faces[l].set(face, *t, max)?;
        }
        Ok(())
    }

    /// Moves the mesh to resolution `r` (clamped to the current minimum and maximum), applying or
    /// undoing resolution updates.
    fn set_resolution(&mut self, r: u32) -> u32 {
        let r = r.max(self.min_res).min(self.max_res);
        while r > self.cur.positions {
            let i = self.cur.positions as usize;
            self.cur.positions += 1;
            let Some(u) = self.updates.get(i) else { continue };
            self.cur.faces += u.new_faces;
            self.cur.normals += u.new_normals;
            self.cur.diffuse += u.new_diffuse;
            self.cur.specular += u.new_specular;
            self.cur.tex_coords += u.new_tex_coords;
            let ups = u.face_updates.clone();
            for f in ups.iter().rev() {
                self.apply(f, f.incr);
            }
        }
        while r < self.cur.positions {
            self.cur.positions -= 1;
            let i = self.cur.positions as usize;
            let Some(u) = self.updates.get(i) else { continue };
            self.cur.faces -= u.new_faces;
            self.cur.normals -= u.new_normals;
            self.cur.diffuse -= u.new_diffuse;
            self.cur.specular -= u.new_specular;
            self.cur.tex_coords -= u.new_tex_coords;
            let ups = u.face_updates.clone();
            for f in ups.iter().rev() {
                self.apply(f, f.decr);
            }
        }
        r
    }

    fn apply(&mut self, f: &FaceUpdate, value: u32) {
        let faces = match f.attr {
            Attr::Position => &mut self.pos_faces,
            Attr::Normal => &mut self.normal_faces,
            Attr::Diffuse => &mut self.diffuse_faces,
            Attr::Specular => &mut self.specular_faces,
            Attr::Tex(l) => &mut self.tex_faces[l],
        };
        faces.set_corner(f.face, f.corner, value);
    }

    fn set_update(&mut self, i: u32, u: VertexUpdate) {
        let i = i as usize;
        if i >= self.updates.len() {
            self.updates.resize_with(i + 1, VertexUpdate::default);
        }
        self.updates[i] = u;
    }

    /// A progressive mesh continuation [9.6.1.3], after its name and chain index.
    pub(crate) fn progressive(&mut self, r: &mut BitReader) -> Result<(), U3dError> {
        let start = r.u32()?;
        let end = r.u32()?;
        self.set_resolution(self.min_res);
        let mut current = self.set_resolution(start);
        if current != start || end > self.max.positions || end < start {
            return Err(U3dError::Malformed("resolution range"));
        }
        for i in start..end {
            if current != i {
                return Err(U3dError::Malformed("resolution out of step"));
            }
            self.resolution_update(r, i)?;
            if r.overrun() {
                return Err(U3dError::Truncated);
            }
            current = self.set_resolution(i + 1);
        }
        Ok(())
    }

    /// The colours or texture coordinates a split adds: predicted as the mean of those the split
    /// position's corners already use, plus a quantised difference.
    fn new_attributes(&mut self, r: &mut BitReader, split: u32, kind: Attr, count: u32) -> Result<(), U3dError> {
        if count == 0 {
            return Ok(());
        }
        let set = self.corner_set(split, kind)?;
        let (values, base, max, sign_ctx, mag, quant) = match kind {
            Attr::Diffuse => {
                (&self.diffuse, self.cur.diffuse, self.max.diffuse, ctx::DIFFUSE_COLOR_SIGN, ctx::VERTEX_COLOR_DIFF_MAG, self.inv_quant.diffuse)
            }
            Attr::Specular => {
                (&self.specular, self.cur.specular, self.max.specular, ctx::SPECULAR_COLOR_SIGN, ctx::VERTEX_COLOR_DIFF_MAG, self.inv_quant.specular)
            }
            _ => (&self.tex_coords, self.cur.tex_coords, self.max.tex_coords, ctx::TEX_COORD_SIGN, ctx::TEX_COORD_DIFF_MAG, self.inv_quant.tex_coord),
        };
        let mut predicted = [0f32; 4];
        for i in set.iter() {
            let v = at(values, i);
            for k in 0..4 {
                predicted[k] += v[k];
            }
        }
        if set.len() > 0 {
            for p in &mut predicted {
                *p /= set.len() as f32;
            }
        }
        for j in 0..count {
            let signs = r.cu8(sign_ctx)?;
            let mut v = predicted;
            for k in 0..4 {
                let d = quant * r.cu32(mag[k])? as f32;
                v[k] += if signs & (1 << k) != 0 { -d } else { d };
            }
            let values = match kind {
                Attr::Diffuse => &mut self.diffuse,
                Attr::Specular => &mut self.specular,
                _ => &mut self.tex_coords,
            };
            put(values, base + j, v, max)?;
        }
        Ok(())
    }

    /// The colour or texture indices the faces at `position` use there (largest first).
    fn corner_set(&self, position: u32, kind: Attr) -> Result<DescSet, U3dError> {
        let mut out = DescSet::default();
        for face in self.faces_of(position)?.iter() {
            let s = self.shading(at(&self.face_shading, face))?;
            let faces = match kind {
                Attr::Diffuse if s.diffuse => &self.diffuse_faces,
                Attr::Specular if s.specular => &self.specular_faces,
                Attr::Tex(l) if (l as u32) < s.layers => &self.tex_faces[l],
                _ => continue,
            };
            let p = self.pos_faces.get(face);
            if let Some(c) = p.iter().position(|&v| v == position) {
                out.add(faces.get(face)[c]);
            }
        }
        Ok(out)
    }

    /// The positions the faces in `faces` use.
    fn positions_of(&self, faces: &DescSet) -> DescSet {
        let mut out = DescSet::default();
        for f in faces.iter() {
            for p in self.pos_faces.get(f) {
                out.add(p);
            }
        }
        out
    }

    /// One resolution update [9.6.1.3.4]: the split of position `split` into a new position
    /// `current` (the resolution before it).
    fn resolution_update(&mut self, r: &mut BitReader, current: u32) -> Result<(), U3dError> {
        let split = r.cu32(static_context(current))?;
        if split >= current.max(1) {
            return Err(U3dError::Malformed("split position"));
        }
        let split_faces = self.faces_of(split)?.clone();
        let mut positions = self.positions_of(&split_faces);
        positions.remove(split);

        let mut update = VertexUpdate { new_diffuse: u32::from(r.cu16(ctx::NEW_DIFFUSE_COLORS_COUNT)?), ..VertexUpdate::default() };
        self.new_attributes(r, split, Attr::Diffuse, update.new_diffuse)?;
        update.new_specular = u32::from(r.cu16(ctx::NEW_SPECULAR_COLORS_COUNT)?);
        self.new_attributes(r, split, Attr::Specular, update.new_specular)?;
        update.new_tex_coords = u32::from(r.cu16(ctx::NEW_TEX_COORDS_COUNT)?);
        self.new_attributes(r, split, Attr::Tex(0), update.new_tex_coords)?;

        update.new_faces = r.cu32(ctx::NUM_NEW_FACES)?;
        let first_new = self.cur.faces;
        if u64::from(first_new) + u64::from(update.new_faces) > u64::from(self.max.faces) {
            return Err(U3dError::Malformed("more faces than declared"));
        }
        let (left, right) = self.new_faces(r, split, current, first_new, update.new_faces, &mut positions)?;
        let moved = self.stay_or_move(r, split, &split_faces, &left, &right)?;
        update.face_updates = self.moved_face_updates(r, split, current, &moved)?;
        for j in 0..update.new_faces {
            self.new_face_corners(r, split, current, first_new + j)?;
        }
        for f in moved.iter() {
            self.adj_remove(split, f);
            self.adj_add(current, f)?;
        }
        for j in 0..update.new_faces {
            for p in self.pos_faces.get(first_new + j) {
                self.adj_add(p, first_new + j)?;
            }
        }
        let new_face_set = self.faces_of(current)?.clone();
        let new_positions = self.positions_of(&new_face_set);

        let predicted = if current > 0 { at(&self.positions, split) } else { [0.0; 3] };
        let signs = r.cu8(ctx::POSITION_DIFF_SIGNS)?;
        let mut p = predicted;
        for (k, (v, mag)) in p.iter_mut().zip(ctx::POSITION_DIFF_MAG).enumerate() {
            let d = self.inv_quant.position * r.cu32(mag)? as f32;
            *v += if signs & (1 << k) != 0 { -d } else { d };
        }
        put(&mut self.positions, current, p, self.max.positions)?;
        self.max_res = current + 1;
        self.set_update(current, update.clone());
        if !self.exclude_normals {
            self.new_normals(r, current, &new_positions, &mut update)?;
        }
        self.set_update(current, update);
        Ok(())
    }

    /// The faces a split adds, each between the split position, the new one and a third; returns
    /// the third positions of the left- and right-oriented faces.
    fn new_faces(
        &mut self,
        r: &mut BitReader,
        split: u32,
        current: u32,
        first: u32,
        count: u32,
        positions: &mut DescSet,
    ) -> Result<(DescSet, DescSet), U3dError> {
        let mut left = DescSet::default();
        let mut right = DescSet::default();
        for j in 0..count {
            let shading = r.cu32(ctx::SHADING_ID)?;
            self.shading(shading)?;
            put(&mut self.face_shading, first + j, shading, self.max.faces)?;
            let orientation = r.cu8(ctx::ORIENTATION_TYPE)?;
            let third_type = r.cu8(ctx::THIRD_INDEX_TYPE)?;
            let third = if third_type == THIRD_INDEX_LOCAL {
                positions.get(r.cu32(ctx::LOCAL_3RD_POSITION)?)?
            } else {
                let t = r.cu32(static_context(current))?;
                positions.add(t);
                t
            };
            if third >= current {
                return Err(U3dError::Malformed("third position"));
            }
            let corners = match orientation {
                ORIENTATION_LEFT => {
                    left.add(third);
                    [split, current, third]
                }
                ORIENTATION_RIGHT => {
                    right.add(third);
                    [current, split, third]
                }
                _ => return Err(U3dError::Malformed("face orientation")),
            };
            self.pos_faces.set(first + j, corners, self.max.faces)?;
        }
        Ok((left, right))
    }

    /// Which of the split position's faces move to the new position [9.6.1.3.4.10].
    fn stay_or_move(&mut self, r: &mut BitReader, split: u32, split_faces: &DescSet, left: &DescSet, right: &DescSet) -> Result<DescSet, U3dError> {
        let mut moved = DescSet::default();
        let mut move_positions = DescSet::default();
        let mut stay_positions = DescSet::default();
        for face in split_faces.iter() {
            let f = self.pos_faces.get(face);
            let mut prediction = PREDICT_NO_GUESS;
            if let Some(c) = f.iter().position(|&p| p == split) {
                let next = f[(c + 1) % 3];
                let prev = f[(c + 2) % 3];
                prediction = if right.contains(next) {
                    PREDICT_MOVE
                } else if right.contains(prev) || left.contains(next) {
                    PREDICT_STAY
                } else if left.contains(prev) {
                    PREDICT_MOVE
                } else {
                    PREDICT_NO_GUESS
                };
            }
            if prediction == PREDICT_NO_GUESS && f.iter().any(|&p| move_positions.contains(p)) {
                prediction = PREDICT_MOVE2;
            }
            if prediction == PREDICT_NO_GUESS && f.iter().any(|&p| stay_positions.contains(p)) {
                prediction = PREDICT_STAY2;
            }
            let target = if r.cu8(ctx::STAY_MOVE + prediction)? == MOVE {
                moved.add(face);
                &mut move_positions
            } else {
                &mut stay_positions
            };
            for p in f {
                target.add(p);
            }
            target.remove(split);
        }
        Ok(moved)
    }

    /// The corner changes of the faces that move: their split corner becomes the new position,
    /// and each colour or texture corner is kept or changed.
    fn moved_face_updates(&self, r: &mut BitReader, split: u32, current: u32, moved: &DescSet) -> Result<Vec<FaceUpdate>, U3dError> {
        let mut out = Vec::new();
        for face in moved.iter() {
            let f = self.pos_faces.get(face);
            let corner = f.iter().position(|&p| p == split).ok_or(U3dError::Malformed("moved face without the split"))?;
            out.push(FaceUpdate { attr: Attr::Position, face, corner, incr: current, decr: split });
            let s = self.shading(at(&self.face_shading, face))?;
            let mut kinds = Vec::with_capacity(2 + s.layers as usize);
            if s.diffuse {
                kinds.push((Attr::Diffuse, ctx::DIFFUSE_CHANGE));
            }
            if s.specular {
                kinds.push((Attr::Specular, ctx::SPECULAR_CHANGE));
            }
            kinds.extend((0..s.layers as usize).map(|l| (Attr::Tex(l), ctx::TEX_COORD_CHANGE)));
            for (attr, base) in kinds {
                out.extend(self.keep_or_change(r, split, face, corner, attr, base)?);
            }
        }
        Ok(out)
    }

    /// Whether a moved face keeps its colour or texture corner `attr`, read in the contexts from
    /// `base` on; the change when it does not.
    fn keep_or_change(&self, r: &mut BitReader, split: u32, face: u32, corner: usize, attr: Attr, base: u32) -> Result<Option<FaceUpdate>, U3dError> {
        if r.cu8(base)? != UPDATE_CHANGE {
            return Ok(None);
        }
        let kind = r.cu8(base + 1)?;
        let index = match kind {
            UPDATE_NEW => r.cu32(base + 2)?,
            UPDATE_LOCAL => r.cu32(base + 3)?,
            _ => r.cu32(base + 4)?,
        };
        let (count, faces) = match attr {
            Attr::Diffuse => (self.cur.diffuse, &self.diffuse_faces),
            Attr::Specular => (self.cur.specular, &self.specular_faces),
            Attr::Tex(l) => (self.cur.tex_coords, &self.tex_faces[l]),
            _ => return Ok(None),
        };
        let decr = faces.get(face)[corner];
        let incr = match kind {
            UPDATE_NEW => index.saturating_add(count),
            UPDATE_LOCAL => self.corner_set(split, attr)?.get(index)?,
            _ => index,
        };
        Ok(Some(FaceUpdate { attr, face, corner, incr, decr }))
    }

    /// The colour and texture corners of a new face.
    fn new_face_corners(&mut self, r: &mut BitReader, split: u32, current: u32, face: u32) -> Result<(), U3dError> {
        let f = self.pos_faces.get(face);
        let new_c = f.iter().position(|&p| p == current).ok_or(U3dError::Malformed("new face"))?;
        let split_c = f.iter().position(|&p| p == split).ok_or(U3dError::Malformed("new face"))?;
        let third_c = 3 - new_c - split_c;
        let third = f[third_c];
        let s = self.shading(at(&self.face_shading, face))?;
        let mut kinds = Vec::with_capacity(2 + s.layers as usize);
        if s.diffuse {
            kinds.push(Attr::Diffuse);
        }
        if s.specular {
            kinds.push(Attr::Specular);
        }
        kinds.extend((0..s.layers as usize).map(Attr::Tex));
        for kind in kinds {
            let (dup_ctx, type_ctx, local_ctx, global_ctx) = match kind {
                Attr::Tex(_) => {
                    (ctx::TEX_COORD_DUP_TYPE, ctx::TEX_COORD_SPLIT_TYPE, ctx::TEX_COORD_SPLIT_INDEX_LOCAL, ctx::TEX_COORD_SPLIT_INDEX_GLOBAL)
                }
                _ => (ctx::VERT_COLOR_DUP_TYPE, ctx::VERT_COLOR_SPLIT_TYPE, ctx::VERT_COLOR_SPLIT_INDEX_LOCAL, ctx::VERT_COLOR_SPLIT_INDEX_GLOBAL),
            };
            let prev = match kind {
                Attr::Diffuse => self.prev.diffuse,
                Attr::Specular => self.prev.specular,
                _ => self.prev.tex,
            };
            let dup = r.cu8(dup_ctx)?;
            let split_set = self.corner_set(split, kind)?;
            let read = |r: &mut BitReader, set: &DescSet| -> Result<u32, U3dError> {
                if r.cu8(type_ctx)? == UPDATE_LOCAL { set.get(r.cu32(local_ctx)?) } else { r.cu32(global_ctx) }
            };
            let split_v = if dup & SPLIT_DUP == 0 { read(r, &split_set)? } else { prev[0] };
            let update_v = if dup & UPDATE_DUP == 0 { read(r, &split_set)? } else { prev[1] };
            let third_set = self.corner_set(third, kind)?;
            let third_v = if dup & THIRD_DUP == 0 { read(r, &third_set)? } else { prev[2] };
            let mut c = [0; 3];
            c[split_c] = split_v;
            c[new_c] = update_v;
            c[third_c] = third_v;
            let max = self.max.faces;
            match kind {
                Attr::Diffuse => {
                    self.diffuse_faces.set(face, c, max)?;
                    self.prev.diffuse = [split_v, update_v, third_v];
                }
                Attr::Specular => {
                    self.specular_faces.set(face, c, max)?;
                    self.prev.specular = [split_v, update_v, third_v];
                }
                Attr::Tex(l) => {
                    self.tex_faces[l].set(face, c, max)?;
                    self.prev.tex = [split_v, update_v, third_v];
                }
                Attr::Position | Attr::Normal => {}
            }
        }
        Ok(())
    }

    /// The unit normal of a face, or `None` for a degenerate one.
    fn face_normal(&self, face: u32) -> Option<[f32; 3]> {
        const EPS: f32 = 1e-7;
        let [a, b, c] = self.pos_faces.get(face).map(|i| at(&self.positions, i));
        let d1 = sub(b, a);
        let d2 = sub(c, a);
        if d1.iter().all(|v| v.abs() < EPS) || d2.iter().all(|v| v.abs() < EPS) {
            return None;
        }
        let n = cross(normalize(d1), normalize(d2));
        if n.iter().all(|v| v.abs() < EPS) { None } else { Some(normalize(n)) }
    }

    /// The normals of the positions around a split [9.6.1.3.4.13]: read at the raised resolution,
    /// as quaternion differences from normals predicted from the faces.
    fn new_normals(&mut self, r: &mut BitReader, current: u32, new_positions: &DescSet, update: &mut VertexUpdate) -> Result<(), U3dError> {
        let valid_faces = self.cur.faces;
        let old_normals = self.cur.normals;
        self.set_resolution(current + 1);
        let mut new_normals: Vec<[f32; 3]> = Vec::new();
        let mut normal_updates = Vec::new();
        for position in new_positions.iter() {
            let faces = self.faces_of(position)?.clone();
            let count = r.cu32(ctx::NUM_LOCAL_NORMALS)?;
            if count as usize > faces.len().max(1) * 4 + 16 {
                return Err(U3dError::Malformed("local normal count"));
            }
            let predicted = self.predict_normals(&faces, count as usize);
            let mut local = Vec::with_capacity(count as usize);
            for pred in predicted.iter().take(count as usize) {
                let signs = r.cu8(ctx::NORMAL_DIFF_SIGNS)?;
                local.push(self.read_normal(r, signs, *pred)?);
            }
            for face in faces.iter() {
                let best = r.cu32(ctx::NORMAL_LOCAL_INDEX)?;
                let index = old_normals + new_normals.len() as u32 + best;
                let Some(corner) = self.pos_faces.get(face).iter().position(|&p| p == position) else { continue };
                if face >= valid_faces {
                    let mut c = self.normal_faces.get(face);
                    c[corner] = index;
                    self.normal_faces.set(face, c, self.max.faces)?;
                } else {
                    let decr = self.normal_faces.get(face)[corner];
                    normal_updates.push(FaceUpdate { attr: Attr::Normal, face, corner, incr: index, decr });
                }
            }
            new_normals.extend(local);
        }
        for (k, n) in new_normals.iter().enumerate() {
            // The reference grows the normals past the declared count (`CIFXAuthorMesh::SetNormal`):
            // a progressive mesh re-sends the normals around each split.
            put(&mut self.normals, old_normals + k as u32, *n, MAX_ELEMENTS)?;
        }
        update.new_normals = new_normals.len() as u32;
        update.face_updates.extend(normal_updates);
        self.set_resolution(current);
        Ok(())
    }

    fn read_normal(&self, r: &mut BitReader, signs: u8, predicted: [f32; 3]) -> Result<[f32; 3], U3dError> {
        let q = self.inv_quant.normal;
        let mut d = [0f32; 3];
        for (k, (v, mag)) in d.iter_mut().zip(ctx::NORMAL_DIFF_MAG).enumerate() {
            let m = q * r.cu32(mag)? as f32;
            *v = if signs & (2 << k) != 0 { -m } else { m };
        }
        let t = (d[0] * d[0] + d[1] * d[1] + d[2] * d[2]).min(1.0);
        let w = if signs & 1 != 0 { -(1.0 - t).sqrt() } else { (1.0 - t).sqrt() };
        let p = [0.0, predicted[0], predicted[1], predicted[2]];
        let q = quat_mul(p, [w, d[0], d[1], d[2]]);
        Ok([q[1], q[2], q[3]])
    }

    /// `count` normals predicted from the faces around a position: the first face's, then
    /// repeatedly the face normal farthest from those chosen, each then averaged with the faces
    /// closest to it.
    fn predict_normals(&self, faces: &DescSet, count: usize) -> Vec<[f32; 3]> {
        let face_normals: Vec<[f32; 3]> = faces.iter().filter_map(|f| self.face_normal(f)).collect();
        let mut predicted: Vec<[f32; 3]> = Vec::with_capacity(count.max(1));
        if let Some(&first) = face_normals.first() {
            predicted.push(first);
        }
        while predicted.len() < count {
            let mut farthest = 1.0f32;
            let mut index = 0;
            for (k, n) in face_normals.iter().enumerate() {
                let nearest = predicted.iter().map(|p| dot(*n, *p)).fold(-2.0f32, f32::max);
                if nearest < farthest {
                    farthest = nearest;
                    index = k;
                }
            }
            predicted.push(face_normals.get(index).copied().unwrap_or_default());
        }
        let mut contributions = vec![0u32; predicted.len()];
        for n in &face_normals {
            let mut best = 0;
            let mut nearest = -2.0f32;
            for (l, p) in predicted.iter().enumerate() {
                let d = dot(*n, *p);
                if d > nearest {
                    nearest = d;
                    best = l;
                }
            }
            if best < predicted.len() {
                let w = 1.0 / (contributions[best] + 1) as f32;
                let q = slerp(w, [0.0, predicted[best][0], predicted[best][1], predicted[best][2]], [0.0, n[0], n[1], n[2]]);
                predicted[best] = [q[1], q[2], q[3]];
                contributions[best] += 1;
            }
        }
        predicted
    }

    /// The triangles of the mesh at the resolution reached.
    pub(crate) fn faces(&self) -> Vec<Face> {
        (0..self.cur.faces)
            .map(|f| {
                let shading = at(&self.face_shading, f);
                let s = self.shadings.get(shading as usize).copied().unwrap_or_default();
                Face {
                    position: self.pos_faces.get(f),
                    normal: (!self.exclude_normals && self.cur.normals > 0).then(|| self.normal_faces.get(f)),
                    diffuse: s.diffuse.then(|| self.diffuse_faces.get(f)),
                    tex: (s.layers > 0 && self.cur.tex_coords > 0).then(|| self.tex_faces.first().map(|c| c.get(f)).unwrap_or_default()),
                    shading,
                }
            })
            .collect()
    }

    /// How many positions, normals and diffuse colours the reached resolution uses.
    pub(crate) fn counts(&self) -> (u32, u32, u32) {
        (self.cur.positions, self.cur.normals, self.cur.diffuse)
    }

    /// Texture coordinates in use.
    pub(crate) fn tex_coord_count(&self) -> u32 {
        self.cur.tex_coords
    }
}

/// The skeleton a mesh declaration may carry [9.6.1.1.6], skipped.
pub(crate) fn skip_skeleton(r: &mut BitReader) -> Result<(), U3dError> {
    let bones = r.u32()?;
    if bones > 0xFFFF {
        return Err(U3dError::Malformed("bone count"));
    }
    for _ in 0..bones {
        r.string()?;
        r.string()?;
        let attributes = r.u32()?;
        for _ in 0..8 {
            r.f32()?; // length, displacement, rotation
        }
        if attributes & 1 != 0 {
            r.u32()?;
            r.f32()?;
        }
        if attributes & 2 != 0 {
            for _ in 0..8 {
                r.f32()?;
            }
        }
        for _ in 0..6 {
            r.f32()?;
        }
        if r.overrun() {
            return Err(U3dError::Truncated);
        }
    }
    Ok(())
}

fn sub(a: [f32; 3], b: [f32; 3]) -> [f32; 3] {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}
fn dot(a: [f32; 3], b: [f32; 3]) -> f32 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}
fn cross(a: [f32; 3], b: [f32; 3]) -> [f32; 3] {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}
fn normalize(v: [f32; 3]) -> [f32; 3] {
    let m = dot(v, v).sqrt();
    if m > 0.0 { [v[0] / m, v[1] / m, v[2] / m] } else { v }
}

/// Quaternion product `a * b`, `[w, x, y, z]`.
pub(crate) fn quat_mul(a: [f32; 4], b: [f32; 4]) -> [f32; 4] {
    [
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
        a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] + a[2] * b[0] + a[3] * b[1] - a[1] * b[3],
        a[0] * b[3] + a[3] * b[0] + a[1] * b[2] - a[2] * b[1],
    ]
}

/// Spherical interpolation from `from` to `to` by `t`, as the reference's `IFXQuaternion`.
pub(crate) fn slerp(t: f32, from: [f32; 4], to: [f32; 4]) -> [f32; 4] {
    let mut cos = from.iter().zip(&to).map(|(a, b)| a * b).sum::<f32>();
    let mut to = to;
    if cos < 0.0 {
        cos = -cos;
        to = to.map(|v| -v);
    }
    let (s0, s1) = if 1.0 - cos > 1e-6 {
        let omega = cos.min(1.0).acos();
        let sin = omega.sin();
        (((1.0 - t) * omega).sin() / sin, (t * omega).sin() / sin)
    } else {
        (1.0 - t, t)
    };
    [0, 1, 2, 3].map(|k| s0 * from[k] + s1 * to[k])
}
