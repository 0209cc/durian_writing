package com.liulian.writing

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.*
import java.nio.charset.CharacterCodingException
import okio.utf8Size
import org.json.JSONObject

internal const val SOURCE_LIMIT = 50 * 1024 * 1024
internal const val SOURCE_TOO_LARGE = "书源超过 50 MB，请拆分后导入"

// 不依赖文件管理器或服务器报告的大小，压缩响应按解压后的实际字节计数
private class SourceInput(input: InputStream) : FilterInputStream(input) {
    private var remaining = SOURCE_LIMIT

    override fun read(): Int =
        super.read().also {
            if (it >= 0 && --remaining < 0) throw StudyError(SOURCE_TOO_LARGE)
        }

    override fun read(bytes: ByteArray, offset: Int, size: Int): Int =
        super.read(bytes, offset, minOf(size, remaining + 1)).also {
            if (it > 0) remaining -= it
            if (remaining < 0) throw StudyError(SOURCE_TOO_LARGE)
        }
}

private val groups = setOf("ruleSearch", "ruleBookInfo", "ruleToc", "ruleContent")
private val fields =
    setOf(
        "bookSourceName",
        "bookSourceUrl",
        "searchUrl",
        "enabled",
        "enable",
        "searchOnly",
        "ruleSearchUrl",
        "ruleSearchList",
        "ruleSearchName",
        "ruleSearchAuthor",
        "ruleSearchNoteUrl",
        "ruleSearchBookUrl",
        "ruleSearchCoverUrl",
        "ruleSearchIntroduce",
        "ruleSearchIntro",
        "ruleCoverUrl",
        "ruleIntroduce",
        "ruleBookIntroduce",
        "ruleChapterName",
        "ruleChapterList",
        "ruleContentUrl",
        "ruleBookContent",
        "ruleChapterUrl",
        "ruleTocUrl",
        "ruleChapterUrlNext",
        "ruleChapterListNext",
        "ruleContentUrlNext",
        "ruleBookContentNext",
    )
private val rules =
    setOf(
        "bookList",
        "name",
        "author",
        "bookUrl",
        "coverUrl",
        "intro",
        "tocUrl",
        "chapterList",
        "chapterName",
        "chapterUrl",
        "nextTocUrl",
        "content",
        "nextContentUrl",
    )

// 只取应用实际使用的字段，跳过整段脚本库、图片和登录配置
private fun JsonReader.sourceObject(nested: Boolean = false): JSONObject {
    val obj = JSONObject()
    beginObject()
    while (hasNext()) {
        val key = nextName()
        val group = !nested && key in groups
        when {
            !group && key !in (if (nested) rules else fields) -> skipValue()
            group && peek() == JsonToken.BEGIN_OBJECT -> obj.put(key, sourceObject(true))
            peek() == JsonToken.STRING -> obj.put(key, nextString())
            peek() == JsonToken.BOOLEAN -> obj.put(key, nextBoolean())
            else -> skipValue()
        }
    }
    endObject()
    return obj
}

internal fun readSourceBatch(input: InputStream, existing: List<StudySource>): SourceBatch =
    readSourceRows(InputStreamReader(SourceInput(input), Charsets.UTF_8.newDecoder()), existing)

internal fun readSourceBatch(raw: String, existing: List<StudySource>): SourceBatch {
    if (raw.length > SOURCE_LIMIT || raw.utf8Size() > SOURCE_LIMIT) throw StudyError(SOURCE_TOO_LARGE)
    return readSourceRows(raw.reader(), existing)
}

internal fun parseStudySources(json: String): List<StudySource> =
    readSourceRows(json.reader(), emptyList(), strict = true).additions

private fun readSourceRows(reader: Reader, existing: List<StudySource>, strict: Boolean = false): SourceBatch {
    val seen = existing.mapTo(hashSetOf()) { it.resolve(it.url) }
    val added = mutableListOf<StudySource>()
    val skipped = mutableListOf<String>()
    var duplicates = 0
    var count = 0
    val input = JsonReader(reader).apply { strictness = Strictness.STRICT }
    fun row() {
        count++
        val obj = if (input.peek() == JsonToken.BEGIN_OBJECT) input.sourceObject() else null
        if (obj == null) input.skipValue()
        try {
            // 外部文件也可能写了 searchOnly，不能把它当作本机存档跳过兼容处理。
            if (obj == null) throw StudyError("不是书源对象")
            val source = parseStudySource(obj, saved = strict && obj.has("searchOnly"))
            if (strict || seen.add(source.resolve(source.url))) added += source else duplicates++
        } catch (e: StudyError) {
            if (strict) throw e
            val label = obj?.optString("bookSourceName")?.trim()?.take(48).orEmpty().ifBlank { "第 $count 项" }
            skipped += "$label：${e.message.orEmpty().take(90)}"
        }
    }
    try {
        when (input.peek()) {
            JsonToken.BEGIN_ARRAY -> {
                input.beginArray()
                while (input.hasNext()) row()
                input.endArray()
            }
            JsonToken.BEGIN_OBJECT -> row()
            else -> throw StudyError("请提供书源 JSON 对象或数组")
        }
        if (count == 0 || input.peek() != JsonToken.END_DOCUMENT) throw StudyError("请提供完整的书源 JSON")
    } catch (_: CharacterCodingException) {
        throw StudyError("请使用 UTF-8 编码的 JSON 文件")
    } catch (_: com.google.gson.stream.MalformedJsonException) {
        throw StudyError("请检查书源 JSON 格式，网络导入需使用 JSON 直链")
    } catch (_: EOFException) {
        throw StudyError("书源 JSON 不完整")
    }
    return SourceBatch(added, duplicates, skipped)
}
