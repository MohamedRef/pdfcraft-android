//! PRC materials (#1164): glow, shine and pictures reach the GPU layers.

use super::*;
use craft_prc::{MeshScene, SceneMaterial, SceneMesh, SceneNode, ScenePrimitive, SceneTexture, TextureWrap, write_prc};
use pdfcraft_engine::model3d::{Model3d, Model3dKind};

/// A 3 × 2 PNG: top row red, bottom row blue.
fn png() -> Vec<u8> {
    let mut img = image::RgbaImage::new(3, 2);
    for x in 0..3 {
        img.put_pixel(x, 0, image::Rgba([255, 0, 0, 255]));
        img.put_pixel(x, 1, image::Rgba([0, 0, 255, 255]));
    }
    let mut out = std::io::Cursor::new(Vec::new());
    img.write_to(&mut out, image::ImageFormat::Png).unwrap();
    out.into_inner()
}

/// Two triangles side by side: one textured (u along x, v along y) under a glowing material,
/// one plain.
fn view(textured: bool) -> Model3dView {
    let tri = |dx: f64, material: usize, uvs: Vec<[f64; 2]>| ScenePrimitive {
        positions: vec![[dx, 0.0, 0.0], [dx + 1.0, 0.0, 0.0], [dx, 1.0, 0.0]],
        triangles: vec![[0, 1, 2]],
        material: Some(material),
        uvs,
        ..ScenePrimitive::default()
    };
    let node = |mesh| SceneNode { mesh: Some(mesh), ..SceneNode::default() };
    let scene = MeshScene {
        nodes: vec![SceneNode { children: vec![1, 2], ..SceneNode::default() }, node(0), node(1)],
        roots: vec![0],
        meshes: vec![
            SceneMesh { name: None, primitives: vec![tri(0.0, 0, vec![[0.0, 0.0], [1.0, 0.0], [0.0, 1.0]])] },
            SceneMesh { name: None, primitives: vec![tri(2.0, 1, vec![])] },
        ],
        materials: vec![
            SceneMaterial { rgba: [1.0, 1.0, 1.0, 1.0], texture: textured.then_some(0), emissive: [0.0, 1.0, 0.0], ..SceneMaterial::default() },
            SceneMaterial { rgba: [0.5, 0.5, 0.5, 1.0], ..SceneMaterial::default() },
        ],
        textures: if textured { vec![SceneTexture { image: png(), wrap: [TextureWrap::Clamp, TextureWrap::Repeat], alpha: false }] } else { vec![] },
        units_in_mm: 1.0,
    };
    let data = write_prc(&scene).unwrap().prc;
    Model3dView::new(Model3d { kind: Model3dKind::Prc, data }, None, Vec::new()).unwrap()
}

#[test]
fn a_picture_reaches_the_gpu_with_its_triangle_and_coordinates() {
    let v = view(true);
    let textures = v.textures().unwrap();
    assert_eq!(textures.len(), 1);
    let t = &textures[0];
    assert_eq!((t.width, t.height), (4, 2), "scaled to powers of two");
    assert_eq!((t.wrap_u.as_str(), t.wrap_v.as_str()), ("clamp", "repeat"));
    let rgba = t.rgba.to_vec();
    assert_eq!(&rgba[..4], &[255, 0, 0, 255], "rows from the top");
    assert_eq!(&rgba[rgba.len() - 4..], &[0, 0, 255, 255]);
    assert_eq!(t.vertex_count, 3, "only the textured triangle");
    let bytes = t.vertices.to_vec();
    let f = |at: usize| f32::from_le_bytes(bytes[at..at + 4].try_into().unwrap());
    // corner (0, 0) has PRC uv (0, 0): the picture's bottom left, t = 1 from the top
    let at = |k: usize, axis: usize| {
        let q = k * TEXTURED_STRIDE + axis * 2;
        t.origin[axis] + f32::from(u16::from_le_bytes(bytes[q..q + 2].try_into().unwrap())) / 65535.0 * t.size[axis]
    };
    let corners: Vec<_> = (0..3).map(|k| ([at(k, 0), at(k, 1)], [f(k * TEXTURED_STRIDE + 16), f(k * TEXTURED_STRIDE + 20)])).collect();
    assert!(corners.contains(&([0.0, 0.0], [0.0, 1.0])), "{corners:?}");
    assert!(corners.contains(&([0.0, 1.0], [0.0, 0.0])), "{corners:?}");
}

#[test]
fn a_glowing_material_makes_the_glow_layer_and_a_plain_one_does_not() {
    let v = view(true);
    let layer = v.finish_mesh().unwrap();
    assert_eq!(layer.vertex_count, 3, "only the glowing triangle");
    let bytes = layer.vertices.to_vec();
    assert_eq!(&bytes[16..20], &[0, 255, 0, 255], "its emissive colour");
    assert_eq!(&bytes[12..15], &[0, 0, 0], "no specular colour written");
    let plain = view(false);
    assert!(plain.textures().unwrap().is_empty());
    assert_eq!(plain.finish_mesh().unwrap().vertex_count, 3, "the glow stays without a picture");
}

/// The layers' triangles sit on the very positions of the triangles under them (#1330): the same
/// box and the same packed corners, or a depth test would hide patches of them.
#[test]
fn the_layers_share_the_packed_positions_of_the_mesh() {
    let v = view(true);
    let mesh = v.packed_mesh(0).unwrap();
    let under: Vec<&[u8]> = mesh.vertices.chunks(16).map(|c| &c[..12]).collect();
    let t = &v.textures().unwrap()[0];
    let layer = v.finish_mesh().unwrap();
    for (origin, size, vertices, stride) in [(&t.origin, &t.size, &t.vertices, TEXTURED_STRIDE), (&layer.origin, &layer.size, &layer.vertices, FINISH_STRIDE)] {
        assert_eq!((origin, size), (&mesh.origin, &mesh.size));
        let over: Vec<&[u8]> = vertices.chunks(stride).map(|c| &c[..12]).collect();
        assert_eq!(over.len(), 3);
        assert!(under.windows(3).any(|w| w == over), "{over:?}");
    }
}

#[test]
fn a_faded_parts_picture_and_glow_fade_with_it() {
    let v = view(true);
    v.parts().opacity.iter_mut().for_each(|o| *o = Some(0.5));
    let t = &v.textures().unwrap()[0];
    assert_eq!(t.vertices[15], 128, "the picture's colour is half see-through");
    let layer = v.finish_mesh().unwrap();
    assert_eq!(&layer.vertices[16..19], &[0, 128, 0], "half the glow");
    v.parts().opacity.iter_mut().for_each(|o| *o = Some(0.0));
    assert!(v.textures().unwrap().is_empty(), "nothing of a part that can't be seen");
}

#[test]
fn shininess_reads_as_a_phong_exponent() {
    assert_eq!(exponent(0.5), 64.0);
    assert_eq!(exponent(0.0), 1.0);
    assert_eq!(exponent(30.0), 30.0);
    assert_eq!(exponent(1000.0), 128.0);
    assert_eq!(exponent(f64::NAN), 1.0);
}

#[test]
fn raw_byte_pictures_are_read_by_their_stored_size() {
    let grey = decode(4, (2, 2), &[0, 128, 255, 64]).unwrap();
    assert_eq!(grey.dimensions(), (2, 2));
    assert_eq!(grey.get_pixel(1, 0).0, [128, 128, 128, 255]);
    assert!(decode(3, (2, 2), &[0; 15]).is_none(), "too short for 2 × 2 RGBA");
    assert!(decode(9, (2, 2), &[0; 16]).is_none());
}
