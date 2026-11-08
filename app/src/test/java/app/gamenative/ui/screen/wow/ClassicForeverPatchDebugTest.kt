package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicForeverPatchDebugTest {
    @Test
    fun memoryScanReadinessAndLoginInputAreExplicitlyTimed() {
        val id = ClassicForeverPatchDebug.begin(nowNanos = 1_000_000_000L)
        assertEquals(ClassicForeverPatchDebug.Phase.WAITING_FOR_LOGIN, ClassicForeverPatchDebug.snapshots.value.phase)
        assertEquals(false, ClassicForeverPatchDebug.snapshots.value.scanReady)
        ClassicForeverPatchDebug.setScanReady(id)
        assertEquals(true, ClassicForeverPatchDebug.snapshots.value.scanReady)
        ClassicForeverPatchDebug.recordScanRequested(id, 2_000_000_000L)
        assertEquals(ClassicForeverPatchDebug.Phase.SEARCHING, ClassicForeverPatchDebug.snapshots.value.phase)
        ClassicForeverPatchDebug.setScanReady(id)
        assertEquals(ClassicForeverPatchDebug.Phase.SEARCHING, ClassicForeverPatchDebug.snapshots.value.phase)
        ClassicForeverPatchDebug.recordLoginEnter(id, "accepted", 2_500_000_000L)
        val entries = ClassicForeverPatchDebug.snapshots.value.entries
        assertTrue(entries.any { it.elapsedMillis == 1_000L && it.message == "Memory scan requested by explicit login action" })
        assertTrue(entries.any { it.elapsedMillis == 1_500L && it.message == "Login Enter dispatch ended: accepted" })
        repeat(20) { ClassicForeverPatchDebug.add(id, "rollover-$it", 3_000_000_000L + it) }
        val rolled = ClassicForeverPatchDebug.snapshots.value
        assertEquals(1_000L, rolled.scanRequestMark?.elapsedMillis)
        assertEquals("accepted", rolled.loginEnterMark?.outcome)
        val next = ClassicForeverPatchDebug.begin(nowNanos = 4_000_000_000L)
        assertEquals(null, ClassicForeverPatchDebug.snapshots.value.scanRequestMark)
        assertEquals(null, ClassicForeverPatchDebug.snapshots.value.loginEnterMark)
        ClassicForeverPatchDebug.end(next)
    }

    @Test
    fun entriesAreBoundedAndUseSessionRelativeMonotonicTime() {
        val id = ClassicForeverPatchDebug.begin(nowNanos = 5_000_000_000L)
        ClassicForeverPatchDebug.add(id, "first", nowNanos = 6_250_000_000L)
        assertEquals(1_250L, ClassicForeverPatchDebug.snapshots.value.entries.last().elapsedMillis)
        repeat(20) { ClassicForeverPatchDebug.add(id, "event-$it", nowNanos = 7_000_000_000L + it * 1_000_000L) }

        val snapshot = ClassicForeverPatchDebug.snapshots.value
        assertEquals(16, snapshot.entries.size)
        assertTrue(snapshot.entries.last().elapsedMillis >= snapshot.entries.first().elapsedMillis)
        ClassicForeverPatchDebug.reset()
    }

    @Test
    fun ignoresStaleSessionUpdatesAndClearsOnlyMatchingSession() {
        val oldId = ClassicForeverPatchDebug.begin(nowNanos = 10L)
        val newId = ClassicForeverPatchDebug.begin(nowNanos = 20L)
        assertEquals(ClassicForeverPatchDebug.Phase.WAITING_FOR_LOGIN, ClassicForeverPatchDebug.snapshots.value.phase)
        assertTrue(ClassicForeverPatchDebug.snapshots.value.entries.single().message.contains("Waiting for explicit login action"))
        ClassicForeverPatchDebug.add(oldId, "stale", nowNanos = 30L)
        ClassicForeverPatchDebug.setLatestLoginError(oldId, 309)
        assertEquals(newId, ClassicForeverPatchDebug.snapshots.value.sessionId)
        assertEquals(1, ClassicForeverPatchDebug.snapshots.value.entries.size)
        assertNull(ClassicForeverPatchDebug.snapshots.value.latestLoginError)

        ClassicForeverPatchDebug.setLatestLoginError(newId, 309)
        ClassicForeverPatchDebug.end(oldId)
        assertEquals(309, ClassicForeverPatchDebug.snapshots.value.latestLoginError)
        ClassicForeverPatchDebug.end(newId)
        assertNull(ClassicForeverPatchDebug.snapshots.value.sessionId)
        assertEquals(ClassicForeverPatchDebug.Phase.NOT_PATCHED, ClassicForeverPatchDebug.snapshots.value.phase)
    }

    @Test
    fun phaseSurvivesEntryEvictionAndRejectsStaleUpdates() {
        ClassicForeverPatchDebug.reset()
        val id = ClassicForeverPatchDebug.begin(nowNanos = 10L)
        ClassicForeverPatchDebug.setPhase(id, ClassicForeverPatchDebug.Phase.PATCHED)
        repeat(20) { ClassicForeverPatchDebug.add(id, "event-$it", nowNanos = 20L + it) }
        assertEquals(ClassicForeverPatchDebug.Phase.PATCHED, ClassicForeverPatchDebug.snapshots.value.phase)
        assertEquals(16, ClassicForeverPatchDebug.snapshots.value.entries.size)

        val nextId = ClassicForeverPatchDebug.begin(nowNanos = 100L)
        ClassicForeverPatchDebug.setPhase(id, ClassicForeverPatchDebug.Phase.ERROR)
        assertEquals(ClassicForeverPatchDebug.Phase.WAITING_FOR_LOGIN, ClassicForeverPatchDebug.snapshots.value.phase)
        ClassicForeverPatchDebug.setPhase(nextId, ClassicForeverPatchDebug.Phase.ERROR)
        assertEquals(ClassicForeverPatchDebug.Phase.ERROR, ClassicForeverPatchDebug.snapshots.value.phase)

        ClassicForeverPatchDebug.reset()
        assertNull(ClassicForeverPatchDebug.snapshots.value.sessionId)
        assertEquals(ClassicForeverPatchDebug.Phase.NOT_PATCHED, ClassicForeverPatchDebug.snapshots.value.phase)
    }

    @Test
    fun attemptSummarySurvivesHistoryEvictionAndReferenceAndNativeDurationsAreExplicit() {
        val id = ClassicForeverPatchDebug.begin(nowNanos = 10L)
        ClassicForeverPatchDebug.recordConnectionEvent(id, ClassicForeverLoginSignal.Event(
            attempt = 1,
            kind = ClassicForeverLoginSignal.Kind.PRIVATE_GLUE,
            eventWallMillis = 90,
            readWallMillis = 95,
            readMonotonicNanos = 500_000_010L,
        ))
        ClassicForeverPatchDebug.recordConnectionEvent(id, ClassicForeverLoginSignal.Event(
            attempt = 1,
            kind = ClassicForeverLoginSignal.Kind.FATAL_LOGIN_ERROR,
            code = 309,
            eventWallMillis = 100,
            readWallMillis = 120,
            readMonotonicNanos = 1_000_000_010L,
        ))
        ClassicForeverPatchDebug.setLatestLoginError(id, 309)
        ClassicForeverPatchDebug.setPhase(id, ClassicForeverPatchDebug.Phase.STORE_FOUND)
        assertEquals("Memory store validated", ClassicForeverPatchDebug.snapshots.value.latestMilestone)
        assertEquals(309, ClassicForeverPatchDebug.snapshots.value.latestLoginError)
        ClassicForeverPatchDebug.setPhase(id, ClassicForeverPatchDebug.Phase.PATCHED)
        assertEquals("Patch verified", ClassicForeverPatchDebug.snapshots.value.latestMilestone)
        val started = ClassicForeverPatchDebug.operationBegin(id, ClassicForeverPatchDebug.Operation.FIND, 2_000_000_000L)
        ClassicForeverPatchDebug.operationEnd(id, ClassicForeverPatchDebug.Operation.FIND, started, 2_025_000_000L)
        assertTrue(ClassicForeverPatchDebug.snapshots.value.entries.any { it.message.contains("duration 25 ms") })
        ClassicForeverPatchDebug.markLoginReference(id, "manual estimate", "manual", "±2 s")
        repeat(20) { ClassicForeverPatchDebug.add(id, "bounded-$it", 3_000_000_000L + it) }
        val snapshot = ClassicForeverPatchDebug.snapshots.value
        assertEquals("Patch verified", snapshot.latestMilestone)
        assertEquals(309, snapshot.latestLoginError)
        assertEquals("manual estimate", snapshot.loginMarker?.label)
        assertTrue(snapshot.entries.size <= 16)
        ClassicForeverPatchDebug.reset()
    }

    @Test
    fun authenticationSummaryIncludesSanitizedNumericResult() {
        val id = ClassicForeverPatchDebug.begin(nowNanos = 10L)
        ClassicForeverPatchDebug.recordConnectionEvent(id, ClassicForeverLoginSignal.Event(
            attempt = 1,
            kind = ClassicForeverLoginSignal.Kind.PRIVATE_GLUE,
            eventWallMillis = 90,
            readWallMillis = 95,
            readMonotonicNanos = 500_000_010L,
        ))
        ClassicForeverPatchDebug.recordConnectionEvent(id, ClassicForeverLoginSignal.Event(
            attempt = 1,
            kind = ClassicForeverLoginSignal.Kind.AUTHENTICATION,
            code = 0,
            eventWallMillis = 100,
            readWallMillis = 110,
            readMonotonicNanos = 600_000_010L,
        ))

        val snapshot = ClassicForeverPatchDebug.snapshots.value
        assertEquals("Authentication result 0", snapshot.latestMilestone)
        assertTrue(snapshot.entries.last().message.contains("Authentication result 0"))
        assertNull(snapshot.latestLoginError)
        ClassicForeverPatchDebug.reset()
    }
}
