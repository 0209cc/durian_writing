package com.liulian.writing

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        val original = java.net.ProxySelector.getDefault()
        // 所有遵循 Android 代理的外部请求都会失败。本机回环必须直连。
        java.net.ProxySelector.setDefault(object: java.net.ProxySelector() {
            override fun select(uri: java.net.URI) = error("No network during deployment")
            override fun connectFailed(uri: java.net.URI, sa: java.net.SocketAddress, ioe: java.io.IOException) = Unit
        })
        suspend fun waitIdle(engine: Harness) = kotlinx.coroutines.withTimeout(300000) {
            while (engine.progress.isNotBlank()) kotlinx.coroutines.delay(100)
        }
        try {
        val harness = Harness(app, this)
        harness.install()
        waitIdle(harness)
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
        assertTrue(harness.logs.containsAll(listOf("ubuntu 24.04", "v$nodeVersion", dshVersion).map { "stdout │ $it" }))
        assertTrue(harness.logs.any { it.startsWith("$ ") && "libtawcroot.so" in it && "--import ./bridge.mjs" in it })
        assertTrue(harness.logs.any { "dsh web: http://127.0.0.1:" in it && "[已脱敏]" in it })
        assertFalse(harness.logs.any { "token=" in it })
        assertTrue(harness.logs.any { "/api/writing/health 200" in it })
        val runtime = LinuxRuntime(java.io.File(app.applicationInfo.nativeLibraryDir), android.os.Build.SUPPORTED_64_BIT_ABIS.first())
        val checkTools = runtime.process(installed, listOf("/usr/bin/bash", "-ec",
            "dpkg --print-architecture; apt --version; npm --version; dsh --version"))
            .redirectErrorStream(true).start()
        try {
            assertTrue(checkTools.waitFor(60, java.util.concurrent.TimeUnit.SECONDS))
            val lines = checkTools.inputStream.bufferedReader().readLines()
            assertEquals(lines.toString(), 0, checkTools.exitValue())
            assertTrue(lines.toString(), lines.any { it == "amd64" || it == "arm64" })
            assertTrue(lines.any { it.startsWith("apt ") })
            assertTrue(lines.containsAll(listOf("11.19.1", dshVersion)))
            android.util.Log.i("NovelEngineCheck", lines.toString())
        } finally { checkTools.destroyForcibly() }
        assertFalse(root.resolve("previous").exists())
        val probe = EngineConsole()
        val missing = probe.start(runtime.process(installed, listOf("/usr/bin/bash", "-c", "cat /no-such-log-probe")))
        probe.drain(missing.errorStream, true)
        assertNotEquals(0, missing.waitFor())
        assertTrue(probe.entries.any { it.tone == LogTone.Error && "stderr │ cat:" in it.text && "/no-such-log-probe" in it.text })
        assertTrue(harness.logs.none { "turn/end" in it })
        assertFalse(installed.resolve("rootfs/opt/cache").exists())
        assertEquals(engineMB(installed.resolve("rootfs/opt/dsh").installedBytes()), harness.installSize)
        android.util.Log.i("NovelEngineCheck", "${harness.version} ${harness.installSize} ${harness.logs.takeLast(10)}")
        harness.stop()
        waitIdle(harness)
        assertFalse(harness.active)
        check(installed.renameTo(root.resolve("previous")))
        check(installed.mkdir()) // 模拟切换目录后、写入验证标记前进程被系统终止
        val restored = Harness(app, this, ::fixtureBundle)
        restored.restore()
        waitIdle(restored)
        assertTrue(restored.logs.toString(), restored.problem.isEmpty() && restored.active)
        assertEquals(harness.version, restored.version)
        assertEquals(harness.installSize, restored.installSize)
        run {
            val other = Chapter(title = "第二章", body = "后文原稿")
            var book = Book(chapters = listOf(Chapter(title = "第一章"), other))
            val desk = AgentDesk(book, { book }, {}, {}, { next, _ -> book = next }) { error("unexpected delegate") }
            val input = JSONObject(book.agentInput(Route(model = "test"), "", "给第二章添加一个章节名"))
                .put("remote", org.json.JSONArray(agentDefinitionsFor(DraftAccess.Ask)))
            val requested = CompletableDeferred<Unit>()
            val cancelled = launch {
                restored.turn(input.toString(), {}, mcp = { error("unexpected tool") }) {
                    requested.complete(Unit)
                    awaitCancellation()
                }
            }
            withTimeout(30000) { requested.await(); cancelled.cancelAndJoin() }
            assertTrue(restored.active)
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
        val invalid = runCatching {
            restored.turn("""{"prompt":"后文原稿"}""", {}, mcp = { error("unexpected tool") }) { error("unexpected request") }
        }
        assertTrue(invalid.isFailure)
        withTimeout(5000) {
            while (restored.logs.none { "stderr │     at run (" in it && "agent.mjs:" in it }) kotlinx.coroutines.delay(50)
        }
        assertTrue(restored.logs.any { "stderr │ DSH turn failed: Error: Invalid input" in it })
        val work = installed.resolve("rootfs/root")
        assertFalse(restored.logs.any { "token=" in it || "夜渡" in it || "后文原稿" in it })
        restored.start() // 运行中重启，旧进程必须退出再创建下一个服务。
        waitIdle(restored)
        assertTrue(restored.problem, restored.active)
        assertEquals(2, restored.logs.count { "/api/writing/health 200" in it })
        val market = restored.plugins
        val plugin = WritingPlugin("writing-test", "1.0.0", "写作测试", "")
        market.install(plugin)
        waitIdle(restored)
        assertTrue(market.error + restored.logs.takeLast(28), market.installed.singleOrNull()?.enabled == true)
        suspend fun checkPlugin(enabled: Boolean) {
            val input = JSONObject(Book().agentInput(Route(model = "test"), "", "测试插件"))
            restored.turn(input.toString(), {}, mcp = { error("unexpected tool") }) { request ->
                assertEquals(enabled, "market_test" in request)
                """{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}"""
            }
        }
        checkPlugin(true)
        market.install(plugin.copy(version = "2.0.0")) // 此版本故意缺失入口，必须回退。
        waitIdle(restored)
        assertTrue(market.error.isNotBlank())
        assertEquals("1.0.0", market.installed.single().version)
        checkPlugin(true)
        market.enable(plugin.name, false)
        waitIdle(restored)
        checkPlugin(false)
        market.enable(plugin.name, true)
        waitIdle(restored)
        checkPlugin(true)
        market.remove(plugin.name)
        waitIdle(restored)
        assertTrue(market.installed.isEmpty())
        checkPlugin(false)
        restored.stop()
        waitIdle(restored)
        assertFalse(restored.active)
        assertFalse(work.listFiles()!!.any { it.name.startsWith("turn-") })
        val prefs = Extensions(skills = listOf(SkillDoc("观察", "检查", "找出叙事视角", true)))
        Vault(app, extensions = true).store(prefs.encode())
        assertEquals(prefs, readExtensions(app))
        android.util.Log.i("NovelEngineCheck", harness.logs.joinToString(" | "))
        } finally { java.net.ProxySelector.setDefault(original) }
        Unit
    }
}

// Only replace the network download: install this tarball with the real in-guest npm and Cordis loader.
private fun fixtureBundle(plugin: WritingPlugin, target: java.io.File): String {
    java.util.zip.GZIPOutputStream(target.outputStream()).use { out ->
        fun entry(name: String, body: String) {
            val data = body.toByteArray()
            val header = ByteArray(512)
            fun field(at: Int, value: String) { value.toByteArray().copyInto(header, at) }
            field(0, "package/$name")
            field(100, "0000644")
            field(124, data.size.toString(8).padStart(11, '0'))
            field(148, "        0")
            field(257, "ustar")
            field(148, header.sumOf { it.toInt() }.toString(8).padStart(6, '0') + "\u0000 ")
            out.write(header); out.write(data); out.write(ByteArray((512 - data.size % 512) % 512))
        }
        entry("package.json", """{"name":"writing-test","version":"${plugin.version}","main":"./index.mjs","dsh":{"bundle":{"patch":"./cordis.patch.yml"}}}""")
        entry("cordis.patch.yml", "- insert:\n    - id: writing-test\n      name: writing-test\n")
        if (plugin.version == "1.0.0") entry("index.mjs", """
            export const inject = ['tools']
            export function apply(ctx) {
              ctx.tools.register({name:'market_test',description:'Test',parameters:{type:'object',properties:{}},
                output:{schema:{type:'object'},render:()=>[]},async execute(){return {}}})
            }
        """.trimIndent())
        out.write(ByteArray(1024))
    }
    return ""
}
