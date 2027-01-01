package app.gamenative.ui.screen.wow

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

internal object PanvkRuntimeFiles {
    private data class DriverDigest(val size: Long, val sha256: String)

    private val driverDigests = mapOf(
        WowGraphicsProfile.PANVK_DRIVER to DriverDigest(34_850_936L, "62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348"),
        WowGraphicsProfile.PANVK_ZENITH_2700_DRIVER to DriverDigest(31_221_680L, "96529f74c4e7d2eb0200c557e50c887157823b50ef68b264abf36a5c70f63388"),
        WowGraphicsProfile.PANVK_BETA_DRIVER to DriverDigest(31_142_504L, "5d9fdb881a66ddcd62dc06d3f6d9fe9c89b6740aaa94e3d7181d1dabab8284f9"),
        WowGraphicsProfile.PANVK_JIMVULKAN_DRIVER to DriverDigest(18_916_896L, "7ec4ffa9cfd141f3e38f9b1999a9ed8e17d4acce4fa0cce88edb1567fe926482"),
    )
    const val NO_GL_SIZE = 1_944L
    const val NO_GL_SHA256 = "36e36a7d3f1c6fffcaebe4c8ad3602fd72c974489bee469215fb9ed88c18124b"

    fun isValidInstall(driverDir: File): Boolean = isValidInstall(WowGraphicsProfile.PANVK_DRIVER, driverDir)

    fun isValidInstall(driver: String, driverDir: File): Boolean {
        val digest = driverDigests[driver] ?: return false
        return validMetadata(File(driverDir, "meta.json"), driver) &&
            matches(File(driverDir, "libvulkan_panfrost.so"), digest.size, digest.sha256) &&
            matches(File(driverDir, "no-opengl/libGL.so.1"), NO_GL_SIZE, NO_GL_SHA256)
    }

    private fun validMetadata(file: File, driver: String): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        return runCatching {
            val metadata = JSONObject(file.readText())
            metadata.optString("name") == driver &&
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
