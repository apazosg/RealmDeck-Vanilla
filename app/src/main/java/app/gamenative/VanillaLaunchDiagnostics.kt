package app.gamenative

import com.winlator.core.envvars.EnvVars
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Vanilla-only launch breadcrumbs and one-shot pre-world launch outcomes. */
internal object VanillaLaunchDiagnostics {
    interface Reporter {
        fun breadcrumb(phase: String)
        fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>)
    }

    @Volatile
    internal var reporter: Reporter? = null

    private val lock = Any()
    private var active = false
    private var completed = false
    private var startedAt = 0L
    private var phase = "idle"
    private var status = ""
    private val extras = linkedMapOf<String, Any>()
    private const val MAX_FAILURE_SOURCES_BYTES = 64 * 1024
    private const val LOGCAT_BYTES = 24 * 1024
    private var launchLog = LogTail(MAX_FAILURE_SOURCES_BYTES)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "vanilla-launch-diagnostics").apply { isDaemon = true } }
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "vanilla-launch-timer").apply { isDaemon = true } }
    private var generation = 0L
    private var launchStartedAtMillis = 0L
    private var guestPid: Int? = null
    private var guestDriver: File? = null
    private var mappedDriver: String? = null

    internal interface GuestCapture {
        fun line(line: String)
        fun started(pid: Int)
        fun terminated(status: Int)
    }

    internal fun begin(data: Map<String, Any>) = synchronized(lock) {
        active = true
        completed = false
        startedAt = System.nanoTime() / 1_000_000L
        launchStartedAtMillis = System.currentTimeMillis()
        generation++
        guestPid = null
        guestDriver = null
        mappedDriver = null
        phase = "launch_requested"
        status = ""
        extras.clear()
        extras.putAll(data)
        launchLog = LogTail(MAX_FAILURE_SOURCES_BYTES)
        reporter?.breadcrumb(phase)
    }

    internal fun breadcrumb(nextPhase: String, currentStatus: String? = null) = synchronized(lock) {
        if (!active || completed) return@synchronized
        phase = nextPhase
        if (currentStatus != null) status = currentStatus
        reporter?.breadcrumb(nextPhase)
    }

    internal fun update(data: Map<String, Any>) = synchronized(lock) {
        if (active && !completed) extras.putAll(data)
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
            if (!active || completed) return null
            extras.putAll(snapshot)
            extras["adrenotools_driver_candidate"] = driver != null
            guestDriver = driver
            val session = generation
            return object : GuestCapture {
                override fun line(line: String) = synchronized(lock) {
                    if (active && !completed && session == generation) launchLog.add(redact(line).trimEnd())
                }

                override fun started(pid: Int) = synchronized(lock) {
                    if (!active || completed || session != generation) return@synchronized
                    guestPid = pid
                    if (driver != null) for (delay in listOf(100L, 400L, 1200L, 3000L, 6000L)) {
                        timer.schedule({
                            if (synchronized(lock) { completed || session != generation || mappedDriver != null }) return@schedule
                            val mapped = readMappedDriver(pid, driver) ?: return@schedule
                            synchronized(lock) { if (session == generation && !completed) mappedDriver = mapped }
                        }, delay, TimeUnit.MILLISECONDS)
                    }
                }

                override fun terminated(status: Int) = synchronized(lock) {
                    if (!active || completed || session != generation) return@synchronized
                    completed = true
                    val event = if (status == -1) "launch_failed" else "launch_returned_to_launcher"
                    capture(if (status == -1) IllegalStateException("guest exec failed") else null, event, status)
                }
            }
        }
    }

    internal fun isPending(): Boolean = synchronized(lock) { active && !completed }

    internal fun dismiss() = synchronized(lock) {
        if (active) completed = true
    }

    internal fun preparationFailed(error: Throwable) = synchronized(lock) {
        if (!active || completed) return@synchronized
        completed = true
        capture(error, "launch_failed", null)
    }

    internal fun firstFrame() = synchronized(lock) {
        if (!active || completed) return@synchronized
        completed = true
        reporter?.breadcrumb("first_frame")
    }

    internal fun returned(exitStatus: Int? = null) = synchronized(lock) {
        if (!active || completed) return@synchronized
        completed = true
        capture(null, "launch_returned_to_launcher", exitStatus)
    }

    private fun capture(error: Throwable?, event: String, exitStatus: Int?) {
        val data = LinkedHashMap(extras)
        data["elapsed_ms"] = (System.nanoTime() / 1_000_000L - startedAt).coerceAtLeast(0L)
        data["last_phase"] = phase
        if (status.isNotBlank()) data["last_status"] = status
        if (exitStatus != null) data["guest_exit_status"] = exitStatus
        if (exitStatus != null && exitStatus in 129..192) data["guest_signal"] = exitStatus - 128
        val currentReporter = reporter
        if (currentReporter == null) return
        val capturedLog = launchLog.toString()
        val pid = guestPid
        val driver = guestDriver
        val mapped = mappedDriver
        val since = launchStartedAtMillis
        val end = System.currentTimeMillis()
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
            val logcat = readGraphicsLogcat(since, end)
            val suffix = if (logcat.isBlank()) "" else "\n--- filtered UID logcat ---\n$logcat"
            failureData["_launch_log"] = boundedUtf8(capturedLog, MAX_FAILURE_SOURCES_BYTES - suffix.toByteArray().size) + suffix
            currentReporter.captureFailure(error, event, failureData)
        }
    }

    private fun readGraphicsLogcat(since: Long, until: Long): String = runCatching {
        val uid = android.os.Process.myUid()
        val process = ProcessBuilder("logcat", "-d", "-v", "epoch", "-T", "${since / 1000}.${(since % 1000).toString().padStart(3, '0')}", "--uid", uid.toString())
            .redirectErrorStream(true).start()
        val timeout = timer.schedule({ process.destroyForcibly() }, 3, TimeUnit.SECONDS)
        try {
            val selected = LogTail(LOGCAT_BYTES)
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val timestamp = line.trimStart().substringBefore(' ').toDoubleOrNull()
                    if (timestamp != null && (timestamp * 1000).toLong() in since..until && GRAPHICS_LOG_PATTERN.containsMatchIn(line)) {
                        selected.add(redact(line))
                    }
                }
            }
            selected.toString()
        } finally {
            timeout.cancel(false)
            process.destroyForcibly()
        }
    }.getOrDefault("")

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
    private val GRAPHICS_LOG_PATTERN = Regex("(?i)turnip|adreno|kgsl|vulkan|linker|mesa|panvk|dxvk|fatal|signal|sigsegv|sigabrt|error|failed|failure|assert|crash|out of memory")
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

        override fun toString() = entries.joinToString("") { it.first }
    }
}
