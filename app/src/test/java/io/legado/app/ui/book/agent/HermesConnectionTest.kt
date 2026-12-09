package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesConnectionTest {
    @Test
    fun `legacy connections retain their URL identity and web access after list migration`() {
        val legacy = decodeHermesConnections("""
            {"url":"https://hermes.example/","token":"legacy-token","protocol":"RUNS",
            "credentialId":"legacy-credential","webKey":"legacy-web-key"}
        """.trimIndent()).single()
        val stored = decodeHermesConnections(encodeHermesConnections(listOf(legacy))).single()

        assertEquals("https://hermes.example/", stored.id)
        assertEquals(HermesConnection.DEFAULT_NAME, stored.name)
        assertEquals("legacy-token", stored.token)
        assertEquals(HermesProtocol.RUNS, stored.protocol)
        assertEquals("legacy-credential", stored.credentialId)
        assertEquals(stored.id, authorizedHermesConnectionId(listOf(stored), "legacy-web-key"))
        assertTrue(canAccessHermesConversation(historyFor(stored), stored.id))
    }

    @Test
    fun `renaming and changing protocol preserve the connection while changing its URL replaces it`() {
        val original = connection("工作", "token-one")
        val renamed = HermesConnection.create(
            original.url.toString(), original.token, HermesProtocol.RESPONSES, original, true, " 办公 "
        )
        val moved = HermesConnection.create("https://other.example/", original.token, renamed.protocol, renamed, true)

        assertEquals("办公", renamed.name)
        assertEquals(original.id, renamed.id)
        assertEquals(original.credentialId, renamed.credentialId)
        assertEquals(original.webKey, renamed.webKey)
        assertTrue(canAccessHermesConversation(historyFor(original), renamed.id))
        assertNotEquals(renamed.id, moved.id)
        assertNotEquals(renamed.webKey, moved.webKey)
        assertFalse(canAccessHermesConversation(historyFor(original), moved.id))
    }

    @Test
    fun `profiles at the same URL have distinct identities and isolated web history`() {
        val work = connection("工作", "token-one")
        val personal = connection("私人", "token-two")
        val saved = decodeHermesConnections(encodeHermesConnections(listOf(work, personal)))

        assertEquals(listOf("工作", "私人"), saved.map { it.name })
        assertEquals(work.url, personal.url)
        assertNotEquals(work.id, personal.id)
        assertEquals(work.id, authorizedHermesConnectionId(saved, checkNotNull(work.webKey)))
        assertEquals(personal.id, authorizedHermesConnectionId(saved, checkNotNull(personal.webKey)))
        assertNull(authorizedHermesConnectionId(saved, "unrecognized"))
        assertFalse(canAccessHermesConversation(historyFor(personal), work.id))
        assertFalse(canAccessHermesConversation(historyFor(work), null))
        assertTrue(canAccessHermesConversation(null, null))
    }

    @Test
    fun `updating profile saves avatar and name and preserves avatar across connection edits`() {
        val original = connection("结衣", "token-one")
        val updated = original.withProfile(" 结衣\n酱 ", "hermes-avatar-data")
        val decoded = decodeHermesConnections(encodeHermesConnections(listOf(updated))).single()

        assertEquals("结衣 酱", decoded.name)
        assertEquals("hermes-avatar-data", decoded.avatar)
        assertEquals(original.id, decoded.id)
        assertEquals(original.credentialId, decoded.credentialId)

        val edited = HermesConnection.create(
            decoded.url.toString(), decoded.token, HermesProtocol.RESPONSES, decoded, true, "结衣2"
        )
        assertEquals("hermes-avatar-data", edited.avatar)

        val cleared = edited.withProfile("结衣2", null)
        val decodedCleared = decodeHermesConnections(encodeHermesConnections(listOf(cleared))).single()
        assertNull(decodedCleared.avatar)
    }

    private fun connection(name: String, token: String) =
        HermesConnection.create("https://hermes.example/", token, HermesProtocol.RUNS, null, true, name)

    private fun historyFor(connection: HermesConnection) =
        """{"connectionId":"${connection.id}","protocol":"RUNS","sessionId":"saved-session"}"""
}
