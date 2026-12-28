package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class EditorDataTest {
    @Test
    fun nextTitleRespectsExistingNamesAndNumberGaps() {
        fun next(vararg titles: String) = Book(chapters = titles.map { Chapter(title = it) }).nextChapterTitle()
        assertEquals("第二章", next("第一章"))
        assertEquals("第三章", next("序", "河畔"))
        assertEquals("第十章", next("第 9 章 风声"))
        assertEquals("第十一章", next("第十章", "第三章"))
        assertEquals("第一百零一章", next("第一百章 归来"))
        assertEquals("第一千一百章", next("第1099章"))
        assertEquals("第一万零一章", next("第一万章"))
    }

    @Test
    fun restoreMemoWithItsChapterButExcludeItFromManuscriptAndModel() {
        val fresh = Book()
        val legacy = fresh.json().apply { getJSONArray("chapters").getJSONObject(0).remove("memo") }
        assertEquals(fresh, parseBook(legacy))
        val library = Library(books = listOf(fresh))
        val book = fresh.copy(chapters = listOf(fresh.chapter.copy(memo = "便签私密标志", plan = "海边重逢")))
        val saved = library.recordEdit(book)
        assertTrue(saved.daily.isEmpty())
        assertEquals(book, decodeLibrary(saved.encode()).book)
        val recycled = parseBook(book.removeChapter(book.chapter.id).json(), fresh = true)
        val restored = recycled.restoreChapter(recycled.removed.single().chapter.id)
        assertEquals(1, restored.chapters.size)
        assertEquals("便签私密标志", restored.chapter.memo)
        assertFalse(restored.txt().contains("便签私密标志"))
        assertFalse(restored.markdown().contains("便签私密标志"))
        val input = restored.agentInput(ModelBook().route, "", "续写")
        assertFalse(input.contains("便签私密标志"))
        assertTrue(input.contains("海边重逢"))
        val withNote = recycled.copy(chapters = listOf(recycled.chapter.copy(memo = "留下的便签")))
        assertEquals("留下的便签", withNote.restoreChapter(recycled.removed.single().chapter.id).chapters.last().memo)
    }

    @Test
    fun paceUsesForegroundNetDeltaAndRestartsAfterIdle() {
        val log = WritingLog()
        fun change(time: Long, delta: Long) = log.change("book", delta, "Android", time, time)
        change(100, 9)
        assertNull(log.burst)
        log.resume()
        change(1000, 3)
        assertEquals(10800L, log.burst!!.rate(1000))
        change(4000, -1)
        assertEquals(2400L, log.burst!!.rate(4000))
        assertFalse(log.burst!!.active(64000))
        change(65000, 1)
        assertEquals(1L, log.burst!!.words)
        assertEquals(3600L, log.burst!!.rate(65000))
        log.pause(67000, 67000)
        assertNull(log.burst)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorSlipsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun openCatalog() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(label).performClick()
            }
            onNodeWithText("1 章 · 0 字").performClick()
        }

    @Test
    fun createFromCatalogWithoutSecondDialog() =
        with(compose) {
            openCatalog()
            shot("catalog-213")
            onNodeWithText("新建章节").performClick()
            onNodeWithContentDescription("章节标题").assertTextContains("第二章")
            onNodeWithContentDescription("章节正文").performTextInput("一封旧信。")
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("第二章").assertIsDisplayed()
            onNodeWithText("第一章").assertIsDisplayed()
            Unit
        }

    @Test
    @Config(qualifiers = "zh-rCN-w800dp-h340dp-land-night-xhdpi")
    fun shortWindowKeepsBodyVisibleWithPinnedOutline() =
        with(compose) {
            start()
            onNodeWithText("章纲").performClick()
            onNodeWithContentDescription("章纲内容").assertIsDisplayed()
            val body = onNodeWithContentDescription("章节正文").assertIsDisplayed()
            body.performTextInput("小舟靠岸。")
            onNodeWithContentDescription("码字时速").assertIsDisplayed()
            assertTrue(body.fetchSemanticsNode().boundsInRoot.height >= 80f)
            shot("editor-landscape")
            onNodeWithContentDescription("切换到思维导图").performClick()
            onNodeWithContentDescription("思维导图画布").assertIsDisplayed().performTouchInput { click(center) }
            onNodeWithContentDescription("导图节点内容").assertDoesNotExist()
            onNodeWithContentDescription("添加一级节点").assertDoesNotExist()
            onNodeWithContentDescription("添加子节点").assertDoesNotExist()
            captureScreen("editor-map-landscape", dialog = true)
            onNodeWithContentDescription("退出全屏导图").performClick()
            onNodeWithContentDescription("章纲内容").assertIsDisplayed()
            body.assertIsDisplayed().assertTextContains("小舟靠岸。")
            Unit
        }

    private fun start() =
        with(compose) {
            openCatalog()
            onNodeWithText("第一章").performClick()
            runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
        }

    private fun shot(name: String) =
        with(compose) {
            waitForIdle()
            val bmp = onRoot().captureToImage().asAndroidBitmap()
            File("build/screens")
                .apply { mkdirs() }
                .resolve("$name.png")
                .outputStream()
                .use {
                    check(bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
        }

    @Test
    fun chapterMemoSharesTheSlipAndMaterialsWithoutTouchingBody() =
        with(compose) {
            val vm = start()
            onNodeWithText("便签").performClick()
            onNodeWithContentDescription("便签内容").performTextInput("雨停之前让船靠岸")
            onNodeWithText("灵感便签").performClick()
            onNodeWithContentDescription("便签标题").performTextInput("渡口的伏笔")
            onNodeWithContentDescription("勾选框").performClick()
            onNodeWithText("预览").performClick()
            onNodeWithText("雨停之前让船靠岸").performClick()
            onNodeWithText("编辑").performClick()
            onNodeWithContentDescription("便签内容").assertTextContains("☑ 雨停之前让船靠岸")
            onNodeWithContentDescription("撤销便签内容").performClick()
            onNodeWithContentDescription("便签内容").assertTextContains("☐ 雨停之前让船靠岸")
            onNodeWithContentDescription("重做便签内容").performClick()
            onNodeWithContentDescription("便签内容").performTextReplacement("## 节奏\n1. 雾起，渡口只剩一盏灯\n2. 船夫认出了旧伞\n\n☑ 雨停之前让船靠岸\n☐ 核对第三章的时间线\n\n> 是谁在等最后一班船？")
            onNodeWithContentDescription("字体颜色").performClick()
            onNodeWithText("松绿").performClick()
            runOnIdle { assertEquals(2, vm.book.chapter.memoInk) }
            shot("memo-edit")
            onNodeWithText("预览").performClick()
            shot("memo-preview")
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("渡口的伏笔").assertIsDisplayed()
            onNodeWithContentDescription("便签内容").assertTextContains("☑ 雨停之前让船靠岸", substring = true)
            runOnIdle {
                assertEquals("渡口的伏笔", vm.book.chapter.memoTitle)
                assertTrue(vm.book.chapter.body.isEmpty())
                assertTrue(vm.library.daily.isEmpty())
            }
        }

    @Test
    fun mapResizesContinuouslyWithoutEditingTheOutlineOrLosingZoom() = with(compose) {
        val vm = start()
        val plan = "雾中渡口\n  藏信\n  失约\n夜航\n  钟声\n重逢"
        val body = onNodeWithContentDescription("章节正文")
        body.performTextInput("渡口的灯亮了，沈岚把信藏进袖中。")
        onNodeWithText("章纲").performClick()
        val outline = onNodeWithContentDescription("章纲内容")
        outline.performTextReplacement(plan)
        val before = runOnIdle { vm.book.chapter }
        onNodeWithContentDescription("切换到思维导图").performClick()
        val canvas = onNodeWithContentDescription("思维导图画布").assertIsDisplayed()
        val handle = onNodeWithContentDescription("调整导图高度").assertHeightIsAtLeast(48.dp)
        fun height() = canvas.fetchSemanticsNode().boundsInRoot.height
        fun zoom() = canvas.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        onNodeWithContentDescription("添加一级节点").assertDoesNotExist()
        onNodeWithContentDescription("添加子节点").assertDoesNotExist()
        val initialZoom = zoom()
        onNodeWithContentDescription("放大导图").performScrollTo().performClick()
        val enlarged = zoom()
        assertNotEquals(initialZoom, enlarged)
        val initial = height()
        handle.performTouchInput { swipeDown() }
        val pulled = height()
        assertTrue(pulled > initial)
        assertEquals(enlarged, zoom())
        captureScreen("editor-map-resized")
        handle.performTouchInput { swipeUp() }
        assertTrue(height() < pulled)
        handle.performClick()
        assertTrue(height() > pulled)
        body.assertIsDisplayed().assertTextContains(before.body)
        handle.performClick()
        assertTrue(height() < initial)
        assertEquals(enlarged, zoom())

        onNodeWithContentDescription("全屏导图").performScrollTo().performClick()
        onNodeWithContentDescription("添加一级节点").assertDoesNotExist()
        onNodeWithContentDescription("添加子节点").assertDoesNotExist()
        captureScreen("editor-map-full", dialog = true)
        onNodeWithContentDescription("节点列表").performClick()
        onNodeWithText("藏信").performClick()
        onNodeWithText("节点内容").assertIsDisplayed()
        onNodeWithText("保存节点").assertDoesNotExist()
        onNodeWithText("删除").assertDoesNotExist()
        onNodeWithContentDescription("关闭面板").performClick()
        onNodeWithContentDescription("退出全屏导图").performClick()
        onNodeWithContentDescription("切换到文字").performClick()
        outline.assertTextContains(plan)
        runOnIdle {
            assertEquals(before.title, vm.book.chapter.title)
            assertEquals(before.planLayout, vm.book.chapter.planLayout)
            assertEquals(plan, vm.book.chapter.plan)
            assertEquals(before.body, vm.book.chapter.body)
        }
        outline.performTextReplacement("更改文字章纲")
        runOnIdle { assertEquals("更改文字章纲", vm.book.chapter.plan) }
    }

    @Test
    fun pullDownSwitchResizeAndUnpinWithoutEditingBody() =
        with(compose) {
            val vm = start()
            onNodeWithText("章纲").performTouchInput { swipeDown() }
            val outline = onNodeWithContentDescription("章纲内容").assertIsDisplayed()
            outline.performTextInput("白鹭掠过湖面。沈岚在渡口认出了那把伞，却没有上船。")
            onNodeWithText("完成").performClick()
            val small = outline.fetchSemanticsNode().boundsInRoot.height
            onNodeWithContentDescription("放大章纲").performClick()
            assertTrue(outline.fetchSemanticsNode().boundsInRoot.height > small)
            onNodeWithContentDescription("缩小章纲").performClick()
            shot("editor-plan")
            onNodeWithText("便签").performClick()
            onNodeWithContentDescription("便签内容").performTextInput("伞骨上有一道刻痕。留到第三章揭晓。")
            onNodeWithContentDescription("收起便签").performClick()
            onNodeWithContentDescription("便签内容").assertDoesNotExist()
            runOnIdle {
                assertTrue(vm.book.chapter.body.isEmpty())
                assertNull(vm.writingLog.burst)
                assertTrue(vm.library.daily.isEmpty())
            }
            onNodeWithText("便签").performClick()
            onNodeWithContentDescription("便签内容").assertTextContains("伞骨", substring = true)
            onNodeWithText("取消悬浮").performClick()
            onNodeWithText("便签").assertDoesNotExist()
            assertEquals(listOf(Slip.Plan), SlipPins(activity).visible)
            onNodeWithContentDescription("更多操作").performClick()
            onNodeWithText("章纲与便签").performClick()
            onNodeWithText("便签悬浮在顶部").performClick()
            onNodeWithText("完成").performScrollTo().performClick()
            onNodeWithText("便签").assertIsDisplayed()
            onNodeWithContentDescription("章节目录").performClick()
            onNodeWithText("新建章节").performClick()
            onNodeWithText("便签").performClick()
            onNodeWithContentDescription("便签内容").assertTextContains("")
            runOnIdle {
                assertEquals(2, vm.book.chapters.size)
                assertTrue(vm.book.chapters.first().plan.startsWith("白鹭"))
                assertTrue(vm.book.chapters.first().memo.startsWith("伞骨"))
                assertTrue(vm.book.chapter.memo.isEmpty())
            }
        }

    @Test
    fun numberedHeadingAndParagraphsKeepTheOriginalManuscript() =
        with(compose) {
            val vm = start()
            val raw = "渡口的灯熄了。\n　　顾青把信折好，藏进袖中。\n\n船还没到，岸边只剩下她一个人。"
            onNodeWithContentDescription("章节标题").performTextReplacement("第一章雾中来信")
            onNodeWithContentDescription("章节正文").performTextInput(raw)
            onNodeWithContentDescription("章节标题").assertTextContains("第一章 雾中来信")
            runOnIdle {
                assertEquals(raw, vm.book.chapter.body)
                assertEquals("第一章 雾中来信", vm.book.chapter.title)
            }
            val centers =
                listOf("逗号", "句号", "感叹号", "问号").map {
                    onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.center.x
                }
            assertEquals(centers[1] - centers[0], centers[3] - centers[2], 1f)
            onNodeWithText("智能体").assertDoesNotExist()
            onNodeWithContentDescription("AI 写作").assertIsDisplayed()
            shot("editor")
            onNodeWithText("章纲").performClick()
            onNodeWithText("章节蓝图").performClick()
            onNodeWithContentDescription("关闭章节蓝图").assertIsDisplayed()
            val image = onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/screens/blueprint.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }

    @Test
    fun characterPortraitAndInkFollowTextWithoutChangingTheManuscript() =
        with(compose) {
            openCatalog()
            val vm = runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
            val avatar = samplePortrait()
            assertNotNull(decodeFace(avatar))
            assertNull(decodeFace("not an image"))
            val raw = "渡船拢岸时，沈岚已经等了很久。\n顾青从船头跳下来，把一封信交给沈岚。\n“陆川呢？”她问。\n顾青摇了摇头。远处传来两声钟响，陆川的船还没有回来。"
            runOnIdle {
                vm.saveCard(
                    WritingCard(
                        CardKind.Character,
                        "沈岚",
                        "渡口的守灯人，挽着发髻，常穿青衫。",
                        profile = CharacterProfile("女", avatar, NameMark.Avatar, 2),
                    )
                )
                vm.saveCard(WritingCard(CardKind.Character, "顾青", "", profile = CharacterProfile(ink = 0)))
                vm.saveCard(WritingCard(CardKind.Character, "陆川", "", profile = CharacterProfile(ink = 1)))
                vm.edit(vm.book.copy(chapters = listOf(vm.book.chapter.copy(title = "第一章 雾中来信", body = raw))))
            }
            onNodeWithText("第一章 雾中来信").performClick()
            val body = onNodeWithContentDescription("章节正文")
            waitUntil(10000) {
                onAllNodesWithText("，${PORTRAIT_SLOT}沈岚", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            shot("characters")
            // 要确认不同的正文行都已着色而不能只看着色总面积
            val image = onRoot().captureToImage().asAndroidBitmap()
            val tealRows =
                (image.height / 6 until image.height * 4 / 5).filter { y ->
                    (0 until image.width).count { x ->
                        val pixel = image.getPixel(x, y)
                        android.graphics.Color.green(pixel) - android.graphics.Color.red(pixel) > 60
                    } >= 3
                }
            assertTrue(
                "Both portraits should appear, including the wrapped mention",
                tealRows.isNotEmpty() && tealRows.last() - tealRows.first() > 90,
            )
            runOnIdle { assertEquals(raw, vm.book.chapter.body) }
            body.performTextReplacement(("江上空无一人。\n").repeat(40) + "沈岚到了。")
            body.performTouchInput { swipeUp() }
            onNodeWithContentDescription("查找替换").performClick()
            onNodeWithContentDescription("在本章查找").performTextInput("沈岚")
            onNodeWithText("1 / 1").assertIsDisplayed()
            onNodeWithContentDescription("替换为").performTextInput("顾青")
            onNodeWithText("替换").performClick()
            runOnIdle { assertTrue(vm.book.chapter.body.endsWith("\n顾青到了。")) }
            onNodeWithContentDescription("关闭查找").performClick()
            onNodeWithContentDescription("撤销").performClick()
            runOnIdle { assertTrue(vm.book.chapter.body.endsWith("\n沈岚到了。")) }
        }

    @Test
    fun editRoleAndPreviewGeneratedPortraitBeforeBinding() =
        with(compose) {
            openCatalog()
            val vm = runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
            val source = android.util.Base64.decode(samplePortrait(), android.util.Base64.NO_WRAP)
            val delivered =
                kotlinx.coroutines.runBlocking {
                    val uploaded = characterPortrait(activity) { source.inputStream() }
                    val generated =
                        drawCharacter(activity, "青衣，发髻，守灯人") { prompt ->
                            assertTrue(prompt.contains("青衣，发髻，守灯人"))
                            assertTrue(prompt.contains("方形构图"))
                            source
                        }
                    assertEquals(uploaded, generated)
                    assertNotNull(decodeFace(generated))
                    generated
                }
            runOnIdle {
                vm.saveCard(
                    WritingCard(CardKind.Character, "陆川", "摆渡人。每到黄昏便撑船离岸。", profile = CharacterProfile("男", ink = 1))
                )
                vm.saveCard(
                    WritingCard(CardKind.Character, "顾青", "行走两岸的信使。", profile = CharacterProfile("未设定", ink = 0))
                )
                vm.saveCard(
                    WritingCard(
                        CardKind.Character,
                        "沈岚",
                        "渡口的守灯人，挽着发髻，常穿青衫。",
                        profile = CharacterProfile("女", delivered, NameMark.Avatar, 2),
                    )
                )
            }
            onNodeWithText("角色").performClick()
            onNodeWithText("角色卡 3").performClick()
            fun capture(node: SemanticsNodeInteraction, name: String) {
                val image = node.captureToImage().asAndroidBitmap()
                File("build/screens")
                    .apply { mkdirs() }
                    .resolve("$name.png")
                    .outputStream()
                    .use {
                        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                    }
            }
            onNodeWithContentDescription("编辑沈岚").assertIsDisplayed()
            capture(onNode(isDialog()), "character-list")
            onNodeWithContentDescription("编辑沈岚").performClick()
            onNodeWithText("小头像").assertIsSelected()
            onNodeWithText("女").assertIsSelected()
            onNodeWithText("名字着色").performClick()
            onNodeWithContentDescription("松绿").assertIsSelected()
            capture(onNode(isDialog() and hasAnyDescendant(hasText("编辑角色卡"))), "character-form")
            onNodeWithText("AI 生成").performClick()
            onNodeWithText("生成角色头像").assertIsDisplayed()
            onNodeWithText("生成一张").assertIsNotEnabled()
            onNode(hasText("画面描述") and hasSetTextAction()).assertTextContains("守灯人", substring = true)
            onNodeWithText("取消").performClick()
            onNodeWithText("不标注").performClick()
            onNodeWithText("保存").performScrollTo().performClick()
            runOnIdle {
                val card = vm.book.cards.first()
                assertEquals(NameMark.Off, card.profile.mark)
                assertEquals(delivered, card.profile.avatar)
            }
        }

    @Test
    fun speedAppearsOnlyForBodyEdits() =
        with(compose) {
            val vm = start()
            onNodeWithContentDescription("码字时速").assertDoesNotExist()
            onNodeWithText("便签").performClick()
            onNodeWithContentDescription("便签内容").performTextInput("这场雨从上一章开始。")
            onNodeWithContentDescription("章节正文").performTextInput("　　雨丝落在青石板上，撑伞的人没有回头。")
            onNodeWithContentDescription("码字时速").assertIsDisplayed()
            runOnIdle { assertEquals(vm.book.chapter.body.editorCount().toLong(), vm.writingLog.burst!!.words) }
            shot("editor-pace")
            onNodeWithContentDescription("码字时速").performClick()
            onNodeWithText("今日净增", substring = true).assertIsDisplayed()
            Unit
        }
}
