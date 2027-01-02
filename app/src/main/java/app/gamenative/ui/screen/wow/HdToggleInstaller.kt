package app.gamenative.ui.screen.wow

import app.gamenative.utils.Net
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import okhttp3.Request

internal const val HD_TOGGLE_FILE = "HDToggle.asi"
private const val HD_TOGGLE_URL =
    "https://github.com/fmustafayaman/OctoWoW-HD-Switch/releases/download/v1.2.7/HDToggle.dll"
private const val HD_TOGGLE_SHA256 = "8fa2cb6375241dafb4c44988b21833fa7adb3480aff7ff3fb880185c539b8aa5"
private const val HD_TOGGLE_BYTES = 84_480L

internal data class HdToggleSpec(
    val url: String = HD_TOGGLE_URL,
    val sha256: String = HD_TOGGLE_SHA256,
    val bytes: Long = HD_TOGGLE_BYTES,
)

internal interface HdToggleDownloader {
    suspend fun download(url: String, destination: File, tick: () -> Unit)
}

private object HttpHdToggleDownloader : HdToggleDownloader {
    override suspend fun download(url: String, destination: File, tick: () -> Unit) {
        val context = currentCoroutineContext()
        val call = Net.downloadHttp.newCall(Request.Builder().url(url).build())
        context.job.invokeOnCompletion { if (it != null) call.cancel() }
        call.execute().use { response ->
            if (!response.isSuccessful) throw IOException("Couldn't download $HD_TOGGLE_FILE (${response.code})")
            val body = response.body ?: throw IOException("Empty response while downloading $HD_TOGGLE_FILE")
            destination.outputStream().buffered().use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        context.ensureActive()
                        tick()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
    }
}

internal class HdToggleInstaller(
    private val gameRoot: File,
    private val downloader: HdToggleDownloader = HttpHdToggleDownloader,
    private val spec: HdToggleSpec = HdToggleSpec(),
) {
    val file: File get() = File(gameRoot, HD_TOGGLE_FILE)

    fun installed(): Boolean {
        val target = file
        return target.isFile && target.length() == spec.bytes && matches(target, spec.sha256)
    }

    suspend fun ensure(tick: () -> Unit = {}, onStatus: (String) -> Unit = {}) {
        if (installed()) return
        val target = file
        if (target.exists() && !target.delete()) throw IOException("Cannot replace invalid $HD_TOGGLE_FILE")
        onStatus("Installing HDToggle...")
        val temporary = File.createTempFile("hdtoggle-", ".tmp", gameRoot)
        try {
            downloader.download(spec.url, temporary, tick)
            if (temporary.length() != spec.bytes) {
                throw IOException("$HD_TOGGLE_FILE size verification failed (expected ${spec.bytes} bytes)")
            }
            if (!matches(temporary, spec.sha256)) throw IOException("$HD_TOGGLE_FILE SHA-256 verification failed")
            publish(temporary, target)
        } finally {
            temporary.delete()
        }
    }

    fun remove() {
        val target = file
        check(!target.exists() || target.delete()) { "Cannot remove $HD_TOGGLE_FILE" }
    }
}

internal suspend fun installActiveHdToggle(gameRoot: File, onStatus: (String) -> Unit) {
    val store = File(File(gameRoot, "Data"), ".realmdeck-hd")
    if (!File(store, "STANDARD").isFile && !File(store, "ULTRA").isFile) return
    HdToggleInstaller(gameRoot).ensure(onStatus = onStatus)
}

internal data class RetiredHdPack(val name: String, val bytes: Long, val sha256: String)

internal val RETIRED_HD_PACKS = listOf(
    RetiredHdPack("patch-I.mpq", 162091469L, "16f7e45adbcff14dd635d30fc058ce4dca4ea832c66a41aeedc284506870bbd3"),
)

internal fun retireHdPacks(data: File, retired: List<RetiredHdPack> = RETIRED_HD_PACKS) {
    for (pack in retired) {
        val file = File(data, pack.name)
        if (file.isFile && file.length() == pack.bytes && matches(file, pack.sha256)) {
            if (!file.delete()) throw IOException("Cannot remove retired ${pack.name}")
        }
    }
}

private fun publish(source: File, destination: File) {
    Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
}

private fun matches(file: File, expectedSha256: String): Boolean {
    if (!file.isFile) return false
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHex() == expectedSha256
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(Locale.ROOT, it) }
