package com.liulian.writing

import androidx.compose.ui.graphics.drawscope.inset

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A narrow ink landscape in the margin, leaving the text area quiet. */
@Composable
internal fun InkMargin(modifier: Modifier = Modifier) {
    if (LocalPaper.current?.kind?.let { it != PaperKind.Xuan } == true) return
    val c = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(170.dp)) {
        Image(painterResource(R.drawable.mist), null, Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.tint(c.primary), alpha = .23f)
        Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        drawCircle(c.tertiary.copy(alpha = .43f), 13.dp.toPx(), Offset(.68f*w, .306f*h))
        for ((x,y,r) in listOf(Triple(.43f,.34f,5f), Triple(.48f,.29f,3.5f), Triple(.51f,.35f,2.4f))) {
            val a = x*w; val b = y*h; val wing = r.dp.toPx()
            drawPath(Path().apply {
                moveTo(a-wing,b-wing*.5f); quadraticTo(a-wing*.25f,b-wing*.55f,a,b)
                quadraticTo(a+wing*.15f,b-wing*.6f,a+wing,b-wing*.8f)
            }, c.onSurfaceVariant.copy(alpha=.76f), style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(),cap=StrokeCap.Round))
        }
        }
    }
}

@Composable
internal fun Modifier.inkWash(tint: Color, compact: Boolean = false): Modifier {
    // Draw after layout: a painter modifier would expand wrap-content actions over their parent.
    val stroke = painterResource(R.drawable.stroke)
    val filter = remember(tint) { ColorFilter.tint(tint) }
    return drawBehind {
        val pad = if (compact) 4.dp.toPx() else 0f
        inset(0f, pad) { with(stroke) { draw(size, colorFilter = filter) } }
    }
}

@Composable
internal fun PaperField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default, visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null, isError: Boolean = false,
    suffix: (@Composable () -> Unit)? = null, readOnly: Boolean = false
) {
    val c = MaterialTheme.colorScheme
    val m = LocalMist.current
    val search = singleLine && leadingIcon != null && !readOnly
    val notes = minLines > 1
    val field = modifier.padding(horizontal = if (leadingIcon == null) 6.dp else 2.dp)
    // Search is a capsule; longer notes have a quiet manuscript frame. Keep the form
    // label inside the paper rather than breaking an outline with a white cutout.
    if (search || notes) {
        OutlinedTextField(value, onValueChange, field, readOnly = readOnly,
            textStyle = ComposerText, label = label, placeholder = placeholder, suffix = suffix,
            singleLine = singleLine, minLines = minLines, maxLines = maxLines, keyboardOptions = keyboardOptions,
            visualTransformation = visualTransformation, leadingIcon = leadingIcon, trailingIcon = trailingIcon, isError = isError,
            shape = if (search) CircleShape else NoteShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = c.surface, unfocusedContainerColor = m.field, errorContainerColor = m.field,
                unfocusedBorderColor = c.outline.copy(.64f), focusedBorderColor = c.tertiary,
                cursorColor = c.tertiary, focusedLabelColor = c.tertiary, unfocusedLabelColor = c.onSurfaceVariant,
                focusedPlaceholderColor = m.hint, unfocusedPlaceholderColor = m.hint))
    } else {
        TextField(value, onValueChange, field, readOnly = readOnly,
            textStyle = ComposerText, label = label, placeholder = placeholder, suffix = suffix,
            singleLine = singleLine, minLines = minLines, maxLines = maxLines, keyboardOptions = keyboardOptions,
            visualTransformation = visualTransformation, leadingIcon = leadingIcon, trailingIcon = trailingIcon, isError = isError,
            shape = RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = c.surface, unfocusedContainerColor = m.field, errorContainerColor = m.field,
                unfocusedIndicatorColor = c.outline, focusedIndicatorColor = c.tertiary,
                cursorColor = c.tertiary, focusedLabelColor = c.tertiary, unfocusedLabelColor = c.onSurfaceVariant,
                focusedPlaceholderColor = m.hint, unfocusedPlaceholderColor = m.hint))
    }
}

/** Measure both ends before the title. A narrow window gets a second line, never an off-centre heading. */
@Composable
internal fun PaperHeader(
    modifier: Modifier = Modifier,
    leading: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    title: @Composable () -> Unit
) {
    Layout(modifier = modifier.fillMaxWidth().heightIn(min = 48.dp), content = {
        Row(verticalAlignment = Alignment.CenterVertically, content = leading)
        Box(Modifier.semantics { heading() }, contentAlignment = Alignment.Center) {
            ProvideTextStyle(LocalTextStyle.current.copy(textAlign = TextAlign.Center), title)
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }) { slots, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val side = loose.copy(maxWidth = width / 2)
        val left = slots[0].measure(side)
        val right = slots[2].measure(side)
        val space = width - 2 * maxOf(left.width, right.width)
        val stacked = space < (84.dp.toPx() * fontScale)
        val center = slots[1].measure(loose.copy(maxWidth = if (stacked) width else space))
        val bar = maxOf(left.height, right.height)
        val height = (if (stacked) bar + center.height else maxOf(bar, center.height))
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            val row = if (stacked) bar else height
            left.placeRelative(0, (row - left.height) / 2)
            right.placeRelative(width - right.width, (row - right.height) / 2)
            center.placeRelative((width - center.width) / 2, if (stacked) bar else (height - center.height) / 2)
        }
    }
}

@Composable
internal fun InkButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                       tonal: Boolean = false, compact: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val fill = when {
        !enabled -> c.onSurface.copy(.12f)
        tonal -> c.primaryContainer
        else -> c.primary
    }
    // Keep the 48 dp touch target even when the brush stroke is visually smaller.
    val ground = if (tonal) Modifier.background(fill, NoteShape) else Modifier.inkWash(fill, compact)
    Button(onClick, modifier.heightIn(min = if (compact) 48.dp else 50.dp).then(ground).indication(source, LocalIndication.current),
        enabled, shape = if (tonal) NoteShape else MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, disabledContainerColor = Color.Transparent, contentColor = if (tonal) c.onPrimaryContainer else c.onPrimary),
        interactionSource = source, elevation = null,
        contentPadding = PaddingValues(horizontal = if (compact) 13.dp else 22.dp, vertical = if (compact) 6.dp else 10.dp)) {
        ProvideTextStyle(ButtonLabel) { content() }
    }
}

@Composable
internal fun LineButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    OutlinedButton(onClick, modifier.heightIn(min = 50.dp).indication(source, LocalIndication.current), enabled,
        interactionSource = source, shape = RoundedCornerShape(50),
        border = BorderStroke(1.25.dp, if (enabled) c.outline else c.outline.copy(.45f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.onSurface),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
        ProvideTextStyle(ButtonLabel) { content() }
    }
}

// Home navigation uses bare icons. Sheets and dialogs keep their own chrome.
@Composable
internal fun NavIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    IconButton(onClick = click, enabled = enabled, interactionSource = source,
        modifier = Modifier.size(48.dp).indication(source, LocalIndication.current)) {
        Icon(icon, label, Modifier.size(22.dp))
    }
}

@Composable
internal fun MistIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, click: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    IconButton(onClick = click, enabled = enabled, interactionSource = source,
        modifier = Modifier.size(48.dp).indication(source, LocalIndication.current)) {
        Icon(icon, label, Modifier.size(40.dp).background(c.surface.copy(.80f), CircleShape)
                .border(1.dp, c.outline.copy(if (enabled) .92f else .4f), CircleShape).padding(10.dp),
            tint = if (enabled) c.onSurfaceVariant else c.onSurface.copy(alpha = .38f))
    }
}

@Composable
internal fun CreateButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
                         enabled: Boolean = true, tonal: Boolean = false) {
    InkButton(onClick, modifier, enabled, tonal = tonal, compact = true) {
        Icon(InkIcon.Plus, null, Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CreateFab(label: String, modifier: Modifier, onClick: () -> Unit) {
    CreateButton(label, onClick, modifier.semantics { contentDescription = label })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PaperSheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    InkSheet(close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=16.dp).padding(bottom=18.dp), verticalArrangement=Arrangement.spacedBy(6.dp)) {
            PaperHeader(actions = { IconButton(onClick = close) { Icon(InkIcon.X, "关闭面板") } }) {
                Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            InkRule(Modifier.padding(bottom = 6.dp))
            content()
        }
    }
}
