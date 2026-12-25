package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaterialReaderScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun readBeforeEditingAndPreserveChapterOrder() = with(compose) {
        val vm = home()
        val photo = Illustration("4de1160abc839d73c129a65730ee8c96.jpg", samplePortrait())
        val intro = "青衫，木簪，耳边一朵小红花。渡口初见时，她撑着一把旧纸伞。"
        val novel = Book(title = "江上来信", chapters = listOf(
            Chapter(title = "第一章  雾起渡口", body = "天还没亮，沈岚便到了渡口。河上起了雾，隔岸的灯火像落进水里的星子。\n" +
                "她在石阶上坐下，摸了摸袖中那封信。信封上没有名字，只有一行细字：\n“等最后一班船。”\n" +
                "远处传来一声轻响。有人拿竹篙点了点岸，问她要不要过江。"),
            Chapter(title = "第二章  故人", body = "船夫戴着斗笠，手背上有一道旧疤。"),
            Chapter(title = "第三章  纸伞", body = "雨落下来时，她才看清伞骨上的字。"),
        ))
        runOnIdle { vm.edit(vm.book.copy(title = "长桥夜雨", images = listOf(photo)).addReference(novel)) }
        onNodeWithText("素材库").performClick()
        onNodeWithText("参考小说 · 3 章").assertIsDisplayed()
        onNodeWithText("图片素材").performClick()
        onNodeWithContentDescription("编辑素材").performClick()
        onNodeWithContentDescription("图片标题").performTextReplacement("沈岚 · 渡口初见")
        onNodeWithContentDescription("图片介绍").performTextReplacement(intro)
        onNodeWithText("保存").performClick()
        runOnIdle { assertEquals(photo.copy(title = "沈岚 · 渡口初见", description = intro), vm.book.images.single()) }
        waitUntil(10000) { onAllNodesWithContentDescription("沈岚 · 渡口初见").fetchSemanticsNodes().isNotEmpty() }
        captureScreen("material-picture", dialog = true)
        onNodeWithContentDescription("返回素材库").performClick()
        captureScreen("materials-list")
        onNodeWithText("江上来信").performClick()
        captureScreen("reference-contents", dialog = true)
        onNodeWithText("第一章  雾起渡口").performClick()
        onNodeWithText("“等最后一班船。”").assertIsDisplayed()
        captureScreen("reference-reading", dialog = true)
        onNodeWithText("下一章").performClick()
        onNodeWithContentDescription("编辑章节").performClick()
        onNodeWithContentDescription("章节标题").performTextReplacement("第二章  船夫")
        onNodeWithContentDescription("章节正文").performTextReplacement("船夫摘下斗笠。")
        onNodeWithText("保存").performClick()
        onNodeWithText("船夫摘下斗笠。").assertIsDisplayed()
        onNodeWithText("目录").performClick()
        onNodeWithText("第二章  船夫").assertIsDisplayed()
        runOnIdle {
            assertEquals("《江上来信》 · 第二章  船夫", vm.book.story.knowledge[1].title)
            assertEquals("江上来信", vm.book.story.knowledge[1].sourceTitle)
        }
    }
}
