//! U3D models (#1166): `pdfcraft-u3d` reads the scene, and its placed meshes become the same
//! [`WorldMesh`]es a PRC model assembles to, so the viewer draws and turns both alike.

use craft_prc::TriangleMesh;
use pdfcraft_prc_render::WorldMesh;
use pdfcraft_u3d::{Scene, SceneMesh};

/// The meshes of a U3D file, in world coordinates.
pub(super) fn read(data: &[u8]) -> Result<(Scene, Vec<WorldMesh>), pdfcraft_u3d::U3dError> {
    let mut scene = pdfcraft_u3d::read(data)?;
    let meshes = std::mem::take(&mut scene.meshes).into_iter().map(world_mesh).collect();
    Ok((scene, meshes))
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
