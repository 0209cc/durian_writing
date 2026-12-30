package com.liulian.writing

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BookEditToolsTest {
    private val chapter = Chapter(title = "第一章", body = "　　雾涌。\n\n灯明，灯灭。", memoTitle = "线索", memoInk = 2)
    private val base = Book(chapters = listOf(chapter))
    private var book = base
    private val receipts = mutableListOf<String>()
    private fun desk(access: DraftAccess = DraftAccess.Full) = AgentDesk(book, { book }, {}, {}, { next, receipt ->
        book = Library(listOf(book)).recordEdit(next).book
        receipts += receipt
    }, access) { error("不应委派") }

    private suspend fun AgentDesk.call(tool: String, args: JSONObject) =
        JSONObject(invoke(tool, args) { error("不应弹窗") })

    private suspend fun AgentDesk.read(target: String, id: String? = null) =
        call("mcp_read_book", JSONObject().put("target", target).put("id", id)).getJSONObject("result")

    private fun edit(mode: String, text: String) = JSONObject().put("mode", mode).put("text", text)
    private fun material(kind: String, text: String) = JSONObject().put("kind", kind).put("text", text)

    @Test fun catalogUsesLivePositionsAndKeepsTheEditorOnTheSameDraft() = runBlocking {
        val later = Chapter(title = "第二章", body = "不可见原稿", summary = "不可见摘要")
        book = base.copy(chapters = listOf(chapter, later))
        val desk = desk()
        val page = JSONObject().put("target", "目录").put("limit", 1)
        val first = desk.call("mcp_read_book", page).getJSONObject("result")
        val second = desk.call("mcp_read_book", page.put("offset", first.getInt("next"))).getJSONObject("result")
        val item = second.getJSONArray("items").getJSONObject(0)
        assertEquals(2, item.getInt("chapter"))
        assertEquals(later.id, item.getString("id"))
        assertFalse("不可见" in second.toString())
        val move = JSONObject().put("mode", "移动").put("chapter", 2).put("id", later.id).put("position", 1)
        assertTrue(desk.call("mcp_write_catalog", move).has("result"))
        assertTrue(desk.call("mcp_write_catalog", move).has("error"))
        val add = JSONObject().put("mode", "新增").put("title", "序章").put("position", 1)
        assertTrue(desk.call("mcp_write_catalog", add).has("result"))
        val append = JSONObject().put("mode", "新增").put("title", "尾声")
        assertTrue(desk.call("mcp_write_catalog", append).has("result"))
        assertTrue(desk.call("mcp_write_catalog", append).has("error"))
        assertEquals(3, desk.read("目录").getInt("current"))
        assertEquals(listOf("序章", "第二章", "第一章", "尾声"), book.chapters.map { it.title })
        assertEquals(chapter, book.chapter)
        assertEquals(later, book.chapters[1])
        assertTrue(book.chapters.first().body.isEmpty() && book.chapters.last().body.isEmpty())
        assertEquals(3, receipts.size)
    }

    @Test fun invalidLockedDeniedAndStaleCatalogEditsDoNotWrite() = runBlocking {
        val later = Chapter(title = "第二章")
        book = base.copy(chapters = listOf(chapter, later))
        val rename = JSONObject().put("mode", "改名").put("chapter", 2).put("id", later.id).put("title", "第二章 风起")
        val desk = desk(DraftAccess.Ask)
        for ((field, bad) in listOf("chapter" to 1, "chapter" to 2.5, "id" to chapter.id, "title" to "第二章" + "风".repeat(117),
                "title" to "多\n行", "text" to "不能改正文")) {
            assertTrue(desk.call("mcp_write_catalog", JSONObject(rename.toString()).put(field, bad)).has("error"))
        }
        assertTrue(this@BookEditToolsTest.desk(DraftAccess.Read).call("mcp_write_catalog", rename).has("error"))
        assertTrue(JSONObject(desk.invoke("mcp_write_catalog", rename) { false }).has("error"))
        assertTrue(desk.call("mcp_write_catalog", rename).has("error"))
        val stale = this@BookEditToolsTest.desk()
        book = book.copy(chapters = listOf(chapter, later.copy(title = "第二章 手工改名")))
        assertTrue(stale.call("mcp_write_catalog", rename).has("error"))
        book = book.copy(chapters = listOf(chapter, later.copy(finalized = true)))
        assertTrue(this@BookEditToolsTest.desk().call("mcp_write_catalog", rename).has("error"))
        assertTrue(receipts.isEmpty())
    }

    @Test fun profileIsAtomicAndOnlyExposesTheCoverLabel() = runBlocking {
        book = base.copy(coverImage = "原图数据")
        val desk = desk()
        val profile = desk.read("作品信息")
        assertEquals("自选图片", profile.getString("cover"))
        assertFalse("原图数据" in profile.toString())
        val edit = JSONObject().put("title", "江上灯").put("blurb", "一夜渡江。")
        for ((field, bad) in listOf("cover" to "无此样式", "image" to "https://example.org/a.jpg", "image" to "旧图.jpg",
                "title" to "长".repeat(51), "blurb" to "风".repeat(1001), "coverImage" to "自带数据")) {
            assertTrue(desk.call("mcp_write_profile", JSONObject(edit.toString()).put(field, bad)).has("error"))
        }
        assertTrue(this@BookEditToolsTest.desk(DraftAccess.Read).call("mcp_write_profile", edit).has("error"))
        assertTrue(receipts.isEmpty())
        edit.put("cover", "竹影疏窗")
        assertTrue(desk.call("mcp_write_profile", edit).has("result"))
        val saved = decodeLibrary(Library(listOf(book)).encode()).book
        assertEquals("江上灯", saved.title)
        assertEquals("一夜渡江。", saved.blurb)
        assertEquals(2, saved.cover)
        assertEquals("", saved.coverImage)
        assertEquals("竹影疏窗", desk.read("作品信息").getString("cover"))
        assertTrue(desk.call("mcp_write_profile", JSONObject().put("blurb", "")).has("result"))
        assertEquals(saved.copy(blurb = ""), book)
        book = book.copy(coverImage = "作者刚换的图片")
        assertTrue(desk.call("mcp_write_profile", edit).has("error"))
        assertEquals(2, receipts.size)
    }

    @Test fun readsLiveDraftAndChainsWritesWithSeparateBackups() = runBlocking {
        val desk = desk()
        val patch = edit("局部替换", "雾散。").put("oldText", "雾涌。")
        assertTrue(desk.call("mcp_write_book", patch).has("result"))
        val changed = "　　雾散。\n\n灯明，灯灭。"
        assertEquals(changed, desk.read("正文").getString("text"))
        val append = edit("追加正文", "风停。")
        assertTrue(desk.call("mcp_write_book", append).has("result"))
        assertTrue(desk.call("mcp_write_book", append).has("error"))
        assertEquals(listOf(changed, chapter.body), book.chapter.revision.versions.map { it.body })
        assertEquals("$changed\n\n风停。", book.chapter.body)
        assertTrue(desk.call("mcp_write_book", edit("保存章纲", "离船")).has("result"))
        assertTrue(desk.call("mcp_write_book", edit("保存章节便签", "查灯")).has("result"))
        assertEquals("离船", desk.read("章纲").getString("text"))
        assertEquals("查灯", desk.read("章节便签").getString("text"))
        assertEquals("线索", book.chapter.memoTitle)
        assertEquals(2, book.chapter.memoInk)
        assertEquals(4, receipts.size)
    }

    @Test fun updatingThePlotLeavesChapterPlansAndOutlineIntact() = runBlocking {
        val desk = desk()
        assertTrue(desk.call("mcp_write_book", edit("保存架构", "三幕")).has("result"))
        assertTrue(desk.call("mcp_write_book", edit("保存章纲", "启程")).has("result"))
        assertTrue(desk.call("mcp_write_book", edit("保存情节", "取信后离岛")).has("result"))
        assertEquals("取信后离岛", desk.read("情节").getString("text"))
        assertEquals("三幕", desk.read("架构").getString("text"))
        assertEquals("启程", desk.read("章纲").getString("text"))
    }

    @Test fun ambiguousMissingAndFinalizedReplacementsCannotWrite() = runBlocking {
        val desk = desk()
        for (old in listOf("灯", "船", "", chapter.body)) {
            assertTrue(desk.call("mcp_write_book", edit("局部替换", "").put("oldText", old)).has("error"))
        }
        book = base.copy(chapters = listOf(chapter.copy(finalized = true)))
        val locked = this@BookEditToolsTest.desk()
        for (mode in listOf("追加正文", "局部替换", "替换正文")) {
            val args = edit(mode, "霜落")
            if (mode == "局部替换") args.put("oldText", "雾涌")
            assertTrue(locked.call("mcp_write_book", args).has("error"))
        }
        assertTrue(receipts.isEmpty())
    }

    @Test fun readOnlyAccessReturnsLatestPagesAndFullAccessCannotClobberEdits() = runBlocking {
        val reader = desk(DraftAccess.Read)
        val editor = desk()
        book = base.copy(chapters = listOf(chapter.copy(body = "😀新稿")))
        val args = JSONObject().put("target", "正文").put("limit", 1)
        val first = reader.call("mcp_read_book", args).getJSONObject("result")
        assertEquals("😀", first.getString("text"))
        assertEquals(2, first.getInt("next"))
        assertEquals("😀新稿", reader.read("正文").getString("text"))
        assertTrue(editor.call("mcp_write_book", edit("替换正文", "覆盖")).has("error"))
        assertTrue(reader.call("mcp_write_material", material("便签", "记录").put("title", "灵感")).has("error"))
        assertTrue(agentDefinitionsFor(DraftAccess.Read).none { it.getString("name").startsWith("mcp_write_") })
        assertFalse(agentDefinitionsFor(DraftAccess.Ask).toString().contains("局部替换"))
        assertTrue(agentDefinitionsFor(DraftAccess.Full).toString().contains("局部替换"))
        book = book.withChat(Chat())
        assertTrue(reader.call("mcp_read_book", args).has("error"))
        assertTrue(receipts.isEmpty())
    }

    @Test fun editsPreserveIdentityAndPrivateMetadata() = runBlocking {
        val profile = CharacterProfile("女", "私密头像", ink = 2)
        val card = WritingCard(CardKind.Character, "小叶", "旅客", profile = profile)
        val memo = LooseMemo(title = "暗号", text = "旧设", ink = 3)
        book = base.copy(cards = listOf(card), memos = listOf(memo))
        val desk = desk()
        val list = desk.read("卡片").getJSONArray("items")
        assertEquals(card.id, list.getJSONObject(0).getString("id"))
        assertFalse(desk.read("卡片", card.id).toString().contains("私密头像"))
        assertTrue(desk.call("mcp_write_material", material("角色", "船长").put("id", card.id)).has("result"))
        assertEquals(card.copy(body = "船长"), book.cards.single())
        assertTrue(desk.call("mcp_write_material", material("便签", "三短一长").put("id", memo.id)).has("result"))
        assertEquals(memo.copy(text = "三短一长"), book.memos.single())
        for (kind in listOf("角色", "伏笔", "情节", "大纲", "便签", "文字素材")) {
            val create = material(kind, "新内容").put("title", "新$kind")
            assertTrue(desk.call("mcp_write_material", create).has("result"))
            assertTrue(desk.call("mcp_write_material", create).has("error"))
            val target = if (kind == "便签" || kind == "文字素材") kind else "卡片"
            val id = desk.read(target).getJSONArray("items").getJSONObject(0).getString("id")
            assertEquals("新内容", desk.read(target, id).getString("text"))
        }
        assertEquals(chapter.id, book.story.knowledge.single().chapterId)
        assertTrue(desk.call("mcp_write_material", material("提示词", "无权限").put("title", "提示")).has("error"))
    }

    @Test fun creatingAnotherChapterNeverUnlocksFutureKnowledgeOrReferenceBooks() = runBlocking {
        val later = Chapter(title = "后文", body = "不能发送")
        val hidden = Knowledge("后文线索", "真相", later.id)
        val reference = Knowledge("第一节", "参考", sourceTitle = "参考小说")
        book = base.copy(chapters = listOf(chapter, later), story = Story(knowledge = listOf(hidden, reference)))
        val desk = desk()
        assertTrue(desk.call("mcp_write_book", edit("新建章节", "新章开头")).has("result"))
        assertEquals("新章开头", desk.read("正文").getString("text"))
        assertEquals(0, desk.read("文字素材").getInt("total"))
        for (item in listOf(hidden, reference)) {
            assertTrue(desk.call("mcp_write_material", material("文字素材", "覆盖").put("id", item.id)).has("error"))
        }
        assertEquals(listOf(hidden, reference), book.story.knowledge)
    }

    @Test fun askChecksEveryChangeAndRevalidatesAfterConfirmation() = runBlocking {
        val desk = desk(DraftAccess.Ask)
        var approvals = 0
        assertTrue(desk.call("mcp_write_book", edit("局部替换", "雨落").put("oldText", "雾涌")).has("error"))
        for (kind in listOf("大纲", "便签", "文字素材")) {
            val response = desk.invoke("mcp_write_material", material(kind, "线索").put("title", "标题")) {
                approvals++
                assertEquals("线索", it.arguments)
                if (kind == "文字素材") book = book.copy(notes = "手工改动")
                true
            }
            assertEquals(kind == "文字素材", JSONObject(response).has("error"))
        }
        assertEquals(3, approvals)
        assertEquals(2, receipts.size)
        assertEquals("手工改动", book.notes)
        assertTrue(book.story.knowledge.isEmpty())
    }
}
