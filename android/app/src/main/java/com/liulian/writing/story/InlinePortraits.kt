package com.liulian.writing

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// 先检查图片大小再分配内存并让同张人物卡的头像只解码一次
internal fun decodeFace(encoded: String): ImageBitmap? = runCatching {
    require(encoded.length in 4..65536)
    val data = Base64.decode(encoded, Base64.NO_WRAP)
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, opts)
    require(opts.outMimeType == "image/jpeg" && opts.outWidth in 1..192 && opts.outHeight == opts.outWidth)
    opts.inJustDecodeBounds = false
    opts.inSampleSize = if (opts.outWidth >= 160) 2 else 1
    BitmapFactory.decodeByteArray(data, 0, data.size, opts)?.asImageBitmap()
}
    .getOrNull()

@Composable
internal fun rememberFaces(cards: List<WritingCard>): Map<String, ImageBitmap> {
    var images by remember(cards) { mutableStateOf(emptyMap<String, ImageBitmap>()) }
    LaunchedEffect(cards) {
        if (cards.isNotEmpty())
            images =
                withContext(Dispatchers.Default) {
                    buildMap {
                        for (card in cards) {
                            ensureActive()
                            decodeFace(card.profile.avatar)?.let { put(card.id, it) }
                        }
                    }
                }
    }
    return images
}

// 头像跟着正文一起滚动并只查找屏幕内头像对应的文字位置
internal fun Modifier.inlinePortraits(
    marked: MarkedManuscript,
    images: Map<String, ImageBitmap>,
    scroll: ScrollState,
    layout: State<TextLayoutResult?>,
    headerHeight: Int,
): Modifier {
    if (images.isEmpty()) return this
    return drawWithContent {
        drawContent()
        val text = layout.value ?: return@drawWithContent
        val slots = marked.faces
        if (slots.isEmpty() || text.layoutInput.text.text != marked.display.text.text) return@drawWithContent
        val top = (scroll.value - headerHeight).toFloat()
        val from = text.getLineStart(text.getLineForVerticalPosition(top))
        val end = text.getLineEnd(text.getLineForVerticalPosition(top + scroll.viewportSize))
        val index = slots.binarySearchBy(from) { it.offset }
        val clip = Path()
        for (i in (if (index >= 0) index else -index - 1) until slots.size) {
            val slot = slots[i]
            if (slot.offset >= end) break
            val image = images[slot.id] ?: continue
            val box = text.getBoundingBox(slot.offset)
            val radius = minOf(box.width, box.height) * .455f
            if (radius < 1f) continue
            val side = (2 * radius).roundToInt()
            val center = box.center
            clip.reset()
            clip.addOval(androidx.compose.ui.geometry.Rect(center, radius))
            clipPath(clip) {
                drawImage(
                    image,
                    dstOffset = IntOffset((center.x - radius).roundToInt(), (center.y - radius).roundToInt()),
                    dstSize = IntSize(side, side),
                )
            }
        }
    }
}
