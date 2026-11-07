package app.gamenative.ui.screen.wow

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

internal object PanvkRuntimeFiles {
    const val PANVK_SIZE = 31_142_504L
    const val PANVK_SHA256 = "5d9fdb881a66ddcd62dc06d3f6d9fe9c89b6740aaa94e3d7181d1dabab8284f9"
    const val NO_GL_SIZE = 1_944L
    const val NO_GL_SHA256 = "36e36a7d3f1c6fffcaebe4c8ad3602fd72c974489bee469215fb9ed88c18124b"

    fun isValidInstall(driverDir: File): Boolean =
        validMetadata(File(driverDir, "meta.json")) &&
            matches(File(driverDir, "libvulkan_panfrost.so"), PANVK_SIZE, PANVK_SHA256) &&
            matches(File(driverDir, "no-opengl/libGL.so.1"), NO_GL_SIZE, NO_GL_SHA256)

    private fun validMetadata(file: File): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        return runCatching {
            val metadata = JSONObject(file.readText())
            metadata.optString("name") == WowGraphicsProfile.PANVK_DRIVER &&
                metadata.optString("libraryName") == "libvulkan_panfrost.so"
        }.getOrDefault(false)
    }

    fun matches(file: File, expectedSize: Long, expectedSha256: String): Boolean {
        if (!file.isFile || file.length() != expectedSize) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expectedSha256
    }
}
