//! The app's own Tesseract as the engine's second text reader: Recognize text reads Arabic, and
//! any language model the person adds, with the models the scanner already has. The engine's
//! built-in reader knows only the unaccented Latin alphabet, so on an Arabic page it finds
//! Latin letters that are not there.

use pdfcraft_engine::ocr::{Line, OcrError, OcrImage, Recognizer, Word};

/// A word the app read: its text in reading order, and its box in pixels of the picture.
#[derive(Clone, Debug, uniffi::Record)]
pub struct ReadWord {
    pub text: String,
    pub left: f32,
    pub top: f32,
    pub right: f32,
    pub bottom: f32,
    /// 0 to 100; negative when unknown.
    pub confidence: f32,
    /// The line it stands on, counted from the first.
    pub line: u32,
}

/// Reads a page's picture with the app's Tesseract. Called on the engine's worker thread.
#[uniffi::export(callback_interface)]
pub trait PageReader: Send + Sync {
    /// The languages it can read, by Tesseract's codes; a pair read together is `"ara+eng"`.
    fn languages(&self) -> Vec<String>;
    /// The words in `gray` (one byte a pixel, row by row), or `None` when they can't be read. The
    /// words of a line share its top and bottom: boxes that hug the letters differ so much along an
    /// Arabic line that its words would be taken for several lines, and copied out of order.
    fn read(&self, gray: Vec<u8>, width: u32, height: u32, language: String) -> Option<Vec<ReadWord>>;
}

/// Read with `reader` when a tool asks for the "tesseract" engine.
#[uniffi::export]
pub fn set_page_reader(reader: Box<dyn PageReader>) {
    pdfcraft_engine::ocr::install_tesseract(std::sync::Arc::new(Host(reader)));
}

struct Host(Box<dyn PageReader>);

impl Recognizer for Host {
    fn id(&self) -> &'static str {
        "tesseract"
    }

    fn available(&self) -> bool {
        true
    }

    fn languages(&self) -> Vec<(String, String)> {
        self.0.languages().into_iter().map(|code| (code.clone(), code)).collect()
    }

    fn recognize(&self, image: &OcrImage, options: &pdfcraft_engine::ocr::RecognizeOptions) -> Result<Vec<Line>, OcrError> {
        // One byte a pixel is all Tesseract looks at, and a quarter of what crosses to the app.
        let gray =
            image.rgba().chunks_exact(4).map(|p| ((299 * u32::from(p[0]) + 587 * u32::from(p[1]) + 114 * u32::from(p[2])) / 1000) as u8).collect();
        let words = self
            .0
            .read(gray, image.width(), image.height(), options.language.clone())
            .ok_or_else(|| OcrError::Recognize(format!("the page could not be read ({})", options.language)))?;
        let mut lines: Vec<Line> = Vec::new();
        let mut last = None;
        for w in words {
            if last != Some(w.line) {
                lines.push(Line::default());
                last = Some(w.line);
            }
            let word = Word::new(w.text, [w.left, w.top, w.right, w.bottom], self.id());
            let word = if w.confidence >= 0.0 { word.with_confidence(w.confidence) } else { word };
            if let Some(line) = lines.last_mut() {
                line.words.push(word);
            }
        }
        Ok(lines)
    }
}
