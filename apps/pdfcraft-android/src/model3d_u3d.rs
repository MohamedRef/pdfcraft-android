//! U3D models (#1166): `pdfcraft-u3d` reads the scene, and its placed meshes become the same
//! [`WorldMesh`]es a PRC model assembles to, so the viewer draws and turns both alike.

use craft_prc::TriangleMesh;
use pdfcraft_prc_render::WorldMesh;
use pdfcraft_u3d::{Scene, SceneMesh};

use super::{Assembled, PartNode};

/// The meshes of a U3D file, in world coordinates, each with the node it places.
pub(super) fn read(data: &[u8]) -> Result<(Scene, Vec<(String, WorldMesh)>), pdfcraft_u3d::U3dError> {
    let mut scene = pdfcraft_u3d::read(data)?;
    let meshes = std::mem::take(&mut scene.meshes).into_iter().map(|m| (m.node.clone(), world_mesh(m))).collect();
    Ok((scene, meshes))
}

/// The parts list of a U3D model: one part per node, holding each placement of it.
pub(super) fn parts(named: Vec<(String, WorldMesh)>) -> Assembled {
    let mut tree: Vec<PartNode> = Vec::new();
    let mut meshes = Vec::with_capacity(named.len());
    for (i, (node, mesh)) in named.into_iter().enumerate() {
        match tree.iter_mut().find(|p| p.name.as_deref() == Some(node.as_str())) {
            Some(part) => part.placements.push(i),
            None => tree.push(PartNode { name: Some(node), uid: None, parent: None, depth: 0, placements: vec![i] }),
        }
        meshes.push(mesh);
    }
    Assembled { placement_of: (0..meshes.len()).collect(), placements: meshes.len(), finishes: Vec::new(), meshes, tree }
}

fn world_mesh(m: SceneMesh) -> WorldMesh {
    let mut mesh = TriangleMesh::default();
    mesh.faces = vec![0..m.triangles.len()];
    mesh.positions = m.positions;
    mesh.triangles = m.triangles;
    mesh.normals = m.normals;
    mesh.triangle_normals = m.triangle_normals;
    WorldMesh { mesh, colour: m.colour, triangle_colours: m.triangle_colours }
}
