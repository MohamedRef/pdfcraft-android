//! Splitting pages in half (#1290): a scanned book or a two-up sheet has two pages side by side on
//! one landscape page; this makes each of them a page of its own.
//!
//! Both halves draw the same content, each with a crop box over its own side, so nothing is
//! decoded or compressed again and a scan keeps its quality. As with Crop, the side a page doesn't
//! show stays in the file. What a page lists beside its content is divided: comments, links and form
//! fields go to the half they are on, and bookmarks and links that open a place on the page follow
//! that place.

use std::collections::{HashMap, HashSet};

use pdfcraft_cos::{Dict, Document, ObjRef, Object};

use crate::boxes::page_boxes;
use crate::{OrganizeError, check, labels, outline, rebuild, resolved_rotation, walk};

/// The cut stays this far from the page's edges, as a part of its width.
const MIN_CUT: f64 = 0.05;

/// How much of an annotation (user space units) must lie past the cut for it to be on both halves.
const OVERHANG: f64 = 1.0;

/// Annotations that are a shape on the page: one lying across the cut is shown on both halves.
/// The others (notes, attachments, form fields, media) are one thing in one place.
const SPANNING: [&[u8]; 16] = [
    b"Link",
    b"FreeText",
    b"Line",
    b"Square",
    b"Circle",
    b"Polygon",
    b"PolyLine",
    b"Highlight",
    b"Underline",
    b"Squiggly",
    b"StrikeOut",
    b"Stamp",
    b"Caret",
    b"Ink",
    b"Redact",
    b"Watermark",
];

/// What the second page must not repeat: article beads, the structure tree's entry for the page,
/// and data other programs keep about the page as it was.
const NOT_COPIED: [&[u8]; 5] = [b"B", b"StructParents", b"Thumb", b"PieceInfo", b"Annots"];

/// Where a page is cut, in its user space. The page object there was becomes the half that comes
/// first; `second` is the new page after it.
#[derive(Clone, Copy)]
struct Cut {
    second: ObjRef,
    /// The cut runs across user space y (a page shown on its side) rather than x.
    along_y: bool,
    /// The cut's coordinate on that axis.
    at: f64,
    /// The first page is the side with the smaller coordinates.
    first_is_low: bool,
}

impl Cut {
    fn on_second(&self, v: f64) -> bool {
        (v < self.at) != self.first_is_low
    }

    /// The low and high coordinates of `rect` on the axis that is cut.
    fn span(&self, r: [f64; 4]) -> (f64, f64) {
        if self.along_y { (r[1], r[3]) } else { (r[0], r[2]) }
    }
}

/// Cut each of `pages` (0-based) that is shown wider than tall from top to bottom, `at` of the way
/// from its left edge as shown, into two pages. The left half comes first, or the right one with
/// `right_first` (a right-to-left book). Pages that aren't wider than tall stay as they are.
/// Returns how many pages were split.
///
/// # Errors
///
/// When none of `pages` is wider than tall, or for a cut outside 5–95 %. Not transactional, as
/// [`crate::delete_pages`].
pub fn split_pages(doc: &mut Document, pages: &[usize], at: f64, right_first: bool) -> Result<usize, OrganizeError> {
    if !(MIN_CUT..=1.0 - MIN_CUT).contains(&at) {
        return Err(OrganizeError::Invalid("the cut must be between 5% and 95% of the page's width".into()));
    }
    let all = walk(doc)?;
    check(pages, all.len())?;
    let boxes = page_boxes(doc)?;
    let chosen: HashSet<usize> = pages.iter().copied().collect();
    let mut cuts: HashMap<ObjRef, Cut> = HashMap::new();
    for (i, (page, inherited)) in all.iter().enumerate() {
        // A page the tree lists twice is one page object: it is cut once, for both places.
        if !chosen.contains(&i) || cuts.contains_key(page) {
            continue;
        }
        let crop = boxes[i][1];
        let turn = resolved_rotation(doc, inherited).rem_euclid(360);
        let (w, h) = (crop[2] - crop[0], crop[3] - crop[1]);
        let along_y = turn == 90 || turn == 270;
        let (shown_w, shown_h) = if along_y { (h, w) } else { (w, h) };
        if shown_w <= shown_h {
            continue;
        }
        // The left side as shown has the low coordinates, or the high ones when the page is turned
        // so that the axis runs from right to left.
        let left_is_low = turn != 180 && turn != 270;
        let part = if left_is_low { at } else { 1.0 - at };
        let cut_at = if along_y { crop[1] + part * h } else { crop[0] + part * w };
        let first_is_low = left_is_low != right_first;
        let (mut low, mut high) = (crop, crop);
        if along_y {
            low[3] = cut_at;
            high[1] = cut_at;
        } else {
            low[2] = cut_at;
            high[0] = cut_at;
        }
        let (first_box, second_box) = if first_is_low { (low, high) } else { (high, low) };
        let cut = Cut { second: ObjRef::new(0, 0), along_y, at: cut_at, first_is_low };
        let second = cut_page(doc, *page, inherited, cut, first_box, second_box)?;
        cuts.insert(*page, Cut { second, ..cut });
    }
    if cuts.is_empty() {
        return Err(OrganizeError::Invalid("none of these pages is wider than it is tall, so there is nothing to split in half".into()));
    }
    let mut order = Vec::with_capacity(all.len() + cuts.len());
    let mut doubled = Vec::new();
    for (i, (page, inherited)) in all.into_iter().enumerate() {
        let second = cuts.get(&page).map(|c| c.second);
        order.push((page, inherited));
        if let Some(second) = second {
            // `cut_page` gave it the inherited attributes already.
            order.push((second, Dict::new()));
            doubled.push(i);
        }
    }
    rebuild(doc, &order)?;
    labels::follow_doubled_pages(doc, &doubled)?;
    follow_places(doc, &cuts, &order)?;
    Ok(cuts.len())
}

fn rect_object(r: [f64; 4]) -> Object {
    Object::Array(r.iter().map(|v| Object::Real(*v)).collect())
}

/// Make the second page of `page`, divide the annotations and crop both. Returns the new page.
fn cut_page(
    doc: &mut Document,
    page: ObjRef,
    inherited: &Dict,
    cut: Cut,
    first_box: [f64; 4],
    second_box: [f64; 4],
) -> Result<ObjRef, OrganizeError> {
    let original = doc.get(page).as_dict().cloned().unwrap_or_default();
    let mut other = original.clone();
    for key in NOT_COPIED {
        other.remove(key);
    }
    for (key, value) in inherited.iter() {
        if !other.contains(key) {
            other.set(key.clone(), value.clone());
        }
    }
    let second = doc.add(Object::Dict(other));
    let listed = original.get(b"Annots").map(|a| doc.resolve(a).as_array().cloned().unwrap_or_default()).unwrap_or_default();
    let (stay, go) = divide(doc, listed, cut, second)?;
    for (target, shown, annots) in [(page, first_box, stay), (second, second_box, go)] {
        doc.update_dict(target, |d| {
            d.set(b"CropBox".to_vec(), rect_object(shown));
            // They described the whole sheet; without them each half is its own finished page.
            for key in [b"TrimBox".as_slice(), b"BleedBox", b"ArtBox", b"Thumb"] {
                d.remove(key);
            }
            if annots.is_empty() {
                d.remove(b"Annots");
            } else {
                d.set(b"Annots".to_vec(), Object::Array(annots));
            }
        })?;
    }
    Ok(second)
}

/// Divide a page's annotations: those that stay with the first page, and those for `second`.
fn divide(doc: &mut Document, listed: Vec<Object>, cut: Cut, second: ObjRef) -> Result<(Vec<Object>, Vec<Object>), OrganizeError> {
    let read = |doc: &Document, a: &Object| doc.resolve(a).as_dict().cloned().unwrap_or_default();
    // A pop-up goes with its comment and a reply with what it answers, wherever they are drawn.
    let leader = |doc: &Document, r: ObjRef| -> Option<ObjRef> {
        let d = doc.get(r).as_dict().cloned()?;
        if d.name(b"Subtype") == Some(b"Popup") { d.reference(b"Parent") } else { d.reference(b"IRT") }
    };
    let here: HashSet<ObjRef> = listed.iter().filter_map(Object::as_ref).collect();
    let (mut stay, mut go) = (Vec::new(), Vec::new());
    for a in listed {
        let own = read(doc, &a);
        // An inline pop-up or reply names its leader in its own dictionary.
        let named = if own.name(b"Subtype") == Some(b"Popup") { own.reference(b"Parent") } else { own.reference(b"IRT") };
        let mut top = named.filter(|r| here.contains(r));
        let mut seen = HashSet::new();
        while let Some(r) = top {
            match leader(doc, r).filter(|up| here.contains(up)) {
                Some(up) if seen.insert(r) => top = Some(up),
                _ => break,
            }
        }
        let follows = top.is_some();
        let placed = top.map_or_else(|| own.clone(), |r| read(doc, &Object::Ref(r)));
        let Some(rect) = place_of(doc, &placed) else {
            stay.push(a);
            continue;
        };
        let (lo, hi) = cut.span(rect);
        let spans = lo < cut.at - OVERHANG && hi > cut.at + OVERHANG && placed.name(b"Subtype").is_some_and(|s| SPANNING.contains(&s));
        if spans {
            // The comment itself, with its replies, is on the first page; the second shows it too.
            if !follows {
                go.push(copy_for_second(doc, &own, second)?);
            }
            stay.push(a);
        } else if cut.on_second((lo + hi) / 2.0) {
            if let Some(r) = a.as_ref() {
                if doc.get(r).as_dict().is_some_and(|d| d.contains(b"P")) {
                    doc.update_dict(r, |d| d.set(b"P".to_vec(), Object::Ref(second)))?;
                }
                go.push(a);
            } else {
                let mut d = own;
                if d.contains(b"P") {
                    d.set(b"P".to_vec(), Object::Ref(second));
                }
                go.push(Object::Dict(d));
            }
        } else {
            stay.push(a);
        }
    }
    Ok((stay, go))
}

/// An annotation's `/Rect`, low corner first. A flat one counts: a level line has no height.
fn place_of(doc: &Document, annotation: &Dict) -> Option<[f64; 4]> {
    let rect = doc.resolve(annotation.get(b"Rect")?);
    let [x0, y0, x1, y1] = rect.as_array()?.as_slice() else { return None };
    let [x0, y0, x1, y1] = [x0, y0, x1, y1].map(|v| doc.resolve(v).as_f64().filter(|v| v.is_finite()));
    let (x0, y0, x1, y1) = (x0?, y0?, x1?, y1?);
    Some([x0.min(x1), y0.min(y1), x0.max(x1), y0.max(y1)])
}

/// The second page's own copy of an annotation lying across the cut: changing or deleting one
/// leaves the other, so its appearance is copied too.
fn copy_for_second(doc: &mut Document, from: &Dict, second: ObjRef) -> Result<Object, OrganizeError> {
    let mut copy = from.clone();
    // Its thread, its name (one per annotation) and its place in the structure stay with the first.
    for key in [b"Popup".as_slice(), b"IRT", b"RT", b"NM", b"StructParent"] {
        copy.remove(key);
    }
    copy.set(b"P".to_vec(), Object::Ref(second));
    if let Some(mut looks) = copy.get(b"AP").and_then(|ap| doc.resolve(ap).as_dict().cloned()) {
        if let Some(look) = looks.get(b"N").cloned()
            && let stream @ Object::Stream(_) = (*doc.resolve(&look)).clone()
        {
            looks.set(b"N".to_vec(), Object::Ref(doc.add(stream)));
        }
        copy.set(b"AP".to_vec(), Object::Dict(looks));
    }
    Ok(Object::Ref(doc.add(Object::Dict(copy))))
}

/// Destinations that open a place on a page now go to the half that shows the place: bookmarks,
/// links, named destinations and the document's opening view. One that names the page alone keeps
/// opening the first half.
fn follow_places(doc: &mut Document, cuts: &HashMap<ObjRef, Cut>, order: &[(ObjRef, Dict)]) -> Result<(), OrganizeError> {
    let mut holders = outline::items(doc);
    for (page, _) in order {
        let annots = doc.get(*page).as_dict().and_then(|d| d.get(b"Annots").cloned()).map(|a| doc.resolve(&a).as_array().cloned().unwrap_or_default());
        holders.extend(
            annots
                .unwrap_or_default()
                .iter()
                .filter_map(Object::as_ref)
                .filter(|a| doc.get(*a).as_dict().is_some_and(|d| d.name(b"Subtype") == Some(b"Link"))),
        );
    }
    let root = doc.root();
    holders.extend(root);
    for holder in holders {
        for key in [b"Dest".as_slice(), b"A", b"OpenAction"] {
            let Some(value) = doc.get(holder).as_dict().and_then(|d| d.get(key).cloned()) else { continue };
            if let Some(new) = follow(doc, cuts, &value) {
                doc.update_dict(holder, |d| d.set(key.to_vec(), new))?;
            }
        }
    }
    let Some(root) = root else { return Ok(()) };
    let Some(catalog) = doc.get(root).as_dict().cloned() else { return Ok(()) };
    if let Some(dests) = catalog.get(b"Dests")
        && let Some(new) = follow_all(doc, cuts, dests, false)?
    {
        doc.update_dict(root, |c| c.set(b"Dests".to_vec(), new))?;
    }
    if let Some(slot) = catalog.get(b"Names")
        && let Some(mut names) = doc.resolve(slot).as_dict().cloned()
        && let Some(tree) = names.get(b"Dests").cloned()
        && let Some(new) = follow_all(doc, cuts, &tree, true)?
    {
        names.set(b"Dests".to_vec(), new);
        match slot {
            Object::Ref(r) => doc.update_dict(*r, |d| *d = names)?,
            _ => doc.update_dict(root, |c| c.set(b"Names".to_vec(), Object::Dict(names)))?,
        }
    }
    Ok(())
}

/// The destinations of a legacy `/Dests` dictionary or (`tree`) of a name tree. An indirect one is
/// updated in place; one written inline that changed is handed back.
fn follow_all(doc: &mut Document, cuts: &HashMap<ObjRef, Cut>, slot: &Object, tree: bool) -> Result<Option<Object>, OrganizeError> {
    let mut changed_inline = None;
    let (mut seen, mut stack) = (HashSet::new(), vec![slot.clone()]);
    while let Some(at) = stack.pop() {
        if at.as_ref().is_some_and(|r| !seen.insert(r)) {
            continue;
        }
        let Some(mut node) = doc.resolve(&at).as_dict().cloned() else { continue };
        let mut changed = false;
        if tree {
            if let Some(mut pairs) = node.get(b"Names").and_then(|n| doc.resolve(n).as_array().cloned()) {
                for value in pairs.iter_mut().skip(1).step_by(2) {
                    if let Some(new) = follow(doc, cuts, value) {
                        *value = new;
                        changed = true;
                    }
                }
                if changed {
                    node.set(b"Names".to_vec(), Object::Array(pairs));
                }
            }
            if let Some(kids) = node.get(b"Kids").and_then(|k| doc.resolve(k).as_array().cloned()) {
                stack.extend(kids.into_iter().filter(|k| k.as_ref().is_some()));
            }
        } else {
            let entries: Vec<_> = node.iter().map(|(k, v)| (k.clone(), v.clone())).collect();
            for (key, value) in entries {
                if let Some(new) = follow(doc, cuts, &value) {
                    node.set(key, new);
                    changed = true;
                }
            }
        }
        match at {
            Object::Ref(r) if changed => doc.update_dict(r, |d| *d = node)?,
            Object::Dict(_) if changed => changed_inline = Some(Object::Dict(node)),
            _ => {}
        }
    }
    Ok(changed_inline)
}

/// `value` (a destination array, a dictionary holding one as `/D`, or a reference to either) with
/// its page replaced when the place it opens is on a second half. `None` when nothing is left for
/// the caller to write: it doesn't move, or it is an object of its own and was updated.
fn follow(doc: &mut Document, cuts: &HashMap<ObjRef, Cut>, value: &Object) -> Option<Object> {
    let new = match &*doc.resolve(value) {
        Object::Array(dest) => Object::Array(moved(doc, cuts, dest)?),
        // A GoTo action, or a named destination's dictionary; any other action has no page here.
        Object::Dict(d) if matches!(d.name(b"S"), None | Some(b"GoTo")) => {
            let inner = d.get(b"D")?.clone();
            let Object::Array(dest) = &*doc.resolve(&inner) else { return None };
            let dest = Object::Array(moved(doc, cuts, dest)?);
            match inner {
                Object::Ref(r) => {
                    doc.set(r, dest);
                    return None;
                }
                _ => {
                    let mut d = d.clone();
                    d.set(b"D".to_vec(), dest);
                    Object::Dict(d)
                }
            }
        }
        _ => return None,
    };
    match value {
        Object::Ref(r) => {
            doc.set(*r, new);
            None
        }
        _ => Some(new),
    }
}

/// An explicit destination (§12.3.2.2) turned to the second half, when the place it opens is there.
fn moved(doc: &Document, cuts: &HashMap<ObjRef, Cut>, dest: &[Object]) -> Option<Vec<Object>> {
    let cut = cuts.get(&dest.first()?.as_ref()?)?;
    let number = |i: usize| dest.get(i).and_then(|v| doc.resolve(v).as_f64());
    let kind = doc.resolve(dest.get(1)?);
    let place = match (kind.as_name()?, cut.along_y) {
        (b"XYZ", false) | (b"FitV" | b"FitBV", false) => number(2)?,
        (b"XYZ", true) => number(3)?,
        (b"FitH" | b"FitBH", true) => number(2)?,
        (b"FitR", false) => (number(2)? + number(4)?) / 2.0,
        (b"FitR", true) => (number(3)? + number(5)?) / 2.0,
        _ => return None,
    };
    cut.on_second(place).then(|| {
        let mut dest = dest.to_vec();
        dest[0] = Object::Ref(cut.second);
        dest
    })
}

#[cfg(test)]
mod tests;
