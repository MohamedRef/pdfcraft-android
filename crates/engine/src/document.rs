//! An open document: its working file, view data and edit state.

use std::sync::{Arc, OnceLock};

use pdfcraft_cos::{SaveOptions, write_incremental, write_incremental_shared};
use pdfcraft_render::{DocInfo, RenderConfig, RenderPool};

use crate::history::Editor;
use crate::{
    CalculationOrder, CheckStyle, DocId, Edit, EditError, EditableObject, FormFieldKind, Hidden, InitialView, Label, MarkKind, SecuritySummary,
    SignatureInfo, StatusCaptions, TabOrder, TrustStore, XfaLayout, a11y, form_appearance, guard, js, measure, optimize, renderer_password,
    signatures_of, unrestricted,
};
#[cfg(test)]
use crate::{record_link_scan, record_marker_scan};

pub struct Document {
    pub id: DocId,
    pub name: String,
    pub path: Option<String>,
    /// The working file: what Save writes.
    pub bytes: pdfcraft_cos::PdfBytes,
    /// What is displayed (the page view, `page_render`, page images): `bytes`, plus what is drawn
    /// for display only ([`display_bytes`]): appearances for comments that have none, and the
    /// states of named-layer signatures. Never saved.
    pub display: pdfcraft_cos::PdfBytes,
    pub info: DocInfo,
    /// Reading-stage source. No editing or security result is available until completion.
    pub(crate) reading: Option<crate::open::ReadingSource>,
    pub renderer: RenderPool,
    /// The password the document was opened with (needed to read attachments, etc.).
    pub password: Option<String>,
    /// `true` when there are edits that have not been saved.
    pub dirty: bool,
    /// Bumped on every change to the working file (edit, undo, redo, save); autosave compares it.
    pub(crate) generation: u64,
    /// Why the document cannot be edited (e.g. encryption), if so.
    pub read_only_reason: Option<String>,
    /// Interactive form fields of the current state (empty without a form).
    pub form: Arc<Vec<pdfcraft_forms::Field>>,
    pub(crate) marker_scan: OnceLock<pdfcraft_edit::MarkerScan>,
    pub(crate) links: OnceLock<Vec<pdfcraft_annot::links::LinkItem>>,
    /// Signature fields, validated against the session's trust store (Signatures panel).
    pub signatures: Arc<Vec<SignatureInfo>>,
    pub(crate) trust: Arc<TrustStore>,
    /// The words signature status layers are drawn with (the session's, see
    /// [`Session::set_signature_captions`](crate::Session::set_signature_captions)).
    pub(crate) captions: Arc<StatusCaptions>,
    pub(crate) sig_cache: Arc<pdfcraft_sign::DigestCache>,
    pub(crate) editor: Option<Editor>,
    pub(crate) config: RenderConfig,
    /// What field scripts printed or asked for (see [`Session::take_js_output`]).
    pub(crate) js_output: js::JsOutput,
    pub(crate) js_runtime: js::Runtime,
    pub(crate) js_zoom: f64,
    pub(crate) js_page: usize,
    /// How its page actions and timers show it while it is read (see [`Session::show_page`](crate::Session::show_page)).
    pub(crate) live: crate::live_scripts::LiveView,
    /// Dynamic XFA forms: what laying the template out produced (pages and fields are
    /// PdfCraft's; Adobe's viewers draw the form from the XFA packets themselves).
    pub xfa: Option<XfaLayout>,
    /// The parsed template of a laid-out XFA form, for its scripts.
    pub(crate) xfa_template: Option<Arc<pdfcraft_xfa::model::Template>>,
    /// A script of the XFA form ran away, so its scripts are off (see [`Document::xfa_scripts_off`]).
    pub(crate) xfa_scripts_off: bool,
    /// SOM paths of the XFA fields whose exit scripts ran with a value change ([`xfa::on_changes`])
    /// since they last gained focus: their exit on losing focus has run already
    /// ([`Session::field_focus`]).
    pub(crate) xfa_exited: std::collections::HashSet<String>,
    /// A content-only refresh keeps `info` from before the edit; an edit may have added or
    /// embedded fonts, so the font list is read again on demand ([`Session::refresh_fonts`]).
    pub(crate) fonts_stale: bool,
    /// XFA forms: what was approximated, rewritten or could not be written to the XFA data
    /// (also in `info.warnings`, kept there when the document is re-read).
    pub xfa_warnings: Vec<String>,
    /// What the last successful [`Session::apply`](crate::Session::apply) wants said (see
    /// [`EditNotice`]): text its fonts can't draw, pages whose own backdrop stays off, places
    /// applied redactions left that still hold the removed text. The interface shows it; tools
    /// return it.
    pub edit_notices: Vec<EditNotice>,
}

/// Immutable metadata and editing-source snapshot for frontend overlay conversion outside
/// the session lock. It retains a generation so late work cannot replace newer metadata.
pub struct OverlaySnapshot {
    pub generation: u64,
    pub pages: Vec<pdfcraft_render::PageInfo>,
    pub annotations: Vec<pdfcraft_render::Annotation>,
    pub form: Arc<Vec<pdfcraft_forms::Field>>,
    cos: Option<pdfcraft_cos::Document>,
}

impl OverlaySnapshot {
    pub fn comment_properties(&self) -> Vec<Option<pdfcraft_annot::Props>> {
        let selected: Vec<_> = self.annotations.iter().map(|a| (a.page, a.index)).collect();
        self.cos.as_ref().map(|cos| pdfcraft_annot::props_batch(cos, &selected)).unwrap_or_else(|| vec![None; selected.len()])
    }
}

/// Something the last successful edit did that the user should hear about, never left silent
/// (app-agents.md rule 13).
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum EditNotice {
    /// Text stored as typed but drawn with `?`.
    Undrawn(TextNotice),
    /// Remove background couldn't turn back on the white backdrop these pages (0-based,
    /// ascending) paint themselves: their content changed after the background replaced it, so
    /// turning it on could paint over something (`pdfcraft_edit::backdrops_left_off`). They look
    /// the same on white paper.
    BackdropsLeftOff { pages: Vec<usize> },
    /// Applying redactions left these places as they were, and they still hold the removed text
    /// (bookmark titles, attachments, the comments that remain, XMP on other objects; see
    /// [`RedactionElsewhere`](crate::RedactionElsewhere)). Only when one is counted, or the text
    /// couldn't be searched for.
    RedactionElsewhere(pdfcraft_redact::Elsewhere),
    /// Applying redactions removed the document's XMP packet, which held the removed text and
    /// said the file conforms to PDF/A or PDF/UA: each claim was written back in a packet of its
    /// own, or lost (see [`RedactionIdentification`](crate::RedactionIdentification)).
    RedactionIdentification(pdfcraft_redact::Identification),
}

/// The standards whose identification `id` has as `claim`: "PDF/A", "PDF/UA" or both, joined.
pub(crate) fn standards_with(id: &pdfcraft_redact::Identification, claim: pdfcraft_redact::Claim) -> Option<String> {
    let names: Vec<&str> = [("PDF/A", id.pdfa), ("PDF/UA", id.pdfua)].into_iter().filter(|(_, c)| *c == claim).map(|(n, _)| n).collect();
    (!names.is_empty()).then(|| names.join(" and "))
}

impl std::fmt::Display for EditNotice {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            EditNotice::Undrawn(n) => n.fmt(f),
            EditNotice::BackdropsLeftOff { pages } => {
                let (which, own) = if pages.len() == 1 { ("page", "its") } else { ("pages", "their") };
                write!(
                    f,
                    "{which} {} changed after the background was added, so {own} own white backdrop was not turned back on (it looks the same on white paper)",
                    page_runs(pages)
                )
            }
            EditNotice::RedactionElsewhere(e) => elsewhere_text(e, f),
            EditNotice::RedactionIdentification(id) => {
                use pdfcraft_redact::Claim;
                write!(f, "the document's XMP metadata held the redacted text and was removed")?;
                if let Some(kept) = standards_with(id, Claim::Kept) {
                    write!(f, "; its {kept} identification was written back on its own")?;
                }
                match standards_with(id, Claim::Lost) {
                    Some(lost) => write!(f, "; its {lost} identification couldn't be kept, so the file no longer says it conforms to {lost}"),
                    None => Ok(()),
                }
            }
        }
    }
}

/// [`EditNotice::RedactionElsewhere`] in words (English; the interface has its own wording).
fn elsewhere_text(e: &pdfcraft_redact::Elsewhere, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
    let count = |n: usize, one: &str, many: &str| match n {
        0 => None,
        1 => Some(format!("1 {one}")),
        n => Some(format!("{n} {many}")),
    };
    let places: Vec<String> = [
        count(e.bookmarks, "bookmark title", "bookmark titles"),
        count(e.attachments, "attachment", "attachments"),
        count(e.comments, "comment", "comments"),
        count(e.xmp, "other metadata stream", "other metadata streams"),
    ]
    .into_iter()
    .flatten()
    .collect();
    let list = match places.split_last() {
        None => "no place counted".to_string(),
        Some((last, [])) => last.clone(),
        Some((last, rest)) => format!("{} and {last}", rest.join(", ")),
    };
    if e.unsearched {
        write!(f, "the redacted text couldn't be searched for, so {list} may still hold it (Remove hidden information removes them)")
    } else {
        write!(f, "the redacted text also appears in {list}, which redaction doesn't change (Remove hidden information removes them)")
    }
}

/// 0-based pages as 1-based runs: `[0, 1, 2, 5]` is "1-3, 6".
pub(crate) fn page_runs(pages: &[usize]) -> String {
    let mut runs: Vec<(usize, usize)> = Vec::new();
    for &p in pages {
        match runs.last_mut() {
            Some((_, end)) if end.checked_add(1) == Some(p) => *end = p,
            _ => runs.push((p, p)),
        }
    }
    let one = |p: usize| p.saturating_add(1);
    runs.iter().map(|&(a, b)| if a == b { one(a).to_string() } else { format!("{}-{}", one(a), one(b)) }).collect::<Vec<_>>().join(", ")
}

/// Text an edit stored as typed but drew with `?` in place of `ch`, because the font it is drawn
/// with (a form field's, or the standard fonts for comments) can't draw that character. Acrobat
/// keeps such text too, drawing it with fonts PdfCraft can't embed yet.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TextNotice {
    /// The form field's full name, or `None` for a comment.
    pub field: Option<String>,
    /// The page (0-based) of the comment or of the field's widget.
    pub page: usize,
    pub ch: char,
    /// Other PDF viewers redraw it from the stored text (a form field, with `/NeedAppearances`
    /// set); otherwise the `?` shows in every viewer.
    pub redrawn_elsewhere: bool,
}

/// A measurement of how the file's bytes are spent, owning what it reads so it can run off the UI thread
/// ([`Document::space_audit_job`]).
pub struct SpaceAuditJob {
    /// The document as the editor holds it; `None` when the document can't be read for editing.
    cos: Option<pdfcraft_cos::Document>,
    size: u64,
}

impl SpaceAuditJob {
    /// The measurement [`Document::audit_space`] makes; empty when the document can't be read for editing.
    pub fn run(self) -> Vec<optimize::SpaceUse> {
        self.cos.map(|cos| optimize::audit_space(&cos, self.size)).unwrap_or_default()
    }
}

impl std::fmt::Display for TextNotice {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let ch = format!("\"{}\" (U+{:04X})", self.ch.escape_debug(), u32::from(self.ch));
        let page = self.page + 1;
        match (&self.field, self.redrawn_elsewhere) {
            (Some(name), true) => write!(
                f,
                "form field {name:?} (page {page}) holds {ch}, which its font can't draw: the value is saved, PdfCraft shows ? in its place, and other PDF viewers redraw the field from the value"
            ),
            (Some(name), false) => write!(
                f,
                "form field {name:?} (page {page}) holds {ch}, which its font can't draw: the value is saved, but this PDF/A document can't ask other viewers to redraw it, so ? shows in its place everywhere"
            ),
            (None, _) => write!(
                f,
                "a comment on page {page} has {ch}, which the standard fonts can't draw: its text is saved, but its appearance shows ? in its place in every viewer"
            ),
        }
    }
}

/// What `next` drew with `?` that `prev` didn't (a new or redrawn appearance carrying
/// `pdfcraft_fonts::UNDRAWN_MARK`), one notice per field or comment, in page order.
pub(crate) fn undrawn_notices(prev: &pdfcraft_cos::Document, next: &pdfcraft_cos::Document) -> Vec<TextNotice> {
    let Ok(pages) = pdfcraft_annot::page_refs(next) else { return Vec::new() };
    let redrawn_elsewhere = pdfcraft_forms::need_appearances(next);
    let mut names: Option<std::collections::HashMap<pdfcraft_cos::ObjRef, String>> = None;
    let mut out: Vec<TextNotice> = Vec::new();
    // Android adaptation (#595): an annotation the edit left alone reads the same object in both
    // states, so it is passed over below; only the changed ones are read. Each stroke committed on
    // a book with 28,000 links read every one of them twice.
    let changed = next.objects_changed_from(prev);
    if changed.as_ref().is_some_and(|c| c.is_empty()) {
        return out;
    }
    for (page, p) in pages.iter().enumerate() {
        let annots = next.get(*p).as_dict().and_then(|d| d.get(b"Annots").cloned()).map(|a| next.resolve(&a));
        for r in annots.as_deref().and_then(pdfcraft_cos::Object::as_array).into_iter().flatten().filter_map(pdfcraft_cos::Object::as_ref) {
            if changed.as_ref().is_some_and(|c| !c.contains(&r.num)) {
                continue;
            }
            let now = next.get(r);
            let Some(d) = now.as_dict() else { continue };
            let Some(ch) = pdfcraft_fonts::undrawn_mark(d) else { continue };
            // Only what this edit drew: a new annotation, or a new appearance.
            let was = prev.get(r);
            if was.as_dict().is_some_and(|w| w.get(b"AP") == d.get(b"AP") && pdfcraft_fonts::undrawn_mark(w) == Some(ch)) {
                continue;
            }
            let field = (d.name(b"Subtype") == Some(b"Widget")).then(|| {
                let names = names.get_or_insert_with(|| {
                    pdfcraft_forms::fields(next)
                        .into_iter()
                        .flat_map(|f| f.widgets.iter().map(|w| (w.obj, f.name.clone())).collect::<Vec<_>>())
                        .collect()
                });
                names.get(&r).cloned().unwrap_or_default()
            });
            if field.is_some() && out.iter().any(|n| n.field == field) {
                continue;
            }
            out.push(TextNotice { redrawn_elsewhere: redrawn_elsewhere && field.is_some(), field, page, ch });
        }
    }
    out
}

impl Document {
    /// The places the last edit's applied redactions left that still hold the removed text
    /// ([`EditNotice::RedactionElsewhere`]), or `None` when there are none or the last edit
    /// applied none.
    pub fn redaction_elsewhere(&self) -> Option<pdfcraft_redact::Elsewhere> {
        self.edit_notices.iter().find_map(|n| match n {
            EditNotice::RedactionElsewhere(e) => Some(*e),
            _ => None,
        })
    }

    /// What became of the PDF/A and PDF/UA identification when the last edit's applied
    /// redactions removed the document's XMP packet ([`EditNotice::RedactionIdentification`]),
    /// or `None` when no packet that made such a claim was removed.
    pub fn redaction_identification(&self) -> Option<pdfcraft_redact::Identification> {
        self.edit_notices.iter().find_map(|n| match n {
            EditNotice::RedactionIdentification(id) => Some(*id),
            _ => None,
        })
    }

    /// How the document opens (Document Properties ▸ Initial View).
    /// Accessibility ▸ Check for accessibility: the full check (`None` if the document can't be
    /// read for editing).
    pub fn accessibility_check(&self, options: &a11y::Options) -> Option<a11y::Report> {
        self.editor.as_ref().map(|e| a11y::check(&e.cos, options))
    }

    /// A script of this XFA form ran past its time limit and was abandoned, so the form's
    /// scripts no longer run in this document (reopening it runs them again). The script's
    /// error is in the JavaScript output; this is the state, for a viewer to show.
    pub fn xfa_scripts_off(&self) -> bool {
        self.xfa_scripts_off
    }

    /// PDF Optimizer ▸ Audit space usage.
    pub fn audit_space(&self) -> Vec<optimize::SpaceUse> {
        self.editor.as_ref().map(|e| optimize::audit_space(&e.cos, self.bytes.len() as u64)).unwrap_or_default()
    }

    /// [`Self::audit_space`] as a job over a copy of the document's state, to run in the background.
    pub fn space_audit_job(&self) -> SpaceAuditJob {
        SpaceAuditJob { cos: self.editor.as_ref().map(|e| e.cos.clone()), size: self.bytes.len() as u64 }
    }

    /// The backdrop `page` (0-based) paints itself, which hides a background (Add Background).
    pub fn page_backdrop(&self, page: usize) -> Option<pdfcraft_edit::Backdrop> {
        self.editor.as_ref().and_then(|e| pdfcraft_edit::page_backdrop(&e.cos, page).ok().flatten())
    }

    /// [`Self::page_backdrop`] for each of `pages`, in order, walking the page tree once: the
    /// way to check many pages. A page out of range has none.
    pub fn page_backdrops(&self, pages: &[usize]) -> Vec<Option<pdfcraft_edit::Backdrop>> {
        match &self.editor {
            Some(e) => pdfcraft_edit::page_backdrops(&e.cos, pages),
            None => vec![None; pages.len()],
        }
    }

    /// Edit a PDF: the images `page` draws (0-based).
    pub fn page_images(&self, page: usize) -> Vec<pdfcraft_edit::PageImage> {
        self.editor.as_ref().and_then(|e| pdfcraft_edit::page_images(&e.cos, page).ok()).unwrap_or_default()
    }

    /// Mixed editable objects on one page. Source inventories are zero-based and added items
    /// appear once. Rectangles are user-space points, independent of the viewer's zoom.
    pub fn editable_objects(&self, page: usize) -> Result<Vec<EditableObject>, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_edit::editable_objects(&editor.cos, page).map_err(|e| e.to_string())
    }

    /// Displayed top-left-origin motion to a user-space vector. Use the linear map only,
    /// so even a large crop-box origin cannot erase a small drag by cancellation.
    pub fn object_move_offset(&self, page: usize, delta: [f64; 2]) -> Result<[f64; 2], String> {
        let p = self.info.pages.get(page).ok_or("the page no longer exists")?;
        let [x0, y0, x1, y1] = p.crop.map(f64::from);
        let (a, b) = (delta[0] / f64::from(p.width.max(1e-3)), delta[1] / f64::from(p.height.max(1e-3)));
        let (u, v) = match p.rotation {
            90 => (b, -a),
            180 => (-a, -b),
            270 => (-b, a),
            _ => (a, b),
        };
        let offset = [u * (x1 - x0), -v * (y1 - y0)];
        if !offset.iter().all(|v| v.is_finite()) {
            return Err("the move must be finite and non-zero".into());
        }
        Ok(offset)
    }

    /// Save image as: image `index` on `page` as a file (extension, bytes).
    pub fn page_image_file(&self, page: usize, index: usize) -> Result<(&'static str, Vec<u8>), String> {
        self.check_copying().map_err(|e| e.to_string())?;
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        let img = self.page_images(page).into_iter().nth(index).ok_or_else(|| format!("page {} has no image {}", page + 1, index + 1))?;
        if img.is_form {
            return Err("grouped Form artwork is not a bitmap; Save Image As is only available for raster images".into());
        }
        pdfcraft_create::image_file(&editor.cos, img.object.ok_or("the image has no object")?)
    }

    /// Edit text: whether grouped artwork `index` on `page` (0-based, as [`Self::page_images`]
    /// lists them) shows text that [`Edit::PrepareText`](crate::Edit::PrepareText) would make
    /// editable. Reads the page without changing it; `false` for a logo, a group that can't be
    /// opened or a page that can't be read.
    pub fn grouped_text_at(&self, page: usize, index: usize) -> bool {
        let Some(editor) = self.editor.as_ref() else { return false };
        crate::guard(|| pdfcraft_edit::text::forms::grouped_text_at(&editor.cos, page, index)).is_ok_and(|r| r.is_ok_and(|yes| yes))
    }

    /// Edit a PDF ▸ Edit text: the paragraphs on `page` (0-based).
    pub fn text_blocks(&self, page: usize) -> Vec<pdfcraft_edit::TextBlock> {
        self.editor.as_ref().and_then(|e| e.text_blocks(page).ok()).map(|b| b.as_ref().clone()).unwrap_or_default()
    }

    /// Saved measurement annotations, calculated from their geometry and PDF scales, plus
    /// the ones that couldn't be read (unsupported formats are skipped, not fatal).
    pub fn measurements(&self) -> Result<measure::Listing, String> {
        let e = self.editor.as_ref().ok_or("the document can't be read")?;
        Ok(measure::list(&e.cos))
    }
    pub fn measurement_scale(&self, page: usize, at: measure::Point) -> Result<measure::Scale, String> {
        let e = self.editor.as_ref().ok_or("the document can't be read")?;
        measure::scale_at(&e.cos, page, at).map_err(|e| e.to_string())
    }
    /// [`Self::measurement_scale`], measuring true size in `unit` (`per_point` of them in a
    /// point) where the page sets no scale.
    pub fn measurement_scale_or(&self, page: usize, at: measure::Point, per_point: f64, unit: &str) -> Result<measure::Scale, String> {
        let e = self.editor.as_ref().ok_or("the document can't be read")?;
        measure::scale_at_or(&e.cos, page, at, per_point, unit).map_err(|e| e.to_string())
    }
    pub fn measurement_to_user(&self, page: usize, point: measure::Point) -> Result<measure::Point, String> {
        let e = self.editor.as_ref().ok_or("the document can't be read")?;
        measure::view_to_user(&e.cos, page, point).map_err(|e| e.to_string())
    }
    pub fn measurement_to_view(&self, page: usize, point: measure::Point) -> Result<measure::Point, String> {
        let e = self.editor.as_ref().ok_or("the document can't be read")?;
        measure::user_to_view(&e.cos, page, point).map_err(|e| e.to_string())
    }
    pub fn measurement_paths(&self, page: usize) -> Result<measure::snap::Geometry, String> {
        let e = self.editor.as_ref().ok_or("the document can't be read")?;
        measure::snap::geometry(&e.cos, page).map_err(|e| e.to_string())
    }

    /// [`Self::measurement_paths`] within `limits`.
    pub fn measurement_paths_within(&self, page: usize, limits: measure::snap::Limits) -> Result<measure::snap::Geometry, String> {
        let e = self.editor.as_ref().ok_or("the document can't be read")?;
        measure::snap::geometry_with_limits(&e.cos, page, limits).map_err(|e| e.to_string())
    }

    /// [`Self::measurement_paths`] as work to run away from the UI: a heavy drawing takes
    /// seconds to read (millions of segments). It works on a copy of the document as it is now.
    pub fn measurement_paths_job(&self, page: usize) -> impl FnOnce() -> Result<measure::snap::Geometry, String> + Send + 'static {
        let cos = self.editor.as_ref().map(|e| e.cos.clone());
        move || {
            let cos = cos.ok_or("the document can't be read")?;
            measure::snap::geometry(&cos, page).map_err(|e| e.to_string())
        }
    }

    /// A counter that changes with every edit (for caches of derived data).
    pub fn edit_generation(&self) -> u64 {
        self.generation
    }

    /// The styles the document's text is set in, the largest first, for bookmarks from text
    /// styles (#1693).
    /// Empty when the document doesn't allow copying: the samples are its text.
    pub fn text_styles(&self) -> Vec<crate::text_style_bookmarks::TextStyleUse> {
        self.text_styles_watched(|_, _| true).unwrap_or_default()
    }

    /// Android adaptation (#723): [`Self::text_styles`] read page by page, so a long book can say
    /// how far it is and stop: `step(done, pages)` is told before each page, and `None` means it
    /// said stop. Empty when the document doesn't allow copying: the samples are its text.
    pub fn text_styles_watched(&self, step: impl FnMut(usize, usize) -> bool) -> Option<Vec<crate::text_style_bookmarks::TextStyleUse>> {
        if !self.allows_copying() {
            return Some(Vec::new());
        }
        match self.editor.as_ref() {
            Some(e) => crate::text_style_bookmarks::styles_watched(&e.cos, step),
            None => Some(Vec::new()),
        }
    }

    /// Android adaptation (#652): the bookmarks [`Edit::BookmarksFromTextStyles`] makes for
    /// `levels`, read page by page before the edit so a long book can say how far it is and
    /// stop: `step(done, pages)` is told before each page. Refused as the edit is (a read-only
    /// document, its permissions, the levels) before anything is read; a `step` that says stop
    /// gives [`EditError::Cancelled`].
    pub fn text_style_headings(
        &self,
        levels: &[crate::text_style_bookmarks::TextStyle],
        step: impl FnMut(usize, usize) -> bool,
    ) -> Result<Vec<pdfcraft_organize::OutlineEntry>, EditError> {
        let editor = self.editor.as_ref().ok_or_else(|| EditError::ReadOnly(self.read_only_reason.clone().unwrap_or_default()))?;
        if let Some(p) = editor.cos.permissions() {
            crate::edit::check_permission(&Edit::BookmarksFromTextStyles { levels: Vec::new(), found: None }, &p)?;
        }
        crate::text_style_bookmarks::check_levels(levels).map_err(EditError::Invalid)?;
        crate::text_style_bookmarks::headings_watched(&editor.cos, levels, step).ok_or(EditError::Cancelled)
    }

    /// Suggest outline (#6020): the bookmark tree proposed for the document, from its tagged
    /// headings or else from how its text looks. `None` when the document doesn't allow copying
    /// (the titles are its text) or can't be read for editing.
    pub fn suggest_outline(&self) -> Option<crate::suggest_outline::OutlineSuggestion> {
        self.suggest_outline_watched(|_, _| true).ok()
    }

    /// Android adaptation (suggested bookmarks): [`Self::suggest_outline`] read page by page, so
    /// a long book can say how far it is and stop: `step(done, pages)` is told before each page.
    /// `Err(None)` when the document can't be read for editing or doesn't allow copying (the
    /// titles are its text), `Err(Some(Cancelled))` when `step` said stop.
    pub fn suggest_outline_watched(
        &self,
        step: impl FnMut(usize, usize) -> bool,
    ) -> Result<crate::suggest_outline::OutlineSuggestion, Option<EditError>> {
        if !self.allows_copying() {
            return Err(None);
        }
        let e = self.editor.as_ref().ok_or(None)?;
        crate::suggest_outline::suggest_watched(&e.cos, step).ok_or(Some(EditError::Cancelled))
    }

    /// Edit a PDF ▸ Edit text: the lines of existing text on `page` (0-based).
    pub fn text_lines(&self, page: usize) -> Vec<pdfcraft_edit::TextLine> {
        self.editor.as_ref().and_then(|e| pdfcraft_edit::text_lines(&e.cos, page).ok()).unwrap_or_default()
    }

    /// The form's calculation order: its calculated fields in the order they calculate, what each
    /// formula reads, what is wrong with the order, and the order Fix order writes.
    pub fn calculation_order(&self) -> CalculationOrder {
        self.editor.as_ref().map(|e| pdfcraft_forms::calculation_order(&e.cos, &self.form)).unwrap_or_default()
    }

    /// Page properties ▸ Tab order: each page's tab order, in page order.
    pub fn tab_orders(&self) -> Vec<TabOrder> {
        self.editor.as_ref().map(|e| pdfcraft_forms::tab_orders(&e.cos)).unwrap_or_default()
    }

    /// Add alternate text: the figures, in document order.
    pub fn figures(&self) -> Vec<a11y::Figure> {
        self.editor.as_ref().map(|e| a11y::figures(&e.cos)).unwrap_or_default()
    }

    /// Reachable indirect structure tags, in document order.
    pub fn tags(&self) -> Vec<a11y::TagInfo> {
        self.editor.as_ref().map(|e| a11y::tags(&e.cos)).unwrap_or_default()
    }

    /// Marked-content items directly owned by one reachable indirect structure tag.
    pub fn tag_content(&self, object: pdfcraft_cos::ObjRef) -> Result<Vec<a11y::TagContentItem>, a11y::TagError> {
        self.editor.as_ref().map(|e| a11y::tag_content(&e.cos, object)).unwrap_or_else(|| Ok(Vec::new()))
    }

    /// The edit that fixes `rule`, for the rules with an automatic fix: the document language
    /// (`value` is the language), the title (`value` replaces it; else the current title or the
    /// file name) and the tab order.
    pub fn accessibility_fix(&self, rule: a11y::Rule, value: Option<&str>) -> Result<Edit, String> {
        let value = value.map(str::trim).filter(|v| !v.is_empty());
        match rule {
            a11y::Rule::PrimaryLanguage => {
                let mut v = self.initial_view();
                v.language = Some(value.ok_or("give the document language (for example en-US)")?.to_owned());
                Ok(Edit::SetInitialView(Box::new(v)))
            }
            a11y::Rule::Title => {
                let title = value
                    .map(str::to_owned)
                    .or_else(|| self.info_value("Title").filter(|t| !t.trim().is_empty()))
                    .unwrap_or_else(|| self.name.trim_end_matches(".pdf").trim_end_matches(".PDF").to_owned());
                let mut v = self.initial_view();
                v.display_title = true;
                Ok(Edit::Batch {
                    label: "Set document title".into(),
                    edits: vec![Edit::SetInfo { key: "Title".into(), value: title }, Edit::SetInitialView(Box::new(v))],
                })
            }
            a11y::Rule::TabOrder => Ok(Edit::SetTabOrder { pages: (0..self.info.pages.len()).collect(), order: TabOrder::Structure }),
            other => Err(format!("\"{}\" has no automatic fix", other.name())),
        }
    }

    pub fn initial_view(&self) -> InitialView {
        self.editor.as_ref().map(|e| pdfcraft_organize::initial_view(&e.cos)).unwrap_or_default()
    }

    /// Signed: at least one signature field holds a signature.
    pub fn is_signed(&self) -> bool {
        self.signatures.iter().any(|s| s.signed)
    }

    /// Whether comments are hidden (Comments ▸ Hide all comments).
    pub fn comments_hidden(&self) -> bool {
        self.config.hide_comments
    }

    /// Whether `Edit::DeleteAnnotation` would delete the annotation at `(page, index)`: the
    /// engine's own check (it, and every reply that would go with it, unlocked), for a Delete
    /// command to ask before it is offered.
    pub fn annotation_deletable(&self, page: usize, index: usize) -> bool {
        self.editor.as_ref().is_some_and(|e| pdfcraft_annot::deletable(&e.cos, page, index).is_ok())
    }

    /// Android adaptation (#1271): the annotation places on `page` that go when
    /// `Edit::DeleteAnnotation` deletes `index` (it, its replies and pop-ups); `None` when it would
    /// be refused.
    pub fn annotations_deleted_with(&self, page: usize, index: usize) -> Option<Vec<usize>> {
        self.editor.as_ref().and_then(|e| pdfcraft_annot::deleted_places(&e.cos, page, index).ok())
    }

    /// Android adaptation (#1346): the object number of each page, in order. A page keeps its own
    /// through moves, Undo and Redo, so what an app keeps for a page can follow it. Empty while the
    /// document is read only for display.
    pub fn page_objects(&self) -> Vec<u32> {
        self.editor.as_ref().and_then(|e| pdfcraft_organize::pages(&e.cos).ok()).map(|p| p.iter().map(|r| r.obj.num).collect()).unwrap_or_default()
    }

    /// Android adaptation (#1399): the ruled lines page `page` (0-based) draws, each as its box
    /// `[left, top, right, bottom]` in the page's view, in points with y down. Empty while the
    /// document is read only for display, and for a page whose content can't be read whole.
    pub fn page_rules(&self, page: usize) -> Vec<[f32; 4]> {
        let (Some(editor), Some(info)) = (self.editor.as_ref(), self.info.pages.get(page)) else { return Vec::new() };
        let view = |r: [f64; 4]| {
            let (a, b) = (info.user_to_view(r[0] as f32, r[1] as f32), info.user_to_view(r[2] as f32, r[3] as f32));
            [a[0].min(b[0]), a[1].min(b[1]), a[0].max(b[0]), a[1].max(b[1])]
        };
        pdfcraft_edit::page_rules(&editor.cos, page).unwrap_or_default().into_iter().map(view).collect()
    }

    pub fn can_undo(&self) -> Option<&str> {
        self.undo_label().map(Label::as_str)
    }

    /// What Redo would redo, in English, when there is something to redo.
    pub fn can_redo(&self) -> Option<&str> {
        self.redo_label().map(Label::as_str)
    }

    /// How many steps Undo can take back: a step still at this depth is still the last one.
    pub fn undo_depth(&self) -> usize {
        self.editor.as_ref().map_or(0, |e| e.undo.len())
    }

    /// What Undo would undo, in parts, for an interface that says it in another language.
    pub fn undo_label(&self) -> Option<&Label> {
        self.editor.as_ref().and_then(|e| e.undo.last()).map(|(l, ..)| l)
    }

    /// What Redo would redo, in parts.
    pub fn redo_label(&self) -> Option<&Label> {
        self.editor.as_ref().and_then(|e| e.redo.last()).map(|(l, ..)| l)
    }

    pub fn preparing(&self) -> bool {
        self.reading.is_some()
    }

    /// A reading-stage page is shown only when the stored artwork needs no synthesized overlays.
    pub fn reading_page_ready(&self, page: usize) -> bool {
        self.reading.as_ref().is_none_or(|r| r.page_ready(page))
    }

    pub fn cancel_preparation(&self) {
        if let Some(r) = &self.reading {
            r.cancelled.store(true, std::sync::atomic::Ordering::Release);
        }
    }

    pub fn editable(&self) -> bool {
        self.editor.is_some()
    }

    /// What the opening password allows; `None` when the document is not encrypted.
    pub fn permissions(&self) -> Option<pdfcraft_cos::Permissions> {
        self.editor.as_ref().and_then(|e| e.cos.permissions())
    }

    /// The renderer opened an encrypted file that the editing parser did not, so its permission
    /// bits are unknown. Unknown is not unrestricted: printing and copying are refused.
    fn permissions_unknown(&self) -> bool {
        self.editor.is_none() && self.info.encrypted
    }

    /// Printing is allowed (Table 22, bit 3).
    pub fn allows_printing(&self) -> bool {
        !self.preparing() && !self.permissions_unknown() && self.permissions().is_none_or(|p| p.print())
    }

    /// Copying or otherwise extracting text and images is allowed (Table 22, bit 5): copying
    /// selected text, snapshots, Save Image As, exporting. Assistive technology may read the
    /// content regardless (§7.6.4.2), so reading aloud and accessibility tools don't ask.
    pub fn allows_copying(&self) -> bool {
        !self.preparing() && !self.permissions_unknown() && self.permissions().is_none_or(|p| p.copy())
    }

    /// [`Self::allows_copying`], as the error to report when it isn't.
    pub fn check_copying(&self) -> Result<(), EditError> {
        if self.allows_copying() { Ok(()) } else { Err(EditError::NotPermitted("copying text and images")) }
    }

    /// Page changes (insert, delete, rotate, move) are allowed.
    pub fn allows_assembly(&self) -> bool {
        self.editable() && self.permissions().is_none_or(|p| p.assemble())
    }

    /// Pages may be taken out into new files (Extract, Split): the page changes above and copying,
    /// since the new files don't keep the document's protection (#5081).
    pub fn allows_page_extraction(&self) -> bool {
        self.editable() && self.permissions().is_none_or(|p| p.extract_pages())
    }

    /// Redaction marks waiting to be applied.
    pub fn redaction_marks(&self) -> usize {
        self.info.annotations.iter().filter(|a| a.subtype == "Redact").count()
    }

    /// Page marks present (headers and footers, watermarks, backgrounds), for Update/Remove.
    pub fn marks(&self) -> &[MarkKind] {
        &self
            .marker_scan
            .get_or_init(|| {
                self.editor
                    .as_ref()
                    .map(|e| {
                        #[cfg(test)]
                        record_marker_scan();
                        pdfcraft_edit::scan_markers(&e.cos)
                    })
                    .unwrap_or_default()
            })
            .marks
    }

    /// Text and images added with Edit a PDF ▸ Add content (still editable).
    pub fn added(&self) -> &[pdfcraft_edit::Added] {
        &self
            .marker_scan
            .get_or_init(|| {
                self.editor
                    .as_ref()
                    .map(|e| {
                        #[cfg(test)]
                        record_marker_scan();
                        pdfcraft_edit::scan_markers(&e.cos)
                    })
                    .unwrap_or_default()
            })
            .added
    }

    /// Link annotations, for Edit a PDF ▸ Link.
    pub fn links(&self) -> &[pdfcraft_annot::links::LinkItem] {
        self.links.get_or_init(|| {
            self.editor
                .as_ref()
                .map(|e| {
                    #[cfg(test)]
                    record_link_scan();
                    pdfcraft_annot::links::list(&e.cos)
                })
                .unwrap_or_default()
        })
    }

    /// Changes to content and document information are allowed.
    pub fn allows_modification(&self) -> bool {
        self.editable() && self.permissions().is_none_or(|p| p.modify())
    }

    /// How widget `widget` of text field `name` lays its value out, for asking whether a typed
    /// value fits it ([`form_appearance::TextBox::fits`]): a field that doesn't scroll takes no
    /// more than fits. `None` without such a field or widget, or when the document can't be
    /// edited.
    pub fn field_text_box(&self, name: &str, widget: usize) -> Option<form_appearance::TextBox> {
        let cos = &self.editor.as_ref()?.cos;
        let f = self.form.iter().find(|f| f.name == name)?;
        let w = f.widgets.get(widget)?;
        Some(form_appearance::text_box(cos, f, w))
    }

    /// Filling in form fields is allowed (Table 22, bits 6 and 9).
    pub fn allows_form_filling(&self) -> bool {
        self.editable() && self.permissions().is_none_or(|p| p.fill_forms())
    }

    /// Adding and changing comments is allowed (Table 22, bit 6).
    pub fn allows_annotation(&self) -> bool {
        self.editable() && self.permissions().is_none_or(|p| p.annotate())
    }

    /// The document's security may be changed (Protect, Remove security): it is editable and,
    /// if encrypted, was opened with the owner password.
    pub fn allows_security_change(&self) -> bool {
        self.editable() && self.permissions().is_none_or(|p| unrestricted(&p))
    }

    /// A password restricts the document and it wasn't opened with the owner password: entering
    /// that password ([`Session::unlock`](crate::Session::unlock)) lifts the restrictions.
    pub fn can_unlock(&self) -> bool {
        self.editable() && self.permissions().is_some_and(|p| !unrestricted(&p))
    }

    /// A summary of the document's security for Document Properties ▸ Security, including
    /// protection applied in this session (written by the next save).
    pub fn security_summary(&self) -> Option<SecuritySummary> {
        let editor = self.editor.as_ref()?;
        let h = editor.cos.output_handler()?;
        let d = h.dict();
        let stream = d.crypt_filters.iter().find(|(name, _)| *name == d.stm_f).map(|(_, m)| *m);
        let method = match (d.v, stream) {
            (1..=3, _) if d.length_bits <= 40 => "RC4, 40-bit",
            (1..=3, _) | (_, Some(pdfcraft_cos::CryptMethod::Rc4)) => "RC4, 128-bit",
            (_, Some(pdfcraft_cos::CryptMethod::Aes128)) => "AES, 128-bit",
            (_, Some(pdfcraft_cos::CryptMethod::Aes256)) => "AES, 256-bit",
            _ => "Attachments only",
        };
        let pending = editor.cos.encryption_changed();
        let permissions = if pending { pdfcraft_cos::Permissions { owner: false, ..h.permissions() } } else { h.permissions() };
        Some(SecuritySummary { method: method.into(), owner: h.auth() == pdfcraft_cos::Auth::Owner && !pending, permissions, pending })
    }

    /// Snapshot only requested pages' comments, or the entire list for an explicit panel.
    /// Form fields share their immutable allocation; consumers filter widgets before conversion.
    pub fn overlay_snapshot(&self, pages: Option<&[usize]>) -> Option<OverlaySnapshot> {
        if self.preparing() {
            return None;
        }
        Some(OverlaySnapshot {
            generation: self.generation,
            pages: self.info.pages.clone(),
            annotations: self
                .info
                .annotations
                .iter()
                .filter(|a| !matches!(a.subtype.as_str(), "Link" | "Widget" | "Popup") && pages.is_none_or(|pages| pages.contains(&a.page)))
                .cloned()
                .collect(),
            form: self.form.clone(),
            cos: self.editor.as_ref().map(|e| e.cos.clone()),
        })
    }

    /// Comment properties of the comment at `(page, index)` (Comment Properties dialog).
    pub fn comment_props(&self, page: usize, index: usize) -> Option<pdfcraft_annot::Props> {
        self.editor.as_ref().and_then(|e| pdfcraft_annot::props(&e.cos, page, index))
    }

    /// Android adaptation (#655): the strokes of the drawings at `indices` on page `page` as the
    /// Draw eraser measures them ([`pdfcraft_annot::ink_reach`]); empty while editing is not ready.
    pub fn ink_reach(&self, page: usize, indices: &[usize]) -> Vec<Option<Vec<pdfcraft_annot::InkStrokeReach>>> {
        self.editor.as_ref().map(|e| pdfcraft_annot::ink_reach(&e.cos, page, indices)).unwrap_or_default()
    }

    /// Android adaptation (#1418): where the widgets of form field `name` stand in page `page`'s
    /// `/Annots`, so the page can be drawn without them while the field is filled in. Empty while
    /// editing is not ready.
    pub fn field_places(&self, name: &str, page: usize) -> Vec<usize> {
        let (Some(e), Some(f)) = (self.editor.as_ref(), self.form.iter().find(|f| f.name == name)) else { return Vec::new() };
        let Some(obj) = pdfcraft_annot::page_refs(&e.cos).ok().and_then(|pages| pages.get(page).copied()) else { return Vec::new() };
        let page = e.cos.get(obj);
        let Some(annots) = page.as_dict().and_then(|d| d.get(b"Annots")).map(|a| e.cos.resolve(a)) else { return Vec::new() };
        let is_widget = |o: &pdfcraft_cos::Object| matches!(o, pdfcraft_cos::Object::Ref(r) if f.widgets.iter().any(|w| w.obj == *r));
        annots.as_array().map(|list| list.iter().enumerate().filter(|(_, o)| is_widget(o)).map(|(i, _)| i).collect()).unwrap_or_default()
    }

    /// A form field's Appearance-tab look (borders, colours, font).
    pub fn field_look(&self, name: &str) -> Option<pdfcraft_forms::Look> {
        let e = self.editor.as_ref()?;
        let f = self.form.iter().find(|f| f.name == name)?;
        Some(pdfcraft_forms::look(&e.cos, f))
    }

    /// A check box's or radio button's mark (Field Properties ▸ Options), `None` for other fields.
    pub fn field_check_style(&self, name: &str) -> Option<CheckStyle> {
        let e = self.editor.as_ref()?;
        let f = self.form.iter().find(|f| f.name == name)?;
        matches!(f.kind, FormFieldKind::CheckBox | FormFieldKind::Radio).then(|| pdfcraft_forms::check_style(&e.cos, f))
    }

    /// Whether text field `name`'s value is cut off by its box at the field's font size (#4018):
    /// the page (0-based) of the first widget that cuts it, and how.
    pub fn field_overflow(&self, name: &str) -> Option<(Option<usize>, pdfcraft_forms::appearance::Overflow)> {
        let e = self.editor.as_ref()?;
        let f = self.form.iter().find(|f| f.name == name)?;
        f.widgets.iter().find_map(|w| pdfcraft_forms::appearance::value_overflow(&e.cos, f, w).map(|o| (w.page, o)))
    }

    /// Remove Hidden Information: what each category would remove.
    pub fn hidden_info(&self) -> Vec<(Hidden, usize)> {
        self.editor.as_ref().map(|e| pdfcraft_redact::sanitize::scan(&e.cos)).unwrap_or_default()
    }

    /// [`Self::hidden_info`] for the categories in `which` alone, without the reading the others
    /// need (see [`pdfcraft_redact::sanitize::scan_only`]).
    pub fn hidden_info_of(&self, which: &[Hidden]) -> Vec<(Hidden, usize)> {
        self.editor.as_ref().map(|e| pdfcraft_redact::sanitize::scan_only(&e.cos, which)).unwrap_or_default()
    }

    /// Verification: faux redactions (opaque covers over extractable text) and redaction
    /// marks that were never applied. Fails closed: any read error is returned, never an
    /// empty list.
    pub fn audit_redactions(&self) -> Result<Vec<pdfcraft_audit::AuditFinding>, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_audit::audit_redactions(&editor.cos).map_err(|e| e.to_string())
    }

    /// Every page's media, crop, bleed, trim and art boxes (user space), for Set Page Boxes.
    pub fn page_boxes(&self) -> Vec<[[f64; 4]; 5]> {
        self.editor.as_ref().and_then(|e| pdfcraft_organize::page_boxes(&e.cos).ok()).unwrap_or_default()
    }

    /// Every page's note margin (left, bottom, right, top in user space; zeros where none).
    pub fn page_margins(&self) -> Vec<[f64; 4]> {
        self.editor.as_ref().and_then(|e| pdfcraft_organize::page_margins(&e.cos).ok()).unwrap_or_default()
    }

    /// Every page's `/UserUnit`: points per user-space unit, read as Acrobat reads it (1 when absent or invalid).
    pub fn page_user_units(&self) -> Vec<f64> {
        self.editor.as_ref().map(|e| pdfcraft_model::pages(&e.cos).iter().map(|p| p.user_unit(&e.cos)).collect()).unwrap_or_default()
    }

    /// Page `page`'s `/UserUnit` (see [`Self::page_user_units`]); 1 when there is no such page.
    pub fn page_user_unit(&self, page: usize) -> f64 {
        let Some(e) = self.editor.as_ref() else { return 1.0 };
        pdfcraft_model::page_at(&e.cos, page).map_or(1.0, |p| p.user_unit(&e.cos))
    }

    /// Current value of a document-information entry (Title, Author, …).
    pub fn info_value(&self, key: &str) -> Option<String> {
        self.editor.as_ref().and_then(|e| pdfcraft_organize::info(&e.cos, key))
    }

    /// Whether the document information has an entry `key`, of any type, listed or not.
    pub fn has_info(&self, key: &str) -> bool {
        self.editor.as_ref().is_some_and(|e| pdfcraft_organize::has_info(&e.cos, key))
    }

    /// The custom document properties as they are now (name, text), Document Properties ▸ Custom.
    pub fn custom_info(&self) -> Vec<(String, String)> {
        self.editor.as_ref().map(|e| pdfcraft_organize::custom_info(&e.cos)).unwrap_or_default()
    }

    /// A bounded, read-only copy of the catalog's XMP metadata packet, when present.
    /// Keep the UI from decoding or allocating arbitrarily large untrusted streams.
    pub fn xmp_metadata(&self) -> Option<String> {
        let editor = self.editor.as_ref()?;
        let root = editor.cos.root()?;
        let catalog = editor.cos.get(root);
        let metadata = catalog.as_dict()?.get(b"Metadata")?;
        let object = editor.cos.resolve(metadata);
        let pdfcraft_cos::Object::Stream(stream) = &*object else { return None };
        let bytes = stream.decoded_within(256 << 10).ok()?;
        Some(String::from_utf8_lossy(&bytes).into_owned())
    }

    /// The page templates as they are now: the hidden ones, then the named visible pages (#1429).
    pub fn templates(&self) -> Vec<pdfcraft_organize::Template> {
        self.editor.as_ref().map(|e| pdfcraft_organize::templates(&e.cos)).unwrap_or_default()
    }

    /// The name shown on the tab and window: the document title when the document asks for it
    /// (Initial View ▸ Show: Document Title) and has a real one, else the file name.
    pub fn display_name(&self) -> String {
        self.editor
            .as_ref()
            .filter(|e| pdfcraft_organize::displays_doc_title(&e.cos))
            .and_then(|e| pdfcraft_organize::info(&e.cos, "Title"))
            .map(|t| t.trim().to_owned())
            .filter(|t| !t.is_empty() && !is_placeholder_title(t))
            .unwrap_or_else(|| self.name.clone())
    }

    /// Where each saved revision of the file ends (oldest first; `bytes[..end]` is that
    /// revision). Unsaved edits aren't a revision yet.
    pub fn revision_ends(&self) -> Vec<usize> {
        self.editor.as_ref().map(|e| e.cos.revision_ends()).unwrap_or_default()
    }

    /// The file as last opened or saved, without unsaved edits: what an incremental save appends
    /// to. This stays that file when undo has restored an older snapshot.
    pub fn saved_bytes(&self) -> pdfcraft_cos::PdfBytes {
        self.editor.as_ref().map_or_else(|| self.bytes.clone(), |e| e.saved.clone())
    }

    /// Notes about damage repaired while opening (Document Properties ▸ Advanced, notices).
    pub fn repair_log(&self) -> Vec<String> {
        self.editor.as_ref().map(|e| e.cos.repair_log().to_vec()).unwrap_or_default()
    }

    /// Objects of the file that could not be read and read as null, one line each (see
    /// [`pdfcraft_cos::Document::unreadable_objects`]): only those read so far.
    pub fn unreadable_objects(&self) -> Vec<String> {
        self.editor.as_ref().map(|e| e.cos.unreadable_objects()).unwrap_or_default()
    }
}

/// A title that names no document: what a web browser writes when it saves a blank page or a
/// pop-up as PDF (`about:blank`), another browser-internal address, or a bare "Untitled". Such a
/// title says less than the file name, so the file name is shown instead. An address is one
/// word: "About: our company" is a real title.
pub(crate) fn is_placeholder_title(title: &str) -> bool {
    let t = title.trim().to_lowercase();
    let address = !t.contains(char::is_whitespace) && ["about:", "blob:", "data:"].iter().any(|p| t.starts_with(p));
    address || t == "untitled"
}

/// What is displayed: the working file plus, in memory only and never saved, the appearances
/// PdfCraft draws for comments that have none ([`pdfcraft_annot::with_missing_appearances`]) and
/// for form fields the file leaves to the viewer (#3470), and the signature states drawn into
/// named-layer signature appearances ([`pdfcraft_sign::show_status_layers`]). The working file is
/// unchanged, and so is everything that reads it (saving, signatures, …). Image and text exports
/// and Print as Image read these bytes, so they show the page as displayed; validation badges
/// belong to the viewer and never enter them.
///
/// `signatures` is input and output: each one whose state gets drawn comes back marked
/// (`verdict_shown`). A mark describes the bytes returned, so every mark is cleared first and a
/// copy that cannot be written takes its marks with it.
pub(crate) fn display_bytes(
    editor: Option<&mut Editor>,
    bytes: &pdfcraft_cos::PdfBytes,
    signatures: &mut [SignatureInfo],
    captions: &StatusCaptions,
) -> pdfcraft_cos::PdfBytes {
    display_bytes_collect_fields(editor, bytes, signatures, captions, None, &pdfcraft_render::OpenTrace::default())
}

/// Capture the field discovery already needed for display when it reads the original COS.
/// A comment overlay keeps its own fresh discovery, without retaining a second field list.
pub(crate) fn display_bytes_collect_fields(
    editor: Option<&mut Editor>,
    bytes: &pdfcraft_cos::PdfBytes,
    signatures: &mut [SignatureInfo],
    captions: &StatusCaptions,
    mut fields_out: Option<&mut Option<pdfcraft_forms::Fields>>,
    trace: &pdfcraft_render::OpenTrace,
) -> pdfcraft_cos::PdfBytes {
    if let Some(out) = fields_out.as_deref_mut() {
        *out = None;
    }
    for sig in signatures.iter_mut() {
        sig.verdict_shown = false;
    }
    let Some(e) = editor else { return bytes.clone() };
    let comments = pdfcraft_annot::with_missing_appearances_cached(&e.cos, &mut e.appearances);
    let fields = match fields_out.filter(|_| comments.is_none()) {
        Some(out) => {
            let found = trace.measure("native_display_form_discovery", || pdfcraft_forms::fields_with_adopted(&e.cos));
            let display = pdfcraft_forms::with_field_appearances_from_fields_cached(&e.cos, &mut e.field_appearances, &found.items);
            *out = Some(found);
            display
        }
        None => pdfcraft_forms::with_field_appearances_cached(comments.as_ref().unwrap_or(&e.cos), &mut e.field_appearances),
    };
    finish_display(e, bytes, signatures, captions, fields.or(comments))
}

/// Android adaptation (#212): the display copy from the comment appearances and the field list
/// that opening computed side by side with signature discovery
/// ([`with_missing_appearances_cached`](pdfcraft_annot::with_missing_appearances_cached) and
/// [`fields_with_adopted`](pdfcraft_forms::fields_with_adopted) on `cos`). The bytes and marks are
/// those of [`display_bytes_collect_fields`] on an editor over the same, unchanged `cos`. It needs
/// no editor, so opening draws it beside the renderer's inspection (#284). Returns the bytes and,
/// when the copy could not be written, the repair line the editor must log.
pub(crate) fn display_parts_from_open(
    cos: &pdfcraft_cos::Document,
    field_appearances: &mut pdfcraft_forms::FieldAppearanceCache,
    bytes: &pdfcraft_cos::PdfBytes,
    signatures: &mut [SignatureInfo],
    captions: &StatusCaptions,
    comments: Option<pdfcraft_cos::Document>,
    found: &pdfcraft_forms::Fields,
) -> (pdfcraft_cos::PdfBytes, Option<String>) {
    for sig in signatures.iter_mut() {
        sig.verdict_shown = false;
    }
    let fields = match &comments {
        None => pdfcraft_forms::with_field_appearances_from_fields_cached(cos, field_appearances, &found.items),
        Some(copy) => pdfcraft_forms::with_field_appearances_cached(copy, field_appearances),
    };
    finish_display_parts(cos, bytes, signatures, captions, fields.or(comments))
}

/// The display copy from `copy` (comments and fields drawn), or from the signature marks alone.
fn finish_display(
    e: &mut Editor,
    bytes: &pdfcraft_cos::PdfBytes,
    signatures: &mut [SignatureInfo],
    captions: &StatusCaptions,
    copy: Option<pdfcraft_cos::Document>,
) -> pdfcraft_cos::PdfBytes {
    let (display, lost) = finish_display_parts(&e.cos, bytes, signatures, captions, copy);
    note_lost_display(e, lost);
    display
}

fn finish_display_parts(
    cos: &pdfcraft_cos::Document,
    bytes: &pdfcraft_cos::PdfBytes,
    signatures: &mut [SignatureInfo],
    captions: &StatusCaptions,
    copy: Option<pdfcraft_cos::Document>,
) -> (pdfcraft_cos::PdfBytes, Option<String>) {
    if let Some(mut display) = copy {
        // Written whether or not a signature changed: the copy exists for the comments and fields.
        let _ = pdfcraft_sign::show_status_layers(&mut display, signatures, captions);
        return write_display_parts(bytes, &display, signatures);
    }
    // No comment or field needed an appearance, so there is no copy yet: build one only when a
    // signature's state would change it.
    if !pdfcraft_sign::has_status_layers(cos, signatures) {
        return (bytes.clone(), None);
    }
    let mut display = cos.clone();
    if !pdfcraft_sign::show_status_layers(&mut display, signatures, captions) {
        return (bytes.clone(), None);
    }
    write_display_parts(bytes, &display, signatures)
}

/// Write the display copy, or keep the working file when it cannot be written. The page then
/// shows the file's own artwork, so the marks are cleared. Losing the copy is a repair, so it is
/// logged, once however many refreshes lose it again.
#[cfg(test)]
pub(crate) fn write_display_copy(
    e: &mut Editor,
    bytes: &pdfcraft_cos::PdfBytes,
    display: &pdfcraft_cos::Document,
    signatures: &mut [SignatureInfo],
) -> pdfcraft_cos::PdfBytes {
    let (written, lost) = write_display_parts(bytes, display, signatures);
    note_lost_display(e, lost);
    written
}

fn write_display_parts(
    bytes: &pdfcraft_cos::PdfBytes,
    display: &pdfcraft_cos::Document,
    signatures: &mut [SignatureInfo],
) -> (pdfcraft_cos::PdfBytes, Option<String>) {
    // Shared, not copied (#234): a mapped working copy is extended by the display revision.
    match write_incremental_shared(display, &SaveOptions::default()) {
        Ok(written) => (written, None),
        Err(err) => {
            for sig in signatures.iter_mut() {
                sig.verdict_shown = false;
            }
            (bytes.clone(), Some(format!("the display copy could not be written, so pages show the file as stored ({err})")))
        }
    }
}

/// Log a lost display copy as a repair, once however many refreshes lose it again.
pub(crate) fn note_lost_display(e: &mut Editor, lost: Option<String>) {
    if let Some(line) = lost
        && !e.cos.repair_log().contains(&line)
    {
        e.cos.note_repair(line);
    }
}

/// `doc` as the reader shows it: comments without an appearance stream drawn
/// (`pdfcraft_annot::with_missing_appearances`) and form fields drawn from their values where the
/// file leaves that to the viewer. `None` when `doc` needs neither. The vector print draws from
/// this copy too, so what prints is what the page shows (#371, #3475 draw them for display only).
pub(crate) fn as_displayed(doc: &pdfcraft_cos::Document) -> Option<pdfcraft_cos::Document> {
    with_field_appearances(pdfcraft_annot::with_missing_appearances(doc), doc)
}

/// Carry the marks across a revalidation that leaves the display copy alone, when it may: only
/// when every verdict is the one the copy was drawn with. Returns whether it did; otherwise the
/// copy has to be drawn again.
pub(crate) fn carry_verdict_marks(previous: &[SignatureInfo], next: &mut [SignatureInfo]) -> bool {
    let unchanged = previous.len() == next.len()
        && previous.iter().zip(next.iter()).all(|(p, n)| p.field == n.field && p.revision == n.revision && p.status == n.status);
    if unchanged {
        for (p, n) in previous.iter().zip(next.iter_mut()) {
            n.verdict_shown = p.verdict_shown;
        }
    }
    unchanged
}

/// `comments` (the display copy with comment appearances, if it needed any; else the document
/// itself) with its form fields drawn from their values where the file leaves that to the viewer.
fn with_field_appearances(comments: Option<pdfcraft_cos::Document>, doc: &pdfcraft_cos::Document) -> Option<pdfcraft_cos::Document> {
    pdfcraft_forms::with_field_appearances(comments.as_ref().unwrap_or(doc)).or(comments)
}

/// The reader shows the same pages in `a` and `b`: count, displayed size and rotation.
pub(crate) fn same_pages(a: &[pdfcraft_render::PageInfo], b: &[pdfcraft_render::PageInfo]) -> bool {
    a.len() == b.len()
        && a.iter().zip(b).all(|(x, y)| (x.width - y.width).abs() < 0.01 && (x.height - y.height).abs() < 0.01 && x.rotation == y.rotation)
}

/// Each document-information field of `info` with its value in `cos` (`/Info`, else XMP), read
/// the way the full inspection reads them: NULs and spaces trimmed, empty is none.
pub(crate) fn info_fields<'a>(info: &'a mut DocInfo, cos: &pdfcraft_cos::Document) -> [(&'a mut Option<String>, Option<String>); 6] {
    let read = |key| pdfcraft_organize::info(cos, key).map(|v| v.trim_matches('\0').trim().to_string()).filter(|v| !v.is_empty());
    [
        (&mut info.title, read("Title")),
        (&mut info.author, read("Author")),
        (&mut info.subject, read("Subject")),
        (&mut info.keywords, read("Keywords")),
        (&mut info.creator, read("Creator")),
        (&mut info.producer, read("Producer")),
    ]
}

/// The copy PDFCraft displays when opening `bytes` with no trusted certificates and English
/// captions ([`display_bytes`]): appearances drawn, in memory only, for comments that have none
/// and form fields the file leaves to the viewer, and the state of each named-layer signature.
/// Render paths outside the app, such as the CLI, use this so their page images agree with the app
/// and independent viewers. It never changes the source document: a file with nothing to draw, an
/// unparseable file, a write failure or a parser panic gives back the original bytes.
pub fn display_bytes_for(bytes: pdfcraft_cos::PdfBytes, password: Option<&str>) -> pdfcraft_cos::PdfBytes {
    guard(|| {
        let cos = pdfcraft_cos::Document::open_with_password(bytes.clone(), password).ok()?;
        let mut signatures = signatures_of(&cos, &bytes, &TrustStore::default(), &pdfcraft_sign::DigestCache::default());
        let layered = pdfcraft_sign::has_status_layers(&cos, &signatures);
        let (mut display, added) = match as_displayed(&cos) {
            Some(display) => (display, true),
            None if layered => (cos, false),
            None => return None,
        };
        // As in the app, a layer recognised but not drawn after all makes no copy.
        let drawn = layered && pdfcraft_sign::show_status_layers(&mut display, &mut signatures, &StatusCaptions::default());
        if !(added || drawn) {
            return None;
        }
        write_incremental_shared(&display, &SaveOptions::default()).ok()
    })
    .ok()
    .flatten()
    .unwrap_or(bytes)
}

/// The password to give the renderer (`inspect`, `PageRenderer`) for `bytes` opened with
/// `password`. The renderer authenticates only the user password of R2–R4 files, so for their
/// owner password this is the user password that owner authentication recovers; otherwise it is
/// `password` itself. Render paths outside a [`Session`](crate::Session), such as the CLI, use this so the owner
/// password works there as it does in `doc_open`. A file that doesn't open with `password` keeps
/// it, so the renderer reports the same error it always did.
pub fn render_password_for(bytes: pdfcraft_cos::PdfBytes, password: Option<&str>) -> Option<String> {
    let password = password?;
    let recovered =
        guard(|| pdfcraft_cos::Document::open_with_password(bytes, Some(password)).ok().and_then(|d| recovered_render_password(&d))).ok().flatten();
    Some(recovered.unwrap_or_else(|| password.to_owned()))
}

/// The user password owner authentication recovered from an R2–R4 `cos`, as the renderer takes it.
pub(crate) fn recovered_render_password(cos: &pdfcraft_cos::Document) -> Option<String> {
    cos.security().and_then(|s| s.recovered_user_password()).map(|user| renderer_password(&user))
}

/// Fails when the renderer still draws text under an applied redaction mark.
///
/// Redaction decides what lies under a mark from the positions its own interpreter computes, and
/// its verify pass reuses them. Where they differ from the renderer's (a standard font without
/// /Widths, whose advances the interpreter approximates; a CMap
/// that it reads differently), a mark drawn over the text as displayed lies over glyphs the
/// interpreter believes are elsewhere: they stay in the file and nothing notices. The renderer is
/// what the user saw when placing the marks, so it is asked. `after` is written as a save would
/// write it, without the marks' own `overlays` (the box and its label are drawn on purpose), its
/// text is extracted, and a glyph still mostly inside a mark fails the edit: the caller keeps
/// the document as it was.
pub(crate) fn shown_under_redactions(
    after: &pdfcraft_cos::Document,
    marks: &[(pdfcraft_cos::ObjRef, pdfcraft_redact::Mark)],
    overlays: &[pdfcraft_cos::ObjRef],
    password: Option<&str>,
) -> Result<(), EditError> {
    use pdfcraft_cos::Object;
    use pdfcraft_redact::RedactError;
    let mut shown = after.clone();
    let model = pdfcraft_model::pages(&shown);
    // A batch can move pages after the marks were collected: a mark is found by the page object it
    // was placed on, not by the index that page had when it was drawn. A page the batch deleted
    // takes its marks with it, so they are not checked against whatever page now holds the index.
    // One index, built once: each mark is resolved against it instead of scanning every page,
    // and the marks are grouped by resolved page in the same pass.
    let mut index: std::collections::HashMap<pdfcraft_cos::ObjRef, usize> = std::collections::HashMap::new();
    for (i, p) in model.iter().enumerate() {
        index.entry(p.obj).or_insert(i);
    }
    let mut marked: Vec<usize> = Vec::new();
    let mut rects_of: std::collections::HashMap<usize, Vec<[f64; 4]>> = std::collections::HashMap::new();
    for (obj, m) in marks {
        let Some(&pi) = index.get(obj) else { continue };
        if !rects_of.contains_key(&pi) {
            marked.push(pi);
        }
        rects_of.entry(pi).or_default().extend(m.rects.iter().map(|r| [r[0].min(r[2]), r[1].min(r[3]), r[0].max(r[2]), r[1].max(r[3])]));
    }
    marked.sort_unstable();
    if marked.is_empty() {
        return Ok(());
    }
    for &pi in &marked {
        let Some(page) = model.get(pi) else { continue };
        let Some(Object::Array(list)) = page.dict.get(b"Contents").map(|c| (*shown.resolve(c)).clone()) else { continue };
        let kept: Vec<Object> = list.into_iter().filter(|o| !o.as_ref().is_some_and(|r| overlays.contains(&r))).collect();
        shown.update_dict(page.obj, |d| d.set(b"Contents".to_vec(), Object::Array(kept))).map_err(|e| EditError::Write(e.to_string()))?;
    }
    let bytes = Arc::new(write_incremental(&shown, &SaveOptions::default()).map_err(|e| EditError::Write(e.to_string()))?);
    // Page geometry comes from the document as it is now written: a page moved earlier in the batch
    // brings its own size and rotation with it.
    let pages = pdfcraft_render::inspect(bytes.clone(), password).map_err(|e| EditError::Write(e.to_string()))?.pages;
    // The model counts one entry per `/Kids` entry; the renderer one per page it draws. If they
    // disagree, a mark's index could land on another page's text, and the check cannot confirm
    // the redaction.
    if pages.len() != model.len() {
        return Err(RedactError::AmbiguousPages.into());
    }
    let config = RenderConfig { password: password.map(Arc::from), ..Default::default() };
    let mut renderer = pdfcraft_render::PageRenderer::new(bytes, config);
    let mut residue = 0;
    for &pi in &marked {
        let request = pdfcraft_render::RenderRequest { page: pi, kind: pdfcraft_render::RequestKind::Text, scale: 1.0, ..Default::default() };
        // A page that cannot be read back cannot be confirmed clean.
        let (Some(info), Some(text)) = (pages.get(pi), renderer.render(request).text) else { return Err(RedactError::Unreadable(pi + 1).into()) };
        let rects = rects_of.get(&pi).cloned().unwrap_or_default();
        for glyph in text.glyphs.iter().filter(|g| !g.text.trim().is_empty()) {
            let [x0, y0, x1, y1] = info.view_rect_to_user(glyph.rect).map(f64::from);
            let area = (x1 - x0) * (y1 - y0);
            if area.is_nan() || area <= 0.0 {
                continue;
            }
            // Redaction itself takes any glyph a fifth under a mark; one that is half under it
            // and still drawn was not where redaction thought it was.
            let under = |r: &[f64; 4]| (x1.min(r[2]) - x0.max(r[0])).max(0.0) * (y1.min(r[3]) - y0.max(r[1])).max(0.0) >= 0.5 * area;
            if rects.iter().any(under) {
                residue += 1;
            }
        }
    }
    if residue > 0 {
        return Err(RedactError::Residue(residue).into());
    }
    Ok(())
}
