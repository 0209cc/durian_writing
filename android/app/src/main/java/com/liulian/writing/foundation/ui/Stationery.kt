package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun InkMargin(modifier: Modifier = Modifier) {
    if (LocalPaper.current?.kind?.let { it != PaperKind.Xuan } == true) return
    val c = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(170.dp)) {
        Image(
            painterResource(R.drawable.mist),
            null,
            Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
            colorFilter = ColorFilter.tint(c.primary),
            alpha = .23f,
        )
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(c.tertiary.copy(alpha = .43f), 13.dp.toPx(), Offset(.68f * w, .306f * h))
            for ((x, y, r) in listOf(Triple(.43f, .34f, 5f), Triple(.48f, .29f, 3.5f), Triple(.51f, .35f, 2.4f))) {
                val a = x * w
                val b = y * h
                val wing = r.dp.toPx()
                drawPath(
                    Path().apply {
                        moveTo(a - wing, b - wing * .5f)
                        quadraticTo(a - wing * .25f, b - wing * .55f, a, b)
                        quadraticTo(a + wing * .15f, b - wing * .6f, a + wing, b - wing * .8f)
                    },
                    c.onSurfaceVariant.copy(alpha = .76f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
    }
}

@Composable
internal fun Modifier.inkWash(tint: Color, compact: Boolean = false): Modifier {
    // 等布局定好再画背景以免按钮被撑到和外层容器同宽
    val stroke = painterResource(R.drawable.stroke)
    val filter = remember(tint) { ColorFilter.tint(tint) }
    return drawBehind {
        val pad = if (compact) 6.dp.toPx() else 3.dp.toPx()
        inset(0f, pad) { with(stroke) { draw(size, colorFilter = filter) } }
    }
}

@Composable
internal fun Modifier.inkFrame(
    shape: Shape,
    focused: Boolean,
    isError: Boolean = false,
    enabled: Boolean = true,
): Modifier {
    val c = MaterialTheme.colorScheme
    val ink =
        when {
            !enabled -> c.outline.copy(.4f)
            isError -> c.error
            focused -> c.tertiary
            else -> c.primary.copy(.8f)
        }
    val edge = remember(ink) { Brush.linearGradient(listOf(ink, ink.copy(alpha = ink.alpha * .52f), ink)) }
    val stroke = painterResource(R.drawable.stroke)
    val tint = remember(ink) { ColorFilter.tint(ink) }
    return border(if (focused || isError) 1.5.dp else 1.dp, edge, shape).drawBehind {
        val start = 16.dp.toPx()
        val width = minOf(size.width * .4f, 108.dp.toPx())
        val height = 4.dp.toPx()
        if (size.width > start * 2 + width && size.height > height) {
            inset(start, size.height - height, size.width - start - width, 0f) {
                with(stroke) { draw(size, colorFilter = tint, alpha = .8f) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PaperField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    suffix: (@Composable () -> Unit)? = null,
    readOnly: Boolean = false,
    enabled: Boolean = true,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val c = MaterialTheme.colorScheme
    val m = LocalMist.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val labelColor =
        when {
            !enabled -> c.onSurface.copy(.5f)
            isError -> c.error
            focused -> c.tertiary
            else -> c.onSurfaceVariant
        }
    BasicTextField(
        value,
        onValueChange,
        modifier.semantics(mergeDescendants = true) { if (isError) error("输入有误") },
        enabled = enabled,
        readOnly = readOnly,
        interactionSource = interaction,
        textStyle = ComposerText.copy(color = if (enabled) c.onSurface else c.onSurface.copy(.5f)),
        cursorBrush = SolidColor(if (isError) c.error else c.tertiary),
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
    ) { inner ->
        // 标签在边框外单独占行但读屏时仍属于输入框
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (label != null)
                CompositionLocalProvider(LocalContentColor provides labelColor) {
                    ProvideTextStyle(MaterialTheme.typography.labelLarge, label)
                }
            Box(
                Modifier.fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .background(if (focused) c.surface else m.field, NoteShape)
                    .inkFrame(NoteShape, focused, isError, enabled),
                propagateMinConstraints = true,
            ) {
                OutlinedTextFieldDefaults.DecorationBox(
                    value = value,
                    innerTextField = inner,
                    enabled = enabled,
                    singleLine = singleLine,
                    visualTransformation = visualTransformation,
                    interactionSource = interaction,
                    isError = isError,
                    placeholder = placeholder,
                    leadingIcon = leadingIcon,
                    trailingIcon = trailingIcon,
                    suffix = suffix,
                    colors =
                        OutlinedTextFieldDefaults.colors(
                            focusedPlaceholderColor = m.hint,
                            unfocusedPlaceholderColor = m.hint,
                        ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    container = {},
                )
            }
        }
    }
}

/** 边框向内收时也要给输入框和旁边的按钮留够点击空间 */
@Composable
internal fun InkSearch(
    value: String,
    change: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    submit: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val visible = enabled && value.isNotBlank()
    Box(modifier) {
        Box(
            Modifier.matchParentSize()
                .padding(vertical = 4.dp)
                .background(LocalMist.current.field, NoteShape)
                .border(
                    if (focused) 1.5.dp else .8.dp,
                    if (focused) colors.tertiary else colors.outline.copy(.8f),
                    NoteShape,
                )
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value,
                change,
                Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = label },
                enabled = enabled,
                singleLine = true,
                interactionSource = interaction,
                textStyle = ComposerText.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.tertiary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions =
                    KeyboardActions(onSearch = { if (submit == null) focus.clearFocus() else if (visible) submit() }),
            ) { input ->
                Row(
                    Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (submit == null)
                        Icon(InkIcon.Search, null, Modifier.padding(end = 8.dp).size(17.dp), colors.onSurfaceVariant)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty())
                            Text(
                                label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = ComposerText,
                                color = LocalMist.current.hint,
                            )
                        input()
                    }
                }
            }
            if (submit != null) NavIcon(InkIcon.Search, "搜索", visible, submit)
            else if (value.isNotEmpty()) NavIcon(InkIcon.X, "清空搜索", enabled) { change("") }
            else Spacer(Modifier.width(12.dp))
        }
    }
}

/** 先量两侧按钮再排标题以便窄屏时换行也能居中 */
@Composable
internal fun PaperHeader(
    modifier: Modifier = Modifier,
    leading: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    title: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        content = {
            Row(verticalAlignment = Alignment.CenterVertically, content = leading)
            Box(Modifier.semantics { heading() }, contentAlignment = Alignment.Center) {
                ProvideTextStyle(LocalTextStyle.current.copy(textAlign = TextAlign.Center), title)
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        },
    ) { slots, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val side = loose.copy(maxWidth = width / 2)
        val left = slots[0].measure(side)
        val right = slots[2].measure(side)
        val space = width - 2 * maxOf(left.width, right.width)
        val stacked = space < (84.dp.toPx() * fontScale)
        val center = slots[1].measure(loose.copy(maxWidth = if (stacked) width else space))
        val bar = maxOf(left.height, right.height)
        val height =
            (if (stacked) bar + center.height else maxOf(bar, center.height)).coerceIn(
                constraints.minHeight,
                constraints.maxHeight,
            )
        layout(width, height) {
            val row = if (stacked) bar else height
            left.placeRelative(0, (row - left.height) / 2)
            right.placeRelative(width - right.width, (row - right.height) / 2)
            center.placeRelative((width - center.width) / 2, if (stacked) bar else (height - center.height) / 2)
        }
    }
}

@Composable
internal fun InkButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tonal: Boolean = false,
    compact: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val fill =
        when {
            !enabled -> c.onSurface.copy(.12f)
            tonal -> c.primaryContainer
            else -> c.primary
        }
    // 笔画看着小也要留足点击范围
    val ground = if (tonal) Modifier.background(fill, NoteShape) else Modifier.inkWash(fill, compact)
    Button(
        onClick,
        modifier.heightIn(min = 48.dp).then(ground).indication(source, LocalIndication.current),
        enabled,
        shape = if (tonal) NoteShape else MaterialTheme.shapes.small,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                contentColor = if (tonal) c.onPrimaryContainer else c.onPrimary,
            ),
        interactionSource = source,
        elevation = null,
        contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 16.dp, vertical = 8.dp),
    ) {
        ProvideTextStyle(ButtonLabel) { content() }
    }
}

@Composable
internal fun LineButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    // 点击范围可以超出墨框以满足最小尺寸要求
    OutlinedButton(
        onClick,
        modifier,
        enabled,
        interactionSource = source,
        shape = NoteShape,
        border = BorderStroke(.8.dp, c.outline.copy(if (enabled) .72f else .3f)),
        colors =
            ButtonDefaults.outlinedButtonColors(contentColor = c.onSurface, containerColor = c.primary.copy(.035f)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
    ) {
        ProvideTextStyle(ButtonLabel) { content() }
    }
}

@Composable
internal fun NavIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    click: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    IconButton(
        onClick = click,
        enabled = enabled,
        interactionSource = source,
        modifier = Modifier.size(48.dp).indication(source, LocalIndication.current),
    ) {
        Icon(icon, label, Modifier.size(22.dp))
    }
}

@Composable
internal fun MistIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    click: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    IconButton(
        onClick = click,
        enabled = enabled,
        interactionSource = source,
        modifier = Modifier.size(48.dp).indication(source, LocalIndication.current),
    ) {
        Icon(
            icon,
            label,
            Modifier.size(40.dp)
                .background(c.surface.copy(.80f), CircleShape)
                .border(1.dp, c.outline.copy(if (enabled) .92f else .4f), CircleShape)
                .padding(10.dp),
            tint = if (enabled) c.onSurfaceVariant else c.onSurface.copy(alpha = .38f),
        )
    }
}

@Composable
internal fun CreateButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tonal: Boolean = false,
) {
    InkButton(onClick, modifier, enabled, tonal = tonal, compact = true) {
        Icon(InkIcon.Plus, null, Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CreateFab(label: String, modifier: Modifier, onClick: () -> Unit) {
    CreateButton(label, onClick, modifier.semantics { contentDescription = label })
}

@Composable
internal fun PaperSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    PaperSheet(title, close, preview = false, content = content)
}

// 继续测量但不放置被隐藏的控件，保留滚动范围，同时阻止命中和读屏操作。
internal fun Modifier.keepSpaceWhenHidden(hidden: Boolean): Modifier =
    if (!hidden) this else clearAndSetSemantics {}.drawWithContent {}.layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, child.height) {}
    }

@Composable
internal fun PaperSheet(
    title: String, close: () -> Unit, preview: Boolean, content: @Composable ColumnScope.() -> Unit,
) {
    InkSheet(close, preview = preview) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState(), enabled = !preview)
                .padding(horizontal = PaperSpace.section)
                .padding(bottom = PaperSpace.section),
            verticalArrangement = PaperSpace.fields,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val header = Modifier.keepSpaceWhenHidden(preview)
            PaperHeader(header, actions = { IconButton(onClick = close) { Icon(InkIcon.X, "关闭面板") } }) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FormRule(header)
            content()
        }
    }
}
