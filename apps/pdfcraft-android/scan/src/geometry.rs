//! The scanner's four-side offset in source pixel coordinates, shared by the learned and classic detectors.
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

/// File-based Pro trim. The four source coordinates follow the ordered outer page
/// boundary. Samples land on a 1/32-pixel grid with white outside the photograph.
pub fn file_trim(rgb: &[u8], width: u32, height: u32, geometry: &[i32; 10]) -> Option<crate::Rgb> {
    use pdfcraft_geom::perspective::Homography;
    let (pixels, tail) = rgb.as_chunks::<3>();
    let (w, h) = (usize::try_from(width).ok()?, usize::try_from(height).ok()?);
    let dw = u16::try_from(geometry[8]).ok()?;
    let dh = u16::try_from(geometry[9]).ok()?;
    if !tail.is_empty() || w == 0 || h == 0 || w.checked_mul(h)? != pixels.len() || dw == 0 || dh == 0 {
        return None;
    }
    let count = usize::from(dw).checked_mul(usize::from(dh))?;
    // Apply the scanner's existing decoded-photo budget before allocating an enlarged trim.
    if count as u64 > crate::photo::MAX_PHOTO_PIXELS {
        return None;
    }
    let to = std::array::from_fn(|i| [f64::from(geometry[2 * i]), f64::from(geometry[2 * i + 1])]);
    let dx = f64::from(dw);
    let dy = f64::from(dh);
    let Homography(m) = Homography::from_points([[0., 0.], [dx, 0.], [dx, dy], [0., dy]], to)?;
    let at = |x: i32, y: i32| -> [u8; 3] {
        if x < 0 || y < 0 || x as usize >= w || y as usize >= h { [255; 3] } else { pixels[y as usize * w + x as usize] }
    };
    let mut data = Vec::with_capacity(count * 3);
    for y in 0..dh {
        let y = f64::from(y);
        let rx = m[1] * y + m[2];
        let ry = m[4] * y + m[5];
        let rw = m[7] * y + 1.0;
        for x in 0..dw {
            let x = f64::from(x);
            let den = rw + m[6] * x;
            if den.abs() < f64::EPSILON {
                data.extend_from_slice(&[255; 3]);
                continue;
            }
            let step = 32.0 / den;
            let fixed_x = ((rx + m[0] * x) * step).round_ties_even() as i32;
            let fixed_y = ((ry + m[3] * x) * step).round_ties_even() as i32;
            let xx = fixed_x >> 5;
            let yy = fixed_y >> 5;
            let fx = fixed_x & 31;
            let fy = fixed_y & 31;
            let [a, b, c, d] = [at(xx, yy), at(xx + 1, yy), at(xx, yy + 1), at(xx + 1, yy + 1)];
            for channel in 0..3 {
                let top = i32::from(a[channel]) * (32 - fx) + i32::from(b[channel]) * fx;
                let bottom = i32::from(c[channel]) * (32 - fx) + i32::from(d[channel]) * fx;
                data.push(((top * (32 - fy) + bottom * fy + 512) >> 10) as u8);
            }
        }
    }
    Some(crate::Rgb { width: u32::from(dw), height: u32::from(dh), data })
}

#[cfg(test)]
mod file_trim_tests {
    use super::file_trim;
    #[test]
    fn identity_fractional_samples_and_white_border() {
        let rgb: Vec<_> = (0..4 * 3 * 3).map(|i| i as u8).collect();
        let identity = [0, 0, 4, 0, 4, 3, 0, 3, 4, 3];
        assert_eq!(file_trim(&rgb, 4, 3, &identity).unwrap().data, rgb);
        let large = file_trim(&[0, 0, 0, 100, 20, 60], 2, 1, &[0, 0, 2, 0, 2, 1, 0, 1, 4, 1]).unwrap();
        assert_eq!(large.data, [0, 0, 0, 50, 10, 30, 100, 20, 60, 178, 138, 158]);
        assert!(file_trim(&rgb, 4, 3, &[0; 10]).is_none());
        assert!(file_trim(&rgb[..4], 4, 3, &identity).is_none());
    }
}
