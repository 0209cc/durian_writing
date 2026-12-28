package com.liulian.writing

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

internal class BackupError(message: String) : IOException(message)

internal data class BackupPreview(val library: Library, val created: Long) {
    // 本机的工作区权限、地图等按作品编号存放，不能凭外来编号继承。章节编号仅在作品内部引用。
    fun forRestore(): Library = library.copy(books = library.books.map { it.copy(id = uid()) })
}

/** 只封装书库快照，不扫描应用目录。摘要用于检测损坏，不代表来源可信，也不是加密。 */
internal object LibraryBackup {
    private const val MAGIC = 0x4c4c424b // LLBK
    private const val VERSION = 1
    private const val HEADER = 4 + 4 + 8 + 4
    private const val DIGEST = 32
    private const val MAX_BYTES = 32 * 1024 * 1024
    private const val TOO_LARGE = "书库备份超过 32 MB，请先分书导出。"

    private fun List<ChatFile>.portable() = map { it.copy(sourceId = null) }

    private fun Library.portable() = copy(books = books.map { book ->
        book.copy(chats = book.chats.map { chat ->
            chat.copy(files = chat.files.portable(), messages = chat.messages.map {
                it.copy(files = it.files.portable(), details = emptyList())
            })
        })
    })

    // 不调用 AtomicFile.openRead：它可能回滚写入中的 .bak 或删除 .new。只读取已经提交的主文件。
    fun encodeSaved(file: File): ByteArray {
        val pending = File(file.path + ".bak")
        check(file.isFile && !pending.exists())
        if (file.length() > MAX_BYTES) throw BackupError(TOO_LARGE)
        val text = file.inputStream().use { stream ->
            if (stream.channel.size() > MAX_BYTES) throw BackupError(TOO_LARGE)
            stream.readBytes().decodeToString(throwOnInvalidSequence = true)
        }
        check(!pending.exists())
        checkJson(text, local = true)
        return encode(decodeLibrary(text))
    }

    fun encode(library: Library): ByteArray {
        val snapshot = library.portable()
        validate(snapshot)
        val text = snapshot.encode()
        if (text.length > MAX_BYTES) throw BackupError(TOO_LARGE)
        val payload = text.encodeToByteArray(throwOnInvalidSequence = true)
        if (payload.size > MAX_BYTES) throw BackupError(TOO_LARGE)
        checkJson(text)
        val out = ByteBuffer.allocate(HEADER + payload.size + DIGEST)
        out.putInt(MAGIC).putInt(VERSION).putLong(System.currentTimeMillis()).putInt(payload.size).put(payload)
        val hash = MessageDigest.getInstance("SHA-256")
        hash.update(out.array(), 0, out.position())
        out.put(hash.digest())
        return out.array()
    }

    fun decode(input: InputStream): BackupPreview {
        val stream = DataInputStream(input.buffered())
        val header = ByteArray(HEADER).also { stream.readFully(it) }
        val fields = ByteBuffer.wrap(header)
        if (fields.int != MAGIC) throw BackupError("请选择榴莲写作的书库备份文件。")
        if (fields.int != VERSION) throw BackupError("不支持此备份版本，请检查应用版本。")
        val created = fields.long
        val size = fields.int
        if (size > MAX_BYTES) throw BackupError(TOO_LARGE)
        require(created > 0 && size > 0)
        val payload = ByteArray(size).also { stream.readFully(it) }
        val digest = ByteArray(DIGEST).also { stream.readFully(it) }
        val hash = MessageDigest.getInstance("SHA-256").apply { update(header) }
        require(stream.read() == -1 && MessageDigest.isEqual(digest, hash.digest(payload)))
        val text = payload.decodeToString(throwOnInvalidSequence = true)
        checkJson(text)
        val library = decodeLibrary(text)
        validate(library)
        return BackupPreview(library, created)
    }

    // 本机旧书库允许缺省字段并自动补空章节。外部备份须先严格检查，不能把缺稿当作空稿。
    private fun checkJson(text: String, local: Boolean = false) {
        val reader = JsonReader(text.reader()).apply { strictness = Strictness.STRICT }
        var remaining = 600_000
        fun visit(field: String, depth: Int) {
            require(depth <= 32 && --remaining >= 0)
            val token = reader.peek()
            when (field) {
                "books", "chapters", "chats", "removed", "messages", "versions" -> require(token == JsonToken.BEGIN_ARRAY)
                "chapter", "story", "revision" -> require(token == JsonToken.BEGIN_OBJECT)
                "body", "title", "id" -> require(token == JsonToken.STRING)
                "sourceId" -> if (!local) throw BackupError("备份包含本机附件引用，已拒绝恢复。")
            }
            when (token) {
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    if (field == "books" || field == "chapters" || field == "chats") require(reader.hasNext())
                    while (reader.hasNext()) visit("$field[]", depth + 1)
                    reader.endArray()
                }
                JsonToken.BEGIN_OBJECT -> {
                    reader.beginObject()
                    val keys = hashSetOf<String>()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        require(keys.add(key))
                        visit(key, depth + 1)
                    }
                    reader.endObject()
                    when (field) {
                        "root" -> require(keys.containsAll(listOf("version", "books", "prompts")))
                        "books[]" -> require(keys.containsAll(listOf("chapters", "chats", "story", "removed")))
                        "chapters[]", "chapter" -> require(keys.containsAll(listOf("body", "revision")))
                        "revision" -> require("versions" in keys && "notes" in keys)
                    }
                }
                JsonToken.STRING, JsonToken.NUMBER, JsonToken.BOOLEAN, JsonToken.NULL -> reader.skipValue()
                else -> error("无效的书库结构")
            }
        }
        visit("root", 0)
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }

    private fun validate(library: Library) {
        fun ids(values: List<String>) {
            require(values.all { id -> id.isNotBlank() && id.length <= 128 && id.none { it.isISOControl() || it in "/\\:" } && id != "." && id != ".." })
            require(values.distinct().size == values.size)
        }
        require(library.books.isNotEmpty() && !library.book.trash)
        ids(library.books.map { it.id })
        for (book in library.books) {
            require(book.current in book.chapters.indices && book.chats.isNotEmpty())
            ids(book.chapters.map { it.id } + book.removed.map { it.chapter.id })
            ids(book.chats.map { it.id })
            ids(book.cards.map { it.id } + library.prompts.map { it.id })
            ids(book.images.map { it.id })
            ids(book.memos.map { it.id })
        }
    }
}
