//! Numerical behavior shared by the scanner prediction heads.

/// The reference head uses a fifth-degree polynomial for exp(-logit). Its floating-point
/// rounding changes some bytes exactly at mask quantization thresholds. Keep the
/// multiply-adds fused, including range reduction before evaluating the polynomial.
pub(crate) fn probability(logit: f32) -> f32 {
    let x = (-logit).clamp(-87.0, 87.0);
    let exponent = (x * std::f32::consts::LOG2_E) as i32;
    let r = (-(exponent as f32)).mul_add(std::f32::consts::LN_2, x);
    let mut polynomial = 1.0_f32 / 120.0;
    for coefficient in [1.0 / 24.0, 1.0 / 6.0, 0.5, 1.0, 1.0] {
        polynomial = polynomial.mul_add(r, coefficient);
    }
    // The clamp above keeps this power of two within the normal f32 range.
    let scale = f32::from_bits(((exponent + 127) as u32) << 23);
    1.0 / (1.0 + scale * polynomial)
}
