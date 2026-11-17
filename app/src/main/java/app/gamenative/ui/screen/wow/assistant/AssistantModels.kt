package app.gamenative.ui.screen.wow.assistant

import android.content.Context

internal enum class AssistantResponseMode(val value: String) {
    TEXT("text"),
    VOICE("voice"),
}

internal data class AssistantUser(val id: String, val email: String)

internal data class AssistantSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val user: AssistantUser,
)

internal data class AssistantPack(val id: String, val label: String, val credits: Long)

internal data class AssistantMovement(val id: String, val kind: String, val credits: Long, val createdAt: String)

internal data class AssistantAccount(
    val user: AssistantUser,
    val balance: Long,
    val packs: List<AssistantPack>,
    val ledger: List<AssistantMovement>,
) {
    val consumedCredits: Long
        get() = (-ledger.asSequence().filter { it.kind == "usage" }.sumOf { it.credits }).coerceAtLeast(0L)

    private val netAssignedCredits: Long
        get() = (balance + consumedCredits).coerceAtLeast(0L)

    val consumedPercent: Double
        get() = if (netAssignedCredits == 0L) 0.0 else (consumedCredits.toDouble() / netAssignedCredits * 100).coerceIn(0.0, 100.0)

    val remainingPercent: Double
        get() = if (netAssignedCredits == 0L) 0.0 else (balance.toDouble() / netAssignedCredits * 100).coerceIn(0.0, 100.0)
}

internal data class AssistantSource(val title: String, val url: String)

internal data class AssistantAudio(val base64: String, val mimeType: String)

internal sealed interface AssistantAction {
    data class SendChat(val channel: String, val recipient: String?, val text: String) : AssistantAction

    data class GameCommand(val command: String, val argument: String?) : AssistantAction

    data class AddWaypoint(
        val name: String,
        val map: String,
        val mapId: Int,
        val x: Double,
        val y: Double,
        val sources: List<AssistantSource>,
    ) : AssistantAction

    data class Answer(
        val text: String,
        val language: String,
        val sources: List<AssistantSource>,
        val audio: AssistantAudio?,
    ) : AssistantAction
}

internal fun AssistantAction.followUpContext(): String = when (this) {
    is AssistantAction.SendChat -> "send_chat channel=$channel recipient=${recipient.orEmpty()} text=$text"
    is AssistantAction.GameCommand -> "game_command command=$command argument=${argument.orEmpty()}"
    is AssistantAction.AddWaypoint -> "add_waypoint name=$name map=$map mapId=$mapId x=$x y=$y"
    is AssistantAction.Answer -> "answer text=$text sources=${sources.joinToString { "${it.title} (${it.url})" }}"
}

internal data class AssistantReply(val requestId: String, val balance: Long, val result: AssistantAction, val audioStreamed: Boolean = false)

/** Assistant preferences and delivery receipts are independent of both game accounts. */
internal class AssistantSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("wow_ai_assistant", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = preferences.getBoolean("enabled", false)
        set(value) { preferences.edit().putBoolean("enabled", value).apply() }

    var responseMode: AssistantResponseMode
        get() = AssistantResponseMode.entries.firstOrNull { it.value == preferences.getString("response_mode", "text") }
            ?: AssistantResponseMode.TEXT
        set(value) { preferences.edit().putString("response_mode", value.value).apply() }

    fun isHandled(requestId: String): Boolean = synchronized(deliveryLock) {
        preferences.getBoolean("handled_$requestId", false)
    }

    /** Record successful handling only after delivery so retries remain idempotent. */
    fun markHandled(requestId: String): Boolean = synchronized(deliveryLock) {
        val key = "handled_$requestId"
        if (preferences.getBoolean(key, false)) false else preferences.edit().putBoolean(key, true).commit()
    }

    private companion object {
        val deliveryLock = Any()
    }
}
