package com.liulian.writing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MindMapTest {
    @Test
    fun emptyBoxesSurviveBookAndChapterRoundTripWithoutConsumingBlankLines() {
        val original = "\r\n空  \r\n\t渡船\r\n　\n尾声\n"
        val first = MindOutline(original).add(2, "", sibling = true)
        val second = MindOutline(first).add(3, "  ")
        val blankPlan = MindOutline("").add(0, "")
        val book = Book().applyPlan(second, "保存架构").applyPlan(blankPlan, "保存蓝图")
        val loaded = parseBook(JSONObject(book.json().toString()))
        val tree = MindOutline(loaded.story.structure)
        assertEquals(listOf("", "空", "渡船", "", "", "尾声"), tree.nodes.map { it.label })
        assertEquals(listOf(-1, 0, 1, 1, 3, 0), tree.nodes.map { it.parent })
        assertEquals(original, tree.remove(3))
        assertEquals(original.replace("渡船", "渡船\r\n\t夜航"), MindOutline(first).rename(3, "夜航"))
        assertEquals(original, MindOutline(MindOutline(original).rename(1, "")).rename(1, "空"))
        assertEquals(2, MindOutline(loaded.chapter.plan).nodes.size)
        assertEquals("", MindOutline(loaded.chapter.plan).remove(1))
        assertEquals(second, tree.add(1, "\n"))
        assertEquals(second, tree.rename(2, "\r"))
    }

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
                val side = graph.growth(i)
                assertEquals(graph.port(i, side) + side * 18f, graph.addCenter(i))
                if (i > 0) {
                    val parent = tree.nodes[i].parent
                    val start = graph.port(parent, side)
                    val end = graph.port(i, -side)
                    val fork = graph.fork(parent, side)
                    assertEquals(start + side * 30f, fork)
                    val corner = if (graph.vertical) Offset(end.x, fork.y) else Offset(fork.x, end.y)
                    assertEquals(end - side * 18f, corner)
                }
            }
        }
    }

    @Test
    fun twoSidedRootAddsOnTheSideOfItsButton() {
        val tree = MindOutline("左侧待添加")
        val graph = MindLayout(tree, 4, tree.nodes.map { Size(52f, 40f) }, 16f)
        val next = MindOutline(tree.add(0, ""))
        val updated = MindLayout(next, 4, next.nodes.map { Size(52f, 40f) }, 16f)
        assertTrue(graph.addCenter(0).x < graph.boxes[0].left)
        assertEquals(graph.growth(0), updated.growth(2))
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
