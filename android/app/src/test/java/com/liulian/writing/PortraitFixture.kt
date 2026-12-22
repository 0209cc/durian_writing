package com.liulian.writing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import java.io.ByteArrayOutputStream

/** Local avatar for UI tests. No network service, external asset or account required. */
internal fun samplePortrait(): String {
    val bmp = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    fun oval(x: Int, y: Int, rx: Int, ry: Int, rgb: Int, tilt: Float = 0f) {
        ink.color = rgb or 0xFF000000.toInt()
        canvas.save()
        canvas.rotate(tilt, x.toFloat(), y.toFloat())
        canvas.drawOval((x-rx).toFloat(), (y-ry).toFloat(), (x+rx).toFloat(), (y+ry).toFloat(), ink)
        canvas.restore()
    }
    canvas.drawColor(0xFF279A90.toInt())
    oval(106, 96, 78, 78, 0x9BD3BF)
    oval(85, 105, 58, 79, 0x182A33)
    oval(57, 39, 31, 29, 0x182A33)
    oval(59, 44, 47, 3, 0xFFD18B, -21f)
    oval(95, 199, 86, 63, 0x0B655F)
    oval(97, 143, 16, 29, 0xF6C599)
    oval(100, 94, 43, 52, 0xFFE0BC)
    oval(75, 63, 43, 20, 0x182A33, -38f)
    oval(124, 57, 29, 16, 0x182A33, 46f)
    oval(86, 98, 4, 6, 0x30262B)
    oval(123, 98, 4, 6, 0x30262B)
    oval(106, 124, 7, 2, 0xB34135)
    oval(69, 177, 42, 8, 0xF3F1DE, 42f)
    oval(118, 174, 43, 8, 0xBFE5CF, -46f)
    oval(44, 66, 10, 10, 0xDD503E)
    val bytes = ByteArrayOutputStream()
    check(bmp.compress(Bitmap.CompressFormat.JPEG, 90, bytes))
    return android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP)
}
