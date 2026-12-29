package com.liulian.writing

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.*

internal data class AccountView(val name: String, val avatar: String, val balance: String)

// 登录跟随 Notebook 生命周期，浏览器切出、横竖屏切换时不重建授权请求。
internal class LoginController(private val app: Context, private val scope: CoroutineScope, private val vm: Notebook) {
    var pending by mutableStateOf<LoginKind?>(null)
        private set
    var code by mutableStateOf("")
        private set
    var problem by mutableStateOf("")
        private set
    var details by mutableStateOf<AccountView?>(null)
        private set
    var fetching by mutableStateOf(false)
        private set
    private var task: Job? = null
    private var query: Job? = null
    private var link by mutableStateOf<String?>(null)
    val browserReady get() = link != null
    private fun open(url: String) {
        try {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            link = url
        } catch (_: Exception) { throw LoginProblem("无法打开授权网页，请检查默认浏览器") }
    }
    fun reopen() {
        try { link?.let(::open) } catch (_: LoginProblem) { vm.notify("无法打开授权网页") }
    }
    fun cancel() { task?.cancel() }
    fun clearError() { problem = "" }
    fun signIn(kind: LoginKind) {
        if (pending != null || vm.savingSettings) return
        if (vm.busy) return vm.notify("请先停止生成再登录")
        problem = ""
        pending = kind
        task = scope.launch {
            try {
                val result = withTimeout(600_000L) {
                    val browser: (String) -> Unit = { ensureActive(); open(it) }
                    when (kind) {
                        LoginKind.DeepSeek -> DeepSeekLogin.signIn(app, browser)
                        LoginKind.Go -> GoLogin.signIn(browser) { code = it }
                        LoginKind.Codex -> CodexAuth.signIn(app, browser)
                    }
                }
                ensureActive()
                if (vm.busy || vm.savingSettings) throw LoginProblem("模型正在使用或保存，请稍后重新登录")
                val provider = result.provider(kind)
                val activate = !vm.route.configured || vm.models.selected == provider.id
                vm.configure(vm.models.update(provider, activate)) {
                    vm.notify(if (activate) "已登录并启用 ${provider.name}" else "已登录 ${provider.name}，可在当前模型中切换")
                }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                problem = e.loginMessage() ?: "${kind.title} 登录失败，请检查网络后重试"
            } finally {
                pending = null
                code = ""
                link = null
            }
        }
    }
    fun refresh(provider: Provider?) {
        val session = provider?.account
        query?.cancel()
        fetching = false
        details = null
        if (session == null || !session.active) return
        fetching = true
        query = scope.launch {
            try {
                val result = session.details(provider.models)
                ensureActive()
                details = AccountView(result.name, result.avatar, result.balance)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { vm.notify(e.loginMessage() ?: "暂时无法更新账号资料") }
            finally { if (isActive) fetching = false }
        }
    }
    fun signOut(provider: Provider) {
        val session = provider.account ?: return
        if (vm.busy || vm.memories.working || vm.savingSettings) return vm.notify("请等待当前任务完成再退出")
        if (vm.models.providers.none { it.account === session }) return
        vm.configure(vm.models.remove(provider.id)) {
            vm.notify("已在本机退出 ${provider.name}")
            scope.launch {
                try { session.revoke() }
                catch (_: AccountRejected) { /* 服务端授权已失效。 */ }
                catch (_: Exception) { vm.notify("未能确认远程撤销，请在 ${provider.name} 账号设置中检查授权") }
            }
        }
    }
}
