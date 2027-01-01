package app.gamenative.ui.screen.wow

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.toByteString

private val hdClient = OkHttpClient.Builder().followRedirects(false).build()

internal fun File.matchesPack(pack: HdPack, tick: () -> Unit = {}): Boolean {
    if (!isFile || length() != pack.bytes) return false
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(256 * 1024)
        while (true) {
            tick()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toByteString().hex() == pack.sha
}

internal fun File.partial() = File("$path.part")

internal fun downloadHd(
    files: Map<HdPack, File>,
    free: Long,
    progress: (Long) -> Unit,
) {
    var done = files.entries.sumOf { (pack, target) ->
        target.partial().length().takeIf { it <= pack.bytes } ?: 0L
    }
    val remaining = files.keys.sumOf { it.bytes } - done
    check(free >= remaining) { "Insufficient space: need $remaining bytes" }
    for ((pack, target) in files) {
        progress(done)
        val part = target.partial()
        if (part.length() > pack.bytes) check(part.delete())
        val start = part.length()
        if (start < pack.bytes) {
            val request = Request.Builder().url(pack.url).header("Accept-Encoding", "identity")
            if (start > 0) request.header("Range", "bytes=$start-")
            hdClient.newCall(request.build()).execute().use { response ->
                val append = when (response.code) {
                    206 -> {
                        check(response.header("Content-Range") == "bytes $start-${pack.bytes - 1}/${pack.bytes}") {
                            "Invalid range for ${pack.name}"
                        }
                        true
                    }
                    200 -> {
                        done -= start
                        false
                    }
                    else -> error("${pack.name}: HTTP ${response.code}")
                }
                val input = checkNotNull(response.body).byteStream()
                var left = if (append) pack.bytes - start else pack.bytes
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        check(count <= left) { "Oversized ${pack.name}" }
                        output.write(buffer, 0, count)
                        left -= count
                        done += count
                        progress(done)
                    }
                    check(left == 0L) { "Incomplete ${pack.name}. Resume with Download." }
                }
            }
        }
        if (!part.matchesPack(pack) { progress(done) }) {
            part.delete()
            error("SHA-256 mismatch: ${pack.name}")
        }
        check(part.renameTo(target)) { "Cannot save ${pack.name}" }
    }
}
