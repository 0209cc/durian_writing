package com.liulian.writing

import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtlasTest {
    @get:Rule val temp = TemporaryFolder()
    private val a = AtlasPoint(120.5f, 52.75f)
    private val b = AtlasPoint(320.5f, 152.75f)

    @Test
    fun everyDrawingKindRoundTripsWithItsEditableAttributes() {
        val marks =
            AtlasTool.entries
                .filterNot { it == AtlasTool.Pan || it == AtlasTool.Select }
                .map {
                    AtlasMark(
                        it,
                        if (it.single) listOf(a) else listOf(a, b),
                        0x610a2010,
                        12.5f,
                        true,
                        AtlasSeal.Temple,
                        "渡口\n江南𠮷",
                        15f,
                    )
                }
        val map = AtlasMap("行旅", "春日", AtlasPaper.Portrait, 0xff203044.toInt(), marks)
        assertEquals(map, AtlasMap.decode(map.encode()))
        assertTrue(
            runCatching { AtlasMap.decode(map.copy(marks = listOf(AtlasMark(AtlasTool.Line, listOf(a)))).encode()) }
                .isFailure
        )
    }

    @Test
    fun shelfIsScopedToBookIdAndSurvivesBrokenNeighbors() {
        val one = AtlasStore(temp.root, "../甲")
        val two = AtlasStore(temp.root, "甲")
        val old = AtlasMap("../同名", updated = 1)
        val recent = AtlasMap("../同名", updated = 2)
        one.save(old)
        one.save(recent)
        two.save(old)
        val path = temp.root.walk().first { it.name == recent.id + ".json" }
        val broken = File(path.parentFile, "${UUID.randomUUID()}.json").apply { writeText("{") }
        assertEquals(AtlasShelf(listOf(recent, old), 1), one.list())
        one.save(old.copy(name = "更名", updated = 3))
        assertEquals("更名", one.list().maps.first().name)
        one.remove(old.id)
        assertEquals(listOf(recent), one.list().maps)
        assertEquals(listOf(old), two.list().maps)
        assertTrue(broken.exists())
        assertTrue(runCatching { one.save(old.copy(id = "../外部")) }.isFailure)
    }

    @Test
    fun eraseAndClearCanUndoButANewStrokeDiscardsRedo() {
        val original = AtlasMap("图", marks = listOf(AtlasMark(AtlasTool.Pen, listOf(a, b))))
        val erased = original.copy(marks = original.marks + AtlasMark(AtlasTool.Erase, listOf(a)))
        val history = AtlasHistory(original)
        history.push(erased)
        history.push(erased.copy(marks = emptyList()))
        history.undo()
        assertEquals(erased, history.current)
        history.undo()
        assertEquals(original, history.current)
        history.redo()
        assertEquals(erased, history.current)
        history.push(erased.copy(background = -1))
        assertFalse(history.canRedo)
        repeat(70) { history.push(original.copy(name = it.toString())) }
        repeat(60) { history.undo() }
        assertFalse(history.canUndo)
    }

    @Test
    fun transformClampsCenterAndKeepsPinchAnchorStable() {
        val mark = AtlasMark(AtlasTool.Box, listOf(a, b))
        assertEquals(mark.center, mark.scaled(2f).center)
        val moved = mark.moved(AtlasPoint(-999f, 5000f), AtlasPaper.Landscape)
        assertEquals(AtlasPoint(0f, 1280f), moved.center)
        assertEquals(b - a, moved.points[1] - moved.points[0])
        val zero = AtlasPoint(0f, 0f)
        val view = AtlasView().transform(a, zero, 2f, AtlasPoint(500f, 500f))
        assertEquals(a, a * view.zoom + view.pan)
        assertEquals(12f, view.transform(zero, zero, 50f, b).zoom, 0f)
    }

    @Test
    fun scanlineFillDoesNotLeakAcrossCornersOrOverwriteBoundaries() {
        val pixels = intArrayOf(0, 0, 1, 1, 0, 1, 0, 0, 0, 0, 1, 0)
        val runs = atlasFlood(pixels, 4, 0, 1, 9)
        assertEquals(6, runs.size)
        assertArrayEquals(intArrayOf(9, 9, 1, 1, 9, 1, 0, 0, 9, 9, 1, 0), pixels)
        assertTrue(atlasFlood(pixels, 4, 0, 0, 9).isEmpty())
        assertTrue(atlasFlood(pixels, 4, -1, 0, 8).isEmpty())
    }
}
