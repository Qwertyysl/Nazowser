package app.nazowser.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * What the screen shows now, small. Android blurs by itself only from version
 * 12, and then anew for every frame; one small picture does it on all of them.
 */
suspend fun glance(window: Window): Bitmap? {
    val v = window.decorView
    if (v.width < 8 || v.height < 8) return null
    val small = Bitmap.createBitmap(v.width / 8, v.height / 8, Bitmap.Config.ARGB_8888)
    return suspendCancellableCoroutine { answer ->
        // Refused while the window has nothing to show yet.
        try { PixelCopy.request(window, small, { answer.resume(small.takeIf { _ -> it == PixelCopy.SUCCESS }) }, Handler(Looper.getMainLooper())) }
        catch (_: IllegalArgumentException) { answer.resume(null) }
    }
}

suspend fun blurred(b: Bitmap): ImageBitmap = withContext(Dispatchers.Default) {
    val w = b.width; val h = b.height
    val from = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
    val to = IntArray(w * h)
    // Three plain averages, along and across, come out like the real thing. Each turns the picture on its side.
    repeat(3) {
        average(from, to, w, h); average(to, from, h, w)
    }
    b.setPixels(from, 0, w, 0, 0, w, h)
    b.asImageBitmap()
}

private const val R = 4

/** Each row's running average, written as a column. */
private fun average(from: IntArray, to: IntArray, w: Int, h: Int) {
    for (y in 0 until h) {
        val row = y * w
        fun at(x: Int) = from[row + x.coerceIn(0, w - 1)]
        var r = 0; var g = 0; var b = 0
        for (x in -R..R) { val c = at(x); r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255 }
        for (x in 0 until w) {
            val n = 2 * R + 1
            to[x * h + y] = (255 shl 24) or (r / n shl 16) or (g / n shl 8) or b / n
            val a = at(x + R + 1); val z = at(x - R)
            r += (a shr 16 and 255) - (z shr 16 and 255); g += (a shr 8 and 255) - (z shr 8 and 255); b += (a and 255) - (z and 255)
        }
    }
}
