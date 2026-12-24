package com.liulian.writing

import android.app.DatePickerDialog
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.CancellationException

@Composable
internal fun AuthorSeal(name: String, image: String, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val seal = modifier.clip(MaterialTheme.shapes.small)
    if (image.isNotEmpty()) CoverImage(image, seal, "头像")
    else {
        val label = name.trim().ifBlank { "本地作者" }
        Box(seal.background(c.tertiary), contentAlignment = Alignment.Center) {
            Text(
                String(Character.toChars(label.codePointAt(0))),
                color = c.onTertiary,
                style = MaterialTheme.typography.headlineMedium,
            )
        }
    }
}

@Composable
internal fun EditProfile(vm: Notebook, back: () -> Unit) {
    val context = LocalContext.current
    val saved = vm.library
    val colors = MaterialTheme.colorScheme
    var name by rememberSaveable { mutableStateOf(saved.author) }
    var gender by rememberSaveable { mutableStateOf(saved.gender) }
    var birthday by rememberSaveable { mutableStateOf(saved.birthday) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    // 页面状态只记临时选择而不保存整张图片
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var image by
        remember(chosen) {
            mutableStateOf(
                when (chosen) {
                    null -> saved.avatar
                    "" -> ""
                    else -> null
                }
            )
        }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) chosen = uri.toString()
        }
    LaunchedEffect(chosen) {
        val source = chosen?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        try {
            image = loadCover(context, Uri.parse(source))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            chosen = null
            vm.notify("无法读取头像，请选择 24 MB 以内的图片")
        }
    }
    val changed = name != saved.author || image != saved.avatar || birthday != saved.birthday || gender != saved.gender
    val leave: () -> Unit = { if (changed) discard = true else back() }
    BackHandler(changed, onBack = leave)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        InkMargin()
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().imePadding().padding(horizontal = 18.dp)) {
            HomeHeader("个人资料", leave) {
                TextButton(
                    onClick = {
                        val avatar = image ?: return@TextButton
                        vm.save(
                            vm.library.copy(
                                author = name.trim(),
                                avatar = avatar,
                                gender = gender,
                                birthday = birthday,
                            ),
                            true,
                        )
                        back()
                    },
                    enabled = image != null,
                ) {
                    Text("保存", style = ButtonLabel)
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                verticalArrangement = PaperSpace.fields,
            ) {
                Column(
                    Modifier.align(Alignment.CenterHorizontally),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val choose = { picker.launch("image/*") }
                    Box(
                        Modifier.size(92.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(
                                enabled = image != null,
                                role = Role.Button,
                                onClickLabel = "选择头像",
                                onClick = choose,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (image == null) CircularProgressIndicator()
                        else AuthorSeal(name, image.orEmpty(), Modifier.fillMaxSize())
                    }
                    Row {
                        TextButton(choose, enabled = image != null) { Text(if (image == null) "正在处理…" else "更换头像") }
                        if (!image.isNullOrEmpty()) TextButton({ chosen = "" }) { Text("恢复默认") }
                    }
                }
                FormRule()
                PaperField(
                    name,
                    { value ->
                        if (value.codePointCount(0, value.length) <= 32)
                            name = value.replace('\n', ' ').replace('\r', ' ')
                    },
                    Modifier.fillMaxWidth(),
                    label = { Text("昵称") },
                    placeholder = { Text("本地作者") },
                    singleLine = true,
                )
                Column(Modifier.padding(horizontal = 8.dp)) {
                    Text("性别", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().selectableGroup().horizontalScroll(rememberScrollState())) {
                        listOf("", "男", "女", "其他").forEach { option ->
                            Row(
                                Modifier.heightIn(min = 48.dp)
                                    .selectable(gender == option, role = Role.RadioButton) { gender = option }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = gender == option, onClick = null)
                                Text(option.ifEmpty { "保密" }, Modifier.padding(start = 5.dp))
                            }
                        }
                    }
                    FormRule()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button) {
                            pickingDate = true
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("生日", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(birthday.ifEmpty { "未设置" }, color = colors.onSurfaceVariant)
                        Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp))
                    }
                    if (birthday.isNotEmpty())
                        TextButton({ birthday = "" }, Modifier.align(Alignment.CenterHorizontally)) { Text("清除生日") }
                }
            }
        }
    }
    if (pickingDate)
        DisposableEffect(context) {
            val today = LocalDate.now()
            val date =
                runCatching { LocalDate.parse(birthday) }.getOrNull()?.takeIf { it <= today && it.year >= 1900 }
                    ?: today.minusYears(20)
            val dialog =
                DatePickerDialog(
                    context,
                    { _, year, month, day ->
                        val value = LocalDate.of(year, month + 1, day)
                        if (value <= LocalDate.now()) birthday = value.toString()
                    },
                    date.year,
                    date.monthValue - 1,
                    date.dayOfMonth,
                )
            dialog.datePicker.maxDate = System.currentTimeMillis()
            dialog.setOnDismissListener { pickingDate = false }
            dialog.show()
            onDispose {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
    if (discard)
        InkAlert(
            onDismissRequest = { discard = false },
            title = { Text("放弃未保存的资料？") },
            confirmButton = {
                TextButton({
                    discard = false
                    back()
                }) {
                    Text("放弃修改", color = colors.error)
                }
            },
            dismissButton = { TextButton({ discard = false }) { Text("继续编辑") } },
        )
}
