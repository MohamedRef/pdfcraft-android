//! The book scene's shutter with PdfCraft's own page-ready networks (`scan-book-ready.onnx`).
//!
//! The camera looks at a 16 × 16 grey sample of the preview's middle three quarters about every 100 ms
//! (`BookTurn.java`). Two small networks say how sure they are that a turned page now lies ready:
//! a frame network that sees one sample (where in the view it moves, not only how much: a hand at
//! the edge holding a still page is not a turn), and a sequence network that also remembers the
//! last 3 s (the sweep of a turn, then the page settling). Their mean, smoothed over time, fires
//! the shutter once it has stayed high for a moment, the view differs from the last photo, and the
//! networks have seen a turn since that photo, so a hand moving over the same page takes it once.
//!
//! The networks were trained on 27 page-turning videos (PUCIT Page Turns) and checked on 10 others
//! they never saw, run one sample at a time as here; `tools/scan-models/README.md` has the numbers.
//! Without the model file, or with Scanner testing's "Book mode: the app's own networks take the
//! photo" switched off ([`BookReady::set_networks`]), the shutter uses [`PortableBookShutter`], the
//! stillness rule.

use std::collections::VecDeque;
use std::sync::Arc;

use rten_tensor::NdTensor;
use rten_tensor::prelude::*;

use crate::models::{BOOK_READY, load};
use crate::shutter::PortableBookShutter;

/// Samples back for the motion numbers.
const LAGS: [usize; 6] = [1, 2, 3, 5, 10, 20];
/// Samples back for the motion maps the networks see.
const MAP_LAGS: [usize; 3] = [1, 3, 10];
/// Windows (samples) over which the latest steps are summed up.
const WINDOWS: [usize; 3] = [3, 5, 8];
/// Below this mean distance from the sample's mean the view shows no print (a blank wall, a
/// covered lens): no photo, as in the stillness rule.
const INK: f32 = 3.0;
/// How many numbers the networks get beside the maps.
const FEATURES: usize = 25;
/// What the sequence network remembers: its two seeds' memories of the last 30 samples.
const SEEDS: usize = 2;
const WIDTH: usize = 48;
const MEMORY: usize = 30;

/// When the shutter fires, chosen on the 27 training videos (never on the 10 held-out ones).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Settings {
    /// The smoothed chance must reach this …
    pub ready: f32,
    /// … for this many samples in a row.
    pub hold: u32,
    /// The view must differ from the last photo by more than this (mean step of the 16 × 16
    /// sample, each less its mean).
    pub change: f32,
    /// Weight of the newest chance in the running mean.
    pub smoothing: f32,
    /// After a photo the shutter waits until the chance has dropped under this for two samples:
    /// the networks saw a turn.
    pub rearm: f32,
    /// Samples ignored after a photo.
    pub pause: u32,
}

pub const SETTINGS: Settings = Settings { ready: 0.7, hold: 4, change: 4.0, smoothing: 0.5, rearm: 0.2, pause: 10 };

/// The page-ready shutter: what it has seen and when it last fired.
pub struct BookReady {
    settings: Settings,
    /// The latest samples (each less its mean), newest last: as many as the longest lag needs.
    samples: VecDeque<[f32; 256]>,
    /// The mean step from each of the latest samples to the one before (`NaN` for the first).
    steps: VecDeque<f32>,
    /// The sequence network's memories, `SEEDS × WIDTH × MEMORY`, oldest first in each row.
    past: Vec<f32>,
    smoothed: Option<f32>,
    calm: u32,
    low: u32,
    paused: u32,
    armed: bool,
    captured: Option<[f32; 256]>,
    /// The stillness rule, for when the model file is missing or the networks are switched off.
    fallback: PortableBookShutter,
    /// Whether the networks may be asked (Scanner testing); off, the stillness rule decides.
    networks: bool,
    /// Whether the networks decided the latest sample (false: the stillness rule did).
    asked: bool,
    /// The model as found when first asked this session (`Some(None)`: missing), so a missing
    /// file is not read again every sample and the shared model lock is taken once (#1117).
    model: Option<Option<Arc<rten::Model>>>,
    /// The networks gave no answer this session (a node or shape mismatch): the stillness rule
    /// decides until the next [`Self::reset`] (#1117).
    failed: bool,
}

impl Default for BookReady {
    fn default() -> Self {
        Self::with(SETTINGS)
    }
}

impl BookReady {
    pub fn with(settings: Settings) -> Self {
        Self {
            settings,
            samples: VecDeque::with_capacity(LAGS[LAGS.len() - 1] + 1),
            steps: VecDeque::with_capacity(WINDOWS[WINDOWS.len() - 1]),
            past: vec![0.0; SEEDS * WIDTH * MEMORY],
            smoothed: None,
            calm: 0,
            low: 0,
            paused: 0,
            armed: true,
            captured: None,
            fallback: PortableBookShutter::default(),
            networks: true,
            asked: false,
            model: None,
            failed: false,
        }
    }

    /// Forget what was seen (a new session): the next page is taken as soon as it is ready.
    pub fn reset(&mut self) {
        let networks = self.networks;
        *self = Self::with(self.settings);
        self.networks = networks;
    }

    /// Whether the page-ready networks may decide (on by default); off, the stillness rule does,
    /// as before them. Takes effect from the next sample.
    pub fn set_networks(&mut self, on: bool) {
        self.networks = on;
    }

    /// Whether the networks decided the latest sample; false when the stillness rule did (the
    /// model file missing or the networks switched off).
    pub fn networks_asked(&self) -> bool {
        self.asked
    }

    /// The photo was taken: what the view shows now is the page already photographed.
    pub fn released(&mut self) {
        self.captured = self.samples.back().copied();
        self.calm = 0;
        self.paused = self.settings.pause;
        self.armed = false;
        self.fallback.released();
    }

    /// One sample of the view (256 grey values, row by row) at `now` (milliseconds); true
    /// when the shutter should fire.
    pub fn observe(&mut self, pixels: &[u8], now: i64) -> bool {
        if self.networks && !self.failed {
            let model = self.model.get_or_insert_with(|| load(BOOK_READY)).clone();
            if let Some(model) = model {
                if let Some(fire) = self.observe_with(&model, pixels) {
                    self.asked = true;
                    return fire;
                }
                // the model is there but does not answer: book mode must still take photos
                self.failed = true;
            }
        }
        self.asked = false;
        self.fallback.observe(pixels, now)
    }

    /// Whether the networks failed to answer this session, so the stillness rule took over.
    pub fn networks_failed(&self) -> bool {
        self.failed
    }

    /// [`Self::observe`] with the model given; `None` when the model does not answer.
    pub fn observe_with(&mut self, model: &rten::Model, pixels: &[u8]) -> Option<bool> {
        let Ok(pixels) = <&[u8; 256]>::try_from(pixels) else {
            // no sample: what follows is not a continuation of what came before
            self.samples.clear();
            self.steps.clear();
            self.past.fill(0.0);
            self.smoothed = None;
            self.calm = 0;
            return Some(false);
        };
        let chance = self.chance(model, pixels)?;
        Some(self.gate(chance))
    }

    /// The networks' mean chance that a page lies ready, for one more sample.
    fn chance(&mut self, model: &rten::Model, pixels: &[u8; 256]) -> Option<f32> {
        let sample = centred(pixels);
        let step = self.samples.back().map_or(f32::NAN, |last| mean_step(&sample, last));
        push(&mut self.samples, sample, LAGS[LAGS.len() - 1] + 1);
        push(&mut self.steps, step, WINDOWS[WINDOWS.len() - 1]);
        let maps = self.maps();
        let features = self.features();
        let past = NdTensor::from_data([SEEDS, WIDTH, MEMORY], self.past.clone());
        let ids = ["maps", "feats", "past"].map(|name| model.node_id(name).ok());
        let outs = ["frame", "seq", "memory"].map(|name| model.node_id(name).ok());
        let [frame, seq, memory] = model
            .run_n(
                vec![(ids[0]?, maps.view().into()), (ids[1]?, features.view().into()), (ids[2]?, past.view().into())],
                [outs[0]?, outs[1]?, outs[2]?],
                None,
            )
            .ok()?;
        let frame: NdTensor<f32, 1> = frame.try_into().ok()?;
        let seq: NdTensor<f32, 1> = seq.try_into().ok()?;
        let memory: NdTensor<f32, 2> = memory.try_into().ok()?;
        if memory.shape() != [SEEDS, WIDTH] {
            return None;
        }
        // each memory row moves one step back and takes this sample's memory last
        let memory = memory.to_vec();
        for (row, &value) in self.past.chunks_exact_mut(MEMORY).zip(&memory) {
            row.copy_within(1.., 0);
            row[MEMORY - 1] = value;
        }
        Some((frame.to_vec().first()? + seq.to_vec().first()?) / 2.0)
    }

    /// The sample less its mean / 64 and how much each cell changed from 1, 3 and 10 samples
    /// back (`log(1 + |change|)`; 0 while there is no such sample yet).
    fn maps(&self) -> NdTensor<f32, 4> {
        let now = self.samples.back().expect("a sample was just added");
        let mut data = Vec::with_capacity(4 * 256);
        data.extend(now.iter().map(|v| v / 64.0));
        for lag in MAP_LAGS {
            match self.back(lag) {
                Some(then) => data.extend(now.iter().zip(then).map(|(a, b)| (a - b).abs().ln_1p())),
                None => data.extend([0.0; 256]),
            }
        }
        NdTensor::from_data([1, 4, 16, 16], data)
    }

    /// The motion numbers: for each lag the mean, median and 90th percentile step of the 256
    /// cells; the largest and the mean step over the last 3, 5 and 8 samples; how much print the
    /// view shows. Each as `log(1 + value)`, 0 where there is nothing to measure yet.
    fn features(&self) -> NdTensor<f32, 2> {
        let now = self.samples.back().expect("a sample was just added");
        let mut out = Vec::with_capacity(FEATURES);
        for lag in LAGS {
            match self.back(lag) {
                Some(then) => {
                    let mut steps: Vec<f32> = now.iter().zip(then).map(|(a, b)| (a - b).abs()).collect();
                    let mean = steps.iter().sum::<f32>() / 256.0;
                    steps.sort_by(f32::total_cmp);
                    let median = (steps[127] + steps[128]) / 2.0;
                    // numpy's linear percentile at 90 %: between the 229th and 230th, halfway
                    let p90 = steps[230] - (steps[230] - steps[229]) * 0.5;
                    out.extend([mean, median, p90]);
                }
                None => out.extend([f32::NAN; 3]),
            }
        }
        for window in WINDOWS {
            let last: Vec<f32> = self.steps.iter().rev().take(window).copied().filter(|v| !v.is_nan()).collect();
            if last.is_empty() {
                out.extend([f32::NAN; 2]);
            } else {
                out.push(last.iter().copied().fold(f32::MIN, f32::max));
                out.push(last.iter().sum::<f32>() / last.len() as f32);
            }
        }
        out.push(now.iter().map(|v| v.abs()).sum::<f32>() / 256.0);
        let out: Vec<f32> = out.into_iter().map(|v| if v.is_nan() { 0.0 } else { v.max(0.0).ln_1p() }).collect();
        NdTensor::from_data([1, FEATURES], out)
    }

    /// The sample `lag` samples before the newest, if seen.
    fn back(&self, lag: usize) -> Option<&[f32; 256]> {
        self.samples.len().checked_sub(lag + 1).and_then(|i| self.samples.get(i))
    }

    /// The shutter's rule on the networks' chance for the newest sample.
    fn gate(&mut self, chance: f32) -> bool {
        let s = self.settings;
        let smoothed = self.smoothed.map_or(chance, |before| s.smoothing * chance + (1.0 - s.smoothing) * before);
        self.smoothed = Some(smoothed);
        self.low = if smoothed < s.rearm { self.low + 1 } else { 0 };
        if self.low >= 2 {
            self.armed = true;
        }
        if self.paused > 0 {
            self.paused -= 1;
            return false;
        }
        self.calm = if smoothed >= s.ready { self.calm + 1 } else { 0 };
        let now = self.samples.back().expect("a sample was just added");
        let differs = self.captured.as_ref().is_none_or(|last| mean_step(now, last) > s.change);
        let print = now.iter().map(|v| v.abs()).sum::<f32>() / 256.0 > INK;
        if self.calm >= s.hold && differs && self.armed && print {
            self.released();
            return true;
        }
        false
    }

    /// The smoothed chance after the newest sample (for tests and tools).
    pub fn smoothed(&self) -> Option<f32> {
        self.smoothed
    }
}

/// The sample less its mean.
fn centred(pixels: &[u8; 256]) -> [f32; 256] {
    let mean = pixels.iter().map(|&v| u32::from(v)).sum::<u32>() as f32 / 256.0;
    pixels.map(|v| f32::from(v) - mean)
}

fn mean_step(a: &[f32; 256], b: &[f32; 256]) -> f32 {
    a.iter().zip(b).map(|(x, y)| (x - y).abs()).sum::<f32>() / 256.0
}

fn push<T>(queue: &mut VecDeque<T>, value: T, keep: usize) {
    if queue.len() == keep {
        queue.pop_front();
    }
    queue.push_back(value);
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A drawn spread seen from above: desk round it, two pages, lines of print seeded by `seed`.
    fn spread(seed: u32, shift: i32) -> [u8; 256] {
        std::array::from_fn(|i| {
            let (x, y) = ((i % 16) as i32, (i / 16) as i32);
            let page_x = x - shift;
            if !(1..15).contains(&y) || !(1..15).contains(&page_x) {
                return 70; // desk
            }
            let word = ((page_x as u32 * 7 + y as u32 * 13 + seed * 31) % 5) < 2;
            if y % 2 == 0 && page_x != 8 && word { 60 } else { 215 }
        })
    }

    fn run(shutter: &mut BookReady, model: &rten::Model, samples: &[[u8; 256]]) -> usize {
        samples.iter().filter(|s| shutter.observe_with(model, &s[..]).expect("the model answers")).count()
    }

    #[test]
    fn book_ready_takes_each_page_once_and_nothing_blank() {
        let Some(model) = load(BOOK_READY) else { panic!("assets/models/scan-book-ready.onnx is missing or is not the pinned file") };
        let mut shutter = BookReady::default();
        assert_eq!(run(&mut shutter, &model, &[[128; 256]; 40]), 0, "a blank view shows no print");
        let first = spread(1, 0);
        assert_eq!(run(&mut shutter, &model, &[first; 40]), 1, "a page lying still is taken");
        assert_eq!(run(&mut shutter, &model, &[first; 60]), 0, "the same page is not taken twice");
        // a turn: the view sweeps for a second, then the next spread lies still
        let sweep: Vec<[u8; 256]> = (0..10).map(|k| spread(1 + (k / 5) as u32, if k % 2 == 0 { 3 } else { -3 })).collect();
        let next = spread(2, 0);
        let taken = run(&mut shutter, &model, &sweep) + run(&mut shutter, &model, &[next; 40]);
        assert_eq!(taken, 1, "the turned page is taken once");
    }

    #[test]
    fn book_ready_forgets_on_reset_and_on_a_missing_sample() {
        let Some(model) = load(BOOK_READY) else { panic!("assets/models/scan-book-ready.onnx is missing or is not the pinned file") };
        let mut shutter = BookReady::default();
        let page = spread(3, 0);
        assert_eq!(run(&mut shutter, &model, &[page; 40]), 1);
        assert_eq!(shutter.observe_with(&model, &[]), Some(false), "no sample, no photo");
        assert_eq!(run(&mut shutter, &model, &[page; 40]), 0, "a gap is not a turn");
        shutter.reset();
        assert_eq!(run(&mut shutter, &model, &[page; 40]), 1, "a new session takes the page in view");
    }

    #[test]
    fn switched_off_the_stillness_rule_decides_as_before() {
        let mut shutter = BookReady::default();
        shutter.set_networks(false);
        shutter.reset();
        let mut still = PortableBookShutter::default();
        // a page lying still, a turn, the next page lying still: 100 ms apart, as the camera samples
        let sweep = (0..10).map(|k| spread(4 + (k / 5) as u32, if k % 2 == 0 { 3 } else { -3 }));
        let samples: Vec<[u8; 256]> = [spread(4, 0); 30].into_iter().chain(sweep).chain([spread(5, 0); 30]).collect();
        let (mut ours, mut rule) = (0, 0);
        for (k, sample) in samples.iter().enumerate() {
            let now = k as i64 * 100;
            let (a, b) = (shutter.observe(&sample[..], now), still.observe(&sample[..], now));
            assert_eq!(a, b, "sample {k}: the same answer as the stillness rule");
            assert!(!shutter.networks_asked());
            if a {
                shutter.released();
                still.released();
                ours += 1;
            }
            rule += usize::from(b);
        }
        assert_eq!(ours, rule);
        assert!(ours > 0, "the stillness rule takes the still pages");
        shutter.set_networks(true);
        shutter.observe(&spread(5, 0)[..], 6_000);
        assert_eq!(shutter.networks_asked(), load(BOOK_READY).is_some(), "switched on again, the networks decide");
    }

    #[test]
    fn a_model_that_does_not_answer_hands_over_to_the_stillness_rule() {
        // a model without the page-ready networks' inputs stands in for a broken file (#1117)
        let Some(wrong) = load(crate::models::PRO_EDGE) else { panic!("assets/models/scan-pro-edge.onnx is missing") };
        let mut shutter = BookReady::default();
        shutter.model = Some(Some(wrong));
        let mut still = PortableBookShutter::default();
        let samples: Vec<[u8; 256]> = [spread(6, 0); 30].into_iter().collect();
        let (mut ours, mut rule) = (0, 0);
        for (k, sample) in samples.iter().enumerate() {
            let now = k as i64 * 100;
            let (a, b) = (shutter.observe(&sample[..], now), still.observe(&sample[..], now));
            assert_eq!(a, b, "sample {k}: the same answer as the stillness rule");
            assert!(!shutter.networks_asked());
            ours += usize::from(a);
            rule += usize::from(b);
        }
        assert!(shutter.networks_failed());
        assert!(ours > 0 && ours == rule, "the still page is taken by the stillness rule");
        shutter.reset();
        assert!(!shutter.networks_failed(), "a new session asks the networks again");
    }

    #[test]
    fn a_missing_model_is_looked_for_once_a_session() {
        let mut shutter = BookReady::default();
        shutter.model = Some(None);
        assert!(!shutter.observe(&spread(7, 0)[..], 0));
        assert!(!shutter.networks_asked());
        assert!(matches!(shutter.model, Some(None)), "not looked for again this session");
        shutter.reset();
        assert!(shutter.model.is_none(), "a new session looks again");
    }
}
