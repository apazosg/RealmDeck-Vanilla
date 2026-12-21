package app.gamenative.ui.screen.wow.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AssistantActionContinuationTest {
    @Test
    fun callbackAndRetryKeepOneDispatchAndOneOutcome() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("wow_ai_assistant", 0).edit().clear().commit()
        val settings = AssistantSettings(context)
        val continuation = AssistantContinuation("29f41d55-7f99-47a6-af9d-a34da793c57b", "call-1")

        settings.saveActionContinuation("user-1", "parent-1", continuation)
        assertTrue(settings.claimActionDispatch("user-1", "parent-1"))
        assertTrue(settings.completeActionDispatch("user-1", "parent-1", AssistantActionOutcome.CONFIRMED, "ack"))

        // A callback arriving again and a retried parent response cannot redispatch or replace its receipt.
        assertFalse(settings.completeActionDispatch("user-1", "parent-1", AssistantActionOutcome.FAILED, "late_error"))
        assertFalse(settings.claimActionDispatch("user-1", "parent-1"))
        val receipt = settings.actionReceipt("user-1", "parent-1")
        assertNotNull(receipt)
        assertTrue(receipt!!.dispatched)
        assertEquals(continuation, receipt.continuation)
        assertEquals(AssistantActionOutcome.CONFIRMED, receipt.outcome)
        assertEquals("ack", receipt.bridgeStatus)
    }

    @Test
    fun uncertainDeliveryIsNotReportedAsARejection() {
        assertEquals(AssistantActionOutcome.UNCONFIRMED, assistantDeliveryOutcome(false, "no_ack"))
        assertEquals(AssistantActionOutcome.UNCONFIRMED, assistantDeliveryOutcome(false, "timeout"))
        assertEquals(AssistantActionOutcome.UNCONFIRMED, assistantDeliveryOutcome(false, "chat_timeout"))
        assertEquals(AssistantActionOutcome.UNCONFIRMED, assistantDeliveryOutcome(false, "command_uncertain"))
        assertEquals(AssistantActionOutcome.FAILED, assistantDeliveryOutcome(false, "invalid_chat"))
        assertEquals(AssistantActionOutcome.CONFIRMED, assistantDeliveryOutcome(true, "ack"))
    }

    @Test
    fun uncertainContinuationReceiptKeepsItsRetryIdentityWithoutAnotherDispatch() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("wow_ai_assistant", 0).edit().clear().commit()
        val settings = AssistantSettings(context)
        val continuation = AssistantContinuation("b7fd21e6-c89d-4fea-9361-c823958087fa", "call-2")

        settings.saveActionContinuation("user-2", "parent-2", continuation)
        assertTrue(settings.claimActionDispatch("user-2", "parent-2"))
        assertTrue(settings.completeActionDispatch("user-2", "parent-2", AssistantActionOutcome.UNCONFIRMED, "chat_uncertain"))

        val receipt = settings.actionReceipt("user-2", "parent-2")
        assertNotNull(receipt)
        assertEquals(continuation, receipt!!.continuation)
        assertEquals(AssistantActionOutcome.UNCONFIRMED, receipt.outcome)
        assertEquals("chat_uncertain", receipt.bridgeStatus)
        assertFalse(settings.claimActionDispatch("user-2", "parent-2"))
    }
}
