package com.liulian.writing

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
private fun PlatformIcon(platform: PublishingPlatform) {
    Image(painterResource(platform.icon), null, Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PublishingMenu(value: String, onSelect: (String) -> Unit) {
    val current = PublishingPlatform.match(value)
    val custom = current == null && value.isNotBlank()
    var expanded by remember { mutableStateOf(false) }
    var customName by rememberSaveable { mutableStateOf<String?>(null) }
    val c = MaterialTheme.colorScheme
    if (customName != null) {
        val name = customName.orEmpty()
        Column(Modifier.fillMaxWidth()) {
            PaperField(
                name,
                { customName = it },
                Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("平台名称") },
                placeholder = { Text("例如：文学杂志") },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                TextButton({ customName = null }) { Text("取消") }
                TextButton(
                    {
                        onSelect(name)
                        customName = null
                    },
                    enabled = name.isNotBlank(),
                ) {
                    Text("确定")
                }
            }
        }
        return
    }
    ExposedDropdownMenuBox(expanded, { expanded = it }, Modifier.fillMaxWidth()) {
        PaperField(
            value,
            {},
            Modifier.fillMaxWidth()
                .testTag("publishing-platform")
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            label = { Text("发布平台") },
            placeholder = { Text("选择平台或自定义") },
            singleLine = true,
            readOnly = true,
            leadingIcon =
                if (current == null) null
                else {
                    { PlatformIcon(current) }
                },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        )
        ExposedDropdownMenu(expanded, { expanded = false }, containerColor = c.surface) {
            PublishingPlatform.entries.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.title, color = if (item == current) c.tertiary else c.onSurface) },
                    leadingIcon = { PlatformIcon(item) },
                    modifier = Modifier.semantics { selected = item == current },
                    onClick = {
                        expanded = false
                        onSelect(item.title)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("自定义平台", color = if (custom) c.tertiary else c.onSurface) },
                leadingIcon = { Icon(InkIcon.Pencil, null, Modifier.size(24.dp)) },
                modifier = Modifier.semantics { selected = custom },
                onClick = {
                    expanded = false
                    customName = if (custom) value else ""
                },
            )
            if (value.isNotBlank())
                DropdownMenuItem(
                    text = { Text("清除平台") },
                    onClick = {
                        expanded = false
                        onSelect("")
                    },
                )
        }
    }
}
