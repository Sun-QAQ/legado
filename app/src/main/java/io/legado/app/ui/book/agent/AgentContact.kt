package io.legado.app.ui.book.agent

import io.legado.app.data.entities.AiConversationSummary
import io.legado.app.data.entities.AiConversationPreview
import io.legado.app.data.entities.AiPersona

internal data class AgentContactKey(val personaId: Long = 0L, val hermesId: String? = null) {
    val tag get() = if (hermesId == null) "agent-chat:persona:$personaId" else "agent-chat:hermes:$hermesId"

    fun matches(conversation: AiConversationSummary): Boolean =
        this == conversation.contactKey()
}

internal data class AgentContact(
    val key: AgentContactKey,
    val name: String,
    val latest: AiConversationSummary? = null,
    val archived: Boolean = false,
    val avatar: String? = null,
    val current: AiConversationSummary? = null,
    val preview: AiConversationPreview? = null
)

private fun AiConversationSummary.contactKey(): AgentContactKey? =
    if (hermesStateJson == null) AgentContactKey(personaId)
    else hermesConversationConnectionId(hermesStateJson)?.let { AgentContactKey(hermesId = it) }

internal fun agentContacts(
    defaultName: String,
    hermesName: String,
    personas: List<AiPersona>,
    hermesNames: Map<String, String>,
    conversations: List<AiConversationSummary>,
    currentIds: Map<String, String> = emptyMap()
): List<AgentContact> {
    val defaultKey = AgentContactKey()
    val contacts = linkedMapOf(defaultKey to AgentContact(defaultKey, defaultName))
    personas.forEach { persona ->
        val key = AgentContactKey(persona.id)
        val name = if (key == defaultKey) defaultName else persona.name
        contacts[key] = AgentContact(key, name, avatar = persona.avatar)
    }
    hermesNames.forEach { (id, name) ->
        val key = AgentContactKey(hermesId = id)
        contacts[key] = AgentContact(key, name)
    }
    conversations.forEach { conversation ->
        val key = conversation.contactKey() ?: return@forEach
        val contact = contacts[key] ?: AgentContact(
            key,
            if (key.hermesId != null) hermesName else conversation.personaName,
            archived = true
        )
        if (contact.latest == null || contact.latest.updatedAt < conversation.updatedAt) {
            contacts[key] = contact.copy(latest = conversation)
        }
    }
    val conversationsById = conversations.associateBy { it.id }
    return contacts.values.sortedByDescending { it.latest?.updatedAt ?: Long.MIN_VALUE }.map { contact ->
        val id = currentIds[contact.key.tag]
        val current = if (id == "") null else {
            id?.let(conversationsById::get)?.takeIf(contact.key::matches) ?: contact.latest
        }
        contact.copy(current = current, preview = current?.preview)
    }
}
