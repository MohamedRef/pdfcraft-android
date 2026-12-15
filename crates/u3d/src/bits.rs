//! The U3D bit stream [ECMA-363 4th ed. 10.2, Annex A]: raw little-endian values read LSB first,
//! and "compressed" values from an adaptive arithmetic coder with static and dynamic contexts.
//!
//! The decoder follows the reference implementation (Intel's U3D sample software, Apache 2.0,
//! `CIFXBitStreamX` and `IFXHistogramDynamic`) to the bit, including its corner cases, because
//! an encoder written against it decides what every file holds.

use crate::U3dError;

/// Contexts above this read with a static, uniform histogram of `context - STATIC_FULL` symbols.
const STATIC_FULL: u32 = 0x400;
/// Contexts at or above this, and context 0, are not compressed at all.
const MAX_RANGE: u32 = STATIC_FULL + 0x3FFF;
/// A dynamic histogram halves its counts once its total reaches this.
const ELEPHANT: u32 = 0x1FFF;
/// The largest symbol a dynamic histogram keeps; larger ones are coded but never counted.
const MAX_SYMBOL: u32 = 0xFFFF;

const HALF: u32 = 0x8000;
const QUARTER: u32 = 0x4000;

/// The static context for `n` equally likely values `0..n`.
#[must_use]
pub(crate) fn static_context(n: u32) -> u32 {
    STATIC_FULL.saturating_add(n)
}

/// One block's data, read as the reference decoder reads it: past the end every bit is zero.
pub(crate) struct BitReader<'a> {
    data: &'a [u8],
    /// Read position in bits.
    pos: u64,
    high: u32,
    low: u32,
    underflow: u32,
    /// Dynamic histograms by context.
    contexts: Vec<Option<Histogram>>,
    /// The file's profile turned compression off: compressed values are raw.
    no_compression: bool,
}

impl<'a> BitReader<'a> {
    pub(crate) fn new(data: &'a [u8], no_compression: bool) -> Self {
        BitReader { data, pos: 0, high: 0xFFFF, low: 0, underflow: 0, contexts: Vec::new(), no_compression }
    }

    /// Whether every bit so far came from the block (an overrun reads zeros, as the reference does,
    /// but a value that needed them is not to be trusted).
    pub(crate) fn overrun(&self) -> bool {
        self.pos > (self.data.len() as u64) * 8
    }

    /// The read position in whole bytes (meaningful while only raw values were read).
    pub(crate) fn byte_pos(&self) -> usize {
        usize::try_from(self.pos.div_ceil(8)).unwrap_or(usize::MAX)
    }

    fn bit_at(&self, pos: u64) -> u32 {
        let byte = usize::try_from(pos >> 3).ok().and_then(|i| self.data.get(i)).copied().unwrap_or(0);
        u32::from((byte >> (pos & 7)) & 1)
    }

    /// `n` (at most 32) raw bits, the first read as the least significant.
    fn raw_bits(&mut self, n: u32) -> u32 {
        let mut v = 0u32;
        for i in 0..n {
            v |= self.bit_at(self.pos + u64::from(i)) << i;
        }
        self.pos += u64::from(n);
        v
    }

    pub(crate) fn u8(&mut self) -> Result<u8, U3dError> {
        if self.high == 0xFFFF && self.low == 0 && self.underflow == 0 {
            // The coder is idle, so a byte takes exactly eight raw bits.
            return Ok(self.raw_bits(8) as u8);
        }
        let symbol = self.static_symbol(256)?;
        // The coder codes a byte's bits in reverse order.
        Ok(((symbol - 1) as u8).reverse_bits())
    }

    pub(crate) fn u16(&mut self) -> Result<u16, U3dError> {
        let lo = u16::from(self.u8()?);
        let hi = u16::from(self.u8()?);
        Ok(lo | hi << 8)
    }

    pub(crate) fn u32(&mut self) -> Result<u32, U3dError> {
        let lo = u32::from(self.u16()?);
        let hi = u32::from(self.u16()?);
        Ok(lo | hi << 16)
    }

    pub(crate) fn u64(&mut self) -> Result<u64, U3dError> {
        let lo = u64::from(self.u32()?);
        let hi = u64::from(self.u32()?);
        Ok(lo | hi << 32)
    }

    pub(crate) fn f32(&mut self) -> Result<f32, U3dError> {
        Ok(f32::from_bits(self.u32()?))
    }

    pub(crate) fn f64(&mut self) -> Result<f64, U3dError> {
        Ok(f64::from_bits(self.u64()?))
    }

    /// A string: a `u16` length, then that many bytes, read as UTF-8 with bad bytes replaced.
    pub(crate) fn string(&mut self) -> Result<String, U3dError> {
        let len = self.u16()?;
        let mut bytes = Vec::with_capacity(usize::from(len));
        for _ in 0..len {
            bytes.push(self.u8()?);
        }
        Ok(String::from_utf8_lossy(&bytes).into_owned())
    }

    /// A compressed `u32` in `context`.
    pub(crate) fn cu32(&mut self, context: u32) -> Result<u32, U3dError> {
        if self.no_compression || context == 0 || context >= MAX_RANGE {
            return self.u32();
        }
        let symbol = self.symbol(context)?;
        if symbol != 0 {
            return Ok(symbol - 1);
        }
        let value = self.u32()?;
        self.count_escaped(context, value);
        Ok(value)
    }

    /// A compressed `u16` in `context`.
    pub(crate) fn cu16(&mut self, context: u32) -> Result<u16, U3dError> {
        if self.no_compression || context == 0 || context >= MAX_RANGE {
            return self.u16();
        }
        let symbol = self.symbol(context)?;
        if symbol != 0 {
            return Ok((symbol - 1) as u16);
        }
        let value = self.u16()?;
        self.count_escaped(context, u32::from(value));
        Ok(value)
    }

    /// A compressed `u8` in `context`.
    pub(crate) fn cu8(&mut self, context: u32) -> Result<u8, U3dError> {
        if self.no_compression || context == 0 || context >= MAX_RANGE {
            return self.u8();
        }
        let symbol = self.symbol(context)?;
        if symbol != 0 {
            return Ok((symbol - 1) as u8);
        }
        let value = self.u8()?;
        self.count_escaped(context, u32::from(value));
        Ok(value)
    }

    /// After an escape the dynamic histogram learns the value that followed it raw.
    fn count_escaped(&mut self, context: u32, value: u32) {
        if context <= STATIC_FULL {
            self.histogram(context).add(value.wrapping_add(1));
        }
    }

    fn symbol(&mut self, context: u32) -> Result<u32, U3dError> {
        if context > STATIC_FULL { self.static_symbol(context - STATIC_FULL) } else { self.dynamic_symbol(context) }
    }

    fn histogram(&mut self, context: u32) -> &mut Histogram {
        let i = context as usize;
        if i >= self.contexts.len() {
            self.contexts.resize_with(i + 1, || None);
        }
        self.contexts[i].get_or_insert_with(Histogram::new)
    }

    /// The coder's next 16 bits of code: the next bit, then 15 more past the pending underflow
    /// bits, most significant first. The position does not move.
    fn code(&self) -> u32 {
        let start = self.pos + 1 + u64::from(self.underflow);
        (start..start + 15).fold(self.bit_at(self.pos), |code, p| code << 1 | self.bit_at(p))
    }

    /// The cumulative frequency the code points at, out of `total`.
    fn target(&self, total: u32) -> Result<u32, U3dError> {
        let code = self.code();
        let range = u64::from(self.high + 1 - self.low);
        let offset = u64::from(code).checked_sub(u64::from(self.low)).ok_or(U3dError::Coder)?;
        let target = (u64::from(total) * (1 + offset) - 1) / range;
        u32::try_from(target).map_err(|_| U3dError::Coder)
    }

    /// A symbol `1..=n` of the static context with `n` symbols.
    fn static_symbol(&mut self, n: u32) -> Result<u32, U3dError> {
        if n == 0 {
            return Err(U3dError::Coder);
        }
        let target = self.target(n)?;
        if target >= n {
            return Err(U3dError::Coder);
        }
        self.narrow(target, 1, n);
        Ok(target + 1)
    }

    fn dynamic_symbol(&mut self, context: u32) -> Result<u32, U3dError> {
        let total = self.histogram(context).total;
        let target = self.target(total)?;
        let hist = self.histogram(context);
        let symbol = hist.symbol_at(target);
        let cum = hist.cumulative(symbol);
        let freq = hist.freq(symbol);
        if freq == 0 || cum + freq > total {
            return Err(U3dError::Coder);
        }
        hist.add(symbol);
        self.narrow(cum, freq, total);
        Ok(symbol)
    }

    /// Narrows the coder's interval to the symbol at `cum` with `freq` out of `total`, and
    /// consumes the bits that settles [Annex A].
    fn narrow(&mut self, cum: u32, freq: u32, total: u32) {
        let range = u64::from(self.high + 1 - self.low);
        let low = u64::from(self.low);
        let mut high = (low + range * u64::from(cum + freq) / u64::from(total) - 1) as u32;
        let mut low = (low + range * u64::from(cum) / u64::from(total)) as u32;
        let mut bits = 0u32;
        while (high & HALF) == (low & HALF) {
            low = (low & 0x7FFF) << 1;
            high = (high & 0x7FFF) << 1 | 1;
            bits += 1;
        }
        if bits > 0 {
            bits += self.underflow;
            self.underflow = 0;
        }
        while low & QUARTER != 0 && high & QUARTER == 0 {
            low = (low & 0x3FFF) << 1;
            high = (high & 0x3FFF) << 1 | 1 | HALF;
            self.underflow += 1;
        }
        self.low = low;
        self.high = high;
        self.pos += u64::from(bits);
    }
}

/// An adaptive frequency table: symbol 0 (the escape) starts at 1, each coded symbol counts one
/// more, and the whole table halves once the total reaches [`ELEPHANT`].
struct Histogram {
    counts: Vec<u32>,
    /// Fenwick tree over `counts`, 1-based.
    tree: Vec<u32>,
    total: u32,
}

impl Histogram {
    fn new() -> Self {
        let mut h = Histogram { counts: vec![0; 64], tree: vec![0; 65], total: 0 };
        h.bump(0);
        h
    }

    fn freq(&self, symbol: u32) -> u32 {
        self.counts.get(symbol as usize).copied().unwrap_or(0)
    }

    /// The counts of every symbol below `symbol`.
    fn cumulative(&self, symbol: u32) -> u32 {
        let mut i = (symbol as usize).min(self.counts.len());
        let mut sum = 0;
        while i > 0 {
            sum += self.tree[i];
            i &= i - 1;
        }
        sum
    }

    /// The largest symbol whose cumulative count is at most `target`, or 0 past the total.
    fn symbol_at(&self, target: u32) -> u32 {
        if target >= self.total {
            return 0;
        }
        let n = self.counts.len();
        let mut pos = 0usize;
        let mut rest = target;
        let mut step = n.next_power_of_two();
        while step > 0 {
            let next = pos + step;
            if next <= n && self.tree[next] <= rest {
                pos = next;
                rest -= self.tree[next];
            }
            step >>= 1;
        }
        pos as u32
    }

    fn add(&mut self, symbol: u32) {
        if symbol > MAX_SYMBOL {
            return;
        }
        if self.total >= ELEPHANT {
            for c in &mut self.counts {
                *c >>= 1;
            }
            self.counts[0] += 1;
            self.rebuild();
        }
        self.bump(symbol as usize);
    }

    fn bump(&mut self, symbol: usize) {
        if symbol >= self.counts.len() {
            let len = (symbol + 100).next_power_of_two();
            self.counts.resize(len, 0);
            self.rebuild();
        }
        self.counts[symbol] += 1;
        self.total += 1;
        let mut i = symbol + 1;
        while i < self.tree.len() {
            self.tree[i] += 1;
            i += i & i.wrapping_neg();
        }
    }

    fn rebuild(&mut self) {
        let n = self.counts.len();
        self.tree = vec![0; n + 1];
        self.total = 0;
        for (i, &c) in self.counts.iter().enumerate() {
            self.total += c;
            let mut j = i + 1;
            while j <= n {
                self.tree[j] += c;
                j += j & j.wrapping_neg();
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn raw_bytes_read_while_the_coder_is_idle() {
        let mut r = BitReader::new(&[0x34, 0x12, 0x78, 0x56, 3, 0, b'a', b'b', b'c'], false);
        assert_eq!(r.u32().ok(), Some(0x5678_1234));
        assert_eq!(r.string().ok().as_deref(), Some("abc"));
        assert!(!r.overrun());
        assert_eq!(r.u8().ok(), Some(0));
        assert!(r.overrun());
    }

    #[test]
    fn histogram_finds_symbols_by_cumulative_count() {
        let mut h = Histogram::new();
        for s in [3, 3, 3, 7] {
            h.add(s);
        }
        // counts: 0:1, 3:3, 7:1 → cumulative 0,1,1,1,4,4,4,4,5
        assert_eq!(h.total, 5);
        assert_eq!(h.cumulative(3), 1);
        assert_eq!(h.cumulative(7), 4);
        assert_eq!(h.symbol_at(0), 0);
        assert_eq!(h.symbol_at(1), 3);
        assert_eq!(h.symbol_at(3), 3);
        assert_eq!(h.symbol_at(4), 7);
        assert_eq!(h.symbol_at(5), 0);
        h.add(500);
        assert_eq!(h.freq(500), 1);
        assert_eq!(h.cumulative(501), 6);
    }

    #[test]
    fn histogram_halves_at_the_elephant() {
        let mut h = Histogram::new();
        for _ in 0..ELEPHANT - 1 {
            h.add(2);
        }
        assert_eq!(h.total, ELEPHANT);
        h.add(2);
        // 0: 1>>1 + 1 = 1, 2: 8190>>1 = 4095, then +1.
        assert_eq!((h.freq(0), h.freq(2), h.total), (1, 4096, 4097));
    }
}
