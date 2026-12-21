package app.gamenative.ui.screen.wow

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import app.gamenative.PluviaApp
import app.gamenative.ui.screen.wow.assistant.AssistantWorldState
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
    data class Observation(val surface: SurfaceView, val window: Window?, val loginScreen: Boolean)

    private const val INSPECTION_TIMEOUT_MS = 900L
    private const val STABILITY_DELAY_MS = 100L

    suspend fun inspectState(): Observation? = withContext(Dispatchers.Main.immediate) {
        withTimeoutOrNull(INSPECTION_TIMEOUT_MS) {
            val surface = PluviaApp.xServerView as? SurfaceView ?: return@withTimeoutOrNull null
            if (!usable(surface)) return@withTimeoutOrNull null
            val size = surface.width to surface.height
            val server = runCatching { PluviaApp.xServerView?.getxServer() }.getOrNull()
                ?: return@withTimeoutOrNull null
            val focusedWindow = runCatching { server.windowManager.focusedWindow }.getOrNull()
            val screen = runCatching { server.screenInfo }.getOrNull() ?: return@withTimeoutOrNull null
            val sw = screen.width.toInt()
            val sh = screen.height.toInt()
            if (sw <= 0 || sh <= 0) return@withTimeoutOrNull null
            val bitmap = capture(surface, size.first, size.second, sw, sh) ?: return@withTimeoutOrNull null
            val loginScreen = loginScreen(bitmap)
            if (!isActive || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second
            ) return@withTimeoutOrNull null
            Observation(surface, focusedWindow, loginScreen)
        }
    }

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
            val a = credentialForm(first)
            if (!a) return@withTimeoutOrNull null
            delay(STABILITY_DELAY_MS)
            if (!isActive || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second ||
                runCatching { server.windowManager.focusedWindow }.getOrNull() !== focusedWindow
            ) return@withTimeoutOrNull null
            val second = capture(surface, size.first, size.second, sw, sh) ?: return@withTimeoutOrNull null
            val b = credentialForm(second)
            if (a != b || !b || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second ||
                runCatching { server.windowManager.focusedWindow }.getOrNull() !== focusedWindow
            ) return@withTimeoutOrNull null
            Match(surface, focusedWindow)
        }
    }

    suspend fun inspectOcto(): Boolean = withContext(Dispatchers.Main.immediate) {
        withTimeoutOrNull(INSPECTION_TIMEOUT_MS) {
            val surface = PluviaApp.xServerView as? SurfaceView ?: return@withTimeoutOrNull false
            if (!usable(surface)) return@withTimeoutOrNull false
            val size = surface.width to surface.height
            val server = runCatching { PluviaApp.xServerView?.getxServer() }.getOrNull()
                ?: return@withTimeoutOrNull false
            val screen = runCatching { server.screenInfo }.getOrNull() ?: return@withTimeoutOrNull false
            val sw = screen.width.toInt()
            val sh = screen.height.toInt()
            if (sw <= 0 || sh <= 0) return@withTimeoutOrNull false

            val first = capture(surface, size.first, size.second, sw, sh) ?: return@withTimeoutOrNull false
            val firstMatch = octoCredentialForm(first)
            if (!firstMatch) return@withTimeoutOrNull false
            delay(STABILITY_DELAY_MS)
            if (!isActive || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second
            ) return@withTimeoutOrNull false
            val second = capture(surface, size.first, size.second, sw, sh) ?: return@withTimeoutOrNull false
            val secondMatch = octoCredentialForm(second)
            firstMatch && secondMatch && PluviaApp.xServerView === surface && usable(surface) &&
                surface.width == size.first && surface.height == size.second
        } ?: false
    }

    private fun octoCredentialForm(bitmap: Bitmap): Boolean {
        return try {
            val accountY = 348.0 / 664.0
            val passwordY = 414.0 / 664.0
            fun field(centerY: Double): Boolean {
                val left = px(727.0 / 1440.0 - .052, bitmap.width)
                val right = px(727.0 / 1440.0 + .052, bitmap.width)
                val top = py(centerY - .024, bitmap.height)
                val bottom = py(centerY + .024, bitmap.height)
                val area = (right - left) * (bottom - top)
                val fill = count(bitmap, 727.0 / 1440.0 - .052, 727.0 / 1440.0 + .052,
                    centerY - .024, centerY + .024) { r, g, b ->
                    // The focused field is brown; the other is gray.
                    (r in 55..125 && g in 38..100 && b in 25..78 &&
                        r - g in 10..45 && g - b in 5..38) ||
                        (r in 38..115 && maxOf(r, g, b) - minOf(r, g, b) <= 18)
                }
                val border = count(bitmap, 727.0 / 1440.0 - .052, 727.0 / 1440.0 + .052,
                    centerY - .024, centerY + .024) { r, g, b -> r <= 70 && g <= 55 && b <= 45 }
                return area > 0 && fill >= area * .20 && border >= area * .025
            }
            val button = count(bitmap, 727.0 / 1440.0 - .052, 727.0 / 1440.0 + .052,
                467.0 / 664.0 - .025, 467.0 / 664.0 + .025) { r, g, b ->
                r > 55 && r > g * 2.0 && r > b * 2.0 && r - g > 35
            }
            val buttonArea = (px(727.0 / 1440.0 + .052, bitmap.width) -
                px(727.0 / 1440.0 - .052, bitmap.width)) *
                (py(467.0 / 664.0 + .025, bitmap.height) - py(467.0 / 664.0 - .025, bitmap.height))
            field(accountY) && field(passwordY) && buttonArea > 0 && button >= buttonArea * .25
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun loginScreen(bitmap: Bitmap): Boolean {
        return try {
            // Remember Account and the central Login button remain visible beneath login-time dialogs.
            yellowLabel(bitmap, .40, .62, .66, .72) && redLoginButton(bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun credentialForm(bitmap: Bitmap): Boolean {
        return try {
            val email = yellowLabel(bitmap, .405, .595, .438, .492)
            val password = yellowLabel(bitmap, .438, .57, .535, .592)
            val focusPixels = count(bitmap, .375, .408, .465, .505) { r, g, b ->
                r > 170 && g > 105 && g < r * .95 && b < 100
            }
            email && password && focusPixels >= (px(.408, bitmap.width) - px(.375, bitmap.width)) *
                (py(.505, bitmap.height) - py(.465, bitmap.height)) * .022 && redLoginButton(bitmap) && !modalFrame(bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun yellowLabel(bitmap: Bitmap, left: Double, right: Double, top: Double, bottom: Double): Boolean {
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
        val area = (px(right, bitmap.width) - px(left, bitmap.width)).coerceAtLeast(1) *
            (py(bottom, bitmap.height) - py(top, bitmap.height)).coerceAtLeast(1)
        return pixels >= area * .018 && rows >= (b - t) * .18
    }

    private fun modalFrame(bitmap: Bitmap): Boolean {
        // Any wide, bright panel in this band blocks credential submission, including error dialogs.
        val bandEnd = py(.40, bitmap.height)
        for (y in 0 until bandEnd) {
            var bright = 0
            for (x in 0 until bitmap.width) {
                val color = bitmap.getPixel(x, y)
                val r = color ushr 16 and 255
                val g = color ushr 8 and 255
                val b = color and 255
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
        return pixels >= (right - left) * (bottom - top) * .30 && rows >= (bottom - top) * .35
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
        !AssistantWorldState.isInWorld() && PluviaApp.xServerView === surface && surface.isAttachedToWindow &&
            surface.holder.surface.isValid && surface.width > 0 && surface.height > 0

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
