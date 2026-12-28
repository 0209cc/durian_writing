package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

// 标签和图标共用一份注册表，兼容历史记录里的 MCP 原名及旧中文标签。
private val tools by lazy {
    mapOf(
        "todo_write" to ("更新任务清单" to InkIcon.ListChecks),
        "subagent" to ("收到子代理回复" to InkIcon.Workflow),
        "write_book" to ("处理作品修改" to InkIcon.PenLine),
        "read_book" to ("查阅最新稿件与素材" to InkIcon.BookOpen),
        "write_material" to ("处理素材修改" to InkIcon.PenLine),
        "get_preferences" to ("查看写作设置" to InkIcon.Settings),
        "set_preferences" to ("调整写作设置" to InkIcon.Settings),
        "list_books" to ("查阅书架" to InkIcon.LibraryBig),
        "trash_books" to ("处理作品回收请求" to InkIcon.Trash),
        "restore_books" to ("处理作品恢复请求" to InkIcon.ArchiveRestore),
        "word_repetition" to ("检查用词复现" to InkIcon.Copy),
        "character_index" to ("统计人物出场" to InkIcon.UsersRound),
        "web_search" to ("联网搜索" to InkIcon.Globe),
        "read_web" to ("读取网页" to InkIcon.Link),
        "app_state" to ("查看工作区状态" to InkIcon.Info),
        "add_skill" to ("添加写作技能" to InkIcon.WandSparkles),
        "terminal" to ("本机文本处理" to InkIcon.Panel),
        "install_apk" to ("交给系统安装" to InkIcon.Download),
    )
}

internal fun stepTitle(step: String) = if (step.startsWith("MCP · ")) tools[step.drop(6)]?.first ?: step else step

internal fun stepIcon(label: String): ImageVector = tools.values.firstOrNull { it.first == label }?.second ?: when {
    label.startsWith("使用技能") -> InkIcon.Sparkles
    label.startsWith("委派") -> InkIcon.Workflow
    label.startsWith("已写入") || label.startsWith("已确认作品") -> InkIcon.PenLine
    label.startsWith("查阅第") || label.startsWith("通读") -> InkIcon.BookOpen
    label.startsWith("本轮") || label.startsWith("全书记忆") -> InkIcon.BookMarked
    label.startsWith("查阅本书目录") -> InkIcon.ListOrdered
    label.startsWith("查阅本书设定") -> InkIcon.NotebookText
    label.startsWith("检索本书") -> InkIcon.TextSearch
    label.startsWith("查看对话文件") -> InkIcon.FolderOpen
    label.startsWith("生成 ") -> InkIcon.FileText
    label.startsWith("读取 ") -> InkIcon.FileInput
    label.startsWith("修订 ") -> InkIcon.SquarePen
    label.startsWith("校验地图") -> InkIcon.Map
    label.startsWith("校验五个") -> InkIcon.Bookmark
    label.startsWith("已压缩") -> InkIcon.FileArchive
    label.startsWith("MCP · ") -> InkIcon.LayoutGrid
    else -> InkIcon.Lightbulb
}

@Composable
internal fun ToolStep(step: String) {
    val label = stepTitle(step)
    val icon = stepIcon(label)
    val colors = MaterialTheme.colorScheme
    val tint = when (icon) {
        InkIcon.Trash -> colors.error
        InkIcon.PenLine, InkIcon.SquarePen, InkIcon.Sparkles, InkIcon.Lightbulb -> colors.tertiary
        InkIcon.Workflow, InkIcon.UsersRound, InkIcon.LayoutGrid -> colors.secondary
        else -> colors.primary
    }
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(28.dp).background(tint.copy(.10f), RoundedCornerShape(8.dp)).padding(5.dp), tint)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}
