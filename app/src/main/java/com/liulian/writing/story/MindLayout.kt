package com.liulian.writing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/** 主轴为树的生长方向，交叉轴为兄弟方向。按原稿顺序迭代排布，深层缩进不递归。 */
internal class MindLayout(outline: MindOutline, layout: Int, sizes: List<Size>, gap: Float) {
    val vertical = layout == 2 || layout == 3
    val boxes: List<Rect>
    val bounds: Rect
    private val directions: BooleanArray
    // 从父节点边缘出发，先经过加号，再到分叉，最后接到子节点。
    private val addDistance = 1.5f * gap
    private val forkDistance = addDistance + gap
    private val levelGap = forkDistance + addDistance

    init {
        val nodes = outline.nodes
        val span = FloatArray(nodes.size)
        val childrenSpan = FloatArray(nodes.size)
        for (i in nodes.indices.reversed()) {
            val children = nodes[i].children
            var sum = 0f
            for (child in children) sum += span[child] + gap
            childrenSpan[i] = (sum - gap).coerceAtLeast(0f)
            span[i] = maxOf(if (vertical) sizes[i].width else sizes[i].height, childrenSpan[i])
        }
        // 双侧模式按每棵子树占用的高度分边，而不是简单地按节点数均分。
        val reverse = BooleanArray(nodes.size) { layout == 1 || layout == 3 }
        val extent = FloatArray(2)
        for (child in nodes.first().children) {
            if (layout == 4) reverse[child] = extent[0] > extent[1]
            val side = if (reverse[child]) 1 else 0
            extent[side] += span[child] + gap
        }
        if (layout == 4) reverse[0] = extent[0] > extent[1] // 下一个一级节点所在侧
        val cursor = FloatArray(2) { (gap - extent[it]) / 2 }
        val cross = FloatArray(nodes.size)
        val result = mutableListOf(Rect(Offset(-sizes[0].width / 2, -sizes[0].height / 2), sizes[0]))
        for (i in nodes.indices) {
            val parent = nodes[i].parent
            if (i > 0) {
                if (parent == 0) {
                    val side = if (reverse[i]) 1 else 0
                    cross[i] = cursor[side] + span[i] / 2
                    cursor[side] += span[i] + gap
                } else reverse[i] = reverse[parent]
                val p = result[parent]
                val s = sizes[i]
                val start = if (vertical) {
                    Offset(cross[i] - s.width / 2, if (reverse[i]) p.top - levelGap - s.height else p.bottom + levelGap)
                } else {
                    Offset(if (reverse[i]) p.left - levelGap - s.width else p.right + levelGap, cross[i] - s.height / 2)
                }
                result.add(Rect(start, s))
            }
            var pos = cross[i] - childrenSpan[i] / 2
            for (child in nodes[i].children) {
                cross[child] = pos + span[child] / 2
                pos += span[child] + gap
            }
        }
        boxes = result
        directions = reverse
        bounds = Rect(result.minOf { it.left }, result.minOf { it.top }, result.maxOf { it.right }, result.maxOf { it.bottom })
    }

    fun growth(index: Int): Offset {
        val sign = if (directions[index]) -1f else 1f
        return if (vertical) Offset(0f, sign) else Offset(sign, 0f)
    }

    fun port(index: Int, direction: Offset): Offset {
        val box = boxes[index]
        return if (vertical) {
            if (direction.y > 0) box.bottomCenter else box.topCenter
        } else if (direction.x > 0) box.centerRight else box.centerLeft
    }

    fun addCenter(index: Int): Offset {
        val direction = growth(index)
        return port(index, direction) + direction * addDistance
    }

    fun fork(parent: Int, direction: Offset): Offset = port(parent, direction) + direction * forkDistance
}
