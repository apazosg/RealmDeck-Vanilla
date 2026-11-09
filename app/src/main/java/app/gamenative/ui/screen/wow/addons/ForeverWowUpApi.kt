package app.gamenative.ui.screen.wow.addons

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import org.json.JSONObject

/** Hub catalog metadata is not proof of ZIP integrity or absence of dependencies. */
internal object ForeverWowUpApi {
    data class Project(
        val id: Long, val name: String, val author: String, val repository: String,
        val downloadCount: Long? = null, val updatedAt: String? = null, val rating: Double? = null,
    )
    data class Release(val project: Project, val id: Long, val name: String, val url: String)
    data class Asset(val release: Release, val size: Long, val sha256: String)
    class HubException(val code: String) : IllegalStateException(code)
    private fun fail(code: String): Nothing = throw HubException(code)
    private val repositoryPattern = Regex("https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)")

    fun search(query: String): List<Project> {
        require(query.trim().length in 1..100)
        // Hub's documented client uses limit, not an offset contract. No invented pagination.
        return parseSearch(json("https://hub.wowup.io/addons/search/forever?query=${URLEncoder.encode(query.trim(), "UTF-8")}&limit=10"))
    }

    fun release(project: Project): Release = parseRelease(
        json("https://hub.wowup.io/addons/${project.id}"), project.id)

    fun asset(release: Release): Asset {
        val repo = repositoryPattern.matchEntire(release.project.repository) ?: fail("unsupported-source")
        val apiPrefix = "https://api.github.com/repos/${repo.groupValues[1]}/${repo.groupValues[2]}/releases/assets/"
        if (release.url.startsWith(apiPrefix)) {
            val id = release.url.removePrefix(apiPrefix).toLongOrNull() ?: fail("invalid-response")
            val value = json(release.url)
            if (value.getLong("id") != id) fail("invalid-response")
            val browser = value.getString("browser_download_url")
            validateUrl(browser, setOf("github.com"))
            if (URI(browser).rawQuery != null || !browser.startsWith(release.project.repository + "/releases/download/"))
                fail("invalid-response")
            // Revalidate the author's release flags, exact asset, size and digest below.
            return asset(release.copy(url = browser))
        }
        val prefix = release.project.repository + "/releases/download/"
        if (!release.url.startsWith(prefix)) fail("invalid-response")
        val parts = release.url.removePrefix(prefix).split('/')
        if (parts.size != 2 || parts.any { it.isBlank() }) fail("invalid-response")
        // Preserve the author's already encoded tag path; do not derive an asset URL.
        return parseAsset(json("https://api.github.com/repos/${repo.groupValues[1]}/${repo.groupValues[2]}/releases/tags/${parts[0]}"), release)
    }

    /** No auth/cookies are attached; every redirect is checked before connecting. */
    fun download(cache: File, asset: Asset, progress: (Long, Long) -> Unit): File {
        if (asset.size !in 1..64L * 1024 * 1024 || !asset.sha256.matches(Regex("[a-f0-9]{64}"))) fail("integrity-unavailable")
        validateUrl(asset.release.url, setOf("github.com"))
        if (!asset.release.url.startsWith(asset.release.project.repository + "/releases/download/")) fail("invalid-response")
        val target = File.createTempFile("forever-hub-", ".zip", cache)
        val deadline = System.nanoTime() + 120_000_000_000L
        var url = asset.release.url
        try {
            for (hop in 0..3) {
                if (System.nanoTime() > deadline || Thread.currentThread().isInterrupted) fail("timeout")
                validateUrl(url, if (hop == 0) setOf("github.com") else
                    setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com"))
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false; useCaches = false
                    connectTimeout = 20_000; readTimeout = 20_000
                    setRequestProperty("Accept-Encoding", "identity")
                }
                try {
                    val status = connection.responseCode
                    if (status in setOf(301, 302, 303, 307, 308)) {
                        if (hop == 3) fail("invalid-response")
                        val location = connection.getHeaderField("Location") ?: fail("invalid-response")
                        url = URI(url).resolve(location).toString()
                        continue
                    }
                    if (status != 200) fail("service-unavailable")
                    val length = connection.getHeaderField("Content-Length")?.toLongOrNull()
                    if (length != null && length != asset.size) fail("download-invalid")
                    val hash = MessageDigest.getInstance("SHA-256")
                    var count = 0L
                    connection.inputStream.use { input -> FileOutputStream(target).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (System.nanoTime() > deadline || Thread.currentThread().isInterrupted) fail("timeout")
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            if (count > asset.size) fail("download-invalid")
                            hash.update(buffer, 0, n); output.write(buffer, 0, n)
                            progress(count, asset.size)
                        }
                        output.fd.sync()
                    } }
                    if (count != asset.size || hash.digest().joinToString("") { "%02x".format(it) } != asset.sha256)
                        fail("download-invalid")
                    return target
                } finally { connection.disconnect() }
            }
            fail("invalid-response")
        } catch (failure: Throwable) { target.delete(); throw failure }
    }

    internal fun parseSearch(value: JSONObject): List<Project> {
        val array = value.getJSONArray("addons")
        if (array.length() > 10) fail("invalid-response")
        return (0 until array.length()).map { project(array.getJSONObject(it)) }.also { list ->
            if (list.map { it.id }.distinct().size != list.size) fail("invalid-response")
        }
    }

    internal fun parseRelease(value: JSONObject, expectedId: Long): Release {
        val addon = value.getJSONObject("addon")
        val project = project(addon)
        if (project.id != expectedId) fail("invalid-response")
        val releases = addon.getJSONArray("releases")
        if (releases.length() > 1000) fail("invalid-response")
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("prerelease", true)) continue
            val versions = release.optJSONArray("game_versions") ?: continue
            if (versions.length() > 100) fail("invalid-response")
            if ((0 until versions.length()).none { index ->
                val version = versions.getJSONObject(index)
                version.optString("game_type") == "forever" && version.optString("interface") == "16001"
            }) continue
            val url = release.getString("url")
            validateUrl(url, setOf("github.com", "api.github.com"))
            val apiPrefix = "https://api.github.com/repos/" + project.repository.removePrefix("https://github.com/") + "/releases/assets/"
            val browserAsset = url.startsWith(project.repository + "/releases/download/")
            val apiAsset = url.startsWith(apiPrefix) && (url.removePrefix(apiPrefix).toLongOrNull() ?: 0L) > 0L
            if (URI(url).rawQuery != null || (!browserAsset && !apiAsset)) fail("invalid-response")
            return Release(project, positive(release, "id"), release.getString("name").take(200), url)
        }
        fail("no-compatible-file")
    }

    internal fun parseAsset(value: JSONObject, release: Release): Asset {
        if (value.getBoolean("draft") || value.getBoolean("prerelease")) fail("no-compatible-file")
        val assets = value.getJSONArray("assets")
        if (assets.length() > 1000) fail("invalid-response")
        val matches = (0 until assets.length()).map { assets.getJSONObject(it) }
            .filter { it.getString("browser_download_url") == release.url }
        if (matches.size != 1) fail("integrity-unavailable")
        val asset = matches.single()
        val size = asset.getLong("size")
        val digest = asset.optString("digest")
        if (size !in 1..64L * 1024 * 1024) fail("archive-too-large")
        if (!digest.matches(Regex("sha256:[a-f0-9]{64}"))) fail("integrity-unavailable")
        return Asset(release, size, digest.removePrefix("sha256:"))
    }

    private fun project(value: JSONObject): Project {
        val repository = value.getString("repository")
        if (value.getString("source") != "GitHub" || !repositoryPattern.matches(repository)) fail("unsupported-source")
        validateUrl(repository, setOf("github.com"))
        val updatedAt = value.optJSONArray("releases")?.let { releases ->
            (0 until releases.length()).asSequence().mapNotNull { index -> releases.optJSONObject(index) }
                .filterNot { it.optBoolean("prerelease", true) }
                .filter { release ->
                    val versions = release.optJSONArray("game_versions") ?: return@filter false
                    (0 until versions.length()).any { versionIndex ->
                        val version = versions.optJSONObject(versionIndex)
                        version?.optString("game_type") == "forever" && version.optString("interface") == "16001"
                    }
                }
                .mapNotNull { release ->
                    release.optString("published_at").takeIf(String::isNotBlank)?.let { date ->
                        runCatching { Instant.parse(date) }.getOrNull()?.let { it to date }
                    }
                }.maxByOrNull { it.first }?.second
        }
        val downloadCount = (value.opt("total_download_count") as? Number)?.let { count ->
            runCatching {
                val exact = count.toString().toBigDecimal().toBigIntegerExact()
                exact.takeIf { count.toDouble().isFinite() && it.signum() >= 0 && it <= Long.MAX_VALUE.toBigInteger() }?.toLong()
            }.getOrNull()
        }
        return Project(positive(value, "id"), value.getString("repository_name").take(200),
            value.getString("owner_name").take(100), repository,
            downloadCount, updatedAt, null)
    }

    internal fun validateUrl(value: String, hosts: Set<String>) {
        val uri = try { URI(value) } catch (_: Exception) { fail("invalid-response") }
        if (value.length > 4096 || uri.scheme != "https" || uri.host !in hosts || uri.rawUserInfo != null ||
            uri.port != -1 || uri.rawFragment != null || uri.rawPath.split('/').any { it == "." || it == ".." }) fail("invalid-response")
    }

    private fun positive(value: JSONObject, key: String): Long = value.getLong(key).also {
        if (it <= 0) fail("invalid-response")
    }

    private fun json(url: String): JSONObject {
        validateUrl(url, setOf("hub.wowup.io", "api.github.com"))
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 20_000; readTimeout = 20_000
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "WoWForever-Experimental-AddonManager")
        }
        val deadline = System.nanoTime() + 60_000_000_000L
        try {
            if (connection.responseCode != 200) fail(when (connection.responseCode) {
                403, 429 -> "access-limited"
                else -> "service-unavailable"
            })
            return connection.inputStream.use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    if (System.nanoTime() > deadline) fail("timeout")
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (bytes.size() + count > 2 * 1024 * 1024) fail("invalid-response")
                    bytes.write(buffer, 0, count)
                }
                JSONObject(String(bytes.toByteArray(), Charsets.UTF_8))
            }
        } finally { connection.disconnect() }
    }
}
