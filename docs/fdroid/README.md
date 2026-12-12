# F-Droid

`io.github.mohamedref.pdfcraft.yml` is the build recipe for
[fdroiddata](https://gitlab.com/fdroid/fdroiddata) (`metadata/io.github.mohamedref.pdfcraft.yml`).
The store listing (title, descriptions, changelogs, icon, screenshots) is in
`fastlane/metadata/android/en-US/` at the repository root; F-Droid reads it from there.

## How F-Droid builds the app

F-Droid builds each tagged release (`v<version>`) from source on its own build server and signs it
with **F-Droid's key**. So an F-Droid install and a GitHub install can't update each other: moving
between them means uninstalling first (export your work first).

What the recipe does, and why:

- **No in-app updater.** F-Droid's inclusion policy forbids an app that downloads and installs APKs
  itself. The recipe builds with `-Ppdfcraft.selfUpdate=false`: `BuildConfig.SELF_UPDATE` is false,
  so the daily check never runs, the Updates rows in Settings and About are hidden, and the release
  manifest drops `REQUEST_INSTALL_PACKAGES` (`app/src/noSelfUpdate/AndroidManifest.xml`). GitHub
  builds keep the updater.
- **The OCR library is built from source.** The repository carries a prebuilt
  `app/libs/tesseract4android-4.9.0.aar`; F-Droid deletes it and rebuilds it from the
  `tesseract4android@4.9.0` srclib with `scripts/build_tesseract4android.sh` (standard flavour, the
  app's NDK, arm64-v8a only).
- **Rust** comes from the `rustup` srclib, at the release named in `rust-toolchain.toml`;
  **cargo-ndk** at the version in `.github/workflows/release.yml` (keep the "cargo install
  cargo-ndk" line there); **NDK** 29.0.14206865, as `app/build.gradle.kts`.
- **Models are data in the repository** (`assets/models/`, each with its licence file, and
  `app/src/main/assets/eng.traineddata`), so the build downloads nothing but source and tools.
- **Only Google and Maven Central repositories.** The prebuild step deletes the Maven Central
  mirror that `settings.gradle.kts` adds on GitHub Actions only, which F-Droid's scanner doesn't know.
- **One APK, 64-bit ARM**, version code (`pdfcraft.versionCode` × 10) + 2, the same as the GitHub
  APK of that release. The experimental 32-bit ARM APK (#1090) is not built for F-Droid yet.

## A release

Nothing extra: the release procedure already sets `pdfcraft.version` and `pdfcraft.versionCode` in
`apps/pdfcraft-android/android/gradle.properties` and tags `v<version>`. F-Droid's update checker
finds the new tag (`UpdateCheckMode: Tags`), reads the two properties (`UpdateCheckData`) and adds
the build itself (`AutoUpdateMode: Version`). F-Droid usually publishes a few days after the tag.

Optional: a store changelog for that build goes in
`fastlane/metadata/android/en-US/changelogs/<arm64 versionCode>.txt` (at most 500 characters).

## Submitting (once, from the owner's GitLab account)

1. Fork https://gitlab.com/fdroid/fdroiddata on GitLab.
2. Add `metadata/io.github.mohamedref.pdfcraft.yml` with this folder's recipe.
3. Open a merge request with the "App inclusion" template and answer its checklist. F-Droid's CI
   runs `fdroid lint` and a test build; reviewers may ask for changes in the merge request.

## Checking the recipe locally

With fdroidserver and a fdroiddata checkout:

```
fdroid readmeta && fdroid lint io.github.mohamedref.pdfcraft
fdroid rewritemeta io.github.mohamedref.pdfcraft
fdroid build -v -l io.github.mohamedref.pdfcraft
```
