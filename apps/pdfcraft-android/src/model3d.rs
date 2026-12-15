//! 3D models inside PDFs (#1161): the PRC models of a page's 3D annotations, read by the
//! engine, assembled by `pdfcraft-prc-render` and handed to the app to draw and turn.
//!
//! The app draws the triangles with OpenGL ES; the orbit (turn, zoom about a point, pan, named
//! views) is `pdfcraft-prc-render`'s, so the app only turns finger moves into its calls and asks
//! for the camera. [`Model3dView::render`] draws a frame on the CPU with the same renderer, for
//! tests and for a phone without OpenGL ES 3.

use std::sync::{Arc, Mutex, PoisonError};
use std::time::Instant;

use pdfcraft_engine::js::Limits;
use pdfcraft_engine::model3d::{Camera3d, MAX_3D_NODES, Model3dKind, Scene3dOutcome, Scene3dSetup, View3d, View3dChoice, run_3d_script};
use pdfcraft_prc_render::nav::{NamedView, Orbit, Upright, reach};
use pdfcraft_prc_render::{Bounds, Camera, Projection, RenderOptions, WorldMesh, assemble, render};

use crate::{MobileError, MobileSession, RenderedImage, catch_panic, view_rect};

/// A 3D model on a page, where the viewer offers to open it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dSpot {
    /// The annotation's position in the page's `/Annots`, for [`MobileSession::open_model_3d`].
    pub index: u32,
    /// Its box in page view points, top-left origin: `x0, y0, x1, y1`.
    pub rect: Vec<f32>,
    /// `PRC` or `U3D`; only PRC models can be shown for now.
    pub format: String,
}

/// The camera a frame is drawn from, in model units.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dCamera {
    pub eye: Vec<f32>,
    pub target: Vec<f32>,
    pub up: Vec<f32>,
    /// Vertical field of view in degrees; 0 for an orthographic camera.
    pub fov_y: f32,
    /// The height an orthographic camera shows, model units; 0 for perspective.
    pub ortho_height: f32,
    /// Near and far clipping distances that hold the whole model.
    pub near: f32,
    pub far: f32,
}

/// The model's triangles for the GPU: per corner, little-endian `f32` position (3) and normal
/// (3), then the colour as four bytes (straight RGBA): 28 bytes. Opaque triangles come first.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dMesh {
    pub vertices: pdfcraft_android_ffi_bytes::Bytes,
    pub vertex_count: u32,
    /// The first `opaque_vertex_count` corners are opaque triangles; the rest are see-through.
    pub opaque_vertex_count: u32,
}

/// What the viewer and the diagnostics log say about an opened model.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dInfo {
    pub format: String,
    pub model_bytes: u64,
    pub meshes: u32,
    pub triangles: u64,
    /// The view the file opens on, when it names one (`/XN`).
    pub view_name: Option<String>,
    /// Whether that view was used for the first frame.
    pub file_view: bool,
    /// Background colour the file asks for, RGB 0..1, when it does.
    pub background: Option<Vec<f32>>,
    pub read_ms: u32,
    pub assemble_ms: u32,
    /// What the file's `/OnInstantiate` JavaScript set up (#1167), when it has one and it ran.
    pub script: Option<Model3dScriptInfo>,
}

/// What a 3D model's `/OnInstantiate` JavaScript set up (#1167). The camera and background are
/// applied; the light scheme, render mode and node changes are reported for the viewer to apply
/// as it learns them.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dScriptInfo {
    /// Whether the first frame uses the camera the script placed.
    pub camera: bool,
    /// Whether the background is the script's.
    pub background: bool,
    pub light_scheme: Option<String>,
    pub render_mode: Option<String>,
    /// Nodes the script hid.
    pub hidden_nodes: Vec<String>,
    /// Why the script stopped early, when it did; what it set up before is kept.
    pub error: Option<String>,
    pub run_ms: u32,
}

/// A 3D model's `/OnInstantiate` script and the views of its stream, which the script can show.
pub(crate) struct Model3dScript {
    pub(crate) source: String,
    pub(crate) views: Vec<Option<View3d>>,
}

/// One opened model: its triangles in world space and the orbit the viewer turns.
#[derive(uniffi::Object)]
pub struct Model3dView {
    meshes: Vec<WorldMesh>,
    bounds: Bounds,
    reach: f64,
    start: Orbit,
    orbit: Mutex<Orbit>,
    info: Model3dInfo,
}

/// How far a drag across the whole picture height turns the model.
const TURN_PER_HEIGHT: f64 = std::f64::consts::PI;

impl Model3dView {
    fn new(model: pdfcraft_engine::model3d::Model3d, view: Option<View3d>) -> Result<Self, MobileError> {
        Self::scripted(model, view, None)
    }

    /// As [`Self::new`], then running the model's `/OnInstantiate` `script` for the view it sets
    /// up (#1167).
    pub(crate) fn scripted(
        model: pdfcraft_engine::model3d::Model3d,
        view: Option<View3d>,
        script: Option<Model3dScript>,
    ) -> Result<Self, MobileError> {
        let format = format_name(model.kind).to_owned();
        if model.kind == Model3dKind::U3d {
            return Err(MobileError::Command("This 3D model is in U3D, which can't be shown yet. Only PRC models can.".into()));
        }
        let model_bytes = model.data.len() as u64;
        let t = Instant::now();
        let prc = craft_prc::PrcFile::parse(&model.data).map_err(|e| MobileError::Command(format!("The 3D model could not be read: {e}")))?;
        let read_ms = millis(t);
        let t = Instant::now();
        let meshes = assemble(&prc).map_err(|e| MobileError::Command(format!("The 3D model could not be read: {e}")))?;
        let assemble_ms = millis(t);
        let bounds = Bounds::of(&meshes).ok_or_else(|| MobileError::Command("The 3D model has nothing to draw.".into()))?;
        let reach = reach(&meshes, &bounds);
        let triangles = meshes.iter().map(|m| m.mesh.triangles.len() as u64).sum();
        let from_file = view.as_ref().and_then(|v| file_orbit(v, &bounds, reach));
        let file_view = from_file.is_some();
        let mut start = from_file.unwrap_or_else(|| Orbit::named(NamedView::Isometric, true, Upright::default()));
        let mut background = view.as_ref().and_then(|v| v.background);
        let script = script.map(|script| {
            let t = Instant::now();
            let out = run_script(&prc, &script, start, background, &bounds, reach);
            let camera = out.camera.as_ref().and_then(|c| scripted_orbit(c, &bounds, reach));
            if let Some(orbit) = camera {
                start = orbit;
            }
            if out.background.is_some() {
                background = out.background;
            }
            Model3dScriptInfo {
                camera: camera.is_some(),
                background: out.background.is_some(),
                light_scheme: out.light_scheme,
                render_mode: out.render_mode,
                hidden_nodes: out.nodes.into_iter().filter(|n| !n.visible).map(|n| n.name).collect(),
                error: out.error,
                run_ms: millis(t),
            }
        });
        let info = Model3dInfo {
            format,
            model_bytes,
            meshes: u32::try_from(meshes.len()).unwrap_or(u32::MAX),
            triangles,
            view_name: view.as_ref().and_then(|v| v.name.clone()),
            file_view,
            background: background.map(|c| c.map(|x| x.clamp(0.0, 1.0) as f32).to_vec()),
            read_ms,
            assemble_ms,
            script,
        };
        Ok(Model3dView { meshes, bounds, reach, start, orbit: Mutex::new(start), info })
    }

    fn orbit(&self) -> std::sync::MutexGuard<'_, Orbit> {
        self.orbit.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn camera_of(&self, aspect: f64) -> Result<Camera, MobileError> {
        let aspect = if aspect.is_finite() && aspect > 0.0 { aspect } else { 1.0 };
        self.orbit().camera(&self.bounds, self.reach, aspect).map_err(|e| MobileError::Command(e.to_string()))
    }
}

/// The orbit that shows `view`'s camera exactly: looking along the camera's z axis, its y axis
/// up, anchored at its centre of orbit (or the model's centre when the view gives none).
fn file_orbit(view: &View3d, bounds: &Bounds, reach: f64) -> Option<Orbit> {
    let c = view.c2w;
    let (up, dir, eye) = ([c[3], c[4], c[5]], [c[6], c[7], c[8]], [c[9], c[10], c[11]]);
    let mut orbit = Orbit::looking(dir, up, !view.orthographic)?;
    let distance = view.orbit_distance.unwrap_or_else(|| {
        let centre = bounds.centre();
        (0..3).map(|i| (centre[i] - eye[i]) * dir[i]).sum::<f64>().abs().max(bounds.radius())
    });
    let len = dir.iter().map(|x| x * x).sum::<f64>().sqrt();
    if !(len.is_finite() && len > 0.0 && distance.is_finite() && distance > 0.0) {
        return None;
    }
    let target = [0, 1, 2].map(|i| eye[i] + dir[i] / len * distance);
    let camera = Camera { eye, target, up, projection: Projection::Perspective { fov_y: view.fov.unwrap_or(30.0) } };
    orbit.anchor_at(&camera, target).then_some(orbit)?;
    // a view the orbit can't frame falls back to the fitted one
    orbit.camera(bounds, reach, 1.0).ok().map(|_| orbit)
}

/// `camera` as the 3D script interface takes it.
fn script_camera(camera: &Camera) -> Camera3d {
    let (fov, view_plane_size) = match camera.projection {
        Projection::Perspective { fov_y } => (Some(fov_y.to_radians()), None),
        Projection::Orthographic { height } => (None, Some(height)),
    };
    Camera3d { position: camera.eye, target: camera.target, up: camera.up, fov, view_plane_size }
}

/// Run `script` from the view `start` shows (#1167).
fn run_script(
    prc: &craft_prc::PrcFile,
    script: &Model3dScript,
    start: Orbit,
    background: Option<[f64; 3]>,
    bounds: &Bounds,
    reach: f64,
) -> Scene3dOutcome {
    let camera_of = |orbit: Orbit| orbit.camera(bounds, reach, 1.0).ok().map(|c| script_camera(&c));
    let Some(camera) = camera_of(start) else {
        return Scene3dOutcome { error: Some("the view the model opens on could not be placed".into()), ..Scene3dOutcome::default() };
    };
    let views = script
        .views
        .iter()
        .map(|v| View3dChoice {
            name: v.as_ref().and_then(|v| v.name.clone()),
            camera: v.as_ref().and_then(|v| file_orbit(v, bounds, reach)).and_then(camera_of),
            background: v.as_ref().and_then(|v| v.background),
        })
        .collect();
    let nodes = prc.model_tree().unwrap_or_default().into_iter().filter_map(|n| n.name).take(MAX_3D_NODES).collect();
    let setup = Scene3dSetup { camera, views, nodes, bounds: [bounds.min, bounds.max].concat().try_into().unwrap_or([0.0; 6]), background };
    run_3d_script(&script.source, &setup, Limits::default())
}

/// The orbit that shows the camera a script placed, as a file's view would be shown.
fn scripted_orbit(c: &Camera3d, bounds: &Bounds, reach: f64) -> Option<Orbit> {
    let dir = unit(sub(c.target, c.position))?;
    let up = unit(c.up)?;
    let right = unit(cross(dir, up))?;
    let distance = sub(c.target, c.position).iter().map(|x| x * x).sum::<f64>().sqrt();
    let c2w = [right[0], right[1], right[2], up[0], up[1], up[2], dir[0], dir[1], dir[2], c.position[0], c.position[1], c.position[2]];
    let view =
        View3d { name: None, c2w, orbit_distance: Some(distance), fov: c.fov.map(f64::to_degrees), orthographic: c.fov.is_none(), background: None };
    file_orbit(&view, bounds, reach)
}

fn format_name(kind: Model3dKind) -> &'static str {
    match kind {
        Model3dKind::Prc => "PRC",
        Model3dKind::U3d => "U3D",
    }
}

fn millis(t: Instant) -> u32 {
    u32::try_from(t.elapsed().as_millis()).unwrap_or(u32::MAX)
}

fn v32(v: [f64; 3]) -> Vec<f32> {
    v.iter().map(|x| *x as f32).collect()
}

/// The default surface colour, as the CPU renderer draws uncoloured meshes.
fn default_colour() -> [u8; 4] {
    let [r, g, b] = RenderOptions::default().colour;
    [r, g, b, 255]
}

/// Interleaved GPU corners of every drawn triangle, opaque ones first (see [`Model3dMesh`]).
fn gpu_mesh(meshes: &[WorldMesh]) -> (Vec<u8>, u32, u32) {
    const STRIDE: usize = 28;
    let total: usize = meshes.iter().map(|m| m.mesh.triangles.len()).sum();
    let mut out = Vec::with_capacity(total.saturating_mul(3 * STRIDE));
    let mut opaque_corners = 0u32;
    for opaque in [true, false] {
        for m in meshes {
            let mesh = &m.mesh;
            for (t, tri) in mesh.triangles.iter().enumerate() {
                let colour = m.triangle_colours.as_ref().and_then(|c| c.get(t).copied().flatten()).or(m.colour).unwrap_or_else(default_colour);
                if colour[3] == 0 || (colour[3] == 255) != opaque {
                    continue;
                }
                let Some(corners) = tri
                    .iter()
                    .map(|&i| mesh.positions.get(i as usize).copied().filter(|p| p.iter().all(|c| c.is_finite())))
                    .collect::<Option<Vec<_>>>()
                else {
                    continue;
                };
                let face = unit(cross(sub(corners[1], corners[0]), sub(corners[2], corners[0])));
                let Some(face) = face else { continue };
                let stored = mesh.triangle_normals.get(t);
                for (k, p) in corners.iter().enumerate() {
                    let n = stored.and_then(|s| mesh.normals.get(s[k] as usize).copied()).and_then(unit).unwrap_or(face);
                    for c in p.iter().chain(n.iter()) {
                        out.extend_from_slice(&(*c as f32).to_le_bytes());
                    }
                    out.extend_from_slice(&colour);
                }
                if opaque {
                    opaque_corners = opaque_corners.saturating_add(3);
                }
            }
        }
    }
    let count = u32::try_from(out.len() / STRIDE).unwrap_or(u32::MAX);
    (out, count, opaque_corners)
}

fn sub(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

fn cross(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

fn unit(v: [f64; 3]) -> Option<[f64; 3]> {
    let l = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt();
    (l.is_finite() && l > 0.0).then(|| [v[0] / l, v[1] / l, v[2] / l])
}

#[uniffi::export]
impl Model3dView {
    pub fn info(&self) -> Model3dInfo {
        self.info.clone()
    }

    /// The triangles for the GPU, built on each call (the app asks once per opened model).
    pub fn mesh(&self) -> Result<Model3dMesh, MobileError> {
        catch_panic("model_3d_mesh", || {
            let (bytes, vertex_count, opaque_vertex_count) = gpu_mesh(&self.meshes);
            Ok(Model3dMesh { vertices: bytes.into(), vertex_count, opaque_vertex_count })
        })
    }

    /// The camera for a picture `width` by `height`.
    pub fn camera(&self, width: u32, height: u32) -> Result<Model3dCamera, MobileError> {
        let camera = self.camera_of(f64::from(width.max(1)) / f64::from(height.max(1)))?;
        let distance = sub(camera.target, camera.eye).iter().map(|x| x * x).sum::<f64>().sqrt();
        let centre = self.bounds.centre();
        let to_centre = sub(centre, camera.eye).iter().map(|x| x * x).sum::<f64>().sqrt();
        let r = self.bounds.radius().max(1e-9);
        let far = (to_centre + r) * 1.01;
        let near = (to_centre - r).max(far / 10_000.0).max(distance / 10_000.0);
        let (fov_y, ortho_height) = match camera.projection {
            Projection::Perspective { fov_y } => (fov_y as f32, 0.0),
            Projection::Orthographic { height } => (0.0, height as f32),
        };
        Ok(Model3dCamera {
            eye: v32(camera.eye),
            target: v32(camera.target),
            up: v32(camera.up),
            fov_y,
            ortho_height,
            near: near as f32,
            far: far as f32,
        })
    }

    /// Turn by a finger drag of `dx`, `dy` pixels on a picture `height` pixels tall: across turns
    /// about the up axis, down tips the view.
    pub fn turn(&self, dx: f32, dy: f32, height: u32) {
        let h = f64::from(height.max(1));
        self.orbit().turn(-f64::from(dx) / h * TURN_PER_HEIGHT, f64::from(dy) / h * TURN_PER_HEIGHT);
    }

    /// Zoom by `factor` keeping the model point under (`x`, `y`) (pixels from the top-left of a
    /// `width` by `height` picture) where it is.
    pub fn zoom(&self, factor: f32, x: f32, y: f32, width: u32, height: u32) {
        let (w, h) = (f64::from(width.max(1)), f64::from(height.max(1)));
        let offset = [(f64::from(x) - w / 2.0) / h, (h / 2.0 - f64::from(y)) / h];
        self.orbit().zoom_at(&self.bounds, self.reach, w / h, f64::from(factor), offset);
    }

    /// Slide the picture by `dx`, `dy` pixels on a picture `width` by `height`.
    pub fn pan(&self, dx: f32, dy: f32, width: u32, height: u32) {
        let Ok(camera) = self.camera_of(f64::from(width.max(1)) / f64::from(height.max(1))) else { return };
        let visible = match camera.projection {
            Projection::Orthographic { height } => height,
            Projection::Perspective { fov_y } => {
                2.0 * sub(camera.eye, camera.target).iter().map(|x| x * x).sum::<f64>().sqrt() * (fov_y.min(179.0).to_radians() / 2.0).tan()
            }
        };
        let per_pixel = visible / f64::from(height.max(1)) / self.bounds.radius().max(1e-9);
        self.orbit().pan_by([-f64::from(dx) * per_pixel, f64::from(dy) * per_pixel]);
    }

    /// Show the model from a named side: `iso`, `front`, `right`, `top`, `back`, or `home` for
    /// the view it opened on.
    pub fn show_view(&self, name: String) {
        let mut orbit = self.orbit();
        if name == "home" {
            *orbit = self.start;
        } else if let Some(view) = NamedView::from_token(&name) {
            *orbit = Orbit::named(view, orbit.perspective(), Upright::default());
        }
    }

    /// A frame drawn on the CPU, premultiplied RGBA over `background` (straight RGBA).
    pub fn render(&self, width: u32, height: u32, background: Vec<u8>) -> Result<RenderedImage, MobileError> {
        catch_panic("model_3d_render", || {
            let camera = self.camera_of(f64::from(width.max(1)) / f64::from(height.max(1)))?;
            let background = <[u8; 4]>::try_from(background.as_slice()).unwrap_or([255, 255, 255, 255]);
            let image = render(&self.meshes, &camera, &RenderOptions { width, height, background, ..RenderOptions::default() })
                .map_err(|e| MobileError::Command(e.to_string()))?;
            let mut rgba = image.rgba;
            for px in rgba.chunks_exact_mut(4) {
                let a = u16::from(px[3]);
                for c in &mut px[..3] {
                    *c = u8::try_from((u16::from(*c) * a + 127) / 255).unwrap_or(u8::MAX);
                }
            }
            Ok(RenderedImage { width: image.width, height: image.height, rgba: rgba.into() })
        })
    }
}

#[uniffi::export]
impl MobileSession {
    /// The 3D models on page `page` of document `doc`.
    pub fn models_3d(&self, doc: u64, page: u32) -> Result<Vec<Model3dSpot>, MobileError> {
        self.with_doc(doc, |d| {
            let page = page as usize;
            let Some(p) = d.info.pages.get(page) else { return Vec::new() };
            d.model_3d_annotations(page)
                .unwrap_or_default()
                .into_iter()
                .filter_map(|index| {
                    let scene = d.model_3d_scene(page, index).ok()?;
                    let format = d.model_3d(page, index).map(|m| format_name(m.kind).to_owned()).unwrap_or_else(|_| "unknown".into());
                    let r = scene.rect.map(|x| x as f32);
                    Some(Model3dSpot { index: u32::try_from(index).ok()?, rect: view_rect(p, r), format })
                })
                .collect()
        })
    }

    /// Read and assemble the model of the 3D annotation at `/Annots` position `index` on `page`.
    pub fn open_model_3d(&self, doc: u64, page: u32, index: u32) -> Result<Arc<Model3dView>, MobileError> {
        let (model, view, script) = self.with_doc_in(doc, |session, d| {
            let (page, index) = (page as usize, index as usize);
            let model = d.model_3d(page, index).map_err(MobileError::Command)?;
            let view = d.model_3d_scene(page, index).ok().and_then(|s| s.view);
            // A model's script runs only while JavaScript is on, as form scripts do (#1167).
            let script = session
                .javascript()
                .then(|| d.model_3d_script(page, index).ok().flatten())
                .flatten()
                .map(|source| Model3dScript { source, views: d.model_3d_views(page, index).unwrap_or_default() });
            Ok::<_, MobileError>((model, view, script))
        })??;
        catch_panic("open_model_3d", || {
            let view = Model3dView::scripted(model, view, script)?;
            let i = &view.info;
            log::info!(
                "model_3d_opened format={} bytes={} meshes={} triangles={} read_ms={} assemble_ms={} file_view={} view={:?}",
                i.format,
                i.model_bytes,
                i.meshes,
                i.triangles,
                i.read_ms,
                i.assemble_ms,
                i.file_view,
                i.view_name
            );
            if let Some(s) = &i.script {
                log::info!(
                    "model_3d_script camera={} background={} light={:?} render={:?} hidden_nodes={} run_ms={} error={:?}",
                    s.camera,
                    s.background,
                    s.light_scheme,
                    s.render_mode,
                    s.hidden_nodes.len(),
                    s.run_ms,
                    s.error
                );
            }
            Ok(Arc::new(view))
        })
    }
}

#[cfg(test)]
#[path = "model3d_tests.rs"]
mod tests;

#[cfg(test)]
#[path = "model3d_script_tests.rs"]
mod script_tests;
