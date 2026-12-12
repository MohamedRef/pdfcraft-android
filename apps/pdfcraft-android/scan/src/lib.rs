//! PdfCraft Android's document scanner (#286): a camera photo becomes a straightened page image in
//! one pass, decoded once and encoded once ([`process_page`]).
//!
//! This crate is owned by the Android app, so scan work does not touch the engine crates pinned to
//! upstream (`docs/android-engine-provenance-lock.json`). Pure Rust, deterministic (the same
//! bytes for the same input, on any number of threads), bounded by the input, and never panics on
//! bad input.
//!
//! Some modules are building blocks the pipeline does not call yet (`book`, `metrics_*`,
//! `photo_mask`, `preset`, `upright_pages`); `flatten_guard` and `straightness` choose between a
//! flattened page and a straightened one when that is asked (#302); `sharpness` and `merge` are
//! called by `capture` (#296, #297), which no screen calls yet:
//! `docs/ANDROID_SCAN_BLOCKS.md` says what each gives and what is left to wire in.
#![forbid(unsafe_code)]
#![deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable)]

pub mod aligner;
pub mod aspect;
pub mod book;
pub mod book_ready;
pub mod capture;
#[cfg(any(test, feature = "synth"))]
pub mod clean_eval;
#[cfg(any(test, feature = "synth"))]
pub mod clean_pages;
pub mod defects;
pub mod detect;
pub mod adjust;
mod edges;
pub use pdfcraft_engine::camera_edges::{foreground, shutter};
mod filters;
mod eco;
mod color_boost;
mod pro_scan;
mod pro_light;
pub use pro_light::{LightOptions as ProScanLightOptions, LightReport as ProScanLightReport};
pub mod pro_model;
pub mod remove_shadows;
pub mod remove_watermark;
pub mod shadow_speckles;
pub mod geometry;
#[cfg(test)]
mod tests_document_pixels;
pub use edges::{backlit_page, clear_backdrop, detect_pixels};
pub use filters::{
    apply as apply_filter, apply_with_finger_removal as apply_filter_with_finger_removal, pro_scan as filter_pro_scan,
};
pub mod encode;
pub mod enhance;
mod error;
#[cfg(any(test, feature = "synth"))]
pub mod eval;
#[cfg(any(test, feature = "synth"))]
pub mod eval_set;
pub mod exif;
pub mod first;
pub mod flatten;
pub mod flatten_guard;
pub mod inspect;
pub mod jpeg;
pub mod flatten_lines;
pub mod level;
pub mod live;
pub mod look;
pub mod markup;
pub mod merge;
pub mod metrics_compare;
pub mod metrics_geometry;
pub mod metrics_marks;
pub mod metrics_tone;
pub mod models;
pub mod model_timing;
pub mod moire;
pub mod page;
pub mod page_kind;
mod photo;
pub mod photo_mask;
pub mod preset;
mod quad;
pub mod refine;
pub mod sharpness;
pub mod size;
pub mod still;
pub mod straightness;
#[cfg(any(test, feature = "synth"))]
pub mod synth;
pub mod tensor;
pub mod upright;
pub mod upright_pages;
pub mod warp;

pub use aspect::{AspectSource, Focal, Paper, PaperMatch, Proportions, SheetFit, proportions, proportions_by_sides, proportions_by_sides_matched, proportions_matched};
pub use capture::{MergeFrame, MergeOutcome, MergeRequest, PhotoSharpness, merge_frames, photo_sharpness};
pub use detect::{
    CornerPick, CornerRule, Detection, Finder, LookOrder, LooksBy, QuadSource, SECOND_LOOK_MOST_SIDES, SKEW_MOST, detect, detect_by, detect_in_order,
    detect_with, second_look_takes, second_look_wanted, sheet_of,
};
pub use encode::Format;
pub use enhance::{AutoOutput, AutoParams, DEFAULT_SHARPEN, PaperMode, auto};
pub use error::ScanError;
pub use flatten::{FlattenGrid, Lean, Straightened, flat_grid, predict_grid, predict_grid_again, straighten_text, trimmed_grid, trimmed_grid_with, unwarp};
pub use live::{LiveQuad, MAX_FRAME_PIXELS, detect_frame, detect_frame_at, detect_frame_by};
pub use look::Look;
pub use page::{FlattenCheck, PageBase, PageRequest, PageResult, compare_flattened, page_base, page_look, process_page};
pub use photo::{Luma, MAX_PHOTO_PIXELS, Photo, luma};
pub use quad::Quad;
pub use refine::{Pyramid, RefineOptions, Refined, SideFit, refine};
pub use upright::{Upright, turned, upright};
pub use warp::{Rgb, rectify};

#[cfg(test)]
mod tests;
#[cfg(test)]
mod tests_book;
#[cfg(test)]
mod tests_book_photo;
#[cfg(test)]
mod tests_capture;
#[cfg(test)]
mod tests_clean_eval;
#[cfg(test)]
mod tests_clean_pages;
#[cfg(test)]
mod tests_defects;
#[cfg(test)]
mod tests_inspect;
#[cfg(test)]
mod tests_detect;
#[cfg(test)]
mod tests_aligner;
#[cfg(test)]
mod tests_eval;
#[cfg(test)]
mod tests_eval_set;
#[cfg(test)]
mod tests_first;
#[cfg(test)]
mod tests_flatten;
#[cfg(test)]
mod tests_gate;
#[cfg(test)]
mod tests_flatten_guard;
#[cfg(test)]
mod tests_flatten_lines;
#[cfg(test)]
mod tests_level;
#[cfg(test)]
mod tests_merge;
#[cfg(test)]
mod tests_model_timing;
#[cfg(test)]
mod tests_metrics_compare;
#[cfg(test)]
mod tests_metrics_geometry;
#[cfg(test)]
mod tests_metrics_marks;
#[cfg(test)]
mod tests_metrics_tone;
#[cfg(test)]
mod tests_page_kind;
#[cfg(test)]
mod tests_look_reuse;
#[cfg(test)]
mod tests_markup;
#[cfg(test)]
mod tests_remove_watermark;
#[cfg(test)]
mod tests_markup_patch;
#[cfg(test)]
mod tests_size;
#[cfg(test)]
mod tests_moire;
#[cfg(test)]
mod tests_photo_mask;
#[cfg(test)]
mod tests_preset;
#[cfg(test)]
mod tests_live;
#[cfg(test)]
mod tests_proportions;
#[cfg(test)]
mod tests_refine;
#[cfg(test)]
mod tests_sharpness;
#[cfg(test)]
mod tests_straightness;
#[cfg(test)]
mod tests_synth;
#[cfg(test)]
mod tests_tensor;
#[cfg(test)]
mod tests_upright;
#[cfg(test)]
mod tests_upright_pages;
