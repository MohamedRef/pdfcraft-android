//! A reader for U3D (Universal 3D, ECMA-363 4th edition) files, the other 3D format PDF embeds
//! beside PRC.
//!
//! [`read`] walks the file's blocks, rebuilds each CLOD mesh to its full resolution (base mesh plus
//! progressive vertex splits), places every model node in the world through its parents, and
//! colours its faces from their shaders' materials or vertex colours. Line sets, point sets,
//! textures, lights, views, animation and skeletons are skipped.
//!
//! The arithmetic decoding and the progressive mesh rebuild follow the reference implementation,
//! Intel's U3D sample software (Apache 2.0); see `bits` and `clod`. Untrusted input is bounded
//! ([`MAX_TRIANGLES`], [`clod::MAX_ELEMENTS`]) and never panics.
#![forbid(unsafe_code)]
#![deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable)]

mod bits;
mod clod;
mod motion;
mod scene;
mod sets;
#[cfg(test)]
mod tests;
#[cfg(test)]
mod tests_parts;
mod texture;

pub use motion::{KeyFrame, Motion};
pub use scene::{Animation, Scene, SceneMesh, SceneTexture, SceneWire, Step, read};
pub use texture::{ImageFormat, Texture, TextureImage, channels};

/// The most triangles [`read`] places over every model node.
pub const MAX_TRIANGLES: usize = 1 << 24;

/// Why a U3D file could not be read.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
#[non_exhaustive]
pub enum U3dError {
    #[error("not a U3D file")]
    NotU3d,
    #[error("the U3D file ends early")]
    Truncated,
    #[error("the U3D file is damaged: {0}")]
    Malformed(&'static str),
    #[error("the U3D file's compressed data is damaged")]
    Coder,
    #[error("the U3D model is too large")]
    TooLarge,
    #[error("the U3D file has no triangle mesh to show")]
    NothingToDraw,
}
