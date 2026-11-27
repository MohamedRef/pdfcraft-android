# Screen pictures for UI review

Reviews of this app are mostly done from the code: there is no emulator in the review environment
and the owner's phone is the only device. To let a reviewer see a screen, a JVM test draws the
main screens with Robolectric (native graphics) and writes PNG files (#462).

Nothing is compared against stored pictures: the files are for a person to look at. A picture is
what Robolectric draws, not what a phone shows; fonts, the status bar and the camera are not a
phone's. **Never a real photo** in these tests: pages and frames are drawn in code.

## What is drawn

`app/src/test/java/io/github/artcraftandroid/pdfcraft/ui/home/SettingsScreenshotsTest.kt`:
every Settings page (`SettingsPage`), light and dark, in English and Arabic (right to left) at
360×640 dp and 384×832 dp, and each English page whole
(384 dp wide, 2400 dp tall) for the rows below the fold.

Files: `app/build/screenshots/settings/<page>_<locale>_<size>_<theme>.png`.

`app/src/test/java/io/github/artcraftandroid/pdfcraft/ui/scan/ScanScreenshotsTest.kt`: the
scanner's screens on main. The in-app camera's bars in each mode (One page, Many pages, Book) laid
out as `ScanCameraScreen` lays them around a drawn frame (CameraX does not run in a JVM test), the
camera permission page, and the crop screen on a drawn page (light and dark). Then the screens after
the camera with "Scan screens in steps" on, drawn by the real `ScanScreen` on a scan of three drawn
pages: Adjust borders (#458) on page 2, Enhance (#459) after its Next, and the document screen
(#460), light and dark. The engine does not run in a JVM test, so the testing option "Show pages as
they will be saved" is off for these: the testing-option note shows at the top, Enhance shows the
drawn page instead of the finished one, and the look tiles are empty. English and Arabic at
360×640 dp and 384×832 dp.

Files: `app/build/screenshots/scan/camera_<mode>_<locale>_<size>.png`,
`camera_permission_<locale>_<size>.png`, `camera_buttons_<empty|pages|adding>_<locale>_<size>.png`
(#780: Review pages, Undo and Done before the first photo, with three pages, and while a photo is
on its way), `crop_<locale>_<size>_<theme>.png`, and
`borders_`, `enhance_` and `document_<locale>_<size>_<theme>.png` (the continuous pages, #786),
`document_grid_…` (the grid behind Organize pages). `document_made_…` (first theme
only) shows the document screen with pages 1 and 3 as made by the background queue (a straight
drawn page stands in for the engine's result) and page 2 still waiting (#494).
`enhance_notes_<locale>_320x640.png` (English and Arabic) is Enhance's notes line in its worst
case under a drawn page (#493).

`app/src/test/java/io/github/artcraftandroid/pdfcraft/ui/viewer/DrawToolbarScreenshotsTest.kt`: the
viewer's Draw bar (#522) with 3 and 12 favourites, the Shapes and Guides sheets drawn above it, an
arrow and the ruler switched on. English at 320, 360 and 384 dp wide, Arabic at 384 dp; light and dark at 360 and 384 dp in English and Arabic.

Files: `app/build/screenshots/viewer/draw_<n>fav_<locale>_<size>_<theme>.png`.

`app/src/test/java/io/github/artcraftandroid/pdfcraft/ui/viewer/ViewerTopBarScreenshotsTest.kt`:
the viewer's top bar (#525) with a short name, a long name with "Unsaved changes", Saving…, a tool
active, and reading aloud. English and Arabic at 320 and 360 dp, English also dark.

Files: `app/build/screenshots/viewer/top_bar_<locale>_<width>_<theme>.png`.

`app/src/test/java/io/github/artcraftandroid/pdfcraft/ui/viewer/SearchStepPillScreenshotsTest.kt`:
Find with its floating Previous / Next pill at the bottom of the page, within thumb reach. English
at 384 × 832 dp (light and dark) and 800 × 1280 dp (tablet), Arabic at 384 × 832 dp.

Files: `app/build/screenshots/viewer/search_pill_<locale>_<size>_<theme>.png`.

`app/src/test/java/io/github/artcraftandroid/pdfcraft/ui/viewer/ViewerScreenshotsTest.kt`: the
viewer's rows of sub-tools with their captions (#526): Highlight's, Comment's (Stamp chosen) and
Text's, at 320×640 dp in English (light and dark) and Arabic. Unlike the others, its check runs in every test run: no row may scroll
sideways at 320 dp, so no caption is cut or pushed off the screen. The ⋮ sheet needs an open
document, which needs the engine, so it is not drawn.

Files: `app/build/screenshots/viewer/subtools_<locale>_320x640_<theme>.png`.

`app/src/test/java/io/github/artcraftandroid/pdfcraft/ui/home/ToolsTabScreenshotsTest.kt`: Home ▸
Tools (#539), the one list of tools shared with the viewer, with its search box and categories.
English at 360 dp (light) and 384 dp (dark), Arabic at 384 dp, and the whole list at once (360 × 1400 dp) to show it fits two phone screens.

Files: `app/build/screenshots/tools/tools_<locale>_<size>_<theme>.png`.

## In CI

The Android job runs the pictures on a pull request whose merge commit changes
`app/src/main/java/.../ui/`, `app/src/main/res/` or one of the `*ScreenshotsTest` files, and uploads them as the
`screen-pictures` artifact (the run's Summary page, Artifacts). They add about half a minute.

## Locally

The test is off in an ordinary `testDebugUnitTest` run. From `apps/pdfcraft-android/android`:

```sh
./gradlew testDebugUnitTest --tests '*ScreenshotsTest' -Ppdfcraft.screenshots=true -Ppdfcraft.abis=arm64-v8a
```

Robolectric downloads its Android runtime from Maven Central the first time. Where Maven Central's
download host is blocked, point it at a mirror with
`-Ppdfcraft.robolectricRepo=https://maven-central.storage-download.googleapis.com/maven2`
(the Gradle dependencies themselves still come from the repositories in `settings.gradle.kts`).

## Adding a screen

Draw it inside `PdfcraftTheme` with the app's own `AppViewModel` and capture with
`captureToImage()`, as the Settings test does. Code that loads the engine library (`engineVersion()`,
opening a document) does not run in a JVM test: keep such calls behind `runCatching` or out of the
screen being drawn.
