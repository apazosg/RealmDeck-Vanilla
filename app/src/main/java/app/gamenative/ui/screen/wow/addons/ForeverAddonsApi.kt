package app.gamenative.ui.screen.wow.addons

import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import org.json.JSONArray
import org.json.JSONObject

/** Public addon routes only. No diagnostics capability or CurseForge key is used here. */
internal object ForeverAddonsApi {
    private const val BASE = "https://wow-forever-mali-backend.vercel.app/api/addons/"
    private val directDownloadHosts = setOf("edge.forgecdn.net", "media.forgecdn.net", "mediafilez.forgecdn.net")
    data class Project(
        val id: Long, val name: String, val summary: String, val authors: List<String>, val websiteUrl: String,
        val downloadCount: Long? = null, val updatedAt: String? = null, val rating: Double? = null,
        val canAutoInstall: Boolean = true,
    )
    data class Search(val projects: List<Project>, val index: Int, val nextIndex: Int?)
    data class Dependency(val projectId: Long, val name: String)
    data class Package(val projectId: Long, val fileId: Long, val name: String, val fileName: String,
        val size: Long, val sha1: String, val requiredDependencies: List<Dependency>, val downloadUrl: String?)
    class ApiException(val code: String) : IllegalStateException(code)

    private fun connection(route: String): HttpURLConnection = (URL(BASE + route).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = 20_000
        readTimeout = 30_000
        setRequestProperty("Accept-Encoding", "identity")
        setRequestProperty("Accept", "application/json")
    }

    private fun error(connection: HttpURLConnection): Nothing {
        val code = runCatching {
            connection.errorStream?.use { input ->
                val data = bounded(input, 8192)
                if (data.size > 8192) null else JSONObject(String(data, Charsets.UTF_8)).optString("error")
            }
        }.getOrNull()
        throw ApiException(when (code) {
            "service-not-configured", "access-unavailable", "rate-limited", "no-compatible-file",
            "distribution-disabled", "compatibility-unverified", "upstream-timeout", "upstream-unavailable" -> code!!
            else -> when (connection.responseCode) {
                401, 403 -> "access-unavailable"
                429 -> "rate-limited"
                503 -> "service-not-configured"
                else -> "service-unavailable"
            }
        })
    }

    private fun json(route: String): JSONObject {
        val conn = connection(route)
        try {
            if (conn.responseCode != 200) error(conn)
            return conn.inputStream.use { input ->
                val bytes = bounded(input, 2 * 1024 * 1024)
                if (bytes.size > 2 * 1024 * 1024) throw ApiException("invalid-response")
                JSONObject(String(bytes, Charsets.UTF_8))
            }
        } finally { conn.disconnect() }
    }

    fun search(query: String, index: Int = 0): Search {
        require(query.trim().length in 1..100 && index in 0..10_000)
        val result = json("search?query=${URLEncoder.encode(query.trim(), "UTF-8")}&index=$index")
        if (result.getInt("index") != index) throw ApiException("invalid-response")
        val projects = result.getJSONArray("projects")
        if (projects.length() > 20) throw ApiException("invalid-response")
        return Search((0 until projects.length()).map { i ->
            val item = projects.getJSONObject(i)
            val authors = item.optJSONArray("authors") ?: JSONArray()
            val link = item.optString("websiteUrl").takeIf {
                it.startsWith("https://www.curseforge.com/wow/addons/")
            }.orEmpty()
            Project(positive(item, "id"), item.getString("name").take(200), item.optString("summary").take(1000),
                (0 until minOf(authors.length(), 10)).map { authors.getString(it).take(100) }, link,
                item.optLongOrNull("downloadCount")?.takeIf { it >= 0 },
                item.optStringOrNull("updatedAt")?.takeIf(::isParseableDate),
                item.optDoubleOrNull("rating")?.takeIf { it >= 0.0 && it.isFinite() },
                item.optBoolean("canAutoInstall", true))
        }, result.getInt("index"), if (result.isNull("nextIndex")) null else result.getInt("nextIndex").also {
            if (it <= index || it > 10_000) throw ApiException("invalid-response")
        })
    }

    fun file(projectId: Long): Package {
        require(projectId > 0)
        val item = json("file?projectId=$projectId")
        if (!item.getBoolean("compatible") || positive(item, "projectId") != projectId) throw ApiException("invalid-response")
        val size = item.getLong("size")
        val hash = item.getString("sha1").lowercase()
        if (size <= 0 || !hash.matches(Regex("[a-f0-9]{40}"))) throw ApiException("invalid-response")
        val deps = item.getJSONArray("requiredDependencies")
        return Package(projectId, positive(item, "fileId"), item.getString("name").take(200),
            item.getString("fileName").take(200), size, hash, (0 until deps.length()).map { i ->
                val dep = deps.getJSONObject(i)
                Dependency(positive(dep, "projectId"), dep.getString("name").take(200))
            }, item.optString("downloadUrl").takeIf(String::isNotBlank)?.also(::validateDownloadUrl))
    }

    /** The caller deletes the returned private-cache ZIP in finally, after Store.install. */
    fun download(cacheDir: File, file: Package, onProgress: (Long, Long) -> Unit): File {
        val target = File.createTempFile("forever-addon-", ".zip", cacheDir)
        var url = file.downloadUrl ?: "${BASE}download?projectId=${file.projectId}&fileId=${file.fileId}"
        try {
            val hash = MessageDigest.getInstance("SHA-1")
            var count = 0L
            var complete = false
            for (hop in 0..3) {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false; connectTimeout = 20_000; readTimeout = 30_000
                    setRequestProperty("Accept-Encoding", "identity")
                    if (file.downloadUrl == null) setRequestProperty("Accept", "application/zip")
                }
                try {
                    val code = conn.responseCode
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        if (hop == 3) throw ApiException("invalid-response")
                        val location = conn.getHeaderField("Location") ?: throw ApiException("invalid-response")
                        val next = URL(URL(url), location).toString()
                        validateDownloadUrl(next)
                        url = next
                        continue
                    }
                    if (code != 200) {
                        if (file.downloadUrl == null) error(conn)
                        throw ApiException("service-unavailable")
                    }
                    val advertised = conn.getHeaderField("Content-Length")?.toLongOrNull()
                    if (advertised != null && advertised != file.size) throw ApiException("download-invalid")
                    conn.inputStream.use { input -> FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw ApiException("upstream-timeout")
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        if (count > file.size) throw ApiException("download-invalid")
                        output.write(buffer, 0, n)
                        hash.update(buffer, 0, n)
                        onProgress(count, file.size)
                    }
                    output.fd.sync()
                    } }
                    complete = true
                    break
                } finally { conn.disconnect() }
            }
            if (!complete) throw ApiException("invalid-response")
            val actual = hash.digest().joinToString("") { "%02x".format(it) }
            if (count != file.size || actual != file.sha1) throw ApiException("download-invalid")
            return target
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
    }

    private fun validateDownloadUrl(value: String) {
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: throw ApiException("invalid-response")
        if (uri.scheme != "https" || uri.host?.lowercase() !in directDownloadHosts || uri.userInfo != null || uri.port !in listOf(-1, 443))
            throw ApiException("invalid-response")
    }

    private fun positive(value: JSONObject, key: String): Long = value.getLong(key).also {
        if (it <= 0) throw ApiException("invalid-response")
    }

    private fun JSONObject.optLongOrNull(key: String): Long? = runCatching {
        if (isNull(key)) null else opt(key)?.toString()?.toLongOrNull()
    }.getOrNull()

    private fun JSONObject.optDoubleOrNull(key: String): Double? = runCatching {
        if (isNull(key)) null else opt(key)?.toString()?.toDoubleOrNull()
    }.getOrNull()

    private fun JSONObject.optStringOrNull(key: String): String? = runCatching {
        if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)
    }.getOrNull()

    private fun isParseableDate(value: String): Boolean = runCatching { Instant.parse(value) }.isSuccess ||
        runCatching { OffsetDateTime.parse(value) }.isSuccess || runCatching { LocalDate.parse(value) }.isSuccess

    private fun bounded(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        val deadline = System.nanoTime() + 60_000_000_000L
        while (true) {
            if (System.nanoTime() > deadline) throw ApiException("upstream-timeout")
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw ApiException("invalid-response")
            out.write(buffer, 0, n)
        }
    }

}
