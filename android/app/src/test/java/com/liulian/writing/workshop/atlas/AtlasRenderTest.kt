package com.liulian.writing

import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AtlasRenderTest {
    @Test
    fun generatedLabelsAndCoastsAreSelectableAndExportAtPaperResolution() {
        for (style in listOf(AtlasTemplate.Relief, AtlasTemplate.Realms)) {
            val map = style.create(AtlasPaper.Landscape, 2026)
            val renderer = AtlasRenderer()
            val index = map.marks.indexOfFirst { it.tool == AtlasTool.Text }
            assertEquals(index, renderer.hit(map, map.marks[index].center, 8f))
            val land = map.marks.first { it.tool == AtlasTool.Land }
            assertEquals(0, renderer.hit(map.copy(marks = listOf(land)), land.points.first(), 5f))
            val file = java.io.File("build/screens/world-${style.name}.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { map.writePng(it) }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            assertEquals(map.paper.width, bitmap.width)
            assertEquals(map.paper.height, bitmap.height)
            assertNotEquals(map.background, bitmap.getPixel(map.marks[index].center.x.toInt(), map.marks[index].center.y.toInt()))
            bitmap.recycle()
        }
    }

    private fun pngPixel(map: AtlasMap, x: Int, y: Int): Int {
        val bytes = ByteArrayOutputStream().also { map.writePng(it) }.toByteArray()
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            return bitmap.getPixel(x, y)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun pngGridIsOptInAndNeverPartitionsBucketFill() {
        val grid = AtlasGrid(AtlasGridType.Square)
        val plain = AtlasMap("格线", grid = grid)
        val ruled = plain.copy(grid = grid.copy(export = true))
        assertEquals(plain.background, pngPixel(plain, 80, 30))
        assertNotEquals(plain.background, pngPixel(ruled, 80, 30))
        val fill = ruled.bucket(AtlasPoint(20f, 30f), 0xff476850.toInt()).marks.single()
        assertEquals(ruled.paper.height * 2, fill.points.size)
        assertTrue(fill.points.chunked(2).all { it[0].x == 0f && it[1].x == ruled.paper.width.toFloat() })
    }

    @Test
    fun terrainIsVisibleAndSelectableAwayFromItsFirstPoint() {
        val mark = AtlasMark(AtlasTool.Pines, listOf(AtlasPoint(100f, 100f), AtlasPoint(320f, 100f)), size = 100f)
        val map = AtlasMap("松林", marks = listOf(mark))
        val p = AtlasPoint(276f, 100f)
        assertNotEquals(map.background, pngPixel(map, 276, 100))
        assertEquals(0, AtlasRenderer().hit(map, p, 4f))
        assertEquals(-1, AtlasRenderer().hit(map, AtlasPoint(600f, 100f), 4f))
    }
}
