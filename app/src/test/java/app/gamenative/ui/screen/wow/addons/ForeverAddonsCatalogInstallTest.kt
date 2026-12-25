package app.gamenative.ui.screen.wow.addons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ForeverAddonsCatalogInstallTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `catalog install preserves canonical casing for pfQuest`() {
        assertCatalogFolder("pfquest", "pfQuest", "pfQuest.toc")
    }

    @Test
    fun `catalog install preserves canonical casing for pfQuest Turtle`() {
        assertCatalogFolder("pfquest-turtle", "pfQuest-turtle", "pfQuest-turtle.toc")
    }

    private fun assertCatalogFolder(archiveRoot: String, folder: String, toc: String) {
        val game = temporaryFolder.newFolder("game-${folder.lowercase()}")
        val archive = File(temporaryFolder.root, "$folder.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("$archiveRoot/$toc"))
            zip.write("## Interface: 11200\n## Title: $folder\n".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("$archiveRoot/module.lua"))
            zip.write("-- test\n".toByteArray())
            zip.closeEntry()
        }

        ForeverAddons.Store(game).installCatalog(archive, folder)

        val addon = ForeverAddons.Store(game).list().single()
        assertEquals(listOf(folder), addon.folders)
        assertTrue(File(game, "Interface/AddOns/$folder/$toc").isFile)
        assertTrue(!File(game, "Interface/AddOns/$archiveRoot").exists())
    }
}
