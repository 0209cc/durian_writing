package com.liulian.writing

import android.app.Application
import android.net.ConnectivityManager
import androidx.compose.runtime.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

internal data class WritingPlugin(
    val name: String, val version: String, val title: String, val summary: String,
    val enabled: Boolean = true, val integrity: String = "",
)

internal data class PluginSlot(val plugin: WritingPlugin, val slot: String = UUID.randomUUID().toString()) {
    init {
        require(validMarketSpec(plugin.name, plugin.version, plugin.integrity))
        require(UUID.fromString(slot).toString() == slot)
    }
    fun entry() = JSONObject().put("name", plugin.name).put("version", plugin.version).put("slot", slot)
    fun record() = entry().put("enabled", plugin.enabled).put("title", plugin.title).put("summary", plugin.summary)
        .put("integrity", plugin.integrity)
}

// The committed index is changed only after the candidate Web process passes authenticated health checks.
internal class PluginIndex(private val dir: File) {
    private val index = dir.resolve("installed.json")
    fun read(): List<PluginSlot> {
        if (!index.exists()) return emptyList()
        val entries = JSONArray(index.readText())
        return List(entries.length()) { i ->
            val row = entries.getJSONObject(i)
            PluginSlot(WritingPlugin(row.getString("name"), row.getString("version"), row.getString("title"),
                row.getString("summary"), row.getBoolean("enabled"), row.getString("integrity")), row.getString("slot"))
        }.also { slots -> require(slots.distinctBy { it.plugin.name }.size == slots.size) }
    }
    fun commit(slots: List<PluginSlot>) {
        val tmp = File.createTempFile("index-", ".tmp", dir)
        try {
            tmp.writeText(JSONArray(slots.map { it.record() }).toString())
            Files.move(tmp.toPath(), index.toPath(), ATOMIC_MOVE)
        } finally { tmp.delete() }
    }
    fun prune(slots: List<PluginSlot>) {
        val keep = slots.map { it.slot }.toSet()
        dir.listFiles()?.filter { it.name !in keep && it.name.matches(Regex("[0-9a-f-]{36}")) }
            ?.forEach { it.removeEngineTree(dir) }
    }
}

private val registryClient = OkHttpClient.Builder().followRedirects(false).callTimeout(60, TimeUnit.SECONDS).build()
private const val registry = "registry.npmjs.org"

// Android handles VPN, DNS and TLS for the selected archive. npm resolves only registry dependencies.
internal fun downloadArchive(plugin: WritingPlugin, destination: File): String {
    fun request(path: String) = registryClient.newCall(Request.Builder().url("https://$registry/$path").build()).execute()
    val spec = "${plugin.name}/${plugin.version}"
    val integrity = request(spec).use { response ->
        check(response.isSuccessful) { "npm: HTTP ${response.code}" }
        val pkg = JSONObject(checkNotNull(response.body).string())
        check(pkg.getString("name") == plugin.name && pkg.getString("version") == plugin.version)
        require(pkg.optJSONObject("dsh")?.optJSONObject("bundle") != null) { "不是 DSH 插件包" }
        pkg.getJSONObject("dist").getString("integrity")
    }
    require(integrity.isNotEmpty() && validMarketSpec(plugin.name, plugin.version, integrity)) { "缺少插件校验值" }
    require(plugin.integrity.isEmpty() || integrity == plugin.integrity) { "市场校验值与 npm 不一致" }
    val digest = MessageDigest.getInstance("SHA-512")
    val file = "${plugin.name.substringAfter('/')}-${plugin.version}.tgz"
    request("${plugin.name}/-/$file").use { response ->
        check(response.isSuccessful) { "npm: HTTP ${response.code}" }
        val input = checkNotNull(response.body).byteStream()
        destination.outputStream().use { out ->
            val buf = ByteArray(65536)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                total += n
                require(total <= 64L * 1024 * 1024) { "插件压缩包超过 64 MB" }
                digest.update(buf, 0, n)
                out.write(buf, 0, n)
            }
        }
    }
    require("sha512-" + Base64.getEncoder().encodeToString(digest.digest()) == integrity) { "插件校验失败" }
    return integrity
}

internal fun pluginCommand(slot: PluginSlot): List<String> {
    val dir = "/root/plugins/${slot.slot}"
    return listOf(linuxNode, "/opt/node/lib/node_modules/npm/bin/npm-cli.js", "install", "--prefix=$dir",
        "--ignore-scripts", "--no-bin-links", "--no-audit", "--no-fund", "--legacy-peer-deps", "--omit=dev",
        "--allow-file=root", "--allow-remote=none", "--allow-directory=none", "--allow-git=none",
        "--registry=https://$registry/", "--fetch-retries=1", "--fetch-timeout=30000", "--update-notifier=false",
        "file:$dir/package.tgz")
}

internal class PluginStore(
    private val app: Application, private val scope: CoroutineScope, private val engine: Harness,
    private val linux: LinuxRuntime, private val current: File,
    private val download: (WritingPlugin, File) -> String,
) {
    private val fs = current.resolve("rootfs")
    private val dir = fs.resolve("root/plugins")
    private val index = PluginIndex(dir)
    private var slots by mutableStateOf(emptyList<PluginSlot>())
    val installed get() = slots.map { it.plugin }
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set
    fun clearError() { error = "" }
    fun restore() {
        slots = emptyList()
        if (!dir.exists()) return
        check(dir.isDirectDirectoryIn(dir.parentFile!!))
        slots = index.read()
        prune()
    }
    fun activeSpec(list: List<PluginSlot> = slots) = JSONArray(list.filter { it.plugin.enabled }.map { it.entry() }).toString()
    fun install(plugin: WritingPlugin) = change { old ->
        val candidate = PluginSlot(plugin)
        val target = dir.resolve(candidate.slot)
        check(target.mkdir())
        val archive = target.resolve("package.tgz")
        val integrity = download(plugin, archive)
        target.resolve("package.json").writeText("""{"name":"writing-slot","private":true}""")
        updateDns()
        installDependencies(candidate)
        archive.delete()
        val pkg = JSONObject(target.resolve("node_modules/${plugin.name}/package.json").readText())
        require(pkg.getString("name") == plugin.name && pkg.getString("version") == plugin.version &&
            pkg.optJSONObject("dsh")?.optJSONObject("bundle") != null) { "插件清单不匹配" }
        old.filterNot { it.plugin.name == plugin.name } + candidate.copy(plugin = plugin.copy(integrity = integrity))
    }
    fun remove(name: String) = change { old -> old.filterNot { it.plugin.name == name } }
    fun enable(name: String, enabled: Boolean) = change { old -> old.map {
        if (it.plugin.name == name) it.copy(plugin = it.plugin.copy(enabled = enabled)) else it
    } }

    private fun updateDns() {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val dns = manager?.getLinkProperties(manager.activeNetwork)?.dnsServers.orEmpty()
        val etc = fs.resolve("etc")
        check(etc.isDirectDirectoryIn(fs))
        if (dns.isNotEmpty()) {
            val config = File.createTempFile("dns-", ".tmp", etc)
            config.writeText(dns.joinToString("") { "nameserver ${it.hostAddress}\n" })
            Files.move(config.toPath(), etc.resolve("resolv.conf").toPath(), ATOMIC_MOVE)
        }
    }

    private suspend fun installDependencies(candidate: PluginSlot) = withTimeout(180000) {
        val process = engine.console.start(linux.process(current, pluginCommand(candidate)))
        val killer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { process.destroyForcibly() }
        }
        try {
            process.outputStream.close()
            val errors = launch(Dispatchers.IO) { engine.console.drain(process.errorStream, true) }
            engine.console.drain(process.inputStream, false)
            val code = process.waitFor()
            errors.join()
            engine.console.append("[exit $code]")
            if (code != 0) throw InstallExit(code)
        } finally { killer.cancel() }
    }

    private fun prune() {
        runCatching { index.prune(slots) }.onFailure { engine.console.failure("清理插件", it) }
    }
    private fun change(prepare: suspend (List<PluginSlot>) -> List<PluginSlot>) {
        if (busy || !engine.beginPluginChange()) return
        busy = true
        error = ""
        scope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    check(dir.mkdir() || dir.isDirectDirectoryIn(dir.parentFile!!))
                    prepare(slots)
                }
                engine.applyPlugins(activeSpec(next)) {
                    index.commit(next)
                    slots = next
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                engine.console.failure("插件", e)
                error = when (e) {
                    is IllegalArgumentException -> e.message ?: "插件格式错误"
                    is java.io.IOException -> "下载或读写失败，请检查网络与存储空间"
                    is TimeoutCancellationException -> "安装超时，请检查网络"
                    else -> "安装或加载失败，请核对 DSH 版本与插件依赖，详情见引擎日志"
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { if (dir.isDirectDirectoryIn(dir.parentFile!!)) prune() }
                engine.endPluginChange()
                busy = false
            }
        }
    }
}
