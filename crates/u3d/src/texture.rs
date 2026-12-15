//! Texture resources [ECMA-363 9.7.6]: a declaration naming the picture's size and the images
//! it is made of, then one continuation block per image carrying its JPEG or PNG bytes.

use crate::U3dError;
use crate::bits::BitReader;

/// The most images one texture may be built from.
const MAX_IMAGES: u32 = 64;
/// The largest side a texture may declare.
const MAX_SIDE: u32 = 1 << 14;

/// How one image of a texture is stored.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[non_exhaustive]
pub enum ImageFormat {
    /// Colour JPEG.
    Jpeg24,
    /// PNG, any channels.
    Png,
    /// Greyscale JPEG.
    Jpeg8,
    /// TIFF (rare).
    Tiff,
    Other(u8),
}

/// The colour channels an image provides, as bit flags.
pub mod channels {
    pub const ALPHA: u8 = 1;
    pub const BLUE: u8 = 2;
    pub const GREEN: u8 = 4;
    pub const RED: u8 = 8;
    pub const LUMINANCE: u8 = 16;
}

/// One stored image of a texture and the channels of the picture it fills.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TextureImage {
    pub format: ImageFormat,
    /// [`channels`] flags.
    pub channels: u8,
    /// The encoded image; empty when it lives in an external file (not read) or never came.
    pub data: Vec<u8>,
    /// Set when the image is a file outside the U3D (its URLs), which is not read.
    pub external: bool,
}

/// A texture: its size and the images that make it up.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Texture {
    pub name: String,
    pub width: u32,
    pub height: u32,
    pub images: Vec<TextureImage>,
}

/// The declaration block.
pub(crate) fn declare(r: &mut BitReader) -> Result<Texture, U3dError> {
    let name = r.string()?;
    let height = r.u32()?;
    let width = r.u32()?;
    r.u8()?; // picture type
    let count = r.u32()?;
    if count > MAX_IMAGES || width > MAX_SIDE || height > MAX_SIDE {
        return Err(U3dError::TooLarge);
    }
    let mut images = Vec::new();
    for _ in 0..count {
        let format = match r.u8()? {
            1 => ImageFormat::Jpeg24,
            2 => ImageFormat::Png,
            3 => ImageFormat::Jpeg8,
            4 => ImageFormat::Tiff,
            n => ImageFormat::Other(n),
        };
        let channels = r.u8()?;
        let attributes = r.u16()?;
        let external = attributes & 1 != 0;
        if external {
            let urls = r.u32()?;
            for _ in 0..urls.min(MAX_IMAGES) {
                r.string()?;
            }
        } else {
            r.u32()?; // byte count
        }
        if r.overrun() {
            return Err(U3dError::Truncated);
        }
        images.push(TextureImage { format, channels, data: Vec::new(), external });
    }
    Ok(Texture { name, width, height, images })
}

/// A continuation block: the texture's name, the image index and the image's bytes.
pub(crate) fn continuation<'a>(r: &mut BitReader, body: &'a [u8]) -> Result<(String, u32, &'a [u8]), U3dError> {
    let name = r.string()?;
    let index = r.u32()?;
    if r.overrun() {
        return Err(U3dError::Truncated);
    }
    Ok((name, index, body.get(r.byte_pos()..).unwrap_or_default()))
}
