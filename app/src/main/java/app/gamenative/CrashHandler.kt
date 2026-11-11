package app.gamenative

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A local running crash handler.
 * Any uncaught exceptions will be saved located locally in a text file, aka: Crash Report.
 * File location: /<user storage>/Android/data/app.gamenative/files/crash_logs/
 */
class CrashHandler(
    private val context: Context,
    private val defaultHandler: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {

    companion object {
        private const val LOG_CAT_COUNT = 256
        private const val CRASH_FILE_HISTORY_COUNT = 1

        val timestamp: String
            get() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.getDefault()).format(Date())

        /**
         * Logcat command
         */
        private fun logcatCommand(count: Int): String = "logcat -d -t $count --pid=${android.os.Process.myPid()}"

        fun initialize(context: Context) {
            val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
            val crashHandler = CrashHandler(context.applicationContext, defaultHandler)
            Thread.setDefaultUncaughtExceptionHandler(crashHandler)
        }

        /**
         * Helper method to get logcat info live
         */
        fun getAppLogs(lineCount: Int = LOG_CAT_COUNT): String {
            var process: Process? = null
            var reader: BufferedReader? = null

            return try {
                process = Runtime.getRuntime().exec(logcatCommand(lineCount))
                reader = BufferedReader(InputStreamReader(process.inputStream))

                val log = StringBuilder()
                var line: String?

                while (reader.readLine().also { line = it } != null) {
                    log.append(line).append("\n")
                }

                log.toString()
            } catch (e: Exception) {
                "Failed to capture logs: ${e.message}"
            } finally {
                reader?.close()
                process?.destroy()
            }
        }

        fun getGraphicsLogs(lineCount: Int = LOG_CAT_COUNT, startTimeMillis: Long, endTimeMillis: Long): String {
            var process: Process? = null
            return try {
                val uid = android.os.Process.myUid()
                process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", lineCount.toString(), "-v", "epoch", "--uid=$uid", "*:W"))
                val output = StringBuilder()
                var outputBytes = 0
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val fields = line.trim().split(' ').filter { it.isNotEmpty() }
                        if (fields.size < 5) return@forEach
                        val timeParts = fields[0].split('.', limit = 2)
                        val seconds = timeParts.getOrNull(0)?.toLongOrNull() ?: return@forEach
                        val millis = (timeParts.getOrNull(1)?.padEnd(3, '0')?.take(3)?.toLongOrNull() ?: 0L)
                        val timestamp = seconds * 1000L + millis
                        if (timestamp < startTimeMillis || timestamp > endTimeMillis) return@forEach
                        val pid = fields[1].toIntOrNull() ?: return@forEach
                        val lower = line.lowercase()
                        if (lower.contains("vulkan") || lower.contains("panvk") || lower.contains("mali") || lower.contains("mesa") || lower.contains("dxvk") || lower.contains("egl") || lower.contains("renderer") || lower.contains("gpu")) {
                            val origin = if (pid == android.os.Process.myPid()) "host/app-renderer" else "guest/driver"
                            val addition = "$origin: $line\n"
                            val additionBytes = addition.toByteArray(Charsets.UTF_8).size
                            if (outputBytes + additionBytes > 16 * 1024) return@forEach
                            output.append(addition)
                            outputBytes += additionBytes
                        }
                    }
                }
                output.toString()
            } catch (_: Exception) {
                ""
            } finally {
                process?.destroy()
            }
        }
    }

    private val crashFileDir by lazy {
        File(context.getExternalFilesDir(null), "crash_logs").apply {
            if (!exists()) mkdirs()
        }
    }

    private val recentLogcat: String
        get() = try {
            val process = Runtime.getRuntime().exec("logcat -d -t $LOG_CAT_COUNT --pid=${android.os.Process.myPid()}")
            process.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            "Failed to retrieve logcat: ${e.message}"
        }

    private val cleanupOldCrashFiles: () -> Unit = {
        crashFileDir.listFiles()?.let { files ->
            if (files.size > CRASH_FILE_HISTORY_COUNT) {
                files.sortByDescending { it.lastModified() }
                files.drop(CRASH_FILE_HISTORY_COUNT).forEach { it.delete() }
            }
        }
    }

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        runCatching { saveCrashToFile(throwable) }
        val stack = StringWriter().apply { throwable.printStackTrace(PrintWriter(this)) }.toString()
        runCatching { Diagnostics.report(context, "crash", throwable.javaClass.name, throwable.message ?: "Uncaught exception", stackTrace = stack, synchronous = true) }
        defaultHandler?.uncaughtException(thread, throwable)
    }

    private fun saveCrashToFile(throwable: Throwable) {
        try {
            val stackTrace = StringWriter().apply {
                val pw = PrintWriter(this)
                throwable.printStackTrace(pw)
            }.toString()

            val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.getDefault()).format(Date())
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)

            val crashReport = buildString {
                appendLine("Timestamp: $timestamp")
                appendLine("App Version: ${packageInfo.versionName} (${packageInfo.longVersionCode})")
                appendLine()
                appendLine("---------- Device Information ----------")
                appendLine("${android.os.Build.MANUFACTURER} - ${android.os.Build.BRAND} - ${android.os.Build.MODEL}")
                appendLine("Android Version: ${android.os.Build.VERSION.RELEASE}")
                appendLine()
                appendLine("---------- Cause ----------")
                appendLine("Exception: ${throwable.javaClass.name}")
                appendLine("Message: ${throwable.message}")
                appendLine()
                appendLine("---------- Stack Trace ----------")
                appendLine(stackTrace)
                appendLine()
                appendLine("---------- Logcat ----------")
                appendLine(recentLogcat)
            }

            File(crashFileDir, "pluvia_crash_$timestamp.txt").writeText(crashReport)

            cleanupOldCrashFiles()
        } catch (e: Exception) {
            defaultHandler?.uncaughtException(Thread.currentThread(), throwable)
        }
    }
}
