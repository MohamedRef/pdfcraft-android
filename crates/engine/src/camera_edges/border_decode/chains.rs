use super::super::border_refine::blur_for_edges;
use super::lines::{Line, split_lines};

const ANCHOR: u8 = 1;
const VISITED: u8 = 2;
struct Trace {
    w: usize,
    h: usize,
    magnitude: Vec<u16>,
    raw: Vec<u16>,
    tangent: Vec<u8>,
    marks: Vec<u8>,
    contours: Vec<Vec<usize>>,
    intervals: i32,
}
#[derive(Default, Copy, Clone)]
struct Run {
    start: usize,
    step: isize,
    children: Option<[usize; 2]>,
    longest: Option<usize>,
    offset: usize,
    length: usize,
    path_length: usize,
}

fn gradient(pixels: &[u8], w: usize, h: usize, mut tangent: Option<&mut [u8]>) -> Vec<u16> {
    let mut out = vec![0; pixels.len()];
    for y in 1..h - 1 {
        for x in 1..w - 1 {
            let i = y * w + x;
            let v = |j| i32::from(pixels[j]);
            let diagonal = v(i + w + 1) - v(i - w - 1);
            let anti = v(i - w + 1) - v(i + w - 1);
            let gx = (diagonal + anti + v(i + 1) - v(i - 1)).abs();
            let gy = (diagonal - anti + v(i + w) - v(i - w)).abs();
            out[i] = (gx + gy) as u16;
            if let Some(t) = tangent.as_deref_mut() {
                t[i] = if gx >= gy { 1 } else { 2 };
            }
        }
    }
    out
}
impl Trace {
    fn from_mask(mask: &[u8], w: usize, h: usize) -> Option<Self> {
        let blurred = blur_for_edges(mask, w, h)?;
        let mut tangent = vec![0; mask.len()];
        let mut magnitude = gradient(&blurred, w, h, Some(&mut tangent));
        let raw = gradient(mask, w, h, None);
        magnitude[..w].fill(10);
        magnitude[(h - 1) * w..].fill(10);
        for row in magnitude.chunks_exact_mut(w) {
            row[0] = 10;
            row[w - 1] = 10;
        }
        Some(Self { w, h, magnitude, raw, tangent, marks: vec![0; mask.len()], contours: Vec::new(), intervals: 0 })
    }
    fn anchors(&mut self) -> Vec<usize> {
        let mut anchors = Vec::new();
        for y in 2..self.h - 2 {
            for x in 2..self.w - 2 {
                let p = y * self.w + x;
                let d = if self.tangent[p] == 1 { 1 } else { self.w };
                let g = self.magnitude[p];
                if g >= 11 && g >= self.magnitude[p - d] + 3 && g >= self.magnitude[p + d] + 3 {
                    self.marks[p] = ANCHOR;
                    anchors.push(p);
                }
            }
        }
        // Stable scanline order for anchors of equal magnitude.
        anchors.sort_by_key(|&p| std::cmp::Reverse(self.magnitude[p]));
        anchors
    }
    fn next(&self, p: usize, step: isize, normal: usize) -> usize {
        let ahead = p.wrapping_add_signed(step);
        let low = ahead - normal;
        let high = ahead + normal;
        let (first, second) = if step < 0 { (low, high) } else { (high, low) };
        for i in [ahead, first, second] {
            if self.marks[i] != 0 {
                return i;
            }
        }
        if self.magnitude[ahead] >= self.magnitude[low] && self.magnitude[ahead] >= self.magnitude[high] {
            ahead
        } else if self.magnitude[low] > self.magnitude[high] {
            low
        } else {
            high
        }
    }
    fn fork(runs: &mut Vec<Run>, parent: usize, p: usize, axis: isize, pending: &mut Vec<usize>) {
        let pos = runs.len();
        let neg = pos + 1;
        runs.extend([Run { start: p, step: axis, ..Run::default() }, Run { start: p, step: -axis, ..Run::default() }]);
        runs[parent].children = Some([neg, pos]);
        pending.extend([pos, neg]);
    }
    fn adjacent(&self, a: usize, b: usize) -> bool {
        (a % self.w).abs_diff(b % self.w) <= 1 && (a / self.w).abs_diff(b / self.w) <= 1
    }
    fn append(&self, contour: &mut Vec<usize>, samples: &[usize], run: &mut Run, reverse: bool, skip: usize) {
        let n = std::mem::take(&mut run.length);
        if n <= skip {
            return;
        }
        let len = n - skip;
        let at = |i: usize| if reverse { samples[run.offset + n - skip - 1 - i] } else { samples[run.offset + skip + i] };
        while contour.len() >= 2 && self.adjacent(at(0), contour[contour.len() - 2]) {
            contour.pop();
        }
        let drop_first = len > 1 && contour.last().is_some_and(|&v| self.adjacent(at(1), v));
        contour.extend((usize::from(drop_first)..len).map(at));
    }
    fn save(&mut self, mut contour: Vec<usize>, skip: bool) {
        if skip {
            contour.remove(0);
        }
        if contour.is_empty() {
            return;
        }
        let n = contour.len() as i32;
        self.intervals = self.intervals.wrapping_add(n.wrapping_mul(n - 1) / 2);
        self.contours.push(contour);
    }
    fn trace_tree(&mut self, seed: usize) {
        let mut runs = vec![Run::default()];
        let mut pending = Vec::new();
        let mut processed = Vec::new();
        let mut samples = Vec::new();
        let mut fresh = 0;
        Self::fork(&mut runs, 0, seed, if self.tangent[seed] == 1 { self.w as isize } else { 1 }, &mut pending);
        while let Some(id) = pending.pop() {
            processed.push(id);
            let mut p = runs[id].start;
            let step = runs[id].step;
            let normal = if step.unsigned_abs() == 1 { self.w } else { 1 };
            fresh += usize::from(self.marks[p] != VISITED);
            runs[id].offset = samples.len();
            loop {
                samples.push(p);
                self.marks[p] = VISITED;
                for i in [p - normal, p + normal] {
                    if self.marks[i] == ANCHOR {
                        self.marks[i] = 0;
                    }
                }
                let next = self.next(p, step, normal);
                if self.marks[next] == VISITED || self.magnitude[next] < 11 {
                    break;
                }
                if self.tangent[next] != self.tangent[p] {
                    Self::fork(&mut runs, id, next, normal as isize, &mut pending);
                    break;
                }
                p = next;
            }
            runs[id].length = samples.len() - runs[id].offset;
        }
        if samples.len() - fresh < 10 {
            for p in samples {
                self.marks[p] = 0;
            }
            return;
        }
        for &id in processed.iter().rev() {
            let longest = runs[id].children.map(|[neg, pos]| if runs[neg].path_length >= runs[pos].path_length { neg } else { pos });
            runs[id].longest = longest;
            runs[id].path_length = runs[id].length + longest.map_or(0, |x| runs[x].path_length);
        }
        let [neg, pos] = runs[0].children.unwrap_or([0, 0]);
        let mut reverse = Vec::new();
        let mut contour = Vec::new();
        let mut it = Some(pos);
        while let Some(id) = it {
            reverse.push(id);
            it = runs[id].longest;
        }
        while let Some(id) = reverse.pop() {
            self.append(&mut contour, &samples, &mut runs[id], true, 0);
        }
        if runs[neg].path_length > 1 {
            let mut it = Some(neg);
            while let Some(id) = it {
                it = runs[id].longest;
                self.append(&mut contour, &samples, &mut runs[id], false, usize::from(id == neg));
            }
        }
        let skip = contour.len() > 1 && self.adjacent(contour[1], contour[contour.len() - 1]);
        self.save(contour, skip);
        for &start in &processed[1..] {
            if runs[start].length <= 1 || runs[start].path_length < 10 {
                continue;
            }
            let mut extra = Vec::new();
            let mut it = Some(start);
            while let Some(id) = it {
                it = runs[id].longest;
                self.append(&mut extra, &samples, &mut runs[id], false, 0);
            }
            self.save(extra, false);
        }
    }
    fn validate(&mut self) -> Vec<Line> {
        let mut tail = [0f64; 1532];
        for y in 1..self.h - 1 {
            for x in 1..self.w - 1 {
                tail[self.raw[y * self.w + x] as usize] += 1.;
            }
        }
        let mut sum = 0.;
        let scale = 1. / ((self.w - 2) * (self.h - 2)) as f64;
        for t in tail.iter_mut().rev() {
            sum += *t;
            *t = sum * scale;
        }
        self.marks.fill(0);
        for contour in &self.contours {
            if contour.len() < 10 {
                continue;
            }
            let mut spans = vec![(0, contour.len())];
            while let Some((start, stop)) = spans.pop() {
                let mut weakest = start;
                for i in start + 1..stop {
                    if self.raw[contour[i]] < self.raw[contour[weakest]] {
                        weakest = i;
                    }
                }
                let m = self.raw[contour[weakest]];
                let mut nfa = f64::from(self.intervals);
                for _ in 0..((stop - start) as f64 / 2.25) as usize {
                    if nfa <= 1. {
                        break;
                    }
                    nfa *= tail[m as usize];
                }
                if nfa <= 1. {
                    for &p in &contour[start..stop] {
                        self.marks[p] = VISITED;
                    }
                } else {
                    let mut a = weakest;
                    let mut b = weakest + 1;
                    while a > start && self.raw[contour[a - 1]] == m {
                        a -= 1;
                    }
                    while b < stop && self.raw[contour[b]] == m {
                        b += 1;
                    }
                    if a - start >= 10 {
                        spans.push((start, a));
                    }
                    if stop - b >= 10 {
                        spans.push((b, stop));
                    }
                }
            }
        }
        let mut lines = Vec::new();
        for contour in &self.contours {
            for run in contour.split(|&p| self.marks[p] == 0) {
                if run.len() > 40 {
                    split_lines(&run[..run.len() - 1], self.w, &mut lines);
                }
            }
        }
        lines
    }
}
pub(super) fn lines(mask: &[u8], w: usize, h: usize, book: bool) -> Vec<Line> {
    if w < 5 || h < 5 {
        return Vec::new();
    }
    let Some(mut trace) = Trace::from_mask(mask, w, h) else { return Vec::new() };
    for p in trace.anchors() {
        if trace.marks[p] == ANCHOR {
            trace.trace_tree(p);
        }
    }
    if book {
        let mut lines = Vec::new();
        for run in &trace.contours {
            if run.len() >= w.min(h) / 2 {
                split_lines(run, w, &mut lines);
            }
        }
        lines
    } else {
        trace.validate()
    }
}
