use super::*;

fn setup() -> Scene3dSetup {
    Scene3dSetup {
        camera: Camera3d {
            position: [0.0, 0.0, 10.0],
            target: [0.0; 3],
            up: [0.0, 1.0, 0.0],
            fov: Some(30f64.to_radians()),
            view_plane_size: None,
            projection_axis: None,
        },
        views: vec![
            View3dChoice {
                name: Some("Top".into()),
                camera: Some(Camera3d {
                    position: [0.0, 10.0, 0.0],
                    target: [0.0; 3],
                    up: [0.0, 0.0, -1.0],
                    fov: None,
                    view_plane_size: Some(4.0),
                    projection_axis: Some("W"),
                }),
                background: Some([0.0, 0.0, 1.0]),
            },
            View3dChoice { name: Some("Odd".into()), camera: None, background: None },
        ],
        nodes: vec!["Body".into(), "Lid".into()],
        bounds: [-1.0, -2.0, -3.0, 1.0, 2.0, 3.0],
        background: None,
    }
}

fn run(script: &str) -> Scene3dOutcome {
    run_3d_script(script, &setup(), Limits::default())
}

fn close(a: [f64; 3], b: [f64; 3]) -> bool {
    a.iter().zip(b).all(|(x, y)| (x - y).abs() < 1e-9)
}

#[test]
fn a_script_that_changes_nothing_reports_nothing() {
    let out = run("var c = scene.cameras.getByIndex(0); var p = c.position; scene.update();");
    assert_eq!(out, Scene3dOutcome::default());
}

#[test]
fn the_camera_moved_by_set_is_reported() {
    let out = run("var c = scene.cameras.getByIndex(0);\n\
         c.position.set(5, 0, 0); c.targetPosition.set(new Vector3(1, 0, 0)); c.up.set(0, 0, 1); c.fov = Math.PI / 4;");
    let c = out.camera.expect("camera");
    assert_eq!(out.error, None);
    assert!(close(c.position, [5.0, 0.0, 0.0]) && close(c.target, [1.0, 0.0, 0.0]) && close(c.up, [0.0, 0.0, 1.0]));
    assert_eq!(c.fov, Some(std::f64::consts::FRAC_PI_4));
}

#[test]
fn the_bounding_box_helps_place_the_camera_as_pdflib_scripts_do() {
    let out = run("var bbox = scene.computeBoundingBox(); var activeCamera = scene.cameras.getByIndex(0);\n\
         var size = bbox.max.subtract(bbox.min).length;\n\
         activeCamera.position.set(bbox.center.add(new Vector3(size, 0, 0)));\n\
         activeCamera.targetPosition.set(bbox.center); activeCamera.up.set(0, 0, 1);\n\
         scene.lightScheme = scene.LIGHT_MODE_DAY; scene.update();");
    let c = out.camera.expect("camera");
    let size = (4.0f64 + 16.0 + 36.0).sqrt();
    assert!(close(c.position, [size, 0.0, 0.0]) && close(c.target, [0.0; 3]));
    assert_eq!(out.light_scheme.as_deref(), Some("day"));
}

#[test]
fn roll_turns_up_about_the_view() {
    let out = run("var c = scene.cameras.getByIndex(0); c.roll = Math.PI / 2;");
    let c = out.camera.expect("camera");
    // Looking down -z with y up: right is +x... the camera's right is dir x up = (0,0,-1) x (0,1,0) = (1,0,0).
    assert!(close(c.up, [1.0, 0.0, 0.0]), "{:?}", c.up);
}

#[test]
fn up_along_the_view_or_a_camera_at_its_target_is_dropped() {
    assert_eq!(run("scene.cameras.getByIndex(0).up.set(0, 0, 1);").camera, None);
    assert_eq!(run("scene.cameras.getByIndex(0).position.set(0, 0, 0);").camera, None);
    assert_eq!(run("scene.cameras.getByIndex(0).position.set(NaN, 0, 0);").camera, None);
}

#[test]
fn set_view_by_name_and_index_shows_that_views_camera_and_background() {
    let out = run("runtime.setView('Top', false);");
    let c = out.camera.clone().expect("camera");
    assert!(close(c.position, [0.0, 10.0, 0.0]) && close(c.up, [0.0, 0.0, -1.0]));
    assert_eq!((c.fov, c.view_plane_size), (None, Some(4.0)));
    assert_eq!(out.background, Some([0.0, 0.0, 1.0]));
    assert_eq!(out.view, Some(0));
    assert_eq!(run("runtime.setView(0);").camera, out.camera);
    let unknown = run("var ok = runtime.setView('Odd'); if (ok) throw 'placed'; runtime.setView(7);");
    assert_eq!((unknown.camera, unknown.error, unknown.view), (None, None, None));
}

#[test]
fn background_render_mode_and_nodes_are_reported_checked() {
    let out = run("scene.background.setColor(new Color(2, 0.5, -1)); scene.renderMode = scene.RENDER_MODE_SOLID_WIREFRAME;\n\
         scene.nodes.getByName('Lid').visible = false; scene.nodes.getByName('Body').opacity = 7;\n\
         if (scene.nodes.getByName('Nope') !== undefined) throw 'unknown node'; console.println('ready');");
    assert_eq!(out.error, None);
    assert_eq!(out.background, Some([1.0, 0.5, 0.0]));
    assert_eq!(out.render_mode.as_deref(), Some("solid wireframe"));
    assert_eq!(
        out.nodes,
        vec![
            NodeChange3d { name: "Body".into(), visible: true, opacity: 1.0, render_mode: "default".into() },
            NodeChange3d { name: "Lid".into(), visible: false, opacity: 1.0, render_mode: "default".into() },
        ]
    );
    assert_eq!(out.console, vec!["ready".to_owned()]);
}

#[test]
fn handlers_menus_and_host_do_nothing_and_the_script_runs_on() {
    let out = run("var h = new MouseEventHandler(); h.onMouseDown = true; h.onEvent = function (e) {};\n\
         runtime.addEventHandler(h); runtime.addCustomMenuItem('a', 'A', 'default', 0); host.consoleShow();\n\
         var t = new TimeEventHandler(); runtime.setCurrentTool(runtime.TOOL_NAME_ROTATE); scene.lightScheme = 'cad';");
    assert_eq!(out.error, None);
    assert_eq!(out.light_scheme.as_deref(), Some("cad"));
}

#[test]
fn an_error_keeps_what_was_changed_before_it() {
    let out = run("scene.renderMode = 'wireframe'; undefinedThing.call();");
    assert_eq!(out.render_mode.as_deref(), Some("wireframe"));
    assert!(out.error.is_some());
}

#[test]
fn endless_loops_eval_and_huge_scripts_are_stopped() {
    let out = run("scene.renderMode = 'wireframe'; while (true) {}");
    assert!(out.error.is_some());
    assert_eq!(out.render_mode.as_deref(), Some("wireframe"));
    let out = run("eval('scene.renderMode = \"wireframe\"');");
    assert!(out.error.is_some());
    assert_eq!(out.render_mode, None);
    let out = run(&format!("/*{}*/", "x".repeat(super::super::MAX_SCRIPT_BYTES)));
    assert!(out.error.is_some());
}

#[test]
fn unknown_node_names_answer_when_the_model_lists_none() {
    let mut s = setup();
    s.nodes.clear();
    let out = run_3d_script("scene.nodes.getByName('Part 7').visible = false;", &s, Limits::default());
    assert_eq!(out.nodes.len(), 1);
    assert!(!out.nodes[0].visible);
}

#[test]
fn a_script_cannot_break_the_collector_by_replacing_globals() {
    let out = run("scene.renderMode = 'illustration'; Vector3 = null; scene = null; runtime = null; Object.prototype.camera = 5;");
    assert_eq!(out.render_mode.as_deref(), Some("illustration"));
    assert_eq!(out.error, None);
}

#[test]
fn xml_metadata_chooses_a_view_and_hides_the_named_part() {
    let out = run(r#"
        var data = new XML('<config><part name="Body"/><part name="Lid" view="Top"/></config>');
        if (data.part.length() !== 2 || data.part[0].@view.toString() !== '') throw 'list';
        var part = data.part[1];
        runtime.setView(part.@view.toString());
        scene.nodes.getByName(part.@name.toString()).visible = false;
    "#);
    assert_eq!(out.error, None);
    assert_eq!(out.view, Some(0));
    assert_eq!(out.nodes.len(), 1);
    assert_eq!(out.nodes[0].name, "Lid");
    assert!(!out.nodes[0].visible);
}

#[test]
fn xml_data_is_inert_and_cannot_inherit_properties() {
    let out = run(r#"
        var x = XML('<x __proto__="ok"><constructor a="&amp;"/></x>');
        if (x.@__proto__.toString() !== 'ok' || x.constructor.@a.toString() !== '&') throw 'bad key';
        if (x.@toString.toString() !== '' || x.valueOf.length() !== 0) throw 'prototype';
        var data = "https://example.invalid/a.@b.toString()"; // a.@b.toString()
        /* x.@c.toString() */ console.println(data);
    "#);
    assert_eq!(out.error, None);
    assert_eq!(out.console, ["https://example.invalid/a.@b.toString()"]);
    let out = run("var x=XML('<x a=\"1\"/>'); eval(x.@a.toString());");
    assert!(out.error.is_some());
}

#[test]
fn xml_refuses_entities_malformed_input_and_excess_work() {
    for src in [
        r#"XML('<!DOCTYPE x [<!ENTITY a "text">]><x>&a;</x>')"#,
        "XML('<x>')",
        "XML('<x>'.repeat(51) + '</x>'.repeat(51))",
        "XML('<x>' + '<i/>'.repeat(4100) + '</x>')",
        "XML('<x>' + 'a'.repeat(65536) + '</x>')",
        "for (var i=0;i<3;i++) XML('<x>'+'a'.repeat(50000)+'</x>')",
        "for (var i=0;i<33;i++) XML('<x/>')",
    ] {
        let out = run(src);
        assert!(out.error.is_some(), "{src}");
    }
}

#[test]
fn legacy_lookup_uses_the_first_existing_node_only() {
    for (a, expected) in [("Body", "Body"), ("Missing", "Lid")] {
        let out = run(&format!("var n; if (n = scene.nodes.getByName('{a}') || n=scene.nodes.getByName('Lid')) n.visible=false;"));
        assert_eq!(out.error, None);
        assert_eq!(out.nodes.len(), 1);
        assert_eq!(out.nodes[0].name, expected);
    }
    assert!(run("if (x=scene.nodes.getByName('Body') || y=scene.nodes.getByName('Lid')) x.visible=false;").error.is_some());
}

#[test]
fn legacy_rewrite_is_conservative_and_execution_is_never_retried() {
    assert!(legacy::translate("var re=/a.@b.toString()/; x.@a.toString()").is_none());
    assert!(legacy::translate("var t=`x.@b.toString()`; x.@a.toString()").is_none());
    assert!(legacy::translate("x.@a = 7;").is_none());
    assert!(legacy::translate("// x.@a.toString()\n/* x.@b.toString() */").is_none());
    let out = run("console.println('once'); var x=XML('<x/>'); x.@a.toString(); throw 'stop';");
    assert!(out.error.is_some());
    assert_eq!(out.console, ["once"]);
    assert_eq!(run("scene.lightScheme='cad';\0").light_scheme.as_deref(), Some("cad"));
}

#[test]
fn annotation_lookup_exposes_only_the_current_sandbox_scene() {
    let out = run("if (host.getAnnots3D(1).length !== 0) throw 'page'; host.getAnnots3D(0)[0].context3D.scene.lightScheme='cad';");
    assert_eq!(out.error, None);
    assert_eq!(out.light_scheme.as_deref(), Some("cad"));
    assert_eq!(run("scene.lightScheme;").light_scheme, None);
}

#[test]
fn first_frame_chooses_only_a_single_active_camera_aligned_light() {
    let src = "var l=scene.createLight(), h=new RenderEventHandler(); l.direction.set(1,0,0);
        h.onEvent=function(){ var c=scene.cameras.getByIndex(0); l.direction.set(c.targetPosition).subtractInPlace(c.position); console.println('lit'); };
        runtime.addEventHandler(h); runtime.addEventHandler(h);";
    let out = run(src);
    assert_eq!(out.error, None);
    assert_eq!(out.light_scheme.as_deref(), Some("headlamp"));
    assert_eq!(out.console, ["lit"]);
    for change in ["l.brightness=0;", "l.type='spot';", "scene.createLight();", "runtime.removeEventHandler(h);"] {
        let out = run(&format!("{src} {change}"));
        assert_eq!(out.error, None);
        assert_eq!(out.light_scheme, None);
    }
    assert_eq!(run(&format!("{src} scene.lightScheme='cad';")).light_scheme.as_deref(), Some("cad"));
}

#[test]
fn render_failures_keep_prior_changes_and_registrations_are_bounded() {
    let out = run("scene.renderMode='wireframe'; var h=new RenderEventHandler(); h.onEvent=function(){throw 'error';}; runtime.addEventHandler(h);");
    assert!(out.error.is_some());
    assert_eq!(out.render_mode.as_deref(), Some("wireframe"));
    assert!(run("for (var i=0;i<17;i++) runtime.addEventHandler(new RenderEventHandler());").error.is_some());
    assert!(run("for (var i=0;i<9;i++) scene.createLight();").error.is_some());
}

#[test]
fn binding_is_a_camera_change_and_a_saved_view_restores_its_own_axis() {
    for (value, expected) in [("min", "Min"), ("max", "Max"), ("horizontal", "W")] {
        let out = run(&format!("scene.cameras.getByIndex(0).binding='{value}';"));
        assert_eq!(out.camera.unwrap().projection_axis, Some(expected));
    }
    let out = run("scene.cameras.getByIndex(0).binding='min'; runtime.setView('Top');");
    assert_eq!(out.camera.unwrap().projection_axis, Some("W"));
}

#[test]
fn activation_files_share_the_scene_and_collect_bounded_world_lights() {
    let out = run(r#"
        var clip;
        if (clip=scene.nodes.getByName('Cut') || clip=scene.nodes.getByName('Lid')) clip.visible=false;
        if (host.getOCGs(host.pageNum).length) throw 'page context leaked';
        var angle=Math.sin(Math.PI/2)/(2+2);
        scene.createLight(); scene.lights.removeByIndex(0);
        var a=scene.createLight(); a.direction.set(3,0,4); a.color.set(2,angle,-1);
        var b=scene.createLight(); b.direction.set(0,0,0);
        var c=scene.createLight(); c.color.set(NaN,1,1);
    "#);
    assert_eq!(out.error, None);
    assert!(!out.nodes[0].visible);
    assert_eq!(out.lights.len(), 1);
    assert_eq!(out.lights[0].0, [1.0, 0.25, 0.0]);
    assert!(close(out.lights[0].1, [-0.6, 0.0, -0.8]));
}
