package com.liulian.writing

import java.io.File
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class AppUpdateTest {
    private val tag = "v1.0.0-build.47"
    private val name = "durian_writing-1.0.0-release.apk"
    private val path = "/0209cc/durian_writing/releases/download/$tag/$name"
    private val url = "https://github.com$path"
    private val digest = "9cb8cc4043cd8f97abf1763cf534cd14eb4add4ede3fb6460253f2ba3b95537a"
    private val json = """{"tag_name":"$tag","draft":false,"prerelease":false,"assets":[
        {"name":"$name","state":"uploaded","browser_download_url":"$url","size":158711432,"digest":"sha256:$digest"},
        {"name":"source.zip","state":"uploaded","size":1234}] }"""

    @Test fun releaseSelectsPublicApkAndMirrorsOnlyThatAsset() {
        val apk = requireNotNull(parseUpdateApi(json).apk)
        assertEquals(47, apk.build)
        assertEquals(158711432L, apk.size)
        assertEquals(digest, apk.sha256)
        assertEquals(listOf("https://gh-proxy.com/$url", "https://ghfast.top/$url", url), apk.sources)
        assertNull(requireNotNull(parseUpdateApi(json.replace("\"sha256:$digest\"", "null")).apk).sha256)
        assertFalse(releaseStatus(tag, 53).contains("发现新版本"))
    }

    @Test fun rejectsDraftsAndMismatchedOrUnsafeAssets() {
        for (field in listOf("draft", "prerelease")) {
            assertThrows(IllegalArgumentException::class.java) {
                parseUpdateApi(json.replace("\"$field\":false", "\"$field\":true"))
            }
        }
        for (bad in listOf(url.replace("https:", "http:"), url.replace("0209cc", "other"),
            url.replace(tag, "build-54"), "$url?token=bad", "$url#hash", url.replace(name, "../$name"))) {
            assertNull(parseUpdateApi(json.replace(url, bad)).apk)
        }
        assertNull(parseUpdateApi(json.replace(digest, "invalid")).apk)
        assertNull(parseUpdateApi(json.replace("158711432", "${maxApkBytes + 1}")).apk)
        assertNull(parseUpdateApi(json.replace(name, "app-debug.apk")).apk)
        assertNull(releaseBuild("v1.0.0-build.2147483648"))
        assertNull(releaseBuild("v1.0.0-build.54/other"))
    }

    @Test fun latestRedirectAndExpandedAssetsKeepDigestScopedToOneRow() {
        val location = "$projectUrl/releases/tag/$tag"
        assertEquals(tag, redirectTag(location))
        assertThrows(IllegalArgumentException::class.java) { redirectTag(location.replace("github.com", "other.com")) }
        assertThrows(IllegalArgumentException::class.java) { redirectTag("$location/other") }
        val html = """<ul><li><a href="$path">APK</a><clipboard-copy value="sha256:$digest"></clipboard-copy>
            <span>151 MB</span></li><li><a href="source.zip">source</a><span class="Truncate-text">sha256:${"a".repeat(64)}</span></li></ul>"""
        val apk = requireNotNull(parseUpdatePage(tag, html).apk)
        assertEquals(digest, apk.sha256)
        assertNull(apk.size)
        assertEquals(url, apk.url)
        assertNull(parseUpdatePage(tag, html.replace(digest, "")).apk)
        assertNull(parseUpdatePage("build-48", html).apk)
        assertNull(parseUpdatePage(tag, html + html).apk)
    }

    @Test fun redirectsOnlyToGitHubAssetCdn() {
        val asset = "https://release-assets.githubusercontent.com/github-production-release-asset/1509523183/asset?x=1"
        assertEquals(asset, githubAssetRedirect(asset))
        for (bad in listOf(asset.replace("https:", "http:"), asset.replace(".com/", ".com.bad/"),
            asset.replace(".com/", ".com:123/"), asset.replace("1509523183", "42"), asset.replace("//", "//user@"), url)) {
            assertThrows(IllegalArgumentException::class.java) { githubAssetRedirect(bad) }
        }
    }

    @Test fun enforcesExactSizeLimitAndDigestEvenWithoutContentLength() {
        val file = File.createTempFile("update", ".apk")
        val apk = AppUpdate(tag, name, 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        fun copy(text: String, length: Long = -1, update: AppUpdate = apk) =
            copyUpdate(text.byteInputStream(), file, update, length) { _, _ -> }
        try {
            copy("abc")
            assertEquals("abc", file.readText())
            assertThrows(IllegalArgumentException::class.java) { copy("abd") }
            assertThrows(IllegalArgumentException::class.java) { copy("ab") }
            assertThrows(IllegalArgumentException::class.java) { copy("abcd") }
            assertThrows(IllegalArgumentException::class.java) { copy("abc", 4) }
            assertThrows(IllegalArgumentException::class.java) { copy("abc", maxApkBytes + 1, apk.copy(size = null)) }
        } finally {
            file.delete()
        }
    }

    @Test fun packageSignerAndBuildMustAllMatchAndMoveForward() {
        fun allowed(pkg: String = "app", code: Long = 54, keys: Set<String> = setOf("a"), expected: Int = 54) =
            matchesUpdate("app", 53, setOf("a"), pkg, code, keys, expected)
        assertTrue(allowed())
        assertFalse(allowed(pkg = "other"))
        assertFalse(allowed(code = 55))
        assertFalse(allowed(code = 53, expected = 53))
        assertFalse(allowed(code = 47, expected = 47))
        assertFalse(allowed(keys = setOf("a", "b")))
        assertFalse(allowed(keys = setOf("b")))
        assertFalse(matchesUpdate("app", 53, emptySet<String>(), "app", 54, emptySet(), 54))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class AppUpdateScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun installedReleaseNotesAreAvailableOffline(): Unit = with(compose) {
        home()
        runOnIdle { activity.setContent { PaperInk(InkTheme.Ink) { About() } } }
        onNodeWithText("更新与修复").performClick()
        onNodeWithText("榴莲写作 ${BuildConfig.VERSION_NAME}").assertIsDisplayed()
        onNodeWithText("更新内容").assertIsDisplayed()
        onNodeWithText("修复内容").assertExists()
        onNodeWithText("关闭").performClick()
        onNodeWithText("修复内容").assertDoesNotExist()
    }

    @Test fun newerReleaseRequiresConfirmationAndOlderReleaseClearsTheDownload(): Unit = with(compose) {
        home()
        val next = BuildConfig.VERSION_CODE + 1
        val tag = "v1.0.0-build.$next"
        var result = ReleaseInfo(tag, AppUpdate(tag, "durian_writing-1.0.0-release.apk", 240000000, null))
        runOnIdle { activity.setContent { PaperInk(InkTheme.Paper) { Column { AppUpdateSection { result } } } } }
        onNodeWithText("检查更新").performClick()
        onNodeWithText("下载构建 $next？").assertIsDisplayed()
        onNodeWithText("确认下载").assertIsDisplayed()
        onNodeWithText("暂不更新").performClick()
        onNodeWithText("下载更新").assertIsDisplayed()
        runOnIdle { result = ReleaseInfo("v1.0.0-build.47", null) }
        onNodeWithText("检查更新").performClick()
        onNodeWithText("下载更新").assertDoesNotExist()
        onNodeWithText("已是最新版本", substring = true).assertIsDisplayed()
    }
}
