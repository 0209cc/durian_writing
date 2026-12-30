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

internal data class RuntimeLayer(val asset: String, val hash: String, val bytes: Long, val expanded: Long)

private val profileFiles = listOf("agent.mjs", "bridge.mjs", "openai.mjs", "book.mjs", "cordis.patch.yml", "package.json")
private val turnDirectory = Regex("turn-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

internal class InstallExit(val code: Int) : IllegalStateException("Node exit $code")

internal fun installProblem(stage: String, cause: Exception): String = when {
    cause is InstallExit && cause.code == 159 ->
        "系统限制 tawcroot（SIGSYS 159）"
    cause is java.net.UnknownHostException -> "无法解析安装源或代理，请检查网络"
    stage.startsWith("npm") -> "npm 安装失败，请检查网络和日志"
    stage.startsWith("空间") -> "可用空间不足"
    else -> "$stage 失败"
}

// Android 的应用数据目录可带有路径别名。只规范化父路径，仍拒绝目录本身被重定向。
internal fun File.isDirectDirectoryIn(parent: File): Boolean =
    parentFile == parent && name !in setOf(".", "..") && isDirectory &&
        !java.nio.file.Files.isSymbolicLink(toPath()) && canonicalFile == File(parent.canonicalFile, name)

internal fun engineMB(bytes: Long) = java.lang.String.format(java.util.Locale.ROOT, "%.2f MB", bytes / 1_000_000.0)

internal class Harness(private val app: Application, private val scope: CoroutineScope) {
    private val prefs = app.getSharedPreferences("harness", 0)
    private val native = File(app.applicationInfo.nativeLibraryDir ?: "", "libnovel_loader.so")
    private val root = File(app.noBackupFilesDir, "harness")
    private val installed = File(root, "current")
    private val previous = File(root, "previous")
    private val staging = File(root, "staging")
    private val abi = android.os.Build.SUPPORTED_64_BIT_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
    private val linux = LinuxRuntime(native.parentFile!!, abi)
    val supported = native.canExecute() && linux.supported
    private val guestLayers by lazy {
        val manifest = app.assets.open("linux/manifest.json").bufferedReader().use { JSONObject(it.readText()) }
        linuxLayers(manifest, checkNotNull(abi))
    }
    private val build = "$abi-${BuildConfig.RUNTIME_ID}"
    var version by mutableStateOf("")
        private set
    var installSize by mutableStateOf("")
        private set
    var show by mutableStateOf(false)
    var autoStart by mutableStateOf(prefs.getBoolean("enabled", false))
        private set

    private val console = EngineConsole()
    val logs get() = console.rows
    private fun terminal(line: String) = console.append(line)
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

    fun setStartup(value: Boolean) {
        autoStart = value
        prefs.edit().putBoolean("enabled", value).apply()
    }

    var active by mutableStateOf(false)
        private set

    var available by mutableStateOf(false)
        private set

    var progress by mutableStateOf("")
        private set

    var problem by mutableStateOf("")
        private set

    val status get() = when {
        progress.isNotEmpty() -> progress
        !supported -> "需要 Android 10+ 和 64 位系统"
        active -> "已启用 · 按需运行"
        available -> "已停止"
        else -> "未安装"
    }

    private fun packageVersion(dir: File): String {
        val fs = dir.resolve("rootfs")
        check(dir.isDirectDirectoryIn(root) && fs.isDirectDirectoryIn(dir))
        val pkg = fs.resolve(linuxPackage)
        val meta = JSONObject(pkg.resolve("package.json").readText())
        check(meta.getString("name") == "@deepseek-ai/dsh")
        check(fs.resolve("usr/local/bin/dsh").canonicalFile == pkg.resolve("lib/bin.js").canonicalFile)
        check(pkg.resolve("lib/bin.js").isFile && profileFiles.all { fs.resolve("root/$it").isFile })
        return meta.getString("version").also { require(it.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+[-.a-zA-Z0-9]*"))) }
    }

    private fun copyBridge(dir: File): Long {
        var bytes = 0L
        for (name in profileFiles) {
            bytes += app.assets.open("bridge/$name").use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
        }
        return bytes
    }

    fun restore() {
        if (!supported) return
        if (!installed.exists() && previous.exists()) previous.renameTo(installed)
        available = runCatching {
            check(installed.resolve("installed").readText() == build)
            version = packageVersion(installed)
            installSize = engineMB(installed.resolve("bytes").readText().toLong().also { require(it > 0) })
            installed.resolve("rootfs/root").listFiles()?.forEach { cleanTurn(it) }
            true
        }.getOrDefault(false)
        if (available && autoStart) start()
    }

    fun requireEnabled(): Boolean {
        if (!active && progress.isEmpty()) show = true
        return active && progress.isEmpty()
    }

    fun stop() { if (progress.isEmpty()) active = false }

    fun start() {
        if (!available || progress.isNotEmpty()) return
        progress = "启动中"
        active = false
        problem = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { probe(installed, version) }
                active = true
                show = false
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                problem = "DSH 启动失败"
            } finally { progress = "" }
        }
    }

    private suspend fun probe(dir: File, expected: String) {
        withTimeout(60000) {
            launchNode(dir, expected, null, {}) { error("Unexpected model request") }
        }
    }

    private suspend fun unpack() {
        staging.removeEngineTree(root)
        check(staging.mkdirs())
        val target = staging.resolve("rootfs").also { check(it.mkdir()) }
        val selected = guestLayers
        val total = selected.sumOf { it.expanded } + BuildConfig.BRIDGE_BYTES
        val prefix = target.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        var expanded = 0L
        var reported = 0L
        progress = "空间检查"
        check(staging.usableSpace >= total + 800L * 1024 * 1024)
        for ((asset, hash, bytes, size) in selected) {
            progress = "校验 Linux"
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
            ZipInputStream(app.assets.open(asset).buffered()).use { zip ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    val file = File(target, entry.name)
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
                                progress = "解包 Linux · ${engineMB(expanded)}"
                                reported = expanded
                            }
                        }
                    }
                }
            }
            check(expanded == limit)
        }
        linux.prepare(staging)
        check(expanded + copyBridge(target.resolve("root")) == total)
    }

    private suspend fun runCommand(args: List<String>, expected: String? = null) = coroutineScope {
        val builder = linux.process(staging, args)
        if (args.first() == "/usr/local/bin/npm") {
            val fs = staging.resolve("rootfs")
            app.assets.open("linux/npm-dns.cjs").use { input ->
                fs.resolve("tmp/npm-dns.cjs").outputStream().use { input.copyTo(it) }
            }
            configureNpm(builder, fs)
        }
        val process = builder.redirectErrorStream(true).start()
        val killer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { process.destroyForcibly() }
        }
        try {
            process.outputStream.close()
            var verified = expected == null
            process.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    ensureActive()
                    if (line.trim() == expected) verified = true
                    if (line.isNotBlank()) terminal(installOutput(line))
                }
            }
            val exit = process.waitFor()
            terminal("[exit $exit]")
            if (exit != 0) throw InstallExit(exit)
            check(verified)
        } finally {
            withContext(NonCancellable) { killer.cancelAndJoin() }
        }
    }

    private fun cleanTurn(folder: File) {
        val parent = folder.parentFile ?: return
        if (turnDirectory.matches(folder.name) && folder.isDirectDirectoryIn(parent))
            runCatching { folder.removeEngineTree(parent) }
    }

    fun install() {
        if (!supported || available || progress.isNotEmpty()) return
        progress = "准备 Linux"
        problem = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    unpack()
                    progress = "启动 tawcroot"
                    withTimeout(30000) { runCommand(listOf("--version"), "v24.22.3") }
                    progress = "npm 国内镜像安装 DSH"
                    withTimeout(1200000) { runCommand(listOf("/usr/local/bin/npm") + linuxInstall) }
                    val fs = staging.resolve("rootfs")
                    java.nio.file.Files.delete(fs.resolve("tmp/npm-dns.cjs").toPath())
                    fs.resolve("opt/cache").removeEngineTree(fs.resolve("opt"))
                    progress = "校验 DSH"
                    val actual = packageVersion(staging)
                    withTimeout(60000) { runCommand(listOf(linuxDsh, "--version"), actual) }
                    probe(staging, actual)
                    val bytes = fs.resolve(linuxPackage).installedBytes()
                    check(bytes > 0)
                    staging.resolve("bytes").writeText(bytes.toString())
                    staging.resolve("installed").writeText(build)
                    currentCoroutineContext().ensureActive()
                    previous.removeEngineTree(root)
                    if (installed.exists()) check(installed.renameTo(previous))
                    if (!staging.renameTo(installed)) {
                        previous.renameTo(installed)
                        error("swap")
                    }
                    version = actual
                    installSize = engineMB(bytes)
                    runCatching { previous.removeEngineTree(root) }
                }
                available = true
                setStartup(true)
                active = true
                show = false
            } catch (_: TimeoutCancellationException) {
                problem = "$progress 超时"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = installProblem(progress, e)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { staging.removeEngineTree(root) } }
                progress = ""
            }
        }
    }

    suspend fun turn(
        input: String,
        trace: (String) -> Unit,
        publish: (ChatFile) -> Unit = {},
        mcp: suspend (String) -> String,
        send: suspend (String) -> String,
    ): String =
        withContext(Dispatchers.IO) {
            check(active && available && progress.isEmpty()) { "请先启用本机引擎" }
            launchNode(installed, version, input, trace, publish, mcp, send)
        }

    private suspend fun launchNode(
        dir: File,
        expected: String,
        input: String?,
        trace: (String) -> Unit,
        publish: (ChatFile) -> Unit = {},
        mcp: suspend (String) -> String = { error("offline") },
        send: suspend (String) -> String,
    ): String = coroutineScope {
        val turn = java.util.UUID.randomUUID().toString()
        val builder = linux.process(dir, listOf("--import", "./bridge.mjs", linuxDsh, "--profile", "writing"))
        if (input == null) builder.environment()["WRITING_PROBE"] = "1"
        builder.environment()["WRITING_TURN"] = turn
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
                        error("DSH protocol error")
                    }
                    if (row.optString("type") in setOf("event", "ready", "failed")) terminal(nodeStdoutLine(row))
                    return row
                }
            }
            val timer =
                launch(Dispatchers.IO) {
                    delay(25000)
                    process.destroyForcibly()
                }
            val hello =
                try {
                    read()
                } finally {
                    timer.cancel()
                }
            check(hello.getString("type") == "ready" && hello.getString("value") == expected)
            if (input == null) {
                writer.close()
                check(process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0)
                return@coroutineScope expected
            }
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
                    runCatching { cleanTurn(dir.resolve("rootfs/root/turn-$turn")) }
                }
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
    InkAlert(
        onDismissRequest = { h.show = false },
        title = { Text("DeepSeek Harness") },
        text = { Text(h.problem.ifEmpty { h.status }) },
        confirmButton = {
            if (h.supported && h.progress.isEmpty()) InkButton({ if (h.available) h.start() else h.install() }, enabled = !vm.busy) {
                Text(if (h.available) "启动" else "联网安装")
            }
        },
        dismissButton = { TextButton({ h.show = false }) { Text("关闭") } },
    )
}
