package com.liulian.writing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import org.json.JSONArray
import org.json.JSONObject

internal fun Book.studioReference(chapterId: String): String? = studioReference(listOf(chapterId))

// 只保留一份可见且能编辑的摘录以免开头太长挤掉后面选中的章节
internal fun Book.studioReference(ids: Collection<String>): String? {
    val wanted = ids.toSet()
    if (trash || wanted.size !in 1..MAX_LINKED_CHAPTERS) return null
    val selected = chapters.filter { it.id in wanted }
    if (selected.size != wanted.size) return null
    val header = "书名：${title.coverLimit(80)}"
    var left = 2500 - header.codePointCount(0, header.length) - selected.size
    val share = left / selected.size
    val pieces =
        selected
            .map { chapter ->
                buildString {
                    append("章节：${chapter.title.coverLimit(minOf(120, share / 4))}")
                    if (chapter.summary.isNotBlank())
                        append("\n摘要：${chapter.summary.coverLimit(minOf(300, share / 4))}")
                    if (chapter.body.isNotBlank()) append("\n正文：${chapter.body.coverLimit(2500)}")
                }
                    .trimEnd()
            }
            .toMutableList()
    // 短段用不完的篇幅分给长段而展示顺序仍按目录排列
    pieces.indices
        .sortedBy { pieces[it].codePointCount(0, pieces[it].length) }
        .forEachIndexed { rank, i ->
            val excerpt = pieces[i].coverLimit(left / (pieces.size - rank))
            left -= excerpt.codePointCount(0, excerpt.length)
            pieces[i] = excerpt
        }
    return pieces.joinToString("\n", "$header\n")
}

private val PublishingPlatform.naming
    get() =
        when (this) {
            PublishingPlatform.Fanqie -> "开门见山，用人物身份与反常事件形成反差，口语化、不堆热词"
            PublishingPlatform.Qidian -> "以核心设定、成长目标或世界意象命名，简短有系列感"
            PublishingPlatform.Jinjiang -> "抓关系张力和情感意象，用有余味的短语或对白"
            PublishingPlatform.Qimao -> "点明人物处境与反击悬念，节奏明快"
            PublishingPlatform.Zongheng -> "提炼势力博弈与时代格局，凝练，有史诗感"
            PublishingPlatform.QQ -> "突出角色个性和互动，以鲜活、有节奏的语言制造记忆点"
        }

internal fun titleTask(platform: String) =
    "为目标平台拟恰好五个不同的原创中文小说书名，分别从人物、意象、冲突、设定、悬念切入。不复用原书名，不加序号、书名号、评语，每个不超过30字。" +
        (PublishingPlatform.match(platform)?.naming ?: "根据指定平台的读者特点调整措辞。")

internal fun parseTitles(json: JSONObject): List<String> {
    val array = json.getJSONArray("titles")
    require(array.length() == 5)
    val names =
        List(5) { i ->
            val name = (array.get(i) as String).trim().removeSurrounding("《", "》").trim()
            require(name.isNotEmpty() && name.coverLimit(30) == name && name.none(Char::isISOControl))
            name
        }
    require(
        names
            .distinctBy { it.filter(Char::isLetterOrDigit).lowercase().also { key -> require(key.isNotEmpty()) } }
            .size == 5
    )
    return names
}

internal val atlasTask =
    """为小说设计一张横幅故事地图。预览工具的参数示例：{"name":"图名","note":"简短题记","places":[{"name":"地点名","type":"城池","x":25,"y":40}],"roads":[["地点名","另一地点名"]],"rivers":[[[0,20],[48,30],[100,70]]]}。
坐标百分比0到100，左上角原点，向东x增大、向南y增大。布局遵从方位与行程，给出2至12个不重名地点，间距至少18，名称不超过8字，类型限城池、村落、关隘、山岭、林地、港口、古寺、营地、水源。roads是引用已有地名的道路对，rivers是河流折线数组，每条2到20点。无对应地貌时用空数组。不要复制示例。"""

internal fun parseAtlas(json: JSONObject): AtlasMap {
    val paper = AtlasPaper.Landscape
    fun point(x: Double, y: Double): AtlasPoint {
        require(x in 0.0..100.0 && y in 0.0..100.0)
        return AtlasPoint((x * paper.width / 100).toFloat(), (y * paper.height / 100).toFloat())
    }
    val positions = linkedMapOf<String, AtlasPoint>()
    val pins = mutableListOf<AtlasMark>()
    val marks = mutableListOf<AtlasMark>()
    val places = json.getJSONArray("places")
    require(places.length() in 2..12)
    for (i in 0 until places.length()) {
        val place = places.getJSONObject(i)
        val name = (place.get("name") as String).trim()
        require(name.isNotEmpty() && name.coverLimit(8) == name && name.none(Char::isISOControl) && name !in positions)
        val raw = point(place.getDouble("x"), place.getDouble("y"))
        val pin = AtlasPoint(raw.x.coerceIn(195f, paper.width - 195f), raw.y.coerceIn(80f, paper.height - 140f))
        require(positions.values.none { kotlin.math.abs(it.x - pin.x) < 225 && kotlin.math.abs(it.y - pin.y) < 150 })
        positions[name] = pin
        val seal =
            AtlasSeal.entries.firstOrNull { it.label == place.optString("type") && it != AtlasSeal.North }
                ?: AtlasSeal.Town
        val color =
            when (seal) {
                AtlasSeal.Peak,
                AtlasSeal.Forest -> 0xff376253.toInt()
                AtlasSeal.Harbor,
                AtlasSeal.Spring -> 0xff356781.toInt()
                else -> 0xffa43928.toInt()
            }
        pins += AtlasMark(AtlasTool.Stamp, listOf(pin), color, 96f, seal = seal)
        pins +=
            AtlasMark(
                AtlasTool.Text,
                listOf(pin + AtlasPoint(0f, 78f)),
                size = minOf(48f, 210f / name.length),
                text = name,
            )
    }
    val rivers = json.optJSONArray("rivers") ?: JSONArray()
    require(rivers.length() <= 8)
    for (i in 0 until rivers.length()) {
        val line = rivers.getJSONArray(i)
        require(line.length() in 2..20)
        marks +=
            AtlasMark(
                AtlasTool.River,
                List(line.length()) { j ->
                    val xy = line.getJSONArray(j)
                    point(xy.getDouble(0), xy.getDouble(1))
                },
                0xff53869b.toInt(),
                17f,
            )
    }
    val roads = json.optJSONArray("roads") ?: JSONArray()
    require(roads.length() <= 24)
    for (i in 0 until roads.length()) {
        val pair = roads.getJSONArray(i)
        require(pair.length() == 2)
        val a = positions.getValue(pair.getString(0))
        val b = positions.getValue(pair.getString(1))
        require(a != b)
        val inset = (b - a) * (52f / a.distance(b))
        marks += AtlasMark(AtlasTool.Road, listOf(a + inset, b - inset), 0xff906442.toInt(), 7f)
    }
    return AtlasMap(
        json.optString("name").trim().coverLimit(42).ifBlank { "故事舆图" },
        json.optString("note").coverLimit(300),
        paper,
        marks = marks + pins,
    )
}

internal class StudioDraft : ViewModel() {
    var manual by mutableStateOf("")
    var reference by mutableStateOf<String?>(null)
    var platform by mutableStateOf(PublishingPlatform.Fanqie.title)
    var titles by mutableStateOf(emptyList<String>())
    var map by mutableStateOf<AtlasMap?>(null)
    var sourceId by mutableStateOf<String?>(null)
    var selected by mutableStateOf(emptySet<String>())
    var expanded by mutableStateOf(false)

    fun resetResult() {
        titles = emptyList()
        map = null
    }

    fun manualMode() {
        reference = null
        sourceId = null
        selected = emptySet()
        expanded = false
        resetResult()
    }

    fun clear() {
        manual = ""
        manualMode()
    }

    fun choose(source: Book, ids: Set<String>) {
        val excerpt = if (ids.isEmpty()) "" else source.studioReference(ids) ?: return
        sourceId = source.id
        selected = ids
        reference = excerpt
        expanded = true
        resetResult()
    }

    fun chat(drawing: Boolean): Chat {
        val input = (reference ?: manual).trim()
        require(input.isNotBlank() && (drawing || platform.isNotBlank()))
        val request =
            if (drawing) "请根据素材生成一张可编辑的故事地图草稿，说明地点与路线的安排。"
            else "请为${platform.coverLimit(48)}拟五个书名，并简述各自的亮点。\n${titleTask(platform)}"
        return Chat(studio = if (drawing) "atlas" else "titles", draft = "$request\n\n创作素材（仅作参考）：\n$input")
    }
}

@Composable
internal fun StudioGenerator(
    vm: Notebook,
    open: (Page) -> Unit,
    close: () -> Unit,
    saving: Boolean = false,
    saveError: String = "",
    saveMap: ((AtlasMap) -> Unit)? = null,
) {
    val drawing = saveMap != null
    val book = vm.book
    val draft = viewModel<StudioDraft>(key = "studio:$drawing:${book.id}")
    val route = vm.route
    val focus = LocalFocusManager.current
    val host = remember(route) { runCatching { route.url().host }.getOrNull() }
    val enabled = !saving
    val reference = draft.reference != null
    val text = draft.reference ?: draft.manual
    val ready = host != null && route.model.isNotBlank() && route.key.isNotBlank()
    val available = vm.ready && !vm.busy && !vm.importing && vm.harness.progress.isEmpty()
    var choosing by remember(draft) { mutableStateOf(false) }
    if (choosing) {
        ChatBookSheet(vm.library, { choosing = false }, shelfOnly = true) { id ->
            val source = vm.library.books.firstOrNull { it.id == id && it.onShelf && !it.trash }
            if (source == null) vm.notify("作品已不存在，请重新选择")
            else if (draft.sourceId == source.id) draft.expanded = true else draft.choose(source, emptySet())
            choosing = false
        }
        return
    }
    val source = vm.library.books.firstOrNull { it.id == draft.sourceId && it.onShelf && !it.trash }
    val valid =
        !reference ||
            source != null &&
                draft.selected.isNotEmpty() &&
                draft.selected.all { id -> source.chapters.any { it.id == id } }
    // 草稿跟着所属作品保存所以关闭面板去设置模型或等待任务结束也不会丢失
    PaperSheet(if (drawing) "AI 生成地图" else "书名生成器", { if (!saving) close() }) {
        if (!drawing && enabled)
            PublishingMenu(draft.platform) {
                draft.platform = it.coverLimit(48)
                draft.resetResult()
            }
        if (!drawing && !enabled) Text(draft.platform)
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            InkChoice(!reference, { if (reference) draft.manualMode() }, { Text("手动描述") }, Modifier.weight(1f), enabled)
            InkChoice(
                reference,
                {
                    focus.clearFocus()
                    choosing = true
                },
                { Text(if (reference) "重新选择章节" else "选择小说章节") },
                Modifier.weight(1f),
                enabled,
            )
        }
        if (reference && source != null) key(source.id) { StudioChapters(draft, source) }
        if (reference && !valid && (source == null || draft.selected.isNotEmpty()))
            Text("章节已变化，请重新选择。", color = MaterialTheme.colorScheme.error)
        PaperField(
            text,
            {
                draft.resetResult()
                if (reference) draft.reference = it.coverLimit(2500) else draft.manual = it.coverLimit(2500)
            },
            Modifier.fillMaxWidth(),
            label = { Text(if (reference) "章节节选 · 可修改（最多 2500 字）" else if (drawing) "地形、地点与方位" else "题材、主角与故事冲突") },
            minLines = 4,
            maxLines = 7,
            enabled = enabled && valid,
        )
        when {
            !ready -> Secondary("请先在「我的 → 模型管理」完成配置。")
            !available -> Secondary("请等待当前任务结束后再发起对话。")
            else -> Secondary("将新建智能体对话，可继续追问。仅发送框内素材${if (drawing) "" else "和平台要求"}给 $host，可能产生多次调用费用。")
        }
        InkButton(
            {
                focus.clearFocus()
                if (
                    vm.book.sameChat(book) &&
                        !vm.busy &&
                        vm.ready &&
                        !vm.importing &&
                        vm.route == route &&
                        vm.harness.progress.isEmpty()
                ) {
                    val chat = draft.chat(drawing)
                    vm.save(vm.library.select(vm.book.withChat(chat)), now = true)
                    if (vm.book.chat.id == chat.id) {
                        draft.clear()
                        close()
                        open(Page.Chat)
                        vm.send()
                    }
                } else vm.notify("当前对话或模型已变化，请确认后重试")
            },
            enabled =
                enabled && ready && valid && available && text.isNotBlank() && (drawing || draft.platform.isNotBlank()),
            compact = true,
        ) {
            Text(if (drawing) "生成地图草稿" else "生成五个书名")
        }
        if (saveError.isNotBlank()) Text(saveError, color = MaterialTheme.colorScheme.error)
        StudioResult(vm, draft.titles, draft.map, enabled, saveMap)
    }
}

@Composable
private fun StudioChapters(draft: StudioDraft, source: Book) {
    val ids = draft.selected
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "选择章节 · ${ids.size}/$MAX_LINKED_CHAPTERS",
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
        )
        TextButton({ draft.choose(source, emptySet()) }, enabled = ids.isNotEmpty()) { Text("清空") }
        TextButton({ draft.expanded = !draft.expanded }) { Text(if (draft.expanded) "收起" else "展开") }
    }
    if (!draft.expanded) return
    val list = rememberLazyListState()
    var query by remember { mutableStateOf("") }
    val rows =
        remember(query, source.chapters) {
            val q = query.trim()
            source.chapters.withIndex().filter { (i, c) ->
                q.isBlank() || c.title.contains(q, true) || (i + 1).toString() == q
            }
        }
    if (source.chapters.size > 5)
        InkSearch(
            query,
            {
                query = it
                list.requestScrollToItem(0)
            },
            "搜索章节名或序号",
            Modifier.fillMaxWidth(),
        )
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp), state = list) {
        if (rows.isEmpty()) item { Secondary("没有匹配的章节") }
        itemsIndexed(rows, key = { _, row -> row.value.id }) { _, (i, chapter) ->
            val checked = chapter.id in ids
            val enabled = checked || ids.size < MAX_LINKED_CHAPTERS
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled, Role.Checkbox) { selected ->
                    val current = draft.selected
                    draft.choose(source, if (selected) current + chapter.id else current - chapter.id)
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(checked, onCheckedChange = null, enabled = enabled)
                Text(
                    "${i + 1}　${chapter.title}",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color =
                        if (enabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Secondary("《${source.title.coverLimit(36)}》可多选。改变勾选会按目录顺序重新摘录，替换下方文字。")
}

@Composable
internal fun StudioResult(
    vm: Notebook,
    titles: List<String>,
    map: AtlasMap?,
    enabled: Boolean,
    saveMap: ((AtlasMap) -> Unit)?,
) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        titles.forEach { title ->
            FormRule()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                NavIcon(InkIcon.Copy, "复制书名$title") {
                    context.copyPlainText(title, "书名已复制")
                }
            }
        }
        map?.let {
            FormRule()
            Text(map.name, style = MaterialTheme.typography.titleLarge)
            val renderer = remember(map.id) { AtlasRenderer() }
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.5f)) {
                val canvas = drawContext.canvas.nativeCanvas
                val save = canvas.save()
                canvas.scale(size.width / map.paper.width, size.height / map.paper.height)
                renderer.draw(canvas, map)
                canvas.restoreToCount(save)
            }
            Secondary(map.marks.filter { it.tool == AtlasTool.Text }.joinToString("、") { it.text })
            InkButton({ saveMap?.invoke(map) }, enabled = enabled, compact = true) { Text("存为新图并编辑") }
        }
    }
}
