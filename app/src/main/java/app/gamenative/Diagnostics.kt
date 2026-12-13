package app.gamenative

import android.content.Context
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.hardware.display.DisplayManager
import app.gamenative.utils.TfgVkManager
import com.winlator.container.Container
import android.os.PowerManager
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.gamenative.ui.screen.wow.WowClientDownloader
import app.gamenative.ui.screen.wow.assistant.AssistantLogCollector
import app.gamenative.ui.screen.wow.assistant.AssistantSavedVariables
import app.gamenative.ui.widget.SystemMetricsSources
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal object Diagnostics {
    private const val ENDPOINT = "https://wow-forever-mali-backend.vercel.app/api/diagnostics/reports"
    private const val WORK_NAME = "diagnostics-reports"
    internal const val MAX_REPORT_BYTES = 1024 * 1024
    private const val MAX_ATTACHMENT_BYTES = 48 * 1024
    private const val MAX_QUEUE_BYTES = 20L * 1024 * 1024
    private const val MAX_PERFORMANCE_QUEUE_BYTES = 20L * 1024 * 1024
    private const val MAX_QUEUE_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "diagnostics-capture").apply { isDaemon = true } }
    private val performanceTimer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "performance-intervals").apply { isDaemon = true } }
    private val idLock = Any()
    private val graphicsLogLock = Any()
    private data class GraphicsLogEntry(val message: String, var repeats: Int = 1)
    private val graphicsLog = ArrayList<GraphicsLogEntry>(32)
    private const val MAX_GRAPHICS_ENTRIES = 32
    private const val MAX_GRAPHICS_MESSAGE_CHARS = 256
    private const val MAX_GRAPHICS_BUFFER_CHARS = 8 * 1024
    private const val MAX_GRAPHICS_ATTACHMENT_BYTES = 32 * 1024
    private const val MAX_GRAPHICS_BUFFER_BYTES = 16 * 1024
    private val processDiagnosticsStartedAtMillis = System.currentTimeMillis()
    private const val XSERVER_SUMMARY_PREFIX = "rd-gfx/1 "
    private const val SESSION_SUMMARY_PREFIX = "rd-gfx/2 "
    private const val MAX_PROCESS_SUMMARY_BYTES = 128
    private var lastXServerSummary: String? = null // Accessed only by the diagnostics executor.
    private var activeGraphicsSummary: String? = null // guarded by idLock
    private var tfgContainer: Container? = null // guarded by idLock
    private var activeDriver: String? = null // guarded by idLock
    private var gameExitReported = false // guarded by idLock
    internal val queueLock = Any()
    private data class RepeatKey(val sessionId: String, val game: String?, val source: String, val code: String, val message: String, val stackHash: String?)
    private data class RepeatGroup(val firstId: String, val firstAt: Long, var acknowledged: Boolean = false, var draftId: String? = null)
    private val repeatGroups = LinkedHashMap<RepeatKey, RepeatGroup>(16, 0.75f, true) // guarded by queueLock
    @Volatile private var processSessionId: String? = null
    @Volatile private var gameSessionId: String? = null
    private var lastGameSessionId: String? = null
    @Volatile private var activeGameContext: JSONObject? = null
    @Volatile private var activeGameRoot: String? = null
    @Volatile private var appContext: Context? = null
    private var graphicsSessionStartedAtMillis = processDiagnosticsStartedAtMillis // guarded by idLock
    private var launchStartedNs = 0L // guarded by idLock
    private val launchPhases = ArrayList<String>(4) // guarded by idLock
    private var launchOutcomeRecorded = false // guarded by idLock
    private var launchLoginRecorded = false // guarded by idLock
    private var worldEnteredRecorded = false // guarded by idLock
    private val worldForegroundSegments = ArrayList<Pair<Long, Long>>() // monotonic ns, guarded by idLock
    private var worldForegroundStartedNs = 0L // guarded by idLock
    private var worldForegroundOwner: String? = null // guarded by idLock
    private var worldProbeEpoch = 0L // guarded by idLock
    @Volatile private var firstWoWFramePending = false
    private class PerformanceBank {
        val writers = AtomicInteger(0)
        val sources = IntArray(32)
        val drawables = IntArray(32)
        val windows = IntArray(32)
        val parents = IntArray(32)
        val kinds = IntArray(32) // 1 window, 2 pixmap, 0 unknown
        val app = BooleanArray(32)
        val focused = BooleanArray(32)
        val operations = LongArray(32)
        val appOperations = LongArray(32)
        val focusedOperations = LongArray(32)
        val largeOperations = LongArray(32)
        val acceptedOperations = LongArray(32)
        val firstOffsets = LongArray(32)
        val lastOffsets = LongArray(32)
        var entryCount = 0
        var overflowOperations = 0L
        var startedNs = 0L
        var endedNs = 0L
        var startedAt = ""
        var reportContext: ReportContext? = null
        var frames = 0L
        var intervals = 0L
        var totalNs = 0L
        var over50 = 0L
        var over100 = 0L
        var maximumGapNs = 0L
        val histogram = LongArray(1002)
        var firstNs = 0L
        var lastNs = 0L
        var sourceCode = 0
        var selectionPeriodStartedNs = 0L
        var periodSourceCode = 0
        var periodDrawableId = 0
        var previousSourceCode = 0
        var previousDrawableId = 0
        val timeline = JSONArray()
        val worldForegroundSegments = JSONArray()
        var timelineLastSampleNs = 0L
        var timelineLastFrameCount = 0L
    }
    private val performanceBank = AtomicReference(PerformanceBank())
    private val performanceEnabled = AtomicBoolean(false)
    private var gameWindowStarted = false // guarded by idLock
    private var samplingForeground = false // guarded by idLock
    private var nextSampleNs = 0L // guarded by idLock
    private var closeSampleTask: ScheduledFuture<*>? = null
    private var startSampleTask: ScheduledFuture<*>? = null
    private var timelineTask: ScheduledFuture<*>? = null
    private var assistantSavedVariablesTask: ScheduledFuture<*>? = null
    private var assistantLogTask: ScheduledFuture<*>? = null
    private val lastPerformanceSummary = AtomicReference(JSONObject())

    const val X11_PRESENT = 1
    const val X11_SHM = 2
    const val X11_PUT_IMAGE = 3
    const val X11_COPY_AREA = 4
    private const val X11_MIXED = -1
    private const val SAMPLE_NS = 900_000_000_000L
    private const val SAMPLE_INTERVAL_NS = 900_000_000_000L
    private const val PRIMARY_SELECTION_NS = 5_000_000_000L
    private const val TIMELINE_INTERVAL_NS = 60_000_000_000L

    private data class ReportContext(val sessionId: String, val occurredAt: String, val gameRoot: String?, val gameContext: String?)

    fun initialize(context: Context) {
        val app = context.applicationContext
        appContext = app
        runCatching {
            val cleanup = PeriodicWorkRequestBuilder<DiagnosticsCleanupWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(CLEANUP_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, cleanup)
        }
        runCatching {
            io.execute {
                runCatching { prune(app) }
                runCatching { collectHistoricalProcessExits(app) }
                runCatching {
                    val directory = File(app.filesDir, "diagnostics")
                    if (uploadableFiles(directory).isNotEmpty() || repeatDrafts(directory).isNotEmpty()) schedule(app)
                }
            }
        }
    }

    private fun collectHistoricalProcessExits(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val exits = runCatching {
            activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 0)
        }.getOrNull() ?: return
        val preferences = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
        for (exit in exits) {
            runCatching {
                val processName = exit.processName.takeIf { it.isNotBlank() } ?: context.packageName
                val installationId = installationId(context)
                val identity = "${exit.timestamp}:${exit.pid}:$processName"
                val reportId = UUID.nameUUIDFromBytes("$installationId:android.anr:$identity".toByteArray(Charsets.UTF_8)).toString()
                val exitReportId = UUID.nameUUIDFromBytes("$installationId:android.exit:$identity:${exit.reason}".toByteArray(Charsets.UTF_8)).toString()
                val xServerSummary = runCatching { exit.processStateSummary }
                    .getOrNull()?.takeIf { it.size <= MAX_PROCESS_SUMMARY_BYTES }
                    ?.toString(Charsets.UTF_8)
                val sessionSummary = xServerSummary?.takeIf { it.startsWith(SESSION_SUMMARY_PREFIX) }
                    ?.removePrefix(SESSION_SUMMARY_PREFIX)?.split(' ', limit = 3)
                val correlatedSession = sessionSummary?.getOrNull(0)?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
                val summaryState = sessionSummary?.getOrNull(2)?.substringBefore(':')
                val legacyXServerSummary = xServerSummary?.takeIf { it.startsWith(XSERVER_SUMMARY_PREFIX) }
                    ?.removePrefix(XSERVER_SUMMARY_PREFIX)
                val reason = androidExitReason(exit.reason)
                val isAnr = exit.reason == ApplicationExitInfo.REASON_ANR
                val id = if (isAnr) reportId else exitReportId
                val alreadyReported = synchronized(queueLock) {
                    id in preferences.getStringSet("reportedHistoricalAnrs", emptySet()).orEmpty()
                }
                if (alreadyReported) return@runCatching

                // Native crash traces are binary tombstone protos containing unredacted process data.
                // Do not decode or attach that payload; retain the OS exit metadata instead.
                val traceResult = if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) null
                    else historicalAnrTrace(exit, exit.pid)
                val occurredAt = Instant.ofEpochMilli(exit.timestamp).toString()
                val report = JSONObject()
                    .put("schemaVersion", 1)
                    .put("reportId", id)
                    .put("installationId", installationId)
                    .put("sessionId", correlatedSession ?: id)
                    .put("occurredAt", occurredAt)
                    .put("source", "crash")
                    .put("error", JSONObject().put("code", if (isAnr) "android.anr" else "android.process_exit")
                        .put("message", if (isAnr) "Historical Android ANR; timestamp=$occurredAt; pid=${exit.pid}; process=$processName; reason=$reason (${exit.reason})"
                            else "Historical Android process exit; timestamp=$occurredAt; pid=${exit.pid}; process=$processName; reason=$reason (${exit.reason})"))
                    .put("context", JSONObject()
                        .put("app", context.packageName)
                        .put("device", JSONObject()
                            .put("manufacturer", Build.MANUFACTURER).put("brand", Build.BRAND)
                            .put("model", Build.MODEL).put("device", Build.DEVICE)
                            .put("androidVersion", Build.VERSION.RELEASE).put("sdkInt", Build.VERSION.SDK_INT))
                        .put("game", JSONObject()))
                    .put("events", JSONArray().put(JSONObject()
                        .put("timestamp", occurredAt).put("pid", exit.pid)
                        .put("processName", processName).put("reason", reason).put("reasonCode", exit.reason)
                        .put("exitStatus", exit.status)
                        .put("description", redact(exit.description.orEmpty()).take(500))
                        .put("importance", exit.importance)
                        .put("pssKb", exit.pss)
                        .put("rssKb", exit.rss)
                        .put("traceAvailability", if (traceResult == null) "unavailable" else "available")
                        .put("lastXServerConfig", legacyXServerSummary ?: sessionSummary?.getOrNull(2)?.substringAfter(':'))
                        .put("worldEntered", summaryState == "1")
                        .put("driver", sessionSummary?.getOrNull(1))))
                    .put("attachments", JSONObject().apply {
                        traceResult?.let { (trace, truncated) ->
                            val value = redact(trace) + if (truncated) "\n[trace truncated at 48 KiB]\n" else ""
                            put("stackTrace", boundedUtf8(value, MAX_ATTACHMENT_BYTES, "[trace truncated at 48 KiB]\n"))
                        }
                    })
                val bytes = report.toString().toByteArray(Charsets.UTF_8)
                if (bytes.size > MAX_REPORT_BYTES) return@runCatching
                val directory = File(context.filesDir, "diagnostics").apply { mkdirs() }
                val destination = File(directory, "$id.json")
                synchronized(queueLock) {
                    val reported = preferences.getStringSet("reportedHistoricalAnrs", emptySet()).orEmpty()
                    if (id in reported) return@synchronized
                    if (!destination.isFile && !writeQueued(directory, id, "$id.json", bytes)) return@synchronized
                    val updated = reported.toMutableSet().apply { add(id) }
                    check(preferences.edit().putStringSet("reportedHistoricalAnrs", updated).commit())
                }
            }.onFailure { /* Leave this exit record unmarked so a later startup retries it. */ }
        }
    }

    private fun androidExitReason(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "Java crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource usage"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "user requested"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"
        ApplicationExitInfo.REASON_SIGNALED -> "signal"
        ApplicationExitInfo.REASON_EXIT_SELF -> "process exit"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission change"
        else -> "other"
    }

    private fun historicalAnrTrace(exit: ApplicationExitInfo, pid: Int): Pair<String, Boolean>? = runCatching {
        val raw = exit.traceInputStream?.use { input ->
            val bytes = ByteArray(MAX_ATTACHMENT_BYTES)
            var count = 0
            while (count < bytes.size) {
                val read = input.read(bytes, count, bytes.size - count)
                if (read < 0) break
                count += read
            }
            val truncated = count == bytes.size && input.read() >= 0
            bytes.copyOf(count).toString(Charsets.UTF_8) to truncated
        } ?: return null
        if (raw.first.isBlank()) return null
        val headers = Regex("(?m)^([=-])\\1{4,}\\s*pid\\s+(\\d+)\\s+at\\s+.*?\\1{4,}\\s*$")
            .findAll(raw.first).toList()
        val selected = if (headers.isEmpty()) raw.first else {
            val matching = headers.indexOfFirst { it.groupValues[2].toIntOrNull() == pid }
            if (matching < 0) return null
            val start = headers[matching].range.first
            val end = headers.getOrNull(matching + 1)?.range?.first ?: raw.first.length
            raw.first.substring(start, end)
        }
        selected.takeIf { it.isNotBlank() }?.let { it to raw.second }
    }.getOrNull()

    internal fun installationId(context: Context): String = synchronized(idLock) {
        val preferences = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
        preferences.getString("installationId", null) ?: UUID.randomUUID().toString().also {
            check(preferences.edit().putString("installationId", it).commit())
        }
    }

    internal fun feedbackGameSessionId(): String? = synchronized(idLock) { gameSessionId ?: lastGameSessionId }

    fun beginGameSession(context: Context, root: File, region: String, mode: String, gpu: String, driver: String): String {
        val session = UUID.randomUUID().toString()
        synchronized(idLock) {
            endGameSession()
            synchronized(graphicsLogLock) { graphicsLog.clear() }
            graphicsSessionStartedAtMillis = System.currentTimeMillis()
            gameSessionId = session
            launchStartedNs = System.nanoTime()
            launchPhases.clear()
            launchOutcomeRecorded = false
            launchLoginRecorded = false
            worldEnteredRecorded = false
            gameExitReported = false
            activeDriver = driver.take(32)
            activeGraphicsSummary = null
            tfgContainer = null
            worldForegroundSegments.clear()
            worldForegroundStartedNs = 0L
            worldForegroundOwner = null
            worldProbeEpoch++
            firstWoWFramePending = true
            setGameContext(context, root, region, mode, gpu, driver)
            queueProcessStateSummaryLocked()
            report(context, "launch", "launch.attempt", "Game launch attempt", includeAttachments = false)
            performanceBank.set(PerformanceBank())
            lastPerformanceSummary.set(JSONObject())
            gameWindowStarted = false
            samplingForeground = PluviaApp.isActivityInForeground
            nextSampleNs = 0L
            performanceEnabled.set(false)
            AssistantLogCollector.start(root)
            assistantLogTask = performanceTimer.scheduleWithFixedDelay({
                if (gameSessionId == session) {
                    AssistantLogCollector.poll(context.applicationContext)
                }
            }, 1, 1, TimeUnit.SECONDS)
            assistantSavedVariablesTask = performanceTimer.scheduleWithFixedDelay({
                if (gameSessionId == session) {
                    runCatching { AssistantSavedVariables.recover(context.applicationContext, root) }
                    runCatching { AssistantLogCollector.inventory(context.applicationContext, root) }
                }
            }, 5, 5, TimeUnit.SECONDS)
        }
        hashDriverIdentity(context.applicationContext, driver, session)
        return session
    }

    internal data class WorldProbeToken(val sessionId: String, val epoch: Long)

    fun worldProbeToken(): WorldProbeToken? = synchronized(idLock) {
        gameSessionId?.let { WorldProbeToken(it, worldProbeEpoch) }
    }

    fun onWorldMarkerObserved(context: Context, token: WorldProbeToken, owner: String, found: Boolean) {
        synchronized(idLock) {
            if (gameSessionId != token.sessionId || token.epoch != worldProbeEpoch || !samplingForeground) return
            val now = System.nanoTime()
            if (found) {
                if (!worldEnteredRecorded) {
                    worldEnteredRecorded = true
                    queueProcessStateSummaryLocked()
                    report(context, "launch", "launch.world_entered", "World marker first observed", includeAttachments = false)
                }
                if (worldForegroundStartedNs == 0L) {
                    worldForegroundStartedNs = now
                }
                worldForegroundOwner = owner
            } else {
                if (worldForegroundOwner == owner) closeWorldForegroundSegmentLocked(now)
            }
        }
    }

    fun closeWorldProbe(owner: String) {
        synchronized(idLock) {
            if (worldForegroundOwner == owner && gameSessionId != null) {
                closeWorldForegroundSegmentLocked(System.nanoTime())
            }
        }
    }

    private fun closeWorldForegroundSegmentLocked(atNs: Long) {
        val started = worldForegroundStartedNs
        if (started != 0L) {
            if (atNs > started) worldForegroundSegments.add(started to atNs)
            worldForegroundStartedNs = 0L
            worldForegroundOwner = null
        }
    }

    fun recordLaunchPhase(phase: String, detail: String) {
        synchronized(idLock) {
            if (gameSessionId == null || launchStartedNs == 0L) return
            if (launchPhases.any { it.startsWith("$phase=") }) return
            launchPhases.add("$phase=$detail;elapsed_ms=${(System.nanoTime() - launchStartedNs) / 1_000_000L}")
        }
    }

    fun isFirstWoWFramePending(): Boolean = firstWoWFramePending

    fun onFirstWoWFrame(context: Context) {
        synchronized(idLock) {
            if (gameSessionId == null || launchStartedNs == 0L || launchOutcomeRecorded) return
            launchOutcomeRecorded = true
            firstWoWFramePending = false
            val events = launchPhases + "first_wow_window_content_update_proxy_ms=${(System.nanoTime() - launchStartedNs) / 1_000_000L}"
            report(context, "launch", "launch.first_wow_frame", "First WoW window content update proxy", events, includeAttachments = false)
        }
    }

    fun onClassicForeverLoginVisible(context: Context, sessionId: String, observedAtNs: Long) {
        synchronized(idLock) {
            if (gameSessionId != sessionId || launchLoginRecorded) return
            launchLoginRecorded = true
            val elapsedMs = (observedAtNs - launchStartedNs) / 1_000_000L
            val events = launchPhases + "login_visible_ms=$elapsedMs"
            report(context, "launch", "launch.login_visible", "Classic Forever login form detected visually", events, includeAttachments = false)
        }
    }

    fun onExitBeforeFirstWoWFrame(context: Context) {
        synchronized(idLock) {
            if (gameSessionId == null || launchStartedNs == 0L || launchOutcomeRecorded) return
            launchOutcomeRecorded = true
            firstWoWFramePending = false
            val events = launchPhases + "exit_before_first_wow_window_content_update_proxy_ms=${(System.nanoTime() - launchStartedNs) / 1_000_000L}"
            report(context, "launch", "launch.exited_before_first_wow_frame", "WoW process exited before first WoW window content update proxy", events)
        }
    }

    fun reportLaunchFailure(context: Context, message: String) {
        synchronized(idLock) {
            if (gameSessionId == null || launchStartedNs == 0L) return
            if (!launchOutcomeRecorded) {
                launchPhases.add("launch_failure_elapsed_ms=${(System.nanoTime() - launchStartedNs) / 1_000_000L}")
                launchOutcomeRecorded = true
                firstWoWFramePending = false
            }
            report(context, "launch", "launch_failed", message, launchPhases.toList())
        }
    }

    fun setGameContext(context: Context, root: File, region: String, mode: String, gpu: String, driver: String) {
        val buildInfo = File(root, WowClientDownloader.BUILD_INFO)
        val clientBuild = runCatching {
            WowClientDownloader.readBuildInfo(buildInfo)?.get("Version")
                ?: WowClientDownloader.readClassicForeverBuild(buildInfo)
        }.getOrNull()
        val gameContext = JSONObject()
            .put("gameRoot", root.name)
            .put("clientBuild", clientBuild ?: "unknown")
            .put("region", region)
            .put("mode", mode)
            .put("gpu", gpu.take(200))
            .put("driver", driver.take(200))
            .put("driverIdentity", "unknown")
            .put("config", JSONObject().put("renderer", "unknown").put("resolution", "unknown")
                .put("fpsLimit", "unknown").put("frameGeneration", "unknown")
                .put("frameGenerationAvailability", "unknown").put("gameSettingsHash", "unknown")
                .put("dxWrapper", "unknown").put("dxWrapperConfig", "unknown")
                .put("dxvkVersion", "unknown").put("protonVersion", "unknown"))
        synchronized(idLock) {
            activeGameRoot = root.absolutePath
            activeGameContext = gameContext
        }
    }

    fun updatePerformanceConfiguration(renderer: String, resolution: String, fpsLimit: String,
                                      frameGeneration: String, dxWrapper: String, dxWrapperConfig: String,
                                      dxvkVersion: String, wineVersion: String) {
        synchronized(idLock) {
            val game = activeGameContext?.let { JSONObject(it.toString()) } ?: return
            game.put("config", JSONObject().put("renderer", renderer).put("resolution", resolution)
                .put("fpsLimit", fpsLimit).put("frameGeneration", frameGeneration)
                .put("frameGenerationAvailability", frameGeneration).put("gameSettingsHash", "unknown")
                .put("dxWrapper", dxWrapper).put("dxWrapperConfig", dxWrapperConfig)
                .put("dxvkVersion", dxvkVersion.ifBlank { "unknown" })
                .put("wineVersion", wineVersion.ifBlank { "unknown" })
                .put("protonVersion", wineVersion.takeIf { it.startsWith("proton-", ignoreCase = true) } ?: "unknown"))
            val changed = game.optJSONObject("config")?.toString() != activeGameContext?.optJSONObject("config")?.toString()
            if (changed) closePerformanceSampleLocked(upload = false)
            activeGameContext = game
        }
    }

    fun recordXServerConfiguration(renderer: String, mode: String, driver: String, dxvk: String,
                                   fpsLimit: Int, x11Limit: Int, lsfgMultiplier: Int, sfCompat: Boolean?,
                                   container: Container? = null) {
        val app = appContext ?: return
        // Android stores this with the exit record for this process, even if the UI is wedged.
        // Only configuration changes call here; no work is added to the per-frame path.
        val details = "r=$renderer m=$mode fps=$fpsLimit x11=$x11Limit " +
            "fg=$lsfgMultiplier sf=${sfCompat ?: "-"} drv=$driver dxvk=$dxvk"
        synchronized(idLock) {
            if (gameSessionId != null) {
                tfgContainer = container?.takeIf(TfgVkManager::isTarget)
                activeGraphicsSummary = "r=$renderer m=$mode drv=$driver dxvk=$dxvk".take(64)
                queueProcessStateSummaryLocked()
            }
        }
        io.execute {
            if (details == lastXServerSummary) return@execute
            lastXServerSummary = details
            Log.i("RealmdeckGraphics", details)
        }
    }

    private fun queueProcessStateSummaryLocked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val context = appContext ?: return
        val session = gameSessionId
        if (session == null) {
            runCatching { context.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(ByteArray(0)) }
                .onFailure { Log.d("RealmdeckGraphics", "Process summary unavailable: ${it.javaClass.simpleName}") }
            return
        }
        val world = if (worldEnteredRecorded) "1" else "0"
        val value = SESSION_SUMMARY_PREFIX + session + " " + (activeDriver ?: "unknown") + " " + world + ":" + (activeGraphicsSummary ?: "unknown")
        io.execute {
            if (session != gameSessionId) return@execute
            val summary = value.take(MAX_PROCESS_SUMMARY_BYTES).toByteArray(Charsets.US_ASCII)
            lastXServerSummary = value
            runCatching { context.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(summary) }
                .onFailure { Log.d("RealmdeckGraphics", "Process summary unavailable: ${it.javaClass.simpleName}") }
        }
    }

    fun onWoWProcessExit(context: Context, status: Int) {
        synchronized(idLock) {
            val session = gameSessionId ?: return
            if (!worldEnteredRecorded || gameExitReported || status == 0) return
            gameExitReported = true
            report(context, "crash", "wow.process_exit", "WoW process exited after entering world; guest-program launcher status=$status",
                listOf("sessionId=$session", "driver=${activeDriver ?: "unknown"}", "statusSource=guest-program-launcher-wrapper"))
        }
    }

    fun markGameExitRequested() {
        synchronized(idLock) { gameExitReported = true }
    }

    private fun hashDriverIdentity(context: Context, driver: String, session: String) {
        io.execute {
            val identity = runCatching {
                val root = File(context.filesDir, "contents/adrenotools/$driver")
                val libraries = root.walkTopDown().filter { it.isFile && it.extension == "so" }.sortedBy { it.relativeTo(root).path }.toList()
                if (libraries.isEmpty()) return@runCatching "unknown"
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                libraries.forEach { file ->
                    digest.update(file.relativeTo(root).path.toByteArray(Charsets.UTF_8))
                    file.inputStream().buffered().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                    }
                }
                "sha256:" + digest.digest().joinToString("") { "%02x".format(it) }
            }.getOrDefault("unknown")
            synchronized(idLock) {
                if (gameSessionId == session) activeGameContext?.let { game ->
                    game.put("driverIdentity", identity)
                }
            }
        }
    }

    fun endGameSession() {
        synchronized(idLock) {
            val id = gameSessionId ?: return
            lastGameSessionId = id
            worldProbeEpoch++
            closeWorldForegroundSegmentLocked(System.nanoTime())
            firstWoWFramePending = false
            assistantSavedVariablesTask?.cancel(false)
            assistantSavedVariablesTask = null
            val root = activeGameRoot
            assistantLogTask?.cancel(false)
            assistantLogTask = null
            if (root != null) appContext?.let { context ->
                runCatching { AssistantLogCollector.stop(context) }
            }
            if (root != null) appContext?.let { context ->
                runCatching { AssistantSavedVariables.recover(context, File(root), forceSnapshotCheck = true) }
                runCatching { AssistantLogCollector.inventory(context, File(root), force = true) }
            }
            samplingForeground = false
            closePerformanceSampleLocked(upload = true)
            cancelPerformanceTasksLocked()
            appContext?.let(::schedule)
            gameSessionId = null
            tfgContainer = null
            activeDriver = null
            activeGraphicsSummary = null
            queueProcessStateSummaryLocked()
            activeGameContext = null
            activeGameRoot = null
            gameWindowStarted = false
        }
    }

    @JvmStatic fun isPerformanceSampling(): Boolean = performanceEnabled.get()

    @JvmStatic fun recordX11Update(source: Int, drawableId: Int,
                                   windowManager: com.winlator.xserver.WindowManager, largeUpdate: Boolean) {
        if (!performanceEnabled.get()) return
        val bank = performanceBank.get()
        bank.writers.incrementAndGet()
        val now = System.nanoTime()
        if (performanceBank.get() !== bank || !performanceEnabled.get() || now >= bank.endedNs) {
            bank.writers.decrementAndGet()
            return
        }
        val window = windowManager.getWindow(drawableId)
        var parentAppId = 0
        var ancestor = window
        while (ancestor != null) {
            if (ancestor.isApplicationWindow()) { parentAppId = ancestor.id; break }
            ancestor = ancestor.parent
        }
        val appWindow = window?.isApplicationWindow() == true
        val focused = window != null && windowManager.getFocusedWindow() === window
        val legacyAccepted = (source == X11_PRESENT && appWindow && focused) ||
            (source == X11_SHM && appWindow && focused && largeUpdate)
        var slot = -1
        for (i in 0 until bank.entryCount) {
            if (bank.sources[i] == source && bank.drawables[i] == drawableId) { slot = i; break }
        }
        if (slot < 0 && bank.entryCount < bank.sources.size) {
            slot = bank.entryCount++
            bank.sources[slot] = source
            bank.drawables[slot] = drawableId
            bank.windows[slot] = window?.id ?: 0
            bank.parents[slot] = parentAppId
            bank.kinds[slot] = if (window != null) 1 else 2
            bank.app[slot] = appWindow
            bank.focused[slot] = focused
            bank.firstOffsets[slot] = now - bank.startedNs
        }
        if (slot >= 0) {
            bank.operations[slot]++
            if (appWindow) bank.appOperations[slot]++
            if (focused) bank.focusedOperations[slot]++
            if (largeUpdate) bank.largeOperations[slot]++
            if (legacyAccepted) bank.acceptedOperations[slot]++
            bank.lastOffsets[slot] = now - bank.startedNs
        } else {
            bank.overflowOperations++
        }
        // Present can target a render child of the application window, independently of focus.
        if ((source == X11_PRESENT && parentAppId != 0) || (source == X11_SHM && legacyAccepted)) {
            if (bank.selectionPeriodStartedNs == 0L || now - bank.selectionPeriodStartedNs >= PRIMARY_SELECTION_NS) {
                if (bank.periodSourceCode != 0) {
                    bank.previousSourceCode = bank.periodSourceCode
                    bank.previousDrawableId = bank.periodDrawableId
                }
                bank.periodSourceCode = 0
                bank.periodDrawableId = 0
                bank.selectionPeriodStartedNs = now
            }
            if (bank.periodSourceCode == 0) {
                bank.periodSourceCode = source
                bank.periodDrawableId = drawableId
                if (bank.previousSourceCode != 0 &&
                    (bank.previousSourceCode != source || bank.previousDrawableId != drawableId)) {
                    bank.lastNs = 0L
                }
                bank.previousSourceCode = source
                bank.previousDrawableId = drawableId
            }
            if (bank.periodSourceCode == source && bank.periodDrawableId == drawableId) {
                recordLegacyFrame(bank, now, source)
            }
        }
        bank.writers.decrementAndGet()
    }

    private fun recordLegacyFrame(bank: PerformanceBank, now: Long, source: Int) {
        if (bank.frames == 0L) bank.sourceCode = source
        else if (bank.sourceCode != X11_MIXED && bank.sourceCode != source) bank.sourceCode = X11_MIXED
        bank.frames++
        val previous = bank.lastNs
        bank.lastNs = now
        if (previous == 0L && bank.firstNs == 0L) bank.firstNs = now
        else if (previous > 0L) {
            val delta = now - previous
            if (delta > 0L) {
                if (delta > bank.maximumGapNs) bank.maximumGapNs = delta
                bank.intervals++; bank.totalNs += delta
                val ms = delta / 1_000_000L
                bank.histogram[if (ms > 1000) 1001 else ms.toInt()]++
                if (delta > 50_000_000L) bank.over50++
                if (delta > 100_000_000L) bank.over100++
            }
        }
    }

    fun onGameWindowStarted() {
        synchronized(idLock) {
            gameWindowStarted = true
            if (samplingForeground && gameSessionId != null && !performanceEnabled.get()) {
                nextSampleNs = 0L
                scheduleSampleStartLocked(0L)
            }
        }
    }

    private fun cancelPerformanceTasksLocked() {
        closeSampleTask?.cancel(false); closeSampleTask = null
        timelineTask?.cancel(false); timelineTask = null
        startSampleTask?.cancel(false); startSampleTask = null
        performanceEnabled.set(false)
    }

    private fun scheduleSampleStartLocked(delayNs: Long) {
        if (!gameWindowStarted || !samplingForeground || gameSessionId == null || performanceEnabled.get() || startSampleTask != null) return
        val scheduledSession = gameSessionId
        startSampleTask = performanceTimer.schedule({
            synchronized(idLock) {
                if (gameSessionId != scheduledSession) return@synchronized
                startSampleTask = null
                if (!gameWindowStarted || !samplingForeground || performanceEnabled.get()) return@synchronized
                val now = System.nanoTime()
                if (nextSampleNs != 0L && now >= nextSampleNs) appContext?.let(::schedule)
                if (nextSampleNs == 0L) nextSampleNs = now + SAMPLE_INTERVAL_NS
                val bank = PerformanceBank()
                bank.startedNs = now
                bank.endedNs = now + SAMPLE_NS
                bank.startedAt = Instant.now().toString()
                val session = gameSessionId ?: return@synchronized
                bank.reportContext = ReportContext(session, bank.startedAt, activeGameRoot, activeGameContext?.toString())
                performanceBank.set(bank)
                performanceEnabled.set(true)
                closeSampleTask = performanceTimer.schedule({ closeScheduledSample(bank) }, SAMPLE_NS, TimeUnit.NANOSECONDS)
                scheduleTimelineSampleLocked(bank, session)
            }
        }, delayNs.coerceAtLeast(0L), TimeUnit.NANOSECONDS)
    }

    private fun scheduleTimelineSampleLocked(bank: PerformanceBank, session: String) {
        timelineTask?.cancel(false)
        runCatching { io.execute { collectTimelinePoint(bank, session) } }
        timelineTask = performanceTimer.scheduleWithFixedDelay({
            runCatching { io.execute { collectTimelinePoint(bank, session) } }
        }, TIMELINE_INTERVAL_NS, TIMELINE_INTERVAL_NS, TimeUnit.NANOSECONDS)
    }

    private fun collectTimelinePoint(bank: PerformanceBank, session: String) {
        val context = appContext ?: return
        val nowNs = System.nanoTime()
        var lastNs: Long
        var frames: Long
        while (bank.writers.get() != 0) Thread.yield()
        lastNs = bank.lastNs
        frames = bank.frames
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val chargeCurrentUa = batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            ?.takeIf { it != Long.MIN_VALUE && it != 0L }?.let { kotlin.math.abs(it) }
        val battery = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val voltageMv = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }
        val batteryTemperatureC = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it > 0 }?.div(10.0)
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 }?.let { it != 0 }
        val container = synchronized(idLock) { tfgContainer }
        val control = container?.let(TfgVkManager::readControl)
        val stats = container?.let(TfgVkManager::readStats)
        val refreshHz = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate?.takeIf { it.isFinite() && it > 0 }
        val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also { runCatching { memory?.getMemoryInfo(it) } }
        val thermalStatus = runCatching {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus
        }.getOrNull()
        val previousSampleNs = bank.timelineLastSampleNs
        val elapsedNs = nowNs - previousSampleNs
        val updates = frames - bank.timelineLastFrameCount
        val point = JSONObject()
            .put("offsetMs", ((nowNs - bank.startedNs).coerceAtLeast(0L) / 1_000_000L))
            .put("x11Updates", frames)
            .put("x11UpdatesPerSecond", if (previousSampleNs > 0L && elapsedNs > 0L) updates.coerceAtLeast(0L) * 1_000_000_000.0 / elapsedNs else JSONObject.NULL)
            .put("lastX11UpdateAgeMs", if (lastNs > 0L) ((nowNs - lastNs).coerceAtLeast(0L) / 1_000_000L) else JSONObject.NULL)
            .put("batteryPercent", batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: JSONObject.NULL)
            .put("batteryTemperatureC", batteryTemperatureC ?: JSONObject.NULL)
            .put("batteryPlugged", plugged ?: JSONObject.NULL)
            .put("displayRefreshHz", refreshHz ?: JSONObject.NULL)
            .put("tfgEnabled", control?.first ?: JSONObject.NULL)
            .put("tfgTargetFps", control?.second ?: JSONObject.NULL)
            .put("tfgOriginalFps", stats?.first ?: JSONObject.NULL)
            .put("tfgVisualFps", stats?.second ?: JSONObject.NULL)
            .put("batteryPowerWatts", if (chargeCurrentUa != null && voltageMv != null) chargeCurrentUa * voltageMv / 1_000_000_000.0 else JSONObject.NULL)
            .put("powerScope", "device_battery")
            .put("cpuTemperatureC", SystemMetricsSources.readTemperatureC(SystemMetricsSources.cpuTempPaths()) ?: JSONObject.NULL)
            .put("gpuTemperatureC", SystemMetricsSources.readTemperatureC(SystemMetricsSources.gpuTempPaths()) ?: JSONObject.NULL)
            .put("androidThermalStatus", thermalStatus ?: JSONObject.NULL)
            .put("availableMemoryBytes", if (memoryInfo.availMem > 0L) memoryInfo.availMem else JSONObject.NULL)
        synchronized(idLock) {
            if (gameSessionId != session || performanceBank.get() !== bank || !samplingForeground) return
            bank.timelineLastSampleNs = nowNs
            bank.timelineLastFrameCount = frames
            if (bank.timeline.length() < 16) bank.timeline.put(point)
        }
        Log.i("RealmdeckPerformance", point.toString())
    }

    private fun closeScheduledSample(bank: PerformanceBank) {
        synchronized(idLock) {
            if (performanceBank.get() !== bank) return
            closePerformanceSampleLocked(upload = false)
        }
    }

    private fun closePerformanceSampleLocked(upload: Boolean) {
        val bank = performanceBank.get()
        if (bank.startedNs == 0L) { performanceEnabled.set(false); return }
        performanceEnabled.set(false)
        closeSampleTask?.cancel(false); closeSampleTask = null
        timelineTask?.cancel(false); timelineTask = null
        bank.endedNs = minOf(System.nanoTime(), bank.endedNs).coerceAtLeast(bank.startedNs + 1L)
        snapshotWorldForegroundLocked(bank)
        val context = appContext ?: return
        performanceBank.set(PerformanceBank())
        if (samplingForeground && gameWindowStarted && gameSessionId != null) {
            scheduleSampleStartLocked(0L)
        }
        runCatching { io.execute {
            while (bank.writers.get() != 0) Thread.yield()
            runCatching { createPerformanceReport(context, bank) }
            if (upload) schedule(context)
        } }
    }

    private fun createPerformanceReport(context: Context, bank: PerformanceBank) {
        runCatching {
            val reportContext = bank.reportContext ?: return
            val installationId = synchronized(idLock) {
                val prefs = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
                prefs.getString("installationId", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("installationId", it).commit() }
            }
            val intervals = bank.intervals
            val total = bank.totalNs
            val histogram = JSONArray().also { arr -> for (count in bank.histogram) arr.put(count) }
            val game = reportContext.gameContext?.let(::JSONObject) ?: JSONObject()
            val durationNs = (bank.endedNs - bank.startedNs).coerceAtLeast(1L)
            val durationMs = (durationNs / 1_000_000).coerceAtLeast(1L)
            val started = Instant.parse(bank.startedAt)
            val ended = started.plusNanos(durationNs)
            val settingsName = when (game.optString("mode")) {
                "private" -> "ClassicForever.wtf"
                "forever_plus" -> "ForeverPlus.wtf"
                "forever_eu" -> "FConfig.wtf"
                else -> "Config.wtf"
            }
            val settings = reportContext.gameRoot?.let { File(it, "${WowClientDownloader.FLAVOR_DIR}/WTF/$settingsName") }
            val settingsHash = runCatching {
                val modified = settings?.lastModified() ?: 0L
                val length = settings?.length() ?: 0L
                // Use saved settings predating the interval; boundary/concurrent writes are ambiguous.
                if (settings?.isFile != true || modified <= 0L || modified >= started.toEpochMilli()) "unknown" else {
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    settings.inputStream().buffered().use { input ->
                        val buffer = ByteArray(8192)
                        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                    }
                    if (settings.lastModified() != modified || settings.length() != length) "unknown"
                    else "sha256:" + digest.digest().joinToString("") { "%02x".format(it) }
                }
            }.getOrDefault("unknown")
            game.optJSONObject("config")?.put("gameSettingsHash", settingsHash)?.put("gameSettingsSource", "saved-wtf")
            val percentile = { p: Double -> percentile(bank, p) }
            val source = when (bank.sourceCode) {
                X11_PRESENT -> "x11_present_submission"
                X11_SHM -> "x11_mitshm_submission"
                X11_MIXED -> "x11_mixed_submission"
                else -> "x11_submission_probe"
            }
            val entries = JSONArray()
            for (i in 0 until bank.entryCount) entries.put(JSONObject()
                .put("source", sourceName(bank.sources[i])).put("drawableId", bank.drawables[i])
                .put("drawableType", if (bank.kinds[i] == 1) "window" else "pixmap")
                .put("windowId", bank.windows[i]).put("applicationAncestorWindowId", bank.parents[i])
                .put("applicationWindow", bank.app[i]).put("focusedWindow", bank.focused[i])
                .put("operations", bank.operations[i]).put("applicationWindowOperations", bank.appOperations[i])
                .put("focusedWindowOperations", bank.focusedOperations[i]).put("largeUpdateOperations", bank.largeOperations[i])
                .put("legacyAcceptedOperations", bank.acceptedOperations[i])
                .put("firstOffsetMs", bank.firstOffsets[i] / 1_000_000.0).put("lastOffsetMs", bank.lastOffsets[i] / 1_000_000.0))
            val observedSpanMs = if (bank.firstNs > 0L) (bank.lastNs - bank.firstNs) / 1_000_000.0 else 0.0
            val report = JSONObject().put("schemaVersion", 1).put("reportId", UUID.randomUUID().toString())
                .put("installationId", installationId).put("sessionId", reportContext.sessionId)
                .put("startedAt", started.toString())
                .put("endedAt", ended.toString())
                .put("captureProbe", JSONObject().put("version", 1).put("kind", "x11_operation_counts")
                    .put("entries", entries).put("overflowOperations", bank.overflowOperations))
                .put("sampling", JSONObject().put("windowMs", 900000).put("intervalMs", 900000)
                    .put("durationMs", durationMs).put("observedFrameSpanMs", observedSpanMs)
                    .put("diagnosticOnly", bank.frames == 0L))
                .put("context", JSONObject().put("app", context.packageName)
                    .put("build", context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown")
                    .put("device", JSONObject().put("manufacturer", Build.MANUFACTURER).put("brand", Build.BRAND)
                        .put("model", Build.MODEL).put("device", Build.DEVICE).put("androidVersion", Build.VERSION.RELEASE).put("sdkInt", Build.VERSION.SDK_INT))
                    .put("game", game))
            .put("metrics", JSONObject().put("source", source).put("diagnosticOnly", bank.frames == 0L)
                    .put("durationMs", durationMs)
                    .put("frameCount", bank.frames).put("intervalCount", intervals).put("totalFrameTimeNs", total)
                    .put("histogram", histogram).put("stuttersOver50ms", bank.over50).put("stuttersOver100ms", bank.over100)
                    .put("maximumFrameGapMs", if (bank.maximumGapNs > 0L) bank.maximumGapNs / 1_000_000.0 else JSONObject.NULL)
                    .put("fps", if (total > 0) intervals * 1_000_000_000.0 / total else 0.0)
                    .put("p50Ms", percentile(0.50)).put("p95Ms", percentile(0.95)).put("p99Ms", percentile(0.99))
                    .put("timeline", bank.timeline)
                    .put("worldForeground", JSONObject().put("v", 1).put("segmentsMs", bank.worldForegroundSegments)))
            val dir = File(context.filesDir, "performance").apply { mkdirs() }
            val id = report.getString("reportId")
            val destination = File(dir, "$id.json")
            val temporary = File(dir, "$id.tmp")
            synchronized(queueLock) {
                temporary.writeBytes(report.toString().toByteArray(Charsets.UTF_8))
                if (!temporary.renameTo(destination)) { temporary.delete(); return }
                pruneLocked(dir, System.currentTimeMillis(), MAX_PERFORMANCE_QUEUE_BYTES)
            }
            synchronized(idLock) {
                if (gameSessionId == reportContext.sessionId || gameSessionId == null) {
                    lastPerformanceSummary.set(JSONObject().put("sessionId", reportContext.sessionId)
                        .put("reportId", id).put("startedAt", started.toString()).put("endedAt", ended.toString())
                        .put("metrics", JSONObject(report.getJSONObject("metrics").toString())))
                }
            }
        }
    }

    private fun sourceName(source: Int): String = when (source) {
        X11_PRESENT -> "present"
        X11_SHM -> "shm"
        X11_PUT_IMAGE -> "put_image"
        X11_COPY_AREA -> "copy_area"
        else -> "unknown"
    }

    fun flushPerformanceOnBackground() {
        synchronized(idLock) {
            samplingForeground = false
            worldProbeEpoch++
            closeWorldForegroundSegmentLocked(System.nanoTime())
            closePerformanceSampleLocked(upload = true)
            cancelPerformanceTasksLocked()
            appContext?.let(::schedule)
        }
    }
    fun resumePerformanceInterval() {
        synchronized(idLock) {
            if (gameSessionId != null) {
                samplingForeground = true
                if (gameWindowStarted && !performanceEnabled.get()) scheduleSampleStartLocked(0L)
            }
        }
    }

    private fun snapshotWorldForegroundLocked(bank: PerformanceBank) {
        val session = bank.reportContext?.sessionId ?: return
        if (session != gameSessionId) return
        val segments = worldForegroundSegments.toMutableList()
        if (worldForegroundStartedNs != 0L) segments.add(worldForegroundStartedNs to bank.endedNs)
        segments.forEach { (start, end) ->
            val clippedStart = maxOf(start, bank.startedNs)
            val clippedEnd = minOf(end, bank.endedNs)
            val startMs = (clippedStart - bank.startedNs) / 1_000_000L
            val endMs = (clippedEnd - bank.startedNs) / 1_000_000L
            if (endMs > startMs) bank.worldForegroundSegments.put(JSONArray().put(startMs).put(endMs))
        }
        worldForegroundSegments.removeAll { it.second <= bank.endedNs }
    }

    private fun performanceSummary(): JSONObject = JSONObject(lastPerformanceSummary.get().toString())

    private fun percentile(bank: PerformanceBank, p: Double): Double {
        val n = bank.intervals; if (n == 0L) return 0.0
        val target = kotlin.math.ceil(n * p).toLong().coerceAtLeast(1L); var cumulative = 0L
        for (i in 0 until 1002) { cumulative += bank.histogram[i]; if (cumulative >= target) return if (i <= 1000) i + 1.0 else 1001.0 }
        return 1001.0
    }

    private fun sessionId(): String = gameSessionId ?: processSessionId ?: synchronized(idLock) {
        processSessionId ?: UUID.randomUUID().toString().also { processSessionId = it }
    }

    fun report(
        context: Context,
        source: String,
        code: String,
        message: String,
        events: List<String> = emptyList(),
        stackTrace: String? = null,
        synchronous: Boolean = false,
        assistant: JSONObject? = null,
        includeAttachments: Boolean = true,
    ) {
        runCatching {
            val assistantSnapshot = assistant?.let { JSONObject(it.toString()) }
            val isAssistant = source == "assistant"
            val reportCapture = synchronized(idLock) {
                val reportTimeMillis = System.currentTimeMillis()
                val snapshot = ReportContext(sessionId(), Instant.ofEpochMilli(reportTimeMillis).toString(), activeGameRoot, activeGameContext?.toString())
                val graphicsSnapshot = if (isAssistant || !includeAttachments) "" else synchronized(graphicsLogLock) { graphicsLogTextLocked() }
                val startTimeMillis = if (gameSessionId != null) graphicsSessionStartedAtMillis else processDiagnosticsStartedAtMillis
                ReportCapture(snapshot, graphicsSnapshot, startTimeMillis, reportTimeMillis)
            }
            val capturedEvents = events.toList()
            val app = context.applicationContext
            val task = Runnable { runCatching { createAndQueue(app, source, code, message, capturedEvents, stackTrace, reportCapture, assistantSnapshot, includeAttachments) } }
            if (synchronous) task.run() else io.execute(task)
        }
    }

    internal fun queueRealmDeckSavedVariables(context: Context, content: ByteArray, sha256: String): Boolean = runCatching {
        val app = context.applicationContext
        val chunkSize = 512 * 1024
        val chunkCount = ((content.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
        val installationId = synchronized(idLock) {
            val prefs = app.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
            prefs.getString("installationId", null) ?: UUID.randomUUID().toString().also {
                check(prefs.edit().putString("installationId", it).commit())
            }
        }
        val packageInfo = app.packageManager.getPackageInfo(app.packageName, 0)
        val session = sessionId()
        val directory = File(app.filesDir, "diagnostics").apply { mkdirs() }
        val reports = (0 until chunkCount).map { part ->
            val start = part * chunkSize
            val end = minOf(content.size, start + chunkSize)
            val reportId = UUID.randomUUID().toString()
            val data = JSONObject()
                .put("file", "RealmDeckBridge.lua")
                .put("encoding", "base64")
                .put("sha256", sha256)
                .put("part", part + 1)
                .put("parts", chunkCount)
                .put("content", android.util.Base64.encodeToString(content.copyOfRange(start, end), android.util.Base64.NO_WRAP))
            val body = JSONObject()
                .put("schemaVersion", 1)
                .put("reportId", reportId)
                .put("installationId", installationId)
                .put("sessionId", session)
                .put("occurredAt", Instant.now().toString())
                .put("source", "assistant")
                .put("error", JSONObject().put("code", "assistant.trace").put("message", "RealmDeckBridge SavedVariables snapshot"))
                .put("context", JSONObject().put("app", app.packageName).put("build", packageInfo.versionName ?: "unknown")
                    .put("device", JSONObject().put("manufacturer", Build.MANUFACTURER).put("brand", Build.BRAND)
                        .put("model", Build.MODEL).put("device", Build.DEVICE).put("androidVersion", Build.VERSION.RELEASE)
                        .put("sdkInt", Build.VERSION.SDK_INT)).put("game", JSONObject()))
                .put("events", JSONArray())
                .put("performanceSummary", performanceSummary())
                .put("attachments", JSONObject())
                .put("assistant", JSONObject().put("v", 1).put("requestId", UUID.randomUUID().toString())
                    .put("attemptId", UUID.randomUUID().toString()).put("events", JSONArray().put(JSONObject()
                        .put("seq", 1).put("elapsedMs", 0).put("origin", "android").put("stage", "saved_variables")
                        .put("status", "snapshot").put("data", data))))
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            check(bytes.size <= MAX_REPORT_BYTES)
            reportId to bytes
        }
        synchronized(queueLock) {
            val queuedBytes = directory.listFiles()?.filter { it.isFile && it.extension == "json" }?.sumOf { it.length() } ?: 0L
            check(queuedBytes + reports.sumOf { it.second.size.toLong() } <= MAX_QUEUE_BYTES)
            val temporaries = reports.map { (id, bytes) -> File(directory, "$id.tmp").apply { writeBytes(bytes) } }
            val destinations = reports.map { (id, _) -> File(directory, "$id.json") }
            if (!temporaries.indices.all { temporaries[it].renameTo(destinations[it]) }) {
                temporaries.forEach(File::delete)
                destinations.forEach(File::delete)
                error("Unable to queue SavedVariables snapshot")
            }
            pruneLocked(directory, System.currentTimeMillis(), MAX_QUEUE_BYTES)
        }
        schedule(app)
        true
    }.getOrDefault(false)

    @JvmStatic fun captureGraphicsLog(line: String) {
        val trimmed = line.trim().take(MAX_GRAPHICS_MESSAGE_CHARS)
        val lower = trimmed.lowercase()
        val isStandardDxvkLevel = lower.startsWith("warn:") || lower.startsWith("err:")
        val graphicsIdentifier = lower.contains("dxvk") || lower.contains("vulkan") || lower.contains("panvk") || lower.contains("mesa") || lower.contains("mali") || lower.contains("gpu")
        val warningOrFailure = lower.contains("warn") || lower.contains("error") || lower.contains("failed") || lower.contains("failure") || lower.contains("out of memory") || lower.contains("out-of-memory") || lower.contains("oom")
        val isVulkanErrorCode = lower.contains("vk_error_")
        if (!(isStandardDxvkLevel || isVulkanErrorCode || (graphicsIdentifier && warningOrFailure))) return
        synchronized(graphicsLogLock) {
            val existing = graphicsLog.firstOrNull { it.message == trimmed }
            if (existing != null) {
                if (existing.repeats < Int.MAX_VALUE) existing.repeats++
            } else {
                if (graphicsLog.size == MAX_GRAPHICS_ENTRIES) graphicsLog.removeAt(0)
                graphicsLog.add(GraphicsLogEntry(trimmed))
            }
        }
    }

    private fun graphicsLogTextLocked(): String {
        val retained = ArrayList<String>(graphicsLog.size)
        var chars = 0
        var dropped = false
        val truncationMarker = "[older guest graphics records truncated]\n"
        for (entry in graphicsLog.asReversed()) {
            val line = "guest/game-graphics: ${entry.message} (repeats=${entry.repeats})\n"
            if (chars + line.length + truncationMarker.length > MAX_GRAPHICS_BUFFER_CHARS) { dropped = true; continue }
            retained.add(line)
            chars += line.length
        }
        val text = buildString {
            if (dropped) append(truncationMarker)
            retained.forEach(::append)
        }
        return boundedUtf8(text, MAX_GRAPHICS_BUFFER_BYTES, "[guest graphics buffer truncated]\n")
    }

    private fun boundedUtf8(value: String, maxBytes: Int, marker: String): String {
        if (value.toByteArray(Charsets.UTF_8).size <= maxBytes) return value
        val room = maxBytes - marker.toByteArray(Charsets.UTF_8).size
        val result = StringBuilder()
        var used = 0
        var index = 0
        while (index < value.length) {
            val point = Character.codePointAt(value, index)
            val text = String(Character.toChars(point))
            val size = text.toByteArray(Charsets.UTF_8).size
            if (used + size <= room) { result.append(text); used += size } else break
            index += Character.charCount(point)
        }
        return result.append(marker).toString()
    }

    private data class ReportCapture(val context: ReportContext, val graphicsSnapshot: String, val graphicsStartedAtMillis: Long, val reportTimeMillis: Long)

    private fun createAndQueue(context: Context, source: String, code: String, message: String, events: List<String>, stackTrace: String?, capture: ReportCapture, assistant: JSONObject?, includeAttachments: Boolean) {
        val snapshot = capture.context
        val installationId = synchronized(idLock) {
            val prefs = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
            prefs.getString("installationId", null) ?: UUID.randomUUID().toString().also {
                check(prefs.edit().putString("installationId", it).commit())
            }
        }
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val attachments = JSONObject()
        if (source != "assistant" && includeAttachments) {
            val root = snapshot.gameRoot?.let(::File)
            root?.let { gameRoot ->
                addAttachment(attachments, "connectionLog", tail(File(gameRoot, "${WowClientDownloader.FLAVOR_DIR}/Logs/Connection.log")))
            }
            addAttachment(attachments, "wineLog", tail(File(context.getExternalFilesDir(null), "wine_logs/wine_debug.log")))
            stackTrace?.let { addAttachment(attachments, "stackTrace", it) }
            val appLog = runCatching { CrashHandler.getAppLogs(256) }.getOrNull()
            if (!appLog.isNullOrBlank()) addAttachment(attachments, "appLog", appLog)
            val hostGraphicsLogs = runCatching { CrashHandler.getGraphicsLogs(256, capture.graphicsStartedAtMillis, capture.reportTimeMillis) }.getOrNull().orEmpty()
            val graphicsCombined = buildString {
                append(capture.graphicsSnapshot)
                if (hostGraphicsLogs.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(hostGraphicsLogs)
                }
            }
            if (graphicsCombined.isNotBlank()) {
                val redactedGraphics = redact(graphicsCombined)
                attachments.put("graphicsLog", boundedUtf8(redactedGraphics, MAX_GRAPHICS_ATTACHMENT_BYTES, "[redacted graphics log truncated at 32 KiB]\n"))
            }
        }

        val gameContext = snapshot.gameContext?.let(::JSONObject)
        val body = JSONObject()
            .put("schemaVersion", 1)
            .put("reportId", UUID.randomUUID().toString())
            .put("installationId", installationId)
            .put("sessionId", snapshot.sessionId)
            .put("occurredAt", snapshot.occurredAt)
            .put("source", source)
            .put("error", JSONObject().put("code", if (source == "assistant") "assistant.trace" else code).put("message", redact(message).take(1000)))
            .put("context", JSONObject()
                .put("app", context.packageName)
                .put("build", packageInfo.versionName ?: "unknown")
                .put("device", JSONObject()
                    .put("manufacturer", Build.MANUFACTURER)
                    .put("brand", Build.BRAND)
                    .put("model", Build.MODEL)
                    .put("device", Build.DEVICE)
                    .put("androidVersion", Build.VERSION.RELEASE)
                    .put("sdkInt", Build.VERSION.SDK_INT))
                .put("game", gameContext ?: JSONObject()))
            .put("events", JSONArray(if (source == "assistant") emptyList<String>() else events.take(32).map { redact(it).take(500) }))
            .put("performanceSummary", performanceSummary())
            .put("attachments", attachments)
        assistant?.let {
            body.put("assistant", it)
            val metadata = body.getJSONObject("context")
            // Runs on the diagnostic writer. Hash the installed APK once per update, not per event.
            runCatching {
                val prefs = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
                val key = "${packageInfo.lastUpdateTime}:${context.applicationInfo.sourceDir}"
                val sha = prefs.getString("apkSha256", null)?.takeIf { prefs.getString("apkKey", null) == key }
                    ?: fileSha256(File(context.applicationInfo.sourceDir)).also { hash ->
                        prefs.edit().putString("apkKey", key).putString("apkSha256", hash).apply()
                    }
                metadata.put("apkSha256", sha)
            }
            if (it.optJSONArray("events")?.optJSONObject(0)?.optString("stage") == "attempt") {
                snapshot.gameRoot?.let { root -> runCatching {
                    val flavor = File(root, WowClientDownloader.FLAVOR_DIR)
                    val lua = File(flavor, "Interface/AddOns/RealmDeckBridge/WoWForeverAssistantBridge.lua")
                    metadata.put("realmDeckBridgeOnDisk", lua.isFile)
                    if (lua.isFile) metadata.put("realmDeckBridgeLuaSha256", fileSha256(lua))
                    val lastSave = File(flavor, "WTF/Account").listFiles()?.maxOfOrNull { account ->
                        File(account, "SavedVariables/RealmDeckBridge.lua").lastModified()
                    } ?: 0L
                    metadata.put("realmDeckBridgeLastSaveMs", lastSave)
                } }
            }
        }
        val repeatKey = if (source == "assistant") null else RepeatKey(
            snapshot.sessionId, snapshot.gameContext, source, code, body.getJSONObject("error").getString("message"),
            stackTrace?.let {
                java.security.MessageDigest.getInstance("SHA-256")
                    .digest(redact(it).toByteArray(Charsets.UTF_8)).joinToString("") { byte -> "%02x".format(byte) }
            },
        )
        val directory = File(context.filesDir, "diagnostics").apply { mkdirs() }
        val reportId = body.getString("reportId")
        val needsSchedule = synchronized(queueLock) {
            val group = repeatKey?.let(repeatGroups::get)?.takeIf {
                capture.reportTimeMillis - it.firstAt < MAX_QUEUE_AGE_MILLIS &&
                    (it.acknowledged || File(directory, "${it.firstId}.json").isFile)
            }
            if (group != null) {
                val draft = group.draftId?.let { File(directory, "$it.repeat.json") }?.takeIf { it.isFile }
                val summary = draft?.let { JSONObject(it.readText()) } ?: body.also {
                    it.remove("attachments")
                    it.remove("performanceSummary")
                    it.put("events", JSONArray())
                    it.put("repetition", JSONObject().put("firstReportId", group.firstId).put("count", 0L))
                }
                val repetition = summary.getJSONObject("repetition")
                repetition.put("count", repetition.getLong("count") + 1)
                repetition.put("lastOccurredAt", snapshot.occurredAt)
                val id = summary.getString("reportId")
                if (!writeQueued(directory, id, "$id.repeat.json", summary.toString().toByteArray(Charsets.UTF_8))) return
                group.draftId = id
                pruneLocked(directory, System.currentTimeMillis(), MAX_QUEUE_BYTES)
                return@synchronized draft == null
            }
            var bytes = body.toString().toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_REPORT_BYTES) {
                for (key in listOf("appLog", "wineLog", "connectionLog", "stackTrace", "graphicsLog")) {
                    attachments.remove(key)
                    bytes = body.toString().toByteArray(Charsets.UTF_8)
                    if (bytes.size <= MAX_REPORT_BYTES) break
                }
            }
            if (bytes.size > MAX_REPORT_BYTES) return
            if (!writeQueued(directory, reportId, "$reportId.json", bytes)) return
            if (repeatKey != null) {
                repeatGroups[repeatKey] = RepeatGroup(reportId, capture.reportTimeMillis)
                if (repeatGroups.size > 128) repeatGroups.remove(repeatGroups.keys.first())
            }
            pruneLocked(directory, System.currentTimeMillis(), MAX_QUEUE_BYTES)
            true
        }
        if (needsSchedule) schedule(context)
    }

    private fun writeQueued(directory: File, id: String, name: String, bytes: ByteArray): Boolean {
        val temporary = File(directory, "$id.tmp")
        temporary.writeBytes(bytes)
        if (temporary.renameTo(File(directory, name))) return true
        temporary.delete()
        return false
    }

    private fun fileSha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(65536).use { input ->
            val chunk = ByteArray(65536)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                digest.update(chunk, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun addAttachment(target: JSONObject, name: String, value: String?) {
        if (value.isNullOrBlank()) return
        target.put(name, redact(value).toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8).take(MAX_ATTACHMENT_BYTES))
    }

    private fun tail(file: File): String? = runCatching {
        if (!file.isFile) return null
        java.io.RandomAccessFile(file, "r").use { input ->
            val count = minOf(input.length(), MAX_ATTACHMENT_BYTES.toLong()).toInt()
            input.seek((input.length() - count).coerceAtLeast(0L))
            ByteArray(count).also { input.readFully(it) }.toString(Charsets.UTF_8)
        }
    }.getOrNull()

    private fun redact(value: String): String = value
        .replace(Regex("(?i)(password|token|authorization|secret)(\\s*[:=]\\s*)[^\\s,;]+"), "$1$2[redacted]")
        .replace(Regex("(?i)(account(?:name)?|user(?:name)?|email)(\\s*[:=]\\s*)[^\\s,;]+"), "$1$2[redacted]")

    fun schedule(context: Context) {
        val request = OneTimeWorkRequestBuilder<DiagnosticsUploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    internal fun uploadableFiles(directory: File) = directory.listFiles()
        ?.filter { it.extension == "json" && !it.name.endsWith(".rejected.json") && !it.name.endsWith(".repeat.json") }.orEmpty()

    private fun repeatDrafts(directory: File) = directory.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".repeat.json") && isManagedQueueFile(it) }.orEmpty()

    internal fun queuedReports(context: Context): List<File> = synchronized(queueLock) {
        val directory = File(context.filesDir, "diagnostics")
        val reports = uploadableFiles(directory)
        if (reports.isNotEmpty()) return@synchronized reports
        val draft = repeatDrafts(directory).minByOrNull { it.lastModified() } ?: return@synchronized emptyList()
        // Only drafts are mutable. After this rename, every retry sends the exact same bytes.
        val sealed = File(directory, draft.name.removeSuffix(".repeat.json") + ".json")
        check(draft.renameTo(sealed))
        listOf(sealed)
    }

    internal fun prune(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        synchronized(queueLock) {
            pruneLocked(File(context.filesDir, "diagnostics"), nowMillis, MAX_QUEUE_BYTES)
            pruneLocked(File(context.filesDir, "performance"), nowMillis, MAX_PERFORMANCE_QUEUE_BYTES)
        }
    }

    private fun pruneLocked(directory: File, nowMillis: Long, maxBytes: Long) {
        val managed = directory.listFiles()?.filter(::isManagedQueueFile).orEmpty()
        if (managed.isEmpty()) return
        val cutoff = nowMillis - MAX_QUEUE_AGE_MILLIS
        managed.filter { it.lastModified() <= cutoff }.forEach { it.delete() }
        val remaining = managed.filter { it.exists() }
        var totalBytes = remaining.sumOf { it.length() }
        if (totalBytes <= maxBytes) return
        for (file in remaining.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })) {
            if (totalBytes <= maxBytes) break
            val size = file.length()
            if (file.delete()) totalBytes -= size
        }
    }

    private fun isManagedQueueFile(file: File): Boolean {
        if (!file.isFile) return false
        val name = file.name
        val id = when {
            name.endsWith(".rejected.json") -> name.removeSuffix(".rejected.json")
            name.endsWith(".repeat.json") -> name.removeSuffix(".repeat.json")
            name.endsWith(".json") -> name.removeSuffix(".json")
            name.endsWith(".tmp") -> name.removeSuffix(".tmp")
            else -> return false
        }
        return runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
    }

    private const val CLEANUP_WORK_NAME = "diagnostics-local-cleanup"

    internal fun acknowledges(responseBody: String?, reportId: String): Boolean = runCatching {
        val ack = JSONObject(responseBody.orEmpty())
        ack.optBoolean("stored") && ack.optString("reportId") == reportId
    }.getOrDefault(false)

    internal fun rejectFile(file: File): Boolean = synchronized(queueLock) {
        if (!file.exists()) return@synchronized true
        val renamed = file.renameTo(File(file.parentFile, "${file.nameWithoutExtension}.rejected.json"))
        renamed || !file.exists()
    }

    internal fun removeAcknowledgedFile(file: File): Boolean = synchronized(queueLock) {
        repeatGroups.values.firstOrNull { it.firstId == file.nameWithoutExtension }?.acknowledged = true
        if (!file.exists()) return@synchronized true
        val deleted = file.delete()
        deleted || !file.exists()
    }

    internal fun fileOperationNeedsRetry(file: File, operationSucceeded: Boolean): Boolean =
        !operationSucceeded && file.exists()
}

internal class DiagnosticsCleanupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = runCatching {
        Diagnostics.prune(applicationContext)
        Result.success()
    }.getOrElse { Result.retry() }
}

internal class DiagnosticsUploadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val client = OkHttpClient.Builder().callTimeout(java.time.Duration.ofSeconds(10)).build()
        var retryPerformance = false
        val performanceDirectory = File(applicationContext.filesDir, "performance")
        val performanceFiles = Diagnostics.uploadableFiles(performanceDirectory)
        if (performanceFiles.isNotEmpty()) {
            val reports = JSONArray()
            val included = mutableListOf<File>()
            for (file in performanceFiles) {
                val parsed = runCatching {
                    synchronized(Diagnostics.queueLock) { if (file.isFile) JSONObject(file.readText()) else null }
                }.getOrNull() ?: continue
                val candidate = JSONArray(reports.toString()).put(parsed)
                val body = JSONObject().put("schemaVersion", 1).put("reports", candidate).toString()
                if (included.size >= 100 || body.toByteArray(Charsets.UTF_8).size > Diagnostics.MAX_REPORT_BYTES) continue
                reports.put(parsed); included += file
            }
            if (included.isNotEmpty()) {
                val response = try {
                    val body = JSONObject().put("schemaVersion", 1).put("reports", reports).toString()
                    client.newCall(Request.Builder().url("https://wow-forever-mali-backend.vercel.app/api/performance/reports")
                        .post(body.toRequestBody("application/json".toMediaType())).build()).execute()
                } catch (_: Exception) { null }
                if (response == null) retryPerformance = true else response.use {
                    val ack = if (it.isSuccessful) runCatching { JSONObject(it.body?.string().orEmpty()) }.getOrNull() else null
                    if (ack?.optBoolean("stored") == true) {
                        val ids = ack.optJSONArray("reportIds")
                        if (ids != null) for (file in included) {
                            if ((0 until ids.length()).any { n -> ids.optString(n) == file.nameWithoutExtension }) {
                                synchronized(Diagnostics.queueLock) { file.delete() }
                            }
                        }
                    } else if (it.code == 409) {
                        val conflictId = runCatching { JSONObject(it.body?.string().orEmpty()).optString("reportId") }.getOrNull()
                        val conflict = included.firstOrNull { file -> file.nameWithoutExtension == conflictId }
                        retryPerformance = conflict == null || Diagnostics.fileOperationNeedsRetry(conflict, Diagnostics.rejectFile(conflict))
                    } else retryPerformance = true
                }
            }
        }
        if (Diagnostics.uploadableFiles(performanceDirectory).isNotEmpty()) retryPerformance = true
        while (true) {
            val files = runCatching { Diagnostics.queuedReports(applicationContext) }.getOrElse { return Result.retry() }
            if (files.isEmpty()) return if (retryPerformance) Result.retry() else Result.success()
            for (file in files) {
                val reportId = file.nameWithoutExtension
                val response = try {
                    val bytes = synchronized(Diagnostics.queueLock) {
                        if (file.isFile) file.readBytes() else null
                    } ?: continue
                    val request = Request.Builder().url("https://wow-forever-mali-backend.vercel.app/api/diagnostics/reports")
                        .post(bytes.toRequestBody("application/json".toMediaType())).build()
                    client.newCall(request).execute()
                } catch (_: Exception) { return Result.retry() }
                response.use {
                    if (it.code == 429 || it.code >= 500 || it.code == 401 || it.code == 403 || it.code == 404) return Result.retry()
                    if (it.code in setOf(400, 409, 413, 415, 422)) {
                        if (Diagnostics.fileOperationNeedsRetry(file, Diagnostics.rejectFile(file))) return Result.retry()
                        return@use
                    }
                    if (!it.isSuccessful) return Result.retry()
                    if (Diagnostics.acknowledges(it.body?.string(), reportId)) {
                        if (Diagnostics.fileOperationNeedsRetry(file, Diagnostics.removeAcknowledgedFile(file))) return Result.retry()
                    }
                    else return Result.retry()
                }
            }
        }
    }
}
