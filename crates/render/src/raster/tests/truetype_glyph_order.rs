//! A TrueType font that stores its glyphs in another order than their numbers draws them all
//! (vendored hayro-interpret patch 111, #1329). A glyph's length is the difference between its
//! `loca` offset and the next one's, which such a font makes negative, and those letters were
//! left out: pdf.js `issue11131_reduced.pdf` drew "p rt ig" for "Operating". The font is built
//! here, in memory: an empty `.notdef`, a square and a triangle. No font file is involved.

use super::render_first_page;

fn be16(out: &mut Vec<u8>, n: u16) {
    out.extend_from_slice(&n.to_be_bytes());
}

fn be32(out: &mut Vec<u8>, n: u32) {
    out.extend_from_slice(&n.to_be_bytes());
}

/// One contour over `points`, all on the curve.
fn glyph(points: &[(i16, i16)]) -> Vec<u8> {
    let mut out = Vec::new();
    for n in [1u16, 0, 0, 1000, 1000, points.len() as u16 - 1, 0] {
        be16(&mut out, n);
    }
    out.extend(vec![1u8; points.len()]);
    for axis in [|p: &(i16, i16)| p.0, |p: &(i16, i16)| p.1] {
        let mut last = 0;
        for point in points {
            out.extend_from_slice(&(axis(point) - last).to_be_bytes());
            last = axis(point);
        }
    }
    out.resize(out.len().next_multiple_of(4), 0);
    out
}

/// The font, its `glyf` table holding the glyphs in `order` (1 the square, 2 the triangle) and
/// its `loca` offsets long when `long`.
fn font(order: [usize; 2], long: bool) -> Vec<u8> {
    let shapes = [glyph(&[(0, 0), (1000, 0), (1000, 1000), (0, 1000)]), glyph(&[(0, 0), (1000, 0), (0, 1000)])];
    let mut glyf = Vec::new();
    let mut at = [0; 2];
    for id in order {
        at[id - 1] = glyf.len();
        glyf.extend_from_slice(&shapes[id - 1]);
    }
    // Glyph 0 is empty: it starts where glyph 1 does.
    let mut loca = Vec::new();
    for offset in [at[0], at[0], at[1], glyf.len()] {
        if long { be32(&mut loca, offset as u32) } else { be16(&mut loca, (offset / 2) as u16) }
    }

    let mut head = vec![0; 54];
    head[0..4].copy_from_slice(&[0, 1, 0, 0]);
    head[12..16].copy_from_slice(&0x5f0f_3cf5u32.to_be_bytes());
    head[18..20].copy_from_slice(&1000u16.to_be_bytes());
    head[40..42].copy_from_slice(&1000i16.to_be_bytes());
    head[42..44].copy_from_slice(&1000i16.to_be_bytes());
    head[50..52].copy_from_slice(&u16::from(long).to_be_bytes());
    let mut hhea = vec![0; 36];
    hhea[0..4].copy_from_slice(&[0, 1, 0, 0]);
    hhea[4..6].copy_from_slice(&1000i16.to_be_bytes());
    hhea[34..36].copy_from_slice(&3u16.to_be_bytes());
    let mut hmtx = Vec::new();
    for _ in 0..3 {
        be16(&mut hmtx, 1000);
        be16(&mut hmtx, 0);
    }
    let mut maxp = vec![0, 1, 0, 0];
    be16(&mut maxp, 3);
    maxp.resize(32, 0);

    // (1, 0), format 0: `A` is the square and `B` the triangle.
    let mut mac = Vec::new();
    be16(&mut mac, 0);
    be16(&mut mac, 262);
    be16(&mut mac, 0);
    let mut ids = [0u8; 256];
    ids[usize::from(b'A')] = 1;
    ids[usize::from(b'B')] = 2;
    mac.extend(ids);
    let mut cmap = Vec::new();
    be16(&mut cmap, 0);
    be16(&mut cmap, 1);
    be16(&mut cmap, 1);
    be16(&mut cmap, 0);
    be32(&mut cmap, 12);
    cmap.extend(mac);

    let tables = [(*b"cmap", cmap), (*b"glyf", glyf), (*b"head", head), (*b"hhea", hhea), (*b"hmtx", hmtx), (*b"loca", loca), (*b"maxp", maxp)];
    let mut out = vec![0, 1, 0, 0];
    be16(&mut out, tables.len() as u16);
    for n in [64u16, 2, 48] {
        be16(&mut out, n);
    }
    let mut payload = Vec::new();
    let mut offset = 12 + 16 * tables.len();
    for (tag, bytes) in tables {
        out.extend(tag);
        let mut padded = bytes.clone();
        padded.resize(bytes.len().div_ceil(4) * 4, 0);
        let sum = padded.as_chunks::<4>().0.iter().fold(0u32, |s, b| s.wrapping_add(u32::from_be_bytes(*b)));
        be32(&mut out, sum);
        be32(&mut out, offset as u32);
        be32(&mut out, bytes.len() as u32);
        offset += padded.len();
        payload.extend(padded);
    }
    out.extend(payload);
    out
}

/// An 80 × 40 pt page that shows `AB` at 30 pt from (5, 5) in the font.
fn page_with_font(font: &[u8]) -> Vec<u8> {
    let content = b"BT /F1 30 Tf 5 5 Td (AB) Tj ET".to_vec();
    let objects: Vec<Vec<u8>> = vec![
        b"<< /Type /Catalog /Pages 2 0 R >>".to_vec(),
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>".to_vec(),
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 80 40] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>".to_vec(),
        [format!("<< /Length {} >>\nstream\n", content.len()).into_bytes(), content.clone(), b"\nendstream".to_vec()].concat(),
        b"<< /Type /Font /Subtype /TrueType /BaseFont /AAAAAA+Sq /FirstChar 65 /LastChar 66 /Widths [1000 1000] /FontDescriptor 6 0 R >>".to_vec(),
        b"<< /Type /FontDescriptor /FontName /AAAAAA+Sq /Flags 4 /FontBBox [0 0 1000 1000] /ItalicAngle 0 /Ascent 1000 /Descent 0 /CapHeight 1000 /StemV 80 /FontFile2 7 0 R >>".to_vec(),
        [format!("<< /Length {} >>\nstream\n", font.len()).into_bytes(), font.to_vec(), b"\nendstream".to_vec()].concat(),
    ];
    let mut pdf = b"%PDF-1.7\n".to_vec();
    let mut offsets = Vec::new();
    for (i, object) in objects.iter().enumerate() {
        offsets.push(pdf.len());
        pdf.extend(format!("{} 0 obj\n", i + 1).into_bytes());
        pdf.extend(object);
        pdf.extend(b"\nendobj\n");
    }
    let xref = pdf.len();
    pdf.extend(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).into_bytes());
    for offset in offsets {
        pdf.extend(format!("{offset:010} 00000 n \n").into_bytes());
    }
    pdf.extend(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", objects.len() + 1).into_bytes());
    pdf
}

#[test]
fn a_truetype_font_with_its_glyphs_out_of_order_draws_them_all() {
    for long in [false, true] {
        let in_order = render_first_page(page_with_font(&font([1, 2], long)));
        let out_of_order = render_first_page(page_with_font(&font([2, 1], long)));
        let at = |x: u32, y: u32| in_order.rgba[((y * in_order.width + x) * 4) as usize];
        assert!(at(20, 20) < 128 && at(40, 30) < 128, "the square and the triangle are drawn");
        assert_eq!(at(60, 8), 255, "the triangle's far corner is empty");
        assert!(in_order.rgba == out_of_order.rgba, "long offsets: {long}: the same letters in any order");
    }
}
