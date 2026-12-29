# F-Droid

`io.github.mohamedref.pdfcraft.yml` is the build recipe for
[fdroiddata](https://gitlab.com/fdroid/fdroiddata) (`metadata/io.github.mohamedref.pdfcraft.yml`).
The store listing (title, descriptions, changelogs, icon, screenshots) is in
`fastlane/metadata/android/en-US/` at the repository root; F-Droid reads it from there.

## Keeping the recipe in sync

The app is [on F-Droid](https://f-droid.org/packages/io.github.mohamedref.pdfcraft/) since
2026-12-28, starting with 2026.12.19. F-Droid's bot adds each new release tag to the recipe in
fdroiddata. For any other change, edit the recipe there and let F-Droid check it against the signed
release. This folder mirrors the tested recipe. With the tested fdroiddata branch checked out
next to this repository, refresh the copy from the Android repository root with one command.

```sh
cp ../fdroiddata/metadata/io.github.mohamedref.pdfcraft.yml docs/fdroid/
```

Review the diff before committing. The pinned commit must still identify the source of the
published APK. A change to this copy alone does not update F-Droid or require a new APK.

## A reproducible build, signed with our key

F-Droid builds each tagged release (`v<version>`) from source on its own server, unsigned, and
compares it with the APK for the same processor on that GitHub release (`Binaries` for arm64,
`binary` in the 32-bit build). When the two are the same apart
from the signature, F-Droid publishes **our** APK (`AllowedAPKSigningKeys` is the release key's
certificate SHA-256). So an F-Droid install and a GitHub install are the same app: either can update
the other, and moving between them needs no uninstall.

When they differ, F-Droid publishes nothing for that version: find the difference (diffoscope on the
two APKs) and fix it in the next release.

What keeps the build the same wherever it runs:

- **Rustup from Debian.** Debian selects the installer version. The
  [Debian package](https://packages.debian.org/trixie/amd64/rustup/filelist) provides
  `/usr/bin/cargo` on the build server's PATH. No per-user `.cargo/env` file is needed.
  From the repository root, `rustup show active-toolchain` reports the toolchain selected
  by `rust-toolchain.toml`. On a fresh builder, rustup can download the default profile
  and all three Android targets listed there. This can cost more download time and disk
  space than explicitly installing just the minimal profile and one target. The Gradle
  build still packages one ABI per F-Droid build. The next prebuild command reads
  the cargo-ndk version from `.github/workflows/release.yml` relative to the same root.
  F-Droid runs the separate OCR build step from the Android app directory.
- **One Rust release** (`rust-toolchain.toml`), **one cargo-ndk** (the "cargo install cargo-ndk"
  line in `.github/workflows/release.yml`, which the recipe reads) and **one NDK** (29.0.14206865).
- **No build paths in the native libraries**: the cargo-ndk task remaps the checkout and the Cargo
  home (`--remap-path-prefix`); no crate built for Android keeps `env!("CARGO_MANIFEST_DIR")` (the
  OCR crate's source-tree models folder is off on Android); `Android.mk` maps the checkout and the NDK
  (`-ffile-prefix-map`) for the C++ library.
- **The OCR library from source.** `app/libs/tesseract4android-4.9.0.aar` is the output of
  `scripts/build_tesseract4android.sh` on Tesseract4Android 4.9.0 (standard flavour, the app's NDK,
  arm64-v8a and armeabi-v7a, JDK 21). The recipe builds only the ABI it ships; the arm64 libraries are
  the same either way. The script maps the checkout and NDK folders to fixed names
  (`-ffile-prefix-map`), so two builds in different folders give the same AAR byte for byte.
  F-Droid deletes the committed AAR and runs the same script on its `tesseract4android@4.9.0`
  srclib. **Replace the AAR only with the script's output**, never with a downloaded one.
- **No AGP extras that differ**: no VCS info, no dependency metadata block, no baseline profile.
- **Models are data in the repository** (`assets/models/` with their licence files,
  `app/src/main/assets/eng.traineddata`, `ara.traineddata` and `ocr-text-layer.ttf`): the build downloads only source and tools.
- **JDK 21**, as CI (`temurin 21`) and F-Droid's Debian trixie build server (`default-jdk`).

The recipe also deletes the Maven Central mirror that `settings.gradle.kts` adds only on GitHub
Actions (F-Droid's scanner doesn't know it); it changes nothing in the APK.

## The updater

F-Droid's inclusion policy forbids an app that downloads and installs APKs itself when the store
manages it. Because F-Droid ships the very same APK, the app decides at run time: when Android says an
F-Droid client installed it (`STORE_INSTALLERS` in `ApkUpdates.kt`), the daily check never runs and
the Updates rows in Settings and About are hidden. Installed from GitHub, the updater works as before.
The manifest still declares `REQUEST_INSTALL_PACKAGES` in every build, F-Droid's included: removing it
for F-Droid would make its APK differ from ours and break the reproducible build. Android grants it
only when the person allows "Install unknown apps" for PdfCraft, which the hidden updater never asks
for. Mention this in the fdroiddata merge request.

## A release

Nothing extra: the release procedure sets `pdfcraft.version` and `pdfcraft.versionCode` in
`apps/pdfcraft-android/android/gradle.properties` and tags `v<version>`. F-Droid's update checker
finds the tag (`UpdateCheckMode: Tags`), reads the two properties (`UpdateCheckData`), adds the
build (`AutoUpdateMode: Version`) and publishes it, usually a few days later. Each version has
two builds, the experimental 32-bit ARM APK (#1090, `pdfcraft.versionCode` × 10 + 1) and the arm64
one (× 10 + 2); `VercodeOperation` lists both, lowest first, so the bot copies the pair. The 32-bit
build starts with 2026.12.22, the first release whose 32-bit APK holds the OCR library (#1300).

Optional: a store changelog goes in
`fastlane/metadata/android/en-US/changelogs/<arm64 versionCode>.txt` (at most 500 characters).

## Submitting (once, from the owner's GitLab account)

1. Fork https://gitlab.com/fdroid/fdroiddata (public, default branch only).
2. Add `metadata/io.github.mohamedref.pdfcraft.yml` with this folder's recipe. Its first build must
   be a tag that contains this setup.
3. Open a merge request with the "App inclusion" template. F-Droid's CI runs `fdroid lint` and a
   test build; reviewers may ask for changes in the merge request.

## Checking the recipe locally

With fdroidserver and a fdroiddata checkout:

```
fdroid lint io.github.mohamedref.pdfcraft
fdroid rewritemeta io.github.mohamedref.pdfcraft
fdroid build -v -l io.github.mohamedref.pdfcraft
```
