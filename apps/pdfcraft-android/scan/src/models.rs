//! The model files the scanner uses (#289). Each is pinned by size and SHA-256: a file that is
//! not exactly the one named here never reaches the model parser.
//!
//! The files are looked for in `$PDFCRAFT_MODELS` (the app unpacks its bundled models into its
//! own folder and points there) and then in the repository's `assets/models`, so tests and
//! developer tools find them without setup.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock, PoisonError};

use sha2::{Digest, Sha256};

/// A model file and what it must be.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ModelSpec {
    pub id: &'static str,
    /// The file's name in the models directory.
    pub file: &'static str,
    pub sha256: &'static str,
    pub bytes: u64,
    /// SPDX identifier of the licence the file is distributed under.
    pub licence: &'static str,
    /// Shipped in the app (`true`), or an optional download (#289, section 4).
    pub bundled: bool,
    /// Where an optional download is fetched from: an asset of a release of this repository
    /// ([`PACK_URL_PREFIX`]). Empty for a bundled model.
    pub url: &'static str,
}

/// Every optional model is an asset of a release of this repository whose tag starts with
/// `scan-models-`; the app refuses any other address (`engine/ModelDownload.kt` checks the same).
pub const PACK_URL_PREFIX: &str = "https://github.com/MohamedRef/pdfcraft-android/releases/download/scan-models-";

/// The document detector (#290): DocQuadNet-256 from MakeACopy.
pub const EDGES: &str = "edges";

/// The page flattener (#302): UVDoc.
pub const FLATTEN: &str = "flatten";

/// The orientation classifier (#339): PP-LCNet x1.0, text image orientation.
pub const UPRIGHT: &str = "upright";

/// The second page finder (#1055): DocAligner's lcnet100 corner heat maps.
pub const ALIGNER: &str = "corners";

/// Pro Scan's own network: the bilateral grid from a 256 × 256 copy of the page.
pub const PRO_GRID: &str = "pro-grid";

/// Pro Scan's own network: the residual that sharpens stroke edges, at full size.
pub const PRO_EDGE: &str = "pro-edge";

/// Color Boost's own network: the bilateral grid from a 256 × 256 copy of the page.
pub const COLOR_GRID: &str = "color-grid";
/// The book scene's own page-ready networks: when a turned page lies ready ([`crate::book_ready`]).
pub const BOOK_READY: &str = "book-ready";

/// Every model the scanner can use. `assets/models/ATTRIBUTION.txt` says where each is from.
pub static MODELS: &[ModelSpec] = &[
    ModelSpec {
        id: EDGES,
        file: "scan-edges.onnx",
        sha256: "8b5488425f8ab6ccc0186abcbe9492967afb64c1c20a08d6c6f40cd9a4e9c1e7",
        bytes: 6_700_744,
        licence: "Apache-2.0",
        bundled: true,
        url: "",
    },
    ModelSpec {
        id: FLATTEN,
        file: "scan-flatten.onnx",
        sha256: "19ce8e512df220c948295c4f1b3aa3d144ed4486ec3fb6452fce7f46139416f6",
        bytes: 15_803_619,
        licence: "MIT",
        bundled: true,
        url: "",
    },
    ModelSpec {
        id: UPRIGHT,
        file: "scan-upright.onnx",
        sha256: "96b65002cc0388d4c0e0c07ac6f3aea045ce8d46c1e3fb9e0242624ad75033fd",
        bytes: 3_439_151,
        licence: "Apache-2.0",
        bundled: true,
        url: "",
    },
    ModelSpec {
        id: ALIGNER,
        file: "scan-corners.onnx",
        sha256: "2986407066e95f87eca37b442b5b2a06fbac62957507e555eb81fb8a503bfbc2",
        bytes: 2_474_761,
        licence: "Apache-2.0",
        bundled: true,
        url: "",
    },
    ModelSpec {
        id: PRO_GRID,
        file: "scan-pro-grid.onnx",
        sha256: "8155e2dde1e247fd211b2f17eabf1cb28450da369e06b261e67cb26d60093ac0",
        bytes: 713973,
        licence: "MIT OR Apache-2.0",
        bundled: true,
        url: "",
    },
    ModelSpec {
        id: PRO_EDGE,
        file: "scan-pro-edge.onnx",
        sha256: "f9658bc2bcc3e2fc71fc302e47128f171dbcd46278d16cb125ce6e3c01387b89",
        bytes: 16697,
        licence: "MIT OR Apache-2.0",
        bundled: true,
        url: "",
    },
    ModelSpec {
        id: COLOR_GRID,
        file: "scan-color-grid.onnx",
        sha256: "bc747e66363537219e739bd77423e305e7465c8564080918bd347a5c23bd42ff",
        bytes: 713_973,
        licence: "MIT OR Apache-2.0",
        bundled: true,
        url: "",
    },
    ModelSpec {
        id: BOOK_READY,
        file: "scan-book-ready.onnx",
        sha256: "c467b50e174b6f0daf58d2de31b843fc3bfc82eac3128cb26c1bc9ec85f9457d",
        bytes: 690_517,
        licence: "MIT OR Apache-2.0",
        bundled: true,
        url: "",
    },
];

/// Whether a model can be used.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ModelState {
    /// The file is there and is the pinned one.
    Ready,
    /// No such file in any of the directories.
    Missing,
    /// A file of that name is there, but it is not the pinned one.
    Corrupt,
}

fn spec(id: &str) -> Option<&'static ModelSpec> {
    MODELS.iter().find(|m| m.id == id)
}

fn search_dirs() -> Vec<PathBuf> {
    let chosen = std::env::var_os("PDFCRAFT_MODELS").map(PathBuf::from);
    // the source tree's models, for tests and tools on a computer; never built into the app
    #[cfg(not(target_os = "android"))]
    let source = Some(std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../assets/models"));
    #[cfg(target_os = "android")]
    let source = None;
    chosen.into_iter().chain(source).collect()
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// The pinned file's bytes, or why not.
fn read(spec: &ModelSpec) -> Result<Vec<u8>, ModelState> {
    let Some(path) = search_dirs().into_iter().map(|d| d.join(spec.file)).find(|p| p.is_file()) else { return Err(ModelState::Missing) };
    // the size first: a wrong file is refused without reading it
    if std::fs::metadata(&path).map(|m| m.len()).ok() != Some(spec.bytes) {
        return Err(ModelState::Corrupt);
    }
    let bytes = std::fs::read(&path).map_err(|_| ModelState::Missing)?;
    if hex(&Sha256::digest(&bytes)) != spec.sha256 {
        return Err(ModelState::Corrupt);
    }
    Ok(bytes)
}

type Loaded = Mutex<HashMap<&'static str, Arc<rten::Model>>>;

fn loaded() -> &'static Loaded {
    static LOADED: OnceLock<Loaded> = OnceLock::new();
    LOADED.get_or_init(Loaded::default)
}

/// Whether the model `id` can be used (its file is read and hashed unless it is loaded already).
pub fn state(id: &str) -> ModelState {
    let Some(spec) = spec(id) else { return ModelState::Missing };
    if loaded().lock().unwrap_or_else(PoisonError::into_inner).contains_key(spec.id) {
        return ModelState::Ready;
    }
    read(spec).map_or_else(|state| state, |_| ModelState::Ready)
}

/// The model `id`, loaded once and kept until [`release`]. `None` when its file is missing, is
/// not the pinned one, or cannot be parsed; that is not remembered, so a model unpacked later is
/// found.
pub fn load(id: &str) -> Option<Arc<rten::Model>> {
    let spec = spec(id)?;
    let mut models = loaded().lock().unwrap_or_else(PoisonError::into_inner);
    if let Some(model) = models.get(spec.id) {
        return Some(Arc::clone(model));
    }
    let model = Arc::new(rten::Model::load(read(spec).ok()?).ok()?);
    models.insert(spec.id, Arc::clone(&model));
    Some(model)
}

/// Every model with whether it can be used, in the order of [`MODELS`] (for the app's Models list
/// and the diagnostics log). Each file that is not loaded yet is read and hashed: call it off the
/// main thread.
pub fn states() -> Vec<(&'static ModelSpec, ModelState)> {
    MODELS.iter().map(|m| (m, state(m.id))).collect()
}

/// Drop the loaded models (when memory is short); they load again when next needed.
pub fn release() {
    loaded().lock().unwrap_or_else(PoisonError::into_inner).clear();
}

#[cfg(test)]
mod look_tag_tests {
    use super::*;

    /// The Android app keys cached scan pages by a look tag (`ScanFilters.portableRecipe`). A
    /// look's network file that changes without its tag changing leaves old pages showing the
    /// old look (#1116). When this fails: bump the tag in `ScanFilters.java`, then pin the new
    /// hash and tag here together.
    const LOOK_TAGS: &[(&str, &str, &str)] = &[
        (PRO_GRID, "8155e2dde1e247fd211b2f17eabf1cb28450da369e06b261e67cb26d60093ac0", "|pdfcraft-pro-scan-net-v2"),
        (PRO_EDGE, "f9658bc2bcc3e2fc71fc302e47128f171dbcd46278d16cb125ce6e3c01387b89", "|pdfcraft-pro-scan-net-v2"),
        (COLOR_GRID, "bc747e66363537219e739bd77423e305e7465c8564080918bd347a5c23bd42ff", "|pdfcraft-color-boost-net-v1"),
    ];

    const SCAN_FILTERS: &str = include_str!(
        "../../android/app/src/main/java/io/github/artcraftandroid/pdfcraft/scanner/ScanFilters.java"
    );

    #[test]
    fn a_look_network_changes_only_with_its_cache_tag() {
        for (id, sha, tag) in LOOK_TAGS {
            let spec = MODELS.iter().find(|m| m.id == *id).expect("look model listed");
            assert_eq!(
                spec.sha256, *sha,
                "{id} changed: bump its look tag {tag} in ScanFilters.java and pin both here (#1116)"
            );
            assert!(
                SCAN_FILTERS.contains(&format!("\"{tag}\"")),
                "ScanFilters.java no longer returns {tag}: pin the new tag here (#1116)"
            );
        }
    }
}
