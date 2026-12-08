package io.legado.app.ui.book.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSttProfilesTest {
    @Test
    fun `legacy configuration keeps all its fields and becomes selected`() {
        val legacy = """{"url":"wss://speech.example/realtime","model":"speech-model","key":"legacy-key"}"""
        val settings = AgentSttProfiles.decode(legacy, "Existing configuration")
        val profile = requireNotNull(settings.active)

        assertEquals(1, settings.profiles.size)
        assertEquals("Existing configuration", profile.name)
        assertEquals("wss://speech.example/realtime", profile.config.url)
        assertEquals("speech-model", profile.config.model)
        assertEquals("legacy-key", profile.config.key)
        assertEquals(profile.id, AgentSttProfiles.decode(settings.encode(), "Unused").active?.id)
    }

    @Test
    fun `adding a backup does not switch providers and changes survive reopening`() {
        val first = AgentSttProfiles().save(null, "Main", AgentCallTranscriptionConfig(key = "main-key"))
        val settings = first.save(null, "Backup", AgentCallTranscriptionConfig(key = "backup-key"))
        assertEquals(first.active?.id, settings.active?.id)
        val backupId = settings.profiles[1].id

        val restored = AgentSttProfiles.decode(settings.select(backupId).encode(), "Legacy")
        assertEquals("Backup", restored.active?.name)
        assertEquals("backup-key", restored.active?.config?.key)
        assertEquals("main-key", restored.profiles.first().config.key)

        val edited = restored.save(backupId, "Backup renamed", AgentCallTranscriptionConfig(key = "edited-key"))
        assertEquals(backupId, edited.active?.id)
        assertEquals("Backup renamed", edited.active?.name)
        assertEquals("edited-key", edited.active?.config?.key)
    }

    @Test
    fun `deleting the selected profile falls back to the first remaining profile`() {
        val settings = AgentSttProfiles()
            .save(null, "First", AgentCallTranscriptionConfig(key = "first-key"))
            .save(null, "Second", AgentCallTranscriptionConfig(key = "second-key"))
        val selected = settings.select(settings.profiles[1].id)
        val remaining = selected.delete(requireNotNull(selected.active).id)
        assertEquals("First", remaining.active?.name)

        val empty = remaining.delete(requireNotNull(remaining.active).id)
        val restored = AgentSttProfiles.decode(empty.encode(), "Legacy")
        assertNull(restored.active)
        assertTrue(restored.profiles.isEmpty())
    }
}
