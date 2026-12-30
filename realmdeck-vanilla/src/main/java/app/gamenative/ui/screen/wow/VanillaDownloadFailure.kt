package app.gamenative.ui.screen.wow

import io.sentry.ScopeCallback
import io.sentry.Sentry
import io.sentry.SentryLevel

internal data class VanillaDownloadFailureSnapshot(
    val phase: String = "manifest",
    val percent: Int = 0,
    val file: String? = null,
    val bytesWritten: Long = 0,
    val expectedSize: Long? = null,
    val attempt: Int = 1,
    val attempts: Int = 1,
    val httpStatus: Int? = null,
)

internal class VanillaDownloadProgress {
    @Volatile var snapshot = VanillaDownloadFailureSnapshot()

    fun update(change: VanillaDownloadFailureSnapshot.() -> VanillaDownloadFailureSnapshot) {
        snapshot = snapshot.change()
    }
}

internal fun interface VanillaDownloadFailureReporter {
    fun capture(error: Throwable?, data: Map<String, Any>)
}

internal fun reportVanillaDownloadFailure(
    error: Throwable?,
    snapshot: VanillaDownloadFailureSnapshot,
    reporter: VanillaDownloadFailureReporter,
) {
    val data = linkedMapOf<String, Any>(
        "phase" to snapshot.phase,
        "percent" to snapshot.percent.coerceIn(0, 100),
        "bytes_written" to snapshot.bytesWritten.coerceAtLeast(0),
        "attempt" to snapshot.attempt.coerceAtLeast(1),
        "attempts" to snapshot.attempts.coerceAtLeast(1),
    )
    snapshot.file?.let { data["file"] = redactDownloadMessage(it.substringAfterLast('/').substringAfterLast('\\')) }
    snapshot.expectedSize?.let { data["expected_size"] = it.coerceAtLeast(0) }
    snapshot.httpStatus?.let { data["http_status"] = it }
    error?.message?.takeIf(String::isNotBlank)?.let { data["message"] = redactDownloadMessage(it) }
    error?.cause?.message?.takeIf(String::isNotBlank)?.let { data["cause_message"] = redactDownloadMessage(it) }
    reporter.capture(error, data)
}

internal fun redactDownloadMessage(message: String): String = message
    .replace(Regex("(?i)https?://\\S+"), "[url]")
    .replace(Regex("(?<![\\w])(?:[A-Za-z]:)?[/\\\\][^\\r\\n]*"), "[path]")
    .replace(Regex("[\\w.+%-]+@[\\w.-]+\\.[A-Za-z]{2,}"), "[email]")
    .replace(Regex("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.])"), "[ip]")

internal object VanillaDownloadSentryReporter : VanillaDownloadFailureReporter {
    override fun capture(error: Throwable?, data: Map<String, Any>) {
        val scope = ScopeCallback { current ->
            current.clearBreadcrumbs()
            current.setTag("download.failure", "download_failed")
            current.fingerprint = listOf("download_failed")
            current.setContexts("download", data)
        }
        val message = data["message"] as? String
        if (error == null) Sentry.captureMessage(message ?: "download_failed", SentryLevel.ERROR, scope)
        else Sentry.captureException(error, scope)
    }
}
