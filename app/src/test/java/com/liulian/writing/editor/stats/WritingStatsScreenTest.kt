package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingStatsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun overviewIconsAndSeparatedCalendarDays() =
        with(compose) {
            val vm = home()
            val lastMonth = LocalDate.now().minusMonths(1).withDayOfMonth(1)
            runOnIdle { vm.save(vm.library.copy(theme = 1, daily = mapOf(lastMonth.toString() to 200L))) }
            onNodeWithText("我的").performClick()
            onNodeWithText("详细数据").performClick()
            onNodeWithText("码字日历").assertIsDisplayed()
            captureScreen("stats-overview-icons")

            // 图标是装饰元素，不为测试增加朗读标签；在文字左侧的图标区域检查实际笔画。
            val overview = onRoot().captureToImage().asAndroidBitmap()
            for (metric in WritingMetric.entries) {
                val bounds = onAllNodesWithText(metric.label, useUnmergedTree = true)[0]
                    .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val x = bounds.left.toInt() - with(density) { 20.dp.roundToPx() }
                val size = with(density) { 16.dp.roundToPx() }
                val y = bounds.center.y.toInt() - size / 2
                check((x until x + size).any { i ->
                    (y until y + size).any { j -> android.graphics.Color.green(overview.getPixel(i, j)) < 150 }
                }) { "${metric.label} 左侧缺少图标" }
            }

            onNodeWithContentDescription("上个月").performScrollTo().performClick()
            onNodeWithText("回到今天").performScrollTo()
            val monday = lastMonth.plusDays(8L - lastMonth.dayOfWeek.value)
            fun day(offset: Long) = monday.plusDays(offset).let {
                onNodeWithContentDescription("${it.monthValue}月${it.dayOfMonth}日")
            }
            val first = day(0).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val below = day(7).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            check(below.top - first.bottom >= with(density) { 4.dp.toPx() })
            captureScreen("stats-calendar-spacing")
            val calendar = onRoot().captureToImage().asAndroidBitmap()
            val edge = first.right.toInt()
            val middle = first.center.y.toInt()
            val inside = with(density) { 6.dp.roundToPx() }
            val fill = calendar.getPixel(edge - inside, middle)
            check(calendar.getPixel(edge + inside, middle) == fill)
            check(calendar.getPixel(edge, middle) != fill) { "相邻未码字日期的色块贴在一起" }
            day(1).assertIsNotSelected().performTouchInput { click() }.assertIsSelected()
            runOnIdle { vm.save(vm.library.copy(theme = 2)) }
            captureScreen("stats-calendar-spacing-night")
        }
}
