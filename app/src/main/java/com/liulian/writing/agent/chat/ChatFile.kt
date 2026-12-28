package com.liulian.writing

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_ATTACHMENT_BYTES = 32L * 1024 * 1024
internal const val MAX_ATTACHMENT_CHARS = 120_000
private val unsafeName = Regex("""[\\/:*?"<>|\x00-\x1f\x7f\u202a-\u202e\u2066-\u2069]""")
private val outputName = Regex(""".{1,74}\.(txt|md|csv|json)""", RegexOption.IGNORE_CASE)
private val localId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

internal class AttachmentException(message: String) : IOException(message)

/** 书库只内嵌旧版文本或助手输出而用户选的原文件单独存放 */
data class ChatFile(
    val name: String,
    val text: String,
    val kind: String = "inline",
    val bytes: Long = 0,
    val sourceId: String? = null,
) {
    init {
        require(name.isNotBlank() && name == name.trim() && !name.startsWith('.') && !unsafeName.containsMatchIn(name))
        require(text.length <= MAX_ATTACHMENT_CHARS && '\u0000' !in text)
        require(sourceId == null || localId.matches(sourceId))
        require(bytes in 0..MAX_ATTACHMENT_BYTES)
        when (kind) {
            "inline" -> require(name.matches(outputName) && text.isNotBlank() && sourceId == null && bytes == 0L)
            "text",
            "excerpt",
            "document" -> require(name.length <= 128 && text.isNotBlank())
            "image",
            "video",
            "pdf",
            "binary" -> require(name.length <= 128 && text.isEmpty())
            else -> throw IllegalArgumentException("未知附件类别")
        }
    }

    internal val visual
        get() = kind == "image" || kind == "video" || kind == "pdf"

    internal val canSave
        get() = kind == "inline" || sourceId != null

    internal val scope: String
        get() =
            when {
                visual && sourceId == null -> "备份不含原件，仅文件信息；请重新添加原件"
                kind == "image" -> "缩放图片 1 张（动图仅首帧）"
                kind == "video" -> "视频抽样最多 4 帧，不含声音和连续动作"
                kind == "pdf" -> "PDF 前 4 页以内的缩略图，不读取其余页面"
                kind == "binary" -> "未识别或暂不支持，仅文件信息，无法读取内容"
                kind == "document" -> "文档提取片段 ${text.length} 字符，可能不完整，不含图表与格式"
                kind == "excerpt" -> "仅前 ${text.length} 字符，已截断"
                else -> "文本 ${text.length} 字符"
            }

    internal val summary
        get() = if (kind == "inline") scope else "$bytes 字节 · $scope"

    override fun toString() = "ChatFile($kind, ${text.length} chars)"
}

// 保存附件和发送给引擎时使用不同的格式
// 不能凭导入的备份或引擎返回的数据或文件名恢复设备访问权限
internal fun List<ChatFile>.fileArray(local: Boolean = false) =
    JSONArray().also { rows ->
        forEach { file ->
            val row = JSONObject().put("name", file.name).put("text", file.text)
            if (file.kind != "inline") row.put("kind", file.kind).put("bytes", file.bytes)
            if (local && file.sourceId != null) row.put("sourceId", file.sourceId)
            rows.put(row)
        }
    }

internal fun List<ChatFile>.agentFiles() =
    JSONArray().also { rows ->
        forEach { file ->
            rows.put(JSONObject().put("name", file.name).put("text", file.text.ifEmpty { file.summary }))
        }
    }

internal fun JSONObject.asChatFile() = ChatFile(getString("name"), getString("text"))

internal fun JSONObject.chatFiles(trusted: Boolean = false): List<ChatFile> {
    val rows = optJSONArray("files") ?: return emptyList()
    require(rows.length() <= 4)
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        if (!row.has("kind")) row.asChatFile()
        else
            ChatFile(
                row.getString("name"),
                row.getString("text"),
                row.getString("kind"),
                row.getLong("bytes"),
                if (trusted) row.optString("sourceId").takeIf { localId.matches(it) } else null,
            )
    }
}

private val Context.attachmentDir
    get() = File(noBackupFilesDir, "chat-attachments").also {
        // 系统提供的应用目录可能有别名，只拒绝我们自己管理的目录和 UUID 文件上的链接。
        if (Files.isSymbolicLink(it.toPath())) throw AttachmentException("附件目录不可用")
    }

internal fun Context.original(file: ChatFile): File {
    val id = file.sourceId ?: throw AttachmentException("备份不含「${file.name}」原件，请重新添加")
    val src = File(attachmentDir, id)
    if (Files.isSymbolicLink(src.toPath())) throw AttachmentException("附件路径不可用，请重新添加")
    if (!src.isFile) throw AttachmentException("找不到「${file.name}」，请重新添加")
    if (!src.canRead() || src.length() != file.bytes) throw AttachmentException("「${file.name}」不可读或不完整，请重新添加")
    return src
}

/** 启动时在选文件前清理附件并保留草稿和历史记录以及回收站仍在用的副本 */
internal fun Context.pruneAttachments(library: Library) {
    val keep = hashSetOf<String>()
    for (book in library.books) for (chat in book.chats) {
        chat.files.mapNotNullTo(keep) { it.sourceId }
        chat.messages.forEach { message -> message.files.mapNotNullTo(keep) { it.sourceId } }
    }
    attachmentDir.listFiles()?.forEach { if (it.isFile && it.name.matches(localId) && it.name !in keep) it.delete() }
}

internal fun InputStream.copyAttachment(out: OutputStream, limit: Long = MAX_ATTACHMENT_BYTES): Long {
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) return total
        total += count
        if (total > limit) throw AttachmentException("附件过大，每个文件最多 32 MB")
        out.write(buffer, 0, count)
    }
}

internal fun Context.readAttachment(uri: Uri): ChatFile {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val resolver = contentResolver
    val display = resolver.documentName(uri).orEmpty()
    val name =
        display
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(unsafeName, "_")
            .trim()
            .trimStart('.')
            .trim()
            .takeLast(128)
            .trimStart('.', ' ')
            .ifBlank { "附件" }
    val mime = resolver.getType(uri).orEmpty().lowercase()
    val dir = attachmentDir
    check(dir.isDirectory || dir.mkdirs())
    val target = File(dir, UUID.randomUUID().toString())
    check(target.createNewFile())
    try {
        checkNotNull(resolver.openInputStream(uri)).use { input ->
            target.outputStream().use { input.copyAttachment(it) }
        }
        return inspectAttachment(target, name, mime).also { original(it) }
    } catch (e: Exception) {
        target.delete()
        throw e
    }
}

internal fun Context.saveAttachment(file: ChatFile, uri: Uri) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    // 清空目标文件前先确认能打开原件以免把说明文字当成文件导出
    val source = if (file.kind == "inline") file.text.byteInputStream() else original(file).inputStream()
    source.use { input -> checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { input.copyAttachment(it) } }
}
