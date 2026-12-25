package com.liulian.writing

import java.io.File
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtlasTest {
    @get:Rule val temp = TemporaryFolder()
    private val a = AtlasPoint(120.5f, 52.75f)
    private val b = AtlasPoint(320.5f, 152.75f)

    @Test
    fun worldTemplatesKeepEditableObjectsAcrossFormatsAndSave() {
        val store = AtlasStore(temp.root, "山海")
        for (paper in AtlasPaper.entries) {
            assertTrue(AtlasTemplate.Blank.create(paper, 1).marks.isEmpty())
            for (style in listOf(AtlasTemplate.Relief, AtlasTemplate.Realms)) {
                val map = style.create(paper, 2026)
                assertEquals(map.marks, style.create(paper, 2026).marks)
                assertNotEquals(map.marks, style.create(paper, 42).marks)
                assertTrue(map.marks.all { it.points.all { p -> p.inside(paper) } })
                assertTrue(map.marks.count { it.tool == AtlasTool.Land } >= 5)
                assertTrue(map.marks.count { it.tool == AtlasTool.Text } >= 4)
                if (style == AtlasTemplate.Relief) {
                    assertTrue(map.marks.any { it.tool.terrain })
                    assertTrue(map.marks.any { it.tool == AtlasTool.River })
                }
                val history = AtlasHistory(map)
                val index = map.marks.indexOfFirst { it.tool == AtlasTool.Text }
                val renamed = map.marks[index].moved(AtlasPoint(20f, -10f), paper).copy(text = "新京")
                history.push(map.replace(index, renamed))
                history.undo()
                assertEquals(map, history.current)
                history.redo()
                store.save(history.current)
                assertEquals(map.replace(index, renamed), store.list().maps.single())
                store.remove(map.id)
            }
        }
    }

    @Test
    fun terrainIsOneEditableStrokeWithEventIndependentSpacing() {
        fun samples(mark: AtlasMark) = buildList {
            mark.forEachTerrain { p, width -> add(p to width) }
        }
        val start = AtlasPoint(0f, 0f)
        val end = AtlasPoint(352f, 0f)
        val terrain = AtlasTool.entries.filter { it.terrain }
        assertEquals(3, terrain.size)
        for (tool in terrain) {
            val mark = AtlasMark(tool, listOf(start, end), size = 100f)
            val sampled = samples(mark)
            assertEquals(5, sampled.size)
            assertEquals(sampled, samples(mark.copy(points = listOf(start, start, end * .5f, end))))
            assertEquals(listOf(start to 100f), samples(mark.copy(points = listOf(start))))
            val turn = mark.copy(points = listOf(start, AtlasPoint(48f, 0f), AtlasPoint(48f, 60f)))
            assertEquals(AtlasPoint(48f, 40f), samples(turn).last().first)
            val map = AtlasMap("山海")
            val history = AtlasHistory(map)
            history.push(map.copy(marks = listOf(mark)))
            history.undo()
            assertEquals(map, history.current)
            history.redo()
            assertEquals(mark, AtlasMap.decode(history.current.encode()).marks.single())
        }
    }

    @Test
    fun gridIsOptionalInOldMapsAndUndoableInNewMaps() {
        val map = AtlasMap("舆图", marks = listOf(AtlasMark(AtlasTool.Stamp, listOf(a))))
        val old = JSONObject(map.encode()).apply { remove("grid") }
        assertEquals(map, AtlasMap.decode(old.toString()))
        val configured = map.copy(grid = AtlasGrid(AtlasGridType.Hex, 120, snap = true, export = true))
        assertEquals(configured, AtlasMap.decode(configured.encode()))
        val history = AtlasHistory(map)
        history.push(configured)
        history.undo()
        assertEquals(AtlasGrid(), history.current.grid)
        history.redo()
        assertEquals(configured, history.current)
        old.put("grid", JSONObject().put("type", "unsupported").put("step", 0))
        val recovered = AtlasMap.decode(old.toString())
        assertEquals(AtlasGridType.Off, recovered.grid.type)
        assertEquals(40, recovered.grid.step)
        assertEquals(map.marks, recovered.marks)
    }

    @Test
    fun snappingUsesVisibleCentersNotFreehandAndRespectsPaperEdges() {
        val square = AtlasGrid(AtlasGridType.Square, snap = true)
        val hex = square.copy(type = AtlasGridType.Hex)
        val paper = AtlasPaper.Landscape
        assertEquals(AtlasPoint(120f, 40f), square.align(a, paper, AtlasTool.Stamp))
        val odd = hex.align(AtlasPoint(82f, 112f), paper, AtlasTool.Line)
        assertEquals(80f, odd.x, .001f)
        assertEquals(2.5f * hex.hexRadius, odd.y, .001f)
        for (tool in AtlasTool.entries.filter { it.freehand || it == AtlasTool.Bucket }) {
            assertEquals(a, hex.align(a, paper, tool))
        }
        assertEquals(a, hex.copy(snap = false).align(a, paper, AtlasTool.Text))
        for (format in AtlasPaper.entries) {
            val corner = AtlasPoint(format.width.toFloat(), format.height.toFloat())
            for (grid in listOf(square, hex)) {
                val centers = buildList {
                    grid.forEachCenter(format) { x, y -> add(AtlasPoint(x, y)) }
                }.filter { it.inside(format) }
                val aligned = grid.align(corner, format, AtlasTool.Text)
                assertTrue(aligned in centers)
                assertEquals(centers.minOf { it.distance(corner) }, aligned.distance(corner), .001f)
            }
        }
    }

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
