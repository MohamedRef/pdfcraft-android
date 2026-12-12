use pdfcraft_scan::shutter::{Phase, Shutter};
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

/// The book scene's shutter: a 16x16 grey sample of the view's middle three quarters, about every 100 ms, read by
/// PdfCraft's page-ready networks (the stillness rule when their file is missing).
#[derive(Default, uniffi::Object)]
pub struct PortableBookTracker(Mutex<pdfcraft_scan::book_ready::BookReady>);

#[uniffi::export]
impl PortableBookTracker {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    /// `now` is the frame's time in milliseconds.
    pub fn observe(&self, sample: Vec<u8>, now: i64) -> bool {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).observe(&sample, now)
    }
    pub fn reset(&self) {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).reset();
    }
    pub fn released(&self) {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).released();
    }
    /// Scanner testing's switch: off, the stillness rule decides even with the model file there.
    pub fn set_networks(&self, on: bool) {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).set_networks(on);
    }
    /// Whether the networks decided the latest sample (false: the stillness rule did).
    pub fn networks_asked(&self) -> bool {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).networks_asked()
    }
    /// Whether the networks gave no answer this session, so the stillness rule took over (#1117).
    pub fn networks_failed(&self) -> bool {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).networks_failed()
    }
    /// The networks' smoothed chance after the latest sample, or -1 when they gave none.
    pub fn chance(&self) -> f32 {
        self.0.lock().unwrap_or_else(|e| e.into_inner()).smoothed().unwrap_or(-1.0)
    }
}
