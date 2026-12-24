package com.liulian.writing

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ShelfToolsTest {
    private val first = Book(id = "a", title = "山", folder = "草稿", notes = "不公开", chats = listOf(Chat(draft = "旧草稿")))
    private val other = Book(id = "b", title = "海", chapters = listOf(Chapter(title = "序", body = "保密正文")))
    private val old = Book(id = "c", title = "以前删除", trash = true)
    private var library = Library(listOf(first, other, old), daily = mapOf("2026-01-01" to 100L))

    private fun turn() = ShelfTools({ library }) { next, _ -> library = next }

    private fun command(text: String) = requireNotNull(Chat(draft = text).localShelfCommand())

    private fun trash(args: String) = ShelfCommand("mcp_trash_books", JSONObject(args))

    @Test
    fun explicitOnly() {
        assertTrue(command("帮我删除书架所有书籍").args.getBoolean("all"))
        assertEquals("mcp_restore_books", command("请帮我恢复书架！").name)
        assertEquals("山", command("删除《山》").args.getString("title"))
        for (text in listOf("不要删除书架", "如何删除书架？", "举例：帮我删除书架所有书籍", "删除《山》再清空书架")) assertNull(
            Chat(draft = text).localShelfCommand()
        )
        assertNull(Chat(draft = "清空书架", cardIds = listOf("a")).localShelfCommand())
        assertNull(Chat(draft = "清空书架", files = listOf(ChatFile("x.txt", "a"))).localShelfCommand())
    }

    @Test
    fun listAndPrivacy() = runBlocking {
        assertEquals(
            setOf("mcp_list_books", "mcp_trash_books", "mcp_restore_books"),
            shelfDefinitions.map { it.getString("name") }.toSet(),
        )
        val result =
            turn()
                .invoke(
                    command("列出书架"),
                    {
                        assertTrue("发送给模型" in it.notice)
                        true
                    },
                )
                .getString("result")
        val books = JSONObject(result).getJSONArray("books")
        assertEquals(2, books.length())
        assertTrue(books.getJSONObject(0).getBoolean("current"))
        assertFalse(listOf("保密正文", "不公开", "旧草稿", old.title).any { it in result })
        val bin =
            turn()
                .invoke(
                    command("列出回收站"),
                    {
                        fail()
                        false
                    },
                    local = true,
                )
                .getString("result")
        assertTrue(old.title in bin)
        val owner =
            first.withChat(Chat(messages = listOf(Message(false, bin, localOnly = true), Message(true, "普通消息"))))
        val loaded = decodeLibrary(library.select(owner).encode()).book
        assertEquals(listOf("user" to "普通消息"), loaded.eligibleHistory("写作"))
    }

    @Test
    fun denialAndStaleSnapshotNeverWrite() = runBlocking {
        val original = library
        val tool = turn()
        val all = command("帮我删除书架所有书籍")
        assertTrue(
            tool
                .invoke(
                    all,
                    {
                        assertTrue("全部 2 本" in it.tool && "当前作品" in it.arguments)
                        false
                    },
                )
                .has("error")
        )
        assertTrue(
            tool
                .invoke(
                    all,
                    {
                        fail()
                        true
                    },
                )
                .has("error")
        )
        assertSame(original, library)
        assertTrue(
            turn()
                .invoke(
                    all,
                    {
                        library = library.select(other)
                        true
                    },
                )
                .has("error")
        )
        assertEquals(original.select(other), library)
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { turn().invoke(all, { awaitCancellation() }) }
        waiting.cancelAndJoin()
        assertEquals(original.select(other), library)
    }

    @Test
    fun idsAreAtomicAndNamesMustBeUnique() = runBlocking {
        library = library.select(other.copy(title = first.title))
        val original = library
        for (args in
            listOf(
                "{}",
                """{"title":"山"}""",
                """{"ids":["a","c"]}""",
                """{"ids":["a","a"]}""",
                """{"ids":[]}""",
                """{"all":"true"}""",
                """{"all":true,"ids":["a"]}""",
                """{"purge":true}""",
            )) {
            assertTrue(
                turn()
                    .invoke(
                        trash(args),
                        {
                            fail()
                            true
                        },
                    )
                    .has("error")
            )
            assertSame(original, library)
        }
        val tool = turn()
        tool.invoke(trash("""{"ids":["b"]}"""), { true })
        assertEquals(first, library.book)
        assertEquals(old, library.books.single { it.id == old.id })
        assertTrue(
            tool
                .invoke(
                    command("清空书架"),
                    {
                        fail()
                        true
                    },
                )
                .has("error")
        )
    }

    @Test
    fun allAndRestoreAcrossColdLoadPreserveChatsAndDaily() = runBlocking {
        val original = library
        turn().invoke(command("帮我删除书架所有书籍"), { true })
        library = decodeLibrary(library.encode())
        assertTrue(library.book.isShelfWorkspace)
        assertFalse(library.books.any { it.onShelf })
        assertEquals(3, library.books.count { it.trash })
        val workspace = library.book.withChat(Chat(draft = "独立会话"))
        library = library.select(workspace)
        turn()
            .invoke(
                command("清空书架"),
                {
                    fail()
                    true
                },
            )
        turn().invoke(command("恢复《山》"), { true })
        assertEquals(first, library.book)
        assertEquals(workspace, library.books.single { it.isShelfWorkspace })
        turn().invoke(command("恢复书架"), { true })
        assertEquals(original.daily, library.daily)
        assertEquals(listOf(first, old.copy(trash = false), other), library.books.filter { it.onShelf })
        assertEquals(library, decodeLibrary(library.encode()))
    }

    @Test
    fun lastBookAndEditedWorkspaceAreRealAndRecoverable() {
        val sameName = Book(title = "书架助手")
        val empty = Library(listOf(sameName)).moveToTrash(sameName)
        val placeholder = empty.book
        assertTrue(placeholder.isShelfWorkspace)
        assertTrue(parseBook(placeholder.json(local = true), fresh = true).onShelf)
        val written = placeholder.applyAnswer("手稿", "追加正文")
        assertTrue(written.onShelf)
        val restored = empty.select(written).changeShelf(setOf(sameName.id), true)
        assertEquals(listOf(written, sameName), restored.books)
        assertEquals(restored, decodeLibrary(restored.encode()))
    }
}
