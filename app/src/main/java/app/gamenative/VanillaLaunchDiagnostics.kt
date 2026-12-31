package app.gamenative

import com.winlator.core.envvars.EnvVars
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture
import org.json.JSONObject

/** Vanilla-only launch breadcrumbs and one-shot pre-world launch outcomes. */
internal object VanillaLaunchDiagnostics {
    interface Reporter {
        fun breadcrumb(phase: String)
        fun breadcrumb(phase: String, launchId: String?) = breadcrumb(phase)
        fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>)
        fun captureGraphics(event: String, signature: String, data: Map<String, Any>) = Unit
        fun capturePerf(data: Map<String, Any>) = Unit
    }

    @Volatile
    internal var reporter: Reporter? = null

    private val lock = Any()
    private var active = false
    private var launchFailureReported = false
    private var startedAt = 0L
    private var launchId = ""
    private var phase = "idle"
    private var status = ""
    private val extras = linkedMapOf<String, Any>()
    private const val MAX_FAILURE_SOURCES_BYTES = 64 * 1024
    private const val LOGCAT_BYTES = 24 * 1024
    private var launchLog = LogTail(MAX_FAILURE_SOURCES_BYTES)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "vanilla-launch-diagnostics").apply { isDaemon = true } }
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "vanilla-launch-timer").apply { isDaemon = true } }
    private var generation = 0L
    private var guestCaptureId = 0L
    private var guestPid: Int? = null
    private var guestDriver: File? = null
    private var mappedDriver: String? = null
    private var firstFrameAt: Long? = null
    private val firstFrameSeen get() = firstFrameAt != null
    private var exiting = false
    private var pendingDegradation = false
    private var graphicsLogcatProcess: Process? = null
    private var graphicsReaderStartingGeneration: Long? = null
    private val graphicsLog = LogTail(LOGCAT_BYTES)
    private val graphicsDedup = mutableSetOf<String>()
    private var gameWindowMappedAt = 0L
    private val mappedWindowIds = mutableSetOf<Int>()
    private var lastFrameAt = 0L
    private var rendererFrames = 0L
    private var windowUpdates = 0L
    private var framesSource = "window"
    private var lastValidHudSampleAt: Long? = null
    private var lastHudAdvanceAt: Long? = null
    private var hudAdvance = 0L
    private var hudFrees = 0L
    private var hudRecalibrations = 0L
    private var sampledRendererFrames = 0L
    private var sampledWindowUpdates = 0L
    private var rendererDelta = 0L
    private var windowDelta = 0L
    private var lowFpsSince = -1L
    private var recentFps = 0.0
    private var lastWatchdogAt = 0L
    private var eligibleSince = 0L
    private var suspended = false
    private var lowFpsHadFrames = false
    private val fpsSamples = ArrayDeque<Double>()
    private val rendererDeltaSamples = ArrayDeque<Long>()
    private val windowDeltaSamples = ArrayDeque<Long>()
    @Volatile private var foreground = true
    internal var clockMillis: () -> Long = { System.nanoTime() / 1_000_000L }
    private val graphicsWatchdog = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "vanilla-graphics-watchdog").apply { isDaemon = true } }
    private var watchdogTask: ScheduledFuture<*>? = null
    private const val HUD_GRACE_MS = 10_000L
    private const val PERF_HUD_FRESH_MS = 250L
    private var perfStartedAt: Long? = null
    private var perfLastAt = 0L
    private var perfLastRendererFrames = 0L
    private var perfLastWindowUpdates = 0L
    private val perfRendererSamples = ArrayDeque<Long>()
    private val perfWindowSamples = ArrayDeque<Long>()
    private val perfFpsSamples = ArrayDeque<Double>()
    private var perfRendererStart = 0L
    private var perfWindowStart = 0L
    private var perfTotalFrames = 0L
    private var perfActiveDuration = 0L
    private var perfSampleCount = 0
    private val perfHistogram = sortedMapOf<Double, Int>()
    private val touchFailures = sortedMapOf<String, Int>()
    private val touchTimingTotals = LongArray(4)
    private val touchTimingMax = LongArray(4)
    private val touchTimingCounts = LongArray(4)
    private var calibrationCount = 0L
    private var perfMin = Double.POSITIVE_INFINITY
    private var perfHudAcquired = false
    private var perfHudActiveMs = 0L
    private var perfHudMissingMs = 0L
    private var perfHudPendingActiveMs = 0L
    private var perfHudPendingMissingMs = 0L
    private var perfHudCursor = 0L
    private var perfHudValidUntil = 0L
    private var perfFinishedGeneration = -1L

    internal interface GuestCapture {
        fun line(line: String)
        fun started(pid: Int)
        fun terminated(status: Int)
    }

    internal fun begin(data: Map<String, Any>) = synchronized(lock) {
        active = true
        launchFailureReported = false
        startedAt = now()
        launchId = UUID.randomUUID().toString().take(8)
        generation++
        watchdogTask?.cancel(false)
        stopGraphicsReaderLocked()
        firstFrameAt = null
        exiting = false
        pendingDegradation = false
        gameWindowMappedAt = 0L
        mappedWindowIds.clear()
        lastFrameAt = 0L
        rendererFrames = 0L
        windowUpdates = 0L
        framesSource = "window"
        lastValidHudSampleAt = null
        lastHudAdvanceAt = null
        hudAdvance = 0L
        hudFrees = 0L
        hudRecalibrations = 0L
        sampledRendererFrames = 0L
        sampledWindowUpdates = 0L
        rendererDelta = 0L
        windowDelta = 0L
        lowFpsSince = -1L
        recentFps = 0.0
        lastWatchdogAt = 0L
        eligibleSince = startedAt
        suspended = false
        lowFpsHadFrames = false
        fpsSamples.clear()
        rendererDeltaSamples.clear()
        windowDeltaSamples.clear()
        perfStartedAt = null
        perfLastAt = 0L
        perfLastRendererFrames = 0L
        perfLastWindowUpdates = 0L
        perfRendererSamples.clear()
        perfWindowSamples.clear()
        perfFpsSamples.clear()
        perfRendererStart = 0L
        perfWindowStart = 0L
        perfTotalFrames = 0L
        perfActiveDuration = 0L
        perfSampleCount = 0
        perfHistogram.clear()
        touchFailures.clear()
        touchTimingTotals.fill(0L)
        touchTimingMax.fill(0L)
        touchTimingCounts.fill(0L)
        calibrationCount = 0L
        perfMin = Double.POSITIVE_INFINITY
        perfHudAcquired = false
        perfHudActiveMs = 0L
        perfHudMissingMs = 0L
        perfHudPendingActiveMs = 0L
        perfHudPendingMissingMs = 0L
        perfHudCursor = 0L
        perfHudValidUntil = 0L
        perfFinishedGeneration = -1L
        graphicsDedup.clear()
        graphicsLog.clear()
        guestPid = null
        guestDriver = null
        mappedDriver = null
        phase = "launch_requested"
        status = ""
        extras.clear()
        extras.putAll(data)
        launchLog = LogTail(MAX_FAILURE_SOURCES_BYTES)
        reporter?.breadcrumb(phase, launchId)
    }

    internal fun breadcrumb(nextPhase: String, currentStatus: String? = null) = synchronized(lock) {
        if (!launchPendingLocked()) return@synchronized
        phase = nextPhase
        if (currentStatus != null) status = currentStatus
        reporter?.breadcrumb(nextPhase, launchId)
    }

    internal fun update(data: Map<String, Any>) = synchronized(lock) {
        if (launchPendingLocked()) extras.putAll(data)
    }

    @JvmStatic
    fun prepareGuest(env: EnvVars, appFiles: File): GuestCapture? {
        val snapshot = linkedMapOf<String, Any>()
        for (key in env) {
            if (key !in ENV_ALLOWLIST && !key.startsWith("MESA_") && !key.startsWith("WRAPPER_")) continue
            val value = env.get(key)
            if (value.isNotBlank()) snapshot[key] = safeEnvValue(key, value, appFiles)
        }
        val requestedPath = env.get("ADRENOTOOLS_DRIVER_PATH")
        val driver = containedDriverDirectory(requestedPath, appFiles)
        synchronized(lock) {
            if (!launchPendingLocked() || exiting || guestPid != null) return null
            extras.putAll(snapshot)
            extras["adrenotools_driver_candidate"] = driver != null
            guestDriver = driver
            val session = generation
            val captureId = ++guestCaptureId
            return object : GuestCapture {
                override fun line(line: String) = synchronized(lock) {
                    if (active && !exiting && session == generation && captureId == guestCaptureId) {
                        launchLog.add(redactGuestLine(line).trimEnd())
                        detectGraphics(line, "guest")
                    }
                }

                override fun started(pid: Int) = synchronized(lock) {
                    if (!active || exiting || session != generation || captureId != guestCaptureId || guestPid != null) return@synchronized
                    guestPid = pid
                    startWatchdog(session)
                    startGraphicsReader(session)
                    if (driver != null) for (delay in listOf(100L, 400L, 1200L, 3000L, 6000L)) {
                        timer.schedule({
                            if (synchronized(lock) { !active || session != generation || mappedDriver != null }) return@schedule
                            val mapped = readMappedDriver(pid, driver) ?: return@schedule
                            synchronized(lock) { if (session == generation && active) mappedDriver = mapped }
                        }, delay, TimeUnit.MILLISECONDS)
                    }
                }

                override fun terminated(status: Int) = synchronized(lock) {
                    if (!active || session != generation || captureId != guestCaptureId) return@synchronized
                    finishPerfLocked()
                    emitPendingDegradationLocked()
                    if (launchPendingLocked() && status == -1)
                        capture(IllegalStateException("guest exec failed"), "launch_failed", status)
                    else if (active && !exiting && !launchFailureReported && status != -1)
                        capture(null, "launch_returned_to_launcher", status)
                    if (pendingDegradation) {
                        pendingDegradation = false
                        capture(null, "graphics_degraded_exit", status)
                    }
                    active = false
                    stopGraphicsReaderLocked()
                    watchdogTask?.cancel(false)
                }
            }
        }
    }

    private fun launchPendingLocked() = active && !firstFrameSeen && !launchFailureReported

    internal fun isPending(): Boolean = synchronized(lock) { launchPendingLocked() }

    internal fun dismiss() = synchronized(lock) {
        finishPerfLocked()
        active = false
        stopGraphicsReaderLocked()
        watchdogTask?.cancel(false)
    }

    internal fun preparationFailed(error: Throwable) = synchronized(lock) {
        if (!launchPendingLocked()) return@synchronized
        launchFailureReported = true
        capture(error, "launch_failed", null)
    }

    internal fun gameWindowMapped(windowId: Int) = synchronized(lock) {
        val wasUnmapped = mappedWindowIds.isEmpty()
        if (active && mappedWindowIds.add(windowId)) {
            if (!firstFrameSeen && gameWindowMappedAt == 0L) gameWindowMappedAt = now()
            if (wasUnmapped) resetPerfIntervalLocked()
        }
    }

    internal fun gameWindowUnmapped(windowId: Int) = synchronized(lock) {
        if (mappedWindowIds.remove(windowId) && mappedWindowIds.isEmpty()) {
            gameWindowMappedAt = 0L
            resetPerfIntervalLocked()
        }
    }

    internal fun frameUpdate() = synchronized(lock) {
        if (!active || exiting) return@synchronized
        val at = now()
        if (foreground && !suspended) {
            windowUpdates++
            framesSource = "window"
            recordFrameLocked(at)
        }
    }

    internal fun rendererFrameUpdate() = synchronized(lock) {
        if (!active || exiting || !foreground || suspended || mappedWindowIds.isEmpty()) return@synchronized
        rendererFrames++
    }

    @JvmStatic
    fun currentLaunchId(): String? = synchronized(lock) { launchId.takeIf { active && BuildConfig.VANILLA_CLIENT } }

    internal fun noteValidHudSample(advanced: Boolean) = synchronized(lock) {
        if (!active || exiting || !foreground || suspended || mappedWindowIds.isEmpty()) return@synchronized
        val at = now()
        lastValidHudSampleAt = at
        if (advanced) { hudAdvance++; lastHudAdvanceAt = at }
        if (perfStartedAt != null && perfFinishedGeneration != generation) {
            advancePerfHudLocked(at)
            perfHudAcquired = true
            perfHudValidUntil = at + PERF_HUD_FRESH_MS
        }
    }

    internal fun touchSample(failure: String, pixelCopyMs: Long?, decodeMs: Long?, calibrateMs: Long?, sampleIntervalMs: Long?) = synchronized(lock) {
        if (!BuildConfig.VANILLA_CLIENT || !active) return@synchronized
        if (failure != "none") touchFailures[failure] = (touchFailures[failure] ?: 0) + 1
        val values = arrayOf(pixelCopyMs, decodeMs, calibrateMs, sampleIntervalMs)
        values.forEachIndexed { index, value ->
            if (value != null) {
                touchTimingTotals[index] += value
                touchTimingMax[index] = maxOf(touchTimingMax[index], value)
                touchTimingCounts[index]++
            }
        }
        if (calibrateMs != null) { calibrationCount++; hudRecalibrations++ }
    }

    private fun hudAliveLocked(at: Long): Boolean = lastHudAdvanceAt?.let { at - it in 0L..HUD_GRACE_MS } == true

    internal fun noteHudFreed() = synchronized(lock) { if (BuildConfig.VANILLA_CLIENT && active) hudFrees++ }

    private fun recordFrameLocked(at: Long) {
        if (!firstFrameSeen) {
            val launchWasPending = launchPendingLocked()
            firstFrameAt = at
            if (launchWasPending) reporter?.breadcrumb("first_frame", launchId)
        }
        lastFrameAt = at
        if (BuildConfig.VANILLA_CLIENT && perfStartedAt == null &&
            perfFinishedGeneration != generation && mappedWindowIds.isNotEmpty()
        ) startPerfLocked(at)
    }

    internal fun setForeground(value: Boolean) = synchronized(lock) {
        if (foreground != value) { resetWatchdogBaselineLocked(); resetPerfIntervalLocked() }
        foreground = value
    }
    internal fun markExitRequested() = synchronized(lock) {
        finishPerfLocked()
        emitPendingDegradationLocked()
        exiting = true
        stopGraphicsReaderLocked()
        watchdogTask?.cancel(false)
    }

    @JvmStatic
    fun setSuspended(value: Boolean) = synchronized(lock) {
        if (suspended != value) { resetWatchdogBaselineLocked(); resetPerfIntervalLocked() }
        suspended = value
    }

    private fun startWatchdog(session: Long) {
        watchdogTask?.cancel(false)
        resetWatchdogBaselineLocked()
        watchdogTask = graphicsWatchdog.scheduleWithFixedDelay({ synchronized(lock) {
            if (!active || session != generation || !foreground || exiting) return@synchronized
            watchdogTickLocked(now())
        } }, 2, 2, TimeUnit.SECONDS)
    }

    internal fun watchdogTick() = synchronized(lock) { watchdogTickLocked(now()) }

    private fun startPerfLocked(at: Long) {
        perfStartedAt = at
        perfLastAt = at
        perfLastRendererFrames = rendererFrames
        perfLastWindowUpdates = windowUpdates
        perfRendererStart = rendererFrames
        perfWindowStart = windowUpdates
        perfHudCursor = at
        perfHudValidUntil = lastValidHudSampleAt?.plus(PERF_HUD_FRESH_MS) ?: at
        perfHudAcquired = perfHudValidUntil > at
    }

    private fun perfTickLocked(at: Long) {
        if (perfStartedAt == null || perfFinishedGeneration == generation || !active || exiting ||
            !foreground || suspended || mappedWindowIds.isEmpty()
        ) return
        val elapsed = at - perfLastAt
        if (elapsed <= 0L) return
        advancePerfHudLocked(at)
        val rendererDelta = (rendererFrames - perfLastRendererFrames).coerceAtLeast(0L)
        val windowDelta = (windowUpdates - perfLastWindowUpdates).coerceAtLeast(0L)
        val delta = windowDelta
        perfTotalFrames += delta
        val fps = delta * 1_000.0 / elapsed
        if (perfRendererSamples.size == 30) perfRendererSamples.removeFirst()
        if (perfWindowSamples.size == 30) perfWindowSamples.removeFirst()
        if (perfFpsSamples.size == 30) perfFpsSamples.removeFirst()
        perfRendererSamples.addLast(rendererDelta)
        perfWindowSamples.addLast(windowDelta)
        perfFpsSamples.addLast(fps)
        perfSampleCount++
        perfMin = minOf(perfMin, fps)
        perfHistogram[fps] = (perfHistogram[fps] ?: 0) + 1
        perfActiveDuration += elapsed
        perfHudActiveMs += perfHudPendingActiveMs
        perfHudMissingMs += perfHudPendingMissingMs
        perfHudPendingActiveMs = 0L
        perfHudPendingMissingMs = 0L
        perfLastAt = at
        perfLastRendererFrames = rendererFrames
        perfLastWindowUpdates = windowUpdates
    }

    private fun finishPerfLocked() {
        if (perfFinishedGeneration == generation) return
        perfFinishedGeneration = generation
        if (perfActiveDuration < 60_000L || perfSampleCount < 30) return
        val reporterSnapshot = reporter ?: return
        val count = perfSampleCount
        val target = kotlin.math.ceil(count * 0.1).toInt().coerceAtLeast(1)
        var accumulated = 0
        var p10 = 0.0
        for ((fps, frequency) in perfHistogram) {
            accumulated += frequency
            if (accumulated >= target) { p10 = fps; break }
        }
        val contextKeys = setOf("model", "container_driver", "container_resolution", "display_renderer", "screen_size", "render_scale_percent")
        val data = LinkedHashMap<String, Any>()
        for (key in contextKeys) extras[key]?.let { data[key] = it }
        extras["renderer"]?.let { data["gpu_renderer"] = it }
        data["active_duration_ms"] = perfActiveDuration
        data["launch_id"] = launchId
        data["sample_count"] = count
        data["fps_avg"] = perfTotalFrames * 1_000.0 / perfActiveDuration
        data["fps_p10"] = p10
        data["fps_min"] = perfMin
        data["frames_source"] = "window"
        data["hud_acquired"] = perfHudAcquired
        data["hud_active_ms"] = perfHudActiveMs
        data["hud_missing_ms"] = perfHudMissingMs
        data["renderer_delta"] = (rendererFrames - perfRendererStart).coerceAtLeast(0L)
        data["window_delta"] = (windowUpdates - perfWindowStart).coerceAtLeast(0L)
        data["hud_last_sample_age_ms"] = lastValidHudSampleAt?.let { (now() - it).coerceAtLeast(0L) } ?: -1L
        data["hud_advance"] = hudAdvance
        data["hud_frozen_ms"] = lastHudAdvanceAt?.let { (now() - it).coerceAtLeast(0L) } ?: -1L
        data["hud_frees"] = hudFrees
        data["hud_recalibrations"] = hudRecalibrations
        val timingNames = listOf("pixelCopy", "decode", "calibrate", "sampleInterval")
        timingNames.forEachIndexed { index, name ->
            data["${name}_avg_ms"] = if (touchTimingCounts[index] == 0L) -1.0 else touchTimingTotals[index].toDouble() / touchTimingCounts[index]
            data["${name}_max_ms"] = if (touchTimingCounts[index] == 0L) -1L else touchTimingMax[index]
            data["${name}_count"] = touchTimingCounts[index]
        }
        data["calibration_count"] = calibrationCount
        data["touch_failure_dist"] = touchFailures.toMap()
        data["renderer_delta_samples"] = perfRendererSamples.toList()
        data["window_delta_samples"] = perfWindowSamples.toList()
        data["fps_samples"] = perfFpsSamples.toList()
        data["release"] = "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
        data["build"] = BuildConfig.VERSION_CODE
        io.execute { reporterSnapshot.capturePerf(data) }
    }

    private fun resetPerfIntervalLocked() {
        if (perfStartedAt == null) return
        val at = now()
        perfHudPendingActiveMs = 0L
        perfHudPendingMissingMs = 0L
        perfHudCursor = at
        perfLastAt = at
        perfLastRendererFrames = rendererFrames
        perfLastWindowUpdates = windowUpdates
    }

    private fun advancePerfHudLocked(at: Long) {
        if (at <= perfHudCursor) return
        val activeUntil = perfHudValidUntil.coerceIn(perfHudCursor, at)
        perfHudPendingActiveMs += activeUntil - perfHudCursor
        perfHudPendingMissingMs += at - activeUntil
        perfHudCursor = at
    }

    private fun watchdogTickLocked(at: Long) {
        perfTickLocked(at)
        if (!active || !foreground || suspended || exiting) return
        val elapsed = if (lastWatchdogAt == 0L) 2_000L else (at - lastWatchdogAt).coerceAtLeast(0L)
        if (elapsed == 0L) return
        lastWatchdogAt = at
        rendererDelta = rendererFrames - sampledRendererFrames
        windowDelta = windowUpdates - sampledWindowUpdates
        sampledRendererFrames = rendererFrames
        sampledWindowUpdates = windowUpdates
        recentFps = windowDelta * 1_000.0 / elapsed
        if (fpsSamples.size == 10) fpsSamples.removeFirst()
        if (rendererDeltaSamples.size == 10) rendererDeltaSamples.removeFirst()
        if (windowDeltaSamples.size == 10) windowDeltaSamples.removeFirst()
        fpsSamples.addLast(recentFps)
        rendererDeltaSamples.addLast(rendererDelta)
        windowDeltaSamples.addLast(windowDelta)
        val firstFrame = firstFrameAt
        val hudAlive = hudAliveLocked(at)
        if (firstFrame != null) {
            val age = at - maxOf(lastFrameAt, firstFrame, eligibleSince)
            if (!hudAlive && age >= 15_000L) {
                pendingDegradation = false
                reportGraphicsLocked("graphics_stall", "last_frame_age", "$age ms without updates", "graphics_stall")
                return
            }
            if (!hudAlive && recentFps < 5.0) {
                if (lowFpsSince < 0L) lowFpsSince = maxOf(firstFrame, eligibleSince, at - elapsed)
                lowFpsHadFrames = lowFpsHadFrames || windowDelta > 0 || rendererDelta > 0
                val key = "graphics_severe_degradation|low_fps|${extras["game"] ?: extras["app_id"] ?: "wow"}"
                if (lowFpsHadFrames && key !in graphicsDedup) {
                    pendingDegradation = true
                    if (at - lowFpsSince >= 20_000L) reportGraphicsLocked("graphics_severe_degradation", "low_fps", "<5fps sustained 20s", "graphics_severe_degradation")
                }
            } else { lowFpsSince = -1L; lowFpsHadFrames = false; pendingDegradation = false }
        }
        val mappedAge = at - maxOf(gameWindowMappedAt, eligibleSince)
        if (!firstFrameSeen && mappedWindowIds.isNotEmpty() && mappedAge >= 60_000L && hudAlive) {
            firstFrameAt = at
            reporter?.breadcrumb("first_frame/hud_alive", launchId)
        } else if (!firstFrameSeen && mappedWindowIds.isNotEmpty() && mappedAge >= 60_000L)
            reportGraphicsLocked("graphics_first_frame_timeout", "mapped_window_age", "$mappedAge ms mapped without updates", "graphics_first_frame_timeout")
    }

    private fun startGraphicsReader(session: Long) {
        val since = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        Thread({
            synchronized(lock) {
                if (!active || exiting || session != generation || graphicsLogcatProcess != null || graphicsReaderStartingGeneration != null) return@Thread
                graphicsReaderStartingGeneration = session
            }
            val process = runCatching { ProcessBuilder("logcat", "-v", "epoch", "-T", since, "--uid", android.os.Process.myUid().toString()).redirectErrorStream(true).start() }.getOrNull()
            if (process == null) {
                synchronized(lock) { if (graphicsReaderStartingGeneration == session) graphicsReaderStartingGeneration = null }
                return@Thread
            }
            synchronized(lock) {
                if (!active || exiting || session != generation || graphicsReaderStartingGeneration != session || graphicsLogcatProcess != null) { process.destroyForcibly(); return@Thread }
                graphicsReaderStartingGeneration = null
                graphicsLogcatProcess = process
            }
            runCatching { process.inputStream.bufferedReader().useLines { lines -> lines.forEach { line ->
                synchronized(lock) {
                    if (session == generation && active && !exiting && graphicsLogcatProcess === process) {
                        val signature = graphicsSignature(line)
                        if (signature != null || GRAPHICS_LOG_PATTERN.containsMatchIn(line)) graphicsLog.add(redactGuestLine(line))
                        if (signature != null) reportGraphicsLocked(signature, "logcat", line, "graphics_driver_error")
                    }
                }
            } } }
            synchronized(lock) { if (graphicsLogcatProcess === process) graphicsLogcatProcess = null }
        }, "vanilla-graphics-logcat-launch").apply { isDaemon = true; start() }
    }

    private fun stopGraphicsReaderLocked() {
        graphicsLogcatProcess?.destroyForcibly()
        graphicsLogcatProcess = null
        graphicsReaderStartingGeneration = null
    }

    private fun detectGraphics(line: String, source: String) {
        val signature = graphicsSignature(line) ?: return
        reportGraphicsLocked(signature, source, line, "graphics_driver_error")
    }

    internal fun graphicsSignature(line: String): String? =
        GRAPHICS_SIGNATURES.firstOrNull { (_, pattern) -> pattern.containsMatchIn(line) }?.first

    private fun reportGraphicsLocked(signature: String, source: String, trigger: String, event: String) {
        val key = "$event|$signature|${extras["game"] ?: extras["app_id"] ?: "wow"}"
        if (!graphicsDedup.add(key)) return
        val data = LinkedHashMap(extras)
        data["signature"] = signature
        data["launch_id"] = launchId
        data["graphics.event"] = event
        data["frames_source"] = framesSource
        data["renderer_frames"] = rendererFrames
        data["window_updates"] = windowUpdates
        data["trigger_source"] = source
        data["trigger_line"] = redactGuestLine(trigger)
        data["last_frame_age_ms"] = if (lastFrameAt == 0L) -1L else now() - lastFrameAt
        data["session_duration_ms"] = now() - startedAt
        data["fps_recent"] = recentFpsLocked()
        data["fps_samples"] = fpsSamples.toList()
        data["renderer_delta_samples"] = rendererDeltaSamples.toList()
        data["window_delta_samples"] = windowDeltaSamples.toList()
        data["perf_sample_count"] = perfSampleCount
        data["perf_active_duration_ms"] = perfActiveDuration
        data["perf_frames_source"] = "window"
        data["renderer_delta"] = rendererDelta
        data["window_delta"] = windowDelta
        data["hud_last_sample_age_ms"] = lastValidHudSampleAt?.let { (now() - it).coerceAtLeast(0L) } ?: -1L
        data["hud_advance"] = hudAdvance
        data["hud_frozen_ms"] = lastHudAdvanceAt?.let { (now() - it).coerceAtLeast(0L) } ?: -1L
        data["hud_frees"] = hudFrees
        data["hud_recalibrations"] = hudRecalibrations
        val currentReporter = reporter ?: return
        val driver = guestDriver
        val mapped = mappedDriver
        val pid = guestPid
        val guest = launchLog.toString()
        data["graphics_log"] = boundedGraphicsLog(guest, readGraphicsLogcat())
        io.execute {
            if (driver != null) {
                val hashes = driver.listFiles().orEmpty().filter { it.name.endsWith(".so") }.take(16)
                    .mapNotNull { file -> runCatching { if (file.canonicalFile.parentFile == driver && file.isFile) file.name to sha256(file) else null }.getOrNull() }.toMap()
                if (hashes.isNotEmpty()) data["adrenotools_driver_sha256"] = hashes
                val metadata = readDriverMetadata(driver)
                if (metadata.isNotEmpty()) data["adrenotools_metadata"] = metadata
                data["adrenotools_driver_load"] = mapped ?: pid?.let { readMappedDriver(it, driver) } ?: "not_observed"
            }
            if (pid != null) data["guest_pid"] = pid
            currentReporter.captureGraphics(event, signature, data)
        }
        if (event == "graphics_severe_degradation" || event == "graphics_degraded_exit") pendingDegradation = false
    }

    private fun now() = clockMillis()

    private fun boundedGraphicsLog(guest: String, logcat: String): String {
        val headers = "--- guest output ---\n\n--- filtered UID logcat ---\n"
        val headerBytes = headers.toByteArray(Charsets.UTF_8).size
        val cat = boundedUtf8(logcat, LOGCAT_BYTES)
        val guestBudget = (MAX_FAILURE_SOURCES_BYTES - headerBytes - cat.toByteArray(Charsets.UTF_8).size - 1).coerceAtLeast(0)
        return "--- guest output ---\n${boundedUtf8(guest, guestBudget)}\n--- filtered UID logcat ---\n$cat"
    }

    private fun resetWatchdogBaselineLocked() {
        sampledRendererFrames = rendererFrames
        sampledWindowUpdates = windowUpdates
        lowFpsSince = -1L
        lowFpsHadFrames = false
        // Pausing resets the sampling interval, not evidence of unreported degradation.
        eligibleSince = now()
        lastWatchdogAt = eligibleSince
    }

    private fun emitPendingDegradationLocked() {
        if (!pendingDegradation) return
        if (hudAliveLocked(now())) {
            pendingDegradation = false
            return
        }
        reportGraphicsLocked("graphics_degraded_exit", "watchdog", "degraded graphics before exit", "graphics_degraded_exit")
    }

    private fun recentFpsLocked(): Double {
        val age = now() - lastFrameAt
        if (age < 0L || age >= 4_000L) return 0.0
        return recentFps
    }

    private fun redactGuestLine(line: String): String {
        if (!line.contains("hook_impl", true) || !line.contains("loading custom driver", true)) return redact(line)
        val path = Regex("(?i)(?:[a-z]:\\\\|/)[^\\s\"']+").find(line)?.value ?: return redact(line)
        val basename = path.substringAfterLast('/').substringAfterLast('\\')
        return redact(line.replace(path, basename))
    }

    internal fun returned(exitStatus: Int? = null) = synchronized(lock) {
        finishPerfLocked()
        if (exiting || launchFailureReported || !active) return@synchronized
        if (!firstFrameSeen && !launchPendingLocked()) return@synchronized
        launchFailureReported = true
        capture(null, "launch_returned_to_launcher", exitStatus)
    }

    private fun capture(error: Throwable?, event: String, exitStatus: Int?) {
        val data = LinkedHashMap(extras)
        data["elapsed_ms"] = (now() - startedAt).coerceAtLeast(0L)
        data["session_duration_ms"] = (now() - startedAt).coerceAtLeast(0L)
        data["last_frame_age_ms"] = if (lastFrameAt == 0L) -1L else now() - lastFrameAt
        data["hud_last_sample_age_ms"] = lastValidHudSampleAt?.let { (now() - it).coerceAtLeast(0L) } ?: -1L
        data["fps_recent"] = recentFpsLocked()
        data["launch_id"] = launchId
        data["frames_source"] = framesSource
        data["renderer_frames"] = rendererFrames
        data["window_updates"] = windowUpdates
        data["fps_samples"] = fpsSamples.toList()
        data["renderer_delta_samples"] = rendererDeltaSamples.toList()
        data["window_delta_samples"] = windowDeltaSamples.toList()
        data["hud_advance"] = hudAdvance
        data["hud_frozen_ms"] = lastHudAdvanceAt?.let { (now() - it).coerceAtLeast(0L) } ?: -1L
        data["hud_frees"] = hudFrees
        data["hud_recalibrations"] = hudRecalibrations
        data["perf_sample_count"] = perfSampleCount
        data["perf_active_duration_ms"] = perfActiveDuration
        data["last_phase"] = phase
        if (status.isNotBlank()) data["last_status"] = status
        if (exitStatus != null) data["guest_exit_status"] = exitStatus
        if (exitStatus != null && exitStatus in 129..192) data["guest_signal"] = exitStatus - 128
        val currentReporter = reporter
        if (currentReporter == null) return
        val capturedLog = launchLog.toString()
        val logcat = readGraphicsLogcat()
        val pid = guestPid
        val driver = guestDriver
        val mapped = mappedDriver
        io.execute {
            val failureData = LinkedHashMap(data)
            if (driver != null) {
                val hashes = driver.listFiles().orEmpty().filter { it.name.endsWith(".so") }.take(16)
                    .mapNotNull { file -> runCatching {
                        if (file.canonicalFile.parentFile == driver && file.isFile) file.name to sha256(file) else null
                    }.getOrNull() }.toMap()
                if (hashes.isNotEmpty()) failureData["adrenotools_driver_sha256"] = hashes
                val metadata = readDriverMetadata(driver)
                if (metadata.isNotEmpty()) failureData["adrenotools_metadata"] = metadata
                failureData["adrenotools_driver_load"] = mapped ?: pid?.let { readMappedDriver(it, driver) } ?: "not_observed"
            }
            if (pid != null) failureData["guest_pid"] = pid
            val suffix = if (logcat.isBlank()) "" else "\n--- filtered UID logcat ---\n$logcat"
            failureData["_launch_log"] = boundedUtf8(capturedLog, MAX_FAILURE_SOURCES_BYTES - suffix.toByteArray().size) + suffix
            currentReporter.captureFailure(error, event, failureData)
        }
    }

    private fun readGraphicsLogcat(): String = graphicsLog.toString()

    private fun containedDriverDirectory(path: String, appFiles: File): File? = runCatching {
        if (path.isBlank()) return null
        val root = File(appFiles, "contents/adrenotools").canonicalFile
        val candidate = File(path).canonicalFile
        if (candidate.isDirectory && candidate.path.startsWith(root.path + File.separator)) candidate else null
    }.getOrNull()

    private fun readDriverMetadata(driver: File): Map<String, String> = runCatching {
        val file = File(driver, "meta.json").canonicalFile
        if (file.parentFile != driver || file.length() !in 1..16_384) return emptyMap()
        val json = JSONObject(file.readText())
        listOf("name", "version", "driverVersion", "mesaVersion", "mesa_version", "libraryName", "description").mapNotNull { key ->
            json.optString(key).takeIf { it.isNotBlank() }?.let { key to redact(it).take(512) }
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readMappedDriver(pid: Int, driver: File): String? = runCatching {
        val prefix = driver.path + File.separator
        File("/proc/$pid/maps").useLines { lines -> lines.firstNotNullOfOrNull { line ->
            line.substringAfter(prefix, "").removeSuffix(" (deleted)")
                .takeIf { it.endsWith(".so") && '/' !in it }
        } }
    }.getOrNull()

    private fun safeEnvValue(key: String, value: String, appFiles: File): String = when (key) {
        "ADRENOTOOLS_DRIVER_PATH" -> if (containedDriverDirectory(value, appFiles) != null) "<app-files>/contents/adrenotools" else "<external-path>"
        "VK_ICD_FILENAMES" -> value.split(':').joinToString(":") { redact(it.substringAfterLast('/')) }.take(512)
        else -> redact(value).take(512)
    }

    internal fun redact(text: String): String = text
        .replace(CREDENTIAL, "$1=<redacted>")
        .replace(HTTP_URL, "<url>")
        .replace(PRIVATE_PATH, "<app-private>")

    private fun boundedUtf8(value: String, maxBytes: Int): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return value
        return String(bytes.copyOfRange(bytes.size - maxBytes, bytes.size), Charsets.UTF_8).trimStart('\uFFFD')
    }

    private val ENV_ALLOWLIST = setOf("VK_ICD_FILENAMES", "ADRENOTOOLS_DRIVER_NAME", "ADRENOTOOLS_DRIVER_PATH", "TU_DEBUG", "DXVK_LOG_LEVEL")
    private val GRAPHICS_SIGNATURES = listOf(
        "kbase_queue_group_progress_timeout" to Regex("(?i)\\bkbase\\b.*\\bqueue[- ]group\\b.*\\bprogress timeout\\b"),
        "vk_error_device_lost" to Regex("(?i)\\bVK_ERROR_DEVICE_LOST\\b"),
        "gpu_hang" to Regex("(?i)\\bGPU[- ]+hang\\b"),
        "gpu_fault" to Regex("(?i)\\bGPU[- ]+fault\\b"),
        "gpu_reset" to Regex("(?i)\\bGPU[- ]+reset\\b"),
    )
    private val GRAPHICS_LOG_PATTERN = Regex("(?i)hook_impl|loading custom driver|unsupported native buffer format|turnip|adreno|kgsl|vulkan|linker|mesa|panvk|dxvk|fatal|signal|sigsegv|sigabrt|error|failed|failure|assert|crash|out of memory|timeout")
    private val CREDENTIAL = Regex("""(?i)\b([\w-]*(?:token|password|passwd|secret|api[_-]?key|authorization|login|account|username)[\w-]*)["']?\s*(?:[:=]\s*|\s+)(?:Bearer\s+)?(?:"[^"\r\n]*"|'[^'\r\n]*'|[^\s,;]+)""")
    private val HTTP_URL = Regex("""(?i)https?://[^\s"'<>]+""")
    private val PRIVATE_PATH = Regex("""(?i)(?<=^|[\s'"=(,:])(?:[a-z]:\\|/)[^\s'"<>,;)]+""")

    internal fun turnipDebugForAdreno710720732(value: String): String {
        val flags = value.split(',').map(String::trim).filter { it.isNotEmpty() && !it.equals("sysmem", true) && !it.equals("gmem", true) }
        return (flags + "gmem").joinToString(",")
    }

    private class LogTail(private val maxBytes: Int) {
        private val entries = ArrayDeque<Pair<String, Int>>()
        private var size = 0

        fun add(line: String) {
            val text = boundedUtf8("$line\n", maxBytes)
            val bytes = text.toByteArray(Charsets.UTF_8).size
            while (size + bytes > maxBytes) size -= entries.removeFirst().second
            entries.addLast(text to bytes)
            size += bytes
        }

        fun clear() { entries.clear(); size = 0 }

        override fun toString() = entries.joinToString("") { it.first }
    }
}
