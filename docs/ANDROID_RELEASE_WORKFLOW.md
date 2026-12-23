# Android release flow: clear and verified stages

This workflow is intentionally split into distinct named GitHub Actions jobs:
1. Test jobs, in parallel: provenance, release notes and workflow checks; Rust engine tests; Rust scanner tests; Rust native checks; Android JVM and UI unit tests. Pull requests skip the test jobs their changed files cannot affect (issue #562, `scripts/ci_changed_paths.py`); main pushes, manual runs and release PRs always run every test job, and signing needs all of them.
2. Build and verify the signed ARM64 APK and the experimental 32-bit ARM (`armeabi-v7a`) APK (#1090), produce their checksums, and upload them as immutable artifacts
3. Publish GitHub Release and update feed, only after the verified signed artifact is available

The signing job uses the original PKCS12 keystore, checks the Android application ID, ABI (each APK holds only its own ABI's native code, and its versionCode ends in 2 for arm64-v8a, 1 for armeabi-v7a) and SHA-256 certificate, and creates both APKs and their `.sha256` files in the `dist/` artifact: `pdfcraft-android-<version>.apk` and `pdfcraft-android-<version>-armeabi-v7a.apk`. The arm64 name is the one updaters before #1090 look for, so they never pick up the 32-bit APK; newer updaters pick the asset of the installed build's ABI. The publishing job downloads **the exact artifact from the same workflow run**, rechecks checksum, manifest version/build and permanent signer fingerprint, and publishes the release. No parallel signing or fallback debug build exists.

## What's New formatting

The release title is `PdfCraft <versionName> (<manifestVersionCode>)`. Owner-reviewed `docs/releases/<versionName>.md` contains headings for New features, Fixes, Improvements, Known limits and testing, and Installing. `scripts/verify_android_release_notes.py` fails CI on missing/incorrect version headings or missing sections. The publishing job appends source commit, CI run and checksum, followed by a separate generated **Merged pull requests** appendix. The actual in-app What's New parser keeps only the curated user-facing categories.

`docs/releases/dates.txt` lists every published release, newest first, as `version YYYY-MM-DD`. The release PR adds its version as the first line with the release day; the same script fails CI without it. The build copies the notes and this list into the app, where Settings > App updates > Version history shows them offline, each with links to its release page, source and code changes on GitHub. In a bullet, `[label](https://github.com/...)` and a bare `#123` become links in the app.

## Publishing policy

A normal push to `main` runs tests only. The existing exact one-time release-commit title and manual workflow-dispatch gates govern the signing and publishing jobs. The publisher leaves an existing tag/release immutable and never silently overwrites a distributed APK. Old release tags are never rewritten. Next-version numbering, signer, and corresponding owner-approved batch must be decided before the next release.

## Verification still required

GitHub success does not prove a physical install or in-place upgrade. Check source commit, Actions run, signed APK, accompanying checksum, arm64 manifest package/name/build and signer; test on Samsung hardware and confirm update resume, PDF editing and export/reopen before claiming device parity. The `0.0.14-beta (14012)` APK is not replaced by this workflow-only update.
