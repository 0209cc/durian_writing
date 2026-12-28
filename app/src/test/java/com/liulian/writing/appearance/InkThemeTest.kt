package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class InkThemeTest {
    @Test
    fun oldAndNewThemeIdsSurviveLibraryRoundTrip() {
        val names = listOf("跟随系统", "纸白", "墨夜", "竹青", "杏笺", "霁蓝", "星夜")
        names.forEachIndexed { id, label ->
            val restored = decodeLibrary(Library(theme = id).encode())
            assertEquals(id, restored.theme)
            assertEquals(label, InkTheme.fromId(restored.theme).label)
        }
        val json = JSONObject(Library().encode())
        json.remove("theme")
        assertEquals(0, decodeLibrary(json.toString()).theme)
        for (bad in listOf(-1, 777)) assertEquals(0, decodeLibrary(json.put("theme", bad).toString()).theme)
    }

    @Test
    fun onlyFollowSystemChangesWithDeviceNightMode() {
        assertEquals(InkTheme.Paper, InkTheme.FollowSystem.resolve(false))
        assertEquals(InkTheme.Ink, InkTheme.FollowSystem.resolve(true))
        for (theme in InkTheme.entries - InkTheme.FollowSystem) {
            assertEquals(theme, theme.resolve(true))
            assertEquals(theme, theme.resolve(false))
            assertEquals(theme == InkTheme.Ink || theme == InkTheme.Stars, theme.night)
        }
    }
}
