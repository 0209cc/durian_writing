package com.liulian.writing

import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

// Restore after rotation, autosave, rename and delete must observe the same order.
internal val atlasIO = Dispatchers.IO.limitedParallelism(1)
internal data class AtlasShelf(val maps: List<AtlasMap>, val unreadable: Int)

// Neither an imported book id nor a user-entered title becomes a path component.
internal class AtlasStore(filesDir: File, owner: String) {
    private val dir = File(File(filesDir, "atlas"), UUID.nameUUIDFromBytes(owner.toByteArray()).toString())
    private fun file(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(dir, "$id.json")
    }

    fun list(): AtlasShelf {
        if (!dir.exists()) return AtlasShelf(emptyList(), 0)
        val files = dir.listFiles() ?: throw IOException("无法读取图册")
        var unreadable = 0
        val maps = files.filter { it.extension == "json" }.mapNotNull { source ->
            try {
                AtlasMap.decode(source.readText()).also { require(file(it.id) == source) }
            } catch (_: Exception) {
                unreadable++
                null // Isolate a bad document. Never replace it with an empty document.
            }
        }
        return AtlasShelf(maps.sortedByDescending { it.updated }, unreadable)
    }

    fun save(map: AtlasMap) {
        val target = file(map.id)
        check(dir.mkdirs() || dir.isDirectory)
        val temp = File.createTempFile("map-", ".tmp", dir)
        try {
            temp.outputStream().use { out -> out.write(map.encode().toByteArray()); out.fd.sync() }
            Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } finally { temp.delete() }
    }

    fun remove(id: String) { Files.delete(file(id).toPath()) }
}
