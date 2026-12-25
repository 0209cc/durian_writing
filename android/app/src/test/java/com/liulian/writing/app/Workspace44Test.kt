package com.liulian.writing

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.io.File
import kotlinx.coroutines.*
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
class Workspace44Test {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun copiesRespectBookBoundaryAndSurviveRevokedDirectory() = with(compose) {
        val vm = home()
        val id = vm.book.id
        val output = vm.workspace.output
        val doc = ChatFile("提纲.md", "初夏")
        assertTrue(output.publish(id, listOf(doc, doc.copy(text = "秋分"))).contains("2 个"))
        val dir = output.folder(id)
        assertEquals("初夏", File(dir, doc.name).readText())
        assertEquals("秋分", File(dir, "提纲 (1).md").readText())
        assertFalse(output.folder("另一本").exists())
        assertEquals(dir.parentFile, output.folder("../../外部").parentFile)
        assertTrue(runCatching { output.select(id, Uri.parse("file:///tmp")) }.isFailure)
        activity.getSharedPreferences("workspace-folders", 0).edit()
            .putString("tree:$id", "content://missing/tree/removed").commit()
        assertTrue(output.publish(id, listOf(doc)).contains("转存"))
        assertEquals("初夏", File(dir, "提纲 (2).md").readText())
        output.select(id, null)
        onNodeWithText("我的").performClick()
        onNodeWithContentDescription("设置").performClick()
        onNodeWithText("工作区设置").performClick()
        onNodeWithText("文件保存位置").performClick()
        waitUntil(6000) { onAllNodesWithText(doc.name).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("选择文件夹").assertIsDisplayed()
        captureScreen("workspace-folder", true)
        Unit
    }

    @Test fun restoreWinsOverDebouncedAutosaveAndStopEvent() = with(compose) {
        val vm = home()
        onNodeWithText("我的").performClick()
        onNodeWithContentDescription("设置").performClick()
        onNodeWithText("数据备份").performScrollTo().performClick()
        captureScreen("library-backup", true)
        val original = Library(books = listOf(Book(title = "风过山房", chapters = listOf(Chapter(title = "初章", body = "春雨")))))
        val restored = LibraryBackup.decode(LibraryBackup.encode(original).inputStream()).forRestore()
        val result = runOnIdle {
            vm.save(vm.library.copy(style = "旧稿"), true)
            vm.edit(vm.book.copy(title = "未写入的旧书"))
            CoroutineScope(Dispatchers.Main.immediate).async { vm.restoreBackup(restored) }.also { vm.save(now = true) }
        }
        // 真实 IO 写完后，恢复协程会回到 Android 的主 Looper，而非 Compose 帧时钟。
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        waitUntil(10000) {
            looper.idle()
            result.isCompleted
        }
        runBlocking { result.await() }
        looper.idleFor(java.time.Duration.ofSeconds(1))
        mainClock.advanceTimeBy(1000)
        runOnIdle { assertEquals(restored, vm.library) }
        val stored = decodeLibrary(File(activity.application.filesDir, "library.json").readText())
        assertEquals("风过山房", stored.book.title)
        assertEquals("春雨", stored.book.chapter.body)
        Unit
    }
}
