//! PDF Craft tone response knots, in eighths of a channel level. Rows follow classic Magic Color
//! input intensity, columns follow the context named by the table. Independently fitted
//! to registered document-render pairs. No inference runtime or external model is needed.
#[rustfmt::skip]
pub(super) const NORMALIZED: [i16; 81] = [
     -64,  -49,   -3,   24,   20,   31,  112,   25,    0,
       0,  -57, -129,  -97,   27,  -19,   47,   84,    4,
       0,    0,  -63, -272, -217,  -65,   91,  547,   30,
       0,    0,    0,  -98, -300, -217, -129,  904,   44,
       0,    0,    0,   -2, -327, -195, -201,  275,  458,
       0,    0,    0,    0, -100, -300, -273,  -63,  841,
       0,    0,    0,    0,   -1, -167, -202, -142,  575,
       0,    0,    0,    0,    0,  -56,  -98,  -53,   39,
       0,    0,    0,    0,    0,  -22, -118,    7,  150,
];
#[rustfmt::skip]
pub(super) const DENSITY: [i16; 54] = [
      28,   11,   23,   33,   -5,    5,
       5,  -21,    7,  -90,  -43,    1,
     -38,  -65,   70,   82,    2,    0,
     164,  -44,   75,    0,    9,    0,
     129, -135,    8,    0,    5,    0,
      99,   -8,    1,    8,    5,    0,
      57,  -26,   23,   12,   -2,    0,
     -34,  -90,  -45,   12,   -3,    0,
     -16,  -24,  -21,   14,   -4,    0,
];
#[rustfmt::skip]
pub(super) const COLOUR: [i16; 35] = [
     -15,  -46,  -13,   24,   57,   18,    1,
    -287, -174,   68,  106,  153,  208,    9,
    -127, -280,  -59,   83,  215,  318,   12,
      -7, -348, -148,  -77,   46,  266,  302,
       0,  -42,   -5,  -26,  -20,   -8,  -13,
];
#[rustfmt::skip]
pub(super) const STROKE: [i16; 35] = [
     -14,  -37,  -69,   40,  104,    0,    0,
       0,    7,  -67,   22,  121,    0,    0,
       0,   12,  -99,   95,  156,   -2,    0,
       0,   -4,  -13,   43,   53,  -24,    0,
       0,   -3,   17,  -43,  -66,  -22,   -6,
];
#[rustfmt::skip]
pub(super) const SHADOW: [i16; 30] = [
       0,  -26,   -9,   15,   23,   21,
       0,  -25, -114,  -24,  144,  101,
      -1,   68,  -29,   56,  212, -146,
     -10,  137,   71,  -78,    8,  -93,
     -62,  -56,  -50,  -74,   25,   86,
];
