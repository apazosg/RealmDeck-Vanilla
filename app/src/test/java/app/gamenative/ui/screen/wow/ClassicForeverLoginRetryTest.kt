package app.gamenative.ui.screen.wow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicForeverLoginRetryTest {
    @Test fun submitRequiresCompletedAccountThenPasswordInSameSessionWindow() {
        ClassicForeverLoginRetry.reset()
        val server = Any(); val window = Any()
        assertFalse(ClassicForeverLoginRetry.beginField(7, server, window, account = false))
        assertTrue(ClassicForeverLoginRetry.beginField(7, server, window, account = true))
        assertFalse(ClassicForeverLoginRetry.canSubmit(7, server, window))
        ClassicForeverLoginRetry.completeField(7, server, window, success = true, account = true)
        assertTrue(ClassicForeverLoginRetry.beginField(7, server, window, account = false))
        ClassicForeverLoginRetry.completeField(7, server, window, success = true, account = false)
        assertTrue(ClassicForeverLoginRetry.canSubmit(7, server, window))
        assertFalse(ClassicForeverLoginRetry.canSubmit(8, server, window))
        assertFalse(ClassicForeverLoginRetry.canSubmit(7, server, Any()))
        assertTrue(ClassicForeverLoginRetry.consumeSubmit(7, server, window))
        assertFalse(ClassicForeverLoginRetry.canSubmit(7, server, window))
        ClassicForeverLoginRetry.reset()
    }

    @Test fun partialFailureAndCancelCannotEnableSubmit() {
        val server = Any(); val window = Any()
        assertTrue(ClassicForeverLoginRetry.beginField(1, server, window, account = true))
        ClassicForeverLoginRetry.completeField(1, server, window, success = false, account = true)
        assertFalse(ClassicForeverLoginRetry.canSubmit(1, server, window))
        assertFalse(ClassicForeverLoginRetry.beginField(1, server, Any(), account = true))
        assertFalse(ClassicForeverLoginRetry.beginField(1, server, window, account = false))
        assertFalse(ClassicForeverLoginRetry.beginField(1, server, window, account = true))
        ClassicForeverLoginRetry.reset()
        assertTrue(ClassicForeverLoginRetry.beginField(1, server, window, account = true))
        ClassicForeverLoginRetry.reset()
        assertFalse(ClassicForeverLoginRetry.canSubmit(1, server, window))
    }
}
