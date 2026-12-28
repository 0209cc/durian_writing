package com.liulian.writing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal val NameMark.label
    get() =
        when (this) {
            NameMark.Color -> "名字着色"
            NameMark.Avatar -> "小头像"
            NameMark.Off -> "不标注"
        }

@Composable
internal fun CharacterForm(
    name: String,
    profile: CharacterProfile,
    importing: Boolean,
    loading: (Boolean) -> Unit,
    showStudio: () -> Unit,
    update: (CharacterProfile) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val dark = c.surface.luminance() < .45f
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    val current by rememberUpdatedState(profile)
    fun apply(image: String) {
        update(
            current.copy(
                avatar = image,
                mark =
                    if (image.isNotEmpty()) NameMark.Avatar
                    else if (current.mark == NameMark.Avatar) NameMark.Color else current.mark,
            )
        )
        error = ""
    }
    val picker =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null && !importing) {
                loading(true)
                scope.launch {
                    try {
                        require(uri.scheme == "content")
                        apply(
                            characterPortrait(context) { requireNotNull(context.contentResolver.openInputStream(uri)) }
                        )
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        error = "无法读取头像，请选择 24 MiB 以内的有效图片。"
                    } finally {
                        loading(false)
                    }
                }
            }
        }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CharacterBadge(name, profile, Modifier.size(64.dp))
        Column(Modifier.weight(1f)) {
            Text("角色头像", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { picker.launch(arrayOf("image/*")) }, enabled = !importing) { Text("本地上传") }
                TextButton(onClick = showStudio, enabled = !importing) {
                    Icon(InkIcon.Sparkles, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("AI 生成")
                }
                if (profile.avatar.isNotBlank())
                    IconButton(onClick = { apply("") }, enabled = !importing) {
                        Icon(InkIcon.Trash, "移除头像", Modifier.size(18.dp), c.onSurfaceVariant)
                    }
            }
        }
    }
    if (importing) InkProgress(Modifier.fillMaxWidth())
    if (error.isNotEmpty()) Text(error, color = c.error)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("性别", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleSmall)
        listOf("未设定", "女", "男", "其他").forEach { gender ->
            InkChoice(
                profile.gender == gender,
                { update(profile.copy(gender = gender)) },
                { Text(gender) },
                role = Role.RadioButton,
            )
        }
    }
    Column(
        Modifier.fillMaxWidth().background(c.surfaceContainerLow, NoteShape).padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("正文", Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.titleSmall)
            NameMark.entries.forEach { mark ->
                InkChoice(
                    profile.mark == mark,
                    { update(profile.copy(mark = mark)) },
                    { Text(mark.label) },
                    enabled = mark != NameMark.Avatar || profile.avatar.isNotEmpty(),
                    role = Role.RadioButton,
                )
            }
        }
        if (profile.mark == NameMark.Color) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
                characterInks.forEachIndexed { i, label ->
                    val color = characterColor(i, dark)
                    val active = i == profile.ink
                    Box(
                        Modifier.size(48.dp)
                            .selectable(active, role = Role.RadioButton) { update(profile.copy(ink = i)) }
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (active) Box(Modifier.size(33.dp).border(1.5.dp, color, CircleShape))
                        Box(Modifier.size(24.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                            if (active) Icon(InkIcon.Check, null, Modifier.size(16.dp), c.surface)
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(start = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("预览　", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            if (profile.mark == NameMark.Avatar) CharacterBadge(name, profile, Modifier.size(18.dp))
            Text(
                name.ifBlank { "角色名" },
                color = if (profile.mark == NameMark.Color) characterColor(profile.ink, dark) else c.onSurface,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text("推开了门。", color = c.onSurface)
        }
    }
}
