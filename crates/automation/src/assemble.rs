use super::error::{Result, ToolError, failed};
use super::json::{Args, one_based, summary};
use super::paths::{child, read_input, read_input_bytes, unused, write_atomic};
use super::{Arc, Automation, CombineSource, Edit, Path, PathBuf, Value, json};

impl Automation {
    pub(crate) fn doc_create(&mut self, a: &Args) -> Result<Value> {
        let (name, bytes) = match a.str("from")? {
            "blank" => {
                let n = a.opt_int("pages")?.unwrap_or(1).clamp(1, 10_000) as usize;
                let (w, h) = (a.opt_num("width")?.unwrap_or(612.0), a.opt_num("height")?.unwrap_or(792.0));
                ("Untitled.pdf".to_string(), self.session.create_blank(w, h, n).map_err(failed)?)
            }
            "images" => {
                let resolution = a.opt_num("dpi")?.map_or(pdfcraft_engine::ImageResolution::Embedded, pdfcraft_engine::ImageResolution::Dpi);
                let mut images = Vec::new();
                for p in a.strs("paths")? {
                    let path = self.resolve(p, false)?;
                    let bytes = read_input(&path)?;
                    images.push((path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default(), bytes));
                }
                let name = if images.len() == 1 {
                    format!("{}.pdf", images[0].0.rsplit_once('.').map_or(images[0].0.as_str(), |(s, _)| s))
                } else {
                    "Images.pdf".into()
                };
                (name, self.session.create_from_images_with_resolution(&images, resolution).map_err(failed)?)
            }
            "text" => {
                let (title, text) = match (a.opt_str("text")?, a.opt_str("path")?) {
                    (Some(t), _) => ("Text".to_string(), t.to_string()),
                    (None, Some(p)) => {
                        let path = self.resolve(p, false)?;
                        let t = read_input(&path)?;
                        (path.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default(), pdfcraft_engine::decode_text(&t))
                    }
                    (None, None) => return Err(ToolError::InvalidArgs("text needs `text` or `path`".into())),
                };
                // The page font is Helvetica/WinAnsi, or the bundled Inter face for Latin, Greek and
                // Cyrillic letters WinAnsi lacks: text neither can draw is refused (with its line)
                // by `pdfcraft_create::from_text`, as for every other caller.
                let bytes = self.session.create_from_text(&title, &text).map_err(|e| match e {
                    pdfcraft_engine::EditError::Create(pdfcraft_engine::CreateError::Invalid(m)) => ToolError::InvalidArgs(m),
                    e => failed(e),
                })?;
                (format!("{title}.pdf"), bytes)
            }
            other => return Err(ToolError::InvalidArgs(format!("unknown source {other:?}"))),
        };
        let name = a.opt_str("name")?.map(str::to_owned).unwrap_or(name);
        let id = self.session.open_new(name, bytes).map_err(failed)?;
        Ok(summary(self.session.get(id).ok_or_else(|| failed("the document vanished"))?))
    }

    pub(crate) fn page_transition_set(&mut self, a: &Args) -> Result<Value> {
        use pdfcraft_engine::{Transition, TransitionSpec};
        let n = self.doc(a)?.info.pages.len();
        let pages = match a.opt_ints("pages")? {
            Some(_) => self.pages(a, "pages")?,
            None => (0..n).collect(),
        };
        let transition = match a.opt_str("style")? {
            None | Some("none") => None,
            Some(style) => {
                let mut t = Transition::new(style);
                if let Some(d) = a.opt_num("duration")? {
                    t.duration = d as f32;
                }
                if let Some(dm) = a.opt_str("dimension")? {
                    t.horizontal = match dm {
                        "horizontal" => true,
                        "vertical" => false,
                        other => return Err(ToolError::InvalidArgs(format!("dimension must be horizontal or vertical, not {other:?}"))),
                    };
                }
                if let Some(m) = a.opt_str("motion")? {
                    t.inward = match m {
                        "inward" => true,
                        "outward" => false,
                        other => return Err(ToolError::InvalidArgs(format!("motion must be inward or outward, not {other:?}"))),
                    };
                }
                match a.get("direction") {
                    None => {}
                    Some(Value::String(s)) if s == "none" => t.direction = None,
                    Some(v) => {
                        t.direction = Some(
                            v.as_u64()
                                .and_then(|d| u16::try_from(d).ok())
                                .ok_or_else(|| ToolError::InvalidArgs("direction must be 0, 90, 180, 270, 315 or \"none\"".into()))?,
                        );
                    }
                }
                if let Some(s) = a.opt_num("scale")? {
                    t.scale = s as f32;
                }
                if let Some(b) = a.opt_bool("opaque")? {
                    t.opaque = b;
                }
                Some(t)
            }
        };
        let display = a.opt_num("display")?.map(|s| s as f32);
        self.apply(a, Edit::SetTransition { pages, spec: TransitionSpec { transition, display } })
    }

    pub(crate) fn page_set_box(&mut self, a: &Args) -> Result<Value> {
        use pdfcraft_engine::{BoxSpec, PageBox};
        let doc = self.doc(a)?;
        let n = doc.info.pages.len();
        let pages = match a.opt_ints("pages")? {
            Some(_) => self.pages(a, "pages")?,
            None => (0..n).collect(),
        };
        let which = match a.opt_str("box")? {
            None => PageBox::Crop,
            Some(b) => PageBox::from_name(b).ok_or_else(|| ToolError::InvalidArgs(format!("unknown box {b:?}")))?,
        };
        let nums = |key: &str| -> Result<Option<[f64; 4]>> {
            a.get(key)
                .map(|v| {
                    let v: Vec<f64> = v.as_array().map(|x| x.iter().filter_map(Value::as_f64).collect()).unwrap_or_default();
                    <[f64; 4]>::try_from(v).map_err(|_| ToolError::InvalidArgs(format!("{key} must be 4 numbers")))
                })
                .transpose()
        };
        if let Some(f) = nums("fractions")? {
            if a.get("margins").is_some() || a.get("rect").is_some() {
                return Err(ToolError::InvalidArgs("pass margins, rect or fractions, not several".into()));
            }
            if !(f.iter().all(|v| (0.0..=1.0).contains(v)) && f[0] < f[2] && f[1] < f[3]) {
                return Err(ToolError::InvalidArgs("fractions: left, top, right, bottom between 0 and 1, left < right, top < bottom".into()));
            }
            // The same part of every displayed page, whatever each one's size and turn.
            let mut edits: Vec<Edit> = pages
                .iter()
                .map(|&i| {
                    let p = &doc.info.pages[i];
                    let (w, h) = (f64::from(p.width), f64::from(p.height));
                    let (u0, u1) = (p.view_to_user_f64(f[0] * w, f[1] * h), p.view_to_user_f64(f[2] * w, f[3] * h));
                    let rect = [u0[0].min(u1[0]), u0[1].min(u1[1]), u0[0].max(u1[0]), u0[1].max(u1[1])];
                    Edit::SetPageBox { pages: vec![i], which, spec: BoxSpec::Rect(rect) }
                })
                .collect();
            let label = if which == PageBox::Crop { "Crop pages" } else { "Set page boxes" };
            let edit = if edits.len() == 1 { edits.remove(0) } else { Edit::Batch { label: label.into(), edits } };
            let mut out = self.apply(a, edit)?;
            out["page_sizes"] = json!(self.doc(a)?.info.pages.iter().map(|p| [p.width, p.height]).collect::<Vec<_>>());
            return Ok(out);
        }
        let spec = match (nums("margins")?, nums("rect")?) {
            (Some(_), Some(_)) => return Err(ToolError::InvalidArgs("pass margins or rect, not both".into())),
            (Some(m), None) => BoxSpec::Margins(m),
            (None, Some(r)) => {
                // Top-left-origin points on the displayed page → user space (one page at a time).
                if pages.len() != 1 {
                    return Err(ToolError::InvalidArgs("rect applies to a single page; use margins or fractions for several".into()));
                }
                let p = &doc.info.pages[pages[0]];
                let (u0, u1) = (p.view_to_user(r[0] as f32, r[1] as f32), p.view_to_user(r[2] as f32, r[3] as f32));
                BoxSpec::Rect([u0[0].min(u1[0]) as f64, u0[1].min(u1[1]) as f64, u0[0].max(u1[0]) as f64, u0[1].max(u1[1]) as f64])
            }
            (None, None) => BoxSpec::Remove,
        };
        let mut out = self.apply(a, Edit::SetPageBox { pages, which, spec })?;
        out["page_sizes"] = json!(self.doc(a)?.info.pages.iter().map(|p| [p.width, p.height]).collect::<Vec<_>>());
        Ok(out)
    }

    /// A note margin: add room beside the content on the displayed sides, or take it off again.
    /// Every page changes in one undo step; the original content keeps its coordinates.
    pub(crate) fn page_margin(&mut self, a: &Args) -> Result<Value> {
        use pdfcraft_engine::{BoxSpec, PageBox};
        let doc = self.doc(a)?;
        let n = doc.info.pages.len();
        let pages = match a.opt_ints("pages")? {
            Some(_) => self.pages(a, "pages")?,
            None => (0..n).collect(),
        };
        let add = match a.get("add") {
            None => None,
            Some(v) => {
                let v: Vec<f64> = v.as_array().map(|x| x.iter().filter_map(Value::as_f64).collect()).unwrap_or_default();
                let m = <[f64; 4]>::try_from(v).map_err(|_| ToolError::InvalidArgs("add must be 4 numbers".into()))?;
                if !m.iter().all(|x| x.is_finite() && (0.0..=7200.0).contains(x)) || m.iter().all(|x| *x == 0.0) {
                    return Err(ToolError::InvalidArgs("add: margins between 0 and 7200 points, not all zero".into()));
                }
                Some(m)
            }
        };
        let remove = a.opt_bool("remove")?.unwrap_or(false);
        if add.is_some() && remove {
            return Err(ToolError::InvalidArgs("pass add or remove, not both".into()));
        }
        let margins = doc.page_margins();
        let mut edits = Vec::new();
        for &i in &pages {
            let grow = match add {
                // displayed sides (left, bottom, right, top) to the unrotated page's sides
                Some([l, b, r, t]) => match doc.info.pages[i].rotation {
                    90 => [t, l, b, r],
                    180 => [r, t, l, b],
                    270 => [b, r, t, l],
                    _ => [l, b, r, t],
                },
                None if remove => {
                    let m = margins.get(i).copied().unwrap_or_default();
                    if m.iter().all(|v| *v == 0.0) {
                        continue;
                    }
                    m.map(|v| -v)
                }
                None => continue,
            };
            edits.push(Edit::SetPageBox { pages: vec![i], which: PageBox::Media, spec: BoxSpec::Grow(grow) });
        }
        let mut out = if edits.is_empty() {
            if add.is_some() || remove {
                json!({ "changed": false })
            } else {
                json!({})
            }
        } else {
            let label = if remove { "Remove note margin" } else { "Add note margin" };
            let edit = if edits.len() == 1 { edits.remove(0) } else { Edit::Batch { label: label.into(), edits } };
            self.apply(a, edit)?
        };
        let doc = self.doc(a)?;
        out["margins"] = json!(doc.page_margins().iter().map(|m| m.iter().any(|v| *v != 0.0)).collect::<Vec<_>>());
        out["page_sizes"] = json!(doc.info.pages.iter().map(|p| [p.width, p.height]).collect::<Vec<_>>());
        Ok(out)
    }

    pub(crate) fn insert_blank(&mut self, a: &Args) -> Result<Value> {
        let doc = self.doc(a)?;
        let at = self.position(a, "at")?;
        // Default to the size of the neighbouring page, as Acrobat does; Letter for empty files.
        let near = doc.info.pages.get(at.saturating_sub(1)).or(doc.info.pages.first());
        let (w, h) = near.map(|p| (f64::from(p.width), f64::from(p.height))).unwrap_or((612.0, 792.0));
        let width = a.opt_num("width")?.unwrap_or(w);
        let height = a.opt_num("height")?.unwrap_or(h);
        if !(1.0..=14400.0).contains(&width) || !(1.0..=14400.0).contains(&height) {
            return Err(ToolError::InvalidArgs("width and height must be between 1 and 14400 points".into()));
        }
        self.apply(a, Edit::InsertBlankPage { at, width, height })
    }

    pub(crate) fn insert_file(&mut self, a: &Args) -> Result<Value> {
        let at = self.position(a, "at")?;
        let path = self.resolve(a.str("path")?, false)?;
        let bytes = read_input(&path)?;
        let pages = a.opt_ints("pages")?.map(|p| one_based(&p)).transpose()?;
        let name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
        self.apply(a, Edit::InsertPagesFrom { name, bytes: Arc::new(bytes), pages, at, field_conflicts: pdfcraft_organize::FieldConflicts::Rename })
    }

    /// Write freshly created bytes to `out` and/or open them as a new document.
    pub(crate) fn deliver(&mut self, a: &Args, name: &str, bytes: pdfcraft_cos::PdfBytes) -> Result<Value> {
        let mut result = json!({ "bytes": bytes.len() });
        let out = a.opt_str("out")?;
        if let Some(out) = out {
            let path = self.resolve(out, true)?;
            write_atomic(&path, &bytes)?;
            result["path"] = json!(path.to_string_lossy());
        }
        if a.opt_bool("open")?.unwrap_or(out.is_none()) {
            let id = self.session.open_new(name, bytes).map_err(failed)?;
            result["document"] = summary(self.session.get(id).ok_or_else(|| failed("the document vanished"))?);
        }
        Ok(result)
    }

    pub(crate) fn doc_create_multiple(&mut self, a: &Args) -> Result<Value> {
        let paths = a.strs("paths")?;
        if paths.is_empty() {
            return Err(ToolError::InvalidArgs("paths must list at least one file".into()));
        }
        let separate = match a.opt_str("mode")? {
            None | Some("combine") => false,
            Some("separate") => true,
            Some(m) => return Err(ToolError::InvalidArgs(format!("mode must be \"combine\" or \"separate\", not {m:?}"))),
        };
        if separate {
            return self.create_separate(a, &paths);
        }
        let ranges: Vec<Option<String>> = match a.get("pages") {
            None | Some(Value::Null) => vec![None; paths.len()],
            Some(Value::Array(v)) if v.len() == paths.len() => v.iter().map(|x| x.as_str().map(str::to_owned)).collect(),
            Some(_) => return Err(ToolError::InvalidArgs("pages must list a range (or null) for each path".into())),
        };
        // Each file is read, converted and copied in turn, so a long list holds one file at a time.
        // How far it is (#634): each file converted and copied in, then the writing; a stop writes nothing.
        let files = paths.len();
        // The file in hand, for the steps the engine tells while it copies that file's pages (#646).
        let at = std::cell::Cell::new(0usize);
        let sources = paths.into_iter().zip(ranges).enumerate().map(|(i, (p, range))| -> std::result::Result<pdfcraft_engine::CombineSource, ToolError> {
            at.set(i);
            self.job_step("files", i, files, 0.9 * i as f32 / files as f32)?;
            let path = self.resolve(p, false)?;
            let bytes = read_input(&path)?;
            let name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
            let (_, pdf) = self.session.convert_to_pdf(&name, &(Arc::new(bytes) as pdfcraft_cos::PdfBytes)).map_err(failed)?;
            let title = path.file_stem().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
            Ok((title, pdf, range))
        });
        // Inside a file its pages are copied one by one, and the new file is written object by
        // object (#646): both move the bar and can be stopped.
        let watch = self.job_watch.clone();
        let bytes = self
            .session
            .combine_each_watched(sources, &mut |stage, done, total| {
                let (stage, done, total, fraction) = match stage {
                    "copying" => ("files", at.get(), files, 0.9 * (at.get() as f32 + Self::part(done, total)) / files.max(1) as f32),
                    "writing" => ("writing", done, total, 0.9 + 0.05 * Self::part(done, total)),
                    _ => ("writing", 0, 0, 0.95),
                };
                watch.as_ref().is_none_or(|w| w(crate::JobStep { stage, done, total, fraction, attempt: 1 }))
            })?
            .ok_or_else(|| ToolError::InvalidArgs("paths must list at least one file".into()))?;
        self.job_step("writing", 0, 0, 0.95)?;
        self.deliver(a, "Combined", bytes)
    }

    /// One PDF per file, written into `out_dir`; a file that fails doesn't stop the others.
    fn create_separate(&mut self, a: &Args, paths: &[&str]) -> Result<Value> {
        let dir = self.resolve(a.str("out_dir").map_err(|_| ToolError::InvalidArgs("mode \"separate\" needs out_dir".into()))?, true)?;
        std::fs::create_dir_all(&dir).map_err(|e| failed(format!("{}: {e}", dir.display())))?;
        let mut out = Vec::new();
        for &p in paths {
            let converted = self.resolve(p, false).map_err(|e| e.to_string()).and_then(|src| {
                let bytes = read_input_bytes(&src).map_err(|e| format!("{}: {e}", src.display()))?;
                let name = src.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
                let stem = src.file_stem().map(|n| n.to_string_lossy().into_owned()).unwrap_or_else(|| "document".into());
                let (kind, pdf) = self.session.convert_to_pdf(&name, &(Arc::new(bytes) as pdfcraft_cos::PdfBytes)).map_err(|e| e.to_string())?;
                Ok((kind, stem, pdf))
            });
            out.push(match converted {
                Ok((pdfcraft_engine::SourceKind::Pdf, ..)) => json!({ "path": p, "skipped": "already a PDF" }),
                Ok((_, stem, pdf)) => {
                    let target = unused(&dir, &stem);
                    write_atomic(&target, &pdf)?;
                    json!({ "path": p, "output": target.to_string_lossy(), "bytes": pdf.len() })
                }
                Err(e) => json!({ "path": p, "error": e }),
            });
        }
        Ok(json!({ "files": out }))
    }

    /// `page_extract`: the chosen pages as one new PDF, or with `separate` one file per page in
    /// `out_dir`; with `delete` the pages are then removed from the original.
    pub(crate) fn page_extract(&mut self, a: &Args) -> Result<Value> {
        let doc = self.doc(a)?;
        let (id, name) = (doc.id, format!("{} (extract)", doc.name));
        let stem = Path::new(&doc.name).file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_else(|| "page".into());
        let pages = self.pages(a, "pages")?;
        let mut out = if a.opt_bool("separate")?.unwrap_or(false) {
            // Each page as its own file.
            let out_dir = a.str("out_dir").map_err(|_| ToolError::InvalidArgs("separate files need out_dir".into()))?;
            json!({ "files": self.extract_separate(id, &pages, out_dir, &stem)? })
        } else {
            // Told as each stage starts (#634): copying the pages, writing the file, checking it.
            let watch = self.job_watch.clone();
            let bytes = self
                .session
                .extract_watched(id, &pages, &mut |stage, done, total| {
                    // inside the copying, page by page, and the writing, object by object (#646)
                    let fraction = match stage {
                        "copying" => 0.6 * Self::part(done, total),
                        "writing" => 0.6 + 0.2 * Self::part(done, total),
                        _ => 0.8,
                    };
                    watch.as_ref().is_none_or(|w| w(crate::JobStep { stage, done, total, fraction, attempt: 1 }))
                })
                .map_err(failed)?;
            self.deliver(a, &name, bytes)?
        };
        if a.opt_bool("delete")?.unwrap_or(false) {
            let deleted = self.apply(a, Edit::DeletePages { pages })?;
            out["original"] = deleted;
        }
        Ok(out)
    }

    /// Each of `pages` as its own `<stem>-page<n>.pdf` in `out_dir`, extracted and written one at a
    /// time, so only one page's PDF is held at once. The first page is extracted before `out_dir` is
    /// resolved and made, so a refusal (the permissions refuse every page alike, #5081) leaves nothing
    /// behind; if a later page fails, the files this call created, and the directory if it made it,
    /// are removed.
    fn extract_separate(&self, id: pdfcraft_engine::DocId, pages: &[usize], out_dir: &str, stem: &str) -> Result<Vec<String>> {
        let Some(&first) = pages.first() else { return Ok(Vec::new()) };
        let mut first_bytes = Some(self.session.extract(id, &[first]).map_err(failed)?);
        let dir = self.resolve(out_dir, true)?;
        let made_dir = !dir.exists();
        std::fs::create_dir_all(&dir).map_err(|e| failed(format!("{}: {e}", dir.display())))?;
        let (mut files, mut created) = (Vec::new(), Vec::new());
        let outcome = pages.iter().enumerate().try_for_each(|(i, &p)| -> Result<()> {
            // One step per page (#634); a stop removes what this call wrote, as a failure does.
            self.job_step("pages", i, pages.len(), i as f32 / pages.len() as f32)?;
            let bytes = match first_bytes.take() {
                Some(bytes) => bytes,
                None => self.session.extract(id, &[p]).map_err(failed)?,
            };
            let path = child(&dir, &format!("{stem}-page{}.pdf", p.saturating_add(1)));
            let existed = path.exists();
            write_atomic(&path, &bytes)?;
            if !existed {
                created.push(path.clone());
            }
            files.push(path.to_string_lossy().into_owned());
            Ok(())
        });
        if let Err(e) = outcome {
            // Best effort: whatever can't be removed stays, and the error reported is the extraction's.
            for path in &created {
                let _ = std::fs::remove_file(path);
            }
            if made_dir {
                let _ = std::fs::remove_dir(&dir);
            }
            return Err(e);
        }
        Ok(files)
    }

    pub(crate) fn doc_combine(&mut self, a: &Args) -> Result<Value> {
        let paths = a.strs("paths")?;
        if paths.len() < 2 {
            return Err(ToolError::InvalidArgs("combine needs at least two files".into()));
        }
        let ranges: Vec<Option<String>> = match a.get("pages") {
            None | Some(Value::Null) => vec![None; paths.len()],
            Some(Value::Array(v)) if v.len() == paths.len() => v
                .iter()
                .enumerate()
                .map(|(index, value)| match value {
                    Value::Null => Ok(None),
                    Value::String(range) => Ok(Some(range.clone())),
                    _ => Err(ToolError::InvalidArgs(format!("pages[{index}] must be a range string or null"))),
                })
                .collect::<Result<_>>()?,
            Some(_) => return Err(ToolError::InvalidArgs("pages must list a range (or null) for each path".into())),
        };
        let passwords: Vec<Option<String>> = match a.get("passwords") {
            None | Some(Value::Null) => vec![None; paths.len()],
            Some(Value::Array(v)) if v.len() == paths.len() && v.iter().all(|x| x.is_string() || x.is_null()) => {
                v.iter().map(|x| x.as_str().map(str::to_owned)).collect()
            }
            Some(_) => return Err(ToolError::InvalidArgs("passwords must list a password (or null) for each path".into())),
        };
        // Entries sharing a group number are one file split into parts placed apart.
        let groups: Option<Vec<Option<u64>>> = match a.get("groups") {
            None | Some(Value::Null) => None,
            Some(Value::Array(v)) if v.len() == paths.len() && v.iter().all(|x| x.is_u64() || x.is_null()) => {
                Some(v.iter().map(Value::as_u64).collect())
            }
            Some(_) => return Err(ToolError::InvalidArgs("groups must list a number (or null) for each path".into())),
        };
        let field_conflicts = match a.opt_str("field_conflicts")? {
            None | Some("rename") => pdfcraft_organize::FieldConflicts::Rename,
            Some("merge") => pdfcraft_organize::FieldConflicts::Merge,
            Some(other) => {
                return Err(ToolError::InvalidArgs(format!("field_conflicts must be \"rename\" or \"merge\", not {other:?}")));
            }
        };
        let mut sources: Vec<CombineSource> = Vec::new();
        let mut firsts: Vec<(u64, PathBuf, usize)> = Vec::new();
        // How far it is (#634): each file read, then the engine's steps; a stop writes nothing.
        let files = paths.len();
        for (i, (p, range)) in paths.into_iter().zip(ranges).enumerate() {
            self.job_step("reading", i, files, 0.4 * i as f32 / files as f32)?;
            let path = self.resolve(p, false)?;
            let group = groups.as_ref().and_then(|g| g.get(i).copied().flatten());
            let first = group.and_then(|g| firsts.iter().find(|f| f.0 == g));
            let bytes = match first {
                Some((g, first_path, at)) => {
                    if *first_path != path {
                        return Err(ToolError::InvalidArgs(format!("groups[{i}]: group {g} is {}, not {}", first_path.display(), path.display())));
                    }
                    sources.get(*at).map(|s| s.1.clone()).ok_or_else(|| failed("group source missing"))?
                }
                None => {
                    if let Some(g) = group {
                        firsts.push((g, path.clone(), sources.len()));
                    }
                    let bytes: pdfcraft_cos::PdfBytes = Arc::new(read_input(&path)?);
                    // Images and text files are made into PDFs first (#569), as in the Combine files tab.
                    let file_name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
                    self.session.as_pdf(&file_name, &bytes).map_err(failed)?
                }
            };
            let name = path.file_stem().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
            sources.push((name, bytes, range));
        }
        let passwords: Vec<Option<&str>> = passwords.iter().map(Option::as_deref).collect();
        let watch = self.job_watch.clone();
        let combined = match groups {
            None => self.session.combine_unlocked_reporting_watched(&sources, &passwords, field_conflicts, &mut |stage, done, total| {
                // inside the copying, page by page, and the writing, object by object (#646)
                let fraction = match stage {
                    "opening" => 0.4 + 0.2 * done as f32 / total.max(1) as f32,
                    "combining" => 0.6 + 0.15 * Self::part(done, total),
                    "writing" => 0.75 + 0.15 * Self::part(done, total),
                    _ => 0.9,
                };
                watch.as_ref().is_none_or(|w| w(crate::JobStep { stage, done, total, fraction, attempt: 1 }))
            }),
            Some(groups) => {
                self.job_step("combining", 0, 0, 0.6)?;
                // A path without a group is a file of its own: give it a key no group uses.
                let mut next = groups.iter().flatten().max().map_or(Some(0), |m| m.checked_add(1));
                let mut keys = Vec::with_capacity(groups.len());
                for g in &groups {
                    keys.push(match g {
                        Some(g) => *g,
                        None => {
                            let own = next.ok_or_else(|| ToolError::InvalidArgs("group numbers are too large".into()))?;
                            next = own.checked_add(1);
                            own
                        }
                    });
                }
                self.session.combine_grouped_reporting(&sources, &keys, &passwords, field_conflicts)
            }
        }
        .map_err(failed)?;
        self.job_step("saving", 0, 0, 0.95)?;
        let mut result = self.deliver(a, "Combined", combined.bytes)?;
        if !combined.renamed_fields.is_empty() {
            result["renamed_fields"] = json!(combined.renamed_fields.iter().map(|(old, new)| json!([old, new])).collect::<Vec<_>>());
        }
        Ok(result)
    }

    pub(crate) fn doc_split(&mut self, a: &Args) -> Result<Value> {
        let doc = self.doc(a)?;
        let id = doc.id;
        let stem = Path::new(&doc.name).file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_else(|| "part".into());
        let bookmarks = a.opt_bool("bookmarks")?.unwrap_or(false);
        let max_mb = a.opt_num("max_mb")?;
        let chosen = [a.get("every").is_some(), a.get("before").is_some(), bookmarks, max_mb.is_some()].iter().filter(|x| **x).count();
        if chosen != 1 {
            return Err(ToolError::InvalidArgs(
                "pass exactly one of every (pages per file), before (page numbers), bookmarks: true, or max_mb".into(),
            ));
        }
        let mut titles: Vec<(usize, String)> = Vec::new();
        // The parts' pages first, then each part made and written one at a time (#634), so the job
        // watch hears of each and can stop between them, and only one part is held at once.
        // Measuring for a size takes the first half of the run.
        let (ranges, from) = if let Some(mb) = max_mb {
            if !mb.is_finite() || mb <= 0.0 {
                return Err(ToolError::InvalidArgs("max_mb must be positive".into()));
            }
            let watch = self.job_watch.clone();
            let cuts = self
                .session
                .split_size_cuts(id, (mb * 1_048_576.0) as usize, &mut |page, pages| {
                    let fraction = 0.5 * page as f32 / pages.max(1) as f32;
                    watch.as_ref().is_none_or(|w| w(crate::JobStep { stage: "measuring", done: page, total: pages, fraction, attempt: 1 }))
                })
                .map_err(failed)?;
            (self.session.split_ranges(id, &pdfcraft_organize::SplitBy::Before(cuts)).map_err(failed)?, 0.5)
        } else {
            let by = match (a.opt_int("every")?, a.opt_ints("before")?) {
                (Some(n), None) if n > 0 => pdfcraft_organize::SplitBy::PageCount(n as usize),
                (None, Some(b)) => pdfcraft_organize::SplitBy::Before(one_based(&b)?),
                _ if bookmarks => {
                    titles = self.session.bookmark_splits(id);
                    if titles.is_empty() {
                        return Err(failed("the document has no top-level bookmarks"));
                    }
                    pdfcraft_organize::SplitBy::Before(titles.iter().map(|t| t.0).collect())
                }
                _ => return Err(ToolError::InvalidArgs("every must be a positive page count".into())),
            };
            (self.session.split_ranges(id, &by).map_err(failed)?, 0.0)
        };
        let dir = self.resolve(a.str("out_dir")?, true)?;
        let made_dir = !dir.exists();
        std::fs::create_dir_all(&dir).map_err(|e| failed(format!("{}: {e}", dir.display())))?;
        let mut files = Vec::new();
        let mut created = Vec::new();
        let mut used = std::collections::HashSet::new();
        let total = ranges.len();
        let watch = self.job_watch.clone();
        let outcome = ranges.into_iter().enumerate().try_for_each(|(i, range)| -> Result<()> {
            self.job_step("parts", i, total, from + (1.0 - from) * i as f32 / total as f32)?;
            // Inside a part (#646): its pages copied, its file written and checked. Still told as
            // part `i` of `total`, with the bar moving through the part, and stopped inside it.
            let (first, last, bytes) = self
                .session
                .split_part_watched(id, range, &mut |stage, done, of| {
                    let inside = match stage {
                        "copying" => 0.6 * Self::part(done, of),
                        "writing" => 0.6 + 0.3 * Self::part(done, of),
                        _ => 0.9,
                    };
                    let fraction = from + (1.0 - from) * (i as f32 + inside) / total.max(1) as f32;
                    watch.as_ref().is_none_or(|w| w(crate::JobStep { stage: "parts", done: i, total, fraction, attempt: 1 }))
                })
                .map_err(failed)?;
            let safe = |t: &str| t.chars().map(|c| if c.is_alphanumeric() || " -_.,()".contains(c) { c } else { '_' }).collect::<String>();
            let mut base = match titles.iter().find(|t| t.0 + 1 == first) {
                Some((_, t)) => format!("{stem}-{}", safe(t)),
                None => format!("{stem}-part{}", i + 1),
            };
            // A file name is at most 255 bytes: keep the base to 200, cut between characters, which leaves room for ".pdf" and a -N suffix.
            if let Some((end, _)) = base.char_indices().find(|(at, c)| at + c.len_utf8() > 200) {
                base.truncate(end);
            }
            let file = format!("{base}.pdf");
            // Equal titles (or titles that sanitize alike) get -2, -3, ... so no part overwrites another; compared case-insensitively.
            let mut unique = file;
            let mut n = 1;
            while !used.insert(unique.to_lowercase()) {
                n += 1;
                unique = format!("{base}-{n}.pdf");
            }
            let path = child(&dir, &unique);
            let existed = path.exists();
            write_atomic(&path, &bytes)?;
            if !existed {
                created.push(path.clone());
            }
            files.push(json!({ "path": path.to_string_lossy(), "first_page": first, "last_page": last }));
            Ok(())
        });
        if let Err(e) = outcome {
            // Stopped or failed: the parts this call wrote go, and the folder if it made it, so
            // nothing half-done is left behind. Best effort; the error reported is the split's.
            for path in &created {
                let _ = std::fs::remove_file(path);
            }
            if made_dir {
                let _ = std::fs::remove_dir(&dir);
            }
            return Err(e);
        }
        Ok(json!({ "files": files }))
    }
}
