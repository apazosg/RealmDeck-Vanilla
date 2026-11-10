package app.gamenative

import android.content.Context
import android.os.Build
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
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal object Diagnostics {
    private const val ENDPOINT = "https://wow-forever-mali-backend.vercel.app/api/diagnostics/reports"
    private const val WORK_NAME = "diagnostics-reports"
    private const val MAX_REPORT_BYTES = 1024 * 1024
    private const val MAX_ATTACHMENT_BYTES = 48 * 1024
    private const val MAX_QUEUE_BYTES = 20L * 1024 * 1024
    private const val MAX_QUEUE_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "diagnostics-capture").apply { isDaemon = true } }
    private val idLock = Any()
    internal val queueLock = Any()
    @Volatile private var processSessionId: String? = null
    @Volatile private var gameSessionId: String? = null
    @Volatile private var activeGameContext: JSONObject? = null
    @Volatile private var activeGameRoot: String? = null

    private data class ReportContext(val sessionId: String, val occurredAt: String, val gameRoot: String?, val gameContext: String?)

    fun initialize(context: Context) {
        val app = context.applicationContext
        runCatching {
            val cleanup = PeriodicWorkRequestBuilder<DiagnosticsCleanupWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(CLEANUP_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, cleanup)
        }
        runCatching { io.execute { prune(app) } }
    }

    fun beginGameSession(context: Context, root: File, region: String, mode: String, gpu: String, driver: String) {
        synchronized(idLock) {
            gameSessionId = UUID.randomUUID().toString()
            setGameContext(context, root, region, mode, gpu, driver)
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
        synchronized(idLock) {
            activeGameRoot = root.absolutePath
            activeGameContext = gameContext
        }
    }

    fun endGameSession() {
        synchronized(idLock) {
            gameSessionId = null
            activeGameContext = null
            activeGameRoot = null
        }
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
    ) {
        runCatching {
            val snapshot = synchronized(idLock) {
                ReportContext(sessionId(), Instant.now().toString(), activeGameRoot, activeGameContext?.toString())
            }
            val capturedEvents = events.toList()
            val app = context.applicationContext
            val task = Runnable { runCatching { createAndQueue(app, source, code, message, capturedEvents, stackTrace, snapshot) } }
            if (synchronous) task.run() else io.execute(task)
        }
    }

    private fun createAndQueue(context: Context, source: String, code: String, message: String, events: List<String>, stackTrace: String?, snapshot: ReportContext) {
        val installationId = synchronized(idLock) {
            val prefs = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
            prefs.getString("installationId", null) ?: UUID.randomUUID().toString().also {
                check(prefs.edit().putString("installationId", it).commit())
            }
        }
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val root = snapshot.gameRoot?.let(::File)
        val attachments = JSONObject()
        root?.let { gameRoot ->
            addAttachment(attachments, "connectionLog", tail(File(gameRoot, "${WowClientDownloader.FLAVOR_DIR}/Logs/Connection.log")))
        }
        addAttachment(attachments, "wineLog", tail(File(context.getExternalFilesDir(null), "wine_logs/wine_debug.log")))
        stackTrace?.let { addAttachment(attachments, "stackTrace", it) }
        val appLog = runCatching { CrashHandler.getAppLogs(256) }.getOrNull()
        if (!appLog.isNullOrBlank()) addAttachment(attachments, "appLog", appLog)

        val gameContext = snapshot.gameContext?.let(::JSONObject)
        val body = JSONObject()
            .put("schemaVersion", 1)
            .put("reportId", UUID.randomUUID().toString())
            .put("installationId", installationId)
            .put("sessionId", snapshot.sessionId)
            .put("occurredAt", snapshot.occurredAt)
            .put("source", source)
            .put("error", JSONObject().put("code", code).put("message", redact(message).take(1000)))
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
            .put("events", JSONArray(events.take(32).map { redact(it).take(500) }))
            .put("attachments", attachments)
        var bytes = body.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_REPORT_BYTES) {
            for (key in listOf("appLog", "wineLog", "connectionLog", "stackTrace")) {
                attachments.remove(key)
                bytes = body.toString().toByteArray(Charsets.UTF_8)
                if (bytes.size <= MAX_REPORT_BYTES) break
            }
        }
        if (bytes.size > MAX_REPORT_BYTES) return
        val directory = File(context.filesDir, "diagnostics").apply { mkdirs() }
        val reportId = body.getString("reportId")
        val destination = File(directory, "$reportId.json")
        val temporary = File(directory, "$reportId.tmp")
        synchronized(queueLock) {
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(destination)) {
                temporary.delete()
                return
            }
            pruneLocked(directory, System.currentTimeMillis())
        }
        schedule(context)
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

    internal fun queuedReports(context: Context) = File(context.filesDir, "diagnostics").listFiles()
        ?.filter { it.extension == "json" && !it.name.endsWith(".rejected.json") }.orEmpty()

    internal fun prune(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        synchronized(queueLock) {
            val directory = File(context.filesDir, "diagnostics")
            pruneLocked(directory, nowMillis)
        }
    }

    private fun pruneLocked(directory: File, nowMillis: Long) {
        val managed = directory.listFiles()?.filter(::isManagedQueueFile).orEmpty()
        if (managed.isEmpty()) return
        val cutoff = nowMillis - MAX_QUEUE_AGE_MILLIS
        managed.filter { it.lastModified() <= cutoff }.forEach { it.delete() }
        val remaining = managed.filter { it.exists() }
        var totalBytes = remaining.sumOf { it.length() }
        if (totalBytes <= MAX_QUEUE_BYTES) return
        for (file in remaining.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })) {
            if (totalBytes <= MAX_QUEUE_BYTES) break
            val size = file.length()
            if (file.delete()) totalBytes -= size
        }
    }

    private fun isManagedQueueFile(file: File): Boolean {
        if (!file.isFile) return false
        val name = file.name
        val id = when {
            name.endsWith(".rejected.json") -> name.removeSuffix(".rejected.json")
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
        while (true) {
            val files = Diagnostics.queuedReports(applicationContext)
            if (files.isEmpty()) return Result.success()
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
                    if (it.code in setOf(400, 413, 415, 422)) {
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
