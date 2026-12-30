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
import app.realmdeck.core.xserver.DecodedMobileHud
import app.realmdeck.core.xserver.MobileHudDecodeFailure
import com.winlator.xserver.XServer
import com.winlator.widget.XServerViewGL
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

private fun DecodedMobileHud.toMobileContext(): MobileContext = let { decoded ->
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

private const val HUD_WIDTH = 156
private const val HUD_HEIGHT = 376
internal const val HUD_EXPIRY_MS = 250L

private class MobileReader {
    private val width = HUD_WIDTH
    private val height = HUD_HEIGHT
    val buffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(width * height)
    private val steps = intArrayOf(8, 7, 9, 6, 10, 5, 11, 4, 12)
    private var lastX = 0
    private var lastY = 0
    private var lastStep = 0f
    var lastDecodeFailure = MobileHudDecodeFailure.none
        private set
    var pixelCopyResult: Int? = null
    var projection: HudCaptureRegion? = null

    private fun sample(x: Int, y: Int, step: Float) = decodeCandidate { cx, cy ->
        val row = (y + 2 + cy * step).roundToInt()
        if (row < height) pixels[row * width + (x + 2 + cx * step).roundToInt()] else 0
    }

    private fun decodeCandidate(pixel: (Int, Int) -> Int): MobileContext? {
        val result = MobileHudDecoder.decodeDetailed(pixel)
        if (result.failure.ordinal > lastDecodeFailure.ordinal) lastDecodeFailure = result.failure
        return result.decoded?.toMobileContext()
    }

    fun resetCapture() {
        lastDecodeFailure = MobileHudDecodeFailure.none
        pixelCopyResult = null
        projection = null
    }

    fun read(): MobileContext? {
        buffer.getPixels(pixels, 0, width, 0, 0, width, height)
        decodeCandidate { x, y -> pixels[(2 + 4 * y) * width + 2 + 4 * x] }?.let { return it }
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
internal fun rememberMobileContext(server: XServer?, diagnostics: VanillaTouchDiagnostics? = null): MobileContext? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var context by remember(server) { mutableStateOf<MobileContext?>(null) }
    LaunchedEffect(server, lifecycle, diagnostics) {
        if (server == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val reader = MobileReader()
            val handler = Handler(Looper.getMainLooper())
            var seen = 0L
            try {
                while (true) {
                    val view = PluviaApp.xServerView?.takeIf { it.getxServer() === server } as? SurfaceView
                    reader.resetCapture()
                    val surface = view?.captureSize()
                    val sample = if (view != null && surface != null) view.readMobile(server, reader, handler, surface, diagnostics != null) else null
                    val now = SystemClock.uptimeMillis()
                    diagnostics?.observe(VanillaTouchDiagnostics.Sample(surface, server.screenInfo.width.toInt(),
                        server.screenInfo.height.toInt(), reader.projection, reader.pixelCopyResult,
                        if (sample != null) MobileHudDecodeFailure.none else reader.lastDecodeFailure), sample, context, now)
                    if (sample != null) {
                        AssistantWorldState.observeMobileHud(server)
                        seen = now
                        context = sample.copy(pointerSampleTimeMs = now)
                    } else if (now - seen > HUD_EXPIRY_MS) {
                        context = null
                    }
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

private fun SurfaceView.captureSize(): VanillaTouchDiagnostics.SurfaceSize {
    val frame = holder.surfaceFrame
    return VanillaTouchDiagnostics.SurfaceSize(width, height, frame.width(), frame.height())
}

internal data class HudCaptureRegion(
    val scaleX: Double, val scaleY: Double, val top: Double, val edge: Double,
    val left: Int, val regionTop: Int, val right: Int, val bottom: Int, val rendererViewport: Boolean,
)

internal fun projectHudCapture(
    sw: Int, sh: Int, w: Int, h: Int, viewport: StickGeometry.Viewport? = null,
): HudCaptureRegion? {
    if (sw < 68 || sh < 29 || w <= 0 || h <= 0) return null
    val scale = minOf(w.toDouble() / sw, h.toDouble() / sh)
    val sx = viewport?.let { it.width.toDouble() / sw } ?: scale
    val sy = viewport?.let { it.height.toDouble() / sh } ?: scale
    val edge = viewport?.let { it.left.toDouble() + it.width } ?: (w + sw * scale) / 2
    val top = viewport?.top?.toDouble() ?: (h - sh * scale) / 2
    val regionWidth = (HUD_WIDTH * sx).roundToInt()
    val regionHeight = (HUD_HEIGHT * sy).roundToInt()
    if (regionWidth !in 1..w || regionHeight !in 1..h) return null
    val left = ((edge - 120 * sx).roundToInt()).coerceIn(0, w - regionWidth)
    val regionTop = ((top - 19 * sy).roundToInt()).coerceIn(0, h - regionHeight)
    return HudCaptureRegion(sx, sy, top, edge, left, regionTop, left + regionWidth, regionTop + regionHeight, viewport != null)
}

private suspend fun SurfaceView.readMobile(
    server: XServer, reader: MobileReader, handler: Handler, size: VanillaTouchDiagnostics.SurfaceSize, vanilla: Boolean,
): MobileContext? {
    val useFrame = vanilla && size.frameW > 0 && size.frameH > 0
    val w = if (useFrame) size.frameW else size.viewW
    val h = if (useFrame) size.frameH else size.viewH
    val sw = server.screenInfo.width.toInt()
    val sh = server.screenInfo.height.toInt()
    val viewport = if (vanilla) (this as? XServerViewGL)?.renderer?.getHudCaptureViewport(w, h)?.let {
        StickGeometry.Viewport(it.left, it.top, it.width(), it.height())
    } else null
    val projection = (projectHudCapture(sw, sh, w, h, viewport) ?: projectHudCapture(sw, sh, w, h)) ?: return null
    reader.projection = projection
    if (!isAttachedToWindow || !holder.surface.isValid) return null
    val region = Rect(projection.left, projection.regionTop, projection.right, projection.bottom)
    return suspendCancellableCoroutine { continuation ->
        try {
            PixelCopy.request(this, region, reader.buffer, { result ->
                if (!continuation.isActive) return@request
                reader.pixelCopyResult = result
                continuation.resume(if (result == PixelCopy.SUCCESS && size.viewW == width && size.viewH == height &&
                    (!vanilla || (size == captureSize() && holder.surface.isValid)) &&
                    PluviaApp.xServerView === this && PluviaApp.xServerView?.getxServer() === server
                ) reader.read() else null)
            }, handler)
        } catch (_: IllegalArgumentException) {
            reader.pixelCopyResult = PixelCopy.ERROR_SOURCE_INVALID
            continuation.resume(null)
        }
    }
}
