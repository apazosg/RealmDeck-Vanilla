package app.gamenative.ui.screen.wow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import android.view.KeyEvent
import org.junit.Test

class ClassicForeverLoginFlowTest {
    @Test
    fun attemptRejectsOverlapButAllowsAnotherExplicitClickAfterCompletion() {
        ClassicForeverLoginFlow.reset()
        val server = Any()
        val window = Any()
        assertTrue(ClassicForeverLoginFlow.begin(42L, server, window))
        assertFalse(ClassicForeverLoginFlow.begin(42L, server, window))
        ClassicForeverLoginFlow.finish(42L)
        assertTrue(ClassicForeverLoginFlow.begin(42L, server, window))
        ClassicForeverLoginFlow.finish(42L)
        assertTrue(ClassicForeverLoginFlow.begin(43L, server, window))
        ClassicForeverLoginFlow.finish(43L)
        ClassicForeverLoginFlow.reset()
    }

    @Test
    fun credentialSequenceSendsEnterWithoutRequestingScan() {
        ClassicForeverPatchDebug.reset()
        val id = ClassicForeverPatchDebug.begin(nowNanos = 1L)
        val server = Any()
        val window = Any()
        val order = mutableListOf<String>()
        val result = runClassicForeverLoginSequence(
            id, server, window, listOf(11 to 0), listOf(21 to 0),
            targetIsSafe = { ClassicForeverPatchDebug.snapshots.value.phase == ClassicForeverPatchDebug.Phase.WAITING_FOR_LOGIN },
            sendKey = { code, _, guard ->
                assertTrue(guard())
                order += when (code) {
                    KeyEvent.KEYCODE_TAB -> "Tab"
                    11 -> "account"
                    else -> "password"
                }
                true
            },
            sendEnter = {
                assertTrue(it())
                ClassicForeverPatchDebug.recordLoginEnter(id, "accepted", nowNanos = 3L)
                order += "Enter"
                true
            },
        )

        assertEquals(ClassicForeverSequenceResult.SENT, result)
        assertEquals(ClassicForeverPatchDebug.Phase.WAITING_FOR_LOGIN, ClassicForeverPatchDebug.snapshots.value.phase)
        assertEquals(listOf("account", "Tab", "password", "Enter"), order)
        ClassicForeverPatchDebug.reset()
    }

    @Test
    fun partialInputOrFocusLossDoesNotSubmit() {
        val server = Any()
        val window = Any()
        var keyCalls = 0
        var enterCalls = 0
        ClassicForeverLoginFlow.reset()
        val partial = runClassicForeverLoginSequence(
            51L, server, window, listOf(1 to 0, 2 to 0), listOf(3 to 0),
            targetIsSafe = { true },
            sendKey = { _, _, guard -> guard() && ++keyCalls < 2 },
            sendEnter = { enterCalls++; true },
        )
        assertEquals(ClassicForeverSequenceResult.ABORTED_BEFORE_ENTER, partial)
        assertEquals(0, enterCalls)

        ClassicForeverLoginFlow.reset()
        var focused = true
        val focusLost = runClassicForeverLoginSequence(
            52L, server, window, listOf(1 to 0), listOf(2 to 0),
            targetIsSafe = { focused },
            sendKey = { _, _, guard -> guard().also { focused = false } },
            sendEnter = { enterCalls++; true },
        )
        assertEquals(ClassicForeverSequenceResult.ABORTED_BEFORE_ENTER, focusLost)
        assertEquals(0, enterCalls)

        val enterRejected = runClassicForeverLoginSequence(
            54L, server, window, listOf(1 to 0), listOf(2 to 0),
            targetIsSafe = { true }, sendKey = { _, _, guard -> guard() },
            sendEnter = { false },
        )
        assertEquals(ClassicForeverSequenceResult.ENTER_REJECTED, enterRejected)
        ClassicForeverLoginFlow.reset()
    }

    @Test
    fun rejectedNestedInvocationCannotConsumeOwnersAttempt() {
        val server = Any()
        val window = Any()
        var nested: ClassicForeverSequenceResult? = null
        var attemptedNested = false
        val result = runClassicForeverLoginSequence(
            61L, server, window, listOf(1 to 0), listOf(2 to 0),
            targetIsSafe = { true },
            sendKey = { _, _, guard ->
                if (!attemptedNested) {
                    attemptedNested = true
                    nested = runClassicForeverLoginSequence(
                        61L, server, window, emptyList(), emptyList(), { true }, { _, _, _ -> true }, { true },
                    )
                }
                guard()
            },
            sendEnter = { it(); true },
        )
        assertEquals(ClassicForeverSequenceResult.BEGIN_REJECTED, nested)
        assertEquals(ClassicForeverSequenceResult.SENT, result)
    }

    @Test
    fun dispatchRechecksBetweenDownAndUpAndStillReleasesKey() {
        var focused = true
        val events = mutableListOf<String>()
        val accepted = guardedKeyDispatch(
            guard = { focused },
            down = { events += "DOWN"; focused = false; true },
            up = { events += "UP"; true },
        )
        assertFalse(accepted)
        assertEquals(listOf("DOWN", "UP"), events)

        events.clear()
        val rejectedBeforeDown = guardedKeyDispatch({ false }, { events += "DOWN"; true }, { events += "UP"; true })
        assertFalse(rejectedBeforeDown)
        assertTrue(events.isEmpty())
    }
}
