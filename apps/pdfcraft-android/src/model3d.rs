//! 3D models inside PDFs (#1161): the PRC models of a page's 3D annotations, read by the
//! engine, assembled by `pdfcraft-prc-render` and handed to the app to draw and turn.
//!
//! The app draws the triangles with OpenGL ES; the orbit (turn, zoom about a point, pan, named
//! views) is `pdfcraft-prc-render`'s, so the app only turns finger moves into its calls and asks
//! for the camera. [`Model3dView::render`] draws a frame on the CPU with the same renderer, for
//! tests and for a phone without OpenGL ES 3.

use std::sync::{Arc, Mutex, PoisonError};
use std::time::Instant;

use std::collections::HashMap;

use craft_prc::{Finish, ModelNode, Placement, PrcFile, Rgba, Tessellation};
use pdfcraft_engine::js::Limits;
use pdfcraft_engine::model3d::{
    Activate3d, Camera3d, Deactivate3d, MAX_3D_NODES, Model3dKind, Node3d, NodeChange3d, Scene3dOutcome, Scene3dSetup, View3d, View3dChoice, run_3d_script,
};
use pdfcraft_prc_render::nav::{FrameAxis, NamedView, Orbit, Upright, reach};
use pdfcraft_prc_render::{
    Bounds, Camera, MAX_ASSEMBLED_TRIANGLES, MAX_ASSEMBLED_VERTICES, Projection, RenderOptions, WorldMesh, assemble, place, render,
};

use crate::{MobileError, MobileSession, RenderedImage, catch_panic, view_rect};

/// A 3D model on a page, where the viewer offers to open it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dSpot {
    /// The annotation's position in the page's `/Annots`, for [`MobileSession::open_model_3d`].
    pub index: u32,
    /// Its box in page view points, top-left origin: `x0, y0, x1, y1`.
    pub rect: Vec<f32>,
    /// `PRC` or `U3D`.
    pub format: String,
    /// The box the live model is drawn in on the page (#1180), page view points like `rect`:
    /// the annotation's `/3DB` view box, else `rect`.
    pub view_box: Vec<f32>,
    /// When the model comes alive on the page: `click` (when tapped), `page_open` or
    /// `page_visible`.
    pub activate: String,
    /// When it goes back to its picture: `click` (when closed), `page_close` or `page_hidden`.
    pub deactivate: String,
    /// Whether the reader may turn it (`/3DI`).
    pub interactive: bool,
    /// Whether its toolbar shows while it is alive.
    pub toolbar: bool,
    /// Whether the parts list shows while it is alive.
    pub parts_pane: bool,
    /// Whether the page shows through its background.
    pub transparent: bool,
    /// Whether the file asks for it in its own window rather than in the page.
    pub windowed: bool,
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
    /// A PRC mesh or face could not be reconstructed, before applying the display budget.
    pub geometry_incomplete: bool,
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

/// What a 3D model's `/OnInstantiate` JavaScript set up (#1167): the camera, background,
/// parts, lighting and render mode it chose are applied over the file view's.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dScriptInfo {
    /// Whether the first frame uses the camera the script placed.
    pub camera: bool,
    /// Whether the background is the script's.
    pub background: bool,
    pub light_scheme: Option<String>,
    pub render_mode: Option<String>,
    /// Parts the script hid.
    pub hidden_nodes: Vec<String>,
    /// Why the script stopped early, when it did; what it set up before is kept.
    pub error: Option<String>,
    pub run_ms: u32,
}

/// A 3D model's `/OnInstantiate` script and every view of its stream (`/VA`, in place, `None`
/// for one this reader can't place), which the script can show by index or name.
pub(crate) struct Model3dScript {
    pub(crate) source: String,
    pub(crate) views: Vec<Option<View3d>>,
}

/// One part of the model tree (#1163), as the parts list shows it.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Model3dNode {
    /// The name to show: the part's name, or `part N` when it has none.
    pub name: String,
    /// Index of the parent in [`Model3dView::nodes`]; `None` for a root.
    pub parent: Option<u32>,
    pub depth: u32,
    /// Whether it (or something under it) has triangles to draw, so a switch does something.
    pub draws: bool,
    /// Whether it is shown now. A shown part whose parent is hidden is still not drawn.
    pub shown: bool,
    /// One instance under a group of same-named parts (the list numbers them).
    pub instance: bool,
}

/// One opened model: its triangles in world space and the orbit the viewer turns.
#[derive(uniffi::Object)]
pub struct Model3dView {
    meshes: Vec<WorldMesh>,
    /// Per mesh, the placement it draws (index into `PrcFile::placements`), so the tree's
    /// placement ranges find a part's meshes.
    placement_of: Vec<usize>,
    placements: usize,
    tree: Vec<PartNode>,
    /// The model's wires (#1176), drawn as lines.
    wires: Vec<PlacedWire>,
    /// The parts' state: shown or hidden, and opacity, per tree node.
    parts: Mutex<Parts>,
    /// The file's saved views (`/VA`).
    views: Vec<View3d>,
    /// How view node names name single parts.
    ids: NodeIds,
    /// The parts state the model opened with (the file view's `/NA`), for `home`.
    start_parts: Parts,
    bounds: Bounds,
    reach: f64,
    start: Orbit,
    orbit: Mutex<Orbit>,
    info: Model3dInfo,
    /// The lighting and render mode (#1164), and those the model opened with.
    look: Mutex<look::Look>,
    start_look: look::Look,
    artwork_lights: Vec<([f64; 3], [f64; 3])>,
    /// Each mesh's material glow, shine and picture (#1164).
    finishes: finish::Finishes,
    /// Cross sections and measuring (#1165).
    extras: tools::Extras,
    /// The model's markups (PMI, #1177) and which are shown.
    markup: crate::model3d_markup::Markups,
    /// What a U3D scene adds: lines, points and motions (#1183).
    u3d: Option<u3d::U3dExtras>,
}

/// How far a drag across the whole picture height turns the model.
const TURN_PER_HEIGHT: f64 = std::f64::consts::PI;

impl Model3dView {
    fn new(model: pdfcraft_engine::model3d::Model3d, view: Option<View3d>, views: Vec<View3d>) -> Result<Self, MobileError> {
        Self::scripted(model, view, views, None)
    }

    /// As [`Self::new`], then running the model's `/OnInstantiate` `script` for the view it sets
    /// up (#1167).
    pub(crate) fn scripted(
        model: pdfcraft_engine::model3d::Model3d,
        view: Option<View3d>,
        views: Vec<View3d>,
        script: Option<Model3dScript>,
    ) -> Result<Self, MobileError> {
        let format = format_name(model.kind).to_owned();
        let model_bytes = model.data.len() as u64;
        let mut timings = None;
        let mut markup = crate::model3d_markup::Markups::default();
        let mut extras = tools::Extras::without_units();
        let mut u3d_extras = None;
        let t = Instant::now();
        let finishes;
        let Assembled { meshes, placement_of, placements, tree, wires, geometry_incomplete, .. } = if model.kind == Model3dKind::U3d {
            // A U3D scene is read and placed in one pass (#1166); each placed node is a part.
            let (meshes, pictures, more) =
                u3d::read(&model.data).map_err(|e| MobileError::Command(format!("The 3D model (U3D) could not be read: {e}")))?;
            u3d_extras = Some(more);
            // U3D pictures over the meshes (#1183)
            finishes = pictures;
            u3d::parts(meshes)
        } else {
            let prc = craft_prc::PrcFile::parse(&model.data).map_err(|e| MobileError::Command(format!("The 3D model could not be read: {e}")))?;
            let read_ms = millis(t);
            let t = Instant::now();
            let mut assembled = assemble_parts(&prc).map_err(|e| MobileError::Command(format!("The 3D model could not be read: {e}")))?;
            extras = tools::Extras::new(&prc);
            markup = crate::model3d_markup::Markups::of(&prc);
            // PRC materials: glow, shine and pictures per mesh (#1164).
            finishes = finish::Finishes::new(&prc, std::mem::take(&mut assembled.finishes));
            timings = Some((read_ms, millis(t)));
            assembled
        };
        let (read_ms, assemble_ms) = timings.unwrap_or((millis(t), 0));
        // U3D lines and points count towards the model's size too.
        let frame = u3d_extras.as_ref().map(u3d::U3dExtras::frame).unwrap_or_default();
        // PRC wires (#1176) count towards it too.
        let bounds = with_wires(u3d::union(Bounds::of(&meshes), Bounds::of(&frame)), &wires)
            .ok_or_else(|| MobileError::Command("The 3D model has nothing to draw.".into()))?;
        // a model of lines alone reaches as far as its box
        let reach = if meshes.is_empty() && frame.is_empty() { bounds.radius() } else { reach(&meshes, &bounds).max(reach(&frame, &bounds)) };
        let triangles = meshes.iter().map(|m| m.mesh.triangles.len() as u64).sum();
        let from_file = view.as_ref().and_then(|v| file_orbit(v, &bounds, reach));
        let file_view = from_file.is_some();
        let mut start = from_file.unwrap_or_else(|| Orbit::named(NamedView::Isometric, true, Upright::default()));
        let mut background = view.as_ref().and_then(|v| v.background);
        let script_views = script.as_ref().map(|s| s.views.clone()).unwrap_or_default();
        let scripted = script.map(|script| {
            let t = Instant::now();
            let names = tree.iter().filter_map(|n| n.name.clone()).collect::<std::collections::BTreeSet<_>>();
            let out =
                run_script(&script, names.into_iter().collect(), start, view.as_ref().and_then(|v| v.projection_axis), background, &bounds, reach);
            let camera = out.camera.as_ref().and_then(|c| scripted_orbit(c, &bounds, reach));
            if let Some(orbit) = camera {
                start = orbit;
            }
            if out.background.is_some() {
                background = out.background;
            }
            (out, camera.is_some(), millis(t))
        });
        let info = Model3dInfo {
            format,
            model_bytes,
            meshes: u32::try_from(meshes.len()).unwrap_or(u32::MAX),
            triangles,
            geometry_incomplete,
            view_name: view.as_ref().and_then(|v| v.name.clone()),
            file_view,
            background: background.map(|c| c.map(|x| x.clamp(0.0, 1.0) as f32).to_vec()),
            read_ms,
            assemble_ms,
            script: scripted.as_ref().map(|(out, camera, run_ms)| Model3dScriptInfo {
                camera: *camera,
                background: out.background.is_some(),
                light_scheme: out.light_scheme.clone(),
                render_mode: out.render_mode.clone(),
                hidden_nodes: out.nodes.iter().filter(|n| !n.visible).map(|n| n.name.clone()).collect(),
                error: out.error.clone(),
                run_ms: *run_ms,
            }),
        };
        // the view the script showed with runtime.setView, in place of the file's (#1198)
        let shown = scripted.as_ref().and_then(|(out, _, _)| out.view).and_then(|i| script_views.get(i).cloned().flatten());
        let opening = shown.as_ref().or(view.as_ref());
        let mut start_look = look::Look::of_view(opening);
        // the lighting and render mode the script chose, over the file view's (#1167)
        if let Some((out, _, _)) = &scripted {
            start_look = start_look.scripted(out.light_scheme.as_deref(), out.render_mode.as_deref());
        }
        let ids = NodeIds::fit(&tree, &view.iter().chain(&views).collect::<Vec<_>>());
        let mut start_parts = Parts::new(&tree);
        if let Some(v) = shown.as_ref().or(view.as_ref().filter(|_| file_view)) {
            start_parts.apply(&tree, &ids, v);
            markup.set_initial_view(v);
        }
        // the parts the script showed, hid or faded, over the file view's (#1167)
        if let Some((out, _, _)) = scripted.as_ref().filter(|(out, _, _)| !out.nodes.is_empty()) {
            start_parts.apply(&tree, &ids, &script_parts(&out.nodes));
        }
        Ok(Model3dView {
            meshes,
            placement_of,
            placements,
            parts: Mutex::new(start_parts.clone()),
            start_parts,
            ids,
            tree,
            wires,
            views,
            bounds,
            reach,
            start,
            orbit: Mutex::new(start),
            info,
            look: Mutex::new(start_look.clone()),
            start_look,
            artwork_lights: scripted.map(|(out, _, _)| out.lights).unwrap_or_default(),
            finishes,
            extras,
            u3d: u3d_extras,
            markup,
        })
    }

    fn orbit(&self) -> std::sync::MutexGuard<'_, Orbit> {
        self.orbit.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn parts(&self) -> std::sync::MutexGuard<'_, Parts> {
        self.parts.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// The meshes drawn now, each with the opacity its part is shown at (moved where a U3D
    /// animation has them now).
    fn drawn(&self) -> Vec<(std::borrow::Cow<'_, WorldMesh>, f64)> {
        let (on, alpha) = self.parts().per_placement(&self.tree, self.placements);
        self.meshes
            .iter()
            .enumerate()
            .zip(&self.placement_of)
            .filter(|(_, p)| on.get(**p).copied().unwrap_or(true))
            .map(|((i, m), p)| {
                let m = self.u3d.as_ref().map_or(std::borrow::Cow::Borrowed(m), |u| u.mesh_now(i, m));
                (m, alpha.get(*p).copied().unwrap_or(1.0))
            })
            .collect()
    }

    /// The indices into `meshes` of the shown parts' meshes (#1164: lines, boxes and materials
    /// follow the parts list).
    fn shown(&self) -> Vec<usize> {
        let (on, _) = self.parts().per_placement(&self.tree, self.placements);
        self.placement_of.iter().enumerate().filter(|(_, p)| on.get(**p).copied().unwrap_or(true)).map(|(i, _)| i).collect()
    }

    fn camera_of(&self, aspect: f64) -> Result<Camera, MobileError> {
        let aspect = if aspect.is_finite() && aspect > 0.0 { aspect } else { 1.0 };
        self.orbit().camera(&self.bounds, self.reach, aspect).map_err(|e| MobileError::Command(e.to_string()))
    }
}

/// The orbit that shows `view`'s camera exactly: looking along the camera's z axis, its y axis
/// up, anchored at its centre of orbit (or the model's centre when the view gives none).
/// The parts a script showed, hid or faded, as a view's node list, for [`Parts::apply`].
fn script_parts(nodes: &[NodeChange3d]) -> View3d {
    let nodes = nodes.iter().map(|n| Node3d { name: n.name.clone(), visible: Some(n.visible), opacity: Some(n.opacity) }).collect();
    View3d {
        name: None,
        c2w: [0.0; 12],
        orbit_distance: None,
        fov: None,
        orthographic: false,
        projection_axis: None,
        ortho_span: None,
        background: None,
        nodes,
        lighting: None,
        render_mode: None,
    }
}

/// `camera` as the 3D script interface takes it.
fn script_camera(camera: &Camera, projection_axis: Option<&'static str>) -> Camera3d {
    let (fov, view_plane_size) = match camera.projection {
        Projection::Perspective { fov_y } => (Some(fov_y.to_radians()), None),
        Projection::Orthographic { height } => (None, Some(height)),
    };
    Camera3d { projection_axis, position: camera.eye, target: camera.target, up: camera.up, fov, view_plane_size }
}

/// Run `script` from the view `start` shows, with the model's part names `nodes` (#1167).
fn run_script(
    script: &Model3dScript,
    nodes: Vec<String>,
    start: Orbit,
    axis: Option<&'static str>,
    background: Option<[f64; 3]>,
    bounds: &Bounds,
    reach: f64,
) -> Scene3dOutcome {
    let camera_of = |orbit: Orbit, binding| orbit.camera(bounds, reach, 1.0).ok().map(|c| script_camera(&c, binding));
    let Some(camera) = camera_of(start, axis) else {
        return Scene3dOutcome { error: Some("the view the model opens on could not be placed".into()), ..Scene3dOutcome::default() };
    };
    let views = script
        .views
        .iter()
        .map(|v| View3dChoice {
            name: v.as_ref().and_then(|v| v.name.clone()),
            camera: v.as_ref().and_then(|v| camera_of(file_orbit(v, bounds, reach)?, v.projection_axis)),
            background: v.as_ref().and_then(|v| v.background),
        })
        .collect();
    let nodes = nodes.into_iter().take(MAX_3D_NODES).collect();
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
    let view = View3d {
        name: None,
        c2w,
        orbit_distance: Some(distance),
        fov: c.fov.map(f64::to_degrees),
        orthographic: c.fov.is_none(),
        projection_axis: c.projection_axis,
        ortho_span: c.view_plane_size,
        background: None,
        nodes: Vec::new(),
        lighting: None,
        render_mode: None,
    };
    file_orbit(&view, bounds, reach)
}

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
    let axis = match view.projection_axis {
        Some("Min") => FrameAxis::Shorter,
        Some("Max") => FrameAxis::Longer,
        Some("W") => FrameAxis::Width,
        _ => FrameAxis::Height,
    };
    let projection = match view.ortho_span {
        Some(height) if view.orthographic => Projection::Orthographic { height },
        _ => Projection::Perspective { fov_y: view.fov.unwrap_or(30.0) },
    };
    let camera = Camera { eye, target, up, projection };
    orbit.anchor_view(&camera, target, axis).then_some(orbit)?;
    // a view the orbit can't frame falls back to the fitted one
    orbit.camera(bounds, reach, 1.0).ok().map(|_| orbit)
}

/// What [`assemble_parts`] gives: the meshes, each one's placement, and the tree that
/// attributes placements to parts.
struct Assembled {
    geometry_incomplete: bool,
    meshes: Vec<WorldMesh>,
    /// Each mesh's material glow, shine and picture (#1164).
    finishes: Vec<Finish>,
    placement_of: Vec<usize>,
    placements: usize,
    tree: Vec<PartNode>,
    wires: Vec<PlacedWire>,
}

/// One polyline of a `TESS_3D_Wire` (#1176), in world coordinates, with its points' colours
/// (empty: the default line colour) and the placement it belongs to.
#[derive(Debug, Clone, PartialEq)]
struct PlacedWire {
    placement: usize,
    points: Vec<[f64; 3]>,
    colours: Vec<[u8; 4]>,
}

/// The polylines of `wire` moved into the world by `matrix`, for placement `placement`; a wire
/// without stored colours takes `colour`.
/// `bounds` grown to hold every finite wire point.
fn with_wires(bounds: Option<Bounds>, wires: &[PlacedWire]) -> Option<Bounds> {
    let mut out = bounds;
    for p in wires.iter().flat_map(|w| &w.points).filter(|p| p.iter().all(|c| c.is_finite())) {
        let b = out.get_or_insert(Bounds { min: *p, max: *p });
        for i in 0..3 {
            b.min[i] = b.min[i].min(p[i]);
            b.max[i] = b.max[i].max(p[i]);
        }
    }
    out
}

/// GPU corners of the shown wires' segments, two per segment, laid out as [`Model3dMesh`]
/// with a zero normal (lines are not lit).
fn wire_corners(wires: &[PlacedWire], on: &[bool], alpha: &[f64]) -> Vec<u8> {
    let mut out = Vec::new();
    for w in wires {
        if !on.get(w.placement).copied().unwrap_or(true) {
            continue;
        }
        let fade = alpha.get(w.placement).copied().unwrap_or(1.0);
        for (k, pair) in w.points.windows(2).enumerate() {
            if pair.iter().any(|p| p.iter().any(|c| !c.is_finite())) {
                continue;
            }
            for (j, p) in pair.iter().enumerate() {
                let mut colour = w.colours.get(k + j).copied().unwrap_or(LINE_COLOUR);
                colour[3] = faded(colour[3], fade);
                for c in p.iter().chain(&[0.0; 3]) {
                    out.extend_from_slice(&(*c as f32).to_le_bytes());
                }
                out.extend_from_slice(&colour);
            }
        }
    }
    out
}

/// The colour of a wire that stores none: near black, as Acrobat draws them.
const LINE_COLOUR: [u8; 4] = [32, 33, 36, 255];

fn place_wire(wire: &craft_prc::WireTessellation, matrix: &craft_prc::Matrix, colour: Option<[u8; 4]>, placement: usize) -> Vec<PlacedWire> {
    wire.polylines
        .iter()
        .enumerate()
        .filter(|(_, line)| line.len() >= 2)
        .map(|(i, line)| PlacedWire {
            placement,
            points: line.iter().map(|&p| matrix.transform_point(p)).collect(),
            colours: wire.colours.get(i).cloned().filter(|c| c.len() == line.len()).unwrap_or_else(|| colour.map(|c| vec![c; line.len()]).unwrap_or_default()),
        })
        .collect()
}

/// One entry of the parts list: a product occurrence of the PRC tree, or a named
/// representation set or item under one, with the placements it draws.
#[derive(Debug, Clone, PartialEq)]
struct PartNode {
    name: Option<String>,
    /// A representation set's or item's PRC unique identifier; `None` for an occurrence.
    uid: Option<u32>,
    /// Item identifiers are local to a PRC file structure.
    structure: Option<craft_prc::UniqueId>,
    /// Product occurrences (310) have their own ids, separate from item groups.
    occurrence_uid: Option<u32>,
    parent: Option<usize>,
    depth: usize,
    /// Indices into the placements, ascending.
    placements: Vec<usize>,
}

/// The parts list: the occurrence tree, then under each occurrence the named sets and items
/// its placements come from, each name a group holding its instances; parents always before
/// their children.
fn part_nodes(prc: &PrcFile, tree: &[ModelNode], placements: &[Placement]) -> Vec<PartNode> {
    let mut out: Vec<PartNode> = tree
        .iter()
        .map(|n| PartNode {
            name: n.name.clone(),
            uid: None,
            structure: prc.file_structures.get(n.file_structure).map(|fs| fs.id),
            occurrence_uid: Some(n.uid),
            parent: n.parent,
            depth: n.depth,
            placements: n.placements.clone().collect(),
        })
        .collect();
    let mut children = HashMap::new();
    for (p, placement) in placements.iter().enumerate() {
        if placement.names.is_empty() {
            continue;
        }
        // the deepest occurrence drawing it: the tree is depth first, so the last one listed
        let mut parent = tree.iter().rposition(|n| n.placements.contains(&p));
        for (name, uid) in &placement.names {
            // a group per name (a building has hundreds of same-named walls), then the instance
            for key in [None, Some(*uid)] {
                let depth = parent.map_or(0, |i| out[i].depth + 1);
                let next = out.len();
                let structure = key.and_then(|_| prc.file_structures.get(placement.file_structure)).map(|fs| fs.id);
                let i = *children.entry((parent, name.clone(), key, structure)).or_insert(next);
                if i == next {
                    out.push(PartNode { name: Some(name.clone()), uid: key, structure, occurrence_uid: None, parent, depth, placements: Vec::new() });
                }
                out[i].placements.push(p);
                parent = Some(i);
            }
        }
    }
    out
}

/// [`assemble`], keeping which placement each mesh came from so the model tree can show and
/// hide parts. A file with no tree is assembled as before, each mesh its own placement.
fn assemble_parts(prc: &PrcFile) -> Result<Assembled, String> {
    let mut geometry_incomplete = false;
    if !prc.stores_tree() {
        let meshes = assemble(prc).map_err(|e| e.to_string())?;
        let placement_of: Vec<usize> = (0..meshes.len()).collect();
        // a file with no tree draws its wires where they are, as `assemble` does its meshes
        let mut wires = Vec::new();
        for fs in &prc.file_structures {
            for t in fs.tessellations().map_err(|e| e.to_string())? {
                geometry_incomplete |= matches!(t, Tessellation::Compressed { .. });
                if let Tessellation::Wire(w) = t {
                    wires.extend(place_wire(&w, &craft_prc::Matrix::IDENTITY, None, usize::MAX));
                }
            }
        }
        let finishes = vec![Finish::default(); meshes.len()];
        return Ok(Assembled { geometry_incomplete, placements: meshes.len(), meshes, finishes, placement_of, tree: Vec::new(), wires });
    }
    let (mut triangles, mut vertices) = (0usize, 0usize);
    let mut spend = |m: &craft_prc::TriangleMesh| -> Result<(), String> {
        triangles = triangles.saturating_add(m.triangles.len());
        vertices = vertices.saturating_add(m.positions.len() + m.normals.len() + m.uvs.len());
        if triangles > MAX_ASSEMBLED_TRIANGLES || vertices > MAX_ASSEMBLED_VERTICES {
            return Err("the model has too many triangles".into());
        }
        Ok(())
    };
    let mut decoded = Vec::with_capacity(prc.file_structures.len());
    for fs in &prc.file_structures {
        let t = fs.tessellations().map_err(|e| e.to_string())?;
        for m in t.iter().filter_map(as_mesh) {
            spend(m)?;
        }
        decoded.push(t);
    }
    // Parts stored only as exact geometry (B-rep, #1178) are listed too, and cut into
    // triangles below.
    let (placements, nodes) = prc.placements_with_exact().map_err(|e| e.to_string())?;
    let tree = part_nodes(prc, &nodes, &placements);
    let mut exact = ExactBodies::new(prc);
    let (mut triangles, mut vertices) = (0usize, 0usize);
    let mut meshes = Vec::new();
    let mut placement_of = Vec::new();
    let mut wires = Vec::new();
    let mut finishes = Vec::new();
    for (i, p) in placements.iter().enumerate() {
        let cut;
        let mesh = if p.tessellation == usize::MAX {
            let Some(m) = p.exact.and_then(|(c, b)| exact.mesh(p.file_structure, c, b)) else {
                geometry_incomplete = true;
                continue;
            };
            cut = m;
            &*cut
        } else {
            let Some(t) = decoded.get(p.file_structure).and_then(|t| t.get(p.tessellation)) else {
                return Err(format!("tessellation {} of file structure {}, which has none by that index", p.tessellation, p.file_structure));
            };
            if let Tessellation::Wire(w) = t {
                vertices = vertices.saturating_add(w.polylines.iter().map(Vec::len).sum());
                if vertices > MAX_ASSEMBLED_VERTICES {
                    return Err("the model has too many points".into());
                }
                wires.extend(place_wire(w, &p.matrix, p.colour.map(rgba_bytes), i));
                continue;
            }
            let Some(mesh) = as_mesh(t) else {
                geometry_incomplete |= matches!(t, Tessellation::Compressed { .. });
                continue;
            };
            mesh
        };
        triangles = triangles.saturating_add(mesh.triangles.len());
        vertices = vertices.saturating_add(mesh.positions.len() + mesh.normals.len() + mesh.uvs.len());
        if triangles > MAX_ASSEMBLED_TRIANGLES || vertices > MAX_ASSEMBLED_VERTICES {
            return Err("the model has too many triangles".into());
        }
        let colours = p.triangle_colours(mesh).map(|c| c.into_iter().map(|c| c.map(rgba_bytes)).collect());
        meshes.push(place(mesh, &p.matrix, p.colour.map(rgba_bytes), colours));
        placement_of.push(i);
        finishes.push(p.finish());
    }
    Ok(Assembled { geometry_incomplete: geometry_incomplete || exact.incomplete, meshes, finishes, placement_of, placements: placements.len(), tree, wires })
}

/// The bodies of exact geometry (#1178) the model's parts name, each file structure's section
/// read the first time it is needed and each body cut once, within one triangle allowance.
struct ExactBodies<'a> {
    prc: &'a PrcFile,
    sections: HashMap<usize, Option<pdfcraft_prc_brep::ExactGeometry>>,
    cut: HashMap<(usize, u32, u32), Option<Arc<craft_prc::TriangleMesh>>>,
    allowance: usize,
    incomplete: bool,
}

impl<'a> ExactBodies<'a> {
    fn new(prc: &'a PrcFile) -> Self {
        Self { prc, sections: HashMap::new(), cut: HashMap::new(), allowance: pdfcraft_prc_brep::MAX_BREP_TRIANGLES, incomplete: false }
    }

    /// Body `body` of context `context` of structure `fs`, cut into triangles; `None` when it
    /// cannot be read or drawn.
    fn mesh(&mut self, fs: usize, context: u32, body: u32) -> Option<Arc<craft_prc::TriangleMesh>> {
        if let Some(m) = self.cut.get(&(fs, context, body)) {
            return m.clone();
        }
        let prc = self.prc;
        let section = self.sections.entry(fs).or_insert_with(|| prc.file_structures.get(fs).and_then(|s| pdfcraft_prc_brep::ExactGeometry::read(s).ok()));
        let result = section.as_ref().and_then(|g| g.body_mesh(context, body, &mut self.allowance));
        self.incomplete |= result.as_ref().is_some_and(|m| m.faces_missing > 0);
        let m = result.filter(|m| !m.mesh.triangles.is_empty()).map(|m| Arc::new(m.mesh));
        self.cut.insert((fs, context, body), m.clone());
        m
    }
}

fn as_mesh(t: &Tessellation) -> Option<&craft_prc::TriangleMesh> {
    match t {
        Tessellation::Mesh(m) => Some(m),
        _ => None,
    }
}

/// A 0..1 colour as straight-RGBA bytes, as `pdfcraft-prc-render` turns them.
fn rgba_bytes(c: Rgba) -> [u8; 4] {
    [c.r, c.g, c.b, c.a].map(|v| (f64::from(v).clamp(0.0, 1.0) * 255.0).round().clamp(0.0, 255.0) as u8)
}

/// `alpha` faded by a part's opacity.
fn faded(alpha: u8, opacity: f64) -> u8 {
    if opacity >= 1.0 {
        return alpha;
    }
    (f64::from(alpha) * opacity.clamp(0.0, 1.0)).round().clamp(0.0, 255.0) as u8
}

/// Some writers suffix a view node name with a hex-encoded PRC reference path.
/// The first reference names the item, followed by its assembly context. Read
/// the item and its immediate owner (six unsigned integers apiece, each
/// record padded to the next byte). Ignore the rest of a longer path.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct PrcNodeRef {
    pub(crate) structure: craft_prc::UniqueId,
    pub(crate) kind: u32,
    pub(crate) uid: u32,
    owner: Option<(craft_prc::UniqueId, u32)>,
}

impl PrcNodeRef {
    pub(crate) fn parse(name: &str) -> Option<Self> {
        let (_, hex) = name.rsplit_once('.')?;
        if !hex.len().is_multiple_of(2) || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
            return None;
        }
        let mut bytes = [0u8; 56];
        let len = bytes.len().min(hex.len() / 2);
        for (b, pair) in bytes.iter_mut().zip(hex.as_bytes().chunks_exact(2)) {
            *b = u8::from_str_radix(std::str::from_utf8(pair).ok()?, 16).ok()?;
        }
        let (mut first, used) = Self::record(&bytes[..len])?;
        if let Some((owner, _)) = Self::record(bytes.get(used..len)?).filter(|(r, _)| r.kind == 310) {
            first.owner = Some((owner.structure, owner.uid));
        }
        Some(first)
    }

    fn record(bytes: &[u8]) -> Option<(Self, usize)> {
        let mut input = craft_prc::BitReader::new(bytes);
        let mut read = || input.unsigned_integer().ok();
        let structure = craft_prc::UniqueId([read()?, read()?, read()?, read()?]);
        if structure == craft_prc::UniqueId::default() {
            return None;
        }
        let record = Self { structure, kind: read()?, uid: read()?, owner: None };
        Some((record, input.position().div_ceil(8)))
    }

    fn matches_item(self, node: &PartNode, tree: &[PartNode]) -> bool {
        if node.structure != Some(self.structure) || node.uid != Some(self.uid) {
            return false;
        }
        let Some((structure, uid)) = self.owner else { return true };
        let mut parent = node.parent;
        while let Some(p) = parent.and_then(|i| tree.get(i)) {
            if let Some(id) = p.occurrence_uid {
                return id == uid && p.structure == Some(structure);
            }
            parent = p.parent;
        }
        false
    }
}

/// The parts' switches: per tree node, shown or hidden and the opacity a view sets.
#[derive(Debug, Clone, PartialEq)]
struct Parts {
    shown: Vec<bool>,
    opacity: Vec<Option<f64>>,
}

impl Parts {
    /// Every part shown, at its own opacity.
    fn new(tree: &[PartNode]) -> Self {
        Parts { shown: vec![true; tree.len()], opacity: vec![None; tree.len()] }
    }

    /// Prefer a qualified PRC item to a name match. A missing item must not
    /// hide every other item of that name. Keep the group fallback for bare
    /// names and the older id suffixes.
    fn apply(&mut self, tree: &[PartNode], ids: &NodeIds, view: &View3d) {
        let mut occurrences = HashMap::new();
        for entry in &view.nodes {
            let reference = match PrcNodeRef::parse(&entry.name) {
                Some(r) if (232..=239).contains(&r.kind) => Some(r),
                Some(r) if r.kind == 310 => {
                    // Virtual folders for product views and PMI share the owning
                    // product's identifier. Their names distinguish them from it.
                    if let Some((name, _)) = entry.name.rsplit_once('.') {
                        occurrences.insert((r.structure, r.uid, name), entry);
                    }
                    continue;
                }
                Some(r) if matches!(r.kind, 501 | 502) => continue, // PMI views and markups
                _ => None,
            };
            let one = reference.map(|r| r.uid).or_else(|| ids.uid_of(&entry.name));
            for (i, node) in tree.iter().enumerate() {
                if node.uid != one || reference.is_some_and(|r| !r.matches_item(node, tree)) {
                    continue;
                }
                if !node.name.as_deref().is_some_and(|n| same_part(n, &entry.name)) {
                    continue;
                }
                if let Some(v) = entry.visible {
                    self.shown[i] = v;
                }
                if let Some(o) = entry.opacity {
                    self.opacity[i] = Some(o);
                }
            }
        }
        if !occurrences.is_empty() {
            self.apply_occurrences(tree, &occurrences);
        }
    }

    /// Views that isolate an assembly may hide the root and explicitly show
    /// descendants. Inherit the nearest visibility down the occurrence tree,
    /// then open only paths to visible children. A later user switch on a
    /// parent still hides its whole subtree.
    fn apply_occurrences(&mut self, tree: &[PartNode], entries: &HashMap<(craft_prc::UniqueId, u32, &str), &Node3d>) {
        for (i, node) in tree.iter().enumerate() {
            let Some(key) = node.structure.zip(node.occurrence_uid) else { continue };
            let entry = node.name.as_deref().and_then(|name| entries.get(&(key.0, key.1, name)));
            let inherited = node.parent.and_then(|p| self.shown.get(p)).copied().unwrap_or(true);
            self.shown[i] = entry.and_then(|e| e.visible).unwrap_or(self.shown[i] && inherited);
            if let Some(o) = entry.and_then(|e| e.opacity) {
                self.opacity[i] = Some(o);
            }
        }
        for (i, node) in tree.iter().enumerate().rev() {
            if node.occurrence_uid.is_some() && self.shown[i] {
                if let Some(parent) = node.parent {
                    self.shown[parent] = true;
                }
            }
        }
    }

    /// Per placement: drawn or not (every part holding it is shown), and its opacity (the
    /// innermost part that sets one).
    fn per_placement(&self, tree: &[PartNode], placements: usize) -> (Vec<bool>, Vec<f64>) {
        let mut on = vec![true; placements];
        let mut alpha = vec![1.0; placements];
        // the list holds parents before children, so a child's opacity overrides its parent's
        for (i, node) in tree.iter().enumerate() {
            let hidden = !self.shown.get(i).copied().unwrap_or(true);
            let opacity = self.opacity.get(i).copied().flatten();
            for &p in &node.placements {
                if hidden && let Some(x) = on.get_mut(p) {
                    *x = false;
                }
                if let (Some(o), Some(x)) = (opacity, alpha.get_mut(p)) {
                    *x = o;
                }
            }
        }
        (on, alpha)
    }
}

/// How the file's view node names (`/NA /N`) name single parts. Writers name a part
/// `Name.<hex>`, the hex an id built from the part's PRC unique identifier and the file's ids
/// (Tetra4D: `id × 16 + c`, then the file's id). The form isn't specified, so it is fitted: the
/// tail every name shares is dropped, the rest read as a number, and a step of 1 or 16 with an
/// offset found under which every name lands on a part of that name. When no fit holds, names
/// set every part of their name.
#[derive(Debug, Clone, Default)]
struct NodeIds {
    tail: usize,
    step: i128,
    offset: i128,
}

impl NodeIds {
    fn fit(tree: &[PartNode], views: &[&View3d]) -> Self {
        let names: Vec<&str> = views.iter().flat_map(|v| v.nodes.iter().map(|n| n.name.as_str())).collect();
        let hexes: Vec<&str> =
            names.iter().filter_map(|n| n.rsplit_once('.').map(|(_, h)| h)).filter(|h| h.bytes().all(|b| b.is_ascii_hexdigit())).collect();
        if hexes.len() < 2 {
            return NodeIds::default();
        }
        let tail = hexes.iter().skip(1).fold(hexes[0].len(), |n, h| {
            let common = hexes[0].bytes().rev().zip(h.bytes().rev()).take_while(|(a, b)| a == b).count();
            n.min(common)
        });
        let probe = NodeIds { tail, step: 1, offset: 0 };
        // (name, number) of every view name whose base names parts that carry ids
        let entries: Vec<(&str, i128)> = names
            .iter()
            .filter_map(|n| {
                let (base, _) = n.rsplit_once('.')?;
                tree.iter().any(|t| t.uid.is_some() && t.name.as_deref() == Some(base)).then_some((base, probe.number(n)?))
            })
            .collect();
        let Some(&(first, value)) = entries.first() else { return NodeIds::default() };
        for step in [16, 1] {
            for t in tree.iter().filter(|t| t.name.as_deref() == Some(first)) {
                let Some(uid) = t.uid else { continue };
                let offset = value - step * i128::from(uid);
                let fit = NodeIds { tail, step, offset };
                let lands = entries.iter().all(|&(base, v)| {
                    let u = (v - offset) / step;
                    (v - offset) % step == 0 && tree.iter().any(|t| t.name.as_deref() == Some(base) && t.uid.map(i128::from) == Some(u))
                });
                if lands {
                    return fit;
                }
            }
        }
        NodeIds::default()
    }

    /// The hex after the last dot, less the shared tail, as a number (its last 30 digits).
    fn number(&self, name: &str) -> Option<i128> {
        let (_, hex) = name.rsplit_once('.')?;
        if !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
            return None;
        }
        let own = hex.get(..hex.len().checked_sub(self.tail)?)?;
        let own = &own[own.len().saturating_sub(30)..];
        i128::from_str_radix(own, 16).ok()
    }

    /// The PRC unique identifier of the one part `name` names, when the fit says.
    fn uid_of(&self, name: &str) -> Option<u32> {
        if self.step == 0 {
            return None;
        }
        let v = self.number(name)? - self.offset;
        (v % self.step == 0).then(|| u32::try_from(v / self.step).ok()).flatten()
    }
}

/// Whether a part named `tree_name` in the PRC data is the one a view's `/NA` entry names.
/// Writers add the part's unique id after a dot (`Wall.1a2b3c`) on one side or the other.
fn same_part(tree_name: &str, view_name: &str) -> bool {
    tree_name == view_name || without_id(tree_name) == without_id(view_name)
}

fn without_id(name: &str) -> &str {
    match name.rsplit_once('.') {
        Some((base, id)) if !base.is_empty() && id.len() >= 4 && id.bytes().all(|b| b.is_ascii_hexdigit()) => base,
        _ => name,
    }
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
fn gpu_mesh(meshes: &[(&WorldMesh, f64)]) -> (Vec<u8>, u32, u32) {
    const STRIDE: usize = 28;
    let total: usize = meshes.iter().map(|(m, _)| m.mesh.triangles.len()).sum();
    let mut out = Vec::with_capacity(total.saturating_mul(3 * STRIDE));
    let mut opaque_corners = 0u32;
    for opaque in [true, false] {
        for &(m, alpha) in meshes {
            let mesh = &m.mesh;
            for (t, tri) in mesh.triangles.iter().enumerate() {
                let mut colour = m.triangle_colours.as_ref().and_then(|c| c.get(t).copied().flatten()).or(m.colour).unwrap_or_else(default_colour);
                colour[3] = faded(colour[3], alpha);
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
            let drawn = self.drawn();
            let refs: Vec<(&WorldMesh, f64)> = drawn.iter().map(|(m, a)| (&**m, *a)).collect();
            let (bytes, vertex_count, opaque_vertex_count) = gpu_mesh(&refs);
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
    /// the view it opened on, which restores the original parts, lighting and render mode. True when the parts
    /// shown changed, so the app asks for [`Self::mesh`] again.
    pub fn show_view(&self, name: String) -> bool {
        if name == "home" {
            *self.orbit() = self.start;
            self.reset_look();
            self.markup.reset();
            let mut parts = self.parts();
            let changed = *parts != self.start_parts;
            *parts = self.start_parts.clone();
            return changed;
        }
        if let Some(view) = NamedView::from_token(&name) {
            let mut orbit = self.orbit();
            *orbit = Orbit::named(view, orbit.perspective(), Upright::default());
        }
        false
    }

    /// The model tree (#1163): every part, parents before their children. Empty when the model
    /// stores no tree.
    pub fn nodes(&self) -> Vec<Model3dNode> {
        let parts = self.parts();
        self.tree
            .iter()
            .enumerate()
            .map(|(i, n)| Model3dNode {
                name: n.name.clone().unwrap_or_else(|| format!("part {}", i + 1)),
                parent: n.parent.and_then(|p| u32::try_from(p).ok()),
                depth: u32::try_from(n.depth).unwrap_or(u32::MAX),
                draws: !n.placements.is_empty(),
                shown: parts.shown.get(i).copied().unwrap_or(true),
                instance: n.uid.is_some(),
            })
            .collect()
    }

    /// Show or hide part `index` of [`Self::nodes`]. True when that changed what is drawn's
    /// switches, so the app asks for [`Self::mesh`] again.
    pub fn set_node_shown(&self, index: u32, shown: bool) -> bool {
        let mut parts = self.parts();
        match parts.shown.get_mut(index as usize) {
            Some(s) if *s != shown => {
                *s = shown;
                true
            }
            _ => false,
        }
    }

    /// Show every part at full opacity. True when anything changed.
    pub fn show_all_nodes(&self) -> bool {
        let mut parts = self.parts();
        let all = Parts::new(&self.tree);
        let changed = *parts != all;
        *parts = all;
        changed
    }

    /// The names of the file's saved views (`/VA`), in its order; an unnamed one is `View N`.
    pub fn saved_views(&self) -> Vec<String> {
        self.views
            .iter()
            .enumerate()
            .map(|(i, v)| v.name.clone().filter(|n| !n.trim().is_empty()).unwrap_or_else(|| format!("View {}", i + 1)))
            .collect()
    }

    /// Go to saved view `index` of [`Self::saved_views`]: its camera, appearance and visible parts.
    /// True when the parts shown changed, so the app asks for [`Self::mesh`] again.
    pub fn show_saved_view(&self, index: u32) -> bool {
        let Some(view) = self.views.get(index as usize) else { return false };
        *self.look_state() = look::Look::of_view(Some(view));
        self.markup.show_view(view);
        if let Some(orbit) = file_orbit(view, &self.bounds, self.reach) {
            *self.orbit() = orbit;
        }
        let mut parts = self.parts();
        let mut next = Parts::new(&self.tree);
        next.apply(&self.tree, &self.ids, view);
        let changed = *parts != next;
        *parts = next;
        changed
    }

    /// A frame drawn on the CPU, premultiplied RGBA over `background` (straight RGBA).
    pub fn render(&self, width: u32, height: u32, background: Vec<u8>) -> Result<RenderedImage, MobileError> {
        catch_panic("model_3d_render", || {
            let camera = self.camera_of(f64::from(width.max(1)) / f64::from(height.max(1)))?;
            let background = <[u8; 4]>::try_from(background.as_slice()).unwrap_or([255, 255, 255, 255]);
            let drawn: Vec<WorldMesh> = self
                .drawn()
                .into_iter()
                .map(|(m, alpha)| {
                    let mut m = m.into_owned();
                    if alpha < 1.0 {
                        let fade = |c: [u8; 4]| [c[0], c[1], c[2], faded(c[3], alpha)];
                        m.colour = Some(fade(m.colour.unwrap_or_else(default_colour)));
                        if let Some(tc) = &mut m.triangle_colours {
                            tc.iter_mut().flatten().for_each(|c| *c = fade(*c));
                        }
                    }
                    m
                })
                .collect();
            let lighting = self.look_state().lighting();
            let image = render(&drawn, &camera, &RenderOptions { width, height, background, lighting, ..RenderOptions::default() })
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
                    let a = d.model_3d_activation(page, index).ok();
                    let view_box = a.as_ref().map_or(r, |a| a.view_box.map(|x| x as f32));
                    Some(Model3dSpot {
                        index: u32::try_from(index).ok()?,
                        rect: view_rect(p, r),
                        format,
                        view_box: view_rect(p, view_box),
                        activate: a.as_ref().map_or("click", |a| activate_name(a.activate)).to_owned(),
                        deactivate: a.as_ref().map_or("page_hidden", |a| deactivate_name(a.deactivate)).to_owned(),
                        interactive: a.as_ref().is_none_or(|a| a.interactive),
                        toolbar: a.as_ref().is_none_or(|a| a.toolbar),
                        parts_pane: a.as_ref().is_some_and(|a| a.parts_pane),
                        transparent: a.as_ref().is_some_and(|a| a.transparent),
                        windowed: a.as_ref().is_some_and(|a| a.windowed),
                    })
                })
                .collect()
        })
    }

    /// Read and assemble the model of the 3D annotation at `/Annots` position `index` on `page`.
    pub fn open_model_3d(&self, doc: u64, page: u32, index: u32) -> Result<Arc<Model3dView>, MobileError> {
        let (model, view, views, script) = self.with_doc_in(doc, |session, d| {
            let (page, index) = (page as usize, index as usize);
            let model = d.model_3d(page, index).map_err(MobileError::Command)?;
            let scene = d.model_3d_scene(page, index).ok();
            let (view, views) = scene.map(|s| (s.view, s.views)).unwrap_or_default();
            // A model's script runs only while JavaScript is on, as form scripts do (#1167).
            let script = session
                .javascript()
                .then(|| d.model_3d_script(page, index).ok().flatten())
                .flatten()
                .map(|source| Model3dScript { source, views: d.model_3d_views(page, index).unwrap_or_default() });
            Ok::<_, MobileError>((model, view, views, script))
        })??;
        catch_panic("open_model_3d", || {
            let view = Model3dView::scripted(model, view, views, script)?;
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
            log::info!("model_3d_markups markups={} skipped={}", view.markup.items.len(), view.markup.skipped);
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

/// [`Model3dSpot::activate`]'s words.
fn activate_name(a: Activate3d) -> &'static str {
    match a {
        Activate3d::Explicit => "click",
        Activate3d::PageOpen => "page_open",
        Activate3d::PageVisible => "page_visible",
    }
}

/// [`Model3dSpot::deactivate`]'s words.
fn deactivate_name(d: Deactivate3d) -> &'static str {
    match d {
        Deactivate3d::Explicit => "click",
        Deactivate3d::PageClose => "page_close",
        Deactivate3d::PageInvisible => "page_hidden",
    }
}

#[path = "model3d_export.rs"]
mod export;
#[path = "model3d_packed.rs"]
mod packed;
pub use packed::Model3dPackedMesh;
#[path = "model3d_look.rs"]
mod look;

#[path = "model3d_finish.rs"]
mod finish;

#[path = "model3d_u3d.rs"]
mod u3d;

#[path = "model3d_tools.rs"]
mod tools;
pub use tools::*;

/// Markup (PMI, #1177): the dimensions and notes a CAD export stores, drawn over the model.
#[uniffi::export]
impl Model3dView {
    /// The model's markups, in file order, with whether each is shown. Empty when it has none.
    pub fn markups(&self) -> Vec<crate::model3d_markup::Model3dMarkup> {
        let shown = self.markup.shown.lock().unwrap_or_else(PoisonError::into_inner);
        self.markup.items
            .iter()
            .zip(shown.iter())
            .map(|(m, s)| crate::model3d_markup::Model3dMarkup { name: m.name.clone(), shown: *s })
            .collect()
    }

    /// Show or hide markup `index`, or every markup when `index` is `None`. True when that
    /// changed anything.
    pub fn set_markup_shown(&self, index: Option<u32>, shown: bool) -> bool {
        let mut on = self.markup.shown.lock().unwrap_or_else(PoisonError::into_inner);
        let mut changed = false;
        for (i, s) in on.iter_mut().enumerate() {
            if index.is_none_or(|k| k as usize == i) && *s != shown {
                *s = shown;
                changed = true;
            }
        }
        changed
    }

    /// The shown markups projected for a `width` by `height` picture from the current camera,
    /// in pixels; `density` is the screen's pixels per dp, for sizes the file gives in pixels.
    /// A markup under a hidden part is left out.
    pub fn markup_frame(&self, width: u32, height: u32, density: f32) -> crate::model3d_markup::Model3dMarkupFrame {
        if self.markup.items.is_empty() {
            return crate::model3d_markup::Model3dMarkupFrame::default();
        }
        let Ok(camera) = self.camera_of(f64::from(width.max(1)) / f64::from(height.max(1))) else { return Default::default() };
        let Some(screen) = crate::model3d_markup::Screen::new(&camera, width, height) else { return Default::default() };
        let on = self.markup.shown.lock().unwrap_or_else(PoisonError::into_inner).clone();
        let parts = self.parts().shown.clone();
        // a part is drawn when it and every part above it is shown
        let part_drawn = |mut i: usize| loop {
            if !parts.get(i).copied().unwrap_or(true) {
                return false;
            }
            match self.tree.get(i).and_then(|n| n.parent) {
                Some(p) => i = p,
                None => return true,
            }
        };
        let shown = |i: usize| on.get(i).copied().unwrap_or(true) && self.markup.items.get(i).is_some_and(|m| part_drawn(m.node));
        crate::model3d_markup::frame(&self.markup.items, &shown, &screen, density)
    }
}

#[cfg(test)]
#[path = "model3d_tests.rs"]
mod tests;

#[cfg(test)]
#[path = "model3d_activation_tests.rs"]
mod activation_tests;

#[cfg(test)]
#[path = "model3d_export_tests.rs"]
mod export_tests;

#[cfg(test)]
#[path = "model3d_u3d_tests.rs"]
mod u3d_tests;

#[cfg(test)]
#[path = "model3d_script_tests.rs"]
mod script_tests;
