package com.liulian.writing

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import kotlinx.coroutines.Dispatchers

// 旋转屏幕后恢复地图要和自动保存及改名和删除按顺序执行
internal val atlasIO = Dispatchers.IO.limitedParallelism(1)

internal data class AtlasShelf(val maps: List<AtlasMap>, val unreadable: Int)

// 文件路径不用导入作品的编号或用户填写的标题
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
        val maps =
            files
                .filter { it.extension == "json" }
                .mapNotNull { source ->
                    try {
                        AtlasMap.decode(source.readText()).also { require(file(it.id) == source) }
                    } catch (_: Exception) {
                        unreadable++
                        null // 跳过损坏的地图而不用空白地图覆盖它
                    }
                }
        return AtlasShelf(maps.sortedByDescending { it.updated }, unreadable)
    }

    fun save(map: AtlasMap) {
        val target = file(map.id)
        check(dir.mkdirs() || dir.isDirectory)
        val temp = File.createTempFile("map-", ".tmp", dir)
        try {
            temp.outputStream().use { out ->
                out.write(map.encode().toByteArray())
                out.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
    }

    fun remove(id: String) {
        Files.delete(file(id).toPath())
    }
}
