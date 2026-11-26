//! Match the index sorter used by the reference when several winners have equal scores.
//! Sorting only the winners changes their order when lower-scoring candidates are present.
enum Partition {
    Done,
    Continue(usize, usize),
    Split(usize),
}

struct Order<'a> {
    scores: &'a [f32],
    indices: Vec<usize>,
}
impl Order<'_> {
    fn less(&self, a: usize, b: usize) -> bool {
        self.scores[self.indices[a]] < self.scores[self.indices[b]]
    }
    fn samples(&mut self, p: &[usize]) -> bool {
        let mut moved = false;
        for i in 1..p.len() {
            let mut j = i;
            while j > 0 && self.less(p[j], p[j - 1]) {
                self.indices.swap(p[j], p[j - 1]);
                j -= 1;
                moved = true;
            }
        }
        moved
    }
    fn insert(&mut self, start: usize, end: usize, limited: bool) -> bool {
        if end - start < 2 {
            return true;
        }
        let sorted = (end - start).min(3);
        if sorted == 3 {
            self.samples(&[start, start + 1, start + 2]);
        } else if self.less(start + 1, start) {
            self.indices.swap(start, start + 1);
        }
        let mut changes = 0;
        for i in start + sorted..end {
            let key = self.indices[i];
            let mut j = i;
            while j > start && self.scores[key] < self.scores[self.indices[j - 1]] {
                self.indices[j] = self.indices[j - 1];
                j -= 1;
            }
            self.indices[j] = key;
            if limited && j != i {
                changes += 1;
                if changes == 8 {
                    return i + 1 == end;
                }
            }
        }
        true
    }
    fn partition(&mut self, start: usize, end: usize) -> Partition {
        let n = end - start;
        let mut pivot = start + n / 2;
        let mut moved =
            if n < 1000 { self.samples(&[start, pivot, end - 1]) } else { self.samples(&[start, start + n / 4, pivot, pivot + n / 4, end - 1]) };
        let mut low = start;
        let mut high = end - 1;
        if !self.less(start, pivot) {
            high -= 1;
            while high != start && !self.less(high, pivot) {
                high -= 1;
            }
            if high == start {
                low = start + 1;
                high = end - 1;
                if !self.less(start, high) {
                    while low < high && !self.less(start, low) {
                        low += 1;
                    }
                    if low == high {
                        return Partition::Done;
                    }
                    self.indices.swap(low, high);
                    low += 1;
                }
                if low == high {
                    return Partition::Done;
                }
                loop {
                    while !self.less(start, low) {
                        low += 1;
                    }
                    high -= 1;
                    while self.less(start, high) {
                        high -= 1;
                    }
                    if low >= high {
                        break;
                    }
                    self.indices.swap(low, high);
                    low += 1;
                }
                return Partition::Continue(low, end);
            }
            self.indices.swap(start, high);
            moved = true;
        }
        low += 1;
        if low < high {
            loop {
                while self.less(low, pivot) {
                    low += 1;
                }
                high -= 1;
                while !self.less(high, pivot) {
                    high -= 1;
                }
                if low > high {
                    break;
                }
                self.indices.swap(low, high);
                moved = true;
                if pivot == low {
                    pivot = high;
                }
                low += 1;
            }
        }
        if low != pivot && self.less(pivot, low) {
            self.indices.swap(low, pivot);
            moved = true;
        }
        if !moved {
            let a = self.insert(start, low, true);
            let b = self.insert(low + 1, end, true);
            if a && b {
                return Partition::Done;
            }
            if a {
                return Partition::Continue(low + 1, end);
            }
            if b {
                return Partition::Continue(start, low);
            }
        }
        Partition::Split(low)
    }
    fn sort(&mut self, mut start: usize, mut end: usize) {
        while end - start > 30 {
            let split = match self.partition(start, end) {
                Partition::Done => return,
                Partition::Continue(a, b) => {
                    start = a;
                    end = b;
                    continue;
                }
                Partition::Split(pivot) => pivot,
            };
            if split - start < end - split - 1 {
                self.sort(start, split);
                start = split + 1;
            } else {
                self.sort(split + 1, end);
                end = split;
            }
        }
        self.insert(start, end, false);
    }
}
pub(super) fn last(scores: &[f32]) -> Option<usize> {
    let mut order = Order { scores, indices: (0..scores.len()).collect() };
    order.sort(0, scores.len());
    order.indices.last().copied()
}
