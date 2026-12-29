package com.liulian.writing

import android.app.Application
import android.os.SystemClock.elapsedRealtime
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
internal data class RuntimeLayer(val asset: String, val hash: String, val bytes: Long, val expanded: Long)

internal fun runtimeLayers(manifest: JSONObject, abi: String): List<RuntimeLayer> {
    require(abi == "arm64-v8a" || abi == "x86_64")
    require(manifest.getInt("schema") == 2 && manifest.getString("dshVersion") == release)
    require(manifest.getString("nodeVersion") == "24.22.3")
    return listOf("base", "engine-$abi").map { name ->
        val layer = manifest.getJSONObject("layers").getJSONObject(name)
        require(layer.getString("asset") == "$name.zip")
        RuntimeLayer("runtime/$name.zip", layer.getString("sha256"), layer.getLong("bytes"),
            layer.getLong("uncompressedBytes")).also { require(it.bytes > 0 && it.expanded > 0) }
    }
}
private const val cli = "node_modules/@deepseek-ai/dsh/lib/bin.js"
private val profileFiles = listOf("agent.mjs", "bridge.mjs", "openai.mjs", "book.mjs", "cordis.patch.yml", "package.json")
private val turnDirectory = Regex("turn-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

internal enum class RuntimeMode(val title: String) {
    Node("DSH CLI · Node 24"),
    Interpreter("DSH CLI · 无 JIT"),
    Embedded("QuickJS · 内嵌"),
}

internal suspend fun selectRuntime(
    node: Boolean,
    test: suspend (RuntimeMode) -> Unit,
    failed: (RuntimeMode, Exception) -> Unit,
): RuntimeMode {
    // 安装 CLI 失败不能用 QuickJS 覆盖旧环境并报告成功。
    val modes = if (node) listOf(RuntimeMode.Node, RuntimeMode.Interpreter) else listOf(RuntimeMode.Embedded)
    for (mode in modes) {
        try {
            withTimeout(45000) { test(mode) }
            return mode
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            failed(mode, e)
            if (mode == modes.last()) throw e
        }
    }
    error("No runtime")
}

private const val checkText = "小舟靠岸"

internal class InstallExit(val code: Int) : IllegalStateException("Node exit $code")

internal fun installProblem(stage: String, cause: Exception): String = when {
    cause is InstallExit && cause.code == 159 ->
        "系统限制了本机引擎运行（SIGSYS 159）。请先使用轻量模式，并反馈引擎日志。"
    stage.startsWith("自检") -> "运行时未通过自检，请查看日志。"
    stage.startsWith("验证") -> "内置引擎包校验失败，请重新获取安装包。"
    stage.startsWith("校验") -> "官方 DSH 版本核验失败，未切换环境。"
    stage.startsWith("空间") -> "可用空间不足，请清理空间后再安装。"
    stage.startsWith("写入") -> "写作配置写入失败，请检查存储空间。"
    else -> "安装失败，请检查可用空间后重试。"
}

// Android 的应用数据目录可带有路径别名。只规范化父路径，仍拒绝目录本身被重定向。
internal fun File.isDirectDirectoryIn(parent: File): Boolean =
    parentFile == parent && name !in setOf(".", "..") && isDirectory &&
        !java.nio.file.Files.isSymbolicLink(toPath()) && canonicalFile == File(parent.canonicalFile, name)

internal fun engineMB(bytes: Long) = java.lang.String.format(java.util.Locale.ROOT, "%.2f MB", bytes / 1_000_000.0)

internal fun engineProgress(written: Long, total: Long) =
    "正在安装 · ${engineMB(written).removeSuffix(" MB")} / ${engineMB(total)}"

/** 用官方 CLI 加载写作配置，不启动 Web 服务。QuickJS 仅作轻量运行时。 */
internal class Harness(private val app: Application, private val scope: CoroutineScope) {
    // 安装包里的脚本在进程内不会变化，只读一次。每轮仍用新的 QuickJS 环境，不复用书稿和对话。
    private val bundledAgent by lazy { app.assets.open("agent.js").bufferedReader().use { it.readText() } }
    private val prefs = app.getSharedPreferences("harness", 0)
    private val native = File(app.applicationInfo.nativeLibraryDir ?: "", "libnovel_loader.so")
    private val root = File(app.noBackupFilesDir, "harness")
    private val installed = File(root, "current")
    private val previous = File(root, "previous")
    private val staging = File(root, "staging")
    private val abi = android.os.Build.SUPPORTED_64_BIT_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
    val supported = native.canExecute() && abi != null
    private val build = "$release-$abi-${BuildConfig.RUNTIME_ID}"
    private val layers by lazy {
        val manifest = app.assets.open("runtime/manifest.json").bufferedReader().use { JSONObject(it.readText()) }
        runtimeLayers(manifest, checkNotNull(abi))
    }
    private val installBytes by lazy { if (supported) layers.sumOf { it.expanded } + BuildConfig.BRIDGE_BYTES else BuildConfig.EMBEDDED_BYTES }
    val installSize get() = engineMB(installBytes)
    var installFraction by mutableStateOf<Float?>(null)
        private set

    private fun reportInstall(written: Long, total: Long) {
        progress = engineProgress(written, total)
        installFraction = (written.toFloat() / total).coerceIn(0f, 1f)
    }
    var show by mutableStateOf(!prefs.getBoolean("seen", false))
    val version = release
    val fingerprint = BuildConfig.RUNTIME_ID.take(8)
    var autoStart by mutableStateOf(prefs.getBoolean("enabled", false))
        private set

    var fallback by mutableStateOf(prefs.getBoolean("fallback", true))
        private set

    private val console = EngineConsole()
    val logs get() = console.rows
    private fun terminal(line: String) = console.append(line)
    private fun log(event: String) = console.appendApp(event)

    fun modelListing(route: Route, count: Int?) {
        log(modelListingLine(route.modelsUrl(), count))
    }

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

    private fun quickJsEvent(raw: String) = terminal(quickJsEventLine(raw))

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
        log(if (start) "启动检查 · ${mode.title}" else "离线诊断 · 测试章节")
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
        else (profileFiles + cli + "node_modules/@deepseek-ai/dsh/package.json").all { File(dir, it).isFile }
    }

    private fun copyBridge(dir: File): Long {
        var bytes = 0L
        for (name in profileFiles) {
            bytes += app.assets.open("bridge/$name").use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
        }
        return bytes
    }

    fun restore() {
        val start = elapsedRealtime()
        log("Android ${android.os.Build.VERSION.SDK_INT} · ${android.os.Build.SUPPORTED_ABIS.firstOrNull()} · Harness $release")
        runCatching {
            val power = app.getSystemService(android.os.PowerManager::class.java)
            val network = app.getSystemService(android.net.ConnectivityManager::class.java)
            val notifications = app.getSystemService(android.app.NotificationManager::class.java)
            val battery = if (power.isIgnoringBatteryOptimizations(app.packageName)) "off" else "on"
            val saver = when (network.restrictBackgroundStatus) {
                android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED -> "off"
                android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> "exempt"
                android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "on"
                else -> "unknown"
            }
            val alerts = if (notifications.areNotificationsEnabled()) "on" else "off"
            log("background policy: battery optimization $battery, data saver $saver, notifications $alerts")
            val dns = network.getLinkProperties(network.activeNetwork)?.dnsServers?.size
            log("network: DNS servers=${dns ?: "unknown"}, metered=${network.isActiveNetworkMetered}")
        }.onFailure { log("background policy: unavailable") }
        if (!installed.exists() && previous.exists()) previous.renameTo(installed)
        available =
            runCatching {
                    mode = RuntimeMode.valueOf(File(installed, "mode").readText())
                    // 清理 Android 上次强制终止时未能退出的私有会话。
                    installed.listFiles()?.filter { turnDirectory.matches(it.name) }?.forEach { cleanTurn(it) }
                    (supported || mode == RuntimeMode.Embedded) && intact(installed)
                }
                .getOrDefault(false)
        active = available && autoStart
        log("startup: prepare ${elapsedRealtime() - start} ms, installed=$available, autoStart=$autoStart")
        log(if (active) "runtime: ${mode.title} · 按需启动" else "runtime: QuickJS · 轻量模式")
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

    private suspend fun unpack() {
        if (staging.exists()) check(staging.isDirectDirectoryIn(root) && staging.deleteRecursively())
        check(staging.mkdirs())
        val prefix = staging.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        var expanded = 0L
        var reported = 0L
        progress = "空间检查"
        check(staging.usableSpace >= installBytes + 160L * 1024 * 1024)
        for ((asset, hash, bytes, size) in layers) {
            progress = "验证内置引擎 · $abi"
            log("验证 · $asset")
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            DigestInputStream(app.assets.open(asset), digest).use {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = it.read(buffer)
                    if (n < 0) break
                    read += n
                }
            }
            check(read == bytes)
            check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == hash)
            val limit = expanded + size
            reportInstall(expanded, installBytes)
            ZipInputStream(app.assets.open(asset).buffered()).use { zip ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    val file = File(staging, entry.name)
                    check(!entry.isDirectory && file.canonicalPath.startsWith(prefix) && !file.exists())
                    file.parentFile!!.mkdirs()
                    file.outputStream().use { output ->
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            expanded += n
                            check(expanded <= limit)
                            output.write(buffer, 0, n)
                            if (expanded - reported >= 250_000) {
                                reportInstall(expanded, installBytes)
                                reported = expanded
                            }
                        }
                    }
                }
            }
            check(expanded == limit)
        }
        progress = "写入 DSH 写作配置"
        check(expanded + copyBridge(staging) == installBytes)
        reportInstall(installBytes, installBytes)
        installFraction = null
        progress = "校验 DSH CLI 版本"
        withTimeout(45_000) { verifyCli() }
    }

    private suspend fun verifyCli() = coroutineScope {
        val command = listOf("--jitless", "--v8-pool-size=1", cli, "--version")
        terminal("$ node ${command.joinToString(" ")}")
        val builder = nodeProcess(staging, command)
        builder.environment()["HOME"] = staging.path
        val process = builder.redirectErrorStream(true).start()
        val killer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { process.destroyForcibly() }
        }
        try {
            process.outputStream.close()
            var verified = false
            process.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    ensureActive()
                    if (line.trim() == release) verified = true
                }
            }
            val exit = process.waitFor()
            terminal("[exit $exit]")
            if (exit != 0) throw InstallExit(exit)
            check(verified)
            terminal("DSH CLI · $release")
        } finally {
            withContext(NonCancellable) { killer.cancelAndJoin() }
        }
    }

    private fun cleanTurn(folder: File) {
        if (turnDirectory.matches(folder.name) && (folder.parentFile == installed || folder.parentFile == staging) &&
            folder.isDirectDirectoryIn(folder.parentFile!!) && !folder.deleteRecursively()) {
            log("临时会话清理失败，将在下次启动重试")
        }
    }

    fun install() {
        if (progress.isNotEmpty()) return
        progress = "准备离线安装 · $installSize"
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
                                if (candidate == RuntimeMode.Embedded) {
                                    check(staging.isDirectDirectoryIn(root) && staging.deleteRecursively() && staging.mkdirs())
                                    reportInstall(0L, BuildConfig.EMBEDDED_BYTES)
                                    val bytes = app.assets.open("agent.js").use { src ->
                                        File(staging, "agent.js").outputStream().use { src.copyTo(it) }
                                    }
                                    reportInstall(bytes, BuildConfig.EMBEDDED_BYTES)
                                }
                                installFraction = null
                                val size = if (candidate == RuntimeMode.Embedded) engineMB(BuildConfig.EMBEDDED_BYTES) else installSize
                                progress = "自检 · ${candidate.title} · $size"
                                log(progress)
                                selfTest(staging, candidate)
                            },
                        ) { candidate, e ->
                            log("${candidate.title} · ${e.javaClass.simpleName}")
                        }
                    File(staging, "mode").writeText(chosen.name)
                    File(staging, "installed").writeText(build)
                    check(intact(staging, chosen))
                    if (previous.exists()) check(previous.isDirectDirectoryIn(root) && previous.deleteRecursively())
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
            } catch (e: Exception) {
                log("$progress · ${e.javaClass.simpleName}")
                problem = installProblem(progress, e)
            } finally {
                if (problem.isNotEmpty()) log(problem)
                withContext(NonCancellable + Dispatchers.IO) {
                    if (staging.isDirectDirectoryIn(root) && !staging.deleteRecursively()) log("临时安装目录将在重试时清理")
                }
                installFraction = null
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
                runDsh(File(dir, "agent.js").readText(), input, {}, event = ::quickJsEvent, send = responder)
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
                    ::quickJsEvent,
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
                bundledAgent,
                input,
                trace,
                publish,
                ::quickJsEvent,
                mcp,
                send,
            )
        }

    private fun nodeProcess(dir: File, args: List<String>): ProcessBuilder {
        val path = native.parent
        val libs = listOf("c", "m", "dl", "pthread", "rt", "resolv", "gcc", "stdcpp").joinToString(":") {
            "$path/libnovel_$it.so"
        }
        return ProcessBuilder(listOf(native.path, "--preload", libs, "$path/libnovel_node.so") + args).directory(dir).apply {
            environment().apply {
                clear()
                put("HOME", root.path)
                put("TMPDIR", app.cacheDir.path)
                put("UV_USE_IO_URING", "0")
                put("DSH_TELEMETRY_DISABLED", "1")
            }
        }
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
        val flags =
            if (candidate == RuntimeMode.Interpreter) listOf("--jitless", "--v8-pool-size=1", "--no-node-snapshot")
            else emptyList()
        val turn = java.util.UUID.randomUUID().toString()
        val args = flags + listOf("--import", "./bridge.mjs", cli, "--profile", "writing")
        val builder = nodeProcess(dir, args)
        builder.environment()["WRITING_TURN"] = turn
        val start = elapsedRealtime()
        terminal("$ node ${args.joinToString(" ")}")
        val process =
            try {
                builder.start()
            } catch (e: java.io.IOException) {
                val errno = Regex("error=[0-9]+").find(e.message.orEmpty())?.value.orEmpty()
                terminal("exec: ${e.javaClass.simpleName} $errno")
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
                            if (line.isNotBlank()) {
                                terminal(cliLogLine(line, stderr = true))
                            }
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
                while (true) {
                    val line = reader.readLine() ?: error("DSH ended")
                    if (!line.startsWith("DSH/1 ")) {
                        if (line.isNotBlank()) terminal(cliLogLine(line, stderr = false))
                        continue
                    }
                    val row = try {
                        JSONObject(line.substring(6))
                    } catch (_: org.json.JSONException) {
                        log("Node.js stdout · 无效 JSON")
                        error("DSH protocol error")
                    }
                    // 事件已有一行原生 stdout；仅补充已知工具名，不重复打印协议帧。
                    if (row.optString("type") == "event") {
                        val summary = sessionLine(row.optString("value"))
                        if (" tool/call " in summary) log(summary)
                    }
                    return row
                }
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
            log("startup: DSH CLI ready in ${elapsedRealtime() - start} ms")
            write(input)
            while (true) {
                ensureActive()
                val row = read()
                val value = row.getString("value")
                when (row.getString("type")) {
                    "event" -> Unit // read() 已记录事件概要
                    "mcp" -> write(mcp(value))
                    "trace" -> trace(value)
                    "file" -> publish(JSONObject(value).asChatFile())
                    "request" -> write(JSONObject(send(value)).toString())
                    "answer" -> {
                        check(value.isNotBlank())
                        writer.close()
                        process.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
                        return@coroutineScope value
                    }
                    else -> error("DSH failed")
                }
            }
            @Suppress("UNREACHABLE_CODE") error("DSH ended")
        } finally {
            withContext(NonCancellable) {
                killer.cancelAndJoin()
                val exited = process.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)
                withTimeoutOrNull(500) { drain.join() }
                drain.cancel()
                if (exited) {
                    terminal("[exit ${process.exitValue()}]")
                    runCatching { cleanTurn(File(dir, "turn-$turn")) }
                } else log("Node exit timeout")
                runCatching { process.outputStream.close() }
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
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
                        !h.supported && !h.available -> "此设备可安装内嵌 DSH（${h.installSize}），使用 QuickJS 运行。"
                        h.active -> "环境已就绪 · 本机运行\n${h.status}"
                        h.available -> "本地环境已安装，当前使用轻量模式。"
                        else -> "离线解包内置的官方 DSH ${h.version}，无需下载依赖。解包内容 ${h.installSize}，建议预留 600 MB。"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                if (installing) InkProgress(Modifier.fillMaxWidth(), h.installFraction?.let { { it } })
                if (h.problem.isNotBlank()) Text(h.problem, color = MaterialTheme.colorScheme.error)
                Text("AI 需联网，登录账号或配置模型后可用。发送时按需提供书稿。")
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
