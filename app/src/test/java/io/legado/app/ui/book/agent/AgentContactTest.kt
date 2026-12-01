package io.legado.app.ui.book.agent

import io.legado.app.data.entities.AiConversationSummary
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

    private fun conversation(id: String, personaId: Long, updatedAt: Long, hermesState: String? = null) =
        AiConversationSummary(id, id, 0, personaId, "Persona $personaId", 0, updatedAt, hermesState != null, hermesState)
}
