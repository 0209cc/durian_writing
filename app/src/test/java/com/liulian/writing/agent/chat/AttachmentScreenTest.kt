package com.liulian.writing

import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.MutableState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AttachmentScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun thumbnailsOpenWithoutRemovingAndDetailsStayOutOfTheConversation() = with(compose) {
        val vm = home()
        val uri = Uri.parse("content://picker/${uid()}")
        val bytes = Base64.decode(samplePortrait(), Base64.DEFAULT)
        shadowOf(activity.contentResolver).registerInputStream(uri, bytes.inputStream())
        val sent = activity.readAttachment(uri).copy(name = "沈岚.jpg")
        val draft = sent.copy(name = "渡口初见.jpg")
        val movie = ChatFile("江上渡船与岸边远山的光影参考.mp4", "", "video", 6_920_602, uid())
        runOnIdle {
            val provider = Provider("demo", "离线测试", "https://example.org", listOf(ModelOption("图文模型")), "test-only")
            @Suppress("UNCHECKED_CAST")
            val models = Notebook::class.java.getDeclaredField("models\$delegate").apply { isAccessible = true }.get(vm)
                as MutableState<ModelBook>
            models.value = ModelBook(listOf(provider))
            val chat = Chat(
                messages = listOf(
                    Message(true, "帮我记下她的样子。", files = listOf(sent)),
                    Message(false, "青衫，木簪，耳边一朵小红花。", files = listOf(ChatFile("人物小传.md", "沈岚，渡口初见。"))),
                ),
                files = listOf(draft, movie),
            )
            vm.edit(vm.book.withChat(chat))
        }
        onNodeWithText("智能体").performClick()
        fun waitForImage(description: String) {
            waitUntil(10000) { onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription(description).assertIsDisplayed()
        }
        waitForImage("图片缩略图 ${sent.name}")
        waitForImage("图片缩略图 ${draft.name}")
        onNodeWithText(sent.name, substring = true).assertDoesNotExist()
        onNodeWithText(draft.name, substring = true).assertDoesNotExist()
        onNodeWithContentDescription("移除附件 ${sent.name}").assertDoesNotExist()
        val thumbnail = onNodeWithContentDescription("图片缩略图 ${draft.name}").assertHasClickAction()
        val remove = onNodeWithContentDescription("移除附件 ${draft.name}")
            .assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val photo = thumbnail.getUnclippedBoundsInRoot()
        val corner = remove.getUnclippedBoundsInRoot()
        check(photo.right in corner.left..corner.right && photo.top in corner.top..corner.bottom)
        for (label in listOf("本轮发送给", "原件留在本机", "字节", "缩放图片", "点按查看", "首帧")) {
            onNodeWithText(label, substring = true).assertDoesNotExist()
        }
        onNodeWithText("人物小传.md").assertIsDisplayed().assertHasClickAction()
        onNodeWithText("MD · 24 B").assertIsDisplayed()
        onNodeWithText(movie.name).assertIsDisplayed().assertHasClickAction()
        onNodeWithText("MP4 · 6.6 MB").assertIsDisplayed()
        onNodeWithContentDescription("保存 ${sent.name}").assertHasClickAction().assertWidthIsAtLeast(48.dp)
        captureScreen("chat-attachments")
        thumbnail.performTouchInput { click() }
        waitForImage("图片预览 ${draft.name}")
        onNode(isDialog()).assertWidthIsAtLeast(350.dp).assertHeightIsAtLeast(700.dp)
        val close = onNodeWithContentDescription("关闭图片预览")
            .assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val download = onNodeWithContentDescription("下载图片 ${draft.name}")
            .assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val title = onNodeWithText(draft.name).assertIsDisplayed().getUnclippedBoundsInRoot()
        check(close.getUnclippedBoundsInRoot().right <= title.left && title.right <= download.getUnclippedBoundsInRoot().left)
        for (label in listOf("本轮发送给", "原件留在本机", "另存为", "移除附件", "加入本轮")) {
            onNodeWithText(label, substring = true).assertDoesNotExist()
        }
        captureScreen("chat-attachment-preview", dialog = true)
        val image = onNodeWithContentDescription("图片预览 ${draft.name}")
        image.performTouchInput { doubleClick() }
        image.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "缩放 200%"))
        image.performTouchInput { swipeLeft() }
        image.performTouchInput { doubleClick() }
        image.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "缩放 100%"))
        close.performClick()
        runOnIdle { check(vm.book.chat.files == listOf(draft, movie)) }
        remove.performTouchInput { click(percentOffset(.67f, .33f)) }
        runOnIdle { check(vm.book.chat.files == listOf(movie)) }
        onNodeWithContentDescription("移除附件 ${movie.name}").performTouchInput { click() }
        runOnIdle { check(vm.book.chat.files.isEmpty()) }
        onNodeWithContentDescription("图片缩略图 ${sent.name}").performTouchInput { click() }
        waitForImage("图片预览 ${sent.name}")
        onNodeWithContentDescription("下载图片 ${sent.name}").assertHasClickAction()
        onNodeWithText("另存为", substring = true).assertDoesNotExist()
        onNodeWithText("移除附件").assertDoesNotExist()
        onNodeWithContentDescription("图片预览 ${sent.name}").performTouchInput { longClick() }
        onNodeWithText("加入本轮").performClick()
        runOnIdle {
            check(vm.book.chat.files == listOf(sent))
            check(activity.original(sent).delete())
            vm.draft("请描述这幅图")
            vm.send(listOf(sent))
            check(vm.importing)
        }
        waitUntil(10000) { runOnIdle { !vm.importing } }
        runOnIdle {
            check(!vm.busy && vm.book.chat.messages.size == 2)
            check(vm.book.chat.draft == "请描述这幅图" && vm.book.chat.files == listOf(sent))
        }
    }

    @Test
    fun fileCardsShowExtensionsAndSizesWithoutChangingPreviewOrSaveActions() = with(compose) {
        val vm = home()
        val pdf = ChatFile("采风笔记.pdf", "", "pdf", 512 * 1024L)
        val apk = ChatFile("素材整理工具-安卓离线安装包.Apk", "", "binary", 9 * 1024 * 1024L)
        runOnIdle {
            val chat = Chat(messages = listOf(Message(true, "整理渡口的参考资料。", files = listOf(pdf))), files = listOf(apk))
            vm.edit(vm.book.withChat(chat))
        }
        onNodeWithText("智能体").performClick()
        onNodeWithText("PDF · 512 KB").assertIsDisplayed()
        onNodeWithContentDescription("保存 ${pdf.name}").assertDoesNotExist()
        onNodeWithContentDescription("移除附件 ${pdf.name}").assertDoesNotExist()
        onNodeWithText("APK · 9 MB").assertIsDisplayed()
        captureScreen("chat-attachment-files")
        onNodeWithText(apk.name).performTouchInput { click() }
        onNodeWithText("移除附件").assertHasClickAction()
        onNodeWithContentDescription("关闭面板").performClick()
        onNodeWithContentDescription("移除附件 ${apk.name}").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        runOnIdle { check(vm.book.chat.files.isEmpty() && vm.book.chat.messages.single().files == listOf(pdf)) }
    }
}
