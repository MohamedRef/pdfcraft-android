//! The 3D models on a page (ISO 32000-2 §13.6), read so a renderer can draw them.

pub use pdfcraft_annot::{Activate3d, Deactivate3d, MAX_MODEL_BYTES, Model3d, Model3dActivation, Model3dKind, Model3dScene, Node3d, RenderMode3d, View3d};
pub use pdfcraft_annot::{Animation3d, AnimationKind, Section3d};

use crate::Document;

impl Document {
    /// The `/Annots` positions of the 3D annotations on 0-based `page`, in order.
    pub fn model_3d_annotations(&self, page: usize) -> Result<Vec<usize>, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d_annotations(&editor.cos, page).map_err(|e| e.to_string())
    }

    /// The decoded model of the 3D annotation at `/Annots` position `index` on 0-based `page`.
    pub fn model_3d(&self, page: usize, index: usize) -> Result<Model3d, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d(&editor.cos, page, index).map_err(|e| e.to_string())
    }

    /// Android adaptation (#1161): where the 3D annotation at `/Annots` position `index` on
    /// 0-based `page` sits and the view it opens on.
    pub fn model_3d_scene(&self, page: usize, index: usize) -> Result<Model3dScene, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d_scene(&editor.cos, page, index).map_err(|e| e.to_string())
    }

    /// Android adaptation (#1180): when and how the model of the annotation at `/Annots`
    /// position `index` on 0-based `page` comes alive on the page, and the box it is drawn in.
    pub fn model_3d_activation(&self, page: usize, index: usize) -> Result<Model3dActivation, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d_activation(&editor.cos, page, index).map_err(|e| e.to_string())
    }

    /// Android adaptation (#1165): the cross sections the opening view of the 3D annotation at
    /// `/Annots` position `index` on 0-based `page` cuts the model with.
    pub fn model_3d_sections(&self, page: usize, index: usize) -> Result<Vec<Section3d>, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d_sections(&editor.cos, page, index).map_err(|e| e.to_string())
    }

    /// Android adaptation (#1165): the animation style (`/AN`) of that annotation's 3D stream.
    pub fn model_3d_animation(&self, page: usize, index: usize) -> Result<Option<Animation3d>, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d_animation(&editor.cos, page, index).map_err(|e| e.to_string())
    }
}

/// Android adaptation (#1167): a 3D annotation's `/OnInstantiate` script and the views it can
/// show, and the runner that reads the view it sets up.
pub use pdfcraft_js::{Camera3d, MAX_3D_NODES, NodeChange3d, Scene3dOutcome, Scene3dSetup, View3dChoice, run_3d_script};

impl Document {
    /// Android adaptation (#1167): the `/OnInstantiate` JavaScript of the 3D annotation at
    /// `/Annots` position `index` on 0-based `page`, when it has one.
    pub fn model_3d_script(&self, page: usize, index: usize) -> Result<Option<String>, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d_script(&editor.cos, page, index).map_err(|e| e.to_string())
    }

    /// Android adaptation (#1167): every view of that annotation's 3D stream (`/VA`), in order;
    /// `None` for one this reader can't place.
    pub fn model_3d_views(&self, page: usize, index: usize) -> Result<Vec<Option<View3d>>, String> {
        let editor = self.editor.as_ref().ok_or("the document can't be read")?;
        pdfcraft_annot::model_3d_views(&editor.cos, page, index).map_err(|e| e.to_string())
    }
}
