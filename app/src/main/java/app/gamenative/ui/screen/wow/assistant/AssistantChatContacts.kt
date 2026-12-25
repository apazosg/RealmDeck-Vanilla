package app.gamenative.ui.screen.wow.assistant

import java.text.Normalizer
import java.util.Locale

internal data class AssistantChatContact(val name: String, val source: String, val online: Boolean?)

internal data class AssistantChatDirectory(
    val channels: Map<Int, String>,
    val contacts: List<AssistantChatContact>,
)

internal fun mergeAssistantChatContacts(contacts: List<AssistantChatContact>): List<AssistantChatContact> {
    val merged = linkedMapOf<String, AssistantChatContact>()
    for (contact in contacts) {
        val key = canonicalAssistantContactName(contact.name)
        val previous = merged[key]
        if (previous == null) {
            merged[key] = contact
        } else {
            val sources = (previous.source.split(',') + contact.source.split(','))
                .distinct()
                .sortedBy { if (it == "recent") 0 else 1 }
            merged[key] = previous.copy(
                source = sources.joinToString(","),
                online = when {
                    previous.online == true || contact.online == true -> true
                    previous.online == false || contact.online == false -> false
                    else -> null
                },
            )
        }
    }
    return merged.values.toList()
}

private fun canonicalAssistantContactName(value: String): String =
    Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
        .lowercase(Locale.ROOT)
        .map { if (it in '\u2010'..'\u2015' || it == '\u2212') '-' else it }
        .joinToString("")
