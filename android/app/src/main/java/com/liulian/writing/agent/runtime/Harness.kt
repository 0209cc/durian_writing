package com.liulian.writing

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import org.json.JSONObject

private const val release = "0.3.0-rc.3"
private const val archiveHash = "79be87e47b71f10ba5d05a6d67471de0183dc54432703b25c52417bca53d2993"
private const val build = "$release-n24-4-$archiveHash"
private const val legacyBuild = "$release-n24-3-$archiveHash"

internal enum class RuntimeMode(val title: String) {
    Node("Node.js 24"),
    Interpreter("Node.js · 无 JIT"),
    Embedded("QuickJS · 内嵌"),
}

internal suspend fun selectRuntime(
    node: Boolean,
    test: suspend (RuntimeMode) -> Unit,
    failed: (RuntimeMode, Exception) -> Unit,
): RuntimeMode {
    val modes = if (node) RuntimeMode.entries else listOf(RuntimeMode.Embedded)
    for (mode in modes) {
        try {
            withTimeout(45000) { test(mode) }
            return mode
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            failed(mode, e)
            if (mode == RuntimeMode.Embedded) throw e
        }
    }
    error("No runtime")
}

internal fun sessionLine(raw: String): String {
    val event = JSONObject(raw)
    val kind = event.getString("type").takeIf { it.matches(Regex("[a-z/-]{1,60}")) } ?: return ""
    val detail = event.optString("detail").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }.orEmpty()
    return "#${event.getInt("seq")} $kind $detail".trimEnd()
}

private const val loopDir = "node_modules/@deepseek-ai/dsh-agent-loop/lib"
private const val checkText = "小舟靠岸"

/** 直接启动内置引擎而不调用命令行或开启本地服务或临时下载 */
internal class Harness(private val app: Application, private val scope: CoroutineScope) {
    private val prefs = app.getSharedPreferences("harness", 0)
    private val native = File(app.applicationInfo.nativeLibraryDir ?: "", "libnovel_loader.so")
    private val root = File(app.noBackupFilesDir, "harness")
    private val installed = File(root, "current")
    private val previous = File(root, "previous")
    private val staging = File(root, "staging")
    val supported = native.canExecute()
    var show by mutableStateOf(!prefs.getBoolean("seen", false))
    val version = release
    val fingerprint = archiveHash.take(8)
    var autoStart by mutableStateOf(prefs.getBoolean("enabled", false))
        private set

    var fallback by mutableStateOf(prefs.getBoolean("fallback", true))
        private set

    var logs by mutableStateOf(emptyList<String>())
        private set

    var sessionLogs by mutableStateOf(emptyList<String>())
        private set

    var mode by mutableStateOf(RuntimeMode.Embedded)
        private set

    var approval by mutableStateOf<McpApproval?>(null)
        private set

    suspend fun confirm(request: McpApproval): Boolean =
        withContext(Dispatchers.Main) {
            check(approval == null)
            approval = request
            try {
                request.answer.await()
            } finally {
                approval = null
            }
        }

    @Synchronized
    private fun log(event: String) {
        logs = (logs + "${java.time.LocalTime.now().withNano(0)}  $event").takeLast(100)
    }

    @Synchronized
    private fun session(raw: String) {
        val line = sessionLine(raw)
        if (line.isNotEmpty())
            sessionLogs = (sessionLogs + "${java.time.LocalTime.now().withNano(0)}  $line").takeLast(180)
    }

    fun setStartup(value: Boolean) {
        autoStart = value
        prefs.edit().putBoolean("enabled", value).apply()
        log(if (value) "下次启动使用 Harness" else "下次启动使用轻量模式")
    }

    fun setRecovery(value: Boolean) {
        fallback = value
        prefs.edit().putBoolean("fallback", value).apply()
        log(if (value) "已允许启动失败时切换" else "已关闭自动切换")
    }

    fun verify(start: Boolean) {
        if (!available || progress.isNotEmpty()) return
        progress = "自检 · 读取测试章节"
        log(if (start) "启动检查 · Node.js 24" else "离线诊断 · 测试章节")
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(intact(installed))
                    selfTest(installed, mode)
                }
                problem = ""
                log("自检通过 · 两轮模拟对话与章节工具")
                if (start) enable(true)
            } catch (_: TimeoutCancellationException) {
                failCheck("启动超时，请检查环境。")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failCheck("自检失败，请重新安装环境。")
            } finally {
                progress = ""
            }
        }
    }

    private fun failCheck(reason: String) {
        problem = reason
        log(reason)
        if (fallback && active) enable(false)
    }

    var active by mutableStateOf(false)
        private set

    var available by mutableStateOf(false)
        private set

    var progress by mutableStateOf("")
        private set

    var problem by mutableStateOf("")
        private set

    val status
        get() =
            when {
                progress.isNotEmpty() -> progress
                active -> "${mode.title} · Harness $release"
                problem.isNotEmpty() -> "轻量模式 · 环境待修复"
                available -> "轻量模式 · 本地环境已安装"
                else -> "轻量模式 · QuickJS"
            }

    private fun intact(dir: File, candidate: RuntimeMode = mode): Boolean {
        if (File(dir, "installed").readText() != build) return false
        return if (candidate == RuntimeMode.Embedded) File(dir, "agent.js").isFile
        else
            listOf(
                    "bridge.mjs",
                    "book.mjs",
                    "openai.mjs",
                    "agent.mjs",
                    "$loopDir/novel.mjs",
                    "node_modules/@deepseek-ai/dsh/package.json",
                )
                .all { File(dir, it).isFile }
    }

    private fun copyBridge(dir: File) {
        for (name in listOf("agent.mjs", "bridge.mjs", "openai.mjs", "book.mjs")) {
            app.assets.open("bridge/$name").use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
        }
    }

    fun restore() {
        if (!installed.exists() && previous.exists()) previous.renameTo(installed)
        available =
            runCatching {
                    val marker = File(installed, "installed")
                    if (marker.isFile && marker.readText() == legacyBuild && supported) {
                        copyBridge(installed)
                        File(installed, "mode").writeText(RuntimeMode.Node.name)
                        marker.writeText(build)
                    }
                    mode = RuntimeMode.valueOf(File(installed, "mode").readText())
                    (supported || mode == RuntimeMode.Embedded) && intact(installed)
                }
                .getOrDefault(false)
        active = available && autoStart
        log(if (available) "环境完整 · Harness $release" else "本机环境未就绪")
        log(if (active) "已启用 · 按请求启动进程" else "轻量模式 · QuickJS")
        if (!available && prefs.getBoolean("enabled", false)) {
            problem = "本地环境已更新或不完整，请重新安装。"
            show = true
        }
    }

    fun close() {
        prefs.edit().putBoolean("seen", true).apply()
        show = false
    }

    fun enable(value: Boolean) {
        active = value && available
        prefs.edit().putBoolean("seen", true).apply()
        log(if (active) "Harness 已就绪 · 按需运行" else "已切换到 QuickJS")
    }

    private fun unpack() {
        check(staging.canonicalFile.parentFile == root.canonicalFile && staging.name == "staging")
        if (staging.exists()) check(staging.deleteRecursively())
        check(staging.mkdirs())
        val prefix = staging.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(app.assets.open("harness.zip"), digest).use {
            while (it.read(buffer) >= 0) scope.ensureActive()
        }
        check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == archiveHash)
        var count = 0
        var expanded = 0L
        ZipInputStream(app.assets.open("harness.zip").buffered()).use { zip ->
            while (true) {
                scope.ensureActive()
                val entry = zip.nextEntry ?: break
                val file = File(staging, entry.name)
                check(!entry.isDirectory && file.canonicalPath.startsWith(prefix) && !file.exists())
                file.parentFile!!.mkdirs()
                file.outputStream().use { output ->
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        expanded += n
                        check(expanded <= 96L * 1024 * 1024)
                        output.write(buffer, 0, n)
                    }
                }
                if (++count % 300 == 0) progress = "正在安装 · $count 个文件"
            }
        }
        copyBridge(staging)
        // 入口只提供插件所以要把原有的执行循环单独开放给应用使用
        val lib = File(staging, loopDir)
        File(lib, "index.js")
            .copyTo(File(lib, "novel.mjs"), overwrite = true)
            .appendText("\nexport { ReactLoopAgent, inboxProjectionDefinition }\n")
    }

    fun install() {
        if (progress.isNotEmpty()) return
        progress = "准备离线安装…"
        problem = ""
        log("开始校验离线安装包")
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    log(
                        "Android ${android.os.Build.VERSION.SDK_INT} · ${android.os.Build.SUPPORTED_ABIS.firstOrNull()} · ${android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)} B"
                    )
                    if (supported) unpack() else check(staging.mkdirs() || staging.isDirectory)
                    val chosen =
                        selectRuntime(
                            supported,
                            { candidate ->
                                progress = "自检 · ${candidate.title}"
                                log(progress)
                                if (candidate == RuntimeMode.Embedded) {
                                    check(
                                        staging.canonicalFile.parentFile == root.canonicalFile &&
                                            staging.name == "staging"
                                    )
                                    check(staging.deleteRecursively() && staging.mkdirs())
                                    app.assets.open("agent.js").use { src ->
                                        File(staging, "agent.js").outputStream().use { src.copyTo(it) }
                                    }
                                }
                                selfTest(staging, candidate)
                            },
                        ) { candidate, e ->
                            log("${candidate.title} · ${e.javaClass.simpleName}")
                        }
                    File(staging, "mode").writeText(chosen.name)
                    File(staging, "installed").writeText(build)
                    check(intact(staging, chosen))
                    check(previous.canonicalFile.parentFile == root.canonicalFile && previous.name == "previous")
                    if (previous.exists()) check(previous.deleteRecursively())
                    if (installed.exists()) check(installed.renameTo(previous))
                    if (!staging.renameTo(installed)) {
                        previous.renameTo(installed)
                        error("swap")
                    }
                    mode = chosen
                    if (previous.exists()) previous.deleteRecursively()
                }
                available = true
                log("安装完成 · ${mode.title} · 章节工具自检通过")
                setStartup(true)
                enable(true)
            } catch (_: TimeoutCancellationException) {
                problem = "启动超时，可重试或使用轻量模式。"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = if (progress.startsWith("自检")) "两种运行时均未通过自检，请查看安装诊断。" else "安装失败，请检查可用空间后重试。"
            } finally {
                if (problem.isNotEmpty()) log(problem)
                progress = ""
            }
        }
    }

    private suspend fun selfTest(dir: File, candidate: RuntimeMode) {
        var round = 0
        val cards = listOf(WritingCard(CardKind.Prompt, "自检", "读取测试章节"), WritingCard(CardKind.Character, "舟子", "独自渡河"))
        val prompt = Chat().requestText(cards)
        val input =
            Book(chapters = listOf(Chapter(title = "自检", body = checkText)))
                .agentInput(Route(model = "self-check"), "", prompt)
        val responder: suspend (String) -> String = { body ->
            val messages = JSONObject(body).getJSONArray("messages")
            val last = messages.getJSONObject(messages.length() - 1)
            when (++round) {
                1 -> {
                    check(last.getString("role") == "user" && last.getString("content") == prompt)
                    """{"choices":[{"message":{"tool_calls":[{"id":"r1","type":"function","function":{"name":"read_chapter","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"""
                }
                2 -> {
                    check(last.getString("role") == "tool" && last.getString("tool_call_id") == "r1")
                    check(last.getString("content").contains(checkText))
                    """{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}"""
                }
                else -> error("unexpected model request")
            }
        }
        val answer =
            if (candidate == RuntimeMode.Embedded)
                runDsh(File(dir, "agent.js").readText(), input, {}, event = ::session, send = responder)
            else withTimeout(45000) { launchNode(dir, candidate, input, {}, send = responder) }
        check(answer == "OK" && round == 2)
    }

    suspend fun turn(
        input: String,
        trace: (String) -> Unit,
        publish: (ChatFile) -> Unit = {},
        mcp: suspend (String) -> String,
        send: suspend (String) -> String,
    ): String =
        withContext(Dispatchers.IO) {
            if (active && mode == RuntimeMode.Embedded) {
                return@withContext runDsh(
                    File(installed, "agent.js").readText(),
                    input,
                    trace,
                    publish,
                    ::session,
                    mcp,
                    send,
                )
            }
            if (active) {
                var requested = false
                try {
                    log("写作请求 · 正在启动本机进程")
                    return@withContext launchNode(installed, mode, input, trace, publish, mcp) {
                            requested = true
                            send(it)
                        }
                        .also { log("本轮完成 · 进程已退出") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    // 可能收费的请求不能自动重发
                    if (requested) throw e
                    problem = "本地进程未启动，请修复环境。"
                    log(problem)
                    if (!fallback) throw IllegalStateException(problem)
                    enable(false)
                    trace("本地启动失败，已切换为轻量模式")
                }
            }
            runDsh(
                app.assets.open("agent.js").bufferedReader().use { it.readText() },
                input,
                trace,
                publish,
                ::session,
                mcp,
                send,
            )
        }

    private suspend fun launchNode(
        dir: File,
        candidate: RuntimeMode,
        input: String,
        trace: (String) -> Unit,
        publish: (ChatFile) -> Unit = {},
        mcp: suspend (String) -> String = { error("offline") },
        send: suspend (String) -> String,
    ): String = coroutineScope {
        val path = native.parent
        val libs =
            listOf("c", "m", "dl", "pthread", "rt", "resolv", "gcc", "stdcpp").joinToString(":") {
                "$path/libnovel_$it.so"
            }
        val flags =
            if (candidate == RuntimeMode.Interpreter) listOf("--jitless", "--v8-pool-size=1", "--no-node-snapshot")
            else emptyList()
        val builder =
            ProcessBuilder(
                    listOf(native.path, "--preload", libs, "$path/libnovel_node.so", "--no-warnings") +
                        flags +
                        "bridge.mjs"
                )
                .directory(dir)
        builder.environment().apply {
            clear()
            put("HOME", root.path)
            put("TMPDIR", app.cacheDir.path)
            put("UV_USE_IO_URING", "0")
        }
        val process =
            try {
                builder.start()
            } catch (e: java.io.IOException) {
                val errno = Regex("error=[0-9]+").find(e.message.orEmpty())?.value.orEmpty()
                log("Node exec · ${e.javaClass.simpleName} $errno")
                throw e
            }
        val killer =
            launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    process.destroyForcibly()
                }
            }
        val drain =
            launch(Dispatchers.IO) {
                runCatching {
                    process.errorStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            ensureActive()
                            // 错误详情只保留运行错误标识和安装包内共享库的路径
                            val code =
                                Regex(
                                        "ERR_[A-Z0-9_]+|EACCES|EPERM|ENOMEM|ENOSPC|lib[\\w+.-]+[.]so(?:[.][0-9]+)?|SIG[A-Z]+|ReferenceError|TypeError|SyntaxError|RangeError|Assertion|FATAL ERROR"
                                    )
                                    .findAll(line.take(1024))
                                    .take(4)
                                    .joinToString(" ") { it.value }
                            if (code.isNotBlank()) log("stderr · $code")
                        }
                    }
                }
            }
        try {
            val reader = process.inputStream.bufferedReader()
            val writer = process.outputStream.bufferedWriter()
            fun write(line: String) {
                writer.write(line)
                writer.newLine()
                writer.flush()
            }
            fun read(): JSONObject {
                val line =
                    reader.readLine()
                        ?: run {
                            if (process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS))
                                log("Node exit=${process.exitValue()}")
                            error("DSH ended")
                        }
                return JSONObject(line)
            }
            val timer =
                launch(Dispatchers.IO) {
                    delay(25000)
                    log("Node ready timeout")
                    process.destroyForcibly()
                }
            val hello =
                try {
                    read()
                } finally {
                    timer.cancel()
                }
            check(hello.getString("type") == "ready" && hello.getString("value") == release)
            write(input)
            while (true) {
                ensureActive()
                val row = read()
                val value = row.getString("value")
                when (row.getString("type")) {
                    "event" -> session(value)
                    "mcp" -> write(mcp(value))
                    "trace" -> trace(value)
                    "file" -> publish(JSONObject(value).asChatFile())
                    "request" -> write(JSONObject(send(value)).toString())
                    "answer" -> {
                        check(value.isNotBlank())
                        return@coroutineScope value
                    }
                    else -> error("DSH failed")
                }
            }
            @Suppress("UNREACHABLE_CODE") error("DSH ended")
        } finally {
            killer.cancel()
            process.destroyForcibly()
            withTimeoutOrNull(500) { drain.join() }
            drain.cancel()
            runCatching {
                process.outputStream.close()
                process.inputStream.close()
            }
        }
    }
}

@Composable
internal fun HarnessDialog(vm: Notebook) {
    val h = vm.harness
    if (!h.show) return
    val installing = h.progress.isNotEmpty()
    InkAlert(
        onDismissRequest = { if (!installing) h.close() },
        icon = { Icon(InkIcon.Sparkles, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("DeepSeek Harness") },
        text = {
            Column(verticalArrangement = PaperSpace.fields) {
                Text(
                    when {
                        installing -> h.progress
                        !h.supported && !h.available -> "此设备可安装内嵌 DSH，使用 QuickJS 运行。"
                        h.active -> "环境已就绪 · 本机运行\n${h.status}"
                        h.available -> "本地环境已安装，当前使用轻量模式。"
                        else -> "离线安装并自检。系统不支持独立进程时改用内嵌版。"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                if (installing) InkProgress(Modifier.fillMaxWidth())
                if (h.problem.isNotBlank()) Text(h.problem, color = MaterialTheme.colorScheme.error)
                Text("AI 需联网并自备密钥。发送时按需提供书稿。")
                Text("可在「我的 → 本机引擎」切换。", style = MaterialTheme.typography.bodySmall)
                if (h.available && !installing) LineButton(h::install, enabled = !vm.busy) { Text("重新安装并自检") }
            }
        },
        confirmButton = {
            if (!installing)
                InkButton(
                    {
                        when {
                            h.active -> h.close()
                            h.available -> {
                                h.setStartup(true)
                                h.enable(true)
                                h.close()
                            }
                            else -> h.install()
                        }
                    },
                    enabled = !vm.busy,
                ) {
                    Text(
                        when {
                            h.active -> "完成"
                            h.available -> "启用环境"
                            else -> "安装环境"
                        }
                    )
                }
        },
        dismissButton = {
            if (!installing)
                TextButton(
                    {
                        h.setStartup(false)
                        h.enable(false)
                        h.close()
                    },
                    enabled = !vm.busy,
                ) {
                    Text("使用轻量模式")
                }
        },
    )
}
