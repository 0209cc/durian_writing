package com.liulian.writing

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class PreferenceToolsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var library = Library(author = "私密作者", style = "私密偏好", books = listOf(Book(title = "私密书名")))
    private val receipts = mutableListOf<String>()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val paper by lazy { PaperStore(app, scope) }
    private val atmosphere by lazy { AtmosphereStore(app, scope) }
    private val input by lazy { WritingInputStore(app) }

    private fun tools(access: DraftAccess = DraftAccess.Full) = PreferenceTools(
        { library }, { next, receipt -> library = next; receipts.add(receipt) }, access, paper, atmosphere, input,
    )

    private suspend fun PreferenceTools.read() = JSONObject(
        JSONObject(invoke("mcp_get_preferences", JSONObject()) { error("读取不需要确认") }).getString("result")
    )

    private suspend fun PreferenceTools.set(json: String, confirm: suspend (McpApproval) -> Boolean = { error("不应弹窗") }) =
        JSONObject(invoke("mcp_set_preferences", JSONObject(json), confirm))

    @Test
    fun readOnlyReturnsExactlyTheAllowlistAndNoPrivateData() = runBlocking {
        val tool = tools(DraftAccess.Read)
        assertEquals(listOf("mcp_get_preferences", "mcp_set_preferences"), preferenceDefinitions.map { it.getString("name") })
        val schema = preferenceDefinitions.last().getJSONObject("parameters")
        assertFalse(schema.getBoolean("additionalProperties"))
        val fields = schema.getJSONObject("properties")
        val values = tool.read()
        assertEquals(fields.keys().asSequence().toSet(), values.keys().asSequence().toSet())
        assertFalse("私密" in values.toString())
        assertEquals("跟随系统", values.getString("theme"))
        assertEquals("静音", values.getString("sound"))
        assertEquals(18, values.getInt("fontSize"))
        assertTrue(tool.set("""{"fontSize":20}""").has("error"))
        assertTrue(JSONObject(tool.invoke("mcp_get_preferences", JSONObject().put("key", "author")) { false }).has("error"))
        assertTrue(JSONObject(tool.invoke("mcp_unknown", JSONObject()) { false }).has("error"))
        assertTrue(receipts.isEmpty())
        assertEquals(18, library.font)
    }

    @Test
    fun fullUpdatesAndPersistsOnlyRequestedFields() = runBlocking {
        val tool = tools()
        val original = library
        val json = """{"theme":"墨夜","paper":"青竹","motion":"檐雨","reducedMotion":true,"font":"内置宋体",
            "fontSize":26,"sound":"闲时听雨","volume":0,"linePercent":165,"paragraphPercent":120,
            "widthPercent":60,"topDp":64,"belowPercent":70,"indent":false,"doubleBreak":false,
            "spaceRule":"空格转全角","eraseRule":"逐字删除","complete":false}"""
        val receipt = tool.set(json).getString("result")
        assertEquals(receipt, receipts.single())
        assertTrue("跟随系统 → 墨夜" in receipt && "30 → 0" in receipt && "18 → 26" in receipt)
        assertEquals(original.copy(theme = InkTheme.Ink.id, font = 26), library)
        assertEquals(PaperKind.Bamboo, PaperStore(app, this).kind)
        val restored = AtmosphereStore(app, this)
        assertEquals(WritingFace.Serif, restored.face)
        assertEquals(PaperMotion.Rain, restored.motion)
        assertTrue(restored.reduced)
        assertEquals(Ambience.Rainfall, restored.sound)
        assertEquals(0, restored.volume)
        assertEquals(WritingInputStore(app).read(), input.value)
        assertTrue(input.value.dialogue)
        val expected = JSONObject(json)
        val actual = tool.read()
        for (key in expected.keys()) assertEquals(key, expected.get(key), actual.get(key))
        assertTrue("无需修改" in tool.set(json).getString("result"))
        assertEquals(1, receipts.size)
    }

    @Test
    fun rejectWholePatchBeforeApprovalForInvalidValuesOrMissingAssets() = runBlocking {
        val tool = tools(DraftAccess.Ask)
        val original = library
        for (bad in listOf(
            "\"access\":\"Full\"", "\"style\":\"新要求\"", "\"paper\":\"自定义图片\"", "\"strength\":90",
            "\"font\":\"导入字体\"", "\"fontSize\":13", "\"fontSize\":27", "\"linePercent\":151", "\"topDp\":65",
            "\"volume\":101", "\"volume\":-1", "\"volume\":\"50\"", "\"volume\":3.5", "\"volume\":null",
            "\"indent\":\"false\"", "\"motion\":[]", "\"sound\":\"https://example.invalid/sound\"",
        )) assertTrue(bad, tool.set("""{"theme":"墨夜",$bad}""").has("error"))
        assertTrue(tool.set("{}").has("error"))
        assertSame(original, library)
        assertTrue(receipts.isEmpty())
        assertEquals(30, atmosphere.volume)
    }

    @Test
    fun denialAndCancellationDoNotPartiallyApplyOrRetry() = runBlocking {
        val tool = tools(DraftAccess.Ask)
        val json = """{"volume":80,"fontSize":20}"""
        assertTrue(tool.set(json) {
            assertTrue("30 → 80" in it.arguments && "18 → 20" in it.arguments)
            false
        }.has("error"))
        assertTrue(tool.set(json).has("error"))
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            tools(DraftAccess.Ask).set(json) { currentCoroutineContext().cancel(); true }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(receipts.isEmpty())
        assertEquals(30, atmosphere.volume)
        assertEquals(18, library.font)
    }

    @Test
    fun approvalMergesConcurrentUnrelatedEditsButNeverOverwritesConflicts() = runBlocking {
        val tool = tools(DraftAccess.Ask)
        val patch = JSONObject().put("linePercent", 180).put("fontSize", 24)
        val result = tool.invoke("mcp_set_preferences", patch) {
            input.write(input.value.copy(indent = false))
            library = library.copy(style = "刚写入的新要求")
            patch.put("volume", 100)
            true
        }
        assertEquals(receipts.single(), JSONObject(result).getString("result"))
        assertEquals(24, library.font)
        assertEquals("刚写入的新要求", library.style)
        assertEquals(30, atmosphere.volume)
        assertEquals(WritingInput(indent = false, linePercent = 180), input.read())
        assertTrue(tool.set("""{"fontSize":20,"linePercent":155}""") {
            input.write(input.value.copy(linePercent = 170))
            true
        }.has("error"))
        assertEquals(170, input.read().linePercent)
        assertEquals(24, library.font)
        tool.read()
        atmosphere.adjustVolume(15)
        assertTrue(tool.set("""{"volume":40}""").has("error"))
        assertEquals(15, atmosphere.volume)
        assertEquals(1, receipts.size)
    }

    @Test
    fun failedHostGuardLeavesLocalStoresUntouched() = runBlocking {
        val tool = PreferenceTools({ library }, { _, _ -> error("会话已切换") }, DraftAccess.Full, paper, atmosphere, input)
        val failure = runCatching { tool.set("""{"volume":70,"paper":"青竹","indent":false}""") }.exceptionOrNull()
        assertEquals("会话已切换", failure?.message)
        assertEquals(30, atmosphere.volume)
        assertEquals(PaperKind.Xuan, paper.kind)
        assertTrue(input.read().indent)
    }
}
