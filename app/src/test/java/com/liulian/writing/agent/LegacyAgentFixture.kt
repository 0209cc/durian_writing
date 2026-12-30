package com.liulian.writing

import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.quickJs
import kotlinx.coroutines.*
import org.json.JSONObject

// JVM compatibility fixtures only. No QuickJS code is linked into the Android app.
internal suspend fun runDsh(
    source: String,
    input: String,
    onTrace: (String) -> Unit,
    publish: (ChatFile) -> Unit = {},
    event: (String) -> Unit = {},
    mcp: suspend (String) -> String = { error("MCP disabled") },
    send: suspend (String) -> String,
): String =
    withContext(Dispatchers.IO) {
        quickJs {
            function("novelInput") { _: Array<Any?> -> input }
            function("dshEvent") { args: Array<Any?> ->
                event(args.single() as String)
                true
            }
            asyncFunction("mcpCall") { args: Array<Any?> -> mcp(args.single() as String) }
            function("trace") { args: Array<Any?> ->
                onTrace(args.first().toString())
                true
            }
            function("publishFile") { args: Array<Any?> ->
                publish(JSONObject(args.single() as String).asChatFile())
                true
            }
            asyncFunction("request") { args: Array<Any?> -> send(args.single() as String) }
            // 直接读取异步任务本身只会得到描述文字
            // 所以只取成功完成后的结果而不采用失败或取消的回复
            evaluate<Any?>(
                "$source\n;globalThis.runAgent(novelInput()).then(value => { globalThis.answer = value }); void 0",
                "agent.js",
            )
            evaluate<String>("globalThis.answer || ''")
        }
            .also { check(it.isNotBlank()) { "模型未返回正文" } }
    }
