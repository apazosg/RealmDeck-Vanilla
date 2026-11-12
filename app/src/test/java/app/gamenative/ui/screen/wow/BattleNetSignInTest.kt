package app.gamenative.ui.screen.wow

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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

    @Test
    fun expiredPreviousWatcherCannotRemoveReplacementLogin() {
        val gameRoot = tempFolder.newFolder()
        val loginFile = loginFile(gameRoot)
        val atExpiryCheck = CountDownLatch(1)
        val releaseExpiryCheck = CountDownLatch(1)
        val clockCalls = AtomicInteger()

        val watcherA = BattleNetSignIn.stageLoginFile(gameRoot, BattleNetSignIn.Login("a", "a"), 10, 10, {
            if (clockCalls.incrementAndGet() == 1) 0L else {
                atExpiryCheck.countDown()
                check(releaseExpiryCheck.await(5, TimeUnit.SECONDS))
                10L
            }
        })
        assertTrue("Watcher A did not reach its expiry check", atExpiryCheck.await(5, TimeUnit.SECONDS))
        assertEquals("a\na\n", loginFile.readText())

        BattleNetSignIn.stageLoginFile(gameRoot, BattleNetSignIn.Login("b", "b"), 60_000, 60_000)
        releaseExpiryCheck.countDown()
        runBlocking { watcherA.join() }
        assertTrue(loginFile.exists())
        assertEquals("b\nb\n", loginFile.readText())
        BattleNetSignIn.removeLoginFile(gameRoot)
    }

    @Test
    fun currentWatcherCleansOnTimeoutAndHotfixSignal() {
        val timeoutRoot = tempFolder.newFolder()
        val timeoutLogin = loginFile(timeoutRoot)
        val timeoutWatcher = BattleNetSignIn.stageLoginFile(timeoutRoot, BattleNetSignIn.Login("a", "a"), 0, 10, { 0L })
        runBlocking { timeoutWatcher.join() }
        assertFalse(timeoutLogin.exists())

        val hotfixRoot = tempFolder.newFolder()
        val hotfixLogin = loginFile(hotfixRoot)
        val watcherStarted = CountDownLatch(1)
        val hotfixWatcher = BattleNetSignIn.stageLoginFile(hotfixRoot, BattleNetSignIn.Login("b", "b"), 60_000, 10, {
            watcherStarted.countDown()
            System.currentTimeMillis()
        })
        assertTrue("Watcher did not initialize", watcherStarted.await(5, TimeUnit.SECONDS))
        val hotfix = File(hotfixRoot, "${WowClientDownloader.FLAVOR_DIR}/Logs/Hotfix.log")
        hotfix.parentFile!!.mkdirs()
        hotfix.writeBytes(ByteArray(50_001))
        runBlocking { hotfixWatcher.join() }
        assertFalse(hotfixLogin.exists())
    }

    @Test
    fun explicitCleanupInvalidatesWatcherBeforeNextLogin() {
        val gameRoot = tempFolder.newFolder()
        val loginFile = loginFile(gameRoot)
        val atExpiryCheck = CountDownLatch(1)
        val releaseExpiryCheck = CountDownLatch(1)
        val clockCalls = AtomicInteger()
        val watcherA = BattleNetSignIn.stageLoginFile(gameRoot, BattleNetSignIn.Login("a", "a"), 10, 10, {
            if (clockCalls.incrementAndGet() == 1) 0L else {
                atExpiryCheck.countDown()
                check(releaseExpiryCheck.await(5, TimeUnit.SECONDS))
                10L
            }
        })
        assertTrue("Watcher did not reach its expiry check", atExpiryCheck.await(5, TimeUnit.SECONDS))
        BattleNetSignIn.removeLoginFile(gameRoot)
        BattleNetSignIn.stageLoginFile(gameRoot, BattleNetSignIn.Login("b", "b"), 60_000, 60_000)

        releaseExpiryCheck.countDown()
        runBlocking { watcherA.join() }
        assertTrue(loginFile.exists())
        assertEquals("b\nb\n", loginFile.readText())
        BattleNetSignIn.removeLoginFile(gameRoot)
        assertFalse(loginFile.exists())
    }

    private fun loginFile(gameRoot: File) = File(File(gameRoot, WowClientDownloader.FLAVOR_DIR), "login.txt")
}
