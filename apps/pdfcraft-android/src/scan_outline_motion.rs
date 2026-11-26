//! The live camera keeps Java array identity for shutter/expiry decisions; Rust owns the
//! accepted and pending geometry and the display interpolation.
use pdfcraft_engine::camera_edges::outline_motion::{Corners, Observation, OutlineTransition, PageTracker};
use std::sync::{Arc, Mutex, PoisonError};

#[derive(uniffi::Enum)]
pub enum ScanOutlineDecision {
    Accepted,
    Held,
    Cleared,
}

#[derive(Default, uniffi::Object)]
pub struct ScanPageTracker(Mutex<PageTracker>);

#[uniffi::export]
impl ScanPageTracker {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn reset(&self) {
        self.0.lock().unwrap_or_else(PoisonError::into_inner).reset();
    }

    pub fn observe(&self, quad: Vec<f32>, width: i32, height: i32, now: i64) -> ScanOutlineDecision {
        let mut tracker = self.0.lock().unwrap_or_else(PoisonError::into_inner);
        match tracker.observe(quad.try_into().ok(), width, height, now) {
            Observation::Accepted => ScanOutlineDecision::Accepted,
            Observation::Held => ScanOutlineDecision::Held,
            Observation::Cleared => ScanOutlineDecision::Cleared,
        }
    }
}

#[derive(Default, uniffi::Object)]
pub struct ScanOutlineTween(Mutex<OutlineTransition>);

#[uniffi::export]
impl ScanOutlineTween {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn retarget(&self, shown: Vec<f32>, target: Vec<f32>, width: i32, height: i32, now: i64, ease_pan_jitter: bool) -> bool {
        let mut motion = self.0.lock().unwrap_or_else(PoisonError::into_inner);
        motion.retarget(shown.as_slice().try_into().ok(), target.as_slice().try_into().ok(), width, height, now, ease_pan_jitter)
    }

    /// An empty result means the view can paint its target directly.
    pub fn sample(&self, target: Vec<f32>, now: i64) -> Vec<f32> {
        let Ok(quad): Result<Corners, _> = target.try_into() else { return Vec::new() };
        self.0.lock().unwrap_or_else(PoisonError::into_inner).sample(&quad, now).map_or_else(Vec::new, |points| points.to_vec())
    }
}
