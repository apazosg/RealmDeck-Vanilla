package app.gamenative

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.winlator.core.envvars.EnvVars
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VanillaLaunchDiagnosticsTest {
    private data class Outcome(val error: Throwable?, val event: String, val data: Map<String, Any>)
    private val outcomes = mutableListOf<Outcome>()
    private val phases = mutableListOf<String>()
    private var outcomeLatch = CountDownLatch(1)

    private val testReporter = object : VanillaLaunchDiagnostics.Reporter {
        override fun breadcrumb(phase: String) { phases += phase }
        override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) {
            outcomes += Outcome(error, event, data)
            outcomeLatch.countDown()
        }
    }

    private fun perfReporter(latch: CountDownLatch, reports: MutableList<Map<String, Any>>) = object : VanillaLaunchDiagnostics.Reporter {
        override fun breadcrumb(phase: String) = Unit
        override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
        override fun capturePerf(data: Map<String, Any>) { synchronized(reports) { reports += data }; latch.countDown() }
    }

    private fun awaitOutcome(): Outcome {
        assertTrue("diagnostic report timed out", outcomeLatch.await(5, TimeUnit.SECONDS))
        return outcomes.last()
    }

    @After
    fun resetReporter() {
        VanillaLaunchDiagnostics.reporter = null
        VanillaLaunchDiagnostics.clockMillis = { System.nanoTime() / 1_000_000L }
        VanillaLaunchDiagnostics.setForeground(true)
    }

    @Test
    fun preparationFailureIncludesPhaseAndSafeExtras() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        val failure = IllegalStateException("prep")
        VanillaLaunchDiagnostics.begin(mapOf("model" to "device"))
        VanillaLaunchDiagnostics.breadcrumb("component_preparation", "in_progress")
        VanillaLaunchDiagnostics.preparationFailed(failure)

        val outcome = awaitOutcome()
        assertEquals(failure, outcome.error)
        assertEquals("launch_failed", outcome.event)
        assertEquals("component_preparation", outcome.data["last_phase"])
        assertEquals("in_progress", outcome.data["last_status"])
        assertEquals("device", outcome.data["model"])
        assertTrue(outcome.data["elapsed_ms"] is Long)
    }

    @Test
    fun firstFrameCompletesLaunchAndReportsUnexpectedReturn() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(emptyMap())
        assertTrue(VanillaLaunchDiagnostics.isPending())
        VanillaLaunchDiagnostics.frameUpdate()
        assertFalse(VanillaLaunchDiagnostics.isPending())
        VanillaLaunchDiagnostics.returned(7)

        assertEquals(listOf("launch_requested", "first_frame"), phases)
        val outcome = awaitOutcome()
        assertEquals("launch_returned_to_launcher", outcome.event)
        assertEquals(7, outcome.data["guest_exit_status"])
    }

    @Test
    fun cleanExitsAfterRenderingAreSilentButUnknownReturnStillReports() {
        VanillaLaunchDiagnostics.reporter = testReporter
        val appFiles = createTempDir()
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.breadcrumb("launch_ready")
        val guest = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), appFiles)!!
        VanillaLaunchDiagnostics.frameUpdate()
        guest.terminated(0)
        VanillaLaunchDiagnostics.returned()
        appFiles.deleteRecursively()

        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.frameUpdate()
        VanillaLaunchDiagnostics.returned(0)
        VanillaLaunchDiagnostics.returned()

        // The serial reporter must deliver this next session's return first.
        VanillaLaunchDiagnostics.begin(mapOf("session" to "unknown"))
        VanillaLaunchDiagnostics.frameUpdate()
        VanillaLaunchDiagnostics.returned()
        val outcome = awaitOutcome()
        assertEquals("launch_returned_to_launcher", outcome.event)
        assertFalse(outcome.data.containsKey("guest_exit_status"))
        assertEquals("unknown", outcome.data["session"])
        assertEquals(1, outcomes.size)
    }

    @Test
    fun launchIdIsAvailableAndIncludedInBreadcrumbs() {
        val ids = mutableListOf<String?>()
        VanillaLaunchDiagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) = Unit
            override fun breadcrumb(phase: String, launchId: String?) { ids += launchId }
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
        }
        VanillaLaunchDiagnostics.begin(emptyMap())
        val launchId = VanillaLaunchDiagnostics.currentLaunchId()
        assertTrue(launchId != null)
        VanillaLaunchDiagnostics.frameUpdate()
        assertEquals(listOf(launchId, launchId), ids)
    }

    @Test
    fun preFrameReturnCapturesNumericExitStatusOnce() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.breadcrumb("guest_starting")
        VanillaLaunchDiagnostics.returned(12)
        VanillaLaunchDiagnostics.returned()

        val outcome = awaitOutcome()
        assertEquals("launch_returned_to_launcher", outcome.event)
        assertEquals(null, outcome.error)
        assertEquals(12, outcome.data["guest_exit_status"])
        assertTrue((outcome.data["launch_id"] as String).length <= 8)
        assertEquals("window", outcome.data["frames_source"])
        assertTrue(outcome.data["fps_samples"] is List<*>)
        assertTrue(outcome.data.containsKey("renderer_frames"))
        assertTrue(outcome.data.containsKey("window_updates"))
        assertFalse(outcome.data.containsKey("last_status"))
    }

    @Test
    fun deliberateDismissalSuppressesGuestTermination() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.dismiss()
        VanillaLaunchDiagnostics.returned(9)

        assertFalse(VanillaLaunchDiagnostics.isPending())
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun effectiveUpdatesAndLastBoundedLogAreCapturedPerLaunch() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.begin(mapOf("initial" to "yes"))
        val appFiles = createTempDir()
        val guest = VanillaLaunchDiagnostics.prepareGuest(EnvVars("TU_DEBUG=noconform,gmem"), appFiles)!!
        guest.line("first")
        repeat(70) { guest.line("line-$it " + "x".repeat(1024)) }
        guest.terminated(0)

        val outcome = awaitOutcome()
        assertEquals("launch_returned_to_launcher", outcome.event)
        assertEquals(0, outcome.data["guest_exit_status"])
        assertEquals("noconform,gmem", outcome.data["TU_DEBUG"])
        val log = outcome.data["_launch_log"] as String
        assertTrue(log.toByteArray(Charsets.UTF_8).size <= 64 * 1024)
        assertTrue(log.contains("line-69"))
        assertFalse(log.contains("first"))

        VanillaLaunchDiagnostics.begin(emptyMap())
        val second = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), appFiles)!!
        second.line("second attempt")
        outcomeLatch = CountDownLatch(1)
        second.terminated(0)
        assertEquals("second attempt\n", awaitOutcome().data["_launch_log"])
        appFiles.deleteRecursively()
    }

    @Test
    fun adrenoTurnipDebugReplacesSysmemWithoutChangingOtherFlags() {
        assertEquals("noconform,nolrz,gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("noconform,sysmem,nolrz"))
        assertEquals("gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("sysmem"))
        assertEquals("noconform,gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("noconform,gmem"))
        assertEquals("noconform,gmem", VanillaLaunchDiagnostics.turnipDebugForAdreno710720732("noconform, gmem, SYSMEM, gmem"))
    }

    @Test
    fun guestTerminationIsBoundToItsLaunchAndRedactsSecrets() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        val appFiles = createTempDir()
        VanillaLaunchDiagnostics.begin(emptyMap())
        val stale = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), appFiles)!!
        VanillaLaunchDiagnostics.begin(emptyMap())
        val current = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), appFiles)!!
        stale.terminated(9)
        current.started(42)
        VanillaLaunchDiagnostics.frameUpdate()
        current.line("token=abc123 /data/user/0/app/private Vulkan error")
        current.terminated(139)

        val outcome = awaitOutcome()
        assertEquals("launch_returned_to_launcher", outcome.event)
        assertEquals(139, outcome.data["guest_exit_status"])
        assertEquals(11, outcome.data["guest_signal"])
        assertEquals(42, outcome.data["guest_pid"])
        assertTrue((outcome.data["_launch_log"] as String).contains("token=<redacted> <app-private>"))
        assertEquals("password=<redacted>", VanillaLaunchDiagnostics.redact("password=hunter2"))
        appFiles.deleteRecursively()
    }

    @Test
    fun execFailureIsReportedAsLaunchFailureWithStatus() {
        VanillaLaunchDiagnostics.reporter = testReporter
        outcomeLatch = CountDownLatch(1)
        val appFiles = createTempDir()
        VanillaLaunchDiagnostics.begin(emptyMap())
        val driver = appFiles.resolve("contents/adrenotools/turnip").apply { mkdirs() }
        driver.resolve("driver.so").writeText("abc")
        val env = EnvVars().apply {
            put("ADRENOTOOLS_DRIVER_PATH", driver.absolutePath)
            put("ADRENOTOOLS_DRIVER_NAME", "driver.so")
            put("VK_ICD_FILENAMES", "/data/user/0/app/wrapper_icd.json")
            put("MESA_VK_WSI_DEBUG", "sw")
            put("WRAPPER_NO_PATCH_OPCONSTCOMP", "1")
            put("UNRELATED_PASSWORD", "do-not-collect")
        }
        val guest = VanillaLaunchDiagnostics.prepareGuest(env, appFiles)!!
        guest.started(73)
        guest.terminated(-1)

        val outcome = awaitOutcome()
        assertEquals("launch_failed", outcome.event)
        assertEquals(-1, outcome.data["guest_exit_status"])
        assertEquals(73, outcome.data["guest_pid"])
        assertEquals("sw", outcome.data["MESA_VK_WSI_DEBUG"])
        assertEquals("1", outcome.data["WRAPPER_NO_PATCH_OPCONSTCOMP"])
        assertEquals("wrapper_icd.json", outcome.data["VK_ICD_FILENAMES"])
        assertFalse(outcome.data.containsKey("UNRELATED_PASSWORD"))
        assertEquals("not_observed", outcome.data["adrenotools_driver_load"])
        assertEquals(mapOf("driver.so" to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"), outcome.data["adrenotools_driver_sha256"])
        appFiles.deleteRecursively()
    }

    @Test
    fun graphicsSignaturesAndWatchdogUseInjectedClockWithoutSleeping() {
        assertEquals("kbase_queue_group_progress_timeout", VanillaLaunchDiagnostics.graphicsSignature("KBASE queue group progress timeout"))
        assertEquals(null, VanillaLaunchDiagnostics.graphicsSignature("queue group progress timeout"))
        assertEquals("vk_error_device_lost", VanillaLaunchDiagnostics.graphicsSignature("vkQueueSubmit returned VK_ERROR_DEVICE_LOST"))
        assertEquals("gpu_hang", VanillaLaunchDiagnostics.graphicsSignature("GPU hang detected"))
        assertEquals("gpu_fault", VanillaLaunchDiagnostics.graphicsSignature("GPU fault detected"))
        assertEquals("gpu_reset", VanillaLaunchDiagnostics.graphicsSignature("GPU reset detected"))
        assertEquals(null, VanillaLaunchDiagnostics.graphicsSignature("MESA warning: timeout"))

        val graphics = mutableListOf<String>()
        val graphicsLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) = Unit
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
            override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) {
                assertTrue((data["launch_id"] as String).length <= 8)
                assertTrue(data.containsKey("renderer_delta"))
                assertEquals(15_000L, data["hud_frozen_ms"])
                assertEquals(0L, data["hud_last_sample_age_ms"])
                assertEquals(2L, data["hud_advance"])
                assertEquals("window", data["frames_source"])
                assertEquals(1L, data["window_updates"])
                assertEquals(0L, data["renderer_frames"])
                graphics += event
                graphicsLatch.countDown()
            }
        }
        var clock = 10_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.frameUpdate()
        VanillaLaunchDiagnostics.noteValidHudSample(true)
        clock += 15_000L
        VanillaLaunchDiagnostics.noteValidHudSample(false)
        VanillaLaunchDiagnostics.watchdogTick()
        VanillaLaunchDiagnostics.watchdogTick()
        assertTrue(graphicsLatch.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("graphics_stall"), graphics)
    }

    @Test
    fun rendererCallbacksAloneMeasureFpsAndCompleteLaunch() = checkRendererFrames(false)

    @Test
    fun rendererFpsIgnoresConcurrentWindowCallbacks() = checkRendererFrames(true)

    private fun checkRendererFrames(withWindowUpdates: Boolean) {
        val graphics = mutableListOf<Map<String, Any>>()
        val delivered = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) = Unit
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
            override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) {
                synchronized(graphics) { graphics += data }
                delivered.countDown()
            }
        }
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        val guest = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), createTempDir())!!
        VanillaLaunchDiagnostics.rendererFrameUpdate() // No game window yet.
        VanillaLaunchDiagnostics.gameWindowMapped(17)
        VanillaLaunchDiagnostics.setForeground(false)
        VanillaLaunchDiagnostics.rendererFrameUpdate()
        VanillaLaunchDiagnostics.setForeground(true)
        VanillaLaunchDiagnostics.setSuspended(true)
        VanillaLaunchDiagnostics.rendererFrameUpdate()
        VanillaLaunchDiagnostics.setSuspended(false)
        if (withWindowUpdates) VanillaLaunchDiagnostics.frameUpdate()
        val intervals = if (withWindowUpdates) 1 else 29
        repeat(intervals) {
            val intervalStart = clock
            repeat(120) { i ->
                clock = intervalStart + (i + 1) * 2_000L / 120
                VanillaLaunchDiagnostics.rendererFrameUpdate()
                if (withWindowUpdates) VanillaLaunchDiagnostics.frameUpdate()
            }
            VanillaLaunchDiagnostics.watchdogTick()
        }
        assertFalse(VanillaLaunchDiagnostics.isPending())
        guest.line("VK_ERROR_DEVICE_LOST")
        assertTrue(delivered.await(5, TimeUnit.SECONDS))
        val data = synchronized(graphics) { graphics.single() }
        assertEquals("renderer", data["frames_source"])
        assertEquals("renderer", data["perf_frames_source"])
        assertEquals(intervals * 120L, data["renderer_frames"])
        assertEquals(if (withWindowUpdates) 121L else 0L, data["window_updates"])
        assertEquals(60.0, data["fps_recent"])
        assertEquals(List(minOf(intervals, 10)) { 60.0 }, data["fps_samples"])
        assertEquals(List(minOf(intervals, 10)) { 120L }, data["renderer_delta_samples"])
        assertEquals(List(minOf(intervals, 10)) { if (withWindowUpdates) 121L else 0L }, data["window_delta_samples"])
        assertEquals("graphics_driver_error", data["graphics.event"])
    }

    @Test
    fun liveHudAtFirstFrameDeadlineCompletesLaunchWithoutFabricatingFrame() {
        val graphics = mutableListOf<Map<String, Any>>()
        val delivered = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) { phases += phase }
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
            override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) {
                synchronized(graphics) { graphics += data }
                if (event == "graphics_driver_error") delivered.countDown()
            }
        }
        var clock = 100L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        val guest = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), createTempDir())!!
        VanillaLaunchDiagnostics.gameWindowMapped(21)
        clock = 55_100L
        VanillaLaunchDiagnostics.noteValidHudSample(true)
        clock += 5_000L
        VanillaLaunchDiagnostics.watchdogTick()
        assertFalse(VanillaLaunchDiagnostics.isPending())
        assertEquals(listOf("launch_requested", "first_frame/hud_alive"), phases)
        clock = 75_100L
        VanillaLaunchDiagnostics.noteValidHudSample(true)
        VanillaLaunchDiagnostics.watchdogTick()
        guest.line("VK_ERROR_DEVICE_LOST")
        assertTrue(delivered.await(5, TimeUnit.SECONDS))
        val data = synchronized(graphics) { graphics.single() }
        assertEquals("graphics_driver_error", data["graphics.event"])
        assertEquals("window", data["frames_source"])
        assertEquals(0L, data["window_updates"])
        assertEquals(0.0, data["fps_recent"])
        assertEquals(-1L, data["last_frame_age_ms"])
    }

    @Test
    fun severeDegradationDoesNotCountTimeBeforeFirstFrameBetweenSamples() {
        var reportedSessionDuration: Any? = null
        val severeLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) = Unit
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
            override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) {
                if (event == "graphics_severe_degradation") {
                    reportedSessionDuration = data["session_duration_ms"]
                    severeLatch.countDown()
                }
            }
        }
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        clock += 2_000L
        VanillaLaunchDiagnostics.watchdogTick()
        clock += 1_000L
        VanillaLaunchDiagnostics.frameUpdate()
        clock += 1_000L
        VanillaLaunchDiagnostics.watchdogTick()
        repeat(10) {
            if (it % 2 == 0) VanillaLaunchDiagnostics.frameUpdate()
            clock += 2_000L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        assertTrue(severeLatch.await(5, TimeUnit.SECONDS))
        // The samples at session ages 22 s and 24 s are 19 s and 21 s after the first frame.
        assertEquals(24_000L, reportedSessionDuration)
    }

    @Test
    fun firstFrameTimeoutRequiresSixtySecondsAndBackgroundAndExitPauseWatchdog() {
        val graphics = mutableListOf<String>()
        val graphicsLatch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) = Unit
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
            override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) { synchronized(graphics) { graphics += event }; graphicsLatch.countDown() }
        }
        var clock = 100L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(17)
        clock = 58_100L
        VanillaLaunchDiagnostics.watchdogTick()
        VanillaLaunchDiagnostics.setForeground(false)
        clock = 120_100L
        VanillaLaunchDiagnostics.watchdogTick()
        assertTrue(graphics.isEmpty())
        VanillaLaunchDiagnostics.setForeground(true)
        clock = 178_100L
        VanillaLaunchDiagnostics.watchdogTick()
        assertTrue(graphics.isEmpty())
        clock = 180_100L
        VanillaLaunchDiagnostics.watchdogTick()
        assertTrue(graphicsLatch.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("graphics_first_frame_timeout"), graphics)
        VanillaLaunchDiagnostics.markExitRequested()
        clock = 300_100L
        VanillaLaunchDiagnostics.watchdogTick()
        assertEquals(listOf("graphics_first_frame_timeout"), graphics)
    }

    @Test
    fun driverSignatureAfterFirstFrameIsReportedOnceAndExitFlushesDegradation() {
        val graphics = mutableListOf<Pair<String, String>>()
        val graphicsLatch = CountDownLatch(2)
        VanillaLaunchDiagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) = Unit
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
            override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) {
                synchronized(graphics) { graphics += event to signature }
                graphicsLatch.countDown()
            }
        }
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        val guest = VanillaLaunchDiagnostics.prepareGuest(EnvVars(), createTempDir())!!
        VanillaLaunchDiagnostics.frameUpdate()
        assertFalse(VanillaLaunchDiagnostics.isPending())
        clock += 1_000L
        guest.line("VK_ERROR_DEVICE_LOST")
        guest.line("vkQueueSubmit: VK_ERROR_DEVICE_LOST")
        guest.line("MESA: unsupported native buffer format 0x21")
        assertTrue(VanillaLaunchDiagnostics.graphicsSignature("GPU hang detected") == "gpu_hang")
        clock += 1_000L
        VanillaLaunchDiagnostics.watchdogTick()
        VanillaLaunchDiagnostics.markExitRequested()
        assertTrue(graphicsLatch.await(5, TimeUnit.SECONDS))
        assertEquals(
            listOf("graphics_driver_error" to "vk_error_device_lost", "graphics_degraded_exit" to "graphics_degraded_exit"),
            graphics,
        )
    }

    @Test
    fun exitAfterSuspensionReportsOnlyUnreportedDegradation() {
        val diagnostics = VanillaLaunchDiagnostics
        val graphics = mutableListOf<String>()
        val drained = CountDownLatch(1)
        diagnostics.reporter = object : VanillaLaunchDiagnostics.Reporter {
            override fun breadcrumb(phase: String) = Unit
            override fun captureFailure(error: Throwable?, event: String, data: Map<String, Any>) = Unit
            override fun captureGraphics(event: String, signature: String, data: Map<String, Any>) {
                graphics += event
                if (event == "graphics_driver_error") drained.countDown()
            }
        }
        var clock = 1_000L
        diagnostics.clockMillis = { clock }

        for (samples in listOf(1, 10)) {
            diagnostics.begin(emptyMap())
            repeat(samples) {
                diagnostics.frameUpdate()
                clock += 2_000L
                diagnostics.watchdogTick()
            }
            diagnostics.setSuspended(true)
            diagnostics.setForeground(false)
            clock += 60_000L
            diagnostics.watchdogTick()
            diagnostics.setSuspended(false)
            diagnostics.setForeground(true)
            clock += 2_000L
            diagnostics.watchdogTick() // No new frame or evidence of recovery.
            diagnostics.setSuspended(true)
            diagnostics.markExitRequested()
            diagnostics.markExitRequested()
        }

        // A subsequent report drains the same executor, including unexpected duplicate exits.
        val dir = createTempDir()
        try {
            diagnostics.begin(emptyMap())
            diagnostics.prepareGuest(EnvVars(), dir)!!.line("VK_ERROR_DEVICE_LOST")
            assertTrue(drained.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("graphics_degraded_exit", "graphics_severe_degradation", "graphics_driver_error"), graphics)
        } finally {
            diagnostics.dismiss()
            dir.deleteRecursively()
        }
    }

    @Test
    fun perfSummaryUsesWeightedSamplesPercentilesAndSingleClose() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(mapOf("model" to "device", "container_driver" to "turnip", "renderer" to "Mali", "unapproved" to "omit"))
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.frameUpdate()
        val intervals = List(24) { 120 } + List(5) { 60 } + listOf(0)
        intervals.forEach { frames ->
            repeat(frames) { VanillaLaunchDiagnostics.frameUpdate() }
            clock += 2_000L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.markExitRequested()
        VanillaLaunchDiagnostics.dismiss()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val data = synchronized(reports) { reports.single() }
        assertEquals("window", data["frames_source"])
        assertEquals(530L, data["fps_avg_x10"])
        assertEquals(300L, data["fps_p10_x10"])
        assertEquals(1, data["intervals_below_30_fps"])
        assertEquals(600L, data["fps_p50_x10"])
        assertEquals(600L, data["fps_p90_x10"])
        assertEquals(30, data["sample_count"])
        assertEquals("device", data["model"])
        assertEquals("turnip", data["container_driver"])
        assertEquals("Mali", data["gpu_renderer"])
        assertFalse(data.containsKey("unapproved"))
        assertEquals(BuildConfig.VERSION_CODE, data["build"])
        assertEquals("${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}", data["release"])
    }

    @Test
    fun perfCountsStartupAndPreservesHalfFps() {
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }

        fun report(firstIntervalFrames: Int): Map<String, Any> {
            val reports = mutableListOf<Map<String, Any>>()
            val latch = CountDownLatch(1)
            VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
            VanillaLaunchDiagnostics.begin(emptyMap())
            VanillaLaunchDiagnostics.gameWindowMapped(1)
            VanillaLaunchDiagnostics.frameUpdate()
            (listOf(firstIntervalFrames, 1, 1) + List(27) { 120 }).forEach { frames ->
                repeat(frames) { VanillaLaunchDiagnostics.frameUpdate() }
                clock += 2_000L
                VanillaLaunchDiagnostics.watchdogTick()
            }
            VanillaLaunchDiagnostics.dismiss()
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            return synchronized(reports) { reports.single() }
        }

        val withZero = report(0)
        assertEquals(5L, withZero["fps_p10_x10"])
        assertEquals(3, withZero["intervals_below_30_fps"])

        val atThreshold = report(60)
        assertEquals(2, atThreshold["intervals_below_30_fps"])
    }

    @Test
    fun perfPausesDiscardStraddlingIntervalAndResumeAfterRemap() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.frameUpdate()
        clock += 1_000L
        VanillaLaunchDiagnostics.setForeground(false)
        clock += 10_000L
        VanillaLaunchDiagnostics.setForeground(true)
        VanillaLaunchDiagnostics.gameWindowUnmapped(1)
        clock += 5_000L
        VanillaLaunchDiagnostics.gameWindowMapped(2)
        repeat(30) {
            repeat(120) { VanillaLaunchDiagnostics.frameUpdate() }
            clock += 2_000L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.returned(0)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val data = synchronized(reports) { reports.single() }
        assertEquals(60_000L, data["active_duration_ms"])
        assertEquals(30, data["sample_count"])
    }

    @Test
    fun rendererOnlySessionReportsNineMinutesAtSixtyFps() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.rendererFrameUpdate()
        repeat(270) { interval ->
            repeat(120) { VanillaLaunchDiagnostics.rendererFrameUpdate() }
            if (interval < 115) VanillaLaunchDiagnostics.touchSample("none", null, null, 1, null)
            clock += 2_000L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.dismiss()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val data = synchronized(reports) { reports.single() }
        assertEquals("renderer", data["frames_source"])
        assertEquals(540_000L, data["active_duration_ms"])
        assertEquals(270, data["sample_count"])
        assertEquals(600L, data["fps_avg_x10"])
        assertEquals(115L, data["calibrate_count"])
    }

    @Test
    fun perfTracksSourceTransitionAndIntermittentHudValidity() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.frameUpdate()
        clock += 2_000L
        VanillaLaunchDiagnostics.noteValidHudSample(true)
        VanillaLaunchDiagnostics.watchdogTick()
        VanillaLaunchDiagnostics.rendererFrameUpdate()
        repeat(29) {
            clock += 2_000L
            if (it % 2 == 0) VanillaLaunchDiagnostics.noteValidHudSample(true)
            repeat(120) {
                VanillaLaunchDiagnostics.frameUpdate()
                VanillaLaunchDiagnostics.rendererFrameUpdate()
            }
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.dismiss()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val data = synchronized(reports) { reports.single() }
        assertEquals("renderer", data["frames_source"])
        assertEquals(true, data["hud_acquired"])
        assertEquals(3_750L, data["hud_active_ms"])
        assertEquals(56_250L, data["hud_missing_ms"])
        assertEquals(580L, data["fps_avg_x10"])
    }

    @Test
    fun perfPayloadIsCompactAndIntegralBeforeSentry() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(mapOf(
            "screen_size" to "1412x652",
            "container_resolution" to "1412x652",
            "fps_limit_enabled" to 0,
            "hd_mode" to "standard",
            "hd_helper" to "ok",
        ))
        VanillaLaunchDiagnostics.displayRefreshChanged(120)
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.rendererFrameUpdate()
        VanillaLaunchDiagnostics.touchSample("decode_signature", 5, 1, 1, null)
        VanillaLaunchDiagnostics.touchSample("pixel_copy_failed", 6, null, null, null)
        repeat(30) {
            repeat(121) { VanillaLaunchDiagnostics.rendererFrameUpdate() }
            repeat(300) { VanillaLaunchDiagnostics.frameUpdate() }
            clock += 2_001L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.dismiss()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val data = synchronized(reports) { reports.single() }
        assertEquals(setOf(
            "window_updates_avg_x10", "display_refresh_hz", "fps_limit_enabled", "hd_mode", "hd_helper",
            "container_resolution", "launch_id", "release", "build", "frames_source", "sample_count", "active_duration_ms",
            "fps_avg_x10", "fps_p10_x10", "fps_p50_x10", "fps_p90_x10", "intervals_below_30_fps", "fps_samples_x10",
            "hud_acquired", "hud_active_ms", "hud_missing_ms", "hud_last_sample_age_ms", "hud_advance", "hud_frozen_ms", "hud_frees",
            "pixelCopy_avg_us", "pixelCopy_max_ms", "pixelCopy_count", "decode_avg_us", "decode_max_ms", "decode_count",
            "calibrate_avg_us", "calibrate_max_ms", "calibrate_count", "touch_failure_dist",
        ), data.keys)
        assertEquals("renderer", data["frames_source"])
        assertEquals(0, data["fps_limit_enabled"])
        assertEquals("standard", data["hd_mode"])
        assertEquals("ok", data["hd_helper"])
        assertEquals(120, data["display_refresh_hz"])
        assertEquals(1499L, data["window_updates_avg_x10"])
        assertEquals(List(10) { 605L }, data["fps_samples_x10"])
        assertEquals(5_500L, data["pixelCopy_avg_us"])
        assertEquals(mapOf("pixel_copy_failed" to 1), data["touch_failure_dist"])
        val metadata = setOf("container_resolution", "launch_id", "release", "frames_source", "hd_mode", "hd_helper", "hud_acquired", "fps_samples_x10", "touch_failure_dist")
        assertTrue((data - metadata).values.all { it is Long || it is Int })
    }

    @Test
    fun perfTouchTimingsCountOnlyExecutedPhasesIncludingZeroDurationCalibration() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.touchSample("copy_error", 0, 8, 0, 10)
        VanillaLaunchDiagnostics.touchSample("none", null, 12, null, 20)
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.frameUpdate()
        repeat(30) {
            clock += 2_000L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.dismiss()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val data = synchronized(reports) { reports.single() }
        assertEquals(0L, data["pixelCopy_avg_us"])
        assertEquals(0L, data["pixelCopy_max_ms"])
        assertEquals(1L, data["pixelCopy_count"])
        assertEquals(0L, data["calibrate_avg_us"])
        assertEquals(1L, data["calibrate_count"])
        assertEquals(mapOf("copy_error" to 1), data["touch_failure_dist"])
    }

    @Test
    fun perfDurationAndSampleCountGatesAreIndependent() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 1_000L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        VanillaLaunchDiagnostics.rendererFrameUpdate()
        repeat(30) {
            clock += 1_000L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.dismiss()
        assertFalse(latch.await(100, TimeUnit.MILLISECONDS))

        clock += 1_000L
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(2)
        VanillaLaunchDiagnostics.frameUpdate()
        repeat(29) { index ->
            clock += if (index == 28) 2_000L else 2_100L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.markExitRequested()
        assertFalse(latch.await(100, TimeUnit.MILLISECONDS))
        assertTrue(synchronized(reports) { reports.isEmpty() })
    }

    @Test
    fun perfStartsAtActualFrameAfterHudSyntheticFirstFrame() {
        val reports = mutableListOf<Map<String, Any>>()
        val latch = CountDownLatch(1)
        VanillaLaunchDiagnostics.reporter = perfReporter(latch, reports)
        var clock = 100L
        VanillaLaunchDiagnostics.clockMillis = { clock }
        VanillaLaunchDiagnostics.begin(emptyMap())
        VanillaLaunchDiagnostics.gameWindowMapped(1)
        clock = 55_100L
        VanillaLaunchDiagnostics.noteValidHudSample(true)
        clock = 60_100L
        VanillaLaunchDiagnostics.watchdogTick()
        assertFalse(VanillaLaunchDiagnostics.isPending())
        VanillaLaunchDiagnostics.frameUpdate()
        repeat(30) {
            clock += 2_000L
            VanillaLaunchDiagnostics.watchdogTick()
        }
        VanillaLaunchDiagnostics.dismiss()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val data = synchronized(reports) { reports.single() }
        assertEquals(60_000L, data["active_duration_ms"])
        assertEquals(30, data["sample_count"])
    }
}
