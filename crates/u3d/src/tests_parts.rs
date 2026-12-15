//! Line sets, point sets, motions and textures against the reference sample scenes (#1183):
//! each `.u3d` was written by the reference exporter from the `.idtf` beside it.

use std::io::Read;
use std::path::{Path, PathBuf};

use crate::motion::Track;
use crate::scene::local_parts;
use crate::{ImageFormat, SceneWire, channels, read};

fn fixtures() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures")
}

fn gunzip(path: &Path) -> Vec<u8> {
    let bytes = std::fs::read(path).unwrap_or_default();
    let mut out = Vec::new();
    let _ = flate2::read::GzDecoder::new(&bytes[..]).read_to_end(&mut out);
    out
}

fn idtf(name: &str) -> Vec<String> {
    let text = String::from_utf8_lossy(&gunzip(&fixtures().join(format!("{name}.idtf.gz")))).into_owned();
    text.split_whitespace().map(|t| t.trim_matches('"').to_owned()).collect()
}

/// The numbers of the `{ … }` list after the key at `at`.
fn list(t: &[String], at: usize) -> Vec<f64> {
    t[at + 2..].iter().take_while(|s| *s != "}").filter_map(|s| s.parse().ok()).collect()
}

fn after(t: &[String], key: &str) -> Vec<f64> {
    t.iter().position(|s| s == key).map(|i| list(t, i)).unwrap_or_default()
}

fn u3d(name: &str) -> Vec<u8> {
    std::fs::read(fixtures().join(format!("{name}.u3d"))).unwrap_or_default()
}

/// The decoded wire matches the scene's positions and its lines or points.
fn check_wire(name: &str, wire: &SceneWire, points: bool) {
    let t = idtf(name);
    let want_positions: Vec<[f64; 3]> = after(&t, "MODEL_POSITION_LIST").as_chunks::<3>().0.to_vec();
    let key = if points { "POINT_POSITION_LIST" } else { "LINE_POSITION_LIST" };
    let raw = after(&t, key);
    let want: Vec<[u32; 2]> =
        if points { raw.iter().map(|&p| [p as u32; 2]).collect() } else { raw.as_chunks::<2>().0.iter().map(|l| l.map(|v| v as u32)).collect() };
    assert_eq!(wire.points, points, "{name}");
    assert_eq!(wire.positions.len(), want_positions.len(), "{name}: positions");
    // Decoded positions come in coding order: match each to the scene's.
    let snap: Vec<usize> = wire
        .positions
        .iter()
        .map(|p| {
            let (i, d) = want_positions
                .iter()
                .enumerate()
                .map(|(i, q)| (i, (0..3).map(|k| (p[k] - q[k]).powi(2)).sum::<f64>().sqrt()))
                .fold((0, f64::MAX), |a, b| if b.1 < a.1 { b } else { a });
            assert!(d < 0.05, "{name}: position {p:?} is {d} from the scene's");
            i
        })
        .collect();
    let norm = |l: [u32; 2]| if l[0] <= l[1] { l } else { [l[1], l[0]] };
    let mut got: Vec<[u32; 2]> = wire.segments.iter().map(|s| norm(s.map(|v| snap[v as usize] as u32))).collect();
    let mut want: Vec<[u32; 2]> = want.into_iter().map(norm).collect();
    got.sort_unstable();
    want.sort_unstable();
    assert_eq!(got, want, "{name}: segments");
    assert!(wire.colour.is_some(), "{name}: the material colour");
}

#[test]
fn line_and_point_sets_match_their_scenes() {
    let (wires, _, _) = local_parts(&u3d("lineset")).unwrap_or_else(|e| panic!("{e}"));
    assert_eq!(wires.len(), 1);
    check_wire("lineset", &wires[0], false);
    let (wires, _, _) = local_parts(&u3d("pointset_anim")).unwrap_or_else(|e| panic!("{e}"));
    assert_eq!(wires.len(), 1);
    check_wire("pointset_anim", &wires[0], true);
    // Placed: a file of only lines still reads.
    let scene = read(&u3d("lineset")).unwrap_or_else(|e| panic!("{e}"));
    assert!(scene.meshes.is_empty());
    assert_eq!(scene.wires.len(), 1);
    assert_eq!(scene.wires[0].segments.len(), 33);
}

fn qmul(a: [f64; 4], b: [f64; 4]) -> [f64; 4] {
    [
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
        a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] + a[2] * b[0] + a[3] * b[1] - a[1] * b[3],
        a[0] * b[3] + a[3] * b[0] + a[1] * b[2] - a[2] * b[1],
    ]
}

/// The scene's key frames (time, displacement, rotation, scale) as the exporter stores them.
/// The first and last rotations are kept as written; each other one is coded as its turn from
/// the frame before by x, y and z only, with w rebuilt to fit, and chained from there. The
/// samples write quaternions that are not unit length, so this differs from the scene's own.
fn key_frames(t: &[String]) -> Vec<[f64; 11]> {
    let mut raw = Vec::new();
    for i in 0..t.len() {
        if t[i] == "KEY_FRAME_TIME" {
            let n = |k: usize| t.get(i + k).and_then(|s| s.parse::<f64>().ok()).unwrap_or(f64::NAN);
            // KEY_FRAME_TIME t KEY_FRAME_DISPLACEMENT x y z KEY_FRAME_ROTATION w x y z KEY_FRAME_SCALE x y z
            raw.push([n(1), n(3), n(4), n(5), n(7), n(8), n(9), n(10), n(12), n(13), n(14)]);
        }
    }
    let mut prev = [1.0, 0.0, 0.0, 0.0];
    let count = raw.len();
    for (j, k) in raw.iter_mut().enumerate() {
        let r = [k[4], k[5], k[6], k[7]];
        let rebuilt = if j == 0 || j + 1 == count {
            r
        } else {
            let d = qmul([prev[0], -prev[1], -prev[2], -prev[3]], r);
            let v = [d[1], d[2], d[3]].map(|c: f64| c.clamp(-1.0, 1.0));
            let w = (1.0 - v[0] * v[0] - v[1] * v[1] - v[2] * v[2]).abs().sqrt().copysign(d[0]);
            qmul(prev, [w, v[0], v[1], v[2]])
        };
        k[4..8].copy_from_slice(&rebuilt);
        prev = rebuilt;
    }
    raw
}

fn check_track(name: &str, track: &Track) {
    let want = key_frames(&idtf(name));
    assert_eq!(track.keys.len(), want.len(), "{name}: key frames");
    for (k, w) in track.keys.iter().zip(&want) {
        let got = [
            f64::from(k.time),
            f64::from(k.displacement[0]),
            f64::from(k.displacement[1]),
            f64::from(k.displacement[2]),
            f64::from(k.rotation[0]),
            f64::from(k.rotation[1]),
            f64::from(k.rotation[2]),
            f64::from(k.rotation[3]),
            f64::from(k.scale[0]),
            f64::from(k.scale[1]),
            f64::from(k.scale[2]),
        ];
        // A quaternion and its negation turn alike.
        let flip = if (4..8).map(|i| got[i] * w[i]).sum::<f64>() < 0.0 { -1.0 } else { 1.0 };
        for i in 0..11 {
            let g = if (4..8).contains(&i) { got[i] * flip } else { got[i] };
            let tolerance = if i == 0 {
                1e-3
            } else if (1..4).contains(&i) {
                0.05
            } else {
                0.01
            };
            assert!((g - w[i]).abs() < tolerance, "{name}: key frame {got:?} vs scene {w:?}");
        }
    }
}

#[test]
fn motions_match_their_scenes() {
    for name in ["lineset_anim", "pointset_anim", "box_ga"] {
        let (_, motions, _) = local_parts(&u3d(name)).unwrap_or_else(|e| panic!("{e}"));
        let track = motions.values().next().and_then(|t| t.first()).unwrap_or_else(|| panic!("{name}: no motion"));
        check_track(name, track);
    }
}

#[test]
fn animations_move_the_placed_parts() {
    // box_ga plays its motion on the group above the box: the box moves with it.
    let scene = read(&u3d("box_ga")).unwrap_or_else(|e| panic!("{e}"));
    let mesh = &scene.meshes[0];
    let animation = mesh.animation.as_ref().unwrap_or_else(|| panic!("box_ga: no animation"));
    assert!((animation.duration() - 3.6).abs() < 0.01, "{}", animation.duration());
    // At the start nothing has moved.
    let start = animation.delta_at(0.0);
    for (k, v) in start.iter().enumerate() {
        let id = if k % 5 == 0 { 1.0 } else { 0.0 };
        assert!((v - id).abs() < 1e-4, "{start:?}");
    }
    // At 0.9 s the second key frame: the group is 50 along x from where it started (its own
    // turn and stretch hold the group's origin still).
    let m = animation.delta_at(0.9);
    let origin = [-3.336568, -63.002571, 0.0];
    let moved = [0, 1, 2].map(|r| m[r] * origin[0] + m[4 + r] * origin[1] + m[8 + r] * origin[2] + m[12 + r]);
    assert!((moved[0] - (origin[0] + 50.0)).abs() < 0.1 && (moved[1] - origin[1]).abs() < 0.1, "{moved:?}");
    // Points move too.
    let scene = read(&u3d("pointset_anim")).unwrap_or_else(|e| panic!("{e}"));
    assert!(scene.wires[0].animation.is_some());
}

/// Straight RGB rows from the top of an uncompressed 24-bit TGA.
fn tga(path: &Path) -> (u32, u32, Vec<[u8; 3]>) {
    let d = gunzip(path);
    let w = u32::from(u16::from_le_bytes([d[12], d[13]]));
    let h = u32::from(u16::from_le_bytes([d[14], d[15]]));
    let top_first = d[17] & 0x20 != 0;
    let start = 18 + usize::from(d[0]);
    let mut rows: Vec<Vec<[u8; 3]>> = d[start..start + (w * h * 3) as usize]
        .chunks_exact((w * 3) as usize)
        .map(|r| r.chunks_exact(3).map(|p| [p[2], p[1], p[0]]).collect())
        .collect();
    if !top_first {
        rows.reverse();
    }
    (w, h, rows.concat())
}

#[test]
fn textures_and_their_coordinates_match_the_scene() {
    let data = u3d("ColorChannels");
    let scene = read(&data).unwrap_or_else(|e| panic!("{e}"));
    let mesh = &scene.meshes[0];
    let texture = mesh.texture.as_ref().unwrap_or_else(|| panic!("no texture"));
    assert_eq!(texture.name, "RGB");
    assert_eq!(scene.textures.len(), 1);
    let t = &scene.textures[0];
    assert_eq!((t.width, t.height), (256, 256));
    assert_eq!(t.images.len(), 1);
    let image = &t.images[0];
    assert_eq!(image.format, ImageFormat::Jpeg24);
    assert_eq!(image.channels & (channels::RED | channels::GREEN | channels::BLUE), channels::RED | channels::GREEN | channels::BLUE);
    // The stored picture is the scene's, within JPEG's loss.
    let decoded = image::load_from_memory(&image.data).unwrap_or_else(|e| panic!("{e}")).to_rgb8();
    let (w, h, want) = tga(&fixtures().join("RGB.tga.gz"));
    assert_eq!((decoded.width(), decoded.height()), (w, h));
    let diff: f64 =
        decoded.pixels().zip(&want).map(|(g, w)| (0..3).map(|k| f64::from(g.0[k].abs_diff(w[k]))).sum::<f64>()).sum::<f64>() / f64::from(w * h * 3);
    assert!(diff < 8.0, "mean difference {diff}");

    // Every corner's texture coordinates are the scene's.
    let t = idtf("ColorChannels");
    let coords: Vec<[f64; 4]> = after(&t, "MODEL_TEXTURE_COORD_LIST").as_chunks::<4>().0.to_vec();
    assert_eq!(mesh.triangle_tex.len(), mesh.triangles.len());
    let positions: Vec<[f64; 3]> = after(&t, "MODEL_POSITION_LIST").as_chunks::<3>().0.to_vec();
    let faces: Vec<[f64; 3]> = after(&t, "MESH_FACE_POSITION_LIST").as_chunks::<3>().0.to_vec();
    let mut face_tex = Vec::new();
    for (i, s) in t.iter().enumerate() {
        if s == "TEX_COORD:" {
            face_tex.push([1, 2, 3].map(|k| t[i + k].parse::<usize>().unwrap_or(usize::MAX)));
        }
    }
    assert_eq!(face_tex.len(), faces.len());
    // Each decoded corner (before placement) is a scene corner with the same coordinates.
    let local = crate::scene::local_meshes(&data).unwrap_or_else(|e| panic!("{e}"));
    let mesh = &local[0];
    let mut matched = 0;
    for (tri, tex) in mesh.triangles.iter().zip(&mesh.triangle_tex) {
        for c in 0..3 {
            let p = mesh.positions[tri[c] as usize];
            let uv = mesh.tex_coords[tex[c] as usize];
            let found = faces.iter().zip(&face_tex).any(|(f, ft)| {
                (0..3).any(|k| {
                    let q = positions[f[k] as usize];
                    let w = coords[ft[k]];
                    (0..3).all(|a| (p[a] - q[a]).abs() < 0.05) && (uv[0] - w[0]).abs() < 0.01 && (uv[1] - w[1]).abs() < 0.01
                })
            });
            matched += usize::from(found);
        }
    }
    assert_eq!(matched, mesh.triangles.len() * 3);
}
