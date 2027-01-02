package app.gamenative.ui.screen.wow

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import app.gamenative.PluviaApp
import app.gamenative.ui.screen.wow.assistant.AssistantWorldState
import com.winlator.widget.XServerViewGL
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
    internal data class ObservationGeometry(val combined: Rect, val central: Rect, val footer: Rect)

    private class CapturedObservation(val combined: Bitmap, val central: Bitmap, val footer: Bitmap) {
        inline fun <T> use(block: (Bitmap, Bitmap) -> T): T = try {
            block(central, footer)
        } finally {
            recycle()
        }

        fun recycle() {
            if (!central.isRecycled) central.recycle()
            if (!footer.isRecycled) footer.recycle()
            if (!combined.isRecycled) combined.recycle()
        }
    }

    internal const val INSPECTION_TIMEOUT_MS = 2_000L
    private const val STABILITY_DELAY_MS = 100L
    private const val BOTTOM_MARGIN_PX = 1

    private const val OBSERVATION_LEFT = 0.0
    private const val OBSERVATION_TOP = 0.32
    private const val OBSERVATION_RIGHT = 0.80
    private const val OBSERVATION_BOTTOM = 1.0
    private const val CENTRAL_LEFT = 0.25
    private const val CENTRAL_TOP = 0.32
    private const val CENTRAL_RIGHT = 0.75
    private const val CENTRAL_BOTTOM = 0.82
    private const val FOOTER_LEFT = 0.0
    private const val FOOTER_TOP = 0.84
    private const val FOOTER_RIGHT = 0.80
    private const val FOOTER_BOTTOM = 1.0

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
            val observation = captureObservation(surface, size.first, size.second, sw, sh)
                ?: return@withTimeoutOrNull null
            val loginScreen = observation.use { central, footer -> confirmsLoginScreen(central, footer) }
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

            val first = captureObservation(surface, size.first, size.second, sw, sh)
                ?: return@withTimeoutOrNull null
            val a = first.use { central, footer -> confirmsCredentialForm(central, footer) }
            if (!a) return@withTimeoutOrNull null
            delay(STABILITY_DELAY_MS)
            if (!isActive || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second ||
                runCatching { server.windowManager.focusedWindow }.getOrNull() !== focusedWindow
            ) return@withTimeoutOrNull null
            val second = captureObservation(surface, size.first, size.second, sw, sh)
                ?: return@withTimeoutOrNull null
            val b = second.use { central, footer -> confirmsCredentialForm(central, footer) }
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

            val first = captureObservation(surface, size.first, size.second, sw, sh)
                ?: return@withTimeoutOrNull false
            val firstMatch = first.use { central, footer -> confirmsOctoCredentialForm(central, footer) }
            if (!firstMatch) return@withTimeoutOrNull false
            delay(STABILITY_DELAY_MS)
            if (!isActive || PluviaApp.xServerView !== surface || !usable(surface) ||
                surface.width != size.first || surface.height != size.second
            ) return@withTimeoutOrNull false
            val second = captureObservation(surface, size.first, size.second, sw, sh)
                ?: return@withTimeoutOrNull false
            val secondMatch = second.use { central, footer -> confirmsOctoCredentialForm(central, footer) }
            firstMatch && secondMatch && PluviaApp.xServerView === surface && usable(surface) &&
                surface.width == size.first && surface.height == size.second
        } ?: false
    }

    internal fun confirmsOctoCredentialForm(bitmap: Bitmap, footer: Bitmap?): Boolean {
        if (footer != null && loginFooter(footer) && redLoginButton(bitmap) && !modalFrame(bitmap)) return true
        return legacyOctoCredentialForm(bitmap)
    }

    private fun legacyOctoCredentialForm(bitmap: Bitmap): Boolean {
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
        return field(accountY) && field(passwordY) && buttonArea > 0 && button >= buttonArea * .25
    }

    internal fun confirmsLoginScreen(bitmap: Bitmap, footer: Bitmap?): Boolean {
        // The footer texts stay visible under login-time dialogs; old forms remain accepted.
        val confirmed = (footer != null && loginFooter(footer)) ||
            yellowLabel(bitmap, .40, .62, .66, .72)
        return confirmed && redLoginButton(bitmap)
    }

    internal fun confirmsCredentialForm(bitmap: Bitmap, footer: Bitmap?): Boolean {
        if (legacyCredentialForm(bitmap)) return true
        return footer != null && loginFooter(footer) && redLoginButton(bitmap) && !modalFrame(bitmap)
    }

    private fun legacyCredentialForm(bitmap: Bitmap): Boolean {
        val email = yellowLabel(bitmap, .405, .595, .438, .492)
        val password = yellowLabel(bitmap, .438, .57, .535, .592)
        val focusPixels = count(bitmap, .375, .408, .465, .505) { r, g, b ->
            r > 170 && g > 105 && g < r * .95 && b < 100
        }
        return email && password && focusPixels >= (px(.408, bitmap.width) - px(.375, bitmap.width)) *
            (py(.505, bitmap.height) - py(.465, bitmap.height)) * .022 && redLoginButton(bitmap) && !modalFrame(bitmap)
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

    internal fun loginFooter(bitmap: Bitmap): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 80 || height < 12) return false
        fun xAt(fraction: Double) = (fraction / FOOTER_RIGHT * width).toInt().coerceIn(0, width - 1)
        fun yAt(fraction: Double) = ((fraction - FOOTER_TOP) / (1.0 - FOOTER_TOP) * height).toInt().coerceIn(0, height - 1)
        fun gold(color: Int): Boolean {
            val r = color ushr 16 and 255; val g = color ushr 8 and 255; val b = color and 255
            // Captures blend the gold with the background; PixelCopy keeps it almost blue-free.
            val blended = r > 100 && g > 85 && b > 35 && b < r * .82 && g > r * .75 && r - b > 25
            val unblended = r > 140 && g > 95 && g > r * .66 && g < r * .97 && b < r * .35 && g - b > 55
            return blended || unblended
        }
        fun blue(color: Int): Boolean {
            val r = color ushr 16 and 255; val g = color ushr 8 and 255; val b = color and 255
            return b > 55 && b > r * 1.25 && b > g * 1.05
        }

        // The Blizzard footer logo, two disclaimer lines and two version lines are
        // rendered by the client over any login background or HD texture pack.
        val logoL = xAt(.43); val logoR = xAt(.57)
        val logoTop = yAt(.865); val logoBottom = yAt(.945)
        var bluePixels = 0
        var blueRows = 0
        for (y in logoTop..logoBottom) {
            var row = 0
            for (x in logoL..logoR) {
                if (blue(bitmap.getPixel(x, y))) { bluePixels++; row++ }
            }
            if (row >= 4) blueRows++
        }
        val logoArea = (logoR - logoL + 1) * (logoBottom - logoTop + 1)
        val logoRows = logoBottom - logoTop + 1
        if (bluePixels < logoArea * .08 || blueRows < logoRows * .35) return false

        fun textBands(left: Double, right: Double, minFraction: Double): IntArray {
            val l = xAt(left); val r = xAt(right)
            val top = yAt(.95); val bottom = height - 1
            val minPixels = maxOf(4, ((r - l + 1) * minFraction).toInt())
            var rows = 0
            var groups = 0
            var inGroup = false
            var gap = 0
            for (y in top..bottom) {
                var count = 0
                for (x in l..r) {
                    if (gold(bitmap.getPixel(x, y))) count++
                }
                if (count >= minPixels) {
                    rows++
                    if (!inGroup) { groups++; inGroup = true }
                    gap = 0
                } else if (inGroup && ++gap > 1) {
                    inGroup = false
                }
            }
            return intArrayOf(rows, groups)
        }
        val disclaimer = textBands(.27, .76, .05)
        val version = textBands(.005, .16, .018)
        return disclaimer[0] >= 6 && disclaimer[1] >= 2 && version[0] >= 6 && version[1] >= 2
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
        var darkRedPixels = 0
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
                // The HD login skin fills the button with a much darker saturated red.
                if (r > 55 && r > g * 1.4 && r > b * 1.4 && r - g > 20) darkRedPixels++
            }
            pixels += rowPixels
            if (rowPixels > 0) rows++
        }
        val area = (right - left) * (bottom - top)
        return rows >= (bottom - top) * .35 &&
            (pixels >= area * .30 || darkRedPixels >= area * .18)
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

    internal fun observationGeometry(
        width: Int, height: Int, screenWidth: Int, screenHeight: Int, viewport: RectF? = null,
    ): ObservationGeometry? {
        val combined = viewRect(
            width, height, screenWidth, screenHeight, viewport,
            OBSERVATION_LEFT, OBSERVATION_TOP, OBSERVATION_RIGHT, OBSERVATION_BOTTOM,
        ) ?: return null
        val central = viewRect(
            width, height, screenWidth, screenHeight, viewport,
            CENTRAL_LEFT, CENTRAL_TOP, CENTRAL_RIGHT, CENTRAL_BOTTOM,
        ) ?: return null
        val footer = viewRect(
            width, height, screenWidth, screenHeight, viewport,
            FOOTER_LEFT, FOOTER_TOP, FOOTER_RIGHT, FOOTER_BOTTOM,
        ) ?: return null
        if (combined.width() < 40 || combined.height() < 30 ||
            central.width() < 40 || central.height() < 30 ||
            footer.width() < 40 || footer.height() < 30
        ) return null
        if (central.left < combined.left || central.top < combined.top ||
            central.right > combined.right || central.bottom > combined.bottom ||
            footer.left < combined.left || footer.top < combined.top ||
            footer.right > combined.right || footer.bottom > combined.bottom
        ) return null
        return ObservationGeometry(combined, central, footer)
    }

    private fun viewRect(
        width: Int, height: Int, screenWidth: Int, screenHeight: Int, viewport: RectF?,
        left: Double, top: Double, right: Double, bottom: Double,
    ): Rect? {
        if (width < 3 || height < 3) return null
        val contentLeft: Double
        val contentTop: Double
        val contentWidth: Double
        val contentHeight: Double
        val presented = viewport?.takeIf {
            it.left.isFinite() && it.top.isFinite() && it.right.isFinite() && it.bottom.isFinite() &&
                it.width() > 0f && it.height() > 0f
        }
        if (presented != null) {
            contentLeft = presented.left.toDouble()
            contentTop = presented.top.toDouble()
            contentWidth = presented.width().toDouble()
            contentHeight = presented.height().toDouble()
        } else {
            if (screenWidth <= 0 || screenHeight <= 0) return null
            val scale = minOf(width.toDouble() / screenWidth, height.toDouble() / screenHeight)
            contentWidth = screenWidth * scale
            contentHeight = screenHeight * scale
            contentLeft = (width - contentWidth) * .5
            contentTop = (height - contentHeight) * .5
        }
        val l = floor(contentLeft + contentWidth * left).toInt().coerceIn(0, width - 1)
        val t = floor(contentTop + contentHeight * top).toInt().coerceIn(0, height - 1 - BOTTOM_MARGIN_PX)
        if (l + 1 > width || t + 1 > height - BOTTOM_MARGIN_PX) return null
        val r = ceil(contentLeft + contentWidth * right).toInt().coerceIn(l + 1, width)
        val b = ceil(contentTop + contentHeight * bottom).toInt().coerceIn(t + 1, height - BOTTOM_MARGIN_PX)
        return Rect(l, t, r, b)
    }

    internal fun cropObservation(combined: Bitmap, geometry: ObservationGeometry): Pair<Bitmap, Bitmap>? {
        val central = cropRegion(combined, geometry.combined, geometry.central) ?: return null
        val footer = cropRegion(combined, geometry.combined, geometry.footer)
        if (footer == null) {
            central.recycle()
            return null
        }
        return central to footer
    }

    private fun cropRegion(source: Bitmap, origin: Rect, target: Rect): Bitmap? {
        val x = target.left - origin.left
        val y = target.top - origin.top
        val width = target.width()
        val height = target.height()
        if (x < 0 || y < 0 || width <= 0 || height <= 0 ||
            x + width > source.width || y + height > source.height
        ) return null
        return runCatching { Bitmap.createBitmap(source, x, y, width, height) }.getOrNull()
    }

    private suspend fun captureObservation(
        surface: SurfaceView, width: Int, height: Int, screenWidth: Int, screenHeight: Int,
    ): CapturedObservation? {
        val viewport = (surface as? XServerViewGL)?.renderer?.getHudCaptureViewport(width, height)
        val geometry = observationGeometry(width, height, screenWidth, screenHeight, viewport) ?: return null
        val combined = capture(surface, width, height, geometry.combined) ?: return null
        val regions = cropObservation(combined, geometry)
        if (regions == null) {
            combined.recycle()
            return null
        }
        return CapturedObservation(combined, regions.first, regions.second)
    }

    private suspend fun capture(surface: SurfaceView, width: Int, height: Int, rect: Rect): Bitmap? {
        if (!usable(surface) || surface.width != width || surface.height != height) return null
        if (rect.left < 0 || rect.top < 0 || rect.right > width ||
            rect.bottom > height - BOTTOM_MARGIN_PX || rect.width() < 40 || rect.height() < 30
        ) return null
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
