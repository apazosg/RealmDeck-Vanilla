package app.gamenative

import io.sentry.Hint
import io.sentry.SentryEvent
import io.sentry.protocol.Message
import io.sentry.protocol.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VanillaSentryInitializerTest {
    @Test
    fun beforeSendTagsEveryEventWithTheSameCachedInstallationId() {
        var loads = 0
        val beforeSend = vanillaBeforeSend { "install-${++loads}" }
        val events = listOf(
            SentryEvent(IllegalStateException("test")),
            SentryEvent().apply { message = Message().apply { setMessage("test") } },
            SentryEvent().apply { contexts["vanilla_touch"] = mapOf("test" to true) },
            SentryEvent().apply {
                setTag("download.failure", "download_failed")
                contexts["download"] = mapOf("test" to true)
            },
        )
        for (event in events) {
            event.user = User()
            event.fingerprints = listOf("existing-fingerprint")
            val sent = beforeSend.execute(event, Hint())
            assertNotNull(sent)
            assertEquals("install-1", sent?.getTag("installation_id"))
            assertNull(sent?.user)
            assertEquals(listOf("existing-fingerprint"), sent?.fingerprints)
        }
        assertEquals(1, loads)
    }
}
