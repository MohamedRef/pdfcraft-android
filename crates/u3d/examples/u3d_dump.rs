//! Prints what `pdfcraft_u3d::read` finds in U3D files: `cargo run -p pdfcraft-u3d --example u3d_dump -- a.u3d …`
fn main() {
    for path in std::env::args().skip(1) {
        let data = std::fs::read(&path).unwrap_or_default();
        match pdfcraft_u3d::read(&data) {
            Ok(s) => {
                let tris: usize = s.meshes.iter().map(|m| m.triangles.len()).sum();
                println!("{path}: {} meshes, {tris} triangles, failed {:?}", s.meshes.len(), s.failed);
                for m in &s.meshes {
                    println!(
                        "  {} / {}: {} pos, {} tri, {} normals, colour {:?}, per-tri {}",
                        m.node,
                        m.resource,
                        m.positions.len(),
                        m.triangles.len(),
                        m.normals.len(),
                        m.colour,
                        m.triangle_colours.is_some()
                    );
                }
            }
            Err(e) => println!("{path}: ERROR {e}"),
        }
    }
}
