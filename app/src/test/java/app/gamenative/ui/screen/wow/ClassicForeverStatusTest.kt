package app.gamenative.ui.screen.wow

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import okio.Buffer
import java.io.IOException
import java.time.Instant

class ClassicForeverStatusTest {
    @Test
    fun validFeedReportsExactFullBuildAndIndependentServiceFlags() {
        val feed = ClassicForeverStatusStore.parseFeed(JSONObject("""
            {"schema":1,"updated":"2026-11-07T19:00:00Z","clientBuilds":[" 01.060.01.070862 "],
             "realm":{"name":"Classic Forever","login":true,"world":false},"maintenance":true,
             "message":"hello","message_en":"service notice","ignored":{"url":"https://example.invalid"}}
        """))

        assertEquals(BuildAdmission.ANNOUNCED, feed.buildAdmission("1.60.1.70862"))
        assertEquals(BuildAdmission.ANNOUNCED, feed.buildAdmission(" 01.060.01.070862 "))
        assertEquals(BuildAdmission.NOT_ANNOUNCED, feed.buildAdmission("1.60.1.7086"))
        assertEquals(BuildAdmission.UNKNOWN, feed.buildAdmission(null))
        assertEquals(true, feed.login)
        assertEquals(false, feed.world)
        assertEquals(true, feed.maintenance)
        assertEquals("service notice", feed.message)
    }

    @Test
    fun missingEmptyOrInvalidBuildListMeansUnknown() {
        listOf("{}", "\"clientBuilds\":[]", "\"clientBuilds\":[\"1.60.1.1junk\"]").forEach { extra ->
            val json = """{"schema":1,"updated":"2026-11-07T19:00:00Z"${if (extra == "{}") "" else ",$extra"}}"""
            val feed = ClassicForeverStatusStore.parseFeed(JSONObject(json))
            assertNull(feed.clientBuilds)
            assertEquals(BuildAdmission.UNKNOWN, feed.buildAdmission("1.60.1.1"))
        }
    }

    @Test
    fun schemaAndTimestampMustValidateAndFreshnessChecksBothTimes() {
        assertThrows { ClassicForeverStatusStore.parseFeed(JSONObject("""{"schema":2,"updated":"2026-11-07T19:00:00Z"}""")) }
        assertThrows { ClassicForeverStatusStore.parseFeed(JSONObject("""{"schema":1,"updated":"tomorrow"}""")) }
        val feed = ClassicForeverStatusStore.parseFeed(JSONObject("""{"schema":1,"updated":"2026-11-07T19:00:00Z"}"""))
        val now = Instant.parse("2026-11-07T19:10:00Z").toEpochMilli()
        assertTrue(ClassicForeverStatusSnapshot(feed, now - 1_000).isCurrent(now))
        assertFalse(ClassicForeverStatusSnapshot(feed, now - ClassicForeverStatusStore.MAX_AGE_MS - 1).isCurrent(now))
        assertFalse(ClassicForeverStatusSnapshot(feed, now + 1).isCurrent(now))
        val future = feed.copy(updated = "2026-11-07T19:20:00Z")
        assertFalse(ClassicForeverStatusSnapshot(future, now).isCurrent(now))
    }

    @Test
    fun serviceMessageIsBoundedAndControlCharactersRemoved() {
        val message = "x\u0000".repeat(400)
        val feed = ClassicForeverStatusStore.parseFeed(JSONObject().put("schema", 1)
            .put("updated", "2026-11-07T19:00:00Z").put("message", message))
        assertEquals(300, feed.message?.length)
        assertFalse(feed.message.orEmpty().contains('\u0000'))
    }

    @Test
    fun boundedBodyReaderAcceptsShortEofAndRejectsMoreThanLimit() {
        assertEquals("short", String(readBoundedStatusBody(Buffer().writeUtf8("short"), 64), Charsets.UTF_8))
        assertEquals(64, readBoundedStatusBody(Buffer().writeUtf8("x".repeat(64)), 64).size)
        try {
            readBoundedStatusBody(Buffer().writeUtf8("x".repeat(65)), 64)
            throw AssertionError("Expected response size failure")
        } catch (_: IOException) {
            // Expected.
        }
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected validation failure")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
