package com.liulian.writing

import android.os.Build
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONObject

internal const val linuxPackage = "opt/dsh/node_modules/@deepseek-ai/dsh"
internal const val linuxDsh = "/$linuxPackage/lib/bin.js"
internal const val linuxNode = "/opt/node/bin/node"
internal const val ubuntuVersion = "24.04.5"
internal const val nodeVersion = "24.22.3"
internal const val dshVersion = "0.4.0-rc.2"

internal fun File.installedBytes(): Long = Files.walk(toPath()).use { paths ->
    paths.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.sum()
}

internal data class RuntimeLayer(val asset: String, val hash: String, val bytes: Long, val expanded: Long)

internal fun linuxLayers(manifest: JSONObject, abi: String): List<RuntimeLayer> {
    require(abi in listOf("arm64-v8a", "x86_64"))
    require(manifest.getInt("schema") == 3)
    require(manifest.getString("ubuntuVersion") == ubuntuVersion)
    require(manifest.getString("nodeVersion") == nodeVersion && manifest.getString("dshVersion") == dshVersion)
    return listOf("linux", "linux-$abi").map { name ->
        val item = manifest.getJSONObject("layers").getJSONObject(name)
        require(item.getString("asset") == "$name.zip")
        RuntimeLayer("linux/$name.zip", item.getString("sha256"), item.getLong("bytes"), item.getLong("uncompressedBytes"))
            .also { require(it.bytes > 0 && it.expanded > 0 && it.hash.matches(Regex("[a-f0-9]{64}"))) }
    }
}

// 客体内可能有绝对链接，清理时不跟随任何链接，也不修改链接指向的文件。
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
        for (path in listOf("tmp", "proc", "dev", "root")) {
            val folder = fs.resolve(path)
            check(folder.mkdir() || folder.isDirectDirectoryIn(fs))
        }
        val dev = dir.resolve("devices")
        check(dev.mkdir() && dev.resolve("shm").mkdir())
        fun link(dest: File, target: String) = Files.createSymbolicLink(dest.toPath(), File(target).toPath())
        for (name in listOf("null", "zero", "full", "urandom")) link(dev.resolve(name), "/dev/$name")
        link(dev.resolve("random"), "/dev/urandom")
        link(dev.resolve("fd"), "/proc/self/fd")
        for ((fd, name) in listOf("stdin", "stdout", "stderr").withIndex()) link(dev.resolve(name), "/proc/self/fd/$fd")
        link(fs.resolve("root/node_modules"), "../opt/dsh/node_modules")
    }

    fun process(dir: File, args: List<String>): ProcessBuilder {
        check(supported)
        val fs = dir.resolve("rootfs")
        require(fs.isDirectDirectoryIn(dir) && fs.resolve("root").isDirectDirectoryIn(fs))
        require(dir.resolve("devices").isDirectDirectoryIn(dir))
        val argv = listOf(launcher.path, "-s", "-r", fs.path, "-b", "/proc:/proc", "-b", "${dir.resolve("devices")}:/dev", "--") + args
        return ProcessBuilder(argv).directory(fs.resolve("root")).apply {
            environment().apply {
                clear()
                put("HOME", "/root")
                put("PATH", "/opt/node/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
                put("TMPDIR", "/tmp")
                put("LANG", "C.UTF-8")
                put("UV_USE_IO_URING", "0")
                put("NODE_OPTIONS", "--dns-result-order=ipv4first")
                put("DSH_TELEMETRY_DISABLED", "1")
                put("WRITING_LINUX", "tawcroot")
            }
        }
    }
}
