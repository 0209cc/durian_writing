package com.liulian.writing

import kotlinx.coroutines.CancellationException
import org.json.JSONObject

private fun JSONObject.only(vararg fields: String) {
    require(keys().asSequence().all { it in fields }) { "含无关参数，请只提交本次操作需要的字段。" }
}

private fun String.heading(limit: Int): String {
    require(codePointCount(0, length) in 1..limit && none(Char::isISOControl)) {
        "标题应为 1–$limit 字的单行文本。"
    }
    return this
}

private fun JSONObject.chapterTitle() = stringArg("title").trim().spacedHeading().heading(120)

internal fun Book.prepareCatalogEdit(args: JSONObject): BookEdit {
    require(chapters.all { it.id.isNotBlank() } && chapters.distinctBy { it.id }.size == chapters.size) {
        "目录存在异常章节标识，不能安全修改。"
    }
    val entries = chapters.toMutableList()
    val mode = args.stringArg("mode")
    val target: Chapter
    val preview: String
    val action: String
    val position: Int
    if (mode == "新增") {
        args.only("mode", "title", "position")
        position = args.pageArg("position", chapters.size + 1)
        require(position in 1..(chapters.size + 1)) { "插入位置超出目录范围。" }
        target = Chapter(title = args.chapterTitle())
        entries.add(position - 1, target)
        preview = "在目录第 $position 位插入空白章《${target.title}》，保留原有章节和章号。"
        action = "新增章节"
    } else {
        val number = args.pageArg("chapter", 0)
        val source = requireNotNull(chapters.getOrNull(number - 1)) { "请传从 1 开始的目录序号 chapter。" }
        require(source.id == args.stringArg("id")) { "章序与 id 不符，请重新读取最新目录。" }
        when (mode) {
            "改名" -> {
                args.only("mode", "chapter", "id", "title")
                require(!source.finalized) { "该章已定稿，重新打开修改后才能改名。" }
                val name = args.chapterTitle()
                require(name != source.title) { "章名没有变化。" }
                target = source.copy(title = name, modified = System.currentTimeMillis())
                position = number
                entries[number - 1] = target
                preview = "原章名：${source.title}\n新章名：$name"
                action = "修改章名"
            }
            "移动" -> {
                args.only("mode", "chapter", "id", "position")
                position = args.pageArg("position", 0)
                require(position in 1..chapters.size && position != number) { "请指定不同的有效目录位置。" }
                target = entries.removeAt(number - 1)
                entries.add(position - 1, target)
                preview = "将《${source.title}》从目录第 $number 位移动到第 $position 位，不改动章名和正文。"
                action = "移动章节"
            }
            else -> throw IllegalArgumentException("未知目录操作。")
        }
    }
    val next = copy(chapters = entries, current = entries.indexOfFirst { it.id == chapter.id })
    return BookEdit(next, action, "目录第 $position 位 · ${target.title}", preview, target.id)
}

internal fun Book.coverLabel(): String =
    if (coverImage.isNotEmpty()) "自选图片" else bindingNames.getOrNull(cover) ?: "默认封面"

internal class CoverPreview(val style: Int, val image: String, val title: String)

internal suspend fun Book.prepareProfileEdit(
    args: JSONObject,
    attachments: List<ChatFile>,
    encode: suspend (ChatFile) -> String,
): BookEdit {
    args.only("title", "blurb", "cover", "image")
    require(args.length() > 0) { "请指定要修改的作品信息。" }
    require(!args.has("cover") || !args.has("image")) { "内置样式和图片封面只能选一个。" }
    var next = this
    val changes = mutableListOf<String>()
    val fields = mutableListOf<String>()
    if (args.has("title")) {
        val name = args.stringArg("title").trim().heading(50)
        if (name != title) {
            next = next.copy(title = name)
            changes += "书名：《$title》 → 《$name》"
            fields += "书名"
        }
    }
    if (args.has("blurb")) {
        val text = args.stringArg("blurb")
        require(text.codePointCount(0, text.length) <= 1000 && '\u0000' !in text && (text.isEmpty() || text.isNotBlank())) {
            "简介最多 1000 字，清空请传空串。"
        }
        if (text != blurb) {
            next = next.copy(blurb = text)
            changes += "原简介：${blurb.ifBlank { "（无）" }}\n新简介：${text.ifBlank { "（清空）" }}"
            fields += "简介"
        }
    }
    if (args.has("cover")) {
        val style = bindingNames.indexOf(args.stringArg("cover"))
        require(style >= 0) { "请选择已有封面样式。" }
        next = next.copy(cover = style, coverImage = "")
    } else if (args.has("image")) {
        val name = args.stringArg("image")
        val file = attachments.singleOrNull { it.name == name }
        require(file != null && file.kind == "image" && file.sourceId != null) { "请指定本轮已添加的图片附件原文件名。" }
        val image = try {
            encode(file)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw IllegalArgumentException("封面图片读取失败，请重新添加有效图片。")
        }
        require(image.isNotBlank()) { "封面图片为空。" }
        next = next.copy(coverImage = image)
    }
    if (next.cover != cover || next.coverImage != coverImage) {
        changes += "封面：${coverLabel()} → ${args.optString("image", next.coverLabel())}"
        fields += "封面"
    }
    return BookEdit(next, "修改作品信息", fields.joinToString("、"), changes.joinToString("\n\n"))
}
