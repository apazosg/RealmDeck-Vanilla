package app.gamenative.ui.screen.wow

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

private data class VanillaFile(val path: String, val size: Long, val sha1: String)

internal suspend fun installVanillaClient(gameRoot: File, onStatus: (String) -> Unit): List<String> {
    val context = currentCoroutineContext()
    val root = gameRoot.canonicalFile
    onStatus("Checking Vanilla client files...")
    val files = fetchVanillaFiles()
    if (files.isEmpty() || files.none { it.path.equals("WoW.exe", ignoreCase = true) }) {
        throw IOException("The Vanilla manifest does not contain WoW.exe")
    }

    var orderedFiles = files.sortedBy { it.path.equals("WoW.exe", ignoreCase = true) }
    var totalBytes = orderedFiles.sumOf { it.size }
    var completedBytes = 0L
    var reportedPercent = -1
    var manifestRefreshed = false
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
        context.ensureActive()
        val destination = containedFile(root, entry.path)
        val temporary = containedFile(root, "${entry.path}.octowow.tmp")
        destination.parentFile?.mkdirs()
        val validDestination = matches(destination, entry, context)
        val validTemporary = matches(temporary, entry, context)
        if (validDestination) {
            temporary.delete()
            completedBytes += entry.size
            reportProgress()
            continue
        }
        if (validTemporary) {
            context.ensureActive()
            publish(temporary, destination)
            completedBytes += entry.size
            reportProgress()
            continue
        }
        temporary.parentFile?.mkdirs()
        temporary.delete()
        val encodedPath = entry.path.split('/').joinToString("/") { URLEncoder.encode(it, Charsets.UTF_8.name()).replace("+", "%20") }
        val call = Net.downloadHttp.newCall(Request.Builder().url(VANILLA_FILE_URL + encodedPath).build())
        context.job.invokeOnCompletion { if (it != null) call.cancel() }
        call.execute().use { response ->
            if (!response.isSuccessful) throw IOException("Couldn't download ${entry.path} (${response.code})")
            val body = response.body ?: throw IOException("Empty response while downloading ${entry.path}")
            val digest = MessageDigest.getInstance("SHA-1")
            var written = 0L
            temporary.outputStream().buffered().use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        context.ensureActive()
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
                    runCatching { fetchVanillaFiles() }.getOrNull()?.takeIf { it.isNotEmpty() }?.also { fresh ->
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
    if (unverified.isEmpty()) {
        onStatus("Vanilla client installed successfully.")
    } else {
        onStatus("Vanilla client installed with ${unverified.size} file(s) that didn't match the OctoWoW manifest: ${unverified.joinToString(", ")}")
    }
    return unverified
}

private suspend fun fetchVanillaFiles(): List<VanillaFile> {
    val context = currentCoroutineContext()
    val manifestRequest = Request.Builder().url(VANILLA_MANIFEST_URL).header("Cache-Control", "no-cache").build()
    val manifestCall = Net.http.newCall(manifestRequest)
    context.job.invokeOnCompletion { if (it != null) manifestCall.cancel() }
    val manifest = manifestCall.execute().use { response ->
        if (!response.isSuccessful) throw IOException("Couldn't retrieve the Vanilla manifest (${response.code})")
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
    return files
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
