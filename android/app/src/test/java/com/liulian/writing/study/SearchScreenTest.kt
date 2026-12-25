package com.liulian.writing

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun await(condition: () -> Boolean) = compose.waitUntil(10000) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
        condition()
    }

    @Test
    fun condensedImportKeepsAllDestinations() = with(compose) {
        val vm = home()
        val file = File(activity.cacheDir, "雾港来信.txt")
        file.writeText((1..10).joinToString("\n") { "第${it}章 旧船票\n海雾遮住了航标，船长拿出一封旧信。" })
        runOnIdle { vm.importFile(Uri.fromFile(file)) }
        await { vm.incoming != null }
        onNodeWithText("参考小说 · 只加入知识库").assertIsDisplayed()
        onNodeWithText("海雾遮住", substring = true).assertDoesNotExist()
        captureScreen("import-compact", true)
        onNodeWithText("分章预览").performClick()
        onNodeWithText("海雾遮住", substring = true).assertExists()
        onNodeWithText("收起预览").performClick()
        onNodeWithText("我的原稿 · 定稿后续写").assertIsDisplayed()
        onNodeWithText("作为新作品编辑").performClick()
        runOnIdle { check(vm.incoming == null && vm.book.chapters.size == 10) }
    }

    @Test
    fun browseAndSaveBeforeSlowSourceFinishes() = with(compose) {
        home()
        onNodeWithText("创意工坊").performClick()
        onNodeWithText("AI 拆书").performClick()
        val s = runOnIdle { ViewModelProvider(activity)[StudySession::class.java] }
        waitUntil(15000) { s.reader.ready }
        val gate = CompletableDeferred<Unit>()
        val sources = listOf("云桥书屋", "南风文库", "白鹭书屋", "松声阁").mapIndexed { i, label ->
            StudySource(label, "https://s$i.example", "/find?q={{key}}", ".book", "a@text", "", "a@href",
                ".toc a", "text", "href", "#body", searchOnly = i == 2)
        }
        runOnIdle {
            s.catalog.commit(activity, sources, null)
            s.reader.store = OnlineStore(File(activity.cacheDir, "search-test")) { url, _ ->
                if (url.host != "s1.example") throw StudyError("无目录")
                "<div class=toc><a href='/a'>渡口</a><a href='/b'>钟声</a></div>"
            }
            s.query = "雾江"
            s.lookup.start { source, _, _ ->
                if (source == sources.last()) gate.await()
                val first = StudyHit(source, source.url + "/1", "雾江夜行", "远帆",
                    intro = "船夫把缆绳递给我，指了指空无一人的对岸。那封迟到十二年的信，终于送到了渡口。")
                when (source) {
                    sources[0] -> listOf(first, first.copy(url = source.url + "/2", title = "雾江旧事", detail = "林溪"))
                    sources[2] -> listOf(first.copy(detail = ""), first.copy(url = source.url + "/3", title = "雾江来信", detail = "云舟"))
                    else -> listOf(first)
                }
            }
        }
        await { s.lookup.rows.firstOrNull()?.best?.chapters == 2 }
        onAllNodesWithText("雾江夜行").assertCountEquals(1)
        onNodeWithText("加入书架").assertDoesNotExist()
        onNodeWithText("下载整书").assertDoesNotExist()
        onNodeWithText("在线阅读").assertDoesNotExist()
        captureScreen("search-works")
        onNodeWithText("雾江夜行").performClick()
        onNodeWithText("作品详情").assertIsDisplayed()
        onNodeWithText("在线阅读").assertIsEnabled()
        onNodeWithText("下载整书").assertIsEnabled()
        captureScreen("search-detail")
        onNodeWithText("加入书架").performClick()
        await { s.reader.books.isNotEmpty() }
        runOnIdle {
            check(s.lookup.running && s.reader.books.single().hit.source == sources[1])
            gate.complete(Unit)
        }
        await { !s.lookup.running && s.lookup.detail?.sourceCount == 4 }
        onNodeWithText("已在书架").assertIsDisplayed()
        onNodeWithText("白鹭书屋").performScrollTo().performClick()
        onNodeWithText("复制链接").performScrollTo().assertIsEnabled()
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText("雾江夜行").assertExists()
        Unit
    }
}
