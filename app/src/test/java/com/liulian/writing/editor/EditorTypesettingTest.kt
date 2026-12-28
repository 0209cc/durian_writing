package com.liulian.writing

import android.content.Context
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class EditorTypesettingTest {
    @Test
    fun formatAndEnterRespectBothRules() {
        val raw = "　风\r\n\n\t雨"
        for (indent in listOf(false, true)) for (double in listOf(false, true)) {
            val options = WritingInput(indent = indent, doubleBreak = double, period = false)
            val gap = if (double) "\n\n" else "\n"
            val margin = if (indent) "　　" else ""
            val expected = "${margin}风$gap${margin}雨"
            val revised = TextFieldValue(raw, TextRange(raw.length, raw.lastIndex)).formattedChapter(options)
            assertEquals(expected, revised.text)
            assertEquals(TextRange(expected.length, expected.lastIndex), revised.selection)
            assertEquals(revised, revised.formattedChapter(options))
            assertEquals("风$gap", TextFieldValue("风", TextRange(1)).writingKey("\n", options).text)
        }
    }

    @Test
    fun onlyCommittedSpaceOrLeadingBackspaceTriggersRules() {
        val old = TextFieldValue("前", TextRange(1))
        val space = TextFieldValue("前 ", TextRange(2))
        assertSame(space, old.smartCommit(space, WritingInput()))
        assertEquals("前　", old.smartCommit(space, WritingInput(spaceRule = SpaceRule.FullWidth)).text)
        assertEquals("前　　", old.smartCommit(space, WritingInput(spaceRule = SpaceRule.Indent)).text)
        val before = TextFieldValue("前\r\n\r\n　　后", TextRange(7))
        val next = TextFieldValue("前\r\n\r\n　后", TextRange(6))
        for ((rule, expected) in
            listOf(EraseRule.Single to next.text, EraseRule.Start to "前\r\n\r\n后", EraseRule.Join to "前后")) {
            val options = WritingInput(eraseRule = rule)
            assertEquals(expected, before.smartCommit(next, options).text)
            assertEquals(expected, before.deskEdit(DeskKey.Erase, options).text)
            assertEquals("前 后", TextFieldValue("前  后", TextRange(3)).deskEdit(DeskKey.Erase, options).text)
        }
    }

    @Test
    fun spacingKeepsOffsetsAndUnderlyingText() {
        val raw = "风𠮷\n　雨"
        for (indent in listOf(true, false)) {
            val plain = raw.manuscriptText(indent)
            if (!indent) assertEquals(raw, plain.text.text)
            val result = plain.withParagraphSpacing(WritingInput(paragraphPercent = 130))
            assertSame(plain.offsetMapping, result.offsetMapping)
            assertEquals(plain.text.text, result.text.text)
            val span = result.text.spanStyles.single()
            assertEquals("\n", result.text.text.substring(span.start, span.end))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class EditorTypesettingStoreTest {
    @Test
    fun allSettingsPersistAndCorruptFieldsFallBackIndividually() {
        val app = RuntimeEnvironment.getApplication()
        val settings =
            WritingInput(
                indent = false,
                doubleBreak = false,
                period = false,
                spaceRule = SpaceRule.FullWidth,
                eraseRule = EraseRule.Join,
                linePercent = 235,
                paragraphPercent = 125,
                widthPercent = 78,
                topDp = 36,
                belowPercent = 60,
            )
        WritingInputStore(app).write(settings)
        assertEquals(settings, WritingInputStore(app).read())
        app.getSharedPreferences("editor-input", Context.MODE_PRIVATE)
            .edit()
            .putString("line-percent", "bad")
            .putInt("paragraph-percent", 121)
            .putInt("width-percent", -1)
            .putString("erase-rule", "unknown")
            .apply()
        assertEquals(
            settings.copy(linePercent = 150, paragraphPercent = 100, widthPercent = 88, eraseRule = EraseRule.Start),
            WritingInputStore(app).read(),
        )
    }
}
