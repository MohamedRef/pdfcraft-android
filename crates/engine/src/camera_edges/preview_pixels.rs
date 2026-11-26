//! Decode sensor-oriented, tightly packed NV21 to Android RGBA8888 pixels.
//! Each 2×2 luma block shares one interleaved V, U pair. The reference preview
//! converter uses limited-range BT.601 with 20-bit fixed-point coefficients.

fn rgba(y: u8, r: i32, g: i32, b: i32) -> [u8; 4] {
    let luma = i32::from(y.saturating_sub(16)) * 1_220_542 + (1 << 19);
    let channel = |chroma: i32| ((luma + chroma) >> 20).clamp(0, 255) as u8;
    [channel(r), channel(g), channel(b), 255]
}

/// The output contains exactly `height * stride` bytes. Bitmap row padding is zeroed.
/// Invalid camera dimensions, truncated/oversized input and allocation failure return None.
pub fn decode_nv21(data: &[u8], width: usize, height: usize, stride: usize) -> Option<Vec<u8>> {
    let count = width.checked_mul(height)?;
    if width < 2 || height < 2 || (width | height) & 1 != 0 || data.len() != count.checked_add(count / 2)? || stride < width.checked_mul(4)? {
        return None;
    }
    let output_size = stride.checked_mul(height)?;
    if output_size > i32::MAX as usize {
        return None;
    }
    let mut output = Vec::new();
    output.try_reserve_exact(output_size).ok()?;
    output.resize(output_size, 0);
    let (y, vu) = data.split_at(count);
    for ((luma, chroma), two_rows) in y.chunks_exact(width * 2).zip(vu.chunks_exact(width)).zip(output.chunks_exact_mut(stride * 2)) {
        let (top, bottom) = two_rows.split_at_mut(stride);
        let (first, second) = luma.split_at(width);
        for (i, pair) in chroma.chunks_exact(2).enumerate() {
            let v = i32::from(pair[0]) - 128;
            let u = i32::from(pair[1]) - 128;
            let r = 1_673_527 * v;
            let g = -409_993 * u - 852_492 * v;
            let b = 2_116_026 * u;
            let x = i * 2;
            let p = i * 8;
            top[p..p + 4].copy_from_slice(&rgba(first[x], r, g, b));
            top[p + 4..p + 8].copy_from_slice(&rgba(first[x + 1], r, g, b));
            bottom[p..p + 4].copy_from_slice(&rgba(second[x], r, g, b));
            bottom[p + 4..p + 8].copy_from_slice(&rgba(second[x + 1], r, g, b));
        }
    }
    Some(output)
}

#[cfg(test)]
mod tests {
    use super::decode_nv21;

    #[test]
    fn neutral_chroma_obeys_studio_range_and_preserves_bitmap_padding() {
        let pixels = decode_nv21(&[0, 16, 235, 255, 128, 128], 2, 2, 12).unwrap_or_default();
        assert_eq!(pixels, [0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 0, 0, 255, 255, 255, 255, 255, 255, 255, 255, 0, 0, 0, 0]);
    }

    #[test]
    fn nv21_places_v_before_u_for_each_two_by_two_luma_block() {
        let red_blue = [81, 81, 41, 41, 81, 81, 41, 41, 240, 90, 110, 240];
        let pixels = decode_nv21(&red_blue, 4, 2, 16).unwrap_or_default();
        for row in pixels.chunks_exact(16) {
            assert_eq!(&row[..8], &[254, 0, 0, 255, 254, 0, 0, 255]);
            assert_eq!(&row[8..], &[0, 0, 255, 255, 0, 0, 255, 255]);
        }
        assert_eq!(pixels.len(), 32);
    }

    #[test]
    fn rejects_non_camera_shapes_and_invalid_strides() {
        assert!(decode_nv21(&[], 0, 2, 0).is_none());
        assert!(decode_nv21(&[0; 9], 3, 2, 12).is_none());
        assert!(decode_nv21(&[0; 5], 2, 2, 8).is_none());
        assert!(decode_nv21(&[0; 7], 2, 2, 8).is_none());
        assert!(decode_nv21(&[0; 6], 2, 2, 7).is_none());
        assert!(decode_nv21(&[0; 6], 2, 2, usize::MAX).is_none());
    }
}
