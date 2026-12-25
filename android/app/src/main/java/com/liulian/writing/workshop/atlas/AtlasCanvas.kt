package com.liulian.writing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private fun Offset.point() = AtlasPoint(x, y)

@Composable
internal fun AtlasCanvas(editor: AtlasDesk, modifier: Modifier) {
    val renderer = remember(editor) { AtlasRenderer() }
    var draft by remember { mutableStateOf<AtlasMark?>(null) }
    val paper = editor.map.paper
    val page = AtlasPoint(paper.width.toFloat(), paper.height.toFloat())
    Canvas(
        modifier
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = "地图画布，当前工具${editor.brush.tool.label}，双指可平移缩放" }
            .pointerInput(editor, editor.brush, editor.map, editor.busy) {
                if (editor.busy) return@pointerInput
                val brush = editor.brush
                val tool = brush.tool
                try {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val screen = AtlasPoint(size.width / 2f, size.height / 2f)
                        val fit = minOf(size.width / page.x, size.height / page.y).coerceAtLeast(.0001f)
                        val scale = fit * editor.view.zoom
                        fun scene(p: Offset) = (p.point() - screen - editor.view.pan) * (1f / scale) + page * .5f
                        val raw = scene(down.position)
                        val valid = raw.inside(paper)
                        val grid = editor.map.grid
                        val start = if (valid) grid.align(raw, paper, tool) else raw
                        var transforming = false
                        val points = mutableListOf(start)
                        if (tool == AtlasTool.Select) {
                            editor.selected = if (valid) renderer.hit(editor.map, start, 10.dp.toPx() / scale) else -1
                        }
                        val picked = editor.map.marks.getOrNull(editor.selected)
                        if (valid && (tool.freehand || tool == AtlasTool.Stamp))
                            draft = brush.copy(points = listOf(start))
                        var last = start
                        while (true) {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers >= 2) {
                                transforming = true
                                draft = null
                                val anchor = event.calculateCentroid(useCurrent = false)
                                if (anchor != Offset.Unspecified)
                                    editor.view =
                                        editor.view.transform(
                                            anchor.point() - screen,
                                            event.calculatePan().point(),
                                            event.calculateZoom(),
                                            page * fit,
                                        )
                            } else if (fingers == 1 && !transforming) {
                                val finger = event.changes.first { it.pressed }
                                last = grid.align(scene(finger.position).clip(paper), paper, tool)
                                when {
                                    tool == AtlasTool.Pan || !valid ->
                                        editor.view =
                                            editor.view.transform(
                                                screen * 0f,
                                                (finger.position - finger.previousPosition).point(),
                                                1f,
                                                page * fit,
                                            )
                                    tool == AtlasTool.Select && picked != null &&
                                        (draft != null || (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) -> {
                                        val moved = picked.moved(last - start, paper)
                                        draft = if (picked.tool.single) {
                                            moved.copy(points = listOf(grid.align(moved.center, paper, picked.tool)))
                                        } else moved
                                    }
                                    tool.freehand && points.last().distance(last) * scale > 1.5f -> {
                                        points.add(last)
                                        draft = brush.copy(points = points.toList())
                                    }
                                    tool.shape -> draft = brush.copy(points = listOf(start, last))
                                    tool == AtlasTool.Stamp -> draft = brush.copy(points = listOf(last))
                                }
                            }
                            event.changes.forEach { it.consume() }
                            if (fingers == 0) break
                        }
                        val done = draft
                        draft = null
                        if (!transforming && valid)
                            when {
                                tool == AtlasTool.Text -> editor.letter = brush.copy(points = listOf(last))
                                tool == AtlasTool.Bucket -> editor.fill(last)
                                done == null -> Unit
                                tool == AtlasTool.Select && picked != null -> editor.update(done)
                                tool == AtlasTool.Land && points.size < 3 -> Unit
                                tool.shape && start.distance(last) < 2f -> Unit
                                else -> editor.add(done)
                            }
                    }
                } finally {
                    draft = null
                }
            }
    ) {
        val fit = minOf(size.width / page.x, size.height / page.y).coerceAtLeast(.0001f)
        val scale = fit * editor.view.zoom
        val offset = center.point() + editor.view.pan - page * (scale / 2)
        val canvas = drawContext.canvas.nativeCanvas
        val token = canvas.save()
        canvas.translate(offset.x, offset.y)
        canvas.scale(scale, scale)
        renderer.draw(canvas, editor.map, editor.selected, draft, 1.5.dp.toPx() / scale, grid = true)
        canvas.restoreToCount(token)
    }
}
