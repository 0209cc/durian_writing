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
        val port = InstrumentationRegistry.getArguments().getString("proxyPort")?.toInt()
        val original = java.net.ProxySelector.getDefault()
        if (port != null) java.net.ProxySelector.setDefault(object: java.net.ProxySelector() {
            override fun select(uri: java.net.URI) = listOf(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", port)))
            override fun connectFailed(uri: java.net.URI, sa: java.net.SocketAddress, ioe: java.io.IOException) = Unit
        })
        try {
        val harness = Harness(app, this)
        harness.install()
        kotlinx.coroutines.withTimeout(1300000) {
            while (harness.progress.isNotBlank()) kotlinx.coroutines.delay(100)
        }
        assertTrue(harness.problem + harness.logs.takeLast(16), harness.available && harness.active)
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
        assertTrue(harness.logs.any { "added " in it && "packages" in it })
        assertTrue(harness.logs.any { it == harness.version })
        assertTrue(harness.logs.none { "turn/end" in it })
        assertFalse(installed.resolve("rootfs/opt/cache").exists())
        assertEquals(engineMB(installed.resolve("rootfs/$linuxPackage").installedBytes()), harness.installSize)
        android.util.Log.i("NovelEngineCheck", "${harness.version} ${harness.installSize} ${harness.logs.takeLast(10)}")
        val restored = Harness(app, this)
        restored.restore()
        kotlinx.coroutines.withTimeout(60000) {
            while (restored.progress.isNotBlank()) kotlinx.coroutines.delay(100)
        }
        assertTrue(restored.logs.toString(), restored.problem.isEmpty() && restored.active)
        assertEquals(harness.version, restored.version)
        assertEquals(harness.installSize, restored.installSize)
        run {
            val other = Chapter(title = "第二章", body = "后文原稿")
            var book = Book(chapters = listOf(Chapter(title = "第一章"), other))
            val desk = AgentDesk(book, { book }, {}, {}, { next, _ -> book = next }) { error("unexpected delegate") }
            val input = JSONObject(book.agentInput(Route(model = "test"), "", "给第二章添加一个章节名"))
                .put("remote", org.json.JSONArray(agentDefinitionsFor(DraftAccess.Ask)))
            var round = 0
            var approvals = 0
            fun call(name: String, args: String): String {
                val function = JSONObject().put("name", name).put("arguments", args)
                return """{"choices":[{"message":{"tool_calls":[{"id":"call$round","type":"function","function":$function}]},"finish_reason":"tool_calls"}]}"""
            }
            restored.turn(input.toString(), {}, mcp = { raw ->
                val tool = JSONObject(raw)
                desk.invoke(tool.getString("name"), tool.getJSONObject("args")) { approvals++; true }
            }) { request ->
                assertFalse(other.body in request)
                when (++round) {
                    1 -> {
                        assertTrue("mcp_write_profile" in request && "mcp_write_catalog" in request)
                        call("mcp_read_book", """{"target":"目录"}""")
                    }
                    2 -> {
                        assertTrue(other.id in request)
                        call("mcp_write_catalog", """{"mode":"改名","chapter":2,"id":"${other.id}","title":"第二章 夜渡"}""")
                    }
                    3 -> call("mcp_write_profile", """{"title":"渡江","blurb":"过江寻人。","cover":"月下归雁"}""")
                    4 -> """{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}"""
                    else -> error("too many calls")
                }
            }
            assertEquals(2, approvals)
            assertEquals("第二章 夜渡", book.chapters[1].title)
            assertEquals("渡江", book.title)
            assertEquals("过江寻人。", book.blurb)
            assertEquals("月下归雁", book.coverLabel())
            assertTrue(restored.active)
        }
        assertTrue(restored.logs.any { "turn/end completed" in it })
        val work = installed.resolve("rootfs/root")
        assertFalse(work.listFiles()!!.any { it.name.startsWith("turn-") })
        val prefs = Extensions(skills = listOf(SkillDoc("观察", "检查", "找出叙事视角", true)))
        Vault(app, extensions = true).store(prefs.encode())
        assertEquals(prefs, readExtensions(app))
        android.util.Log.i("NovelEngineCheck", harness.logs.joinToString(" | "))
        } finally { java.net.ProxySelector.setDefault(original) }
        Unit
    }
}
