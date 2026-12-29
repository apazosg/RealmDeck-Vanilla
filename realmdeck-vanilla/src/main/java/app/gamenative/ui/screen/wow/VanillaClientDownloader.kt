package app.gamenative.ui.screen.wow

import android.content.Context
import app.gamenative.utils.Net
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlin.coroutines.CoroutineContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

private const val VANILLA_MANIFEST_URL = "https://octowow.st/api/file/latest/manifest.json"
private const val VANILLA_FILE_URL = "https://octowow.st/api/file/latest/"
private const val OVERRIDE_URL = "https://octowow.st/api/file/latest/addons-sources.override.json"
private const val OVERRIDE_NAME = "addons-sources.override.json"
private const val SNAPSHOT_KEY = "vanilla_manifest_snapshot:"
private const val OVERRIDE_ETAG_KEY = "vanilla_override_etag:"

private data class VanillaFile(val path: String, val size: Long, val sha1: String)
private data class VanillaManifest(val build: String, val etag: String?, val files: List<VanillaFile>)
private data class VanillaSnapshot(val build: String, val etag: String, val files: Map<String, VanillaFile>)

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
    val manifest = fetchVanillaManifest()
    val files = manifest.files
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
    val unverified = mutableListOf<String>()
    fun reportProgress() {
        val percent = if (totalBytes == 0L) 100 else ((completedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
        if (percent != reportedPercent) {
            reportedPercent = percent
            onStatus("Downloading Vanilla client: $percent%")
        }
    }
    root.mkdirs()
    for (entry in orderedFiles) {
        coroutineContext.ensureActive()
        val destination = containedFile(root, entry.path)
        val temporary = containedFile(root, "${entry.path}.octowow.tmp")
        val forceDownload = entry.path == OVERRIDE_NAME && overrideChanged
        destination.parentFile?.mkdirs()
        val unchanged = snapshot?.files?.get(entry.path) == entry && destination.isFile
        val validDestination = !forceDownload && (unchanged || matches(destination, entry, coroutineContext))
        val validTemporary = !forceDownload && matches(temporary, entry, coroutineContext)
        if (validDestination) {
            temporary.delete()
            completedBytes += entry.size
            reportProgress()
            continue
        }
        if (validTemporary) {
            coroutineContext.ensureActive()
            publish(temporary, destination)
            completedBytes += entry.size
            reportProgress()
            continue
        }
        temporary.parentFile?.mkdirs()
        temporary.delete()
        val encodedPath = entry.path.split('/').joinToString("/") { URLEncoder.encode(it, Charsets.UTF_8.name()).replace("+", "%20") }
        val call = Net.downloadHttp.newCall(Request.Builder().url(VANILLA_FILE_URL + encodedPath).build())
        coroutineContext.job.invokeOnCompletion { if (it != null) call.cancel() }
        call.execute().use { response ->
            if (!response.isSuccessful) throw IOException("Couldn't download ${entry.path} (${response.code})")
            if (entry.path == OVERRIDE_NAME) overrideEtag = response.header("ETag") ?: overrideHeadEtag
            val body = response.body ?: throw IOException("Empty response while downloading ${entry.path}")
            val digest = MessageDigest.getInstance("SHA-1")
            var written = 0L
            temporary.outputStream().buffered().use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        written += count
                        completedBytes += count
                        reportProgress()
                    }
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (written != entry.size || actualHash != entry.sha1) {
                val refreshed = if (!manifestRefreshed) {
                    manifestRefreshed = true
                    runCatching { fetchVanillaManifest().files }.getOrNull()?.takeIf { it.isNotEmpty() }?.also { fresh ->
                        orderedFiles = fresh.sortedBy { it.path.equals("WoW.exe", ignoreCase = true) }
                        totalBytes = orderedFiles.sumOf { it.size }
                    }
                } else null
                val updated = refreshed?.firstOrNull { it.path == entry.path }
                if (updated == null || updated.size != written || updated.sha1 != actualHash) {
                    unverified += entry.path
                    onStatus("Kept ${entry.path} even though it doesn't match the OctoWoW manifest (${entry.size} -> $written bytes)")
                }
            }
        }
        publish(temporary, destination)
    }
    reportProgress()
    prefs.edit().apply {
        putString(SNAPSHOT_KEY + root.path, serializeSnapshot(manifest))
        if (overrideEtag != null) putString(OVERRIDE_ETAG_KEY + root.path, overrideEtag)
    }.apply()
    if (unverified.isEmpty()) {
        onStatus("Vanilla client installed successfully.")
    } else {
        onStatus("Vanilla client installed with ${unverified.size} file(s) that didn't match the OctoWoW manifest: ${unverified.joinToString(", ")}")
    }
    return unverified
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
