//! Fixed-shape RTen inference for book capture and curved-leaf outline.
use rten::{Model, Value, ValueView};
use rten_tensor::Layout;

pub const TURN_SIDE: usize = 320;
pub const OUTLINE_SIDE: usize = 240;
const TURN_ROWS: usize = 6300;
const ROW_WIDTH: usize = 8;

#[derive(Clone, Copy, Debug)]
pub enum BookStage {
    Turn,
    CurveOutline,
}

impl BookStage {
    pub fn side(self) -> usize {
        match self {
            Self::Turn => TURN_SIDE,
            Self::CurveOutline => OUTLINE_SIDE,
        }
    }

    fn output_shape(self) -> &'static [usize] {
        match self {
            Self::Turn => &[1, TURN_ROWS, ROW_WIDTH],
            Self::CurveOutline => &[1, 1, OUTLINE_SIDE, OUTLINE_SIDE],
        }
    }
}

pub struct BookNetwork {
    stage: BookStage,
    model: Model,
}

impl BookNetwork {
    pub fn load(stage: BookStage, onnx: Vec<u8>) -> Result<Self, String> {
        let model = Model::load(onnx).map_err(|error| error.to_string())?;
        if model.input_ids().len() != 1 || model.output_ids().len() != 1 {
            return Err("Expected one book graph input and output".into());
        }
        Ok(Self { stage, model })
    }

    /// For Turn supply planar RGB; for CurveOutline supply planar BGR.
    /// The caller retains the established resize and bitmap ownership.
    pub fn infer(&self, input: &[f32]) -> Result<Vec<f32>, String> {
        let side = self.stage.side();
        if input.iter().any(|value| !value.is_finite()) {
            return Err("Non-finite book graph input".into());
        }
        let view = ValueView::from_shape([1, 3, side, side], input).map_err(|error| error.to_string())?;
        let value = self.model.run_one(view.into(), None).map_err(|error| error.to_string())?;
        let Value::FloatTensor(tensor) = value else {
            return Err("Expected a floating-point book graph output".into());
        };
        let data = self.stage.output_shape();
        if tensor.shape() != data {
            return Err(format!("Expected book graph output {data:?}, got {:?}", tensor.shape()));
        }
        let values = tensor.into_data();
        if values.iter().any(|value| !value.is_finite()) {
            return Err("Non-finite book graph output".into());
        }
        Ok(values)
    }
}

#[derive(Debug, PartialEq)]
pub struct BookTurnObservation {
    pub bounds: [i32; 4],
    pub ready: bool,
    pub turning: bool,
}

struct Proposal {
    rect: [i32; 4],
    kind: usize,
    score: f32,
    suppressed: bool,
}

impl Proposal {
    fn overlap(&self, other: &Self) -> f32 {
        let [x, y, w, h] = self.rect.map(i64::from);
        let [a, b, c, d] = other.rect.map(i64::from);
        let dx = (x + w).min(a + c) - x.max(a);
        let dy = (y + h).min(b + d) - y.max(b);
        let intersection = dx.max(0) * dy.max(0);
        intersection as f32 / (w * h + c * d - intersection) as f32
    }

    fn bounds(&self, width: i32, height: i32) -> [i32; 4] {
        let [x, y, w, h] = self.rect.map(i64::from);
        let side = TURN_SIDE as f32;
        let factor = side / width.max(height) as f32;
        let pad_x = (side - factor * width as f32) * 0.5;
        let pad_y = (side - factor * height as f32) * 0.5;
        let top = ((y - h / 2) as f32 - pad_y) / factor;
        [
            (((x - w / 2) as f32 - pad_x) / factor).max(0.) as i32,
            if self.kind == 2 { top.max(0.) } else { top } as i32,
            (((x + w / 2) as f32 - pad_x) / factor).min(width as f32) as i32,
            (((y + h / 2) as f32 - pad_y) / factor).min(height as f32) as i32,
        ]
    }
}

/// The same stable sort, asymmetric clipping and suppression as BookTurn.observe.
pub fn decode_turn(output: &[f32], width: i32, height: i32) -> Option<BookTurnObservation> {
    if output.len() != TURN_ROWS * ROW_WIDTH || width <= 0 || height <= 0 {
        return None;
    }
    let mut proposals: Vec<Proposal> = output
        .chunks_exact(ROW_WIDTH)
        .filter_map(|row| {
            if row[4] <= 0.25 || row[..4].iter().any(|v| !v.is_finite() || v.abs() > 65_535.) {
                return None;
            }
            let mut kind = 0;
            for i in 1..3 {
                if row[5 + i] > row[5 + kind] {
                    kind = i;
                }
            }
            let score = row[5 + kind] * row[4];
            let limit = if kind == 2 { 0.45 } else { 0.65 };
            (score > limit).then(|| Proposal { rect: [row[0] as i32, row[1] as i32, row[2] as i32, row[3] as i32], kind, score, suppressed: false })
        })
        .collect();
    proposals.sort_by(|left, right| right.score.total_cmp(&left.score));
    let mut book = None;
    let mut blockers = Vec::with_capacity(8);
    for i in 0..proposals.len() {
        let (seen, rest) = proposals.split_at_mut(i + 1);
        let p = &seen[i];
        if p.suppressed {
            continue;
        }
        if p.kind < 2 && book.is_none() {
            book = Some((p.kind, p.bounds(width, height)));
        }
        if p.kind == 2 && blockers.len() < 8 {
            blockers.push(p.bounds(width, height));
        }
        for later in rest {
            if !later.suppressed && p.overlap(later) > 0.45 {
                later.suppressed = true;
            }
        }
    }
    let (kind, bounds) = book?;
    let [x0, y0, x1, y1] = bounds;
    let w = (i64::from(x1) - i64::from(x0)) as f32;
    let h = (i64::from(y1) - i64::from(y0)) as f32;
    let mut ready = kind == 0;
    for [left, top, right, bottom] in blockers {
        let dx = (i64::from(x1.min(right)) - i64::from(x0.max(left))) as f32;
        let dy = (i64::from(y1.min(bottom)) - i64::from(y0.max(top))) as f32;
        if dx > 0. && dy > 0. && dy / h > 0.15 && dx * dy / (w * h) > 0.05 {
            ready = false;
        }
    }
    Some(BookTurnObservation { bounds, ready, turning: kind == 1 })
}

/// The 240x240 cross opening used before contour extraction. Out-of-image
/// pixels have the neutral value of the active erosion or dilation.
pub fn outline_mask(output: &[f32]) -> Option<Vec<u8>> {
    let side = OUTLINE_SIDE;
    if output.len() != side * side {
        return None;
    }
    fn cross(input: &[u8], side: usize, dilate: bool) -> Vec<u8> {
        let combine = if dilate { Ord::max } else { Ord::min };
        let mut mask = vec![0; input.len()];
        for y in 0..side {
            for x in 0..side {
                let i = y * side + x;
                let mut p = input[i];
                if x > 0 {
                    p = combine(p, input[i - 1]);
                }
                if x + 1 < side {
                    p = combine(p, input[i + 1]);
                }
                if y > 0 {
                    p = combine(p, input[i - side]);
                }
                if y + 1 < side {
                    p = combine(p, input[i + side]);
                }
                mask[i] = p;
            }
        }
        mask
    }
    let binary: Vec<u8> = output.iter().map(|value| if value * 255. >= 128. { 255 } else { 0 }).collect();
    Some(cross(&cross(&binary, side, false), side, true))
}

#[cfg(test)]
#[allow(clippy::unwrap_used)]
mod tests {
    use super::*;

    #[test]
    fn blocker_suppresses_readiness_but_not_book_bounds() {
        let mut data = vec![0.; TURN_ROWS * ROW_WIDTH];
        data[..8].copy_from_slice(&[160., 160., 200., 160., 1., 0.9, 0., 0.]);
        let initial = decode_turn(&data, 320, 320).unwrap();
        assert_eq!(initial.bounds, [60, 80, 260, 240]);
        assert!(initial.ready);
        data[8..16].copy_from_slice(&[100., 100., 100., 100., 1., 0., 0., 0.8]);
        let blocked = decode_turn(&data, 320, 320).unwrap();
        assert_eq!(initial.bounds, blocked.bounds);
        assert!(!blocked.ready);
        data[5] = 0.;
        data[6] = 0.9;
        assert!(decode_turn(&data, 320, 320).unwrap().turning);
    }

    #[test]
    fn strict_proposal_threshold_and_clean_outline() {
        let mut data = vec![0.; TURN_ROWS * ROW_WIDTH];
        data[..8].copy_from_slice(&[160., 160., 200., 160., 1., 0.65, 0., 0.]);
        assert_eq!(decode_turn(&data, 320, 320), None);
        assert_eq!(decode_turn(&data[..10], 320, 320), None);
        assert!(outline_mask(&[]).is_none());
        let mut single = vec![0.; OUTLINE_SIDE * OUTLINE_SIDE];
        single[OUTLINE_SIDE * OUTLINE_SIDE / 2] = 1.;
        assert!(outline_mask(&single).unwrap().iter().all(|&p| p == 0));
        assert!(outline_mask(&vec![1.; single.len()]).unwrap().iter().all(|&p| p == 255));
    }
}
