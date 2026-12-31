package com.liulian.writing

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken

internal enum class MarketSource(val label: String, val urls: List<String>) {
    Market(
        "DSH Go 市场",
        listOf("https://dl.chimneys.ai/market/index.json", "https://go.chimneys.ai/market/index.json"),
    ),
    Pro(
        "Market Pro",
        listOf(
            "https://dsh-market-pro.com/index.json",
            "https://fastly.jsdelivr.net/gh/bruc3van/awesome-dsh-plugin-pro@main/data/dsh-market-index.json",
            "https://cdn.jsdelivr.net/gh/bruc3van/awesome-dsh-plugin-pro@main/data/dsh-market-index.json",
            "https://bruc3van.com/dsh-plugins/index.json",
        ),
    ),
    Find("DSHFind", listOf("https://api.dshfind.com/market/dsh-index.json")),
}

internal data class MarketEntry(
    val plugin: WritingPlugin,
    val source: MarketSource? = null,
    val category: String = "",
    val author: String = "",
    val keywords: String = "",
    val risk: String = "",
    val withdrawn: Set<String> = emptySet(),
) {
    fun matches(query: String): Boolean = query.isBlank() || plugin.title.contains(query, true) ||
        plugin.name.contains(query, true) || plugin.summary.contains(query, true) ||
        author.contains(query, true) || keywords.contains(query, true) || category.contains(query, true)

    fun updates(local: WritingPlugin): Boolean = plugin.name == local.name &&
        marketVersionCompare(plugin.version, local.version) > 0
}

private const val number = "(?:0|[1-9][0-9]*)"
private const val preId = "(?:$number|[0-9]*[A-Za-z-][A-Za-z0-9-]*)"
private val exactVersion = Regex("$number\\.$number\\.$number(?:-$preId(?:\\.$preId)*)?(?:\\+[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*)?")
private val packageName = Regex("(?:@[a-z0-9][a-z0-9._-]*/)?[a-z0-9][a-z0-9._-]*")
private val sha512 = Regex("sha512-[A-Za-z0-9+/]{86}==")

internal fun validMarketSpec(name: String, version: String, integrity: String): Boolean =
    name.length in 1..214 && packageName.matches(name) &&
        version.length in 1..128 && exactVersion.matches(version) &&
        (integrity.isEmpty() || sha512.matches(integrity))

private val clientName = Regex("client-ui|web-ui|webui|(?:^|[-/])(?:themes?|skins?|flutter)(?:-|$)")
private val clientCategories = setOf(
    "ui", "skin", "skins", "theme", "themes", "client", "clients", "web", "webui", "web-ui", "ui-experience", "flutter",
)

// SemVer 的数字段按长度再按字典序比较，避免超长版本号溢出。构建标记不参与排序。
internal fun marketVersionCompare(a: String, b: String): Int {
    fun parts(v: String) = v.substringBefore('+').replaceFirst('-', '.').split('.')
    val x = parts(a)
    val y = parts(b)
    for (i in 0 until minOf(x.size, y.size)) {
        val left = x[i]
        val right = y[i]
        if (left == right) continue
        val ln = left.all { it.isDigit() }
        val rn = right.all { it.isDigit() }
        if (ln != rn) return if (ln) -1 else 1
        if (ln && left.length != right.length) return left.length.compareTo(right.length)
        return left.compareTo(right)
    }
    return if (minOf(x.size, y.size) == 3) y.size.compareTo(x.size) else x.size.compareTo(y.size)
}

private fun JsonElement?.text(): String = if (this != null && isJsonPrimitive && asJsonPrimitive.isString) asString else ""
private fun JsonObject?.obj(key: String) = this?.get(key) as? JsonObject
private fun JsonObject?.string(key: String) = this?.get(key).text()
private fun JsonObject?.values(key: String): List<JsonElement> = (this?.get(key) as? com.google.gson.JsonArray)?.asList().orEmpty()
private fun JsonObject?.localized(key: String): String {
    val field = obj(key)
    return if (field == null) string(key) else field.string("zh").ifBlank { field.string("en") }
}

private fun marketEntry(row: JsonObject, source: MarketSource, listings: JsonObject?): MarketEntry? {
    val name = row.string("name")
    val meta = row.obj("metadata")
    val category = meta.string("category")
    if (clientName.containsMatchIn(name) || category.lowercase() in clientCategories) return null
    val listing = listings.obj(name)
    val pinned = listing.string("version")
    val withdrawn = listing.values("blockedVersions").map { it.text() }.toSet()
    val integrity = listing.string("integrity")
    if (source == MarketSource.Market && (pinned.isBlank() || integrity.isEmpty())) return null
    val version = row.values("versions").asSequence().filterIsInstance<JsonObject>()
        .filter { it.obj("source").string("type") == "npm" }
        .map { it.string("version") }
        .filter { validMarketSpec(name, it, integrity) && it !in withdrawn && (listing == null || it == pinned) }
        .maxWithOrNull(::marketVersionCompare) ?: return null
    val title = listing.localized("title").ifBlank { row.localized("title") }.ifBlank { name }
    val summary = listing.localized("summary").ifBlank { row.localized("description") }
    val keywords = (meta.values("keywords") + meta.values("labels")).take(32).joinToString(" ") { it.text() }
    val risk = when (listing.obj("risk").string("level")) {
        "high" -> "高"
        "medium" -> "中"
        "low" -> "低"
        else -> ""
    }
    return MarketEntry(
        WritingPlugin(name, version, title.take(120), summary.take(2000), integrity = integrity),
        source, category.take(80), row.string("author").take(120), keywords.take(600), risk, withdrawn,
    )
}

// 社区索引上万项，逐项解析，避免整份图标、截图等 JSON 对象长驻手机内存。
internal fun parseMarket(source: MarketSource, index: ByteArray, sidecar: ByteArray? = null): List<MarketEntry> {
    val listings = if (source == MarketSource.Market) {
        val doc = JsonParser.parseReader(requireNotNull(sidecar).inputStream().reader()).asJsonObject
        require(doc["schema"].asInt == 1)
        requireNotNull(doc.obj("plugins"))
    } else null
    val entries = linkedMapOf<String, MarketEntry>()
    var categories: JsonObject? = null
    var format = 0
    var count = 0
    JsonReader(index.inputStream().reader()).use { reader ->
        reader.strictness = Strictness.STRICT
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "format" -> format = reader.nextInt()
                "metadata" -> categories = (JsonParser.parseReader(reader) as? JsonObject).obj("categories")
                "plugins" -> {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        require(++count <= 50_000)
                        val row = JsonParser.parseReader(reader) as? JsonObject ?: continue
                        val entry = marketEntry(row, source, listings) ?: continue
                        entries.putIfAbsent(entry.plugin.name, entry)
                    }
                    reader.endArray()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        require(reader.peek() == JsonToken.END_DOCUMENT && format == 1 && entries.isNotEmpty())
    }
    return entries.values.map { entry ->
        val title = categories.obj(entry.category).localized("title").ifBlank { entry.category.ifBlank { "其他" } }
        entry.copy(category = title.take(40))
    }
}
