package app.gamenative.ui.screen.wow.assistant

import android.content.Context
import java.math.BigDecimal
import java.math.RoundingMode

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

internal data class AssistantMovement(
    val id: String,
    val kind: String,
    val credits: Long,
    val createdAt: String,
    val nominalEUR: String? = null,
)

internal data class AssistantEurProjection(
    val balance: BigDecimal,
    val consumed: BigDecimal,
    val movementAmounts: Map<String, BigDecimal>,
) {
    val consumedPercent: Double
        get() = percent(consumed, balance + consumed)

    val remainingPercent: Double
        get() = percent(balance, balance + consumed)

    private fun percent(value: BigDecimal, total: BigDecimal): Double =
        if (total.signum() == 0) 0.0 else value.multiply(BigDecimal(100)).divide(total, 6, RoundingMode.HALF_UP).toDouble().coerceIn(0.0, 100.0)
}

internal data class AssistantAccount(
    val user: AssistantUser,
    val balance: Long,
    val packs: List<AssistantPack>,
    val ledger: List<AssistantMovement>,
) {
    val eurProjection: AssistantEurProjection? by lazy { projectAssistantEUR(balance, ledger) }

    val consumedCredits: Long
        get() = (-ledger.asSequence().filter { it.kind == "usage" }.sumOf { it.credits }).coerceAtLeast(0L)

    private val netAssignedCredits: Long
        get() = (balance + consumedCredits).coerceAtLeast(0L)

    val consumedPercent: Double
        get() = if (netAssignedCredits == 0L) 0.0 else (consumedCredits.toDouble() / netAssignedCredits * 100).coerceIn(0.0, 100.0)

    val remainingPercent: Double
        get() = if (netAssignedCredits == 0L) 0.0 else (balance.toDouble() / netAssignedCredits * 100).coerceIn(0.0, 100.0)
}

private data class AssistantEurLot(val initialCredits: Long, val nominalValue: BigDecimal, var remainingCredits: Long) {
    fun remainingValue(): BigDecimal = nominalValue.multiply(BigDecimal.valueOf(remainingCredits))
        .divide(BigDecimal.valueOf(initialCredits), 2, RoundingMode.HALF_UP)
}

/** Projects only a complete manual/welcome-and-usage history; other ledger kinds lack EUR metadata. */
internal fun projectAssistantEUR(balance: Long, ledger: List<AssistantMovement>): AssistantEurProjection? {
    val ordered = ledger.map { movement ->
        movement to (movement.id.toLongOrNull() ?: return null)
    }.sortedBy { it.second }
    val lots = ArrayDeque<AssistantEurLot>()
    val amounts = mutableMapOf<String, BigDecimal>()
    var consumed = BigDecimal.ZERO.setScale(2)

    for ((movement, _) in ordered) {
        when (movement.kind) {
            "manual", "welcome" -> {
                val nominal = movement.nominalEUR?.let { runCatching { BigDecimal(it) }.getOrNull() } ?: return null
                if (movement.credits <= 0L || nominal.signum() <= 0) return null
                val lot = AssistantEurLot(movement.credits, nominal, movement.credits)
                lots.addLast(lot)
                amounts[movement.id] = lot.remainingValue()
            }
            "usage" -> {
                if (movement.credits >= 0L) return null
                var needed = -movement.credits
                var valueUsed = BigDecimal.ZERO.setScale(2)
                while (needed > 0L) {
                    val lot = lots.firstOrNull() ?: return null
                    val taken = minOf(needed, lot.remainingCredits)
                    val before = lot.remainingValue()
                    lot.remainingCredits -= taken
                    val after = lot.remainingValue()
                    valueUsed += before - after
                    needed -= taken
                    if (lot.remainingCredits == 0L) lots.removeFirst()
                }
                consumed += valueUsed
                amounts[movement.id] = -valueUsed
            }
            else -> return null
        }
    }

    val projectedBalance = lots.fold(BigDecimal.ZERO.setScale(2)) { total, lot -> total + lot.remainingValue() }
    if (lots.sumOf { it.remainingCredits } != balance) return null
    return AssistantEurProjection(projectedBalance, consumed, amounts)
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

internal enum class AssistantActionOutcome(val value: String) {
    CONFIRMED("confirmed"),
    FAILED("failed"),
    UNCONFIRMED("unconfirmed"),
}

internal fun assistantDeliveryOutcome(delivered: Boolean, bridgeStatus: String): AssistantActionOutcome = when {
    delivered -> AssistantActionOutcome.CONFIRMED
    bridgeStatus == "no_ack" || bridgeStatus == "timeout" || bridgeStatus.endsWith("_timeout") || bridgeStatus.endsWith("_uncertain") ->
        AssistantActionOutcome.UNCONFIRMED
    else -> AssistantActionOutcome.FAILED
}

internal data class AssistantContinuationRetry(
    val parentRequestId: String,
    val continuation: AssistantContinuation,
    val responseMode: AssistantResponseMode,
    val outcome: AssistantActionOutcome,
    val bridgeStatus: String,
)

/** Keeps action intent out of follow-up memory until its delivery callback resolves. */
internal class AssistantActionMemory {
    private var latestTurn = 0L
    private var completedTurn: Long? = null
    var context: String? = null
        private set

    fun beginTurn() {
        latestTurn++
    }

    fun beginAction(): Long = ++latestTurn

    fun rememberOrdinary(action: AssistantAction) {
        latestTurn++
        context = action.followUpContext()
    }

    fun completeAction(
        turn: Long,
        action: AssistantAction,
        outcome: AssistantActionOutcome,
        reason: String,
    ): String? {
        if (turn != latestTurn || completedTurn == turn) return null
        completedTurn = turn
        context = "${action.followUpContext()} outcome=${outcome.value} reason=$reason"
        return context
    }
}

internal data class AssistantContinuation(val requestId: String, val callId: String)

internal data class AssistantActionReceipt(
    val continuation: AssistantContinuation?,
    val outcome: AssistantActionOutcome?,
    val bridgeStatus: String?,
    val dispatched: Boolean = false,
)

internal data class AssistantReply(
    val requestId: String,
    val balance: Long,
    val result: AssistantAction,
    val audioStreamed: Boolean = false,
    val continuation: AssistantContinuation? = null,
)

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

    fun saveActionContinuation(userId: String, requestId: String, continuation: AssistantContinuation?) =
        synchronized(deliveryLock) {
            val key = actionKey(userId, requestId)
            val current = preferences.getString(key, null)?.let(::parseActionReceipt)
            val receipt = current?.let { if (it.continuation == null && continuation != null) it.copy(continuation = continuation) else it }
                ?: AssistantActionReceipt(continuation, null, null)
            preferences.edit().putString(key, encodeActionReceipt(receipt)).commit()
        }

    fun actionReceipt(userId: String, requestId: String): AssistantActionReceipt? = synchronized(deliveryLock) {
        preferences.getString(actionKey(userId, requestId), null)?.let(::parseActionReceipt)
    }

    /** Atomically reserve the one permitted game-side dispatch for this user/request pair. */
    fun claimActionDispatch(userId: String, requestId: String): Boolean = synchronized(deliveryLock) {
        val key = actionKey(userId, requestId)
        val receipt = preferences.getString(key, null)?.let(::parseActionReceipt) ?: AssistantActionReceipt(null, null, null)
        if (receipt.dispatched) false
        else preferences.edit().putString(key, encodeActionReceipt(receipt.copy(dispatched = true))).commit()
    }

    fun completeActionDispatch(userId: String, requestId: String, outcome: AssistantActionOutcome, bridgeStatus: String): Boolean =
        synchronized(deliveryLock) {
            val key = actionKey(userId, requestId)
            val receipt = preferences.getString(key, null)?.let(::parseActionReceipt) ?: return false
            if (receipt.outcome != null) return false
            preferences.edit().putString(key, encodeActionReceipt(receipt.copy(outcome = outcome, bridgeStatus = bridgeStatus))).commit()
        }

    private fun actionKey(userId: String, requestId: String) = "action_${userId}_$requestId"

    private fun encodeActionReceipt(receipt: AssistantActionReceipt): String = org.json.JSONObject()
        .put("continuationRequestId", receipt.continuation?.requestId)
        .put("callId", receipt.continuation?.callId)
        .put("outcome", receipt.outcome?.value)
        .put("bridgeStatus", receipt.bridgeStatus)
        .put("dispatched", receipt.dispatched)
        .toString()

    private fun parseActionReceipt(raw: String): AssistantActionReceipt = runCatching {
        val json = org.json.JSONObject(raw)
        val requestId = json.optString("continuationRequestId").takeIf(String::isNotBlank)
        val callId = json.optString("callId").takeIf(String::isNotBlank)
        val outcome = AssistantActionOutcome.entries.firstOrNull { it.value == json.optString("outcome") }
        AssistantActionReceipt(
            if (requestId != null && callId != null) AssistantContinuation(requestId, callId) else null,
            outcome,
            json.optString("bridgeStatus").takeIf(String::isNotBlank),
            json.optBoolean("dispatched"),
        )
    }.getOrDefault(AssistantActionReceipt(null, null, null))

    private companion object {
        val deliveryLock = Any()
    }
}
