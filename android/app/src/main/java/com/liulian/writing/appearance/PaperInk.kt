package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val WenKai = FontFamily(Font(R.font.lxgw_wenkai_gb_screen))

// 正文字体独立设置而不跟着界面字号变化
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal val Song =
    FontFamily(
        Font(
            R.font.noto_serif_sc,
            weight = FontWeight.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(400)),
        ),
        Font(
            R.font.noto_serif_sc,
            weight = FontWeight.SemiBold,
            variationSettings = FontVariation.Settings(FontVariation.weight(620)),
        ),
    )

// 内置样式用宋体标题搭配无衬线界面；切换系统或导入字体时只替换字族。
internal fun writingTypography(family: FontFamily): Typography {
    val defaults = Typography()
    fun display(style: TextStyle) = if (family == Song) style else style.copy(fontFamily = family)
    fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) =
        TextStyle(
            fontFamily = if (family == Song) FontFamily.SansSerif else family,
            fontWeight = weight,
            fontSize = size.sp,
            lineHeight = line.sp,
            letterSpacing = tracking.sp,
        )
    fun heading(size: Int, line: Int) = type(size, line, FontWeight.SemiBold).copy(fontFamily = family)
    return Typography(
        displayLarge = display(defaults.displayLarge),
        displayMedium = display(defaults.displayMedium),
        displaySmall = display(defaults.displaySmall),
        headlineLarge = heading(26, 34),
        headlineMedium = heading(22, 29),
        headlineSmall = heading(20, 27),
        titleLarge = heading(18, 25),
        titleMedium = heading(16, 23),
        titleSmall = heading(14, 20),
        bodyLarge = type(16, 26),
        bodyMedium = type(14, 22),
        bodySmall = type(12, 18),
        labelLarge = type(14, 20, FontWeight.SemiBold, .1f),
        labelMedium = type(12, 16, FontWeight.SemiBold, .2f),
        labelSmall = type(11, 15, tracking = .2f),
    )
}

internal val ButtonLabel: TextStyle
    @Composable
    get() = MaterialTheme.typography.titleSmall.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)

internal val ComposerText: TextStyle
    @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp)

internal val CodeFont: FontFamily
    @Composable get() = LocalWritingFont.current.takeUnless { it == Song } ?: FontFamily.Monospace

private val shapes =
    Shapes(
        RoundedCornerShape(6.dp),
        RoundedCornerShape(7.dp),
        RoundedCornerShape(10.dp),
        RoundedCornerShape(14.dp),
        RoundedCornerShape(20.dp),
    )
internal val SheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

// 正文和弹窗都要用不透底的纸色
// 只有确定底色时才叠加半透明图层
private val light =
    lightColorScheme(
        primary = Color(0xFF232E30),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDEDFD7),
        onPrimaryContainer = Color(0xFF202A2A),
        secondary = Color(0xFF494E4D),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE6E5DD),
        onSecondaryContainer = Color(0xFF222626),
        inverseSurface = Color(0xFF292F30),
        inverseOnSurface = Color(0xFFF1EDE1),
        inversePrimary = Color(0xFFEDE5D1),
        surfaceBright = Color(0xFFFCFAF3),
        surfaceDim = Color(0xFFDCDCD4),
        scrim = Color(0xFF101416),
        error = Color(0xFFA54743),
        onError = Color(0xFFFDF9F8),
        errorContainer = Color(0xFFFFE2E0),
        onErrorContainer = Color(0xFF642724),
        tertiary = Color(0xFF97392B),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFF4DDD5),
        onTertiaryContainer = Color(0xFF521B14),
        background = Color(0xFFF6F3E9),
        onBackground = Color(0xFF222626),
        surface = Color(0xFFFCFAF3),
        onSurface = Color(0xFF222626),
        surfaceContainerLowest = Color(0xFFFCFAF3),
        surfaceContainerLow = Color(0xFFF5F2E9),
        surfaceContainer = Color(0xFFEFEDE3),
        surfaceContainerHigh = Color(0xFFE7E6DC),
        surfaceContainerHighest = Color(0xFFDCDCD4),
        onSurfaceVariant = Color(0xFF525653),
        outline = Color(0xFF686B64),
        outlineVariant = Color(0xFFB7B7AA),
        surfaceTint = Color.Transparent,
        surfaceVariant = Color(0xFFEFEDE3),
    )
private val dark =
    darkColorScheme(
        primary = Color(0xFFEDE5D1),
        onPrimary = Color(0xFF192022),
        primaryContainer = Color(0xFF414746),
        onPrimaryContainer = Color(0xFFF7F0DE),
        secondary = Color(0xFFD1D1C5),
        onSecondary = Color(0xFF212525),
        secondaryContainer = Color(0xFF414644),
        onSecondaryContainer = Color(0xFFF1EDE1),
        inverseSurface = Color(0xFFF1EDE1),
        inverseOnSurface = Color(0xFF222626),
        inversePrimary = Color(0xFF232E30),
        surfaceBright = Color(0xFF373B3B),
        surfaceDim = Color(0xFF111516),
        scrim = Color.Black,
        error = Color(0xFFE69089),
        onError = Color(0xFF331513),
        errorContainer = Color(0xFF542C29),
        onErrorContainer = Color(0xFFF8D9D7),
        tertiary = Color(0xFFF4AA98),
        onTertiary = Color(0xFF3B1611),
        tertiaryContainer = Color(0xFF623128),
        onTertiaryContainer = Color(0xFFFFDFD6),
        background = Color(0xFF171B1D),
        onBackground = Color(0xFFF1EDE1),
        surface = Color(0xFF202425),
        onSurface = Color(0xFFF1EDE1),
        surfaceContainerLowest = Color(0xFF111516),
        surfaceContainerLow = Color(0xFF202425),
        surfaceContainer = Color(0xFF292F30),
        surfaceContainerHigh = Color(0xFF303636),
        surfaceContainerHighest = Color(0xFF373B3B),
        onSurfaceVariant = Color(0xFFC0C1B9),
        outline = Color(0xFFA0A69E),
        outlineVariant = Color(0xFF646D6B),
        surfaceTint = Color.Transparent,
        surfaceVariant = Color(0xFF292F30),
    )

// 纸底、墨色、印色分别取样；各层容器在不透明的纸色上调墨，避免弹窗透出底下的字。
private fun dyedPaper(paper: Color, ink: Color, primary: Color, seal: Color, night: Boolean = false): ColorScheme {
    val surface = if (night) Color(0xFF1C2A44) else lerp(paper, Color.White, .65f)
    val onColor = if (night) paper else Color.White
    fun wash(amount: Float) = primary.copy(alpha = amount).compositeOver(paper)
    val muted = ink.copy(alpha = if (night) .82f else .78f).compositeOver(paper)
    return (if (night) dark else light).copy(
        primary = primary,
        onPrimary = onColor,
        primaryContainer = wash(if (night) .22f else .14f),
        onPrimaryContainer = ink,
        secondary = muted,
        onSecondary = onColor,
        secondaryContainer = wash(.10f),
        onSecondaryContainer = ink,
        tertiary = seal,
        onTertiary = onColor,
        tertiaryContainer = seal.copy(alpha = if (night) .20f else .12f).compositeOver(paper),
        onTertiaryContainer = ink,
        inverseSurface = ink,
        inverseOnSurface = paper,
        inversePrimary = paper,
        background = paper,
        onBackground = ink,
        surface = surface,
        onSurface = ink,
        surfaceDim = if (night) paper else wash(.14f),
        surfaceBright = if (night) wash(.20f) else surface,
        surfaceContainerLowest = if (night) paper else surface,
        surfaceContainerLow = if (night) surface else paper,
        surfaceContainer = wash(if (night) .12f else .05f),
        surfaceContainerHigh = wash(if (night) .16f else .09f),
        surfaceContainerHighest = wash(if (night) .20f else .14f),
        surfaceVariant = wash(if (night) .12f else .05f),
        onSurfaceVariant = muted,
        outline = ink.copy(alpha = .66f).compositeOver(paper),
        outlineVariant = ink.copy(alpha = .30f).compositeOver(paper),
    )
}

private val bamboo = dyedPaper(Color(0xFFE5F1E3), Color(0xFF142F26), Color(0xFF16583E), Color(0xFF8B3A27))
private val apricot = dyedPaper(Color(0xFFFBE6D8), Color(0xFF3A241F), Color(0xFF793824), Color(0xFF982F33))
private val sky = dyedPaper(Color(0xFFE0EFF9), Color(0xFF172B41), Color(0xFF1A4E78), Color(0xFF883D25))
private val stars = dyedPaper(Color(0xFF111C33), Color(0xFFE9EFFC), Color(0xFFA8D4FF), Color(0xFFFFD68D), night = true)

internal val InkTheme.colors: ColorScheme
    get() = when (this) {
        InkTheme.FollowSystem -> error("先按系统明暗解析主题")
        InkTheme.Paper -> light
        InkTheme.Ink -> dark
        InkTheme.Bamboo -> bamboo
        InkTheme.Apricot -> apricot
        InkTheme.Sky -> sky
        InkTheme.Stars -> stars
    }

@Immutable
internal class Mist(val night: Boolean, tint: ColorScheme? = null) {
    val top = tint?.background ?: if (night) Color(0xFF1D2326) else Color(0xFFF6F2E6)
    val bottom = tint?.surface ?: if (night) Color(0xFF131819) else Color(0xFFFBF9F1)
    val glow = tint?.primary?.copy(alpha = .06f) ?: if (night) Color(0x47576365) else Color(0x45C6CBC4)
    val haze = tint?.primary?.copy(alpha = .04f) ?: if (night) Color(0x3D4D5354) else Color(0x44DAD2C1)
    val bubble = tint?.primaryContainer ?: if (night) Color(0xFF353F41) else Color(0xFFE3E6DE)
    val hint = tint?.onSurfaceVariant ?: if (night) Color(0xFFB8BBB3) else Color(0xFF565C59)
    val pressed = tint?.primary ?: if (night) Color(0xFFD8CFBA) else Color(0xFF10191A)
    val field = Color.White.copy(alpha = if (night) .06f else .72f)
    val card = Color.White.copy(alpha = if (night) .05f else .62f)
    val pill = Color.White.copy(alpha = if (night) .06f else .55f)
    val chrome = tint?.surface?.copy(alpha = .94f) ?: if (night) Color(0xD4303636) else Color(0xE2FBF9F1)
    val rim = Color.White.copy(alpha = if (night) .12f else .85f)
    val line = if (night) Color(0x17FFFFFF) else Color(0x20212726)
    val shade = if (night) Color(0x48020909) else Color(0x20212726)
}

private val dayMist = Mist(false)
private val nightMist = Mist(true)
internal val LocalMist = staticCompositionLocalOf { dayMist }
private val LocalInkTheme = staticCompositionLocalOf { InkTheme.Paper }

private fun Modifier.backdrop(m: Mist) = drawWithCache {
    val base = Brush.verticalGradient(listOf(m.top, m.bottom))
    val radius = size.minDimension.coerceAtLeast(1f)
    val glow =
        Brush.radialGradient(
            listOf(m.glow, m.glow.copy(alpha = 0f)),
            Offset(size.width * .8f, 0f),
            radius * .92f,
        )
    val haze =
        Brush.radialGradient(
            listOf(m.haze, m.haze.copy(alpha = 0f)),
            Offset(0f, size.height * .88f),
            radius * .8f,
        )
    onDrawBehind {
        drawRect(base)
        drawRect(glow)
        drawRect(haze)
    }
}

/** 只提亮上沿并只给悬浮控件加阴影以免成排卡片显得厚重 */
@Composable
internal fun Modifier.mistPane(
    shape: Shape = MaterialTheme.shapes.medium,
    floating: Boolean = false,
    fill: Color = Color.Unspecified,
): Modifier {
    val m = LocalMist.current
    val base =
        if (floating) dropShadow(shape, Shadow(radius = 12.dp, color = m.shade, offset = DpOffset(0.dp, 4.dp)))
        else this
    val edge = remember(m) { Brush.verticalGradient(listOf(m.rim, m.line, m.line)) }
    return base
        .clip(shape)
        .background(if (fill != Color.Unspecified) fill else if (floating) m.chrome else m.card)
        .border(.5.dp, edge, shape)
}

@Composable
internal fun PaperInk(theme: InkTheme, content: @Composable () -> Unit) {
    val colors = theme.colors
    val mist = remember(theme) {
        when (theme) {
            InkTheme.Paper -> dayMist
            InkTheme.Ink -> nightMist
            else -> Mist(theme.night, colors)
        }
    }
    val family = LocalWritingFont.current
    val typography = remember(family) { writingTypography(family) }
    MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurface, LocalMist provides mist, LocalInkTheme provides theme) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ThemePaper()
                content()
            }
        }
    }
}

/** 全屏弹窗有自己的窗口，和主页共用同一张带底色、纸纹和题画的主题纸。 */
@Composable
internal fun ThemePaper() {
    Box(Modifier.fillMaxSize().backdrop(LocalMist.current)) {
        PagePaper(PaperKind.Xuan)
        ThemeSketch(LocalInkTheme.current, Modifier.align(Alignment.TopEnd).padding(top = 42.dp).width(172.dp), alpha = .09f)
    }
}

@Composable
internal fun PaperPanel(modifier: Modifier = Modifier, radius: Int = 20, content: @Composable () -> Unit) {
    Box(modifier.mistPane(RoundedCornerShape(radius.dp)), contentAlignment = Alignment.Center) { content() }
}
