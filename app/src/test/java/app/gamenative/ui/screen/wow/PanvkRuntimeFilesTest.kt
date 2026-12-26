package app.gamenative.ui.screen.wow

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PanvkRuntimeFilesTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun pinsMatchStagedPanvkAndNoGlAssets() {
        val archive = listOf(
            File("../app/src/main/assets/bundled_components/panvk-mali.zip"),
            File("app/src/main/assets/bundled_components/panvk-mali.zip"),
        ).firstOrNull { it.isFile } ?: error("Run tools/fetch_mali_components.sh before the Mali runtime tests")
        val dir = temporaryFolder.newFolder("staged-panvk")
        ZipFile(archive).use { zip ->
            for (name in listOf("meta.json", "libvulkan_panfrost.so", "no-opengl/libGL.so.1")) {
                val destination = File(dir, name)
                destination.parentFile.mkdirs()
                zip.getInputStream(zip.getEntry(name)).use { input ->
                    destination.outputStream().use { input.copyTo(it) }
                }
            }
        }
        assertTrue(PanvkRuntimeFiles.isValidInstall(dir))
        val shim = File(dir, "no-opengl/libGL.so.1")
        val original = shim.readBytes()
        shim.writeBytes(original.copyOf(12))
        assertFalse(PanvkRuntimeFiles.isValidInstall(dir))
        shim.writeBytes(original)
        assertTrue(PanvkRuntimeFiles.isValidInstall(dir))
        File(dir, "meta.json").writeText("not JSON")
        assertFalse(PanvkRuntimeFiles.isValidInstall(dir))
    }

    @Test
    fun metadataFirstPartialExtractionIsInvalidAndCanBeRetried() {
        val dir = temporaryFolder.newFolder("panvk")
        File(dir, "meta.json").writeText("{\"name\": \"PanVK-Mali-beta17\", \"libraryName\": \"libvulkan_panfrost.so\"}")
        assertFalse(PanvkRuntimeFiles.isValidInstall(dir))

        File(dir, "libvulkan_panfrost.so").writeBytes(ByteArray(16))
        File(dir, "no-opengl").mkdirs()
        File(dir, "no-opengl/libGL.so.1").writeBytes(ByteArray(12))
        assertFalse(PanvkRuntimeFiles.isValidInstall(dir))
    }

    @Test
    fun missingMetadataAndTruncatedLibrariesAreInvalid() {
        val dir = temporaryFolder.newFolder("panvk")
        File(dir, "libvulkan_panfrost.so").writeBytes(byteArrayOf(0))
        File(dir, "no-opengl").mkdirs()
        File(dir, "no-opengl/libGL.so.1").writeBytes(byteArrayOf(0))
        assertFalse(PanvkRuntimeFiles.isValidInstall(dir))

        File(dir, "meta.json").writeText("{\"name\": \"PanVK-Mali-beta17\", \"libraryName\": \"libvulkan_panfrost.so\"}")
        assertFalse(PanvkRuntimeFiles.isValidInstall(dir))
    }

}
