package com.liulian.writing

import android.app.Application
import androidx.compose.material3.*
import androidx.compose.runtime.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import org.json.JSONObject

private val profileFiles = listOf("agent.mjs", "bridge.mjs", "openai.mjs", "book.mjs", "cordis.patch.yml", "package.json", "plugins.mjs")
private const val release62 = "c62bc6a1ea77a06adac39fb644018aa578b0187799e37e04027704cdb357a920"
private val turnDirectory = Regex("turn-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

internal class InstallExit(val code: Int) : IllegalStateException("Guest exit $code")

internal fun installProblem(stage: String, cause: Exception): String = when {
    cause is InstallExit && cause.code == 159 -> "系统限制 tawcroot（SIGSYS 159）"
    cause is TimeoutCancellationException -> "$stage 超时"
    stage.startsWith("空间") -> "可用空间不足"
    else -> "$stage 失败"
}

internal fun File.isDirectDirectoryIn(parent: File): Boolean =
    parentFile == parent && name !in setOf(".", "..") && isDirectory &&
        !Files.isSymbolicLink(toPath()) && canonicalFile == File(parent.canonicalFile, name)

internal fun engineMB(bytes: Long) = java.lang.String.format(java.util.Locale.ROOT, "%.2f MB", bytes / 1_000_000.0)

internal class Harness(private val app: Application, private val scope: CoroutineScope,
    pluginDownload: (WritingPlugin, File) -> String = ::downloadArchive) {
    private val prefs = app.getSharedPreferences("harness", 0)
    private val root = File(app.noBackupFilesDir, "harness")
    private val installed = File(root, "current")
    private val previous = File(root, "previous")
    private val staging = File(root, "staging")
    private val abi = android.os.Build.SUPPORTED_64_BIT_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
    private val linux = LinuxRuntime(File(app.applicationInfo.nativeLibraryDir ?: ""), abi)
    val plugins = PluginStore(app, scope, this, linux, installed, pluginDownload)
    private var turns = 0
    val supported = linux.supported
    private val build = "$abi-${BuildConfig.RUNTIME_ID}"
    var version by mutableStateOf("")
        private set
    var installSize by mutableStateOf("")
        private set
    var show by mutableStateOf(false)
    var autoStart by mutableStateOf(prefs.getBoolean("enabled", false))
        private set
    internal val console = EngineConsole()
    val logs get() = console.rows
    private fun terminal(line: String) = console.append(line)
    var approval by mutableStateOf<McpApproval?>(null)
        private set

    suspend fun confirm(request: McpApproval): Boolean = withContext(Dispatchers.Main) {
        check(approval == null)
        approval = request
        try { request.answer.await() } finally { approval = null }
    }

    fun setStartup(value: Boolean) {
        autoStart = value
        prefs.edit().putBoolean("enabled", value).apply()
    }

    private var host by mutableStateOf<WebHost?>(null)
    val active get() = host != null
    var available by mutableStateOf(false)
        private set
    var progress by mutableStateOf("")
        private set
    var problem by mutableStateOf("")
        private set
    val status get() = when {
        progress.isNotEmpty() -> progress
        !supported -> "需要 Android 10+ 和 64 位系统"
        active -> "运行中"
        available -> "已停止"
        else -> "未安装"
    }

    private fun packageVersion(dir: File): String {
        val fs = dir.resolve("rootfs")
        check(dir.isDirectDirectoryIn(root) && fs.isDirectDirectoryIn(dir))
        check(fs.resolve("root").isDirectDirectoryIn(fs))
        val pkg = fs.resolve(linuxPackage)
        val meta = JSONObject(pkg.resolve("package.json").readText())
        check(meta.getString("name") == "@deepseek-ai/dsh" && meta.getString("version") == dshVersion)
        check(fs.resolve("opt/node/bin/node").isFile && fs.resolve("usr/bin/bash").isFile)
        check(pkg.resolve("lib/bin.js").isFile && profileFiles.all { fs.resolve("root/$it").isFile })
        return meta.getString("version")
    }

    fun restore() {
        if (!supported || active || progress.isNotEmpty()) return
        // 中途被系统终止：未通过 Web 探活的新目录不能取代原安装。
        available = runCatching {
            if (previous.isDirectDirectoryIn(root) && !installed.resolve("installed").isFile) {
                installed.removeEngineTree(root)
                check(previous.renameTo(installed))
            }
            val marker = installed.resolve("installed")
            // 1.0.2 的 Ubuntu、Node、DSH 层未变。标记最后写入，中断后逐文件重试。
            if (marker.isFile && marker.readText() == "$abi-$release62") {
                val fs = installed.resolve("rootfs")
                val home = fs.resolve("root")
                check(installed.isDirectDirectoryIn(root) && fs.isDirectDirectoryIn(installed) && home.isDirectDirectoryIn(fs))
                for (name in profileFiles) {
                    val tmp = File.createTempFile("bridge-", ".tmp", home)
                    app.assets.open("bridge/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    Files.move(tmp.toPath(), home.resolve(name).toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                }
                packageVersion(installed)
                val tmp = File.createTempFile("build-", ".tmp", installed)
                tmp.writeText(build)
                Files.move(tmp.toPath(), marker.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }
            if (!marker.isFile || marker.readText() != build) return@runCatching false
            version = packageVersion(installed)
            plugins.restore()
            installSize = engineMB(installed.resolve("bytes").readText().toLong().also { require(it > 0) })
            val home = installed.resolve("rootfs/root")
            home.listFiles()?.filter { turnDirectory.matches(it.name) }?.forEach { it.removeEngineTree(home) }
            // 已提交标记，但进程可能在回收上一版之前被系统结束。
            runCatching { previous.removeEngineTree(root) }.onFailure { console.failure("清理旧引擎", it) }
            true
        }.onFailure { console.failure("恢复引擎", it) }.getOrDefault(false)
        if (available && autoStart) start()
    }

    fun requireEnabled(): Boolean {
        if (!active && progress.isEmpty()) show = true
        return active && progress.isEmpty()
    }

    private suspend fun closeHost() {
        val running = host ?: return
        host = null
        running.stop()
    }

    fun stop() {
        if (!active || progress.isNotEmpty()) return
        progress = "停止中"
        scope.launch { try { closeHost() } finally { progress = "" } }
    }

    @Synchronized internal fun beginPluginChange(): Boolean {
        if (!available || progress.isNotEmpty() || turns > 0) return false
        progress = "更新插件"
        return true
    }

    internal fun endPluginChange() { progress = "" }

    internal suspend fun applyPlugins(spec: String, commit: () -> Unit) {
        val wasActive = active
        val old = plugins.activeSpec()
        if (old == spec) return withContext(Dispatchers.IO) { commit() }
        closeHost()
        try {
            openHost(spec)
            if (!wasActive) closeHost()
            withContext(Dispatchers.IO) { commit() }
            problem = ""
        } catch (e: Exception) {
            closeHost()
            currentCoroutineContext().ensureActive()
            if (wasActive) runCatching { openHost(old) }.onFailure {
                problem = "恢复引擎失败"
                console.failure(problem, it)
            }
            throw e
        }
    }

    private suspend fun openHost(spec: String = plugins.activeSpec()) {
        progress = "启动 DSH Web"
        val server = WebHost(linux, console)
        server.start(scope, installed, spec) { ended ->
            scope.launch {
                if (host === ended) {
                    host = null
                    problem = "DSH Web 已退出"
                }
            }
        }
        host = server
        check(server.running) { "DSH Web stopped" }
        show = false
    }

    fun start() {
        if (!available || progress.isNotEmpty()) return
        progress = "启动中"
        problem = ""
        scope.launch {
            try {
                closeHost()
                openHost()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                problem = installProblem(progress, e)
                console.failure(progress, e)
            } finally { progress = "" }
        }
    }

    private suspend fun unpack(): Long {
        staging.removeEngineTree(root)
        check(staging.mkdirs())
        val target = staging.resolve("rootfs")
        val manifest = app.assets.open("linux/manifest.json").bufferedReader().use { JSONObject(it.readText()) }
        val layers = linuxLayers(manifest, checkNotNull(abi))
        val total = layers.sumOf { it.expanded } + BuildConfig.BRIDGE_BYTES
        progress = "空间检查"
        check(staging.usableSpace >= total + 512L * 1024 * 1024)
        progress = "校验 Ubuntu"
        extractGuest(target, layers, { app.assets.open(it) }) { bytes ->
            progress = "解包 · ${engineMB(bytes)}"
        }
        linux.prepare(staging)
        var copied = 0L
        for (name in profileFiles) {
            val dest = target.resolve("root/$name")
            check(dest.createNewFile())
            copied += app.assets.open("bridge/$name").use { input -> dest.outputStream().use { input.copyTo(it) } }
        }
        check(copied == BuildConfig.BRIDGE_BYTES)
        progress = "校验 Ubuntu 和 Node"
        verify(listOf("/usr/bin/bash", "-c", "source /etc/os-release && echo \"\$ID \$VERSION_ID\""), "ubuntu 24.04")
        verify(listOf(linuxNode, "--version"), "v$nodeVersion")
        progress = "校验 DSH"
        verify(listOf(linuxNode, linuxDsh, "--version"), packageVersion(staging))
        return target.resolve("opt/dsh").installedBytes().also { require(it > 0) }
    }

    private suspend fun verify(args: List<String>, expected: String) = withTimeout(60000) {
        val process = console.start(linux.process(staging, args))
        val killer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { process.destroyForcibly() }
        }
        try {
            process.outputStream.close()
            val errors = launch(Dispatchers.IO) { console.drain(process.errorStream, true) }
            var verified = false
            console.drain(process.inputStream, false) { if (it.trim() == expected) verified = true }
            val exit = process.waitFor()
            errors.join()
            terminal("[exit $exit]")
            if (exit != 0) throw InstallExit(exit)
            check(verified) { "Expected $expected on stdout" }
        } finally { killer.cancel() }
    }

    fun install() {
        if (!supported || available || progress.isNotEmpty()) return
        progress = "准备 Ubuntu"
        problem = ""
        scope.launch {
            var swapped = false
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val size = unpack()
                    staging.resolve("bytes").writeText(size.toString())
                    currentCoroutineContext().ensureActive()
                    previous.removeEngineTree(root)
                    if (installed.exists()) check(installed.renameTo(previous))
                    if (!staging.renameTo(installed)) {
                        previous.renameTo(installed)
                        error("swap")
                    }
                    swapped = true
                    size
                }
                // 服务使用最终路径，避免正在运行的 tawcroot 绑定已经改名的目录。
                openHost()
                withContext(Dispatchers.IO) {
                    val marker = installed.resolve("verified")
                    marker.writeText(build)
                    check(marker.renameTo(installed.resolve("installed")))
                }
                version = dshVersion
                installSize = engineMB(bytes)
                available = true
                setStartup(true)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                problem = installProblem(progress, e)
                console.failure(progress, e)
            } finally {
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (swapped && !available) {
                            closeHost()
                            installed.removeEngineTree(root)
                            if (previous.exists()) check(previous.renameTo(installed))
                        }
                        staging.removeEngineTree(root)
                        if (available) previous.removeEngineTree(root)
                    }
                } catch (e: Exception) {
                    console.failure("清理安装目录", e)
                } finally {
                    progress = ""
                }
            }
        }
    }

    suspend fun turn(
        input: String, trace: (String) -> Unit, publish: (ChatFile) -> Unit = {},
        mcp: suspend (String) -> String, send: suspend (String) -> String,
    ): String = withContext(Dispatchers.IO) {
        val server = synchronized(this@Harness) {
            val live = host
            check(live != null && available && progress.isEmpty() && live.running) { "请先启动本机引擎" }
            turns++
            live
        }
        try {
            server.client.turn(input, trace, publish, mcp, send, ::terminal)
        } catch (e: Exception) {
            if (e !is CancellationException || e is TimeoutCancellationException)
                console.failure("DSH Web", e, privateInput = true)
            throw e
        } finally {
            synchronized(this@Harness) { turns-- }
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
                Text(if (h.available) "启动" else "离线安装")
            }
        },
        dismissButton = { TextButton({ h.show = false }) { Text("关闭") } },
    )
}
