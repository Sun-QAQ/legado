package io.legado.app.ui.book.agent

import io.legado.app.data.entities.AiConversationSummary
import io.legado.app.data.entities.AiConversationPreview
import io.legado.app.data.entities.AiPersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentContactTest {
    @Test
    fun `uses stored avatars without duplicating the built in contact`() {
        val personas = listOf(
            AiPersona(id = AiPersona.DEFAULT_ID, avatar = "default-avatar"),
            AiPersona(id = 1, name = "Persona", avatar = "persona-avatar")
        )
        val contacts = agentContacts(
            "Reading assistant", "Hermes", personas, emptyMap(), emptyList()
        )

        assertEquals(listOf("Reading assistant", "Persona"), contacts.map { it.name })
        assertEquals(listOf("default-avatar", "persona-avatar"), contacts.map { it.avatar })
    }

    @Test
    fun `previews the opened history and leaves a new conversation empty`() {
        val older = conversation("older", 1, 1)
        val newest = conversation("newest", 1, 3)
        val other = conversation("other", 2, 2)
        val contacts = agentContacts(
            "Default", "Hermes", emptyList(), emptyMap(), listOf(older, newest, other),
            currentIds = mapOf(AgentContactKey(1).tag to older.id, AgentContactKey(2).tag to "")
        )

        assertEquals(newest, contacts[0].latest)
        assertEquals(older, contacts[0].current)
        assertEquals(older.preview, contacts[0].preview)
        assertNull(contacts[1].current)
        assertNull(contacts[1].preview)

        val invalid = agentContacts(
            "Default", "Hermes", emptyList(), emptyMap(), listOf(older, newest, other),
            currentIds = mapOf(AgentContactKey(1).tag to other.id, AgentContactKey(2).tag to "deleted")
        )
        assertEquals(newest, invalid[0].current)
        assertEquals(other, invalid[1].current)
    }

    @Test
    fun `groups by contact ID and opens the newest conversation for each contact`() {
        val assistants = listOf(AiPersona(id = 1, name = "Same name"), AiPersona(id = 2, name = "Same name"))
        val first = conversation("first", 1, 1)
        val recent = conversation("recent", 1, 3)
        val second = conversation("other", 2, 2)

        val contacts = agentContacts("Default", "Hermes", assistants, emptyMap(), listOf(first, recent, second))

        assertEquals(listOf(AgentContactKey(1), AgentContactKey(2), AgentContactKey()), contacts.map { it.key })
        assertEquals(recent, contacts[0].latest)
        assertEquals(second, contacts[1].latest)
        assertNull(contacts[2].latest)
        assertFalse(contacts[0].archived)
    }

    @Test
    fun `keeps archived history and separates Hermes sessions from local personas`() {
        val archivedPersona = conversation("deleted persona", 3, 5)
        val activeHermes = conversation("remote", 3, 4, """{"connectionId":"active"}""")
        val archivedHermes = conversation("deleted Hermes", 0, 3, """{"connectionId":"old"}""")

        val contacts = agentContacts(
            "Default", "Hermes", emptyList(), mapOf("active" to "Remote"),
            listOf(archivedPersona, activeHermes, archivedHermes)
        )

        assertEquals(listOf("Persona 3", "Remote", "Hermes", "Default"), contacts.map { it.name })
        assertEquals(listOf(true, false, true, false), contacts.map { it.archived })
        assertTrue(contacts[1].key.matches(activeHermes))
        assertFalse(contacts[0].key.matches(activeHermes))
        assertFalse(contacts[1].key.matches(archivedHermes))
        assertFalse(contacts[3].key.matches(archivedHermes))
    }

    @Test
    fun `pinned personas stay above newer conversations in pin order`() {
        val local = AiPersona(id = 1, name = "Persona")
        val archived = conversation("deleted", 3, 10)
        val hermes = conversation("remote", 1, 9, """{"connectionId":"active"}""")
        val localOlder = conversation("local", 1, 1)
        val contacts = agentContacts(
            "Default", "Hermes", listOf(local), mapOf("active" to "Remote"),
            listOf(localOlder, hermes, archived), pinnedPersonaIds = listOf(0L, 3L, 1L)
        )

        assertEquals(listOf(AgentContactKey(), AgentContactKey(1), AgentContactKey(3),
            AgentContactKey(hermesId = "active")), contacts.map { it.key })
        assertEquals(listOf(true, true, false, false), contacts.map { it.pinned })
    }

    @Test
    fun `applies stored avatars to active Hermes contacts`() {
        val contacts = agentContacts(
            "Default", "Hermes", emptyList(),
            mapOf("h1" to "结衣", "h2" to "助手"),
            emptyList(),
            hermesAvatars = mapOf("h1" to "hermes-avatar")
        )

        val byId = contacts.associateBy { it.key.hermesId }
        assertEquals("hermes-avatar", byId["h1"]?.avatar)
        assertNull(byId["h2"]?.avatar)
    }

    private fun conversation(id: String, personaId: Long, updatedAt: Long, hermesState: String? = null) =
        AiConversationSummary(id, id, 0, personaId, "Persona $personaId", 0, updatedAt, hermesState != null, hermesState,
            AiConversationPreview(AiConversationPreview.Kind.TEXT, "Message from $id"))
}
