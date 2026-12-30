package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Build26ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun workshop() =
        with(compose) {
            val vm = home()
            runOnIdle {
                vm.edit(
                    vm.book.copy(
                        title = "雾江夜行",
                        chapters =
                            listOf(
                                Chapter(title = "上游", body = "未选正文"),
                                Chapter(title = "渡口", body = "北有松岭，南有边关。"),
                            ),
                    )
                )
            }
            onNodeWithText("创意工坊").performClick()
            vm
        }

    @Test
    fun titlesAndShelf() =
        with(compose) {
            val vm = workshop()
            onNodeWithContentDescription("切换作品").performClick()
            captureScreen("choose-book", true)
            onNodeWithContentDescription("关闭选书").performClick()
            onNodeWithText("书名生成器").performClick()
            onNodeWithText("选择小说章节").performClick()
            onNode(hasText("雾江夜行") and hasAnyAncestor(isDialog())).performClick()
            onNodeWithText("2　渡口").performClick()
            onNode(hasSetTextAction() and hasText("北有松岭", substring = true)).assertExists()
            onNodeWithText("未选正文", substring = true).assertDoesNotExist()
            runOnIdle { check(vm.book.current == 0) }
            onNodeWithTag("publishing-platform").performClick()
            onNodeWithText("起点中文网").performClick()
            onNodeWithText("生成五个书名").assertIsNotEnabled()
            captureScreen("title-generator", true)
            runOnIdle {
                val state = ViewModelProvider(activity)["studio:false:${vm.book.id}", StudioDraft::class.java]
                check(state.platform == "起点中文网")
                state.titles = listOf("松岭行", "渡口迷雾", "双客", "关山之外", "渡江人")
            }
            onNodeWithContentDescription("复制书名渡江人").performScrollTo().performClick()
            onNodeWithText("手动描述").performScrollTo().performClick()
            onNodeWithText("松岭行").assertDoesNotExist()
            onNode(hasSetTextAction() and hasText("北有松岭", substring = true)).assertDoesNotExist()
            Unit
        }

    @Test
    fun atlasPreviewBeforeCreate() =
        with(compose) {
            val vm = workshop()
            onNodeWithText("地图绘制").performClick()
            waitUntil(15000) { onAllNodesWithText("AI 生成地图").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("AI 生成地图").performClick()
            onNode(hasSetTextAction() and hasText("地形、地点与方位")).performTextInput("松岭以南是渡口，沿驿道向东抵达雁城，南有关隘。")
            onNodeWithText("选择小说章节").performScrollTo().performClick()
            onNode(hasText("雾江夜行") and hasAnyAncestor(isDialog())).performClick()
            onNodeWithText("2　渡口").performClick()
            onNode(hasSetTextAction() and hasText("北有松岭", substring = true)).assertExists()
            onNodeWithText("重新选择章节").performClick()
            onNodeWithContentDescription("关闭选书").performClick()
            onNode(hasSetTextAction() and hasText("北有松岭", substring = true)).assertExists()
            onNodeWithText("手动描述").performClick()
            onNodeWithText("生成地图草稿").assertIsNotEnabled()
            runOnIdle {
                val state = ViewModelProvider(activity)["studio:true:${vm.book.id}", StudioDraft::class.java]
                check(state.reference == null && "雁城" in state.manual)
                state.map = parseAtlas(JSONObject(exampleMap26))
            }
            onNodeWithText("存为新图并编辑").performScrollTo()
            captureScreen("atlas-draft", true)
            onNodeWithText("存为新图并编辑").performClick()
            waitUntil(15000) { onAllNodesWithContentDescription("图纸与导出").fetchSemanticsNodes().isNotEmpty() }
            runOnIdle { check(AtlasStore(activity.filesDir, vm.book.id).list().maps.single().marks.size == 12) }
        }

    @Test
    fun onlineShelfAndChapter() =
        with(compose) {
            workshop()
            onNodeWithText("AI 拆书").performClick()
            val session = runOnIdle { ViewModelProvider(activity)[StudySession::class.java] }
            waitUntil(15000) { session.reader.ready }
            val source =
                StudySource(
                    "示例书源",
                    "https://books.example",
                    "/find?q={{key}}",
                    ".book",
                    "a@text",
                    "",
                    "a@href",
                    ".toc a",
                    "text",
                    "href",
                    "#body",
                )
            val hit = StudyHit(source, source.url + "/novel", "雾江夜行", "远帆")
            runOnIdle {
                session.reader.store =
                    OnlineStore(java.io.File(activity.cacheDir, "reader31")) { url, _ ->
                        when (url.encodedPath) {
                            "/novel" -> "<div class=toc><a href='/a'>渡口</a><a href='/b'>钟声</a></div>"
                            "/a" -> "<main id=body>雾漫过江面，埋住了岸边最后一盏灯。<p>船夫把缆绳递给我，指了指空无一人的对岸。</p>‘你等的那个人，昨夜已经过江了。’</main>"
                            else ->
                                "<main id=body><p>钟声穿过雾气，岸上的灯火忽明忽暗。</p>" +
                                    "<p>我在船尾站定，顺着他的目光望去。水面上不知什么时候多了一排脚印，一直向江心延伸。</p>" +
                                    "<p>“这条江上，夜里还有别的船？”</p><p>船夫没有回答。他从怀里摸出一只旧怀表，掀开表盖，放在我掌心。</p>" +
                                    "<p>两根指针叠在一起，正好指向十二点。</p><p>“等下一声钟响，你就知道了。”</p>" +
                                    (1..20).joinToString("") { "<p>第${it}声钟响，雾里传来细碎的水声，像是有人提着一盏灯慢慢走来。</p>" } +
                                    "</main>"
                        }
                    }
                session.reader.add(hit)
            }
            fun awaitReader() {
                waitUntil(10000) {
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    session.task == null
                }
                check(session.error.isEmpty()) { session.error }
            }
            awaitReader()
            onNodeWithText("开始阅读").assertIsDisplayed()
            captureScreen("reading-shelf", false)
            onNodeWithText("开始阅读").performClick()
            awaitReader()
            fun ready(title: String) {
                waitUntil(15000) { onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(title).assertIsDisplayed()
            }
            ready("渡口")
            onNodeWithText("1/2").assertIsDisplayed()
            onNodeWithText("下一章").assertDoesNotExist()
            onNodeWithText("上一章").assertDoesNotExist()
            val leaf = onNodeWithTag("reading-leaf")
            // 起手分别落在标题栏的拆解按钮与底部章节进度，拖动不应触发点击。
            val header = onNodeWithText("拆解本章").fetchSemanticsNode().boundsInRoot
            val footer = onNodeWithText("1/2").fetchSemanticsNode().boundsInRoot
            val sheet = leaf.fetchSemanticsNode().boundsInRoot
            check(sheet.contains(header.center) && sheet.contains(footer.center))
            leaf.performTouchInput {
                val start = header.center - sheet.topLeft
                swipe(start, start.copy(x = width * .1f))
            }
            waitForIdle()
            awaitReader()
            ready("钟声")
            leaf.performTouchInput {
                val start = (footer.center - sheet.topLeft).copy(x = width * .1f)
                swipe(start, start.copy(x = width * .9f))
            }
            waitForIdle()
            awaitReader()
            ready("渡口")
            leaf.performTouchInput { click(centerRight - androidx.compose.ui.geometry.Offset(40f, 0f)) }
            onNodeWithText("书籍目录").assertIsDisplayed()
            runOnIdle { check(session.reader.chapter?.title == "渡口") }
            onNodeWithText("继续阅读").performClick()
            ready("渡口")
            leaf.performTouchInput { click() }
            onNode(hasText("钟声") and hasAnyAncestor(isDialog())).performClick()
            waitForIdle()
            awaitReader()
            ready("钟声")
            captureScreen("reading-chapter", false)
            leaf.performTouchInput {
                down(center.copy(x = width * .92f))
                moveTo(center.copy(x = width * .42f))
            }
            captureScreen("reading-fold")
            leaf.performTouchInput { cancel() }
            waitForIdle()
            ready("钟声")
            runOnIdle { check(session.reader.anchor == 0) }
            leaf.performTouchInput { swipeLeft() }
            waitForIdle()
            val saved = runOnIdle { session.reader.anchor.also { check(it > 0) } }
            onNodeWithText("2/2").assertIsDisplayed()
            leaf.performTouchInput { click() }
            onNodeWithContentDescription("当前章节").assertExists()
            captureScreen("reading-directory", true)
            onNodeWithText("继续阅读").performClick()
            onNodeWithText("换书源").performClick()
            onNodeWithText("确认换源").assertIsNotEnabled()
            onNodeWithText("取消").performClick()
            runOnIdle { check(session.reader.anchor == saved && session.reader.entry?.hit == hit) }
            onNodeWithText("雾江夜行").performTouchInput { click() }
            onNodeWithText("阅读第 2 章").performClick()
            awaitReader()
            waitUntil(15000) { onAllNodesWithTag("reading-leaf").fetchSemanticsNodes().isNotEmpty() }
            runOnIdle { check(session.reader.anchor == saved) }
            leaf.performTouchInput { swipeRight() }
            waitForIdle()
            ready("钟声")
            onNodeWithText("拆解本章").performClick()
            awaitReader()
            runOnIdle { check(session.from == "2" && session.to == "2" && session.offset == 1) }
        }

    @Test
    fun localReaderOnlySwitchesAfterAuthorAndExplicitChoice() =
        with(compose) {
            val local = workshop().book
            onNodeWithText("AI 拆书").performClick()
            val session = runOnIdle { ViewModelProvider(activity)[StudySession::class.java] }
            waitUntil(15000) { session.reader.ready }
            val source = StudySource(
                "江南书屋", "https://river.example", "/find?q={{key}}", ".book", "a@text", "", "a@href",
                ".toc a", "text", "href", "#body",
            )
            runOnIdle {
                session.catalog.commit(activity, listOf(source), source)
                session.results = listOf(StudyHit(source, source.url + "/novel", local.title, "远帆"))
                session.reader.store = OnlineStore(File(activity.cacheDir, "local-switch")) { url, _ ->
                    if (url.encodedPath == "/novel") "<div class=toc><a href='/a'>渡口</a></div>"
                    else "<main id=body>在线版本的渡口，长风穿过河面。</main>"
                }
                session.select(local)
            }
            onNodeWithText("阅读本地书").performScrollTo().performClick()
            waitUntil(15000) { onAllNodesWithTag("reading-leaf").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("reading-leaf").performTouchInput { click() }
            onNode(hasText("渡口") and hasAnyAncestor(isDialog())).performClick()
            waitUntil(15000) { onAllNodesWithText("北有松岭", substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("换书源").performClick()
            onNodeWithText("确认换源").assertIsNotEnabled()
            onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("远帆")
            onNodeWithText("确认换源").assertIsNotEnabled()
            onNodeWithText("江南书屋").performScrollTo().performClick()
            runOnIdle { check(session.reader.entry == null && session.target === local) }
            onNodeWithText("确认换源").performClick()
            waitUntil(15000) { onAllNodesWithText("在线版本的渡口", substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(local.title).performClick()
            runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
            onNodeWithText("阅读本地书").performScrollTo().performClick()
            waitUntil(15000) { onAllNodesWithText("北有松岭", substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("拆解本章").performClick()
            runOnIdle { check(session.target === local && local.current == 0 && session.from == "2" && session.to == "2") }
        }

    @Test
    fun optionalOfflineTypeface() {
        val dir = System.getenv("NOVEL_PUBLIC_SNAPSHOT")?.let(::File) ?: return
        val font = dir.resolve("font.otf")
        val root = File(compose.activity.cacheDir, "font33").apply { mkdirs() }
        val digest =
            java.security.MessageDigest.getInstance("SHA-256").digest(font.readBytes()).joinToString("") {
                "%02x".format(it)
            }
        font.copyTo(root.resolve("$digest.otf"), overwrite = true)
        kotlinx.coroutines.runBlocking {
            val face = PageFont(root).ensure()
            val paint = LeafMetrics(560, 920, 36f, 44f, 30, face).paint(false)
            val text =
                org.jsoup.Jsoup.parse(dir.resolve("reader.html").readText()).select(".muye-reader-content p").text()
            val glyphs = text.filter { it in '\uE000'..'\uF8FF' }.toSet()
            check(glyphs.isNotEmpty() && glyphs.all { paint.hasGlyph(it.toString()) })
        }
    }

    @Test
    fun rankToOfflineChapter() =
        with(compose) {
            workshop()
            onNodeWithText("AI 拆书").performClick()
            val session = runOnIdle { ViewModelProvider(activity)[StudySession::class.java] }
            waitUntil(15000) { session.reader.ready }
            runOnIdle {
                val link = RankLink(1, "/page/123", "")
                session.ranking.index = RankIndex(listOf(firstCategory), "示例数据", listOf(link))
                session.ranking.books.add(
                    RankedBook(link, "雾江夜行", "远帆", "东方仙侠", "渡船迷失在浓雾中，只有山顶的钟声还能指引方向。", emptyList(), "")
                )
                session.reader.store =
                    OnlineStore(File(activity.cacheDir, "rank33")) { url, _ ->
                        if (url.encodedPath == "/page/123") rankFixture(12) else readerFixture(url.pathSegments.last())
                    }
            }
            onNodeWithText("番茄榜单").performClick()
            onNodeWithContentDescription("更多作品操作").performScrollTo().performClick()
            onNodeWithText("番茄目录与下载").performClick()
            waitUntil(15000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                session.task == null
            }
            check(session.error.isEmpty()) { session.error }
            onNodeWithText("下载所选 · 10 章").assertIsEnabled()
            onNode(hasSetTextAction() and hasText("10")).performTextReplacement("1")
            onNodeWithText("下载所选 · 1 章").performClick()
            waitUntil(15000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                session.task == null
            }
            check(session.error.isEmpty()) { session.error }
            onNodeWithText("所选章节已离线").assertIsNotEnabled()
            captureScreen("rank-download", false)
            runOnIdle {
                session.reader.store = OnlineStore(File(activity.cacheDir, "rank33")) { _, _ -> error("offline") }
            }
            onNodeWithText("阅读第 1 章").performClick()
            waitUntil(15000) { onAllNodesWithTag("reading-leaf").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("江上有雾", substring = true).assertExists()
            onNodeWithText("拆解本章").performClick()
            waitUntil(15000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                session.task == null
            }
            runOnIdle {
                check(checkNotNull(session.target) { session.error }.chapters.single().body == "江上有雾。\n第1艘船。")
                check(session.confirm == null && session.plan == null)
            }
            Unit
        }

    @Test
    fun rankToSelectedBody() = with(compose) {
        workshop()
        onNodeWithText("AI 拆书").performClick()
        val s = runOnIdle { ViewModelProvider(activity)[StudySession::class.java] }
        waitUntil(15000) { s.reader.ready }
        runOnIdle {
            val link = RankLink(1, "/page/123", "在读：1053718")
            s.ranking.index = RankIndex(listOf(firstCategory), "统计时间截止至12-24 24:00", listOf(link))
            s.ranking.books.add(RankedBook(link, "雾江夜行：渡口最后一盏灯", "远帆", "连载中 · 东方仙侠 · 悬疑 · 群像 · 江湖",
                "渡船迷失在浓雾中，只有山顶的钟声还能指引方向。守灯人听到船头传来三声敲门声。", emptyList(), "189282字", chapterCount = 86))
            s.reader.store = OnlineStore(File(activity.cacheDir, "rank45")) { url, _ ->
                if (url.encodedPath == "/page/123") rankFixture(86) else readerFixture(url.pathSegments.last())
            }
        }
        onNodeWithText("番茄榜单").performClick()
        onNodeWithText("连载中").assertIsDisplayed()
        captureScreen("rank-body")
        onNodeWithContentDescription("筛选与更新").performClick()
        onNodeWithText("应用筛选").performClick()
        onNodeWithText("拆正文").performScrollTo().performClick()
        onNodeWithText("前 3 章").performClick()
        captureScreen("rank-range", true)
        onNodeWithText("载入正文并核对用量").performClick()
        waitUntil(15000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); s.task == null }
        runOnIdle {
            val target = checkNotNull(s.target) { s.error }
            check(!target.isRankMaterial && target.chapters.map { it.body } == (1..3).map { "江上有雾。\n第${it}艘船。" })
            check(s.from == "1" && s.to == "3" && s.total == 86 && s.plan == null && s.confirm == null)
        }
    }

    @Test
    fun rankToAnalysis() =
        with(compose) {
            workshop()
            onNodeWithText("AI 拆书").performClick()
            runOnIdle {
                val rank = ViewModelProvider(activity)[StudySession::class.java].ranking
                val link = RankLink(1, "/page/123", "")
                rank.index = RankIndex(listOf(firstCategory), "示例数据", listOf(link))
                rank.books.add(
                    RankedBook(link, "雾江夜行", "远帆", "东方仙侠", "渡船迷失在浓雾中，只有山顶的钟声还能指引方向。", listOf("渡口", "钟声"), "")
                )
            }
            onNodeWithText("番茄榜单").performClick()
            captureScreen("study-ranking", false)
            onNodeWithContentDescription("更多作品操作").performScrollTo().performClick()
            onNodeWithText("分析资料").performClick()
            onNodeWithText("核对资料分析用量").assertIsDisplayed()
            onNodeWithText("全书").assertDoesNotExist()
            onNodeWithText("公开章名", substring = true).assertIsDisplayed()
            captureScreen("study-intro", false)
            runOnIdle {
                val session = ViewModelProvider(activity)[StudySession::class.java]
                session.confirm =
                    planStudy(checkNotNull(session.target), 1, 1, 65536) to
                        Route(model = "示例模型", endpoint = "https://example.org/v1")
            }
            captureScreen("study-confirm", true)
            onNodeWithText("取消").performClick()
            Unit
        }
}
