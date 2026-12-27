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
import app.realmdeck.core.xserver.MobileHudDecoder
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
    val pointerWorld: Boolean = false,
    val pointerX: Float = 0f,
    val pointerY: Float = 0f,
    val pointerSequence: Int = -1,
    val pointerSampleTimeMs: Long = 0L,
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

private fun decodeMobile(pixel: (Int, Int) -> Int): MobileContext? =
    MobileHudDecoder.decode(pixel)?.let { decoded ->
        MobileContext(
            enabled = decoded.enabled, panel = decoded.panel, bags = decoded.bags, typing = decoded.typing,
            interact = decoded.interact, editing = decoded.editing, dragging = decoded.dragging, pad = decoded.pad,
            panelRight = decoded.panelRight, stickX = decoded.stickX, stickY = decoded.stickY,
            stickSize = decoded.stickSize, opacity = decoded.opacity, profile = decoded.profile,
            reload = decoded.reload, jumpX = decoded.jumpX, jumpY = decoded.jumpY, jumpSize = decoded.jumpSize,
            autoLoot = decoded.autoLoot,
            wheelBounds = decoded.wheelBounds?.let { androidx.compose.ui.geometry.Rect(it.left, it.top, it.right, it.bottom) },
            settingsBounds = decoded.settingsBounds?.let { androidx.compose.ui.geometry.Rect(it.left, it.top, it.right, it.bottom) },
            pointerWorld = decoded.pointerWorld, pointerX = decoded.pointerX,
            pointerY = decoded.pointerY, pointerSequence = decoded.pointerSequence,
        )
    }

private class MobileReader {
    private val width = 156
    private val height = 376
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
            try {
                while (true) {
                    val view = PluviaApp.xServerView
                    val sample = if (view?.getxServer() !== server) null else
                        (view as? SurfaceView)?.readMobile(server, reader, handler)
                    val now = SystemClock.uptimeMillis()
                    if (sample != null) {
                        AssistantWorldState.observeMobileHud(server)
                        seen = now
                        context = sample?.copy(pointerSampleTimeMs = now)
                    } else if (now - seen > 250) context = null
                    val vanillaActive = sample != null && sample.profile == 4 && sample.enabled &&
                        !sample.editing && !sample.dragging
                    delay(when {
                        context == null -> 300L
                        vanillaActive -> 20L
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
    val regionHeight = (376 * scale).roundToInt()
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
