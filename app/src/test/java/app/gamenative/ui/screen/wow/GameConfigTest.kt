package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GameConfigTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun configWtf(root: File) = File(root, "${WowClientDownloader.FLAVOR_DIR}/WTF/Config.wtf")

    private fun portals(root: File) = configWtf(root).readLines().filter { it.startsWith("SET portal ") }

    private fun install(branch: String, config: String? = null): File {
        val root = tempFolder.newFolder()
        File(root, WowClientDownloader.BUILD_INFO).writeText(
            "Branch!STRING:0|Product!STRING:0\n$branch|${WowClientDownloader.TARGET_PRODUCT}\n",
        )
        config?.let { configWtf(root).apply { parentFile?.mkdirs() }.writeText(it) }
        return root
    }

    @Test
    fun noRegionPicked_newConfig_usesInstallRegion() {
        val root = install("eu")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(listOf("SET portal \"EU\""), portals(root))
    }

    @Test
    fun noRegionPicked_keepsExistingPortal() {
        val root = install("us", "SET portal \"EU\"\n")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(listOf("SET portal \"EU\""), portals(root))
    }

    @Test
    fun pickedRegion_replacesExistingPortal() {
        val root = install("us", "SET portal \"US\"\nSET gxApi \"D3D11\"\n")
        ensureGameConfig(root, "1920x1080", GameRegion.EU)
        assertEquals(listOf("SET portal \"EU\""), portals(root))
    }

    @Test
    fun resolution_alwaysMatchesContainer() {
        val root = install("us", "SET gxFullscreenResolution \"1280x720\"\nSET gxWindowedResolution \"953x720\"\n")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(
            listOf("SET gxFullscreenResolution \"1920x1080\"", "SET gxWindowedResolution \"1920x1080\""),
            configWtf(root).readLines().filter { it.contains("Resolution ") },
        )
    }

    @Test
    fun classicForeverConfig_isSeparateAndDoesNotRedirectOfficialConfig() {
        val root = install("us", "SET portal \"US\"\nSET gxApi \"D3D11\"\nSET gxWindowedResolution \"1280x720\"\nSET accountName \"private-user\"\n  set  CACHE-WG-123  secret\n\tSET\taccountList\tsecret\nSET realmList \"secret\"\n")
        val officialBefore = configWtf(root).readText()
        File(root, "${WowClientDownloader.FLAVOR_DIR}/WTF/ClassicForever.wtf").apply {
            parentFile?.mkdirs()
            writeText("SET accountName \"old-private-user\"\nSET gamePreference \"1\"\nSET portal \"wrong\"\n")
        }
        ensureClassicForeverConfig(root, "1920x1080")
        val classic = File(root, "${WowClientDownloader.FLAVOR_DIR}/WTF/ClassicForever.wtf").readText()
        assertEquals(officialBefore, configWtf(root).readText())
        assertEquals(1, classic.lines().count { it == "SET portal \"auth.gpon.com.co\"" })
        assertEquals(1, classic.lines().count { it == "SET gxWindowedResolution \"1920x1080\"" })
        assertEquals(true, classic.contains("SET accountName \"old-private-user\""))
        assertEquals(true, classic.contains("SET gamePreference \"1\""))
        assertEquals(false, classic.lines().contains("SET accountName \"private-user\""))
        assertEquals(false, classic.contains("CACHE-"))
        assertEquals(false, classic.contains("accountList"))
        assertEquals(false, classic.contains("realmList"))
        assertEquals("-config ClassicForever.wtf", classicForeverConfigArgs())
    }

    @Test
    fun classicForeverConfig_rejectsLinkToOfficialConfig() {
        val root = install("us", "SET portal \"US\"\n")
        val officialBefore = configWtf(root).readText()
        val classic = File(root, "${WowClientDownloader.FLAVOR_DIR}/WTF/ClassicForever.wtf")
        java.nio.file.Files.createSymbolicLink(classic.toPath(), configWtf(root).toPath())
        var rejected = false
        try {
            ensureClassicForeverConfig(root, "1920x1080")
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertEquals(true, rejected)
        assertEquals(officialBefore, configWtf(root).readText())
    }

    @Test
    fun classicForeverApplyRequiresValidatedLiveActiveTarget() {
        assertEquals(true, classicForeverMayApply("VALIDATED", sessionActive = true, processAlive = true))
        assertEquals(false, classicForeverMayApply("VALIDATED", sessionActive = false, processAlive = true))
        assertEquals(false, classicForeverMayApply("VALIDATED", sessionActive = true, processAlive = false))
        assertEquals(false, classicForeverMayApply("INCOMPLETE", sessionActive = true, processAlive = true))
        assertEquals(false, classicForeverMayApply("ALREADY_PATCHED", sessionActive = true, processAlive = true))
    }

    @Test
    fun classicForeverStartupBudgetExpiresAtTenMinutes() {
        val startedAt = 1_000_000_000L
        assertEquals(false, classicForeverStartupBudgetExpired(startedAt, startedAt + CLASSIC_FOREVER_STARTUP_BUDGET_NANOS - 1L))
        assertEquals(true, classicForeverStartupBudgetExpired(startedAt, startedAt + CLASSIC_FOREVER_STARTUP_BUDGET_NANOS))
        assertEquals(true, classicForeverStartupBudgetExpired(startedAt, startedAt + CLASSIC_FOREVER_STARTUP_BUDGET_NANOS + 1L))
    }
}
