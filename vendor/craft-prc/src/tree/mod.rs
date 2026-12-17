//! The product tree: the tree section (`FileStructureTree`, 304), the globals' styles and
//! coordinate systems (303) and the model file (301), walked into placed tessellations
//! [WD 7.3.3-7.3.11, 7.5, 7.6].
//!
//! Views, scene lights and clipping planes are read past and not modelled. Markups (PMI) are
//! placed by [`PrcFile::markups`] (Android adaptation, #1177).

// prc-rs: where the working draft leaves an entity's field order open, the order here is
// prc-rs's format description's; each such entity's reader carries its own marker.

use std::sync::Arc;

use crate::bits::{BitReader, Budget};
use crate::container::offset;
use crate::entity::{Ctx, malformed};
use crate::geometry::{Matrix, Vec3};
use crate::{PrcError, PrcFile, Schema, SectionKind, UniqueId};

mod markup;
mod node;
mod overrides;
mod read;
mod style;
mod walk;

pub use node::{ModelNode, NameSource};
pub use overrides::EntityOverrides;
use overrides::{Override, Target};
pub(crate) use style::Graphics;
use style::{Globals, Paint, resolve_style};
pub use style::{Finish, Rgba, StyleAlpha, Texture};
use walk::{At, Walk};

const BASE_WITH_GRAPHICS: u32 = 2;
const MODEL_FILE: u32 = 301;
const FILE_STRUCTURE: u32 = 302;
const FILE_STRUCTURE_GLOBALS: u32 = 303;
const FILE_STRUCTURE_TREE: u32 = 304;
const PRODUCT_OCCURRENCE: u32 = 310;
const PART_DEFINITION: u32 = 311;
const FILTER: u32 = 320;
const SURF_PLANE: u32 = 86;
const CARTESIAN_TRANSFORMATION: u32 = 202;
const ENTITY_REFERENCE: u32 = 203;
const MARKUP_LINKED_ITEM: u32 = 204;
const REFERENCE_ON_PRC_BASE: u32 = 205;
const REFERENCE_ON_TOPOLOGY: u32 = 206;
const GENERAL_TRANSFORMATION: u32 = 207;
const RI_BREP_MODEL: u32 = 232;
const RI_CURVE: u32 = 233;
const RI_DIRECTION: u32 = 234;
const RI_PLANE: u32 = 235;
const RI_POINT_SET: u32 = 236;
const RI_POLY_BREP_MODEL: u32 = 237;
const RI_POLY_WIRE: u32 = 238;
const RI_SET: u32 = 239;
const RI_COORDINATE_SYSTEM: u32 = 240;
const MKP_VIEW: u32 = 501;
const MKP_MARKUP: u32 = 502;
const MKP_LEADER: u32 = 503;
const ANNOTATION_ITEM: u32 = 504;
const ANNOTATION_SET: u32 = 505;
const ANNOTATION_REFERENCE: u32 = 506;
const STYLE: u32 = 701;
const MATERIAL: u32 = 702;
const PICTURE: u32 = 703;
const TEXTURE_APPLICATION: u32 = 711;
const TEXTURE_DEFINITION: u32 = 712;
const TEXTURE_TRANSFORMATION: u32 = 713;
const LINE_PATTERN: u32 = 721;
const AMBIENT_LIGHT: u32 = 731;
const POINT_LIGHT: u32 = 732;
const DIRECTIONAL_LIGHT: u32 = 733;
const SPOT_LIGHT: u32 = 734;
const SCENE_DISPLAY_PARAMETERS: u32 = 741;
const CAMERA: u32 = 742;
/// prc-rs: a scene's `is_absolute` exists from this authoring version.
const ABSOLUTE_SCENE_FROM: u32 = 8137;
/// prc-rs: a view's flags, linked items and filters exist from this authoring version.
const VIEW_FLAGS_FROM: u32 = 8137;
/// prc-rs: a directional light's intensity exists from this authoring version.
const LIGHT_INTENSITY_FROM: u32 = 8030;
/// `TextureDefinition` mapping type "operator" and function "blend", 0-based
/// (pdf-issues #485).
const TEXTURE_MAPPING_OPERATOR: i32 = 3;
const TEXTURE_FUNCTION_BLEND: i32 = 3;
/// Texture application mode: alpha test [WD 7.5.7].
const TEXTURE_ALPHA_TEST: u8 = 0x02;

/// Ceiling on `RI_Set` nesting, the occurrence walk's depth and a prototype chain's length.
const MAX_DEPTH: usize = 64;
/// Ceiling on occurrences visited in one walk: prototypes share subtrees, so a small file can
/// describe an exponential walk.
const MAX_VISITS: usize = 1 << 20;
/// Ceiling on placements one walk yields.
pub const MAX_PLACEMENTS: usize = 1 << 20;

/// `GraphicsContent` behaviour bits [WD 7.2.4.2].
const SHOW: u16 = 0x0001;
const SON_HERIT_COLOR: u16 = 0x0008;
const FATHER_HERIT_COLOR: u16 = 0x0010;
const REMOVED: u16 = 0x2000;
/// `product_behavior` SUPPRESSED [WD 7.3.10].
const SUPPRESSED: u8 = 0x01;

/// Per file structure, entry `b` is the paint of biased style `b`.
type Palettes = Arc<[Arc<[Option<Paint>]>]>;

/// A tessellation drawn at a place in the model: world = [`Self::matrix`] × the
/// tessellation's own coordinates.
#[derive(Debug, Clone, PartialEq)]
#[non_exhaustive]
pub struct Placement {
    /// Index into [`PrcFile::file_structures`].
    pub file_structure: usize,
    /// Index into that file structure's [`tessellations`](crate::FileStructure::tessellations),
    /// as the tree stores it: [`PrcFile::placements`] does not decode that section, so an
    /// index past its end is the caller's to refuse.
    pub tessellation: usize,
    /// The occurrence path's locations, then the representation item's coordinate systems.
    pub matrix: Matrix,
    /// The colour of the style the tree resolves for this item; `None` when no style
    /// reaches it or the style names no colour this reader resolves (a textured material
    /// without a base). Faces with their own style are coloured by
    /// [`Self::triangle_colours`].
    pub colour: Option<Rgba>,
    /// The names of the representation sets holding this item, then its own, outermost
    /// first, where they have one, each with its PRC unique identifier (`unique_identifier`
    /// [WD 7.2.3], which tells apart same-named instances): the finer parts a model-tree
    /// panel lists under a part (a building's walls and trees are often sets and items of
    /// one part).
    pub names: Vec<(String, u32)>,
    /// PdfCraft patch (#1178): a B-rep model's exact body, `(context, body)` as stored [WD
    /// 7.6.2]. With no tessellation the placement's [`Self::tessellation`] is `usize::MAX`;
    /// only [`PrcFile::placements_with_exact`] lists such placements.
    pub exact: Option<(u32, u32)>,
    /// The graphics from the root to this item, outermost first.
    chain: Vec<Graphics>,
    palettes: Palettes,
    /// An occurrence's entity reference replacing the item's style.
    item_override: Option<Graphics>,
    /// Per face index, sorted, an entity reference replacing that face's style.
    face_overrides: Vec<(u32, Graphics)>,
}

/// A markup (PMI) drawn at a place in the model (Android adaptation, #1177): world =
/// [`Self::matrix`] × its tessellations' own coordinates. Its tessellations are
/// [`Tessellation::Markup`](crate::Tessellation::Markup)s of its file structure.
#[derive(Debug, Clone, PartialEq)]
#[non_exhaustive]
pub struct MarkupPlacement {
    /// Index into [`PrcFile::file_structures`].
    pub file_structure: usize,
    /// The markup's own tessellation, then its leaders', as indices into that structure's
    /// tessellations (unchecked, as [`Placement::tessellation`]).
    pub tessellations: Vec<usize>,
    /// The occurrence path's locations.
    pub matrix: Matrix,
    /// The markup's name, when it has one.
    pub name: Option<String>,
    /// Its PRC unique identifier.
    pub uid: u32,
    /// Its markup type and subtype as stored [WD 7.7.4] (1 text, 2 dimension, 9 GD&T and so on).
    pub kind: u32,
    pub subtype: u32,
    /// The colour its style resolves to, for what its drawing does not colour itself.
    pub colour: Option<Rgba>,
    /// Index into [`PrcFile::model_tree`] of the occurrence it is drawn under.
    pub node: usize,
    look: Arc<MarkupLook>,
}

/// What markup drawing takes from a file structure's globals: its colours, and per style the
/// lengths of its line pattern.
#[derive(Debug, Clone, PartialEq, Default)]
struct MarkupLook {
    colours: Vec<Rgba>,
    /// Per style, its line pattern's lengths; `None` for a style with none.
    style_patterns: Vec<Option<Vec<f64>>>,
    first_pattern: Option<Vec<f64>>,
}

impl MarkupLook {
    fn of(g: &Globals) -> Self {
        let usable = |p: &Vec<f64>| p.len() >= 2 && p.iter().all(|x| x.is_finite() && *x >= 0.0) && p.iter().any(|x| *x > 0.0);
        let pattern = |biased_index: u32| style::biased(&g.line_patterns, biased_index).filter(|p| usable(p)).cloned();
        MarkupLook {
            colours: g.colours.clone(),
            style_patterns: g.styles.iter().map(|s| pattern(s.line_pattern)).collect(),
            first_pattern: g.line_patterns.first().filter(|p| usable(p)).cloned(),
        }
    }
}

impl MarkupPlacement {
    /// Colour `index` of the globals' colours, which a markup's colour entity names.
    #[must_use]
    pub fn colour_at(&self, index: u32) -> Option<Rgba> {
        self.look.colours.get(offset(index)).copied()
    }

    /// The dash and gap lengths a markup's line stipple asks for, as Adobe Acrobat reads it
    /// (Datalogics' `mkpstip` files): the code is a line style counted from 1, whose line
    /// pattern gives the proportions; a style with none takes the file's first pattern; 0 is
    /// an equal dash and gap. `None` draws solid: a style that does not exist, or no pattern in
    /// the file.
    #[must_use]
    pub fn dashes(&self, stipple: u32) -> Option<Vec<f64>> {
        let Some(style) = stipple.checked_sub(1) else { return Some(vec![1.0, 1.0]) };
        self.look.style_patterns.get(offset(style))?.clone().or_else(|| self.look.first_pattern.clone())
    }
}

/// The paint of the style `won` names, in its file structure's globals.
fn paint_of(palettes: &Palettes, won: Graphics) -> Option<Paint> {
    palettes.get(won.fs)?.get(offset(won.style)).copied().flatten()
}

impl Placement {
    /// Android adaptation (#1164): the light, shine and picture of the material the tree
    /// resolves for this item as a whole (faces with their own style are not looked at).
    #[must_use]
    pub fn finish(&self) -> Finish {
        let won = self.item_override.unwrap_or_else(|| resolve_style(&self.chain));
        let mut finish = paint_of(&self.palettes, won).map(|p| p.finish).unwrap_or_default();
        if let Some(t) = &mut finish.texture {
            t.file_structure = won.fs;
        }
        finish
    }

    /// Per triangle of `mesh` (this placement's tessellation), its colour as
    /// [`Self::colour`] describes, with each face's own style taking part in the inheritance
    /// [WD 7.2.4, 7.8.6]; `None` when no face of `mesh` carries a style or an override, so
    /// every triangle is [`Self::colour`].
    ///
    /// Android adaptation: a triangle with its own point colours
    /// ([`crate::TriangleMesh::triangle_colours`]) is drawn in them unless an override (of its
    /// face or of the whole item) names its graphics.
    #[must_use]
    pub fn triangle_colours(&self, mesh: &crate::TriangleMesh) -> Option<Vec<Option<Rgba>>> {
        let pointed = mesh.triangle_colours.len() == mesh.triangles.len() && mesh.triangle_colours.iter().any(Option::is_some);
        if mesh.triangle_styles.is_empty() && self.face_overrides.is_empty() && !pointed {
            return None;
        }
        let mut looks = self.styled_colours(mesh);
        if pointed {
            let faces = overrides::triangle_faces(mesh);
            for (k, (look, own)) in looks.iter_mut().zip(&mesh.triangle_colours).enumerate() {
                let Some(c) = own else { continue };
                if self.face_override(&faces, k).or(self.item_override).is_none() {
                    let [r, g, b, a] = c.map(|v| f64::from(v) / 255.0);
                    *look = Some(Rgba { r, g, b, a });
                }
            }
        }
        Some(looks)
    }

    /// The graphics override of the face triangle `k` lies in (`faces` from
    /// `overrides::triangle_faces`), if any.
    fn face_override(&self, faces: &[u32], k: usize) -> Option<Graphics> {
        let f = faces.get(k)?;
        let i = self.face_overrides.binary_search_by_key(f, |(i, _)| *i).ok()?;
        self.face_overrides.get(i).map(|(_, g)| *g)
    }

    /// [`Self::triangle_colours`] from styles and overrides alone, one entry per triangle.
    fn styled_colours(&self, mesh: &crate::TriangleMesh) -> Vec<Option<Rgba>> {
        let faces = overrides::triangle_faces(mesh);
        let by_face = |k: usize| self.face_override(&faces, k);
        let colour = |won| paint_of(&self.palettes, won).map(|p| p.rgba);
        if mesh.triangle_styles.is_empty() {
            let whole = self.item_override.unwrap_or_else(|| resolve_style(&self.chain));
            return (0..mesh.triangles.len()).map(|k| colour(by_face(k).unwrap_or(whole))).collect();
        }
        let mut chain = self.chain.clone();
        chain.push(Graphics::default());
        let looks = mesh.triangle_styles.iter().enumerate().map(|(k, s)| {
            if let Some(won) = by_face(k).or(self.item_override) {
                return colour(won);
            }
            if let Some(last) = chain.last_mut() {
                *last = Graphics { style: s.style, bits: s.behaviour, fs: self.file_structure };
            }
            colour(resolve_style(&chain))
        });
        looks.collect()
    }
}

/// A representation item that can be drawn, flattened out of any `RI_Set`.
#[derive(Debug, Clone, PartialEq)]
struct Item {
    /// `index_local_coordinate_system + 1` of each enclosing set and the item, outermost
    /// first; 0 entries dropped.
    local: Vec<u32>,
    /// `index_tessellation + 1`; 0 only for a B-rep model drawn from its exact geometry.
    tessellation: u32,
    /// The part's graphics, each enclosing set's, then the item's own.
    graphics: Vec<Graphics>,
    /// The PRC unique id of each enclosing set, then the item's own.
    uids: Vec<u32>,
    /// A B-rep model's stored `(context, body)` ids [WD 7.6.2].
    brep: Option<(u32, u32)>,
    /// The name and unique identifier of each enclosing set, then the item's, where they have
    /// a name.
    names: Vec<(String, u32)>,
}

/// A `ProductOccurrence` (310) as far as placing and naming.
#[derive(Debug, Clone, PartialEq, Default)]
struct Product {
    uid: u32,
    part: u32,
    prototype: u32,
    prototype_fs: Option<UniqueId>,
    external: u32,
    external_fs: Option<UniqueId>,
    sons: Vec<u32>,
    /// Its own graphics hide it (Show clear or Removed set).
    hidden: bool,
    suppressed: bool,
    graphics: Graphics,
    location: Option<Matrix>,
    name: Option<String>,
    /// Its entity references that name a target.
    overrides: Vec<Override>,
    /// Its markup data (#1177).
    markups: markup::MarkupData,
}

/// One file structure's tree section.
#[derive(Debug, Clone, PartialEq, Default)]
struct Tree {
    parts: Vec<Vec<Item>>,
    /// Each part definition's name, parallel to `parts`.
    part_names: Vec<Option<String>>,
    /// Each part definition's markup data, parallel to `parts` (#1177).
    part_markups: Vec<markup::MarkupData>,
    products: Vec<Product>,
}

/// The model file's roots: file structure id and biased occurrence index.
#[derive(Debug, Clone, PartialEq)]
struct ModelFile {
    roots: Vec<(UniqueId, u32)>,
    units_in_mm: f64,
    units_from_cad_file: bool,
}

/// The unit a PRC model's coordinates are in, from its model file [WD 7.3.3].
#[derive(Debug, Clone, Copy, PartialEq)]
#[non_exhaustive]
pub struct ModelUnits {
    /// Millimetres per model unit: 1 for millimetres, 25.4 for inches.
    pub mm_per_unit: f64,
    /// The file says the unit is the CAD system's own. When `false` it is the exporter's
    /// default and may not be the model's real scale, so a measurement should say the unit
    /// is assumed.
    pub from_cad_file: bool,
}

impl PrcFile {
    /// Where each drawable tessellation sits in the model: the product-occurrence tree walked
    /// from the model file's roots, each occurrence's location composed onto its father's,
    /// and each representation item's local coordinate systems applied last [WD 7.3.10.1,
    /// 7.6.3.2], coloured with [`StyleAlpha::ZeroUnset`] and entity references applied by
    /// [`EntityOverrides::Subtree`]. Suppressed occurrences and hidden entities are left
    /// out; a tessellation several occurrences draw appears once per occurrence. Empty when
    /// the file stores no tree ([`Self::stores_tree`]).
    ///
    /// # Errors
    /// [`PrcError::Unsupported`] when an item or an entity reference names a reference
    /// coordinate system and the globals carry fill patterns; [`PrcError::Malformed`] for a tree index naming no entity,
    /// a cycle of occurrences or prototypes, or a tree past [`MAX_PLACEMENTS`] or the depth
    /// ceiling; read errors as [`crate::FileStructure::tessellations`].
    pub fn placements(&self) -> Result<Vec<Placement>, PrcError> {
        self.placements_with(StyleAlpha::default(), EntityOverrides::default())
    }

    /// [`Self::placements`], combining style transparency with material alpha by `rule` and
    /// applying occurrences' entity references by `scope`.
    ///
    /// # Errors
    /// As [`Self::placements`].
    pub fn placements_with(&self, rule: StyleAlpha, scope: EntityOverrides) -> Result<Vec<Placement>, PrcError> {
        Ok(self.walk(rule, scope)?.0)
    }

    /// The assembly tree as a model-tree panel lists it: every product occurrence the model
    /// file's roots reach, depth first, with its display name and stored visibility. Hidden
    /// and suppressed subtrees are listed (with `drawn` false) though [`Self::placements`]
    /// leaves them out; each node's `placements` range indexes that list, so attributes each
    /// placed mesh to its part. Empty when the file stores no tree.
    ///
    /// # Errors
    /// As [`Self::placements`].
    pub fn model_tree(&self) -> Result<Vec<ModelNode>, PrcError> {
        Ok(self.walk(StyleAlpha::default(), EntityOverrides::default())?.1)
    }

    /// The markups (PMI) a viewer draws, placed as [`Self::placements`] places geometry
    /// (Android adaptation, #1177): those of each drawn occurrence and of the part definition it
    /// draws. A part definition's markup is drawn only where one of its annotation entities
    /// names it, as Adobe Acrobat does; an occurrence's likewise, or all of them when it holds
    /// no annotation entity. Hidden markups are left out.
    ///
    /// # Errors
    /// As [`Self::placements`].
    pub fn markups(&self) -> Result<Vec<MarkupPlacement>, PrcError> {
        Ok(self.walk_all(StyleAlpha::default(), EntityOverrides::default(), Budget::FULL, false)?.markups)
    }

    /// PdfCraft patch (#1178): [`Self::placements`] and [`Self::model_tree`] from one walk that
    /// also lists B-rep models stored without a tessellation (their [`Placement::exact`] names
    /// the body to cut into triangles, their [`Placement::tessellation`] is `usize::MAX`), so
    /// the tree's placement ranges index this list.
    ///
    /// # Errors
    /// As [`Self::placements`].
    pub fn placements_with_exact(&self) -> Result<(Vec<Placement>, Vec<ModelNode>), PrcError> {
        self.walk_inner(StyleAlpha::default(), EntityOverrides::default(), Budget::FULL, true)
    }

    /// Whether the file stores a tree: its model file holds an entity. ISO 14739-1 requires
    /// one, but a tessellation-only file still draws (unplaced), so its absence reads as an
    /// empty tree, not an error.
    #[must_use]
    pub fn stores_tree(&self) -> bool {
        self.model_file.iter().any(|&b| b != 0)
    }

    /// The unit the model's coordinates are in. `None` when the file stores no tree
    /// ([`Self::stores_tree`]) or the stored unit is not a positive finite number.
    ///
    /// # Errors
    /// [`PrcError::Malformed`] or a read error when the model file is stored but does not read.
    pub fn units(&self) -> Result<Option<ModelUnits>, PrcError> {
        if !self.stores_tree() {
            return Ok(None);
        }
        let mut r = BitReader::with_budget(&self.model_file, Budget::FULL);
        let schema = Schema::read(&mut r)?;
        let model = Ctx::new(r, &schema, self.header.authoring_version).model_file()?;
        let mm = model.units_in_mm;
        Ok((mm.is_finite() && mm > 0.0).then_some(ModelUnits { mm_per_unit: mm, from_cad_file: model.units_from_cad_file }))
    }

    fn walk(&self, rule: StyleAlpha, scope: EntityOverrides) -> Result<(Vec<Placement>, Vec<ModelNode>), PrcError> {
        self.walk_within(rule, scope, Budget::FULL)
    }

    /// [`Self::walk`] with `budget` shared by all its readers.
    pub(crate) fn walk_within(&self, rule: StyleAlpha, scope: EntityOverrides, budget: Budget) -> Result<(Vec<Placement>, Vec<ModelNode>), PrcError> {
        self.walk_inner(rule, scope, budget, false)
    }

    /// [`Self::walk_within`]; `exact` also places items drawn only from exact geometry.
    fn walk_inner(&self, rule: StyleAlpha, scope: EntityOverrides, budget: Budget, exact: bool) -> Result<(Vec<Placement>, Vec<ModelNode>), PrcError> {
        let w = self.walk_all(rule, scope, budget, exact)?;
        Ok((w.out, w.nodes))
    }

    /// The whole walk: placements, the tree and the markups (#1177).
    fn walk_all(&self, rule: StyleAlpha, scope: EntityOverrides, budget: Budget, exact: bool) -> Result<Walked, PrcError> {
        if !self.stores_tree() {
            return Ok(Walked::default());
        }
        // One allowance for the whole walk, so many sections cannot each spend a full one.
        let mut left = budget;
        let mut trees = Vec::with_capacity(self.file_structures.len());
        for fs in &self.file_structures {
            // The globals open with the schema every reader of this structure uses: read it
            // once, charged to the walk, and go on from there for the globals themselves.
            let mut globals_reader = BitReader::with_budget(fs.section(SectionKind::Globals), left);
            let schema = Schema::read(&mut globals_reader)?;
            left = globals_reader.budget();
            let mut ctx = Ctx::new(BitReader::with_budget(fs.section(SectionKind::Tree), left), &schema, fs.authoring_version);
            let tree = ctx.file_structure_tree()?;
            left = ctx.r.budget();
            // The globals carry the coordinate systems and the colours; colours alone are not
            // worth refusing the placements over.
            let mut ctx = Ctx::new(globals_reader.with_remaining(left), &schema, fs.authoring_version);
            let globals = ctx.globals();
            left = ctx.r.budget();
            let globals = match globals {
                Ok(g) => g,
                Err(e) if places_by_system(&tree) => return Err(e),
                Err(_) => Globals::default(),
            };
            trees.push((fs.id, tree, globals));
        }
        let mut r = BitReader::with_budget(&self.model_file, left);
        let schema = Schema::read(&mut r)?;
        let model = Ctx::new(r, &schema, self.header.authoring_version).model_file()?;
        let mut walk = Walk::new(trees.iter().map(|(id, t, g)| (*id, t, g)).collect(), rule, scope);
        walk.exact = exact;
        for (id, root) in model.roots {
            let fs = trees.iter().position(|t| t.0 == id).ok_or_else(|| malformed("a root names an unknown file structure".into()))?;
            if let Some(index) = root.checked_sub(1) {
                walk.occurrence(fs, offset(index), &Matrix::IDENTITY, &[], At::ROOT)?;
            }
        }
        Ok(Walked { out: walk.out, nodes: walk.nodes, markups: walk.markups })
    }
}

/// What a walk yields.
#[derive(Debug, Default)]
struct Walked {
    out: Vec<Placement>,
    nodes: Vec<ModelNode>,
    markups: Vec<MarkupPlacement>,
}

/// Whether an item of `tree`, or an entity reference one of its occurrences holds, names a
/// coordinate system: then the globals that store them must have been read.
fn places_by_system(tree: &Tree) -> bool {
    tree.parts.iter().flatten().any(|i| !i.local.is_empty()) || tree.products.iter().flat_map(|p| &p.overrides).any(|o| o.local != 0)
}

#[cfg(test)]
impl PrcFile {
    /// Each file structure's materials' emissive colours, in material order.
    pub(crate) fn material_emissives(&self) -> Result<Vec<Vec<Option<Rgba>>>, PrcError> {
        let of = |fs: &crate::FileStructure| {
            let mut r = BitReader::new(fs.section(SectionKind::Globals));
            let schema = Schema::read(&mut r)?;
            Ok(Ctx::new(r, &schema, fs.authoring_version).globals()?.emissives())
        };
        self.file_structures.iter().map(of).collect()
    }
}

#[cfg(test)]
mod markup_tests;
#[cfg(test)]
mod tests;
