package io.github.artcraftandroid.pdfcraft.ui.viewer

import androidx.annotation.StringRes
import io.github.artcraftandroid.pdfcraft.R

/** The title of the accessibility rule [id] in the app's language; null for a rule this app doesn't know, which keeps the engine's English name. */
@StringRes
internal fun a11yRuleTitle(id: String): Int? = when (id) {
    "permission-flag" -> R.string.a11y_rule_permission_flag
    "image-only" -> R.string.a11y_rule_image_only
    "tagged-pdf" -> R.string.a11y_rule_tagged_pdf
    "logical-reading-order" -> R.string.a11y_rule_logical_reading_order
    "primary-language" -> R.string.a11y_rule_primary_language
    "title" -> R.string.a11y_rule_title
    "bookmarks" -> R.string.a11y_rule_bookmarks
    "color-contrast" -> R.string.a11y_rule_color_contrast
    "tagged-content" -> R.string.a11y_rule_tagged_content
    "tagged-annotations" -> R.string.a11y_rule_tagged_annotations
    "tab-order" -> R.string.a11y_rule_tab_order
    "character-encoding" -> R.string.a11y_rule_character_encoding
    "tagged-multimedia" -> R.string.a11y_rule_tagged_multimedia
    "screen-flicker" -> R.string.a11y_rule_screen_flicker
    "scripts" -> R.string.a11y_rule_scripts
    "timed-responses" -> R.string.a11y_rule_timed_responses
    "navigation-links" -> R.string.a11y_rule_navigation_links
    "tagged-form-fields" -> R.string.a11y_rule_tagged_form_fields
    "field-descriptions" -> R.string.a11y_rule_field_descriptions
    "figures-alt-text" -> R.string.a11y_rule_figures_alt_text
    "nested-alt-text" -> R.string.a11y_rule_nested_alt_text
    "alt-text-associated" -> R.string.a11y_rule_alt_text_associated
    "alt-text-hides-annotation" -> R.string.a11y_rule_alt_text_hides_annotation
    "other-elements-alt-text" -> R.string.a11y_rule_other_elements_alt_text
    "table-rows" -> R.string.a11y_rule_table_rows
    "table-cells" -> R.string.a11y_rule_table_cells
    "table-headers" -> R.string.a11y_rule_table_headers
    "table-regularity" -> R.string.a11y_rule_table_regularity
    "table-summary" -> R.string.a11y_rule_table_summary
    "list-items" -> R.string.a11y_rule_list_items
    "lbl-lbody" -> R.string.a11y_rule_lbl_lbody
    "heading-nesting" -> R.string.a11y_rule_heading_nesting
    else -> null
}

/** What the accessibility rule [id] asks for, in the app's language; null for a rule this app doesn't know. */
@StringRes
internal fun a11yRuleDescription(id: String): Int? = when (id) {
    "permission-flag" -> R.string.a11y_desc_permission_flag
    "image-only" -> R.string.a11y_desc_image_only
    "tagged-pdf" -> R.string.a11y_desc_tagged_pdf
    "logical-reading-order" -> R.string.a11y_desc_logical_reading_order
    "primary-language" -> R.string.a11y_desc_primary_language
    "title" -> R.string.a11y_desc_title
    "bookmarks" -> R.string.a11y_desc_bookmarks
    "color-contrast" -> R.string.a11y_desc_color_contrast
    "tagged-content" -> R.string.a11y_desc_tagged_content
    "tagged-annotations" -> R.string.a11y_desc_tagged_annotations
    "tab-order" -> R.string.a11y_desc_tab_order
    "character-encoding" -> R.string.a11y_desc_character_encoding
    "tagged-multimedia" -> R.string.a11y_desc_tagged_multimedia
    "screen-flicker" -> R.string.a11y_desc_screen_flicker
    "scripts" -> R.string.a11y_desc_scripts
    "timed-responses" -> R.string.a11y_desc_timed_responses
    "navigation-links" -> R.string.a11y_desc_navigation_links
    "tagged-form-fields" -> R.string.a11y_desc_tagged_form_fields
    "field-descriptions" -> R.string.a11y_desc_field_descriptions
    "figures-alt-text" -> R.string.a11y_desc_figures_alt_text
    "nested-alt-text" -> R.string.a11y_desc_nested_alt_text
    "alt-text-associated" -> R.string.a11y_desc_alt_text_associated
    "alt-text-hides-annotation" -> R.string.a11y_desc_alt_text_hides_annotation
    "other-elements-alt-text" -> R.string.a11y_desc_other_elements_alt_text
    "table-rows" -> R.string.a11y_desc_table_rows
    "table-cells" -> R.string.a11y_desc_table_cells
    "table-headers" -> R.string.a11y_desc_table_headers
    "table-regularity" -> R.string.a11y_desc_table_regularity
    "table-summary" -> R.string.a11y_desc_table_summary
    "list-items" -> R.string.a11y_desc_list_items
    "lbl-lbody" -> R.string.a11y_desc_lbl_lbody
    "heading-nesting" -> R.string.a11y_desc_heading_nesting
    else -> null
}

/** What takes space in a file, by the engine's name for it (`doc_audit_space`); null for one this app doesn't know. */
@StringRes
internal fun spaceCategoryTitle(name: String): Int? = when (name) {
    "Images" -> R.string.space_images
    "Content Streams" -> R.string.space_content
    "Fonts" -> R.string.space_fonts
    "X Object Forms" -> R.string.space_xobjects
    "Structure Info" -> R.string.space_structure
    "Bookmarks" -> R.string.space_bookmarks
    "Thumbnails" -> R.string.space_thumbnails
    "Comments" -> R.string.space_comments
    "Forms" -> R.string.space_forms
    "Named Destinations" -> R.string.space_destinations
    "Color Spaces" -> R.string.space_colors
    "Shadings" -> R.string.space_shadings
    "Patterns" -> R.string.space_patterns
    "Extended Graphics States" -> R.string.space_graphics
    "Embedded Files" -> R.string.space_files
    "Document Overhead" -> R.string.space_overhead
    else -> null
}
