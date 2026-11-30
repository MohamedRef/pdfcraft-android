//! The eraser's patch fill (#506): continues lines and texture into what it rubs, which the edge
//! fill (#503) blends into a smooth surface.
//!
//! Exemplar-based inpainting (Criminisi, Pérez and Toyama 2004), in three parts:
//!
//! 1. **Shading apart from detail.** The edge fill's membrane (`PaperMap::from_edge`) is the page's
//!    smooth shading, carried across the brush. What is copied is the detail on top of it (the
//!    pixel minus the shading where it is), and it is put back on the shading where it lands. So a
//!    rule copied from the light side of a shaded page does not bring its light along.
//! 2. **Order and match at a small scale.** The rubbed area and what is around it are shrunk so
//!    the brush is about [`COARSE_RADIUS`] pixels across its radius (and the area stays under
//!    [`MAX_COARSE_HOLE`] pixels). There the area is filled from its edge inward, one 9 × 9 patch
//!    at a time, always at the edge point with the highest priority: how much of its patch is
//!    known (and how sure) times how strongly a line runs into the area there. Lines are carried
//!    through first, then the rest fills around them. Each patch copies the best-matching patch
//!    lying wholly outside the brush, near it.
//! 3. **Copy at full size.** Each rubbed pixel takes the page's own pixel at its patch's offset
//!    (scaled back up), so print and grain come out sharp, not enlarged.
//!
//! Deterministic: no randomness, ties go to the first candidate in reading order. On a
//! black-and-white page the copied pixels are ink or paper as they were.

use super::{Canvas, PaperMap, Path, eraser_cover, grey_of};

/// Half a patch's side at the small scale: patches are 9 × 9.
const HALF: i32 = 4;
/// The brush's radius at the small scale, in pixels.
const COARSE_RADIUS: f32 = 8.0;
/// The most rubbed pixels at the small scale; a larger area is shrunk further.
const MAX_COARSE_HOLE: usize = 6_000;
/// How far around a patch the match is looked for, at the small scale: at least and at most.
const SEARCH_MIN: i32 = 24;
const SEARCH_MAX: i32 = 48;
/// The weight, against a known cell's, of a candidate's detail where the patch is not known yet.
const UNKNOWN_WEIGHT: f32 = 0.05;

/// Continue what is around `paths` over them; returns the painted area in pixels (by weight).
pub(super) fn erase_patch(canvas: &mut Canvas, paths: &[Path]) -> f64 {
    let (w, h) = (canvas.w, canvas.h);
    let Some(((x0, y0, x1, y1), cover)) = eraser_cover(paths, w, h) else { return 0.0 };
    let bw = x1 - x0;
    let radius = paths.iter().flat_map(|p| p.points.iter().map(|&(_, _, r)| r)).fold(f32::MAX, f32::min);
    let rubbed = cover.iter().filter(|&&c| c > 0).count();
    let mut s = ((radius / COARSE_RADIUS).round() as usize).max(1);
    while rubbed / (s * s) > MAX_COARSE_HOLE {
        s += 1;
    }
    let search = (((radius / s as f32) * 4.0).ceil() as i32 + 2 * HALF).clamp(SEARCH_MIN, SEARCH_MAX);
    // the window looked at: the rubbed area and as far around it as a match can come from
    let reach = (search + HALF + 1) as usize * s;
    let wx0 = x0.saturating_sub(reach);
    let wy0 = y0.saturating_sub(reach);
    let wx1 = (x1 + reach).min(w);
    let wy1 = (y1 + reach).min(h);
    let side = ((radius / 2.0).round() as usize).clamp(3, 32);
    let shading = PaperMap::from_edge(canvas, (x0, y0, x1, y1), &cover, radius, reach.div_ceil(side) + 1);
    let rubbed_at = |x: usize, y: usize| x >= x0 && x < x1 && y >= y0 && y < y1 && cover[(y - y0) * bw + (x - x0)] > 0;

    // the small scale: each cell the mean detail (pixel minus shading) of s × s page pixels;
    // a cell is to be filled when any of its pixels is rubbed
    let cw = (wx1 - wx0).div_ceil(s);
    let ch = (wy1 - wy0).div_ceil(s);
    let mut detail = vec![[0f32; 3]; cw * ch];
    let mut hole = vec![false; cw * ch];
    for cy in 0..ch {
        for cx in 0..cw {
            let (px0, py0) = (wx0 + cx * s, wy0 + cy * s);
            let (px1, py1) = ((px0 + s).min(wx1), (py0 + s).min(wy1));
            let mut sum = [0f32; 3];
            let mut n = 0f32;
            for y in py0..py1 {
                for x in px0..px1 {
                    if rubbed_at(x, y) {
                        hole[cy * cw + cx] = true;
                    }
                    let c = canvas.colour_at(y * w + x);
                    for k in 0..3 {
                        sum[k] += c[k];
                    }
                    n += 1.0;
                }
            }
            let base = shading.at((px0 + px1) as f32 / 2.0, (py0 + py1) as f32 / 2.0);
            detail[cy * cw + cx] = [sum[0] / n - base[0], sum[1] / n - base[1], sum[2] / n - base[2]];
        }
    }
    let steps = fill_order(&mut detail, &hole, cw, ch, search);

    // full size: the patches again in the same order, each copied page pixel by page pixel. A
    // patch's offset is its cells' offset scaled up, moved by up to a cell's side either way to
    // where the page's detail lines up best with what is already known or laid around it (a
    // rule 50 pixels apart lands on the rule, not a pixel or two beside it). Matching uses the
    // detail's grey, every `stride`-th pixel.
    let fw = wx1 - wx0;
    let fh = wy1 - wy0;
    let (channels, bilevel) = (canvas.channels, canvas.bilevel);
    let original = &canvas.data;
    let colour_of = |i: usize| -> [f32; 3] {
        if channels == 1 {
            let v = f32::from(original[i]);
            [v, v, v]
        } else {
            [f32::from(original[i * 3]), f32::from(original[i * 3 + 1]), f32::from(original[i * 3 + 2])]
        }
    };
    // per window pixel: the page pixel it shows now (itself, or where a patch copied it from;
    // u32::MAX for a rubbed one not laid yet), and that pixel's detail grey
    let mut from = vec![u32::MAX; fw * fh];
    let mut grey = vec![0f32; fw * fh];
    for y in wy0..wy1 {
        for x in wx0..wx1 {
            let i = (y - wy0) * fw + (x - wx0);
            if !rubbed_at(x, y) {
                from[i] = i as u32;
                grey[i] = grey_of(colour_of(y * w + x)) - grey_of(shading.at(x as f32 + 0.5, y as f32 + 0.5));
            }
        }
    }
    let stride = s.div_ceil(3).max(1);
    let si = s as i64;
    for step in &steps {
        let Some((qx, qy)) = step.from else { continue };
        let base = (i64::from(qx - step.at.0) * si, i64::from(qy - step.at.1) * si);
        // the patch's page pixels in the window
        let tx0 = (i64::from(step.at.0 - HALF) * si).max(0);
        let ty0 = (i64::from(step.at.1 - HALF) * si).max(0);
        let tx1 = (i64::from(step.at.0 + HALF + 1) * si).min(fw as i64);
        let ty1 = (i64::from(step.at.1 + HALF + 1) * si).min(fh as i64);
        let mut best = (base, f32::MAX);
        for ey in -si..=si {
            for ex in -si..=si {
                let (ox, oy) = (base.0 + ex, base.1 + ey);
                let (mut cost, mut n) = (0f32, 0f32);
                let mut ty = ty0;
                while ty < ty1 {
                    let mut tx = tx0;
                    while tx < tx1 {
                        let t = ty as usize * fw + tx as usize;
                        if from[t] != u32::MAX {
                            let (sx, sy) = (tx + ox, ty + oy);
                            let d = if sx < 0 || sy < 0 || sx >= fw as i64 || sy >= fh as i64 {
                                255.0
                            } else {
                                let si_ = sy as usize * fw + sx as usize;
                                if from[si_] == si_ as u32 { grey[t] - grey[si_] } else { 255.0 }
                            };
                            cost += d * d;
                            n += 1.0;
                        }
                        tx += stride as i64;
                    }
                    ty += stride as i64;
                }
                let cost = if n > 0.0 { cost / n } else { 0.0 } + ((ex * ex + ey * ey) as f32) * 1e-3;
                if cost < best.1 {
                    best = ((ox, oy), cost);
                }
            }
        }
        let (ox, oy) = best.0;
        for &cell in &step.cells {
            let (cx, cy) = (cell % cw, cell / cw);
            for ty in cy * s..((cy + 1) * s).min(fh) {
                for tx in cx * s..((cx + 1) * s).min(fw) {
                    let t = ty * fw + tx;
                    if from[t] != u32::MAX {
                        continue;
                    }
                    let (sx, sy) = (tx as i64 + ox, ty as i64 + oy);
                    if sx < 0 || sy < 0 || sx >= fw as i64 || sy >= fh as i64 {
                        continue;
                    }
                    let src = sy as usize * fw + sx as usize;
                    if from[src] == src as u32 {
                        from[t] = src as u32;
                        grey[t] = grey[src];
                    }
                }
            }
        }
    }

    // what each rubbed pixel becomes, worked out before any is painted (the copies read the page)
    let mut targets: Vec<(usize, [f32; 3], f32)> = Vec::new();
    let mut total = 0f64;
    for y in y0..y1 {
        for x in x0..x1 {
            let k = f32::from(cover[(y - y0) * bw + (x - x0)]) / 255.0;
            if k <= 0.0 {
                continue;
            }
            total += f64::from(if bilevel { if k >= 0.5 { 1.0 } else { 0.0 } } else { k });
            let here = shading.at(x as f32 + 0.5, y as f32 + 0.5);
            let src = from[(y - wy0) * fw + (x - wx0)];
            let target = if src == u32::MAX {
                here
            } else {
                let (sx, sy) = (wx0 + src as usize % fw, wy0 + src as usize / fw);
                let c = colour_of(sy * w + sx);
                if bilevel {
                    c
                } else {
                    let there = shading.at(sx as f32 + 0.5, sy as f32 + 0.5);
                    [c[0] - there[0] + here[0], c[1] - there[1] + here[1], c[2] - there[2] + here[2]]
                }
            };
            targets.push((y * w + x, target, k));
        }
    }
    for (i, target, k) in targets {
        canvas.blend(i, target, k);
    }
    total
}

/// Fill the `hole` cells of `detail` (cw × ch) from the edge inward, patch by patch; returns the
/// patches in the order they were laid.
fn fill_order(detail: &mut [[f32; 3]], hole: &[bool], cw: usize, ch: usize, search: i32) -> Vec<Step> {
    let mut steps = Vec::new();
    let mut known: Vec<bool> = hole.iter().map(|&h| !h).collect();
    let mut sure: Vec<f32> = known.iter().map(|&k| if k { 1.0 } else { 0.0 }).collect();
    let mut left = hole.iter().filter(|&&h| h).count();
    if left == 0 {
        return steps;
    }
    // a candidate's centre must have its whole patch inside the window and outside the hole:
    // the hole's counts summed over the window (one row and column of zeros in front)
    let mut sums = vec![0u32; (cw + 1) * (ch + 1)];
    for y in 0..ch {
        for x in 0..cw {
            sums[(y + 1) * (cw + 1) + x + 1] =
                u32::from(hole[y * cw + x]) + sums[y * (cw + 1) + x + 1] + sums[(y + 1) * (cw + 1) + x] - sums[y * (cw + 1) + x];
        }
    }
    let clear = |cx: i32, cy: i32| -> bool {
        if cx - HALF < 0 || cy - HALF < 0 || cx + HALF >= cw as i32 || cy + HALF >= ch as i32 {
            return false;
        }
        let (ax, ay, bx, by) = ((cx - HALF) as usize, (cy - HALF) as usize, (cx + HALF + 1) as usize, (cy + HALF + 1) as usize);
        sums[by * (cw + 1) + bx] + sums[ay * (cw + 1) + ax] == sums[ay * (cw + 1) + bx] + sums[by * (cw + 1) + ax]
    };
    let lum = |c: [f32; 3]| grey_of(c);
    let patch_area = ((2 * HALF + 1) * (2 * HALF + 1)) as f32;
    while left > 0 {
        // the edge point with the highest priority
        let mut best: Option<(usize, f32)> = None;
        for cy in 0..ch {
            for cx in 0..cw {
                let i = cy * cw + cx;
                if known[i] {
                    continue;
                }
                let touches = [(1i32, 0i32), (-1, 0), (0, 1), (0, -1)].iter().any(|&(dx, dy)| {
                    let (nx, ny) = (cx as i32 + dx, cy as i32 + dy);
                    nx >= 0 && ny >= 0 && (nx as usize) < cw && (ny as usize) < ch && known[ny as usize * cw + nx as usize]
                });
                if !touches {
                    continue;
                }
                let mut confidence = 0f32;
                for oy in -HALF..=HALF {
                    for ox in -HALF..=HALF {
                        let (nx, ny) = (cx as i32 + ox, cy as i32 + oy);
                        if nx >= 0 && ny >= 0 && (nx as usize) < cw && (ny as usize) < ch {
                            let j = ny as usize * cw + nx as usize;
                            if known[j] {
                                confidence += sure[j];
                            }
                        }
                    }
                }
                confidence /= patch_area;
                let strength = line_strength(detail, &known, cw, ch, cx as i32, cy as i32, &lum);
                let priority = confidence * (strength + 0.001);
                if best.is_none_or(|(_, p)| priority > p) {
                    best = Some((i, priority));
                }
            }
        }
        let Some((at, _)) = best else { break };
        let (px, py) = ((at % cw) as i32, (at / cw) as i32);
        let confidence = {
            let mut c = 0f32;
            for oy in -HALF..=HALF {
                for ox in -HALF..=HALF {
                    let (nx, ny) = (px + ox, py + oy);
                    if nx >= 0 && ny >= 0 && (nx as usize) < cw && (ny as usize) < ch && known[ny as usize * cw + nx as usize] {
                        c += sure[ny as usize * cw + nx as usize];
                    }
                }
            }
            c / patch_area
        };
        // the best match near it: the least squared difference over its known cells, a little
        // more for a farther one so equal matches go to the nearest
        let mut found: Option<((i32, i32), f32)> = None;
        for qy in (py - search).max(HALF)..=(py + search).min(ch as i32 - 1 - HALF) {
            for qx in (px - search).max(HALF)..=(px + search).min(cw as i32 - 1 - HALF) {
                if !clear(qx, qy) {
                    continue;
                }
                let d2 = ((qx - px).pow(2) + (qy - py).pow(2)) as f32;
                let mut cost = d2 * 1e-3;
                let limit = found.map_or(f32::MAX, |(_, c)| c);
                'patch: for oy in -HALF..=HALF {
                    let (ty, sy) = (py + oy, qy + oy);
                    if ty < 0 || ty as usize >= ch {
                        continue;
                    }
                    for ox in -HALF..=HALF {
                        let tx = px + ox;
                        if tx < 0 || tx as usize >= cw {
                            continue;
                        }
                        let ti = ty as usize * cw + tx as usize;
                        let b = detail[sy as usize * cw + (qx + ox) as usize];
                        if !known[ti] {
                            // what would be laid where nothing is known yet, against the edge
                            // fill's answer (no detail): a little, so that among matches equally
                            // good where it is known, the one bringing in no stray line wins
                            cost += UNKNOWN_WEIGHT * (b[0] * b[0] + b[1] * b[1] + b[2] * b[2]);
                            continue;
                        }
                        let a = detail[ti];
                        cost += (a[0] - b[0]).powi(2) + (a[1] - b[1]).powi(2) + (a[2] - b[2]).powi(2);
                        if cost >= limit {
                            break 'patch;
                        }
                    }
                }
                if cost < limit {
                    found = Some(((qx, qy), cost));
                }
            }
        }
        let mut step = Step { at: (px, py), from: found.map(|(q, _)| q), cells: Vec::new() };
        for oy in -HALF..=HALF {
            for ox in -HALF..=HALF {
                let (tx, ty) = (px + ox, py + oy);
                if tx < 0 || ty < 0 || tx as usize >= cw || ty as usize >= ch {
                    continue;
                }
                let ti = ty as usize * cw + tx as usize;
                if known[ti] {
                    continue;
                }
                step.cells.push(ti);
                match found {
                    Some(((qx, qy), _)) => {
                        detail[ti] = detail[(qy + oy) as usize * cw + (qx + ox) as usize];
                    }
                    // nothing outside the hole near it: the shading alone
                    None => detail[ti] = [0.0; 3],
                }
                known[ti] = true;
                sure[ti] = confidence;
                left -= 1;
            }
        }
        steps.push(step);
    }
    steps
}

/// One patch of the fill at the small scale: centred on cell `at`, copied from the patch centred
/// on `from` (None: nothing to copy, the shading alone), filling `cells` (indices).
struct Step {
    at: (i32, i32),
    from: Option<(i32, i32)>,
    cells: Vec<usize>,
}

/// How strongly a line runs into the hole at (cx, cy): the strongest brightness step among the
/// known cells of its patch, turned along the line (the isophote), against the hole's edge
/// direction there, 0 to about 1.
fn line_strength(detail: &[[f32; 3]], known: &[bool], cw: usize, ch: usize, cx: i32, cy: i32, lum: &dyn Fn([f32; 3]) -> f32) -> f32 {
    let at = |x: i32, y: i32| -> Option<f32> {
        if x < 0 || y < 0 || x as usize >= cw || y as usize >= ch {
            return None;
        }
        let i = y as usize * cw + x as usize;
        known[i].then(|| lum(detail[i]))
    };
    let unknown = |x: i32, y: i32| -> f32 {
        if x < 0 || y < 0 || x as usize >= cw || y as usize >= ch {
            return 0.0;
        }
        if known[y as usize * cw + x as usize] { 0.0 } else { 1.0 }
    };
    // the edge's normal: the step of "unknown" across (cx, cy), Sobel
    let nx = (unknown(cx + 1, cy - 1) + 2.0 * unknown(cx + 1, cy) + unknown(cx + 1, cy + 1))
        - (unknown(cx - 1, cy - 1) + 2.0 * unknown(cx - 1, cy) + unknown(cx - 1, cy + 1));
    let ny = (unknown(cx - 1, cy + 1) + 2.0 * unknown(cx, cy + 1) + unknown(cx + 1, cy + 1))
        - (unknown(cx - 1, cy - 1) + 2.0 * unknown(cx, cy - 1) + unknown(cx + 1, cy - 1));
    let nl = (nx * nx + ny * ny).sqrt();
    if nl <= 0.0 {
        return 0.0;
    }
    let (nx, ny) = (nx / nl, ny / nl);
    let mut best = (0f32, 0f32, 0f32);
    for oy in -HALF..=HALF {
        for ox in -HALF..=HALF {
            let (x, y) = (cx + ox, cy + oy);
            let (Some(l), Some(r), Some(u), Some(d)) = (at(x - 1, y), at(x + 1, y), at(x, y - 1), at(x, y + 1)) else { continue };
            let (gx, gy) = ((r - l) / 2.0, (d - u) / 2.0);
            let m = gx * gx + gy * gy;
            if m > best.0 {
                best = (m, gx, gy);
            }
        }
    }
    // the isophote is the gradient turned a quarter: (-gy, gx)
    let (_, gx, gy) = best;
    ((-gy * nx + gx * ny).abs() / 255.0).min(1.0)
}
