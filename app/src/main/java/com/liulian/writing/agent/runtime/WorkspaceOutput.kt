package com.liulian.writing

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.*
import java.io.File
import java.util.UUID

private const val grants = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
private const val privateLabel = "应用内 · 本书工作区"

// 只接收引擎最终提交的文件。目录授权属于本机用户，不从作品、对话或模型参数读取。
internal class WorkspaceOutput(private val app: Context) {
    private val prefs = app.getSharedPreferences("workspace-folders", Context.MODE_PRIVATE)
    private val resolver get() = app.contentResolver
    private var revision by mutableIntStateOf(0)
    private fun tree(id: String) = prefs.getString("tree:$id", null)?.let(Uri::parse)
    fun label(id: String): String {
        revision
        return prefs.getString("label:$id", null) ?: privateLabel
    }
    fun custom(id: String): Boolean {
        revision
        return tree(id) != null
    }

    private fun Uri.rootDocument() = DocumentsContract.buildDocumentUriUsingTree(this, DocumentsContract.getTreeDocumentId(this))

    @Synchronized
    fun select(id: String, uri: Uri?) {
        val old = tree(id)
        val name = uri?.let {
            require(it.scheme == "content" && DocumentsContract.isTreeUri(it))
            val doc = it.rootDocument()
            val flags = DocumentsContract.Document.COLUMN_FLAGS
            val canCreate = DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE
            check(resolver.query(doc, arrayOf(flags), null, null, null)?.use { c ->
                c.moveToFirst() && c.getInt(0) and canCreate != 0
            } == true)
            val title = resolver.documentName(doc)?.takeIf(String::isNotBlank) ?: "所选文件夹"
            resolver.takePersistableUriPermission(it, grants)
            title.take(100)
        }
        check(prefs.edit().putString("tree:$id", uri?.toString()).putString("label:$id", name).commit())
        revision++
        if (old != null && old != uri && !dailyBackupUses(app, old) &&
            prefs.all.none { it.key.startsWith("tree:") && it.value == old.toString() }) {
            runCatching { resolver.releasePersistableUriPermission(old, grants) }
        }
    }

    // 使用固定形状的目录名，书名和导入的 ID 永远不能成为相对路径。
    internal fun folder(id: String) = File(app.filesDir, "workspace/${UUID.nameUUIDFromBytes(id.toByteArray())}")
    private fun local(id: String, file: ChatFile) {
        val dir = folder(id)
        check(dir.mkdirs() || dir.isDirectory)
        val stem = file.name.substringBeforeLast('.')
        val ext = file.name.substringAfterLast('.')
        for (i in 0..9999) {
            val target = File(dir, if (i == 0) file.name else "$stem ($i).$ext")
            if (!target.createNewFile()) continue
            try {
                target.outputStream().use { it.write(file.text.toByteArray()); it.fd.sync() }
            } catch (e: Exception) {
                target.delete()
                throw e
            }
            return
        }
        error("同名文件过多")
    }

    private fun external(uri: Uri, file: ChatFile) {
        val type = when (file.name.substringAfterLast('.').lowercase()) {
            "md" -> "text/markdown"
            "json" -> "application/json"
            "csv" -> "text/csv"
            else -> "text/plain"
        }
        // 只新建，不查找或覆盖用户已有的同名文档。
        val dest = checkNotNull(DocumentsContract.createDocument(resolver, uri.rootDocument(), type, file.name))
        try {
            checkNotNull(resolver.openOutputStream(dest, "w")).use { it.write(file.text.toByteArray()) }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, dest) }
            throw e
        }
    }

    fun publish(id: String, files: List<ChatFile>): String {
        val uri = tree(id)
        var failed = 0
        var fallback = 0
        for (file in files) {
            if (file.kind != "inline") { failed++; continue }
            if (uri != null && runCatching { external(uri, file) }.isSuccess) continue
            if (runCatching { local(id, file) }.isFailure) failed++ else if (uri != null) fallback++
        }
        return when {
            failed > 0 -> "$failed 个文件未能写入工作区，请从对话另存"
            fallback > 0 -> "所选目录不可用，$fallback 个文件已转存应用内工作区"
            else -> "已保存 ${files.size} 个文件到${if (uri == null) "应用内工作区" else "工作区所选目录"}"
        }
    }
}
