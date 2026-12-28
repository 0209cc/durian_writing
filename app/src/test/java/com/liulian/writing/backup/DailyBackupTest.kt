package com.liulian.writing

import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.BaseCursor

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class DailyBackupTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val resolver get() = app.contentResolver
    private val scheduler get() = checkNotNull(app.getSystemService(JobScheduler::class.java))
    private val jobs get() = scheduler.allPendingJobs.filter { it.service.className == DailyBackupJob::class.java.name }
    private val saved get() = File(app.filesDir, "library.json")
    private val day = LocalDate.of(2026, 12, 31)
    private val library = Library(listOf(Book(title = "桥下月")))

    private fun folder(id: String, writable: Boolean = true): Uri {
        val tree = DocumentsContract.buildTreeDocumentUri("test.backup", id)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        shadowOf(resolver).setCursor(root, object : BaseCursor() {
            override fun moveToFirst() = true
            override fun getInt(columnIndex: Int) = if (writable) DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE else 0
            override fun getString(columnIndex: Int) = id
            override fun close() = Unit
        })
        return tree
    }

    @Test
    fun offByDefaultAndReinstatesAMissingJobOnlyWhileEnabled() = runBlocking {
        scheduleDailyBackup(app)
        assertTrue(jobs.isEmpty())
        val tree = folder("书稿")
        selectDailyFolder(app, tree)
        val job = jobs.single()
        assertTrue(job.isPeriodic && job.isPersisted)
        assertTrue(resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission })
        scheduler.cancel(job.id)
        repeat(2) { scheduleDailyBackup(app) }
        assertEquals(job.id, jobs.single().id)
        assertTrue(runCatching { selectDailyFolder(app, folder("只读", false)) }.isFailure)
        assertTrue(dailyBackupUses(app, tree))
        selectDailyFolder(app, null)
        scheduleDailyBackup(app)
        assertTrue(jobs.isEmpty())
        assertTrue(resolver.persistedUriPermissions.none { it.uri == tree })
        assertTrue(app.dailyPrefs().all.isEmpty())
    }

    @Test
    fun switchingFoldersDoesNotRevokeABooksWorkspaceGrant() = runBlocking {
        val shared = folder("共用")
        selectDailyFolder(app, shared)
        app.getSharedPreferences("workspace-folders", Context.MODE_PRIVATE).edit().putString("tree:book", shared.toString()).commit()
        val next = folder("新目录")
        selectDailyFolder(app, next)
        assertTrue(resolver.persistedUriPermissions.any { it.uri == shared })
        assertFalse(dailyBackupUses(app, shared))
        assertTrue(dailyBackupUses(app, next))
    }

    @Test
    fun concurrentRunsProduceOneRestorableSnapshotPerLocalDate() = runBlocking {
        val file = ChatFile("札记.md", "摘录", "excerpt", 32, uid())
        val current = Library(listOf(Book(title = "月", chats = listOf(Chat(files = listOf(file))))))
        saved.writeText(current.encode())
        val tree = folder("归档")
        val names = mutableListOf<String>()
        suspend fun run(date: LocalDate) = runDailyBackup(app, date) { uri, name, bytes ->
            yield()
            assertEquals(tree, uri)
            assertFalse(bytes.decodeToString().contains(checkNotNull(file.sourceId)))
            val copy = LibraryBackup.decode(bytes.inputStream()).library
            assertEquals(file.copy(sourceId = null), copy.book.chat.files.single())
            names += name
        }
        run(day)
        assertTrue(names.isEmpty())
        selectDailyFolder(app, tree)
        coroutineScope { repeat(3) { launch { run(day) } } }
        selectDailyFolder(app, tree)
        run(day)
        run(day.plusDays(1))
        assertEquals(listOf("榴莲写作-自动备份-2026-12-31.llbk", "榴莲写作-自动备份-2027-01-01.llbk"), names)
        assertEquals("2027-01-01", app.dailyPrefs().getString("last", null))
    }

    @Test
    fun skipsMissingCorruptOrUncommittedLibraryWithoutTouchingRecoveryFiles() = runBlocking {
        selectDailyFolder(app, folder("存档"))
        suspend fun checkSkipped() {
            runDailyBackup(app, day) { _, _, _ -> fail("不能导出未提交的书库") }
            assertTrue(app.dailyPrefs().contains("error"))
            assertFalse(app.dailyPrefs().contains("last"))
        }
        checkSkipped()
        saved.writeText("{}")
        checkSkipped()
        val previous = File(saved.path + ".bak").apply { writeText(library.encode()) }
        saved.writeText(library.encode())
        checkSkipped()
        assertEquals(library.encode(), previous.readText())
        assertTrue(saved.isFile)
    }

    @Test
    fun permissionLossAndWriteFailuresStayVisibleAndAllowSameDayRetry() = runBlocking {
        val tree = folder("存档")
        selectDailyFolder(app, tree)
        saved.writeText(library.encode())
        resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runDailyBackup(app, day)
        val prefs = app.dailyPrefs()
        assertTrue(prefs.getString("error", null).orEmpty().contains("授权"))
        assertFalse(prefs.contains("last"))
        selectDailyFolder(app, folder("存档"))
        runDailyBackup(app, day) { _, _, _ -> throw IOException("private path") }
        assertTrue(prefs.getString("error", null).orEmpty().contains("写入失败"))
        assertFalse(prefs.getString("error", null).orEmpty().contains("private path"))
        assertFalse(prefs.contains("last"))
        runDailyBackup(app, day) { _, _, bytes -> assertEquals(library, LibraryBackup.decode(bytes.inputStream()).library) }
        assertFalse(prefs.contains("error"))
        assertEquals(day.toString(), prefs.getString("last", null))
    }
}
