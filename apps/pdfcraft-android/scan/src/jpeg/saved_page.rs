//! Saved scanner pages use a document quantization matrix and page-specific coefficient costs.
use super::page_coefficients::{self as dct, Block, Costs, Quant};
use super::{BitWriter, Tokens, ZIGZAG, codes_of, optimal_table, scaled_table, unpack};
use crate::ScanError;

const PAGE_Q: [u16; 64] = [
    16, 16, 16, 18, 25, 37, 56, 85, 16, 17, 20, 27, 34, 40, 53, 75, 16, 20, 24, 31, 43, 62, 91, 135, 18, 27, 31, 40, 53, 74, 106, 156, 25, 34, 43,
    53, 69, 94, 131, 189, 37, 40, 62, 74, 94, 124, 169, 238, 56, 53, 91, 106, 131, 169, 226, 311, 85, 75, 135, 156, 189, 238, 311, 418,
];

struct Plane {
    pixels: Vec<u8>,
    width: usize,
    height: usize,
}
impl Plane {
    fn new(width: usize, height: usize) -> Self {
        Self { pixels: vec![0; width * height], width, height }
    }
    fn row(&self, by: usize, white_quant: Option<i32>) -> Vec<Block> {
        (0..self.width.div_ceil(8))
            .map(|bx| {
                let mut raw = std::array::from_fn(|i| {
                    let y = (by * 8 + i / 8).min(self.height - 1);
                    let x = (bx * 8 + i % 8).min(self.width - 1);
                    i16::from(self.pixels[y * self.width + x]) - 128
                });
                dct::transform(&mut raw, white_quant);
                raw
            })
            .collect()
    }
    fn costs(&self, q: &Quant) -> [Costs; 2] {
        let mut stats = Tokens::default();
        let mut predictor = 0;
        for by in 0..self.height.div_ceil(8) {
            for raw in self.row(by, Some(q.dc())) {
                stats.block(&q.rounded(&raw), &mut predictor, false);
                stats.list.clear();
            }
        }
        std::array::from_fn(|i| codes_of(&optimal_table(&stats.counts[i])).map(|(_, len)| len))
    }
}

fn planes(rgb: &[u8], w: usize, h: usize) -> [Plane; 3] {
    // IJG pads the source row before downsampling. The alternating rounding bias
    // continues across the padding, so repeating the last chroma sample changes edge DCs.
    let cw = w.div_ceil(16) * 8;
    let ch = h.div_ceil(2);
    let mut y = Plane::new(w, h);
    let mut cb = Plane::new(cw, ch);
    let mut cr = Plane::new(cw, ch);
    let cv = |v: i32| (v >> 16) as u8;
    for row in 0..ch {
        for col in 0..cw {
            let mut blue = 1 + (col % 2) as u32;
            let mut red = blue;
            for dy in 0..2 {
                for dx in 0..2 {
                    let i = (2 * row + dy).min(h - 1) * w + (2 * col + dx).min(w - 1);
                    let [r, g, b] = [rgb[3 * i], rgb[3 * i + 1], rgb[3 * i + 2]].map(i32::from);
                    y.pixels[i] = cv(19595 * r + 38470 * g + 7471 * b + 32768);
                    blue += u32::from(cv(-11059 * r - 21709 * g + 32768 * b + 8421375));
                    red += u32::from(cv(32768 * r - 27439 * g - 5329 * b + 8421375));
                }
            }
            cb.pixels[row * cw + col] = (blue / 4) as u8;
            cr.pixels[row * cw + col] = (red / 4) as u8;
        }
    }
    [y, cb, cr]
}

fn append_segment(out: &mut Vec<u8>, marker: u8, data: &[u8]) {
    out.extend_from_slice(&[255, marker]);
    out.extend_from_slice(&((data.len() + 2) as u16).to_be_bytes());
    out.extend_from_slice(data);
}

fn header(w: u16, h: u16, tables: &[[u16; 64]; 2], specs: &[super::HuffSpec; 4], saved: bool) -> Vec<u8> {
    let mut out = vec![255, 216];
    append_segment(&mut out, 224, b"JFIF\0\x01\x01\x00\x00\x01\x00\x01\x00\x00");
    let mut quant = Vec::with_capacity(130);
    for (id, table) in tables.iter().enumerate() {
        quant.push(id as u8);
        quant.extend(ZIGZAG.iter().map(|&i| table[i] as u8));
        if !saved {
            append_segment(&mut out, 219, &quant);
            quant.clear();
        }
    }
    if saved {
        append_segment(&mut out, 219, &quant);
    }
    let [wh, wl] = w.to_be_bytes();
    let [hh, hl] = h.to_be_bytes();
    append_segment(&mut out, 192, &[8, hh, hl, wh, wl, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1]);
    let mut dht = Vec::new();
    for (t, s) in specs.iter().enumerate() {
        dht.push(((t % 2) * 16 + t / 2) as u8);
        dht.extend_from_slice(&s.bits);
        dht.extend_from_slice(&s.values);
        if !saved {
            append_segment(&mut out, 196, &dht);
            dht.clear();
        }
    }
    if saved {
        append_segment(&mut out, 196, &dht);
    }
    append_segment(&mut out, 218, &[3, 1, 0, 2, 17, 3, 17, 0, 63, 0]);
    out
}

fn write_tokens(bits: &mut BitWriter, codes: &[[(u16, u8); 256]; 4], tokens: &mut Tokens) {
    for token in tokens.list.drain(..) {
        let (t, symbol, size, extra) = unpack(token);
        let (code, len) = codes[t][usize::from(symbol)];
        bits.put(u32::from(code), len);
        bits.put(u32::from(extra), size);
    }
}

/// Encode an opaque, interleaved RGB scanner page for the image cache and PDF image stream.
pub fn encode_saved_page(rgb: &[u8], width: u32, height: u32, quality: u8) -> Result<Vec<u8>, ScanError> {
    encode_page(rgb, width, height, quality, true)
}

/// Baseline scanner JPEG for the standard trim, batch and reduced PDF profiles.
pub fn encode_standard_page(rgb: &[u8], width: u32, height: u32, quality: u8) -> Result<Vec<u8>, ScanError> {
    encode_page(rgb, width, height, quality, false)
}

fn encode_page(rgb: &[u8], width: u32, height: u32, quality: u8, saved: bool) -> Result<Vec<u8>, ScanError> {
    let w = usize::from(u16::try_from(width).map_err(|_| ScanError::Encode)?);
    let h = usize::from(u16::try_from(height).map_err(|_| ScanError::Encode)?);
    if w == 0 || h == 0 || !(1..=100).contains(&quality) || w.checked_mul(h).and_then(|p| p.checked_mul(3)) != Some(rgb.len()) {
        return Err(ScanError::Encode);
    }
    let tables = if saved { [&PAGE_Q, &PAGE_Q] } else { [&super::LUMA_Q, &super::CHROMA_Q] }.map(|t| scaled_table(t, quality));
    let quant = tables.map(Quant::new);
    let planes = planes(rgb, w, h);
    let costs = saved.then(|| planes.each_ref().map(|p| p.costs(&quant[0])));
    let mut standard = (!saved).then(|| {
        let specs = super::annex_k::standard_tables();
        let out = header(w as u16, h as u16, &tables, &specs, false);
        (BitWriter { out, acc: 0, n: 0 }, specs.each_ref().map(codes_of))
    });
    let mut tokens = Tokens::default();
    let mut dc = [0; 3];
    for my in 0..h.div_ceil(16) {
        let strip: [Vec<Block>; 3] = std::array::from_fn(|c| {
            let n = if c == 0 { 2 } else { 1 };
            let p = &planes[c];
            let mut predictor = 0;
            let mut blocks = Vec::new();
            for by in my * n..((my + 1) * n).min(p.height.div_ceil(8)) {
                let q = &quant[usize::from(c > 0)];
                if let Some(costs) = &costs {
                    blocks.extend(dct::select_row(&p.row(by, Some(q.dc())), q, &costs[c][0], &costs[c][1], &mut predictor));
                } else {
                    blocks.extend(p.row(by, None).into_iter().map(|v| q.rounded(&v).map(|i| i as i16)));
                }
            }
            blocks
        });
        for mx in 0..w.div_ceil(16) {
            let bw = w.div_ceil(8);
            for (dy, dx) in [(0, 0), (0, 1), (1, 0), (1, 1)] {
                let x = 2 * mx + dx;
                let index = dy * bw + x;
                if x < bw && index < strip[0].len() {
                    tokens.block(&strip[0][index].map(i32::from), &mut dc[0], false);
                } else {
                    let mut blank = [0; 64];
                    blank[0] = dc[0];
                    tokens.block(&blank, &mut dc[0], false);
                }
            }
            for c in 1..3 {
                tokens.block(&strip[c][mx].map(i32::from), &mut dc[c], true);
            }
        }
        if let Some((bits, codes)) = &mut standard {
            write_tokens(bits, codes, &mut tokens);
        }
    }
    let bits = if let Some((bits, _)) = standard {
        bits
    } else {
        let specs = tokens.counts.map(|f| optimal_table(&f));
        let out = header(w as u16, h as u16, &tables, &specs, true);
        let mut bits = BitWriter { out, acc: 0, n: 0 };
        write_tokens(&mut bits, &specs.each_ref().map(codes_of), &mut tokens);
        bits
    };
    let mut out = bits.finish();
    out.extend_from_slice(&[255, 217]);
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn odd_size_and_table_markers() {
        let rgb: Vec<_> = (0..3 * 19 * 27).map(|n| (n * 37) as u8).collect();
        let out = encode_saved_page(&rgb, 19, 27, 60).unwrap();
        let image = image::load_from_memory(&out).unwrap();
        assert_eq!((image.width(), image.height()), (19, 27));
        assert_eq!(&out[20..26], &[255, 219, 0, 132, 0, 13]);
        assert_eq!(out[89], 1);
        assert_eq!(out[90], 13);
        use sha2::{Digest, Sha256};
        let digest = |data: &[u8]| Sha256::digest(data).iter().map(|b| format!("{b:02x}")).collect::<String>();
        assert_eq!(digest(&out), "46a6ead3738fe7ec1ee0bfacd89e35c7835af1d1076b16a4cb238b12d228479b");
        let standard = encode_standard_page(&rgb, 19, 27, 60).unwrap();
        assert_eq!(digest(&standard), "fb108713ac225735cd4494a022c49b9cc1405478476a7024f9d513d670f037bc");
    }
    #[test]
    fn invalid_geometry_and_quality() {
        assert!(encode_saved_page(&[], 0, 1, 75).is_err());
        assert!(encode_saved_page(&[0; 3], 1, 2, 75).is_err());
        assert!(encode_saved_page(&[0; 3], 1, 1, 0).is_err());
        assert!(encode_saved_page(&[255; 3], 1, 1, 100).is_ok());
    }
}
