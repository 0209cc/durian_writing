package com.liulian.writing

import android.os.Build
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONObject

internal const val linuxDsh = "/usr/local/bin/dsh"
internal const val linuxPackage = "usr/local/lib/node_modules/@deepseek-ai/dsh"
internal val linuxInstall = listOf("install", "-g", "@deepseek-ai/dsh")
internal const val npmRegistry = "https://registry.npmmirror.com/"

internal fun File.installedBytes(): Long = Files.walk(toPath()).use { paths ->
    paths.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.sum()
}

// Android resolves hostnames on the active network, including VPN and private DNS.
internal fun configureNpm(
    builder: ProcessBuilder, fs: File,
    proxy: java.net.Proxy? = java.net.ProxySelector.getDefault()?.select(java.net.URI(npmRegistry))?.firstOrNull(),
    resolve: (String) -> Array<java.net.InetAddress> = java.net.InetAddress::getAllByName,
) {
    val env = builder.environment()
    env["npm_config_registry"] = npmRegistry
    env["npm_config_replace_registry_host"] = "npmjs"
    val remote = proxy?.takeIf { it.type() == java.net.Proxy.Type.HTTP }?.address() as? java.net.InetSocketAddress
    if (remote != null) {
        // CONNECT delegates registry and CDN resolution to the system proxy.
        env["HTTPS_PROXY"] = java.net.URI("http", null, remote.hostString, remote.port, null, null, null).toString()
    }
    // npmmirror redirects package downloads to a separate CDN. The guest has no Android DNS service.
    val names = if (remote == null) listOf(java.net.URI(npmRegistry).host, "cdn.npmmirror.com") else listOf(remote.hostString)
    val records = JSONObject()
    for (host in names) {
        val addresses = resolve(host).sortedBy { it !is java.net.Inet4Address }
        if (addresses.isEmpty()) throw java.net.UnknownHostException(host)
        records.put(host, org.json.JSONArray(addresses.map { it.hostAddress }))
    }
    // glibc getaddrinfo can fail with EBUSY even for hosts-file entries in this minimal guest.
    check(fs.resolve("tmp/npm-dns.cjs").isFile)
    env["WRITING_NPM_DNS"] = records.toString()
    env["NODE_OPTIONS"] = "--require=/tmp/npm-dns.cjs"
}

internal fun linuxLayers(manifest: JSONObject, abi: String): List<RuntimeLayer> {
    require(abi in listOf("arm64-v8a", "x86_64"))
    require(manifest.getInt("schema") == 2)
    require(manifest.getString("nodeVersion") == "24.22.3" && manifest.getString("npmVersion") == "11.17.0")
    return listOf("linux", "linux-$abi").map { name ->
        val item = manifest.getJSONObject("layers").getJSONObject(name)
        require(item.getString("asset") == "$name.zip")
        RuntimeLayer("linux/$name.zip", item.getString("sha256"), item.getLong("bytes"), item.getLong("uncompressedBytes"))
            .also { require(it.bytes > 0 && it.expanded > 0) }
    }
}

// A guest link may name an absolute path that also exists on the host. Never descend through one.
internal fun File.removeEngineTree(parent: File) {
    require(parentFile == parent && name !in setOf(".", ".."))
    if (Files.isDirectory(toPath(), NOFOLLOW_LINKS)) {
        for (child in checkNotNull(listFiles())) child.removeEngineTree(this)
    }
    Files.deleteIfExists(toPath())
}

internal class LinuxRuntime(private val native: File, private val abi: String?) {
    private val launcher = native.resolve("libtawcroot.so")
    val supported = Build.VERSION.SDK_INT >= 29 && abi != null && launcher.canExecute()
    fun prepare(dir: File) {
        val fs = dir.resolve("rootfs")
        require(fs.isDirectDirectoryIn(dir))
        for (path in listOf("tmp", "proc", "dev", "opt/native", "usr/local/bin", "usr/local/lib", "root", "lib", "lib64")) {
            check(fs.resolve(path).mkdirs() || fs.resolve(path).isDirectory)
        }
        val dev = dir.resolve("devices")
        check(dev.mkdir())
        fun link(dest: File, target: String) = Files.createSymbolicLink(dest.toPath(), File(target).toPath())
        for (name in listOf("null", "zero", "urandom")) link(dev.resolve(name), "/dev/$name")
        link(dev.resolve("random"), "/dev/urandom")
        link(dev.resolve("fd"), "/proc/self/fd")
        for ((fd, name) in listOf("stdin", "stdout", "stderr").withIndex()) link(dev.resolve(name), "/proc/self/fd/$fd")
        val loader = if (abi == "arm64-v8a") "lib/ld-linux-aarch64.so.1" else "lib64/ld-linux-x86-64.so.2"
        link(fs.resolve(loader), "/opt/native/libnovel_loader.so")
        for ((soname, lib) in mapOf("c.so.6" to "c", "m.so.6" to "m", "dl.so.2" to "dl", "pthread.so.0" to "pthread",
            "rt.so.1" to "rt", "resolv.so.2" to "resolv", "gcc_s.so.1" to "gcc", "stdc++.so.6" to "stdcpp")) {
            link(fs.resolve("lib/lib$soname"), "/opt/native/libnovel_$lib.so")
        }
        link(fs.resolve("usr/local/bin/node"), "/opt/native/libnovel_node.so")
        link(fs.resolve("usr/local/bin/npm"), "/opt/npm/bin/npm-cli.js")
        link(fs.resolve("root/node_modules"), "/$linuxPackage/node_modules")
        check(fs.resolve("bin/sh").setExecutable(true, true))
    }

    fun process(dir: File, args: List<String>): ProcessBuilder {
        check(supported)
        val fs = dir.resolve("rootfs")
        val argv = listOf(launcher.path, "-s", "-r", fs.path, "-b", "/proc:/proc", "-b", "${dir.resolve("devices")}:/dev",
            "-b", "${native.path}:/opt/native:ro", "--", "/usr/local/bin/node") + args
        return ProcessBuilder(argv).directory(fs.resolve("root")).apply {
            environment().apply {
                clear()
                put("HOME", "/root")
                put("PATH", "/usr/local/bin:/usr/bin:/bin")
                put("TMPDIR", "/tmp")
                put("UV_USE_IO_URING", "0")
                put("DSH_TELEMETRY_DISABLED", "1")
                put("WRITING_LINUX", "tawcroot")
                put("npm_config_cache", "/opt/cache")
                put("npm_config_prefix", "/usr/local")
                put("npm_config_update_notifier", "false")
                put("npm_config_fetch_retries", "2")
                put("npm_config_fetch_retry_mintimeout", "1000")
                put("npm_config_ignore_scripts", "true")
                put("npm_config_audit", "false")
                put("npm_config_fund", "false")
                put("npm_config_loglevel", "http")
                put("npm_config_maxsockets", "4")
            }
        }
    }
}
