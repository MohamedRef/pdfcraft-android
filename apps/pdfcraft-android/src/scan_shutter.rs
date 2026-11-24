use pdfcraft_scan::shutter::{BookObservation, BookShutter, BorderSearch, Phase, Shutter};
use std::sync::{Arc, Mutex};

#[derive(uniffi::Enum)]
pub enum ScanShutterPhase {
    Search,
    Closer,
    Hold,
    NotFound,
    Capture,
}

#[derive(uniffi::Record)]
pub struct ScanShutterReading {
    pub phase: ScanShutterPhase,
    pub corners: Vec<f32>,
}

#[derive(Default, uniffi::Object)]
pub struct ScanShutterTracker(Mutex<Shutter>);

#[uniffi::export]
impl ScanShutterTracker {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn reset(&self, now: i64) {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).reset(now);
    }

    pub fn observe(&self, quad: Vec<f32>, width: i32, height: i32, search_px: i32, hold_px: i32, now: i64) -> ScanShutterReading {
        let mut shutter = self.0.lock().unwrap_or_else(|e| e.into_inner());
        if !(1..=65_536).contains(&width) || !(1..=65_536).contains(&height) {
            shutter.reset(now);
            return ScanShutterReading { phase: ScanShutterPhase::Search, corners: Vec::new() };
        }
        let quad = quad.as_slice().try_into().ok().filter(|p: &&[f32; 8]| p.iter().all(|x| (-2.0..=3.0).contains(x)));
        let phase = match shutter.update(quad, width, height, search_px, hold_px, now) {
            Phase::Search => ScanShutterPhase::Search,
            Phase::Closer => ScanShutterPhase::Closer,
            Phase::Hold => ScanShutterPhase::Hold,
            Phase::NotFound => ScanShutterPhase::NotFound,
            Phase::Capture => ScanShutterPhase::Capture,
        };
        ScanShutterReading { phase, corners: shutter.corners(width, height).to_vec() }
    }
}

#[derive(Default, uniffi::Object)]
pub struct BookShutterTracker(Mutex<BookShutter>);

/// Independent public book-shutter observer. A complete sample covers the detected paper.
#[derive(Default, uniffi::Object)]
pub struct PortableBookTracker(Mutex<pdfcraft_scan::shutter::PortableBookShutter>);

#[uniffi::export]
impl PortableBookTracker {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn observe(&self, sample: Vec<u8>, bounds: Vec<i32>) -> bool {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).observe(&sample, &bounds)
    }
    pub fn reset(&self) {
        *self.0.lock().unwrap_or_else(|e| e.into_inner()) = Default::default();
    }
    pub fn released(&self) {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).released();
    }
}

#[derive(Default, uniffi::Object)]
pub struct ScanBorderSearch(Mutex<BorderSearch>);

#[uniffi::export]
impl ScanBorderSearch {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn begin(&self, width: i32, height: i32, logical_width: i32, logical_height: i32) -> Vec<i32> {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).begin(width, height, logical_width, logical_height).to_vec()
    }

    pub fn found(&self, points: Vec<i32>) {
        if let Ok(corners) = points.try_into() {
            self.0.lock().unwrap_or_else(|e| e.into_inner()).found(corners);
        }
    }
}

#[uniffi::export]
impl BookShutterTracker {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn reset(&self) {
        *self.0.lock().unwrap_or_else(|e| e.into_inner()) = BookShutter::default();
    }

    pub fn released(&self) {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).released();
    }

    pub fn observe(&self, bounds: Vec<i32>, blur: f64, ready: bool, turning: bool) -> bool {
        let Ok(bounds) = bounds.try_into() else { return false };
        self.0.lock().unwrap_or_else(|e| e.into_inner()).observe(BookObservation { bounds, blur, ready, turning })
    }
}
