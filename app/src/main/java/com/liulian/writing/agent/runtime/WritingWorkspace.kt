package com.liulian.writing

import android.content.Context
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal enum class DraftAccess(val label: String, val hint: String) {
    Read("只读", "不能修改作品或设置"),
    Ask("逐次确认", "修改前确认，正文仅可追加"),
    Full("完整修改", "可直接修改作品和全局设置，定稿正文除外"),
}

internal data class DeskOptions(
    val access: DraftAccess = DraftAccess.Ask,
    val shelf: Boolean = true,
    val instructions: String = "",
)

internal data class SearchService(val url: String = "", val token: String = "") {
    val label get() = searchLabel(url)
    override fun toString() = "SearchService($label)"
}

/** 授权只保存在本机，不随书稿导入或导出。服务与凭据一起存放，切换地址不能沿用旧密钥。 */
internal class WritingWorkspace(context: Context) {
    val output = WorkspaceOutput(context.applicationContext)
    private val prefs = context.applicationContext.getSharedPreferences("writing-workspace", Context.MODE_PRIVATE)
    private val credentials = Vault(context, search = true)
    private var revision by mutableIntStateOf(0)
    var haptics by mutableStateOf(prefs.getBoolean("haptics", true))
        private set
    var repetition by mutableStateOf(prefs.getBoolean("repetition", true))
        private set
    var characters by mutableStateOf(prefs.getBoolean("characters", true))
        private set
    var search by mutableStateOf(prefs.getBoolean("search", false))
        private set

    fun feedback(enabled: Boolean) {
        prefs.edit().putBoolean("haptics", enabled).apply()
        haptics = enabled
    }

    fun plugins(words: Boolean, people: Boolean) {
        prefs.edit().putBoolean("repetition", words).putBoolean("characters", people).apply()
        repetition = words
        characters = people
    }

    fun options(id: String): DeskOptions {
        revision // 使返回设置页时重读本书配置
        val access = DraftAccess.entries.firstOrNull { it.name == prefs.getString("access:$id", null) }
        return DeskOptions(access ?: DraftAccess.Ask, prefs.getBoolean("shelf:$id", true), prefs.getString("note:$id", "").orEmpty())
    }

    fun save(id: String, options: DeskOptions) {
        prefs.edit().putString("access:$id", options.access.name).putBoolean("shelf:$id", options.shelf)
            .putString("note:$id", options.instructions.trim().take(1000)).apply()
        revision++
    }

    suspend fun service(): SearchService = withContext(Dispatchers.IO) {
        val json = credentials.read() ?: return@withContext SearchService()
        // 不把已下线服务的授权自动转到另一个搜索站点。先关闭开关，再清理旧地址。
        if (json.getString("url") == "https://api.crossref.org/works") {
            check(prefs.edit().putBoolean("search", false).commit())
            search = false
            credentials.clear()
            return@withContext SearchService()
        }
        SearchService(json.getString("url"), json.getString("token"))
    }

    suspend fun configure(enabled: Boolean, service: SearchService?) {
        if (enabled) requireNotNull(service)
        withContext(Dispatchers.IO) {
            if (service != null) {
                require(validSearchService(service.url, service.token))
                if (service == SearchService()) credentials.clear()
                else credentials.store(JSONObject().put("url", service.url).put("token", service.token).toString())
            }
            check(prefs.edit().putBoolean("search", enabled).commit())
        }
        search = enabled
    }

    suspend fun tools(book: Book): WritingPlugins {
        val source = if (search) try { service() } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) { null } else null
        return WritingPlugins(book, repetition, characters, search && source != null, source?.url.orEmpty(), source?.token.orEmpty())
    }
}
