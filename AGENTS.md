# Repository instructions

## Android build-number display (required)

For **every new Android build** (preview, alpha, beta, stable, CI, or release), show its actual Android build number in parentheses immediately after the version wherever the build is presented to a person.

**Required format:** `<versionName> (<versionCode>)`

Example: `PdfCraft X 2026.12.12 (2026120122)` for an `arm64-v8a` APK, or `PdfCraft X 2026.12.12 (2026120121)` for an `armeabi-v7a` APK.

**Version numbers (owner, 2026-11-30):** since 2026.11.32 releases use calendar versions like the owner's Batna, Steps and Kabar apps: `YEAR.MONTH.N` in Cairo time, N one more than the last release (in a new month N starts at 1). The version is the release title, the tag (`v<version>`), the APK name and the app's versionName. `pdfcraft.versionCode` = (YEAR*100+MONTH)*1000+N; the channel is `pdfcraft.channel` (beta or stable), not part of the number. Releases up to 0.0.61-beta used `0.0.N-beta`.

- Use the **final APK manifest's** integer `versionCode` as the build number, not a GitHub Actions run number, commit count, or the unadjusted `pdfcraft.versionCode` in `gradle.properties`.
- The Android Gradle configuration in `apps/pdfcraft-android/android/app/build.gradle.kts` appends an ABI-specific digit. Verify the displayed build number separately for each APK variant.
- Apply the format consistently in the app's About/version display, in-app update information, GitHub release titles and notes, build summaries, test handoffs, and any user-visible APK/artifact labels.
- Preserve machine-readable version tags and any filenames required by automated update/install workflows; if those cannot contain parentheses, show the formatted name alongside them instead. Do **not** change the package's numeric `versionCode` or signing identity just to change how the build is labeled.
- Before marking a new build ready for download, verify that its displayed `versionCode` matches the built APK's manifest.

For pull requests and signing requirements, follow `.github/ANDROID_SIGNING.md` and its merge-gate checks.

## Release notes (owner requirement)

Every public release must clearly describe new features, fixes, improvements and known/unverified behavior. Use categorized generated PR notes (`.github/release.yml`) and supplement them with concise user-facing behavior and validation limits. Do not claim a measured speed-up, full feature parity or device success unless evidenced. Include actual `versionName (versionCode)` and source/CI links. Keep published APKs immutable; correct notes without silently replacing an existing build. Each release PR also adds its version and day as the first line of `docs/releases/dates.txt`, which the app's version history lists.

## Document scanner (owner requirement)

Before working on anything under `apps/pdfcraft-android/scan`, the Scan screens or a `Scan S…` issue, read `docs/ANDROID_SCAN_HANDOVER.md` (state, remaining work, rules, what was learned). The old tracking issue #286 was closed on 2026-11-30 with the old scanner (#898); its "Rules for every scan PR" still apply. In particular:

- Every scanner feature ships with a testing option (`ScanLab`), its decisions in the diagnostics log, and the same in a kept scan's page file. The owner tests on his phone with these.
- The owner's photos, and anything made from them, never go into the repository, an issue or a pull request.
- Say in each pull request what was measured and on what, and what was not verified. Nothing in the scanner has run on a phone unless a document says so.
- Update `docs/ANDROID_SCAN_HANDOVER.md` in the same pull request that changes the scanner's state.

## Gitar review bot (owner decision, 2026-11-30)

The Gitar app (`gitar-bot[bot]`) reviews every pull request and adds a "Gitar" check. Its findings count as review findings: check each one against the code, then fix it in the same pull request or file an issue, as with any other review. Its check is not part of the Merge gate and stays green even when it asks for changes.

Gitar must not commit. Never tick its "Apply fix" boxes and never comment `gitar auto-apply:on` (or `gitar auto-merge:on`): a Gitar commit reruns CI and changes the head the merge watcher judges. Gitar reads this file and follows it.

## Gradle dependency verification (#964)

`apps/pdfcraft-android/android/gradle/verification-metadata.xml` pins the SHA-256 of every plugin and library the Android build downloads. Gradle refuses a build whose download doesn't match, or that isn't listed. After changing a version in `gradle/libs.versions.toml`, a plugin, or `build.gradle.kts` dependencies, refresh it in the same pull request, from `apps/pdfcraft-android/android`:

```
./gradlew --write-verification-metadata sha256 help testDebugUnitTest --tests '*ViewerGeometryTest*' lintDebug assembleRelease -Ppdfcraft.abis=arm64-v8a
```

This runs the tasks CI runs so that everything they resolve is listed. Run it with an empty Gradle home (`GRADLE_USER_HOME=$(mktemp -d)`, plus any init script you need to reach Maven Central): with a warm cache Gradle skips parent POMs and BOMs it already knows, the list comes out short, and CI's cold resolution then fails (#970 missed four that way). Then delete entries for versions no longer used, and keep the hand-added macOS and Windows `aapt2` jars, which a Linux run doesn't download, in the regenerated `aapt2` component. Their `<version>` is that component's full version, the AGP version plus a build number (e.g. `9.2.1-15009934`), not the bare AGP version (sha256 of `https://dl.google.com/android/maven2/com/android/tools/build/aapt2/<version>/aapt2-<version>-{osx,windows}.jar`). Review the diff: a checksum that changed for an unchanged version is a red flag, not something to accept. Robolectric's `android-all` jars are fetched by Robolectric at test time, not by Gradle, and are not covered.

## Translations (owner decision, 2026-12-11)

The interface ships in English (`res/values/`, the source) and Arabic (`res/values-ar/`), and the repository is open to new languages. How to add one, the text rules and the checks are in `docs/TRANSLATING.md`; keep it current when any of that changes.

- A language is a `res/values-<code>` folder of `strings*.xml` files. The build lists those folders into `BuildConfig.LANGUAGES`, and `AppLanguage.shipped` and the Settings language list follow it: never hard-code a language list.
- `TranslationCompletenessTest` requires every language folder to have every English key, the same placeholders, and an `other` plural. Never weaken it or skip it to get green.
- A pull request that adds or changes an English string updates every language folder in the same pull request. Arabic is always translated properly. A language the author can't translate gets the English text with a `<!-- TODO translate -->` comment above it, plus an issue labelled `translation`.
- Keep the glossary at the top of `res/values/strings.xml` and the scanner look names (Magic Pro, Magic Color, No Shadow, Eco) as they are in every language.
- Check with `python3 scripts/translation_status.py` and the two translation tests named in `docs/TRANSLATING.md`.
