package app.gamenative.ui.screen.wow

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import app.gamenative.PluviaApp
import com.winlator.xserver.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.floor

/** Conservative visual confirmation of the English Classic Forever login form. */
internal object ClassicForeverLoginForm {
    data class Match(val surface: SurfaceView, val window: Window)

    private const val INSPECTION_TIMEOUT_MS = 900L
    private const val STABILITY_DELAY_MS = 100L

    suspend fun inspect(): Match? = withContext(Dispatchers.Main.immediate) {
        withTimeoutOrNull(INSPECTION_TIMEOUT_MS) {
            val surface = PluviaApp.xServerView as? SurfaceView ?: return@withTimeoutOrNull null
            if (!usable(surface)) return@withTimeoutOrNull null
            val size = surface.width to surface.height
            val server = runCatching { PluviaApp.xServerView?.getxServer() }.getOrNull()
                ?: return@withTimeoutOrNull null
            val focusedWindow = runCatching { server.windowManager.focusedWindow }.getOrNull()
                ?: return@withTimeoutOrNull null
            val screen = runCatching { server.screenInfo }.getOrNull() ?: return@withTimeoutOrNull null
            val sw = screen.width.toInt()
            val sh = screen.height.toInt()
            if (sw <= 0 || sh <= 0) return@withTimeoutOrNull null

            val first = capture(surface, size.first, size.second, sw, sh) ?: return@withTimeoutOrNull null
            val a = classify(first) ?: return@withTimeoutOrNull null
            delay(STABILITY_DELAY_MS)
            if (!isActive || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second ||
                runCatching { server.windowManager.focusedWindow }.getOrNull() !== focusedWindow
            ) return@withTimeoutOrNull null
            val second = capture(surface, size.first, size.second, sw, sh) ?: return@withTimeoutOrNull null
            val b = classify(second) ?: return@withTimeoutOrNull null
            if (a != b || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second ||
                runCatching { server.windowManager.focusedWindow }.getOrNull() !== focusedWindow
            ) return@withTimeoutOrNull null
            Match(surface, focusedWindow)
        }
    }

    private data class Features(val accountLabel: Boolean, val passwordLabel: Boolean, val accountFocus: Boolean, val loginButton: Boolean, val modal: Boolean)

    private fun classify(bitmap: Bitmap): Features? {
        return try {
            // All regions are fractions of the game's letterboxed viewport, not the device surface.
            val email = yellowLabel(bitmap, .405, .595, .438, .492, minPixels = 300, minRows = 22)
            val password = yellowLabel(bitmap, .438, .57, .535, .592, minPixels = 180, minRows = 18)
            val focusPixels = count(bitmap, .375, .408, .465, .505) { r, g, b ->
                r > 170 && g > 105 && g < r * .95 && b < 100
            }
            val button = redLoginButton(bitmap)
            val modal = modalFrame(bitmap)
            Features(email, password, focusPixels >= 80, button, modal)
                .takeIf { it.accountLabel && it.passwordLabel && it.accountFocus && it.loginButton && !it.modal }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun yellowLabel(bitmap: Bitmap, left: Double, right: Double, top: Double, bottom: Double, minPixels: Int, minRows: Int): Boolean {
        var rows = 0
        val pixels = count(bitmap, left, right, top, bottom) { r, g, b -> r > 170 && g > 105 && g < r * .95 && b < 100 }
        val l = px(left, bitmap.width)
        val r = px(right, bitmap.width)
        val t = py(top, bitmap.height)
        val b = py(bottom, bitmap.height)
        for (y in t until b) {
            var row = false
            for (x in l until r) if (isGold(bitmap.getPixel(x, y))) { row = true; break }
            if (row) rows++
        }
        return pixels >= minPixels && rows >= minRows
    }

    private fun modalFrame(bitmap: Bitmap): Boolean {
        // The observed wide WoW connection modal washes the entire upper center with its translucent panel.
        val bandEnd = py(.40, bitmap.height)
        for (y in 0 until bandEnd) {
            var bright = 0
            for (x in 0 until bitmap.width) {
                val c = bitmap.getPixel(x, y)
                val r = c ushr 16 and 255
                val g = c ushr 8 and 255
                val b = c and 255
                if (r > 100 && g > 100 && b > 100) bright++
            }
            if (bright > bitmap.width * .65) return true
        }
        return false
    }

    private fun isGold(color: Int): Boolean {
        val r = color ushr 16 and 255
        val g = color ushr 8 and 255
        val b = color and 255
        return r > 170 && g > 105 && g < r * .95 && b < 100
    }

    private fun redLoginButton(bitmap: Bitmap): Boolean {
        var pixels = 0
        var rows = 0
        val left = px(.42, bitmap.width)
        val right = px(.58, bitmap.width)
        val top = py(.72, bitmap.height)
        val bottom = py(.82, bitmap.height)
        for (y in top until bottom) {
            var rowPixels = 0
            for (x in left until right) {
                val color = bitmap.getPixel(x, y)
                val r = color ushr 16 and 255
                val g = color ushr 8 and 255
                val b = color and 255
                if (r > 90 && r > g * 1.2 && r > b * 1.2 && r - g > 20) rowPixels++
            }
            pixels += rowPixels
            if (rowPixels > 0) rows++
        }
        return pixels >= 4_000 && rows >= 40
    }

    private inline fun count(bitmap: Bitmap, left: Double, right: Double, top: Double, bottom: Double, matches: (Int, Int, Int) -> Boolean): Int {
        val l = px(left, bitmap.width)
        val r = px(right, bitmap.width)
        val t = py(top, bitmap.height)
        val b = py(bottom, bitmap.height)
        var found = 0
        for (y in t until b) for (x in l until r) {
            val c = bitmap.getPixel(x, y)
            if (matches(c ushr 16 and 255, c ushr 8 and 255, c and 255)) found++
        }
        return found
    }

    private fun px(fraction: Double, size: Int): Int = ((fraction - .25) / .5 * size).toInt().coerceIn(0, size)
    private fun py(fraction: Double, size: Int): Int = ((fraction - .32) / .5 * size).toInt().coerceIn(0, size)

    private fun usable(surface: SurfaceView): Boolean =
        PluviaApp.xServerView === surface && surface.isAttachedToWindow && surface.holder.surface.isValid && surface.width > 0 && surface.height > 0

    private suspend fun capture(surface: SurfaceView, width: Int, height: Int, screenWidth: Int, screenHeight: Int): Bitmap? {
        if (!usable(surface) || surface.width != width || surface.height != height) return null
        val scale = minOf(width.toDouble() / screenWidth, height.toDouble() / screenHeight)
        val viewportWidth = screenWidth * scale
        val viewportHeight = screenHeight * scale
        val viewportLeft = (width - viewportWidth) * .5
        val viewportTop = (height - viewportHeight) * .5
        val rect = Rect(
            floor(viewportLeft + screenWidth * .25 * scale).toInt(),
            floor(viewportTop + screenHeight * .32 * scale).toInt(),
            ceil(viewportLeft + screenWidth * .75 * scale).toInt(),
            ceil(viewportTop + screenHeight * .82 * scale).toInt(),
        )
        if (rect.width() < 40 || rect.height() < 30) return null
        val bitmap = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
        return suspendCancellableCoroutine { continuation ->
            try {
                PixelCopy.request(surface, rect, bitmap, { status ->
                    val result = if (status == PixelCopy.SUCCESS && usable(surface) && surface.width == width && surface.height == height) bitmap else null
                    // PixelCopy owns the bitmap until the callback; cancellation must not recycle it mid-copy.
                    if (result == null) bitmap.recycle()
                    continuation.resume(result) { _, undelivered, _ -> undelivered?.recycle() }
                }, Handler(Looper.getMainLooper()))
            } catch (_: Exception) {
                bitmap.recycle()
                continuation.resume(null) { _, _, _ -> }
            }
        }
    }
}
