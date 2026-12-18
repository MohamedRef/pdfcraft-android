//! A 3D model's `/OnInstantiate` JavaScript sets up the first view (#1167).

use super::tests::pdf_with;
use super::*;

fn hex(script: &str) -> String {
    format!("<{}>", script.bytes().map(|b| format!("{b:02x}")).collect::<String>())
}

fn close(a: &[f32], b: &[f32]) -> bool {
    a.len() == b.len() && a.iter().zip(b).all(|(x, y)| (x - y).abs() < 1e-3 * (1.0 + y.abs()))
}

fn open(view: &str, stream_extra: &str) -> Arc<Model3dView> {
    let s = MobileSession::new();
    let doc = s.open(pdf_with("PRC", view, stream_extra), None).unwrap().id;
    s.open_model_3d(doc, 0, 1).unwrap()
}

#[test]
fn a_model_without_a_script_reports_none() {
    assert!(open("", "").info().script.is_none());
}

#[test]
fn the_script_places_the_camera_and_paints_the_background() {
    let script = "var c = scene.cameras.getByIndex(0);\n\
                  c.position.set(0, 0, -8); c.targetPosition.set(0, 0, 0); c.up.set(1, 0, 0);\n\
                  scene.background.setColor(new Color(0, 1, 0)); scene.lightScheme = scene.LIGHT_MODE_CAD;";
    let model = open("", &format!("/OnInstantiate {}", hex(script)));
    let info = model.info();
    let s = info.script.clone().expect("the script ran");
    assert!(s.camera && s.background, "{s:?}");
    assert_eq!((s.light_scheme.as_deref(), s.error.as_deref()), (Some("cad"), None));
    assert_eq!(info.background, Some(vec![0.0, 1.0, 0.0]));
    let c = model.camera(300, 300).unwrap();
    assert!(close(&c.eye, &[0.0, 0.0, -8.0]), "{:?}", c.eye);
    assert!(close(&c.target, &[0.0, 0.0, 0.0]), "{:?}", c.target);
    assert!(close(&c.up, &[1.0, 0.0, 0.0]), "{:?}", c.up);
    // Home goes back to the scripted view.
    model.turn(50.0, 0.0, 300);
    model.show_view("home".into());
    assert!(close(&model.camera(300, 300).unwrap().eye, &[0.0, 0.0, -8.0]));
}

#[test]
fn the_script_shows_a_view_of_the_stream_by_name() {
    let views = "/VA [<< /Type /3DView /XN (Front) /MS /M /C2W [1 0 0 0 1 0 0 0 -1 0 0 5] /CO 5 >> \
                 << /Type /3DView /XN (Back) /MS /M /C2W [-1 0 0 0 1 0 0 0 1 0 0 -6] /CO 6 >>]";
    let model = open("", &format!("{views} /OnInstantiate {}", hex("runtime.setView('Back', false);")));
    assert!(model.info().script.unwrap().camera);
    let c = model.camera(300, 300).unwrap();
    assert!(close(&c.eye, &[0.0, 0.0, -6.0]), "{:?}", c.eye);
}

#[test]
fn a_broken_script_keeps_the_file_view_and_says_why() {
    let view = "/3DV << /Type /3DView /MS /M /C2W [1 0 0 0 1 0 0 0 -1 0 0 5] /CO 5 >>";
    let model = open(view, &format!("/OnInstantiate {}", hex("while (true) {}")));
    let s = model.info().script.unwrap();
    assert!(!s.camera && s.error.is_some(), "{s:?}");
    assert!(close(&model.camera(300, 300).unwrap().eye, &[0.0, 0.0, 5.0]));
}

#[test]
fn the_parts_a_script_hides_or_fades_are_applied_like_a_views() {
    let tree = super::tests::building();
    let change = |name: &str, visible, opacity| NodeChange3d { name: name.into(), visible, opacity, render_mode: "default".into() };
    let mut parts = Parts::new(&tree);
    parts.apply(&tree, &NodeIds::default(), &script_parts(&[change("Wall", false, 1.0), change("Oak", true, 0.25)]));
    let (on, alpha) = parts.per_placement(&tree, 4);
    assert_eq!(on, [true, true, false, true]);
    assert_eq!(alpha, [0.25, 0.25, 1.0, 0.25]);
}

#[test]
fn the_scripts_lighting_and_render_mode_are_the_looks_it_opens_and_resets_to() {
    let script = "scene.lightScheme = scene.LIGHT_MODE_CAD; scene.renderMode = scene.RENDER_MODE_SOLID_WIREFRAME;";
    let model = open("", &format!("/OnInstantiate {}", hex(script)));
    let look = model.look(300, 300).unwrap();
    assert_eq!((look.lighting.as_str(), look.render_mode.as_str()), ("CAD", "SolidWireframe"));
    model.set_render_mode("Wireframe".into());
    model.reset_look();
    assert_eq!(model.look(300, 300).unwrap().render_mode, "SolidWireframe");
    // names the viewer doesn't know keep the file's look
    let model = open("", &format!("/OnInstantiate {}", hex("scene.lightScheme = 'bright'; scene.renderMode = 'sketchy';")));
    let look = model.look(300, 300).unwrap();
    assert_eq!((look.lighting.as_str(), look.render_mode.as_str()), ("Artwork", "Solid"));
}

/// A view the script shows with `runtime.setView` brings its lighting and render mode, under
/// what the script sets itself (#1198).
#[test]
fn a_view_the_script_shows_brings_its_look() {
    let views = "/VA [<< /Type /3DView /XN (Front) /MS /M /C2W [1 0 0 0 1 0 0 0 -1 0 0 5] /CO 5 >> \
                 << /Type /3DView /XN (Back) /MS /M /C2W [-1 0 0 0 1 0 0 0 1 0 0 -6] /CO 6 \
                 /LS << /Subtype /CAD >> /RM << /Subtype /Wireframe >> >>]";
    let model = open("", &format!("{views} /OnInstantiate {}", hex("runtime.setView('Back');")));
    let look = model.look(300, 300).unwrap();
    assert_eq!((look.lighting.as_str(), look.render_mode.as_str()), ("CAD", "Wireframe"));
    // The script's own choice wins over the view's.
    let script = "runtime.setView(1); scene.renderMode = scene.RENDER_MODE_SOLID;";
    let model = open("", &format!("{views} /OnInstantiate {}", hex(script)));
    let look = model.look(300, 300).unwrap();
    assert_eq!((look.lighting.as_str(), look.render_mode.as_str()), ("CAD", "Solid"));
}

#[test]
fn picking_a_view_applies_its_look_and_home_restores_the_script_override() {
    let views = "/VA [<< /Type /3DView /XN (Back) /MS /M /C2W [-1 0 0 0 1 0 0 0 1 0 0 -6] /CO 6 \
                 /LS << /Subtype /CAD >> /RM << /Subtype /Wireframe >> >>]";
    let script = "runtime.setView(0); scene.renderMode = scene.RENDER_MODE_SOLID;";
    let model = open("", &format!("{views} /OnInstantiate {}", hex(script)));
    assert_eq!(model.saved_views(), ["Back"]);
    assert!(model.set_lighting("Night".into()));
    assert!(model.set_render_mode("Vertices".into()));
    assert!(!model.show_saved_view(99));
    assert_eq!(model.look(100, 100).unwrap().render_mode, "Vertices");
    // No part visibility changed. Both the model and the menus still need their new look.
    assert!(!model.show_saved_view(0));
    let saved = model.look(100, 100).unwrap();
    assert_eq!((saved.lighting.as_str(), saved.render_mode.as_str()), ("CAD", "Wireframe"));
    model.show_view("front".into());
    assert_eq!(model.look(100, 100).unwrap().render_mode, "Wireframe");
    assert!(!model.show_view("home".into()));
    let home = model.look(100, 100).unwrap();
    assert_eq!((home.lighting.as_str(), home.render_mode.as_str()), ("CAD", "Solid"));
}

#[test]
fn xml_view_and_camera_light_survive_native_home_and_reset() {
    let script = r#"var x=XML('<config view="Back"/>'); runtime.setView(x.@view.toString());
        var light = scene.createLight(), h = new RenderEventHandler();
        h.onEvent = function () {
            var camera = scene.cameras.getByIndex(0);
            light.direction.set(camera.targetPosition).subtractInPlace(camera.position).normalize();
        };
        runtime.addEventHandler(h);"#;
    let views = "/VA [<< /Type /3DView /XN (Back) /MS /M /C2W [-1 0 0 0 1 0 0 0 1 0 0 -6] /CO 6 >>]";
    let model = open("", &format!("{views} /OnInstantiate {}", hex(script)));
    let s = model.info().script.unwrap();
    assert!(s.camera && s.error.is_none(), "{s:?}");
    assert_eq!(model.look(300, 300).unwrap().lighting, "Headlamp");
    model.turn(50.0, 0.0, 300);
    model.set_lighting("CAD".into());
    model.show_view("home".into());
    model.reset_look();
    assert!(close(&model.camera(300, 300).unwrap().eye, &[0.0, 0.0, -6.0]));
    assert_eq!(model.look(300, 300).unwrap().lighting, "Headlamp");
}

#[test]
fn shorter_axis_fits_the_scripted_view_in_portrait_and_landscape() {
    let script = "var c=scene.cameras.getByIndex(0); c.binding=c.BINDING_MIN; c.fov=Math.PI/6; c.projectionType=c.TYPE_PERSPECTIVE;";
    let model = open("", &format!("/OnInstantiate {}", hex(script)));
    let p = model.camera(400, 800).unwrap();
    let l = model.camera(800, 400).unwrap();
    assert!((l.fov_y - 30.0).abs() < 0.01, "{l:?}");
    assert!((p.fov_y - 56.37357).abs() < 0.01, "{p:?}");
    let script = "var c=scene.cameras.getByIndex(0); c.binding=c.BINDING_MIN; c.viewPlaneSize=4; c.projectionType=c.TYPE_ORTHOGRAPHIC;";
    let model = open("", &format!("/OnInstantiate {}", hex(script)));
    assert!((model.camera(400, 800).unwrap().ortho_height - 8.0).abs() < 0.001);
    assert!((model.camera(800, 400).unwrap().ortho_height - 4.0).abs() < 0.001);
}

#[test]
fn file_lights_keep_their_world_positions_and_survive_a_preset_change() {
    let script = "var l=scene.createLight(); l.color.set(0.25,0.5,0.75); l.direction.set(1,0,0);
        var r=scene.createLight(); r.color.set(1,0.5,0); r.direction.set(0,-1,0); scene.lightScheme=scene.LIGHT_MODE_FILE;";
    let model = open("", &format!("/OnInstantiate {}", hex(script)));
    let look = model.look(300, 300).unwrap();
    assert_eq!(look.light_model, "scheme");
    assert_eq!(look.light_colours, [0.25, 0.5, 0.75, 1.0, 0.5, 0.0]);
    assert_eq!(look.light_directions, [-1.0, 0.0, 0.0, 0.0, 1.0, 0.0]);
    model.turn(50.0, 0.0, 300);
    assert_eq!(model.look(300, 300).unwrap().light_directions, look.light_directions);
    model.set_lighting("None".into());
    assert!(model.look(300, 300).unwrap().light_directions.is_empty());
    model.set_lighting("Artwork".into());
    assert_eq!(model.look(300, 300).unwrap().light_colours, look.light_colours);
}
