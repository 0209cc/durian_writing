package com.liulian.writing

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.*
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.RippleDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.staticCompositionLocalOf
import android.view.HapticFeedbackConstants
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// 这些控件会自己创建水波纹而不采用页面的默认效果
private val nonPressStates =
    RippleDefaults.RippleAlpha.let {
        RippleConfiguration(
            rippleAlpha =
                RippleAlpha(
                    pressedAlpha = 0f,
                    focusedAlpha = it.focusedAlpha,
                    hoveredAlpha = it.hoveredAlpha,
                    draggedAlpha = it.draggedAlpha,
                )
        )
    }

private val LocalTick = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun rememberInkTick(): () -> Unit = LocalTick.current

@Composable
internal fun PaperInteractions(enabled: Boolean = true, content: @Composable () -> Unit) {
    val ink = MaterialTheme.colorScheme.tertiary
    val view = LocalView.current
    val tick: () -> Unit = remember(view, enabled) {
        var last = -100L
        {
            val now = android.os.SystemClock.uptimeMillis()
            if (enabled && now - last >= 65) {
                last = now
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
    }
    // 即使把波纹调成透明也可能闪光
    // 所以触摸时直接跳过波纹但保留键盘导航的焦点提示
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    CompositionLocalProvider(
        LocalRippleConfiguration provides if (keyboard) nonPressStates else null,
        LocalTick provides tick,
        LocalIndication provides remember(ink, tick) { PaperIndication(ink, tick) },
        content = content,
    )
}

private data class PaperIndication(val ink: Color, val tick: () -> Unit) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PaperIndicationNode(interactionSource, ink, tick)
}

private class PaperIndicationNode(private val source: InteractionSource, private val ink: Color, private val tick: () -> Unit) :
    Modifier.Node(), DrawModifierNode {
    private var pressed = false
    private var focused = false
    private var hovered = false

    override fun onAttach() {
        coroutineScope.launch {
            val active = mutableSetOf<Interaction>()
            source.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press,
                    is FocusInteraction.Focus,
                    is HoverInteraction.Enter -> active.add(event)
                    is PressInteraction.Release -> if (active.remove(event.press) && isAttached) tick()
                    is PressInteraction.Cancel -> active.remove(event.press)
                    is FocusInteraction.Unfocus -> active.remove(event.focus)
                    is HoverInteraction.Exit -> active.remove(event.enter)
                }
                pressed = active.any { it is PressInteraction.Press }
                focused = active.any { it is FocusInteraction.Focus }
                hovered = active.any { it is HoverInteraction.Enter }
                invalidateDraw()
            }
        }
    }

    override fun onDetach() {
        pressed = false
        focused = false
        hovered = false
    }

    override fun ContentDrawScope.draw() {
        // 只缩小画面而不改变布局和点击范围或读屏区域
        if (pressed) scale(.98f) { this@draw.drawContent() } else drawContent()
        if (focused || hovered) {
            val width = if (focused) 2.dp.toPx() else 1.dp.toPx()
            inset(width / 2) {
                drawRoundRect(
                    ink,
                    cornerRadius = CornerRadius(8.dp.toPx()),
                    alpha = if (focused) 1f else .5f,
                    style = Stroke(width),
                )
            }
        }
    }
}
