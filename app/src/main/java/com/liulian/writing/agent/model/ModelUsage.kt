package com.liulian.writing

import org.json.JSONObject

internal fun JSONObject.modelUsage(): JSONObject? {
    optJSONObject("usage")?.let { return it }
    optJSONObject("usageMetadata")?.let { return it }
    val choice = optJSONArray("choices")?.optJSONObject(0) ?: return null
    return choice.optJSONObject("usage") ?: choice.optJSONObject("message")?.optJSONObject("usage")
        ?: choice.optJSONObject("delta")?.optJSONObject("usage")
}

// 同一请求的流式用量是快照，不是增量。后到的输出统计不能抹掉已有的输入或缓存明细。
internal fun JSONObject.mergeUsage(update: JSONObject) {
    for (name in update.keys()) {
        if (update.isNull(name)) continue
        val details = if (name == "prompt_tokens_details" || name == "input_tokens_details") optJSONObject(name) else null
        val next = update.optJSONObject(name)
        if (details != null && next != null) {
            for (key in next.keys()) if (!next.isNull(key)) details.put(key, next.get(key))
        } else put(name, update.get(name))
    }
}

internal data class ModelUsage(val input: Int, val output: Int?, val cached: Int?)

// optInt 会把小数截断、超范围数字回绕，还会让存在但缺字段的 details 阻断其他格式的回退。
private fun JSONObject.count(name: String) = opt(name)?.toString()?.trim()?.toIntOrNull()?.takeIf { it >= 0 }

internal fun JSONObject.tokenCounts(): ModelUsage? {
    val prompt = count("prompt_tokens") ?: count("promptTokenCount")
    val input = count("input_tokens")
    val read = count("cache_read_input_tokens")
    val created = count("cache_creation_input_tokens")
    val hit = count("prompt_cache_hit_tokens")
    val miss = count("prompt_cache_miss_tokens")
    // Anthropic 的原生 input_tokens 不含缓存读取与写入；兼容接口的 prompt_tokens 已经是总数。
    val total = when {
        prompt != null -> prompt.toLong()
        input != null -> input.toLong() + (read ?: 0) + (created ?: 0)
        hit != null && miss != null -> hit.toLong() + miss
        else -> return null
    }
    if (total > Int.MAX_VALUE) return null
    val n = total.toInt()
    val cached =
        listOfNotNull(
            hit,
            optJSONObject("prompt_tokens_details")?.count("cached_tokens"),
            optJSONObject("input_tokens_details")?.count("cached_tokens"),
            count("cached_tokens"),
            count("cachedContentTokenCount"),
            read,
            miss?.let { n - it },
        ).firstOrNull { it in 0..n }
    val output = count("completion_tokens") ?: count("output_tokens") ?: count("candidatesTokenCount")
    return ModelUsage(n, output, cached)
}
