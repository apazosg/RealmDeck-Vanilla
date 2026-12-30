package app.gamenative.ui.screen.xserver

import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Window
import app.gamenative.BuildConfig
import app.gamenative.VanillaLaunchDiagnostics
import app.realmdeck.core.xserver.MobileHudDecodeFailure

internal class VanillaTouchDiagnostics(private val window: Window?) {
    enum class Type(val id: String, val warning: Boolean) {
        HUD_LOST("hud_lost", true), HUD_ACQUIRED("hud_acquired", false),
        SURFACE_CHANGED("surface_changed", false), FIRST_TOUCH("first_touch_without_hud", true),
    }

    data class SurfaceSize(val viewW: Int, val viewH: Int, val frameW: Int, val frameH: Int)
    data class Sample(
        val surface: SurfaceSize?, val xServerW: Int, val xServerH: Int,
        val projection: HudCaptureRegion?, val pixelCopyResult: Int?, val decodeFailure: MobileHudDecodeFailure,
    )
    data class Display(val windowW: Int, val windowH: Int, val screenW: Int, val screenH: Int, val orientation: Int)

    var mobileTouchActive = false
    private var latest: Sample? = null
    private var previousSurface: SurfaceSize? = null
    private var consecutiveMisses = 0
    private var lastSampleAt: Long? = null
    private var firstTouchReported = false

    fun observe(sample: Sample, hud: MobileContext?, previousHud: MobileContext?, now: Long) {
        latest = sample
        if (hud == null) consecutiveMisses++ else {
            consecutiveMisses = 0
            lastSampleAt = now
            if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.noteValidHudSample()
        }
        sample.surface?.let { surface ->
            if (previousSurface != null && previousSurface != surface) emit(Type.SURFACE_CHANGED, now, hud ?: previousHud)
            previousSurface = surface
        }
        if (hud != null && previousHud == null) {
            firstTouchReported = false
            emit(Type.HUD_ACQUIRED, now, hud, active = hud.enabled)
        } else if (hud == null && previousHud != null && now - previousHud.pointerSampleTimeMs > HUD_EXPIRY_MS) {
            emit(Type.HUD_LOST, now, previousHud, active = mobileTouchActive)
        }
    }

    fun firstTouchWithoutHud() {
        if (firstTouchReported) return
        firstTouchReported = true
        emit(Type.FIRST_TOUCH, SystemClock.uptimeMillis())
    }

    @Suppress("DEPRECATION") // Real display dimensions, including system decorations.
    private fun emit(type: Type, now: Long, hud: MobileContext? = null, active: Boolean = mobileTouchActive) {
        val send = reporter ?: return
        if (!limiter.allow(type, now)) return
        val decor = window?.decorView
        val metrics = DisplayMetrics().also { window?.windowManager?.defaultDisplay?.getRealMetrics(it) }
        val display = Display(decor?.width ?: 0, decor?.height ?: 0, metrics.widthPixels, metrics.heightPixels,
            decor?.resources?.configuration?.orientation ?: 0)
        send(type, snapshot(display, latest, consecutiveMisses, lastSampleAt?.let { now - it }, hud, active))
    }

    class RateLimiter(private val vanillaClient: Boolean) {
        private val lastReported = mutableMapOf<Type, Long>()

        @Synchronized
        fun allow(type: Type, now: Long): Boolean {
            if (!vanillaClient || lastReported[type]?.let { now - it < 10_000L } == true) return false
            lastReported[type] = now
            return true
        }
    }

    companion object {
        private val limiter = RateLimiter(BuildConfig.VANILLA_CLIENT)
        var reporter: ((Type, Map<String, Any>) -> Unit)? = null

        fun snapshot(display: Display, sample: Sample?, misses: Int, ageMs: Long?, hud: MobileContext?, active: Boolean): Map<String, Any> = buildMap {
            put("windowW", display.windowW); put("windowH", display.windowH)
            put("deviceScreenW", display.screenW); put("deviceScreenH", display.screenH); put("orientation", display.orientation)
            put("surfaceViewW", sample?.surface?.viewW ?: 0); put("surfaceViewH", sample?.surface?.viewH ?: 0)
            put("surfaceFrameW", sample?.surface?.frameW ?: 0); put("surfaceFrameH", sample?.surface?.frameH ?: 0)
            put("xServerW", sample?.xServerW ?: 0); put("xServerH", sample?.xServerH ?: 0)
            put("consecutiveMisses", misses)
            ageMs?.let { put("lastSampleAgeMs", it) }
            sample?.pixelCopyResult?.let { put("pixelCopyResult", it) }
            put("decodeFailure", (sample?.decodeFailure ?: MobileHudDecodeFailure.none).name)
            sample?.projection?.let {
                put("scale", it.scaleX); put("scaleY", it.scaleY); put("viewportTop", it.top); put("edge", it.edge)
                put("viewportSource", if (it.rendererViewport) "renderer_gl" else "centered_surface")
                put("regionL", it.left); put("regionT", it.regionTop); put("regionR", it.right); put("regionB", it.bottom)
            }
            put("mobileTouchActive", active)
            if (hud != null) {
                put("enabled", hud.enabled); put("profile", hud.profile); put("editing", hud.editing)
                put("panel", hud.panel); put("panelRight", hud.panelRight)
                put("stickX", hud.stickX); put("stickY", hud.stickY); put("stickSize", hud.stickSize)
                if (display.windowW > 0 && display.windowH > 0 && sample != null && sample.xServerW > 0 && sample.xServerH > 0) {
                    val viewport = StickGeometry.centeredViewport(display.windowW.toFloat(), display.windowH.toFloat(),
                        sample.xServerW.toFloat(), sample.xServerH.toFloat())
                    val geometryProfile = if (hud.profile == 4) 4 else -1
                    val stick = StickGeometry.stickGeometry(viewport, hud.stickX, hud.stickY, hud.stickSize, geometryProfile)
                    val covers = StickGeometry.panelCoversStick(hud.panel, hud.panelRight, geometryProfile, hud.stickX, viewport, stick)
                    put("visibleRadius", stick.radius); put("panelCovers", covers)
                    put("drawStick", StickGeometry.shouldDrawStick(covers, hud.editing, active = false, radius = stick.radius))
                }
            }
        }
    }
}
