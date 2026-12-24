package com.liulian.writing

import org.json.JSONArray
import org.json.JSONObject

internal fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }

internal fun <T> List<T>.jsonRows(convert: (T) -> JSONObject) =
    JSONArray().also { result -> forEach { result.put(convert(it)) } }
