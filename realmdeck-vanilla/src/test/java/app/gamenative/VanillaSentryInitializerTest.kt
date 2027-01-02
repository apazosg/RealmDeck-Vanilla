package app.gamenative

import io.sentry.Attachment
import io.sentry.Hint
import io.sentry.Scope
import io.sentry.SentryClient
import io.sentry.SentryEnvelope
import io.sentry.SentryEvent
import io.sentry.SentryItemType
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import io.sentry.Breadcrumb
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.User
import io.sentry.transport.ITransport
import io.sentry.transport.RateLimiter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VanillaSentryInitializerTest {
    @Test
    fun beforeSendTagsEveryEventWithTheSameCachedInstallationId() {
        var loads = 0
        val beforeSend = vanillaBeforeSend(
            loadInstallationId = { "install-${++loads}" },
            loadHdTelemetry = { mapOf("hd_mode" to "standard", "hd_helper" to "ok") },
        )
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
            assertEquals("standard", sent?.getTag("hd_mode"))
            assertEquals("ok", sent?.getTag("hd_helper"))
            assertNull(sent?.user)
            assertEquals(listOf("existing-fingerprint"), sent?.fingerprints)
        }
        assertEquals(1, loads)
    }

    @Test
    fun perfBeforeSendKeepsHdFieldsAndTags() {
        val beforeSend = vanillaBeforeSend(
            loadInstallationId = { error("perf must not load the installation ID") },
            loadHdTelemetry = { mapOf("hd_mode" to "ultra", "hd_helper" to "invalid") },
        )
        val event = SentryEvent().apply {
            message = Message().apply { setMessage("vanilla_perf") }
            setTag("installation_id", "scope-id")
            contexts["vanilla_perf"] = mapOf(
                "fps_avg_x10" to 530L,
                "hd_mode" to "ultra",
                "hd_helper" to "invalid",
                "path" to "excluded",
            )
        }

        val sent = beforeSend.execute(event, Hint())
        assertNotNull(sent)
        assertEquals(mapOf("fps_avg_x10" to 530L, "hd_mode" to "ultra", "hd_helper" to "invalid"), sent?.contexts?.get("vanilla_perf"))
        assertEquals("ultra", sent?.getTag("hd_mode"))
        assertEquals("invalid", sent?.getTag("hd_helper"))
        assertNull(sent?.getTag("installation_id"))
    }

    @Test
    fun perfBeforeSendKeepsOnlyPerformanceContextAndDropsAttachmentsAndInstallationId() {
        val beforeSend = vanillaBeforeSend(loadInstallationId = { error("perf must not load the installation ID") })
        val event = SentryEvent().apply {
            message = Message().apply { setMessage("vanilla_perf") }
            level = SentryLevel.INFO
            fingerprints = listOf("vanilla_perf")
            setTag("installation_id", "scope-id")
            user = User()
            request = Request()
            serverName = "host"
            breadcrumbs = listOf(Breadcrumb())
            extras = mapOf("log" to "excluded")
            contexts["device"] = mapOf("id" to "device-id")
            contexts["vanilla_perf"] = mapOf("fps_avg_x10" to 530L, "fps_limit_enabled" to 0,
                "display_refresh_hz" to 120, "window_updates_avg_x10" to 1500L, "touch_failure_dist" to mapOf("copy" to 2), "path" to "excluded")
        }
        val attachment = Attachment(byteArrayOf(1), "excluded")
        val hint = Hint.withAttachment(attachment).apply { screenshot = attachment }

        assertEquals(event, beforeSend.execute(event, hint))
        assertNull(event.getTag("installation_id"))
        assertNull(event.user)
        assertNull(event.request)
        assertNull(event.serverName)
        assertTrue(event.breadcrumbs.isNullOrEmpty())
        assertTrue(event.extras.isNullOrEmpty())
        assertEquals(1, event.contexts.size())
        assertEquals(mapOf("fps_avg_x10" to 530L, "fps_limit_enabled" to 0,
                "display_refresh_hz" to 120, "window_updates_avg_x10" to 1500L, "touch_failure_dist" to mapOf("copy" to 2)), event.contexts["vanilla_perf"])
        assertEquals(SentryLevel.INFO, event.level)
        assertEquals(listOf("vanilla_perf"), event.fingerprints)
        assertTrue(hint.attachments.isEmpty())
        assertNull(hint.screenshot)
    }

    @Test
    fun perfEnvelopeDoesNotIncludeTheActiveSentrySessionOrScope() {
        val envelopes = mutableListOf<SentryEnvelope>()
        val options = SentryOptions().apply {
            dsn = "https://public@example.invalid/1"
            release = "test"
            distinctId = "installation-sentinel"
            beforeSend = vanillaBeforeSend(loadInstallationId = { error("perf must not load the installation ID") })
            setTransportFactory { opts, _ ->
                object : ITransport {
                    override fun send(envelope: SentryEnvelope, hint: Hint) { envelopes += envelope }
                    override fun flush(timeoutMillis: Long) = Unit
                    override fun getRateLimiter() = RateLimiter(opts)
                    override fun close(isRestarting: Boolean) = Unit
                    override fun close() = Unit
                }
            }
        }
        val client = SentryClient(options)
        try {
            val scope = Scope(options).apply {
                bindClient(client)
                startSession()
                setTag("installation_id", "installation-sentinel")
                addAttachment(Attachment(byteArrayOf(1), "excluded"))
            }
            assertNotNull(scope.session)
            scope.captureVanillaPerf(mapOf("fps_avg_x10" to 530L))
            val envelope = envelopes.single()
            assertNull(envelope.header.traceContext)
            val item = envelope.items.single()
            assertEquals(SentryItemType.Event, item.header.type)
            val payload = item.data.decodeToString()
            assertTrue(payload.contains("vanilla_perf"))
            assertFalse(payload.contains("installation-sentinel"))
            assertNotNull(scope.session)
        } finally {
            client.close()
        }
    }

    @Test
    fun perfQuotaPersistsAcrossReporterInstancesAndReopensAtOneHour() {
        var now = 0L
        var last = emptyMap<String, Long>()
        fun quota() = VanillaPerfQuota({ now }, { last }) {
            last = it
            true
        }

        assertTrue(quota().tryAcquire("PanVK-Mali-27.0.0"))
        assertFalse(quota().tryAcquire("PanVK-Mali-27.0.0"))
        assertTrue(quota().tryAcquire("PanVK-Mali-JimVulkan-1.7.0"))
        assertTrue(quota().tryAcquire("System"))
        assertTrue(quota().tryAcquire(null))
        assertFalse(quota().tryAcquire("fifth"))
        now = 3_599_999L
        assertFalse(quota().tryAcquire("PanVK-Mali-27.0.0"))
        now++
        assertTrue(quota().tryAcquire("PanVK-Mali-27.0.0"))
        assertFalse(quota().tryAcquire("PanVK-Mali-27.0.0"))
    }
}
