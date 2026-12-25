package app.gamenative.ui.screen.xserver

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.gamenative.PluviaApp
import app.gamenative.ui.screen.wow.assistant.AssistantWorldState
import com.winlator.xserver.XServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal data class MobileContext(
    val enabled: Boolean, val panel: Boolean, val bags: Boolean, val typing: Boolean,
    val interact: Boolean, val editing: Boolean, val dragging: Boolean, val pad: Boolean,
    val panelRight: Float, val stickX: Float, val stickY: Float, val stickSize: Float,
    val opacity: Float, val profile: Int, val reload: Boolean,
    val jumpX: Float, val jumpY: Float, val jumpSize: Float,
    val rightClickInteract: Boolean = false,
    val bagLeft: Float = 1f,
    val autoLoot: Boolean = false,
    val wheelBounds: androidx.compose.ui.geometry.Rect? = null,
    val settingsBounds: androidx.compose.ui.geometry.Rect? = null,
) {
    companion object {
        val classic = MobileContext(
            enabled = true, panel = false, bags = false, typing = false,
            interact = false, editing = false, dragging = false, pad = false,
            panelRight = 0f, stickX = 0.16f, stickY = 0.78f, stickSize = 0.27f,
            opacity = 0.82f, profile = 1, reload = false,
            jumpX = 0.86f, jumpY = 0.78f, jumpSize = 0.16f, rightClickInteract = true,
        )
    }
}

// 13 x 7 monochrome cells (13 x 11 for Vanilla), 4 source pixels per side, LSB first.
private inline fun decodeMobile(pixel: (Int, Int) -> Int): MobileContext? {
    var bits = 0L
    for (i in 0..64) {
        val rgb = pixel(i % 13, i / 13)
        val sum = (rgb and 255) + (rgb shr 8 and 255) + (rgb shr 16 and 255)
        if (sum in 180..585) return null
        val on = sum > 585
        if (i == 64) {
            if (on != (bits.countOneBits() % 2 == 1)) return null
        } else if (on) bits = bits or (1L shl i)
        if (i == 7 && bits != 0xD3L) return null
    }
    val profile = (bits ushr 56 and 63L).toInt()
    if (profile !in 1..2 && profile != 4) return null
    val jump = decodeControl(5, pixel)
    val base = mobileValues(bits, profile, jump).copy(autoLoot = bits and (1L shl 62) != 0L)
    if (profile != 4) return base
    val stick = decodeControl(7, pixel)
    val settings = decodeControl(9, pixel)
    if (jump == 0 || stick == 0 || settings == 0) return null
    val x = controlFraction(settings, 0)
    val y = controlFraction(settings, 8)
    val radius = controlFraction(settings, 16) / 2f
    val scale = base.stickSize * 255f / 100f
    return base.copy(
        wheelBounds = androidx.compose.ui.geometry.Rect(
            base.stickX - 256f * scale / 1440f, base.stickY - 256f * scale / 664f,
            base.stickX + (117f * scale + 3f) / 1440f, base.stickY + (114f * scale + 2f) / 664f,
        ),
        stickX = controlFraction(stick, 0), stickY = controlFraction(stick, 8), stickSize = controlFraction(stick, 16),
        settingsBounds = androidx.compose.ui.geometry.Rect(
            x - (radius * 664 + 4) / 1440, y - radius - 3f / 664,
            x + (radius * 664 + 4) / 1440, y + radius + 3f / 664,
        ),
    )
}

private fun controlFraction(value: Int, shift: Int) = (value ushr shift and 255) / 255f

private inline fun decodeControl(row: Int, pixel: (Int, Int) -> Int): Int {
    var value = 0
    for (i in 0..25) {
        val rgb = pixel(i % 13, row + i / 13)
        val sum = (rgb and 255) + (rgb shr 8 and 255) + (rgb shr 16 and 255)
        if (sum in 180..585) return 0
        if (sum > 585) value = value or (1 shl i)
    }
    return if (value and (1 shl 24) != 0 && value.countOneBits() % 2 == 0) value else 0
}

private class MobileReader {
    private val width = 156
    private val height = 76
    val buffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(width * height)
    private val steps = intArrayOf(8, 7, 9, 6, 10, 5, 11, 4, 12)
    private var lastX = 0
    private var lastY = 0
    private var lastStep = 0f

    private fun sample(x: Int, y: Int, step: Float) = decodeMobile { cx, cy ->
        val row = (y + 2 + cy * step).roundToInt()
        if (row < height) pixels[row * width + (x + 2 + cx * step).roundToInt()] else 0
    }

    fun read(): MobileContext? {
        buffer.getPixels(pixels, 0, width, 0, 0, width, height)
        decodeMobile { x, y -> pixels[(2 + 4 * y) * width + 2 + 4 * x] }?.let { return it }
        // Revalidate the last grid against fresh pixels, never reuse the HUD state.
        if (lastStep != 0f) sample(lastX, lastY, lastStep)?.let { return it }
        // Search the overscanned capture for the HUD cells when SurfaceView scaling or
        // viewport placement differs slightly from the screen-size-derived estimate.
        for (stepHalf in steps) {
            val step = stepHalf / 2f
            val spanX = (2 + 12 * step).roundToInt()
            val spanY = (2 + 6 * step).roundToInt()
            for (y in 0..(height - spanY - 1)) {
                for (x in 0..(width - spanX - 1)) {
                    val found = sample(x, y, step) ?: continue
                    lastX = x
                    lastY = y
                    lastStep = step
                    return found
                }
            }
        }
        return null
    }
}

private fun mobileValues(bits: Long, profile: Int, jump: Int): MobileContext {
    fun flag(i: Int) = bits and (1L shl i) != 0L
    fun fraction(i: Int) = (bits ushr i and 255L) / 255f
    return MobileContext(flag(8), flag(9), flag(10), flag(11), flag(12), flag(13), flag(14), flag(15),
        fraction(16), fraction(24), fraction(32), fraction(40), fraction(48), profile, flag(63),
        (jump and 255) / 255f, (jump ushr 8 and 255) / 255f, (jump ushr 16 and 255) / 255f)
}

@Composable
internal fun rememberMobileContext(server: XServer?): MobileContext? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var context by remember(server) { mutableStateOf<MobileContext?>(null) }
    LaunchedEffect(server, lifecycle) {
        if (server == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val reader = MobileReader()
            val handler = Handler(Looper.getMainLooper())
            var seen = 0L
            var stableSince = 0L
            try {
                while (true) {
                    val view = PluviaApp.xServerView
                    val sample = if (view?.getxServer() !== server) null else
                        (view as? SurfaceView)?.readMobile(server, reader, handler)
                    val now = SystemClock.uptimeMillis()
                    if (sample == null || sample != context || stableSince == 0L) stableSince = now
                    if (sample != null) {
                        AssistantWorldState.observeMobileHud(server)
                        seen = now
                        context = sample
                    } else if (now - seen > 250) context = null
                    val stableVanilla = sample != null && sample.profile == 4 && sample.enabled &&
                        !sample.editing && !sample.dragging && now - stableSince >= 500L
                    delay(when {
                        context == null -> 300L
                        stableVanilla -> 120L
                        else -> 40L
                    })
                }
            } finally {
                context = null
            }
        }
    }
    return context
}

private suspend fun SurfaceView.readMobile(server: XServer, reader: MobileReader, handler: Handler): MobileContext? {
    if (!isAttachedToWindow || !holder.surface.isValid) return null
    val w = width
    val h = height
    val sw = server.screenInfo.width.toInt()
    val sh = server.screenInfo.height.toInt()
    if (sw < 68 || sh < 29 || w <= 0 || h <= 0) return null
    val scale = minOf(w.toDouble() / sw, h.toDouble() / sh)
    val edge = (w + sw * scale) / 2
    val top = (h - sh * scale) / 2
    val regionWidth = (156 * scale).roundToInt()
    val regionHeight = (76 * scale).roundToInt()
    if (regionWidth > w || regionHeight > h) return null
    val left = ((edge - 120 * scale).roundToInt()).coerceIn(0, w - regionWidth)
    val regionTop = ((top - 19 * scale).roundToInt()).coerceIn(0, h - regionHeight)
    val region = Rect(left, regionTop, left + regionWidth, regionTop + regionHeight)
    return suspendCancellableCoroutine { continuation ->
        try {
            PixelCopy.request(this, region, reader.buffer, { result ->
                if (!continuation.isActive) return@request
                continuation.resume(if (result == PixelCopy.SUCCESS && w == width && h == height &&
                    PluviaApp.xServerView === this && PluviaApp.xServerView?.getxServer() === server
                ) reader.read() else null)
            }, handler)
        } catch (_: IllegalArgumentException) {
            continuation.resume(null)
        }
    }
}
