//! Text measurement and line breaking with the standard 14 fonts that stand in for the
//! template's typefaces (no font programs are embedded in dynamic XFA forms). Arabic and Thai are
//! measured as the craft-fonts faces shape them (#1367), and a line with Arabic is put in drawing
//! order.

use std::cell::RefCell;
use std::collections::HashMap;

use crate::model::{Font, HAlign, Para, Rect, RichText, Run};
use pdfcraft_fonts::Std14;
use pdfcraft_fonts::shaped_text::{self, directed, drawn_arabic, reads_right_to_left};

/// The standard-14 family a typeface maps to.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Family {
    Helvetica,
    Courier,
    Times,
}

impl Family {
    pub fn of(typeface: &str) -> Family {
        let t = typeface.to_ascii_lowercase();
        if t.contains("courier") || t.contains("mono") {
            Family::Courier
        } else if t.contains("times")
            || t.contains("georgia")
            || t.contains("garamond")
            || t.contains("minion")
            || t.contains("serif") && !t.contains("sans")
        {
            Family::Times
        } else {
            Family::Helvetica
        }
    }

    /// The standard-14 font this family draws in, as `bold` and `italic` ask.
    pub fn std14(self, bold: bool, italic: bool) -> Std14 {
        match (self, bold, italic) {
            (Family::Helvetica, false, false) => Std14::Helvetica,
            (Family::Helvetica, true, false) => Std14::HelveticaBold,
            (Family::Helvetica, false, true) => Std14::HelveticaOblique,
            (Family::Helvetica, true, true) => Std14::HelveticaBoldOblique,
            (Family::Courier, false, false) => Std14::Courier,
            (Family::Courier, true, false) => Std14::CourierBold,
            (Family::Courier, false, true) => Std14::CourierOblique,
            (Family::Courier, true, true) => Std14::CourierBoldOblique,
            (Family::Times, false, false) => Std14::TimesRoman,
            (Family::Times, true, false) => Std14::TimesBold,
            (Family::Times, false, true) => Std14::TimesItalic,
            (Family::Times, true, true) => Std14::TimesBoldItalic,
        }
    }

    /// The PDF base font name for a face.
    pub fn base_font(self, bold: bool, italic: bool) -> &'static str {
        self.std14(bold, italic).base_font()
    }

    /// The resource name used in content streams and `/DA` strings (Acrobat's conventions).
    pub fn resource_name(self, bold: bool, italic: bool) -> &'static str {
        match (self, bold, italic) {
            (Family::Helvetica, false, false) => "Helv",
            (Family::Helvetica, true, false) => "HeBo",
            (Family::Helvetica, false, true) => "HeOb",
            (Family::Helvetica, true, true) => "HeBO",
            (Family::Courier, false, false) => "Cour",
            (Family::Courier, true, false) => "CoBo",
            (Family::Courier, false, true) => "CoOb",
            (Family::Courier, true, true) => "CoBO",
            (Family::Times, false, false) => "TiRo",
            (Family::Times, true, false) => "TiBo",
            (Family::Times, false, true) => "TiIt",
            (Family::Times, true, true) => "TiBI",
        }
    }
}

/// A resolved face: family, weight, posture, size and colour.
#[derive(Clone, Debug, PartialEq)]
pub struct Face {
    pub family: Family,
    pub bold: bool,
    pub italic: bool,
    pub size: f64,
    pub color: [f64; 3],
    pub underline: bool,
    /// Horizontal scale of the glyphs (`fontHorizontalScale`), as a fraction: widths are
    /// measured at it and the text is written with `Tz`.
    pub h_scale: f64,
}

impl Face {
    /// The face a resolved font is drawn in: the standard-14 family its typeface maps to,
    /// with its size and horizontal scale clamped to a drawable range.
    pub fn of(font: &Font) -> Face {
        Face {
            family: Family::of(&font.typeface),
            bold: font.bold,
            italic: font.italic,
            size: font.size.clamp(1.0, 300.0),
            color: font.color.0,
            underline: font.underline,
            h_scale: font.h_scale.clamp(0.01, 10.0),
        }
    }

    /// This face with what a rich-text run sets in place of its own: weight, posture,
    /// underline, size and horizontal scale. The family and color stay.
    pub fn with_run(&self, run: &Run) -> Face {
        Face {
            family: self.family,
            bold: run.bold.unwrap_or(self.bold),
            italic: run.italic.unwrap_or(self.italic),
            size: run.size.unwrap_or(self.size).clamp(1.0, 300.0),
            color: self.color,
            underline: run.underline.unwrap_or(self.underline),
            h_scale: run.h_scale.unwrap_or(self.h_scale).clamp(0.01, 10.0),
        }
    }

    /// This face as designed, without a horizontal scale: field text is drawn by the forms
    /// layer, whose appearances have none, so it is measured that way too.
    pub fn unscaled(self) -> Face {
        Face { h_scale: 1.0, ..self }
    }

    /// The resource name of this face's standard font, as content streams and `/DA` strings
    /// refer to it.
    pub fn resource_name(&self) -> &'static str {
        self.family.resource_name(self.bold, self.italic)
    }

    /// Advance of `s` at this face's size: the standard-14 font it is drawn in, at that font's
    /// own widths (ISO 32000-2 Annex D) and encoded as it is written, its Arabic and Thai as they
    /// are shaped, then the horizontal scale.
    pub fn width(&self, s: &str) -> f64 {
        #[cfg(test)]
        MEASURED.with(|m| m.set(m.get().saturating_add(s.len() as u64)));
        if s.chars().any(shaped_text::is_shaped) {
            return self.shaped_width(s) * self.size * self.h_scale;
        }
        self.standard_width(s, self.size) * self.h_scale
    }

    /// Advance of `s`, which has Arabic or Thai, at size 1. A form is measured several times over
    /// before it is drawn, and shaping is slow beside adding widths up, so words are remembered.
    fn shaped_width(&self, s: &str) -> f64 {
        let measure = || shaped_text::fallback_width_weighted(s, 1.0, true, false, self.bold, |s, size| self.standard_width(s, size));
        if s.len() > MAX_REMEMBERED_WORD {
            return measure();
        }
        let face = (self.family, self.bold, self.italic);
        SHAPED_WIDTHS.with_borrow_mut(|widths| {
            if let Some(w) = widths.get(&face).and_then(|words| words.get(s)) {
                return *w;
            }
            if widths.values().map(HashMap::len).sum::<usize>() >= MAX_REMEMBERED_WORDS {
                widths.clear();
            }
            let w = measure();
            widths.entry(face).or_default().insert(s.into(), w);
            w
        })
    }

    /// Advance of `s` at `size` in the standard-14 font alone, without the horizontal scale.
    pub(crate) fn standard_width(&self, s: &str, size: f64) -> f64 {
        self.family.std14(self.bold, self.italic).text_width(s, size)
    }
}

/// The longest word (in bytes) and the most words [`Face::shaped_width`] remembers.
const MAX_REMEMBERED_WORD: usize = 64;
const MAX_REMEMBERED_WORDS: usize = 4096;

thread_local! {
    /// The shaped words measured on this thread, by family, weight and posture.
    static SHAPED_WIDTHS: RefCell<HashMap<(Family, bool, bool), HashMap<Box<str>, f64>>> = RefCell::default();
}

// Bytes of text measured on this thread, for tests that bound layout work.
#[cfg(test)]
thread_local! {
    pub(crate) static MEASURED: std::cell::Cell<u64> = const { std::cell::Cell::new(0) };
}

/// What laying out and drawing `s` once counts against the draw budget: its characters, and more
/// for each one that is shaped, which takes that much more time and room in the page than a letter
/// of a standard font.
pub(crate) fn cost(s: &str) -> usize {
    s.chars().map(|c| if shaped_text::is_shaped(c) { SHAPED_COST } else { 1 }).fold(0, usize::saturating_add)
}

/// See [`cost`]: a shaped character is placed on its own (`1 0 0 1 x y Tm (c) Tj`).
const SHAPED_COST: usize = 32;

/// Default line height: XFA's font leading for the standard faces.
pub fn line_height(size: f64) -> f64 {
    size * 1.15
}

/// One positioned piece of text, ready to emit.
#[derive(Clone, Debug, PartialEq)]
pub struct Span {
    pub x: f64,
    /// Baseline, top-left based (y grows downwards).
    pub baseline: f64,
    /// In typing order. A direction mark before Arabic, or before the text beside it, says which
    /// way the span runs when its own first letter doesn't ([`directed`]); it isn't drawn.
    pub text: String,
    pub face: Face,
    /// Where the text links to (its run's `<a href>`), as the template writes it, shared with the
    /// link's other spans.
    pub link: Option<std::sync::Arc<str>>,
}

/// A laid-out block of text.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Block {
    pub spans: Vec<Span>,
    /// Height used, from the top of the box.
    pub height: f64,
}

#[derive(Clone, Debug)]
struct Word {
    text: String,
    face: Face,
    width: f64,
    /// The link of the run the word came from, shared, not copied, so a long link over many
    /// words costs one address.
    link: Option<std::sync::Arc<str>>,
}

/// The width of `w` without the spaces it ends with: what it takes at the end of a line, where
/// a space is never drawn.
fn ink_width(w: &Word) -> f64 {
    let ink = w.text.trim_end_matches(' ');
    if ink.len() == w.text.len() { w.width } else { w.face.width(ink) }
}

/// Most bytes of embedded field values one text block shows, as much as a text of its own
/// holds: a value embedded over and over is expanded only so far.
pub(crate) const MAX_EMBEDDED: usize = 1 << 20;

/// The longest prefix of `s` at most `max` bytes long that ends on a character boundary.
pub fn prefix(s: &str, max: usize) -> &str {
    if s.len() <= max {
        return s;
    }
    let end = s.char_indices().map(|(i, _)| i).take_while(|i| *i <= max).last().unwrap_or(0);
    s.get(..end).unwrap_or_default()
}

/// Break the runs of a paragraph into words (spaces stay attached to the word before them).
/// Embedded values take from `embed_left` bytes and are cut when it runs out; `embed` is asked
/// for at most that many bytes of each.
fn words(runs: &[Run], base: &Face, embed: &dyn Fn(&str, usize) -> String, embed_left: &mut usize) -> Vec<Word> {
    let mut out = Vec::new();
    for run in runs {
        let face = base.with_run(run);
        let text: String = match &run.embed {
            Some(_) if *embed_left == 0 => String::new(),
            Some(id) => {
                let mut v = embed(id, *embed_left);
                if v.len() > *embed_left {
                    v = prefix(&v, *embed_left).to_string();
                }
                *embed_left = embed_left.saturating_sub(v.len());
                v
            }
            None => run
                .text
                .chars()
                .filter_map(|c| match c {
                    '\r' | '\n' | '\t' | '\u{2028}' | '\u{2029}' | '\u{2009}' | '\u{202F}' | '\u{3000}' => Some(' '),
                    '\u{00AD}' | '\u{200B}' | '\u{200C}' | '\u{200D}' | '\u{FEFF}' => None,
                    '\u{2010}'..='\u{2013}' => Some('-'),
                    '\u{2018}' | '\u{2019}' => Some('\''),
                    _ => Some(c),
                })
                .collect(),
        };
        let mut cur = String::new();
        for ch in text.chars() {
            cur.push(ch);
            if ch == ' ' {
                let width = face.width(&cur);
                out.push(Word { text: std::mem::take(&mut cur), face: face.clone(), width, link: run.link.clone() });
            }
        }
        if !cur.is_empty() {
            let width = face.width(&cur);
            out.push(Word { text: cur, face, width, link: run.link.clone() });
        }
    }
    out
}

/// The parts of a line with Arabic, from left to right: `words` in the order they are drawn, in a
/// paragraph that reads right to left when `rtl` does. A line in one face with one link is one
/// part, which is put in order when it is drawn; otherwise each part is what one run of the line
/// has in one face.
fn visual_parts(words: Vec<Word>, rtl: bool) -> Vec<Word> {
    let mut line = String::new();
    // Where each stretch of one face and one link ends in `line`.
    let mut stretches: Vec<(usize, Word)> = Vec::new();
    for w in words {
        // A line break in an embedded value is a space here, and would start another paragraph.
        line.push_str(&w.text.replace(['\n', '\r', '\u{2029}'], " "));
        match stretches.last_mut() {
            Some((end, s)) if s.face == w.face && s.link == w.link => *end = line.len(),
            _ => stretches.push((line.len(), w)),
        }
    }
    if line.is_empty() {
        return Vec::new();
    }
    let part = |text: &str, rtl: bool, like: &Word| {
        let text = if text.trim().is_empty() { text.to_string() } else { directed(text, rtl).into_owned() };
        Word { width: like.face.width(&text), text, face: like.face.clone(), link: like.link.clone() }
    };
    if let [(_, only)] = stretches.as_slice() {
        return vec![part(&line, rtl, only)];
    }
    let mut parts = Vec::new();
    for (run, right_to_left) in shaped_text::visual_runs(&line, rtl) {
        let mut start = 0;
        let mut of_run = Vec::new();
        for (end, like) in &stretches {
            let (from, to) = (run.start.max(start), run.end.min(*end));
            if let Some(text) = line.get(from..to).filter(|t| !t.is_empty()) {
                of_run.push(part(text, right_to_left, like));
            }
            start = *end;
        }
        if right_to_left {
            of_run.reverse();
        }
        parts.extend(of_run);
    }
    parts
}

/// Lay `rich` out inside `rect` with `para` and `base` face. `embed` resolves embedded fields to
/// their text. Returns the spans (absolute coordinates) and the height the text takes. A paragraph
/// that reads right to left starts at the right unless it is centred, as in a form field: "left"
/// is also what a template that chose no side has.
pub fn layout(rich: &RichText, rect: Rect, para: &Para, base: &Face, embed: &dyn Fn(&str, usize) -> String) -> Block {
    struct Line {
        words: Vec<Word>,
        width: f64,
        size: f64,
        first: bool,
        /// The paragraph reads right to left.
        rtl: bool,
    }
    // Every paragraph's words first (the hang depends on the widest glyph), in order, so
    // embedded fields share one text budget as they did paragraph by paragraph.
    let mut embed_left = MAX_EMBEDDED;
    let paragraphs: Vec<Vec<Word>> = rich.paragraphs.iter().map(|p| words(&p.runs, base, embed, &mut embed_left)).collect();
    // A negative textIndent is a hanging indent: the first line starts left of the others. It
    // never starts left of the box, so the others move in to make room, as other viewers lay
    // such labels out; never so far that a line after the first has no room for the widest
    // glyph, however wide the hang.
    let widest = if para.text_indent < 0.0 { paragraphs.iter().flatten().map(widest_glyph).fold(1.0, f64::max) } else { 1.0 };
    let hang = (-para.text_indent).min((rect.w - para.margin_right - widest).max(0.0));
    let (margin_left, first_indent) = indents(para, hang);
    let avail = (rect.w - margin_left - para.margin_right).max(1.0);
    let mut lines: Vec<(Line, Option<HAlign>)> = Vec::new();
    let mut total = 0.0;
    for (pi, (p, ws)) in rich.paragraphs.iter().zip(paragraphs).enumerate() {
        let rtl = ws.iter().any(|w| w.text.chars().any(drawn_arabic)) && reads_right_to_left(&ws.iter().map(|w| w.text.as_str()).collect::<String>());
        let mut line = Line { words: Vec::new(), width: 0.0, size: base.size, first: true, rtl };
        let mut first_in_para = true;
        let indent = |first: bool| if first { first_indent } else { 0.0 };
        for w in ws {
            // A word fits when what it draws does: the spaces after it would end the line. Spaces
            // alone draw nothing, so they always stay on the line (keeping their width, so a word
            // after them still starts past them).
            let ink = ink_width(&w);
            let blank = w.text.trim_end_matches(' ').is_empty();
            let fits = blank || line.width + ink <= avail - indent(line.first) || line.words.is_empty() && ink <= avail - indent(line.first);
            if !fits && !line.words.is_empty() {
                let done = std::mem::replace(&mut line, Line { words: Vec::new(), width: 0.0, size: base.size, first: false, rtl });
                lines.push((done, p.h_align));
            }
            if ink > avail - indent(line.first) && line.words.is_empty() {
                // A word longer than a line: break it by character. The piece's advance grows by
                // each character's (widths add up), so no prefix is measured again.
                let mut piece = String::new();
                let mut advance = 0.0;
                let mut buf = [0u8; 4];
                for ch in w.text.chars() {
                    let ch_width = w.face.width(ch.encode_utf8(&mut buf));
                    piece.push(ch);
                    advance += ch_width;
                    if advance > avail - indent(line.first) && piece.len() > ch.len_utf8() {
                        piece.pop();
                        let width = w.face.width(&piece);
                        line.words.push(Word { text: std::mem::take(&mut piece), face: w.face.clone(), width, link: w.link.clone() });
                        line.width += width;
                        line.size = line.size.max(w.face.size);
                        let done = std::mem::replace(&mut line, Line { words: Vec::new(), width: 0.0, size: base.size, first: false, rtl });
                        lines.push((done, p.h_align));
                        piece.push(ch);
                        advance = ch_width;
                    }
                }
                if !piece.is_empty() {
                    let width = w.face.width(&piece);
                    line.size = line.size.max(w.face.size);
                    line.width += width;
                    line.words.push(Word { text: piece, face: w.face.clone(), width, link: w.link.clone() });
                }
                first_in_para = false;
                continue;
            }
            line.size = line.size.max(w.face.size);
            line.width += w.width;
            line.words.push(w);
            first_in_para = false;
        }
        if !line.words.is_empty() || first_in_para && pi + 1 < rich.paragraphs.len() {
            lines.push((line, p.h_align));
        }
        total += para.space_above + para.space_below;
    }
    let heights: Vec<f64> = lines.iter().map(|(l, _)| para.line_height.unwrap_or_else(|| line_height(l.size))).collect();
    total += heights.iter().sum::<f64>();
    let start_y = match para.v_align {
        crate::model::VAlign::Top => rect.y,
        crate::model::VAlign::Middle => rect.y + ((rect.h - total) / 2.0).max(0.0),
        crate::model::VAlign::Bottom => rect.y + (rect.h - total).max(0.0),
    };
    let mut spans = Vec::new();
    let mut y = start_y + para.space_above;
    for ((line, align), lh) in lines.into_iter().zip(heights) {
        let indent = if line.first { first_indent } else { 0.0 };
        // Trailing spaces don't count for alignment: those of the last word with ink, and any
        // words of spaces alone after it.
        let mut trailing = 0.0;
        for w in line.words.iter().rev() {
            let ink = ink_width(w);
            trailing += w.width - ink;
            if !w.text.trim_end_matches(' ').is_empty() {
                break;
            }
        }
        let used = (line.width - trailing).max(0.0);
        let align = align.unwrap_or(para.h_align);
        let arabic = line.rtl || line.words.iter().any(|w| w.text.chars().any(drawn_arabic));
        let words = if arabic { visual_parts(line.words, line.rtl) } else { line.words };
        let mut x = if line.rtl {
            // The mirror image: the first line's indent, and the room a hanging one makes, are at
            // the right, inside the box, and the spaces a line ends with at its left.
            let left = rect.x + para.margin_left;
            let indent = indent.max(para.margin_left - margin_left - para.margin_right);
            let inked = (words.iter().map(|w| w.width).sum::<f64>() - trailing).max(0.0);
            let room = avail - indent - inked;
            left + if align == HAlign::Center { (room / 2.0).max(0.0) } else { room } - trailing
        } else {
            rect.x
                + margin_left
                + indent
                + match align {
                    HAlign::Left | HAlign::Justify => 0.0,
                    HAlign::Center => ((avail - indent - used) / 2.0).max(0.0),
                    HAlign::Right => (avail - indent - used).max(0.0),
                }
        };
        // Baseline: ascent sits about 0.8 of the size below the line top for these faces.
        let baseline = y + lh - (lh - line.size * 0.8).max(0.0) / 2.0 - line.size * 0.08;
        // Words of one face and one link make one span, so a link's text is a span of its own.
        let mut run: Option<Span> = None;
        for w in words {
            match &mut run {
                // The parts of a line with Arabic are in drawing order, not typing order.
                Some(s) if !arabic && s.face == w.face && s.link == w.link => s.text.push_str(&w.text),
                _ => {
                    if let Some(s) = run.take() {
                        x += s.face.width(&s.text);
                        spans.push(s);
                    }
                    run = Some(Span { x, baseline, text: w.text, face: w.face, link: w.link });
                }
            }
        }
        if let Some(s) = run.take() {
            spans.push(s);
        }
        y += lh;
    }
    Block { spans, height: total }
}

/// The width `rich` takes with no line wrapped (its longest paragraph, with the paragraph's
/// margins and first-line indent): how wide a box without an explicit width grows.
pub fn natural_width(rich: &RichText, para: &Para, base: &Face, embed: &dyn Fn(&str, usize) -> String) -> f64 {
    // Unwrapped, every line is a paragraph's first line; the hang is as wide as asked, since the
    // box will be as wide as this.
    let (margin_left, first_indent) = indents(para, -para.text_indent);
    let mut embed_left = MAX_EMBEDDED;
    let widest =
        rich.paragraphs.iter().map(|p| words(&p.runs, base, embed, &mut embed_left).iter().map(|w| w.width).sum::<f64>()).fold(0.0, f64::max);
    (margin_left + first_indent + widest + para.margin_right).max(0.0)
}

/// The width of the widest glyph `w` draws (spaces draw nothing).
fn widest_glyph(w: &Word) -> f64 {
    let mut glyph = String::new();
    w.text
        .chars()
        .filter(|c| *c != ' ')
        .map(|c| {
            glyph.clear();
            glyph.push(c);
            w.face.width(&glyph)
        })
        .fold(0.0, f64::max)
}

/// The left margin of a paragraph's lines and where its first line starts from them, for a
/// hanging indent of `hang` (the negative textIndent, as far as the box allows): the first line
/// never starts left of the box, so the other lines move in to make room.
/// Without a negative textIndent the margins are as given (a negative marginLeft still moves
/// every line left) and the first line's indent is the textIndent, at least 0.
fn indents(para: &Para, hang: f64) -> (f64, f64) {
    if para.text_indent >= 0.0 || para.text_indent.is_nan() {
        return (para.margin_left, para.text_indent.max(0.0));
    }
    let margin_left = para.margin_left.max(hang);
    (margin_left, para.text_indent.max(-margin_left))
}

/// Height `rich` needs at `width` (for boxes without an explicit height).
pub fn measure_height(rich: &RichText, width: f64, para: &Para, base: &Face, embed: &dyn Fn(&str, usize) -> String) -> f64 {
    let p = Para { v_align: crate::model::VAlign::Top, ..para.clone() };
    layout(rich, Rect::new(0.0, 0.0, width.max(1.0), 0.0), &p, base, embed).height
}

/// Plain text as rich text (paragraphs split on line breaks; a carriage return and line feed
/// together are one break, as form data often holds them).
pub fn plain(text: &str) -> RichText {
    RichText {
        paragraphs: text
            .replace("\r\n", "\n")
            .split(['\n', '\r', '\u{2028}', '\u{2029}'])
            .map(|l| crate::model::Paragraph { runs: vec![Run { text: l.to_string(), ..Run::default() }], h_align: None })
            .collect(),
    }
}
