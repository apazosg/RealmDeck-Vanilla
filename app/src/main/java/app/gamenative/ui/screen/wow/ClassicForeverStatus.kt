package app.gamenative.ui.screen.wow

import android.content.Context
import app.gamenative.utils.Net
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.DateTimeException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal const val CLASSIC_FOREVER_STATUS_URL = "https://cdn.gpon.com.co/status.json"

private fun parseTimestamp(value: String): Long? = try {
    OffsetDateTime.parse(value).toInstant().toEpochMilli()
} catch (_: DateTimeException) {
    try {
        Instant.parse(value).toEpochMilli()
    } catch (_: DateTimeException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
} catch (_: ArithmeticException) {
    null
}

data class ClassicForeverFeed(
    val updated: String,
    val clientBuilds: List<String>?,
    val realmName: String?,
    val login: Boolean?,
    val world: Boolean?,
    val maintenance: Boolean?,
    val message: String?,
) {
    fun buildAdmission(localBuild: String?): BuildAdmission {
        val normalizedBuild = localBuild?.let(::normalizeClassicBuild) ?: return BuildAdmission.UNKNOWN
        val builds = clientBuilds ?: return BuildAdmission.UNKNOWN
        return if (builds.contains(normalizedBuild)) BuildAdmission.ANNOUNCED else BuildAdmission.NOT_ANNOUNCED
    }
}

enum class BuildAdmission { ANNOUNCED, NOT_ANNOUNCED, UNKNOWN }

internal fun normalizeClassicBuild(value: String): String? {
    val parts = value.trim().split('.')
    if (parts.size != 4 || parts.any { it.isEmpty() || it.any { ch -> ch !in '0'..'9' } }) return null
    return parts.joinToString(".") { it.dropWhile { digit -> digit == '0' }.ifEmpty { "0" } }
}

data class ClassicForeverStatusSnapshot(val feed: ClassicForeverFeed, val checkedAt: Long) {
    fun currentUntil(): Long? {
        val updatedAt = parseTimestamp(feed.updated) ?: return null
        if (updatedAt > checkedAt + ClassicForeverStatusStore.CLOCK_SKEW_MS) return null
        return minOf(
            checkedAt + ClassicForeverStatusStore.MAX_AGE_MS,
            updatedAt + ClassicForeverStatusStore.MAX_AGE_MS,
        )
    }

    fun isCurrent(now: Long = System.currentTimeMillis()): Boolean {
        val updatedAt = parseTimestamp(feed.updated) ?: return false
        return checkedAt <= now && updatedAt <= now && currentUntil()?.let { now <= it } == true
    }
}

class ClassicForeverStatusStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("classic_forever_status", Context.MODE_PRIVATE)
    private val refreshMutex = Mutex()
    @Volatile private var memoryCache: ClassicForeverStatusSnapshot? = null

    fun cached(): ClassicForeverStatusSnapshot? {
        memoryCache?.let { return it }
        val raw = preferences.getString("snapshot", null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            ClassicForeverStatusSnapshot(parseFeed(json.getJSONObject("feed")), json.getLong("checkedAt"))
        }.getOrNull()?.also { memoryCache = it }
    }

    suspend fun refresh(): ClassicForeverStatusSnapshot? = refreshMutex.withLock {
        try {
            val body = request()
            val snapshot = ClassicForeverStatusSnapshot(parseFeed(JSONObject(body)), System.currentTimeMillis())
            val stored = JSONObject().put("feed", JSONObject(body)).put("checkedAt", snapshot.checkedAt).toString()
            preferences.edit().putString("snapshot", stored).apply()
            memoryCache = snapshot
            snapshot
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Failed/invalid refreshes never replace the last validated data.
            cached()
        }
    }

    private suspend fun request(): String = suspendCancellableCoroutine { continuation ->
        val client = Net.http.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val call = client.newCall(Request.Builder().url(CLASSIC_FOREVER_STATUS_URL).get().build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.use {
                    try {
                        if (!it.isSuccessful) throw IOException("Status HTTP ${it.code}")
                        if (it.request.url.scheme != "https") throw IOException("Status endpoint did not remain HTTPS")
                        val source = it.body?.source() ?: throw IOException("Empty status response")
                        val bytes = readBoundedStatusBody(source, MAX_RESPONSE_BYTES)
                        if (continuation.isActive) continuation.resume(String(bytes, Charsets.UTF_8))
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                    }
                }
            }
        })
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 64 * 1024
        const val MAX_AGE_MS = 15 * 60 * 1000L
        internal const val CLOCK_SKEW_MS = 60 * 1000L

        fun parseFeed(json: JSONObject): ClassicForeverFeed {
            require(json.opt("schema") == 1) { "Unsupported status schema" }
            val updated = (json.opt("updated") as? String)?.takeIf { parseTimestamp(it) != null }
                ?: throw IllegalArgumentException("Invalid status timestamp")
            val builds = json.optJSONArray("clientBuilds")?.let(::parseBuilds)
            val realm = json.optJSONObject("realm")
            val message = safeMessage(json.optString("message_en").takeIf(String::isNotBlank)
                ?: json.optString("message").takeIf(String::isNotBlank))
            return ClassicForeverFeed(
                updated = updated,
                clientBuilds = builds,
                realmName = realm?.optString("name")?.takeIf(String::isNotBlank)?.let(::safeMessage),
                login = realm?.nullableBoolean("login"),
                world = realm?.nullableBoolean("world"),
                maintenance = json.nullableBoolean("maintenance"),
                message = message,
            )
        }

        private fun parseBuilds(array: JSONArray): List<String>? {
            if (array.length() == 0) return null
            val builds = (0 until array.length()).mapNotNull { index ->
                (array.opt(index) as? String)?.let(::normalizeBuild)
            }
            return builds.takeIf { it.size == array.length() }?.distinct()?.takeIf { it.isNotEmpty() }
        }

        fun normalizeBuild(value: String): String? = normalizeClassicBuild(value)

        private fun JSONObject.nullableBoolean(key: String): Boolean? =
            if (!has(key) || isNull(key)) null else opt(key) as? Boolean

        private fun safeMessage(value: String?): String? = value?.filter { it == '\n' || it == '\t' || it >= ' ' && it != '\u007f' }
            ?.take(300)?.takeIf(String::isNotBlank)

    }
}

internal fun readBoundedStatusBody(source: BufferedSource, maxBytes: Int): ByteArray {
    require(maxBytes >= 0)
    val result = Buffer()
    while (result.size <= maxBytes) {
        val remaining = maxBytes.toLong() + 1 - result.size
        val read = source.read(result, minOf(8 * 1024L, remaining))
        if (read == -1L) return result.readByteArray()
    }
    throw IOException("Status response exceeds size limit")
}
