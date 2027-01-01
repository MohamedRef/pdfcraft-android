"""Fast, network-free regressions for Android release authoring gates."""
import importlib.util
import pathlib
import unittest


def load(name: str, path: str):
    spec = importlib.util.spec_from_file_location(name, pathlib.Path(__file__).parent / path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


notes = load("release_notes", "verify_android_release_notes.py")
paths = load("ci_changed_paths", "ci_changed_paths.py")
signing = load("apk_signing", "verify_android_apk_certificate.py")
downloads = load("release_downloads", "release_downloads.py")


class ReleaseNotesTests(unittest.TestCase):
    def test_current_release_notes_are_consistent_with_manifest_version(self):
        import re
        props = pathlib.Path("apps/pdfcraft-android/android/gradle.properties").read_text()
        version = re.search(r"^pdfcraft\.version=(.+)$", props, re.MULTILINE).group(1)
        base = int(re.search(r"^pdfcraft\.versionCode=(\d+)$", props, re.MULTILINE).group(1))
        src = pathlib.Path(f"docs/releases/{version}.md").read_text()
        self.assertEqual([], notes.validate(src, version, str(base * 10 + 2)))

    def test_omitted_or_out_of_order_sections_fail(self):
        sample = "# PdfCraft Android 0.0.14-beta (14012)\n## Fixes\n- Change\n"
        self.assertTrue(notes.validate(sample, "0.0.14-beta", "14012"))
        sample2 = pathlib.Path("docs/releases/0.0.14-beta.md").read_text()
        self.assertTrue(notes.validate(sample2, "0.0.14-beta", "99999"))

    def test_generated_pr_changelog_not_inside_curated_summary(self):
        src = pathlib.Path("docs/releases/0.0.14-beta.md").read_text()
        self.assertTrue(notes.validate(src + "\n## Merged pull requests\n- PR #8\n", "0.0.14-beta", "14012"))

    def test_every_listed_release_has_notes_and_this_version_is_first(self):
        import re
        props = pathlib.Path("apps/pdfcraft-android/android/gradle.properties").read_text()
        version = re.search(r"^pdfcraft\.version=(.+)$", props, re.MULTILINE).group(1)
        dates = pathlib.Path("docs/releases/dates.txt").read_text()
        self.assertEqual([], notes.validate_dates(dates, version))
        for line in dates.splitlines():
            if line and not line.startswith("#"):
                self.assertTrue(pathlib.Path(f"docs/releases/{line.split()[0]}.md").is_file(), line)

    def test_a_missing_repeated_or_undated_version_fails(self):
        self.assertTrue(notes.validate_dates("2026.12.1 2026-12-01\n", "2026.12.2"))
        self.assertTrue(notes.validate_dates("2026.12.1 2026-12-01\n2026.12.1 2026-12-01\n", "2026.12.1"))
        self.assertTrue(notes.validate_dates("2026.12.1 soon\n", "2026.12.1"))


class DownloadsTableTests(unittest.TestCase):
    """The Downloads table every release's notes open with, laid out like RustDesk's pages."""

    def test_one_row_per_processor_linking_apk_checksum_and_build(self):
        text = downloads.downloads("MohamedRef/pdfcraft-android", "v2026.12.15", "2026.12.15",
                                   "2026120152", "2026120151")
        base = "https://github.com/MohamedRef/pdfcraft-android/releases/download/v2026.12.15/"
        self.assertTrue(text.startswith("## Downloads\n"))
        rows = [line for line in text.splitlines() if line.startswith("| Android")]
        self.assertEqual(3, len(rows))
        self.assertIn("ARM64 (arm64-v8a)", rows[0])
        self.assertIn(f"[pdfcraft-android-2026.12.15.apk]({base}pdfcraft-android-2026.12.15.apk)", rows[0])
        self.assertIn(f"({base}pdfcraft-android-2026.12.15.apk.sha256)", rows[0])
        self.assertIn("2026.12.15 (2026120152)", rows[0])
        self.assertIn("32-bit ARM (armeabi-v7a)", rows[1])
        self.assertIn(f"({base}pdfcraft-android-2026.12.15-armeabi-v7a.apk)", rows[1])
        self.assertIn("2026.12.15 (2026120151)", rows[1])
        self.assertIn("[F-Droid](https://f-droid.org/packages/io.github.mohamedref.pdfcraft/)", rows[2])

    def test_missing_files_are_named(self):
        import tempfile
        with tempfile.TemporaryDirectory() as dist:
            for name in ("pdfcraft-android-1.apk", "pdfcraft-android-1.apk.sha256",
                         "pdfcraft-android-1-armeabi-v7a.apk"):
                (pathlib.Path(dist) / name).write_text("x")
            self.assertEqual(["pdfcraft-android-1-armeabi-v7a.apk.sha256"], downloads.missing(dist, "1"))

    def test_publish_puts_the_table_under_the_title(self):
        text = (WORKFLOWS / "android-update.yml").read_text()
        publish = text[text.index("\n  publish-release:"):]
        self.assertIn('scripts/release_downloads.py "$GH_REPO" "$tag" "$version" "$build" "$build32" dist', publish)
        self.assertIn('head -n 1 "$curated_notes"', publish)
        self.assertLess(publish.index("release_downloads.py"), publish.index("## Source and verification"))
        # The curated notes are validated before the table goes in.
        self.assertLess(publish.index("verify_android_release_notes.py"), publish.index("release_downloads.py"))


class SigningTests(unittest.TestCase):
    def test_signer_matches_original_owner_identity(self):
        cert = signing.EXPECTED
        output = "Signer #1 certificate SHA-256 digest: " + cert
        self.assertTrue(signing.verify(output))
        self.assertTrue(signing.verify(output, ":".join(cert[i:i + 2] for i in range(0, 64, 2))))

    def test_android37_v2_v3_signer_output_matches_original_owner(self):
        expected = signing.EXPECTED
        for prefix in ("V2 Signer:", "V3.0 Signer:", "V3.1 Signer:", "Signer #1", "Signer (minSdkVersion=24, maxSdkVersion=32)"):
            output = f"{prefix} certificate SHA-256 digest: {expected}"
            self.assertTrue(signing.verify(output), prefix)
        colon = ":".join(expected[i:i + 2] for i in range(0, 64, 2)).upper()
        self.assertTrue(signing.verify("V2 Signer: certificate SHA-256 digest: " + colon, colon))

    def test_multiple_signers_fail_closed_if_any_certificate_changes(self):
        expected = signing.EXPECTED
        good = "V2 Signer: certificate SHA-256 digest: " + expected
        matching = "\nV3.0 Signer: certificate SHA-256 digest: " + expected
        tampered = "\nV3.0 Signer: certificate SHA-256 digest: " + ("a" * 64)
        self.assertTrue(signing.verify(good + matching))
        self.assertFalse(signing.verify(good + tampered))
        self.assertFalse(signing.verify("V2 Signer: public key SHA-256 digest: " + expected))
        self.assertFalse(signing.verify("SourceStamp certificate SHA-256 digest: " + expected))
        self.assertFalse(signing.verify("V2 Signer: certificate SHA-256 digest: " + expected + "f"))
        self.assertFalse(signing.verify("V2 Signer: certificate SHA-256 digest: " + expected[:-1]))

    def test_wrong_missing_or_mismatched_certificate_fails(self):
        output = "Signer #1 certificate SHA-256 digest: " + signing.EXPECTED
        self.assertFalse(signing.verify(output, "a" * 64))
        self.assertFalse(signing.verify("Signer #1 certificate SHA-256 digest: " + "a" * 64))
        self.assertFalse(signing.verify("apksigner verify succeeded"))


WORKFLOWS = pathlib.Path(".github/workflows")


def workflow_texts():
    return {path.name: path.read_text() for path in sorted(WORKFLOWS.glob("*.yml"))}


class WorkflowGateTests(unittest.TestCase):
    def test_only_the_gated_pipeline_creates_releases(self):
        # Issue #106: every route to `gh release create` must run the same gates.
        creators = {name for name, text in workflow_texts().items() if "gh release create" in text}
        self.assertEqual({"android-update.yml"}, creators)
        text = (WORKFLOWS / "android-update.yml").read_text()
        for gate in (
            "scripts/verify_android_apk_certificate.py",
            "dump badging",
            'test "$build" = "$expected_build"',
            "scripts/verify_android_release_notes.py",
            'release_title="PdfCraft X $release_label ($build)"',
            '--title "$release_title"',
            "needs: [repo-checks, rust-tests, rust-scan, rust-checks, android-tests]",
        ):
            self.assertIn(gate, text)

    def test_calendar_title_preserves_the_updaters_tag_and_apk(self):
        import re
        props = pathlib.Path("apps/pdfcraft-android/android/gradle.properties").read_text()
        self.assertRegex(props, re.compile(r"^pdfcraft\.releaseLabel=[0-9]{4}\.(0?[1-9]|1[0-2])\.[1-9][0-9]*$", re.MULTILINE))
        text = (WORKFLOWS / "android-update.yml").read_text()
        self.assertIn('tag="v$version"', text)
        self.assertIn('apk="dist/pdfcraft-android-$version.apk"', text)

    def test_experimental_32bit_apk_is_built_verified_and_published(self):
        # Issue #1090: an armeabi-v7a APK next to the arm64 one, its own asset name (the updaters
        # before #1090 take only pdfcraft-android-<version>.apk) and build number base*10+1.
        text = (WORKFLOWS / "android-update.yml").read_text()
        sign = text[text.index("\n  signed-apk:"):text.index("\n  publish-release:")]
        # one matrix job per ABI builds its APK under the name publish-release expects
        self.assertIn("- abi: arm64-v8a\n            rust: aarch64-linux-android\n            suffix: ''", sign)
        self.assertIn("- abi: armeabi-v7a\n            rust: armv7-linux-androideabi\n            suffix: '-armeabi-v7a'", sign)
        self.assertIn('"-Ppdfcraft.abis=$ABI"', sign)
        self.assertIn('dist/pdfcraft-android-$version$SUFFIX.apk', sign)
        self.assertIn("native-code: '$abi'", sign)
        self.assertIn("name: pdfcraft-custom-signed-apk-${{ matrix.abi }}", sign)
        publish = text[text.index("\n  publish-release:"):]
        self.assertIn('pattern: pdfcraft-custom-signed-apk-*\n          merge-multiple: true', publish)
        self.assertIn('apk32="dist/pdfcraft-android-$version-armeabi-v7a.apk"', publish)
        self.assertIn('sha256sum -c "$apk32.sha256"', publish)
        self.assertIn('test "$build32" = "$((base_code * 10 + 1))"', publish)
        self.assertIn('"$apk" "$apk.sha256" "$apk32" "$apk32.sha256"', publish)

    def test_ocr_library_holds_every_released_abi(self):
        import zipfile
        aar = "apps/pdfcraft-android/android/app/libs/tesseract4android-4.9.0.aar"
        with zipfile.ZipFile(aar) as archive:
            names = archive.namelist()
        for abi in ("arm64-v8a", "armeabi-v7a"):
            for lib in ("tesseract", "leptonica", "jpeg", "pngx"):
                self.assertIn(f"jni/{abi}/lib{lib}.so", names)
        workflow = pathlib.Path(".github/workflows/android-update.yml").read_text()
        self.assertIn("for lib in pdfcraft_android tesseract leptonica; do", workflow)

    def test_no_workflow_runs_on_pushed_tags(self):
        import re
        for name, text in workflow_texts().items():
            self.assertIsNone(re.search(r"^\s*tags:", text, re.MULTILINE), name)

    def test_one_time_release_trigger_matches_its_property_checks(self):
        # Issue #111: the commit-title trigger must name the version the property checks pin,
        # and a reused title must stop before the signing key is decoded.
        import re
        text = (WORKFLOWS / "android-update.yml").read_text()
        titles = set(re.findall(r"startsWith\(github\.event\.head_commit\.message, 'chore\(release\): publish ([^ ]+) \((\d+)\)'\)", text))
        self.assertEqual(1, len(titles), titles)
        version, build = titles.pop()
        self.assertIn(f"grep -Fxq 'pdfcraft.version={version}'", text)
        self.assertIn(f"grep -Fxq 'pdfcraft.versionCode={int(build) // 10}'", text)
        self.assertEqual(2, int(build) % 10)
        guard = text.index("Refuse to re-sign a version that is already tagged")
        self.assertLess(guard, text.index('base64 -d > "$RUNNER_TEMP/release.p12"'))

    def test_third_party_actions_are_pinned_to_commits(self):
        import re
        for name, text in workflow_texts().items():
            for action, ref in re.findall(r"uses:\s*([\w.-]+/[\w./-]+)@(\S+)", text):
                if action.startswith("actions/"):
                    continue
                self.assertRegex(ref, r"^[0-9a-f]{40}$", f"{name}: {action}@{ref}")

    def test_robolectric_sdks_are_saved_only_by_successful_main_tests(self):
        text = (WORKFLOWS / "android-update.yml").read_text()
        job = text.split("\n  android-tests:", 1)[1].split("\n  merge-gate:", 1)[0]
        path = "path: ~/.m2/repository/org/robolectric/android-all-instrumented"
        self.assertEqual(2, text.count(path))
        restore, tests = job.split("      - name: Run Android JVM unit tests", 1)
        self.assertIn("uses: actions/cache/restore@", restore)
        self.assertIn(path, restore)
        self.assertIn("hashFiles('apps/pdfcraft-android/android/gradle/libs.versions.toml'", restore)
        before, save = tests.split("      - name: Save Robolectric SDKs", 1)
        self.assertIn("testDebugUnitTest", before)
        self.assertIn("lintDebug", before)
        self.assertIn("if: github.event_name == 'push' && github.ref == 'refs/heads/main' && "
                      "steps.robolectric.outputs.cache-hit != 'true'\n", save)
        self.assertIn("uses: actions/cache/save@", save)
        self.assertIn(path, save)
        self.assertIn("key: ${{ steps.robolectric.outputs.cache-primary-key }}", save)

    def test_signing_key_is_decoded_after_the_cache_restores(self):
        # Only android-update.yml may hold the release key; decode it after the third-party cache action.
        holders = {name for name, text in workflow_texts().items() if "PDFCRAFT_KEYSTORE_BASE64" in text}
        self.assertEqual({"android-update.yml"}, holders)
        text = (WORKFLOWS / "android-update.yml").read_text()
        job = text[text.index("\n  signed-apk:"):text.index("\n  publish-release:")]
        self.assertLess(job.index("uses: Swatinem/rust-cache"), job.index("base64 -d"))
        self.assertLess(job.index("uses: gradle/actions/setup-gradle"), job.index("base64 -d"))
        # nothing the signing job builds goes back into the shared Gradle cache
        self.assertIn("cache-read-only: true", job)


    def test_main_pushes_never_cancel_each_other(self):
        # Issue #206: a per-ref group lets a newer main push cancel the older pending run, so each
        # main commit (and manual run) needs its own group; only pull requests may cancel.
        import re
        text = (WORKFLOWS / "android-update.yml").read_text()
        top = text[text.index("\nconcurrency:"):text.index("\njobs:")]
        self.assertIn("github.sha", top)
        self.assertIn("cancel-in-progress: ${{ github.event_name == 'pull_request' }}", top)
        for job in ("signed-apk", "publish-release"):
            start = text.index(f"\n  {job}:")
            nxt = re.search(r"\n  [a-z-]+:\n", text[start + 1:])
            body = text[start:start + 1 + nxt.start()] if nxt else text[start:]
            self.assertIn("group: android-publish", body, job)
            self.assertIn("cancel-in-progress: false", body, job)
        for name, wf in workflow_texts().items():
            self.assertNotIn("cancel-in-progress: true", wf, name)


class ChangedPathsTests(unittest.TestCase):
    # Issue #562: pull requests skip only the test jobs their files cannot affect.
    def pr(self, *files, title="feat: x"):
        return paths.needs("pull_request", title, list(files))

    def test_kotlin_and_resources_only_skip_rust(self):
        self.assertEqual({"rust": False, "android": True}, self.pr(
            "apps/pdfcraft-android/android/app/src/main/java/io/github/x/Ui.kt",
            "apps/pdfcraft-android/android/app/src/main/res/values-ar/strings.xml",
            "docs/ANDROID_SCAN_HANDOVER.md"))

    def test_docs_scripts_and_tools_only_skip_both(self):
        self.assertEqual({"rust": False, "android": False}, self.pr(
            "docs/releases/0.0.30-beta.md", "README.md", "scripts/verify_android_release_notes.py",
            "tools/scan-eval/size_pages.py", ".github/ANDROID_SIGNING.md"))

    def test_rust_changes_run_rust_and_android(self):
        # the Android job cross-compiles the engine and generates the Kotlin bindings from it
        for f in ("crates/engine/src/lib.rs", "vendor/hayro-jbig2/src/lib.rs", "apps/pdfcraft-android/src/lib.rs",
                  "apps/pdfcraft-android/scan/src/lib.rs", "Cargo.lock", "rust-toolchain.toml", "ATTRIBUTION.toml",
                  "assets/fonts/Inter-Regular.ttf", "crates/annot/README.md"):
            self.assertEqual({"rust": True, "android": True}, self.pr(f), f)

    def test_workflow_and_gradle_wrapper_changes_run_what_they_drive(self):
        self.assertEqual({"rust": True, "android": True}, self.pr(".github/workflows/android-update.yml"))
        self.assertEqual({"rust": False, "android": True}, self.pr("scripts/gradle_with_network_retries.sh"))

    def test_unknown_paths_run_everything(self):
        self.assertEqual({"rust": True, "android": True}, self.pr("newdir/thing.bin"))
        self.assertEqual({"rust": True, "android": True}, self.pr(".github/scripts/VerifyAndroidSigning.java"))

    def test_main_pushes_manual_runs_releases_and_empty_diffs_run_everything(self):
        docs = ["docs/a.md"]
        for event in ("push", "workflow_dispatch"):
            self.assertEqual({"rust": True, "android": True}, paths.needs(event, "", docs))
        self.assertEqual({"rust": True, "android": True},
                         self.pr(*docs, title="chore(release): publish 0.0.30-beta (30012)"))
        self.assertEqual({"rust": True, "android": True}, self.pr())

    def test_merge_gate_needs_every_job_and_rejects_unexpected_skips(self):
        import re
        text = (WORKFLOWS / "android-update.yml").read_text()
        gate = text[text.index("\n  merge-gate:"):text.index("\n  signed-apk:")]
        self.assertIn("needs: [changes, repo-checks, rust-tests, rust-scan, rust-checks, android-tests]", gate)
        self.assertIn('[ "$2" = true ]', gate)
        for job in ("rust-tests", "rust-scan", "rust-checks", "android-tests"):
            start = text.index(f"\n  {job}:")
            nxt = re.search(r"\n  [a-z-]+:\n", text[start + 1:])
            body = text[start:start + 1 + nxt.start()]
            self.assertIn("needs: [changes]", body, job)
            self.assertRegex(body, r"if: needs\.changes\.outputs\.(rust|android) == 'true'", job)

class GradleDownloadRetries(unittest.TestCase):
    """Exercise the wrapper with the short console output Gradle prints in CI."""

    def run_wrapper(self, errors, *, stale=False, reported=None):
        import os
        import subprocess
        import tempfile
        import xml.etree.ElementTree as ET

        script = pathlib.Path(__file__).resolve().with_name("gradle_with_network_retries.sh")
        with tempfile.TemporaryDirectory() as folder:
            root = pathlib.Path(folder)
            reports = root / "app/build/test-results/testDebugUnitTest"
            reports.mkdir(parents=True)
            suite = ET.Element("testsuite")
            for error in errors:
                message = "Failed to fetch maven artifact org.robolectric:android-all-instrumented"
                failure = ET.SubElement(ET.SubElement(suite, "testcase"), "failure", message=message)
                failure.text = (
                    f"Caused by: java.io.IOException: Server returned HTTP response code: {error} "
                    "for URL: https://repo1.maven.org/maven2/org/robolectric/android-all-instrumented/sdk.jar"
                )
                if error == "assertion":
                    failure.set("message", "expected 4, got 5")
                    failure.text = "java.lang.AssertionError"
            fixture = root / "report.xml"
            ET.ElementTree(suite).write(fixture)
            if stale:
                old = reports / "TEST-old.xml"
                fixture.rename(old)
                os.utime(old, (1, 1))
            (root / "sleep").write_text("#!/bin/sh\nexit 0\n")
            (root / "sleep").chmod(0o755)
            (root / "gradle").write_text(
                "if [ -e attempted ]; then exit 0; fi\n"
                "touch attempted\n"
                "if [ -f report.xml ]; then cp report.xml app/build/test-results/testDebugUnitTest/TEST-sdk.xml; fi\n"
                "echo 'java.lang.AssertionError at MavenArtifactFetcher.java:129'\n"
                f"echo '60 tests completed, {len(errors) if reported is None else reported} failed'\n"
                "exit 17\n"
            )
            return subprocess.run(
                ["bash", str(script), "bash", "gradle"], cwd=root,
                env={**os.environ, "PATH": folder + os.pathsep + os.environ["PATH"]},
                capture_output=True, timeout=10,
            ).returncode

    def test_retries_when_all_failures_are_transient_sdk_downloads(self):
        self.assertEqual(0, self.run_wrapper([429, 503]))

    def test_does_not_retry_real_or_unexplained_test_failures(self):
        self.assertEqual(17, self.run_wrapper([429, "assertion"]))
        self.assertEqual(17, self.run_wrapper([404]))
        self.assertEqual(17, self.run_wrapper([429], reported=2))
        self.assertEqual(17, self.run_wrapper([429], stale=True))


if __name__ == "__main__":
    unittest.main()
