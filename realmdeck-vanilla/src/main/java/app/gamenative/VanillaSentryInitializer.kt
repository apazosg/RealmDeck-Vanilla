package app.gamenative

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import io.sentry.Breadcrumb
import io.sentry.Attachment
import io.sentry.IScope
import io.sentry.ScopeCallback
import io.sentry.Sentry
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.timber.SentryTimberIntegration
import app.gamenative.ui.screen.wow.readHdTelemetry
import app.gamenative.ui.screen.wow.redactDownloadMessage
import app.gamenative.ui.screen.xserver.VanillaTouchDiagnostics
import io.sentry.SentryEvent
import io.sentry.protocol.Message

/** Vanilla-only startup hook; keeps references to the SDK out of the shared Application. */
class VanillaSentryInitializer : ContentProvider() {
    @Suppress("DEPRECATION") // Set the legacy PII flag as well as the current data collection policy.
    override fun onCreate(): Boolean {
        val app = context ?: return false
        if (!BuildConfig.VANILLA_CLIENT) return false

        SentryAndroid.init(app) { options ->
            options.release = "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
            options.environment = if (BuildConfig.DEBUG) "debug" else "production"
            options.isSendDefaultPii = false
            options.dataCollection.userInfo = false
            options.dataCollection.filePaths = false
            options.isAttachScreenshot = false
            options.isAttachViewHierarchy = false
            options.isEnableAutoSessionTracking = true
            options.tracesSampleRate = if (BuildConfig.DEBUG) 1.0 else 0.1
            options.setTracePropagationTargets(emptyList())
            options.isEnableUserInteractionTracing = false
            options.logs.isEnabled = true
            // Timber messages can contain game paths, data, and raw guest logs.
            options.integrations.removeAll { it is SentryTimberIntegration }
            options.beforeBreadcrumb = SentryOptions.BeforeBreadcrumbCallback { breadcrumb, _ ->
                breadcrumb.takeIf { it.category == LAUNCH_CATEGORY }
            }
            options.beforeSend = vanillaBeforeSend(
                loadInstallationId = { Diagnostics.installationId(app) },
                loadHdTelemetry = { readHdTelemetry(app) },
            )
            options.beforeSendTransaction = SentryOptions.BeforeSendTransactionCallback { transaction, _ ->
                transaction.apply { user = null }
            }
        }
        if (Sentry.isEnabled()) {
            val perfPrefs = app.getSharedPreferences(VANILLA_PERF, Context.MODE_PRIVATE)
            VanillaLaunchDiagnostics.reporter = LaunchReporter(
                VanillaPerfQuota(
                    nowMs = System::currentTimeMillis,
                    readReports = { perfPrefs.all.filterKeys { it.startsWith("driver:") }.mapValues { it.value as Long } },
                    writeReports = { reports ->
                        val editor = perfPrefs.edit().clear()
                        reports.forEach { (key, time) -> editor.putLong(key, time) }
                        editor.commit()
                    },
                ),
            )
            VanillaTouchDiagnostics.reporter = { type, data ->
                val name = "vanilla_touch_${type.id}"
                Sentry.captureEvent(SentryEvent().apply {
                    message = Message().apply { setMessage(name) }
                    level = if (type.warning) SentryLevel.WARNING else SentryLevel.INFO
                    fingerprints = listOf(name)
                    contexts["vanilla_touch"] = data
                    data["launch_id"]?.let { setExtra("launch_id", it) }
                })
            }
        }
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0

    private class LaunchReporter(private val perfQuota: VanillaPerfQuota) : VanillaLaunchDiagnostics.Reporter {
        override fun capturePerf(data: Map<String, Any>) {
            if (BuildConfig.VANILLA_CLIENT && Sentry.isEnabled() && perfQuota.tryAcquire(data["container_driver"] as? String)) {
                Sentry.getGlobalScope().captureVanillaPerf(data)
            }
        }

        override fun breadcrumb(phase: String) {
            breadcrumb(phase, VanillaLaunchDiagnostics.currentLaunchId())
        }

        override fun breadcrumb(phase: String, launchId: String?) {
            Sentry.addBreadcrumb(Breadcrumb().apply {
                category = LAUNCH_CATEGORY
                message = phase
                level = SentryLevel.INFO
                if (launchId != null) data["launch_id"] = launchId
            })
        }

        override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) {
            val eventScope = ScopeCallback { scope ->
                scope.setTag("launch.outcome", event)
                val context = LinkedHashMap(data)
                val launchLog = context.remove("_launch_log") as? String
                scope.setContexts("vanilla_launch", context)
                if (!launchLog.isNullOrBlank()) {
                    scope.addAttachment(Attachment(launchLog.toByteArray(Charsets.UTF_8), "vanilla-launch.log"))
                }
            }
            if (error == null) Sentry.captureMessage(event, SentryLevel.ERROR, eventScope)
            else Sentry.captureException(error, eventScope)
        }

        override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) {
            Sentry.captureMessage(event, SentryLevel.ERROR, ScopeCallback { scope ->
                scope.setTag("graphics.event", event)
                scope.fingerprint = listOf(event, signature)
                val context = LinkedHashMap(data)
                val log = context.remove("graphics_log") as? String
                scope.setContexts("graphics", context)
                if (!log.isNullOrBlank()) scope.addAttachment(Attachment(log.toByteArray(Charsets.UTF_8), "graphics-runtime.log"))
            })
        }
    }

    private companion object {
        const val LAUNCH_CATEGORY = "vanilla.launch"
    }
}

private const val VANILLA_PERF = "vanilla_perf"
private const val PERF_HOUR_MS = 60 * 60 * 1000L
internal fun IScope.captureVanillaPerf(data: Map<String, Any>) {
    val event = SentryEvent().apply {
        message = Message().apply { setMessage(VANILLA_PERF) }
        level = SentryLevel.INFO
        fingerprints = listOf(VANILLA_PERF)
        contexts[VANILLA_PERF] = data
    }
    // Do not include the current scope's session: its envelope item carries a device ID.
    client.captureEvent(event, null, null)
}

private val perfFields = setOf(
    "fps_avg_x10", "fps_p10_x10", "fps_p50_x10", "fps_p90_x10", "intervals_below_30_fps",
    "fps_limit_enabled", "display_refresh_hz", "window_updates_avg_x10",
    "sample_count", "active_duration_ms", "frames_source",
    "container_driver", "gpu_renderer", "display_renderer", "container_resolution", "screen_size",
    "render_scale_percent", "model", "release", "build", "launch_id", "hd_mode", "hd_helper", "hud_acquired", "hud_active_ms", "hud_missing_ms",
    "hud_last_sample_age_ms", "hud_advance", "hud_frozen_ms", "hud_frees",
    "pixelCopy_avg_us", "pixelCopy_max_ms", "decode_avg_us", "decode_max_ms",
    "calibrate_avg_us", "calibrate_max_ms", "sampleInterval_avg_us", "sampleInterval_max_ms",
    "touch_failure_dist", "fps_samples_x10",
    "pixelCopy_count", "decode_count", "calibrate_count", "sampleInterval_count",
)

internal class VanillaPerfQuota(
    private val nowMs: () -> Long,
    private val readReports: () -> Map<String, Long>,
    private val writeReports: (Map<String, Long>) -> Boolean,
) {
    @Synchronized
    fun tryAcquire(driver: String?): Boolean {
        val now = nowMs()
        val recent = readReports().filterValues { now - it < PERF_HOUR_MS }
        val key = "driver:${driver.orEmpty().trim().lowercase()}"
        if (key in recent || recent.size >= 4) return false
        return writeReports(recent + (key to now))
    }
}

internal fun vanillaBeforeSend(
    loadInstallationId: () -> String,
    loadHdTelemetry: () -> Map<String, String> = { emptyMap() },
): SentryOptions.BeforeSendCallback {
    val installationId by lazy(LazyThreadSafetyMode.SYNCHRONIZED, loadInstallationId)
    return SentryOptions.BeforeSendCallback { event, hint ->
        event.user = null
        val hdTelemetry = loadHdTelemetry()
        if (event.message?.message == VANILLA_PERF) {
            // Scope and SDK processors may have added data that is not part of this summary.
            val perf = event.contexts[VANILLA_PERF] as? Map<*, *>
            event.contexts.clear()
            event.contexts[VANILLA_PERF] = perfFields.mapNotNull { key ->
                perf?.get(key)?.let { key to it }
            }.toMap()
            event.tags = hdTelemetry
            event.breadcrumbs = emptyList()
            event.extras = emptyMap()
            event.request = null
            event.serverName = null
            event.transaction = null
            event.threads = null
            event.exceptions = null
            event.setModules(null)
            event.debugMeta = null
            hint.clearAttachments()
            hint.screenshot = null
            hint.viewHierarchy = null
            hint.threadDump = null
            hint.tombstone = null
            hint.setEnvelopeItems(emptyList())
            return@BeforeSendCallback event
        }
        event.setTag("installation_id", installationId)
        for ((key, value) in hdTelemetry) event.setTag(key, value)
        val isDownloadFailure = event.getTag("download.failure") == "download_failed"
        if (event.contexts.containsKey("vanilla_touch")) hint.clearAttachments()
        event.exceptions?.forEach { exception ->
            exception.value = exception.value?.let {
                if (isDownloadFailure) redactDownloadMessage(it) else VanillaLaunchDiagnostics.redact(it)
            }
        }
        if (isDownloadFailure) {
            hint.clearAttachments()
            event.request = null
            event.breadcrumbs = emptyList()
            event.extras = emptyMap()
            val downloadContext = event.contexts["download"]
            event.contexts.clear()
            if (downloadContext != null) event.contexts["download"] = downloadContext
        }
        event
    }
}
