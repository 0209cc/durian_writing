package com.liulian.writing

import androidx.compose.ui.geometry.Size
import org.junit.Assert.*
import org.junit.Test

class MindMapTest {
    @Test
    fun preservesBlankLinesMixedIndentAndOriginalEndings() {
        val original = "\r\n序幕  \r\n\t渡船 \n　　雨夜\r　\n尾声\n"
        val tree = MindOutline(original)
        assertEquals(listOf(-1, 0, 1, 2, 0), tree.nodes.map { it.parent })
        assertEquals(original, tree.rename(2, "渡船"))
        assertEquals(original.replace("渡船", "回航"), tree.rename(2, "回航"))
        assertEquals(original.replace("雨夜", "雨夜\r\t再会"), tree.add(2, "再会", sibling = true))
        assertEquals("\r\n序幕  \r\n　\n尾声\n", tree.remove(2))
        assertEquals("\n  \n首章", MindOutline("\n  \n").add(0, "首章"))
        assertEquals("", MindOutline("首章").remove(1))
    }

    @Test
    fun branchMovesDoNotReparentItsSiblings() {
        val source = "北岸\n  茶馆\n    遇客\n  渡口\n南岸"
        val tree = MindOutline(source)
        val promoted = tree.shift(2, false)
        assertEquals("北岸\n  渡口\n茶馆\n  遇客\n南岸", promoted)
        assertEquals("北岸\n  渡口\n  茶馆\n    遇客\n南岸", MindOutline(promoted).shift(3, true))
        assertFalse(tree.canIndent(2))
        assertEquals(source, tree.shift(2, true))
        assertEquals(source.replace("遇客", "遇客\n    诀别"), tree.add(2, "诀别"))
        assertEquals(source, MindOutline(tree.add(0, "新章")).remove(6))
    }

    @Test
    fun fiveDirectionsFitEveryNodeWithoutOverlaps() {
        val tree = MindOutline("前奏\n  雨\n  钟声\n    敲钟人\n转折\n  渡船\n尾声")
        val sizes = tree.nodes.indices.map { Size(52f + it * 8, 38f) }
        for (mode in 0..4) {
            val graph = MindLayout(tree, mode, sizes, 12f)
            val root = graph.boxes.first()
            val branch = graph.boxes[1]
            assertTrue(when (mode) {
                0 -> branch.left > root.right
                1 -> branch.right < root.left
                2 -> branch.top > root.bottom
                3 -> branch.bottom < root.top
                else -> branch.left > root.right && graph.boxes[5].right < root.left
            })
            graph.boxes.forEachIndexed { i, box ->
                assertTrue(graph.bounds.contains(box.center))
                for (j in 0 until i) assertFalse(box.overlaps(graph.boxes[j]))
            }
        }
    }

    @Test
    fun longLabelsAndDeepBranchesAreNotTruncatedInTheManuscript() {
        val label = "雾起江心".repeat(10000)
        val lines = (0..1024).joinToString("\n") { " ".repeat(it) + "#" + it } + "\n" + label
        val tree = MindOutline(lines)
        assertEquals(1025, tree.nodes[1025].depth)
        assertEquals(label, tree.nodes.last().label)
        assertEquals(label, tree.remove(1))
        assertEquals(tree.nodes.size, MindLayout(tree, 0, tree.nodes.map { Size(100f, 40f) }, 12f).boxes.size)
    }
}
