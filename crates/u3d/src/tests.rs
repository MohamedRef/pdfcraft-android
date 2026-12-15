//! The reader against the reference sample scenes: each `.u3d` was written by the reference
//! exporter from the `.idtf` text scene beside it, so the decoded meshes must hold the same
//! triangles (positions within the file's quantisation), normals and colours.
//!
//! The fixtures are from Intel's U3D sample software (Apache 2.0, see `tests/fixtures/NOTICE`).
//! `U3D_SAMPLES=<dir>` also checks every `.u3d` with an `.idtf` in that directory.

use std::collections::HashMap;
use std::io::Read;
use std::path::{Path, PathBuf};

use crate::scene::local_meshes;
use crate::{SceneMesh, U3dError, read};

/// One IDTF model resource.
#[derive(Debug, Default, Clone)]
struct IdtfMesh {
    positions: Vec<[f64; 3]>,
    faces: Vec<[u32; 3]>,
    normals: Vec<[f64; 3]>,
    face_normals: Vec<[u32; 3]>,
    colours: Vec<[f64; 3]>,
    face_colours: Vec<[u32; 3]>,
}

/// The IDTF text's tokens, quoted strings without their quotes.
fn tokens(text: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut chars = text.chars().peekable();
    while let Some(c) = chars.next() {
        if c == '"' {
            out.push(chars.by_ref().take_while(|&c| c != '"').collect());
        } else if !c.is_whitespace() {
            let mut t = String::from(c);
            while let Some(&n) = chars.peek() {
                if n.is_whitespace() || n == '"' {
                    break;
                }
                t.push(n);
                chars.next();
            }
            out.push(t);
        }
    }
    out
}

/// The numbers of the `{ … }` list after `at`.
fn list(t: &[String], at: usize) -> Vec<f64> {
    t[at + 2..].iter().take_while(|s| *s != "}").filter_map(|s| s.parse().ok()).collect()
}

fn triples<T: Copy>(v: &[T]) -> Vec<[T; 3]> {
    v.as_chunks::<3>().0.to_vec()
}

/// Model node name → the mesh resource it shows.
fn parse_idtf(text: &str) -> HashMap<String, IdtfMesh> {
    let t = tokens(text);
    let mut node_resource = HashMap::new();
    let mut resources: HashMap<String, IdtfMesh> = HashMap::new();
    let mut i = 0;
    let mut current_node: Option<String> = None;
    let mut current_resource: Option<String> = None;
    while i < t.len() {
        match t[i].as_str() {
            "NODE_NAME" => current_node = t.get(i + 1).cloned(),
            "RESOURCE_NAME" => {
                let name = t.get(i + 1).cloned().unwrap_or_default();
                // Inside a node it names the node's resource; inside a resource list, the resource.
                if t.get(i + 3).is_some_and(|s| s == "MESH") || t.get(i + 2).is_some_and(|s| s == "MODEL_TYPE") {
                    current_resource = Some(name);
                } else if let Some(n) = current_node.take() {
                    node_resource.insert(n, name);
                }
            }
            key @ ("MESH_FACE_POSITION_LIST"
            | "MODEL_POSITION_LIST"
            | "MESH_FACE_NORMAL_LIST"
            | "MODEL_NORMAL_LIST"
            | "MODEL_DIFFUSE_COLOR_LIST"
            | "MESH_FACE_DIFFUSE_COLOR_LIST") => {
                let Some(r) = current_resource.clone() else {
                    i += 1;
                    continue;
                };
                let m = resources.entry(r).or_default();
                let v = list(&t, i);
                match key {
                    "MESH_FACE_POSITION_LIST" => m.faces = triples(&v).into_iter().map(|f| f.map(|x| x as u32)).collect(),
                    "MODEL_POSITION_LIST" => m.positions = triples(&v),
                    "MESH_FACE_NORMAL_LIST" => m.face_normals = triples(&v).into_iter().map(|f| f.map(|x| x as u32)).collect(),
                    "MODEL_NORMAL_LIST" => m.normals = triples(&v),
                    "MODEL_DIFFUSE_COLOR_LIST" => m.colours = triples(&v),
                    _ => m.face_colours = triples(&v).into_iter().map(|f| f.map(|x| x as u32)).collect(),
                }
            }
            _ => {}
        }
        i += 1;
    }
    node_resource.into_iter().filter_map(|(n, r)| resources.get(&r).cloned().map(|m| (n, m))).collect()
}

fn rotate_min(t: [u32; 3]) -> [u32; 3] {
    let k = (0..3).min_by_key(|&k| t[k]).unwrap_or(0);
    [t[k], t[(k + 1) % 3], t[(k + 2) % 3]]
}

/// Checks `got` against `want`: every decoded position is one of the scene's (within
/// quantisation), and the triangles are the scene's, with their winding, normals and colours.
fn compare(name: &str, got: &SceneMesh, want: &IdtfMesh) {
    let extent = want.positions.iter().flat_map(|p| p.iter()).fold(0f64, |m, v| m.max(v.abs())).max(1.0);
    let tolerance = extent * 2e-3;
    // Scenes repeat positions along seams: compare by the first scene position at each place.
    let canon: Vec<u32> = (0..want.positions.len())
        .map(|i| {
            let p = want.positions[i];
            (0..=i).find(|&j| (0..3).map(|k| (p[k] - want.positions[j][k]).powi(2)).sum::<f64>().sqrt() <= tolerance).unwrap_or(i) as u32
        })
        .collect();
    let want_faces: Vec<[u32; 3]> = want.faces.iter().map(|f| f.map(|v| canon[v as usize])).collect();
    let snap: Vec<u32> = got
        .positions
        .iter()
        .map(|p| {
            let (best, d) = want
                .positions
                .iter()
                .enumerate()
                .map(|(i, q)| (i, (0..3).map(|k| (p[k] - q[k]).powi(2)).sum::<f64>().sqrt()))
                .fold((0, f64::MAX), |a, b| if b.1 < a.1 { b } else { a });
            assert!(d <= tolerance, "{name}: decoded position {p:?} is {d} from any scene position");
            canon[best]
        })
        .collect();
    let mut got_tris: Vec<([u32; 3], usize)> = got.triangles.iter().enumerate().map(|(i, t)| (rotate_min(t.map(|v| snap[v as usize])), i)).collect();
    let mut want_tris: Vec<([u32; 3], usize)> = want_faces.iter().enumerate().map(|(i, t)| (rotate_min(*t), i)).collect();
    // The exporter drops triangles that collapse to a line or a point.
    let solid = |t: &([u32; 3], usize)| t.0[0] != t.0[1] && t.0[1] != t.0[2] && t.0[0] != t.0[2];
    got_tris.retain(solid);
    want_tris.retain(solid);
    got_tris.sort();
    want_tris.sort();
    let g: Vec<_> = got_tris.iter().map(|t| t.0).collect();
    let w: Vec<_> = want_tris.iter().map(|t| t.0).collect();
    if g != w {
        let first = g.iter().zip(&w).position(|(a, b)| a != b);
        panic!("{name}: triangles differ: {} vs {}, first difference at {first:?}", g.len(), w.len());
    }

    // Normals, corner by corner, where both have them.
    // The exporter merges the normals around a position within its crease angle, so a few
    // corners differ; nearly all must agree.
    // sphere_ta_subdivmod.idtf gives each corner the normal of the next one (look at its first
    // face: the pole's normal is on the second corner), so its normals are not checked.
    let normals_sound = !name.starts_with("sphere_ta_subdivmod");
    // Every decoded normal faces the way its triangle does.
    if !got.normals.is_empty() && normals_sound {
        let mut facing = 0;
        let mut corners = 0;
        for (t, n) in got.triangles.iter().zip(&got.triangle_normals) {
            let [a, b, c] = t.map(|v| got.positions[v as usize]);
            let u = [b[0] - a[0], b[1] - a[1], b[2] - a[2]];
            let v = [c[0] - a[0], c[1] - a[1], c[2] - a[2]];
            let g = [u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]];
            if g.iter().all(|x| x.abs() < 1e-9) {
                continue;
            }
            for &k in n {
                let m = got.normals[k as usize];
                corners += 1;
                facing += usize::from((0..3).map(|i| g[i] * m[i]).sum::<f64>() > 0.0);
            }
        }
        assert!(facing * 100 >= corners * 98, "{name}: only {facing} of {corners} normals face their triangle");
    }
    if !got.normals.is_empty() && !want.normals.is_empty() && !want.face_normals.is_empty() && normals_sound {
        let mut dots = Vec::new();
        for ((_, gi), (_, wi)) in got_tris.iter().zip(&want_tris) {
            let gt = got.triangles[*gi].map(|v| snap[v as usize]);
            let wt = want_faces[*wi];
            for (c, g) in gt.iter().enumerate() {
                let wc = wt.iter().position(|w| w == g).unwrap_or(0);
                let gn = got.normals[got.triangle_normals[*gi][c] as usize];
                let wn = want.normals[want.face_normals[*wi][wc] as usize];
                dots.push((0..3).map(|k| gn[k] * wn[k]).sum::<f64>());
            }
        }
        let close = dots.iter().filter(|&&d| d > 0.9).count();
        eprintln!("{name}: {close} of {} corner normals within 26°, worst {:?}", dots.len(), dots.iter().copied().fold(1.0f64, f64::min));
        assert!(close * 100 >= dots.len() * 95, "{name}: only {close} of {} normals agree", dots.len());
    }

    // Vertex colours, averaged per triangle.
    if !want.colours.is_empty() && !want.face_colours.is_empty() {
        let colours = got.triangle_colours.clone().unwrap_or_else(|| vec![got.colour; got.triangles.len()]);
        for ((_, gi), (_, wi)) in got_tris.iter().zip(&want_tris) {
            let avg = [0, 1, 2].map(|k| want.face_colours[*wi].iter().map(|&c| want.colours[c as usize][k]).sum::<f64>() / 3.0);
            let Some(c) = colours[*gi] else { panic!("{name}: no colour") };
            for k in 0..3 {
                assert!((f64::from(c[k]) / 255.0 - avg[k]).abs() < 0.02, "{name}: colour {c:?} vs scene {avg:?}");
            }
        }
    }
}

fn gunzip(path: &Path) -> String {
    let bytes = std::fs::read(path).unwrap_or_default();
    if path.extension().is_some_and(|e| e == "gz") {
        let mut out = String::new();
        let _ = flate2::read::GzDecoder::new(&bytes[..]).read_to_string(&mut out);
        out
    } else {
        String::from_utf8_lossy(&bytes).into_owned()
    }
}

/// Checks one `.u3d` against its scene; returns how many meshes were compared.
fn check(u3d: &Path, idtf: &Path) -> usize {
    let name = u3d.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
    let data = std::fs::read(u3d).unwrap_or_default();
    let scene = parse_idtf(&gunzip(idtf));
    let meshes = local_meshes(&data).unwrap_or_else(|e| panic!("{name}: {e}"));
    let mut compared = 0;
    for m in &meshes {
        if let Some(want) = scene.get(&m.node).filter(|w| !w.faces.is_empty()) {
            compare(&format!("{name} {}", m.node), m, want);
            compared += 1;
        }
    }
    compared
}

fn fixtures() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures")
}

#[test]
fn fixtures_match_their_scenes() {
    let mut compared = 0;
    for name in ["box", "box_base", "box_part_base", "box_vertex_color", "box_2shaders", "box_group", "surface", "VertexColor"] {
        let dir = fixtures();
        compared += check(&dir.join(format!("{name}.u3d")), &dir.join(format!("{name}.idtf.gz")));
    }
    assert!(compared >= 10, "only {compared} meshes compared");
}

#[test]
fn every_sample_in_u3d_samples_matches() {
    let Some(dir) = std::env::var_os("U3D_SAMPLES") else { return };
    let mut entries: Vec<_> = std::fs::read_dir(&dir).into_iter().flatten().flatten().map(|e| e.path()).collect();
    entries.sort();
    for u3d in entries.iter().filter(|p| p.extension().is_some_and(|e| e == "u3d")) {
        let idtf = u3d.with_extension("idtf");
        if idtf.exists() {
            let n = check(u3d, &idtf);
            eprintln!("{}: {n} meshes match", u3d.display());
        }
    }
}

#[test]
fn placement_moves_the_box_and_keeps_counts() {
    let data = std::fs::read(fixtures().join("box.u3d")).unwrap_or_default();
    let scene = read(&data).unwrap_or_default();
    assert_eq!(scene.meshes.len(), 1);
    let m = &scene.meshes[0];
    assert_eq!((m.positions.len(), m.triangles.len()), (8, 12));
    // box.idtf places Box01 at (-3.336568, -63.002571, 0); its corners are ±20 and 0..40.
    let min = m.positions.iter().fold([f64::MAX; 3], |a, p| [0, 1, 2].map(|k| a[k].min(p[k])));
    assert!((min[0] - (-23.336568)).abs() < 0.05 && (min[1] - (-83.002571)).abs() < 0.05 && min[2].abs() < 0.05, "{min:?}");
    assert!(m.colour.is_some());
}

#[test]
fn bad_input_is_an_error_not_a_panic() {
    assert_eq!(read(b"PK\x03\x04 not u3d"), Err(U3dError::NotU3d));
    let data = std::fs::read(fixtures().join("surface.u3d")).unwrap_or_default();
    for cut in [16, 100, 400, data.len() / 2, data.len() - 3] {
        let _ = read(&data[..cut.min(data.len())]);
    }
    // Flip bytes through the progressive mesh: whatever comes out, nothing panics.
    let mut seed = 0x9E37_79B9u32;
    for _ in 0..300 {
        let mut d = data.clone();
        for _ in 0..4 {
            seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
            let i = seed as usize % d.len();
            d[i] ^= (seed >> 24) as u8 | 1;
        }
        let _ = read(&d);
    }
}
