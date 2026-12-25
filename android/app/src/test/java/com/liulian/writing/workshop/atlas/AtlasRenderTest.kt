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
