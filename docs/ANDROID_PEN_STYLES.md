# Android stylus nib profiles and native freehand marker

This is an original, Samsung Notes-inspired tool experience, not a copy of proprietary assets or effects.

## Six functional pen profiles
- **Ballpoint:** preserves existing S Pen pressure response and stored PDF Ink output. This is the default for existing users.
- **Fountain:** pronounced pressure profile with a modestly wider nib. Since [#902](https://github.com/MohamedRef/pdfcraft-android/pull/902) (0.0.56-beta) it draws with an oval tip, 0.35 as wide as it is long, held at −35°, so downstrokes are thick and sidestrokes thin; saved as `/PCNib`.
- **Calligraphy** (#678): a flat nib held at 45° rising to the right (Pen lab `nib` 0.8, `nib_angle` −45, page y pointing down): a stroke along the nib is a fifth as wide as one across it, downstrokes and sidestrokes in between. Pressure moves it from 0.85 to 1.15 times; no pointed ends. Its width may change 2 widths per point of travel (`width_slope`, the other pens 0.4, #601), with 3 ms damping, so a turn from a thin upstroke to a thick downstroke shows within about a pen width. Black, 3 pt by default (white on dark paper). Saved as every pen is, with a width per point (`/PCWidths`), so other readers show the same line; the ends stay round there as on screen, not square as a real nib leaves them. Written from scratch from the general flat-nib model (`nibWidth`); the nib does not turn with the pen's own rotation (`AXIS_ORIENTATION`).
- **Pencil:** narrower, lighter-opacity graphite-like stroke (no raster paper/grain texture is claimed).
- **Brush:** wider, pressure-responsive ink stroke. Oval tip 0.45 as wide as it is long at −30° ([#902](https://github.com/MohamedRef/pdfcraft-android/pull/902)). Since [#920](https://github.com/MohamedRef/pdfcraft-android/pull/920) (0.0.62-beta) the tip lies the way the S Pen leans (`AXIS_TILT`, `AXIS_ORIENTATION`), fixed when the pen comes down: round when upright, flatter as it leans. Off for a finger and for pens that report no lean.
- **Highlighter:** broad, translucent *freehand* markup over any page, including scans. It uses the native engine's `comment_add` type `freehand_highlight` rather than the text-only highlight selection tool.

The on-screen drawing overlay and native PDF annotations use the same style-specific width runs and opacity multipliers. All width runs remain capped by the existing 64-run bound per stroke, pressure/author input is captured at gesture start, and ink-order batching keeps styles separate.

## Dashed and dotted lines (#682)
- Each pen's popover (not the marker's) has **Line: Solid, Dashed, Dotted**, kept per pen (`ink.<pen>.pattern`). Dashes are three pen widths long with gaps of two, the ink's round ends included; dots are one pen width across, their centres 2.2 widths apart. The pieces start where the line starts; a last dash may be shorter, and a crumb under a quarter width is left off. A line shorter than one dash stays one dash.
- While the pen is down the line is drawn through a mask of the same pattern (square-cut dashes, round dots) placed where the pieces will be. When it lifts, after the page-edge cut (#75), the stroke is cut into its pieces (`inkPatternRuns`): each keeps the line's own points inside it, two cut points at its ends, and the widths and a pencil's densities interpolated there. The pieces are drafts like any stroke: the eraser cuts them (keeping their line), the lasso selects them, and Undo takes the whole line back in one step. The popover's sample line shows the pattern.
- Saving puts the pieces of one line in **one Ink annotation with one `/InkList` path per piece** (and its `/PCWidths`), so other readers show the same dashes and the document's history has one step for the line (`inkSaveStrokeGroups`). Log: `ink_pattern` (`pattern`, `pieces`, `points`) when a line is cut.
- Not covered: shapes (Line, Rectangle, Oval, Arrow, Polygon), which need the engine to dash their border (`/BS /D`); changing a drawn line's pattern; a line erased into a piece shorter than a dash keeps that piece. Nothing was run on a phone.

## Tip and Steady lines (#569, 0.0.62-beta)
- **Tip** (each pen's popover, under Pressure; not the highlighter): 0 % round ends, 50 % the pen's own ends, 100 % both ends drawn out to a point ([#925](https://github.com/MohamedRef/pdfcraft-android/pull/925)).
- **Steady lines** (Pen settings, every pen): 0 % no smoothing, 50 % each pen's own smoothing, 100 % up to 0.85.
- Both at 50 % (the default) leave the Pen lab dials as they are. They scale `taperStart`, `taperEnd` and `smoothing` through `penSettingsApplied`. The `stroke` log has `tip_setting` and `stabilisation_setting`.
- Also in 0.0.62-beta: a single pressure spike no longer changes the width ([#899](https://github.com/MohamedRef/pdfcraft-android/pull/899), 0.0.56-beta); a lifted line keeps only the points it needs ([#901](https://github.com/MohamedRef/pdfcraft-android/pull/901)); new ink stays on screen after leaving Draw until the page shows it ([#922](https://github.com/MohamedRef/pdfcraft-android/pull/922)).
- Not yet tried on a phone.

## UI and favorites
- Draw > Favorite pens includes a horizontally scrolling nib-type rail with six choices, stylus tip illustrations, 3 style-aware favorites, a slider and sample stroke, color swatches and opacity control.
- The three persisted appearance slots now store `v2|argb|width|opacity|style`. Existing `v1` slots decode as Ballpoint and do not lose saved colors or widths. Unknown or corrupted v2 styles are rejected.
- The icon and stroke-preview illustrations are drawn with Compose primitives or project-owned icons, no third-party application artwork.

## Eraser parity
- The Android eraser opts in to `erase_highlights=true` on `comment_erase`, which targets unlocked FreehandHighlight Ink strokes in addition to ordinary Ink. Desktop callers retain the prior default; signatures and locked annotations remain protected.
- **Erase only highlighter** ([#895](https://github.com/MohamedRef/pdfcraft-android/pull/895), 0.0.56-beta): a switch under "Erase whole strokes" makes the Draw eraser take only freehand highlighter ink and text highlights (`comment_erase only_highlights`).
- Added a native regression test for partial freehand highlight erasure, preserving `/IT /FreehandHighlight` after PDF save/reopen. Physical Samsung confirmation is still needed.

## Limits and verification
- Width-run Ink is an approximation of pressure in PDFs, not a variable-width vector brush format. Pencil does not contain grain texture (since #569 it does); Fountain does not use a calligraphic angle (the Calligraphy pen, #678, does). On reopening a PDF, width and opacity appearance persist in native annotations, while the original UI nib-type choice is not a portable PDF property.
- Native `freehand_highlight` uses the engine's supported annotation shape. Confirm device preview/export and eraser feedback on a physical S Pen, and verify native PDF reopen before describing full parity.
- Unit tests cover v1/v2 presets, profile differences, pressure, constant-width marker and bounded native width runs. Exact-head Android JVM/Rust/build and signed APK gates required before merging.
- PR #48 (shape/toolbar) and PR #49 (updater) are now merged. This PR has been rebased against their combined `main`, preserving both pen-style and updater string resources. Require a fresh exact-head CI run for this final branch before merging. No standalone beta for this feature; the batch targets `0.0.14-beta (14012)` only after the required checks.
