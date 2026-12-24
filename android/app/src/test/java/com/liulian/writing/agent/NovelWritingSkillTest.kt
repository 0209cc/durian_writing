package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NovelWritingSkillTest {
    private fun announced(config: Extensions): List<JSONObject> {
        val local = JSONObject(config.forTurn().attach("""{"system":"test"}""")).getJSONArray("skills")
        return List(local.length()) { local.getJSONObject(it) }
    }

    @Test
    fun alwaysAvailableOutsideTheEditableVault() {
        val fresh = Extensions()
        assertEquals(listOf("伏笔核对", "对白打磨"), fresh.skills.map { it.name })
        assertTrue(novelWritingSkill.valid() && novelWritingSkill.enabled)
        val empty = Extensions.decode(JSONObject("""{"skills":[],"servers":[]}"""))
        for (config in listOf(fresh, empty, fresh.copy(skills = emptyList()))) {
            assertEquals(protectedSkills.map { it.body }, announced(config).map { it.getString("body") })
            assertFalse(novelWritingSkill.name in config.encode())
        }
        val full = Extensions(List(32) { SkillDoc("自定义$it", "简介", "正文$it", true) })
        val restored = Extensions.decode(JSONObject(full.encode()))
        assertEquals(full, restored)
        assertEquals(32 + protectedSkills.size, announced(restored).size)
        assertTrue(polishSkill.enabled && polishSkill.valid())
        assertFalse(restored.nameAvailable(polishSkill.name, -1))
        assertFalse(restored.encode().contains(polishSkill.body))
        assertTrue(File("src/main/assets/inkspire-license.txt").readText().contains("InkSpire Non-Commercial License"))
    }

    @Test
    fun importAndLegacyCollisionCannotShadowTheBuiltIn() {
        val reserved = novelWritingSkill.name
        val imported = importSkill("---\nname: $reserved\ndescription: 旧技能\n---\n我的写法")
        val config =
            Extensions(
                listOf(
                    imported.copy(enabled = true),
                    SkillDoc("$reserved（自定义）", "旧名称", "已有自定义", true),
                    SkillDoc("停用", "不在清单中", "不要泄漏", false),
                ),
                listOf(Connector("资料", "https://example.org")),
            )
        val restored = Extensions.decode(JSONObject(config.encode()))
        assertEquals(config, restored)
        assertFalse(restored.nameAvailable(imported.name, -1))
        assertFalse(restored.nameAvailable(" $reserved ", 0))
        val alias = restored.editableSkills.first().name
        assertFalse(restored.nameAvailable(alias, -1))
        assertTrue(restored.nameAvailable(alias, 0))
        val byName = announced(restored).associate { it.getString("name") to it.getString("body") }
        assertEquals(
            protectedSkills.associate { it.name to it.body } + mapOf(alias to "我的写法", "$reserved（自定义）" to "已有自定义"),
            byName,
        )
        assertEquals(config, Extensions.decode(JSONObject(restored.encode())))
    }

    @Test
    fun quickJsAdvertisesTriggersThenLoadsOnlyTheRequestedBody() = runBlocking {
        for (doc in listOf(novelWritingSkill, polishSkill)) checkSkillCall(doc)
    }

    private suspend fun checkSkillCall(doc: SkillDoc) {
        val source = File("src/main/assets/agent.js").readText()
        val config = Extensions.decode(JSONObject("""{"skills":[],"servers":[]}"""))
        val input = config.forTurn().attach(Book().agentInput(Route(model = "test"), "", "用${doc.name}处理本章，只要正文。"))
        val steps = mutableListOf<String>()
        var round = 0
        val answer =
            runDsh(source, input, { steps += it }) { json ->
                val request = JSONObject(json)
                val messages = request.getJSONArray("messages")
                assertFalse("github.com" in json)
                if (++round == 1) {
                    val tools = request.getJSONArray("tools")
                    val skill =
                        (0 until tools.length())
                            .map { tools.getJSONObject(it).getJSONObject("function") }
                            .single { it.getString("name") == "skill" }
                    val description = skill.getString("description")
                    for (trigger in listOf("拆书", "大纲", "续写", "去 AI 味")) assertTrue(trigger in description)
                    val names =
                        skill
                            .getJSONObject("parameters")
                            .getJSONObject("properties")
                            .getJSONObject("name")
                            .getJSONArray("enum")
                    assertEquals(protectedSkills.size, names.length())
                    assertTrue("朱雀" in description)
                    assertTrue(polishSkill.name in names.toString())
                    assertFalse(polishSkill.body.lineSequence().first() in json)
                    assertEquals(novelWritingSkill.name, names.getString(0))
                    assertFalse("技法卡" in json)
                    """{"choices":[{"finish_reason":"tool_calls","message":{"tool_calls":[{"id":"s1","type":"function","function":{"name":"skill","arguments":"{\"name\":\"${doc.name}\"}"}}]}}]}"""
                } else {
                    val reply = messages.getJSONObject(messages.length() - 1)
                    assertEquals("tool", reply.getString("role"))
                    assertEquals("s1", reply.getString("tool_call_id"))
                    assertEquals(doc.body, JSONObject(reply.getString("content")).getString("instructions"))
                    """{"choices":[{"finish_reason":"stop","message":{"content":"雨停了。"}}]}"""
                }
            }
        assertEquals(2, round)
        assertEquals(listOf("使用技能 · ${doc.name}"), steps)
        assertEquals("雨停了。", answer)
    }
}
