//! Line sets and point sets [ECMA-363 9.6.2, 9.6.3]: a declaration, then continuations that add
//! one position at a time with the lines or points that end there.
//!
//! Mirrors the reference decoders (`CIFXLineSetDecoder`, `CIFXPointSetDecoder`), including what
//! they predict each new normal, colour and texture coordinate from, since the encoder coded
//! the differences from those same predictions.

use crate::U3dError;
use crate::bits::{BitReader, static_context};
use crate::clod::{MAX_ELEMENTS, Shading, skip_skeleton};

mod ctx {
    pub const SHADING_ID: u32 = 1;
    pub const NUM_NEW: u32 = 1;
    pub const POSITION_DIFF_SIGNS: u32 = 20;
    pub const POSITION_DIFF_MAG: [u32; 3] = [21, 22, 23];
    pub const TEX_COORD_DIFF_SIGNS: u32 = 32;
    pub const TEX_COORD_DIFF_MAG: [u32; 4] = [33, 34, 35, 36];
    pub const TEX_COORD_DUP_TYPE: u32 = 39;
    pub const NUM_LOCAL_NORMALS: u32 = 40;
    pub const NORMAL_DIFF_SIGNS: u32 = 41;
    pub const NORMAL_DIFF_MAG: [u32; 3] = [42, 43, 44];
    pub const NORMAL_LOCAL_INDEX: u32 = 45;
    pub const VERT_COLOR_DUP_TYPE: u32 = 56;
    pub const VERTEX_COLOR_DIFF_MAG: [u32; 4] = [60, 61, 62, 63];
}

const MAX_LAYERS: usize = 8;

/// Whether a set holds lines (two ends each) or points (one).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Kind {
    Lines,
    Points,
}

/// One line or point: its shading and, per end, the index of each of its attributes. A
/// point's two ends are the same.
#[derive(Debug, Clone, Default)]
pub(crate) struct Element {
    pub shading: u32,
    pub position: [u32; 2],
    pub normal: Option<[u32; 2]>,
    pub diffuse: Option<[u32; 2]>,
    pub specular: Option<[u32; 2]>,
    pub tex: Vec<[u32; 2]>,
}

#[derive(Debug, Clone, Copy, Default)]
struct Quant {
    position: f32,
    normal: f32,
    tex_coord: f32,
    diffuse: f32,
    specular: f32,
}

/// A line or point set as rebuilt so far.
#[derive(Debug, Clone)]
pub(crate) struct WireSet {
    pub kind: Kind,
    max_positions: u32,
    has_normals: bool,
    has_tex_coords: bool,
    pub shadings: Vec<Shading>,
    inv_quant: Quant,
    pub positions: Vec<[f32; 3]>,
    pub normals: Vec<[f32; 3]>,
    /// RGBA, as coded.
    pub diffuse: Vec<[f32; 4]>,
    pub specular: Vec<[f32; 4]>,
    pub tex_coords: Vec<[f32; 4]>,
    pub elements: Vec<Element>,
    /// Lines that end at each position, in the order they came.
    at_position: Vec<Vec<u32>>,
}

impl WireSet {
    /// The declaration block after its name and chain index.
    pub(crate) fn declare(kind: Kind, r: &mut BitReader) -> Result<Self, U3dError> {
        r.u32()?; // reserved
        let elements = r.u32()?;
        let positions = r.u32()?;
        let normals = r.u32()?;
        let diffuse = r.u32()?;
        let specular = r.u32()?;
        let tex_coords = r.u32()?;
        let shadings = r.u32()?;
        if [elements, positions, normals, diffuse, specular, tex_coords, shadings].iter().any(|&n| n > MAX_ELEMENTS) {
            return Err(U3dError::TooLarge);
        }
        if shadings > 0xFFFF {
            return Err(U3dError::Malformed("shading count"));
        }
        let mut list = Vec::new();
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
            list.push(Shading { diffuse: attributes & 1 != 0, specular: attributes & 2 != 0, layers });
            if r.overrun() {
                return Err(U3dError::Truncated);
            }
        }
        for _ in 0..3 {
            r.u32()?; // position, normal and texture quality factors
        }
        let inv_quant = Quant { position: r.f32()?, normal: r.f32()?, tex_coord: r.f32()?, diffuse: r.f32()?, specular: r.f32()? };
        for _ in 0..3 {
            r.u32()?; // reserved
        }
        skip_skeleton(r)?;
        if r.overrun() {
            return Err(U3dError::Truncated);
        }
        Ok(WireSet {
            kind,
            max_positions: positions,
            has_normals: normals > 0,
            has_tex_coords: tex_coords > 0,
            shadings: list,
            inv_quant,
            positions: Vec::new(),
            normals: Vec::new(),
            diffuse: Vec::new(),
            specular: Vec::new(),
            tex_coords: Vec::new(),
            elements: Vec::new(),
            at_position: Vec::new(),
        })
    }

    /// A continuation block after its name and chain index.
    pub(crate) fn continuation(&mut self, r: &mut BitReader) -> Result<(), U3dError> {
        let start = r.u32()?;
        let end = r.u32()?;
        if end > self.max_positions || start > end {
            return Err(U3dError::Malformed("resolution range"));
        }
        while (self.positions.len() as u32) < end {
            self.update(r)?;
            if r.overrun() {
                return Err(U3dError::Truncated);
            }
        }
        Ok(())
    }

    fn signed(signs: u8, bit: u8, q: f32, mag: u32) -> f32 {
        let v = q * mag as f32;
        if signs & bit != 0 { -v } else { v }
    }

    /// One new position with its normals and the lines or points that end there.
    fn update(&mut self, r: &mut BitReader) -> Result<(), U3dError> {
        let current = self.positions.len() as u32;
        let split = r.cu32(static_context(current.max(1)))?;
        if current > 0 && split >= current {
            return Err(U3dError::Malformed("split position"));
        }
        let signs = r.cu8(ctx::POSITION_DIFF_SIGNS)?;
        let q = self.inv_quant.position;
        let mut p = [0f32; 3];
        for (k, ctx) in ctx::POSITION_DIFF_MAG.into_iter().enumerate() {
            p[k] = Self::signed(signs, 1 << k, q, r.cu32(ctx)?);
        }
        if current > 0 {
            let base = self.positions[split as usize];
            p = [p[0] + base[0], p[1] + base[1], p[2] + base[2]];
        }
        self.positions.push(p);
        self.at_position.push(Vec::new());

        let new_normals = r.cu32(ctx::NUM_LOCAL_NORMALS)?;
        if new_normals > 0 {
            if self.normals.len() as u64 + u64::from(new_normals) > u64::from(MAX_ELEMENTS) {
                return Err(U3dError::TooLarge);
            }
            let predicted = self.predicted_normal(current, split);
            for _ in 0..new_normals {
                let signs = r.cu8(ctx::NORMAL_DIFF_SIGNS)?;
                let q = self.inv_quant.normal;
                let mut n = predicted;
                for (k, ctx) in ctx::NORMAL_DIFF_MAG.into_iter().enumerate() {
                    n[k] += Self::signed(signs, 1 << k, q, r.cu32(ctx)?);
                }
                self.normals.push(n);
                if r.overrun() {
                    return Err(U3dError::Truncated);
                }
            }
        }
        let first_new_normal = self.normals.len() as u32 - new_normals;

        let count = r.cu32(ctx::NUM_NEW)?;
        for _ in 0..count {
            if self.elements.len() as u32 >= MAX_ELEMENTS {
                return Err(U3dError::TooLarge);
            }
            self.element(r, current, split, first_new_normal)?;
            if r.overrun() {
                return Err(U3dError::Truncated);
            }
        }
        // The reference renormalises every normal after each update.
        for n in &mut self.normals {
            *n = normalised(*n);
        }
        Ok(())
    }

    fn element(&mut self, r: &mut BitReader, current: u32, split: u32, first_new_normal: u32) -> Result<(), U3dError> {
        let shading_id = r.cu32(ctx::SHADING_ID)?;
        let shading = *self.shadings.get(shading_id as usize).ok_or(U3dError::Malformed("shading id"))?;
        let ends = match self.kind {
            Kind::Lines => {
                let other = r.cu32(static_context(current.max(1)))?;
                if other >= current {
                    return Err(U3dError::Malformed("line end"));
                }
                [other, current]
            }
            Kind::Points => [current, current],
        };
        let corners = if self.kind == Kind::Lines { 2 } else { 1 };
        let mut normal = [0u32; 2];
        let mut diffuse = [0u32; 2];
        let mut specular = [0u32; 2];
        let mut tex = [[0u32; 2]; MAX_LAYERS];
        for end in 0..corners {
            normal[end] = r.cu32(ctx::NORMAL_LOCAL_INDEX)?;
            if shading.diffuse {
                diffuse[end] = self.colour(r, true, current, split)?;
            }
            if shading.specular {
                specular[end] = self.colour(r, false, current, split)?;
            }
            if self.has_tex_coords {
                for (layer, t) in tex.iter_mut().enumerate().take(shading.layers as usize) {
                    t[end] = self.tex_coord(r, layer, current, split)?;
                }
            }
        }
        if corners == 1 {
            normal[1] = normal[0];
            diffuse[1] = diffuse[0];
            specular[1] = specular[0];
            for t in &mut tex {
                t[1] = t[0];
            }
        }
        let index = self.elements.len() as u32;
        self.elements.push(Element {
            shading: shading_id,
            position: ends,
            normal: self.has_normals.then(|| normal.map(|n| first_new_normal.saturating_add(n))),
            diffuse: shading.diffuse.then_some(diffuse),
            specular: shading.specular.then_some(specular),
            tex: if self.has_tex_coords { tex[..shading.layers as usize].to_vec() } else { Vec::new() },
        });
        if self.kind == Kind::Lines {
            for p in ends {
                if let Some(list) = self.at_position.get_mut(p as usize) {
                    list.push(index);
                }
            }
        }
        Ok(())
    }

    /// A new colour (or the last one again) for one end; returns its index.
    fn colour(&mut self, r: &mut BitReader, diffuse: bool, current: u32, split: u32) -> Result<u32, U3dError> {
        let dup = r.cu8(ctx::VERT_COLOR_DUP_TYPE)?;
        let list_len = if diffuse { self.diffuse.len() } else { self.specular.len() } as u32;
        if dup != 0 {
            return Ok(list_len.saturating_sub(1));
        }
        // The reference codes colour signs in the normal-sign context.
        let signs = r.cu8(ctx::NORMAL_DIFF_SIGNS)?;
        let q = if diffuse { self.inv_quant.diffuse } else { self.inv_quant.specular };
        let mut d = [0f32; 4];
        for (k, ctx) in ctx::VERTEX_COLOR_DIFF_MAG.into_iter().enumerate() {
            d[k] = Self::signed(signs, 1 << k, q, r.cu32(ctx)?);
        }
        let p = self.predicted_colour(diffuse, current, split);
        let c = [p[0] + d[0], p[1] + d[1], p[2] + d[2], p[3] + d[3]];
        if list_len >= MAX_ELEMENTS {
            return Err(U3dError::TooLarge);
        }
        if diffuse {
            self.diffuse.push(c)
        } else {
            self.specular.push(c)
        }
        Ok(list_len)
    }

    fn tex_coord(&mut self, r: &mut BitReader, layer: usize, current: u32, split: u32) -> Result<u32, U3dError> {
        let dup = r.cu8(ctx::TEX_COORD_DUP_TYPE)?;
        let len = self.tex_coords.len() as u32;
        if dup != 0 {
            return Ok(len.saturating_sub(1));
        }
        let signs = r.cu8(ctx::TEX_COORD_DIFF_SIGNS)?;
        let q = self.inv_quant.tex_coord;
        let mut d = [0f32; 4];
        for (k, ctx) in ctx::TEX_COORD_DIFF_MAG.into_iter().enumerate() {
            // The reference reads the fourth sign from the third bit.
            let bit = 1 << k.min(2);
            d[k] = Self::signed(signs, bit, q, r.cu32(ctx)?);
        }
        let p = self.predicted_tex_coord(layer, current, split);
        if len >= MAX_ELEMENTS {
            return Err(U3dError::TooLarge);
        }
        self.tex_coords.push([p[0] + d[0], p[1] + d[1], p[2] + d[2], p[3] + d[3]]);
        Ok(len)
    }

    /// For each line already ending at `split`: the index its attribute `pick` has at that end.
    fn split_ends(&self, split: u32, pick: impl Fn(&Element) -> Option<[u32; 2]>) -> Vec<u32> {
        let lines = self.at_position.get(split as usize).map(Vec::as_slice).unwrap_or_default();
        lines
            .iter()
            .filter_map(|&l| self.elements.get(l as usize))
            .map(|e| {
                let ends = pick(e).unwrap_or_default();
                if e.position[0] == split { ends[0] } else { ends[1] }
            })
            .collect()
    }

    fn predicted_normal(&self, current: u32, split: u32) -> [f32; 3] {
        if current == 0 || self.elements.is_empty() {
            return [0.0; 3];
        }
        match self.kind {
            Kind::Lines => {
                let ends = self.split_ends(split, |e| e.normal);
                if ends.is_empty() {
                    return [0.0; 3];
                }
                let mut sum = [0f32; 3];
                for i in ends {
                    let n = self.normals.get(i as usize).copied().unwrap_or_default();
                    sum = [sum[0] + n[0], sum[1] + n[1], sum[2] + n[2]];
                }
                normalised(sum)
            }
            // The reference looks up the point numbered `split`, not the point at that position.
            Kind::Points => {
                let i = self.elements.get(split as usize).and_then(|e| e.normal).map_or(0, |n| n[0]);
                self.normals.get(i as usize).copied().unwrap_or_default()
            }
        }
    }

    fn predicted_colour(&self, diffuse: bool, current: u32, split: u32) -> [f32; 4] {
        let list = if diffuse { &self.diffuse } else { &self.specular };
        if current == 0 || self.elements.is_empty() || list.is_empty() {
            return [0.0; 4];
        }
        let pick = |e: &Element| if diffuse { e.diffuse } else { e.specular };
        match self.kind {
            Kind::Lines => {
                let ends = self.split_ends(split, pick);
                if ends.is_empty() {
                    return [0.0; 4];
                }
                let mut sum = [0f32; 4];
                for i in &ends {
                    let c = list.get(*i as usize).copied().unwrap_or_default();
                    sum = [sum[0] + c[0], sum[1] + c[1], sum[2] + c[2], sum[3] + c[3]];
                }
                // The reference multiplies by the count where an average would divide; the
                // encoder does the same, so the coded differences assume it.
                let n = ends.len() as f32;
                sum.map(|v| v * n)
            }
            Kind::Points => {
                let i = self.elements.get(split as usize).and_then(pick).map_or(0, |c| c[0]);
                let c = list.get(i as usize).copied().unwrap_or_default();
                let len = (c[0] * c[0] + c[1] * c[1] + c[2] * c[2]).sqrt();
                if len > 0.0 { [c[0] / len, c[1] / len, c[2] / len, c[3]] } else { [0.0, 0.0, 0.0, c[3]] }
            }
        }
    }

    fn predicted_tex_coord(&self, layer: usize, current: u32, split: u32) -> [f32; 4] {
        if current == 0 || self.elements.is_empty() {
            return [0.0; 4];
        }
        match self.kind {
            Kind::Lines => {
                if layer >= self.tex_coords.len() {
                    return [0.0; 4];
                }
                let ends = self.split_ends(split, |e| e.tex.get(layer).copied());
                if ends.is_empty() {
                    return [0.0; 4];
                }
                let mut sum = [0f32; 4];
                for i in &ends {
                    let c = self.tex_coords.get(*i as usize).copied().unwrap_or_default();
                    sum = [sum[0] + c[0], sum[1] + c[1], sum[2] + c[2], sum[3] + c[3]];
                }
                let n = ends.len() as f32;
                sum.map(|v| v * n)
            }
            Kind::Points => {
                if layer > self.tex_coords.len() {
                    return [0.0; 4];
                }
                let i = self.elements.get(split as usize).and_then(|e| e.tex.get(layer).copied()).map_or(0, |t| t[0]);
                self.tex_coords.get(i as usize).copied().unwrap_or_default()
            }
        }
    }
}

fn normalised(v: [f32; 3]) -> [f32; 3] {
    let len = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt();
    if len > 0.0 { v.map(|c| c / len) } else { v }
}
