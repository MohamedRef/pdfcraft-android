//! Android adaptation (#1167): a 3D annotation's `/OnInstantiate` JavaScript, run for the view
//! it sets up.
//!
//! Only the part of Acrobat's 3D JavaScript API that decides what the first frame shows is
//! modelled (`scene3d.js`): the camera (`scene.cameras`, `canvas.getCamera`, `runtime.setView`),
//! the background colour, `scene.lightScheme`, `scene.renderMode` and each node's `visible`,
//! `opacity` and `renderMode`, plus `Vector3` and `Color`. First-frame render handlers can set a moving
//! headlamp. An annotation can query its own scene and read a limited subset of XML.
//! Document actions, custom menus, subsequent events and animations are not executed.
//!
//! The script runs in its own boa context with the limits form scripts have ([`Limits`], no code
//! from strings, [`crate::run::refuse`]). What it changed comes back as checked data
//! ([`Scene3dOutcome`]); the script never reaches the model, the document or the app.

use boa_engine::object::builtins::JsArray;
use boa_engine::{NativeFunction, Script, object::FunctionObjectBuilder};

#[path = "scene3d_legacy.rs"]
mod legacy;

use super::run::{NoCodeFromStrings, refuse};
use super::{Context, JsObject, JsResult, JsValue, Limits, Source, js_string};

/// A camera in model units. The bound dimension spans `fov` radians in perspective
/// or `view_plane_size` model units for an orthographic view.
#[derive(Debug, Clone, PartialEq)]
pub struct Camera3d {
    pub position: [f64; 3],
    pub target: [f64; 3],
    pub up: [f64; 3],
    pub fov: Option<f64>,
    pub view_plane_size: Option<f64>,
    /// The PDF view axis (Min, Max, W or H). Unspecified means vertical.
    pub projection_axis: Option<&'static str>,
}

/// A view in the 3D stream's `/VA` the script can show with `runtime.setView`.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct View3dChoice {
    pub name: Option<String>,
    /// Its camera; `None` for a view the reader can't place (`setView` then answers `false`).
    pub camera: Option<Camera3d>,
    pub background: Option<[f64; 3]>,
}

/// What the script starts from.
#[derive(Debug, Clone, PartialEq)]
pub struct Scene3dSetup {
    /// The camera of the view the annotation opens on.
    pub camera: Camera3d,
    pub views: Vec<View3dChoice>,
    /// The model's node names, for `scene.nodes.getByName`. Empty when they are not known: any
    /// name then answers.
    pub nodes: Vec<String>,
    /// The model's box: smallest x, y, z, then largest.
    pub bounds: [f64; 6],
    pub background: Option<[f64; 3]>,
}

/// A node the script changed.
#[derive(Debug, Clone, PartialEq)]
pub struct NodeChange3d {
    pub name: String,
    pub visible: bool,
    /// 0..1.
    pub opacity: f64,
    pub render_mode: String,
}

/// What the script changed. Values are checked: numbers finite, colours and opacity in 0..1, a
/// camera whose position and target differ and whose up is not along its view.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Scene3dOutcome {
    /// The camera the first frame is drawn from, when the script moved it or chose a view. Its
    /// `up` has the script's `roll` applied.
    pub camera: Option<Camera3d>,
    pub background: Option<[f64; 3]>,
    /// `scene.lightScheme` when the script changed it (`"day"`, `"cad"`, ...).
    pub light_scheme: Option<String>,
    /// Up to eight file lights. RGB intensity and the world direction towards the source.
    pub lights: Vec<([f64; 3], [f64; 3])>,
    /// `scene.renderMode` when the script changed it (`"wireframe"`, ...).
    pub render_mode: Option<String>,
    pub nodes: Vec<NodeChange3d>,
    /// PdfCraft (#1198): the view `runtime.setView` last showed, as an index into
    /// [`Scene3dSetup::views`], when it showed one. The host applies that view's parts, lighting
    /// and render mode under what the script set itself.
    pub view: Option<usize>,
    /// `console.println` lines, at most 100.
    pub console: Vec<String>,
    /// Why the script stopped early, when it did. What it changed before that is kept.
    pub error: Option<String>,
}

/// At most this many node names are handed to the script.
pub const MAX_3D_NODES: usize = 20_000;

const PRELUDE: &str = include_str!("scene3d.js");

/// Run `script` against `setup` within `limits`.
#[must_use]
pub fn run_3d_script(script: &str, setup: &Scene3dSetup, limits: Limits) -> Scene3dOutcome {
    #[cfg(not(target_arch = "wasm32"))]
    {
        std::thread::scope(|scope| {
            let spawned = std::thread::Builder::new()
                .name("pdfcraft-js-3d".into())
                .stack_size(super::SCRIPT_STACK)
                .spawn_scoped(scope, || run_here(script, setup, limits));
            match spawned {
                Ok(thread) => thread.join().unwrap_or_else(|_| failed("the script stopped with an internal error")),
                Err(e) => failed(&format!("the script engine could not start: {e}")),
            }
        })
    }
    #[cfg(target_arch = "wasm32")]
    run_here(script, setup, limits)
}

fn failed(why: &str) -> Scene3dOutcome {
    Scene3dOutcome { error: Some(why.to_owned()), ..Scene3dOutcome::default() }
}

fn run_here(script: &str, setup: &Scene3dSetup, limits: Limits) -> Scene3dOutcome {
    if let Some(why) = refuse(script) {
        return failed(&why);
    }
    let mut ctx = match Context::builder().host_hooks(std::rc::Rc::new(NoCodeFromStrings)).build() {
        Ok(ctx) => ctx,
        Err(e) => return failed(&format!("the script engine could not start: {e}")),
    };
    ctx.runtime_limits_mut().set_loop_iteration_limit(limits.loop_iterations);
    ctx.runtime_limits_mut().set_recursion_limit(limits.recursion);
    let collect = match prepare(&mut ctx, setup) {
        Ok(c) => c,
        Err(e) => return failed(&format!("the 3D script interface could not start: {e}")),
    };
    // A few UTF-16 writers include a terminal NUL. Always try the original
    // grammar first. Never replay a script that already started executing.
    let script = script.trim_end_matches('\0');
    let parsed = Script::parse(Source::from_bytes(script), None, &mut ctx).or_else(|original| {
        let Some(compatible) = legacy::translate(script) else { return Err(original) };
        if let Some(why) = refuse(&compatible) {
            return Err(boa_engine::JsNativeError::syntax().with_message(why).into());
        }
        Script::parse(Source::from_bytes(&compatible), None, &mut ctx)
    });
    let error = parsed.and_then(|s| s.evaluate(&mut ctx)).err().map(|e| e.to_string());
    let mut out = match collect.call(&JsValue::undefined(), &[error.is_none().into()], &mut ctx).and_then(|v| read_outcome(&v, &mut ctx)) {
        Ok(out) => out,
        Err(e) => return failed(&format!("what the script changed could not be read: {e}")),
    };
    out.error = error.or(out.error);
    out
}

/// Evaluate the API and return the function that collects the script's changes.
fn prepare(ctx: &mut Context, setup: &Scene3dSetup) -> JsResult<JsObject> {
    let factory = ctx.eval(Source::from_bytes(PRELUDE))?;
    let factory = factory.as_object().ok_or_else(|| boa_engine::JsNativeError::typ().with_message("no 3D interface"))?;
    let data = setup_value(setup, ctx)?;
    let xml = FunctionObjectBuilder::new(ctx.realm(), NativeFunction::from_fn_ptr(legacy::read_xml)).length(1).build();
    let collect = factory.call(&JsValue::undefined(), &[data, xml.into()], ctx)?;
    collect.as_object().ok_or_else(|| boa_engine::JsNativeError::typ().with_message("no 3D collector").into())
}

fn numbers(values: &[f64], ctx: &mut Context) -> JsValue {
    JsArray::from_iter(values.iter().map(|v| JsValue::from(*v)), ctx).into()
}

fn opt_numbers(values: Option<&[f64]>, ctx: &mut Context) -> JsValue {
    values.map_or_else(JsValue::null, |v| numbers(v, ctx))
}

fn camera_value(c: &Camera3d, ctx: &mut Context) -> JsResult<JsValue> {
    let o = JsObject::with_null_proto();
    let binding = match c.projection_axis {
        Some("Min") => "min",
        Some("Max") => "max",
        Some("W") => "horizontal",
        _ => "vertical",
    };
    o.set(js_string!("binding"), js_string!(binding), false, ctx)?;
    o.set(js_string!("position"), numbers(&c.position, ctx), false, ctx)?;
    o.set(js_string!("target"), numbers(&c.target, ctx), false, ctx)?;
    o.set(js_string!("up"), numbers(&c.up, ctx), false, ctx)?;
    o.set(js_string!("fov"), c.fov.map_or_else(JsValue::null, JsValue::from), false, ctx)?;
    o.set(js_string!("viewPlaneSize"), c.view_plane_size.map_or_else(JsValue::null, JsValue::from), false, ctx)?;
    Ok(o.into())
}

fn setup_value(setup: &Scene3dSetup, ctx: &mut Context) -> JsResult<JsValue> {
    let o = JsObject::with_null_proto();
    let camera = camera_value(&setup.camera, ctx)?;
    o.set(js_string!("camera"), camera, false, ctx)?;
    let mut views = Vec::with_capacity(setup.views.len());
    for v in &setup.views {
        let view = JsObject::with_null_proto();
        let name = v.name.as_deref().map_or_else(JsValue::null, |n| JsValue::from(boa_engine::JsString::from(n)));
        view.set(js_string!("name"), name, false, ctx)?;
        let camera = match &v.camera {
            Some(c) => camera_value(c, ctx)?,
            None => JsValue::null(),
        };
        view.set(js_string!("camera"), camera, false, ctx)?;
        let background = opt_numbers(v.background.as_ref().map(|b| b.as_slice()), ctx);
        view.set(js_string!("background"), background, false, ctx)?;
        views.push(JsValue::from(view));
    }
    let views = JsArray::from_iter(views, ctx);
    o.set(js_string!("views"), views, false, ctx)?;
    let nodes = JsArray::from_iter(setup.nodes.iter().take(MAX_3D_NODES).map(|n| JsValue::from(boa_engine::JsString::from(n.as_str()))), ctx);
    o.set(js_string!("nodes"), nodes, false, ctx)?;
    let bounds = numbers(&setup.bounds, ctx);
    o.set(js_string!("bounds"), bounds, false, ctx)?;
    let background = opt_numbers(setup.background.as_ref().map(|b| b.as_slice()), ctx);
    o.set(js_string!("background"), background, false, ctx)?;
    Ok(o.into())
}

fn get(o: &JsObject, key: &str, ctx: &mut Context) -> JsResult<JsValue> {
    o.get(boa_engine::JsString::from(key), ctx)
}

fn finite(v: &JsValue) -> Option<f64> {
    v.as_number().filter(|x| x.is_finite())
}

fn vector(v: &JsValue, ctx: &mut Context) -> JsResult<Option<[f64; 3]>> {
    let Some(o) = v.as_object() else { return Ok(None) };
    let mut out = [0.0; 3];
    for (i, slot) in out.iter_mut().enumerate() {
        match finite(&o.get(i, ctx)?) {
            Some(x) => *slot = x,
            None => return Ok(None),
        }
    }
    Ok(Some(out))
}

fn text(v: &JsValue, max: usize) -> Option<String> {
    v.as_string().map(|s| s.to_std_string_lossy().chars().take(max).collect())
}

fn read_outcome(v: &JsValue, ctx: &mut Context) -> JsResult<Scene3dOutcome> {
    let mut out = Scene3dOutcome::default();
    let Some(o) = v.as_object() else { return Ok(out) };
    if let Some(c) = get(&o, "camera", ctx)?.as_object() {
        out.camera = read_camera(&c, ctx)?;
    }
    out.error = text(&get(&o, "renderError", ctx)?, 256);
    out.background = vector(&get(&o, "background", ctx)?, ctx)?.map(|c| c.map(|x| x.clamp(0.0, 1.0)));
    out.light_scheme = text(&get(&o, "lightScheme", ctx)?, 64);
    if let Some(lights) = get(&o, "lights", ctx)?.as_object() {
        for i in 0..8u32 {
            let Some(light) = lights.get(i, ctx)?.as_object() else { break };
            let Some(rgb) = vector(&get(&light, "rgb", ctx)?, ctx)? else { continue };
            let Some(dir) = vector(&get(&light, "direction", ctx)?, ctx)?.and_then(unit) else { continue };
            out.lights.push((rgb.map(|c| c.clamp(0.0, 1.0)), scale(dir, -1.0)));
        }
    }
    out.render_mode = text(&get(&o, "renderMode", ctx)?, 64);
    out.view = finite(&get(&o, "view", ctx)?).filter(|i| *i >= 0.0 && *i < MAX_3D_NODES as f64).map(|i| i as usize);
    if let Some(lines) = get(&o, "console", ctx)?.as_object() {
        let n = finite(&get(&lines, "length", ctx)?).unwrap_or(0.0).clamp(0.0, 100.0) as usize;
        for i in 0..n {
            if let Some(line) = text(&lines.get(i, ctx)?, 1000) {
                out.console.push(line);
            }
        }
    }
    if let Some(nodes) = get(&o, "nodes", ctx)?.as_object() {
        let n = finite(&get(&nodes, "length", ctx)?).unwrap_or(0.0).clamp(0.0, MAX_3D_NODES as f64) as usize;
        for i in 0..n {
            let Some(node) = nodes.get(i, ctx)?.as_object() else { continue };
            let Some(name) = text(&get(&node, "name", ctx)?, 1000) else { continue };
            let visible = get(&node, "visible", ctx)?.to_boolean();
            let opacity = finite(&get(&node, "opacity", ctx)?).unwrap_or(1.0).clamp(0.0, 1.0);
            let render_mode = text(&get(&node, "renderMode", ctx)?, 64).unwrap_or_else(|| "default".into());
            out.nodes.push(NodeChange3d { name, visible, opacity, render_mode });
        }
    }
    Ok(out)
}

fn read_camera(c: &JsObject, ctx: &mut Context) -> JsResult<Option<Camera3d>> {
    let (Some(position), Some(target), Some(up)) =
        (vector(&get(c, "position", ctx)?, ctx)?, vector(&get(c, "target", ctx)?, ctx)?, vector(&get(c, "up", ctx)?, ctx)?)
    else {
        return Ok(None);
    };
    let roll = finite(&get(c, "roll", ctx)?).unwrap_or(0.0);
    let orthographic = get(c, "orthographic", ctx)?.to_boolean();
    let fov = finite(&get(c, "fov", ctx)?).filter(|f| *f > 0.0 && *f < std::f64::consts::PI);
    let view_plane_size = finite(&get(c, "viewPlaneSize", ctx)?).filter(|s| *s > 0.0);
    let projection_axis = match text(&get(c, "binding", ctx)?, 16).as_deref() {
        Some("min") => Some("Min"),
        Some("max") => Some("Max"),
        Some("horizontal") => Some("W"),
        Some("vertical") => Some("H"),
        _ => None,
    };
    Ok(placed(position, target, up, roll).map(|up| Camera3d {
        projection_axis,
        position,
        target,
        up,
        fov: if orthographic { None } else { Some(fov.unwrap_or(30f64.to_radians())) },
        view_plane_size: if orthographic { view_plane_size } else { None },
    }))
}

/// The camera's up, at right angles to its view and turned by `roll` radians about it; `None`
/// when position and target meet or up lies along the view.
fn placed(position: [f64; 3], target: [f64; 3], up: [f64; 3], roll: f64) -> Option<[f64; 3]> {
    let dir = unit(sub(target, position))?;
    let up = unit(sub(up, scale(dir, dot(up, dir))))?;
    let right = cross(dir, up);
    let (s, c) = roll.sin_cos();
    // Turning the camera by `roll` (clockwise as seen along the view) tips its up towards right.
    unit([0, 1, 2].map(|i| up[i] * c + right[i] * s))
}

fn sub(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}

fn scale(a: [f64; 3], s: f64) -> [f64; 3] {
    a.map(|x| x * s)
}

fn dot(a: [f64; 3], b: [f64; 3]) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

fn cross(a: [f64; 3], b: [f64; 3]) -> [f64; 3] {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

fn unit(v: [f64; 3]) -> Option<[f64; 3]> {
    let l = dot(v, v).sqrt();
    (l.is_finite() && l > 1e-12).then(|| v.map(|x| x / l))
}

#[cfg(test)]
#[path = "scene3d_tests.rs"]
mod tests;
