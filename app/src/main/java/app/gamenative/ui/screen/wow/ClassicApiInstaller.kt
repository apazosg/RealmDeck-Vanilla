package app.gamenative.ui.screen.wow

import app.gamenative.utils.Net
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import okhttp3.Request

private const val CLASSIC_API_URL =
    "https://github.com/brues-code/ClassicAPI/releases/download/v1.26.1/ClassicAPI.dll"
private const val CLASSIC_API_SHA256 = "aaa1ae19256ddcc75342b44c172eeff38722114c7a5b9b37cb28c26f055bea99"
private const val LOADER_URL =
    "https://github.com/ThirteenAG/Ultimate-ASI-Loader/releases/download/v10.1.4/Ultimate-ASI-Loader-NoPDB.zip"
private const val ARCHIVE_SHA256 = "3b4b3a491ae0a55cb9c2a4ad0106dc4126368a7efb2e02d39d4f7119fd129a0a"
private const val LOADER_SHA256 = "6598cf099c473621789a2553fe3dbcd892981755144ede5a1bbeb8678ac2e844"

internal suspend fun installClassicApi(gameRoot: File, onStatus: (String) -> Unit) {
    val root = gameRoot.canonicalFile
    val api = File(root, "ClassicAPI.asi")
    // WoW imports winmm at startup. Keep d3d9 exclusively for DXVK.
    val loader = File(root, "winmm.dll")
    val needsLoader = !matches(loader, LOADER_SHA256)
    val needsApi = !matches(api, CLASSIC_API_SHA256)
    if (!needsLoader && !needsApi) return
    if (needsLoader && loader.exists()) throw IOException("Another winmm.dll is already installed")
    onStatus("Installing ClassicAPI...")
    val temporary = File.createTempFile("classicapi-", ".tmp", root)
    try {
        if (needsLoader) {
            downloadVerified(LOADER_URL, temporary, ARCHIVE_SHA256)
            ZipFile(temporary).use { archive ->
                extractVerified(archive, "dinput8.dll", loader, LOADER_SHA256)
            }
        }
        if (needsApi) {
            val previous = File(root, "ClassicAPI.dll")
            if (matches(previous, CLASSIC_API_SHA256)) previous.copyTo(temporary, overwrite = true)
            else downloadVerified(CLASSIC_API_URL, temporary, CLASSIC_API_SHA256)
            publish(temporary, api)
        }
    } finally {
        temporary.delete()
    }
}

private suspend fun downloadVerified(url: String, destination: File, expectedSha256: String) {
    val context = currentCoroutineContext()
    val call = Net.downloadHttp.newCall(Request.Builder().url(url).build())
    context.job.invokeOnCompletion { if (it != null) call.cancel() }
    call.execute().use { response ->
        if (!response.isSuccessful) throw IOException("Couldn't download ClassicAPI components (${response.code})")
        val body = response.body ?: throw IOException("Empty response while downloading ClassicAPI components")
        val digest = MessageDigest.getInstance("SHA-256")
        destination.outputStream().buffered().use { output ->
            body.byteStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                }
            }
        }
        if (digest.digest().toHex() != expectedSha256) {
            destination.delete()
            throw IOException("SHA-256 verification failed for ClassicAPI components")
        }
    }
}

private suspend fun extractVerified(archive: ZipFile, entryName: String, destination: File, expectedSha256: String) {
    val context = currentCoroutineContext()
    val entry = archive.getEntry(entryName) ?: throw IOException("ASI loader archive is missing $entryName")
    val temporary = File.createTempFile("${destination.nameWithoutExtension}-", ".tmp", destination.parentFile)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        archive.getInputStream(entry).buffered().use { input ->
            temporary.outputStream().buffered().use { output ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                }
            }
        }
        if (digest.digest().toHex() != expectedSha256) throw IOException("SHA-256 verification failed for $entryName")
        publish(temporary, destination)
    } finally {
        temporary.delete()
    }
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

private fun publish(source: File, destination: File) {
    android.system.Os.rename(source.path, destination.path)
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(Locale.ROOT, it) }
