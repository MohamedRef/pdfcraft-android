//! The scanner's saved-page tone/detail transfer and RGB565 preview quantisation.

fn tone(brightness: i32, contrast: i32) -> [i32; 256] {
    let exponent = 1. + f64::from(contrast) / if contrast < 0 { 60. } else { 10. };
    let mut curve = [0f32; 256];
    for (i, v) in curve[..128].iter_mut().enumerate() {
        *v = (128. * (i as f64 / 128.).powf(exponent)) as f32;
    }
    curve[128] = 128.;
    for i in 129..255 {
        curve[i] = 255. - curve[255 - i];
    }
    curve[255] = 255.;
    let gain = if brightness < 0 { (brightness + 60) as f32 / 60. } else { 60. / (60 - brightness) as f32 };
    curve.map(|v| ((f64::from(gain * (f64::from(v) + 0.5).trunc() as f32) + 0.5) as i32).min(255))
}

fn band(base: &[i32; 256], centre: i32, detail: i32) -> [u8; 256] {
    let left = centre - (100 - detail);
    let right = centre + (100 - detail);
    let low = (left - 30).max(0);
    let high = (right + 30).min(255);
    let value = base[centre as usize];
    std::array::from_fn(|i| {
        let x = i as i32;
        let out = if x >= left && x < right {
            value
        } else if x <= left && x > low {
            value + (left - x) * (base[low as usize] - value) / (left - low)
        } else if x >= right && x < high {
            value + (x - right) * (base[high as usize] - value) / (high - right)
        } else {
            base[i]
        };
        out as u8
    })
}

fn rgb565(p: &mut [u8; 3]) {
    let [r, g, b] = [p[0] & 248, p[1] & 252, p[2] & 248];
    *p = [r | (r >> 5), g | (g >> 6), b | (b >> 5)];
}

pub fn quantize(pixels: &mut [[u8; 3]]) {
    for p in pixels {
        rgb565(p);
    }
}

pub fn apply(pixels: &mut [[u8; 3]], brightness: i32, contrast: i32, detail: i32, packed: bool) {
    let mut counts = [0usize; 4096];
    for &[r, g, b] in pixels.iter() {
        let key = (usize::from(r >> 4) << 8) | usize::from(g & 240) | usize::from(b >> 4);
        counts[key] += 1;
    }
    let dominant = counts.iter().enumerate().rev().max_by_key(|(_, n)| *n).map_or(0, |(i, _)| i as i32);
    let base = tone(brightness.clamp(-50, 50), contrast.clamp(-50, 50));
    let tables = [(dominant >> 4) & 240, dominant & 240, (dominant << 4) & 240].map(|centre| band(&base, centre, detail.clamp(0, 100)));
    for p in pixels {
        if packed {
            p[0] |= 7;
            p[1] |= 3;
            p[2] |= 7;
        }
        for (v, table) in p.iter_mut().zip(&tables) {
            *v = table[usize::from(*v)];
        }
        if p[2] >= 226 && p[1] >= 226 {
            p[0] = p[1];
            p[2] = p[1];
        }
        if packed {
            rgb565(p);
        }
    }
}
