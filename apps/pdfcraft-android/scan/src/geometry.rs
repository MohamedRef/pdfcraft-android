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

/// [`file_trim`] with [`crate::warp`]'s sampling (#1212's follow-up on text sharpness): the trim is
/// usually magnified to 3000 pixels on its long side, and a bicubic (Catmull-Rom) sample keeps a
/// stroke's edge steeper than the bilinear one, so the finish draws fewer grey fringe pixels.
/// Where the trim is shrunk, a grid of samples averages fine print instead of aliasing it. The
/// geometry is the same page boundary; [`file_trim`] samples output pixel `x` at the boundary's
/// point `x`, this one at its centre `x + 0.5`, as [`crate::warp`] does. Takes the photo's buffer,
/// which the caller drops anyway.
pub fn file_trim_sharp(rgb: Vec<u8>, width: u32, height: u32, geometry: &[i32; 10]) -> Option<crate::Rgb> {
    let dw = u32::try_from(geometry[8]).ok().filter(|&v| v > 0 && v <= u32::from(u16::MAX))?;
    let dh = u32::try_from(geometry[9]).ok().filter(|&v| v > 0 && v <= u32::from(u16::MAX))?;
    if u64::from(dw) * u64::from(dh) > crate::photo::MAX_PHOTO_PIXELS {
        return None;
    }
    let corners = std::array::from_fn(|i| [f64::from(geometry[2 * i]), f64::from(geometry[2 * i + 1])]);
    let photo = crate::Photo { width, height, rgb };
    crate::warp::rectify_corners(&photo, corners, dw, dh)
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

    #[test]
    fn the_sharp_trim_copies_a_frontal_page_and_refuses_what_file_trim_refuses() {
        let rgb: Vec<_> = (0..4 * 3 * 3).map(|i| i as u8).collect();
        let identity = [0, 0, 4, 0, 4, 3, 0, 3, 4, 3];
        assert_eq!(super::file_trim_sharp(rgb.clone(), 4, 3, &identity).unwrap().data, rgb);
        assert!(super::file_trim_sharp(rgb.clone(), 4, 3, &[0; 10]).is_none());
        assert!(super::file_trim_sharp(rgb[..4].to_vec(), 4, 3, &identity).is_none());
    }

    /// A page of thin dark strokes, photographed smaller and magnified 1.5 times as the trim is:
    /// the sharp trim's strokes are closer to the page drawn at the trim's size, with fewer
    /// grey pixels between ink and paper.
    #[test]
    fn the_sharp_trim_keeps_magnified_strokes_steeper() {
        // the page at 300 x 300: vertical strokes 3 px wide every 12 px, horizontal every 15 px
        let truth = |x: usize, y: usize| -> u8 { if x % 12 < 3 || y % 15 < 3 { 30 } else { 240 } };
        let (big, small) = (300usize, 200usize);
        // the photo: the page at 200 x 200, each pixel the mean of the page under it
        let mut photo = Vec::with_capacity(small * small * 3);
        for y in 0..small {
            for x in 0..small {
                let (mut sum, mut n) = (0u32, 0u32);
                for sy in (y * big / small)..((y + 1) * big).div_ceil(small) {
                    for sx in (x * big / small)..((x + 1) * big).div_ceil(small) {
                        sum += u32::from(truth(sx, sy));
                        n += 1;
                    }
                }
                let v = (sum / n) as u8;
                photo.extend([v, v, v]);
            }
        }
        let geometry = [0, 0, 200, 0, 200, 200, 0, 200, 300, 300];
        let soft = file_trim(&photo, 200, 200, &geometry).unwrap();
        let sharp = super::file_trim_sharp(photo, 200, 200, &geometry).unwrap();
        let score = |page: &crate::Rgb| {
            let (mut error, mut grey) = (0f64, 0usize);
            // away from the borders, where the two treat the last row differently
            for y in 6..294 {
                for x in 6..294 {
                    let v = page.data[(y * 300 + x) * 3];
                    error += (f64::from(v) - f64::from(truth(x, y))).powi(2);
                    grey += usize::from((70..=200).contains(&v));
                }
            }
            (error, grey)
        };
        let ((soft_error, soft_grey), (sharp_error, sharp_grey)) = (score(&soft), score(&sharp));
        assert!(sharp_error < soft_error * 0.95, "squared error {sharp_error} vs {soft_error}");
        assert!(sharp_grey < soft_grey, "grey pixels {sharp_grey} vs {soft_grey}");
    }
}
