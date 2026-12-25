package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

// 同一幅小景在主题样张上用浓墨，在全局纸面上用淡墨。画幅为 84 × 64。
@Composable
internal fun ThemeSketch(theme: InkTheme, modifier: Modifier, alpha: Float) {
    if (theme == InkTheme.Paper || theme == InkTheme.Ink) return
    val c = theme.colors
    val sketch = remember(theme) {
        val vector = ImageVector.Builder(theme.label, 84.dp, 64.dp, 84f, 64f)
        fun wash(path: String, color: Color = c.primary, opacity: Float = 1f) {
            vector.addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(color), fillAlpha = opacity)
        }
        when (theme) {
            InkTheme.Bamboo -> {
                wash("M79 -2L85 -2Q67 27 64 63L60 64Q64 26 79 -2 M71 14Q52 12 27 30Q47 13 71 12 M66 30Q48 28 38 43Q49 26 66 28")
                wash("M53 16Q35 6 18 15Q41 14 53 16 M43 20Q29 19 17 41Q32 34 43 20 M52 16Q52 26 40 32Q42 19 52 16 M60 29Q61 41 45 55Q48 38 60 29 M69 24Q81 26 84 46Q73 41 69 24", opacity = .76f)
                wash("M41 21Q20 20 5 30Q24 31 41 21 M58 14Q47 1 31 0Q42 11 58 14 M49 33Q29 30 23 49Q36 47 49 33", opacity = .48f)
            }
            InkTheme.Apricot -> {
                wash("M86 10L71 18L66 27L39 33L24 46L39 36L64 31L52 43L51 55L54 44L70 30L75 21L86 16Z M46 34L42 22L27 15L40 23L43 34Z M68 28L61 9L62 23Z", opacity = .83f)
                fun blossom(x: Int, y: Int) {
                    wash("M$x $y m-2 -2c-9 -7 4 -12 4 -2c5 -9 13 2 3 3c10 5 -2 12 -4 3c-3 10 -13 0 -4 -2c-10 1 -6 -11 1 -4Z", c.tertiary, .69f)
                    wash("M$x $y m-2 0a2 2 0 1 0 4 0a2 2 0 1 0 -4 0", c.onSurface)
                }
                blossom(34, 18)
                blossom(60, 11)
                blossom(51, 43)
                wash("M14 42q8 -6 9 -1q-1 4 -9 1 M29 54q5 -5 6 1q-2 4 -6 -1 M77 37q8 2 5 5q-4 4 -5 -5", c.tertiary, .56f)
            }
            InkTheme.Sky -> {
                wash("M26 41Q41 28 48 7L48 39Z M51 14Q61 23 64 38L51 37Z", opacity = .76f)
                wash("M49 6H50V45H49Z M19 42Q39 48 70 41L62 48L29 49Z M7 53L74 51L47 54Z M40 58L59 57L52 59Z")
                wash("M65 14a5 5 0 1 0 10 0a5 5 0 1 0 -10 0", c.tertiary, .72f)
            }
            InkTheme.Stars -> {
                wash("M58 8A17 17 0 1 0 72 32A19 19 0 0 1 58 8", c.tertiary)
                wash("M25 10L26 15L31 16L26 17L25 22L24 17L19 16L24 15Z M75 7L76 10L79 11L76 12L75 15L74 12L71 11L74 10Z M36 29L37 32L40 33L37 34L36 37L35 34L32 33L35 32Z")
                wash("M13 34h2v2h-2Z M35 7h2v2h-2Z M70 43h2v2h-2Z M56 51h2v2h-2Z M24 47h2v2h-2Z", opacity = .75f)
            }
            else -> Unit
        }
        vector.build()
    }
    Image(rememberVectorPainter(sketch), null, modifier.aspectRatio(84f / 64), alpha = alpha)
}

@Composable
internal fun ThemePicker(selected: Int, choose: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    val system = InkTheme.FollowSystem
    Column(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("界面主题", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            InkChoice(
                selected == system.id,
                { choose(system.id) },
                { Text(system.label) },
                leadingIcon = { ThemeMark(selected == system.id, c) },
                role = Role.RadioButton,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InkTheme.entries.filterNot { it == system }.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { theme ->
                        ThemeSample(theme, selected == theme.id, Modifier.weight(1f)) { choose(theme.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeSample(theme: InkTheme, selected: Boolean, modifier: Modifier, choose: () -> Unit) {
    val c = theme.colors
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier.clip(shape).background(c.background)
            .border(if (selected) 2.dp else .5.dp, if (selected) c.tertiary else c.outlineVariant, shape)
            .selectable(selected, role = Role.RadioButton, onClick = choose),
    ) {
        Image(
            painterResource(R.drawable.mist), null, Modifier.matchParentSize(),
            contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(c.primary), alpha = .47f,
        )
        ThemeSketch(
            theme,
            Modifier.align(Alignment.CenterEnd).fillMaxWidth(.55f).wrapContentWidth(Alignment.End).widthIn(max = 94.dp),
            alpha = .86f,
        )
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(theme.label, style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            ThemeMark(selected, c)
        }
    }
}

@Composable
private fun ThemeMark(selected: Boolean, c: ColorScheme) {
    val mark = Modifier.size(18.dp)
    if (selected) {
        Icon(InkIcon.Check, null, mark.background(c.tertiary, CircleShape).padding(2.dp), tint = c.onTertiary)
    } else {
        Spacer(mark.border(1.dp, c.outline, CircleShape).background(c.surface, CircleShape))
    }
}
