package app.gamenative.ui.screen.xserver

import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Window
import androidx.compose.runtime.mutableStateOf
import app.gamenative.BuildConfig
import app.gamenative.VanillaLaunchDiagnostics
import app.realmdeck.core.xserver.MobileHudDecodeFailure

internal class VanillaTouchDiagnostics(private val window: Window?) {
    enum class Type(val id: String, val warning: Boolean) {
        HUD_LOST("hud_lost", true), HUD_ACQUIRED("hud_acquired", false),
        SURFACE_CHANGED("surface_changed", false), FIRST_TOUCH("first_touch_without_hud", true),
        FALLBACK("hud_fallback", true), RECOVERED("hud_recovered", false),
        MANUAL_FALLBACK("hud_manual_fallback", false),
    }

    data class SurfaceSize(val viewW: Int, val viewH: Int, val frameW: Int, val frameH: Int)
    data class RelayStats(val rect: HudRelay.Box?, val attempts: Int, val searchMs: Long, val failure: String?)
    data class Sample(
        val surface: SurfaceSize?, val xServerW: Int, val xServerH: Int,
        val projection: HudCaptureRegion?, val pixelCopyResult: Int?, val decodeFailure: MobileHudDecodeFailure,
        val pixelCopyMs: Long = 0L, val decodeMs: Long = 0L, val calibrateMs: Long = 0L,
        val sampleIntervalMs: Long? = null,
        val failureReason: String? = null,
        val pixelCopyExecuted: Boolean = false,
        val decodeExecuted: Boolean = false,
        val calibrationExecuted: Boolean = false,
        val worldMarker: Boolean = false,
        val projectedSignature: Boolean = false,
        val hudEvidence: String? = null,
        val relay: RelayStats? = null,
    )
    data class Display(val windowW: Int, val windowH: Int, val screenW: Int, val screenH: Int, val orientation: Int)

    var mobileTouchActive = false
    val fallback = HudFallback()

    class HudFallback {
        private val enabled = mutableStateOf(false)
        val active get() = enabled.value

        fun toggleManual() {
            enabled.value = !active
        }

        fun update(decoded: Boolean): Type? {
            if (!decoded || !active) return null
            enabled.value = false
            return Type.RECOVERED
        }
    }
    private var latest: Sample? = null
    private var previousSurface: SurfaceSize? = null
    private var consecutiveMisses = 0
    private var lastSampleAt: Long? = null
    private var firstTouchReported = false

    fun observe(sample: Sample, hud: MobileContext?, previousHud: MobileContext?, now: Long) {
        latest = sample
        if (BuildConfig.VANILLA_CLIENT) VanillaLaunchDiagnostics.touchSample(
            sample.failureReason ?: sample.decodeFailure.name,
            sample.pixelCopyMs.takeIf { sample.pixelCopyExecuted },
            sample.decodeMs.takeIf { sample.decodeExecuted },
            sample.calibrateMs.takeIf { sample.calibrationExecuted },
            sample.sampleIntervalMs)
        if (hud == null) consecutiveMisses++ else {
            consecutiveMisses = 0
            lastSampleAt = now
        }
        sample.surface?.let { surface ->
            if (previousSurface != null && previousSurface != surface) emit(Type.SURFACE_CHANGED, now, hud ?: previousHud)
            previousSurface = surface
        }
        fallback.update(hud != null)?.let {
            emit(it, now, hud, active = hud?.enabled ?: fallback.active)
        }
        if (hud != null && previousHud == null) {
            firstTouchReported = false
            emit(Type.HUD_ACQUIRED, now, hud, active = hud.enabled)
        } else if (hud == null && previousHud != null && vanillaHudExpired(lastSampleAt, now)) {
            emit(Type.HUD_LOST, now, previousHud, active = mobileTouchActive)
        }
    }

    fun toggleFallback() {
        fallback.toggleManual()
        emit(if (fallback.active) Type.FALLBACK else Type.MANUAL_FALLBACK,
            SystemClock.uptimeMillis(), active = fallback.active)
    }

    fun firstTouchWithoutHud() {
        if (firstTouchReported) return
        firstTouchReported = true
        emit(Type.FIRST_TOUCH, SystemClock.uptimeMillis())
    }

    @Suppress("DEPRECATION") // Real display dimensions, including system decorations.
    private fun emit(type: Type, now: Long, hud: MobileContext? = null, active: Boolean = mobileTouchActive) {
        if (!BuildConfig.VANILLA_CLIENT) return
        val send = reporter ?: return
        val launchId = VanillaLaunchDiagnostics.currentLaunchId() ?: return
        if (!limiter.allow(type, now, launchId)) return
        val decor = window?.decorView
        val metrics = DisplayMetrics().also { window?.windowManager?.defaultDisplay?.getRealMetrics(it) }
        val display = Display(decor?.width ?: 0, decor?.height ?: 0, metrics.widthPixels, metrics.heightPixels,
            decor?.resources?.configuration?.orientation ?: 0)
        val data = snapshot(display, latest, consecutiveMisses, lastSampleAt?.let { now - it }, hud, active,
            includeHudEvidence = type == Type.FIRST_TOUCH || type == Type.FALLBACK)
        send(type, data + ("launch_id" to launchId))
    }

    class RateLimiter(private val vanillaClient: Boolean) {
        private val lastReported = mutableMapOf<Type, Long>()
        private var currentLaunch: String? = null
        private var acquireAt: Long? = null
        private var lostReported = false

        @Synchronized
        fun allow(type: Type, now: Long, launchId: String? = null): Boolean {
            if (!vanillaClient) return false
            if (currentLaunch != launchId) {
                currentLaunch = launchId
                lastReported.remove(Type.FALLBACK)
                acquireAt = null
                lostReported = false
            }
            if (type == Type.HUD_ACQUIRED) {
                lastReported.remove(Type.FALLBACK)
                val previous = acquireAt
                if (previous != null && !lostReported && now - previous <= 30_000L) return false
                acquireAt = now
                lostReported = false
                return true
            }
            if (lastReported[type]?.let { type == Type.FALLBACK || now - it < 10_000L } == true) return false
            lastReported[type] = now
            if (type == Type.HUD_LOST) lostReported = true
            return true
        }
    }

    companion object {
        private val limiter = RateLimiter(BuildConfig.VANILLA_CLIENT)
        var reporter: ((Type, Map<String, Any>) -> Unit)? = null

        fun snapshot(
            display: Display,
            sample: Sample?,
            misses: Int,
            ageMs: Long?,
            hud: MobileContext?,
            active: Boolean,
            includeHudEvidence: Boolean = false,
        ): Map<String, Any> = buildMap {
            put("windowW", display.windowW); put("windowH", display.windowH)
            put("deviceScreenW", display.screenW); put("deviceScreenH", display.screenH); put("orientation", display.orientation)
            put("surfaceViewW", sample?.surface?.viewW ?: 0); put("surfaceViewH", sample?.surface?.viewH ?: 0)
            put("surfaceFrameW", sample?.surface?.frameW ?: 0); put("surfaceFrameH", sample?.surface?.frameH ?: 0)
            put("xServerW", sample?.xServerW ?: 0); put("xServerH", sample?.xServerH ?: 0)
            put("consecutiveMisses", misses)
            ageMs?.let { put("lastSampleAgeMs", it) }
            sample?.pixelCopyResult?.let { put("pixelCopyResult", it) }
            put("decodeFailure", (sample?.decodeFailure ?: MobileHudDecodeFailure.none).name)
            sample?.failureReason?.let { put("failureReason", it) }
            sample?.relay?.let { relay ->
                put("hudProtocol", if (relay.rect == null && sample.failureReason == null && hud != null) "legacy" else "v2")
                put("relayGrid", "${HudRelay.COLUMNS}x${HudRelay.ROWS}")
                put("relayAcquiredBySearch", relay.rect != null)
                put("relaySearchAttempts", relay.attempts)
                put("relaySearchMs", relay.searchMs)
                relay.failure?.let { put("relayFailure", it) }
                relay.rect?.let { box ->
                    put("relayRect", "${box.left},${box.top},${box.right},${box.bottom}")
                    put("relayCellX", (box.right - box.left).toDouble() / HudRelay.COLUMNS)
                    put("relayCellY", (box.bottom - box.top).toDouble() / HudRelay.ROWS)
                }
            }
            if (includeHudEvidence) sample?.hudEvidence?.let { put("hudEvidence", it) }
            put("pixelCopyMs", sample?.pixelCopyMs ?: 0L); put("decodeMs", sample?.decodeMs ?: 0L)
            put("calibrateMs", sample?.calibrateMs ?: 0L); put("sampleIntervalMs", sample?.sampleIntervalMs ?: 0L)
            put("pixelCopyExecuted", sample?.pixelCopyExecuted ?: false)
            put("decodeExecuted", sample?.decodeExecuted ?: false)
            put("calibrationExecuted", sample?.calibrationExecuted ?: false)
            if (sample?.calibrationExecuted == true && hud == null) {
                put("worldMarker", sample.worldMarker)
                put("projectedSignature", sample.projectedSignature)
            }
            sample?.projection?.let {
                put("scale", it.scaleX); put("scaleY", it.scaleY); put("viewportTop", it.top); put("edge", it.edge)
                put("viewportSource", it.viewportSource)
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
