package app.gamenative.ui.screen.wow.assistant

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import app.gamenative.PluviaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor

/** Reads the addon's transient pixel-encoded character context from the game surface. */
internal object AssistantVisualContext {
    data class Reading(val snapshot: JSONObject?, val elapsedMs: Long)

    private const val LEFT = 0.32
    private const val TOP = 0.034
    private const val WIDTH = 0.36
    private const val HEIGHT = 0.105
    private const val READ_WINDOW_MS = 480L
    private const val FRAME_INTERVAL_MS = 70L

    suspend fun read(): Reading = withContext(Dispatchers.Main.immediate) {
        val started = SystemClock.elapsedRealtime()
        val snapshot = withTimeoutOrNull(READ_WINDOW_MS) {
            val surface = PluviaApp.xServerView as? SurfaceView ?: return@withTimeoutOrNull null
            val xServer = PluviaApp.xServerView?.getxServer() ?: return@withTimeoutOrNull null
            if (!isUsable(surface)) return@withTimeoutOrNull null
            val precedingSession = copyFrame(surface)?.frame?.session
            if (!isUsable(surface)) return@withTimeoutOrNull null
            try {
                AssistantGameInput.requestVisualContext(xServer)
            } catch (_: RuntimeException) {
                return@withTimeoutOrNull null
            }
            var previous: CapturedFrame? = null
            while (isActive) {
                if (!isUsable(surface)) return@withTimeoutOrNull null
                val frame = copyFrame(surface)?.takeUnless { it.frame.session == precedingSession }
                if (frame != null) {
                    val old = previous
                    if (old != null && old.frame.heartbeat != frame.frame.heartbeat && sameCharacter(old, frame)) {
                        return@withTimeoutOrNull frame.frame.snapshot
                    }
                }
                previous = frame
                delay(FRAME_INTERVAL_MS)
            }
            null
        }
        Reading(snapshot, SystemClock.elapsedRealtime() - started)
    }

    private data class CapturedFrame(
        val frame: AssistantVisualContextCodec.Frame,
        val surface: SurfaceView,
        val width: Int,
        val height: Int,
    )

    private fun sameCharacter(a: CapturedFrame, b: CapturedFrame): Boolean {
        val aName = a.frame.snapshot.optString("name").takeIf(String::isNotEmpty)
        val bName = b.frame.snapshot.optString("name").takeIf(String::isNotEmpty)
        return a.surface === b.surface && a.width == b.width && a.height == b.height &&
            a.frame.session == b.frame.session && aName != null && aName == bName
    }

    private fun isUsable(surface: SurfaceView): Boolean =
        PluviaApp.xServerView === surface && surface.isAttachedToWindow && surface.holder.surface.isValid &&
            surface.width > 0 && surface.height > 0

    private suspend fun copyFrame(surface: SurfaceView): CapturedFrame? {
        if (!isUsable(surface)) return null
        val sourceWidth = surface.width
        val sourceHeight = surface.height
        val screenInfo = runCatching { PluviaApp.xServerView?.getxServer()?.screenInfo }.getOrNull() ?: return null
        val screenWidth = screenInfo.width.toInt()
        val screenHeight = screenInfo.height.toInt()
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val scale = minOf(sourceWidth.toDouble() / screenWidth, sourceHeight.toDouble() / screenHeight)
        val viewportWidth = screenWidth * scale
        val viewportHeight = screenHeight * scale
        val viewportLeft = (sourceWidth - viewportWidth) * 0.5
        val viewportTop = (sourceHeight - viewportHeight) * 0.5
        val left = floor(viewportLeft + screenWidth * LEFT * scale).toInt()
        val top = floor(viewportTop + screenHeight * TOP * scale).toInt()
        val right = ceil(viewportLeft + screenWidth * (LEFT + WIDTH) * scale).toInt()
        val bottom = ceil(viewportTop + screenHeight * (TOP + HEIGHT) * scale).toInt()
        val rect = Rect(left, top, right, bottom)
        if (rect.width() < AssistantVisualContextCodec.GRID_WIDTH || rect.height() < AssistantVisualContextCodec.GRID_HEIGHT) return null
        val bitmap = Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
        return suspendCancellableCoroutine { continuation ->
            try {
                PixelCopy.request(surface, rect, bitmap, { status ->
                    if (!continuation.isActive) {
                        if (!bitmap.isRecycled) bitmap.recycle()
                        return@request
                    }
                    val frame = try {
                        if (status == PixelCopy.SUCCESS && isUsable(surface) &&
                            surface.width == sourceWidth && surface.height == sourceHeight
                        ) AssistantVisualContextCodec.decode(bitmap) else null
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                    if (continuation.isActive) {
                        continuation.resume(frame?.let { CapturedFrame(it, surface, sourceWidth, sourceHeight) })
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (_: Exception) {
                if (!bitmap.isRecycled) bitmap.recycle()
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }
}
