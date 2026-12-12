use crate::{Look, Rgb, adjust, apply_filter, detect_pixels, geometry::offset_border};
use sha2::{Digest, Sha256};

fn digest(pixels: &[u8]) -> String {
    Sha256::digest(pixels).iter().map(|b| format!("{b:02x}")).collect()
}

#[test]
fn opaque_rgb_matches_the_reference_presets_and_adjustments() {
    let raw: Vec<u8> =
        (0..36).flat_map(|y| (0..48).flat_map(move |x| [(13 * x + y * 5) as u8, (5 * x + 7 * y) as u8, (17 * x + 3 * y) as u8])).collect();
    let page = Rgb { data: raw, width: 48, height: 36 };
    for (look, expected) in [
        (Look::Lighten, "a8ed5783becb0a912b6bd8c4966a904210dbf5df5a33bbfc2f88b4668055eae4"),
        (Look::Ink, "93dd23c6013febf288edcbad3b26f83d0789e37bceed1051c608f1893207c851"),
        (Look::Eco, "0365f3a6ea3f2c62b7d325d1ba3a56920492b617e70a82442ffd9a908ce5508e"),
        (Look::NeutralGrey, "ec9caaf5b40cf70641e8f9f996d0e8a7657cdc1def4945ec3b141ea1dd4b3812"),
        (Look::Invert, "d5756dd70b1d82f77cba22732f05cffafb0c785dafe44a0dd23e3eb0c6ab825d"),
        // PdfCraft's own Remove Shadows (`remove_shadows`)
        (Look::ShadowBalance, "43c861e5f9e8c7cabefde43eedcb7964c7d9209360945c8e7597bb6436148ea9"),
    ] {
        assert_eq!(digest(&apply_filter(&page, look, 100).unwrap()), expected);
        assert_eq!(apply_filter(&page, look, 0).unwrap(), page.data);
    }
    // Color Boost's fitted looks, used without its network's file, are unchanged
    let px = page.data.as_chunks::<3>().0;
    let fast = crate::pro_scan::fast_color::apply(px, 48, 36);
    let classic = crate::color_boost::apply(px, 48, 36);
    assert_eq!(digest(&fast), "fe40036e18d9da80db48874106da84641a8d228ba865c254956528ea5973262b");
    assert_eq!(digest(&classic), "75e1c2742997584b86ffc5903afaa3658346b32bd7fc7ba511da256bbebea07b");
    // what Color Boost does, the network or the fitted looks
    for (look, fitted) in [(Look::FastColorBoost, fast), (Look::ColorBoost, classic)] {
        let expected = crate::pro_model::color(px, 48, 36).unwrap_or(fitted);
        assert_eq!(apply_filter(&page, look, 100).unwrap(), expected);
        assert_eq!(apply_filter(&page, look, 0).unwrap(), page.data);
    }
    for (brightness, contrast, detail, packed, expected) in [
        (0, 0, 100, false, "293110074a3a993b133f3b62317c43824d180b634c17f0d07151707bfe02fee8"),
        (-50, 0, 0, false, "0c10907f578855f40d0a04a8eef5e8285b7bb8b1349e18fde1259adf7354c1af"),
        (50, -50, 20, true, "8b4e82cc025219814345b3b844946b0ea201eea618a15812f79654c0b6e366dd"),
    ] {
        let mut out = page.data.clone();
        adjust::apply(out.as_chunks_mut::<3>().0, brightness, contrast, detail, packed);
        assert_eq!(digest(&out), expected);
    }
}

#[test]
fn paper_and_blank_return_the_reference_corners() {
    let mut pixels = vec![[33, 42, 50]; 48 * 36];
    assert!(detect_pixels(&pixels, 48, 36).is_none());
    for y in 4..=30 {
        for x in 7..=39 {
            pixels[y * 48 + x] = [220, 224, 231];
        }
    }
    let (q, _) = detect_pixels(&pixels, 48, 36).unwrap();
    assert_eq!(q, [7. / 47., 4. / 35., 39. / 47., 4. / 35., 39. / 47., 30. / 35., 7. / 47., 30. / 35.]);
    assert_eq!(offset_border([0, 0, 100, 0, 100, 80, 0, 80], 5.), [5, 5, 95, 5, 95, 75, 5, 75]);
}

#[test]
fn portable_pro_scan_balances_shaded_paper_and_preserves_coloured_and_fine_marks() {
    let mut data = Vec::new();
    for _ in 0..64 {
        for x in 0..160 {
            let light = 140 + x / 2;
            let pixel = match x {
                28 => [22, 23, 25],
                69..=70 => [21, 45, 128],
                120..=122 => [159, 25, 49],
                _ => [light, light, light],
            };
            data.extend(pixel);
        }
    }
    let page = Rgb { width: 160, height: 64, data };
    // the fitted tone curves, Pro Scan without the network's files, are unchanged
    let fitted = crate::pro_scan::apply_with(page.data.as_chunks::<3>().0, 160, 64, true);
    assert_eq!(digest(&fitted), "7322b0f50f4255506c786f026b6ffdf984c44fa81cc999d15409e9a0936a472e");
    // what Pro Scan does, the network or the curves
    let output = apply_filter(&page, Look::ProScan, 100).unwrap();
    let p = |x: usize| &output[(160 * 30 + x) * 3..(160 * 30 + x) * 3 + 3];
    assert!(p(12)[0] > 228 && p(151)[0] > 228);
    assert!(p(28)[0] < 70);
    assert!(p(69)[2] > p(69)[0] + 55);
    assert!(p(121)[0] > p(121)[1] + 55);
    assert_eq!(apply_filter(&page, Look::ProScan, 0).unwrap(), page.data);
    assert!(apply_filter(&Rgb { width: 1, height: 1, data: vec![] }, Look::ProScan, 100).is_none());
    let tiny = Rgb { width: 1, height: 1, data: vec![4, 4, 4] };
    assert_eq!(crate::look::apply(&tiny, Look::ProScan, 100), Some(crate::look::Pixels::Rgb(apply_filter(&tiny, Look::ProScan, 100).unwrap())));
}

#[test]
fn portable_pro_scan_fills_a_thumb_that_loses_its_colour_after_whitening() {
    const W: u32 = 1200;
    const H: u32 = 1600;
    let mut data = vec![212u8; (W * H * 3) as usize];
    for p in data.chunks_exact_mut(3) { p.copy_from_slice(&[212, 212, 212]); }
    // A printed form border runs beneath the thumb and remains visible away from it.
    for y in [H - 200, H - 190] {
        for yy in y..y + 4 {
            for x in 100..1100 {
                let i = ((yy * W + x) * 3) as usize;
                data[i..i + 3].copy_from_slice(&[30, 30, 35]);
            }
        }
    }
    let (cx, width, length) = (300u32, 110u32, 260u32);
    let radius = width as f32 / 2.0;
    for y in H - length..H {
        for x in cx - width / 2..cx + width / 2 {
            let dx = x as f32 - cx as f32;
            let tip = (H - length) as f32 + radius;
            if (y as f32) < tip && dx.hypot(y as f32 - tip) > radius { continue; }
            let shade = 1.0 - 0.15 * (dx / radius).powi(2);
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(212.0 * shade) as u8, (160.0 * shade) as u8, (128.0 * shade) as u8]);
        }
    }
    let page = Rgb { width: W, height: H, data };
    let mut found = crate::defects::find(&page, None).unwrap();
    assert_eq!(found.fingers.len(), 1);
    assert!(found.fingers[0].fills_clean());
    // Pro Scan is the network when its model files are there, else the fitted tone curves.
    let look =
        |px: &[[u8; 3]]| crate::pro_model::apply(px, W as usize, H as usize).unwrap_or_else(|| crate::pro_scan::apply(px, W as usize, H as usize));
    let fitted = crate::pro_scan::apply(page.data.as_chunks::<3>().0, W as usize, H as usize);
    // Whitening removes the skin colour, so the thumb is no longer found on the toned page.
    let mut toned = Rgb { width: W, height: H, data: fitted.clone() };
    assert_eq!(crate::defects::remove_fingers_pro_scan(&mut toned).filled, 0);
    // #826: the look fills the thumb on the photo first; #842: found on an evened-out copy.
    let mut source = page.clone();
    assert_eq!(crate::defects::remove_fingers_on_photo(&mut source).filled, 1);
    let tone = look(page.data.as_chunks::<3>().0);
    let expected = look(source.data.as_chunks::<3>().0);
    let actual = apply_filter(&page, Look::ProScan, 100).unwrap();
    assert_eq!(actual, expected);
    assert_ne!(actual, tone);
    assert_eq!(crate::apply_filter_with_finger_removal(&page, Look::ProScan, 100, false).unwrap(), tone);
    // The thumb's area comes out as bright as the paper beside it; the printed border stays dark.
    let mean = |img: &[u8], x0: u32, x1: u32, y0: u32, y1: u32| {
        let mut sum = 0u64;
        let mut n = 0u64;
        for y in y0..y1 {
            for x in x0..x1 {
                let i = ((y * W + x) * 3) as usize;
                sum += u64::from(img[i]) + u64::from(img[i + 1]) + u64::from(img[i + 2]);
                n += 3;
            }
        }
        sum / n
    };
    let thumb = mean(&actual, 280, 320, H - 120, H - 20);
    let paper = mean(&actual, 600, 640, H - 120, H - 20);
    assert!(thumb + 12 >= paper, "thumb {thumb} paper {paper}");
    // without the thumb filled first, the curves leave it darker than the paper
    assert!(mean(&fitted, 280, 320, H - 120, H - 20) + 12 < mean(&fitted, 600, 640, H - 120, H - 20));
    let printed_line = (((H - 200) * W + 750) * 3) as usize;
    assert!(actual[printed_line..printed_line + 120].iter().all(|&v| v < 128));
}

/// Java portable RGB goldens span partial tiles, 32x32 histogram smoothing, and each
/// size of the replicated-edge detail box. Pixel data are generated entirely here. They hold for
/// the fitted look; Color Boost is its network when the file is there.
#[test]
fn portable_color_boost_matches_classic_across_tile_and_detail_boundaries() {
    for (width, height, expected) in [
        (1u32, 1u32, "709e80c88487a2411e1ee4dfb9f22a861492d20c4765150c0c794abd70f8147c"),
        (7u32, 2u32, "a5b729b884b46b494e9e5486bb6690101b4ac04bf385111b3573fde1df7b4319"),
        (707u32, 49u32, "ccf20ab1d16a5ec5e78ac9a110b43a52347b2de98599e4b876d139aae3e74cec"),
        (405u32, 401u32, "8a1bad4101d84f79441f63efa418c6362defc9fb246c4374214a3807db445acb"),
        (1623u32, 1601u32, "249c1b5eb4721e8c287340f96c3cf1acae9f200c17129da790905b93f7b1965b"),
    ] {
        let data =
            (0..height).flat_map(|y| (0..width).flat_map(move |x| [(13 * x + 5 * y) as u8, (5 * x + 7 * y) as u8, (17 * x + 3 * y) as u8])).collect();
        let page = Rgb { width, height, data };
        // the fitted look, Color Boost without its network's file
        let (w, h) = (width as usize, height as usize);
        let fitted = crate::color_boost::apply(page.data.as_chunks::<3>().0, w, h);
        assert_eq!(digest(&fitted), expected, "{width}x{height}");
        let out = apply_filter(&page, Look::ColorBoost, 100).unwrap();
        assert_eq!(out, crate::pro_model::color(page.data.as_chunks::<3>().0, w, h).unwrap_or(fitted));
        assert_eq!(crate::look::apply(&page, Look::ColorBoost, 100), Some(crate::look::Pixels::Rgb(out)));
    }
}

#[test]
fn eco_matches_both_illumination_kernel_boundaries_on_odd_sized_pages() {
    // These digests come from rendering the same RGB ramp with the previous Android Eco filter.
    for (width, height, expected) in [
        (17u32, 18u32, "b323ebaabd69e0babb03f264df0c1ad96605f386551aed15323417b9619052c5"),
        (18u32, 18u32, "97e77b58455d89bf1bf548f4639e010f99cf5e30105d89aae2b117e31fff1f41"),
        (95u32, 97u32, "47daba6a7308d4ab5a0ee824352555958c14e194380d297ea931c36b5afdc553"),
        (96u32, 97u32, "b58cca9df1a847ff0df53850bd31330b791ad12c796d32cf9936ad5af4146fab"),
        (201u32, 211u32, "92f565ed7456b3b25d7c3037e413efb17557554457aaad9b3f6926d703a7b6f9"),
    ] {
        let data =
            (0..height).flat_map(|y| (0..width).flat_map(move |x| [(13 * x + 5 * y) as u8, (5 * x + 7 * y) as u8, (17 * x + 3 * y) as u8])).collect();
        let page = Rgb { width, height, data };
        assert_eq!(digest(&apply_filter(&page, Look::Eco, 100).unwrap()), expected, "{width}x{height}");
    }
}

#[test]
fn eco_matches_reference_on_ink_at_the_right_paper_edge() {
    // The input is a synthetic grid of gray 8x8 blocks. Both digests were measured
    // on the original Android file-processing route before and after preset 16.
    let pixels = image::load_from_memory(include_bytes!("../tests/data/eco-paper-blocks.jpg")).unwrap().to_rgb8();
    let (width, height) = pixels.dimensions();
    let page = Rgb { width, height, data: pixels.into_raw() };
    assert_eq!(digest(&page.data), "88a6a3d47b0773dd4b7954079f16c9779104a536cd4be6a5fafdf2261571afde");
    assert_eq!(digest(&apply_filter(&page, Look::Eco, 100).unwrap()), "ad32f0cd5381f1adfdad17f9a70bf0b9add96fa077914f911eebd123fa3ec095");
}

/// #842: a straightened photo as the camera gives it: dim grey paper lit unevenly (darker at the
/// top left, like the owner's 0.0.51 photos, paper about 130), and a thumb at the bottom edge
/// that is nearer the lens and brighter than the paper. On the photo as it is the thumb is not
/// skin by the paper-relative rule (0.0.51 logged found=0 on every page); on the evened-out copy
/// the earlier scanner searched, it is found and filled.
#[test]
fn a_bright_thumb_on_a_dim_unevenly_lit_photo_is_found_and_filled() {
    const W: u32 = 1200;
    const H: u32 = 1700;
    let light = |x: u32, y: u32| 0.42 + 0.22 * x as f32 / W as f32 + 0.18 * y as f32 / H as f32;
    let mut data = vec![0u8; (W * H * 3) as usize];
    for y in 0..H {
        for x in 0..W {
            let k = light(x, y);
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(236.0 * k) as u8, (234.0 * k) as u8, (228.0 * k) as u8]);
        }
    }
    // a printed frame near the bottom and a few lines of text
    for yy in H - 210..H - 205 {
        for x in 90..1110 {
            let i = ((yy * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[28, 28, 30]);
        }
    }
    for line in 0..12u32 {
        let y0 = 200 + line * 70;
        for yy in y0..y0 + 6 {
            for x in 150..1050 {
                if (x / 9) % 3 == 0 { continue; }
                let i = ((yy * W + x) * 3) as usize;
                data[i..i + 3].copy_from_slice(&[35, 35, 38]);
            }
        }
    }
    let (cx, width, length) = (330u32, 130u32, 300u32);
    let radius = width as f32 / 2.0;
    for y in H - length..H {
        for x in cx - width / 2..cx + width / 2 {
            let dx = x as f32 - cx as f32;
            let tip = (H - length) as f32 + radius;
            if (y as f32) < tip && dx.hypot(y as f32 - tip) > radius { continue; }
            let shade = 1.0 - 0.18 * (dx / radius).powi(2);
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(238.0 * shade) as u8, (182.0 * shade) as u8, (150.0 * shade) as u8]);
        }
    }
    let page = Rgb { width: W, height: H, data };
    let mut as_is = page.clone();
    assert_eq!(crate::defects::remove_fingers(&mut as_is).filled, 0, "0.0.51 missed this thumb");
    let mut evened = page.clone();
    let fill = crate::defects::remove_fingers_on_photo(&mut evened);
    assert_eq!((fill.found, fill.filled), (1, 1));
    // the thumb is gone: no skin left where it was, and the paper away from it is untouched
    let warm = |img: &[u8], x0: u32, x1: u32, y0: u32, y1: u32| {
        let mut n = 0u32;
        for y in y0..y1 {
            for x in x0..x1 {
                let i = ((y * W + x) * 3) as usize;
                if i32::from(img[i]) - i32::from(img[i + 2]) > 40 { n += 1; }
            }
        }
        n
    };
    assert!(warm(&page.data, cx - 40, cx + 40, H - 150, H - 20) > 5000);
    assert_eq!(warm(&evened.data, cx - 40, cx + 40, H - 150, H - 20), 0);
    let far = (((H / 2) * W + 1100) * 3) as usize;
    assert_eq!(evened.data[far..far + 30], page.data[far..far + 30]);
    // a page without a finger is left byte for byte
    let mut plain = page.clone();
    for y in H - length..H {
        for x in cx - width / 2..cx + width / 2 {
            let k = light(x, y);
            let i = ((y * W + x) * 3) as usize;
            if (H - 210..H - 205).contains(&y) { continue; }
            plain.data[i..i + 3].copy_from_slice(&[(236.0 * k) as u8, (234.0 * k) as u8, (228.0 * k) as u8]);
        }
    }
    let before = plain.data.clone();
    assert_eq!(crate::defects::remove_fingers_on_photo(&mut plain).filled, 0);
    assert_eq!(plain.data, before);
}

#[test]
fn portable_pro_scan_does_not_colour_the_noise_of_shadowed_paper() {
    // #1054: paper in deep shadow (luma about 90) with the sensor's noise on each channel, and a
    // red stamp line and a black text line on it. Dividing by the dark paper multiplied each
    // channel's noise separately, so the paper came out speckled in colour.
    const W: usize = 240;
    const H: usize = 180;
    let mut seed = 0x2545_f491_4f6c_dd1du64;
    let mut noise = || {
        seed ^= seed << 13;
        seed ^= seed >> 7;
        seed ^= seed << 17;
        (seed % 25) as i32 - 12
    };
    let mut data = Vec::with_capacity(W * H * 3);
    for y in 0..H {
        for x in 0..W {
            let base: [i32; 3] = match (x, y) {
                (40..=199, 60..=62) => [120, 25, 30],
                (40..=199, 120..=122) => [18, 18, 20],
                _ => [92, 90, 86],
            };
            data.extend(base.map(|v| (v + noise()).clamp(0, 255) as u8));
        }
    }
    let page = Rgb { width: W as u32, height: H as u32, data };
    let output = apply_filter(&page, Look::ProScan, 100).unwrap();
    let at = |x: usize, y: usize| {
        let i = (y * W + x) * 3;
        [output[i], output[i + 1], output[i + 2]].map(i32::from)
    };
    let chroma = |p: [i32; 3]| p.iter().max().unwrap() - p.iter().min().unwrap();
    let (mut sum, mut n, mut light) = (0, 0, 0);
    for y in (10..40).chain(140..170) {
        for x in 10..230 {
            let p = at(x, y);
            sum += chroma(p);
            light += (p[0] + p[1] + p[2]) / 3;
            n += 1;
        }
    }
    // The paper stays light and nearly grey: its mean colour spread is a few levels, where the
    // noise alone spans 24 before the division.
    assert!(light / n > 200, "paper {}", light / n);
    assert!(sum / n <= 4, "paper colour {}", sum / n);
    // The stamp keeps its red and the text stays dark.
    let stamp = at(120, 61);
    assert!(stamp[0] > stamp[1] + 60 && stamp[0] > stamp[2] + 60, "stamp {stamp:?}");
    let text = at(120, 121);
    assert!(text.iter().all(|&v| v < 90), "text {text:?}");
}

/// #1066: a sheet held over sand in the sun. The light bounced off the sand tints the paper
/// warm along the bottom (Cr about 11 over the page's paper, the owner's photo), and a thumb
/// tip comes over that edge. Against the whole page's paper the warm paper passed for skin and
/// joined the thumb into one region along the edge, too wide for a finger, so 2026.12.6 logged
/// found=0 and the thumb stayed. Read against the paper beside it, the thumb alone is found and
/// filled, and the warm paper is not.
#[test]
fn a_thumb_on_paper_warmed_by_sunlit_sand_is_found_and_filled() {
    const W: u32 = 1100;
    const H: u32 = 1540;
    // warmth rises over the bottom 40 % of the page, to +20 red and -16 blue at the edge
    let warm = |y: u32| ((y as f32 / H as f32 - 0.6) / 0.4).clamp(0.0, 1.0);
    let paper = |y: u32| {
        let t = warm(y);
        [(196.0 + 20.0 * t) as u8, 193, (186.0 - 16.0 * t) as u8]
    };
    let mut data = vec![0u8; (W * H * 3) as usize];
    for y in 0..H {
        for x in 0..W {
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&paper(y));
        }
    }
    // a table's frame and lines of print above the bottom margin
    for line in 0..16u32 {
        let y0 = 150 + line * 75;
        for yy in y0..y0 + 6 {
            for x in 120..980 {
                if (x / 9) % 3 == 0 { continue; }
                let i = ((yy * W + x) * 3) as usize;
                data[i..i + 3].copy_from_slice(&[40, 38, 36]);
            }
        }
    }
    for yy in H - 150..H - 144 {
        for x in 100..1000 {
            let i = ((yy * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[30, 29, 28]);
        }
    }
    // the thumb tip: 16 % of the short side wide, 120 px deep, in the photo's own skin colour
    let (cx, a, b) = (330f32, 88f32, 120f32);
    for y in H - 120..H {
        for x in 240..420 {
            let (dx, dy) = ((x as f32 - cx) / a, (H - y) as f32 / b);
            if dx * dx + dy * dy > 1.0 { continue; }
            let shade = 1.0 - 0.18 * dx * dx;
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(186.0 * shade) as u8, (134.0 * shade) as u8, (106.0 * shade) as u8]);
        }
    }
    let page = Rgb { width: W, height: H, data };
    let mut fixed = page.clone();
    let fill = crate::defects::remove_fingers_on_photo(&mut fixed);
    assert_eq!((fill.found, fill.filled), (1, 1), "{fill:?}");
    let reddish = |img: &[u8], x0: u32, x1: u32, y0: u32, y1: u32| {
        (y0..y1).flat_map(|y| (x0..x1).map(move |x| ((y * W + x) * 3) as usize)).filter(|&i| i32::from(img[i]) - i32::from(img[i + 2]) > 55).count()
    };
    assert!(reddish(&page.data, 290, 370, H - 90, H - 5) > 5000);
    assert_eq!(reddish(&fixed.data, 290, 370, H - 90, H - 5), 0);
    // the warm paper away from the thumb and the print are left as they were
    for (x, y) in [(800, H - 20), (60, H - 20), (900, H / 2), (500, 152)] {
        let i = ((y * W + x) * 3) as usize;
        assert_eq!(fixed.data[i..i + 3], page.data[i..i + 3], "({x}, {y})");
    }
}

/// #1081: a finger from the left edge lies just above a line of print, and the hand shades the
/// paper around it. The crop took in a thin strip of the dark lap past the sheet's bottom edge.
/// 2026.12.10 found the finger but left it: the strip and the shade read as the rest of a hand
/// ("ragged"). Now the strip along the page's own edge is not counted, the finger is filled,
/// and the line of print in the shade is still there.
#[test]
fn a_finger_beside_print_with_a_strip_of_lap_below_is_filled_and_the_print_kept() {
    const W: u32 = 1050;
    const H: u32 = 1500;
    let mut data = vec![0u8; (W * H * 3) as usize];
    for y in 0..H {
        for x in 0..W {
            // the hand's shade: darker towards the bottom left
            let shade = 1.0 - 0.14 * ((1.0 - x as f32 / W as f32) * ((y as f32 / H as f32 - 0.6) / 0.4).clamp(0.0, 1.0));
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(214.0 * shade) as u8, (212.0 * shade) as u8, (206.0 * shade) as u8]);
        }
    }
    let mut paint = |x0: u32, x1: u32, y0: u32, y1: u32, c: [u8; 3]| {
        for y in y0..y1 {
            for x in x0..x1 {
                let i = ((y * W + x) * 3) as usize;
                data[i..i + 3].copy_from_slice(&c);
            }
        }
    };
    // a table above, a line of print under where the finger lies, and the lap past the edge
    for k in 0..12u32 {
        paint(60, 990, 120 + k * 80, 124 + k * 80, [40, 40, 42]);
    }
    for x0 in (40..560).step_by(26) {
        paint(x0, x0 + 18, 1252, 1266, [38, 37, 36]);
    }
    paint(0, W, H - 16, H, [35, 30, 28]);
    // the finger's shadow on the paper just below it
    paint(0, 400, 1240, 1250, [150, 148, 144]);
    // the finger: from the left edge to x 420, y 1130..1240, rounded at its tip
    for y in 1130..1240u32 {
        for x in 0..420u32 {
            let (dx, dy) = ((x as f32 - 365.0).max(0.0) / 55.0, (y as f32 - 1185.0) / 55.0);
            if dx * dx + dy * dy > 1.0 { continue; }
            let k = 1.0 - 0.18 * dy * dy;
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(214.0 * k) as u8, (150.0 * k) as u8, (122.0 * k) as u8]);
        }
    }
    let page = Rgb { width: W, height: H, data };
    let mut fixed = page.clone();
    let fill = crate::defects::remove_fingers_on_photo(&mut fixed);
    assert_eq!((fill.found, fill.filled), (1, 1), "{fill:?}");
    let skin = |img: &[u8]| {
        (1150..1220u32).flat_map(|y| (40..380u32).map(move |x| ((y * W + x) * 3) as usize)).filter(|&i| i32::from(img[i]) - i32::from(img[i + 2]) > 50).count()
    };
    assert!(skin(&page.data) > 15_000);
    assert_eq!(skin(&fixed.data), 0);
    // the line of print under the finger is still print
    for x in [50u32, 180, 310, 440] {
        let i = ((1259 * W + x) * 3) as usize;
        assert_eq!(fixed.data[i..i + 3], page.data[i..i + 3], "print at x {x}");
    }
}

#[test]
fn a_finger_casting_a_dark_line_beside_print_leaves_no_outline() {
    const W: u32 = 1050;
    const H: u32 = 1500;
    let mut data = vec![0u8; (W * H * 3) as usize];
    for y in 0..H {
        for x in 0..W {
            // the hand's shade: darker towards the bottom left
            let shade = 1.0 - 0.14 * ((1.0 - x as f32 / W as f32) * ((y as f32 / H as f32 - 0.6) / 0.4).clamp(0.0, 1.0));
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(214.0 * shade) as u8, (212.0 * shade) as u8, (206.0 * shade) as u8]);
        }
    }
    let mut paint = |x0: u32, x1: u32, y0: u32, y1: u32, c: [u8; 3]| {
        for y in y0..y1 {
            for x in x0..x1 {
                let i = ((y * W + x) * 3) as usize;
                data[i..i + 3].copy_from_slice(&c);
            }
        }
    };
    // a table above, a line of print under where the finger lies, and the lap past the edge
    for k in 0..12u32 {
        paint(60, 990, 120 + k * 80, 124 + k * 80, [40, 40, 42]);
    }
    for x0 in (40..560).step_by(26) {
        paint(x0, x0 + 18, 1252, 1266, [38, 37, 36]);
    }
    paint(0, W, H - 16, H, [35, 30, 28]);
    // the finger's shadow on the paper just below it
    paint(0, 400, 1240, 1250, [96, 94, 92]);
    // the finger: from the left edge to x 420, y 1130..1240, rounded at its tip
    for y in 1130..1240u32 {
        for x in 0..420u32 {
            let (dx, dy) = ((x as f32 - 365.0).max(0.0) / 55.0, (y as f32 - 1185.0) / 55.0);
            if dx * dx + dy * dy > 1.0 { continue; }
            let k = 1.0 - 0.18 * dy * dy;
            let i = ((y * W + x) * 3) as usize;
            data[i..i + 3].copy_from_slice(&[(214.0 * k) as u8, (150.0 * k) as u8, (122.0 * k) as u8]);
        }
    }
    let page = Rgb { width: W, height: H, data };
    let mut fixed = page.clone();
    let fill = crate::defects::remove_fingers_on_photo(&mut fixed);
    assert_eq!((fill.found, fill.filled), (1, 1), "{fill:?}");
    let skin = |img: &[u8]| {
        (1150..1220u32).flat_map(|y| (40..380u32).map(move |x| ((y * W + x) * 3) as usize)).filter(|&i| i32::from(img[i]) - i32::from(img[i + 2]) > 50).count()
    };
    assert!(skin(&page.data) > 15_000);
    assert_eq!(skin(&fixed.data), 0);
    // the line of print under the finger is still print
    for x in [50u32, 180, 310, 440] {
        let i = ((1259 * W + x) * 3) as usize;
        assert_eq!(fixed.data[i..i + 3], page.data[i..i + 3], "print at x {x}");
    }
    // and the line the finger cast, darker than print's share of the paper, is gone
    for x in [50u32, 180, 310] {
        let i = ((1245 * W + x) * 3) as usize;
        assert!(fixed.data[i] > 140, "shadow at x {x}: {:?}", &fixed.data[i..i + 3]);
    }
}
