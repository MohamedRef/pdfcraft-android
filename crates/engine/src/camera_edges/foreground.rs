//! Select the foremost sheet when two pieces of paper share approximately parallel sides.
//! The input is the proposed page rectified to a 224-pixel square with 32 pixels of context.
//! Require two end seams, a ledge at the outer silhouette and a recessed shadow on the far side.

const MARGIN: i32 = 32;
const SPAN: i32 = 224;
const SIDE: usize = (2 * MARGIN + SPAN) as usize;

#[derive(Clone, Copy)]
struct View<'a> {
    data: &'a [u8],
    turn: usize,
}

impl View<'_> {
    fn at(self, x: i32, y: i32) -> i32 {
        let (x, y) = (x as usize, y as usize);
        let last = SIDE - 1;
        i32::from(
            self.data[match self.turn {
                0 => y * SIDE + x,
                1 => x * SIDE + last - y,
                2 => (last - y) * SIDE + last - x,
                _ => (last - x) * SIDE + y,
            }],
        )
    }
}

fn median<const N: usize>(mut values: [i32; N]) -> i32 {
    *values.select_nth_unstable(N / 2).1
}

fn middle<const N: usize>(values: &[i32; SIDE], start: i32) -> i32 {
    median::<N>(std::array::from_fn(|i| values[start as usize + i]))
}

fn edge_origin(direction: i32) -> i32 {
    if direction > 0 { MARGIN } else { MARGIN + SPAN }
}

struct Profile {
    x: [i32; SIDE],
    strength: [i32; SIDE],
}

impl Profile {
    fn trace(blurred: View, direction: i32) -> Self {
        let origin = edge_origin(direction);
        let mut s = Self { x: [0; SIDE], strength: [0; SIDE] };
        for y in 16..SIDE as i32 - 10 {
            let mut high = i32::MIN;
            for p in origin - 24..=origin + 24 {
                let contrast = blurred.at(p + direction * 2, y) + blurred.at(p + direction * 4, y)
                    - blurred.at(p - direction * 2, y)
                    - blurred.at(p - direction * 4, y);
                if contrast > high {
                    high = contrast;
                    s.x[y as usize] = p;
                }
            }
            s.strength[y as usize] = high / 2;
        }
        s
    }

    fn jumps(&self, raw: View, direction: i32, outward: bool) -> Vec<Jump> {
        let (start, limit, minimum, tolerance, contrast_minimum) =
            if outward { (MARGIN + 25, MARGIN + SPAN - 31, 6, 3, 18) } else { (MARGIN + 75, MARGIN + SPAN + 5, 2, 4, 13) };
        let mut found: Vec<Jump> = Vec::new();
        for y in start..limit {
            let (before, after) = if outward {
                (middle::<7>(&self.x, y - 9), middle::<7>(&self.x, y + 3))
            } else {
                (middle::<5>(&self.x, y - 7), middle::<5>(&self.x, y + 3))
            };
            let change = (before - after) * direction * if outward { 1 } else { -1 };
            if !(minimum..=23).contains(&change) {
                continue;
            }
            if (3..=if outward { 8 } else { 7 })
                .any(|i| (self.x[(y - i) as usize] - before).abs() > tolerance || (self.x[(y + i) as usize] - after).abs() > tolerance)
            {
                continue;
            }
            let contrast = middle::<5>(&self.strength, y - 7).min(middle::<5>(&self.strength, y + 3));
            if contrast < contrast_minimum {
                continue;
            }
            if outward {
                // Inside this strip, the ledge replaces the desk with the front sheet.
                let abrupt = (-3..=1).map(|i| direction * (self.x[(y + i) as usize] - self.x[(y + i + 3) as usize])).max().unwrap_or_default();
                let x = (before + after) / 2;
                let above = median::<5>(std::array::from_fn(|i| raw.at(x, y - 7 + i as i32)));
                let below = median::<5>(std::array::from_fn(|i| raw.at(x, y + 3 + i as i32)));
                if f64::from(abrupt) < 0.67 * f64::from(change) || f64::from(below - above) < 0.54 * f64::from(contrast) {
                    continue;
                }
            }
            let jump = Jump { y, width: change };
            if let Some(last) = found.last_mut().filter(|j| y - j.y <= 6) {
                if change > last.width {
                    *last = jump;
                }
            } else {
                found.push(jump);
            }
        }
        found
    }
}

#[derive(Clone, Copy)]
struct Jump {
    y: i32,
    width: i32,
}

#[derive(Clone, Copy, Default)]
struct Seam {
    score: f32,
    near: i32,
    slope: i32,
}

fn seam(raw: View, y: i32, direction: i32, terminal: bool) -> Seam {
    let mut best = Seam::default();
    let origin = edge_origin(direction);
    for slope in (-20i32..=20).step_by(2) {
        for near in y - 3..=y + 4 {
            if near.min(near + slope) < 14 || near.max(near + slope) > SIDE as i32 - 14 {
                continue;
            }
            let mut upper = [0; 105];
            let mut lower = [0; 105];
            let mut upper_noise = [0; 105];
            let mut lower_noise = [0; 105];
            let strips: [i32; 15] = std::array::from_fn(|strip| {
                median::<7>(std::array::from_fn(|j| {
                    let k = strip * 7 + j;
                    let u = 4 + k as i32 * 2;
                    let x = origin + direction * u;
                    let v = near + (f64::from(slope * u) / f64::from(SPAN)).round_ties_even() as i32;
                    upper[k] = raw.at(x, v - 8);
                    lower[k] = raw.at(x, v + 9);
                    upper_noise[k] = (upper[k] - raw.at(x, v - 12)).abs();
                    lower_noise[k] = (lower[k] - raw.at(x, v + 13)).abs();
                    raw.at(x, v + 2) - raw.at(x, v - 3)
                }))
            });
            for sign in [-1, 1] {
                let samples = strips.map(|v| v * sign);
                let votes = samples.iter().filter(|&&s| s > 2).count() as i32;
                let sum: i32 = samples.iter().map(|&s| s.clamp(-6, 18)).sum();
                let score = (sum + 4 * votes) as f32 / 15. - 0.09 * slope.abs() as f32 - 0.12 * (near - y).abs() as f32;
                let endpoint = samples[..3].iter().max().min(samples[12..].iter().max()).copied().unwrap_or_default();
                let (min_votes, min_endpoint, max_difference) = if terminal { (12, 6, 22) } else { (5, 2, 24) };
                if score <= best.score || votes < min_votes || endpoint < min_endpoint {
                    continue;
                }
                if (median(upper) - median(lower)).abs() > max_difference || median(upper_noise) > 18 || median(lower_noise) > 18 {
                    continue;
                }
                best = Seam { score, near, slope };
            }
        }
    }
    best
}

struct Recess {
    top: i32,
    bottom: i32,
    support: f32,
    strength: i32,
}
fn recess(raw: View, far: &Profile, top: i32, bottom: i32, into: i32) -> Recess {
    let start = middle::<7>(&far.x, top + 3);
    let end = middle::<7>(&far.x, bottom - 10);
    let mut best = Recess { top: 0, bottom: 0, support: 0., strength: 0 };
    for a in (3..=19).step_by(2) {
        for b in (3..=19).step_by(2) {
            let (x1, x2) = (start + into * a, end + into * b);
            let mut valid = 0;
            let changes: [i32; 23] = std::array::from_fn(|i| {
                let f = (i + 1) as f64 / 24.;
                let y = (f64::from(top) + f64::from(bottom - top) * f).round() as i32;
                let x = (f64::from(x1) + f64::from(x2 - x1) * f).round() as i32;
                if (3..=22).contains(&((x - far.x[y as usize]) * into)) {
                    valid += 1;
                }
                (-1..=1).map(|j| raw.at(x + into * 2, y + j) - raw.at(x - into * 2, y + j)).sum::<i32>() / 3
            });
            if valid < 20 {
                continue;
            }
            let support = changes.iter().filter(|&&v| v >= 3).count() as f32 / 23.;
            let strength = median(changes);
            if strength as f32 + 8. * support > best.strength as f32 + 8. * best.support {
                best = Recess { top: x1, bottom: x2, support, strength };
            }
        }
    }
    best
}

// A physical paper seam has either a sustained surface step, in either direction,
// or a shadow cast just outside the foreground sheet. A centered printed line on
// the same paper loses the step when sampled farther from the line.
fn separated_terminal_surface(tile: View<'_>, left: [i32; 2], right: [i32; 2]) -> bool {
    const COUNT: usize = 49;
    let dx = (right[0] - left[0]) as f32;
    let dy = (right[1] - left[1]) as f32;
    let length = dx.hypot(dy);
    if length < 1. {
        return false;
    }
    let (nx, ny) = (-dy / length, dx / length);
    let (mut light, mut dark, mut narrow_shadow) = (0, 0, 0);
    for sample in 0..COUNT {
        let along = 0.10 + 0.80 * sample as f32 / (COUNT - 1) as f32;
        let (x, y) = (left[0] as f32 + along * dx, left[1] as f32 + along * dy);
        let at = |d: f32| {
            let row = (y + d * ny).round() as i32;
            let col = (x + d * nx).round() as i32;
            tile.at(col.clamp(0, SIDE as i32 - 1), row.clamp(0, SIDE as i32 - 1))
        };
        let step = at(-9.) - at(9.);
        light += usize::from(step >= 8);
        dark += usize::from(step <= -8);
        let front = at(-3.);
        let lip = at(3.);
        let backing = at(9.);
        narrow_shadow += usize::from(front - lip >= 12 && backing - lip >= 8);
    }
    light.max(dark) * 5 >= COUNT * 3 || narrow_shadow * 5 >= COUNT * 4
}

/// Four normalized corners in the coordinate system of the initial 224-pixel proposal.
/// A missing result preserves the caller's existing crop.
pub fn select_tile(tile: &[u8]) -> Option<[f32; 8]> {
    if tile.len() != SIDE * SIDE {
        return None;
    }
    let mut blurred = vec![0; tile.len()];
    for y in 1..SIDE - 1 {
        for x in 1..SIDE - 1 {
            let start = (y - 1) * SIDE + x - 1;
            let sum: i32 = (0..3).map(|dy| tile[start + dy * SIDE..start + dy * SIDE + 3].iter().map(|&v| i32::from(v)).sum::<i32>()).sum();
            blurred[y * SIDE + x] = ((sum + 4) / 9) as u8;
        }
    }
    let mut best_score = 0.;
    let mut best = None;
    for turn in 0..4 {
        let raw = View { data: tile, turn };
        let smooth = View { data: &blurred, turn };
        for direction in [1, -1] {
            let edge = Profile::trace(smooth, direction);
            let starts = edge.jumps(raw, direction, true);
            if starts.is_empty() {
                continue;
            }
            let ends = edge.jumps(raw, direction, false);
            if ends.is_empty() {
                continue;
            }
            let far = Profile::trace(smooth, -direction);
            let (left, right) = if direction > 0 { (&edge, &far) } else { (&far, &edge) };
            let mut bottoms = vec![None; ends.len()];
            for start in starts {
                let top = seam(raw, start.y, direction, false);
                if top.score < 2.7 {
                    continue;
                }
                for (index, end) in ends.iter().enumerate() {
                    let height = end.y - start.y;
                    if !(51..=178).contains(&height) {
                        continue;
                    }
                    let bottom = *bottoms[index].get_or_insert_with(|| seam(raw, end.y, direction, true));
                    if bottom.score < 14. || top.score + bottom.score <= best_score {
                        continue;
                    }
                    let (mut tl, mut tr) = (top.near, top.near + top.slope);
                    let (mut bl, mut br) = (bottom.near, bottom.near + bottom.slope);
                    if direction < 0 {
                        std::mem::swap(&mut tl, &mut tr);
                        std::mem::swap(&mut bl, &mut br);
                    }
                    if ((bl - tl).min(br - tr) as f32) < 0.68 * height as f32 || (bl - tl).max(br - tr) as f32 > 1.4 * height as f32 {
                        continue;
                    }
                    let recessed = recess(raw, &far, top.near + top.slope, bottom.near + bottom.slope, -direction);
                    if recessed.support < 0.65 || recessed.strength < 4 {
                        continue;
                    }
                    let mut corners = [
                        [middle::<7>(&left.x, tl + 3), tl],
                        [middle::<7>(&right.x, tr + 3), tr],
                        [middle::<7>(&right.x, br - 9), br],
                        [middle::<7>(&left.x, bl - 9), bl],
                    ];
                    let (upper, lower) = if direction > 0 { (1, 2) } else { (0, 3) };
                    corners[upper][0] = recessed.top;
                    corners[lower][0] = recessed.bottom;
                    if !separated_terminal_surface(raw, corners[3], corners[2]) {
                        continue;
                    }
                    let mut result = [0.; 8];
                    for (i, [mut x, mut y]) in corners.into_iter().enumerate() {
                        for _ in 0..turn {
                            (x, y) = (SIDE as i32 - 1 - y, x);
                        }
                        let j = (i + turn) % 4;
                        result[2 * j] = (x - MARGIN) as f32 / SPAN as f32;
                        result[2 * j + 1] = (y - MARGIN) as f32 / SPAN as f32;
                    }
                    best_score = top.score + bottom.score;
                    best = Some(result);
                }
            }
        }
    }
    best
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn terminal_surface_accepts_either_polarity_and_the_shadow_of_an_equal_tone_leaf() {
        let mut tile = vec![170; SIDE * SIDE];
        let supported =
            |data: &[u8]| separated_terminal_surface(View { data, turn: 0 }, [38, 130], [250, 130]);
        assert!(!supported(&tile));
        tile[132 * SIDE..135 * SIDE].fill(150);
        assert!(supported(&tile));
        tile[127 * SIDE..132 * SIDE].fill(150);
        assert!(!supported(&tile));
        tile[..130 * SIDE].fill(152);
        tile[130 * SIDE..].fill(170);
        assert!(supported(&tile));
        tile[..130 * SIDE].fill(190);
        assert!(supported(&tile));
    }

    #[test]
    fn front_sheet_requires_a_returning_ledge_and_recessed_edge() -> Result<(), &'static str> {
        let mut tile = vec![42; SIDE * SIDE];
        let mut draw = |left: usize, right: usize, top: usize, bottom: usize, value| {
            for y in top..bottom {
                tile[y * SIDE + left..y * SIDE + right].fill(value);
            }
        };
        draw(32, 256, 30, 262, 168);
        draw(42, 267, 91, 205, 185);
        draw(42, 256, 205, 209, 125);
        let q = select_tile(&tile).ok_or("the front leaf was missed")?;
        for (actual, expected) in q.into_iter().zip([42., 91., 267., 91., 267., 205., 42., 205.]) {
            assert!((actual * SPAN as f32 + MARGIN as f32 - expected).abs() <= 6.);
        }
        // Put the protruding side back inside the backing page to simulate a printed table.
        for y in 91..205 {
            tile[y * SIDE + 256..y * SIDE + 267].fill(42);
        }
        assert_eq!(select_tile(&tile), None);
        assert_eq!(select_tile(&[]), None);
        Ok(())
    }
}
