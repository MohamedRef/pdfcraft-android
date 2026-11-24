//! A compact scene decision fitted on page photographs and their local reference labels.
use super::luma;

const SIDE: usize = 224;

// Counts and first moments are scaled exactly as during grouped training.
fn features(pixels: &[[u8; 3]]) -> [f64; 88] {
    debug_assert_eq!(pixels.len(), SIDE * SIDE);
    let mut f = [0.; 88];
    let mut levels = Vec::with_capacity(pixels.len());
    let mut chroma = Vec::with_capacity(pixels.len());
    for &p in pixels {
        let l = luma(p);
        let [r, g, b] = p.map(i32::from);
        let c = r.max(g).max(b) - r.min(g).min(b);
        levels.push(l);
        chroma.push(c);
        for (n, t) in [32, 64, 96, 128, 160, 192, 224, 240].into_iter().enumerate() {
            f[n] += f64::from(l < t);
        }
        for (n, t) in [3, 10, 24, 48, 96].into_iter().enumerate() {
            f[8 + n] += f64::from(c < t);
        }
        for (n, val) in [r - g, g - b, r - b].into_iter().enumerate() {
            f[13 + 2 * n] += f64::from(val) / 255.;
            f[14 + 2 * n] += f64::from(val.abs()) / 255.;
        }
    }
    for value in &mut f[..19] {
        *value /= pixels.len() as f64;
    }
    let mut at = 19;
    for step in [1, 4, 12] {
        let size = SIDE - step;
        for y in 0..size {
            for x in 0..size {
                let i = y * SIDE + x;
                let src = levels[i];
                let ex = (src - levels[i + step]).abs();
                let ey = (src - levels[i + step * SIDE]).abs();
                let diff = ex.max(ey);
                for (n, t) in [12, 32, 64, 112].into_iter().enumerate() {
                    let active = diff >= t;
                    f[at + 3 * n] += f64::from(active);
                    f[at + 3 * n + 1] += f64::from(active && chroma[i] >= 25);
                    f[at + 3 * n + 2] += f64::from(active && src < 100);
                }
                f[at + 12] += f64::from(ex) / 255.;
                f[at + 13] += f64::from(ey) / 255.;
                f[at + 14] += f64::from(ex.min(ey)) / 255.;
            }
        }
        for v in &mut f[at..at + 15] {
            *v /= (size * size) as f64;
        }
        at += 15;
    }
    for side in [8, 16, 32] {
        let count = (SIDE / side).pow(2) as f64;
        let mut sums = [0.; 2];
        let mut squares = [0.; 2];
        for by in (0..SIDE).step_by(side) {
            for bx in (0..SIDE).step_by(side) {
                let (mut min, mut max, mut sum) = (255, 0, 0);
                for y in by..by + side {
                    for &v in &levels[y * SIDE + bx..y * SIDE + bx + side] {
                        min = min.min(v);
                        max = max.max(v);
                        sum += v;
                    }
                }
                let mean = f64::from(sum) / (side * side) as f64;
                let contrast = max - min;
                for (n, t) in [20, 64, 128].into_iter().enumerate() {
                    f[at + 2 * n] += f64::from(contrast >= t);
                    f[at + 2 * n + 1] += f64::from(contrast >= t && mean > 128.);
                }
                for (n, v) in [mean, f64::from(contrast)].into_iter().enumerate() {
                    sums[n] += v;
                    squares[n] += v * v;
                }
            }
        }
        for v in &mut f[at..at + 6] {
            *v /= count;
        }
        for n in 0..2 {
            f[at + 6 + n] = ((squares[n] / count - (sums[n] / count).powi(2)).max(0.)).sqrt() / 128.;
        }
        at += 8;
    }
    f
}

pub(super) fn balance_paper(rgb: &[[u8; 3]]) -> bool {
    let score = features(rgb).iter().zip(COEFFICIENTS).fold(BIAS, |sum, (&x, b)| sum + x * b);
    score > 0.
}

const BIAS: f64 = 0.88517707613;
const COEFFICIENTS: [f64; 88] = [
    -27.6386435434,
    -1.7438521796,
    -0.1591530865,
    0.1007998871,
    -0.4779244577,
    -1.0481141140,
    -1.5263460323,
    2.3031935261,
    -0.0340888285,
    0.5711796199,
    -1.4211505930,
    1.2926275524,
    0.2397611351,
    0.9070223445,
    -4.0958021826,
    -0.2716052660,
    0.7414612630,
    0.9435412929,
    0.3515997912,
    4.2711010448,
    -0.6805084272,
    -2.9218369815,
    5.6623212810,
    -0.6377042032,
    10.3968523308,
    7.6590939201,
    3.5173174136,
    13.4440800896,
    17.6523347914,
    18.6284171648,
    14.3882080323,
    21.5685183396,
    20.0463247864,
    -3.2635055255,
    -2.9236761839,
    -2.8482674862,
    -3.4851492619,
    0.3441317371,
    -1.0898662616,
    5.6405253252,
    -4.2248285956,
    -4.3165107132,
    -7.6498385260,
    -9.4076202667,
    -11.5671106549,
    -11.0025473762,
    -9.0200759571,
    -17.6380965605,
    -33.2396799858,
    -0.4779534922,
    1.4637956372,
    2.6300505713,
    -2.3913244680,
    -0.8682880436,
    3.4858126011,
    -6.0269240461,
    -2.9177300383,
    9.1857145102,
    -5.6588600794,
    -4.4885181964,
    20.0778481005,
    -12.5894770449,
    -13.1817511577,
    -29.1611823787,
    0.1579129285,
    1.2635557446,
    -0.3443617675,
    1.0096066919,
    -0.9044684554,
    0.0372309064,
    3.2439205746,
    6.6817315093,
    1.3774059216,
    0.6953798669,
    -0.3568564302,
    0.5409134304,
    1.0046199645,
    0.2370242804,
    0.5267829163,
    0.6651866734,
    -0.4905460343,
    -0.3211044378,
    0.9572458537,
    -0.4621415068,
    1.1174768451,
    -0.5505566041,
    3.8453124566,
    -1.8563922386,
];
