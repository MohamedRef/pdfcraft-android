//! Exporting 3D models (#1181) and packing very large ones for the GPU (#1182).

use super::export::{Format, Shown, write};
use super::packed::{PACKED_STRIDE, pack};
use super::*;

/// A unit square in z = 0 as two triangles, plus a third triangle with a far smaller area.
fn square(colour: Option<[u8; 4]>, triangle_colours: Option<Vec<Option<[u8; 4]>>>) -> WorldMesh {
    let mut mesh = craft_prc::TriangleMesh::default();
    mesh.positions = vec![[0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [1.0, 1.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0], [0.01, 0.0, 1.0], [0.0, 0.01, 1.0]];
    mesh.triangles = vec![[0, 1, 2], [0, 2, 3], [4, 5, 6]];
    let mut m = WorldMesh::new(mesh);
    m.colour = colour;
    m.triangle_colours = triangle_colours;
    m
}

fn export(format: Format, shown: &[Shown<'_>], mm: Option<f64>) -> (Vec<u8>, u64) {
    let mut out = Vec::new();
    let n = write(format, shown, mm, &mut out).unwrap();
    (out, n)
}

fn u32_at(b: &[u8], at: usize) -> u32 {
    u32::from_le_bytes(b[at..at + 4].try_into().unwrap())
}

/// The JSON chunk and binary chunk of a `.glb`, checking the container on the way.
fn glb_parts(b: &[u8]) -> (serde_json::Value, Vec<u8>) {
    assert_eq!(&b[..4], b"glTF");
    assert_eq!(u32_at(b, 4), 2);
    assert_eq!(u32_at(b, 8) as usize, b.len());
    let json_len = u32_at(b, 12) as usize;
    assert_eq!(&b[16..20], b"JSON");
    assert_eq!(json_len % 4, 0);
    let json: serde_json::Value = serde_json::from_slice(&b[20..20 + json_len]).unwrap();
    let rest = &b[20 + json_len..];
    if rest.is_empty() {
        return (json, Vec::new());
    }
    let bin_len = u32_at(rest, 0) as usize;
    assert_eq!(&rest[4..8], b"BIN\0");
    assert_eq!(rest.len(), 8 + bin_len);
    (json, rest[8..].to_vec())
}

#[test]
fn glb_holds_a_node_per_part_and_a_material_per_colour() {
    let red = [255, 0, 0, 255];
    let half_blue = [0, 0, 255, 128];
    let a = square(Some(red), None);
    let b = square(Some(red), Some(vec![None, Some(half_blue), None]));
    let shown = [
        Shown { mesh: std::borrow::Cow::Borrowed(&a), alpha: 1.0, name: "Wall".into() },
        Shown { mesh: std::borrow::Cow::Borrowed(&b), alpha: 1.0, name: "Glass \"pane\"".into() },
    ];
    let (bytes, n) = export(Format::Glb, &shown, Some(25.4));
    assert_eq!(n, 6);
    let (json, bin) = glb_parts(&bytes);
    let nodes = json["nodes"].as_array().unwrap();
    assert_eq!(nodes[0]["name"], "Wall");
    assert_eq!(nodes[1]["name"], "Glass \"pane\"");
    let root = &nodes[json["scenes"][0]["nodes"][0].as_u64().unwrap() as usize];
    assert_eq!(root["children"], serde_json::json!([0, 1]));
    assert!((root["scale"][0].as_f64().unwrap() - 0.0254).abs() < 1e-12, "inches to metres");
    // red once for both meshes, the see-through blue blends
    let materials = json["materials"].as_array().unwrap();
    assert_eq!(materials.len(), 2);
    assert_eq!(materials[1]["alphaMode"], "BLEND");
    assert_eq!(json["meshes"][1]["primitives"].as_array().unwrap().len(), 2, "split by colour");
    // every accessor fits in the binary chunk
    for a in json["accessors"].as_array().unwrap() {
        let v = &json["bufferViews"][a["bufferView"].as_u64().unwrap() as usize];
        let size = if a["type"] == "VEC3" { 12 } else { 4 };
        assert_eq!(v["byteLength"].as_u64().unwrap(), a["count"].as_u64().unwrap() * size);
        assert!(v["byteOffset"].as_u64().unwrap() + v["byteLength"].as_u64().unwrap() <= bin.len() as u64);
        assert_eq!(v["byteOffset"].as_u64().unwrap() % 4, 0);
    }
    // the first mesh's positions: its seven corners, bounded by min/max
    let pos = &json["accessors"][json["meshes"][0]["primitives"][0]["attributes"]["POSITION"].as_u64().unwrap() as usize];
    assert_eq!(pos["count"], 7);
    assert_eq!(pos["min"], serde_json::json!([0.0, 0.0, 0.0]));
    assert_eq!(pos["max"], serde_json::json!([1.0, 1.0, 1.0]));
}

#[test]
fn an_empty_model_is_still_a_valid_glb() {
    let (bytes, n) = export(Format::Glb, &[], None);
    assert_eq!(n, 0);
    let (json, bin) = glb_parts(&bytes);
    assert!(bin.is_empty());
    assert!(json.get("meshes").is_none() && json.get("buffers").is_none());
}

#[test]
fn obj_names_each_part_and_colours_its_vertices() {
    let a = square(Some([255, 0, 0, 255]), None);
    let shown = [
        Shown { mesh: std::borrow::Cow::Borrowed(&a), alpha: 1.0, name: "Front wall".into() },
        Shown { mesh: std::borrow::Cow::Borrowed(&a), alpha: 1.0, name: "Back".into() },
    ];
    let (bytes, n) = export(Format::Obj, &shown, None);
    assert_eq!(n, 6);
    let text = String::from_utf8(bytes).unwrap();
    assert!(text.contains("\no Front_wall\n") && text.contains("\no Back\n"), "{text}");
    assert!(text.contains("\nv 1 1 0 1.0000 0.0000 0.0000\n"), "{text}");
    assert_eq!(text.lines().filter(|l| l.starts_with("v ")).count(), 14);
    // indices count across the file: the second part's faces use vertices 8..14
    let last = text.lines().filter(|l| l.starts_with("f ")).last().unwrap();
    assert_eq!(last, "f 12 13 14", "no stored normals: the reader shades flat");
}

#[test]
fn stl_writes_every_triangle_in_millimetres() {
    let a = square(None, None);
    let shown = [Shown { mesh: std::borrow::Cow::Borrowed(&a), alpha: 1.0, name: "x".into() }];
    let (bytes, n) = export(Format::Stl, &shown, Some(10.0));
    assert_eq!(n, 3);
    assert_eq!(bytes.len(), 84 + 3 * 50);
    assert_eq!(u32_at(&bytes, 80), 3);
    let f = |at: usize| f32::from_le_bytes(bytes[at..at + 4].try_into().unwrap());
    // the first facet: normal +z, then (0,0,0), (10,0,0) — the unit was centimetres
    assert_eq!([f(84), f(88), f(92)], [0.0, 0.0, 1.0]);
    assert_eq!([f(108), f(112), f(116)], [10.0, 0.0, 0.0]);
}

#[test]
fn a_hidden_or_clear_triangle_is_not_exported() {
    let a = square(Some([10, 20, 30, 255]), Some(vec![Some([0, 0, 0, 0]), None, None]));
    let shown = [Shown { mesh: std::borrow::Cow::Borrowed(&a), alpha: 1.0, name: "x".into() }];
    assert_eq!(export(Format::Stl, &shown, None).1, 2);
    let gone = [Shown { mesh: std::borrow::Cow::Borrowed(&a), alpha: 0.0, name: "x".into() }];
    assert_eq!(export(Format::Stl, &gone, None).1, 0);
    assert!(Format::parse("GLB").is_some() && Format::parse("ply").is_none());
}

#[test]
fn a_packed_corner_is_16_bytes_and_comes_back_to_its_position() {
    let a = square(Some([1, 2, 3, 255]), None);
    let p = pack(&[(&a, 1.0)], 0, [0.0, 0.0, 0.0], [1.0, 1.0, 1.0]);
    assert_eq!((p.vertex_count, p.opaque_vertex_count, p.dropped_triangles), (9, 9, 0));
    assert_eq!(p.vertices.len(), 9 * PACKED_STRIDE);
    let corner = |i: usize| {
        let b = &p.vertices[i * PACKED_STRIDE..(i + 1) * PACKED_STRIDE];
        let q = |k: usize| f32::from(u16::from_le_bytes([b[2 * k], b[2 * k + 1]])) / 65535.0;
        ([0, 1, 2].map(|k| p.origin[k] + q(k) * p.size[k]), [b[8] as i8, b[9] as i8, b[10] as i8], [b[12], b[13], b[14], b[15]])
    };
    let (pos, normal, colour) = corner(1);
    assert_eq!(pos, [1.0, 0.0, 0.0]);
    assert_eq!(normal, [0, 0, 127]);
    assert_eq!(colour, [1, 2, 3, 255]);
    // the tiny triangle is last: largest first
    assert_eq!(corner(8).0[2], 1.0);
}

#[test]
fn over_the_budget_the_largest_triangles_stay() {
    let a = square(None, None);
    let p = pack(&[(&a, 1.0)], 2, [0.0, 0.0, 0.0], [1.0, 1.0, 1.0]);
    assert_eq!((p.vertex_count, p.dropped_triangles), (6, 1));
    // both halves of the square stay, the small one at z = 1 goes
    assert!(p.vertices.chunks(PACKED_STRIDE).all(|c| u16::from_le_bytes([c[4], c[5]]) == 0));
}

#[test]
fn see_through_triangles_come_after_the_opaque_ones() {
    let a = square(Some([9, 9, 9, 255]), Some(vec![Some([9, 9, 9, 100]), None, None]));
    let p = pack(&[(&a, 1.0)], 0, [0.0, 0.0, 0.0], [1.0, 1.0, 1.0]);
    assert_eq!((p.vertex_count, p.opaque_vertex_count), (9, 6));
    assert_eq!(p.vertices[(6 * PACKED_STRIDE) + 15], 100);
}

/// The owner's building (#1182's reference) when the shared project folder holds it: the
/// packed mesh halves the GPU memory, and every export format reads back.
#[test]
fn the_building_packs_small_and_exports() {
    let path = "/mnt/project-files/uploads/hearth/d1423957-30b9-4b6c-9d02-52b19294292e";
    if !std::path::Path::new(path).exists() {
        return;
    }
    let s = MobileSession::new();
    let doc = s.open(path.into(), None).unwrap().id;
    let (page, spot) = (0..60u32).find_map(|p| s.models_3d(doc, p).ok()?.into_iter().next().map(|m| (p, m))).unwrap();
    let view = s.open_model_3d(doc, page, spot.index).unwrap();
    let t = std::time::Instant::now();
    let full = view.mesh().unwrap();
    let full_ms = t.elapsed().as_millis();
    let t = std::time::Instant::now();
    let packed = view.packed_mesh(0).unwrap();
    let packed_ms = t.elapsed().as_millis();
    eprintln!(
        "building: {} corners, 28-byte {} MB in {full_ms} ms, packed {} MB in {packed_ms} ms",
        full.vertex_count,
        full.vertices.len() >> 20,
        packed.vertices.len() >> 20
    );
    assert_eq!(packed.vertex_count, full.vertex_count);
    assert_eq!(packed.opaque_vertex_count, full.opaque_vertex_count);
    assert_eq!(packed.vertices.len() * 28, full.vertices.len() * 16);
    let budget = view.packed_mesh(100_000).unwrap();
    assert_eq!(budget.vertex_count, 300_000);
    let dir = std::env::temp_dir().join(format!("pdfcraft-export-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    for f in ["glb", "obj", "stl"] {
        let out = dir.join(format!("building.{f}"));
        let t = std::time::Instant::now();
        let n = view.export_to(f.into(), out.to_string_lossy().into_owned()).unwrap();
        eprintln!("building.{f}: {n} triangles, {} MB in {} ms", std::fs::metadata(&out).unwrap().len() >> 20, t.elapsed().as_millis());
        assert_eq!(n * 3, u64::from(full.vertex_count));
        if f == "glb" {
            glb_parts(&std::fs::read(&out).unwrap());
        }
    }
}
