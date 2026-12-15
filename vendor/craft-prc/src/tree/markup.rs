//! What a tree carries beside its geometry: markup data (PMI) [WD 7.3.10.4, 7.7], whose
//! markups, leaders and annotation entities are kept (Android adaptation, #1177), and views
//! and a scene's lights and clipping planes [WD 7.5.15-7.5.18, 7.11.13], read past and not
//! modelled. The tree section has no length to skip by, so each is read field by field.

use super::{
    AMBIENT_LIGHT, ANNOTATION_ITEM, ANNOTATION_REFERENCE, ANNOTATION_SET, DIRECTIONAL_LIGHT, LIGHT_INTENSITY_FROM, MARKUP_LINKED_ITEM, MAX_DEPTH,
    MKP_LEADER, MKP_MARKUP, MKP_VIEW, POINT_LIGHT, SPOT_LIGHT, SURF_PLANE, VIEW_FLAGS_FROM,
};
use super::{Graphics, REFERENCE_ON_PRC_BASE};
use crate::PrcError;
use crate::entity::{Ctx, malformed};

/// An `MKP_Markup` (502) as far as drawing and listing it (#1177).
#[derive(Debug, Clone, PartialEq, Default)]
pub(super) struct Mkp {
    pub(super) uid: u32,
    pub(super) name: Option<String>,
    /// Its own graphics hide it.
    pub(super) hidden: bool,
    pub(super) graphics: Graphics,
    /// The markup type and subtype [WD 7.7.4, tables of markup types].
    pub(super) kind: u32,
    pub(super) subtype: u32,
    /// The unique ids of its leaders.
    pub(super) leaders: Vec<u32>,
    /// `index_tessellation + 1`; 0 for none.
    pub(super) tessellation: u32,
}

/// A part definition's or occurrence's `MarkupData` as far as drawing it (#1177).
#[derive(Debug, Clone, PartialEq, Default)]
pub(super) struct MarkupData {
    pub(super) markups: Vec<Mkp>,
    /// Each leader's unique id and `index_tessellation + 1`.
    pub(super) leaders: Vec<(u32, u32)>,
    /// The unique ids the annotation entities name, sets and references walked.
    pub(super) annotated: Vec<u32>,
    /// Whether it holds any annotation entity.
    pub(super) has_annotations: bool,
}

impl MarkupData {
    /// The markups a viewer draws. Acrobat draws a part definition's markup only where an
    /// annotation item names it (Datalogics' `mkpgate` files); an occurrence's is drawn the
    /// same way, or every one of them when the occurrence holds no annotation entity at all.
    pub(super) fn drawn(&self, on_part: bool) -> impl Iterator<Item = &Mkp> {
        let all = !on_part && !self.has_annotations;
        self.markups.iter().filter(move |m| !m.hidden && m.tessellation != 0 && (all || self.annotated.contains(&m.uid)))
    }

    /// `index_tessellation + 1` of the leader with unique id `uid`.
    pub(super) fn leader(&self, uid: u32) -> Option<u32> {
        self.leaders.iter().find(|l| l.0 == uid).map(|l| l.1).filter(|&t| t != 0)
    }
}

impl Ctx<'_, '_> {
    /// `MarkupData` [WD 7.3.10.4]: linked items, leaders, markups, then annotation entities.
    pub(super) fn markup_data(&mut self) -> Result<MarkupData, PrcError> {
        let mut data = MarkupData::default();
        let n = self.count(1, "markup linked items")?;
        for _ in 0..n {
            self.markup_linked_item()?;
        }
        let n = self.count(1, "leaders")?;
        for _ in 0..n {
            data.leaders.push(self.leader()?);
        }
        let n = self.count(1, "markups")?;
        for _ in 0..n {
            data.markups.push(self.mkp_markup()?);
        }
        let n = self.count(1, "annotation entities")?;
        data.has_annotations = n > 0;
        for _ in 0..n {
            self.annotation_entity(0, &mut data.annotated)?;
        }
        Ok(data)
    }

    /// A counted list of `MKP_View`s.
    pub(super) fn views(&mut self) -> Result<(), PrcError> {
        let n = self.count(1, "views")?;
        for _ in 0..n {
            self.view()?;
        }
        Ok(())
    }

    /// A counted list of `ReferenceOnPRCBase`s.
    fn references(&mut self, what: &'static str) -> Result<(), PrcError> {
        self.reference_uids(what).map(|_| ())
    }

    /// A counted list of `ReferenceOnPRCBase`s: the unique id each names.
    fn reference_uids(&mut self, what: &'static str) -> Result<Vec<u32>, PrcError> {
        let n = self.count(1, what)?;
        (0..n).map(|_| self.reference_uid()).collect()
    }

    /// A `ReferenceOnPRCBase` (205), type code included: the unique id it names.
    fn reference_uid(&mut self) -> Result<u32, PrcError> {
        self.expect_type(REFERENCE_ON_PRC_BASE)?;
        let uid = match self.reference_on_prc_base_body()? {
            super::Target::Entity { uid, .. } => uid,
            super::Target::Topology { .. } => 0,
        };
        self.schema.skip_added_fields(REFERENCE_ON_PRC_BASE, &mut self.r)?;
        Ok(uid)
    }

    /// `MISC_MarkupLinkedItem` (204) [WD 7.4.5].
    // prc-rs: a `has_reference_data` flag and its reference data follow the content entity
    // reference (pdf-issues #722).
    fn markup_linked_item(&mut self) -> Result<(), PrcError> {
        self.expect_type(MARKUP_LINKED_ITEM)?;
        self.base_with_graphics()?;
        self.r.unsigned_integer()?; // local coordinate system + 1
        if self.r.bit()? {
            self.reference_data()?;
        }
        if self.r.bit()? {
            self.reference_data()?;
        }
        for _ in 0..4 {
            self.r.bit()?; // show and delete, markup and leader
        }
        self.schema.skip_added_fields(MARKUP_LINKED_ITEM, &mut self.r)?;
        self.user_data()
    }

    /// `MKP_Leader` (503) [WD 7.7.5; pdf-issues #698].
    // prc-rs: the leader's field order.
    fn leader(&mut self) -> Result<(u32, u32), PrcError> {
        self.expect_type(MKP_LEADER)?;
        self.base_with_graphics()?;
        let uid = self.uid;
        for _ in 0..2 {
            if self.r.bit()? {
                self.reference_on_prc_base()?; // first, second linked item
            }
        }
        let tessellation = self.r.unsigned_integer()?;
        self.schema.skip_added_fields(MKP_LEADER, &mut self.r)?;
        self.user_data()?;
        Ok((uid, tessellation))
    }

    /// `MKP_Markup` (502) [WD 7.7.4].
    // prc-rs: the markup's field order.
    fn mkp_markup(&mut self) -> Result<Mkp, PrcError> {
        self.expect_type(MKP_MARKUP)?;
        let (hidden, graphics) = self.base_with_graphics()?;
        let (uid, name) = (self.uid, self.name.clone().filter(|n| !n.is_empty()));
        let kind = self.r.unsigned_integer()?;
        let subtype = self.r.unsigned_integer()?;
        self.references("markup linked items")?;
        let leaders = self.reference_uids("markup leaders")?;
        let tessellation = self.r.unsigned_integer()?;
        self.schema.skip_added_fields(MKP_MARKUP, &mut self.r)?;
        self.user_data()?;
        Ok(Mkp { uid, name, hidden, graphics, kind, subtype, leaders, tessellation })
    }

    /// An annotation item (504), set (505) or reference (506) [WD 7.7.6-7.7.8]; sets nest.
    // prc-rs: the annotation entities' field orders.
    /// The unique ids an item or reference names go onto `named`.
    fn annotation_entity(&mut self, depth: usize, named: &mut Vec<u32>) -> Result<(), PrcError> {
        if depth > MAX_DEPTH {
            return Err(malformed("annotation sets nest too deep".into()));
        }
        let t = self.r.unsigned_integer()?;
        if !matches!(t, ANNOTATION_ITEM | ANNOTATION_SET | ANNOTATION_REFERENCE) {
            return Err(malformed(format!("entity type {t} as an annotation")));
        }
        self.base_with_graphics()?;
        match t {
            ANNOTATION_ITEM => named.push(self.reference_uid()?),
            ANNOTATION_SET => {
                let n = self.count(1, "annotation set")?;
                for _ in 0..n {
                    self.annotation_entity(depth + 1, named)?;
                }
            }
            _ => named.extend(self.reference_uids("annotation reference")?),
        }
        self.schema.skip_added_fields(t, &mut self.r)?;
        self.user_data()
    }

    /// `MKP_View` (501) [WD 7.7.3].
    // prc-rs: the view's field order, and its flags, linked items and filters from version
    // 8137.
    fn view(&mut self) -> Result<(), PrcError> {
        self.expect_type(MKP_VIEW)?;
        self.base_with_graphics()?;
        self.references("view annotations")?;
        self.plane()?;
        if self.r.bit()? {
            self.scene_display_parameters()?;
        }
        if self.version >= VIEW_FLAGS_FROM {
            for _ in 0..3 {
                self.r.bit()?; // annotation view, default view, direction
            }
            self.references("view linked items")?;
            let n = self.count(1, "view filters")?;
            for _ in 0..n {
                self.filter()?;
            }
        }
        self.schema.skip_added_fields(MKP_VIEW, &mut self.r)?;
        self.user_data()
    }

    /// `SURF_Plane` (86) [WD 7.11.13; pdf-issues #658]: `ContentSurface` [WD 7.11.3.2], a
    /// `Transformation3D` with no presence flag, the `Domain` [WD 8.2.4] and the
    /// parameterisation's four coefficients.
    // prc-rs: the plane's field order.
    pub(super) fn plane(&mut self) -> Result<(), PrcError> {
        self.expect_type(SURF_PLANE)?;
        if self.r.bit()? {
            self.content_prc_base()?; // base geometry: attributes and name
            self.r.unsigned_integer()?; // identifier
        }
        self.r.unsigned_integer()?; // extend type
        self.transformation_3d()?;
        for _ in 0..8 {
            self.r.double()?; // domain (4), coefficients (4)
        }
        self.schema.skip_added_fields(SURF_PLANE, &mut self.r)
    }

    /// A light (731-734) [WD 7.5.15-7.5.18].
    // prc-rs: the lights' field orders, and a directional light's intensity from version 8030
    // (pdf-issues #745).
    pub(super) fn light(&mut self) -> Result<(), PrcError> {
        let t = self.r.unsigned_integer()?;
        if !(AMBIENT_LIGHT..=SPOT_LIGHT).contains(&t) {
            return Err(malformed(format!("entity type {t} as a light")));
        }
        self.content_prc_ref_base()?;
        for _ in 0..3 {
            self.r.unsigned_integer()?; // ambient, diffuse, specular colour + 1
        }
        if matches!(t, POINT_LIGHT | SPOT_LIGHT) {
            self.vector3()?; // location
            for _ in 0..3 {
                self.r.double()?; // attenuation
            }
        }
        if matches!(t, DIRECTIONAL_LIGHT | SPOT_LIGHT) {
            self.vector3()?; // direction
        }
        if t == DIRECTIONAL_LIGHT && self.version >= LIGHT_INTENSITY_FROM {
            self.r.double()?;
        }
        if t == SPOT_LIGHT {
            self.r.double()?; // fall-off angle
            self.r.double()?; // fall-off exponent
        }
        self.schema.skip_added_fields(t, &mut self.r)
    }
}
