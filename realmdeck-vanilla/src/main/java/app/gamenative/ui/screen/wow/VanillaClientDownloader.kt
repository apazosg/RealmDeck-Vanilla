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
import java.util.concurrent.TimeUnit

private const val VANILLA_MANIFEST_URL = "https://octowow.st/api/file/latest/manifest.json"
private const val VANILLA_FILE_URL = "https://octowow.st/api/file/latest/"
private const val OVERRIDE_URL = "https://octowow.st/api/file/latest/addons-sources.override.json"
private const val OVERRIDE_NAME = "addons-sources.override.json"
private const val SNAPSHOT_KEY = "vanilla_manifest_snapshot:"
private const val OVERRIDE_ETAG_KEY = "vanilla_override_etag:"

private data class VanillaFile(val path: String, val size: Long, val sha1: String)
private data class VanillaManifest(val build: String, val etag: String?, val files: List<VanillaFile>)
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
): String? {
    val context = currentCoroutineContext()
    val maxAttempts = 5
    var attempt = 0
    var forceFullRequest = false
    var requiredSize = expectedSize
    var requiredSha1 = expectedSha1
    var lastFailure: IOException? = null
    var responseEtag: String? = null
    while (attempt < maxAttempts) {
        context.ensureActive()
        var offset = if (forceFullRequest) 0L else temporary.length()
        if (offset > requiredSize) {
            if (!temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
            offset = 0L
        }
        if (offset == requiredSize && temporary.isFile) {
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
            retry = true
            if (temporary.length() >= requiredSize && !temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
        }
        attempt++
        if (attempt >= maxAttempts) throw IOException("Couldn't download or verify $url after $maxAttempts attempts", lastFailure)
        if (retry) backoff(1000L shl (attempt - 1))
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

internal suspend fun installVanillaClient(context: Context, gameRoot: File, onStatus: (String) -> Unit): List<String> {
    val coroutineContext = currentCoroutineContext()
    val root = gameRoot.canonicalFile
    onStatus("Checking Vanilla client files...")
    var effectiveManifest = fetchVanillaManifest()
    val files = effectiveManifest.files
    if (files.isEmpty() || files.none { it.path.equals("WoW.exe", ignoreCase = true) }) {
        throw IOException("The Vanilla manifest does not contain WoW.exe")
    }

    var orderedFiles = files.sortedBy { it.path.equals("WoW.exe", ignoreCase = true) }
    var totalBytes = orderedFiles.sumOf { it.size }
    var completedBytes = 0L
    var reportedPercent = -1
    var manifestRefreshed = false
    val prefs = context.getSharedPreferences("vanilla", Context.MODE_PRIVATE)
    val snapshot = readSnapshot(prefs.getString(SNAPSHOT_KEY + root.path, null))
    val previousOverrideEtag = prefs.getString(OVERRIDE_ETAG_KEY + root.path, null)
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
    }
    fun reportCurrentProgress(currentBytes: Long) {
        val percent = if (totalBytes == 0L) 0 else (((completedBytes + currentBytes) * 100L) / totalBytes).toInt().coerceIn(0, 99)
        if (percent != reportedPercent) {
            reportedPercent = percent
            onStatus("Downloading Vanilla client: $percent%")
        }
    }
    root.mkdirs()
    while (index < orderedFiles.size) {
        coroutineContext.ensureActive()
        var entry = orderedFiles[index]
        val destination = containedFile(root, entry.path)
        val temporary = containedFile(root, "${entry.path}.octowow.tmp")
        val forceDownload = entry.path == OVERRIDE_NAME && overrideChanged && entry.path !in downloadedOverrides
        destination.parentFile?.mkdirs()
        if (forceDownload && temporary.exists() && !temporary.delete()) throw IOException("Couldn't reset ${temporary.name}")
        val unchanged = !manifestRefreshed && snapshot?.files?.get(entry.path) == entry && destination.isFile && destination.length() == entry.size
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
                    val fresh = runCatching { fetchVanillaManifest() }.getOrNull()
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
        )
        if (entry.path == OVERRIDE_NAME) {
            downloadedOverrides += entry.path
            overrideEtag = responseEtag ?: overrideHeadEtag
        }
        if (refreshRestart) continue
        coroutineContext.ensureActive()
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
    onStatus("Vanilla client installed successfully.")
    return emptyList()
}

private suspend fun fetchVanillaManifest(): VanillaManifest {
    val context = currentCoroutineContext()
    val manifestRequest = Request.Builder().url(VANILLA_MANIFEST_URL).header("Cache-Control", "no-cache").build()
    val manifestCall = Net.http.newCall(manifestRequest)
    context.job.invokeOnCompletion { if (it != null) manifestCall.cancel() }
    var etag: String? = null
    val manifest = manifestCall.execute().use { response ->
        if (!response.isSuccessful) throw IOException("Couldn't retrieve the Vanilla manifest (${response.code})")
        etag = response.header("ETag")
        JSONObject(response.body?.string() ?: throw IOException("Empty Vanilla manifest"))
    }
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
