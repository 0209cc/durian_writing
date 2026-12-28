package com.liulian.writing

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val DAILY_JOB = 120046
private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
private const val SCHEDULE_FAILED = "无法安排自动备份，请重新打开应用或重新选择文件夹。"
private const val ACCESS_FAILED = "文件夹授权已失效，请重新选择备份文件夹。"
private val backupLock = Mutex()

internal fun Context.dailyPrefs() = getSharedPreferences("daily-library-backup", Context.MODE_PRIVATE)
internal fun dailyBackupUses(context: Context, uri: Uri) = context.dailyPrefs().getString("tree", null) == uri.toString()

// 周期任务由系统跨重启保留。按当地日期去重，允许省电延迟、夏令时变化和失败后当日重试。
private fun ensureJob(context: Context): Boolean = runCatching {
    val scheduler = checkNotNull(context.getSystemService(JobScheduler::class.java))
    scheduler.getPendingJob(DAILY_JOB) != null || scheduler.schedule(
        JobInfo.Builder(DAILY_JOB, ComponentName(context, DailyBackupJob::class.java))
            .setPersisted(true).setPeriodic(TimeUnit.HOURS.toMillis(6)).build()
    ) == JobScheduler.RESULT_SUCCESS
}.getOrDefault(false)

internal fun scheduleDailyBackup(context: Context) {
    val prefs = context.dailyPrefs()
    if (!prefs.contains("tree")) return
    if (!ensureJob(context)) prefs.edit().putString("error", SCHEDULE_FAILED).apply()
    else if (prefs.getString("error", null) == SCHEDULE_FAILED) prefs.edit().remove("error").apply()
}

private fun Uri.root() = DocumentsContract.buildDocumentUriUsingTree(this, DocumentsContract.getTreeDocumentId(this))

private fun ContentResolver.hasAccess(tree: Uri) = persistedUriPermissions.any {
    it.uri == tree && it.isReadPermission && it.isWritePermission
}

private fun Context.releaseFolder(tree: Uri) {
    // 持久授权属于整个应用，不能撤销某本书的工作区仍在使用的授权。
    val folders = getSharedPreferences("workspace-folders", Context.MODE_PRIVATE)
    if (!dailyBackupUses(this, tree) && folders.all.none { it.key.startsWith("tree:") && it.value == tree.toString() }) {
        runCatching { contentResolver.releasePersistableUriPermission(tree, ACCESS) }
    }
}

// 与后台写入共用锁；切换或关闭返回后，不会再有任务写入旧目录。
internal suspend fun selectDailyFolder(context: Context, tree: Uri?) = backupLock.withLock {
    val prefs = context.dailyPrefs()
    val old = prefs.getString("tree", null)?.let(Uri::parse)
    if (tree == null) {
        check(prefs.edit().clear().commit())
        context.getSystemService(JobScheduler::class.java)?.cancel(DAILY_JOB)
    } else {
        require(tree.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(tree))
        val resolver = context.contentResolver
        val columns = arrayOf(Document.COLUMN_FLAGS, Document.COLUMN_DISPLAY_NAME)
        val label = checkNotNull(resolver.query(tree.root(), columns, null, null, null)).use {
            check(it.moveToFirst() && it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0)
            it.getString(1)?.take(100)?.takeIf(String::isNotBlank) ?: "所选文件夹"
        }
        try {
            resolver.takePersistableUriPermission(tree, ACCESS)
            if (!resolver.hasAccess(tree)) throw BackupError(ACCESS_FAILED)
            if (!ensureJob(context)) throw BackupError(SCHEDULE_FAILED)
            val editor = prefs.edit().putString("tree", tree.toString()).putString("label", label).remove("error")
            if (tree != old) editor.remove("last")
            check(editor.commit())
        } catch (e: Exception) {
            context.releaseFolder(tree)
            throw e
        }
    }
    if (old != null && old != tree) context.releaseFolder(old)
}

private suspend fun ContentResolver.createBackup(tree: Uri, name: String, bytes: ByteArray) {
    if (!hasAccess(tree)) throw BackupError(ACCESS_FAILED)
    // 仅创建新文件，不查找、覆盖或轮换用户已有的备份。
    val file = checkNotNull(DocumentsContract.createDocument(this, tree.root(), "application/octet-stream", name))
    try {
        checkNotNull(openOutputStream(file, "w")).use { output ->
            var offset = 0
            while (offset < bytes.size) {
                currentCoroutineContext().ensureActive()
                val count = minOf(64 * 1024, bytes.size - offset)
                output.write(bytes, offset, count)
                offset += count
            }
        }
    } catch (e: Exception) {
        runCatching { DocumentsContract.deleteDocument(this, file) }
        throw e
    }
}

internal suspend fun runDailyBackup(
    context: Context,
    today: LocalDate = LocalDate.now(),
    write: suspend (Uri, String, ByteArray) -> Unit = { tree, name, data -> context.contentResolver.createBackup(tree, name, data) },
) = backupLock.withLock {
    val prefs = context.dailyPrefs()
    val tree = prefs.getString("tree", null) ?: return@withLock
    val day = today.toString()
    if (prefs.getString("last", null) == day) return@withLock
    var failure = "无法读取已保存的书库，请检查书稿是否已保存。"
    try {
        val bytes = LibraryBackup.encodeSaved(File(context.filesDir, "library.json"))
        currentCoroutineContext().ensureActive()
        failure = "写入失败，请检查剩余空间或重新选择备份文件夹。"
        write(Uri.parse(tree), "榴莲写作-自动备份-$day.llbk", bytes)
        // 仅在输出流成功关闭后标记成功。失败不会消耗今天的备份机会。
        check(prefs.edit().putString("last", day).remove("error").commit())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val reason = when (e) {
            is SecurityException -> ACCESS_FAILED
            is BackupError -> e.message ?: failure
            else -> failure
        }
        prefs.edit().putString("error", reason).apply()
    }
}

class DailyBackupJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            try {
                withContext(Dispatchers.IO) { runDailyBackup(applicationContext) }
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return dailyPrefs().contains("tree")
    }

    override fun onDestroy() {
        running?.cancel()
        super.onDestroy()
    }
}
