# README pictures: retake on the Mac emulator from latest main

Temporary kit (never merge this branch). Retake every README picture that shows app UI,
from a debug build of the LATEST origin/main, same file names as now in docs/images/readme/.
Look at the current pictures there first: match their content and framing, only newer UI.

## Rules
- Only the sample files in demo/ (synthetic). Never a personal photo or file from the Mac.
- No device names, no other app names visible anywhere.
- Full size, no shrinking: phone pictures 1080 px wide, tablet pictures the full tablet screen
  scaled to 1280 px wide (PNG). GIFs 540 px wide (phone) like now.
- Clean status bar (demo mode), clock 11:00, full battery, wifi, no notifications:
  adb shell settings put global sysui_demo_allowed 1
  adb shell am broadcast -a com.android.systemui.demo -e command enter
  adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1100
  adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
  adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4
  adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false
- Dismiss "System UI isn't responding" with Wait; it is the emulator, not the app.

## Setup
- Worktree at origin/main (fetch first). Build: RUSTUP_TOOLCHAIN=1.99.0 ./gradlew :app:assembleDebug (arm64).
- Phone AVD: create `phone` (device pixel_5 = 1080x2340, same android-35 arm64 image). Tablet: AVD `tab`.
- Push demo/showcase-full.pdf (13-page specimen book, has annotations), demo/form.pdf,
  demo/Biology-Notes.pdf, demo/meeting-photo.jpg to /sdcard/Download/ and open them with the
  app's Open file. scripts/tapt.sh taps a node by text/desc via uiautomator, scripts/ui.sh lists nodes.
- Scanner crop needs a page photo: use the scanner's Photos/import with the photo the current
  scanner-crop.png shows if present in demo/, else meeting-photo.jpg.

## Phone pictures (PNG, 1080 wide, light theme unless said)
1. viewer.png: showcase-full.pdf open on its cover, top bar + bottom quick toolbar (Edit PDF, Comment, Highlight, Draw, Fill & Sign, Export, More tools) visible.
2. pens-bar.png: Draw bar open (standing pens, eraser, lasso, colour, settings, shapes, guides) over a page with some handwriting.
3. reading-mode.png: Reading Mode on the foreword, large type.
4. night-mode.png: Night Mode on the "Scripts of the World" page.
5. pages.png: Pages grid, two columns, bar shows Edit PDF / Crop pages / Split.
6. comment-panel.png: Review and Markup page, a sticky note selected, its comment thread with Reply box (1 of 11).
7. fill-sign.png: form.pdf in Fill & Sign: filled fields, ticked boxes, a drawn cursive signature in the signature field.
8. scanner-crop.png: scanner Crop screen on the page photo with 4 corners found.
(scanner-home.png too if the current README/kit has it.)

## Tablet pictures (AVD tab, PNG scaled to 1280 wide)
9. tablet-home.png: Home: rail, tools, Continue reading, Recent, preview pane of the selected PDF with Open.
10. tablet-pen-case.png: a document open with the floating pen case.
11. tablet-file-panel.png: a file's actions in the side panel (Edit PDF, Read aloud, Export, Compress, Share...).
12. tablet-home-dark-arabic.png: Home in Arabic + dark theme (adb shell cmd locale set-app-locales <pkg> --locales ar; dark via app Settings or `cmd uimode night yes`).

## GIFs (phone, 540 wide, smooth: crossfades, ~12-25 fps; ffmpeg or Pillow)
13. pens.gif: on the specimen page, highlight a line, handwrite a word, circle a word, draw an arrow, underline, stroke by stroke. Use stylus input: adb shell input stylus motionevent DOWN/MOVE/UP x y (gen/draw.sh, gen/mkdraw*.py, scripts/strokes.py show how; gen/smooth4.py built the old one).
14. pages-drag.gif: Organize pages: select pages 5 and 6, hold and drag them together (stack + count badge, blue drop line) to land after page 1 (gen/drag.py built the old one; use adb shell input motionevent DOWN/MOVE/UP with small steps).
15. arabic.gif: app in Arabic: Home, Tools, Scanner tab, a PDF open, the Draw bar (gen/ar.sh).
screenrecord on the arm64 emulator is smooth; recording frames with screencap in a loop also works.

## Not retaken
scanner.gif and scanner-before-after.png (no app UI), architecture.png.

## Deliver
Branch claude/readme-shots-mac from origin/main: replace the files in docs/images/readme/ (same names),
and fastlane/metadata/android/en-US/images/phoneScreenshots/1..8.png = pictures 1..8 above,
tenInchScreenshots/1..4.png = pictures 9..12. Commit as
"Mo Refaat <72148570+MohamedRef@users.noreply.github.com>", push the branch. Do NOT open a PR.
Report: list of files, sizes, anything that could not be taken.
