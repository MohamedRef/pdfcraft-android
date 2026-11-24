# Android engine v0.22.0

The mobile workspace is based on the desktop v0.22.0 release at
`ac140f809d554981a5276d748e6193fcf4d4bdfa`. Its shared PDF crates and Hayro sources
come from `storytold/craft-libs` at `9eb02be84f21898e247daeb2af5827c9fe85a3a0`.
The release pins Hayro PostScript separately at `e7873217287876f76a045550369c90a541693c33`.

The release moves parsing and raster execution into `craft-pdf`. Android vendors the
pinned source so its existing shared byte owner and cancellation callbacks remain
available to the parser, editor and renderer. The parser reads mapped sources
without converting them to owned vectors. Incremental saves still extend those
sources where possible. Full saves still report and observe cancellation between
objects. Existing tests cover PDF bytes, cancelled writes and mapped-file lifetime.

The renderer uses the shared open and raster APIs with the mobile annotation
visibility, note overlays, image cache and render cancellation. The first-page
renderer may reuse the reading-stage parse. The viewer's per-document layer choices
continue through a full rewrite. Camera and scan processing continue to use the
Android bridge and its original options.

The path-by-path inventory in `android-engine-source.json` records the sources and
`android-engine-provenance-lock.json` checks the selected files against those exact
revisions. The mobile tool registry omits the desktop 3D authoring and rendering
modules. OCR still uses the RTEN asset pair shipped in the Android app.

The debug build runs as a separate Android application ID. Release signing and the
published application ID follow the existing Android signing workflow.
