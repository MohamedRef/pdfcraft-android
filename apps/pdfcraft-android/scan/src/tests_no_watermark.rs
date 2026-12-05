//! No Watermark (#1043) on a drawn page: a grey and a pale red watermark go; print (also where the
//! watermark crosses it), a dark blue signature and a photograph stay.

use crate::no_watermark::{Cleared, apply, clear};

const W: usize = 700;
const H: usize = 900;

struct Page {
    rgb: Vec<u8>,
    print: Vec<(usize, usize)>,
    grey_mark: Vec<(usize, usize)>,
    red_mark: Vec<(usize, usize)>,
    signature: Vec<(usize, usize)>,
    /// Saturated red, green and mid-blue ink: corrections, stamps, headings.
    coloured_ink: Vec<(usize, usize)>,
    photo: Vec<(usize, usize)>,
}

fn set(rgb: &mut [u8], x: usize, y: usize, c: [u8; 3]) {
    let i = 3 * (y * W + x);
    rgb[i..i + 3].copy_from_slice(&c);
}

fn get(rgb: &[u8], (x, y): (usize, usize)) -> [i32; 3] {
    let i = 3 * (y * W + x);
    [rgb[i], rgb[i + 1], rgb[i + 2]].map(i32::from)
}

/// A tiny deterministic noise source.
fn noise(seed: &mut u32) -> u32 {
    *seed ^= *seed << 13;
    *seed ^= *seed >> 17;
    *seed ^= *seed << 5;
    *seed
}

fn paper(y: usize) -> [u8; 3] {
    let d = (y * 16 / H) as u8;
    [247 - d, 243 - d, 233 - d]
}

fn page() -> Page {
    let mut rgb = vec![0u8; W * H * 3];
    for y in 0..H {
        for x in 0..W {
            set(&mut rgb, x, y, paper(y));
        }
    }
    let mut grey_mark = Vec::new();
    let mut red_mark = Vec::new();
    // a diagonal band of thick watermark "letters" (12 px strokes), grey in the upper half and
    // pale red in the lower half
    for k in 0..9 {
        let (cx, cy) = (90 + k * 65, 560 - k * 50);
        for s in 0..60 {
            for t in -6i32..6 {
                let (x, y) = ((cx + s / 2) + t, (cy - s) + t / 2);
                let (x, y) = (x as usize, y as usize);
                if y < 330 {
                    set(&mut rgb, x, y, [198, 198, 200]);
                    grey_mark.push((x, y));
                } else {
                    set(&mut rgb, x, y, [238, 176, 172]);
                    red_mark.push((x, y));
                }
            }
        }
    }
    let mut print = Vec::new();
    for row in 0..16 {
        let y0 = 50 + row * 32;
        for k in 0..46 {
            let x0 = 40 + k * 13;
            let tall = 10 + (k * 7 % 6);
            for y in y0..y0 + tall {
                for x in x0..x0 + 3 {
                    set(&mut rgb, x, y, [30, 28, 32]);
                }
                print.push((x0 + 1, y));
            }
        }
    }
    let mut signature = Vec::new();
    for s in 0..1500 {
        let t = s as f32 / 1500.0;
        let (x, y) = ((420.0 + 220.0 * t) as usize, (600.0 + 20.0 * (t * 30.0).sin()) as usize);
        for d in 0..3 {
            set(&mut rgb, x, y + d, [30, 50, 150]);
        }
        signature.push((x, y + 1));
    }
    let mut coloured_ink = Vec::new();
    for (k, c) in [[220u8, 40, 40], [30, 150, 60], [60, 100, 200]].into_iter().enumerate() {
        let y0 = 680 + k * 40;
        for y in y0..y0 + 6 {
            for x in 400..640 {
                set(&mut rgb, x, y, c);
                if y == y0 + 3 {
                    coloured_ink.push((x, y));
                }
            }
        }
    }
    let mut photo = Vec::new();
    let mut seed = 7u32;
    for y in 640..860 {
        for x in 60..320 {
            let n = (noise(&mut seed) % 50) as u8;
            let base = 120 + ((x + y) % 60) as u8;
            set(&mut rgb, x, y, [base + n / 2, (base / 2) + n, 190 - n]);
            photo.push((x, y));
        }
    }
    Page { rgb, print, grey_mark, red_mark, signature, coloured_ink, photo }
}

fn luma(c: [i32; 3]) -> i32 {
    (77 * c[0] + 150 * c[1] + 29 * c[2]) >> 8
}

fn share(points: &[(usize, usize)], rgb: &[u8], ok: impl Fn([i32; 3]) -> bool) -> f32 {
    points.iter().filter(|&&p| ok(get(rgb, p))).count() as f32 / points.len().max(1) as f32
}

#[test]
fn watermark_goes_print_signature_and_photo_stay() {
    let mut p = page();
    // print and the signature were drawn over the watermark: judge only what still shows of it
    let shows = |rgb: &[u8], q: (usize, usize)| luma(get(rgb, q)) > 150;
    let rgb = p.rgb.clone();
    p.grey_mark.retain(|&q| shows(&rgb, q));
    p.red_mark.retain(|&q| shows(&rgb, q));
    let (out, done) = apply(p.rgb.as_chunks::<3>().0, W, H);
    let magic =
        crate::folio_apply(&crate::Rgb { width: W as u32, height: H as u32, data: p.rgb.clone() }, crate::Look::MagicColor, 100).unwrap_or_default();
    let white = |c: [i32; 3]| c.iter().all(|&v| v >= 245);
    // the watermark is still visible after Magic Color alone (the test means something)
    assert!(share(&p.grey_mark, &magic, white) < 0.2, "grey already white in Magic Color: {}", share(&p.grey_mark, &magic, white));
    assert!(share(&p.red_mark, &magic, white) < 0.2, "red already white in Magic Color: {}", share(&p.red_mark, &magic, white));
    assert!(share(&p.grey_mark, &out, white) > 0.95, "grey left: {} {done:?}", share(&p.grey_mark, &out, white));
    assert!(share(&p.red_mark, &out, white) > 0.95, "red left: {} {done:?}", share(&p.red_mark, &out, white));
    assert!(share(&p.print, &out, |c| luma(c) < 80) > 0.97, "print: {}", share(&p.print, &out, |c| luma(c) < 80));
    // dark coloured ink stays as Magic Color made it
    let kept = p.signature.iter().filter(|&&q| get(&out, q) == get(&magic, q)).count() as f32 / p.signature.len() as f32;
    assert!(kept > 0.97, "signature changed: {kept}");
    // saturated red, green and mid-blue ink is not a watermark
    let ink = p.coloured_ink.iter().filter(|&&q| get(&out, q) == get(&magic, q)).count() as f32 / p.coloured_ink.len() as f32;
    assert!(ink > 0.97, "coloured ink changed: {ink}");
    // the photograph's inside is as Magic Color made it
    let inner: Vec<_> = p.photo.iter().copied().filter(|&(x, y)| (100..280).contains(&x) && (680..820).contains(&y)).collect();
    assert!(share(&inner, &out, |c| !white(c)) > 0.99);
    let same = inner.iter().filter(|&&q| get(&out, q) == get(&magic, q)).count() as f32 / inner.len() as f32;
    assert!(same > 0.95, "photo changed: {same}");
    assert!(done.cleared > 0.005 && done.photo > 0.03 && done.tone_found, "{done:?}");
}

/// Writes the drawn page, Magic Color and No Watermark side by side as a PPM when
/// `NO_WATERMARK_PICTURE` names a file (for a pull request's picture; not part of the run).
#[test]
fn picture_for_review() {
    let Ok(path) = std::env::var("NO_WATERMARK_PICTURE") else { return };
    let p = page();
    let magic = crate::folio_apply(&crate::Rgb { width: W as u32, height: H as u32, data: p.rgb.clone() }, crate::Look::MagicColor, 100).unwrap_or_default();
    let (out, _) = apply(p.rgb.as_chunks::<3>().0, W, H);
    let mut ppm = format!("P6 {} {} 255\n", W * 3, H).into_bytes();
    for y in 0..H {
        for img in [&p.rgb, &magic, &out] {
            ppm.extend_from_slice(&img[3 * y * W..3 * (y + 1) * W]);
        }
    }
    let _ = std::fs::write(path, ppm);
}

#[test]
fn the_same_bytes_give_the_same_page() {
    let p = page();
    let a = apply(p.rgb.as_chunks::<3>().0, W, H);
    let b = apply(p.rgb.as_chunks::<3>().0, W, H);
    assert_eq!(a, b);
}

#[test]
fn wrong_sized_input_changes_nothing() {
    let mut bad = vec![9u8; 10];
    assert_eq!(clear(&mut bad, 2, 2), Cleared::default());
    assert_eq!(bad, vec![9u8; 10]);
}
