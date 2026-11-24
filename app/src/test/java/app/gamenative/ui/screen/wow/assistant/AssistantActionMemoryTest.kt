package app.gamenative.ui.screen.wow.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistantActionMemoryTest {
    @Test
    fun actionOutcomeIsRecordedOnlyOnceAndOnlyForTheLatestTurn() {
        val memory = AssistantActionMemory()
        val oldAction = AssistantAction.GameCommand("sit", null)
        val oldTurn = memory.beginAction()

        assertNull(memory.context)

        memory.beginTurn()
        val action = AssistantAction.SendChat("say", null, "Hola")
        val currentTurn = memory.beginAction()

        assertNull(memory.completeAction(oldTurn, oldAction, AssistantActionOutcome.CONFIRMED, "ack"))
        assertEquals(
            "send_chat channel=say recipient= text=Hola outcome=failed reason=chat_error",
            memory.completeAction(currentTurn, action, AssistantActionOutcome.FAILED, "chat_error"),
        )
        assertNull(memory.completeAction(currentTurn, action, AssistantActionOutcome.CONFIRMED, "late_ack"))
        assertEquals(
            "send_chat channel=say recipient= text=Hola outcome=failed reason=chat_error",
            memory.context,
        )
    }

    @Test
    fun timeoutIsUnconfirmedAndOrdinaryAnswerKeepsItsExistingContext() {
        val memory = AssistantActionMemory()
        val waypoint = AssistantAction.AddWaypoint("Lino", "Dun Morogh", 1, 50.0, 50.0, emptyList())
        val turn = memory.beginAction()

        assertEquals(
            "add_waypoint name=Lino map=Dun Morogh mapId=1 x=50.0 y=50.0 outcome=unconfirmed reason=timeout",
            memory.completeAction(turn, waypoint, AssistantActionOutcome.UNCONFIRMED, "timeout"),
        )

        val answer = AssistantAction.Answer("Respuesta normal", "es", emptyList(), null)
        memory.rememberOrdinary(answer)
        assertEquals("answer text=Respuesta normal sources=", memory.context)
    }
}
