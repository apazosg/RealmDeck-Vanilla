package app.gamenative.ui.screen.wow

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClassicForeverLoginSignalTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun ignoresExistingEventsAndOnlyAcceptsNewCompletePrivateGlueLoginLine() {
        val log = temporaryFolder.newFile("Connection.log")
        log.writeText("${privateLogin("14:14:00.797")}\nBattle.net logon requested host=\"auth.gpon.com.co\" port=\"1119\"\n")
        val signal = ClassicForeverLoginSignal(log, localTime("11/7", "14:14:00.798"))

        log.appendText("${officialLogin("14:14:00.900")}\nBattle.net logon requested host=\"auth.gpon.com.co\" port=\"1119\"\n")
        assertFalse(signal.poll(localTime("11/7", "14:14:00.900")))

        val freshLogin = privateLogin("14:14:01.000")
        log.appendText(freshLogin.take(52))
        assertFalse(signal.poll(localTime("11/7", "14:14:00.999")))
        log.appendText(freshLogin.drop(52) + "\n")
        assertTrue(signal.poll(localTime("11/7", "14:14:01.000")))
        log.appendText(freshLogin + "\n")
        assertFalse(signal.poll(localTime("11/7", "14:14:01.500")))
    }

    @Test
    fun ignoresWrongPortalAndGenericConnectionGrowth() {
        val log = temporaryFolder.newFile("Connection.log")
        val signal = ClassicForeverLoginSignal(log, localTime("11/7", "14:14:00.000"))

        log.appendText("${wrongPortalLogin("14:14:01.000")}\nBattle.net logon requested host=\"auth.gpon.com.co\" port=\"1119\"\n")
        assertFalse(signal.poll(localTime("11/7", "14:14:01.000")))
    }

    @Test
    fun ignoresPrivateGlueMarkerEmbeddedInUnrelatedRecord() {
        val log = temporaryFolder.newFile("Connection.log")
        val signal = ClassicForeverLoginSignal(log, localTime("11/7", "14:14:00.000"))
        val embeddedEvent = privateLogin("14:14:01.000").substringAfter("  ")

        log.appendText("11/7 14:14:01.000  [N][Connection] Diagnostic: $embeddedEvent\n")
        assertFalse(signal.poll(localTime("11/7", "14:14:01.000")))

        log.appendText("${privateLogin("14:14:02.000")}\n")
        assertTrue(signal.poll(localTime("11/7", "14:14:02.000")))
    }

    @Test
    fun detectsPrivateLoginAfterLogIsTruncatedAndRegrowsPastOldCursor() {
        val log = temporaryFolder.newFile("Connection.log")
        log.writeText("old connection log\n" + "x".repeat(8 * 1024))
        val signal = ClassicForeverLoginSignal(log, localTime("11/7", "14:14:00.798"))

        log.writeText("${privateLogin("14:14:01.000")}\n" + "new log content\n".repeat(700))
        assertTrue(log.length() > 8 * 1024)
        assertTrue(signal.poll(localTime("11/7", "14:14:01.000")))
    }

    @Test
    fun replacementIgnoresReplayedOldPrivateEventButAcceptsFreshAppend() {
        val log = temporaryFolder.newFile("Connection.log")
        log.writeText("old connection log\n" + "x".repeat(8 * 1024))
        val signal = ClassicForeverLoginSignal(log, localTime("11/7", "14:15:00.000"))
        val replacement = temporaryFolder.newFile("replacement.log")
        replacement.writeText("${privateLogin("14:14:00.797")}\n" + "replayed log content\n".repeat(700))

        Files.move(replacement.toPath(), log.toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertFalse(signal.poll(localTime("11/7", "14:15:01.000")))

        log.appendText("${privateLogin("14:16:00.000")}\n")
        assertTrue(signal.poll(localTime("11/7", "14:16:00.000")))
    }

    @Test
    fun rejectsMalformedEventTimestamps() {
        val log = temporaryFolder.newFile("Connection.log")
        val signal = ClassicForeverLoginSignal(log, localTime("11/7", "14:14:00.000"))

        log.appendText("${loginLine("13/32 14:14:01.000", "auth.gpon.com.co:1119")}\n")
        assertFalse(signal.poll(localTime("11/7", "14:14:01.000")))
    }

    @Test
    fun rejectsPriorDecemberReplayWhenArmedInJanuary() {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val log = temporaryFolder.newFile("Connection.log")
        val signal = ClassicForeverLoginSignal(log, localTime("1/10", "10:00:00.000", year))

        log.appendText("${privateLoginAt("12/15", "12:00:00.000")}\n")
        assertFalse(signal.poll(localTime("1/10", "11:00:00.000", year)))
    }

    @Test
    fun acceptsFreshJanuaryLoginAfterDecemberArmAndRejectsStaleDecemberLine() {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val log = temporaryFolder.newFile("Connection.log")
        val signal = ClassicForeverLoginSignal(log, localTime("12/31", "23:59:59.500", year))

        log.appendText("${privateLoginAt("12/31", "23:59:59.499")}\n")
        assertFalse(signal.poll(localTime("1/1", "00:00:00.000", year + 1)))

        log.appendText("${privateLoginAt("1/1", "00:00:00.000")}\n")
        assertTrue(signal.poll(localTime("1/1", "00:00:00.000", year + 1)))
    }

    @Test
    fun reportsOnlyFreshFatalLoginResultsFollowingPrivateGlueInSameBatch() {
        val log = temporaryFolder.newFile("Connection.log")
        val errors = mutableListOf<Int>()
        val armedAt = System.currentTimeMillis()
        val format = SimpleDateFormat("M/d H:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getDefault() }
        val signal = ClassicForeverLoginSignal(log, armedAt, onFreshLoginError = errors::add)

        val stale = armedAt - 60_000
        log.appendText("${format.format(stale)} [N][Connection] Fatal login error received result=\"309\"\n")
        signal.poll(armedAt)
        val now = armedAt + 1_000
        log.appendText("${format.format(now)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"us.actual.battle.net:1119\"\n")
        log.appendText("${format.format(now)} [N][Connection] Fatal login error received result=\"309\"\n")
        log.appendText("${format.format(now)} [N][Connection] Diagnostic errorCode=309\n")
        signal.poll(now)
        assertTrue(errors.isEmpty())

        val later = now + 1_000
        val laterStamp = format.format(later)
        log.appendText("$laterStamp  [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"auth.gpon.com.co:1119\"\n")
        log.appendText("$laterStamp [N][Connection] Fatal login error received result=\" (309)\"\n")
        log.appendText("$laterStamp [N][Connection] Fatal login error received result=\"309\"\n")
        log.appendText("$laterStamp [N][Connection] Fatal login error received result=\"(enum)309\"\n")
        assertTrue(signal.poll(later))

        assertEquals(listOf(309, 309, 309), errors)
    }

    @Test
    fun structuredEventsAreSanitizedAttemptScopedAndCarryEventAndReadClocks() {
        val log = temporaryFolder.newFile("Connection.log")
        val armedAt = System.currentTimeMillis()
        val format = SimpleDateFormat("M/d H:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getDefault() }
        val observed = mutableListOf<ClassicForeverLoginSignal.Event>()
        val signal = ClassicForeverLoginSignal(log, armedAt, onEvent = observed::add)
        val first = armedAt + 1_000
        val second = armedAt + 2_000
        log.appendText("${format.format(first)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"auth.gpon.com.co:1119\" account=\"SECRET_SENTINEL_7f31\"\n")
        log.appendText("${format.format(first - 1)} [N][Connection] Fatal login error received result=\"309\"\n")
        log.appendText("${format.format(second)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"us.actual.battle.net:1119\"\n")
        log.appendText("${format.format(second)} [N][Connection] Fatal login error received result=\"309\"\n")
        log.appendText("${format.format(second + 1)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"auth.gpon.com.co:1119\"\n")
        log.appendText("${format.format(second + 2)} [N][Connection] Protocol error: server identity check failed regionGroup=\"8\"\n")
        assertTrue(signal.poll(second + 3, 9_000_000L))

        assertEquals(listOf(ClassicForeverLoginSignal.Kind.PRIVATE_GLUE, ClassicForeverLoginSignal.Kind.PRIVATE_GLUE, ClassicForeverLoginSignal.Kind.IDENTITY_REJECTION), observed.map { it.kind })
        assertEquals(3, observed.last().attempt)
        assertEquals(8, observed.last().code)
        assertEquals(second + 2, observed.last().eventWallMillis)
        assertEquals(second + 3, observed.last().readWallMillis)
        assertEquals(9_000_000L, observed.last().readMonotonicNanos)
        assertFalse(observed.toString().contains("SECRET_SENTINEL_7f31"))
    }

    @Test
    fun parsesOnlyObservedBoundedAuthenticationResultField() {
        val log = temporaryFolder.newFile("Connection.log")
        val armedAt = System.currentTimeMillis()
        val format = SimpleDateFormat("M/d H:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getDefault() }
        val events = mutableListOf<ClassicForeverLoginSignal.Event>()
        val signal = ClassicForeverLoginSignal(log, armedAt, onEvent = events::add)
        val glueTime = armedAt + 1_000
        val authTime = armedAt + 2_000
        // Sanitized observed format: MALI_PORT.md records authentication result 0/ERROR_OK;
        // safe_login_evidence.py allowlists this fixed message and quoted result field.
        log.appendText("${format.format(glueTime)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"auth.gpon.com.co:1119\"\n")
        log.appendText("${format.format(authTime)} [N][Connection] Battle.net logon completed result=\"0\"\n")
        log.appendText("${format.format(authTime + 1)} [N][Connection] Battle.net logon completed account=\"hidden\"\n")
        assertTrue(signal.poll(authTime + 2))
        assertEquals(listOf(ClassicForeverLoginSignal.Kind.PRIVATE_GLUE, ClassicForeverLoginSignal.Kind.AUTHENTICATION), events.map { it.kind })
        assertEquals(0, events.last().code)
        assertFalse(events.toString().contains("hidden"))
    }

    @Test
    fun truncationDisarmsPriorPrivateAttemptUntilFreshPrivateGlue() {
        val log = temporaryFolder.newFile("Connection.log")
        val armedAt = System.currentTimeMillis()
        val format = SimpleDateFormat("M/d H:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getDefault() }
        val events = mutableListOf<ClassicForeverLoginSignal.Event>()
        val errors = mutableListOf<Int>()
        val signal = ClassicForeverLoginSignal(log, armedAt, onEvent = events::add, onFreshLoginError = errors::add)
        val glueTime = armedAt + 1_000
        log.appendText("${format.format(glueTime)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"auth.gpon.com.co:1119\"\n" + "filler\n".repeat(500))
        assertTrue(signal.poll(glueTime + 1))
        val beforeTruncate = events.size

        val afterTruncate = glueTime + 1_000
        log.writeText("${format.format(afterTruncate)} [N][Connection] Battle.net logon completed result=\"0\"\n")
        log.appendText("${format.format(afterTruncate + 1)} [N][Connection] Fatal login error received result=\"309\"\n")
        log.appendText("${format.format(afterTruncate + 2)} [N][Connection] Protocol error: server identity check failed regionGroup=\"8\"\n")
        assertFalse(signal.poll(afterTruncate + 3))
        assertEquals(beforeTruncate, events.size)
        assertTrue(errors.isEmpty())

        val nextGlue = afterTruncate + 4
        log.appendText("${format.format(nextGlue)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"auth.gpon.com.co:1119\"\n")
        log.appendText("${format.format(nextGlue + 1)} [N][Connection] Battle.net logon completed result=\"0\"\n")
        assertTrue(signal.poll(nextGlue + 2))
        assertEquals(ClassicForeverLoginSignal.Kind.AUTHENTICATION, events.last().kind)
        assertEquals(0, events.last().code)
    }

    @Test
    fun replacementDisarmsPriorPrivateAttempt() {
        val log = temporaryFolder.newFile("Connection.log")
        val armedAt = System.currentTimeMillis()
        val format = SimpleDateFormat("M/d H:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getDefault() }
        val events = mutableListOf<ClassicForeverLoginSignal.Event>()
        val errors = mutableListOf<Int>()
        val signal = ClassicForeverLoginSignal(log, armedAt, onEvent = events::add, onFreshLoginError = errors::add)
        val glueTime = armedAt + 1_000
        log.appendText("${format.format(glueTime)} [N][Connection] Glue login started loginType=\"(enum)0\" loginPortal=\"auth.gpon.com.co:1119\"\n")
        assertTrue(signal.poll(glueTime + 1))
        val replacement = temporaryFolder.newFile("replacement.log")
        val later = glueTime + 1_000
        replacement.writeText("${format.format(later)} [N][Connection] Battle.net logon completed result=\"0\"\n" +
            "${format.format(later + 1)} [N][Connection] Fatal login error received result=\"309\"\n")
        Files.move(replacement.toPath(), log.toPath(), StandardCopyOption.REPLACE_EXISTING)

        assertFalse(signal.poll(later + 2))
        assertEquals(1, events.size)
        assertTrue(errors.isEmpty())
    }

    private fun localTime(date: String, time: String, year: Int = Calendar.getInstance().get(Calendar.YEAR)): Long {
        val formatter = SimpleDateFormat("M/d/yyyy H:mm:ss.SSS", Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getDefault()
        }
        return formatter.parse("$date/$year $time")!!.time
    }

    private fun privateLogin(time: String) = privateLoginAt("11/7", time)

    private fun privateLoginAt(date: String, time: String) = loginLine("$date $time", "auth.gpon.com.co:1119")

    private fun officialLogin(time: String) = loginLine("11/7 $time", "us.actual.battle.net:1119")

    private fun wrongPortalLogin(time: String) = loginLine("11/7 $time", "auth.gpon.com.co.evil:1119")

    private fun loginLine(timestamp: String, portal: String) =
        "$timestamp  [N][Connection] Glue login started loginType=\"(enum)0\" launcherPortal=\"nullopt\" loginPortal=\"$portal\""
}
