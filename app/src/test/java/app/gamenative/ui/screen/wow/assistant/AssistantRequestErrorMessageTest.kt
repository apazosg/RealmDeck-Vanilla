package app.gamenative.ui.screen.wow.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantRequestErrorMessageTest {
    @Test
    fun serviceUnavailableExplainsFailureAndRetry() {
        val message = assistantRequestErrorMessage(AssistantClient.ApiException("service-unavailable"))

        assertTrue(message.contains("no está disponible"))
        assertTrue(message.contains("reintentar esta misma consulta"))
        assertEquals(message, assistantRequestErrorMessage(AssistantClient.ApiException("assistant-unavailable")))
    }

    @Test
    fun invalidResponseExplainsIncompleteResponseAndRetry() {
        val message = assistantRequestErrorMessage(AssistantClient.ApiException("invalid-response"))

        assertTrue(message.contains("incompleta"))
        assertTrue(message.contains("reintentar esta misma consulta"))
    }

    @Test
    fun unknownFailureDoesNotExposeRawExceptionOrLoseRetryGuidance() {
        val message = assistantRequestErrorMessage(IllegalStateException("secret internal detail"))

        assertEquals(
            "No se pudo completar la consulta del asistente. Puedes reintentar esta misma consulta.",
            message,
        )
    }
}
