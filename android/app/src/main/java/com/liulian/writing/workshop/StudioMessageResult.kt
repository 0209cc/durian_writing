package com.liulian.writing

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun StudioMessageResult(vm: Notebook, book: Book, message: Message, open: (Page) -> Unit) {
    val studio = book.chat.studio
    val file = message.studioFile(studio) ?: return
    val preview = remember(file, studio) { message.studioPreview(studio) }
    if (preview == null) {
        Secondary("预览数据不可用，可以请智能体重新生成。")
        return
    }
    val owner = book.id
    val arrival = viewModel<AtlasArrival>(key = "atlas-arrival:$owner")
    val filesDir = LocalContext.current.filesDir
    val scope = rememberCoroutineScope()
    var saving by remember(file) { mutableStateOf(false) }
    var failure by remember(file) { mutableStateOf(false) }
    StudioResult(vm, preview.titles, preview.map, !saving && !vm.busy) { map ->
        if (!saving && !vm.busy && book.sameChat(vm.book) && !vm.book.trash) {
            saving = true
            failure = false
            scope.launch {
                val copy = map.copy(id = uid(), updated = System.currentTimeMillis())
                try {
                    withContext(atlasIO) { AtlasStore(filesDir, owner).save(copy) }
                    if (book.sameChat(vm.book)) {
                        arrival.savedId = copy.id
                        open(Page.Atlas)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failure = true
                } finally {
                    saving = false
                }
            }
        }
    }
    if (saving) Secondary("正在存入图册…")
    if (failure) Text("保存新图失败，请检查存储空间后重试。", color = MaterialTheme.colorScheme.error)
}
