//! Shaped text written into a PDF: each distinct shaped cluster (a letter with its marks, and the
//! text it stands for) becomes one glyph of a Type 3 font drawn from the craft-fonts face's
//! outlines, with a `/ToUnicode` map so copy and search get each character once. No font file is
//! embedded. Add text writes Arabic, Hebrew and Thai with it; text boxes, Fill & Sign text, form
//! fields, headers, footers and watermarks write Thai with it, and Arabic where the build has an
//! Arabic face ([`is_shaped`]), beside the standard font that draws the rest ([`thai_pieces`]).

use std::collections::{HashMap, HashSet};

use pdfcraft_cos::{Dict, Document, Object, PdfString, Stream};

use unicode_bidi::{Direction, Level, ParagraphBidiInfo, get_base_direction};

use crate::{
    GlyphError, GlyphOutline, ShapedCluster, ShapedScript, arabic_has, latin_has, literal, shape_arabic_weighted, shape_latin, shape_thai,
    shaped_glyph,
};

/// Most glyphs in one Type 3 font: its codes are single bytes, 1–240. Text gets one such font per
/// 240 distinct clusters it needs.
pub const GLYPHS_PER_FONT: usize = 240;

/// The Thai block (U+0E00–U+0E7F): letters, vowels, tone marks, digits and signs.
pub fn is_thai(c: char) -> bool {
    matches!(u32::from(c), 0x0E00..=0x0E7F)
}

/// Arabic letters, marks, digits and punctuation (and the presentation forms), which the
/// craft-fonts Arabic face shapes and draws.
pub fn is_arabic(c: char) -> bool {
    matches!(u32::from(c), 0x0600..=0x06FF | 0x0750..=0x077F | 0x0870..=0x08FF | 0xFB50..=0xFDFF | 0xFE70..=0xFEFC)
}

/// Whether a generated appearance shapes `c` in a craft-fonts face: Thai, and Arabic when this
/// build has an Arabic face (#1359; without one it is left to the standard font, which reports it).
/// The marks that steer a line's direction go with the Arabic: they order it and aren't drawn.
pub fn is_shaped(c: char) -> bool {
    is_thai(c) || is_arabic_line(c)
}

/// Whether a line with `c` is laid out as Arabic ([`arabic_pieces`]): Arabic this build draws, or a
/// direction mark, which [`crate::wrap_with`] also puts before a line of Latin in an Arabic paragraph.
fn is_arabic_line(c: char) -> bool {
    (is_arabic(c) || is_bidi_control(c)) && crate::document_arabic_font().is_some()
}

/// Arabic, in a build that has a face for it.
pub fn drawn_arabic(c: char) -> bool {
    is_arabic(c) && crate::document_arabic_font().is_some()
}

/// Direction marks, embeddings, overrides and isolates: they steer the order and are not drawn.
pub fn is_bidi_control(c: char) -> bool {
    matches!(c, '\u{061C}' | '\u{200E}' | '\u{200F}' | '\u{202A}'..='\u{202E}' | '\u{2066}'..='\u{2069}')
}

/// The character drawn for `c` in a right-to-left run: a bracket is turned round.
pub fn mirrored(c: char) -> char {
    match c {
        '(' => ')',
        ')' => '(',
        '[' => ']',
        ']' => '[',
        '{' => '}',
        '}' => '{',
        '<' => '>',
        '>' => '<',
        '«' => '»',
        '»' => '«',
        other => other,
    }
}

/// Whether `text` holds Arabic this build draws and reads right to left (its first strong
/// character does).
pub fn reads_right_to_left(text: &str) -> bool {
    text.chars().any(drawn_arabic) && get_base_direction(text) == Direction::Rtl
}

/// Whether a line set without a chosen side starts at the right: it [`reads_right_to_left`], or it
/// belongs to such a paragraph ([`crate::wrap_with`] marks those lines). A PDF's alignment 0 is
/// "left" for text of either direction, and Arabic typed into a form or a text box that nobody
/// aligned starts at the right (#1363).
pub fn starts_at_right(line: &str) -> bool {
    line.starts_with('\u{200F}') && crate::document_arabic_font().is_some() || reads_right_to_left(line)
}

/// `line`, drawn on its own, as part of a paragraph that reads right to left when `rtl` does: with
/// a direction mark before it (never drawn) when its own first letter says otherwise.
pub fn directed(line: &str, rtl: bool) -> std::borrow::Cow<'_, str> {
    if starts_at_right(line) == rtl {
        return line.into();
    }
    format!("{}{line}", if rtl { '\u{200F}' } else { '\u{200E}' }).into()
}

/// The runs of `line` from left to right as a paragraph of that direction draws them (UAX #9): the
/// bytes each covers, and whether it reads right to left. For a line set in several fonts, whose
/// parts are drawn one by one. A line break starts another paragraph, so `line` holds none.
pub fn visual_runs(line: &str, rtl: bool) -> Vec<(std::ops::Range<usize>, bool)> {
    let info = ParagraphBidiInfo::new(line, Some(if rtl { Level::rtl() } else { Level::ltr() }));
    let (levels, runs) = info.visual_runs(0..line.len());
    runs.into_iter().map(|run| (run.clone(), levels.get(run.start).is_some_and(Level::is_rtl))).collect()
}

/// The characters of `text` from left to right, for cells that hold one each (a comb field), when
/// it reads right to left; `None` when typing order is that order.
pub fn cells_right_to_left(text: &str) -> Option<Vec<char>> {
    if !reads_right_to_left(text) {
        return None;
    }
    let info = ParagraphBidiInfo::new(text, Some(Level::rtl()));
    let (levels, runs) = info.visual_runs(0..text.len());
    let mut out = Vec::new();
    for run in runs {
        let rtl = levels.get(run.start).is_some_and(Level::is_rtl);
        let chars = text.get(run).unwrap_or_default().chars().filter(|c| !is_bidi_control(*c));
        if rtl { out.extend(chars.rev().map(mirrored)) } else { out.extend(chars) }
    }
    Some(out)
}

/// Thai vowel signs and tone marks drawn on the consonant before them, and Sara Am, which the
/// face splits over it: a line never breaks before one, so a mark stays on its letter.
pub fn joins_previous(c: char) -> bool {
    matches!(u32::from(c), 0x0E31 | 0x0E33..=0x0E3A | 0x0E47..=0x0E4E)
}

/// Why Thai (or Arabic) text can't be drawn, for a message an agent or user can act on.
pub fn thai_message(e: GlyphError, text: &str) -> String {
    if text.chars().any(drawn_arabic) {
        return match e {
            GlyphError::TooComplex => "the Arabic glyphs are too complex; use shorter text".into(),
            GlyphError::NoFont | GlyphError::Missing => format!("the Arabic font can't show \"{text}\""),
        };
    }
    match e {
        GlyphError::NoFont => "Thai text needs a Thai font, and this build has none; rebuild with CRAFT_FONTS_DIR pointing to a craft-fonts \
                               checkout with a Thai face"
            .into(),
        GlyphError::Missing => format!("the Thai font can't show \"{text}\""),
        GlyphError::TooComplex => "the Thai glyphs are too complex; use shorter text".into(),
    }
}

/// Whether a generated appearance draws `c` from the bundled Inter face rather than the standard
/// font: a Latin, Greek or Cyrillic character WinAnsiEncoding lacks (`Γ`, `ř`, `ж`) that the face
/// has. Line breaks, Thai and Arabic never are.
pub fn latin_fallback(c: char) -> bool {
    !matches!(c, '\n' | '\r') && !is_shaped(c) && !crate::win_ansi_encodable(c) && latin_has(c)
}

/// Why the bundled Inter face can't draw `text`, for a message an agent or user can act on.
pub fn latin_message(e: GlyphError, text: &str) -> String {
    match e {
        GlyphError::NoFont | GlyphError::Missing => format!("the bundled Inter face can't show \"{text}\""),
        GlyphError::TooComplex => format!("the bundled Inter face's glyphs for \"{text}\" are too complex"),
    }
}

/// `line` split as a generated appearance draws it, in typing order: with `thai`, its Thai runs
/// shaped with the Thai face; with `latin`, its runs of [`latin_fallback`] characters shaped with
/// the bundled Inter face; and the text between them, left to the standard font. An error when a
/// run can't be shaped (no Thai face, a missing character).
///
/// With `thai`, a line with Arabic this build draws comes in drawing order instead: the Unicode
/// bidirectional algorithm orders it, and the Arabic face shapes its Arabic.
pub fn fallback_pieces(line: &str, thai: bool, latin: bool) -> Result<Vec<Piece>, GlyphError> {
    fallback_pieces_weighted(line, thai, latin, false)
}

/// [`fallback_pieces`] beside a standard font that is bold when `bold` is: its Arabic is then drawn
/// from the bold Arabic face.
pub fn fallback_pieces_weighted(line: &str, thai: bool, latin: bool, bold: bool) -> Result<Vec<Piece>, GlyphError> {
    if thai && line.chars().any(is_arabic_line) {
        return arabic_pieces(line, latin, bold);
    }
    #[derive(Clone, Copy, PartialEq)]
    enum Run {
        Thai,
        Latin,
        Standard,
    }
    let kind = |c: char| {
        if thai && is_thai(c) {
            Run::Thai
        } else if latin && latin_fallback(c) {
            Run::Latin
        } else {
            Run::Standard
        }
    };
    let mut runs: Vec<(Run, String)> = Vec::new();
    for c in line.chars() {
        let k = kind(c);
        // A combining mark the standard font lacks is drawn on its letter by the bundled face:
        // the letter moves from the standard font's run into a run of the face's.
        if k == Run::Latin
            && is_mark(c)
            && let Some((Run::Standard, s)) = runs.last_mut()
            && let Some(base) = s.chars().last().filter(|b| latin_has(*b) && !matches!(b, '\n' | '\r'))
        {
            s.pop();
            if s.is_empty() {
                runs.pop();
            }
            match runs.last_mut() {
                Some((Run::Latin, s)) => s.extend([base, c]),
                _ => runs.push((Run::Latin, [base, c].into_iter().collect())),
            }
            continue;
        }
        match runs.last_mut() {
            Some((run, s)) if *run == k => s.push(c),
            _ => runs.push((k, c.to_string())),
        }
    }
    runs.into_iter()
        .map(|(run, s)| match run {
            Run::Thai => shape_thai(&s).map(Piece::Shaped),
            Run::Latin => shape_latin(&s).map(Piece::Shaped),
            Run::Standard => Ok(Piece::Latin(s)),
        })
        .collect()
}

/// A line with Arabic, in drawing order (UAX #9): the Arabic, and the spaces and punctuation of its
/// right-to-left runs, shaped with the Arabic face, and the rest as [`fallback_pieces`] splits it.
fn arabic_pieces(line: &str, latin: bool, bold: bool) -> Result<Vec<Piece>, GlyphError> {
    // A line break in a single-line value is a space, and would start another paragraph here.
    let line = line.replace(['\n', '\r', '\u{2029}'], " ");
    let base = if get_base_direction(line.as_str()) == Direction::Rtl { Level::rtl() } else { Level::ltr() };
    let info = ParagraphBidiInfo::new(&line, Some(base));
    let (levels, runs) = info.visual_runs(0..line.len());
    let mut pieces = Vec::new();
    for run in runs {
        let rtl = levels.get(run.start).is_some_and(Level::is_rtl);
        let Some(text) = line.get(run) else { continue };
        let mut segments: Vec<(bool, String)> = Vec::new();
        for c in text.chars().filter(|c| !is_bidi_control(*c)) {
            let arabic = is_arabic(c) || (rtl && !c.is_alphanumeric() && arabic_has(c));
            match segments.last_mut() {
                Some((kind, s)) if *kind == arabic => s.push(c),
                _ => segments.push((arabic, c.to_string())),
            }
        }
        if rtl {
            segments.reverse();
        }
        for (arabic, s) in segments {
            if arabic {
                pieces.push(Piece::Shaped(shape_arabic_weighted(&s, rtl, bold)?));
            } else if rtl {
                pieces.extend(fallback_pieces(&s.chars().rev().map(mirrored).collect::<String>(), true, latin)?);
            } else {
                pieces.extend(fallback_pieces(&s, true, latin)?);
            }
        }
    }
    Ok(pieces)
}

/// A combining diacritical mark (U+0300–U+036F), drawn on the letter before it.
fn is_mark(c: char) -> bool {
    matches!(u32::from(c), 0x0300..=0x036F)
}

/// The width of `text` at `size` as [`fallback_pieces`] splits it, the standard font's pieces
/// measured by `standard`. Text with nothing for the fallback faces, or that they can't shape, is
/// measured by `standard` as a whole (drawing then reports why).
pub fn fallback_width(text: &str, size: f64, thai: bool, latin: bool, standard: impl Fn(&str, f64) -> f64) -> f64 {
    fallback_width_weighted(text, size, thai, latin, false, standard)
}

/// [`fallback_width`] of text drawn as [`fallback_pieces_weighted`] splits it.
pub fn fallback_width_weighted(text: &str, size: f64, thai: bool, latin: bool, bold: bool, standard: impl Fn(&str, f64) -> f64) -> f64 {
    if !text.chars().any(|c| (thai && is_shaped(c)) || (latin && latin_fallback(c))) {
        return standard(text, size);
    }
    match fallback_pieces_weighted(text, thai, latin, bold) {
        Ok(pieces) => pieces_width(&pieces, size, 0.0, standard),
        Err(_) => standard(text, size),
    }
}

/// A piece of a line of shaped text, in drawing order.
#[derive(Clone, Debug, PartialEq)]
pub enum Piece {
    /// Shown in the text's own standard font.
    Latin(String),
    Shaped(Vec<ShapedCluster>),
}

/// `line` split into its Thai runs, shaped with the Thai face, and the text between them, left to
/// the standard font. Thai runs left to right, so the pieces are in typing order; a line with
/// Arabic this build draws comes in drawing order ([`fallback_pieces`]).
/// [`GlyphError::NoFont`] when there's Thai and this build has no Thai face.
pub fn thai_pieces(line: &str) -> Result<Vec<Piece>, GlyphError> {
    if line.chars().any(is_arabic_line) {
        return arabic_pieces(line, false, false);
    }
    let mut runs: Vec<(bool, String)> = Vec::new();
    for c in line.chars() {
        match runs.last_mut() {
            Some((thai, s)) if *thai == is_thai(c) => s.push(c),
            _ => runs.push((is_thai(c), c.to_string())),
        }
    }
    runs.into_iter().map(|(thai, s)| if thai { shape_thai(&s).map(Piece::Shaped) } else { Ok(Piece::Latin(s)) }).collect()
}

/// The width of `text` at `size`: its Thai shaped, the rest measured by `latin`. Text the Thai
/// face can't shape is measured by `latin` as a whole (drawing then reports why).
pub fn thai_width(text: &str, size: f64, latin: impl Fn(&str, f64) -> f64) -> f64 {
    if !text.chars().any(is_shaped) {
        return latin(text, size);
    }
    match thai_pieces(text) {
        Ok(pieces) => pieces_width(&pieces, size, 0.0, latin),
        Err(_) => latin(text, size),
    }
}

/// The width of `pieces` at `size`, with `spacing` after each shaped cluster (as `Tc` moves the
/// pen; the caller measures it into `latin`'s widths).
pub fn pieces_width(pieces: &[Piece], size: f64, spacing: f64, latin: impl Fn(&str, f64) -> f64) -> f64 {
    pieces
        .iter()
        .map(|p| match p {
            Piece::Latin(s) => latin(s, size),
            // Each cluster is shown on its own, so the spacing follows each once.
            Piece::Shaped(clusters) => clusters.iter().map(|c| c.advance * size + spacing).sum::<f64>(),
        })
        .sum()
}

/// The shaped clusters of `lines`' pieces, for [`ShapedFonts::new`].
pub fn clusters<'a>(lines: impl IntoIterator<Item = &'a [Piece]>) -> impl Iterator<Item = &'a ShapedCluster> {
    lines.into_iter().flatten().flat_map(|p| match p {
        Piece::Shaped(clusters) => clusters.as_slice(),
        Piece::Latin(_) => &[],
    })
}

/// What makes two clusters the same Type 3 glyph: text, glyphs, offsets and advance (bit for bit;
/// equal clusters come from the same font units).
type ClusterKey = (ShapedScript, String, Vec<(u32, u64, u64)>, u64);

fn cluster_key(c: &ShapedCluster) -> ClusterKey {
    (c.script, c.text.clone(), c.glyphs.iter().map(|(id, [x, y])| (*id, x.to_bits(), y.to_bits())).collect(), c.advance.to_bits())
}

/// The distinct clusters of the lines added to it, so the fonts for a long text can be built
/// without keeping every line of it shaped.
#[derive(Default)]
pub struct ClusterSet {
    seen: HashSet<ClusterKey>,
    clusters: Vec<ShapedCluster>,
}

impl ClusterSet {
    /// Add the shaped clusters of `pieces` that aren't in the set yet.
    pub fn add(&mut self, pieces: &[Piece]) {
        for c in clusters([pieces]) {
            if self.seen.insert(cluster_key(c)) {
                self.clusters.push(c.clone());
            }
        }
    }

    /// The clusters, each once, in the order they came.
    pub fn clusters(&self) -> &[ShapedCluster] {
        &self.clusters
    }
}

/// The Type 3 fonts that draw a set of shaped clusters, one glyph per distinct cluster. The
/// default has none (for text with nothing shaped).
#[derive(Default)]
pub struct ShapedFonts {
    index: HashMap<ClusterKey, usize>,
    /// Each font's resource name.
    names: Vec<String>,
}

impl ShapedFonts {
    /// Build the fonts for `clusters` into `fonts`, under names starting `prefix` that neither
    /// `taken` (the page's fonts) nor `fonts` already has. `outline` gives a glyph's outline in its
    /// script's face (the craft-fonts faces, or a stand-in in tests). `store` keeps each new
    /// object and returns what refers to it: `doc.add` as a reference, or the object itself for
    /// an appearance that isn't in a document yet, whose streams [`store_streams`] then moves in.
    ///
    /// Every outline is read before anything is stored, so a failure (and the cluster it came
    /// from) leaves the document as it was.
    pub fn new<'a>(
        clusters: impl IntoIterator<Item = &'a ShapedCluster>,
        outline: impl Fn(ShapedScript, u32) -> Result<GlyphOutline, GlyphError>,
        taken: &Dict,
        fonts: &mut Dict,
        prefix: &str,
        store: &mut dyn FnMut(Object) -> Object,
    ) -> Result<Self, (GlyphError, &'a ShapedCluster)> {
        let mut keys: Vec<&ShapedCluster> = Vec::new();
        let mut index: HashMap<ClusterKey, usize> = HashMap::new();
        for c in clusters {
            index.entry(cluster_key(c)).or_insert_with(|| {
                keys.push(c);
                keys.len() - 1
            });
        }
        let mut outlines = HashMap::new();
        for c in &keys {
            for (id, _) in &c.glyphs {
                if let std::collections::hash_map::Entry::Vacant(entry) = outlines.entry((c.script, *id)) {
                    entry.insert(outline(c.script, *id).map_err(|e| (e, *c))?);
                }
            }
        }
        // A name no font on the page has, so items never replace each other's fonts (object
        // numbers alone don't do: a full save renumbers objects but keeps resource names).
        let mut taken_names: HashSet<Vec<u8>> = taken.iter().chain(fonts.iter()).map(|(name, _)| name.clone()).collect();
        let mut names = Vec::new();
        for (i, chunk) in keys.chunks(GLYPHS_PER_FONT).enumerate() {
            let font = type3_font(chunk, &outlines, store);
            let font = store(Object::Dict(font));
            let number = font.as_ref().map_or(i + 1, |r| r.num as usize);
            let mut name = format!("{prefix}{number}");
            let mut suffix = 0usize;
            while taken_names.contains(name.as_bytes()) {
                suffix = suffix.saturating_add(1);
                name = format!("{prefix}{number}_{suffix}");
            }
            taken_names.insert(name.clone().into_bytes());
            fonts.set(name.clone().into_bytes(), font);
            names.push(name);
        }
        Ok(ShapedFonts { index, names })
    }

    /// The font resource name and code that show `c`, if it was one of the clusters.
    pub fn code(&self, c: &ShapedCluster) -> Option<(&str, u8)> {
        let &k = self.index.get(&cluster_key(c))?;
        let name = self.names.get(k / GLYPHS_PER_FONT)?;
        // Codes start at 1; k % 240 + 1 is at most 240.
        Some((name.as_str(), u8::try_from(k % GLYPHS_PER_FONT + 1).ok()?))
    }

    /// Show `clusters` inside `BT … ET` from `pen` on baseline `y` at `size`, each placed with its
    /// own `Tm`, `spacing` after each and `word_spacing` more after a space. `current` is the
    /// shaped font the text state has selected (`None` after another font); returns the pen
    /// after the clusters.
    #[allow(clippy::too_many_arguments)]
    pub fn show(
        &self,
        out: &mut Vec<u8>,
        clusters: &[ShapedCluster],
        mut pen: f64,
        y: f64,
        size: f64,
        spacing: f64,
        word_spacing: f64,
        current: &mut Option<usize>,
    ) -> f64 {
        for c in clusters {
            let Some(&k) = self.index.get(&cluster_key(c)) else { continue };
            let Some(name) = self.names.get(k / GLYPHS_PER_FONT) else { continue };
            let code = u8::try_from(k % GLYPHS_PER_FONT + 1).unwrap_or(1);
            if *current != Some(k / GLYPHS_PER_FONT) {
                out.extend(format!("/{name} {} Tf ", n(size)).bytes());
                *current = Some(k / GLYPHS_PER_FONT);
            }
            out.extend(format!("1 0 0 1 {} {} Tm ", n(pen), n(y)).bytes());
            out.extend(literal(&[code]));
            out.extend_from_slice(b" Tj\n");
            pen += c.advance * size + spacing + if c.text == " " { word_spacing } else { 0.0 };
        }
        pen
    }

    /// Show a line's `pieces` inside `BT … ET` from `x` on baseline `y` at `size`: shaped clusters
    /// in their Type 3 fonts, the rest in the font `latin` (which the text state has selected when
    /// `current` is `None`), written by `encode` and `measure`d. `current` is as for [`Self::show`].
    #[allow(clippy::too_many_arguments)]
    pub fn show_line(
        &self,
        out: &mut Vec<u8>,
        pieces: &[Piece],
        x: f64,
        y: f64,
        size: f64,
        latin: &str,
        encode: impl Fn(&str) -> Vec<u8>,
        measure: impl Fn(&str) -> f64,
        current: &mut Option<usize>,
    ) {
        let mut pen = x;
        for p in pieces {
            match p {
                Piece::Latin(s) => {
                    if current.take().is_some() {
                        out.extend(format!("/{latin} {} Tf ", n(size)).bytes());
                    }
                    out.extend(format!("1 0 0 1 {} {} Tm ", n(pen), n(y)).bytes());
                    out.extend(literal(&encode(s)));
                    out.extend_from_slice(b" Tj\n");
                    pen += measure(s);
                }
                Piece::Shaped(clusters) => pen = self.show(out, clusters, pen, y, size, 0.0, 0.0, current),
            }
        }
    }
}

/// `lines` as a generated appearance not yet in a document draws them: each line's pieces, its
/// Thai shaped, and the Type 3 fonts for that Thai built into `fonts` (the form's font resources)
/// as direct objects, whose streams [`store_streams`] moves into the document with the
/// appearance. Thai the face can't draw, and every line when a glyph can't be read, is left to the
/// standard font, whose encoder writes `?` for it; [`first_undrawable`] reports that.
pub fn appearance_lines(lines: &[String], fonts: &mut Dict) -> (Vec<Vec<Piece>>, ShapedFonts) {
    fallback_appearance_lines(lines, true, false, fonts)
}

/// [`appearance_lines`] with the pieces [`fallback_pieces`] splits each line into: its Thai with
/// `thai`, and with `latin` the Latin, Greek and Cyrillic characters the standard fonts lack, drawn
/// from the bundled Inter face. Their Type 3 fonts are named `PCTh…` when Thai is drawn, else
/// `PCLa…`. A line whose runs can't be shaped, and every line when a glyph can't be read, is left
/// to the standard font, which writes `?` for what it lacks; the caller reports that.
pub fn fallback_appearance_lines(lines: &[String], thai: bool, latin: bool, fonts: &mut Dict) -> (Vec<Vec<Piece>>, ShapedFonts) {
    fallback_appearance_lines_weighted(lines, thai, latin, false, fonts)
}

/// [`fallback_appearance_lines`] beside a standard font that is bold when `bold` is
/// ([`fallback_pieces_weighted`]).
pub fn fallback_appearance_lines_weighted(lines: &[String], thai: bool, latin: bool, bold: bool, fonts: &mut Dict) -> (Vec<Vec<Piece>>, ShapedFonts) {
    let plain = |l: &String| vec![Piece::Latin(l.clone())];
    let needs = |c: char| (thai && is_shaped(c)) || (latin && latin_fallback(c));
    let pieces: Vec<Vec<Piece>> = lines
        .iter()
        .map(|l| if l.chars().any(needs) { fallback_pieces_weighted(l, thai, latin, bold).unwrap_or_else(|_| plain(l)) } else { plain(l) })
        .collect();
    let prefix = if thai { "PCTh" } else { "PCLa" };
    match ShapedFonts::new(clusters(pieces.iter().map(Vec::as_slice)), shaped_glyph, &Dict::new(), fonts, prefix, &mut |o| o).map_err(|(e, _)| e) {
        Ok(shaped) => (pieces, shaped),
        Err(_) => (lines.iter().map(plain).collect(), ShapedFonts::default()),
    }
}

/// A one-line label an appearance otherwise writes in the standard font `latin` (selected at
/// `size`, inside `BT … ET`), from `x` on baseline `y`, when it holds Thai or Arabic: its operators,
/// with the Type 3 fonts they use added to `fonts`. `None` for a label the standard font draws alone.
pub fn show_label(text: &str, [x, y]: [f64; 2], size: f64, latin: &str, measure: impl Fn(&str, f64) -> f64, fonts: &mut Dict) -> Option<Vec<u8>> {
    if !text.chars().any(is_shaped) {
        return None;
    }
    let (pieces, shaped) = appearance_lines(&[text.to_string()], fonts);
    let mut out = Vec::new();
    let mut current = None;
    for pieces in &pieces {
        shaped.show_line(&mut out, pieces, x, y, size, latin, crate::win_ansi, |s| measure(s, size), &mut current);
    }
    Some(out)
}

/// How far the Thai (or Arabic) glyphs of `line` reach below and above its baseline, in em units;
/// `None` without any, or with some the face can't draw.
pub fn thai_reach(line: &str) -> Option<[f64; 2]> {
    if !line.chars().any(is_shaped) {
        return None;
    }
    let pieces = thai_pieces(line).ok()?;
    let mut reach: Option<[f64; 2]> = None;
    for c in clusters([pieces.as_slice()]) {
        for (id, [_, dy]) in &c.glyphs {
            let g = shaped_glyph(c.script, *id).ok()?;
            if !g.contours.is_empty() {
                let b = [g.bbox[1] + dy, g.bbox[3] + dy];
                reach = Some(reach.map_or(b, |r| [r[0].min(b[0]), r[1].max(b[1])]));
            }
        }
    }
    reach
}

/// The first character of `s` a generated appearance would draw as `?`: one the standard fonts
/// (WinAnsiEncoding) can't draw and that isn't shaped ([`is_shaped`]), or Thai or Arabic on a line
/// its face can't draw (this build has none, or it lacks a character). Line breaks don't count.
pub fn first_undrawable(s: &str) -> Option<char> {
    s.split(['\n', '\r']).find_map(first_undrawable_in_line)
}

/// [`first_undrawable`] for one line drawn as it is: a line break in it counts.
pub fn first_undrawable_in_line(line: &str) -> Option<char> {
    let fails = line.chars().any(is_shaped) && thai_pieces(line).is_err();
    line.chars().find(|c| {
        // Direction marks steer the line and aren't drawn.
        if is_bidi_control(*c) && is_shaped(*c) {
            false
        } else if is_shaped(*c) {
            fails
        } else {
            !crate::win_ansi_encodable(*c)
        }
    })
}

/// Why the Thai or Arabic in `text` can't be drawn ([`thai_message`]): this build has no Thai face, or the
/// face lacks a character. For tools that refuse such text rather than write `?`; `None` when all
/// of its Thai draws, or it has none.
pub fn thai_refusal(text: &str) -> Option<String> {
    text.split(['\n', '\r']).filter(|l| l.chars().any(is_shaped)).find_map(|l| thai_pieces(l).err().map(|e| thai_message(e, l)))
}

/// [`type3_font`] written into `doc`, with its glyphs, descriptor and ToUnicode as objects of their
/// own: for content that draws `clusters` (at most [`GLYPHS_PER_FONT`]) as codes 1… directly.
pub fn add_type3_font(
    doc: &mut Document,
    clusters: &[&ShapedCluster],
    outlines: &HashMap<(ShapedScript, u32), GlyphOutline>,
) -> pdfcraft_cos::ObjRef {
    let font = type3_font(clusters, outlines, &mut |o| Object::Ref(doc.add(o)));
    doc.add(Object::Dict(font))
}

/// A Type 3 font with `clusters` as codes 1…, each drawn from its script face's glyph `outlines`.
fn type3_font(clusters: &[&ShapedCluster], outlines: &HashMap<(ShapedScript, u32), GlyphOutline>, store: &mut dyn FnMut(Object) -> Object) -> Dict {
    let mut charprocs = Dict::new();
    let mut differences = vec![Object::Int(1)];
    let mut widths = Vec::with_capacity(clusters.len());
    let mut bbox = [0.0f64; 4];
    let mut to_unicode = Vec::new();
    for (i, c) in clusters.iter().enumerate() {
        let code = i + 1;
        // Glyph space is 1000 units per em.
        let mut paths = Vec::new();
        let mut ink: Option<[f64; 4]> = None;
        for (id, [dx, dy]) in &c.glyphs {
            let Some(g) = outlines.get(&(c.script, *id)) else { continue };
            for contour in &g.contours {
                for (j, p) in contour.iter().enumerate() {
                    paths.extend(format!("{} {} {}\n", n((p[0] + dx) * 1000.0), n((p[1] + dy) * 1000.0), if j == 0 { "m" } else { "l" }).bytes());
                }
                paths.extend_from_slice(b"h\n");
                let b = [g.bbox[0] + dx, g.bbox[1] + dy, g.bbox[2] + dx, g.bbox[3] + dy];
                ink = Some(ink.map_or(b, |a| [a[0].min(b[0]), a[1].min(b[1]), a[2].max(b[2]), a[3].max(b[3])]));
            }
        }
        // Rounded outwards so no ink is clipped.
        let [x0, y0, x1, y1] =
            ink.map_or([0.0; 4], |b| [(b[0] * 1000.0).floor(), (b[1] * 1000.0).floor(), (b[2] * 1000.0).ceil(), (b[3] * 1000.0).ceil()]);
        bbox = [bbox[0].min(x0), bbox[1].min(y0), bbox[2].max(x1), bbox[3].max(y1)];
        let mut proc = format!("{} 0 {} {} {} {} d1\n", n(c.advance * 1000.0), n(x0), n(y0), n(x1), n(y1)).into_bytes();
        if !paths.is_empty() {
            proc.extend(paths);
            proc.extend_from_slice(b"f\n");
        }
        let glyph = format!("g{code:02X}");
        charprocs.set(glyph.clone().into_bytes(), store(Object::Stream(Stream::flate(Dict::new(), &proc))));
        differences.push(Object::name(&glyph));
        widths.push(Object::Real((c.advance * 1000.0).round()));
        if !c.text.is_empty() {
            let hex: String = c.text.encode_utf16().map(|u| format!("{u:04X}")).collect();
            to_unicode.push(format!("<{code:02X}> <{hex}>\n"));
        }
    }
    let mut cmap = String::from(
        "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CMapType 2 def\n1 begincodespacerange\n<01> <FF>\nendcodespacerange\n",
    );
    // A CMap block holds at most 100 entries.
    for block in to_unicode.chunks(100) {
        cmap.push_str(&format!("{} beginbfchar\n{}endbfchar\n", block.len(), block.concat()));
    }
    cmap.push_str("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n");
    let cmap = store(Object::Stream(Stream::flate(Dict::new(), cmap.as_bytes())));
    // The face's family when every glyph comes from one script; without the face, the script's
    // name (as Arabic items were always named).
    let family = match clusters.first().map(|c| c.script).filter(|s| clusters.iter().all(|c| c.script == *s)) {
        Some(script) => script.font().map_or(
            match script {
                ShapedScript::Arabic | ShapedScript::ArabicBold => "Arabic",
                ShapedScript::Hebrew => "Hebrew",
                ShapedScript::Thai => "Thai",
                ShapedScript::Latin => "Inter",
            },
            |f| f.family,
        ),
        None => "PdfCraft Shaped Text",
    };
    let mut descriptor = Dict::new();
    descriptor.set(b"Type".to_vec(), Object::name("FontDescriptor"));
    let bold = !clusters.is_empty() && clusters.iter().all(|c| c.script == ShapedScript::ArabicBold);
    descriptor.set(b"FontName".to_vec(), Object::name(&format!("{}{}", family.replace(' ', ""), if bold { "-Bold" } else { "" })));
    if bold {
        descriptor.set(b"FontWeight".to_vec(), Object::Int(700));
    }
    descriptor.set(b"FontFamily".to_vec(), Object::String(PdfString::literal(family.as_bytes().to_vec())));
    descriptor.set(b"Flags".to_vec(), Object::Int(4));
    descriptor.set(b"ItalicAngle".to_vec(), Object::Int(0));
    let mut encoding = Dict::new();
    encoding.set(b"Type".to_vec(), Object::name("Encoding"));
    encoding.set(b"Differences".to_vec(), Object::Array(differences));
    let mut font = Dict::new();
    font.set(b"Type".to_vec(), Object::name("Font"));
    font.set(b"Subtype".to_vec(), Object::name("Type3"));
    font.set(b"FontDescriptor".to_vec(), store(Object::Dict(descriptor)));
    font.set(b"FontBBox".to_vec(), Object::Array(bbox.iter().map(|v| Object::Real(*v)).collect()));
    font.set(
        b"FontMatrix".to_vec(),
        Object::Array(vec![Object::Real(0.001), Object::Int(0), Object::Int(0), Object::Real(0.001), Object::Int(0), Object::Int(0)]),
    );
    font.set(b"FirstChar".to_vec(), Object::Int(1));
    font.set(b"LastChar".to_vec(), Object::Int(clusters.len() as i64));
    font.set(b"Widths".to_vec(), Object::Array(widths));
    font.set(b"Encoding".to_vec(), Object::Dict(encoding));
    font.set(b"CharProcs".to_vec(), Object::Dict(charprocs));
    font.set(b"ToUnicode".to_vec(), cmap);
    font
}

/// Most levels of dictionaries and arrays [`store_streams`] looks into: a Type 3 font in a form's
/// resources is four deep (`/Font` → font → `/CharProcs` → glyph).
const STREAM_DEPTH: usize = 8;

/// Move the streams written into `d` (the fonts [`ShapedFonts::new`] built for an appearance not
/// yet in a document) into `doc` as objects of their own, leaving references: a stream is never a
/// direct object (ISO 32000-2 §7.3.8). The Type 3 fonts become objects too: a redaction refuses a
/// document whose resources hold one directly, as it couldn't tell which font it is (#1363).
pub fn store_streams(doc: &mut Document, d: &mut Dict) {
    fn walk(doc: &mut Document, o: &mut Object, depth: usize) {
        if depth > STREAM_DEPTH {
            return;
        }
        match o {
            Object::Stream(_) => {
                let Object::Stream(mut s) = std::mem::replace(o, Object::Null) else { return };
                walk_dict(doc, &mut s.dict, depth + 1);
                *o = Object::Ref(doc.add(Object::Stream(s)));
            }
            Object::Dict(d) => {
                walk_dict(doc, d, depth + 1);
                if d.name(b"Subtype") == Some(b"Type3") {
                    let font = std::mem::replace(o, Object::Null);
                    *o = Object::Ref(doc.add(font));
                }
            }
            Object::Array(a) => a.iter_mut().for_each(|o| walk(doc, o, depth + 1)),
            _ => {}
        }
    }
    fn walk_dict(doc: &mut Document, d: &mut Dict, depth: usize) {
        let keys: Vec<Vec<u8>> =
            d.iter().filter(|(_, v)| matches!(v, Object::Stream(_) | Object::Dict(_) | Object::Array(_))).map(|(k, _)| k.clone()).collect();
        for k in keys {
            if let Some(v) = d.get_mut(&k) {
                walk(doc, v, depth);
            }
        }
    }
    walk_dict(doc, d, 0);
}

/// Format a number for content streams (up to three decimals).
fn n(v: f64) -> String {
    let s = format!("{:.3}", if v.abs() < 5e-4 { 0.0 } else { v });
    let s = s.trim_end_matches('0').trim_end_matches('.');
    if s == "-0" { "0".into() } else { s.into() }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn boxed(width: f64) -> GlyphOutline {
        GlyphOutline { contours: vec![vec![[0.0, -0.4], [width, -0.4], [width, 1.1], [0.0, 1.1]]], width, bbox: [0.0, -0.4, width, 1.1] }
    }

    fn cluster(text: &str, id: u32) -> ShapedCluster {
        ShapedCluster { script: ShapedScript::Thai, glyphs: vec![(id, [0.0, 0.0])], advance: 0.5, text: text.into() }
    }

    #[test]
    fn appearance_fonts_keep_their_streams_until_stored_then_refer_to_them() {
        let clusters = [cluster("น้ำ", 1), cluster("ก", 2), cluster("น้ำ", 1)];
        let mut fonts = Dict::new();
        let made = ShapedFonts::new(&clusters, |_, _| Ok(boxed(0.5)), &Dict::new(), &mut fonts, "PCTh", &mut |o| o).unwrap();
        assert_eq!(made.code(&clusters[0]), Some(("PCTh1", 1)));
        assert_eq!(made.code(&clusters[1]), Some(("PCTh1", 2)), "a repeated cluster is one glyph");
        let mut line = Vec::new();
        let pieces = [Piece::Latin("a".into()), Piece::Shaped(clusters[..1].to_vec()), Piece::Latin("b".into())];
        made.show_line(&mut line, &pieces, 0.0, 0.0, 10.0, "Helv", |s| s.as_bytes().to_vec(), |_| 1.0, &mut None);
        let shown = String::from_utf8_lossy(&line).into_owned();
        assert_eq!(shown, "1 0 0 1 0 0 Tm (a) Tj\n/PCTh1 10 Tf 1 0 0 1 1 0 Tm (\u{1}) Tj\n/Helv 10 Tf 1 0 0 1 6 0 Tm (b) Tj\n");
        let mut out = Vec::new();
        let mut current = None;
        let pen = made.show(&mut out, &clusters, 10.0, 20.0, 10.0, 0.0, 0.0, &mut current);
        assert_eq!(pen, 25.0);
        assert_eq!(String::from_utf8_lossy(&out).matches(" Tf").count(), 1, "one font selection for one font");
        let mut doc = Document::new_empty();
        let mut res = Dict::new();
        res.set(b"Font".to_vec(), Object::Dict(fonts));
        store_streams(&mut doc, &mut res);
        // The font is an object of its own too: a redaction refuses one written in place.
        let font = res.get(b"Font").and_then(Object::as_dict).and_then(|f| f.reference(b"PCTh1")).map(|r| doc.get(r)).unwrap();
        let font = font.as_dict().unwrap();
        assert!(matches!(font.get(b"ToUnicode"), Some(Object::Ref(_))));
        let procs = font.get(b"CharProcs").and_then(Object::as_dict).unwrap();
        assert!(procs.iter().count() == 2 && procs.iter().all(|(_, v)| matches!(v, Object::Ref(_))));
    }

    #[test]
    fn a_missing_glyph_names_its_cluster_and_writes_nothing() {
        let clusters = [cluster("ก", 2)];
        let mut fonts = Dict::new();
        let mut stored = 0;
        let made = ShapedFonts::new(&clusters, |_, _| Err(GlyphError::Missing), &Dict::new(), &mut fonts, "PCTh", &mut |o| {
            stored += 1;
            o
        });
        assert!(matches!(made, Err((GlyphError::Missing, c)) if c.text == "ก"));
        assert_eq!((stored, fonts.iter().count()), (0, 0));
    }

    /// #6822: Greek, and the Latin and Cyrillic letters WinAnsiEncoding lacks, are shaped with the
    /// bundled Inter face, which every build has; what WinAnsi holds stays the standard font's.
    #[test]
    fn letters_the_standard_fonts_lack_are_shaped_with_the_bundled_face() {
        assert!(latin_fallback('Γ') && latin_fallback('ř') && latin_fallback('ж'));
        assert!(!latin_fallback('é') && !latin_fallback('a') && !latin_fallback('\n') && !latin_fallback('北') && !latin_fallback('ก'));
        // Text WinAnsi holds is one piece for the standard font, measured by it.
        assert_eq!(fallback_pieces("Café (±)", false, true).unwrap(), [Piece::Latin("Café (±)".into())]);
        assert_eq!(fallback_width("Café", 10.0, false, true, |s, size| s.chars().count() as f64 * size), 40.0);
        // Greek words, with the standard font's space between them.
        let pieces = fallback_pieces("Γειά σου", false, true).unwrap();
        assert!(
            matches!(&pieces[..], [Piece::Shaped(a), Piece::Latin(sp), Piece::Shaped(b)] if sp == " " && a.len() == 4 && b.len() == 3),
            "{pieces:?}"
        );
        let text: String = clusters([pieces.as_slice()]).map(|c| c.text.as_str()).collect();
        assert_eq!(text, "Γειάσου", "each character copies once");
        assert!(clusters([pieces.as_slice()]).all(|c| c.script == ShapedScript::Latin && c.advance > 0.0));
        assert!(fallback_width("Γειά", 10.0, false, true, |_, _| 0.0) > 0.0);
        // Mixed: the Latin stays the standard font's.
        let mixed = fallback_pieces("Name: Γειά ok", false, true).unwrap();
        assert!(matches!(&mixed[..], [Piece::Latin(a), Piece::Shaped(_), Piece::Latin(b)] if a == "Name: " && b == " ok"), "{mixed:?}");
        // A combining accent the standard font lacks takes its letter with it.
        let accent = fallback_pieces("Cafe\u{301}!", false, true).unwrap();
        assert!(
            matches!(&accent[..], [Piece::Latin(a), Piece::Shaped(c), Piece::Latin(b)] if a == "Caf" && b == "!" && c.iter().map(|c| c.text.as_str()).collect::<String>() == "e\u{301}"),
            "{accent:?}"
        );
        // Without `latin`, nothing changes.
        assert_eq!(fallback_pieces("Γειά", false, false).unwrap(), [Piece::Latin("Γειά".into())]);
        // The fonts are built under PCLa names, and a character no face here has stays `?`.
        let mut fonts = Dict::new();
        let (lines, shaped) = fallback_appearance_lines(&["Γειά 北".to_string()], false, true, &mut fonts);
        assert!(fonts.iter().any(|(k, _)| k.starts_with(b"PCLa")));
        assert!(matches!(&lines[0][..], [Piece::Shaped(c), Piece::Latin(rest)] if shaped.code(&c[0]).is_some() && rest == " 北"), "{lines:?}");
        assert_eq!(first_undrawable_in_line(" 北"), Some('北'));
    }

    #[test]
    fn thai_runs_are_shaped_and_the_rest_left_to_the_standard_font() {
        assert_eq!(thai_pieces("Hello").unwrap(), [Piece::Latin("Hello".into())]);
        assert!(joins_previous('\u{0E49}') && joins_previous('\u{0E33}') && !joins_previous('ก') && !joins_previous('a'));
        assert_eq!((first_undrawable("Café\nпривет"), thai_refusal("Café"), thai_reach("Hg")), (Some('п'), None, None));
        if crate::document_thai_font().is_none() {
            assert_eq!(thai_pieces("น้ำ 1"), Err(GlyphError::NoFont));
            assert!(thai_message(GlyphError::NoFont, "").contains("this build has none"));
            assert_eq!(thai_width("น้ำ", 10.0, |s, size| s.chars().count() as f64 * size), 30.0, "measured by the standard font");
            assert_eq!(first_undrawable("ok\nชื่อ น้ำ"), Some('ช'));
            assert!(thai_refusal("ok\nน้ำ").is_some_and(|m| m.contains("CRAFT_FONTS_DIR")));
            return;
        }
        assert_eq!((first_undrawable("ชื่อ: น้ำ\nOK"), thai_refusal("ชื่อ: น้ำ")), (None, None));
        assert_eq!(first_undrawable("น้ำ ☃"), Some('☃'));
        // Stacked marks reach above the em box's 0.9, a descender below its 0.3.
        let [_, top] = thai_reach("น้ำ").unwrap();
        let [bottom, _] = thai_reach("ฎู").unwrap();
        assert!(top > 0.95 && bottom < -0.35, "{top} {bottom}");
        let pieces = thai_pieces("ชื่อ: บุญฤทธิ์ 12").unwrap();
        assert!(matches!(&pieces[..], [Piece::Shaped(_), Piece::Latin(a), Piece::Shaped(_), Piece::Latin(b)] if a == ": " && b == " 12"));
        let text: String = clusters([pieces.as_slice()]).map(|c| c.text.as_str()).collect();
        assert_eq!(text, "ชื่อบุญฤทธิ์");
        assert!(thai_width("น้ำ", 10.0, |_, _| 0.0) > 0.0);
    }

    #[test]
    fn a_line_with_arabic_is_drawn_in_reading_order() {
        if crate::document_arabic_font().is_none() {
            return;
        }
        let shown = |line: &str| -> Vec<String> {
            thai_pieces(line)
                .unwrap()
                .into_iter()
                .map(|p| match p {
                    Piece::Latin(s) => s,
                    Piece::Shaped(c) => c.into_iter().map(|c| c.text).collect(),
                })
                .collect()
        };
        // From left to right: the clusters of a right-to-left run come last letter first.
        assert_eq!(shown("رقم 12"), ["12", " مقر"]);
        assert_eq!(shown("Name: محمد"), ["Name: ", "دمحم"]);
        assert_eq!(shown("محمد Ada"), ["Ada", " دمحم"]);
        assert_eq!(shown("(محمد)").concat(), ")دمحم(", "the brackets are mirrored by the shaper");
        assert_eq!((first_undrawable("محمد Ada\n\u{200F}ok ب"), first_undrawable("محمد 中")), (None, Some('中')));
        assert!(thai_refusal("محمد").is_none() && thai_reach("ي").unwrap()[0] < 0.0);
        let isolated: f64 = "محمد".chars().map(|c| thai_width(&c.to_string(), 1.0, |_, _| 0.0)).sum();
        assert!((thai_width("محمد", 1.0, |_, _| 0.0) - isolated).abs() > 0.05, "the letters join");
        // Greek beside Arabic is still drawn by the bundled Inter face.
        assert!(fallback_pieces("محمد Γ", true, true).unwrap().iter().all(|p| *p != Piece::Latin("Γ".into())));
        assert_eq!(cells_right_to_left("علي 12").map(String::from_iter), Some("12 يلع".to_string()));
        assert_eq!(cells_right_to_left("Ada"), None);
        // Each line of a right-to-left paragraph reads right to left, also one that starts in Latin.
        let lines = crate::wrap_with("محمد Ada ثم", 1.0, 5.0, |s, _| s.chars().count() as f64);
        assert_eq!(lines, ["محمد", "\u{200F}Ada", "ثم"]);
        assert_eq!(shown("\u{200F}Ada ثم"), ["مث ", "Ada"]);
    }

    /// Text nobody aligned starts at the right when it reads from there, also the lines of its
    /// paragraph that hold only Latin, whose direction mark is never drawn (#1363).
    #[test]
    fn arabic_lines_start_at_the_right_and_direction_marks_are_not_drawn() {
        if crate::document_arabic_font().is_none() {
            assert!(!starts_at_right("مرحبا") && !starts_at_right("\u{200F}Ada"));
            return;
        }
        assert!(starts_at_right("مرحبا Ada") && starts_at_right("(١٢) مرحبا"));
        assert!(!starts_at_right("Ada مرحبا") && !starts_at_right("Ada") && !starts_at_right(""));
        let lines = crate::wrap_with("كلمة Internationalization كلمة", 12.0, 100.0, crate::helvetica_width);
        assert!(lines.len() > 1 && lines.iter().all(|l| starts_at_right(l)), "{lines:?}");
        assert_eq!(thai_pieces("\u{200F}Ada"), Ok(vec![Piece::Latin("Ada".into())]));
        assert_eq!(first_undrawable("\u{200F}Ada"), None);
    }

    /// Beside a bold font, Arabic is shaped in the bold face, whose glyphs never share a font code
    /// with the regular face's (#1363).
    #[test]
    fn bold_arabic_has_glyphs_of_its_own() {
        if crate::document_arabic_bold_font().is_none() {
            return;
        }
        assert_eq!(crate::document_arabic_font().map(|f| f.style), Some("Regular"));
        let pieces = |bold| fallback_pieces_weighted("عقد", true, false, bold).unwrap();
        let (regular, bold) = (pieces(false), pieces(true));
        assert!(clusters([regular.as_slice()]).all(|c| c.script == ShapedScript::Arabic));
        assert!(clusters([bold.as_slice()]).all(|c| c.script == ShapedScript::ArabicBold));
        let mut fonts = Dict::new();
        let both = clusters([regular.as_slice(), bold.as_slice()]);
        let shaped = ShapedFonts::new(both, shaped_glyph, &Dict::new(), &mut fonts, "PCTh", &mut |o| o).map_err(|(e, _)| e).unwrap();
        let codes = |p: &[Piece]| clusters([p]).filter_map(|c| shaped.code(c).map(|(_, code)| code)).collect::<Vec<_>>();
        assert!(codes(&regular).iter().all(|c| !codes(&bold).contains(c)));
    }
}
