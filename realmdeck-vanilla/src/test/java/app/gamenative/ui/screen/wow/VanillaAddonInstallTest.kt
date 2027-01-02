package app.gamenative.ui.screen.wow

import android.content.Context
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = android.app.Application::class)
class VanillaAddonInstallTest {
    @get:Rule val gameRoot = TemporaryFolder()

    @Test
    fun installsAuxBarAndRareAlertsAfterTouch() {
        val context = RuntimeEnvironment.getApplication()
        val install = Class.forName("app.gamenative.ui.screen.wow.WowLaunchPreparationKt").getDeclaredMethod(
            "installRealmDeckVanillaAddon",
            Context::class.java, File::class.java, Int::class.javaPrimitiveType, Float::class.javaObjectType,
        )
        install.isAccessible = true
        install.invoke(null, context, gameRoot.root, 664, null)

        val addon = File(gameRoot.root, "Interface/AddOns/RealmDeckVanilla")
        val toc = File(addon, "RealmDeckVanilla.toc").readLines()
        val touch = toc.indexOf("Touch.lua")
        assertTrue("Touch.lua is missing from the TOC", touch >= 0)
        assertEquals("RealmDeckAux.lua", toc.getOrNull(touch + 1))
        assertEquals(1, toc.count { it == "RealmDeckAux.lua" })

        val asset = context.assets.open("touch/RealmDeckAux.lua").use { it.readBytes() }
        assertTrue(asset.isNotEmpty())
        assertArrayEquals(asset, File(addon, "RealmDeckAux.lua").readBytes())

        assertTrue(toc.contains("## SavedVariablesPerCharacter: RealmDeckTouchLayout, RealmDeckRareAlerts"))
        assertTrue(toc.indexOf("RealmDeckRares.lua") > touch)
        assertEquals(1, toc.count { it == "RealmDeckRares.lua" })
        val rares = File(addon, "RealmDeckRares.lua").readText()
        assertTrue(!rares.contains("TargetNearestEnemy"))
        assertTrue(rares.contains("if settings.timeout == nil then settings.timeout = 0 end"))
        assertTrue(rares.contains("settings.timeout > 0 and GetTime() - card.shownAt >= settings.timeout"))
        for (api in listOf(
            "QuestieOcto.DatabaseAPI", "GetTrackingMeta(\"rares\")", "GetMapIDByName", "GetCreatureMapIDs", "GetCreatureName",
            "TargetByName(candidate, true)", "UnitClassification", "SetPortraitTexture", "/rdrare",
            "\"OnUpdate\", function(self, elapsed)", "scanElapsed = scanElapsed + elapsed",
        )) {
            assertTrue("Missing rare alert API: $api", rares.contains(api))
        }
        val shortcuts = File(addon, "Touch.lua").readText()
        assertTrue(shortcuts.contains("autoLabels.Rares:SetText"))
        assertTrue(shortcuts.contains("RealmDeckRares:SetEnabled(not RealmDeckRares:IsEnabled())"))
    }
}
