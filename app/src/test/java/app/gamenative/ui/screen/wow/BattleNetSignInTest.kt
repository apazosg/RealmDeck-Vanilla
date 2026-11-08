package app.gamenative.ui.screen.wow

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class BattleNetSignInTest {
    @get:Rule val tempFolder = TemporaryFolder()

    @Test
    fun credentialLoadsRouteToSelectedVaultAndDefaultRemainsOfficial() {
        val context = mock<Context>()
        val official = mock<SharedPreferences>()
        val classic = mock<SharedPreferences>()
        whenever(context.getSharedPreferences(any(), eq(Context.MODE_PRIVATE))).thenAnswer { invocation ->
            when (invocation.getArgument<String>(0)) {
                "battle_net_login" -> official
                "classic_forever_login" -> classic
                else -> error("Unexpected credential vault")
            }
        }

        assertEquals(null, BattleNetSignIn.load(context))
        assertEquals(null, BattleNetSignIn.load(context, BattleNetSignIn.ServerMode.CLASSIC_FOREVER))

        verify(official).getString("email", null)
        verify(classic).getString("email", null)
        assertEquals(BattleNetSignIn.ServerMode.OFFICIAL, BattleNetSignIn.ServerMode.valueOf("OFFICIAL"))
    }

    @Test
    fun strictLoginCleanupFailsClosedWhenPreviousFileCannotBeRemoved() {
        val gameRoot = tempFolder.newFolder()
        val blockedLogin = java.io.File(gameRoot, "${WowClientDownloader.FLAVOR_DIR}/login.txt")
        blockedLogin.mkdirs()
        java.io.File(blockedLogin, "preserve-directory").writeText("x")

        val error = try {
            BattleNetSignIn.removeLoginFileOrThrow(gameRoot)
            null
        } catch (e: IllegalStateException) {
            e
        }

        assertEquals("Couldn't safely clear a previous login file; launch cancelled.", error?.message)
        assertEquals(true, blockedLogin.exists())
    }
}
