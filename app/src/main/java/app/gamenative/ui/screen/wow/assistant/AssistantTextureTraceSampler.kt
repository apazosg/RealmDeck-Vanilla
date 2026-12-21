package app.gamenative.ui.screen.wow.assistant

import android.graphics.Bitmap
import android.os.Handler
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import app.gamenative.PluviaApp

/** Samples only the addon's narrow top-left marker band; no image is persisted or uploaded. */
internal object AssistantTextureTraceSampler {
    fun sample(expectedNonce: String, onResult: (Set<String>, Int?, String?) -> Unit) {
        val surface = PluviaApp.xServerView as? SurfaceView
        if (surface == null || !surface.isAttachedToWindow || surface.width <= 0 || surface.height <= 0) {
            onResult(emptySet(), null, "game_surface_unavailable")
            return
        }
        val width = (surface.width * AssistantTextureTraceCodec.MARKER_WIDTH_FRACTION).toInt()
        val height = (surface.height * AssistantTextureTraceCodec.MARKER_HEIGHT_FRACTION).toInt()
        if (width < AssistantTextureTraceCodec.CELL_COUNT || height < 2) {
            onResult(emptySet(), null, "marker_band_too_small")
            return
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(surface, android.graphics.Rect(0, 0, width, height), bitmap, { result ->
            if (result != PixelCopy.SUCCESS) {
                bitmap.recycle()
                onResult(emptySet(), null, "pixel_copy_$result")
                return@request
            }
            val marker = AssistantTextureTraceCodec.decode(bitmap)
            bitmap.recycle()
            val expected = expectedNonce.take(8).toLongOrNull(16)
            if (marker == null) onResult(emptySet(), null, "marker_not_decoded")
            else if (marker.noncePrefix != expected) onResult(emptySet(), null, "nonce_mismatch")
            else onResult(buildSet {
                if (marker.stages and 1 != 0) add("start_detected")
                if (marker.stages and 2 != 0) add("validation_or_rejection")
                if (marker.stages and 4 != 0) add("ready_generated")
                if (marker.stages and 8 != 0) add("copy_attempted")
            }, marker.stages ushr 4, null)
        }, Handler(surface.handler?.looper ?: android.os.Looper.getMainLooper()))
    }
}
