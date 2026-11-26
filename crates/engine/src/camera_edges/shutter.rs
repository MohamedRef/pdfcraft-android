//! Retain each live corner in display pixels, then decide whether the page is ready to capture.

const WINDOW: usize = 5;
type Corners = [i32; 8];

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub enum Phase {
    #[default]
    Search,
    Closer,
    Hold,
    NotFound,
    Capture,
}

#[derive(Default)]
pub struct Shutter {
    frames: [Option<Corners>; WINDOW],
    next: usize,
    border: Corners,
    phase: Phase,
    entered: i64,
    last_motion: i64,
}

impl Shutter {
    pub fn reset(&mut self, now: i64) {
        *self = Self { entered: now, last_motion: now, ..Self::default() };
    }

    pub fn corners(&self, width: i32, height: i32) -> [f32; 8] {
        std::array::from_fn(|i| self.border[i] as f32 / if i % 2 == 0 { width } else { height } as f32)
    }

    pub fn update(&mut self, quad: Option<&[f32; 8]>, width: i32, height: i32, search_px: i32, hold_px: i32, now: i64) -> Phase {
        if self.entered == 0 {
            self.reset(now);
        }
        let sample = if let Some(points) = quad {
            for (pair, retained) in points.chunks_exact(2).zip(self.border.chunks_exact_mut(2)) {
                let x = pixel(pair[0], width);
                let y = pixel(pair[1], height);
                let dx = i64::from(x) - i64::from(retained[0]);
                let dy = i64::from(y) - i64::from(retained[1]);
                if dx * dx + dy * dy > i64::from(search_px).pow(2) {
                    retained.copy_from_slice(&[x, y]);
                }
            }
            Some(self.border)
        } else {
            self.border = [0; 8];
            None
        };
        self.frames[self.next] = sample;
        self.next = (self.next + 1) % WINDOW;
        let elapsed = now - self.entered;
        if elapsed < 1000 || self.frames.iter().any(Option::is_none) {
            return self.phase;
        }

        let full = [0, 0, width, 0, width, height, 0, height];
        let (mut small, mut large, mut all_full) = (0, 0, true);
        let mut sum = [0; 8];
        for sample in self.frames.iter().flatten() {
            all_full &= *sample == full;
            let (mut left, mut right, mut top, mut bottom) = (width, 0, height, 0);
            for (index, pair) in sample.chunks_exact(2).enumerate() {
                left = left.min(pair[0]);
                right = right.max(pair[0]);
                top = top.min(pair[1]);
                bottom = bottom.max(pair[1]);
                sum[index * 2] += pair[0];
                sum[index * 2 + 1] += pair[1];
            }
            if right > left && bottom > top {
                let extent = ((right - left) as f32 / width as f32).max((bottom - top) as f32 / height as f32);
                small += usize::from(extent <= 0.5);
                large += usize::from(extent >= 0.5);
            }
        }
        let mean = sum.map(|v| v / WINDOW as i32);
        let deviation = self.frames.iter().flatten().flat_map(|sample| sample.iter().zip(mean).map(|(v, m)| (v - m).abs())).max().unwrap_or(0);
        let next = match self.phase {
            Phase::Search if small >= WINDOW - 1 => Phase::Closer,
            Phase::Search if elapsed > 10_000 => Phase::NotFound,
            Phase::Search if deviation > search_px => {
                self.last_motion = now;
                Phase::Search
            }
            Phase::Search if now - self.last_motion > 500 => Phase::Hold,
            Phase::Closer if large >= WINDOW - 1 => Phase::Search,
            Phase::Hold if small >= WINDOW - 1 => Phase::Closer,
            Phase::Hold if deviation > hold_px => Phase::Search,
            Phase::Hold if elapsed > 800 => Phase::Capture,
            Phase::NotFound if elapsed > 5000 => Phase::Search,
            Phase::NotFound if !all_full && deviation <= search_px => Phase::Hold,
            phase => phase,
        };
        if next != self.phase {
            self.phase = next;
            self.entered = now;
            if next == Phase::Search {
                self.last_motion = now;
                self.frames.fill(None);
                self.next = 0;
            }
        }
        self.phase
    }
}

fn pixel(fraction: f32, size: i32) -> i32 {
    // Math.round(float) in the camera rounds ties towards positive infinity.
    (f64::from(fraction * size as f32) + 0.5).floor() as i32
}

#[derive(Clone, Copy)]
pub struct BookObservation {
    pub bounds: [i32; 4],
    pub blur: f64,
    pub ready: bool,
    pub turning: bool,
}

pub struct BookShutter {
    frames: std::collections::VecDeque<BookObservation>,
    armed: bool,
}

/// Appearance of the detected spread on a 16×16 grid in paper coordinates.
/// Subtracting the mean distinguishes a turn from a global change in exposure.
#[derive(Default)]
pub struct PortableBookShutter {
    gate: BookShutter,
    previous: Option<[i16; 256]>,
    captured: Option<[i16; 256]>,
    anchor_next: bool,
}

impl PortableBookShutter {
    pub fn released(&mut self) {
        self.captured = self.previous;
        self.anchor_next = self.previous.is_none();
        self.gate.released();
    }

    pub fn observe(&mut self, pixels: &[u8], bounds: &[i32]) -> bool {
        let (Ok(pixels), Ok(bounds)) = (<&[u8; 256]>::try_from(pixels), <[i32; 4]>::try_from(bounds)) else {
            self.previous = None;
            self.gate.observe(BookObservation { bounds: [0; 4], blur: 0., ready: false, turning: false });
            return false;
        };
        let mean = pixels.iter().map(|&v| i32::from(v)).sum::<i32>() / 256;
        let grid = pixels.map(|v| i16::from(v) - mean as i16);
        let difference = |other: &[i16; 256]| grid.iter().zip(other).map(|(a, b)| u32::from(a.abs_diff(*b))).sum::<u32>() as f64 / 256.;
        if self.anchor_next {
            self.captured = Some(grid);
            self.anchor_next = false;
        }
        let motion = self.previous.as_ref().map_or(f64::INFINITY, difference);
        let changed = self.captured.as_ref().is_some_and(|last| difference(last) > 16.);
        let ink_detail = grid.iter().map(|v| u32::from(v.unsigned_abs())).sum::<u32>() as f64 / 256.;
        self.previous = Some(grid);
        if self.gate.observe(BookObservation {
            bounds,
            blur: ink_detail,
            ready: ink_detail > 5. && motion < 5. && (self.captured.is_none() || changed),
            turning: changed,
        }) {
            self.captured = self.previous;
            return true;
        }
        false
    }
}

/// Search the last neighborhood only after five of the six prior outlines agree with this one.
#[derive(Default)]
pub struct BorderSearch {
    history: std::collections::VecDeque<Corners>,
    dimensions: [i32; 4],
    region: [i32; 4],
}

impl BorderSearch {
    pub fn begin(&mut self, width: i32, height: i32, logical_width: i32, logical_height: i32) -> [i32; 4] {
        let dimensions = [width, height, logical_width, logical_height];
        if self.dimensions != dimensions {
            self.history.clear();
            self.dimensions = dimensions;
            self.region = [0, 0, width, height];
        }
        // A miss restores the full field on the next frame while retaining the successful history.
        std::mem::replace(&mut self.region, [0, 0, width, height])
    }

    pub fn found(&mut self, corners: [i32; 8]) {
        let [width, height, logical_width, logical_height] = self.dimensions;
        if width <= 0 || height <= 0 {
            return;
        }
        let observed: Corners = std::array::from_fn(|i| {
            let (size, logical) = if i % 2 == 0 { (width, logical_width) } else { (height, logical_height) };
            pixel(corners[i] as f32 / size as f32, logical)
        });
        if self.history.len() == 7 {
            self.history.pop_front();
            let nearby = self.history.iter().filter(|previous| previous.iter().zip(observed).all(|(a, b)| a.abs_diff(b) <= 150)).count();
            if nearby >= 5 {
                let mut region = [0; 4];
                for (axis, limit) in [width, height].into_iter().enumerate() {
                    let coords = corners.chunks_exact(2).map(|p| p[axis]);
                    let low = coords.clone().min().unwrap_or(0);
                    let high = coords.max().unwrap_or(0);
                    let pad = (f64::from(high) - f64::from(low)) * 0.3;
                    region[axis] = ((f64::from(low) - pad) as i32).max(0);
                    region[axis + 2] = ((f64::from(high) + pad) as i32).min(limit);
                }
                if region[0] < region[2] && region[1] < region[3] {
                    self.region = region;
                }
            }
        }
        self.history.push_back(observed);
    }
}

impl Default for BookShutter {
    fn default() -> Self {
        Self { frames: std::collections::VecDeque::with_capacity(10), armed: true }
    }
}

impl BookShutter {
    pub fn released(&mut self) {
        self.armed = false;
    }

    pub fn observe(&mut self, page: BookObservation) -> bool {
        if self.frames.len() < 10 {
            self.frames.push_back(page);
            return false;
        }
        self.frames.pop_front();
        self.frames.push_back(page);
        if !self.armed {
            self.armed = self.frames.iter().filter(|f| f.turning).count() >= 3;
            return false;
        }
        let mut blur = 0.;
        let mut motion = 0f32;
        for frame in &self.frames {
            blur += (page.blur - frame.blur).abs();
            for (current, previous) in page.bounds.iter().zip(frame.bounds) {
                motion += current.abs_diff(previous) as f32;
            }
        }
        if page.ready && self.frames.iter().filter(|f| f.ready).count() > 8 && blur / 10. < 2. && motion / 40. < 10. {
            self.released();
            return true;
        }
        false
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn portable_book_requires_a_page_and_only_rearms_on_new_content() {
        let mut gate = PortableBookShutter::default();
        let bounds = [10, 20, 300, 200];
        let page: [u8; 256] = std::array::from_fn(|i| if i % 5 == 1 { 60 } else { 200 });
        let other: [u8; 256] = std::array::from_fn(|i| if i % 5 == 3 { 60 } else { 200 });
        assert!(!(0..16).any(|_| gate.observe(&[128; 256], &bounds)));
        assert_eq!((0..24).filter(|_| gate.observe(&page, &bounds)).count(), 1);
        let brighter = page.map(|v| v + 22);
        assert!(!(0..20).any(|_| gate.observe(&brighter, &bounds)));
        assert!(!(0..15).any(|_| gate.observe(&[], &[])));
        assert_eq!((0..24).filter(|_| gate.observe(&other, &bounds)).count(), 1);
    }

    #[test]
    fn search_region_recovers_full_frame_after_a_miss_or_rotation() {
        let mut search = BorderSearch::default();
        let corners = [200, 150, 800, 150, 800, 650, 200, 650];
        let full = [0, 0, 1000, 800];
        for _ in 0..8 {
            assert_eq!(search.begin(1000, 800, 500, 400), full);
            search.found(corners);
        }
        assert_eq!(search.begin(1000, 800, 500, 400), [20, 0, 980, 800]);
        assert_eq!(search.begin(1000, 800, 500, 400), full);
        search.found(corners);
        assert_eq!(search.begin(800, 1000, 400, 500), [0, 0, 800, 1000]);
    }

    #[test]
    fn retains_a_corner_within_seven_pixels_and_waits_for_five_observations() {
        let mut tracker = Shutter::default();
        let page = [0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9];
        let mut nudged = page;
        nudged[0] = 0.107;
        for (time, points) in [(100, page), (1100, nudged), (1200, nudged), (1300, nudged)] {
            assert_eq!(tracker.update(Some(&points), 1000, 1000, 7, 10, time), Phase::Search);
            assert_eq!(tracker.corners(1000, 1000), page);
        }
        assert_eq!(tracker.update(Some(&page), 1000, 1000, 7, 10, 1400), Phase::Hold);
        assert_eq!(tracker.update(Some(&page), 1000, 1000, 7, 10, 2399), Phase::Hold);
        assert_eq!(tracker.update(Some(&page), 1000, 1000, 7, 10, 2400), Phase::Capture);
        tracker.update(None, 1000, 1000, 7, 10, 2500);
        assert_eq!(tracker.corners(1000, 1000), [0.; 8]);
    }

    #[test]
    fn a_book_cannot_trigger_again_until_three_frames_observe_a_turn() {
        let mut tracker = BookShutter::default();
        let page = BookObservation { bounds: [10, 20, 80, 90], blur: 2., ready: true, turning: false };
        for _ in 0..10 {
            assert!(!tracker.observe(page));
        }
        assert!(tracker.observe(page));
        for _ in 0..20 {
            assert!(!tracker.observe(page));
        }
        for _ in 0..3 {
            assert!(!tracker.observe(BookObservation { turning: true, ready: false, ..page }));
        }
        assert!((0..10).any(|_| tracker.observe(page)));
    }
}
