package com.liulian.writing

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

/** 只转交用户亲自选中的安装包而不接受助手给出的文件位置 */
@Composable
internal fun rememberApkPicker(request: McpApproval): () -> Unit {
    val context = LocalContext.current
    val mime = "application/vnd.android.package-archive"
    fun finish(ok: Boolean) {
        if (!ok) Toast.makeText(context, "未交给系统安装，请检查权限与文件", Toast.LENGTH_SHORT).show()
        request.answer.complete(ok)
    }
    val pick =
        rememberLauncherForActivityResult(OpenDocument()) { file ->
            if (!request.install || !request.answer.isActive) return@rememberLauncherForActivityResult
            if (file == null) request.answer.complete(false)
            else
                finish(
                    runCatching {
                        require(file.scheme == "content" && context.packageManager.canRequestPackageInstalls())
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(file, mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    }
                        .isSuccess
                )
        }
    fun choose() {
        if (!request.answer.isActive || !request.install) return
        runCatching {
            check(context.packageManager.canRequestPackageInstalls())
            pick.launch(arrayOf(mime))
        }
            .onFailure { finish(false) }
    }
    val grant = rememberLauncherForActivityResult(StartActivityForResult()) { choose() }
    return {
        runCatching {
            if (context.packageManager.canRequestPackageInstalls()) choose()
            else
                grant.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
        }
            .onFailure { finish(false) }
    }
}
