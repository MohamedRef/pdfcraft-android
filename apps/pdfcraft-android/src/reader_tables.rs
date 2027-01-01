//! Tables for Reading mode: the cells a page's ruled lines draw, with the page's own text in them.
//!
//! The cells are those `pdfcraft_export::grids` finds, as the exports do; here they take the page's
//! own glyphs, so a cell that holds several styles reads as one.

use std::collections::BTreeSet;

use pdfcraft_export::GridCell;
use pdfcraft_render::text::PageText;

use crate::{ReaderCell, ReaderTable};

/// `cells` with their text, or `None` for lines that hold too little text to be a table: a
/// chart's grid, or a frame around something else.
pub fn table(text: &PageText, cells: Vec<GridCell>) -> Option<ReaderTable> {
    let mut lines: Vec<Vec<(usize, usize)>> = vec![Vec::new(); cells.len()];
    let mut heights = Vec::new();
    let mut last = 0;
    for (i, g) in text.glyphs.iter().enumerate() {
        let (x, y) = ((g.rect[0] + g.rect[2]) / 2.0, (g.rect[1] + g.rect[3]) / 2.0);
        let inside = |c: &GridCell| c.rect[0] <= x && x <= c.rect[2] && c.rect[1] <= y && y <= c.rect[3];
        let at = if cells.get(last).is_some_and(inside) { Some(last) } else { cells.iter().position(inside) };
        let Some(at) = at else { continue };
        let Some(own) = lines.get_mut(at) else { continue };
        heights.push(g.rect[3] - g.rect[1]);
        match own.last_mut() {
            Some((from, to)) if *to == i && text.line_of.get(*from) == text.line_of.get(i) => *to = i + 1,
            _ => own.push((i, i + 1)),
        }
        last = at;
    }
    heights.sort_by(f32::total_cmp);
    let text_height = *heights.get(heights.len() / 2)?;
    let cells: Vec<ReaderCell> = cells
        .into_iter()
        .zip(lines)
        .map(|(c, own)| ReaderCell {
            row: c.row as u32,
            col: c.col as u32,
            rows: c.rows as u32,
            cols: c.cols as u32,
            left: c.rect[0],
            top: c.rect[1],
            right: c.rect[2],
            bottom: c.rect[3],
            lines: own.into_iter().filter_map(|(from, to)| crate::reader_line(text, from, to, c.rect)).collect(),
        })
        .collect();
    let filled: Vec<&ReaderCell> = cells.iter().filter(|c| !c.lines.is_empty()).collect();
    let different = |f: fn(&ReaderCell) -> u32| filled.iter().map(|c| f(c)).collect::<BTreeSet<_>>().len() >= 2;
    (filled.len() * 3 >= cells.len() && different(|c| c.row) && different(|c| c.col)).then_some(ReaderTable { cells, text_height })
}

#[cfg(test)]
mod tests {
    #![allow(clippy::unwrap_used, clippy::panic, clippy::indexing_slicing)]
    use super::*;
    use pdfcraft_export::grids;
    use pdfcraft_render::text::TextGlyph;

    fn across(y: f32, x0: f32, x1: f32) -> [f32; 4] {
        [x0, y, x1, y]
    }
    fn down(x: f32, y0: f32, y1: f32) -> [f32; 4] {
        [x, y0, x, y1]
    }
    /// Every cell of `xs` by `ys` with its own four sides, as a browser prints a table.
    fn boxed(xs: &[f32], ys: &[f32]) -> Vec<[f32; 4]> {
        let mut out = Vec::new();
        for x in xs.windows(2) {
            for y in ys.windows(2) {
                out.extend([across(y[0], x[0], x[1]), across(y[1] + 0.7, x[0], x[1]), down(x[0], y[0], y[1]), down(x[1] + 0.7, y[0], y[1])]);
            }
        }
        out
    }
    fn page(words: &[(&str, f32, f32)]) -> PageText {
        let mut t = PageText::default();
        for (line, (word, x, y)) in words.iter().enumerate() {
            for (i, c) in word.chars().enumerate() {
                let (x, y) = (x + i as f32 * 5.0, *y);
                let [a, b, c1, d] = [[x, y + 10.0], [x + 5.0, y + 10.0], [x + 5.0, y], [x, y]];
                t.glyphs.push(TextGlyph { text: c.to_string(), rect: [x, y, x + 5.0, y + 10.0], quad: [a, b, c1, d], direction: [1.0, 0.0] });
                t.line_of.push(line as u32);
                t.space_before.push(false);
            }
        }
        t
    }

    #[test]
    fn each_cell_gets_its_own_lines_whatever_order_the_page_draws_them_in() {
        let cells = grids(&boxed(&[0.0, 50.0, 200.0], &[0.0, 20.0, 60.0])).remove(0);
        let t = table(
            &page(&[("No", 5.0, 5.0), ("1", 5.0, 25.0), ("Name", 55.0, 5.0), ("first", 55.0, 25.0), ("second", 55.0, 40.0), ("under", 5.0, 80.0)]),
            cells,
        )
        .unwrap();
        let lines: Vec<Vec<&str>> = t.cells.iter().map(|c| c.lines.iter().map(|l| l.text.as_str()).collect()).collect();
        assert_eq!(lines, [vec!["No"], vec!["Name"], vec!["1"], vec!["first", "second"]]);
    }

    #[test]
    fn a_chart_grid_with_hardly_any_text_is_no_table() {
        let cells = grids(&boxed(&[0.0, 50.0, 100.0, 150.0], &[0.0, 50.0, 100.0, 150.0])).remove(0);
        assert!(table(&page(&[("a", 5.0, 5.0), ("b", 60.0, 60.0)]), cells).is_none());
    }
}
