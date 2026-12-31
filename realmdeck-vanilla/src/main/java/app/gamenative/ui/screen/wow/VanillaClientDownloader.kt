package app.gamenative.ui.screen.wow

import android.content.Context
import app.gamenative.utils.Net
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlin.coroutines.CoroutineContext
import okhttp3.Request
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import kotlin.random.Random
import java.util.concurrent.TimeUnit

private const val VANILLA_MANIFEST_URL = "https://octowow.st/api/file/latest/manifest.json"
private const val VANILLA_FILE_URL = "https://octowow.st/api/file/latest/"
private const val OVERRIDE_URL = "https://octowow.st/api/file/latest/addons-sources.override.json"
private const val OVERRIDE_NAME = "addons-sources.override.json"
private const val SNAPSHOT_KEY = "vanilla_manifest_snapshot:"
private const val OVERRIDE_ETAG_KEY = "vanilla_override_etag:"

internal data class VanillaFile(val path: String, val size: Long, val sha1: String)
internal data class VanillaManifest(val build: String, val etag: String?, val files: List<VanillaFile>)
private data class VanillaSnapshot(val build: String, val etag: String, val files: Map<String, VanillaFile>)

@OptIn(InternalCoroutinesApi::class)
internal suspend fun downloadVanillaFile(
    client: OkHttpClient,
    url: String,
    temporary: File,
    expectedSize: Long,
    expectedSha1: String,
    onBytes: (Long) -> Unit,
    backoff: suspend (Long) -> Unit = { delay(it) },
    onMismatch: suspend () -> Pair<Long, String>? = { null },
    onAcceptMismatch: ((written: Long, actualSha1: String) -> Boolean)? = null,
    onAttempt: (Int, Int) -> Unit = { _, _ -> },
    onHttpStatus: (Int) -> Unit = {},
    onVerify: () -> Unit = {},
): String? {
    val context = currentCoroutineContext()
    val maxAttempts = 5
    val maxTotalAttempts = maxAttempts * 4
    var attempt = 1
    var totalAttempts = 0
    val progressThreshold = minOf(1024L * 1024L, maxOf(1L, (expectedSize + 99L) / 100L))
    var progressBaseline = temporary.length()
    var highWater = progressBaseline
    var forceFullRequest = false
    var requiredSize = expectedSize
    var requiredSha1 = expectedSha1
    var lastFailure: IOException? = null
    var responseEtag: String? = null
    while (totalAttempts < maxTotalAttempts) {
        totalAttempts++
        onAttempt(attempt, maxAttempts)
        context.ensureActive()
        var offset = if (forceFullRequest) 0L else temporary.length()
        if (offset > requiredSize) {
            if (!temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
            offset = 0L
        }
        if (offset == requiredSize && temporary.isFile) {
            onVerify()
            if (sha1(temporary, context) == requiredSha1) {
                onBytes(requiredSize)
                return responseEtag
            }
            val refreshed = onMismatch()
            if (refreshed != null) {
                requiredSize = refreshed.first
                requiredSha1 = refreshed.second
                if (temporary.length() == requiredSize && sha1(temporary, context) == requiredSha1) return responseEtag
            }
            if (!temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
            offset = 0L
        }
        forceFullRequest = false
        val request = Request.Builder().url(url)
            .header("Accept-Encoding", "identity")
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()
        val call = client.newBuilder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).callTimeout(0, TimeUnit.MILLISECONDS).build().newCall(request)
        val cancellationHandle = context.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { if (it != null) call.cancel() }
        var retry = false
        var reset = false
        var moreSegments = false
        try {
            withContext(Dispatchers.IO) {
              call.execute().use { response ->
                onHttpStatus(response.code)
                if (response.code == 416) {
                    reset = true
                } else if (response.code == 206) {
                    val range = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)").matchEntire(response.header("Content-Range").orEmpty())
                    val start = range?.groupValues?.get(1)?.toLongOrNull()
                    val end = range?.groupValues?.get(2)?.toLongOrNull()
                    val total = range?.groupValues?.get(3)?.toLongOrNull()
                    if (offset == 0L || start != offset || end == null || end < offset || total != requiredSize || end >= requiredSize) {
                        reset = true
                    } else {
                        val body = response.body ?: throw IOException("Empty response while downloading $url")
                        responseEtag = response.header("ETag") ?: responseEtag
                        val segmentLimit = end + 1
                        transfer(body.byteStream(), temporary, append = true, offset, segmentLimit, context, onBytes)
                        val actualSize = temporary.length()
                        reset = actualSize > segmentLimit
                        retry = actualSize < segmentLimit
                        moreSegments = actualSize == segmentLimit && segmentLimit < requiredSize
                    }
                } else if (response.code == 200) {
                    val body = response.body ?: throw IOException("Empty response while downloading $url")
                    responseEtag = response.header("ETag")
                    transfer(body.byteStream(), temporary, append = false, 0L, requiredSize, context, onBytes)
                } else if (response.code == 408 || response.code == 429 || response.code in 500..599) {
                    retry = true
                } else {
                    throw NonRetryableDownloadException("Couldn't download $url (${response.code})")
                }
              }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: NonRetryableDownloadException) {
            throw e
        } catch (e: DownloadDiskException) {
            throw e.cause as IOException
        } catch (e: IOException) {
            retry = true
            lastFailure = e
        } finally {
            cancellationHandle.dispose()
        }
        if (!reset && !retry && !moreSegments) onVerify()
        if (reset) {
            if (temporary.exists() && !temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
            forceFullRequest = true
            retry = true
        } else if (!retry && temporary.length() == requiredSize && sha1(temporary, context) == requiredSha1) {
            onBytes(requiredSize)
            return responseEtag
        } else if (!retry && !moreSegments) {
            val overlong = temporary.length() > requiredSize
            val refreshed = onMismatch()
            if (refreshed != null) {
                requiredSize = refreshed.first
                requiredSha1 = refreshed.second
                if (!overlong && temporary.length() == requiredSize && sha1(temporary, context) == requiredSha1) return responseEtag
            }
            // A fully transferred body that still doesn't match the manifest can be kept with a
            // warning (0.3.1 behaviour): OctoWoW sometimes serves files ahead of its manifest.
            val actualSha1 = sha1(temporary, context)
            if (onAcceptMismatch?.invoke(temporary.length(), actualSha1) == true) {
                onBytes(requiredSize)
                return responseEtag
            }
            retry = true
            if (temporary.length() >= requiredSize && !temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
        }
        highWater = maxOf(highWater, temporary.length())
        val madeProgress = highWater - progressBaseline >= progressThreshold
        if (madeProgress) {
            progressBaseline = highWater
            attempt = 1
        }
        if (retry) {
            val failureAttempt = attempt
            if (!madeProgress) attempt++
            if (!madeProgress && failureAttempt >= maxAttempts) {
                throw IOException("Couldn't download or verify $url after $maxAttempts attempts", lastFailure)
            }
            if (totalAttempts >= maxTotalAttempts) {
                throw IOException("Couldn't download or verify $url after $maxTotalAttempts attempts", lastFailure)
            }
            val exponent = (if (madeProgress) 0 else failureAttempt - 1).coerceIn(0, 3)
            backoff((1000L shl exponent) + Random.nextLong(251L))
        } else if (moreSegments && totalAttempts >= maxTotalAttempts) {
            throw IOException("Couldn't download or verify $url after $maxTotalAttempts attempts", lastFailure)
        }
    }
    error("Unreachable download retry state")
}

private class DownloadDiskException(cause: IOException) : IOException(cause)
private class NonRetryableDownloadException(message: String) : IOException(message)

private fun transfer(input: java.io.InputStream, file: File, append: Boolean, offset: Long, limit: Long, context: CoroutineContext, onBytes: (Long) -> Unit) {
    val output = try { FileOutputStream(file, append).buffered() } catch (e: IOException) { input.close(); throw DownloadDiskException(e) }
    onBytes(offset)
    try {
        input.use { source ->
            val buffer = ByteArray(64 * 1024)
            var written = 0L
            while (written < limit - offset) {
                context.ensureActive()
                val count = source.read(buffer, 0, minOf(buffer.size.toLong(), limit - offset - written).toInt())
                if (count < 0) break
                try { output.write(buffer, 0, count) } catch (e: IOException) { throw DownloadDiskException(e) }
                written += count
                onBytes(offset + written)
            }
            // Detect overlong bodies even when the expected prefix has the correct hash.
            if (written == limit - offset) {
                val extra = source.read()
                if (extra != -1) {
                    try { output.write(extra) } catch (e: IOException) { throw DownloadDiskException(e) }
                }
            }
        }
        try { output.flush() } catch (e: IOException) { throw DownloadDiskException(e) }
    } finally {
        try { output.close() } catch (e: IOException) { throw DownloadDiskException(e) }
    }
}

private fun sha1(file: File, context: CoroutineContext): String {
    val digest = MessageDigest.getInstance("SHA-1")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            context.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal suspend fun vanillaUpdatePending(context: Context, gameRoot: File): Boolean {
    val root = gameRoot.canonicalFile
    val manifest = fetchVanillaManifest()
    val prefs = context.getSharedPreferences("vanilla", Context.MODE_PRIVATE)
    val saved = prefs.getString(SNAPSHOT_KEY + root.path, null)
    val snapshot = readSnapshot(saved)
    val filesChanged = snapshot == null || snapshot.files.size != manifest.files.size || manifest.files.any { snapshot.files[it.path] != it }
    val manifestChanged = snapshot == null || snapshot.build != manifest.build || snapshot.etag != manifest.etag.orEmpty() || filesChanged
    val overrideChanged = runCatching { fetchOverrideEtag() }.getOrNull()?.let { it != prefs.getString(OVERRIDE_ETAG_KEY + root.path, null) } == true
    return manifestChanged || overrideChanged
}

internal suspend fun installVanillaClient(
    context: Context,
    gameRoot: File,
    onStatus: (String) -> Unit,
    failureProgress: VanillaDownloadProgress? = null,
): List<String> {
    val coroutineContext = currentCoroutineContext()
    val root = gameRoot.canonicalFile
    onStatus("Checking Vanilla client files...")
    failureProgress?.snapshot = VanillaDownloadFailureSnapshot(phase = "manifest")
    var effectiveManifest = fetchVanillaManifest(Net.http, VANILLA_MANIFEST_URL, failureProgress = failureProgress)
    val files = effectiveManifest.files
    if (files.isEmpty() || files.none { it.path.equals("WoW.exe", ignoreCase = true) }) {
        throw IOException("The Vanilla manifest does not contain WoW.exe")
    }

    var orderedFiles = files.sortedBy { it.path.equals("WoW.exe", ignoreCase = true) }
    var totalBytes = orderedFiles.sumOf { it.size }
    var completedBytes = 0L
    var reportedPercent = -1
    var manifestRefreshed = false
    val unverified = mutableListOf<String>()
    val acceptedMismatches = mutableSetOf<String>()
    val prefs = context.getSharedPreferences("vanilla", Context.MODE_PRIVATE)
    val snapshot = readSnapshot(prefs.getString(SNAPSHOT_KEY + root.path, null))
    val previousOverrideEtag = prefs.getString(OVERRIDE_ETAG_KEY + root.path, null)
    failureProgress?.snapshot = VanillaDownloadFailureSnapshot(phase = "override")
    val overrideHeadEtag = runCatching { fetchOverrideEtag() }.getOrNull()
    val overrideChanged = overrideHeadEtag != null && overrideHeadEtag != previousOverrideEtag
    var overrideEtag: String? = null
    val downloadedOverrides = mutableSetOf<String>()
    var index = 0
    fun reportProgress() {
        val percent = if (index >= orderedFiles.size) 100 else if (totalBytes == 0L) 0
            else ((completedBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
        if (percent != reportedPercent) {
            reportedPercent = percent
            onStatus("Downloading Vanilla client: $percent%")
        }
        failureProgress?.snapshot = VanillaDownloadFailureSnapshot(phase = "finalize", percent = percent)
    }
    fun reportCurrentProgress(currentBytes: Long) {
        val percent = if (totalBytes == 0L) 0 else (((completedBytes + currentBytes) * 100L) / totalBytes).toInt().coerceIn(0, 99)
        if (percent != reportedPercent) {
            reportedPercent = percent
            onStatus("Downloading Vanilla client: $percent%")
        }
        failureProgress?.update { copy(percent = percent, bytesWritten = currentBytes) }
    }
    root.mkdirs()
    while (index < orderedFiles.size) {
        coroutineContext.ensureActive()
        var entry = orderedFiles[index]
        val downloadPhase = if (entry.path == OVERRIDE_NAME) "override" else "file"
        failureProgress?.snapshot = VanillaDownloadFailureSnapshot(
            phase = "verify", percent = reportedPercent.coerceAtLeast(0), file = entry.path, expectedSize = entry.size,
        )
        val destination = containedFile(root, entry.path)
        val temporary = containedFile(root, "${entry.path}.octowow.tmp")
        val forceDownload = entry.path == OVERRIDE_NAME && overrideChanged && entry.path !in downloadedOverrides
        destination.parentFile?.mkdirs()
        if (forceDownload && temporary.exists() && !temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
        val unchanged = !manifestRefreshed && snapshot?.files?.get(entry.path) == entry && destination.isFile
        val validDestination = !forceDownload && (unchanged || matches(destination, entry, coroutineContext))
        val validTemporary = !forceDownload && matches(temporary, entry, coroutineContext)
        if (validDestination) {
            temporary.delete()
            completedBytes += entry.size
            index++
            reportProgress()
            continue
        }
        if (validTemporary) {
            coroutineContext.ensureActive()
            failureProgress?.update { copy(phase = "publish", bytesWritten = entry.size) }
            publish(temporary, destination)
            completedBytes += entry.size
            index++
            reportProgress()
            continue
        }
        temporary.parentFile?.mkdirs()
        val encodedPath = entry.path.split('/').joinToString("/") { URLEncoder.encode(it, Charsets.UTF_8.name()).replace("+", "%20") }
        var refreshRestart = false
        val responseEtag = downloadVanillaFile(
            client = Net.downloadHttp,
            url = VANILLA_FILE_URL + encodedPath,
            temporary = temporary,
            expectedSize = entry.size,
            expectedSha1 = entry.sha1,
            onBytes = { bytes -> reportCurrentProgress(bytes.coerceAtMost(entry.size)) },
            onMismatch = {
                if (manifestRefreshed) null else {
                    manifestRefreshed = true
                    val fresh = try {
                        fetchVanillaManifest()
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                    val updated = fresh?.takeIf { manifest -> manifest.files.any { it.path.equals("WoW.exe", ignoreCase = true) } }
                        ?.files?.firstOrNull { it.path == entry.path }
                    if (fresh == null || updated == null) null else {
                        effectiveManifest = fresh
                        orderedFiles = fresh.files.sortedBy { it.path.equals("WoW.exe", ignoreCase = true) }
                        totalBytes = orderedFiles.sumOf { it.size }
                        completedBytes = 0L
                        index = 0
                        entry = updated
                        refreshRestart = true
                        updated.size to updated.sha1
                    }
                }
            },
            onAcceptMismatch = { written, _ ->
                if (entry.path in acceptedMismatches) true else {
                    acceptedMismatches += entry.path
                    unverified += entry.path
                    onStatus("Kept ${entry.path} even though it doesn't match the OctoWoW manifest (${entry.size} -> $written bytes)")
                    true
                }
            },
            onAttempt = { attempt, attempts ->
                failureProgress?.snapshot = VanillaDownloadFailureSnapshot(
                    phase = downloadPhase,
                    percent = reportedPercent.coerceAtLeast(0), file = entry.path,
                    bytesWritten = temporary.length(), expectedSize = entry.size, attempt = attempt, attempts = attempts,
                )
            },
            onHttpStatus = { status -> failureProgress?.update { copy(phase = downloadPhase, httpStatus = status) } },
            onVerify = { failureProgress?.update { copy(phase = "verify", bytesWritten = temporary.length()) } },
        )
        if (entry.path == OVERRIDE_NAME) {
            downloadedOverrides += entry.path
            overrideEtag = responseEtag ?: overrideHeadEtag
        }
        if (refreshRestart) continue
        coroutineContext.ensureActive()
        failureProgress?.update { copy(phase = "publish", bytesWritten = entry.size, expectedSize = entry.size) }
        publish(temporary, destination)
        completedBytes += entry.size
        index++
        reportProgress()
    }
    reportProgress()
    prefs.edit().apply {
        putString(SNAPSHOT_KEY + root.path, serializeSnapshot(effectiveManifest))
        if (overrideEtag != null) putString(OVERRIDE_ETAG_KEY + root.path, overrideEtag)
    }.apply()
    onStatus(
        if (unverified.isEmpty()) "Vanilla client installed successfully."
        else "Vanilla client installed with ${unverified.size} file(s) that didn't match the OctoWoW manifest: ${unverified.joinToString(", ")}"
    )
    return unverified
}

private suspend fun fetchVanillaManifest(): VanillaManifest {
    return fetchVanillaManifest(Net.http, VANILLA_MANIFEST_URL)
}

@OptIn(InternalCoroutinesApi::class)
internal suspend fun fetchVanillaManifest(
    client: OkHttpClient,
    url: String,
    failureProgress: VanillaDownloadProgress? = null,
    backoff: suspend (Long) -> Unit = { delay(it) },
): VanillaManifest {
    val context = currentCoroutineContext()
    val maxAttempts = 3
    val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
    val manifestClient = client.newBuilder()
        .retryOnConnectionFailure(false)
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            // Keep all 503 retries in our backoff loop rather than OkHttp's follow-up logic.
            if (response.code == 503) {
                response.newBuilder().removeHeader("Retry-After").build()
            } else {
                response
            }
        }
        .build()
    for (attempt in 1..maxAttempts) {
        context.ensureActive()
        failureProgress?.snapshot = VanillaDownloadFailureSnapshot(
            phase = "manifest", attempt = attempt, attempts = maxAttempts,
        )
        val call = manifestClient.newCall(request)
        val cancellationHandle = context.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { if (it != null) call.cancel() }
        val payload = try {
            call.execute().use { response ->
                failureProgress?.update { copy(httpStatus = response.code) }
                if (!response.isSuccessful) throw ManifestHttpException(response.code)
                response.header("ETag") to response.body?.string()
            }
        } catch (error: IOException) {
            context.ensureActive()
            if (attempt == maxAttempts || (error is ManifestHttpException && !error.retryable)) throw error
            null
        } finally {
            cancellationHandle.dispose()
        }
        context.ensureActive()
        if (payload != null) {
            val (etag, text) = payload
            val manifest = JSONObject(text ?: throw IOException("Empty Vanilla manifest"))
            val files = mutableListOf<VanillaFile>()
            fun collect(node: JSONObject, parent: String) {
                when (node.optString("type")) {
                    "dir" -> {
                        val name = node.optString("name")
                        if (name.isNotEmpty()) requireSafeSegment(name)
                        val path = if (name.isEmpty()) parent else listOf(parent, name).filter(String::isNotEmpty).joinToString("/")
                        val children = node.optJSONArray("files") ?: throw IOException("Invalid directory in Vanilla manifest: $path")
                        for (i in 0 until children.length()) collect(children.getJSONObject(i), path)
                    }
                    "file" -> {
                        val name = node.optString("name")
                        requireSafeSegment(name)
                        val path = listOf(parent, name).filter(String::isNotEmpty).joinToString("/")
                        val size = node.optLong("size", -1)
                        val sha1 = node.optString("hash").lowercase(Locale.ROOT)
                        if (size < 0 || !sha1.matches(Regex("[0-9a-f]{40}"))) throw IOException("Invalid metadata for $path")
                        files += VanillaFile(path, size, sha1)
                    }
                    "del" -> Unit
                    else -> throw IOException("Unknown entry type in Vanilla manifest")
                }
            }
            collect(manifest.getJSONObject("root"), "")
            return VanillaManifest(manifest.optString("build"), etag, files)
        }
        backoff(1000L shl (attempt - 1))
    }
    error("Unreachable manifest retry state")
}

private class ManifestHttpException(code: Int) : IOException("Couldn't retrieve the Vanilla manifest ($code)") {
    val retryable = code == 408 || code == 429 || code in 500..599
}

private fun readSnapshot(json: String?): VanillaSnapshot? = runCatching {
    val snapshot = JSONObject(json ?: return null)
    val entries = snapshot.getJSONArray("files")
    val files = (0 until entries.length()).associate { index ->
        val item = entries.getJSONObject(index)
        val entry = VanillaFile(item.getString("path"), item.getLong("size"), item.getString("sha1"))
        entry.path to entry
    }
    VanillaSnapshot(snapshot.optString("build"), snapshot.optString("etag"), files)
}.getOrNull()

private fun serializeSnapshot(manifest: VanillaManifest): String = JSONObject().put("build", manifest.build).put("etag", manifest.etag.orEmpty()).put("files", org.json.JSONArray().also { array ->
    manifest.files.forEach { array.put(JSONObject().put("path", it.path).put("size", it.size).put("sha1", it.sha1)) }
}).toString()

private suspend fun fetchOverrideEtag(): String? {
    val context = currentCoroutineContext()
    val call = Net.http.newCall(Request.Builder().url(OVERRIDE_URL).head().header("Cache-Control", "no-cache").build())
    context.job.invokeOnCompletion { if (it != null) call.cancel() }
    return call.execute().use { response ->
        if (!response.isSuccessful) throw IOException("Couldn't check addon sources (${response.code})")
        response.header("ETag")
    }
}

private fun requireSafeSegment(segment: String) {
    if (segment.isEmpty() || segment == "." || segment == ".." || '/' in segment || '\\' in segment) {
        throw IOException("Invalid path in Vanilla manifest")
    }
}

private fun containedFile(root: File, relativePath: String): File {
    val file = File(root, relativePath).canonicalFile
    if (file != root && !file.path.startsWith(root.path + File.separator)) throw IOException("Path is outside the installation folder")
    return file
}

private fun matches(file: File, expected: VanillaFile, context: CoroutineContext): Boolean {
    if (!file.isFile || file.length() != expected.size) return false
    val digest = MessageDigest.getInstance("SHA-1")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            context.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) } == expected.sha1
}

private fun publish(source: File, destination: File) {
    if (destination.exists() && !destination.delete()) throw IOException("Couldn't replace ${destination.name}")
    if (!source.renameTo(destination)) throw IOException("Couldn't publish ${destination.name}")
}
