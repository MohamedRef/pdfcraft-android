//! The eraser's patch fill (#506) on drawn pages with an exact answer: a ruled table with a blot
//! over a crossing, a dotted line, a hatched texture and a shaded band. Each is rubbed with the
//! edge fill (#503) and the patch fill, and both are measured against the clean page inside the
//! brush: the mean and the worst difference in levels.

use crate::look::Pixels;
use crate::markup::{Markup, Stroke, Tool, apply};

const W: usize = 400;
const H: usize = 600;

/// A page of light paper with a little grain, and `ink(x, y)` printed dark on it.
fn page(ink: &dyn Fn(usize, usize) -> bool) -> Vec<u8> {
    let mut seed = 0x2545_f491_4f6c_dd1du64;
    let mut data = Vec::with_capacity(W * H * 3);
    for y in 0..H {
        for x in 0..W {
            for warm in [0.98f32, 0.95, 0.88] {
                seed ^= seed << 13;
                seed ^= seed >> 7;
                seed ^= seed << 17;
                let g = (seed % 5) as f32 - 2.0;
                let v = if ink(x, y) { 40.0 } else { 245.0 * warm + g };
                data.push(v.round().clamp(0.0, 255.0) as u8);
            }
        }
    }
    data
}

/// `clean` with a dark blot of radius `r` at (cx, cy).
fn blotted(clean: &[u8], cx: f32, cy: f32, r: f32) -> Vec<u8> {
    let mut out = clean.to_vec();
    for y in 0..H {
        for x in 0..W {
            if (x as f32 + 0.5 - cx).hypot(y as f32 + 0.5 - cy) < r {
                let i = (y * W + x) * 3;
                out[i..i + 3].copy_from_slice(&[90, 70, 60]);
            }
        }
    }
    out
}

/// Rub a dab of `radius` at (cx, cy), with a short stroke so it is a stroke, with `tool`.
fn rub(page: &[u8], tool: Tool, cx: f32, cy: f32, radius: f32) -> Vec<u8> {
    let stroke = Stroke {
        tool,
        colour: [0; 3],
        width: 2.0 * radius / H as f32,
        points: vec![[(cx - 2.0) / W as f32, cy / H as f32, 1.0], [(cx + 2.0) / W as f32, cy / H as f32, 1.0]],
    };
    let mut pixels = Pixels::Rgb(page.to_vec());
    let done = apply(&mut pixels, W as u32, H as u32, 0, &Markup { turns: 0, strokes: vec![stroke], texts: Vec::new() });
    assert_eq!(done.erase, 1);
    let Pixels::Rgb(out) = pixels else { panic!() };
    out
}

/// The mean and worst grey difference from `clean` over the brush's core (inside radius r - 6,
/// past its soft edge).
fn off(out: &[u8], clean: &[u8], cx: f32, cy: f32, r: f32) -> (f32, f32) {
    let (mut sum, mut n, mut worst) = (0f32, 0f32, 0f32);
    for y in 0..H {
        for x in 0..W {
            if (x as f32 + 0.5 - cx).hypot(y as f32 + 0.5 - cy) >= r - 6.0 {
                continue;
            }
            let i = (y * W + x) * 3;
            let g = |d: &[u8]| 0.299 * f32::from(d[i]) + 0.587 * f32::from(d[i + 1]) + 0.114 * f32::from(d[i + 2]);
            let e = (g(out) - g(clean)).abs();
            sum += e;
            n += 1.0;
            worst = worst.max(e);
        }
    }
    (sum / n, worst)
}

/// Edge fill and patch fill on `clean` blotted at (cx, cy), rubbed with radius `r`: their (mean,
/// worst) off the clean page.
fn compare(name: &str, clean: &[u8], cx: f32, cy: f32, r: f32) -> ((f32, f32), (f32, f32)) {
    let dirty = blotted(clean, cx, cy, r - 8.0);
    let edge = off(&rub(&dirty, Tool::EraseEdge, cx, cy, r), clean, cx, cy, r);
    let patch = off(&rub(&dirty, Tool::ErasePatch, cx, cy, r), clean, cx, cy, r);
    let edge_all = off(&rub(&dirty, Tool::EraseEdge, cx, cy, r), clean, cx, cy, r + 14.0);
    let patch_all = off(&rub(&dirty, Tool::ErasePatch, cx, cy, r), clean, cx, cy, r + 14.0);
    eprintln!(
        "{name}, whole brush with its soft edge: edge fill mean {:.1} worst {:.0}; patch fill mean {:.1} worst {:.0}",
        edge_all.0, edge_all.1, patch_all.0, patch_all.1
    );
    eprintln!("{name}: edge fill mean {:.1} worst {:.0}; patch fill mean {:.1} worst {:.0}", edge.0, edge.1, patch.0, patch.1);
    (edge, patch)
}

/// A ruled table: 3-pixel rules every 50 pixels both ways; the blot is over a crossing.
#[test]
fn the_patch_fill_continues_a_table_crossing() {
    let clean = page(&|x, y| x % 50 < 3 || y % 50 < 3);
    let (edge, patch) = compare("table crossing", &clean, 201.5, 301.5, 26.0);
    assert!(patch.0 < 3.0 && patch.1 < 30.0 && edge.0 > 20.0, "patch {patch:?} edge {edge:?}");
}

/// A dotted line: 3 × 3 dots every 9 pixels along y 300.
#[test]
fn the_patch_fill_continues_a_dotted_line() {
    let clean = page(&|x, y| (300..303).contains(&y) && x % 9 < 3);
    let (edge, patch) = compare("dotted line", &clean, 200.0, 301.5, 22.0);
    assert!(patch.0 < 3.0 && patch.1 < 30.0 && edge.0 > 5.0, "patch {patch:?} edge {edge:?}");
}

/// A regular texture: diagonal hatching, 2 pixels in every 10.
#[test]
fn the_patch_fill_continues_a_hatched_texture() {
    let clean = page(&|x, y| (x + y) % 10 < 2);
    let (edge, patch) = compare("hatching", &clean, 200.0, 300.0, 24.0);
    assert!(patch.0 < 3.0 && patch.1 < 30.0 && edge.0 > 20.0, "patch {patch:?} edge {edge:?}");
}

/// Plain paper shaded across a band (the edge fill's own case, #503): the patch fill keeps the
/// shading, as the edge fill does, since it copies detail on top of the same shading.
#[test]
fn the_patch_fill_keeps_a_shaded_band() {
    let mut seed = 0x9e37_79b9_7f4a_7c15u64;
    let mut clean = Vec::with_capacity(W * H * 3);
    for y in 0..H {
        let v = match y {
            0..250 => 240.0,
            250..370 => 240.0 - 140.0 * (y - 250) as f32 / 120.0,
            _ => 100.0,
        };
        for _ in 0..W {
            for warm in [1.0f32, 0.95, 0.85] {
                seed ^= seed << 13;
                seed ^= seed >> 7;
                seed ^= seed << 17;
                clean.push((v * warm + (seed % 5) as f32 - 2.0).round().clamp(0.0, 255.0) as u8);
            }
        }
    }
    let (edge, patch) = compare("shaded band", &clean, 200.0, 310.0, 30.0);
    assert!(patch.0 < edge.0 + 2.0 && patch.1 < 16.0, "patch {patch:?} edge {edge:?}");
}

/// The same marks give the same bytes, and the page beyond the brush is untouched.
#[test]
fn the_patch_fill_is_deterministic_and_stays_in_the_brush() {
    let clean = page(&|x, y| x % 50 < 3 || y % 50 < 3);
    let dirty = blotted(&clean, 201.5, 301.5, 18.0);
    let a = rub(&dirty, Tool::ErasePatch, 201.5, 301.5, 26.0);
    let b = rub(&dirty, Tool::ErasePatch, 201.5, 301.5, 26.0);
    assert_eq!(a, b);
    for y in 0..H {
        for x in 0..W {
            if (x as f32 + 0.5 - 201.5).hypot(y as f32 + 0.5 - 301.5) > 26.0 + 9.0 {
                let i = (y * W + x) * 3;
                assert_eq!(a[i..i + 3], dirty[i..i + 3], "changed at {x},{y}");
            }
        }
    }
}

/// Its time on a 12 MP page (4000 × 3000) with a large brush (radius 60) along 1500 pixels, as Save
/// PDF draws it. Printed; the bound only catches a runaway.
#[test]
fn the_patch_fill_time_on_a_12_mp_page() {
    let (w, h) = (4000usize, 3000usize);
    let mut data = vec![0u8; w * h * 3];
    for y in 0..h {
        for x in 0..w {
            let v = if x % 80 < 4 || y % 60 < 4 || (x + 2 * y) % 23 < 2 { 50 } else { 235 };
            data[(y * w + x) * 3..(y * w + x) * 3 + 3].copy_from_slice(&[v, v, v]);
        }
    }
    let stroke = Stroke {
        tool: Tool::ErasePatch,
        colour: [0; 3],
        width: 120.0 / 4000.0,
        points: (0..=30).map(|k| [(1200.0 + 50.0 * k as f32) / w as f32, (1500.0 + 8.0 * k as f32) / h as f32, 1.0]).collect(),
    };
    let mut pixels = Pixels::Rgb(data);
    let clock = std::time::Instant::now();
    let done = apply(&mut pixels, w as u32, h as u32, 0, &Markup { turns: 0, strokes: vec![stroke], texts: Vec::new() });
    let ms = clock.elapsed().as_millis();
    eprintln!("12 MP, radius 60 along 1500 px: patch fill {ms} ms (engine says {} ms)", done.ms);
    assert_eq!(done.erase_patch, 1);
    assert!(ms < 60_000);
}

/// A black-and-white page: a rule crossing under a white-out blot comes back as ink, and the page
/// is still black and white.
#[test]
fn the_patch_fill_on_a_black_and_white_page() {
    use crate::enhance::Bitmap1;
    let stride = W.div_ceil(8);
    let ink = |x: usize, y: usize| x % 50 < 3 || y % 50 < 3;
    let bits = |blot: bool| {
        let mut data = vec![0u8; stride * H];
        for y in 0..H {
            for x in 0..W {
                let hidden = blot && (x as f32 + 0.5 - 201.5).hypot(y as f32 + 0.5 - 301.5) < 18.0;
                if hidden || !ink(x, y) {
                    data[y * stride + x / 8] |= 0x80 >> (x % 8);
                }
            }
        }
        Bitmap1 { width: W as u32, height: H as u32, data }
    };
    let stroke = Stroke {
        tool: Tool::ErasePatch,
        colour: [0; 3],
        width: 52.0 / H as f32,
        points: vec![[199.5 / W as f32, 301.5 / H as f32, 1.0], [203.5 / W as f32, 301.5 / H as f32, 1.0]],
    };
    let mut pixels = Pixels::Bilevel(bits(true));
    let done = apply(&mut pixels, W as u32, H as u32, 0, &Markup { turns: 0, strokes: vec![stroke], texts: Vec::new() });
    assert_eq!(done.erase_patch, 1);
    let Pixels::Bilevel(out) = pixels else { panic!() };
    let clean = bits(false);
    let wrong = (0..out.data.len()).map(|i| (out.data[i] ^ clean.data[i]).count_ones()).sum::<u32>();
    eprintln!("black and white table crossing: {wrong} pixels differ from the clean page");
    assert!(wrong < 10, "{wrong} pixels wrong");
}

/// A brush over most of a small page (the small scale shrinks further, and some patches have
/// nothing outside the brush near them): no panic, the same bytes twice, and every pixel is set.
#[test]
fn the_patch_fill_over_most_of_the_page() {
    let clean = page(&|x, y| (x + y) % 10 < 2);
    let run = || {
        let stroke = Stroke { tool: Tool::ErasePatch, colour: [0; 3], width: 0.5, points: vec![[0.2, 0.3, 1.0], [0.8, 0.7, 1.0]] };
        let mut pixels = Pixels::Rgb(clean.clone());
        apply(&mut pixels, W as u32, H as u32, 0, &Markup { turns: 0, strokes: vec![stroke], texts: Vec::new() });
        let Pixels::Rgb(out) = pixels else { panic!() };
        out
    };
    let (a, b) = (run(), run());
    assert_eq!(a, b);
    assert_eq!(a.len(), clean.len());
}
