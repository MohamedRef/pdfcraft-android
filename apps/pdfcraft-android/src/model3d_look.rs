//! How an opened 3D model looks (#1164): the view's lighting scheme (`/LS`) and render mode
//! (`/RM`), which the person can change, and the lines, points and boxes the render modes draw.
//!
//! The lights are `pdfcraft-prc-render`'s (ISO 32000-2 Table 321); [`Model3dView::look`] hands
//! them to the GPU in world space for the camera of the frame, so the app lights the model as the
//! engine's CPU renderer does. The render modes are ISO 32000-2 Table 319; [`Model3dLook`] says
//! what each one draws so the app only follows it.

use std::collections::HashMap;
use std::sync::{MutexGuard, PoisonError};

use pdfcraft_engine::model3d::View3d;
use pdfcraft_prc_render::{Lighting, LightingScheme, WorldMesh};

use super::{Model3dMesh, Model3dView, cross, default_colour, sub, unit};
use crate::{MobileError, catch_panic};

/// The render modes of ISO 32000-2 Table 319, by their `/Subtype` names.
pub(super) const RENDER_MODES: [&str; 15] = [
    "Solid",
    "SolidWireframe",
    "Transparent",
    "TransparentWireframe",
    "BoundingBox",
    "TransparentBoundingBox",
    "TransparentBoundingBoxOutline",
    "Wireframe",
    "ShadedWireframe",
    "HiddenWireframe",
    "Vertices",
    "ShadedVertices",
    "Illustration",
    "SolidOutline",
    "ShadedIllustration",
];

/// `Artwork` (the model's own light; this viewer's headlight), `None`, then Table 320's schemes.
fn lighting_names() -> Vec<String> {
    ["Artwork", "None"].into_iter().map(str::to_owned).chain(LightingScheme::ALL.iter().map(|s| s.name().to_owned())).collect()
}

/// Table 318's defaults: opacity 0.5, crease angle 45°, auxiliary colour black.
const DEFAULT_OPACITY: f32 = 0.5;
const DEFAULT_CREASE: f32 = 45.0;

/// The lighting and render mode in force, and the render mode's colours.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Look {
    lighting: String,
    mode: String,
    aux: [f32; 3],
    face: Option<[f32; 3]>,
    opacity: f32,
    crease: f32,
}

impl Default for Look {
    fn default() -> Self {
        Look { lighting: "Artwork".into(), mode: "Solid".into(), aux: [0.0; 3], face: None, opacity: DEFAULT_OPACITY, crease: DEFAULT_CREASE }
    }
}

impl Look {
    /// What `view` asks for; names this viewer does not know keep the defaults.
    pub(super) fn of_view(view: Option<&View3d>) -> Look {
        let mut look = Look::default();
        let Some(view) = view else { return look };
        if let Some(name) = view.lighting.as_deref().filter(|n| LightingScheme::lighting_for(n).is_some()) {
            name.clone_into(&mut look.lighting);
        }
        if let Some(rm) = &view.render_mode {
            if let Some(mode) = RENDER_MODES.iter().find(|m| **m == rm.subtype) {
                (*mode).clone_into(&mut look.mode);
            }
            let f = |c: [f64; 3]| c.map(|x| x as f32);
            look.aux = rm.aux_colour.map_or(look.aux, f);
            look.face = rm.face_colour.map(f);
            look.opacity = rm.opacity.map_or(look.opacity, |o| o as f32);
            look.crease = rm.crease.map_or(look.crease, |c| c as f32);
        }
        look
    }

    /// This look with the lighting scheme and render mode a 3D script set (#1167), in the
    /// script interface's names (`"cad"`, `"solid wireframe"`); names this viewer does not know
    /// leave it as it is.
    pub(super) fn scripted(mut self, lighting: Option<&str>, mode: Option<&str>) -> Look {
        let scheme = lighting.and_then(|l| match l {
            "file" => Some("Artwork"),
            "none" => Some("None"),
            "rgb" => Some("Primary"),
            "cad" => Some("CAD"),
            _ => None,
        });
        let titled = lighting.map(title);
        if let Some(name) = scheme.map(str::to_owned).or(titled).filter(|n| LightingScheme::lighting_for(n).is_some()) {
            self.lighting = name;
        }
        if let Some(mode) = mode.map(|m| m.split(' ').map(title).collect::<String>()).and_then(|m| RENDER_MODES.iter().find(|r| **r == m)) {
            (*mode).clone_into(&mut self.mode);
        }
        self
    }

    /// The renderer's lighting for the CPU frame.
    pub(super) fn lighting(&self) -> Lighting {
        LightingScheme::lighting_for(&self.lighting).unwrap_or_default()
    }
}

/// `word` with its first letter capitalised.
fn title(word: &str) -> String {
    let mut c = word.chars();
    c.next().map(|f| f.to_uppercase().chain(c).collect()).unwrap_or_default()
}

/// What a frame draws, for the GPU: the lights placed for its camera, then the render mode's parts.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Model3dLook {
    /// The lighting scheme's name (`Artwork`, `None`, `White`, … `Headlamp`).
    pub lighting: String,
    /// `headlight` (colour × `0.3 + 0.7·|n·v|`), `unlit`, or `scheme` (the lights below).
    pub light_model: String,
    /// The scheme's ambient term, RGB, added to each lit colour.
    pub ambient: Vec<f32>,
    /// Per light, three numbers: its RGB colour.
    pub light_colours: Vec<f32>,
    /// Per light, three numbers: the unit world direction it shines from, or `0, 0, 0` for the
    /// light at the eye.
    pub light_directions: Vec<f32>,
    /// The render mode's name, as in Table 319.
    pub render_mode: String,
    /// The surfaces: `shaded` (own colours, lit), `face` (all in `face_colour`, unlit, hiding what
    /// is behind them) or `none`.
    pub faces: String,
    /// The surfaces' opacity: 1, or the mode's opacity for the see-through modes.
    pub face_opacity: f32,
    /// The colour `faces = face` paints, RGB; the background's when the view gives none (empty).
    pub face_colour: Vec<f32>,
    /// The lines: `none`, `edges` (every triangle edge, [`Model3dView::lines`] `edges`), `outline`
    /// (edges past the crease angle and open edges, `outline`) or `box` (each part's box, `box`).
    pub lines: String,
    /// Draw the lines `shaded` (lit, in the surface's colour) or in `aux_colour`.
    pub lines_shaded: bool,
    /// Draw the corners as points: `none`, `aux` or `shaded`.
    pub points: String,
    /// Draw each part's box as see-through faces ([`Model3dView::box_faces`]) at `face_opacity`.
    pub box_faces: bool,
    /// The colour of lines and points, RGB.
    pub aux_colour: Vec<f32>,
    /// The crease angle in degrees the outline uses.
    pub crease: f32,
}

/// The draw plan of `mode`: faces, opacity from the look, lines, lines shaded, points, box faces.
fn plan(mode: &str, opacity: f32) -> (&'static str, f32, &'static str, bool, &'static str, bool) {
    match mode {
        "SolidWireframe" => ("shaded", 1.0, "edges", false, "none", false),
        "Transparent" => ("shaded", opacity, "none", false, "none", false),
        "TransparentWireframe" => ("shaded", opacity, "edges", false, "none", false),
        "BoundingBox" => ("none", 1.0, "box", false, "none", false),
        "TransparentBoundingBox" => ("none", opacity, "none", false, "none", true),
        "TransparentBoundingBoxOutline" => ("none", opacity, "box", false, "none", true),
        "Wireframe" => ("none", 1.0, "edges", false, "none", false),
        "ShadedWireframe" => ("none", 1.0, "edges", true, "none", false),
        "HiddenWireframe" => ("face", 1.0, "edges", false, "none", false),
        "Vertices" => ("none", 1.0, "none", false, "aux", false),
        "ShadedVertices" => ("none", 1.0, "none", false, "shaded", false),
        "Illustration" => ("face", 1.0, "outline", false, "none", false),
        "SolidOutline" | "ShadedIllustration" => ("shaded", 1.0, "outline", false, "none", false),
        _ => ("shaded", 1.0, "none", false, "none", false),
    }
}

impl Model3dView {
    pub(super) fn look_state(&self) -> MutexGuard<'_, Look> {
        self.look.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

#[uniffi::export]
impl Model3dView {
    /// The lighting schemes to offer, by name: `Artwork`, `None`, then Table 320's.
    pub fn lighting_names(&self) -> Vec<String> {
        lighting_names()
    }

    /// The render modes to offer, by their Table 319 names.
    pub fn render_mode_names(&self) -> Vec<String> {
        RENDER_MODES.iter().map(|m| (*m).to_owned()).collect()
    }

    /// Light the model with scheme `name`; false (nothing changes) for a name not offered.
    pub fn set_lighting(&self, name: String) -> bool {
        if LightingScheme::lighting_for(&name).is_none() {
            return false;
        }
        self.look_state().lighting = name;
        true
    }

    /// Draw the model in render mode `name`; false (nothing changes) for a name not offered.
    pub fn set_render_mode(&self, name: String) -> bool {
        if !RENDER_MODES.contains(&name.as_str()) {
            return false;
        }
        self.look_state().mode = name;
        true
    }

    /// Back to the lighting and render mode the model opened with.
    pub fn reset_look(&self) {
        *self.look_state() = self.start_look.clone();
    }

    /// What to draw for a picture `width` by `height`, its lights placed for that picture's camera.
    pub fn look(&self, width: u32, height: u32) -> Result<Model3dLook, MobileError> {
        let look = self.look_state().clone();
        let camera = self.camera_of(f64::from(width.max(1)) / f64::from(height.max(1)))?;
        let forward = unit(sub(camera.target, camera.eye)).ok_or_else(|| MobileError::Command("the camera has no direction".into()))?;
        let right = unit(cross(forward, camera.up)).ok_or_else(|| MobileError::Command("the camera has no up direction".into()))?;
        let up = cross(right, forward);
        let artwork = look.lighting == "Artwork" && !self.artwork_lights.is_empty();
        let (light_model, ambient, lights) = match look.lighting() {
            _ if artwork => ("scheme", [0.0; 3], self.artwork_lights.clone()),
            Lighting::Unlit => ("unlit", [0.0; 3], Vec::new()),
            Lighting::Scheme(scheme) => {
                let (ambient, lamps) = scheme.lights();
                ("scheme", ambient, lamps)
            }
            _ => ("headlight", [0.0; 3], Vec::new()),
        };
        let mut light_colours = Vec::with_capacity(lights.len() * 3);
        let mut light_directions = Vec::with_capacity(lights.len() * 3);
        for (rgb, [x, y, z]) in lights {
            light_colours.extend(rgb.map(|c| c as f32));
            // Scripted artwork lights are fixed in world space. Table presets follow the camera.
            if artwork {
                light_directions.extend([x, y, z].map(|v| v as f32));
            } else {
                light_directions.extend([0, 1, 2].map(|i| (right[i] * x + up[i] * y + forward[i] * z) as f32));
            }
        }
        let (faces, face_opacity, lines, lines_shaded, points, box_faces) = plan(&look.mode, look.opacity);
        Ok(Model3dLook {
            lighting: look.lighting,
            light_model: light_model.into(),
            ambient: ambient.map(|c| c as f32).to_vec(),
            light_colours,
            light_directions,
            render_mode: look.mode,
            faces: faces.into(),
            face_opacity,
            face_colour: look.face.map(|c| c.to_vec()).unwrap_or_default(),
            lines: lines.into(),
            lines_shaded,
            points: points.into(),
            box_faces,
            aux_colour: look.aux.to_vec(),
            crease: look.crease,
        })
    }

    /// The lines of a render mode, as GPU corners laid out as [`Model3dMesh`] (two per line, each
    /// with the normal and colour of a surface it bounds): `edges` every triangle edge once,
    /// `outline` the edges whose surfaces meet at more than the crease angle and the open edges,
    /// `box` the twelve edges of each part's box. Empty for any other `kind`.
    pub fn lines(&self, kind: String) -> Result<Model3dMesh, MobileError> {
        catch_panic("model_3d_lines", || {
            let crease = self.look_state().crease;
            let drawn = self.drawn();
            let shown: Vec<&WorldMesh> = drawn.iter().map(|(m, _)| &**m).collect();
            let bytes = match kind.as_str() {
                "edges" => edges(&shown, None),
                "outline" => edges(&shown, Some(crease)),
                "box" => boxes(&shown, false),
                _ => Vec::new(),
            };
            Ok(gpu_record(bytes))
        })
    }

    /// Each part's box as triangles laid out as [`Model3dMesh`], for the see-through box modes.
    pub fn box_faces(&self) -> Result<Model3dMesh, MobileError> {
        catch_panic("model_3d_box_faces", || {
            let drawn = self.drawn();
            Ok(gpu_record(boxes(&drawn.iter().map(|(m, _)| &**m).collect::<Vec<_>>(), true)))
        })
    }
}

const STRIDE: usize = 28;

/// The colour triangle `t` of `m` draws in, before the default.
fn colour_of(m: &WorldMesh, t: usize) -> Option<[u8; 4]> {
    m.triangle_colours.as_ref().and_then(|c| c.get(t).copied().flatten()).or(m.colour)
}

fn gpu_record(bytes: Vec<u8>) -> Model3dMesh {
    let count = u32::try_from(bytes.len() / STRIDE).unwrap_or(u32::MAX);
    Model3dMesh { vertices: bytes.into(), vertex_count: count, opaque_vertex_count: count }
}

fn corner(out: &mut Vec<u8>, p: [f64; 3], n: [f64; 3], colour: [u8; 4]) {
    for c in p.iter().chain(n.iter()) {
        out.extend_from_slice(&(*c as f32).to_le_bytes());
    }
    out.extend_from_slice(&colour);
}

/// One edge seen so far: the surface it was first met on, and whether it counts as an outline.
struct Seen {
    normal: [f64; 3],
    colour: [u8; 4],
    faces: u32,
    creased: bool,
    from: [f64; 3],
    to: [f64; 3],
}

/// Every edge once (`crease` `None`), or only the outline edges: those whose two surfaces meet at
/// more than `crease` degrees, and those with one surface or more than two. Corners at the same
/// place are one corner, so a mesh split for its normals still shares its edges. Each mesh alone:
/// parts never share edges.
fn edges(meshes: &[&WorldMesh], crease: Option<f32>) -> Vec<u8> {
    let cos_crease = crease.map(|c| f64::from(c).to_radians().cos());
    let mut out = Vec::new();
    for m in meshes {
        let mesh = &m.mesh;
        let mut ids: HashMap<[u64; 3], u32> = HashMap::new();
        let canon: Vec<u32> = mesh
            .positions
            .iter()
            .map(|p| {
                let next = u32::try_from(ids.len()).unwrap_or(u32::MAX);
                *ids.entry(p.map(|c| if c == 0.0 { 0 } else { c.to_bits() })).or_insert(next)
            })
            .collect();
        drop(ids);
        let mut seen: HashMap<u64, Seen> = HashMap::new();
        let mut order: Vec<u64> = Vec::new();
        for (t, tri) in mesh.triangles.iter().enumerate() {
            let colour = colour_of(m, t).unwrap_or_else(default_colour);
            if colour[3] == 0 {
                continue;
            }
            let Some(p) =
                tri.iter().map(|&i| mesh.positions.get(i as usize).copied().filter(|p| p.iter().all(|c| c.is_finite()))).collect::<Option<Vec<_>>>()
            else {
                continue;
            };
            let Some(normal) = unit(cross(sub(p[1], p[0]), sub(p[2], p[0]))) else { continue };
            for k in 0..3 {
                let (a, b) = (tri[k] as usize, tri[(k + 1) % 3] as usize);
                let (Some(&ca), Some(&cb)) = (canon.get(a), canon.get(b)) else { continue };
                if ca == cb {
                    continue;
                }
                let key = (u64::from(ca.min(cb)) << 32) | u64::from(ca.max(cb));
                match seen.get_mut(&key) {
                    Some(s) => {
                        s.faces += 1;
                        if let Some(cos) = cos_crease {
                            // the winding is not trusted to face outward: a flipped neighbour is a flat one
                            let d: f64 = (0..3).map(|i| s.normal[i] * normal[i]).sum::<f64>().abs();
                            if d < cos - 1e-9 {
                                s.creased = true;
                            }
                        }
                    }
                    None => {
                        order.push(key);
                        seen.insert(key, Seen { normal, colour, faces: 1, creased: false, from: p[k], to: p[(k + 1) % 3] });
                    }
                }
            }
        }
        for key in order {
            let Some(s) = seen.get(&key) else { continue };
            if cos_crease.is_some() && !(s.creased || s.faces != 2) {
                continue;
            }
            corner(&mut out, s.from, s.normal, s.colour);
            corner(&mut out, s.to, s.normal, s.colour);
        }
    }
    out
}

/// Each mesh's axis-aligned box: its twelve edges as lines, or (`faces`) its six sides as
/// triangles, in the mesh's colour.
fn boxes(meshes: &[&WorldMesh], faces: bool) -> Vec<u8> {
    let mut out = Vec::new();
    for m in meshes {
        let mut lo = [f64::INFINITY; 3];
        let mut hi = [f64::NEG_INFINITY; 3];
        for p in m.mesh.positions.iter().filter(|p| p.iter().all(|c| c.is_finite())) {
            for i in 0..3 {
                lo[i] = lo[i].min(p[i]);
                hi[i] = hi[i].max(p[i]);
            }
        }
        if !(lo[0] <= hi[0]) {
            continue;
        }
        let colour = m.colour.or_else(|| (0..m.mesh.triangles.len()).find_map(|t| colour_of(m, t))).unwrap_or_else(default_colour);
        let at = |i: usize| [if i & 1 == 0 { lo[0] } else { hi[0] }, if i & 2 == 0 { lo[1] } else { hi[1] }, if i & 4 == 0 { lo[2] } else { hi[2] }];
        if faces {
            // each side: the axis it faces along, and its four corners in order round it
            let sides: [([f64; 3], [usize; 4]); 6] = [
                ([-1.0, 0.0, 0.0], [0, 2, 6, 4]),
                ([1.0, 0.0, 0.0], [1, 3, 7, 5]),
                ([0.0, -1.0, 0.0], [0, 1, 5, 4]),
                ([0.0, 1.0, 0.0], [2, 3, 7, 6]),
                ([0.0, 0.0, -1.0], [0, 1, 3, 2]),
                ([0.0, 0.0, 1.0], [4, 5, 7, 6]),
            ];
            for (n, [a, b, c, d]) in sides {
                for i in [a, b, c, a, c, d] {
                    corner(&mut out, at(i), n, colour);
                }
            }
        } else {
            for i in 0..8usize {
                for bit in [1usize, 2, 4] {
                    if i & bit == 0 {
                        let n = unit(sub(at(i | bit), at(i))).map_or([0.0, 0.0, 1.0], |d| cross(d, [d[1], d[2], d[0]]));
                        corner(&mut out, at(i), n, colour);
                        corner(&mut out, at(i | bit), n, colour);
                    }
                }
            }
        }
    }
    out
}

#[cfg(test)]
#[path = "model3d_look_tests.rs"]
mod tests;
