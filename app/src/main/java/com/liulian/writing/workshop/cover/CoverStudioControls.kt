package com.liulian.writing

import android.graphics.Bitmap
import android.graphics.Typeface
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PosterPreview(
    design: CoverDesign,
    background: Bitmap?,
    song: Typeface,
    modifier: Modifier,
    selected: Boolean? = null,
    select: (Boolean) -> Unit = {},
    change: (CoverDesign) -> Unit = {},
) {
    val current by rememberUpdatedState(design)
    val active by rememberUpdatedState(selected)
    val update by rememberUpdatedState(change)
    val choose by rememberUpdatedState(select)
    val edit = selected != null
    val description =
        listOf("封面预览", design.title.takeIf { it.shown }?.text, design.author.takeIf { it.shown }?.text)
            .filterNotNull()
            .joinToString("，")
    val shape = MaterialTheme.shapes.extraSmall
    Canvas(
        modifier
            .aspectRatio(posterWidth.toFloat() / design.height, matchHeightConstraintsFirst = true)
            .shadow(5.dp, shape)
            .clip(shape)
            .semantics { contentDescription = description }
            .pointerInput(edit) {
                if (edit)
                    detectTapGestures { tap ->
                        val byline = active ?: return@detectTapGestures
                        listOf(!byline, byline)
                            .firstOrNull {
                                val layer = current.layer(it)
                                layer.shown &&
                                    layer
                                        .box(current.height)
                                        .contains(
                                            tap.x / size.width * posterWidth,
                                            tap.y / size.height * current.height,
                                        )
                            }
                            ?.let { choose(it) }
                    }
            }
            .pointerInput(edit) {
                if (!edit) return@pointerInput
                var moving: Boolean? = null
                var resize = false
                var initial = current.title
                var delta = Offset.Zero
                val grab = 20.dp.toPx()
                detectDragGestures(
                    onDragStart = { tap ->
                        val byline = active ?: return@detectDragGestures
                        val layer = current.layer(byline)
                        resize =
                            layer.shown &&
                                abs(tap.x - size.width * (layer.x + layer.width / 2)) < grab &&
                                abs(tap.y - size.height * (layer.y + layer.height / 2)) < grab
                        moving =
                            if (resize) byline
                            else
                                listOf(byline, !byline).firstOrNull {
                                    val target = current.layer(it)
                                    target.shown &&
                                        abs(tap.x - size.width * target.x) <=
                                            maxOf(grab, target.width * size.width / 2) &&
                                        abs(tap.y - size.height * target.y) <=
                                            maxOf(grab, target.height * size.height / 2)
                                }
                        moving?.let {
                            initial = current.layer(it)
                            choose(it)
                        }
                        delta = Offset.Zero
                    }
                ) { event, amount ->
                    val target = moving ?: return@detectDragGestures
                    event.consume()
                    delta += amount
                    val dx = delta.x / size.width
                    val dy = delta.y / size.height
                    val next =
                        if (resize) {
                            val left = initial.x - initial.width / 2
                            val top = initial.y - initial.height / 2
                            val w = (initial.width + dx).coerceIn(.14f, maxOf(.14f, 1 - left))
                            val h = (initial.height + dy).coerceIn(.08f, maxOf(.08f, 1 - top))
                            initial.copy(x = left + w / 2, y = top + h / 2, width = w, height = h)
                        } else initial.copy(x = initial.x + dx, y = initial.y + dy)
                    update(current.replace(target, next))
                }
            }
    ) {
        drawIntoCanvas { c ->
            val native = c.nativeCanvas
            native.save()
            native.scale(size.width / posterWidth, size.height / design.height)
            native.drawPoster(design, background, song)
            native.restore()
        }
        selected?.let { byline ->
            val item = design.layer(byline)
            if (item.shown) {
                val origin = Offset((item.x - item.width / 2) * size.width, (item.y - item.height / 2) * size.height)
                val frame = Size(item.width * size.width, item.height * size.height)
                drawRect(Color.Black.copy(alpha = .5f), origin, frame, style = Stroke(2.dp.toPx()))
                drawRect(Color.White, origin, frame, style = Stroke(1.dp.toPx()))
                val corner = origin + Offset(frame.width, frame.height)
                drawCircle(Color.Black.copy(alpha = .55f), 6.dp.toPx(), corner)
                drawCircle(Color.White, 5.dp.toPx(), corner)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(labels: List<String>, active: Int, choose: (Int) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            InkChoice(active == index, { choose(index) }, { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
}

@Composable
internal fun ArtworkTools(
    design: CoverDesign,
    change: (CoverDesign) -> Unit,
    label: String,
    settings: () -> Unit,
    polish: () -> Unit,
    generate: () -> Unit,
    pick: () -> Unit,
    builtIn: () -> Unit,
    custom: Boolean,
    ready: Boolean,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LineButton(pick, Modifier.weight(1f), ready) {
            Icon(InkIcon.ImagePlus, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("本地图片")
        }
        LineButton(builtIn, Modifier.weight(1f), ready && custom) { Text("内置山景") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("画面描述", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(
            "${design.prompt.codePointCount(0, design.prompt.length)}/200",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(polish, enabled = ready && design.prompt.isNotBlank()) {
            Icon(InkIcon.WandSparkles, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("AI 润色")
        }
    }
    PaperField(
        design.prompt,
        { if (ready) change(design.copy(prompt = it.coverLimit(200))) },
        Modifier.fillMaxWidth(),
        placeholder = { Text("例如：薄雾漫过江心，一叶孤舟迎着晨光驶向远山。") },
        minLines = 3,
        maxLines = 5,
    )
    Text("视觉风格", style = MaterialTheme.typography.titleSmall)
    Choices(posterStyles, design.style) { if (ready) change(design.copy(style = it)) }
    Text("色调", style = MaterialTheme.typography.titleSmall)
    Choices(posterTones, design.tone) { if (ready) change(design.copy(tone = it)) }
    ActionLine(InkIcon.Settings, "生图 API 设置", if (label.isBlank()) "尚未配置图片模型" else "") { if (ready) settings() }
    InkButton(generate, Modifier.fillMaxWidth(), ready && design.prompt.isNotBlank()) {
        Icon(InkIcon.Sparkles, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("生成底图")
    }
    Text(
        "生成会调用所设图片模型，润色使用写作模型并附带书名。服务商可能收费。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private val palette =
    listOf(
        "月白" to 0xffffffff,
        "墨黑" to 0xff101817,
        "玉色" to 0xffbde7db,
        "淡金" to 0xfffff8e5,
        "赤金" to 0xffffc46b,
        "朱红" to 0xffb52e38,
        "赭石" to 0xffa95b34,
        "青蓝" to 0xff1d6890,
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LetteringTools(
    design: CoverDesign,
    byline: Boolean,
    select: (Boolean) -> Unit,
    change: (CoverDesign) -> Unit,
) {
    val item = design.layer(byline)
    fun update(next: CoverLettering) = change(design.replace(byline, next))
    Row(verticalAlignment = Alignment.CenterVertically) {
        listOf("书名", "作者").forEachIndexed { index, name ->
            val layer = design.layer(index == 1)
            InkChoice(
                byline == (index == 1),
                { select(index == 1) },
                { Text(name) },
                modifier = Modifier.padding(end = 8.dp),
                leadingIcon = { Icon(if (layer.visible) InkIcon.Eye else InkIcon.EyeOff, null, Modifier.size(18.dp)) },
            )
        }
        Spacer(Modifier.weight(1f))
        TextButton({
            val reset = CoverDesign.initial(design.title.text, design.author.text)
            change(design.copy(title = reset.title, author = reset.author))
            select(false)
        }) {
            Text("重置排版")
        }
    }
    val name = if (byline) "作者" else "书名"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("显示$name", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(item.visible, { update(item.copy(visible = it)) }, Modifier.semantics { contentDescription = "显示$name" })
    }
    if (!item.visible) {
        Text(
            "打开后可编辑并拖动${name}。关闭的文字层不会出现在成图中。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    PaperField(
        item.text,
        { update(item.copy(text = it.coverLimit(if (byline) 30 else 120))) },
        Modifier.fillMaxWidth(),
        label = { Text(if (byline) "作者名（自动加“著”）" else "封面书名（可换行）") },
        singleLine = byline,
        maxLines = if (byline) 1 else 4,
    )
    Text(
        "拖动文字移动位置，拖动右下角调整大小。文字过长时会自动缩小。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        InkChoice(
            item.vertical,
            { update(item.copy(vertical = !item.vertical, width = item.height, height = item.width)) },
            { Text(if (item.vertical) "竖排" else "横排") },
            role = Role.Checkbox,
        )
        InkChoice(item.bold, { update(item.copy(bold = !item.bold)) }, { Text("加粗") }, role = Role.Checkbox)
        InkChoice(item.stroke, { update(item.copy(stroke = !item.stroke)) }, { Text("描边") }, role = Role.Checkbox)
        InkChoice(item.shadow, { update(item.copy(shadow = !item.shadow)) }, { Text("阴影") }, role = Role.Checkbox)
    }
    Choices(posterFonts, item.font) { update(item.copy(font = it)) }
    MeasureSlider("字号", item.size.toFloat(), 24f..300f) { update(item.copy(size = it.roundToInt())) }
    FlowRow(Modifier.selectableGroup()) {
        palette.forEach { (label, value) ->
            val selected = item.color == value.toInt()
            Box(
                Modifier.size(48.dp)
                    .clip(CircleShape)
                    .selectable(selected, role = Role.RadioButton) { update(item.copy(color = value.toInt())) }
                    .semantics { contentDescription = label }
                    .padding(6.dp)
                    .border(
                        if (selected) 3.dp else 1.dp,
                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        CircleShape,
                    )
                    .padding(4.dp)
                    .background(Color(value), CircleShape)
            )
        }
    }
    var custom by remember(byline, item.color) { mutableStateOf("%06X".format(item.color and 0xffffff)) }
    PaperField(
        custom,
        { text ->
            custom = text.removePrefix("#").take(6)
            if (custom.length == 6) custom.toIntOrNull(16)?.let { update(item.copy(color = it)) }
        },
        Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text("自定义字色（六位色值）") },
        isError = custom.length != 6 || custom.toIntOrNull(16) == null,
    )
    MeasureSlider("水平位置", item.x * 100, 0f..100f) { update(item.copy(x = it / 100)) }
    MeasureSlider("垂直位置", item.y * 100, 0f..100f) { update(item.copy(y = it / 100)) }
    MeasureSlider("文字框宽", item.width * 100, 14f..98f) { update(item.copy(width = it / 100)) }
    MeasureSlider("文字框高", item.height * 100, 8f..98f) { update(item.copy(height = it / 100)) }
}

@Composable
private fun MeasureSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Slider(value, set, Modifier.weight(1f).semantics { contentDescription = label }, valueRange = range)
        Text(value.roundToInt().toString(), style = MaterialTheme.typography.labelLarge)
    }
}
