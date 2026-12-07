//! A second page finder (#1055): DocAligner's small corner model (DocsaidLab, Apache-2.0,
//! `lcnet100_h_e_bifpn_256`). It looks at the photo stretched to 256 × 256 and answers with one
//! heat map per corner (top-left, top-right, bottom-right, bottom-left), 128 × 128, each value a
//! likelihood 0–1. On white paper lying on a light desk it finds the page more often than
//! DocQuadNet (host, 160 drawn photos: 85 % against 80 % within IoU 0.9), so it is asked when
//! DocQuadNet finds nothing or is unsure ([`crate::detect`]).
//!
//! Each map is read as DocAligner's own `heatmap_reg/infer.py` does: values under 0.3 are dropped,
//! and the corner is the centre of the largest connected patch that is left. Here the patch is
//! the one around the map's surest cell, its values weighing the centre, which is the same patch
//! whenever the surest cell is in the largest one; the map is not first resized to the photo.

use std::sync::{Mutex, PoisonError};

use pdfcraft_geom::perspective::Point;
use rten_tensor::NdTensor;
use rten_tensor::prelude::*;

use crate::models::{ALIGNER, load};
use crate::tensor::{ResizeMode, planes, resize_rgb};
use crate::{Photo, Quad};

/// The network's input side.
const SIDE: usize = 256;
/// The side of its maps.
const CELLS: usize = 128;
/// A map value under this is no corner (DocAligner's `heatmap_threshold`).
const FLOOR: f32 = 0.3;

/// The model's answer: the corners in photo pixels (top-left, top-right, bottom-right,
/// bottom-left) and its surest-less corner's peak (0–1).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Corners {
    pub corners: [Point; 4],
    pub peak: f32,
}

/// The model's corners for `photo`: `None` without the model file, or when a map has no value
/// over [`FLOOR`].
pub fn look(photo: &Photo) -> Option<Corners> {
    let model = load(ALIGNER)?;
    look_with(&model, photo)
}

pub(crate) fn look_with(model: &rten::Model, photo: &Photo) -> Option<Corners> {
    let (w, h) = (photo.width as usize, photo.height as usize);
    let (small, _) = resize_rgb(&photo.rgb, w, h, SIDE, SIDE, ResizeMode::Stretch)?;
    let input = NdTensor::from_data([1, 3, SIDE, SIDE], planes(&small.rgb, SIDE, SIDE, [0.0; 3], [1.0; 3]));
    let heat = {
        // one at a time: the runtime uses every core for a single run already
        static RUNNING: Mutex<()> = Mutex::new(());
        let _one = RUNNING.lock().unwrap_or_else(PoisonError::into_inner);
        let [heat] = model.run_n(vec![(*model.input_ids().first()?, input.view().into())], [model.node_id("heatmap").ok()?], None).ok()?;
        let heat: NdTensor<f32, 4> = heat.try_into().ok()?;
        (heat.shape() == [1, 4, CELLS, CELLS]).then(|| heat.to_vec())?
    };
    read(&heat, w, h)
}

/// The four maps (`4 × 128 × 128`, values 0–1) read as corners of a `w` × `h` photo.
pub(crate) fn read(heat: &[f32], w: usize, h: usize) -> Option<Corners> {
    let mut corners = [[0.0; 2]; 4];
    let mut peak = 1.0f32;
    for (k, map) in heat.chunks_exact(CELLS * CELLS).take(4).enumerate() {
        let (best, &top) = map.iter().enumerate().max_by(|a, b| a.1.total_cmp(b.1))?;
        if top < FLOOR {
            return None;
        }
        peak = peak.min(top);
        let [cx, cy] = patch_centre(map, best);
        corners[k] = [(cx + 0.5) / CELLS as f64 * w as f64, (cy + 0.5) / CELLS as f64 * h as f64];
    }
    Some(Corners { corners, peak })
}

/// The centre of the patch of cells over [`FLOOR`] joined to cell `seed`, each cell weighing its
/// value, in cells.
fn patch_centre(map: &[f32], seed: usize) -> Point {
    let mut seen = vec![false; map.len()];
    let mut stack = vec![seed];
    seen[seed] = true;
    let (mut sx, mut sy, mut total) = (0.0f64, 0.0f64, 0.0f64);
    while let Some(i) = stack.pop() {
        let (x, y) = (i % CELLS, i / CELLS);
        let v = f64::from(map[i]);
        sx += v * x as f64;
        sy += v * y as f64;
        total += v;
        let neighbours = [(x > 0).then(|| i - 1), (x + 1 < CELLS).then(|| i + 1), (y > 0).then(|| i - CELLS), (y + 1 < CELLS).then(|| i + CELLS)];
        for j in neighbours.into_iter().flatten() {
            if !seen[j] && map[j] >= FLOOR {
                seen[j] = true;
                stack.push(j);
            }
        }
    }
    [sx / total, sy / total]
}

/// [`look`]'s corners as a page of `photo`: `None` when they make no convex quad.
pub fn quad(found: &Corners, photo: &Photo) -> Option<Quad> {
    let (w, h) = (f64::from(photo.width), f64::from(photo.height));
    Quad::new(found.corners.map(|[x, y]| [x.clamp(0.0, w), y.clamp(0.0, h)])).ok()
}
