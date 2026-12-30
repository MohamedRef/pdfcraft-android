//! Excel (.xlsx): a sheet per page, in reading order. A table's cells go to the sheet's columns,
//! every other paragraph to a row of its own; pictures are left out.

use super::layout::{Cell, Item, MAX_COLS, Page, items, reading_side, rtl_page};
use super::{Zip, esc};
use std::fmt::Write as _;

/// Most characters a cell holds, and most rows a sheet does (Excel's limits).
const MAX_CELL_CHARS: usize = 32_767;
const MAX_ROWS: usize = 1_048_576;

/// The cell formats of `styles.xml`, by their place there.
const PLAIN: usize = 0;
const BOLD: usize = 1;
const CENTS: usize = 2;
const BOLD_CENTS: usize = 3;

const HEAD: &str = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
const MAIN: &str = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
const RELS: &str = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
const PACKAGE: &str = "http://schemas.openxmlformats.org/package/2006";
const TYPES: &str = "application/vnd.openxmlformats-officedocument.spreadsheetml";

/// The text as a cell keeps it: without the characters XML has no place for, cut to Excel's limit.
fn cell_text(text: &str) -> String {
    let kept: String =
        text.chars().filter(|c| matches!(c, '\t' | '\n') || (*c >= ' ' && !matches!(c, '\u{fffe}' | '\u{ffff}'))).take(MAX_CELL_CHARS).collect();
    esc(kept.trim())
}

/// `text` when it can only be a number, with how many decimals it shows. A number with grouping
/// (`1,234` is a thousand or one and a bit, by country), a leading zero (a phone, a code) or more
/// digits than Excel keeps stays text, so nothing on the page changes its meaning.
fn number(text: &str) -> Option<(&str, usize)> {
    let text = text.trim();
    let digits = text.strip_prefix('-').unwrap_or(text);
    let (whole, part) = digits.split_once('.').unwrap_or((digits, ""));
    let all_digits = |s: &str| !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit());
    let plain = all_digits(whole) && (whole == "0" || !whole.starts_with('0')) && (all_digits(part) || !digits.contains('.'));
    // Any other number of decimals would lose a zero at its end.
    let shown = part.len() == 2 || !part.ends_with('0');
    (plain && shown && whole.len() + part.len() <= 15).then_some((text, part.len()))
}

/// A column's letters (0 is A).
fn column(mut n: usize) -> String {
    let mut out = Vec::new();
    loop {
        out.push(char::from(b'A' + u8::try_from(n % 26).unwrap_or(0)));
        if n < 26 {
            break;
        }
        n = n / 26 - 1;
    }
    out.iter().rev().collect()
}

/// A sheet being written.
#[derive(Default)]
struct Sheet {
    rows: String,
    merged: Vec<String>,
    count: usize,
    /// Characters of the longest table cell of each column.
    widths: Vec<usize>,
}

impl Sheet {
    fn row(&mut self, cells: &[(&str, bool, usize)], table: bool) {
        if self.count >= MAX_ROWS {
            return;
        }
        self.count += 1;
        let row = self.count;
        let _ = write!(self.rows, "<row r=\"{row}\">");
        let mut at = 0;
        for &(text, bold, span) in cells {
            let name = column(at);
            if let Some((value, decimals)) = number(text) {
                let style = match (bold, decimals == 2) {
                    (false, false) => PLAIN,
                    (true, false) => BOLD,
                    (false, true) => CENTS,
                    (true, true) => BOLD_CENTS,
                };
                let _ = write!(self.rows, "<c r=\"{name}{row}\" s=\"{style}\"><v>{value}</v></c>");
            } else {
                let text = cell_text(text);
                if !text.is_empty() {
                    let style = if bold { BOLD } else { PLAIN };
                    let _ = write!(self.rows, "<c r=\"{name}{row}\" s=\"{style}\" t=\"inlineStr\"><is><t xml:space=\"preserve\">{text}</t></is></c>");
                }
            }
            let span = span.clamp(1, MAX_COLS);
            if span > 1 {
                self.merged.push(format!("{name}{row}:{}{row}", column(at + span - 1)));
            } else if table {
                if self.widths.len() <= at {
                    self.widths.resize(at + 1, 0);
                }
                if let Some(w) = self.widths.get_mut(at) {
                    *w = (*w).max(text.trim().chars().count());
                }
            }
            at += span;
        }
        self.rows.push_str("</row>");
    }

    /// The sheet's XML, its first column at the right when it reads right to left (`rtl`).
    fn finish(self, rtl: bool) -> String {
        let mut out = format!("{HEAD}<worksheet xmlns=\"{MAIN}\">");
        if rtl {
            out.push_str("<sheetViews><sheetView rightToLeft=\"1\" workbookViewId=\"0\"/></sheetViews>");
        }
        if !self.widths.is_empty() {
            out.push_str("<cols>");
            for (i, w) in self.widths.iter().enumerate() {
                let _ = write!(out, "<col min=\"{0}\" max=\"{0}\" width=\"{1}\" customWidth=\"1\"/>", i + 1, w.clamp(&8, &60) + 2);
            }
            out.push_str("</cols>");
        }
        let _ = write!(out, "<sheetData>{}</sheetData>", self.rows);
        if !self.merged.is_empty() {
            let _ = write!(out, "<mergeCells count=\"{}\">", self.merged.len());
            for range in &self.merged {
                let _ = write!(out, "<mergeCell ref=\"{range}\"/>");
            }
            out.push_str("</mergeCells>");
        }
        out.push_str("</worksheet>");
        out
    }
}

fn sheet(page: &Page) -> String {
    let mut sheet = Sheet::default();
    for item in items(std::slice::from_ref(page)) {
        match item {
            Item::Para(runs, level) => {
                let text: String = runs.iter().map(|r| r.text.as_str()).collect();
                sheet.row(&[(&text, level > 0 || runs.iter().all(|r| r.block.bold), 1)], false);
            }
            Item::Table(table) => {
                for row in &table.rows {
                    let cells: Vec<(&str, bool, usize)> = row.iter().map(|c: &Cell| (c.text.as_str(), c.bold, c.span)).collect();
                    sheet.row(&cells, true);
                }
            }
            Item::Img(_) | Item::PageBreak => {}
        }
    }
    sheet.finish(rtl_page(&page.blocks))
}

/// An Excel workbook (.xlsx) with a sheet for each of `pages`, named by its number in `numbers`
/// (1-based; its place in `pages` when there is none).
pub fn xlsx(pages: &[Page], numbers: &[usize]) -> Vec<u8> {
    let blank = [Page::default()];
    // A workbook needs a sheet.
    let pages = if pages.is_empty() { &blank[..] } else { pages };
    let pages = &*reading_side(pages);
    let (mut types, mut sheets, mut rels) = (String::new(), String::new(), String::new());
    let mut used = std::collections::HashSet::new();
    let mut zip = Zip::default();
    for (i, page) in pages.iter().enumerate() {
        let n = i + 1;
        let number = numbers.get(i).copied().unwrap_or(n);
        // Two sheets can't share a name, so a page exported twice says which time it is.
        let mut name = format!("Page {number}");
        let mut again = 2;
        while !used.insert(name.clone()) {
            name = format!("Page {number} ({again})");
            again += 1;
        }
        let _ = write!(types, "<Override PartName=\"/xl/worksheets/sheet{n}.xml\" ContentType=\"{TYPES}.worksheet+xml\"/>");
        let _ = write!(sheets, "<sheet name=\"{name}\" sheetId=\"{n}\" r:id=\"rId{n}\"/>");
        let _ = write!(rels, "<Relationship Id=\"rId{n}\" Type=\"{RELS}/worksheet\" Target=\"worksheets/sheet{n}.xml\"/>");
        zip.add(&format!("xl/worksheets/sheet{n}.xml"), sheet(page).as_bytes(), true);
    }
    // A sheet's view belongs to the workbook's.
    let views = if pages.iter().any(|p| rtl_page(&p.blocks)) { "<bookViews><workbookView/></bookViews>" } else { "" };
    let styles = pages.len() + 1;
    let _ = write!(rels, "<Relationship Id=\"rId{styles}\" Type=\"{RELS}/styles\" Target=\"styles.xml\"/>");
    let parts = [
        (
            "[Content_Types].xml",
            format!(
                "{HEAD}<Types xmlns=\"{PACKAGE}/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"{TYPES}.sheet.main+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"{TYPES}.styles+xml\"/>{types}</Types>"
            ),
        ),
        (
            "_rels/.rels",
            format!(
                "{HEAD}<Relationships xmlns=\"{PACKAGE}/relationships\"><Relationship Id=\"rId1\" Type=\"{RELS}/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"
            ),
        ),
        ("xl/workbook.xml", format!("{HEAD}<workbook xmlns=\"{MAIN}\" xmlns:r=\"{RELS}\">{views}<sheets>{sheets}</sheets></workbook>")),
        ("xl/_rels/workbook.xml.rels", format!("{HEAD}<Relationships xmlns=\"{PACKAGE}/relationships\">{rels}</Relationships>")),
        (
            "xl/styles.xml",
            format!(
                "{HEAD}<styleSheet xmlns=\"{MAIN}\"><fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Arial\"/></font><font><b/><sz val=\"11\"/><name val=\"Arial\"/></font></fonts><fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills><borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs><cellXfs count=\"4\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/><xf numFmtId=\"2\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/><xf numFmtId=\"2\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyNumberFormat=\"1\"/></cellXfs></styleSheet>"
            ),
        ),
    ];
    for (name, xml) in parts {
        zip.add(name, xml.as_bytes(), true);
    }
    zip.finish()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn columns_count_past_z() {
        assert_eq!([0, 25, 26, 51, 52, 701, 702].map(column), ["A", "Z", "AA", "AZ", "BA", "ZZ", "AAA"]);
    }

    #[test]
    fn only_a_plain_number_is_one() {
        assert_eq!(number(" 1250 "), Some(("1250", 0)));
        assert_eq!(number("-3.5"), Some(("-3.5", 1)));
        assert_eq!(number("12.50"), Some(("12.50", 2)));
        assert_eq!(number("0"), Some(("0", 0)));
        for text in ["", "-", "1,234", "01012345678", "3.", ".5", "1.500", "1e5", "5%", "2026-12-29", "١٢", "1234567890123456"] {
            assert_eq!(number(text), None, "{text}");
        }
    }

    #[test]
    fn a_row_places_cells_after_a_wide_one_and_keeps_text_safe() {
        let mut s = Sheet::default();
        s.row(&[("Totals & <sums>\u{1}", true, 2), ("12.50", false, 1), ("", false, 1), ("=1+1", false, 1)], true);
        let xml = s.finish(false);
        assert!(xml.contains("<c r=\"A1\" s=\"1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">Totals &amp; &lt;sums&gt;</t>"), "{xml}");
        assert!(xml.contains("<c r=\"C1\" s=\"2\"><v>12.50</v></c>"), "{xml}");
        assert!(!xml.contains("r=\"D1\""), "{xml}");
        // text, never a formula
        assert!(xml.contains("<c r=\"E1\" s=\"0\" t=\"inlineStr\"><is><t xml:space=\"preserve\">=1+1</t>"), "{xml}");
        assert!(xml.contains("<mergeCell ref=\"A1:B1\"/>"), "{xml}");
    }
}
