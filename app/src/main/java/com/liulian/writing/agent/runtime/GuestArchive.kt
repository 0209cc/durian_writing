package com.liulian.writing

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal fun guestPath(path: String): String {
    require(path.length in 1..4095 && '\\' !in path && '\u0000' !in path)
    require(path.split('/').none { it.isEmpty() || it == "." || it == ".." })
    return path
}

// 仅接受空的私有 staging/rootfs。两个包都解完且通过摘要检查后才创建链接，
// 因此绝对链接和跨目录相对链接不会被宿主解压器当成写入路径。
internal suspend fun extractGuest(
    root: File, layers: List<RuntimeLayer>, open: (String) -> InputStream, report: (Long) -> Unit,
) {
    check(root.mkdir())
    val links = linkedMapOf<String, String>()
    val directories = mutableSetOf(root)
    fun directory(folder: File) {
        if (!directories.add(folder)) return
        directory(checkNotNull(folder.parentFile))
        check(folder.mkdir())
    }
    val buffer = ByteArray(65536)
    val context = currentCoroutineContext()
    var total = 0L
    var last = 0L
    for (layer in layers) {
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        DigestInputStream(open(layer.asset), digest).use { input ->
            while (true) {
                context.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                bytes += n
            }
        }
        check(bytes == layer.bytes && digest.digest().joinToString("") { "%02x".format(it) } == layer.hash)
        ZipInputStream(open(layer.asset).buffered(buffer.size)).use { zip ->
            check(zip.nextEntry?.name == ".layer.json")
            val metadata = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
            val dirs = metadata.getJSONArray("dirs")
            for (i in 0 until dirs.length()) directory(root.resolve(guestPath(dirs.getString(i))))
            val symlinks = metadata.getJSONObject("links")
            for (name in symlinks.keys()) {
                check(links.put(guestPath(name), symlinks.getString(name)) == null)
                directory(root.resolve(name).parentFile!!)
            }
            val exec = metadata.getJSONArray("executables")
            val executable = (0 until exec.length()).mapTo(hashSetOf()) { guestPath(exec.getString(it)) }
            val limit = total + layer.expanded
            while (true) {
                context.ensureActive()
                val entry = zip.nextEntry ?: break
                val name = guestPath(entry.name)
                val file = root.resolve(name)
                directory(file.parentFile!!)
                check(file.createNewFile())
                file.outputStream().use { output ->
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        total += n
                        check(total <= limit)
                        output.write(buffer, 0, n)
                        if (total - last >= 2_000_000L) {
                            context.ensureActive()
                            report(total)
                            last = total
                        }
                    }
                }
                if (executable.remove(name)) check(file.setExecutable(true, true))
            }
            check(total == limit && executable.isEmpty())
        }
    }
    for ((name, target) in links) {
        context.ensureActive()
        Files.createSymbolicLink(root.resolve(name).toPath(), File(target).toPath())
    }
    report(total)
}
