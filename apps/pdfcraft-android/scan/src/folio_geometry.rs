//! Folio's four-side offset in source pixel coordinates, shared by the learned and classic detectors.
//! The reference computes unit vectors in single precision and their determinant in double precision.

pub fn offset_border(points: [i32; 8], distance: f32) -> [i32; 8] {
    let mut unit = [[0f32; 2]; 4];
    for (i, side) in unit.iter_mut().enumerate() {
        let next = (i + 1) % 4;
        let dx = (points[2 * next] - points[2 * i]) as f32;
        let dy = (points[2 * next + 1] - points[2 * i + 1]) as f32;
        let inv = 1. / ((dx * dx + dy * dy) as f64).sqrt() as f32;
        *side = [dx * inv, dy * inv];
    }
    let mut out = points;
    for i in 0..4 {
        let prev = unit[(i + 3) % 4];
        let here = unit[i];
        let cross = (f64::from(prev[0]) * f64::from(here[1]) - f64::from(prev[1]) * f64::from(here[0])) as f32;
        let scale = distance / cross;
        for axis in 0..2 {
            let v = points[2 * i + axis] as f32 + (here[axis] - prev[axis]) * scale;
            // Match Math.rint -> long -> int, also for coincident or collinear points.
            out[2 * i + axis] = v.round_ties_even() as i64 as i32;
        }
    }
    out
}
