package com.liulian.writing

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 不用密钥就能在设备上测试安装包里的脚本和本地引擎以及系统的数据解析功能 */
class DeviceAgentTest {
    /** 只在独立测试版里安装以免改动作者的引擎和私有数据 */
    @Test
    fun isolatedInstallationAndRestart() = runBlocking {
        val app =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application
        org.junit.Assume.assumeTrue(app.packageName.endsWith(".testengine"))
        val root = app.noBackupFilesDir.resolve("harness")
        val staging = root.resolve("staging")
        val harness = Harness(app, this)
        harness.install()
        kotlinx.coroutines.withTimeout(510000) {
            while (harness.progress.isNotBlank()) kotlinx.coroutines.delay(100)
        }
        println(harness.logs.joinToString("\n"))
        assertTrue(harness.logs.toString(), harness.available && harness.active)
        assertFalse(staging.exists())
        val installed = root.resolve("current")
        assertTrue(installed.isDirectDirectoryIn(root))
        assertFalse(installed.resolve(".install").exists())
        assertFalse(installed.resolve("package-lock.json").exists())
        val link = root.resolve("test-link")
        java.nio.file.Files.createSymbolicLink(link.toPath(), installed.toPath())
        try {
            assertFalse(link.isDirectDirectoryIn(root))
        } finally {
            java.nio.file.Files.delete(link.toPath())
        }
        assertTrue(harness.logs.toString(), harness.logs.any { "turn/end completed" in it })
        if (harness.supported) {
            assertFalse(harness.logs.any { "npm-cli.js" in it })
            assertTrue(harness.logs.any { "runtime/base.zip" in it })
            assertEquals(1, harness.logs.count { "runtime/engine-" in it })
            assertTrue(harness.logs.contains("DSH CLI · ${harness.version}"))
            assertNotEquals(harness.logs.toString(), RuntimeMode.Embedded, harness.mode)
            assertTrue(harness.logs.toString(), harness.logs.any { "stdout │ dsh: writing ready" in it })
            assertTrue(harness.logs.any { "stderr │ dsh " in it })
            assertTrue(harness.logs.contains("[exit 0]"))
            assertFalse(harness.logs.any { "小舟靠岸" in it || "DSH/1" in it })
        }
        val restored = Harness(app, this)
        restored.restore()
        assertTrue(restored.active)
        assertEquals(harness.mode, restored.mode)
        restored.verify(true)
        kotlinx.coroutines.withTimeout(60000) {
            while (restored.progress.isNotBlank()) kotlinx.coroutines.delay(100)
        }
        assertTrue(restored.logs.toString(), restored.problem.isEmpty() && restored.active)
        assertTrue(restored.logs.any { "tool/call read_chapter" in it })
        assertFalse(installed.listFiles()!!.any { it.name.startsWith("turn-") })
        val prefs = Extensions(skills = listOf(SkillDoc("观察", "检查", "找出叙事视角", true)))
        Vault(app, extensions = true).store(prefs.encode())
        assertEquals(prefs, readExtensions(app))
        android.util.Log.i("NovelEngineCheck", harness.logs.joinToString(" | "))
        Unit
    }

    @Test
    fun readChapterAndContinue() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val source = app.assets.open("agent.js").bufferedReader().use { it.readText() }
        val sample = Book(title = "雨夜", chapters = listOf(Chapter(title = "序", body = "桥头的灯亮了。")))
        val steps = mutableListOf<String>()
        var calls = 0
        val reply =
            runDsh(source, sample.agentInput(Route(model = "test"), "", "续写"), { steps.add(it) }) { body ->
                val request = JSONObject(body)
                assertEquals(8, request.getJSONArray("tools").length())
                if (++calls == 1) {
                    """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[{"type":"function","id":"r1","function":{"name":"read_chapter","arguments":"{}"}}]}}]}"""
                } else {
                    val history = request.getJSONArray("messages")
                    val last = history.getJSONObject(history.length() - 1)
                    assertEquals("tool", last.getString("role"))
                    assertTrue(last.getString("content").contains("桥头的灯亮了。"))
                    """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"有人撑伞走了过来。"}}]}"""
                }
            }
        assertEquals(listOf("查阅第 1 章"), steps)
        assertEquals(2, calls)
        assertEquals("有人撑伞走了过来。", reply)
        assertEquals("桥头的灯亮了。", sample.chapter.body)
    }
}
