//! Track corresponding document corners in normalized preview coordinates.
//! The capture clock and the guide's interpolation clock both use monotonic milliseconds.

/// Four (x, y) pairs in TL, TR, BR, BL order. Coordinates may extend outside the viewport.
pub type Corners = [f32; 8];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Observation {
    /// Display this observation and let the auto shutter consume it.
    Accepted,
    /// Keep displaying the last accepted observation.
    Held,
    /// No confirmed page is visible.
    Cleared,
}

#[derive(Default)]
pub struct PageTracker {
    confirmed: Option<Corners>,
    pending: Option<Corners>,
    last_seen: i64,
}

fn common_shift(old: &Corners, next: &Corners, axis: usize) -> f32 {
    let mut delta: [f32; 4] = std::array::from_fn(|i| next[2 * i + axis] - old[2 * i + axis]);
    delta.sort_unstable_by(f32::total_cmp);
    (delta[1] + delta[2]) * 0.5
}

fn exceeds(old: &Corners, next: &Corners, pan: [f32; 2], width: f32, height: f32, pixels: f32) -> bool {
    (0..4).any(|corner| {
        let i = 2 * corner;
        let dx = (next[i] - old[i] - pan[0]) * width;
        let dy = (next[i + 1] - old[i + 1] - pan[1]) * height;
        dx.hypot(dy) > pixels
    })
}

impl PageTracker {
    pub fn reset(&mut self) {
        *self = Self::default();
    }

    /// A miss cancels a pending shape change. Two consistent detections confirm a new
    /// shape, while an isolated miss can keep the accepted guide on screen for 360 ms.
    pub fn observe(&mut self, next: Option<Corners>, width: i32, height: i32, now: i64) -> Observation {
        if now.saturating_sub(self.last_seen) > 360 {
            self.reset();
        }
        let Some(points) = next.filter(|q| width > 0 && height > 0 && q.iter().all(|p| p.is_finite())) else {
            self.pending = None;
            return if self.confirmed.is_some() { Observation::Held } else { Observation::Cleared };
        };
        if let Some(old) = &self.confirmed {
            let (w, h) = (width as f32, height as f32);
            let side = w.min(h);
            let pan = [common_shift(old, &points, 0), common_shift(old, &points, 1)];
            if exceeds(old, &points, pan, w, h, 0.09 * side)
                && self.pending.as_ref().is_none_or(|previous| exceeds(previous, &points, [0.0; 2], w, h, 0.04 * side))
            {
                self.pending = Some(points);
                return Observation::Held;
            }
        }
        self.confirmed = Some(points);
        self.pending = None;
        self.last_seen = now;
        Observation::Accepted
    }
}

#[derive(Default)]
pub struct OutlineTransition {
    remaining: Corners,
    start: i64,
    duration: i64,
}

impl OutlineTransition {
    /// Follow a shared pan immediately and ease residual corner corrections. Small shared
    /// displacements are also eased when the live finder reports frame-to-frame jitter.
    pub fn retarget(&mut self, shown: Option<&Corners>, next: Option<&Corners>, width: i32, height: i32, now: i64, ease_pan_jitter: bool) -> bool {
        self.duration = 0;
        let (Some(shown), Some(next)) = (shown, next) else { return false };
        if width <= 0 || height <= 0 || !shown.iter().chain(next).all(|v| v.is_finite()) {
            return false;
        }
        let (w, h) = (width as f32, height as f32);
        let side = w.min(h);
        let mut dx = common_shift(shown, next, 0);
        let mut dy = common_shift(shown, next, 1);
        if ease_pan_jitter && (dx * w).hypot(dy * h) <= side * 0.008 {
            dx = 0.0;
            dy = 0.0;
        }
        let mut largest = 0.0_f32;
        for i in (0..8).step_by(2) {
            self.remaining[i] = shown[i] + dx - next[i];
            self.remaining[i + 1] = shown[i + 1] + dy - next[i + 1];
            largest = largest.max((self.remaining[i] * w).hypot(self.remaining[i + 1] * h));
        }
        if largest < 0.75 || largest > side * 0.09 {
            return false;
        }
        self.duration = if largest >= side * 0.012 { 500 } else { 230 };
        self.start = now;
        true
    }

    /// While animating, return coordinates for this frame. On completion the caller draws
    /// the target verbatim and can stop scheduling animation frames.
    pub fn sample(&mut self, target: &Corners, now: i64) -> Option<Corners> {
        if self.duration == 0 {
            return None;
        }
        let t = (now.saturating_sub(self.start) as f32 / self.duration as f32).clamp(0.0, 1.0);
        if t >= 1.0 {
            self.duration = 0;
            return None;
        }
        let weight = 1.0 - t * t * (3.0 - 2.0 * t);
        Some(std::array::from_fn(|i| target[i] + self.remaining[i] * weight))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use Observation::{Accepted, Cleared, Held};

    const PAGE: Corners = [0.1, 0.2, 0.8, 0.2, 0.8, 0.7, 0.1, 0.7];

    #[test]
    fn tracker_holds_slip_and_miss_confirms_new_sheet_and_follows_pan() {
        let mut tracker = PageTracker::default();
        let mut slip = PAGE;
        slip[2] -= 0.24;
        for (quad, now, expected) in [
            (Some(PAGE), 0, Accepted),
            (Some(slip), 160, Held),
            (Some(PAGE), 320, Accepted),
            (None, 480, Held),
            (None, 700, Cleared),
            (Some(PAGE), 860, Accepted),
            (Some(slip), 1020, Held),
            (Some(slip), 1180, Accepted),
            (Some(slip.map(|v| v + 0.12)), 1340, Accepted),
        ] {
            assert_eq!(tracker.observe(quad, 720, 1080, now), expected, "at {now} ms");
        }
        tracker.reset();
        assert_eq!(tracker.observe(None, 720, 1080, 1350), Cleared);
    }

    #[test]
    fn miss_breaks_confirmation_and_accepted_outline_expires_after_360ms() {
        let mut tracker = PageTracker::default();
        let mut slip = PAGE;
        slip[3] += 0.22;
        let mut other = slip;
        other[2] -= 0.08;
        for (quad, now, expected) in [
            (Some(PAGE), 100, Accepted),
            (Some(slip), 140, Held),
            (None, 180, Held),
            (Some(slip), 220, Held),
            (Some(other), 260, Held),
            (Some(other), 300, Accepted),
            (None, 660, Held),
            (None, 661, Cleared),
        ] {
            assert_eq!(tracker.observe(quad, 1440, 720, now), expected, "at {now} ms");
        }
    }

    #[test]
    fn small_shared_pan_eases_on_live_frames_only() {
        let mut motion = OutlineTransition::default();
        let shifted = std::array::from_fn(|i| PAGE[i] + if i % 2 == 0 { 0.006 } else { 0.0 });
        assert!(motion.retarget(Some(&PAGE), Some(&shifted), 1000, 1400, 0, true));
        let at_start = motion.sample(&shifted, 0).unwrap_or([f32::NAN; 8]);
        let at_half = motion.sample(&shifted, 115).unwrap_or([f32::NAN; 8]);
        assert!((at_start[0] - PAGE[0]).abs() < 0.0001);
        assert!((at_half[0] - 0.103).abs() < 0.0001);
        assert!(motion.sample(&shifted, 230).is_none());
        assert!(!motion.retarget(Some(&PAGE), Some(&shifted), 1000, 1400, 240, false));
    }

    #[test]
    fn single_corner_eases_for_500ms_while_deliberate_pan_is_immediate() {
        let mut motion = OutlineTransition::default();
        let mut single = PAGE;
        single[2] += 0.04;
        assert!(motion.retarget(Some(&PAGE), Some(&single), 1000, 1500, 100, true));
        let half = motion.sample(&single, 350).unwrap_or([f32::NAN; 8]);
        assert!((half[2] - 0.82).abs() < 0.0001);
        assert!(motion.sample(&single, 600).is_none());
        let moved = PAGE.map(|v| v + 0.035);
        assert!(!motion.retarget(Some(&PAGE), Some(&moved), 1000, 1500, 700, true));
        assert!(motion.sample(&moved, 700).is_none());
    }

    #[test]
    fn opposing_corner_jitter_eases_and_a_new_page_or_missing_target_cancels_it() {
        let mut motion = OutlineTransition::default();
        let mut jitter = PAGE;
        jitter[0] += 0.006;
        jitter[2] -= 0.006;
        assert!(motion.retarget(Some(&PAGE), Some(&jitter), 1000, 1400, 0, true));
        let half = motion.sample(&jitter, 115).unwrap_or([f32::NAN; 8]);
        assert!((half[0] - 0.103).abs() < 0.0001);
        assert!((half[2] - 0.797).abs() < 0.0001);
        let mut other = jitter;
        other[4] -= 0.3;
        assert!(!motion.retarget(Some(&half), Some(&other), 1000, 1400, 140, true));
        assert!(motion.sample(&other, 140).is_none());
        assert!(motion.retarget(Some(&PAGE), Some(&jitter), 1000, 1400, 150, true));
        assert!(!motion.retarget(Some(&PAGE), None, 1000, 1400, 160, true));
        assert!(motion.sample(&other, 160).is_none());
    }
}
