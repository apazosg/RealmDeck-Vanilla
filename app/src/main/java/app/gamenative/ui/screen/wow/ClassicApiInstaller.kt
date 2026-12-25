package app.gamenative.ui.screen.wow

import app.gamenative.utils.Net
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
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
// ClassicAPI's DllMain normally installs hooks from a worker thread. MinHook
// then suspends the WoW main thread, which may be JIT-compiling under
// wowbox64's dynarec lock, so the worker blocks on the same lock before it can
// resume it. Patch DllMain to jump to a trampoline in unused .text padding
// that calls EnsureInitialized() on the main thread before game code runs,
// when no other emulated thread exists.
private const val CLASSIC_API_PATCHED_SHA256 = "9760d5b49a9309e0e315c6aa2aaf8de512b06ebafb9e2bdb109b9ad5a480765c"
private const val CLASSIC_API_PATCH_OFFSET = 0xd5aeL
private const val CLASSIC_API_PATCH_ORIGINAL =
    "5050506850e000105050ff15a0c0251085c0742250ff1598c02510eb19"
private const val CLASSIC_API_PATCH_REPLACEMENT =
    "e9fe2b1c00909090909090909090909090909090909090909090909090"
private const val CLASSIC_API_TRAMPOLINE_OFFSET = 0x1d01b1L
private const val CLASSIC_API_TRAMPOLINE_ORIGINAL = "cccccccccccccccccccc"
private const val CLASSIC_API_TRAMPOLINE_REPLACEMENT = "e8f0d1e3ffe929d4e3ff"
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
    val needsApi = !matches(api, CLASSIC_API_PATCHED_SHA256)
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
            applyClassicApiPatch(temporary)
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

private fun applyClassicApiPatch(file: File) {
    RandomAccessFile(file, "rw").use { access ->
        verifyBytes(access, CLASSIC_API_PATCH_OFFSET, CLASSIC_API_PATCH_ORIGINAL)
        verifyBytes(access, CLASSIC_API_TRAMPOLINE_OFFSET, CLASSIC_API_TRAMPOLINE_ORIGINAL)
        access.seek(CLASSIC_API_PATCH_OFFSET)
        access.write(CLASSIC_API_PATCH_REPLACEMENT.hexToBytes())
        access.seek(CLASSIC_API_TRAMPOLINE_OFFSET)
        access.write(CLASSIC_API_TRAMPOLINE_REPLACEMENT.hexToBytes())
    }
    if (!matches(file, CLASSIC_API_PATCHED_SHA256)) throw IOException("SHA-256 verification failed for ClassicAPI")
}

private fun verifyBytes(access: RandomAccessFile, offset: Long, expectedHex: String) {
    access.seek(offset)
    val expected = expectedHex.hexToBytes()
    val actual = ByteArray(expected.size)
    access.readFully(actual)
    if (!actual.contentEquals(expected)) throw IOException("Unexpected ClassicAPI binary; refusing to patch")
}

private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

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
