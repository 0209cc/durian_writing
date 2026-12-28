package com.liulian.writing

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RichReplyScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun jumpToBottomRestoresFollowingWhenLastReplyIsTallerThanScreen(): Unit = with(compose) {
        home()
        var lines by mutableIntStateOf(1)
        runOnIdle {
            activity.setContent {
                PaperInk(InkTheme.Ink) {
                    ChatTimeline(Modifier.fillMaxSize().testTag("messages"), endIndex = 2, streamKey = lines) {
                        item { androidx.compose.material3.Text("开篇") }
                        item {
                            Column {
                                repeat(lines) { androidx.compose.material3.Text("第 ${it + 1} 段", Modifier.height(48.dp)) }
                            }
                        }
                    }
                }
            }
        }
        val jump = onNodeWithContentDescription("回到底部")
        jump.assertDoesNotExist()
        runOnIdle { lines = 48 }
        onNodeWithText("第 48 段").assertIsDisplayed()
        jump.assertDoesNotExist()
        onNodeWithTag("messages").performTouchInput { swipeDown() }
        jump.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        runOnIdle { lines = 52 }
        onNodeWithText("第 52 段").assertIsNotDisplayed()
        jump.performClick()
        onNodeWithText("第 52 段").assertIsDisplayed()
        jump.assertDoesNotExist()
        runOnIdle { lines = 60 }
        onNodeWithText("第 60 段").assertIsDisplayed()
        jump.assertDoesNotExist()
    }

    @Test
    fun jumpInMainChatReturnsToLastReplyActions(): Unit = with(compose) {
        home()
        onNodeWithText("智能体").performClick()
        runOnIdle {
            val vm = androidx.lifecycle.ViewModelProvider(activity)[Notebook::class.java]
            val reply = (1..10).joinToString("\n\n") { "## 第${it}章：渡口来信\n\n北岸的灯灭了。沈舟收起信，向码头走去。" }
            vm.edit(vm.book.withChat(Chat(messages = listOf(Message(true, "分章大纲"), Message(false, reply)))))
        }
        val jump = onNodeWithContentDescription("回到底部")
        val copy = onNodeWithContentDescription("复制回复")
        copy.assertIsDisplayed()
        jump.assertDoesNotExist()
        onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }
        jump.assertIsDisplayed()
        captureScreen("chat-scroll-history")
        jump.performClick()
        copy.assertIsDisplayed()
        jump.assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w800dp-h375dp-land-xhdpi")
    fun isolatedHeadingHasOneScaledLineOnEachSide(): Unit = with(compose) {
        home()
        val scaled = Density(2f, 1.5f)
        runOnIdle {
            activity.setContent {
                CompositionLocalProvider(LocalDensity provides scaled) {
                    PaperInk(InkTheme.Ink) {
                        Box(Modifier.testTag("reply")) { RichReply("### 成长规则", incomplete = true) }
                    }
                }
            }
        }
        val bounds = onNodeWithTag("reply").getUnclippedBoundsInRoot()
        val title = onNodeWithText("成长规则").getUnclippedBoundsInRoot()
        val line = with(scaled) { 26.sp.roundToPx().toDp() }
        assertEquals(line, title.top - bounds.top)
        assertEquals(line, bounds.bottom - title.bottom)
    }

    @Test
    fun compactSectionsAndStreamingVolumeHeadingsInBothThemes(): Unit = with(compose) {
        home()
        val title = "第四卷：少年宗师，名震华夏"
        val chapters = "章节：第291—400章，约22万字"
        val growth = "实力成长：五品大宗师至六品宗师巅峰。"
        val start = "# 长篇分卷大纲\n\n## $title\n\n**$chapters**\n\n\n$growth\n\n- 江南归来\n- 北上赴约"
        var source by mutableStateOf(start)
        var theme by mutableStateOf(InkTheme.Paper)
        runOnIdle {
            activity.setContent {
                PaperInk(theme) {
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        RichReply(source, incomplete = false)
                    }
                }
            }
        }
        fun gap(before: String, after: String) = onNodeWithText(after).getUnclippedBoundsInRoot().top -
            onNodeWithText(before).getUnclippedBoundsInRoot().bottom
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onNodeWithText(title).assert(heading)
        assertEquals(26.dp, gap("长篇分卷大纲", title))
        assertEquals(26.dp, gap(title, chapters))
        assertEquals(4.dp, gap(chapters, growth))
        assertEquals(2.dp, gap("江南归来", "北上赴约"))
        runOnIdle { source = "上一段\n\n### 小标题\n\n下一段" }
        assertEquals(26.dp, gap("上一段", "小标题"))
        assertEquals(26.dp, gap("小标题", "下一段"))

        val next = "第五卷：灯火再起，江南旧友从此踏上各自的归途"
        val long = "铺垫。\n\n".repeat(250) + "---\n\n" + start + "\n\n---\n\n## $next\n\n风雪夜归人。\n\n```txt\n## 原样保留"
        runOnIdle { source = long }
        onNodeWithText("## 原样保留").performScrollTo().assertIsDisplayed()
        onNodeWithText(next).assert(heading).assertIsDisplayed()
        onNodeWithText("---").assertDoesNotExist()
        runOnIdle { source += "\n```" }
        for (paper in listOf(InkTheme.Paper, InkTheme.Ink)) {
            runOnIdle { theme = paper }
            onNodeWithText("## 原样保留").performScrollTo()
            onNodeWithText(title).assert(heading).assertIsDisplayed()
            onNodeWithText(next).assert(heading).assertIsDisplayed()
            captureScreen("chat-rich-reply-${paper.name}")
        }
    }
}
