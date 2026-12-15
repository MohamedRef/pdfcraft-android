//! Motions [ECMA-363 9.8.1] and the key-frame animations that play them on nodes [9.7.7].
//!
//! Mirrors `CIFXMotionDecoder`: each track's first and last key frames are stored whole, the
//! others as quantised differences from the frame before them.

use crate::U3dError;
use crate::bits::BitReader;
use crate::clod::{quat_mul, slerp};

mod ctx {
    pub const SIGN_TIME: u32 = 1;
    pub const DIFF_TIME: u32 = 2;
    pub const SIGN_DISPLACEMENT: u32 = 3;
    pub const DIFF_DISPLACEMENT: u32 = 4;
    pub const SIGN_ROTATION: u32 = 5;
    pub const DIFF_ROTATION: u32 = 6;
    pub const SIGN_SCALE: u32 = 7;
    pub const DIFF_SCALE: u32 = 8;
}

/// The most tracks one motion and key frames one track may hold.
const MAX_TRACKS: u32 = 4096;
const MAX_KEYS: u32 = 1 << 20;

/// Where a moving node is at one moment, relative to where it was placed.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct KeyFrame {
    /// Seconds from the start of the motion.
    pub time: f32,
    pub displacement: [f32; 3],
    /// Unit quaternion, `w` first.
    pub rotation: [f32; 4],
    pub scale: [f32; 3],
}

impl Default for KeyFrame {
    fn default() -> Self {
        KeyFrame { time: 0.0, displacement: [0.0; 3], rotation: [1.0, 0.0, 0.0, 0.0], scale: [1.0; 3] }
    }
}

/// One named track of key frames.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Track {
    pub name: String,
    pub keys: Vec<KeyFrame>,
}

/// The tracks of a motion resource.
pub(crate) fn read(r: &mut BitReader) -> Result<(String, Vec<Track>), U3dError> {
    let name = r.string()?;
    let tracks = r.u32()?;
    if tracks > MAX_TRACKS {
        return Err(U3dError::TooLarge);
    }
    let q_time = r.f32()?;
    let q_rotation = r.f32()?;
    let mut out = Vec::new();
    for _ in 0..tracks {
        let track = r.string()?;
        let count = r.u32()?;
        if count > MAX_KEYS {
            return Err(U3dError::TooLarge);
        }
        let q_displacement = r.f32()?;
        let q_scale = r.f32()?;
        let mut keys: Vec<KeyFrame> = Vec::new();
        let mut prev = KeyFrame::default();
        for j in 0..count {
            let whole = j == 0 || j + 1 == count;
            let time = if whole { r.f32()? } else { signed(r.cu8(ctx::SIGN_TIME)?, 1, q_time * r.cu32(ctx::DIFF_TIME)? as f32) };
            let d = if whole { [r.f32()?, r.f32()?, r.f32()?] } else { triple(r, ctx::SIGN_DISPLACEMENT, ctx::DIFF_DISPLACEMENT, q_displacement)? };
            let rotation = if whole {
                [r.f32()?, r.f32()?, r.f32()?, r.f32()?]
            } else {
                let signs = r.cu8(ctx::SIGN_ROTATION)?;
                let mut v = [0f32; 3];
                for c in &mut v {
                    *c = (q_rotation * r.cu32(ctx::DIFF_ROTATION)? as f32).min(1.0);
                }
                let w = (1.0 - f64::from(v[0]).powi(2) - f64::from(v[1]).powi(2) - f64::from(v[2]).powi(2)).abs().sqrt() as f32;
                let diff = [signed(signs, 1, w), signed(signs, 2, v[0]), signed(signs, 4, v[1]), signed(signs, 8, v[2])];
                quat_mul(prev.rotation, diff)
            };
            let s = if whole { [r.f32()?, r.f32()?, r.f32()?] } else { triple(r, ctx::SIGN_SCALE, ctx::DIFF_SCALE, q_scale)? };
            let key = KeyFrame {
                time: time + prev.time,
                displacement: [0, 1, 2].map(|k| d[k] + prev.displacement[k]),
                rotation,
                scale: [0, 1, 2].map(|k| s[k] + prev.scale[k]),
            };
            if r.overrun() {
                return Err(U3dError::Truncated);
            }
            keys.push(key);
            prev = key;
        }
        out.push(Track { name: track, keys });
    }
    Ok((name, out))
}

fn signed(signs: u8, bit: u8, v: f32) -> f32 {
    if signs & bit != 0 { -v } else { v }
}

fn triple(r: &mut BitReader, sign: u32, diff: u32, q: f32) -> Result<[f32; 3], U3dError> {
    let signs = r.cu8(sign)?;
    let mut v = [0f32; 3];
    for (k, c) in v.iter_mut().enumerate() {
        *c = signed(signs, 1 << k, q * r.cu32(diff)? as f32);
    }
    Ok(v)
}

/// A key-frame animation modifier [9.7.7]: which motions it plays and how.
#[derive(Debug, Clone, Default, PartialEq)]
pub(crate) struct Player {
    pub single_track: bool,
    pub playing: bool,
    pub time_scale: f32,
    /// Motion name, looped, its own time scale.
    pub motions: Vec<(String, bool, f32)>,
}

pub(crate) fn player(r: &mut BitReader) -> Result<Player, U3dError> {
    r.string()?; // modifier name
    r.u32()?; // chain index
    let attributes = r.u32()?;
    let time_scale = r.f32()?;
    let count = r.u32()?;
    if count > MAX_TRACKS {
        return Err(U3dError::TooLarge);
    }
    let mut motions = Vec::new();
    for _ in 0..count {
        let name = r.string()?;
        let looped = r.u32()? & 1 != 0;
        r.f32()?; // time offset
        let scale = r.f32()?;
        if r.overrun() {
            return Err(U3dError::Truncated);
        }
        motions.push((name, looped, scale));
    }
    r.f32()?; // blend time
    Ok(Player { single_track: attributes & 4 != 0, playing: attributes & 1 != 0, time_scale, motions })
}

/// A node's key frames, as its animation plays them.
#[derive(Debug, Clone, PartialEq)]
pub struct Motion {
    pub keys: Vec<KeyFrame>,
    pub looped: bool,
    /// Animation seconds per second of play.
    pub speed: f32,
}

impl Motion {
    /// Seconds one run of the motion lasts in play time.
    pub fn duration(&self) -> f64 {
        let last = self.keys.last().map_or(0.0, |k| f64::from(k.time));
        let speed = f64::from(self.speed);
        if speed > 0.0 && speed.is_finite() { last / speed } else { last }
    }

    /// The key frame at `seconds` of play, between the two around it (rotations along the
    /// shorter arc); looping motions wrap, others hold their last frame.
    pub fn at(&self, seconds: f64) -> KeyFrame {
        let (Some(first), Some(last)) = (self.keys.first(), self.keys.last()) else { return KeyFrame::default() };
        let speed = if self.speed > 0.0 && self.speed.is_finite() { f64::from(self.speed) } else { 1.0 };
        let mut t = seconds * speed;
        let (start, end) = (f64::from(first.time), f64::from(last.time));
        if self.looped && end > start {
            t = start + (t - start).rem_euclid(end - start);
        }
        if t <= start {
            return *first;
        }
        if t >= end {
            return *last;
        }
        let i = self.keys.partition_point(|k| f64::from(k.time) <= t).max(1);
        let (a, b) = (self.keys[i - 1], self.keys[i]);
        let span = f64::from(b.time - a.time);
        let f = if span > 0.0 { ((t - f64::from(a.time)) / span) as f32 } else { 0.0 };
        let lerp = |x: [f32; 3], y: [f32; 3]| [0, 1, 2].map(|k| x[k] + (y[k] - x[k]) * f);
        KeyFrame {
            time: t as f32,
            displacement: lerp(a.displacement, b.displacement),
            rotation: slerp(f, a.rotation, b.rotation),
            scale: lerp(a.scale, b.scale),
        }
    }
}

impl KeyFrame {
    /// Translation × rotation × scale, column-major.
    pub fn matrix(&self) -> [f64; 16] {
        let len = self.rotation.iter().map(|v| f64::from(*v).powi(2)).sum::<f64>().sqrt();
        let [w, x, y, z] = if len > 0.0 { self.rotation.map(|v| f64::from(v) / len) } else { [1.0, 0.0, 0.0, 0.0] };
        let (x2, y2, z2) = (x + x, y + y, z + z);
        let (xx, xy, xz, yy, yz, zz) = (x * x2, x * y2, x * z2, y * y2, y * z2, z * z2);
        let (wx, wy, wz) = (w * x2, w * y2, w * z2);
        let [sx, sy, sz] = self.scale.map(f64::from);
        let [tx, ty, tz] = self.displacement.map(f64::from);
        [
            (1.0 - (yy + zz)) * sx,
            (xy + wz) * sx,
            (xz - wy) * sx,
            0.0,
            (xy - wz) * sy,
            (1.0 - (xx + zz)) * sy,
            (yz + wx) * sy,
            0.0,
            (xz + wy) * sz,
            (yz - wx) * sz,
            (1.0 - (xx + yy)) * sz,
            0.0,
            tx,
            ty,
            tz,
            1.0,
        ]
    }
}
