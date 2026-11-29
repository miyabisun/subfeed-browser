package dev.miyabisun.subfeedbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterLogicTest {
    @Test
    fun comparesSemanticVersionsAccurately() {
        assertTrue(AppUpdaterLogic.isNewerVersion("0.1.10", "0.1.11"))
        assertTrue(AppUpdaterLogic.isNewerVersion("0.1.9", "0.1.10"))
        assertTrue(AppUpdaterLogic.isNewerVersion("v0.1.10", "v0.2.0"))
        assertFalse(AppUpdaterLogic.isNewerVersion("0.1.11", "0.1.11"))
        assertFalse(AppUpdaterLogic.isNewerVersion("0.1.11", "0.1.10"))
        assertFalse(AppUpdaterLogic.isNewerVersion("0.1.10", "bad"))
    }

    @Test
    fun parsesGitHubLatestReleaseWithApkAndChecksums() {
        val raw =
            """
            {
              "tag_name": "v0.1.11",
              "draft": false,
              "prerelease": false,
              "body": "Add in-app self-update.",
              "assets": [
                {
                  "name": "SHA256SUMS",
                  "size": 94,
                  "browser_download_url": "https://github.com/miyabisun/subfeed-browser/releases/download/v0.1.11/SHA256SUMS"
                },
                {
                  "name": "subfeed-browser-v0.1.11.apk",
                  "size": 94371840,
                  "browser_download_url": "https://github.com/miyabisun/subfeed-browser/releases/download/v0.1.11/subfeed-browser-v0.1.11.apk"
                }
              ]
            }
            """.trimIndent()
        val release = AppUpdaterLogic.parseLatestRelease(raw)
        assertNotNull(release)
        release!!
        assertEquals("0.1.11", release.version)
        assertEquals("subfeed-browser-v0.1.11.apk", release.apkName)
        assertEquals(94371840L, release.apkSizeBytes)
        assertEquals(
            "https://github.com/miyabisun/subfeed-browser/releases/download/v0.1.11/SHA256SUMS",
            release.checksumUrl,
        )
    }

    @Test
    fun ignoresDraftPrereleaseOrMissingApk() {
        assertNull(
            AppUpdaterLogic.parseLatestRelease(
                """{"tag_name":"v0.2.0","draft":true,"assets":[{"name":"a.apk","browser_download_url":"https://e/a.apk"}]}""",
            ),
        )
        assertNull(
            AppUpdaterLogic.parseLatestRelease(
                """{"tag_name":"v0.2.0","prerelease":true,"assets":[{"name":"a.apk","browser_download_url":"https://e/a.apk"}]}""",
            ),
        )
        assertNull(AppUpdaterLogic.parseLatestRelease("""{"tag_name":"v0.2.0","assets":[]}"""))
    }

    @Test
    fun extractsChecksumAndFormatsBytes() {
        val digest = "f".repeat(64)
        assertEquals(
            digest,
            AppUpdaterLogic.parseChecksumFor(
                "${digest.uppercase()}  subfeed-browser-v0.1.11.apk\n",
                "subfeed-browser-v0.1.11.apk",
            ),
        )
        assertNull(AppUpdaterLogic.parseChecksumFor("$digest  other.apk", "subfeed-browser-v0.1.11.apk"))
        assertEquals("90.0 MB", AppUpdaterLogic.formatBytes(90L * 1024L * 1024L))
    }
}
