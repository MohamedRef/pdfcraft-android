package io.github.artcraftandroid.pdfcraft.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class ApkUpdatesTest {
    // #1110: F-Droid ships this same APK; installed by an F-Droid client, the own updater is off.
    @Test fun storeInstallsTurnTheUpdaterOff() {
        assertTrue(storeUpdates("org.fdroid.fdroid"))
        assertTrue(storeUpdates("org.fdroid.basic"))
        assertTrue(storeUpdates("com.looker.droidify"))
        assertFalse(storeUpdates(null))
        assertFalse(storeUpdates("com.google.android.packageinstaller"))
        assertFalse(storeUpdates("com.android.vending"))
        assertFalse(storeUpdates("com.sec.android.app.myfiles"))
    }

    @Test fun gradleVersionCodeParity() {
        assertEquals(101L, updateVersionBase("0.0.1-beta"))
        assertEquals(102L, updateVersionBase("0.0.1-beta.2"))
        assertEquals(199L, updateVersionBase("0.0.1"))
        assertEquals(10001L, updateVersionBase("0.1.0-alpha"))
        assertNull(updateVersionBase("1.100.0"))
        assertEquals(1000098L, updateVersionBase("1.0.0-beta.98"))
        assertNull(updateVersionBase("1.0.0-beta.99"))
        assertNull(updateVersionBase("1.0.0-preview.0"))
        assertNull(updateVersionBase("1.0.0-alpha.100"))
        assertNull(updateVersionBase("unknown"))
        // Calendar versions: YEAR.MONTH.N, newer than every 0.0.x-beta.
        assertEquals(202611032L, updateVersionBase("2026.11.32"))
        assertEquals(202612001L, updateVersionBase("2026.12.1"))
        assertTrue(updateVersionBase("2026.11.32")!! > updateVersionBase("0.0.62-beta")!!)
        assertTrue(updateVersionBase("2026.12.1")!! > updateVersionBase("2026.11.99")!!)
        assertNull(updateVersionBase("2026.13.1"))
        assertNull(updateVersionBase("2026.11.0"))
        assertNull(updateVersionBase("2026.11.1-beta"))
        assertEquals("Beta", updateChannel("2026.11.32", prerelease = true))
        assertEquals("Stable", updateChannel("2026.11.32"))
    }

    @Test fun verifiedAssetDigestMustBeSha256() {
        val hex = "Ab".repeat(32)
        assertEquals(hex.lowercase(), releaseSha256("sha256:${hex}"))
        assertNull(releaseSha256(null))
        assertNull(releaseSha256("sha256:abc"))
        assertNull(releaseSha256("md5:" + hex))
        assertNull(releaseSha256(hex))
        assertNull(releaseSha256("sha256:" + "x".repeat(64)))
    }

    @Test fun arm64BuildCodeIsComputedForDownload() {
        val update = ApkUpdate(
            "0.0.7-beta.3", "Beta", 703L, "pdfcraft-android-0.0.7-beta.3.apk",
            "https://github.com/MohamedRef/pdfcraft-android/releases/download/v0.0.7-beta.3/pdfcraft-android-0.0.7-beta.3.apk",
            "2026-11-06", "", 1048576L, "a".repeat(64),
        )
        assertEquals(7032L, update.apkVersionCode)
    }

    @Test fun releaseChannelRecognition() {
        assertEquals("Alpha", updateChannel("1.0.0-alpha.2"))
        assertEquals("Beta", updateChannel("1.0.0-beta.4"))
        assertEquals("Preview", updateChannel("1.0.0-preview.1"))
        assertEquals("Preview", updateChannel("1.0.0-rc.1"))
        assertEquals("Stable", updateChannel("1.0.0"))
    }

    @Test fun onlyReleaseAbiInstallsAreOfferedUpdates() {
        val base = updateVersionBase("0.0.24-beta")!!
        val newer = updateVersionBase("0.0.25-beta")!!
        // arm64-v8a (2) and, since #1090, the experimental armeabi-v7a APK (1) take updates
        for (digit in listOf(1L, 2L)) {
            assertTrue(receivesGitHubApkUpdates(base * 10 + digit))
            assertTrue(isUpdateFor(newer, base * 10 + digit))
            assertFalse(isUpdateFor(base, base * 10 + digit))
            assertFalse(isUpdateFor(updateVersionBase("0.0.23-beta")!!, base * 10 + digit))
        }
        for (digit in listOf(0L, 3L)) {
            assertFalse(receivesGitHubApkUpdates(base * 10 + digit))
            // The same version must never look like an update to another ABI's build (#110),
            // and neither may a newer one, whose APK would fail or switch ABI.
            assertFalse(isUpdateFor(base, base * 10 + digit))
            assertFalse(isUpdateFor(newer, base * 10 + digit))
        }
        assertFalse(receivesGitHubApkUpdates(0L))
        assertEquals(ReleaseAbi.ARM64, releaseAbi(2026120112L))
        assertEquals(ReleaseAbi.ARMV7, releaseAbi(2026120111L))
        assertNull(releaseAbi(2026120113L))
        assertEquals("pdfcraft-android-2026.12.12.apk", releaseApkName("2026.12.12", ReleaseAbi.ARM64))
        assertEquals("pdfcraft-android-2026.12.12-armeabi-v7a.apk", releaseApkName("2026.12.12", ReleaseAbi.ARMV7))
    }

    /** A release with both APKs: each install is offered only its own ABI's asset (#1090). */
    @Test fun eachAbiTakesItsOwnAsset() {
        val tag = "v2026.12.12"
        fun asset(name: String, digest: Char) = """{"name":"$name","size":1000,"digest":"sha256:${digest.toString().repeat(64)}",
            "browser_download_url":"https://github.com/MohamedRef/pdfcraft-android/releases/download/$tag/$name"}"""
        val json = """[{"tag_name":"$tag","draft":false,"prerelease":false,"published_at":"2026-12-12","body":"",
            "assets":[${asset("pdfcraft-android-2026.12.12.apk", 'a')},${asset("pdfcraft-android-2026.12.12.apk.sha256", 'c')},
            ${asset("pdfcraft-android-2026.12.12-armeabi-v7a.apk", 'b')}]}]"""
        val arm64 = parseUpdates(json, 2026120112L).single()
        assertEquals("pdfcraft-android-2026.12.12.apk", arm64.assetName)
        assertEquals(ReleaseAbi.ARM64, arm64.abi)
        assertEquals(2026120122L, arm64.apkVersionCode)
        assertEquals("a".repeat(64), arm64.sha256)
        val armv7 = parseUpdates(json, 2026120111L).single()
        assertEquals("pdfcraft-android-2026.12.12-armeabi-v7a.apk", armv7.assetName)
        assertEquals(ReleaseAbi.ARMV7, armv7.abi)
        assertEquals(2026120121L, armv7.apkVersionCode)
        assertEquals("b".repeat(64), armv7.sha256)
        // a release without a 32-bit APK offers a 32-bit install nothing, never the arm64 one
        val arm64Only = json.replace("pdfcraft-android-2026.12.12-armeabi-v7a.apk", "notes.txt")
        assertTrue(parseUpdates(arm64Only, 2026120111L).isEmpty())
        assertTrue(parseUpdates(json, 2026120113L).isEmpty())
        assertTrue(parseUpdates(json, 2026120120L).isEmpty())
    }
}
