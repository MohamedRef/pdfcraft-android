//! Tables for Reading mode: the cells a page's ruled lines draw, with the page's own text in them.
//!
//! The export's table finder (`pdfcraft_export`) goes by text that lines up, which breaks where one
//! cell holds several styles. The lines the page draws say where each cell is, so this goes by them.

use std::collections::BTreeSet;

use pdfcraft_render::text::PageText;

use crate::{ReaderCell, ReaderTable};

/// Lines this close (points) are one line: a cell's own edge and its neighbour's.
const NEAR: f32 = 2.0;
/// A rule at most this thick is a line, not a filled area.
const THICK: f32 = 3.0;
const MAX_COLS: usize = 24;
const MAX_ROWS: usize = 200;

#[derive(Debug, Clone, PartialEq)]
pub struct GridCell {
    pub row: usize,
    pub col: usize,
    pub rows: usize,
    pub cols: usize,
    /// Left, top, right, bottom in the page's view, in points.
    pub rect: [f32; 4],
}

/// The distinct positions among `at`, those within [`NEAR`] of the one before taken as one.
fn positions(mut at: Vec<f32>) -> Vec<f32> {
    at.sort_by(f32::total_cmp);
    let mut out: Vec<(f32, f32, usize)> = Vec::new(); // sum, last, count
    for x in at {
        match out.last_mut() {
            Some((sum, last, n)) if x - *last <= NEAR => (*sum, *last, *n) = (*sum + x, x, *n + 1),
            _ => out.push((x, x, 1)),
        }
    }
    out.into_iter().map(|(sum, _, n)| sum / n as f32).collect()
}

/// Whether `spans` (from, to) together cover `from`..`to`, up to [`NEAR`] at each joint.
fn covers(mut spans: Vec<[f32; 2]>, from: f32, to: f32) -> bool {
    spans.sort_by(|a, b| a[0].total_cmp(&b[0]));
    let mut at = from + NEAR;
    for [a, b] in spans {
        if a > at {
            break;
        }
        at = at.max(b + NEAR);
    }
    at >= to
}

fn root(of: &mut [usize], mut i: usize) -> usize {
    while of[i] != i {
        of[i] = of[of[i]];
        i = of[i];
    }
    i
}

/// The tables that `rules` (left, top, right, bottom; y down) draw: groups of lines that touch
/// and divide their area into at least two rows and two columns of rectangular cells.
pub fn grids(rules: &[[f32; 4]]) -> Vec<Vec<GridCell>> {
    let rules: Vec<[f32; 4]> = rules.iter().copied().filter(|r| ((r[2] - r[0]) <= THICK) != ((r[3] - r[1]) <= THICK)).collect();
    let mut order: Vec<usize> = (0..rules.len()).collect();
    order.sort_by(|a, b| rules[*a][1].total_cmp(&rules[*b][1]));
    let mut of: Vec<usize> = (0..rules.len()).collect();
    for (n, &i) in order.iter().enumerate() {
        for &j in &order[n + 1..] {
            if rules[j][1] > rules[i][3] + NEAR {
                break;
            }
            if rules[j][0] <= rules[i][2] + NEAR && rules[i][0] <= rules[j][2] + NEAR {
                let (a, b) = (root(&mut of, i), root(&mut of, j));
                of[a] = b;
            }
        }
    }
    let mut groups: Vec<(usize, Vec<[f32; 4]>)> = Vec::new();
    let mut slot = vec![usize::MAX; rules.len()];
    for i in order {
        let r = root(&mut of, i);
        if slot[r] == usize::MAX {
            slot[r] = groups.len();
            groups.push((r, Vec::new()));
        }
        groups[slot[r]].1.push(rules[i]);
    }
    groups.iter().filter_map(|(_, g)| grid(g)).collect()
}

fn grid(rules: &[[f32; 4]]) -> Option<Vec<GridCell>> {
    let (down, across): (Vec<[f32; 4]>, Vec<[f32; 4]>) = rules.iter().partition(|r| r[2] - r[0] <= THICK);
    let xs = positions(down.iter().map(|r| (r[0] + r[2]) / 2.0).chain(across.iter().flat_map(|r| [r[0], r[2]])).collect());
    let ys = positions(across.iter().map(|r| (r[1] + r[3]) / 2.0).chain(down.iter().flat_map(|r| [r[1], r[3]])).collect());
    let (cols, rows) = (xs.len().checked_sub(1)?, ys.len().checked_sub(1)?);
    if !(2..=MAX_COLS).contains(&cols) || !(2..=MAX_ROWS).contains(&rows) {
        return None;
    }
    // For each inside line, where it is drawn.
    let on_x: Vec<Vec<[f32; 2]>> =
        xs.iter().map(|x| down.iter().filter(|r| ((r[0] + r[2]) / 2.0 - x).abs() <= NEAR).map(|r| [r[1], r[3]]).collect()).collect();
    let on_y: Vec<Vec<[f32; 2]>> =
        ys.iter().map(|y| across.iter().filter(|r| ((r[1] + r[3]) / 2.0 - y).abs() <= NEAR).map(|r| [r[0], r[2]]).collect()).collect();
    // Squares with no line between them are one cell.
    let mut of: Vec<usize> = (0..rows * cols).collect();
    for r in 0..rows {
        for c in 0..cols {
            let here = r * cols + c;
            if c + 1 < cols && !covers(on_x[c + 1].clone(), ys[r], ys[r + 1]) {
                let (a, b) = (root(&mut of, here), root(&mut of, here + 1));
                of[a.max(b)] = a.min(b);
            }
            if r + 1 < rows && !covers(on_y[r + 1].clone(), xs[c], xs[c + 1]) {
                let (a, b) = (root(&mut of, here), root(&mut of, here + cols));
                of[a.max(b)] = a.min(b);
            }
        }
    }
    let mut cells: Vec<(usize, [usize; 4], usize)> = Vec::new(); // root, first row/col, last row/col, squares
    let mut slot = vec![usize::MAX; rows * cols];
    for i in 0..rows * cols {
        let (r, c, top) = (i / cols, i % cols, root(&mut of, i));
        if slot[top] == usize::MAX {
            slot[top] = cells.len();
            cells.push((top, [r, c, r, c], 0));
        }
        let (_, b, n) = &mut cells[slot[top]];
        *b = [b[0].min(r), b[1].min(c), b[2].max(r), b[3].max(c)];
        *n += 1;
    }
    // Lines that leave a cell which is no rectangle draw something else.
    if cells.iter().any(|(_, b, n)| (b[2] - b[0] + 1) * (b[3] - b[1] + 1) != *n) {
        return None;
    }
    let cells: Vec<GridCell> = cells
        .into_iter()
        .map(|(_, b, _)| GridCell {
            row: b[0],
            col: b[1],
            rows: b[2] - b[0] + 1,
            cols: b[3] - b[1] + 1,
            rect: [xs[b[1]], ys[b[0]], xs[b[3] + 1], ys[b[2] + 1]],
        })
        .collect();
    let starts = |f: fn(&GridCell) -> usize| cells.iter().map(f).collect::<std::collections::BTreeSet<_>>().len();
    (starts(|c| c.row) >= 2 && starts(|c| c.col) >= 2).then_some(cells)
}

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
            lines: own.into_iter().map(|(from, to)| text.text_of(from..to).trim().to_owned()).filter(|t| !t.is_empty()).collect(),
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
    fn places(cells: &[GridCell]) -> Vec<[usize; 4]> {
        cells.iter().map(|c| [c.row, c.col, c.rows, c.cols]).collect()
    }

    #[test]
    fn cells_drawn_with_their_own_sides_are_one_grid() {
        let found = grids(&boxed(&[50.0, 80.0, 200.0], &[100.0, 120.0, 160.0, 180.0]));
        assert_eq!(found.len(), 1);
        assert_eq!(places(&found[0]), [[0, 0, 1, 1], [0, 1, 1, 1], [1, 0, 1, 1], [1, 1, 1, 1], [2, 0, 1, 1], [2, 1, 1, 1]]);
    }

    #[test]
    fn two_tables_on_a_page_stay_two() {
        let mut rules = boxed(&[50.0, 80.0, 200.0], &[100.0, 120.0, 160.0]);
        rules.extend(boxed(&[50.0, 90.0, 200.0], &[300.0, 320.0, 360.0]));
        assert_eq!(grids(&rules).len(), 2);
    }

    #[test]
    fn a_missing_line_joins_its_two_cells() {
        // three rows, the first one across both columns
        let rules = [down(0.0, 0.0, 60.0), down(100.0, 0.0, 60.0), across(0.0, 0.0, 100.0), across(20.0, 0.0, 100.0), across(40.0, 0.0, 100.0), across(60.0, 0.0, 100.0), down(50.0, 20.0, 60.0)];
        assert_eq!(places(&grids(&rules)[0]), [[0, 0, 1, 2], [1, 0, 1, 1], [1, 1, 1, 1], [2, 0, 1, 1], [2, 1, 1, 1]]);
    }

    #[test]
    fn a_frame_a_rule_and_a_list_of_lines_are_no_table() {
        assert!(grids(&boxed(&[0.0, 100.0], &[0.0, 50.0])).is_empty());
        assert!(grids(&[across(10.0, 0.0, 100.0)]).is_empty());
        assert!(grids(&boxed(&[0.0, 100.0], &[0.0, 20.0, 40.0, 60.0])).is_empty());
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
        let t = table(&page(&[("No", 5.0, 5.0), ("1", 5.0, 25.0), ("Name", 55.0, 5.0), ("first", 55.0, 25.0), ("second", 55.0, 40.0), ("under", 5.0, 80.0)]), cells).unwrap();
        let lines: Vec<Vec<&str>> = t.cells.iter().map(|c| c.lines.iter().map(String::as_str).collect()).collect();
        assert_eq!(lines, [vec!["No"], vec!["Name"], vec!["1"], vec!["first", "second"]]);
    }

    #[test]
    fn a_chart_grid_with_hardly_any_text_is_no_table() {
        let cells = grids(&boxed(&[0.0, 50.0, 100.0, 150.0], &[0.0, 50.0, 100.0, 150.0])).remove(0);
        assert!(table(&page(&[("a", 5.0, 5.0), ("b", 60.0, 60.0)]), cells).is_none());
    }
}
