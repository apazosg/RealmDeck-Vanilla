package app.gamenative.ui.screen.wow

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Incrementally watches a connection log for a new Classic Forever Glue login attempt. */
internal class ClassicForeverLoginSignal(
    private val logFile: File,
    private val armedAtMillis: Long = System.currentTimeMillis(),
    private val onEvent: (Event) -> Unit = {},
    private val onFreshLoginError: (Int) -> Unit = {},
) {
    enum class Kind { PRIVATE_GLUE, AUTHENTICATION, REALM_LIST, REALM_CONNECTION, IDENTITY_REJECTION, FATAL_LOGIN_ERROR }
    data class Event(
        val attempt: Int,
        val kind: Kind,
        val code: Int? = null,
        val eventWallMillis: Long,
        val readWallMillis: Long,
        val readMonotonicNanos: Long,
    )
    private var cursor = if (logFile.isFile) logFile.length() else 0L
    private var fileKey = readFileKey()
    private var cursorFingerprint = readTail(cursor) ?: byteArrayOf()
    private val partialLine = ByteArrayOutputStream()
    private var discardingLongLine = false
    private var attempt = 0
    private var activePrivateAttempt = false
    private var lastGlueEventMillis: Long? = null
    private var newestPrivateGlueMillis = Long.MIN_VALUE

    /** Returns true only after a complete, newly appended private-server login line is observed. */
    fun poll(
        nowMillis: Long = System.currentTimeMillis(),
        readMonotonicNanos: Long = System.nanoTime(),
    ): Boolean {
        if (!logFile.isFile) return false

        val length = logFile.length()
        val currentFileKey = readFileKey()
        val replaced = fileKey != null && currentFileKey != null && fileKey != currentFileKey
        val rewritten = length < cursor || cursorFingerprint.isNotEmpty() &&
            readTail(cursor)?.let { !it.contentEquals(cursorFingerprint) } == true
        if (replaced || rewritten) {
            cursor = 0L
            partialLine.reset()
            discardingLongLine = false
            cursorFingerprint = byteArrayOf()
            activePrivateAttempt = false
            lastGlueEventMillis = null
        }
        fileKey = currentFileKey ?: fileKey

        if (length <= cursor) return false
        val bytes = try {
            RandomAccessFile(logFile, "r").use { input ->
                val available = (input.length() - cursor).coerceAtLeast(0L)
                val count = minOf(MAX_READ_BYTES.toLong(), available).toInt()
                if (count == 0) return false
                input.seek(cursor)
                val buffer = ByteArray(count)
                var read = 0
                while (read < count) {
                    val amount = input.read(buffer, read, count - read)
                    if (amount <= 0) break
                    read += amount
                }
                buffer.copyOf(read)
            }
        } catch (_: Exception) {
            return false
        }
        if (bytes.isEmpty()) return false

        cursor += bytes.size
        val detected = consume(bytes, nowMillis, readMonotonicNanos)
        cursorFingerprint = readTail(cursor) ?: cursorFingerprint
        return detected
    }

    private fun consume(bytes: ByteArray, nowMillis: Long, readMonotonicNanos: Long): Boolean {
        var detected = false
        for (byte in bytes) {
            if (byte == '\n'.code.toByte()) {
                if (!discardingLongLine) {
                    val line = String(partialLine.toByteArray(), Charsets.UTF_8).removeSuffix("\r")
                    val glue = parseGlue(line, nowMillis)
                    if (glue != null && (!glue.first || glue.second > newestPrivateGlueMillis)) {
                        attempt++
                        activePrivateAttempt = glue.first
                        lastGlueEventMillis = glue.second
                        if (activePrivateAttempt) {
                            newestPrivateGlueMillis = glue.second
                            detected = true
                            emit(Kind.PRIVATE_GLUE, glue.second, nowMillis, readMonotonicNanos)
                        }
                    }
                    freshAuthenticationResult(line, nowMillis)?.let { (code, time) ->
                        if (activePrivateAttempt && time >= (lastGlueEventMillis ?: Long.MAX_VALUE)) {
                            emit(Kind.AUTHENTICATION, time, nowMillis, readMonotonicNanos, code)
                        }
                    }
                    freshNumericLoginError(line, nowMillis)?.let { (code, time) ->
                        if (activePrivateAttempt && time >= (lastGlueEventMillis ?: Long.MAX_VALUE)) {
                            emit(Kind.FATAL_LOGIN_ERROR, time, nowMillis, readMonotonicNanos, code)
                            onFreshLoginError(code)
                        }
                    }
                    freshIdentityRejection(line, nowMillis)?.let { (time, group) ->
                        if (activePrivateAttempt && time >= (lastGlueEventMillis ?: Long.MAX_VALUE)) {
                            emit(Kind.IDENTITY_REJECTION, time, nowMillis, readMonotonicNanos, group)
                        }
                    }
                }
                partialLine.reset()
                discardingLongLine = false
            } else if (!discardingLongLine) {
                if (partialLine.size() < MAX_LINE_BYTES) {
                    partialLine.write(byte.toInt())
                } else {
                    partialLine.reset()
                    discardingLongLine = true
                }
            }
        }
        return detected
    }

    private fun parseGlue(line: String, nowMillis: Long): Pair<Boolean, Long>? {
        val event = GLUE_EVENT_PATTERN.find(line) ?: return null
        val time = parseFreshTimestamp(event.groupValues[1], nowMillis) ?: return null
        val fields = line.substring(event.range.last + 1)
        return (LOGIN_TYPE_PATTERN.containsMatchIn(fields) && LOGIN_PORTAL_PATTERN.containsMatchIn(fields)) to time
    }

    private fun freshNumericLoginError(line: String, nowMillis: Long): Pair<Int, Long>? {
        val event = LOGIN_ERROR_PATTERN.find(line) ?: return null
        val code = event.groupValues.getOrNull(2)?.toIntOrNull() ?: return null
        val timestamp = event.groupValues.getOrNull(1) ?: return null
        return parseFreshTimestamp(timestamp, nowMillis)?.let { code to it }
    }

    private fun freshAuthenticationResult(line: String, nowMillis: Long): Pair<Int, Long>? {
        val event = AUTH_RESULT_PATTERN.find(line) ?: return null
        val result = event.groupValues[2].trim()
        val code = when (result) {
            "ERROR_OK" -> 0
            else -> result.removePrefix("(enum)").trim().toIntOrNull()?.takeIf { it in 0..999 }
        } ?: return null
        val time = parseFreshTimestamp(event.groupValues[1], nowMillis) ?: return null
        return code to time
    }

    private fun freshIdentityRejection(line: String, nowMillis: Long): Pair<Long, Int>? {
        val event = IDENTITY_REJECTION_PATTERN.find(line) ?: return null
        val time = parseFreshTimestamp(event.groupValues[1], nowMillis) ?: return null
        return time to (event.groupValues[2].toIntOrNull() ?: return null)
    }

    private fun emit(kind: Kind, eventMillis: Long, readMillis: Long, readNanos: Long, code: Int? = null) {
        onEvent(Event(attempt, kind, code, eventMillis, readMillis, readNanos))
    }

    private fun parseFreshTimestamp(timestamp: String, nowMillis: Long): Long? {
        val upperBoundMillis = nowMillis + FUTURE_TIMESTAMP_SLACK_MILLIS
        if (upperBoundMillis < armedAtMillis) return null
        val upperYear = Calendar.getInstance().apply { timeInMillis = upperBoundMillis }.get(Calendar.YEAR)
        val date = timestamp.substringBefore(' ')
        val time = timestamp.substringAfter(' ')
        for (year in upperYear downTo upperYear - 1) {
            val dateTime = "$date/$year $time"
            val formatter = SimpleDateFormat("M/d/yyyy H:mm:ss.SSS", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getDefault()
            }
            val position = ParsePosition(0)
            val parsed = formatter.parse(dateTime, position) ?: continue
            if (position.index == dateTime.length && parsed.time in armedAtMillis..upperBoundMillis) return parsed.time
        }
        return null
    }

    private fun readFileKey(): Any? = try {
        Files.readAttributes(logFile.toPath(), BasicFileAttributes::class.java).fileKey()
    } catch (_: Exception) {
        null
    }

    private fun readTail(end: Long): ByteArray? {
        if (end <= 0L) return byteArrayOf()
        return try {
            RandomAccessFile(logFile, "r").use { input ->
                if (input.length() < end) return null
                val count = minOf(FINGERPRINT_BYTES.toLong(), end).toInt()
                ByteArray(count).also {
                    input.seek(end - count)
                    input.readFully(it)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val MAX_READ_BYTES = 56 * 1024
        const val MAX_LINE_BYTES = 4 * 1024
        const val FINGERPRINT_BYTES = 4 * 1024
        const val FUTURE_TIMESTAMP_SLACK_MILLIS = 1_000L
        val GLUE_EVENT_PATTERN = Regex("""^(\d{1,2}/\d{1,2} \d{1,2}:\d{2}:\d{2}\.\d{3})\s+\[[A-Za-z]+\]\[Connection\] Glue login started\s+""")
        val LOGIN_TYPE_PATTERN = Regex("""(?:^|\s)loginType="\(enum\)0"(?:\s|$)""")
        val LOGIN_PORTAL_PATTERN = Regex("""(?:^|\s)loginPortal="auth\.gpon\.com\.co:1119"(?:\s|$)""")
        val LOGIN_ERROR_PATTERN = Regex("""^(\d{1,2}/\d{1,2} \d{1,2}:\d{2}:\d{2}\.\d{3})\s+\[[A-Za-z]+\]\[Connection\] Fatal login error received\s+result="(?:\(enum\))?\s*\(?([0-9]{1,5})\)?"(?:\s|$)""")
        // Provenance: sanitized observed samples documented in MALI_PORT.md and the allowlisted result field in safe_login_evidence.py.
        val AUTH_RESULT_PATTERN = Regex("""^(\d{1,2}/\d{1,2} \d{1,2}:\d{2}:\d{2}\.\d{3})\s+\[[A-Za-z]+\]\[Connection\] Battle\.net logon completed result="([A-Za-z_]+|\(enum\)\s*[0-9]{1,3}|[0-9]{1,3})"(?:\s|$)""")
        val IDENTITY_REJECTION_PATTERN = Regex("""^(\d{1,2}/\d{1,2} \d{1,2}:\d{2}:\d{2}\.\d{3})\s+.*?Protocol error: server identity check failed regionGroup="([0-9]{1,3})"(?:\s|$)""")
    }
}
