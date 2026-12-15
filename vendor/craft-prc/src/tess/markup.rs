//! `TESS_Markup` (176) [WD 7.8.8]: the drawing of a markup (PMI: a dimension, a note, a
//! tolerance frame, a leader), stored as a list of codes that walk a coordinate array.
//!
//! Android adaptation (#1177). Each entity of the code list is a pair, the entity's code and
//! the number of doubles it takes from the coordinates, then the inner codes some entities
//! carry. A code with neither flag is a polyline; a matrix code begins (16 doubles) or ends
//! (none) a transformed block; an extra-data code names its kind in bits 21-25.
//!
//! [`MarkupTessellation::primitives`] decodes the list into lines, filled triangles and text,
//! each with the colour, line width and stipple in force and the block mode it is drawn in.
//! What a block mode means for the screen is the viewer's to apply; the semantics followed
//! here are the ones Adobe Acrobat shows for the files Datalogics made to ask it.

use crate::PrcError;
use crate::entity::malformed;
use crate::geometry::Matrix;

/// A code with this bit is a matrix: 16 doubles begin a transformed block, none ends it.
const IS_MATRIX: u32 = 0x0800_0000;
/// A code with this bit (and not [`IS_MATRIX`]) is extra data of the kind in
/// [`EXTRA_DATA_TYPE`].
const IS_EXTRA_DATA: u32 = 0x0400_0000;
/// The count a code carries: inner codes, or the entities of a block.
const INTEGER_MASK: u32 = 0x000F_FFFF;
const EXTRA_DATA_TYPE: u32 = 0x03E0_0000;
const EXTRA_DATA_SHIFT: u32 = 21;

const PATTERN: u32 = 0;
const PICTURE: u32 = 1;
const TRIANGLES: u32 = 2;
const QUADS: u32 = 3;
const FACE_VIEW: u32 = 6;
const FRAME_DRAW: u32 = 7;
const FIXED_SIZE: u32 = 8;
const SYMBOL: u32 = 9;
const CYLINDER: u32 = 10;
const COLOUR: u32 = 11;
const LINE_STIPPLE: u32 = 12;
const FONT: u32 = 13;
const TEXT: u32 = 14;
const POINTS: u32 = 15;
const POLYGON: u32 = 16;
const LINE_WIDTH: u32 = 17;

/// Ceiling on nested matrices and block modes in one markup.
const MAX_NESTING: usize = 64;

/// `TESS_Markup` behaviour bits [WD 7.8.8].
pub const MARKUP_IS_HIDDEN: u8 = 0x01;
/// The markup has a frame around its text.
pub const MARKUP_HAS_FRAME: u8 = 0x02;
/// The markup is drawn over the model, never hidden by it.
pub const MARKUP_IS_ON_TOP: u8 = 0x10;

/// A `TESS_Markup` as stored [WD 7.8.8]; [`Self::primitives`] decodes it.
#[derive(Debug, Clone, Default, PartialEq)]
#[non_exhaustive]
pub struct MarkupTessellation {
    /// The coordinate array the codes walk.
    pub coordinates: Vec<f64>,
    /// The code list.
    pub codes: Vec<u32>,
    /// The strings text entities name by index.
    pub texts: Vec<String>,
    /// The markup's label.
    pub label: String,
    /// Behaviour bits: [`MARKUP_IS_HIDDEN`], [`MARKUP_HAS_FRAME`], [`MARKUP_IS_ON_TOP`] and
    /// others.
    pub behaviour: u8,
}

/// How the entities of a block are drawn [WD 7.8.8, block modes].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
#[non_exhaustive]
pub enum MarkupMode {
    /// In the model, as the coordinates say.
    #[default]
    Model,
    /// Text turned to face the viewer, at its size in model units.
    FaceView,
    /// In screen pixels about where the block's origin falls on the screen: lines are pixel
    /// offsets (x right, y up) from it, text sits at an offset with a scale.
    FrameDraw,
    /// At a fixed size on the screen (pixels), whatever the zoom.
    FixedSize,
}

/// What a [`MarkupPrimitive`] draws.
#[derive(Debug, Clone, PartialEq)]
#[non_exhaustive]
pub enum MarkupShape {
    /// A polyline through the points.
    Line(Vec<[f64; 3]>),
    /// Filled triangles, three points each.
    Fill(Vec<[f64; 3]>),
    /// Points drawn as dots.
    Points(Vec<[f64; 3]>),
    /// A line of text.
    #[non_exhaustive]
    Text {
        /// The string.
        text: String,
        /// The width and height the file gives the text; model units in a model or face-view
        /// block, pixels in a frame-draw or fixed-size one.
        width: f64,
        height: f64,
        /// Where the text's baseline starts: in a frame-draw block, the matrix's translation
        /// as a pixel offset from the block's origin (x right, y up, z 0); elsewhere, the
        /// point the matrix in force carries the block's origin to.
        at: [f64; 3],
        /// The text's direction and up, from the matrix in force; (1, 0, 0) and (0, 1, 0) when
        /// none is. A face-view or frame-draw text faces the viewer whatever these say.
        x_axis: [f64; 3],
        y_axis: [f64; 3],
        /// A frame-draw block's scale for the text (the matrix's x scale); 1 elsewhere.
        scale: f64,
        /// The font index the file stores (as stored; 0 for none).
        font: u32,
    },
}

/// One drawable piece of a markup.
#[derive(Debug, Clone, PartialEq)]
#[non_exhaustive]
pub struct MarkupPrimitive {
    pub shape: MarkupShape,
    /// The colour index in force (0-based, into the globals' colours); `None` keeps the
    /// markup's own colour.
    pub colour: Option<u32>,
    /// The line width in force, when one is set.
    pub line_width: Option<f64>,
    /// The line stipple in force: the inner code of its start, a line style counted from 1;
    /// 0 asks for an equal dash and gap. `None` draws solid.
    pub stipple: Option<u32>,
    /// The innermost block mode in force.
    pub mode: MarkupMode,
    /// That block's origin, through the matrices in force where it began; the origin for
    /// [`MarkupMode::Model`].
    pub anchor: [f64; 3],
}

/// Ceiling on points one markup's primitives hold together.
const MAX_POINTS: usize = 1 << 22;

impl MarkupTessellation {
    /// Whether the markup's behaviour hides it.
    #[must_use]
    pub fn hidden(&self) -> bool {
        self.behaviour & MARKUP_IS_HIDDEN != 0
    }

    /// The code list decoded into what it draws, in order.
    ///
    /// # Errors
    /// [`PrcError::Malformed`] for a code list that runs past its codes or coordinates, ends a
    /// block or matrix it did not begin, leaves one open, names a string it does not hold or
    /// a kind of extra data the format does not have.
    pub fn primitives(&self) -> Result<Vec<MarkupPrimitive>, PrcError> {
        Decoder::new(self).run()
    }
}

/// The walk over one markup's codes.
struct Decoder<'m> {
    m: &'m MarkupTessellation,
    /// Next code.
    k: usize,
    /// Next coordinate.
    d: usize,
    /// The matrices in force, outermost first; each already composed with those outside it.
    matrices: Vec<Matrix>,
    /// The open blocks, outermost first, each with its origin.
    blocks: Vec<(MarkupMode, [f64; 3])>,
    colour: Option<u32>,
    line_width: Option<f64>,
    stipple: Option<u32>,
    font: u32,
    points: usize,
    out: Vec<MarkupPrimitive>,
}

impl<'m> Decoder<'m> {
    fn new(m: &'m MarkupTessellation) -> Self {
        Decoder {
            m,
            k: 0,
            d: 0,
            matrices: Vec::new(),
            blocks: Vec::new(),
            colour: None,
            line_width: None,
            stipple: None,
            font: 0,
            points: 0,
            out: Vec::new(),
        }
    }

    fn run(mut self) -> Result<Vec<MarkupPrimitive>, PrcError> {
        while self.k < self.m.codes.len() {
            let code = self.code(0)?;
            let doubles = self.code(1)? as usize;
            self.k += 2;
            let count = code & INTEGER_MASK;
            if code & IS_MATRIX != 0 {
                self.matrix(doubles)?;
            } else if code & IS_EXTRA_DATA != 0 {
                self.extra((code & EXTRA_DATA_TYPE) >> EXTRA_DATA_SHIFT, count, doubles)?;
            } else {
                let pts = self.points(doubles)?;
                self.push(MarkupShape::Line(pts));
            }
        }
        if !self.matrices.is_empty() || !self.blocks.is_empty() {
            return Err(malformed("a markup leaves a matrix or block open".into()));
        }
        Ok(self.out)
    }

    /// The code `at` places after the next one.
    fn code(&self, at: usize) -> Result<u32, PrcError> {
        self.m.codes.get(self.k + at).copied().ok_or_else(|| malformed("markup codes end inside an entity".into()))
    }

    /// The next inner code.
    fn inner(&mut self) -> Result<u32, PrcError> {
        let c = self.code(0)?;
        self.k += 1;
        Ok(c)
    }

    /// The next `n` coordinates.
    fn take(&mut self, n: usize) -> Result<&'m [f64], PrcError> {
        let end = self.d.checked_add(n).filter(|&e| e <= self.m.coordinates.len());
        let end = end.ok_or_else(|| malformed("markup codes run past the coordinates".into()))?;
        let s = &self.m.coordinates[self.d..end];
        self.d = end;
        Ok(s)
    }

    fn current(&self) -> Matrix {
        self.matrices.last().copied().unwrap_or(Matrix::IDENTITY)
    }

    /// `n` coordinates as points through the matrix in force; a trailing part point is read
    /// past.
    fn points(&mut self, n: usize) -> Result<Vec<[f64; 3]>, PrcError> {
        let m = self.current();
        let raw = self.take(n)?;
        let (whole, _) = raw.as_chunks::<3>();
        self.points = self.points.saturating_add(whole.len());
        if self.points > MAX_POINTS {
            return Err(malformed("a markup holds too many points".into()));
        }
        Ok(whole.iter().map(|&p| m.transform_point(p)).collect())
    }

    fn push(&mut self, shape: MarkupShape) {
        let empty = match &shape {
            MarkupShape::Line(p) => p.len() < 2,
            MarkupShape::Fill(p) => p.len() < 3,
            MarkupShape::Points(p) => p.is_empty(),
            MarkupShape::Text { text, .. } => text.is_empty(),
        };
        if empty {
            return;
        }
        let (mode, anchor) = self.blocks.last().copied().unwrap_or((MarkupMode::Model, [0.0; 3]));
        self.out.push(MarkupPrimitive { shape, colour: self.colour, line_width: self.line_width, stipple: self.stipple, mode, anchor });
    }

    /// A matrix code: 16 doubles (column-major) begin a block transformed by them, none ends
    /// the innermost.
    fn matrix(&mut self, doubles: usize) -> Result<(), PrcError> {
        if doubles == 0 {
            return self.matrices.pop().map(|_| ()).ok_or_else(|| malformed("a markup ends a matrix it did not begin".into()));
        }
        if doubles != 16 {
            return Err(malformed(format!("a markup matrix of {doubles} doubles")));
        }
        let v = self.take(16)?;
        let mut m = Matrix::IDENTITY;
        for (i, x) in v.iter().enumerate() {
            m.0[i % 4][i / 4] = *x;
        }
        if self.matrices.len() >= MAX_NESTING {
            return Err(malformed("markup matrices nest too deep".into()));
        }
        let composed = self.current().multiply(&m);
        self.matrices.push(composed);
        Ok(())
    }

    /// A block mode: the end of the innermost block of the same mode when it carries no
    /// origin, else the start of a new one at the origin its first three doubles give.
    fn block(&mut self, mode: MarkupMode, doubles: usize) -> Result<(), PrcError> {
        let v = self.take(doubles)?;
        if doubles == 0 && self.blocks.last().is_some_and(|b| b.0 == mode) {
            self.blocks.pop();
            return Ok(());
        }
        if self.blocks.len() >= MAX_NESTING {
            return Err(malformed("markup blocks nest too deep".into()));
        }
        let origin = match v {
            [x, y, z, ..] => self.current().transform_point([*x, *y, *z]),
            _ => self.current().transform_point([0.0; 3]),
        };
        self.blocks.push((mode, origin));
        Ok(())
    }

    fn extra(&mut self, kind: u32, count: u32, doubles: usize) -> Result<(), PrcError> {
        match kind {
            TRIANGLES => {
                let pts = self.points(doubles)?;
                let whole = pts.len() / 3 * 3;
                self.push(MarkupShape::Fill(pts[..whole].to_vec()));
            }
            QUADS => {
                let pts = self.points(doubles)?;
                let tris = pts.as_chunks::<4>().0.iter().flat_map(|[a, b, c, d]| [*a, *b, *c, *a, *c, *d]).collect();
                self.push(MarkupShape::Fill(tris));
            }
            POLYGON => {
                // a filled polygon, laid out as a fan from its first point
                let pts = self.points(doubles)?;
                if let Some((&first, rest)) = pts.split_first() {
                    let tris = rest.windows(2).flat_map(|w| [first, w[0], w[1]]).collect();
                    self.push(MarkupShape::Fill(tris));
                }
            }
            POINTS => {
                let pts = self.points(doubles)?;
                self.push(MarkupShape::Points(pts));
            }
            FACE_VIEW => self.block(MarkupMode::FaceView, doubles)?,
            FRAME_DRAW => self.block(MarkupMode::FrameDraw, doubles)?,
            FIXED_SIZE => self.block(MarkupMode::FixedSize, doubles)?,
            COLOUR => {
                self.take(doubles)?;
                if count == 1 {
                    // the inner code counts the colour array's doubles, three per colour
                    self.colour = Some(self.inner()? / 3);
                }
            }
            LINE_WIDTH => {
                let v = self.take(doubles)?;
                self.line_width = v.first().copied().filter(|w| w.is_finite() && *w > 0.0);
            }
            LINE_STIPPLE => {
                // Two forms are written: one inner code (a line style counted from 1) to start
                // and none to end; or 10 doubles and no inner code, which Acrobat reads past
                // and draws solid.
                self.take(doubles)?;
                self.stipple = if count == 1 && doubles == 0 { Some(self.inner()?) } else { None };
                for _ in 1..count {
                    self.inner()?;
                }
            }
            FONT => {
                self.take(doubles)?;
                if count >= 1 {
                    self.font = self.inner()?;
                }
                for _ in 1..count {
                    self.inner()?;
                }
            }
            TEXT => self.text(count, doubles)?,
            SYMBOL => {
                // a picture from the globals at a point: read past
                self.take(doubles)?;
                for _ in 0..count {
                    self.inner()?;
                }
            }
            PATTERN | PICTURE | CYLINDER => {
                self.take(doubles)?;
            }
            k => return Err(malformed(format!("markup extra data of kind {k}"))),
        }
        Ok(())
    }

    /// A text entity: its string's index as the inner code, its width and height as doubles.
    fn text(&mut self, count: u32, doubles: usize) -> Result<(), PrcError> {
        let v = self.take(doubles)?;
        let (width, height) = match v {
            [w, h, ..] => (*w, *h),
            _ => (0.0, 0.0),
        };
        if count == 0 {
            return Err(malformed("a markup text names no string".into()));
        }
        let index = self.inner()? as usize;
        for _ in 1..count {
            self.inner()?;
        }
        let text = self.m.texts.get(index).cloned().ok_or_else(|| malformed(format!("markup string {index} does not exist")))?;
        let mode = self.blocks.last().map_or(MarkupMode::Model, |b| b.0);
        let m = self.current();
        let axis = |c: usize| [m.at(0, c), m.at(1, c), m.at(2, c)];
        let (at, scale) = if mode == MarkupMode::FrameDraw {
            // inside a frame-draw block the matrix places and scales the text on the screen
            let s = m.at(0, 0);
            ([m.at(0, 3), m.at(1, 3), 0.0], if s.is_finite() && s != 0.0 { s.abs() } else { 1.0 })
        } else {
            let origin = self.blocks.last().map_or([0.0; 3], |b| b.1);
            (if self.matrices.is_empty() { origin } else { m.transform_point([0.0; 3]) }, 1.0)
        };
        let font = self.font;
        self.push(MarkupShape::Text { text, width, height, at, x_axis: axis(0), y_axis: axis(1), scale, font });
        Ok(())
    }
}

#[cfg(test)]
mod tests;
